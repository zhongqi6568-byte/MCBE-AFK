package com.be.afk

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

/** 一条服务器聊天消息（来自内核 TextPacket 解析）。 */
data class ChatLine(val id: Long, val time: String, val text: String)

/** 一个玩家的位置（真实名字 + 坐标）。 */
data class PlayerPos(val name: String, val x: Double, val y: Double, val z: Double)

/** 背包/盔甲/副手里的一个非空物品格（内核解析 InventoryContent/Slot/MobEquipment）。 */
data class InvSlot(
    val container: Int,
    val slot: Int,
    val id: Int,
    val count: Int,
    val aux: Int,
    val name: String,
    val maxStack: Int = 64,
    val maxDurability: Int = 0,
    val damage: Int = 0,
    val durability: Int = 0,
) {
    val hasDurability: Boolean get() = maxDurability > 0

    fun copyCount(newCount: Int): InvSlot = copy(count = newCount)

    companion object {
        fun parse(o: JSONObject, forcedContainer: Int? = null, forcedSlot: Int? = null): InvSlot? {
            val id = o.optInt("id", 0)
            val count = o.optInt("count", 0)
            if (id == 0 || count <= 0) return null
            return InvSlot(
                container = forcedContainer ?: o.optInt("container", 0),
                slot = forcedSlot ?: o.optInt("slot", 0),
                id = id,
                count = count,
                aux = o.optInt("aux", 0),
                name = o.optString("name", ""),
                maxStack = o.optInt("max_stack", 64).coerceAtLeast(1),
                maxDurability = o.optInt("max_durability", 0),
                damage = o.optInt("damage", 0),
                durability = o.optInt("durability", 0),
            )
        }
    }
}

/** 升级到下一级所需经验（原版曲线：0-14 级 2L+7；15-29 级 5L-38；30 级起 9L-158）。 */
private fun xpNeededForNextLevel(level: Int): Long {
    val l = level.coerceAtLeast(0).toLong()
    return when {
        l < 15 -> 2L * l + 7L
        l < 30 -> 5L * l - 38L
        else -> 9L * l - 158L
    }
}

/** 从 0 级升到指定等级所需的累计经验（原版公式）。 */
private fun totalXpForLevel(level: Int): Long {
    val l = level.coerceAtLeast(0).toDouble()
    return when {
        level <= 16 -> (l * l + 6.0 * l).toLong()
        level <= 31 -> (2.5 * l * l - 40.5 * l + 360.0).toLong()
        else -> (4.5 * l * l - 162.5 * l + 2220.0).toLong()
    }
}

/** 背包页轻量快照（内核 inventory_json，只含一个账号的背包 + 光标 + 经验属性）。 */
data class InvSnapshot(
    val status: String,
    val online: Boolean,
    val selectedHotbar: Int,
    val cursor: InvSlot?,
    val inventory: List<InvSlot>,
    val expLevel: Int? = null,
    val expProgress: Float? = null,
) {
    /** 按 (container, slot) 快速查找物品。 */
    fun slotMap(): Map<Pair<Int, Int>, InvSlot> =
        inventory.associateBy { it.container to it.slot }

    /** 按原版经验曲线换算的总经验值；服务端未下发等级时为 null。 */
    val expTotal: Long?
        get() {
            val lvl = expLevel ?: return null
            val p = (expProgress ?: 0f).coerceIn(0f, 1f)
            return totalXpForLevel(lvl) + (p * xpNeededForNextLevel(lvl)).roundToLong()
        }

    companion object {
        fun parse(json: String?): InvSnapshot? {
            if (json.isNullOrBlank() || json == "null") return null
            return try {
                val o = JSONObject(json)
                val list = ArrayList<InvSlot>()
                val arr = o.optJSONArray("inventory")
                if (arr != null) for (i in 0 until arr.length()) {
                    val it = arr.optJSONObject(i) ?: continue
                    InvSlot.parse(it)?.let { s -> list.add(s) }
                }
                val cursor = o.optJSONObject("cursor")?.let {
                    InvSlot.parse(it, forcedContainer = -1, forcedSlot = 0)
                }
                val expLevel = if (o.has("exp_level") && !o.isNull("exp_level")) {
                    o.optInt("exp_level")
                } else {
                    null
                }
                val expProgress = if (o.has("exp_progress") && !o.isNull("exp_progress")) {
                    o.optDouble("exp_progress").toFloat()
                } else {
                    null
                }
                InvSnapshot(
                    status = o.optString("status", "offline"),
                    online = o.optBoolean("online", false),
                    selectedHotbar = o.optInt("selected_hotbar", 0),
                    cursor = cursor,
                    inventory = list,
                    expLevel = expLevel,
                    expProgress = expProgress,
                )
            } catch (_: Throwable) {
                null
            }
        }
    }
}

/** One bot's public snapshot, parsed from the Rust snapshot JSON. */
data class BotView(
    val name: String,
    val host: String,
    val port: Int,
    val status: String,
    val position: DoubleArray?,
    val onlineSinceMs: Long,
    val chat: List<ChatLine>,
    val players: List<PlayerPos>,
    val inventory: List<InvSlot>,
    val selectedHotbar: Int,
    val log: List<String>,
    val detail: List<String>,
    val useAccount: Boolean,
) {
    companion object {
        fun parseList(json: String?): List<BotView> {
            if (json.isNullOrEmpty()) return emptyList()
            val out = ArrayList<BotView>()
            try {
                val arr = JSONArray(json)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val p = o.optJSONArray("position")
                    val pos = if (p != null && p.length() >= 3)
                        doubleArrayOf(p.optDouble(0), p.optDouble(1), p.optDouble(2)) else null
                    val chat = ArrayList<ChatLine>()
                    val ca = o.optJSONArray("chat")
                    if (ca != null) for (j in 0 until ca.length()) {
                        val c = ca.optJSONObject(j) ?: continue
                        chat.add(
                            ChatLine(
                                id = c.optLong("id", 0L),
                                time = c.optString("time", ""),
                                text = c.optString("text", ""),
                            )
                        )
                    }
                    val players = ArrayList<PlayerPos>()
                    val pa = o.optJSONArray("players")
                    if (pa != null) for (j in 0 until pa.length()) {
                        val p = pa.optJSONObject(j) ?: continue
                        players.add(
                            PlayerPos(
                                name = p.optString("name", "?"),
                                x = p.optDouble("x", 0.0),
                                y = p.optDouble("y", 0.0),
                                z = p.optDouble("z", 0.0),
                            )
                        )
                    }
                    val inventory = ArrayList<InvSlot>()
                    val ia = o.optJSONArray("inventory")
                    if (ia != null) for (j in 0 until ia.length()) {
                        val it = ia.optJSONObject(j) ?: continue
                        InvSlot.parse(it)?.let { s -> inventory.add(s) }
                    }
                    val lg = ArrayList<String>()
                    val la = o.optJSONArray("log")
                    if (la != null) for (j in 0 until la.length()) lg.add(la.optString(j))
                    val dg = ArrayList<String>()
                    val da = o.optJSONArray("detail")
                    if (da != null) for (j in 0 until da.length()) dg.add(da.optString(j))
                    out.add(
                        BotView(
                            name = o.optString("name", "?"),
                            host = o.optString("host", ""),
                            port = o.optInt("port", 19132),
                            status = o.optString("status", "offline"),
                            position = pos,
                            onlineSinceMs = o.optLong("online_since_ms", 0L),
                            chat = chat,
                            players = players,
                            inventory = inventory,
                            selectedHotbar = o.optInt("selected_hotbar", 0),
                            log = lg,
                            detail = dg,
                            useAccount = o.optBoolean("use_account", false),
                        )
                    )
                }
            } catch (_: Throwable) {
            }
            return out
        }
    }

    fun positionText(): String =
        position?.let { String.format("%.0f %.0f %.0f", it[0], it[1], it[2]) } ?: "—"

    val running: Boolean
        get() = status.equals("online", true) || status.equals("connecting", true)
}

/** One signed-in Microsoft account, parsed from the Rust accounts snapshot. */
data class AccountView(val gamertag: String, val online: Boolean) {
    companion object {
        fun parseList(json: String?): List<AccountView> {
            if (json.isNullOrEmpty()) return emptyList()
            val out = ArrayList<AccountView>()
            try {
                val arr = JSONArray(json)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    out.add(AccountView(o.optString("gamertag", "?"), o.optBoolean("online", false)))
                }
            } catch (_: Throwable) {
            }
            return out
        }
    }
}

/** Current Microsoft sign-in state parsed from the native login state JSON. */
data class LoginView(
    val state: String = "idle",
    val uri: String = "",
    val code: String = "",
    val gamertag: String = "",
    val message: String = "",
) {
    companion object {
        fun parse(json: String?): LoginView {
            if (json.isNullOrEmpty()) return LoginView()
            return try {
                val o = JSONObject(json)
                LoginView(
                    state = o.optString("state", "idle"),
                    uri = o.optString("uri", ""),
                    code = o.optString("code", ""),
                    gamertag = o.optString("gamertag", ""),
                    message = o.optString("message", ""),
                )
            } catch (_: Throwable) {
                LoginView()
            }
        }
    }
}
