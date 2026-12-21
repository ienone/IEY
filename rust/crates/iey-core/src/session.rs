use super::*;
use serde::Serialize;

#[derive(Clone, Debug, PartialEq, Eq, Deserialize)]
pub struct UserProfile {
    #[serde(rename = "userId")]
    pub user_id: u64,
    pub nickname: String,
    #[serde(rename = "avatarUrl")]
    pub avatar_url: Option<String>,
}
#[derive(Clone, Deserialize, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ListenerDetails {
    #[serde(rename(serialize = "background"))]
    pub background_url: Option<String>,
    pub signature: Option<String>,
    pub follows: Option<u32>,
    #[serde(rename(serialize = "fans"))]
    pub followeds: Option<u32>,
    pub level: Option<u32>,
    #[serde(rename(serialize = "songs"))]
    pub listen_songs: Option<u32>,
}

#[derive(Clone, Deserialize)]
pub struct DialingRegion {
    pub zh: String,
    pub en: String,
    pub code: String,
    pub locale: String,
}

/// Treat the serialized value as a bearer secret. Persist in platform secure storage.
#[derive(Clone, Serialize, Deserialize)]
pub struct Credentials {
    pub(super) cookie: String,
}

impl Credentials {
    fn from_confirmation(response: &ApiResponse) -> Result<Self> {
        let headers = response
            .cookie
            .iter()
            .filter_map(|c| c.split(';').next())
            .map(str::trim)
            .filter(|c| !c.is_empty())
            .collect::<Vec<_>>()
            .join("; ");
        let cookie = if headers.is_empty() {
            let raw = response.body["cookie"]
                .as_str()
                .ok_or(IeyError::InvalidCredentials)?;
            if raw.contains(['\r', '\n']) {
                return Err(IeyError::InvalidCredentials);
            }
            raw.split(';')
                .map(str::trim)
                .filter(|pair| {
                    pair.split_once('=').is_some_and(|(name, _)| {
                        ![
                            "path", "expires", "max-age", "domain", "samesite", "priority",
                        ]
                        .iter()
                        .any(|attr| name.eq_ignore_ascii_case(attr))
                    })
                })
                .collect::<Vec<_>>()
                .join("; ")
        } else {
            headers
        };
        let result = Self { cookie };
        result.validate()?;
        Ok(result)
    }
    pub fn serialize(&self) -> Result<String> {
        serde_json::to_string(self).map_err(|_| IeyError::InvalidCredentials)
    }
    pub fn deserialize(stored: &str) -> Result<Self> {
        let value: Self = serde_json::from_str(stored).map_err(|_| IeyError::InvalidCredentials)?;
        value.validate()?;
        Ok(value)
    }
    fn validate(&self) -> Result<()> {
        if !self.cookie.contains(['\r', '\n'])
            && self.cookie.split(';').any(|p| {
                p.trim()
                    .strip_prefix("MUSIC_U=")
                    .is_some_and(|v| !v.trim().is_empty())
            })
        {
            Ok(())
        } else {
            Err(IeyError::InvalidCredentials)
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum QrLoginState {
    WaitingScan,
    WaitingConfirm,
    Authorized(UserProfile),
    Expired,
}

#[derive(Clone, Debug)]
pub struct QrChallenge {
    epoch: u64,
    key: String,
    pub url: String,
}

impl Session {
    fn qr_phase(&mut self, challenge: &QrChallenge) -> Result<&mut QrLoginState> {
        self.qr
            .as_mut()
            .filter(|(key, _)| key == &challenge.key)
            .map(|(_, phase)| phase)
            .ok_or(IeyError::NoChallenge)
    }
}

impl IeyCore {
    pub fn session_epoch(&self) -> Result<u64> {
        Ok(self.state()?.epoch)
    }
    pub fn profile(&self) -> Result<Option<UserProfile>> {
        Ok(self.state()?.account.as_ref().map(|(_, p)| p.clone()))
    }
    pub async fn listener_details(&self, owner: u64) -> Result<ListenerDetails> {
        let (epoch, query) = self.owned_snapshot(owner)?;
        let query = query.param("uid", &owner.to_string());
        let body = self.response(epoch, self.client.user_detail(&query).await)?;
        #[derive(Deserialize)]
        #[serde(rename_all = "camelCase")]
        struct Detail {
            profile: ListenerDetails,
            level: Option<u32>,
            listen_songs: Option<u32>,
        }
        let detail: Detail = decode(body)?;
        Ok(ListenerDetails {
            level: detail.level,
            listen_songs: detail.listen_songs,
            ..detail.profile
        })
    }

    pub fn credentials(&self) -> Result<Option<Credentials>> {
        Ok(self.state()?.account.as_ref().map(|(c, _)| c.clone()))
    }
    /// Commit a verified login only if the active session has not changed.
    /// The candidate can be discarded freely while I/O is in flight.
    pub fn adopt_login(&self, epoch: u64, candidate: &Self) -> Result<UserProfile> {
        let (credentials, user) = candidate
            .state()?
            .account
            .clone()
            .ok_or(IeyError::LoginRequired)?;
        self.authorize(epoch, credentials, user.clone())?;
        Ok(user)
    }

    pub fn logout(&self) -> Result<()> {
        let mut state = self.state()?;
        state.advance()?;
        state.account = None;
        Ok(())
    }
    async fn verify(&self, epoch: u64, credentials: &Credentials) -> Result<UserProfile> {
        credentials.validate()?;
        let q = Query::new().cookie(&credentials.cookie);
        #[derive(Deserialize)]
        struct Account {
            profile: Option<UserProfile>,
        }
        decode::<Account>(self.response(epoch, self.client.login_status(&q).await)?)?
            .profile
            .ok_or(IeyError::InvalidCredentials)
    }
    fn authorize(&self, epoch: u64, credentials: Credentials, profile: UserProfile) -> Result<()> {
        let mut state = self.current(epoch)?;
        state.advance()?;
        state.account = Some((credentials, profile));
        Ok(())
    }
    pub async fn restore(&self, credentials: Credentials) -> Result<UserProfile> {
        let epoch = self.session_epoch()?;
        let profile = self.verify(epoch, &credentials).await?;
        self.authorize(epoch, credentials, profile.clone())?;
        Ok(profile)
    }
    pub async fn dialing_regions(&self) -> Result<Vec<DialingRegion>> {
        #[derive(Deserialize)]
        struct Group {
            #[serde(rename = "countryList")]
            countries: Vec<DialingRegion>,
        }
        #[derive(Deserialize)]
        struct Regions {
            data: Vec<Group>,
        }
        let response = self
            .client
            .countries_code_list(&Query::new())
            .await
            .map_err(sdk_error)?;
        let regions: Regions = decode(success(response)?)?;
        Ok(regions
            .data
            .into_iter()
            .flat_map(|group| group.countries)
            .collect())
    }

    pub async fn send_login_code(&self, phone: &str, country: &str) -> Result<()> {
        let epoch = self.session_epoch()?;
        let query = Query::new().param("phone", phone).param("ctcode", country);
        self.response(epoch, self.client.captcha_sent(&query).await)?;
        Ok(())
    }

    pub async fn login_phone_code(
        &self,
        phone: &str,
        country: &str,
        captcha: &str,
    ) -> Result<UserProfile> {
        let q = Query::new()
            .param("phone", phone)
            .param("countrycode", country)
            .param("captcha", captcha);
        self.login_phone(q).await
    }

    pub async fn login_phone_password(
        &self,
        phone: &str,
        country: &str,
        password: &str,
    ) -> Result<UserProfile> {
        let q = Query::new()
            .param("phone", phone)
            .param("countrycode", country)
            .param("password", password);
        self.login_phone(q).await
    }

    async fn login_phone(&self, query: Query) -> Result<UserProfile> {
        let epoch = self.session_epoch()?;
        self.finish_login(epoch, self.client.login_cellphone(&query).await)
            .await
    }

    pub async fn login_email(&self, email: &str, password: &str) -> Result<UserProfile> {
        let epoch = self.session_epoch()?;
        let query = Query::new()
            .param("email", email)
            .param("password", password);
        self.finish_login(epoch, self.client.login(&query).await)
            .await
    }

    async fn finish_login(
        &self,
        epoch: u64,
        response: ncm_api_rs::error::Result<ApiResponse>,
    ) -> Result<UserProfile> {
        let response = response.map_err(sdk_error)?;
        match code(&response.body)? {
            200 => (),
            other => return Err(IeyError::Upstream(other)),
        }
        let credentials = Credentials::from_confirmation(&response)?;
        let profile = self.verify(epoch, &credentials).await?;
        self.authorize(epoch, credentials, profile.clone())?;
        Ok(profile)
    }

    pub async fn start_qr_login(&self) -> Result<QrChallenge> {
        let epoch = self.session_epoch()?;
        let q = Query::new();
        let body = self.response(epoch, self.client.login_qr_key(&q).await)?;
        let key_data = &body["data"];
        let key_code = code(key_data)?;
        if key_code != 200 {
            return Err(IeyError::Upstream(key_code));
        }
        let key = key_data["unikey"]
            .as_str()
            .filter(|s| !s.is_empty())
            .ok_or_else(|| invalid("missing QR key"))?;
        let q = q.param("key", key).param("platform", "web");
        let body = self.response(epoch, self.client.login_qr_create(&q).await)?;
        let url = body["data"]["qrurl"]
            .as_str()
            .filter(|s| !s.is_empty())
            .ok_or_else(|| invalid("missing QR URL"))?
            .to_owned();
        let mut state = self.current(epoch)?;
        state.qr = Some((key.to_owned(), QrLoginState::WaitingScan));
        Ok(QrChallenge {
            epoch,
            key: key.to_owned(),
            url,
        })
    }
    pub async fn poll_qr_login(&self, challenge: &QrChallenge) -> Result<QrLoginState> {
        let epoch = challenge.epoch;
        {
            let mut state = self.current(epoch)?;
            let phase = state.qr_phase(challenge)?;
            if *phase == QrLoginState::Expired {
                return Ok(phase.clone());
            }
        }
        let response = self
            .client
            .request(
                "/api/login/qrcode/client/login",
                serde_json::json!({"key":challenge.key,"type":3}),
                ncm_api_rs::RequestOption::default(),
            )
            .await;
        let response = {
            let _guard = self.current(epoch)?;
            response.map_err(sdk_error)?
        };
        let code = code(&response.body)?;
        if code == 803 {
            let credentials = Credentials::from_confirmation(&response)?;
            let profile = self.verify(epoch, &credentials).await?;
            self.authorize_qr(challenge, credentials, profile.clone())?;
            return Ok(QrLoginState::Authorized(profile));
        }
        self.update_qr_phase(challenge, code)
    }

    fn update_qr_phase(&self, challenge: &QrChallenge, code: i64) -> Result<QrLoginState> {
        let mut state = self.current(challenge.epoch)?;
        let phase = state.qr_phase(challenge)?;
        *phase = match (code, &*phase) {
            (800, _) | (801 | 802, QrLoginState::Expired) => QrLoginState::Expired,
            (802, _) | (801, QrLoginState::WaitingConfirm) => QrLoginState::WaitingConfirm,
            (801, _) => QrLoginState::WaitingScan,
            _ => return Err(IeyError::Upstream(code)),
        };
        Ok(phase.clone())
    }

    fn authorize_qr(
        &self,
        challenge: &QrChallenge,
        credentials: Credentials,
        profile: UserProfile,
    ) -> Result<()> {
        let mut state = self.current(challenge.epoch)?;
        if !matches!(
            state.qr_phase(challenge)?,
            QrLoginState::WaitingScan | QrLoginState::WaitingConfirm
        ) {
            return Err(IeyError::NoChallenge);
        }
        state.advance()?;
        state.account = Some((credentials, profile));
        Ok(())
    }
}

#[cfg(test)]
#[tokio::test]
async fn library_mutations_use_the_listener_who_started_the_action() {
    let core = IeyCore::new();
    let previous = 7;
    assert!(matches!(
        core.owned_snapshot(previous),
        Err(IeyError::LoginRequired)
    ));
    for user_id in [previous, 8] {
        core.authorize(
            core.session_epoch().unwrap(),
            Credentials {
                cookie: format!("MUSIC_U=test-{user_id}"),
            },
            UserProfile {
                user_id,
                nickname: "test".into(),
                avatar_url: None,
            },
        )
        .unwrap();
        let (epoch, query) = core.owned_snapshot(user_id).unwrap();
        assert_eq!(epoch, core.session_epoch().unwrap());
        assert_eq!(query.cookie, Some(format!("MUSIC_U=test-{user_id}")));
    }

    // These queued writes must be rejected before making any API call.
    for result in [
        core.like_track(previous, 3, true).await,
        core.discard_fm_track(previous, 3, 10).await,
        core.set_playlist_saved(previous, 42, false).await,
    ] {
        assert!(matches!(result, Err(IeyError::StaleSession)));
    }
    assert!(core.liked(3).unwrap().is_none());
}

#[test]
fn a_verified_candidate_cannot_restore_a_logged_out_session() {
    let current = IeyCore::new();
    let candidate = IeyCore::new();
    let epoch = current.session_epoch().unwrap();
    let user = UserProfile {
        user_id: 7,
        nickname: "test".into(),
        avatar_url: None,
    };
    candidate
        .authorize(
            0,
            Credentials {
                cookie: "MUSIC_U=test".into(),
            },
            user.clone(),
        )
        .unwrap();
    current.logout().unwrap();
    assert!(matches!(
        current.adopt_login(epoch, &candidate),
        Err(IeyError::StaleSession)
    ));
    assert!(current.profile().unwrap().is_none());
    assert!(current.credentials().unwrap().is_none());
    let fresh = current.session_epoch().unwrap();
    assert_eq!(current.adopt_login(fresh, &candidate).unwrap(), user);
    assert!(current.adopt_login(fresh, &candidate).is_err());
}
