package com.be.afk

/**
 * JNI bridge to the Rust core (libbe_afk.so). Package/function names match the
 * exported JNI symbols `Java_com_be_afk_NativeBridge_*` in the cdylib.
 * Strings cross as UTF-8; the runtime lives on the Rust side.
 */
object NativeBridge {
    init {
        System.loadLibrary("be_afk")
    }

    /** Build the shared tokio runtime. Returns 0 on success. */
    external fun init(): Int

    /** Register a bot from a JSON BotConfig. Returns 0 on success. */
    external fun addBot(configJson: String): Int

    /** Start the named bot. Returns 0 on success. */
    external fun start(name: String): Int

    /** Stop / disconnect the named bot. Returns 0 on success. */
    external fun stop(name: String): Int

    /** Push a JSON Cmd to a running bot. Returns 0 on success. */
    external fun command(name: String, cmdJson: String): Int

    /** 设置页「无法被攻击」修复开关：true = 修复，false = 不修复。 */
    external fun setFixAttackable(enabled: Boolean): Int

    /** JSON array of all bot snapshots. */
    external fun snapshot(): String

    /** 单个账号的轻量背包快照（背包页高频轮询用）；账号不存在返回 "null"。 */
    external fun inventory(name: String): String

    /** Point the native store at the accounts file (app files dir). */
    external fun setAccountsDir(dir: String): Int

    /** 内核日志目录（/sdcard/BotsFile/BotsLog），be_afk.log 写在这里。 */
    external fun setLogDir(dir: String): Int

    /** 详细日志开关（默认关）；开启后才记录收发数据包并写 be_afk.log。 */
    external fun setDetailLog(enabled: Boolean): Int

    /** Begin a Microsoft device-code sign-in (async). */
    external fun loginStart(): Int

    /** Current sign-in state as JSON: {state, uri, code, gamertag, message}. */
    external fun loginState(): String

    /** JSON array of signed-in accounts: [{gamertag, online}]. */
    external fun accounts(): String

    /** Remove an account (session + persisted entry). */
    external fun removeAccount(gamertag: String): Int

    /** Re-login saved accounts silently at startup. */
    external fun restore(): Int
}
