package com.be.afk

import android.content.Context
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import com.google.gson.Gson
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 单个账号的挂机配置。每个账号独立一份，互不串联；默认值为常用挂机参数。
 *
 * @param host          服务器地址，默认 127.0.0.1
 * @param port          端口，默认 19132
 * @param reconnectMin  掉线后多久重连的区间下限（秒），区间内随机取
 * @param reconnectMax  掉线后多久重连的区间上限（秒）
 * @param joinDelay     全部上线时，每个号之间的间隔（秒），避免服务器重启一窝蜂冲上去
 * @param protocol      BE 协议包号（对应所选 MC 版本），默认最新 1.26.70 / 2259
 */
data class AfkConfig(
    val host: String = "127.0.0.1",
    val port: Int = 19132,
    val reconnectMin: Int = 10,
    val reconnectMax: Int = 30,
    val joinDelay: Int = 5,
    val protocol: Int = ProtocolVersions.DEFAULT_PROTOCOL,
)

/**
 * 一个可选的 BE 协议包：展示用 MC 版本号，握手机制用协议号。
 * 覆盖 1.21.0 ~ 1.21.130 与 1.26.0 ~ 1.26.70 全部正式版（协议号对齐本地 bedrock-rs 版本定义）。
 */
data class ProtocolVersion(val version: String, val protocol: Int)

object ProtocolVersions {
    /** 默认连最新正式版 1.26.70。 */
    const val DEFAULT_PROTOCOL = 2259

    /** 1.21.x + 1.26.x 正式版 → 协议号，按版本号升序。 */
    val all: List<ProtocolVersion> = listOf(
        // ===== 1.21 全系（协议 685 ~ 898）=====
        ProtocolVersion("1.21.0", 685),
        ProtocolVersion("1.21.1", 685),
        ProtocolVersion("1.21.2", 686),
        ProtocolVersion("1.21.3", 686),
        ProtocolVersion("1.21.20", 712),
        ProtocolVersion("1.21.30", 729),
        ProtocolVersion("1.21.40", 748),
        ProtocolVersion("1.21.50", 766),
        ProtocolVersion("1.21.60", 776),
        ProtocolVersion("1.21.70", 786),
        ProtocolVersion("1.21.80", 800),
        ProtocolVersion("1.21.90", 818),
        ProtocolVersion("1.21.93", 819),
        ProtocolVersion("1.21.100", 827),
        ProtocolVersion("1.21.111", 844),
        ProtocolVersion("1.21.120", 859),
        ProtocolVersion("1.21.130", 898),
        // ===== 1.26 全系（协议 924 ~ 2259）=====
        ProtocolVersion("1.26.0", 924),
        ProtocolVersion("1.26.10", 944),
        ProtocolVersion("1.26.20", 975),
        ProtocolVersion("1.26.30", 1001),
        ProtocolVersion("1.26.40", 2168),
        ProtocolVersion("1.26.44", 2168),
        ProtocolVersion("1.26.45", 2169),
        ProtocolVersion("1.26.50", 2193),
        ProtocolVersion("1.26.60", 2225),
        ProtocolVersion("1.26.70", 2259),
    )

    /** 下拉选项文案：版本号 + 协议号，便于和服务器版本对应。 */
    val labels: List<String> get() = all.map { "${it.version}（协议 ${it.protocol}）" }

    /** 按协议号找下标，找不到回退默认最新版。 */
    fun indexOf(protocol: Int): Int {
        val idx = all.indexOfFirst { it.protocol == protocol }
        return if (idx >= 0) idx else all.indexOfFirst { it.protocol == DEFAULT_PROTOCOL }
    }

    /** 取协议号对应的版本号文案；找不到回退默认。 */
    fun labelOf(protocol: Int): String = all.firstOrNull { it.protocol == protocol }?.version
        ?: "1.26.70"
}

/**
 * 按账号 id 持久化的挂机配置。文件放在 filesDir/afk/<accountId>.json。
 */
object AfkConfigStore {
    private val gson = Gson()

    private fun dir(ctx: Context): File {
        val d = File(ctx.filesDir, "afk")
        if (!d.exists()) d.mkdirs()
        return d
    }

    private fun file(ctx: Context, accountId: String): File = File(dir(ctx), "$accountId.json")

    fun get(ctx: Context, accountId: String): AfkConfig {
        val f = file(ctx, accountId)
        if (!f.exists()) return AfkConfig()
        return try {
            gson.fromJson(f.readText(), AfkConfig::class.java) ?: AfkConfig()
        } catch (_: Throwable) {
            AfkConfig()
        }
    }

    fun save(ctx: Context, accountId: String, cfg: AfkConfig) {
        file(ctx, accountId).writeText(gson.toJson(cfg))
    }

    fun remove(ctx: Context, accountId: String) {
        runCatching { file(ctx, accountId).delete() }
    }
}

/**
 * 单个账号的运行时状态（由内核/服务回写）。
 */
data class AfkRuntimeState(
    val status: String = "offline",   // offline / connecting / online
    val startedAt: Long = 0L,        // 上线时间戳，0 = 未上线
) {
    val online: Boolean get() = status.equals("online", true)
}

object AfkRuntime {
    private const val OFFLINE = "offline"

    val states = mutableStateOf<Map<String, AfkRuntimeState>>(emptyMap())

    /** 每秒自增的时钟；读取它即可让在线时长文本每秒刷新。 */
    val tick = mutableLongStateOf(0L)

    fun stateOf(accountId: String): AfkRuntimeState =
        states.value[accountId] ?: AfkRuntimeState()

    fun setOnline(accountId: String, online: Boolean) {
        val cur = stateOf(accountId)
        val next = if (online) {
            AfkRuntimeState(status = "online", startedAt = System.currentTimeMillis())
        } else {
            AfkRuntimeState(status = OFFLINE, startedAt = 0L)
        }
        states.value = states.value + (accountId to next)
    }

    /** 在线时长文本，未上线返回 —；格式 HH:mm:ss（超过一小时也按 时:分:秒）。 */
    fun uptimeText(startedAtMs: Long): String {
        if (startedAtMs <= 0L) return "—"
        val ms = System.currentTimeMillis() - startedAtMs
        if (ms < 0) return "00:00:00"
        val h = TimeUnit.MILLISECONDS.toHours(ms)
        val m = TimeUnit.MILLISECONDS.toMinutes(ms) % 60
        val s = TimeUnit.MILLISECONDS.toSeconds(ms) % 60
        return String.format(Locale.ROOT, "%02d:%02d:%02d", h, m, s)
    }

    /** 状态展示文本与颜色由 UI 层按 status 取；这里给中文文案。 */
    fun statusText(status: String): String = when (status.lowercase()) {
        "online" -> "在线"
        "connecting" -> "连接中"
        else -> "离线"
    }
}
