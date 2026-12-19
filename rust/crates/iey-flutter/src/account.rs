//! Keep session serialization, verification and file access inside Rust.
//! The Dart client receives display fields only.
use super::{JsonResult, CORE, RUNTIME};
use iey_core::{Credentials, QrChallenge, QrLoginState, UserProfile};
use serde::Deserialize;
use serde_json::{json, Value};
use std::sync::Mutex;
use std::{
    env, fs,
    io::{self, Read, Write},
    path::{Path, PathBuf},
};

const STORAGE: &str = "无法读写本机登录信息";
const LOGIN: &str = "未能登录，请检查网络和登录信息";
static AUTH: Mutex<Option<(u64, QrChallenge)>> = Mutex::new(None);

#[derive(Deserialize)]
#[serde(tag = "method", rename_all = "snake_case")]
pub enum Account {
    Restore,
    Regions,
    Logout,
    Qr {
        ticket: u64,
    },
    Poll {
        ticket: u64,
    },
    Cancel {
        ticket: u64,
    },
    Code {
        phone: String,
        country: String,
    },
    Phone {
        phone: String,
        country: String,
        secret: String,
        sms: bool,
    },
    Email {
        email: String,
        password: String,
    },
}

fn directory() -> Result<PathBuf, &'static str> {
    Ok(PathBuf::from(env::var_os("HOME").ok_or(STORAGE)?)
        .join("Library/Application Support/studio.iey.music.flutter"))
}

fn read(directory: &Path) -> io::Result<Option<String>> {
    use std::os::unix::fs::{MetadataExt, OpenOptionsExt};
    let mut file = match fs::OpenOptions::new()
        .read(true)
        .custom_flags(libc::O_NOFOLLOW)
        .open(directory.join("session"))
    {
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(None),
        other => other?,
    };
    let meta = file.metadata()?;
    if !meta.is_file() || meta.mode() & 0o777 != 0o600 || meta.uid() != unsafe { libc::geteuid() } {
        return Err(io::ErrorKind::PermissionDenied.into());
    }
    let mut bytes = String::new();
    file.read_to_string(&mut bytes)?;
    Ok(Some(bytes))
}

fn persist(directory: &Path, data: &str) -> io::Result<()> {
    use std::os::unix::fs::DirBuilderExt;
    fs::DirBuilder::new()
        .recursive(true)
        .mode(0o700)
        .create(directory)?;
    let mut pending = tempfile::NamedTempFile::new_in(directory)?;
    pending.write_all(data.as_bytes())?;
    pending.as_file().sync_all()?;
    pending.persist(directory.join("session"))?;
    Ok(())
}

fn profile(p: UserProfile) -> Value {
    json!({"id":p.user_id,"name":p.nickname,"avatar":p.avatar_url})
}

pub fn current() -> Result<u64, &'static str> {
    CORE.profile()
        .ok()
        .flatten()
        .map(|p| p.user_id)
        .ok_or("请先登录")
}

pub fn execute(action: Account) -> JsonResult {
    use Account::*;
    if matches!(action, Regions) {
        let data = RUNTIME
            .block_on(CORE.dialing_regions())
            .map_err(|_| "暂时无法加载区号")?;
        return Ok(Value::Array(
            data.into_iter()
                .map(|r| json!({"name":r.zh,"en":r.en,"code":r.code,"locale":r.locale}))
                .collect(),
        ));
    }
    let mut challenge = AUTH.lock().map_err(|_| LOGIN)?;
    let dir = directory()?;
    let user = match action {
        Regions => unreachable!(),
        Restore => {
            if let Some(p) = CORE.profile().map_err(|_| LOGIN)? {
                return Ok(profile(p));
            }
            let Some(data) = read(&dir).map_err(|_| STORAGE)? else {
                return Ok(Value::Null);
            };
            let stored =
                Credentials::deserialize(&data).map_err(|_| "本机登录信息不可用，请重新登录")?;
            return RUNTIME
                .block_on(CORE.restore(stored))
                .map(profile)
                .map_err(|_| "恢复登录失败，请重试或重新登录");
        }
        Logout => {
            match fs::remove_file(dir.join("session")) {
                Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(STORAGE),
                _ => {}
            }
            challenge.take();
            CORE.logout().map_err(|_| LOGIN)?;
            if let Some(player) = super::PLAYER.get() {
                let _ = player.pause();
            }
            return Ok(Value::Null);
        }
        Code { phone, country } => {
            RUNTIME
                .block_on(CORE.send_login_code(&phone, &country))
                .map_err(|_| "验证码发送失败，请稍后重试")?;
            return Ok(Value::Null);
        }
        Phone {
            phone,
            country,
            secret,
            sms,
        } => if sms {
            RUNTIME.block_on(CORE.login_phone_code(&phone, &country, &secret))
        } else {
            RUNTIME.block_on(CORE.login_phone_password(&phone, &country, &secret))
        }
        .map_err(|_| LOGIN)?,
        Email { email, password } => RUNTIME
            .block_on(CORE.login_email(&email, &password))
            .map_err(|_| LOGIN)?,
        Qr { ticket } => {
            let qr = RUNTIME
                .block_on(CORE.start_qr_login())
                .map_err(|_| "二维码加载失败")?;
            let url = json!(qr.url);
            *challenge = Some((ticket, qr));
            return Ok(url);
        }
        Cancel { ticket } => {
            if challenge.as_ref().is_some_and(|q| q.0 == ticket) {
                challenge.take();
            }
            return Ok(CORE
                .profile()
                .map_err(|_| LOGIN)?
                .map_or(Value::Null, profile));
        }
        Poll { ticket } => {
            let (_, qr) = challenge
                .as_ref()
                .filter(|q| q.0 == ticket)
                .ok_or("二维码已失效")?;
            match RUNTIME
                .block_on(CORE.poll_qr_login(qr))
                .map_err(|_| LOGIN)?
            {
                QrLoginState::WaitingScan => return Ok(json!("请使用网易云音乐扫码")),
                QrLoginState::WaitingConfirm => return Ok(json!("请在手机上确认登录")),
                QrLoginState::Expired => return Err("二维码已失效，请刷新"),
                QrLoginState::Authorized(p) => p,
            }
        }
    };
    challenge.take();
    let stored = CORE
        .credentials()
        .map_err(|_| LOGIN)?
        .ok_or(LOGIN)?
        .serialize()
        .map_err(|_| LOGIN)?;
    if persist(&dir, &stored).is_err() {
        CORE.logout().map_err(|_| LOGIN)?;
        return Err(STORAGE);
    }
    Ok(profile(user))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn session_is_private_and_atomic() {
        let temp = tempfile::tempdir().unwrap();
        let dir = temp.path();
        assert!(read(dir).unwrap().is_none());
        persist(dir, "first").unwrap();
        persist(dir, "second").unwrap();
        assert_eq!(read(dir).unwrap().as_deref(), Some("second"));
        fs::remove_file(dir.join("session")).unwrap();
        std::os::unix::fs::symlink("other", dir.join("session")).unwrap();
        assert!(read(dir).is_err());
    }
}
