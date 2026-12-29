package com.example.couitpl

import android.content.Context
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * 25 种语言的完整界面/日志文案，按英文模板索引。
 * 资源位于 assets/lang/ui/<pack>.json 与 assets/lang/logs/<pack>.json，
 * 键为英文模板（{0}/{1}… 为动态占位符）。
 * 匹配不再使用正则，纯字符串查找，避免任何正则编译/回溯风险。
 */
object ExtraUi {
    private data class Rule(
        val labels: List<String>,
        /** literals 大小 = labels 大小 + 1 */
        val literals: List<String>,
        val template: String,
    )
    private data class Pack(
        val exact: Map<String, String>,
        val rules: List<Rule>,
        val cache: ConcurrentHashMap<String, String>,
    )

    @Volatile
    private var appContext: Context? = null
    private val packs = ConcurrentHashMap<String, Pack>()
    private val emptyPack = Pack(emptyMap(), emptyList(), ConcurrentHashMap())

    fun init(ctx: Context) {
        runCatching {
            appContext = ctx.applicationContext ?: ctx
        }
    }

    /** 界面文案（assets/lang/ui）。 */
    fun lookup(pack: String, en: String): String? = lookup("ui", pack, en)

    /** 日志文案（assets/lang/logs），键里的 {1}/{2} 对应规则捕获组。 */
    fun lookupLog(pack: String, en: String): String? = lookup("logs", pack, en)

    private fun lookup(folder: String, pack: String, en: String): String? = runCatching {
        val p = pack(folder, pack) ?: return@runCatching null
        p.exact[en]?.let { return@runCatching it }
        p.cache[en]?.let { return@runCatching it }
        for (rule in p.rules) {
            val values = matchTemplate(rule, en) ?: continue
            val out = replacePlaceholders(rule.template, values)
            p.cache[en] = out
            return@runCatching out
        }
        null
    }.getOrNull()

    /** 按模板分段匹配输入，返回占位符标签 -> 值；不匹配返回 null。 */
    private fun matchTemplate(rule: Rule, input: String): Map<String, String>? {
        val lits = rule.literals
        val prefix = lits[0]
        if (!input.startsWith(prefix)) return null
        var pos = prefix.length
        val values = HashMap<String, String>()
        for (i in rule.labels.indices) {
            val next = lits[i + 1]
            if (i == rule.labels.lastIndex && next.isEmpty()) {
                values[rule.labels[i]] = input.substring(pos)
                pos = input.length
                break
            }
            val idx = input.indexOf(next, pos)
            if (idx < 0) return null
            values[rule.labels[i]] = input.substring(pos, idx)
            pos = idx + next.length
        }
        if (pos != input.length) return null
        return values
    }

    /** 解析模板为 literals + labels；{xxx} 为占位符（没有占位符时 labels 为空）。 */
    private fun parseTemplate(template: String): Pair<List<String>, List<String>>? {
        val literals = ArrayList<String>()
        val labels = ArrayList<String>()
        var pos = 0
        while (true) {
            val open = template.indexOf('{', pos)
            if (open < 0) {
                literals.add(template.substring(pos))
                break
            }
            val close = template.indexOf('}', open + 1)
            if (close < 0) {
                // 不完整的 { 按普通字符处理
                literals.add(template.substring(pos))
                break
            }
            literals.add(template.substring(pos, open))
            val label = template.substring(open + 1, close)
            if (label.isEmpty() || label.contains('{')) {
                literals.add(template.substring(open, close + 1))
                pos = close + 1
                if (pos >= template.length) {
                    literals.add("")
                    break
                }
                continue
            }
            labels.add(label)
            pos = close + 1
        }
        // 若解析出的 literals 数量与 labels 不匹配（不完整花括号等情况），放弃该模板
        if (literals.size != labels.size + 1) return null
        return literals to labels
    }

    private fun replacePlaceholders(template: String, values: Map<String, String>): String {
        val sb = StringBuilder()
        var pos = 0
        while (true) {
            val open = template.indexOf('{', pos)
            if (open < 0) {
                sb.append(template, pos, template.length)
                break
            }
            val close = template.indexOf('}', open + 1)
            if (close < 0) {
                sb.append(template, pos, template.length)
                break
            }
            val label = template.substring(open + 1, close)
            val v = values[label]
            if (v != null) {
                sb.append(template, pos, open).append(v)
            } else {
                sb.append(template, pos, close + 1)
            }
            pos = close + 1
        }
        return sb.toString()
    }

    private fun pack(folder: String, pack: String): Pack? {
        val key = "$folder/$pack"
        packs[key]?.let { return it }
        val ctx = appContext ?: return null
        synchronized(this) {
            packs[key]?.let { return it }
            val loaded = runCatching {
                val root = JSONObject(
                    ctx.assets.open("lang/$folder/$pack.json")
                        .bufferedReader(Charsets.UTF_8).use { it.readText() },
                )
                val exact = HashMap<String, String>()
                val raws = ArrayList<Pair<String, String>>()
                val keys = root.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = root.optString(k)
                    if (v.isEmpty()) continue
                    if (k.contains('{')) raws.add(k to v) else exact[k] = v
                }
                // 更长的模板优先匹配，避免短模板抢先匹配
                raws.sortByDescending { it.first.length }
                val rules = ArrayList<Rule>()
                for ((k, v) in raws) {
                    val parsed = parseTemplate(k) ?: continue
                    rules.add(Rule(parsed.second, parsed.first, v))
                }
                Pack(exact, rules, ConcurrentHashMap())
            }.getOrNull() ?: emptyPack
            // 加载失败也缓存空包，避免每次取文案都重复读资源/解析
            packs[key] = loaded
            return loaded
        }
    }
}
