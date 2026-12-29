package com.example.couitpl

/**
 * 日志展示层本地化：
 * 1) 内核（Rust）输出的中文日志模板按当前语言转成英文/中文；
 * 2) 服务器聊天/进服/退服/死亡消息交给 [MessageTranslator] 按语言包互译；
 * 3) 旧版本已写入日志列表的中文条目也能在切换语言后重新显示。
 * 原始日志文件与内核文本保持不变，只影响界面显示。
 */
object LogLocalizer {
    private class Rule(val regex: Regex, val cn: String, val en: String)

    private val tsPrefix = Regex("^\\[\\d{2}:\\d{2}:\\d{2}] ")
    private val accPrefix = Regex("^\\[[^\\[\\]]{1,64}] ")

    private val cache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > 2000
    }

    private val embeddedErrors = listOf(
        "账号不存在" to "Account does not exist",
        "账号未在线" to "Account is offline",
        "上一个背包操作还在确认中" to "Previous inventory action is still pending",
        "光标本已有物品，请先放下" to "Cursor already holds an item; put it down first",
        "不支持的容器格子" to "Unsupported container slot",
        "光标槽位无效" to "Invalid cursor slot",
        "没有可放回的原格" to "No original slot to return to",
        "源格子不支持移动" to "Source slot does not support moving",
        "目标格子不支持移动" to "Target slot does not support moving",
        "无法连接" to "unreachable",
        "超时" to "timeout",
    )

    private val rules = listOf(
        // ---------- Rust 连接 / 协议 / 网络 ----------
        Rule(Regex("^沿用以自动适配的协议 (\\d+)（配置协议 (\\d+)）$"), "", "Using auto-adapted protocol {1} (configured protocol {2})"),
        Rule(Regex("^BE挂机Bot v(\\S+) 开始连接 (.+):(\\d+)（协议 (\\d+)）$"), "", "BE AFK Bot v{1} starting connection to {2}:{3} (protocol {4})"),
        Rule(Regex("^检测到 NetherNet 服务端，使用 NetherNet 连接$"), "", "NetherNet server detected, connecting via NetherNet"),
        Rule(Regex("^检测到 NetherNet 服务端 (.*?)（(.*?)），使用 NetherNet 连接$"), "", "NetherNet server detected {1} ({2}), connecting via NetherNet"),
        Rule(Regex("^按服务端协议 (\\d+) 自动切换（原配置协议 (\\d+)）$"), "", "Auto-switching to server protocol {1} (configured protocol {2})"),
        Rule(Regex("^服务端协议 (\\d+) 暂未启用，仍尝试用协议 (\\d+) 连接$"), "", "Server protocol {1} is not enabled yet; still trying protocol {2}"),
        Rule(Regex("^未探测到 NetherNet 信令（(.*?)），先用 RakNet 尝试（重连时会继续探测）$"), "", "NetherNet signaling not detected ({1}); trying RakNet first (will keep probing on reconnect)"),
        Rule(Regex("^服务端协议为 (\\d+)，切回协议 (\\d+) 重试$"), "", "Server protocol is {1}; retrying with protocol {2}"),
        Rule(Regex("^RakNet 连接失败，但该端口有 HTTP 响应，改用 NetherNet（HTTP 信令）尝试$"), "", "RakNet connection failed but the port responded to HTTP; trying NetherNet (HTTP signaling)"),
        Rule(Regex("^NetherNet HTTP 信令连接失败，改用 HTTPS 信令尝试$"), "", "NetherNet HTTP signaling failed; trying HTTPS signaling"),
        Rule(Regex("^服务端拒绝了协议 (\\d+)，自动尝试其它协议$"), "", "Server rejected protocol {1}; automatically trying other protocols"),
        Rule(Regex("^检测到服务端不兼容旧协议 (\\d+) 的背包请求，尝试自动切换新协议重连$"), "", "Server incompatible with old protocol {1} inventory requests; trying newer protocol automatically"),
        Rule(Regex("^已自动切换到协议 (\\d+) 并保持连接（刚才的背包操作已失效，请重新点击）$"), "", "Switched automatically to protocol {1} and keeping connection (previous inventory action expired; please tap again)"),
        Rule(Regex("^尝试协议 (\\d+) 连接$"), "", "Trying protocol {1}"),
        Rule(Regex("^自动切换新协议均失败，回退到原协议 (\\d+)$"), "", "All fallback protocols failed; reverting to configured protocol {1}"),
        Rule(Regex("^服务端拒绝了协议 (\\d+) 的背包请求（(.*?)）$"), "", "Server rejected protocol {1} inventory request ({2})"),
        Rule(Regex("^协议 (\\d+) 登录失败，回退到配置协议 (\\d+)$"), "", "Protocol {1} login failed; reverting to configured protocol {2}"),
        Rule(Regex("^该账号已在服务器在线（或上次会话未释放）：请先退出其它设备上的游戏/挂机，旧会话超时后会自动重连$"), "", "This account is already online on the server (or the previous session was not released). Exit the game/AFK on other devices first; it will auto-reconnect after the old session times out."),
        Rule(Regex("^(\\d+)s 后重连$"), "", "Reconnecting in {1}s"),
        Rule(Regex("^使用 NetherNet（(\\w+) 信令）建立连接$"), "", "Connecting with NetherNet ({1} signaling)"),
        Rule(Regex("^NetherNet 身份生成失败: (.*)$"), "", "Failed to generate NetherNet identity: {1}"),
        Rule(Regex("^NetherNet 连接失败: (.*)$"), "", "NetherNet connection failed: {1}"),
        Rule(Regex("^NetherNet 连接超时$"), "", "NetherNet connection timed out"),
        Rule(Regex("^(.*?)（第 (\\d+) 次），1s 后重试$"), "", "{1} (attempt {2}); retrying in 1s"),
        Rule(Regex("^CA 证书解析失败: (.*)$"), "", "Failed to parse CA certificate: {1}"),
        Rule(Regex("^HTTPS 客户端初始化失败: (.*)$"), "", "Failed to initialize HTTPS client: {1}"),
        Rule(Regex("^初始化失败: (.*)$"), "", "Initialization failed: {1}"),
        Rule(Regex("^(.+?) 返回 (\\d+)$"), "", "{1} returned {2}"),

        // ---------- Rust 背包界面 / 请求 ----------
        Rule(Regex("^请求打开背包界面（Interact: OpenInventory）$"), "", "Requesting to open inventory (Interact: OpenInventory)"),
        Rule(Regex("^未收到 ContainerOpen，重发 Interact\\(OpenInventory\\)$"), "", "ContainerOpen not received; resending Interact(OpenInventory)"),
        Rule(Regex("^仍未收到 ContainerOpen，直接尝试发送背包请求$"), "", "Still no ContainerOpen; trying inventory request directly"),
        Rule(Regex("^背包界面已打开（ContainerOpen）$"), "", "Inventory screen opened (ContainerOpen)"),
        Rule(Regex("^背包界面已关闭（ContainerClose）$"), "", "Inventory screen closed (ContainerClose)"),
        Rule(Regex("^背包请求 #(\\d+) (.*)$"), "", "Inventory request #{1} {2}"),
        Rule(Regex("^背包操作失败: (.*)$"), "", "Inventory action failed: {1}"),
        Rule(Regex("^背包内容已同步: (\\d+) 格有物品 \\(共 (\\d+) 格\\)$"), "", "Inventory synced: {1} occupied slots (of {2})"),
        Rule(Regex("^容器 (\\d+) 内容\\((\\d+) 格\\): (.*)$"), "", "Container {1} contents ({2} slots): {3}"),
        Rule(Regex("^容器 (\\d+) 槽(\\d+) 更新: *(.*)$"), "", "Container {1} slot {2} updated: {3}"),
        Rule(Regex("^手持更新: 选中(\\d+) 槽(\\d+) (.*)$"), "", "Held item updated: selected {1}, slot {2}, {3}"),
        Rule(Regex("^收到背包响应 #(\\d+)（(.*?)），但当前没有等待中的请求，已忽略$"), "", "Received inventory response #{1} ({2}) with no pending request; ignored"),
        Rule(Regex("^收到背包响应 #(\\d+)（(.*?)），与等待中的 #(\\d+) 不匹配，已忽略$"), "", "Received inventory response #{1} ({2}) which does not match pending #{3}; ignored"),
        Rule(Regex("^服务端拒绝背包操作（request (\\d+)，(.*?)），已回滚$"), "", "Server rejected inventory action (request {1}, {2}); rolled back"),
        Rule(Regex("^背包响应 #(\\d+) 成功（未携带槽位数据）$"), "", "Inventory response #{1} succeeded (no slot data)"),
        Rule(Regex("^背包响应 #(\\d+) 成功: (.*)$"), "", "Inventory response #{1} succeeded: {2}"),
        Rule(Regex("^背包操作超时未收到服务端确认，已回滚$"), "", "Inventory action timed out waiting for server confirmation; rolled back"),

        // ---------- Rust 玩家 / 物品 / 坏包 ----------
        Rule(Regex("^忽略无法解析的数据包 id=(\\d+): (.*?)（同类错误后续不再重复）$"), "", "Ignoring unparseable packet id={1}: {2} (similar errors will not repeat)"),
        Rule(Regex("^玩家列表: (.*?) \\(id=(-?\\d+)\\)$"), "", "Player list: {1} (id={2})"),
        Rule(Regex("^从玩家实体关联名字: (.*?) \\(id=(-?\\d+)\\)$"), "", "Resolved player name from entity: {1} (id={2})"),
        Rule(Regex("^物品注册表已同步: (\\d+) 项$"), "", "Item registry synced: {1} entries"),

        // ---------- 背包操作内部错误（可能跟在“背包操作失败:”后面） ----------
        Rule(Regex("^账号不存在$"), "", "Account does not exist"),
        Rule(Regex("^账号未在线$"), "", "Account is offline"),
        Rule(Regex("^上一个背包操作还在确认中$"), "", "Previous inventory action is still pending"),
        Rule(Regex("^光标本已有物品，请先放下$"), "", "Cursor already holds an item; put it down first"),
        Rule(Regex("^不支持的容器格子$"), "", "Unsupported container slot"),
        Rule(Regex("^光标槽位无效$"), "", "Invalid cursor slot"),
        Rule(Regex("^没有可放回的原格$"), "", "No original slot to return to"),
        Rule(Regex("^源格子不支持移动$"), "", "Source slot does not support moving"),
        Rule(Regex("^目标格子不支持移动$"), "", "Target slot does not support moving"),
        Rule(Regex("^超时$"), "", "timeout"),
        Rule(Regex("^无法连接$"), "", "unreachable"),
        Rule(Regex("^未知玩家\\((\\d+)\\)$"), "", "Unknown player ({1})"),

        // ---------- 旧版 Kotlin 日志（切换语言后可重译） ----------
        Rule(Regex("^内核已初始化$"), "", "Core initialized"),
        Rule(Regex("^内核初始化失败：(.+)$"), "", "Core initialization failed: {1}"),
        Rule(Regex("^正在打开微软授权页面…$"), "", "Opening Microsoft authorization page…"),
        Rule(Regex("^授权完成，正在换取微软账号…$"), "", "Authorization complete; exchanging for Microsoft account…"),
        Rule(Regex("^正在换取游戏身份…$"), "", "Exchanging for game identity…"),
        Rule(Regex("^账号已保存：(.+)$"), "", "Account saved: {1}"),
        Rule(Regex("^已取消登录$"), "", "Sign-in cancelled"),
        Rule(Regex("^登录失败：(.+)$"), "", "Sign-in failed: {1}"),
        Rule(Regex("^全部上线$"), "", "Start all"),
        Rule(Regex("^全部下线（强制下线）$"), "", "Stop all (force stop)"),
        Rule(Regex("^全部下线$"), "", "Stop all"),
        Rule(Regex("^启动挂机：(.+?) (.+):(\\d+) 协议 (\\d+)$"), "", "Start AFK: {1} {2}:{3} protocol {4}"),
        Rule(Regex("^停止挂机：(.+)$"), "", "Stop AFK: {1}"),
        Rule(Regex("^强制停止挂机：(.+)$"), "", "Force stop AFK: {1}"),
        Rule(Regex("^移除账号：(.+)$"), "", "Remove account: {1}"),
        Rule(Regex("^保存挂机配置：(.+?) (.+):(\\d+)$"), "", "Saved AFK config: {1} {2}:{3}"),
        Rule(Regex("^发送聊天失败：(.+?) 未在线$"), "", "Failed to send chat: {1} is offline"),
    )

    /** 界面显示日志前调用；返回当前语言下的文本。 */
    fun localize(text: String): String {
        if (text.isEmpty()) return text
        val lang = LangPrefs.current()
        val targetKey = lang.pack
        val cacheKey = targetKey + "\u0000" + text
        synchronized(cache) { cache[cacheKey]?.let { return it } }
        val result = runCatching { localizeLine(text, lang) }.getOrDefault(text)
        synchronized(cache) { cache[cacheKey] = result }
        return result
    }

    private fun localizeLine(text: String, lang: AppLang): String {
        // 保留 [HH:mm:ss] / [账号] 前缀，只翻译正文
        var prefix = ""
        var rest = text
        while (true) {
            val m = tsPrefix.find(rest)?.takeIf { it.range.first == 0 }
                ?: accPrefix.find(rest)?.takeIf { it.range.first == 0 }
            if (m == null) break
            prefix += m.value
            rest = rest.substring(m.value.length)
        }
        val body = localizeBody(rest, lang)
        return prefix + body
    }

    private fun localizeBody(text: String, lang: AppLang): String {
        val chinese = lang.isChinese
        // 收发数据包描述
        val recv = Regex("^接收 (.*)$").find(text)
        val send = Regex("^发送(\\(心跳\\))? (.*)$").find(text)
        if (recv != null && !text.startsWith("接收了")) {
            val inner = recv.groupValues[1]
            val label = if (chinese) "接收 " else "Recv "
            return label + localizePacketDesc(inner, lang)
        }
        if (send != null && text.startsWith("发送")) {
            val hb = send.groupValues[1].isNotEmpty()
            val inner = send.groupValues[2]
            val label = when {
                chinese && hb -> "发送(心跳) "
                chinese -> "发送 "
                hb -> "Send (heartbeat) "
                else -> "Send "
            }
            return label + localizePacketDesc(inner, lang)
        }
        // 详细日志里也可能直接出现 TextPacket(聊天: ...)
        Regex("^TextPacket\\(聊天: (.*)\\)$").matchEntire(text)?.let { m ->
            val chat = MessageTranslator.translate(m.groupValues[1])
            return if (chinese) "TextPacket(聊天: $chat)" else "TextPacket(Chat: $chat)"
        }
        // 直接匹配各模板
        for (r in rules) {
            val m = r.regex.matchEntire(text) ?: continue
            if (chinese) {
                if (lang == AppLang.ZhCn && r.cn.isEmpty()) return text
                // 繁体/香港对内核日志暂用简体原文（内容一致）
                return if (r.cn.isEmpty()) text else format(r.cn, m)
            }
            val tmpl = ExtraUi.lookupLog(lang.pack, r.en) ?: r.en
            var out = format(tmpl, m)
            out = localizeEmbedded(out)
            return out
        }
        // 普通日志不再走消息模板翻译（聊天页/详细 TextPacket 单独调用 MessageTranslator），
        // 避免每条未匹配日志都在主线程扫描 29 语言正则导致卡死/ANR。
        // 未匹配模板的日志再做一次中文片段替换（如错误详情里夹带的中文）
        return if (chinese) text else localizeEmbedded(text)
    }

    private fun localizePacketDesc(inner: String, lang: AppLang): String {
        val chinese = lang.isChinese
        Regex("^TextPacket\\(聊天: (.*)\\)$").matchEntire(inner)?.let { m ->
            val chat = MessageTranslator.translate(m.groupValues[1])
            return if (chinese) "TextPacket(聊天: $chat)" else "TextPacket(Chat: $chat)"
        }
        Regex("^ItemComponentPacket\\(物品注册表, (\\d+) 字节\\)$").matchEntire(inner)?.let { m ->
            return if (chinese) inner else "ItemComponentPacket(item registry, ${m.groupValues[1]} bytes)"
        }
        Regex("^ItemStackRequestPacket\\(背包请求, (\\d+) 字节\\)$").matchEntire(inner)?.let { m ->
            return if (chinese) inner else "ItemStackRequestPacket(inventory request, ${m.groupValues[1]} bytes)"
        }
        return inner
    }

    private fun localizeEmbedded(s: String): String {
        var r = s
        r = Regex("容器(\\d+)槽(\\d+)").replace(r) { "container ${it.groupValues[1]} slot ${it.groupValues[2]}" }
        r = Regex("槽(\\d+)").replace(r) { "slot ${it.groupValues[1]}" }
        r = r.replace("光标=", "cursor=")
        r = Regex("未预测\\(服务端 (\\d+)#(\\d+)\\)").replace(r) { "unpredicted (server ${it.groupValues[1]}#${it.groupValues[2]})" }
        r = Regex("([A-Za-z0-9_]+) 返回 (\\d+)").replace(r) { "${it.groupValues[1]} returned ${it.groupValues[2]}" }
        r = r.replace("=空", "=empty")
        if (r == "空") r = "empty"
        r = Regex("(?:^|(?<=: ))空(?=,|$)").replace(r, "empty")
        for ((cn, en) in embeddedErrors) r = r.replace(cn, en)
        return r
    }

    private fun format(template: String, m: MatchResult): String {
        val res = Regex("\\{(\\d+)}").replace(template) { mm ->
            val idx = mm.groupValues[1].toIntOrNull() ?: 0
            m.groupValues.getOrNull(idx) ?: ""
        }
        return res
    }
}
