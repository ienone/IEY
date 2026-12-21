use iey_core::IeyError;
use serde::Serialize;

#[derive(Debug, Serialize)]
pub struct BridgeError {
    kind: &'static str,
    code: Option<i64>,
    message: String,
}

impl BridgeError {
    pub fn corrupt_session() -> Self {
        Self {
            kind: "corrupt_session",
            code: None,
            message: "本机登录信息不可用，请重新登录".into(),
        }
    }

    pub fn core(error: &IeyError, message: &str) -> Self {
        use IeyError::*;
        let (kind, code) = match error {
            RoomRejected { code, .. } => ("room", Some(*code)),
            Upstream(code) => ("upstream", Some(*code)),
            Transport(_) => ("network", None),
            InvalidCredentials | LoginRequired => ("login", None),
            StaleSession => ("session_changed", None),
            NoChallenge => ("qr_expired", None),
            InvalidResponse(_) => ("response", None),
            Sdk(_) => ("sdk", None),
            _ => ("state", None),
        };
        Self {
            kind,
            code,
            message: message.into(),
        }
    }
    pub fn audio(error: &iey_audio::AudioError, message: &str) -> Self {
        use iey_audio::AudioError::*;
        let (kind, code) = match error {
            Cancelled => ("cancelled", None),
            InvalidSeek => ("seek", None),
            InvalidState | Closed => ("audio_state", None),
            Native(code) => ("device", Some(i64::from(*code))),
            Http(status) => ("http", Some(i64::from(*status))),
            Io(error) => ("audio_io", error.raw_os_error().map(i64::from)),
            _ => ("audio", None),
        };
        Self {
            kind,
            code,
            message: message.into(),
        }
    }
    pub fn io(error: &std::io::Error, message: &str) -> Self {
        Self {
            kind: "storage",
            code: error.raw_os_error().map(i64::from),
            message: message.into(),
        }
    }
}

impl From<&'static str> for BridgeError {
    fn from(message: &'static str) -> Self {
        Self {
            kind: "request",
            code: None,
            message: message.into(),
        }
    }
}

#[test]
fn room_code_is_independent_of_the_hint() {
    let error = IeyError::RoomRejected {
        code: 488,
        hint: "已结束".into(),
    };
    let value = serde_json::to_value(BridgeError::core(&error, "已结束")).unwrap();
    assert_eq!(value["code"], 488);
    assert_eq!(value["kind"], "room");
}
