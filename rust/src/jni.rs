//! JNI adapter: exposes the Rust runtime to the Java shell (`NativeBridge`).
//!
//! Java native declarations map to these `Java_com_be_afk_NativeBridge_*`
//! symbols. Strings cross as UTF-8; the heavy lifting stays in `runtime`.

use crate::runtime;
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jstring};
use jni::JNIEnv;

fn java_str(env: &mut JNIEnv, s: JString) -> Option<String> {
    env.get_string(&s).ok().map(|v| v.to_string_lossy().into_owned())
}

fn to_jstring(env: &mut JNIEnv, s: String) -> jstring {
    env.new_string(s)
        .map(|j| j.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "C" fn Java_com_be_afk_NativeBridge_init(mut env: JNIEnv, _cls: JClass) -> jint {
    let _ = &mut env;
    let _ = runtime::runtime();
    0
}

#[no_mangle]
pub extern "C" fn Java_com_be_afk_NativeBridge_addBot(
    mut env: JNIEnv,
    _cls: JClass,
    config: JString,
) -> jint {
    let Some(json) = java_str(&mut env, config) else { return -1 };
    match serde_json::from_str::<crate::state::BotConfig>(&json) {
        Ok(cfg) => {
            runtime::add_bot(cfg);
            0
        }
        Err(_) => -2,
    }
}

#[no_mangle]
pub extern "C" fn Java_com_be_afk_NativeBridge_start(
    mut env: JNIEnv,
    _cls: JClass,
    name: JString,
) -> jint {
    let Some(name) = java_str(&mut env, name) else { return -1 };
    runtime::start_bot(&name).map(|_| 0).unwrap_or(-3)
}

#[no_mangle]
pub extern "C" fn Java_com_be_afk_NativeBridge_stop(
    mut env: JNIEnv,
    _cls: JClass,
    name: JString,
) -> jint {
    let Some(name) = java_str(&mut env, name) else { return -1 };
    runtime::stop_bot(&name).map(|_| 0).unwrap_or(-4)
}

#[no_mangle]
pub extern "C" fn Java_com_be_afk_NativeBridge_command(
    mut env: JNIEnv,
    _cls: JClass,
    name: JString,
    cmd: JString,
) -> jint {
    let Some(name) = java_str(&mut env, name) else { return -1 };
    let Some(json) = java_str(&mut env, cmd) else { return -1 };
    match serde_json::from_str::<crate::state::Cmd>(&json) {
        Ok(c) => runtime::send_cmd(&name, c).map(|_| 0).unwrap_or(-5),
        Err(_) => -6,
    }
}

/// 设置页「无法被攻击」修复开关（全局，立即作用到已注册/运行中的账号）。
#[no_mangle]
pub extern "C" fn Java_com_be_afk_NativeBridge_setFixAttackable(
    _env: JNIEnv,
    _cls: JClass,
    enabled: jboolean,
) -> jint {
    crate::state::set_fix_attackable_all(enabled != 0);
    0
}

#[no_mangle]
pub extern "C" fn Java_com_be_afk_NativeBridge_snapshot(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    to_jstring(&mut env, runtime::snapshot_json())
}

/// 单个账号的背包轻量快照（背包页高频轮询用）。
#[no_mangle]
pub extern "C" fn Java_com_be_afk_NativeBridge_inventory(
    mut env: JNIEnv,
    _cls: JClass,
    name: JString,
) -> jstring {
    let Some(name) = java_str(&mut env, name) else {
        return std::ptr::null_mut();
    };
    to_jstring(&mut env, runtime::inventory_json(&name))
}

#[no_mangle]
pub extern "C" fn Java_com_be_afk_NativeBridge_setAccountsDir(
    mut env: JNIEnv,
    _cls: JClass,
    dir: JString,
) -> jint {
    let Some(path) = java_str(&mut env, dir) else { return -1 };
    let file = format!("{}/accounts.json", path.trim_end_matches('/'));
    crate::accounts::set_file(&file);
    0
}

/// 日志目录（通常 /sdcard/BotsFile/BotsLog），be_afk.log 落在这里。
#[no_mangle]
pub extern "C" fn Java_com_be_afk_NativeBridge_setLogDir(
    mut env: JNIEnv,
    _cls: JClass,
    dir: JString,
) -> jint {
    let Some(path) = java_str(&mut env, dir) else { return -1 };
    crate::file_log::set_dir(path.trim_end_matches('/'));
    0
}

/// 详细日志开关：true 才开始记录收发数据包并写 be_afk.log。
#[no_mangle]
pub extern "C" fn Java_com_be_afk_NativeBridge_setDetailLog(
    _env: JNIEnv,
    _cls: JClass,
    enabled: jboolean,
) -> jint {
    crate::state::set_detail_enabled(enabled != 0);
    0
}

#[no_mangle]
pub extern "C" fn Java_com_be_afk_NativeBridge_loginStart(
    mut env: JNIEnv,
    _cls: JClass,
) -> jint {
    let _ = &mut env;
    crate::android_log::info("loginStart() called from shell");
    runtime::start_login();
    0
}

#[no_mangle]
pub extern "C" fn Java_com_be_afk_NativeBridge_loginState(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    to_jstring(&mut env, runtime::login_state_json())
}

#[no_mangle]
pub extern "C" fn Java_com_be_afk_NativeBridge_accounts(
    mut env: JNIEnv,
    _cls: JClass,
) -> jstring {
    to_jstring(&mut env, runtime::accounts_json())
}

#[no_mangle]
pub extern "C" fn Java_com_be_afk_NativeBridge_removeAccount(
    mut env: JNIEnv,
    _cls: JClass,
    name: JString,
) -> jint {
    let Some(name) = java_str(&mut env, name) else { return -1 };
    runtime::remove_account(&name);
    0
}

#[no_mangle]
pub extern "C" fn Java_com_be_afk_NativeBridge_restore(
    mut env: JNIEnv,
    _cls: JClass,
) -> jint {
    let _ = &mut env;
    runtime::restore_accounts();
    0
}
