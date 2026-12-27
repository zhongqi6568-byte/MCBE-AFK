//! File-backed diagnostic log.
//!
//! The in-memory `state::log` queue dies with the process on a native abort, and
//! logcat capture can miss the app's own early lines. This mirrors every core
//! log line to a plain file under the app files dir, so after a crash the last
//! steps before the abort survive and can be retrieved with Termux/root.

use std::io::Write;
use std::sync::RwLock;

static DIR: RwLock<Option<String>> = RwLock::new(None);

/// 日志目录（/sdcard/BotsFile/BotsLog）。授权后允许覆盖：首次启动通常还没拿到
/// 「所有文件访问」权限，只能先落到私有目录，授权回来要能切到 sdcard。
pub fn set_dir(dir: &str) {
    if let Ok(mut slot) = DIR.write() {
        *slot = Some(dir.trim_end_matches('/').to_string());
    }
}

fn file_path() -> Option<String> {
    DIR.read()
        .ok()
        .and_then(|d| d.as_ref().map(|d| format!("{d}/be_afk.log")))
}

/// Append one timestamped line to the on-disk log. Never panics on write failure.
pub fn append(name: &str, line: &str) {
    let Some(path) = file_path() else { return };
    let f = std::fs::OpenOptions::new()
        .append(true)
        .create(true)
        .open(&path);
    let Ok(mut f) = f else { return };
    let _ = writeln!(f, "[{}] {}: {}", now_hms(), name, line);
}

/// Local timezone offset for log timestamps: devices here run at UTC+8.
/// The old code took `secs % 86400` straight from the Unix epoch (UTC), so the
/// written times were 8 hours behind the real clock.
const LOCAL_OFFSET_SECS: u64 = 8 * 3600;

/// HH:MM:SS in local (UTC+8) time.
pub fn now_hms() -> String {
    let secs = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);
    let s = (secs + LOCAL_OFFSET_SECS) % 86400;
    format!("{:02}:{:02}:{:02}", s / 3600, (s / 60) % 60, s % 60)
}
