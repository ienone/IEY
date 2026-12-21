//! Keep session serialization, verification and file access inside Rust.
//! The Dart client receives display fields only.
use super::{BridgeError, CORE, RUNTIME};
use crate::session_store::{credentials, discard_corrupt, remove, stage};
use crate::storage::directory;
use iey_core::{IeyCore, IeyError, QrChallenge, QrLoginState, UserProfile};
use serde::Deserialize;
use serde_json::{json, Value};
use std::io;
use std::sync::{Arc, Mutex};

const STORAGE: &str = "无法读写本机登录信息";
fn restore_error(error: io::Error) -> BridgeError {
    if error.kind() == io::ErrorKind::InvalidData {
        BridgeError::corrupt_session()
    } else {
        storage_error(error)
    }
}

fn storage_error(error: io::Error) -> BridgeError {
    let hint = if cfg!(target_os = "macos") && error.raw_os_error().is_some_and(|code| code < 0) {
        "无法访问钥匙串，请解锁或允许 IEY 访问后重试"
    } else if cfg!(target_os = "linux") && error.kind() == io::ErrorKind::Unsupported {
        "找不到系统密钥环，请启用后重试"
    } else if cfg!(target_os = "linux")
        && error.get_ref().is_some()
        && error.kind() == io::ErrorKind::PermissionDenied
    {
        "无法访问系统密钥环，请解锁或允许 IEY 访问后重试"
    } else {
        STORAGE
    };
    BridgeError::io(&error, hint)
}

const LOGIN: &str = "未能登录，请检查网络和登录信息";
struct Scan {
    ticket: u64,
    client: Arc<IeyCore>,
    challenge: Option<QrChallenge>,
}

static AUTH: Mutex<Option<Scan>> = Mutex::new(None);

fn expired() -> BridgeError {
    BridgeError::core(&IeyError::NoChallenge, "二维码已失效，请刷新")
}

fn active(scan: &mut Option<Scan>, ticket: u64) -> Result<&mut Scan, BridgeError> {
    scan.as_mut()
        .filter(|scan| scan.ticket == ticket)
        .ok_or_else(expired)
}

#[derive(Deserialize)]
#[serde(tag = "method", rename_all = "snake_case")]
pub enum Account {
    Restore,
    DiscardCorrupt,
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

fn profile(p: UserProfile) -> Value {
    json!({"id":p.user_id,"name":p.nickname,"avatar":p.avatar_url})
}

pub fn current() -> Result<u64, BridgeError> {
    CORE.profile()
        .map_err(|error| BridgeError::core(&error, "无法读取当前账号"))?
        .map(|profile| profile.user_id)
        .ok_or_else(|| BridgeError::core(&IeyError::LoginRequired, "请先登录"))
}

pub fn execute(action: Account) -> Result<Value, BridgeError> {
    use Account::*;
    if matches!(action, Regions) {
        let data = RUNTIME
            .block_on(CORE.dialing_regions())
            .map_err(|e| BridgeError::core(&e, "暂时无法加载区号"))?;
        return Ok(Value::Array(
            data.into_iter()
                .map(|r| json!({"name":r.zh,"en":r.en,"code":r.code,"locale":r.locale}))
                .collect(),
        ));
    }
    // All network work and fsync happen on a candidate. Only the final
    // rename and publication are serialized with cancel and logout.
    let dir = directory()?;
    let epoch = CORE
        .session_epoch()
        .map_err(|e| BridgeError::core(&e, LOGIN))?;
    let client: Arc<IeyCore>;
    let mut scan_ticket = None;
    let restore = matches!(action, Restore);
    match action {
        Regions => unreachable!(),
        Restore => {
            client = Arc::new(IeyCore::new());
            if let Some(p) = CORE.profile().map_err(|e| BridgeError::core(&e, LOGIN))? {
                return Ok(profile(p));
            }
            let Some(stored) = credentials(&dir).map_err(restore_error)? else {
                return Ok(Value::Null);
            };
            RUNTIME
                .block_on(client.restore(stored))
                .map_err(|e| BridgeError::core(&e, "恢复登录失败，请重试或重新登录"))?;
        }
        DiscardCorrupt => {
            discard_corrupt(&dir).map_err(storage_error)?;
            return Ok(Value::Null);
        }
        Logout => {
            let retired;
            {
                let mut scan = AUTH.lock().map_err(|_| LOGIN)?;
                retired = remove(&dir).map_err(storage_error)?;
                scan.take();
                CORE.logout().map_err(|e| BridgeError::core(&e, LOGIN))?;
            }
            if let Some(player) = super::PLAYER.get() {
                let _ = player.pause();
            }
            drop(retired);
            return Ok(Value::Null);
        }
        Code { phone, country } => {
            RUNTIME
                .block_on(CORE.send_login_code(&phone, &country))
                .map_err(|e| BridgeError::core(&e, "验证码发送失败，请稍后重试"))?;
            return Ok(Value::Null);
        }
        Phone {
            phone,
            country,
            secret,
            sms,
        } => {
            client = Arc::new(IeyCore::new());
            if sms {
                RUNTIME.block_on(client.login_phone_code(&phone, &country, &secret))
            } else {
                RUNTIME.block_on(client.login_phone_password(&phone, &country, &secret))
            }
            .map_err(|e| BridgeError::core(&e, LOGIN))?;
        }
        Email { email, password } => {
            client = Arc::new(IeyCore::new());
            RUNTIME
                .block_on(client.login_email(&email, &password))
                .map_err(|e| BridgeError::core(&e, LOGIN))?;
        }
        Qr { ticket } => {
            client = Arc::new(IeyCore::new());
            *AUTH.lock().map_err(|_| LOGIN)? = Some(Scan {
                ticket,
                client: client.clone(),
                challenge: None,
            });
            let qr = RUNTIME
                .block_on(client.start_qr_login())
                .map_err(|e| BridgeError::core(&e, "二维码加载失败"))?;
            let url = json!(qr.url);
            let mut scan = AUTH.lock().map_err(|_| LOGIN)?;
            active(&mut scan, ticket)?.challenge = Some(qr);
            return Ok(url);
        }
        Cancel { ticket } => {
            let mut scan = AUTH.lock().map_err(|_| LOGIN)?;
            if active(&mut scan, ticket).is_ok() {
                scan.take();
            }
            return Ok(CORE
                .profile()
                .map_err(|e| BridgeError::core(&e, LOGIN))?
                .map_or(Value::Null, profile));
        }
        Poll { ticket } => {
            let qr = {
                let mut scan = AUTH.lock().map_err(|_| LOGIN)?;
                let current = active(&mut scan, ticket)?;
                client = current.client.clone();
                current.challenge.clone().ok_or_else(expired)?
            };
            match RUNTIME
                .block_on(client.poll_qr_login(&qr))
                .map_err(|e| BridgeError::core(&e, LOGIN))?
            {
                QrLoginState::WaitingScan => return Ok(json!({"phase": "waiting_scan"})),
                QrLoginState::WaitingConfirm => return Ok(json!({"phase": "waiting_confirm"})),
                QrLoginState::Expired => return Err(expired()),
                QrLoginState::Authorized(_) => scan_ticket = Some(ticket),
            }
        }
    }
    let mut pending = if restore {
        None
    } else {
        let stored = client
            .credentials()
            .map_err(|e| BridgeError::core(&e, LOGIN))?
            .ok_or(LOGIN)?
            .serialize()
            .map_err(|e| BridgeError::core(&e, LOGIN))?;
        Some(stage(&dir, &stored).map_err(storage_error)?)
    };
    let mut scan = AUTH.lock().map_err(|_| LOGIN)?;
    if let Some(ticket) = scan_ticket {
        active(&mut scan, ticket)?;
    }
    if CORE
        .session_epoch()
        .map_err(|e| BridgeError::core(&e, LOGIN))?
        != epoch
    {
        return Err(BridgeError::core(&IeyError::StaleSession, "账号已切换"));
    }
    if let Some(file) = &mut pending {
        file.publish(&dir).map_err(storage_error)?;
    }
    let user = CORE
        .adopt_login(epoch, &client)
        .map_err(|e| BridgeError::core(&e, LOGIN))?;
    scan.take();
    let profile = profile(user);
    Ok(if scan_ticket.is_some() {
        json!({"phase": "authorized", "profile": profile})
    } else {
        profile
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::session_store::read;

    #[test]
    fn only_invalid_local_data_is_dismissible() {
        use io::ErrorKind::*;
        for (kind, expected) in [
            (InvalidData, "corrupt_session"),
            (PermissionDenied, "storage"),
            (Unsupported, "storage"),
            (TimedOut, "storage"),
        ] {
            let error = restore_error(kind.into());
            assert_eq!(serde_json::to_value(error).unwrap()["kind"], expected);
        }
    }
    #[test]
    fn cancelled_or_replaced_scan_cannot_commit() {
        let mut scan = Some(Scan {
            ticket: 2,
            client: Arc::new(IeyCore::new()),
            challenge: None,
        });
        let error = active(&mut scan, 1).err().unwrap();
        assert_eq!(serde_json::to_value(error).unwrap()["kind"], "qr_expired");
        assert!(active(&mut scan, 2).is_ok());
        scan.take();
        assert!(active(&mut scan, 2).is_err());
    }
    #[test]
    fn session_is_private_and_atomic() {
        let temp = tempfile::tempdir().unwrap();
        let dir = temp.path();
        assert!(read(dir).unwrap().is_none());
        stage(dir, "first").unwrap().publish(dir).unwrap();
        drop(stage(dir, "cancelled").unwrap());
        assert_eq!(read(dir).unwrap().as_deref(), Some("first"));
        stage(dir, "second").unwrap().publish(dir).unwrap();
        assert_eq!(read(dir).unwrap().as_deref(), Some("second"));
        drop(remove(dir).unwrap());
        assert_eq!(read(dir).unwrap(), None);
        #[cfg(unix)]
        {
            std::os::unix::fs::symlink("other", dir.join("session")).unwrap();
            assert!(read(dir).is_err());
        }
    }
}
