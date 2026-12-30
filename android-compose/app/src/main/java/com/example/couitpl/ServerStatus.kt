package com.example.couitpl

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/** 服务器状态查询结果；online == null 表示还没查到 */
data class ServerPingState(
    val online: Boolean? = null,
    val motdLines: List<String> = emptyList(),
    val version: String? = null,
    val protocol: Int? = null,
    val playersOnline: Int? = null,
    val playersMax: Int? = null,
    val gamemode: String? = null,
    val edition: String? = null,
    val levelName: String? = null,
    val serverId: String? = null,
    val latencyMs: Long? = null,
)

/** 信息页「服务器状态」卡片里手动添加的服务器地址（持久化到 SharedPreferences） */
object ServerStore {
    private const val NAME = "servers"
    private const val KEY = "list"
    val servers = mutableStateOf<List<String>>(emptyList())

    private fun sp(ctx: Context) = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        servers.value = sp(ctx).getString(KEY, "")
            .orEmpty()
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }

    fun add(ctx: Context, address: String) {
        if (servers.value.contains(address)) return
        servers.value = servers.value + address
        sp(ctx).edit().putString(KEY, servers.value.joinToString("\n")).apply()
    }

    fun remove(ctx: Context, address: String) {
        if (!servers.value.contains(address)) return
        servers.value = servers.value.filter { it != address }
        sp(ctx).edit().putString(KEY, servers.value.joinToString("\n")).apply()
    }

    /** 校验并规范化 host:port；非法返回 null */
    fun normalize(input: String): String? {
        val s = input.trim()
        val i = s.lastIndexOf(':')
        if (i <= 0) return null
        val host = s.substring(0, i).trim()
        val port = s.substring(i + 1).trim().toIntOrNull() ?: return null
        if (host.isEmpty() || host.any { it.isWhitespace() } || port !in 1..65535) return null
        return "$host:$port"
    }
}

private val RAKNET_MAGIC = byteArrayOf(
    0x00, 0xff.toByte(), 0xff.toByte(), 0x00, 0xfe.toByte(), 0xfe.toByte(), 0xfe.toByte(), 0xfe.toByte(),
    0xfd.toByte(), 0xfd.toByte(), 0xfd.toByte(), 0xfd.toByte(), 0x12, 0x34, 0x56, 0x78,
)

/**
 * 仅做 RakNet Unconnected Ping 查询服务器状态（不登录、不入服），
 * 读取 MOTD / 版本 / 协议 / 人数 / 模式 / 世界 / 延迟等 ping 返回的信息。
 */
private fun pingOne(address: String, timeoutMs: Int): ServerPingState {
    val i = address.lastIndexOf(':')
    if (i <= 0) return ServerPingState(online = false)
    val host = address.substring(0, i)
    val port = address.substring(i + 1).toIntOrNull() ?: return ServerPingState(online = false)
    return runCatching {
        DatagramSocket().use { sock ->
            sock.soTimeout = timeoutMs
            val ping = ByteBuffer.allocate(33).order(ByteOrder.BIG_ENDIAN)
                .put(0x01)
                .putLong(System.currentTimeMillis())
                .put(RAKNET_MAGIC)
                .putLong(Random.nextLong())
                .array()
            val t0 = System.nanoTime()
            sock.send(DatagramPacket(ping, ping.size, InetAddress.getByName(host), port))
            val buf = ByteArray(4096)
            val resp = DatagramPacket(buf, buf.size)
            sock.receive(resp)
            val latency = (System.nanoTime() - t0) / 1_000_000
            val st = parsePong(buf, resp.length)
            if (st == null || st.online != true) return@use ServerPingState(online = false)
            val filled = if (st.protocol == null || st.playersOnline == null || st.playersMax == null) {
                mergeExtra(st, httpProbe(host, port, 500))
            } else st
            filled.copy(latencyMs = latency)
        }
    }.getOrNull() ?: ServerPingState(online = false)
}

/** 服务器状态查询补充：只读 GET /v1/join（仅查询，不登录、不发 Token） */
private fun httpProbe(host: String, port: Int, timeoutMs: Int): ServerPingState? {
    for (scheme in listOf("https", "http")) {
        try {
            val conn = (URL("$scheme://$host:$port/v1/join").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                continue
            }
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            conn.disconnect()
            if (text.isBlank()) continue
            val obj = runCatching { JSONObject(text) }.getOrNull() ?: continue
            val players = obj.optJSONObject("players")
            val probed = ServerPingState(
                online = true,
                version = anyStr(obj, "version"),
                protocol = anyInt(obj, "protocol"),
                playersOnline = anyInt(players, "online", "playersOnline")
                    ?: anyInt(obj, "playersOnline", "online"),
                playersMax = anyInt(players, "max", "playersMax")
                    ?: anyInt(obj, "playersMax", "max"),
                gamemode = anyStr(obj, "gamemode"),
                edition = anyStr(obj, "edition"),
                levelName = anyStr(obj, "levelName", "worldName"),
                serverId = anyStr(obj, "serverId"),
            )
            if (probed.protocol != null || probed.playersOnline != null || probed.playersMax != null ||
                probed.version != null || probed.gamemode != null
            ) return probed
        } catch (_: Throwable) {
            // 尝试下一个协议/直接返回已有 Ping 数据
        }
    }
    return null
}

private fun mergeExtra(st: ServerPingState, extra: ServerPingState?): ServerPingState {
    if (extra == null) return st
    return st.copy(
        motdLines = st.motdLines.ifEmpty { extra.motdLines },
        version = st.version ?: extra.version,
        protocol = st.protocol ?: extra.protocol
            ?: protocolForVersion(st.version ?: extra.version ?: ""),
        playersOnline = st.playersOnline ?: extra.playersOnline,
        playersMax = st.playersMax ?: extra.playersMax,
        gamemode = st.gamemode ?: extra.gamemode,
        edition = st.edition ?: extra.edition,
        levelName = st.levelName ?: extra.levelName,
        serverId = st.serverId ?: extra.serverId,
    )
}

private fun parsePong(data: ByteArray, len: Int): ServerPingState? {
    if (len < 35 || data[0] != 0x1c.toByte()) return null
    val payload = String(data, 35, len - 35, Charsets.UTF_8).trim('\u0000', '\r', '\n', ' ')
    // 标准 Bedrock Unconnected Pong 是分号分隔字符串：
    // MCPE;MOTD1;protocol;version;online;max;serverId;MOTD2;gamemode;gamemodeId;port4;port6
    if (!payload.startsWith("{")) {
        parseSemicolonPong(payload)?.let { return it }
    }
    // 少数自定义服务端会返回 JSON：定位 { ... } 后解析
    var start = -1
    var end = -1
    for (i in 0 until payload.length) {
        if (payload[i] == '{') { start = i; break }
    }
    if (start < 0) return ServerPingState(online = true)
    for (i in payload.length - 1 downTo start) {
        if (payload[i] == '}') { end = i; break }
    }
    if (end < start) return ServerPingState(online = true)
    val json = payload.substring(start, end + 1)
    val obj = runCatching { JSONObject(json) }.getOrNull()
    val base = if (obj != null) fromJsonObj(obj) else salvageJson(json)
    // 无论 JSONObject 是否成功，正则兜底补全缺失字段（部分服务端字段类型/转义不规范）
    val salv = salvageJson(json)
    return base.copy(
        motdLines = base.motdLines.ifEmpty { salv.motdLines },
        version = base.version ?: salv.version,
        protocol = base.protocol ?: salv.protocol,
        playersOnline = base.playersOnline ?: salv.playersOnline,
        playersMax = base.playersMax ?: salv.playersMax,
        gamemode = base.gamemode ?: salv.gamemode,
        edition = base.edition ?: salv.edition,
        levelName = base.levelName ?: salv.levelName,
        serverId = base.serverId ?: salv.serverId,
    ).let { st ->
        if (st.protocol == null && st.version != null) st.copy(protocol = protocolForVersion(st.version)) else st
    }
}

/** 解析标准 Bedrock 分号格式 pong：MCPE;MOTD1;protocol;version;online;max;serverId;MOTD2;gamemode;... */
private fun parseSemicolonPong(payload: String): ServerPingState? {
    val idx = payload.indexOf("MCPE;")
    val body = if (idx >= 0) payload.substring(idx) else payload
    if (!body.contains(';')) return null
    val parts = body.split(';')
    if (parts.size < 6) return null
    val motd1 = parts.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
    val protocol = parts.getOrNull(2)?.trim()?.toIntOrNull()
    val version = parts.getOrNull(3)?.trim()?.takeIf { it.isNotBlank() }
    val playersOnline = parts.getOrNull(4)?.trim()?.toIntOrNull()
    val playersMax = parts.getOrNull(5)?.trim()?.toIntOrNull()
    val serverId = parts.getOrNull(6)?.trim()?.takeIf { it.isNotBlank() }
    val motd2 = parts.getOrNull(7)?.trim()?.takeIf { it.isNotBlank() }
    val gamemode = parts.getOrNull(8)?.trim()?.takeIf { it.isNotBlank() }
    val lines = listOfNotNull(motd1, motd2)
    return ServerPingState(
        online = true,
        motdLines = lines,
        version = version,
        protocol = protocol ?: protocolForVersion(version ?: ""),
        playersOnline = playersOnline,
        playersMax = playersMax,
        gamemode = gamemode,
        edition = parts.getOrNull(0)?.trim()?.takeIf { it.isNotBlank() },
        levelName = motd2,
        serverId = serverId,
    )
}

private fun anyInt(obj: JSONObject?, vararg keys: String): Int? {
    if (obj == null) return null
    for (k in keys) {
        if (!obj.has(k) || obj.isNull(k)) continue
        val n = when (val v = obj.opt(k)) {
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull()
            else -> null
        }
        if (n != null) return n
    }
    return null
}

private fun anyStr(obj: JSONObject?, vararg keys: String): String? {
    if (obj == null) return null
    for (k in keys) {
        if (!obj.has(k) || obj.isNull(k)) continue
        val s = when (val v = obj.opt(k)) {
            is String -> v
            is Number -> v.toString()
            else -> null
        }
        if (!s.isNullOrBlank() && s != "null") return s.trim()
    }
    return null
}

private fun fromJsonObj(obj: JSONObject): ServerPingState {
    val motdObj = obj.optJSONObject("motd")
    val lines = mutableListOf<String>()
    val raw = motdObj?.optJSONArray("raw")
        ?: (obj.opt("motd") as? JSONArray)
    if (raw != null) {
        for (i in 0 until raw.length()) {
            val s = raw.optString(i)
            if (s.isNotBlank()) lines.add(s)
        }
    }
    if (lines.isEmpty()) {
        val clean = motdObj?.optString("clean")?.takeIf { it.isNotBlank() }
            ?: obj.optString("motd").takeIf { it.isNotBlank() && !it.startsWith("{") }
        clean?.split('\n')?.forEach { if (it.isNotBlank()) lines.add(it.trim()) }
    }
    val players = obj.optJSONObject("players")
    return ServerPingState(
        online = true,
        motdLines = lines,
        version = anyStr(obj, "version", "gameVersion"),
        protocol = anyInt(obj, "protocol", "protocolVersion", "protocol_version")
            ?: players?.let { anyInt(it, "protocol") },
        playersOnline = anyInt(players, "online", "playersOnline", "current", "now")
            ?: anyInt(obj, "playersOnline", "onlinePlayers"),
        playersMax = anyInt(players, "max", "playersMax", "maximum", "limit")
            ?: anyInt(obj, "playersMax", "maxPlayers"),
        gamemode = anyStr(obj, "gamemode", "gameMode", "gamemodeName"),
        edition = anyStr(obj, "edition", "editionType"),
        levelName = anyStr(obj, "levelName", "worldName", "level", "motdLine2"),
        serverId = anyStr(obj, "serverId", "serverID", "server_id"),
    )
}

/** JSON 不合法/字段缺失时用正则尽量捞字段 */
private fun salvageJson(json: String): ServerPingState {
    fun str(key: String): String? = Regex("\"$key\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"" )
        .find(json)?.groupValues?.get(1)
        ?.replace("\\\"", "\"")?.replace("\\n", "\n")?.replace("\\\\", "\\")
        ?.takeIf { it.isNotBlank() }
    fun num(key: String): Int? = Regex("\"$key\"\\s*:\\s*\"?(-?\\d+)\"?")
        .find(json)?.groupValues?.get(1)?.toIntOrNull()
    val playersBlock = Regex("\"players\"\\s*:\\s*\\{([\\s\\S]*?)}")
        .find(json)?.groupValues?.get(1)
    val pOnline = playersBlock?.let { blk -> Regex("\"online\"\\s*:\\s*\"?(\\d+)\"?").find(blk)?.groupValues?.get(1)?.toIntOrNull() }
        ?: num("playersOnline") ?: num("onlinePlayers")
    val pMax = playersBlock?.let { blk -> Regex("\"max\"\\s*:\\s*\"?(\\d+)\"?").find(blk)?.groupValues?.get(1)?.toIntOrNull() }
        ?: num("playersMax") ?: num("maxPlayers")
    val rawBlock = Regex("\"raw\"\\s*:\\s*\\[(.*?)]", RegexOption.DOT_MATCHES_ALL)
        .find(json)?.groupValues?.get(1)
    val lines = rawBlock?.let { blk ->
        Regex("\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(blk).map { m ->
            m.groupValues[1].replace("\\\"", "\"").replace("\\n", "\n").replace("\\\\", "\\")
        }.filter { it.isNotBlank() }.toList()
    }.orEmpty()
    return ServerPingState(
        online = true,
        motdLines = lines,
        version = str("version") ?: str("gameVersion"),
        protocol = num("protocol") ?: num("protocolVersion") ?: num("protocol_version"),
        playersOnline = pOnline,
        playersMax = pMax,
        gamemode = str("gamemode") ?: str("gameMode"),
        edition = str("edition"),
        levelName = str("levelName") ?: str("worldName"),
        serverId = str("serverId") ?: str("serverID"),
    )
}

/** 服务端没返回 protocol 时，按 version 映射到本工程支持的协议号 */
private fun protocolForVersion(version: String): Int? {
    val v = version.trim()
    return when {
        // 1.21 全系（长前缀优先，避免 1.21.130 被 1.21.1 截断）
        v.startsWith("1.21.130") -> 898
        v.startsWith("1.21.120") -> 859
        v.startsWith("1.21.111") -> 844
        v.startsWith("1.21.100") -> 827
        v.startsWith("1.21.93") -> 819
        v.startsWith("1.21.90") -> 818
        v.startsWith("1.21.80") -> 800
        v.startsWith("1.21.70") -> 786
        v.startsWith("1.21.60") -> 776
        v.startsWith("1.21.50") -> 766
        v.startsWith("1.21.40") -> 748
        v.startsWith("1.21.30") -> 729
        v.startsWith("1.21.20") -> 712
        v.startsWith("1.21.2") || v.startsWith("1.21.3") -> 686
        v.startsWith("1.21.0") || v.startsWith("1.21.1") -> 685
        v.startsWith("1.26.70") -> 2259
        v.startsWith("1.26.60") -> 2225
        v.startsWith("1.26.50") -> 2193
        v.startsWith("1.26.45") || v.startsWith("1.26.44") -> 2169
        v.startsWith("1.26.40") -> 2168
        v.startsWith("1.26.30") -> 1001
        v.startsWith("1.26.20") -> 975
        v.startsWith("1.26.10") -> 944
        v.startsWith("1.26.0") || v.startsWith("1.26.00") -> 924
        else -> null
    }
}

suspend fun pingServers(servers: List<String>, timeoutMs: Int = 800): Map<String, ServerPingState> =
    coroutineScope {
        servers.map { addr ->
            async(Dispatchers.IO) { addr to pingOne(addr, timeoutMs) }
        }.awaitAll().toMap()
    }
