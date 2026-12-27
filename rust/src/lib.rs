//! be-afk native core.
//!
//! - `state`    shared bot/command state
//! - `runtime`  shared tokio runtime, bot lifecycle, command dispatch
//! - `jni`      JNI adapter consumed by the Android Java shell

mod accounts;
mod android_log;
mod auth;
mod bedrock;
mod file_log;
mod item_data;
mod item_names;
mod item_stats;
mod jni;
mod panic_hook;
mod runtime;
mod state;
