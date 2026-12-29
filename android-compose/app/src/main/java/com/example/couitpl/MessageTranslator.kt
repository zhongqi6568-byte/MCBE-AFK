package com.example.couitpl

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

/**
 * 服务器进服/退服/聊天/死亡/成就等消息的多语言互译。
 * 数据来自 assets/lang/messages.json（基岩版语言包，29 种语言模板 + 自动生成的匹配正则）。
 * 收到任意支持语言的原文时，反解参数后用当前应用语言重新拼装。
 */
object MessageTranslator {
    private data class KeyInfo(val args: List<String>, val templates: Map<String, String>)
    private data class RawPattern(val key: String, val regex: String, val groups: List<String>)
    private data class CompiledPattern(val key: String, val pattern: Pattern, val groups: List<String>)

    private const val PH = "%(\\d+\\$)?s"
    private val phRegex = Regex(PH)

    @Volatile
    private var loaded = false
    private var keys: Map<String, KeyInfo> = emptyMap()
    private val rawByLang = HashMap<String, MutableList<RawPattern>>()
    private val compiledByLang = ConcurrentHashMap<String, List<CompiledPattern>>()
    private var langOrder: List<String> = emptyList()
    private val lock = Any()

    /** 后台编译完所有语言正则后递增，触发聊天/日志页重组（之前先显示原文，避免主线程编译卡死）。 */
    private val readyTick = mutableStateOf(0)
    @Volatile
    private var compileDone = false

    private val cache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > 1024
    }

    /** 在 Application.onCreate 里调用一次；失败时静默退回不翻译。 */
    fun init(ctx: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            runCatching {
                val text = ctx.applicationContext.assets
                    .open("lang/messages.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
                val root = JSONObject(text)
                val keyObj = root.optJSONObject("keys") ?: JSONObject()
                val parsedKeys = HashMap<String, KeyInfo>()
                val kIt = keyObj.keys()
                while (kIt.hasNext()) {
                    val k = kIt.next()
                    val o = keyObj.optJSONObject(k) ?: continue
                    val argsArr = o.optJSONArray("args") ?: JSONArray()
                    val args = ArrayList<String>(argsArr.length())
                    for (i in 0 until argsArr.length()) args.add(argsArr.optString(i))
                    val langsObj = o.optJSONObject("langs") ?: JSONObject()
                    val tmpls = HashMap<String, String>()
                    val lIt = langsObj.keys()
                    while (lIt.hasNext()) {
                        val l = lIt.next()
                        val t = langsObj.optString(l)
                        if (t.isNotEmpty()) tmpls[l] = t
                    }
                    parsedKeys[k] = KeyInfo(args, tmpls)
                }
                keys = parsedKeys

                val pats = root.optJSONArray("patterns") ?: JSONArray()
                val byLang = HashMap<String, MutableList<RawPattern>>()
                for (i in 0 until pats.length()) {
                    val o = pats.optJSONObject(i) ?: continue
                    val lang = o.optString("lang")
                    val key = o.optString("key")
                    val regex = o.optString("regex")
                    if (lang.isEmpty() || key.isEmpty() || regex.isEmpty()) continue
                    val gArr = o.optJSONArray("groups") ?: JSONArray()
                    val groups = ArrayList<String>(gArr.length())
                    for (j in 0 until gArr.length()) groups.add(gArr.optString(j))
                    byLang.getOrPut(lang) { ArrayList() }.add(RawPattern(key, regex, groups))
                }
                rawByLang.clear()
                rawByLang.putAll(byLang)
                // 中文/英文优先尝试，减少常见服务器消息的匹配开销
                val priority = listOf("zh_CN", "zh_TW", "en_US", "en_GB")
                val order = ArrayList<String>()
                for (p in priority) if (byLang.containsKey(p)) order.add(p)
                for (l in byLang.keys) if (l !in order) order.add(l)
                langOrder = order
            }
            loaded = true
        }
        if (loaded) startCompile()
    }

    /** 全部正则放到后台线程编译；Android 上主线程编译 1964 条正则会造成卡死/ANR。 */
    private fun startCompile() {
        val order = langOrder
        val raw = HashMap<String, List<RawPattern>>()
        for ((k, v) in rawByLang) raw[k] = ArrayList(v)
        Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
            try {
                for (lang in order) {
                    val list = ArrayList<CompiledPattern>()
                    raw[lang]?.forEach { rp ->
                        runCatching {
                            list.add(CompiledPattern(rp.key, Pattern.compile(rp.regex), rp.groups))
                        }
                    }
                    compiledByLang[lang] = list
                }
            } catch (_: Throwable) {
            } finally {
                compileDone = true
                runCatching {
                    Handler(Looper.getMainLooper()).post {
                        readyTick.value = readyTick.value + 1
                    }
                }
            }
        }, "message-translator-compile").apply {
            isDaemon = true
            start()
        }
    }

    /** 将一条服务器消息翻译成当前应用语言；匹配不到返回原文。 */
    fun translate(text: String): String {
        if (!loaded || text.isEmpty()) return text
        // 观察后台编译完成状态（编译完成后重组并重译）
        if (readyTick.value < 0) return text
        if (!compileDone) return text
        val target = LangPrefs.current().pack
        val cacheKey = target + "\u0000" + text
        synchronized(cache) { cache[cacheKey]?.let { return it } }

        var result = text
        runCatching {
            for (lang in langOrder) {
                val patterns = compiledByLang[lang] ?: continue
                var matched: CompiledPattern? = null
                var values: Map<String, String>? = null
                for (cp in patterns) {
                    val m = cp.pattern.matcher(text)
                    if (!m.matches()) continue
                    val v = HashMap<String, String>()
                    cp.groups.forEachIndexed { idx, name ->
                        if (idx + 1 <= m.groupCount()) v[name] = m.group(idx + 1) ?: ""
                    }
                    matched = cp
                    values = v
                    break
                }
                if (matched != null && values != null) {
                    val info = keys[matched.key]
                    val tmpl = info?.templates?.get(target)
                        ?: info?.templates?.get("en_US")
                    if (info != null && !tmpl.isNullOrEmpty()) {
                        result = formatTemplate(tmpl, info.args, values)
                    }
                    break
                }
            }
        }
        synchronized(cache) { cache[cacheKey] = result }
        return result
    }

    private fun formatTemplate(tmpl: String, args: List<String>, values: Map<String, String>): String {
        var seq = 0
        return phRegex.replace(tmpl) { m ->
            val spec = m.groupValues[1]
            val idx = if (spec.isNotEmpty()) {
                spec.removeSuffix("$").toIntOrNull()?.minus(1)
            } else {
                seq++
            }
            val name = idx?.let { args.getOrNull(it) }
            values[name] ?: ""
        }
    }
}
