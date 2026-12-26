package com.be.afk

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 服务器聊天信息：内存里留最近 200 条给界面看，同时按「进服会话」落盘。
 *
 * 落盘规则（与界面疑问说明一致）：
 * - 目录：/sdcard/BotsFile/ChatMessages/<账号名>/
 * - 每次成功进服并在线满 1 分钟，生成一个以会话开始时间命名的文件；
 * - 不足 1 分钟就掉线的会话不生成文件（缓冲直接丢弃）；
 * - 文件生成后继续追加该会话期间收到的聊天。
 */
object ChatStore {
    data class Msg(val time: String, val text: String)

    private const val MAX_MEMORY = 200
    private const val SESSION_MIN_MS = 60_000L

    /** 账号名 -> 最近聊天。key 为内核 bot 名（= gamertag）。 */
    val messages = mutableStateOf<Map<String, List<Msg>>>(emptyMap())

    /** 账号名 -> 当前展示的聊天记录文件绝对路径（供界面顶部提示）。 */
    val latestFiles = mutableStateOf<Map<String, String>>(emptyMap())

    private class Session(val startMs: Long) {
        val buffer = ArrayList<String>()
        var file: File? = null
    }

    private val sessions = HashMap<String, Session>()
    private val lastSeenId = HashMap<String, Long>()
    private val nameFmt = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT)

    /** 每次快照刷新调用：跟踪在线会话、落盘、镜像新聊天到内存。 */
    fun sync(ctx: Context, bots: List<BotView>) {
        val app = ctx.applicationContext
        val now = System.currentTimeMillis()
        val alive = HashSet<String>()
        for (b in bots) {
            alive.add(b.name)
            val online = b.status.equals("online", true)
            if (!online) {
                // 不足 1 分钟：不生成文件，丢弃缓冲
                sessions.remove(b.name)
            } else {
                var sess = sessions[b.name]
                if (sess == null) {
                    sess = Session(now)
                    sessions[b.name] = sess
                }
                if (sess.file == null && now - sess.startMs >= SESSION_MIN_MS) {
                    sess.file = createSessionFile(app, b.name, sess)
                }
            }
            val last = lastSeenId[b.name] ?: 0L
            var maxId = last
            for (line in b.chat) {
                if (line.id <= last) continue
                if (line.id > maxId) maxId = line.id
                appendMemory(b.name, Msg(line.time, line.text))
                val s = sessions[b.name] ?: continue
                val f = s.file
                if (f != null) {
                    appendLine(f, line.time, line.text)
                } else {
                    s.buffer.add("[${line.time}] ${line.text}")
                }
            }
            lastSeenId[b.name] = maxId
        }
        // 账号已从内核列表移除的会话一并清掉
        sessions.keys.retainAll(alive)
    }

    /** 用指定账号向服务器发送一条聊天。 */
    fun send(account: String, text: String): Boolean = runCatching {
        val msg = text.trim()
        if (msg.isEmpty()) return false
        val cmd = org.json.JSONObject().apply {
            put("type", "Chat")
            put("value", msg)
        }.toString()
        NativeBridge.command(account, cmd) == 0
    }.getOrDefault(false)

    /** 界面切到某账号时，如果内存里还没有它的记录，就从最新文件读回来。 */
    fun ensureLoaded(ctx: Context, account: String) {
        if (messages.value.containsKey(account)) return
        val f = latestFileOf(ctx, account)
        val loaded = if (f != null) parseMessages(f) else emptyList()
        messages.value = messages.value + (account to loaded)
        latestFiles.value = latestFiles.value + (account to (f?.absolutePath ?: ""))
    }

    private fun appendMemory(account: String, msg: Msg) {
        val next = messages.value[account].orEmpty() + msg
        val kept = if (next.size > MAX_MEMORY) next.takeLast(MAX_MEMORY) else next
        messages.value = messages.value + (account to kept)
    }

    private fun createSessionFile(ctx: Context, account: String, s: Session): File? = runCatching {
        val f = File(LogPaths.chatDir(ctx, account), nameFmt.format(Date(s.startMs)) + ".log")
        f.writeText(if (s.buffer.isEmpty()) "" else s.buffer.joinToString("\n", postfix = "\n"))
        s.buffer.clear()
        latestFiles.value = latestFiles.value + (account to f.absolutePath)
        f
    }.getOrNull()

    private fun appendLine(f: File, time: String, text: String) {
        runCatching { f.appendText("[${time}] ${text}\n") }
    }

    private fun latestFileOf(ctx: Context, account: String): File? =
        LogPaths.chatDir(ctx, account).listFiles()?.filter { it.isFile }?.maxByOrNull { it.lastModified() }

    private fun parseMessages(f: File): List<Msg> = runCatching {
        f.readLines().mapNotNull { raw ->
            val s = raw.trimEnd()
            if (s.isEmpty()) return@mapNotNull null
            val end = if (s.startsWith("[")) s.indexOf(']') else -1
            if (end > 0) Msg(s.substring(1, end), s.substring(end + 1).trimStart())
            else Msg("", s)
        }.takeLast(MAX_MEMORY)
    }.getOrDefault(emptyList())
}
