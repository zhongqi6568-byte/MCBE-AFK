package com.example.couitpl

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import java.util.Locale

/**
 * 应用语言：支持基岩版语言包中的 29 种语言（另保留繁體中文香港）。
 * code 保持 BCP-47（如 zh-CN），pack 为语言资源文件名（如 zh_CN）。
 */
enum class AppLang(val code: String, val pack: String, val displayName: String) {
    ZhCn("zh-CN", "zh_CN", "简体中文中国大陆"),
    ZhTw("zh-TW", "zh_TW", "繁體中文中國台灣"),
    ZhHk("zh-HK", "zh_TW", "繁體中文中國香港"),
    EnUs("en-US", "en_US", "English (US)"),
    EnGb("en-GB", "en_GB", "English (United Kingdom)"),
    DeDe("de-DE", "de_DE", "Deutsch (Deutschland)"),
    EsEs("es-ES", "es_ES", "Español (España)"),
    EsMx("es-MX", "es_MX", "Español (México)"),
    FrFr("fr-FR", "fr_FR", "Français (France)"),
    FrCa("fr-CA", "fr_CA", "Français (Canada)"),
    ItIt("it-IT", "it_IT", "Italiano (Italia)"),
    JaJp("ja-JP", "ja_JP", "日本語 (日本)"),
    KoKr("ko-KR", "ko_KR", "한국어 (대한민국)"),
    PtBr("pt-BR", "pt_BR", "Português (Brasil)"),
    PtPt("pt-PT", "pt_PT", "Português (Portugal)"),
    RuRu("ru-RU", "ru_RU", "Русский (Россия)"),
    NlNl("nl-NL", "nl_NL", "Nederlands (Nederland)"),
    BgBg("bg-BG", "bg_BG", "Български (България)"),
    CsCz("cs-CZ", "cs_CZ", "Čeština (Česko)"),
    DaDk("da-DK", "da_DK", "Dansk (Danmark)"),
    ElGr("el-GR", "el_GR", "Ελληνικά (Ελλάδα)"),
    FiFi("fi-FI", "fi_FI", "Suomi (Suomi)"),
    HuHu("hu-HU", "hu_HU", "Magyar (Magyarország)"),
    IdId("id-ID", "id_ID", "Indonesia (Indonesia)"),
    NbNo("nb-NO", "nb_NO", "Norsk bokmål (Norge)"),
    PlPl("pl-PL", "pl_PL", "Polski (Polska)"),
    SkSk("sk-SK", "sk_SK", "Slovenčina (Slovensko)"),
    SvSe("sv-SE", "sv_SE", "Svenska (Sverige)"),
    TrTr("tr-TR", "tr_TR", "Türkçe (Türkiye)"),
    UkUa("uk-UA", "uk_UA", "Українська (Україна)");

    /** 第三方许可文件只有四语言；其余语言回退英文许可。 */
    val licenseCode: String
        get() = when (this) {
            ZhCn -> "zh-CN"
            ZhTw -> "zh-TW"
            ZhHk -> "zh-HK"
            else -> "en-US"
        }

    /** 是否使用简体/繁体中文界面（决定日志与物品的回退行为）。 */
    val isChinese: Boolean get() = this == ZhCn || this == ZhTw || this == ZhHk

    companion object {
        fun fromCode(code: String?): AppLang? {
            if (code.isNullOrBlank()) return null
            val norm = code.trim().replace('_', '-')
            return entries.firstOrNull { it.code.equals(norm, ignoreCase = true) }
                ?: entries.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) }
        }

        /** 按系统 Locale 选择默认语言；找不到对应语言时回退英文（美式）。 */
        fun systemDefault(locale: Locale = Locale.getDefault()): AppLang {
            val lang = locale.language.lowercase(Locale.ROOT)
            val country = locale.country.uppercase(Locale.ROOT)
            val tag = if (country.isNotEmpty()) "$lang-$country" else lang
            entries.firstOrNull { it.code.equals(tag, ignoreCase = true) }?.let { return it }
            val byLang = entries.filter { it.code.substringBefore('-').equals(lang, ignoreCase = true) }
            if (byLang.isNotEmpty()) {
                return when (lang) {
                    "zh" -> when (country) {
                        "TW" -> ZhTw
                        "HK", "MO" -> ZhHk
                        else -> ZhCn
                    }
                    else -> byLang.first()
                }
            }
            return EnUs
        }
    }
}

object LangPrefs {
    private const val NAME = "ui"
    private const val KEY = "lang"

    val lang = mutableStateOf(AppLang.ZhCn)

    /** 非主线程读取用（避免服务/后台协程直接读 Compose 状态）。 */
    @Volatile
    private var currentValue: AppLang = AppLang.ZhCn

    private fun sp(ctx: Context) = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    private fun onMainThread(): Boolean = runCatching {
        Looper.myLooper() == Looper.getMainLooper()
    }.getOrDefault(true)

    /** 界面组合在主线程读取 Compose 状态（保持重组观察），后台线程读普通快照。 */
    fun current(): AppLang = if (onMainThread()) lang.value else currentValue

    /** 读取已保存语言；第一次进入（没有保存过）使用系统默认语言。 */
    fun load(ctx: Context) {
        ExtraUi.init(ctx)
        val code = sp(ctx).getString(KEY, null)
        val value = AppLang.fromCode(code) ?: AppLang.systemDefault()
        currentValue = value
        lang.value = value
    }

    fun set(ctx: Context, value: AppLang) {
        sp(ctx).edit().putString(KEY, value.code).apply()
        currentValue = value
        lang.value = value
    }
}

/** 界面文案表：zh-CN / zh-TW / zh-HK / en-US 四套。 */
object Strings {
    private fun p(cn: String, tw: String, hk: String, en: String): String =
        when (val lang = LangPrefs.current()) {
            AppLang.ZhCn -> cn
            AppLang.ZhTw -> tw
            AppLang.ZhHk -> hk
            AppLang.EnUs, AppLang.EnGb -> en
            else -> ExtraUi.lookup(lang.pack, en) ?: en
        }

    private fun pick(cn: String, tw: String, hk: String, en: String): String = p(cn, tw, hk, en)

    /* ---------------- 通用 ---------------- */
    val info get() = pick("信息", "資訊", "資訊", "Info")
    val home get() = pick("首页", "首頁", "首頁", "Home")
    val settings get() = pick("设置", "設定", "設定", "Settings")
    val logs get() = pick("日志", "日誌", "日誌", "Logs")
    val about get() = pick("关于", "關於", "關於", "About")
    val cancel get() = pick("取消", "取消", "取消", "Cancel")
    val confirm get() = pick("确认", "確認", "確認", "Confirm")
    val ok get() = pick("确定", "確定", "確定", "OK")
    val gotIt get() = pick("知道了", "知道了", "知道了", "Got it")
    val status get() = pick("状态", "狀態", "狀態", "Status")
    val back get() = pick("返回", "返回", "返回", "Back")

    /* ---------------- 信息页：服务器状态 ---------------- */
    val addServerInfo get() = pick("增加服务器信息", "增加伺服器資訊", "增加伺服器資訊", "Add Server")
    val serverDialogTitle get() = pick("服务器", "伺服器", "伺服器", "Server")
    val serverDialogPlaceholder get() = pick(
        "格式为192.168.0.1:19132", "格式為192.168.0.1:19132", "格式為192.168.0.1:19132",
        "Format: 192.168.0.1:19132",
    )
    val serverAddressInvalid get() = pick(
        "格式错误，请使用 192.168.0.1:19132 格式",
        "格式錯誤，請使用 192.168.0.1:19132 格式",
        "格式錯誤，請使用 192.168.0.1:19132 格式",
        "Invalid format, use 192.168.0.1:19132",
    )
    val serverQuerying get() = pick("查询中…", "查詢中…", "查詢中…", "Querying…")
    val serverOnline get() = pick("在线", "線上", "線上", "Online")
    val serverOffline get() = pick("离线", "離線", "離線", "Offline")
    val serverNoDetails get() = pick(
        "响应无详细信息", "回應無詳細資訊", "回應無詳細資訊", "No details in response",
    )
    fun serverOnlineWithPlayers(online: Int, max: Int) =
        pick("在线 $online/$max", "線上 $online/$max", "線上 $online/$max", "Online $online/$max")
    fun serverInfoMotd(s: String) =
        pick("MOTD：$s", "MOTD：$s", "MOTD：$s", "MOTD: $s")
    fun serverInfoVersion(ver: String, protocol: Int?) =
        if (protocol != null) pick("版本：$ver（协议 $protocol）", "版本：$ver（協定 $protocol）", "版本：$ver（協定 $protocol）", "Version: $ver (protocol $protocol)")
        else pick("版本：$ver", "版本：$ver", "版本：$ver", "Version: $ver")
    fun serverInfoPlayers(online: Int?, max: Int?) =
        pick(
            "玩家：${online ?: "?"}/${max ?: "?"}", "玩家：${online ?: "?"}/${max ?: "?"}",
            "玩家：${online ?: "?"}/${max ?: "?"}", "Players: ${online ?: "?"}/${max ?: "?"}",
        )
    val deleteServerTitle get() = pick("删除此服务器信息？", "刪除此伺服器資訊？", "刪除此伺服器資訊？", "Delete this server?")
    val delete get() = pick("删除", "刪除", "刪除", "Delete")
    fun serverInfoGamemode(s: String) =
        pick("模式：$s", "模式：$s", "模式：$s", "Gamemode: $s")
    fun serverInfoEdition(s: String) =
        pick("类型：$s", "類型：$s", "類型：$s", "Edition: $s")
    fun serverInfoWorld(s: String) =
        pick("世界：$s", "世界：$s", "世界：$s", "World: $s")
    fun serverInfoServerId(s: String) =
        pick("服务器ID：$s", "伺服器ID：$s", "伺服器ID：$s", "Server ID: $s")
    fun serverInfoLatency(ms: Long) =
        pick("延迟：${ms}ms", "延遲：${ms}ms", "延遲：${ms}ms", "Latency: ${ms}ms")

    /* ---------------- 首次启动须知 ---------------- */
    val statementTitle get() = pick("使用须知", "使用須知", "使用須知", "Notice Before Use")
    val statementAgree get() = pick("同意并前往授权", "同意並前往授權", "同意並前往授權", "Agree and grant permissions")
    val statementDisagree get() = pick("不同意并退出", "不同意並退出", "不同意並退出", "Disagree and exit")
    val statementContent get() = pick(
        "欢迎使用 BE挂机Bot。使用前请仔细阅读以下内容，继续使用即表示你已知悉并同意：\n\n" +
            "一、权限说明\n" +
            "本应用需要获取「所有文件访问」权限，用于读写日志目录 /sdcard/BotsFile/BotsLog；拒绝或未开启该权限将无法正常记录日志，部分功能也会受影响。\n\n" +
            "二、账号风险提示\n" +
            "请勿使用刚注册的 Microsoft 账号登录或挂机。新注册的账号立即用于挂机，很容易被微软风控检测并锁定，建议注册 2～3 个月后再使用。\n\n" +
            "三、免责声明\n" +
            "请务必遵守以上提示。若无视提示（包括但不限于使用新注册账号导致被锁定、账号异常等）造成的一切后果，均与作者无关。",
        "歡迎使用 BE掛機Bot。使用前請仔細閱讀以下內容，繼續使用即表示你已知悉並同意：\n\n" +
            "一、權限說明\n" +
            "本應用需要取得「所有檔案存取」權限，用於讀寫日誌目錄 /sdcard/BotsFile/BotsLog；拒絕或未開啟該權限將無法正常記錄日誌，部分功能也會受到影響。\n\n" +
            "二、帳號風險提示\n" +
            "請勿使用剛註冊的 Microsoft 帳號登入或掛機。新註冊的帳號立即用於掛機，很容易被微軟風控偵測並鎖定，建議註冊 2～3 個月後再使用。\n\n" +
            "三、免責聲明\n" +
            "請務必遵守以上提示。若無視提示（包括但不限於使用新註冊帳號導致被鎖定、帳號異常等）造成的一切後果，均與作者無關。",
        "歡迎使用 BE掛機Bot。使用前請仔細閱讀以下內容，繼續使用即表示你已知悉並同意：\n\n" +
            "一、權限說明\n" +
            "本應用需要取得「所有檔案存取」權限，用於讀寫日誌目錄 /sdcard/BotsFile/BotsLog；拒絕或未開啟該權限將無法正常記錄日誌，部分功能也會受到影響。\n\n" +
            "二、帳號風險提示\n" +
            "請勿使用剛註冊的 Microsoft 帳號登入或掛機。新註冊的帳號立即用於掛機，很容易被微軟風控偵測並鎖定，建議註冊 2～3 個月後再使用。\n\n" +
            "三、免責聲明\n" +
            "請務必遵守以上提示。若無視提示（包括但不限於使用新註冊帳號導致被鎖定、帳號異常等）造成的一切後果，均與作者無關。",
        "Welcome to BE AFK Bot. Please read the following carefully before use; continuing means you understand and agree:\n\n" +
            "1. Permissions\n" +
            "This app needs All Files Access to read and write the log directory /sdcard/BotsFile/BotsLog. Without it, logging and some features will not work properly.\n\n" +
            "2. Account risk\n" +
            "Do not sign in or run AFK with a newly registered Microsoft account. Newly created accounts used for AFK right away are easily flagged and locked by Microsoft risk control. Wait 2-3 months after registration before using it.\n\n" +
            "3. Disclaimer\n" +
            "Please follow the notice above. The author is not responsible for any consequences of ignoring it, including but not limited to account locks or abnormalities caused by using a newly registered account.",
    )

    /* ---------------- 信息页 ---------------- */
    val version get() = pick("版本", "版本", "版本", "Version")
    val logDirectory get() = pick("日志目录", "日誌目錄", "日誌目錄", "Log directory")
    val chatDirectory get() = pick("信息聊天目录", "聊天資訊目錄", "聊天資訊目錄", "Chat directory")
    val supportedProtocols get() = pick("支持协议", "支援協定", "支援協定", "Supported protocols")
    val logSize get() = pick("日志大小", "日誌大小", "日誌大小", "Log size")
    val recordSize get() = pick("记录大小", "紀錄大小", "紀錄大小", "Record size")
    val foregroundAfkService get() = pick("前台挂机服务", "前景掛機服務", "前景掛機服務", "Foreground AFK service")
    val running get() = pick("运行中", "運行中", "運行中", "Running")
    val stopped get() = pick("已停止", "已停止", "已停止", "Stopped")
    val noFiles get() = pick("暂无文件", "暫無檔案", "暫無檔案", "No files")
    val mainInfoPage get() = pick("主信息页", "主資訊頁", "主資訊頁", "Main info")
    val chatInfo get() = pick("聊天信息", "聊天資訊", "聊天資訊", "Chat")
    val coordinateInfo get() = pick("坐标信息", "座標資訊", "座標資訊", "Coordinates")
    val inventoryInfo get() = pick("背包信息", "背包資訊", "背包資訊", "Inventory")
    val switchInfoPage get() = pick("切换信息页", "切換資訊頁", "切換資訊頁", "Switch info page")
    val backToHome get() = pick("返回首页", "返回首頁", "返回首頁", "Back to home")
    fun tapSwitchAccount(name: String) =
        pick("点击切换在线账号：$name", "點擊切換線上帳號：$name", "點擊切換線上帳號：$name", "Tap to switch online account: $name")

    /* ---------------- 聊天 / 坐标 ---------------- */
    val serverChatInfo get() = pick("服务器聊天信息", "伺服器聊天資訊", "伺服器聊天資訊", "Server chat")
    val sendChat get() = pick("发送聊天", "傳送聊天", "傳送聊天", "Send chat")
    val inputChatMessage get() = pick("输入聊天内容", "輸入聊天內容", "輸入聊天內容", "Enter chat message")
    val send get() = pick("发送", "傳送", "傳送", "Send")
    val noChatMessages get() = pick("暂无聊天信息", "暫無聊天資訊", "暫無聊天資訊", "No chat messages")
    fun chatLogFileAt(path: String) =
        pick("聊天记录文件存放于$path", "聊天紀錄檔案存放於$path", "聊天紀錄檔案存放於$path", "Chat log file: $path")
    fun sendChatFailed(account: String) =
        pick("发送聊天失败：$account 未在线", "傳送聊天失敗：$account 未線上", "傳送聊天失敗：$account 未線上", "Failed to send chat: $account is offline")
    val playerCoordinates get() = pick("玩家坐标信息", "玩家座標資訊", "玩家座標資訊", "Player coordinates")
    val allPlayerPositions get() = pick("全部玩家位置", "全部玩家位置", "全部玩家位置", "All player positions")
    val noPlayerPositions get() = pick("暂无玩家位置", "暫無玩家位置", "暫無玩家位置", "No player positions")

    /* ---------------- 状态 ---------------- */
    val online get() = pick("在线", "線上", "線上", "Online")
    val connecting get() = pick("连接中", "連線中", "連線中", "Connecting")
    val offline get() = pick("离线", "離線", "離線", "Offline")
    fun statusText(status: String): String = when (status.lowercase(Locale.ROOT)) {
        "online" -> online
        "connecting" -> connecting
        else -> offline
    }

    /* ---------------- 日志页 / 对话框 ---------------- */
    val scriptLogs get() = pick("脚本日志", "腳本日誌", "腳本日誌", "Script logs")
    val errorLogs get() = pick("错误日志", "錯誤日誌", "錯誤日誌", "Error logs")
    val detailedLogs get() = pick("详细日志", "詳細日誌", "詳細日誌", "Detailed logs")
    val clearLogs get() = pick("清空日志", "清空日誌", "清空日誌", "Clear logs")
    val question get() = pick("疑问", "疑問", "疑問", "Help")
    val logsCleared get() = pick("已清空日志", "已清空日誌", "已清空日誌", "Logs cleared")
    val noLogs get() = pick("暂无日志", "暫無日誌", "暫無日誌", "No logs")
    val noErrors get() = pick("暂无错误", "暫無錯誤", "暫無錯誤", "No errors")
    val noDetailedLogs get() = pick("暂无详细日志", "暫無詳細日誌", "暫無詳細日誌", "No detailed logs")
    val detailLogWarnTitle get() = pick("日志内存爆炸?", "日誌記憶體爆炸?", "日誌記憶體爆炸?", "Log memory explosion?")
    val detailLogWarnSummary get() = pick(
        "杂鱼 该功能只调试使用喵\n你也不想你的内存爆炸吧喵",
        "雜魚 該功能只除錯使用喵\n你也不想你的記憶體爆炸吧喵",
        "雜魚 該功能只除錯使用喵\n你也不想你的記憶體爆炸吧喵",
        "This feature is for debugging only.\nYou don't want your memory to blow up, do you?",
    )
    val logHelpTitle get() = pick("疑问?", "疑問?", "疑問?", "Help?")
    val logHelpSummary get() = pick(
        "日志文件放于sdcard/BotsFile/BotsLog/路径下\n" +
            "be_afk.log为详细日志\n" +
            "清除日志为清除sdcard/BotsFile/BotsLog/下所有文件\n" +
            "详细日志里有服务器发出的各种数据\n" +
            "聊天文件存放/sdcard/BotsFile/ChatMessages/账号名字",
        "日誌檔案放於sdcard/BotsFile/BotsLog/路徑下\n" +
            "be_afk.log為詳細日誌\n" +
            "清除日誌為清除sdcard/BotsFile/BotsLog/下所有檔案\n" +
            "詳細日誌裡有伺服器發出的各種資料\n" +
            "聊天檔案存放/sdcard/BotsFile/ChatMessages/帳號名字",
        "日誌檔案放於sdcard/BotsFile/BotsLog/路徑下\n" +
            "be_afk.log為詳細日誌\n" +
            "清除日誌為清除sdcard/BotsFile/BotsLog/下所有檔案\n" +
            "詳細日誌裡有伺服器發出的各種資料\n" +
            "聊天檔案存放/sdcard/BotsFile/ChatMessages/帳號名字",
        "Log files are stored under sdcard/BotsFile/BotsLog/\n" +
            "be_afk.log is the detailed log\n" +
            "Clear logs removes all files under sdcard/BotsFile/BotsLog/\n" +
            "Detailed logs contain all data sent by the server\n" +
            "Chat files are stored at /sdcard/BotsFile/ChatMessages/<account name>",
    )

    /* ---------------- 首页 / 账号 ---------------- */
    val loginMicrosoft get() = pick("登录微软账号", "登入微軟帳號", "登入微軟帳號", "Sign in with Microsoft")
    val loggingIn get() = pick("正在登录…", "正在登入…", "正在登入…", "Signing in…")
    val loginHint get() = pick("在 App 内完成微软授权", "在 App 內完成微軟授權", "在 App 內完成微軟授權", "Complete Microsoft authorization in the app")
    val loginOpening get() = pick("正在打开授权页面…", "正在開啟授權頁面…", "正在開啟授權頁面…", "Opening authorization page…")
    val loginAuthorizing get() = pick("在页面内完成授权", "在頁面內完成授權", "在頁面內完成授權", "Complete authorization on the page")
    val loginFinishing get() = pick("正在完成登录…", "正在完成登入…", "正在完成登入…", "Finishing sign-in…")
    fun loginDone(name: String) = pick("已登录：$name", "已登入：$name", "已登入：$name", "Signed in: $name")
    fun loginFailed(message: String) =
        pick("登录失败：$message", "登入失敗：$message", "登入失敗：$message", "Sign-in failed: $message")
    val afk get() = pick("挂机", "掛機", "掛機", "AFK")
    val noOnlineAccounts get() = pick("暂无在线账号", "暫無線上帳號", "暫無線上帳號", "No online accounts")
    val noAccountsHint get() = pick(
        "还没有登录账号，先在上方登录微软账号",
        "還沒有登入帳號，先在上方登入微軟帳號",
        "還沒有登入帳號，先在上方登入微軟帳號",
        "No accounts yet. Sign in with Microsoft above first.",
    )
    val startAll get() = pick("全部上线", "全部上線", "全部上線", "Start all")
    val stopAll get() = pick("全部下线", "全部下線", "全部下線", "Stop all")
    fun accountSummary(statusText: String, uptime: String) = pick(
        "状态：$statusText · 在线时间：$uptime",
        "狀態：$statusText · 線上時間：$uptime",
        "狀態：$statusText · 上線時間：$uptime",
        "Status: $statusText · Online for $uptime",
    )
    val logStartingAll get() = pick("全部上线", "全部上線", "全部上線", "Start all")
    val logStoppingAll get() = pick("全部下线（强制下线）", "全部下線（強制下線）", "全部下線（強制下線）", "Stop all (force stop)")

    /* ---------------- 账号设置页 ---------------- */
    val serverAddress get() = pick("服务器地址", "伺服器位址", "伺服器位址", "Server address")
    val port get() = pick("端口", "連接埠", "連接埠", "Port")
    val protocolMc get() = pick("协议包(MC版本)", "協定包(MC 版本)", "協定包(MC 版本)", "Protocol (MC version)")
    val reconnectMin get() = pick("下限(秒)", "下限(秒)", "下限(秒)", "Min (s)")
    val reconnectMax get() = pick("上限(秒)", "上限(秒)", "上限(秒)", "Max (s)")
    val joinDelay get() = pick(
        "全部上线时，每秒间隔(秒)",
        "全部上線時，每秒間隔(秒)",
        "全部上線時，每秒間隔(秒)",
        "Delay between accounts (s)",
    )
    val save get() = pick("保存", "儲存", "儲存", "Save")
    val startAfk get() = pick("启动挂机", "啟動掛機", "啟動掛機", "Start AFK")
    val stopAfk get() = pick("停止挂机", "停止掛機", "停止掛機", "Stop AFK")
    val forceStop get() = pick("强制停止", "強制停止", "強制停止", "Force stop")
    val removeAccount get() = pick("移除账号", "移除帳號", "移除帳號", "Remove account")
    val afkStatus get() = pick("挂机状态", "掛機狀態", "掛機狀態", "AFK status")
    val noOutput get() = pick("暂无输出", "暫無輸出", "暫無輸出", "No output")
    val refreshLogin get() = pick("刷新登录凭证", "重新整理登入憑證", "重新整理登入憑證", "Refresh sign-in")
    val refreshLoginHint get() = pick(
        "静默刷新该账号的 Microsoft 登录凭证，无需重新选择账号",
        "靜默重新整理該帳號的 Microsoft 登入憑證，無需重新選擇帳號",
        "靜默重新整理該帳號的 Microsoft 登入憑證，無需重新選擇帳號",
        "Silently refresh this account's Microsoft sign-in without choosing the account again",
    )
    val refreshingLogin get() = pick("正在静默刷新登录凭证…", "正在靜默重新整理登入憑證…", "正在靜默重新整理登入憑證…", "Silently refreshing sign-in…")
    val refreshLoginDone get() = pick("登录凭证已刷新", "登入憑證已重新整理", "登入憑證已重新整理", "Sign-in refreshed")
    val refreshLoginFailed get() = pick(
        "登录凭证刷新失败，请重新登录该账号",
        "登入憑證重新整理失敗，請重新登入該帳號",
        "登入憑證重新整理失敗，請重新登入該帳號",
        "Failed to refresh sign-in. Please sign in to this account again.",
    )
    fun removeConfirm(name: String) = pick(
        "确定要把 $name 从本机移除吗？该账号的挂机配置也会一并清除。",
        "確定要把 $name 從本機移除嗎？該帳號的掛機設定也會一併清除。",
        "確定要把 $name 從本機移除嗎？該帳號的掛機設定也會一併清除。",
        "Remove $name from this device? Its AFK configuration will also be cleared.",
    )
    fun logRemoveAccount(name: String) =
        pick("移除账号：$name", "移除帳號：$name", "移除帳號：$name", "Remove account: $name")
    fun logSaveConfig(name: String, host: String, port: Int) = pick(
        "保存挂机配置：$name $host:$port",
        "儲存掛機設定：$name $host:$port",
        "儲存掛機設定：$name $host:$port",
        "Saved AFK config: $name $host:$port",
    )
    fun logStopAfk(name: String) =
        pick("停止挂机：$name", "停止掛機：$name", "停止掛機：$name", "Stop AFK: $name")
    fun logStartAfk(name: String, host: String, port: Int, protocol: Int) = pick(
        "启动挂机：$name $host:$port 协议 $protocol",
        "啟動掛機：$name $host:$port 協定 $protocol",
        "啟動掛機：$name $host:$port 協定 $protocol",
        "Start AFK: $name $host:$port protocol $protocol",
    )
    fun logForceStopAfk(name: String) =
        pick("强制停止挂机：$name", "強制停止掛機：$name", "強制停止掛機：$name", "Force stop AFK: $name")
    fun savedConfig(host: String, port: Int, protocol: Int) = pick(
        "已保存配置：$host:$port 协议 $protocol",
        "已儲存設定：$host:$port 協定 $protocol",
        "已儲存設定：$host:$port 協定 $protocol",
        "Config saved: $host:$port protocol $protocol",
    )
    fun startedAfk(host: String, port: Int, protocol: Int) = pick(
        "启动挂机：$host:$port 协议 $protocol",
        "啟動掛機：$host:$port 協定 $protocol",
        "啟動掛機：$host:$port 協定 $protocol",
        "Start AFK: $host:$port protocol $protocol",
    )
    val stoppedAfk get() = pick("已停止挂机", "已停止掛機", "已停止掛機", "AFK stopped")
    val forceStoppedAfk get() = pick("强制停止挂机（含自动重连）", "強制停止掛機（含自動重連）", "強制停止掛機（含自動重連）", "Force stopped AFK (including auto-reconnect)")

    /* ---------------- 登录页 ---------------- */
    val microsoftLogin get() = pick("微软登录", "微軟登入", "微軟登入", "Microsoft sign-in")
    val openInBrowser get() = pick("浏览器打开", "在瀏覽器開啟", "在瀏覽器開啟", "Open in browser")

    /* ---------------- 设置页 ---------------- */
    val afkService get() = pick("挂机服务", "掛機服務", "掛機服務", "AFK service")
    fun heartbeatInfo(ticks: Long, interval: Long) = pick(
        "心跳 $ticks 次 · 间隔 $interval ms",
        "心跳 $ticks 次 · 間隔 $interval ms",
        "心跳 $ticks 次 · 間隔 $interval ms",
        "Heartbeat $ticks · Interval $interval ms",
    )
    val serviceDescription get() = pick(
        "常驻通知 + 自适应心跳，界面退到后台也继续跑",
        "常駐通知 + 自適應心跳，介面退到背景也繼續執行",
        "常駐通知 + 自適應心跳，介面退到背景也繼續執行",
        "Persistent notification + adaptive heartbeat; keeps running in background",
    )
    val baseIntervalTitle get() = pick("心跳基准间隔", "心跳基準間隔", "心跳基準間隔", "Base heartbeat interval")
    val baseIntervalSummary get() = pick(
        "前后台都用这个值，任务越贵自动拉长",
        "前後台都用這個值，任務越重自動拉長",
        "前後台都用這個值，任務越重自動拉長",
        "Used in foreground and background; extends automatically for heavy tasks",
    )
    val unattackableTitle get() = pick("无法被攻击", "無法被攻擊", "無法被攻擊", "Cannot be attacked")
    val unattackableSummary get() = pick(
        "开启：不修复此问题（默认）；关闭：自动修复",
        "開啟：不修復此問題（預設）；關閉：自動修復",
        "開啟：不修復此問題（預設）；關閉：自動修復",
        "On: keep unfixed (default); Off: auto fix",
    )
    val appearance get() = pick("外观", "外觀", "外觀", "Appearance")
    val barStyle get() = pick("底栏样式", "底欄樣式", "底欄樣式", "Bottom bar style")
    val barLiquidGlass get() = pick("液态玻璃底栏", "液態玻璃底欄", "液態玻璃底欄", "Liquid glass bar")
    val barCoui get() = pick("COUI 底栏", "COUI 底欄", "COUI 底欄", "COUI bar")
    val barFixed get() = pick("固定底栏", "固定底欄", "固定底欄", "Fixed bar")
    val background get() = pick("背景", "背景", "背景", "Background")
    val bgLight get() = pick("浅色", "淺色", "淺色", "Light")
    val bgDark get() = pick("深色", "深色", "深色", "Dark")
    val bgCustom get() = pick("自定义", "自訂", "自訂", "Custom")
    val bgAlbum get() = pick("相册图片", "相簿圖片", "相簿圖片", "Photo from gallery")
    val bgPureBlack get() = pick("纯黑", "純黑", "純黑", "Pure black")
    val bgPureWhite get() = pick("纯白", "純白", "純白", "Pure white")
    val changeBackgroundImage get() = pick("更换背景图片", "更換背景圖片", "更換背景圖片", "Change background image")
    val changeBackgroundImageSummary get() = pick(
        "重新从相册选一张，会再走一次裁剪",
        "重新從相簿選一張，會再進行一次裁剪",
        "重新從相簿選一張，會再進行一次裁剪",
        "Pick a new image from the gallery and crop it again",
    )
    val cardBlur get() = pick("卡片模糊度", "卡片模糊度", "卡片模糊度", "Card blur")
    val cardBlurSummary get() = pick(
        "磨砂玻璃的模糊量，0 就是完全清晰",
        "磨砂玻璃的模糊量，0 就是完全清晰",
        "磨砂玻璃的模糊量，0 就是完全清晰",
        "Frosted glass blur amount; 0 means completely clear",
    )
    val cardTint get() = pick("卡片黑白值", "卡片黑白值", "卡片黑白值", "Card tint")
    val tintDarkSummary get() = pick("偏黑，压住亮底图", "偏黑，壓住亮底圖", "偏黑，壓住亮底圖", "Darker: tones down bright backgrounds")
    val tintLightSummary get() = pick("偏白，压住暗底图", "偏白，壓住暗底圖", "偏白，壓住暗底圖", "Lighter: tones down dark backgrounds")
    val tintGlassSummary get() = pick(
        "纯玻璃，只有模糊没有底色",
        "純玻璃，只有模糊沒有底色",
        "純玻璃，只有模糊沒有底色",
        "Pure glass: blur only, no tint",
    )
    val language get() = pick("语言设置", "語言設定", "語言設定", "Language")

    /* ---------------- 关于页 ---------------- */
    val aboutAuthor get() = pick("关于作者", "關於作者", "關於作者", "About the author")
    val openSourceLicense get() = pick("开源许可", "開源授權", "開源授權", "Open Source License")
    val thirdPartyLicense get() = pick("第三方开源许可", "第三方開源授權", "第三方開源授權", "Third-Party Open Source Licenses")

    /* ---------------- 更新 ---------------- */
    val checkUpdate get() = pick("检查更新", "檢查更新", "檢查更新", "Check for updates")
    val checking get() = pick("检查中…", "檢查中…", "檢查中…", "Checking…")
    val alreadyLatest get() = pick("已是最新版本", "已是最新版本", "已是最新版本", "Up to date")
    fun currentVersion(version: String) =
        pick("当前 $version", "目前 $version", "目前 $version", "Current $version")
    fun newVersion(version: String) =
        pick("发现新版本 $version", "發現新版本 $version", "發現新版本 $version", "New version $version")
    fun updateDialogTitle(version: String) =
        pick("发现新版本 $version", "發現新版本 $version", "發現新版本 $version", "New version $version available")
    fun updateFile(name: String) =
        pick("安装包：$name", "安裝包：$name", "安裝包：$name", "Package: $name")
    fun downloadingProgress(progress: Int) =
        pick("正在下载更新 $progress%", "正在下載更新 $progress%", "正在下載更新 $progress%", "Downloading update $progress%")
    val browserUpdate get() = pick("浏览器", "瀏覽器", "瀏覽器", "Browser")
    val updateNow get() = pick("更新", "更新", "更新", "Update")
    val updating get() = pick("下载中…", "下載中…", "下載中…", "Downloading…")
    val updateDownloadFailed get() = pick(
        "更新下载失败，请检查网络后重试",
        "更新下載失敗，請檢查網路後重試",
        "更新下載失敗，請檢查網路後重試",
        "Update download failed. Check your network and try again.",
    )
    val installPermissionTip get() = pick(
        "请在系统设置中允许安装未知应用后，再次点击更新",
        "請在系統設定中允許安裝未知應用程式後，再次點擊更新",
        "請在系統設定中允許安裝未知應用程式後，再次點擊更新",
        "Please allow installing unknown apps in system settings, then tap Update again.",
    )

    /* ---------------- 背景裁剪页 ---------------- */
    val cropBackground get() = pick("裁剪背景", "裁剪背景", "裁剪背景", "Crop background")
    val cropGestureHint get() = pick("拖动移动 · 双指缩放", "拖曳移動 · 雙指縮放", "拖曳移動 · 雙指縮放", "Drag to move · Pinch to zoom")
    val done get() = pick("完成", "完成", "完成", "Done")

    /* ---------------- 背包页 ---------------- */
    val inventoryLabel get() = pick("背包", "背包", "背包", "Inventory")
    val experienceTotal get() = pick("经验总数值", "經驗總數值", "經驗總數值", "Total experience")
    val experienceLevel get() = pick("等级", "等級", "等級", "Level")
    val experiencePercent get() = pick("百分比", "百分比", "百分比", "Percentage")
    val experienceTotalValue get() = pick("总数值", "總數值", "總數值", "Total value")
    val hotbarSelectTitle get() = pick("手持物品选择格", "手持物品選擇格", "手持物品選擇格", "Held item slot")
    val hotbarSelectField get() = pick("快捷栏格（1~9）", "快捷欄格（1~9）", "快捷欄格（1~9）", "Hotbar slot (1-9)")
    val syncingInventory get() = pick("正在同步背包…", "正在同步背包…", "正在同步背包…", "Syncing inventory…")
    val accountStatus get() = pick("账号状态", "帳號狀態", "帳號狀態", "Account status")
    val inventoryShowAfterOnline get() = pick(
        "账号重新上线后自动显示背包",
        "帳號重新上線後自動顯示背包",
        "帳號重新上線後自動顯示背包",
        "Inventory appears automatically after the account is online again",
    )
    val handItem get() = pick("手持物品", "手持物品", "手持物品", "Held item")
    val putBack get() = pick("放回", "放回", "放回", "Put back")
    val unknownItem get() = pick("未知物品", "未知物品", "未知物品", "Unknown item")
    fun selectedHint(name: String, count: Int) = pick(
        "已选中：$name ×$count，点击其他格子互换位置或移动；再点一次取消选择。",
        "已選中：$name ×$count，點擊其他格子互換位置或移動；再點一次取消選擇。",
        "已選中：$name ×$count，點擊其他格子互換位置或移動；再點一次取消選擇。",
        "Selected: $name ×$count. Tap another slot to swap or move; tap again to deselect.",
    )
    val inventoryGestureHint get() = pick(
        "点按物品拿起整组，再点目标格放下/合并/互换；长按物品左右滑动选择拆分数量，松手后再点目标格放下；手持物品时可直接点或拖到格子。",
        "點按物品拿起整組，再點目標格放下/合併/互換；長按物品左右滑動選擇拆分數量，鬆手後再點目標格放下；手持物品時可直接點或拖到格子。",
        "點按物品拿起整組，再點目標格放下/合併/互換；長按物品左右滑動選擇拆分數量，鬆手後再點目標格放下；手持物品時可直接點或拖到格子。",
        "Tap a slot to pick up the stack, then tap a target slot to place, merge, or swap. Long-press a stack and slide left/right to choose a split amount, release, then tap a target slot. While holding an item you can tap or drag it onto a slot.",
    )
    val inventoryEmptyHint get() = pick(
        "背包暂无物品（服务端同步后显示）",
        "背包暫無物品（伺服器同步後顯示）",
        "背包暫無物品（伺服器同步後顯示）",
        "No items in inventory (shown after server sync)",
    )
    val itemInfo get() = pick("物品信息", "物品資訊", "物品資訊", "Item info")
    val itemName get() = pick("名称", "名稱", "名稱", "Name")
    val itemPosition get() = pick("位置", "位置", "位置", "Position")
    val itemCount get() = pick("数量", "數量", "數量", "Count")
    val durability get() = pick("耐久度", "耐久度", "耐久度", "Durability")
    fun damaged(amount: Int) = pick("已损耗 $amount", "已損耗 $amount", "已損耗 $amount", "Damage: $amount")
    val itemIdData get() = pick("物品 ID / 数据值", "物品 ID / 資料值", "物品 ID / 資料值", "Item ID / data value")
    val slotHelmet get() = pick("头盔", "頭盔", "頭盔", "Helmet")
    val slotChestplate get() = pick("胸甲", "胸甲", "胸甲", "Chestplate")
    val slotLeggings get() = pick("护腿", "護腿", "護腿", "Leggings")
    val slotBoots get() = pick("靴子", "靴子", "靴子", "Boots")
    fun armorSlot(slot: Int) = pick("盔甲$slot", "盔甲$slot", "盔甲$slot", "Armor $slot")
    val offhand get() = pick("副手", "副手", "副手", "Offhand")
    val cursorHand get() = pick("光标（手持）", "游標（手持）", "游標（手持）", "Cursor (held)")
    fun hotbar(slot: Int) = pick("快捷栏 ${slot + 1}", "快捷欄 ${slot + 1}", "快捷欄 ${slot + 1}", "Hotbar ${slot + 1}")
    fun inventoryRowCol(row: Int, col: Int) = pick(
        "背包 $row 行 $col 列",
        "背包 $row 行 $col 列",
        "背包 $row 行 $col 列",
        "Inventory row $row col $col",
    )
    fun containerSlot(container: Int, slot: Int) = pick(
        "容器 $container 槽 $slot",
        "容器 $container 槽 $slot",
        "容器 $container 槽 $slot",
        "Container $container slot $slot",
    )

    /* ---------------- 前台服务通知 ---------------- */
    val notificationChannelName get() = pick("挂机服务", "掛機服務", "掛機服務", "AFK service")
    val notificationChannelDesc get() = pick(
        "常驻通知，关闭它服务就会被系统降级",
        "常駐通知，關閉它服務就會被系統降級",
        "常駐通知，關閉它服務就會被系統降級",
        "Persistent notification; disabling it lets the system downgrade the service",
    )
    val notificationTitle get() = pick("挂机中", "掛機中", "掛機中", "AFK running")
    val notificationStop get() = pick("停止", "停止", "停止", "Stop")
    fun notificationText(ticks: Long, interval: Long) = pick(
        "心跳 $ticks · 间隔 ${interval}ms",
        "心跳 $ticks · 間隔 ${interval}ms",
        "心跳 $ticks · 間隔 ${interval}ms",
        "Heartbeat $ticks · Interval ${interval}ms",
    )

    /* ---------------- 0.9.68 多语言补充：内核 / 登录 / 凭证日志 ---------------- */
    val kernelInitialized get() = pick("内核已初始化", "內核已初始化", "內核已初始化", "Core initialized")
    fun kernelInitFailed(detail: String) = pick(
        "内核初始化失败：$detail", "內核初始化失敗：$detail", "內核初始化失敗：$detail",
        "Core initialization failed: $detail",
    )
    val logLoginOpening get() = pick(
        "正在打开微软授权页面…", "正在開啟微軟授權頁面…", "正在開啟微軟授權頁面…",
        "Opening Microsoft authorization page…",
    )
    val loginAuthStateFailed get() = pick(
        "授权状态校验失败，请重新登录", "授權狀態校驗失敗，請重新登入", "授權狀態校驗失敗，請重新登入",
        "Authorization state verification failed. Please sign in again.",
    )
    val loginNoCode get() = pick(
        "微软未返回授权码，请重新登录", "微軟未回傳授權碼，請重新登入", "微軟未回傳授權碼，請重新登入",
        "Microsoft did not return an authorization code. Please sign in again.",
    )
    val logLoginExchangingMsa get() = pick(
        "授权完成，正在换取微软账号…", "授權完成，正在換取微軟帳號…", "授權完成，正在換取微軟帳號…",
        "Authorization complete; exchanging for Microsoft account…",
    )
    val logLoginExchangingGame get() = pick(
        "正在换取游戏身份…", "正在換取遊戲身分…", "正在換取遊戲身分…",
        "Exchanging for game identity…",
    )
    val loginDefaultName get() = pick("未命名账号", "未命名帳號", "未命名帳號", "Unnamed account")
    val loginNoAccountId get() = pick(
        "微软未返回账号标识", "微軟未回傳帳號識別碼", "微軟未回傳帳號識別碼",
        "Microsoft did not return an account identifier",
    )
    fun loginAccountSaved(name: String) = pick(
        "账号已保存：$name", "帳號已儲存：$name", "帳號已儲存：$name", "Account saved: $name",
    )
    val loginCancelled get() = pick("已取消登录", "已取消登入", "已取消登入", "Sign-in cancelled")
    val loginErrNetwork get() = pick(
        "无法连接微软服务器，请检查网络", "無法連線微軟伺服器，請檢查網路", "無法連線微軟伺服器，請檢查網路",
        "Cannot connect to Microsoft servers. Check your network.",
    )
    val loginErrTimeout get() = pick(
        "连接超时，请检查网络后重试", "連線逾時，請檢查網路後重試", "連線逾時，請檢查網路後重試",
        "Connection timed out. Check your network and try again.",
    )
    val loginErrSsl get() = pick(
        "与微软的安全连接建立失败", "與微軟的安全連線建立失敗", "與微軟的安全連線建立失敗",
        "Failed to establish a secure connection with Microsoft",
    )
    val loginErrSessionExpired get() = pick(
        "登录会话已过期，请重新登录", "登入工作階段已過期，請重新登入", "登入工作階段已過期，請重新登入",
        "Sign-in session expired. Please sign in again.",
    )
    val loginErrDenied get() = pick(
        "登录被拒绝", "登入被拒絕", "登入被拒絕", "Sign-in was denied",
    )
    val loginErrMicrosoft get() = pick(
        "微软登录失败", "微軟登入失敗", "微軟登入失敗", "Microsoft sign-in failed",
    )
    val loginErrRetry get() = pick(
        "登录失败，请重试", "登入失敗，請重試", "登入失敗，請重試", "Sign-in failed. Please try again.",
    )

    /* ---------------- 0.9.68 在线凭证日志 ---------------- */
    val credsEmpty get() = pick(
        "Online: 会话凭证为空（serialized 空白），回退离线",
        "Online: 工作階段憑證為空（serialized 空白），回退離線",
        "Online: 工作階段憑證為空（serialized 空白），回退離線",
        "Online: session credentials are empty (blank serialized), falling back to offline",
    )
    val credsNoKeyPair get() = pick(
        "Online: sessionKeyPair 为空，回退离线",
        "Online: sessionKeyPair 為空，回退離線",
        "Online: sessionKeyPair 為空，回退離線",
        "Online: sessionKeyPair is empty, falling back to offline",
    )
    fun credsKeyType(type: String?) = pick(
        "Online: 会话私钥类型非 ECPrivateKey（实际 $type），回退离线",
        "Online: 工作階段私鑰類型非 ECPrivateKey（實際 $type），回退離線",
        "Online: 工作階段私鑰類型非 ECPrivateKey（實際 $type），回退離線",
        "Online: session private key is not ECPrivateKey (actual $type), falling back to offline",
    )
    val credsNoScalar get() = pick(
        "Online: 私钥标量 getS() 为 null，回退离线",
        "Online: 私鑰純量 getS() 為 null，回退離線",
        "Online: 私鑰純量 getS() 為 null，回退離線",
        "Online: private key scalar getS() is null, falling back to offline",
    )
    val credsNoMpToken get() = pick(
        "Online: multiplayer token 为空（刷新未返回有效 token），回退离线",
        "Online: multiplayer token 為空（重新整理未回傳有效 token），回退離線",
        "Online: multiplayer token 為空（重新整理未回傳有效 token），回退離線",
        "Online: multiplayer token is empty (refresh returned no valid token), falling back to offline",
    )
    val credsNoCertChain get() = pick(
        "Online: 证书链为空（mojangJwt/identityJwt 缺失），无法完成在线认证，回退离线",
        "Online: 憑證鏈為空（mojangJwt/identityJwt 缺失），無法完成線上認證，回退離線",
        "Online: 憑證鏈為空（mojangJwt/identityJwt 缺失），無法完成線上認證，回退離線",
        "Online: certificate chain is empty (mojangJwt/identityJwt missing); online auth cannot complete, falling back to offline",
    )
    fun credsRefreshed(xuid: String, name: String) = pick(
        "Online: 登录凭证已静默刷新（xuid=$xuid, name=$name）",
        "Online: 登入憑證已靜默重新整理（xuid=$xuid, name=$name）",
        "Online: 登入憑證已靜默重新整理（xuid=$xuid, name=$name）",
        "Online: credentials silently refreshed (xuid=$xuid, name=$name)",
    )
    fun credsValid(xuid: String, name: String) = pick(
        "Online: 凭证有效，无需刷新（xuid=$xuid, name=$name）",
        "Online: 憑證有效，無需重新整理（xuid=$xuid, name=$name）",
        "Online: 憑證有效，無需重新整理（xuid=$xuid, name=$name）",
        "Online: credentials valid, no refresh needed (xuid=$xuid, name=$name)",
    )
    fun credsExpired(detail: String) = pick(
        "Online: 登录凭证已过期且无法静默刷新，请重新登录该账号（$detail）",
        "Online: 登入憑證已過期且無法靜默重新整理，請重新登入該帳號（$detail）",
        "Online: 登入憑證已過期且無法靜默重新整理，請重新登入該帳號（$detail）",
        "Online: credentials expired and silent refresh failed; please sign in to this account again ($detail)",
    )
    fun credsExtractFailed(detail: String) = pick(
        "Online: 静默刷新/提取凭证失败：$detail",
        "Online: 靜默重新整理/提取憑證失敗：$detail",
        "Online: 靜默重新整理/提取憑證失敗：$detail",
        "Online: silent refresh/extract credentials failed: $detail",
    )
    fun credsRefreshException(detail: String) = pick(
        "Online: 刷新登录凭证异常：$detail",
        "Online: 重新整理登入憑證異常：$detail",
        "Online: 重新整理登入憑證異常：$detail",
        "Online: refresh credentials error: $detail",
    )
    fun protocolVersionLabel(version: String, protocol: Int) = pick(
        "$version（协议 $protocol）", "$version（協定 $protocol）", "$version（協定 $protocol）",
        "$version (protocol $protocol)",
    )
    val chatDirectoryPathHint get() = pick(
        "/sdcard/BotsFile/ChatMessages/账号名字",
        "/sdcard/BotsFile/ChatMessages/帳號名字",
        "/sdcard/BotsFile/ChatMessages/帳號名字",
        "/sdcard/BotsFile/ChatMessages/<account name>",
    )
    fun unknownPlayer(id: String) = pick(
        "未知玩家($id)", "未知玩家($id)", "未知玩家($id)", "Unknown player ($id)",
    )
}
