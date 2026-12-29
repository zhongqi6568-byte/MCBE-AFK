package com.be.afk

import com.example.couitpl.BotOptions
import com.example.couitpl.Strings

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import com.be.afk.auth.AccountStore
import com.be.afk.auth.AuthAccount
import com.be.afk.auth.ExtractionResult
import com.be.afk.auth.OnlineCredsExtractor
import org.json.JSONObject

/**
 * Single source of truth for the Compose shell.
 *
 * Bot list still polls the Rust native snapshot; sign-in and accounts moved to
 * the Kotlin [AuthManager] / [AccountStore] (MinecraftAuth), so the account
 * side here reads the Kotlin store instead of the Rust bridge.
 */
object BotStore {
    val bots = mutableStateOf<List<BotView>>(emptyList())
    val accounts = mutableStateOf<List<AccountView>>(emptyList())
    val login = mutableStateOf(LoginView())

    /** Kotlin-side signed-in accounts (MinecraftAuth), shown in the account section. */
    val authAccounts = mutableStateOf<List<AuthAccount>>(emptyList())

    fun refreshBots(ctx: Context? = null) = runCatching {
        val list = BotView.parseList(NativeBridge.snapshot())
        bots.value = list
        mirrorNativeLogs()
        ctx?.let { ChatStore.sync(it, list) }
    }.onFailure { FileLog.error("refreshBots failed: ${it.message}") }

    /** 按 gamertag 查内核快照（内核 bot 名 = gamertag）。 */
    fun botByGamertag(gamertag: String): BotView? =
        bots.value.firstOrNull { it.name.equals(gamertag, true) }

    // 已镜像过的内核日志文本，按账号隔离，避免两个账号内容相同互相吞掉/串台。
    private val seenLogs = HashMap<String, HashSet<String>>()
    private val seenDetail = HashMap<String, HashSet<String>>()

    private fun mirrorNativeLogs() {
        for (b in bots.value) {
            val logSeen = seenLogs.getOrPut(b.name) { HashSet() }
            for (line in b.log) {
                if (logSeen.add(line)) {
                    if (line.startsWith("Error") || line.contains("disconnected", true)) {
                        LogStore.error("[${b.name}] $line")
                    } else {
                        LogStore.info("[${b.name}] $line")
                    }
                }
            }
            val detailSeen = seenDetail.getOrPut(b.name) { HashSet() }
            for (line in b.detail) {
                if (detailSeen.add(line)) {
                    LogStore.detail("[${b.name}] $line")
                }
            }
        }
        // 账号被移除后清掉对应去重表
        val alive = bots.value.map { it.name }.toSet()
        seenLogs.keys.retainAll(alive)
        seenDetail.keys.retainAll(alive)
    }
    fun refreshAccounts() = runCatching { accounts.value = AccountView.parseList(NativeBridge.accounts()) }
    fun refreshLogin() = runCatching { login.value = LoginView.parse(NativeBridge.loginState()) }

    fun refreshAuthAccounts(ctx: Context) = runCatching {
        authAccounts.value = AccountStore.list(ctx.applicationContext)
    }

    fun refreshAll(ctx: Context) {
        refreshBots(ctx)
        refreshAuthAccounts(ctx)
    }

    /**
     * 静默刷新指定账号的登录凭证：过期时自动换链并回写 AccountStore，未过期时复用缓存。
     * 调用方应在 IO 线程执行。
     */
    fun refreshCredentials(ctx: Context, account: AuthAccount): ExtractionResult = runCatching {
        FileLog.info("refreshCredentials: ${account.gamertag}")
        val result = OnlineCredsExtractor.fromSerialized(account.serialized, account.gamertag)
        FileLog.info(
            "refreshCredentials online=${result.creds != null} refreshed=${result.refreshed} diag=${result.diag}",
        )
        if (result.creds != null && result.updatedSerialized != null) {
            AccountStore.updateSerialized(ctx.applicationContext, account.id, result.updatedSerialized)
            refreshAuthAccounts(ctx)
        }
        result
    }.getOrElse { t ->
        val m = Strings.credsRefreshException("${t.javaClass.simpleName}: ${t.message}")
        FileLog.error("refreshCredentials failed: ${t.javaClass.name}: ${t.message}")
        LogStore.error(m)
        ExtractionResult(null, m)
    }

    /**
     * Push the account + saved AFK config to the Rust core as a BotConfig.
     * Field names match the Rust `state::BotConfig` (serde).
     */
    fun pushBot(ctx: Context, account: AuthAccount, cfg: AfkConfig) = runCatching {
        FileLog.info("pushBot: ${account.gamertag} host=${cfg.host}:${cfg.port} protocol=${cfg.protocol}")
        val result = refreshCredentials(ctx, account)
        FileLog.info("pushBot creds online=${result.creds != null} diag=${result.diag ?: "-"}")
        val json = JSONObject().apply {
            put("name", account.gamertag)
            put("edition", "Bedrock")
            put("host", cfg.host)
            put("port", cfg.port)
            put("use_account", true)
            put("account", account.id)
            put("protocol", cfg.protocol)
            put("reconnect_min", cfg.reconnectMin)
            put("reconnect_max", cfg.reconnectMax)
            // 设置页开关「无法被攻击」开启(=true)时不修复；关闭时传 true 启用修复。
            put("fix_attackable", !BotOptions.unattackable.value)
            put("diag", result.diag)
            result.creds?.let { creds ->
                put("auth", JSONObject().apply {
                    put("priv_scalar", creds.privB64)
                    put("mp_token", creds.mpToken)
                    put("mojang_jwt", creds.mojangJwt)
                    put("identity_jwt", creds.identityJwt)
                    put("xuid", creds.xuid)
                    put("name", creds.name)
                })
            }
        }.toString()
        val rc = NativeBridge.addBot(json)
        FileLog.info("addBot rc=$rc")
    }.onFailure {
        FileLog.error("pushBot failed: ${it.javaClass.name}: ${it.message}")
        it.stackTrace.take(20).forEach { f -> FileLog.error("  $f") }
    }

    /** Start the named bot on the native runtime. */
    fun startBot(account: AuthAccount): Int = runCatching {
        FileLog.info("startBot: ${account.gamertag}")
        val rc = NativeBridge.start(account.gamertag)
        FileLog.info("startBot rc=$rc")
        rc
    }.onFailure {
        FileLog.error("startBot failed: ${it.javaClass.name}: ${it.message}")
        it.stackTrace.take(20).forEach { f -> FileLog.error("  $f") }
    }.getOrDefault(-1)

    /** Stop / disconnect the named bot on the native runtime. */
    fun stopBot(account: AuthAccount): Int = runCatching {
        FileLog.info("stopBot: ${account.gamertag}")
        val rc = NativeBridge.stop(account.gamertag)
        FileLog.info("stopBot rc=$rc")
        rc
    }.onFailure {
        FileLog.error("stopBot failed: ${it.javaClass.name}: ${it.message}")
    }.getOrDefault(-1)
}
