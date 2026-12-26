//! Microsoft / Xbox login chain for Bedrock (Android headless bot).
//!
//! No third-party login library: plain HTTP + P-256
//! signatures. The app never sees the user's password; only tokens are kept.
//!
//! Flow:
//!   1. Microsoft device-code sign-in (Minecraft Android app client id)
//!   2. Xbox device token (signed with our own P-256 key)
//!   3. Xbox SISU -> user and title token
//!   4. XSTS for PlayFab -> PlayFab login -> SessionTicket
//!   5. Minecraft session/start -> MCToken
//!   6. Per connection: multiplayer/session/start with the bot key -> signed token

use base64::Engine as _;
use base64::engine::general_purpose::{STANDARD, URL_SAFE_NO_PAD};
use p256::ecdsa::{Signature, SigningKey, signature::hazmat::PrehashSigner};
use serde_json::{Value, json};
use sha2::{Digest, Sha256};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

/// Minecraft Android app client id.
pub const CLIENT_ID: &str = "0000000048183522";
const SCOPE: &str = "service::user.auth.xboxlive.com::MBI_SSL";
const USER_AGENT: &str = "XAL Android 2025.04.20250326.000";
const DISCOVERY: &str = "https://client.discovery.minecraft-services.net";
const PLAYFAB_RP: &str = "http://playfab.xboxlive.com/";

/// What a signed-in account holds for later connections. Persisted by the
/// account store; the refresh token is what re-establishes a Session later.
#[derive(Clone, Debug)]
pub struct Session {
    pub gamertag: String,
    service_uri: String,
    mc_token: String,
}

impl Session {
    pub fn gamertag(&self) -> &str {
        &self.gamertag
    }
    pub fn service_uri(&self) -> &str {
        &self.service_uri
    }
    pub fn mc_token(&self) -> &str {
        &self.mc_token
    }
}

/// Device-code info shown in the UI: the link and short code the user opens.
#[derive(Clone, Debug)]
pub struct LinkCode {
    pub uri: String,
    pub code: String,
    client_id: String,
    device_code: String,
    interval: u64,
    expires_in: u64,
}

impl LinkCode {
    pub fn uri(&self) -> &str {
        &self.uri
    }
    pub fn code(&self) -> &str {
        &self.code
    }
}

type Res<T> = Result<T, String>;

fn http() -> Res<reqwest::Client> {
    reqwest::Client::builder()
        .user_agent(USER_AGENT)
        .timeout(Duration::from_secs(20))
        .build()
        .map_err(|e| e.to_string())
}

/// Step 1a: ask Microsoft for a device code.
pub async fn request_code(client_id: &str) -> Res<LinkCode> {
    crate::android_log::info("request_code: POST login.live.com/oauth20_connect.srf");
    let v: Value = http()?
        .post("https://login.live.com/oauth20_connect.srf")
        .form(&[("client_id", client_id), ("scope", SCOPE), ("response_type", "device_code")])
        .send()
        .await
        .map_err(|e| {
            crate::android_log::error(&format!("request_code send failed: {e}"));
            format!("Cannot reach Microsoft: {e}")
        })?
        .json()
        .await
        .map_err(|e| {
            crate::android_log::error(&format!("request_code parse failed: {e}"));
            format!("Unreadable answer from Microsoft: {e}")
        })?;
    crate::android_log::info("request_code: received device-code response");
    Ok(LinkCode {
        client_id: client_id.to_string(),
        uri: s(&v, "verification_uri")?,
        code: s(&v, "user_code")?,
        device_code: s(&v, "device_code")?,
        interval: v["interval"].as_u64().unwrap_or(5),
        expires_in: v["expires_in"].as_u64().unwrap_or(900),
    })
}

/// Step 1b: poll until the user finishes signing in. Returns the refresh token.
pub async fn wait_for_login(link: LinkCode) -> Res<String> {
    let client = http()?;
    let deadline = Instant::now() + Duration::from_secs(link.expires_in);
    let (access, refresh) = loop {
        if Instant::now() > deadline {
            return Err("Sign-in timed out, please try again".into());
        }
        tokio::time::sleep(Duration::from_secs(link.interval.max(2))).await;
        let v: Value = client
            .post("https://login.live.com/oauth20_token.srf")
            .form(&[
                ("client_id", link.client_id.as_str()),
                ("device_code", link.device_code.as_str()),
                ("grant_type", "urn:ietf:params:oauth:grant-type:device_code"),
            ])
            .send()
            .await
            .map_err(|e| e.to_string())?
            .json()
            .await
            .map_err(|e| e.to_string())?;
        if let Some(t) = v["access_token"].as_str() {
            break (t.to_string(), v["refresh_token"].as_str().unwrap_or_default().to_string());
        }
        match v["error"].as_str() {
            Some("authorization_pending") | Some("slow_down") | None => continue,
            Some(e) => return Err(format!("Microsoft sign-in cancelled: {e}")),
        }
    };
    let _ = access;
    if refresh.is_empty() {
        return Err("Microsoft returned no refresh token".into());
    }
    Ok(refresh)
}

/// Exchange a stored Microsoft refresh token for a fresh access token.
/// Returns (access_token, new_refresh_token). The new refresh token replaces the
/// stored one so the account keeps staying signed in.
pub async fn refresh_access(client_id: &str, refresh: &str) -> Res<(String, String)> {
    let v: Value = http()?
        .post("https://login.live.com/oauth20_token.srf")
        .form(&[
            ("client_id", client_id),
            ("grant_type", "refresh_token"),
            ("refresh_token", refresh),
            ("scope", SCOPE),
        ])
        .send()
        .await
        .map_err(|e| format!("Cannot reach Microsoft: {e}"))?
        .json()
        .await
        .map_err(|e| format!("Unreadable answer from Microsoft: {e}"))?;
    let access = s(&v, "access_token")?;
    let new_refresh = v["refresh_token"].as_str().unwrap_or(refresh).to_string();
    Ok((access, new_refresh))
}

/// Steps 2 to 5, exchanging a Microsoft access/refresh token for a Minecraft
/// Session. `game_version` and `protocol` are reported to the MC services.
pub async fn with_access(access: &str, game_version: &str, protocol: i32) -> Res<Session> {
    let client = &http()?;
    let key = new_p256_key()?;

    // 2: device token
    let device_body = json!({
        "RelyingParty": "http://auth.xboxlive.com",
        "TokenType": "JWT",
        "Properties": {
            "AuthMethod": "ProofOfPossession",
            "Id": format!("{{{}}}", uuid::Uuid::new_v4()),
            "DeviceType": "Android",
            "Version": "13",
            "ProofKey": proof_key(&key),
        }
    });
    let device = signed_post(&client, &key, "https://device.auth.xboxlive.com/device/authenticate", &device_body, None)
        .await
        .map_err(|e| format!("Xbox device: {e}"))?;
    let device_token = s(&device, "Token")?;

    // 3: SISU
    let sisu_body = json!({
        "AccessToken": format!("t={access}"),
        "AppId": CLIENT_ID,
        "DeviceToken": device_token,
        "ProofKey": proof_key(&key),
        "RelyingParty": "http://xboxlive.com",
        "Sandbox": "RETAIL",
        "SiteName": "user.auth.xboxlive.com",
        "UseModernGamertag": true,
    });
    let sisu = signed_post(&client, &key, "https://sisu.xboxlive.com/authorize", &sisu_body, None)
        .await
        .map_err(|e| format!("Xbox sign-in: {e}"))?;
    let user_token = s(&sisu["UserToken"], "Token")?;
    let title_token = s(&sisu["TitleToken"], "Token")?;
    let gamertag = sisu["AuthorizationToken"]["DisplayClaims"]["xui"]
        .as_array()
        .and_then(|a| a.first())
        .and_then(|e| e["gtg"].as_str())
        .unwrap_or("Xbox")
        .to_string();

    // 4: XSTS for PlayFab
    let xsts_body = json!({
        "RelyingParty": PLAYFAB_RP,
        "TokenType": "JWT",
        "Properties": {
            "SandboxId": "RETAIL",
            "DeviceToken": device_token,
            "TitleToken": title_token,
            "UserTokens": [user_token],
        }
    });
    let xsts = signed_post(&client, &key, "https://xsts.auth.xboxlive.com/xsts/authorize", &xsts_body, Some("1"))
        .await
        .map_err(|e| format!("Xbox authorization: {e} (multiplayer allowed? Minecraft owned?)"))?;
    let uhs = xsts["DisplayClaims"]["xui"]
        .as_array()
        .and_then(|a| a.first())
        .and_then(|e| e["uhs"].as_str())
        .ok_or("Xbox answer without uhs")?
        .to_string();
    let xbl = format!("XBL3.0 x={uhs};{}", s(&xsts, "Token")?);

    // discover service addresses
    let disc: Value = client
        .get(format!("{DISCOVERY}/api/v1.0/discovery/MinecraftPE/builds/{game_version}"))
        .send()
        .await
        .map_err(|e| format!("Minecraft services: {e}"))?
        .json()
        .await
        .map_err(|e| format!("Minecraft services: {e}"))?;
    let prod = &disc["result"]["serviceEnvironments"]["auth"]["prod"];
    let service_uri = s(prod, "serviceUri")?.trim_end_matches('/').to_string();
    let title = prod["playfabTitleId"]
        .as_str()
        .or_else(|| prod["playFabTitleId"].as_str())
        .ok_or("PlayFab title not found")?
        .to_string();

    // PlayFab login
    let pf: Value = client
        .post(format!("https://{}.playfabapi.com/Client/LoginWithXbox", title.to_ascii_lowercase()))
        .json(&json!({ "TitleId": title, "CreateAccount": true, "XboxToken": xbl }))
        .send()
        .await
        .map_err(|e| format!("PlayFab: {e}"))?
        .json()
        .await
        .map_err(|e| format!("PlayFab: {e}"))?;
    let ticket = s(&pf["data"], "SessionTicket").map_err(|_| format!("PlayFab refused: {}", pf["errorMessage"]))?;

    // 5: Minecraft session
    let start = json!({
        "device": {
            "applicationType": "MinecraftPE",
            "capabilities": [],
            "gameVersion": game_version,
            "id": uuid::Uuid::new_v4().to_string(),
            "memory": (16u64 << 30).to_string(),
            "hardwareMemoryTier": 5,
            "networkProtocolVersion": protocol,
            "platform": "Android",
            "playFabTitleId": title,
            "storePlatform": "google.play",
            "type": "Android",
        },
        "user": {
            "languageCode": "zh-CN",
            "language": "zh",
            "regionCode": "CN",
            "token": ticket,
            "tokenType": "PlayFab",
        }
    });
    let st: Value = client
        .post(format!("{}/api/v1.0/session/start", service_uri))
        .json(&start)
        .send()
        .await
        .map_err(|e| format!("Minecraft session: {e}"))?
        .json()
        .await
        .map_err(|e| format!("Minecraft session: {e}"))?;
    let mc_token = s(&st["result"], "authorizationHeader")?;

    Ok(Session { gamertag, service_uri, mc_token })
}

/// Step 6: token bound to this connection's bot public key.
/// `public_key_b64` = base64 of the bot's DER-encoded P-384 key.
pub async fn multiplayer_token(session: &Session, public_key_b64: &str) -> Res<String> {
    let v: Value = http()?
        .post(format!("{}/api/v1.0/multiplayer/session/start", session.service_uri))
        .header("authorization", &session.mc_token)
        .json(&json!({ "publicKey": public_key_b64 }))
        .send()
        .await
        .map_err(|e| format!("Multiplayer token: {e}"))?
        .json()
        .await
        .map_err(|e| e.to_string())?;
    s(&v["result"], "signedToken")
}

// ---------- helpers ----------

fn s(v: &Value, key: &str) -> Res<String> {
    v[key]
        .as_str()
        .filter(|x| !x.is_empty())
        .map(str::to_string)
        .ok_or_else(|| format!("Field “{key}” missing in the answer"))
}

fn new_p256_key() -> Res<SigningKey> {
    for _ in 0..8 {
        let mut bytes = [0u8; 32];
        bytes[..16].copy_from_slice(uuid::Uuid::new_v4().as_bytes());
        bytes[16..].copy_from_slice(uuid::Uuid::new_v4().as_bytes());
        if let Ok(k) = SigningKey::from_slice(&bytes) {
            return Ok(k);
        }
    }
    Err("Generating a key failed".into())
}

fn proof_key(key: &SigningKey) -> Value {
    let point = key.verifying_key().to_sec1_point(false);
    let b = point.as_bytes();
    json!({
        "kty": "EC", "crv": "P-256", "alg": "ES256", "use": "sig",
        "x": URL_SAFE_NO_PAD.encode(&b[1..33]),
        "y": URL_SAFE_NO_PAD.encode(&b[33..65]),
    })
}

/// Windows FILETIME (100 ns steps since 1601).
fn filetime() -> u64 {
    let unix = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default();
    (unix.as_secs() + 11_644_473_600) * 10_000_000 + u64::from(unix.subsec_nanos() / 100)
}

/// Xbox signature (version 1) over method, path, authorization and body.
fn signature(key: &SigningKey, path: &str, body: &[u8]) -> Res<String> {
    let ts = filetime();
    let mut h = Sha256::new();
    h.update(1u32.to_be_bytes());
    h.update([0]);
    h.update(ts.to_be_bytes());
    h.update([0]);
    h.update(b"POST");
    h.update([0]);
    h.update(path.as_bytes());
    h.update([0]);
    h.update([0]);
    h.update(body);
    h.update([0]);
    let digest = h.finalize();
    let sig: Signature = key.sign_prehash(&digest).map_err(|_| "Signing failed".to_string())?;
    let mut out = Vec::with_capacity(76);
    out.extend_from_slice(&1u32.to_be_bytes());
    out.extend_from_slice(&ts.to_be_bytes());
    out.extend_from_slice(&sig.to_bytes());
    Ok(STANDARD.encode(out))
}

async fn signed_post(
    client: &reqwest::Client,
    key: &SigningKey,
    url: &str,
    body: &Value,
    contract: Option<&str>,
) -> Res<Value> {
    let bytes = serde_json::to_vec(body).map_err(|e| e.to_string())?;
    let path = reqwest::Url::parse(url).map_err(|e| e.to_string())?.path().to_string();
    let mut req = client
        .post(url)
        .header("content-type", "application/json")
        .header("signature", signature(key, &path, &bytes)?)
        .body(bytes);
    if let Some(c) = contract {
        req = req.header("x-xbl-contract-version", c);
    }
    let resp = req.send().await.map_err(|e| e.to_string())?;
    let status = resp.status();
    let text = resp.text().await.map_err(|e| e.to_string())?;
    if !status.is_success() {
        let x_err = serde_json::from_str::<Value>(&text)
            .ok()
            .and_then(|v| v["XErr"].as_u64())
            .map(|c| format!(" (XErr {c})"))
            .unwrap_or_default();
        return Err(format!("HTTP {status}{x_err}"));
    }
    serde_json::from_str(&text).map_err(|e| e.to_string())
}
