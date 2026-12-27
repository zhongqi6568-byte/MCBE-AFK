//! Multi-account store.
//!
//! Each signed-in Minecraft account is one entry: its gamertag, the Microsoft
//! refresh token (the only thing persisted), and an in-memory Session while it
//! stays online. Bots bind to an account by gamertag; accounts can be signed in
//! or removed independently, and a saved account is restored on app start.
//!
//! Only the refresh token is written to disk (mode 0600 on unix), never a
//! password. The MC session/access token are session-scoped and re-derived on
//! restore via `auth::refresh_access`.

use crate::auth::Session;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::sync::{Mutex, OnceLock};

/// One persisted account entry.
#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct SavedAccount {
    pub gamertag: String,
    pub refresh: String,
    #[serde(default = "default_client")]
    pub client_id: String,
}

fn default_client() -> String {
    crate::auth::CLIENT_ID.to_string()
}

/// Read-only snapshot handed to the shell.
#[derive(Clone, Debug, Serialize)]
pub struct AccountView {
    pub gamertag: String,
    pub online: bool,
}

struct Store {
    saved: Vec<SavedAccount>,
    sessions: HashMap<String, Session>,
    file: Option<String>,
}

impl Store {
    fn load(&mut self) {
        let Some(path) = &self.file else { return };
        let Ok(text) = std::fs::read_to_string(path) else { return };
        if let Ok(list) = serde_json::from_str::<Vec<SavedAccount>>(&text) {
            self.saved = list;
        }
    }

    fn persist(&self) {
        let Some(path) = &self.file else { return };
        if self.saved.is_empty() {
            let _ = std::fs::remove_file(path);
            return;
        }
        let Ok(text) = serde_json::to_string_pretty(&self.saved) else { return };
        #[cfg(unix)]
        {
            use std::io::Write;
            use std::os::unix::fs::{OpenOptionsExt, PermissionsExt};
            if let Ok(mut f) = std::fs::OpenOptions::new()
                .write(true)
                .create(true)
                .truncate(true)
                .mode(0o600)
                .open(path)
            {
                let _ = f.write_all(text.as_bytes());
            }
            let _ = std::fs::set_permissions(path, std::fs::Permissions::from_mode(0o600));
        }
        #[cfg(not(unix))]
        {
            let _ = std::fs::write(path, text);
        }
    }
}

static STORE: OnceLock<Mutex<Store>> = OnceLock::new();

fn store() -> &'static Mutex<Store> {
    STORE.get_or_init(|| {
        Mutex::new(Store {
            saved: Vec::new(),
            sessions: HashMap::new(),
            file: None,
        })
    })
}

/// Set the persisted accounts file path (from the Android app's files dir) and
/// load existing entries. Called once at startup.
pub fn set_file(path: &str) {
    let mut s = store().lock().unwrap_or_else(|e| e.into_inner());
    s.file = Some(path.to_string());
    s.load();
}

/// All accounts with their online state, for the shell.
pub fn list() -> Vec<AccountView> {
    let s = store().lock().unwrap_or_else(|e| e.into_inner());
    s.saved
        .iter()
        .map(|a| AccountView {
            gamertag: a.gamertag.clone(),
            online: s.sessions.contains_key(&a.gamertag),
        })
        .collect()
}

/// Look up an online Session by gamertag.
pub fn session(gamertag: &str) -> Option<Session> {
    store().lock().unwrap_or_else(|e| e.into_inner()).sessions.get(gamertag).cloned()
}

/// Insert/refresh a signed-in account and its session. Upserts by gamertag.
pub fn remember(gamertag: &str, refresh: &str, client_id: &str, session: Session) {
    let mut s = store().lock().unwrap_or_else(|e| e.into_inner());
    s.saved.retain(|a| a.gamertag != gamertag);
    s.saved.push(SavedAccount {
        gamertag: gamertag.to_string(),
        refresh: refresh.to_string(),
        client_id: client_id.to_string(),
    });
    s.sessions.insert(gamertag.to_string(), session);
    s.persist();
}

/// Replace just the refresh token after a silent re-login (gamertag keyed).
pub fn update_refresh(gamertag: &str, new_refresh: &str) {
    let mut s = store().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(a) = s.saved.iter_mut().find(|a| a.gamertag == gamertag) {
        a.refresh = new_refresh.to_string();
        s.persist();
    }
}

/// Drop the in-memory Session (account stays saved).
pub fn forget_session(gamertag: &str) {
    store().lock().unwrap_or_else(|e| e.into_inner()).sessions.remove(gamertag);
}

/// Remove the account entirely: session and persisted entry.
pub fn remove(gamertag: &str) {
    let mut s = store().lock().unwrap_or_else(|e| e.into_inner());
    s.saved.retain(|a| a.gamertag != gamertag);
    s.sessions.remove(gamertag);
    s.persist();
}

/// Saved accounts for restore-on-startup.
pub fn saved() -> Vec<SavedAccount> {
    store().lock().unwrap_or_else(|e| e.into_inner()).saved.clone()
}
