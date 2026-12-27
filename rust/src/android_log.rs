//! Minimal Android logcat bridge. No logging crate: calls liblog directly so
//! the native core's progress shows up in logcat under the tag `be_afk`.
//!
//! Without this, a stalled login/request leaves no trace on the device.

use std::ffi::CString;

#[link(name = "log")]
extern "C" {
    fn __android_log_print(prio: i32, tag: *const u8, fmt: *const u8, ...) -> i32;
}

const TAG: &[u8] = b"be_afk\0";
const LEVEL_DEBUG: i32 = 3;
const LEVEL_INFO: i32 = 4;
const LEVEL_WARN: i32 = 5;
const LEVEL_ERROR: i32 = 6;

fn emit(level: i32, msg: &str) {
    let c = match CString::new(msg) {
        Ok(v) => v,
        Err(_) => return,
    };
    // SAFETY: CStrings are NUL-terminated; tag/format are static byte strings.
    unsafe {
        __android_log_print(
            level,
            TAG.as_ptr(),
            b"%s\0".as_ptr(),
            c.as_ptr(),
        );
    }
}

pub fn debug(msg: &str) { emit(LEVEL_DEBUG, msg) }
pub fn info(msg: &str) { emit(LEVEL_INFO, msg) }
pub fn warn(msg: &str) { emit(LEVEL_WARN, msg) }
pub fn error(msg: &str) { emit(LEVEL_ERROR, msg) }
