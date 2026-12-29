package com.example.couitpl

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.be.afk.BotStore
import com.be.afk.InvSlot
import com.be.afk.InvSnapshot
import com.be.afk.NativeBridge
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextField
import io.github.suqi8.coui.kmp.preference.OverlayDropdownPreference
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/** 物品静态信息：中文名 / 英文名 / 贴图文件名（来自 assets/inv/items.json）。 */
private data class InvMeta(val zh: String, val en: String, val tex: String?)

/** 懒加载 assets/inv/items.json（1.26.70 全部物品名 → 中文名 / 贴图）。 */
private object InvAssets {
    @Volatile
    private var cache: Map<String, InvMeta>? = null

    fun load(ctx: Context): Map<String, InvMeta> {
        cache?.let { return it }
        synchronized(this) {
            cache?.let { return it }
            val map = HashMap<String, InvMeta>()
            runCatching {
                ctx.assets.open("inv/items.json").bufferedReader(Charsets.UTF_8).use { r ->
                    val root = JSONObject(r.readText())
                    val keys = root.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val o = root.optJSONObject(k) ?: continue
                        val tex = if (o.isNull("tex")) null else o.optString("tex").takeIf { it.isNotEmpty() }
                        map[k] = InvMeta(
                            zh = o.optString("zh", ""),
                            en = o.optString("en", ""),
                            tex = tex,
                        )
                    }
                }
            }
            cache = map
            return map
        }
    }
}

/** 各语言物品名（assets/lang/items/<pack>.json），按当前应用语言懒加载。 */
private object InvI18n {
    private val cache = ConcurrentHashMap<String, Map<String, String>>()
    val current = mutableStateOf<Map<String, String>>(emptyMap())

    /** 在 IO 线程读取资源并返回；不直接写 Compose 状态。 */
    fun load(ctx: Context, pack: String): Map<String, String> {
        cache[pack]?.let { return it }
        val map = runCatching {
            val out = HashMap<String, String>()
            ctx.assets.open("lang/items/$pack.json").bufferedReader(Charsets.UTF_8).use { r ->
                val root = JSONObject(r.readText())
                val keys = root.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = root.optString(k)
                    if (v.isNotEmpty()) out[k] = v
                }
            }
            out
        }.getOrDefault(emptyMap())
        cache[pack] = map
        return map
    }

    /** 主线程应用语言包（触发界面刷新）。 */
    fun apply(map: Map<String, String>) {
        current.value = map
    }
}

private fun localizedItemName(raw: String): String? {
    val map = InvI18n.current.value
    if (map.isEmpty()) return null
    return map[raw]?.takeIf { it.isNotEmpty() }
        ?: map[raw.substringAfter(':')]?.takeIf { it.isNotEmpty() }
        ?: map[raw.removePrefix("item.")]?.takeIf { it.isNotEmpty() }
}

/** 物品贴图缓存（assets/inv/icons 目录下的 png）。 */
private object InvIcons {
    private val cache = ConcurrentHashMap<String, ImageBitmap>()
    private val misses = ConcurrentHashMap.newKeySet<String>()

    fun cached(tex: String): ImageBitmap? = cache[tex]

    /** 切换账号/离开页面时卸载全部物品图标，下次进入重新从 assets 解码。 */
    fun clear() {
        cache.clear()
        misses.clear()
    }

    fun load(ctx: Context, tex: String): ImageBitmap? {
        cache[tex]?.let { return it }
        if (tex in misses) return null
        val bmp = runCatching {
            ctx.assets.open("inv/icons/$tex").use { ins ->
                BitmapFactory.decodeStream(ins)?.asImageBitmap()
            }
        }.getOrNull()
        if (bmp != null) cache[tex] = bmp else misses.add(tex)
        return bmp
    }
}

@Composable
private fun rememberInvIcon(tex: String?): ImageBitmap? {
    if (tex.isNullOrEmpty()) return null
    val ctx = LocalContext.current
    val name = remember(tex) { if (tex.endsWith(".png")) tex else "$tex.png" }
    val state = produceState<ImageBitmap?>(initialValue = InvIcons.cached(name), key1 = name) {
        if (value == null) {
            value = withContext(Dispatchers.IO) { InvIcons.load(ctx, name) }
        }
    }
    return state.value
}

@Composable
private fun rememberResBitmap(resId: Int): ImageBitmap? {
    val ctx = LocalContext.current
    return remember(resId) {
        runCatching { BitmapFactory.decodeResource(ctx.resources, resId)?.asImageBitmap() }.getOrNull()
    }
}

/** 像素贴图：最近邻缩放，避免 MC 16x16 纹理被糊掉。 */
@Composable
private fun PixelImage(bitmap: ImageBitmap, modifier: Modifier = Modifier, alpha: Float = 1f) {
    Canvas(modifier) {
        drawImage(
            image = bitmap,
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1)),
            alpha = alpha,
            filterQuality = FilterQuality.None,
        )
    }
}

/** 用原版 dialog_background_hollow_8 做九宫格拉伸（12px 边角保护）。 */
@Composable
private fun Modifier.mcPanelBackground(bitmap: ImageBitmap?): Modifier = drawBehind {
    if (bitmap == null) {
        drawRoundRect(color = Color(0xFFC6C6C6), cornerRadius = CornerRadius(4.dp.toPx()))
        drawRoundRect(
            color = Color(0xFF373737),
            cornerRadius = CornerRadius(4.dp.toPx()),
            style = Stroke(1.5.dp.toPx()),
        )
        return@drawBehind
    }
    val margin = 12.dp.toPx().coerceAtMost(minOf(size.width, size.height) / 3f)
    val sw = bitmap.width.toFloat()
    val sh = bitmap.height.toFloat()
    val sm = minOf(12f, minOf(sw, sh) / 3f)
    val srcX = floatArrayOf(0f, sm, sw - sm, sw)
    val srcY = floatArrayOf(0f, sm, sh - sm, sh)
    val dstX = floatArrayOf(0f, margin, size.width - margin, size.width)
    val dstY = floatArrayOf(0f, margin, size.height - margin, size.height)
    for (row in 0 until 3) {
        for (col in 0 until 3) {
            val sL = srcX[col].roundToInt()
            val sT = srcY[row].roundToInt()
            val sR = srcX[col + 1].roundToInt()
            val sB = srcY[row + 1].roundToInt()
            val dL = dstX[col].roundToInt()
            val dT = dstY[row].roundToInt()
            val dR = dstX[col + 1].roundToInt()
            val dB = dstY[row + 1].roundToInt()
            if (sR > sL && sB > sT && dR > dL && dB > dT) {
                drawImage(
                    image = bitmap,
                    srcOffset = IntOffset(sL, sT),
                    srcSize = IntSize(sR - sL, sB - sT),
                    dstOffset = IntOffset(dL, dT),
                    dstSize = IntSize(dR - dL, dB - dT),
                    filterQuality = FilterQuality.None,
                )
            }
        }
    }
}

/**
 * 一个原版风格的物品格：灰底 + 左上暗边 + 右下亮边，可叠加物品贴图、数量、
 * 耐久条、选中边框和拖放高亮。手势统一由面板根节点处理，格子只负责显示。
 */
@Composable
private fun InvSlotCell(
    cellSize: Dp,
    item: InvSlot?,
    meta: InvMeta?,
    modifier: Modifier = Modifier,
    backgroundIcon: String? = null,
    selected: Boolean = false,
    hotbarSelected: Boolean = false,
    dropTarget: Boolean = false,
    elevated: Boolean = false,
) {
    val itemIcon = rememberInvIcon(meta?.tex)
    val bgIcon = rememberInvIcon(backgroundIcon)
    val selectedOverlay = rememberResBitmap(R.drawable.mc_selected_slot)
    val highlightOverlay = rememberResBitmap(R.drawable.mc_highlight_slot)
    Box(
        modifier = modifier.size(cellSize),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(if (elevated) Color(0xE68B8B8B) else Color(0xFF8B8B8B))
            val border = (cellSize.toPx() * 0.06f).coerceIn(1.5f, 3f)
            drawRect(Color(0xFF373737), Offset.Zero, Size(size.width, border))
            drawRect(Color(0xFF373737), Offset.Zero, Size(border, size.height))
            drawRect(Color.White, Offset(0f, size.height - border), Size(size.width, border))
            drawRect(Color.White, Offset(size.width - border, 0f), Size(border, size.height))
        }
        if (item == null) {
            if (bgIcon != null) {
                PixelImage(bgIcon, Modifier.fillMaxSize(0.82f), alpha = 0.85f)
            }
        } else {
            if (itemIcon != null) {
                PixelImage(itemIcon, Modifier.fillMaxSize(0.78f))
            } else {
                Text(
                    text = "?",
                    color = Color(0xFF3F3F3F),
                    style = COUITheme.textStyles.bodyS.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = (cellSize.value * 0.36f).coerceIn(10f, 16f).sp,
                    ),
                )
            }
        }
        // 耐久条：剩余耐久比例决定 红→黄→绿
        if (item != null && item.hasDurability) {
            Canvas(Modifier.fillMaxSize()) {
                val ratio = (item.durability.toFloat() / item.maxDurability.toFloat()).coerceIn(0f, 1f)
                val w = size.width * 0.74f
                val h = (size.height * 0.085f).coerceAtLeast(3f)
                val x = (size.width - w) / 2f
                val y = size.height - h - size.height * 0.075f
                drawRect(Color(0xFF1A1A1A), Offset(x - 1f, y - 1f), Size(w + 2f, h + 2f))
                val barColor = Color.hsv(hue = ratio * 120f, saturation = 1f, value = 1f)
                drawRect(barColor, Offset(x, y), Size(w * ratio, h))
            }
        }
        if (hotbarSelected && selectedOverlay != null) {
            PixelImage(selectedOverlay, Modifier.fillMaxSize())
        } else if (selected && highlightOverlay != null) {
            PixelImage(highlightOverlay, Modifier.fillMaxSize())
        }
        if (dropTarget || selected) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Color(0xFFFFF176), style = Stroke(2.dp.toPx()))
            }
        }
        if (item != null && item.count > 1) {
            Text(
                text = item.count.toString(),
                color = Color.White,
                textAlign = TextAlign.End,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = cellSize * 0.05f, bottom = cellSize * 0.02f),
                style = COUITheme.textStyles.bodyS.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = (cellSize.value * 0.30f).coerceIn(9f, 14f).sp,
                    shadow = Shadow(Color.Black, Offset(1f, 1f), 1f),
                ),
            )
        }
    }
}

private fun parseSlotKey(key: String): Pair<Int, Int> {
    val p = key.split('-')
    return (p.getOrNull(0)?.toIntOrNull() ?: 0) to (p.getOrNull(1)?.toIntOrNull() ?: 0)
}

private fun hitSlot(bounds: Map<String, Rect>, pos: Offset): String? {
    for ((key, r) in bounds) {
        if (r.contains(pos)) return key
    }
    return null
}

private fun sendInvCmd(account: String, build: JSONObject.() -> Unit) {
    runCatching {
        val json = JSONObject().apply(build).toString()
        NativeBridge.command(account, json)
    }
}

private fun slotLabel(container: Int, slot: Int): String = when (container) {
    120 -> listOf(Strings.slotHelmet, Strings.slotChestplate, Strings.slotLeggings, Strings.slotBoots)
        .getOrElse(slot) { Strings.armorSlot(slot) }
    119 -> Strings.offhand
    -1 -> Strings.cursorHand
    0 -> if (slot in 0..8) Strings.hotbar(slot) else {
        val idx = slot - 9
        Strings.inventoryRowCol(idx / 9 + 1, idx % 9 + 1)
    }
    else -> Strings.containerSlot(container, slot)
}

private fun invMetaOf(metas: Map<String, InvMeta>, raw: String): InvMeta? =
    metas[raw] ?: metas[raw.substringAfter(':')] ?: metas[raw.removePrefix("item.")]

/** 物品名：优先使用当前语言对应的本地化名称，再回退物品表里的中/英文名。 */
private fun invItemName(meta: InvMeta?, raw: String): String {
    localizedItemName(raw)?.let { return it }
    val lang = LangPrefs.lang.value
    return when (lang) {
        AppLang.ZhCn, AppLang.ZhTw, AppLang.ZhHk ->
            meta?.zh?.takeIf { it.isNotEmpty() } ?: meta?.en?.takeIf { it.isNotEmpty() }
        AppLang.EnUs, AppLang.EnGb ->
            meta?.en?.takeIf { it.isNotEmpty() } ?: meta?.zh?.takeIf { it.isNotEmpty() }
        else ->
            meta?.en?.takeIf { it.isNotEmpty() } ?: meta?.zh?.takeIf { it.isNotEmpty() }
    } ?: raw.ifEmpty { Strings.unknownItem }
}

/**
 * 背包信息页：下拉切换在线账号，原版背包布局展示容器 0（36 格）、
 * 盔甲 120（4 格）与副手 119（1 格）。
 *
 * 交互采用我的世界原版（Bedrock 触屏）方案：
 * - 点按物品格：把整组拿到光标（选择）；
 * - 光标有物品时点目标格：空位放下、同类合并、异类互换；手持时也可按住拖到目标格松手放下；
 * - 长按物品格并左右滑动：选择拆分数量（默认一半），松手把选中数量拿到光标，再点目标格放下；
 * - 「放回」按钮把光标物品放回拿起时的原格。
 */
@Composable
internal fun InventoryInfoPage(active: Boolean = true) {
    val ctx = LocalContext.current
    val onlineNames = BotStore.authAccounts.value
        .filter { BotStore.botByGamertag(it.gamertag)?.status.equals("online", true) }
        .map { it.gamertag }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val current = picked?.takeIf { it in onlineNames } ?: onlineNames.firstOrNull()
    val foreground = AppVisibility.visible.value

    DisposableEffect(Unit) {
        onDispose { InvIcons.clear() }
    }
    LaunchedEffect(current) {
        // 切换账号：先卸载上一个账号的全部物品图标，再重新加载新账号的图标
        InvIcons.clear()
    }

    Group(showDividers = false) {
        item {
            OverlayDropdownPreference(
                title = Strings.inventoryInfo,
                summary = if (current == null) Strings.noOnlineAccounts else Strings.tapSwitchAccount(current),
                items = onlineNames,
                selectedIndex = onlineNames.indexOf(current).coerceAtLeast(0),
                onSelectedIndexChange = { idx -> picked = onlineNames.getOrNull(idx) },
            )
        }
    }

    val metas by produceState<Map<String, InvMeta>>(emptyMap()) {
        value = withContext(Dispatchers.IO) { InvAssets.load(ctx) }
    }
    val langPack = LangPrefs.lang.value.pack
    LaunchedEffect(langPack) {
        val map = withContext(Dispatchers.IO) { InvI18n.load(ctx, langPack) }
        InvI18n.apply(map)
    }

    // 背包页独立高频轮询：只取一个账号的背包 + 光标 + 经验值，150ms 刷新一次。
    // 仅在「背包信息」处于前台可见时轮询；切到其他信息卡片、其他页面或退后台都会取消并清空，
    // 回来后再重新加载。
    var invSnap by remember(current) { mutableStateOf<InvSnapshot?>(null) }
    LaunchedEffect(current, active, foreground) {
        invSnap = null
        if (current == null || !active || !foreground) return@LaunchedEffect
        while (isActive) {
            val json = withContext(Dispatchers.IO) {
                runCatching { NativeBridge.inventory(current) }.getOrNull()
            }
            invSnap = InvSnapshot.parse(json)
            delay(150)
        }
    }

    val snap = invSnap

    // 经验总数值卡片：夹在切换玩家卡片与背包 UI 卡片之间，随账号切换与实时轮询刷新。
    val expSnap = snap?.takeIf { it.online }
    Group(Strings.experienceTotal) {
        item {
            InfoRow(
                title = Strings.experienceLevel,
                value = expSnap?.expLevel?.toString() ?: "—",
            )
        }
        item {
            InfoRow(
                title = Strings.experiencePercent,
                value = expSnap?.expProgress?.let {
                    String.format(Locale.ROOT, "%.1f%%", it.coerceIn(0f, 1f) * 100f)
                } ?: "—",
            )
        }
        item {
            InfoRow(
                title = Strings.experienceTotalValue,
                value = expSnap?.expTotal?.toString() ?: "—",
            )
        }
    }

    // 手持物品选择格：1~9 对应快捷栏第 1~9 格（仅接受单个 1~9 数字）。
    var hotbarInput by rememberSaveable(current) { mutableStateOf("") }
    LaunchedEffect(current, snap?.online, snap?.selectedHotbar) {
        hotbarInput = if (snap?.online == true) {
            (snap.selectedHotbar.coerceIn(0, 8) + 1).toString()
        } else {
            ""
        }
    }
    Group(Strings.hotbarSelectTitle) {
        item {
            TextField(
                value = hotbarInput,
                onValueChange = { raw ->
                    val prev = hotbarInput
                    val next = raw.filter { it in '1'..'9' }.takeLast(1)
                    if (next != prev) {
                        hotbarInput = next
                        val n = next.toIntOrNull()
                        if (n != null && snap?.online == true && current != null) {
                            sendInvCmd(current) {
                                put("type", "SelectHotbar")
                                put("slot", n - 1)
                            }
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                label = Strings.hotbarSelectField,
                singleLine = true,
                enabled = snap?.online == true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }
    }

    if (current == null) {
        Group(Strings.inventoryLabel) {
            item { InfoRow("", Strings.noOnlineAccounts) }
        }
        return
    }

    if (snap == null) {
        Group(Strings.inventoryLabel) {
            item { InfoRow("", Strings.syncingInventory) }
        }
        return
    }
    if (!snap.online) {
        Group(Strings.inventoryLabel) {
            item {
                InfoRow(
                    title = Strings.accountStatus,
                    value = snap.status,
                    summary = Strings.inventoryShowAfterOnline,
                )
            }
        }
        return
    }

    val inventory = snap.inventory
    val slotMap = remember(inventory) {
        val m = HashMap<String, InvSlot>()
        for (s in inventory) m["${s.container}-${s.slot}"] = s
        m
    }
    var inspectKey by rememberSaveable(current) { mutableStateOf<String?>(null) }
    val slotBounds = remember(current) { mutableStateMapOf<String, Rect>() }
    var panelCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var dragHeld by remember(current) { mutableStateOf<InvSlot?>(null) }
    var dragPos by remember(current) { mutableStateOf<Offset?>(null) }
    var hoverKey by remember(current) { mutableStateOf<String?>(null) }
    var splitKey by remember(current) { mutableStateOf<String?>(null) }
    var splitAmount by remember(current) { mutableStateOf(1) }

    val latestSlots by rememberUpdatedState(slotMap)
    val latestCursor by rememberUpdatedState(snap.cursor)

    val metaOf: (InvSlot?) -> InvMeta? = { s -> s?.let { invMetaOf(metas, it.name) } }
    val panel = rememberResBitmap(R.drawable.mc_inv_panel)
    val emptyArmor = listOf(
        "empty_armor_slot_helmet.png",
        "empty_armor_slot_chestplate.png",
        "empty_armor_slot_leggings.png",
        "empty_armor_slot_boots.png",
    )
    val density = LocalDensity.current
    val paddingPx = with(density) { 12.dp.toPx() }

    // 面板根节点统一处理手势（原版触屏方案）：点按拿起/放下、长按滑动选拆分数量、手持拖动。
    val gestureModifier = Modifier.pointerInput(current) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val coords = panelCoords ?: return@awaitEachGesture
            val startRoot = coords.localToRoot(down.position)
            val startKey = hitSlot(slotBounds, startRoot)
            if (startKey == null) {
                // 点在格子以外：不影响页面滚动
                while (true) {
                    val ev = awaitPointerEvent()
                    if (ev.changes.none { it.pressed }) break
                }
                return@awaitEachGesture
            }
            inspectKey = startKey
            val startWall = System.currentTimeMillis()
            val timeoutMs = viewConfiguration.longPressTimeoutMillis
            val startItem = latestSlots[startKey]
            val cursorAtStart = latestCursor

            var longPress = false
            var dragMode = 0 // 0=点按，2=手持拖动，3=长按拆分选数量
            var cancelled = false
            var upPos: Offset? = null
            var lastPos = down.position
            var localSplitAmount = 1

            while (true) {
                val event = if (longPress) {
                    awaitPointerEvent()
                } else {
                    val remain = (timeoutMs - (System.currentTimeMillis() - startWall)).coerceAtLeast(1L)
                    withTimeoutOrNull(remain) { awaitPointerEvent() }
                }
                if (event == null) {
                    // 达到长按时间
                    longPress = true
                    if (cursorAtStart == null && startItem != null) {
                        dragMode = 3
                        splitKey = startKey
                        localSplitAmount = if (startItem.count > 1) (startItem.count + 1) / 2 else 1
                        splitAmount = localSplitAmount
                    } else if (cursorAtStart != null) {
                        dragMode = 2
                        dragHeld = cursorAtStart
                        dragPos = down.position
                        hoverKey = startKey
                    }
                    continue
                }
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed) {
                    cancelled = true
                    break
                }
                lastPos = change.position
                if (!change.pressed) {
                    upPos = change.position
                    break
                }
                if (!longPress) {
                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                        // 长按前移动：交给外层页面滚动
                        cancelled = true
                        break
                    }
                } else {
                    change.consume()
                    if (dragMode == 3 && startItem != null) {
                        val width = coords.size.width.toFloat().coerceAtLeast(1f)
                        val dx = change.position.x - down.position.x
                        val base = if (startItem.count > 1) (startItem.count + 1) / 2f else 1f
                        val delta = (dx / (width * 0.45f)) * (startItem.count / 2f)
                        localSplitAmount = (base + delta).roundToInt().coerceIn(1, startItem.count)
                        splitAmount = localSplitAmount
                    } else if (dragMode == 2) {
                        dragPos = change.position
                        hoverKey = hitSlot(slotBounds, coords.localToRoot(change.position))
                    }
                }
            }

            val upRoot = upPos?.let { coords.localToRoot(it) }
            val upKey = upRoot?.let { hitSlot(slotBounds, it) }
            if (!cancelled) {
                when (dragMode) {
                    3 -> {
                        val item = startItem
                        splitKey = null
                        if (item != null) {
                            // 松手：按选中的数量拿到光标（之后点/拖到目标格放下）
                            sendInvCmd(current) {
                                put("type", "InvTake")
                                put("container", item.container)
                                put("slot", item.slot)
                                put("amount", localSplitAmount)
                            }
                        }
                    }
                    2 -> {
                        if (upKey != null) {
                            val (tc, ts) = parseSlotKey(upKey)
                            sendInvCmd(current) {
                                put("type", "InvPlace")
                                put("container", tc)
                                put("slot", ts)
                            }
                            inspectKey = upKey
                        }
                    }
                    else -> {
                        if (upPos != null) {
                            if (cursorAtStart != null) {
                                // 光标有物品：点格子放下（空位放入 / 同类合并 / 异类互换）
                                val targetKey = upKey ?: startKey
                                val (tc, ts) = parseSlotKey(targetKey)
                                sendInvCmd(current) {
                                    put("type", "InvPlace")
                                    put("container", tc)
                                    put("slot", ts)
                                }
                                inspectKey = targetKey
                            } else if (startItem != null) {
                                // 光标为空：点物品拿起整组
                                sendInvCmd(current) {
                                    put("type", "InvTake")
                                    put("container", startItem.container)
                                    put("slot", startItem.slot)
                                    put("amount", startItem.count)
                                }
                            }
                        }
                    }
                }
            }

            dragHeld = null
            dragPos = null
            hoverKey = null
            splitKey = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { panelCoords = it }
                .mcPanelBackground(panel)
                .then(gestureModifier),
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
            ) {
                val gap = 2.dp
                val cell = ((maxWidth - gap * 8) / 9).coerceAtMost(46.dp)
                val cellPx = with(density) { cell.toPx() }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    // 顶部：4 格盔甲 + 副手
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                            for (i in 0 until 4) {
                                val key = "120-$i"
                                val s = slotMap[key]
                                InvSlotCell(
                                    cellSize = cell,
                                    item = s,
                                    meta = metaOf(s),
                                    modifier = Modifier.onGloballyPositioned { slotBounds[key] = it.boundsInRoot() },
                                    backgroundIcon = emptyArmor[i],
                                    selected = snap.cursor == null && inspectKey == key && s != null,
                                    dropTarget = hoverKey == key || splitKey == key,
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.height(cell * 4 + gap * 3),
                            verticalArrangement = Arrangement.Bottom,
                        ) {
                            val key = "119-0"
                            val s = slotMap[key]
                            InvSlotCell(
                                cellSize = cell,
                                item = s,
                                meta = metaOf(s),
                                modifier = Modifier.onGloballyPositioned { slotBounds[key] = it.boundsInRoot() },
                                backgroundIcon = "empty_armor_slot_shield.png",
                                selected = snap.cursor == null && inspectKey == key && s != null,
                                dropTarget = hoverKey == key || splitKey == key,
                            )
                        }
                    }

                    Spacer(Modifier.height(gap * 2))

                    // 主背包 3x9：容器 0 的槽位 9..35
                    for (row in 0 until 3) {
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            for (col in 0 until 9) {
                                val idx = 9 + row * 9 + col
                                val key = "0-$idx"
                                val s = slotMap[key]
                                InvSlotCell(
                                    cellSize = cell,
                                    item = s,
                                    meta = metaOf(s),
                                    modifier = Modifier.onGloballyPositioned { slotBounds[key] = it.boundsInRoot() },
                                    selected = snap.cursor == null && inspectKey == key && s != null,
                                    dropTarget = hoverKey == key || splitKey == key,
                                )
                            }
                        }
                        Spacer(Modifier.height(gap))
                    }

                    Spacer(Modifier.height(gap * 2))

                    // 快捷栏 9 格：容器 0 的槽位 0..8，高亮当前选中格
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        for (col in 0 until 9) {
                            val key = "0-$col"
                            val s = slotMap[key]
                            InvSlotCell(
                                cellSize = cell,
                                item = s,
                                meta = metaOf(s),
                                modifier = Modifier.onGloballyPositioned { slotBounds[key] = it.boundsInRoot() },
                                selected = snap.cursor == null && inspectKey == key && s != null,
                                hotbarSelected = col == snap.selectedHotbar,
                                dropTarget = hoverKey == key || splitKey == key,
                            )
                        }
                    }
                }

                // 长按拆分：格子顶部显示当前选中的拆分数量
                val splitSlot = splitKey?.let { slotMap[it] }
                if (splitSlot != null) {
                    val splitIcon = rememberInvIcon(metaOf(splitSlot)?.tex)
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(3f)
                            .drawBehind {
                                drawRoundRect(
                                    color = Color(0xE6000000),
                                    cornerRadius = CornerRadius(8.dp.toPx()),
                                )
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (splitIcon != null) {
                                PixelImage(splitIcon, Modifier.size(18.dp))
                                Spacer(Modifier.size(4.dp))
                            }
                            Text(
                                text = "${Strings.itemCount} $splitAmount / ${splitSlot.count}",
                                color = Color.White,
                                style = COUITheme.textStyles.bodyS.copy(fontWeight = FontWeight.Bold),
                            )
                        }
                    }
                }

                // 手持拖动时跟随手指的悬浮物品
                val held = dragHeld
                val pos = dragPos
                if (held != null && pos != null) {
                    val x = pos.x - paddingPx - cellPx / 2f
                    val y = pos.y - paddingPx - cellPx / 2f
                    InvSlotCell(
                        cellSize = cell,
                        item = held,
                        meta = metaOf(held),
                        modifier = Modifier
                            .zIndex(2f)
                            .offsetPx(x, y),
                        elevated = true,
                    )
                }
            }
        }
    }

    // 手持物品条 + 放回按钮
    val cursor = snap.cursor
    if (cursor != null) {
        val meta = invMetaOf(metas, cursor.name)
        val name = invItemName(meta, cursor.name)
        val handIcon = rememberInvIcon(meta?.tex)
        Group(Strings.handItem) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (handIcon != null) {
                        PixelImage(handIcon, Modifier.size(22.dp))
                        Spacer(Modifier.size(6.dp))
                    }
                    Text(
                        text = "$name ×${cursor.count}",
                        color = TextMain,
                        style = COUITheme.textStyles.bodyM,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = Strings.putBack,
                        color = Accent,
                        style = COUITheme.textStyles.bodyM.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier
                            .clickable {
                                sendInvCmd(current) { put("type", "InvReturn") }
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }

    Text(
        Strings.inventoryGestureHint,
        color = Sub,
        modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 6.dp),
        style = COUITheme.textStyles.bodyS,
    )

    if (inventory.isEmpty() && cursor == null) {
        Text(
            Strings.inventoryEmptyHint,
            color = Sub,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 6.dp),
            style = COUITheme.textStyles.bodyS,
        )
    }

    val selectedItem = cursor ?: inspectKey?.let { slotMap[it] }
    if (selectedItem != null) {
        val meta = invMetaOf(metas, selectedItem.name)
        val title = invItemName(meta, selectedItem.name)
        Group(Strings.itemInfo) {
            item {
                InfoRow(
                    title = Strings.itemName,
                    value = title,
                    summary = selectedItem.name.takeIf { it.isNotEmpty() },
                )
            }
            item {
                InfoRow(
                    title = Strings.itemPosition,
                    value = slotLabel(selectedItem.container, selectedItem.slot),
                )
            }
            item {
                InfoRow(
                    title = Strings.itemCount,
                    value = "${selectedItem.count} / ${selectedItem.maxStack}",
                )
            }
            if (selectedItem.hasDurability) {
                item {
                    InfoRow(
                        title = Strings.durability,
                        value = "${selectedItem.durability} / ${selectedItem.maxDurability}",
                        summary = Strings.damaged(selectedItem.damage),
                    )
                }
            }
            item { InfoRow(title = Strings.itemIdData, value = "${selectedItem.id} : ${selectedItem.aux}") }
        }
    }
}

/** 以像素偏移摆放（跟随手指的悬浮物品）。 */
private fun Modifier.offsetPx(x: Float, y: Float): Modifier =
    this.then(
        Modifier.offset {
            IntOffset(x.roundToInt(), y.roundToInt())
        },
    )
