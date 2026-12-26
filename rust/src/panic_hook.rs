//! Global panic hook.
//!
//! A Rust panic inside a tokio worker used to abort the whole process with
//! SIGABRT and left no text in logcat (Android stderr is not captured). This
//! hook mirrors the panic location and payload to logcat under tag `be_afk`
//! so a native crash can be pinpointed from a logcat capture instead of guessing
//! from stripped offsets.

use std::sync::OnceLock;

fn panic_payload_str(info: &std::panic::PanicHookInfo<'_>) -> String {
    if let Some(s) = info.payload().downcast_ref::<&str>() {
        (*s).to_string()
    } else if let Some(s) = info.payload().downcast_ref::<String>() {
        s.clone()
    } else {
        "<non-string panic payload>".to_string()
    }
}

/// Install the hook once. Safe to call repeatedly; the second call is a no-op.
pub fn install() {
    static DONE: OnceLock<()> = OnceLock::new();
    DONE.get_or_init(|| {
        std::panic::set_hook(Box::new(|info| {
            let loc = info
                .location()
                .map(|l| l.to_string())
                .unwrap_or_else(|| "<unknown location>".to_string());
            let msg = panic_payload_str(info);
            crate::android_log::error(&format!("PANIC at {loc}: {msg}"));
            crate::file_log::append("-", &format!("PANIC at {loc}: {msg}"));
            // Full capture so the on-disk log keeps the native backtrace even when
            // logcat is missed. Frames are addresses; the symbolized names can be
            // recovered later with the non-stripped build + addr2line.
            let bt = std::backtrace::Backtrace::force_capture();
            for line in format!("{bt}").lines() {
                crate::file_log::append("-", line.trim_end());
            }
        }));
    });
}
