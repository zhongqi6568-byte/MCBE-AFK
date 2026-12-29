package com.example.couitpl

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AColor
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.github.suqi8.coui.kmp.basic.CardColors
import io.github.suqi8.coui.kmp.basic.CardDefaults
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.couitpl.glass.LiquidBottomTab
import com.example.couitpl.glass.LiquidBottomTabs
import com.be.afk.BotStore
import com.be.afk.AfkRuntime
import com.be.afk.ChatStore
import com.be.afk.LogPaths
import com.be.afk.LogStore
import com.be.afk.NativeBridge
import com.be.afk.auth.AuthManager
import com.be.afk.auth.LoginState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop as kyantLayerBackdrop
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.CardListGroupScope
import io.github.suqi8.coui.kmp.basic.Chip
import io.github.suqi8.coui.kmp.basic.COUIScrollBehavior
import io.github.suqi8.coui.kmp.basic.DropdownDefaults
import io.github.suqi8.coui.kmp.basic.DropdownEntry
import io.github.suqi8.coui.kmp.basic.DropdownImpl
import io.github.suqi8.coui.kmp.basic.DropdownItem
import io.github.suqi8.coui.kmp.basic.FloatingNavigationBar
import io.github.suqi8.coui.kmp.basic.FloatingNavigationBarItem
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.InputView
import io.github.suqi8.coui.kmp.basic.InputViewDefaults
import io.github.suqi8.coui.kmp.basic.ListPopupColumn
import io.github.suqi8.coui.kmp.basic.NavigationBar
import io.github.suqi8.coui.kmp.basic.NavigationBarItem
import io.github.suqi8.coui.kmp.overlay.OverlayInputDialog
import io.github.suqi8.coui.kmp.basic.PopupPositionProvider
import io.github.suqi8.coui.kmp.basic.Scaffold
import io.github.suqi8.coui.kmp.basic.SegmentButton
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextButton
import io.github.suqi8.coui.kmp.basic.TopAppBar
import io.github.suqi8.coui.kmp.basic.preciseClickAnchor
import io.github.suqi8.coui.kmp.basic.rememberPreciseClickState
import io.github.suqi8.coui.kmp.blur.TopAppBarGlow
import io.github.suqi8.coui.kmp.blur.ViewBlurStyle
import io.github.suqi8.coui.kmp.blur.couiViewBlur
import io.github.suqi8.coui.kmp.blur.isRuntimeShaderSupported
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.blur.rememberLayerBackdrop
import io.github.suqi8.coui.kmp.blur.LayerBackdrop as CouiLayerBackdrop
import io.github.suqi8.coui.kmp.effect.LocalMaterialBackdrop
import io.github.suqi8.coui.kmp.effect.MaterialBackdropProvider
import io.github.suqi8.coui.kmp.effect.MaterialBackdropSpec
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import io.github.suqi8.coui.kmp.layout.DialogDefaults
import io.github.suqi8.coui.kmp.overlay.OverlayDialog
import io.github.suqi8.coui.kmp.overlay.OverlayListPopup
import io.github.suqi8.coui.kmp.popup.OverlayDropdownPopup
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.preference.OverlayDropdownPreference
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.preference.SliderPreference
import io.github.suqi8.coui.kmp.preference.SwitchPreference
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.theme.ColorSchemeMode
import io.github.suqi8.coui.kmp.theme.ThemeController
import kotlinx.coroutines.launch
import kotlin.system.exitProcess
import java.util.Locale

/* =========================================================================
 * be-afk 主界面
 * -------------------------------------------------------------------------
 * 五页横滑：信息 / 首页 / 设置 / 日志 / 关于；信息页内含子页切换。
 * ========================================================================= */

/* ---------------- 颜色捷径 ---------------- */

internal val Bg: Color @Composable get() = COUITheme.colorScheme.backgroundWithCard
internal val Paper: Color @Composable get() = COUITheme.colorScheme.background
internal val TextMain: Color @Composable get() = COUITheme.colorScheme.labelPrimary
internal val Sub: Color @Composable get() = COUITheme.colorScheme.labelSecondary
internal val Accent: Color @Composable get() = COUITheme.colorScheme.green
internal val Bad: Color @Composable get() = COUITheme.colorScheme.red
internal val Hair: Color @Composable get() = COUITheme.colorScheme.divider

/** 主题模式（0 跟随系统 / 1 浅色 / 2 深色）+ 底栏档位，持久化在 SharedPreferences */
object UiPrefs {
    private const val NAME = "ui"
    private const val KEY = "theme_mode"
    private const val BAR_KEY = "bar_mode"
    private const val STATEMENT_KEY = "statement_accepted"
    val mode = mutableStateOf(ColorSchemeMode.System)
    val bar = mutableStateOf(1)
    /** 首次启动的使用须知是否已同意；同意过就不再弹出 */
    val statementAccepted = mutableStateOf(false)

    private fun sp(ctx: android.content.Context) =
        ctx.getSharedPreferences(NAME, android.content.Context.MODE_PRIVATE)

    fun load(ctx: android.content.Context) {
        mode.value = when (sp(ctx).getInt(KEY, 0)) {
            1 -> ColorSchemeMode.Light
            2 -> ColorSchemeMode.Dark
            else -> ColorSchemeMode.System
        }
    }

    fun loadBar(ctx: android.content.Context) {
        bar.value = sp(ctx).getInt(BAR_KEY, 1)
    }

    fun loadStatement(ctx: android.content.Context) {
        statementAccepted.value = sp(ctx).getBoolean(STATEMENT_KEY, false)
    }

    fun acceptStatement(ctx: android.content.Context) {
        sp(ctx).edit().putBoolean(STATEMENT_KEY, true).apply()
        statementAccepted.value = true
    }

    fun index(): Int = when (mode.value) {
        ColorSchemeMode.Light -> 1
        ColorSchemeMode.Dark -> 2
        else -> 0
    }

    fun set(ctx: android.content.Context, i: Int) {
        sp(ctx).edit().putInt(KEY, i).apply()
        mode.value = when (i) {
            1 -> ColorSchemeMode.Light
            2 -> ColorSchemeMode.Dark
            else -> ColorSchemeMode.System
        }
    }

    fun setBar(ctx: android.content.Context, i: Int) {
        sp(ctx).edit().putInt(BAR_KEY, i).apply()
        bar.value = i
    }
}

/**
 * 背景（0 浅色=白 / 1 深色=黑 / 2 自定义=相册图片）。
 * 自定义图裁好之后存到 filesDir/bg_custom.jpg，只记路径，避免大图塞进 SharedPreferences。
 */
object BgPrefs {
    private const val NAME = "ui"
    private const val KEY_MODE = "bg_mode"
    private const val KEY_PATH = "bg_path"
    private const val KEY_BLUR = "bg_blur"
    private const val KEY_TINT = "card_tint"
    private const val KEY_LUMA = "bg_luma"

    val mode = mutableStateOf(0)
    val path = mutableStateOf<String?>(null)
    /** 背景图平均亮度：存盘时算一次就存下来，启动时只读 prefs，不再解图 */
    val luma = mutableStateOf(-1f)
    /** 卡片磨砂的模糊半径（px），滑条直接改它 */
    val blur = mutableStateOf(60f)
    /** 卡片黑白值：0 纯黑、50 透明玻璃、100 纯白 */
    val tint = mutableStateOf(50f)
    /** 换图时自增，让背景 Bitmap 重新解码 */
    val revision = mutableStateOf(0)

    private fun sp(ctx: Context) = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        val s = sp(ctx)
        mode.value = s.getInt(KEY_MODE, 0)
        path.value = s.getString(KEY_PATH, null)
        blur.value = s.getInt(KEY_BLUR, 60).toFloat()
        tint.value = s.getInt(KEY_TINT, 50).toFloat()
        luma.value = s.getInt(KEY_LUMA, -1) / 1000f
    }

    /** 亮度以千分比存整数，避免 prefs 里出现浮点误差 */
    fun setLuma(ctx: Context, value: Float) {
        luma.value = value
        sp(ctx).edit().putInt(KEY_LUMA, (value * 1000).roundToInt()).apply()
    }

    fun setBlur(ctx: Context, value: Float) {
        blur.value = value
        sp(ctx).edit().putInt(KEY_BLUR, value.roundToInt()).apply()
    }

    fun setTint(ctx: Context, value: Float) {
        tint.value = value
        sp(ctx).edit().putInt(KEY_TINT, value.roundToInt()).apply()
    }

    fun setMode(ctx: Context, i: Int) {
        mode.value = i
        sp(ctx).edit().putInt(KEY_MODE, i).apply()
    }

    fun setCustom(ctx: Context, filePath: String) {
        path.value = filePath
        mode.value = 2
        revision.value++
        sp(ctx).edit().putString(KEY_PATH, filePath).putInt(KEY_MODE, 2).apply()
    }

    /** 自定义背景下，卡片要变成磨砂玻璃；模糊半径由卡片自己去读，避免拖动滑条时整页重组 */
    data class Frost(val backdrop: CouiLayerBackdrop?)
}

/** 当前生效的磨砂卡片配置：null = 普通实心卡片（浅色/深色背景时） */
internal val LocalFrostCard = compositionLocalOf<BgPrefs.Frost?> { null }

/** 纯模糊、不叠色：卡片就是一块毛玻璃，不带白/黑底 */
internal fun frostBlurStyle(radiusPx: Float) = ViewBlurStyle(
    blurRadiusPx = radiusPx,
    layer1 = Color.Transparent,
    mode1 = BlendMode.SrcOver,
    layer2 = Color.Transparent,
    mode2 = BlendMode.SrcOver,
)

/**
 * 自定义背景下的卡片配色：底色只有一个「黑白值」——
 * 50 是全透明（只剩模糊），往 0 走偏黑，往 100 走偏白，最深处 55% 不透明度，
 * 再高就把底图压死了。浅色主题给白底时正好可以往黑拨一点把卡片拉出来。
 */
@Composable
internal fun frostCardColors(): CardColors {
    val v = BgPrefs.tint.value.coerceIn(0f, 100f)
    val alpha = (abs(v - 50f) / 50f * 0.55f).coerceIn(0f, 0.55f)
    val tint = (if (v >= 50f) Color.White else Color.Black).copy(alpha = alpha)
    return CardDefaults.defaultColors(
        color = tint,
        contentColor = COUITheme.colorScheme.labelPrimary,
        pressedColor = Color.White.copy(alpha = (alpha + 0.08f).coerceAtMost(0.9f)),
    )
}

/** 相册选图 → 裁成 2200px 以内的软位图（ImageDecoder 会自动处理 EXIF 方向） */
private fun decodeForCrop(ctx: Context, uri: Uri): Bitmap? = runCatching {
    val source = ImageDecoder.createSource(ctx.contentResolver, uri)
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val maxDim = max(info.size.width, info.size.height)
        var sample = 1
        while (maxDim / (sample * 2) >= 2200) sample *= 2
        decoder.setTargetSampleSize(sample)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.isMutableRequired = false
    }
}.getOrNull()

/**
 * 背景图平均亮度（0 黑 ~ 1 白）。
 * 只解一张 1/32 的小图再隔点采样；只在「旧数据没有存过亮度」时补算一次，
 * 而且跑在 IO 线程上（onCreate 里绝不会直接调用它）。
 */
private fun averageLuma(path: String): Float = runCatching {
    val opts = BitmapFactory.Options().apply { inSampleSize = 32 }
    val bmp = BitmapFactory.decodeFile(path, opts) ?: return@runCatching -1f
    val v = averageLumaOf(bmp)
    bmp.recycle()
    v
}.getOrDefault(-1f)

/** 直接从内存里的位图算平均亮度（存盘时顺便算，隔 8 点采样就够用） */
private fun averageLumaOf(bmp: Bitmap): Float {
    var sum = 0.0
    var count = 0
    var y = 0
    while (y < bmp.height) {
        var x = 0
        while (x < bmp.width) {
            val p = bmp.getPixel(x, y)
            sum += (0.2126f * AColor.red(p) + 0.7152f * AColor.green(p) +
                0.0722f * AColor.blue(p)) / 255.0
            count++
            x += 8
        }
        y += 8
    }
    return if (count == 0) -1f else (sum / count).toFloat()
}

/**
 * 按屏幕宽度降采样解码背景图。
 * 原来是无参 decodeFile——2400×1080 的 ARGB 位图直接吃 10 MB 以上；
 * 现在只要够铺满屏幕就行，超出的像素纯属白占内存。
 */
private fun decodeBackground(path: String, targetWidth: Int): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    var sample = 1
    while (sample < 8 && bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        // 二次采样只按 2 的幂跳，光靠它 1440 宽的图在 1080 屏上一点没缩；
        // 再让解码器按密度缩到屏幕宽度，出来的位图刚好够铺满屏。
        inScaled = targetWidth > 0
        inDensity = bounds.outWidth / sample
        inTargetDensity = targetWidth
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    BitmapFactory.decodeFile(path, opts)?.asImageBitmap()
}.getOrNull()

/** 裁好的图写进 filesDir + 顺手算出亮度；IO 线程调用，不碰任何 Compose 状态 */
private data class SavedBg(val path: String, val luma: Float)

private fun saveCustomBackground(ctx: Context, bmp: Bitmap): SavedBg? = runCatching {
    val luma = averageLumaOf(bmp)
    val file = File(ctx.filesDir, "bg_custom.jpg")
    FileOutputStream(file).use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 92, out) }
    SavedBg(file.absolutePath, luma)
}.getOrNull()

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
        )
        UiPrefs.load(this)
        UiPrefs.loadBar(this)
        UiPrefs.loadStatement(this)
        BgPrefs.load(this)
        LangPrefs.load(this)
        ServerStore.load(this)
        BotOptions.load(this)
        // 第一次启动弹出 COUI 原生 OverlayDialog 使用须知，同意后再去申请存储权限；
        // 已经同意过的老用户保持原有逻辑：启动时检查权限，未授权则跳设置页。
        if (UiPrefs.statementAccepted.value) {
            openStoragePermissionPageIfNeeded()
        }
        setContent {
            // 自定义背景下「根据背景取色」：图偏白 → 浅色主题（黑字），
            // 图偏黑 → 深色主题（白字）。自定义图没开时仍然听主题设置。
            val customBg = BgPrefs.mode.value == 2
            val bgPathForLuma = BgPrefs.path.value
            val bgRevForLuma = BgPrefs.revision.value
            // 亮度在存盘那一刻就算好写进 prefs，启动路径只读一个 int。
            // 只有升级前留下的旧图（没存过亮度）才会在这里补算，而且走 IO 线程。
            LaunchedEffect(customBg, bgPathForLuma, bgRevForLuma) {
                if (customBg && bgPathForLuma != null && BgPrefs.luma.value < 0f) {
                    val v = withContext(Dispatchers.IO) { averageLuma(bgPathForLuma) }
                    if (v >= 0f) BgPrefs.setLuma(this@MainActivity, v)
                }
            }
            val bgLuma = BgPrefs.luma.value
            val mode = if (customBg && bgLuma >= 0f) {
                if (bgLuma >= 0.5f) ColorSchemeMode.Light else ColorSchemeMode.Dark
            } else {
                UiPrefs.mode.value
            }
            val controller = remember(mode) { ThemeController(mode) }
            COUITheme(controller = controller) {
                var statementAccepted by remember {
                    mutableStateOf(UiPrefs.statementAccepted.value)
                }
                App(
                    statementAccepted = statementAccepted,
                    onAcceptStatement = {
                        UiPrefs.acceptStatement(this@MainActivity)
                        statementAccepted = true
                        openStoragePermissionPageIfNeeded()
                    },
                    onExitStatement = { exitApp() },
                )
            }
        }
    }

    /** 退出应用（不同意或关闭须知对话框时使用） */
    private fun exitApp() {
        finishAndRemoveTask()
        exitProcess(0)
    }

    /**
     * 日志目录 /sdcard/BotsFile/BotsLog 需要公共存储写权限：
     * Android 11+ 跳「所有文件访问」设置页；Android 10 申请旧版读写权限（配合 requestLegacyExternalStorage）。
     */
    private fun openStoragePermissionPageIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            if (!android.os.Environment.isExternalStorageManager()) {
                runCatching {
                    startActivity(
                        android.content.Intent(
                            android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            android.net.Uri.parse("package:$packageName"),
                        )
                    )
                }
            }
        } else {
            val perms = arrayOf(
                android.Manifest.permission.READ_EXTERNAL_STORAGE,
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
            )
            if (perms.any {
                    checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED
                }
            ) {
                requestPermissions(perms, STORAGE_PERMISSION_REQUEST)
            }
        }
    }
}

/* ---------------- 版式辅助 ---------------- */

/**
 * 卡片变成磨砂玻璃：把背景层按卡片形状、卡片所在位置采样出来再模糊。
 * 没有自定义背景时原样返回（实心卡片）。
 */
@Composable
internal fun Modifier.frostSurface(): Modifier {
    val frost = LocalFrostCard.current ?: return this
    val backdrop = frost.backdrop ?: return this
    // 不可见就把 GPU 侧的门关了：看不见的模糊还在每帧跑着色器，纯属烧电
    if (!AppVisibility.visible.value) return this
    // 在卡片自己的组合里读模糊半径：拖动滑条只重组这几张卡，不再牵动整个 App / pager
    val blurPx = BgPrefs.blur.value
    if (blurPx <= 0.5f) return this
    val shape = RoundedCornerShape(24.dp) // COUIRoundCorner.Normal.XL
    return this.then(Modifier.couiViewBlur(backdrop, frostBlurStyle(blurPx), shape))
}

/** Android 10 旧版存储权限申请 requestCode */
private const val STORAGE_PERMISSION_REQUEST = 1002

/** 自定义背景下账号设置页按键的固定模糊半径（px）：不跟「卡片模糊度」滑条走 */
private const val BUTTON_FROST_BLUR_PX = 25f

/**
 * 给 COUI Button 用的背景模糊提供者：仅在自定义背景模式下返回非空。
 * 按钮自己会把实心填充换成这块磨砂（COUI 17 materialBackdrop），
 * 模糊半径固定为 [BUTTON_FROST_BLUR_PX]，不受卡片模糊度滑条影响。
 */
@Composable
internal fun rememberFrostButtonBackdrop(): MaterialBackdropProvider? {
    val frost = LocalFrostCard.current ?: return null
    val backdrop = frost.backdrop ?: return null
    if (!AppVisibility.visible.value) return null
    if (!isRuntimeShaderSupported()) return null
    return remember(backdrop) {
        object : MaterialBackdropProvider {
            override fun materialBackdrop(spec: MaterialBackdropSpec, shape: Shape): Modifier =
                Modifier.couiViewBlur(backdrop, spec.fixedBlurStyle(), shape)

            override fun animatedMaterialBackdrop(spec: () -> MaterialBackdropSpec, shape: Shape): Modifier =
                Modifier.couiViewBlur(backdrop, { spec().fixedBlurStyle() }, shape)
        }
    }
}

private fun MaterialBackdropSpec.fixedBlurStyle(): ViewBlurStyle =
    ViewBlurStyle(
        blurRadiusPx = BUTTON_FROST_BLUR_PX,
        layer1 = layer1,
        mode1 = mode1,
        layer2 = layer2,
        mode2 = mode2,
    )

/** 一张 COUI 卡片：可选分类标题 + 卡片内的行组 */
@Composable
internal fun Group(
    category: String? = null,
    showDividers: Boolean = true,
    content: CardListGroupScope.() -> Unit,
) {
    if (!category.isNullOrEmpty()) {
        // start 16dp 让分类标题和卡片里的文字左对齐；bottom 7dp + 卡片 14dp ≈ 视觉 15dp
        PreferenceCategory(
            category,
            insideMargin = PaddingValues(start = 16.dp, top = 1.dp, end = 16.dp, bottom = 7.dp),
        )
    }
    val frost = LocalFrostCard.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp)
            .frostSurface(),
        colors = if (frost != null) frostCardColors() else CardDefaults.defaultColors(),
        content = { CardListGroup(showDividers = showDividers, content = content) },
    )
}

/**
 * 对话框外边距。固定底栏（barMode = 2）在 Scaffold 的 bottomBar 槽里，画在内容之上，
 * 所以那种模式把底边距抬高 84dp 让对话框避开它；两种悬浮底栏的对话框本身就压在底栏上面，
 * 用库里的预设值就行。
 */
private fun dialogOutsideMargin(barMode: Int): DpSize =
    if (barMode == 2) {
        DpSize(DialogDefaults.outsideMargin.width, DialogDefaults.outsideMargin.height + 84.dp)
    } else {
        DialogDefaults.outsideMargin
    }

/** 纯展示行：左标题（可带副标题），右值 */
@Composable
internal fun InfoRow(
    title: String,
    value: String,
    valueColor: Color = Color.Unspecified,
    summary: String? = null,
) {
    BasicComponent(
        title = title,
        summary = summary,
        endActions = {
            Text(value, color = valueColor.takeOrElse { Sub }, style = COUITheme.textStyles.bodyS)
        },
    )
}

/** 纯展示行：右值是色块 + 色值 */
@Composable
private fun ColorInfoRow(title: String, hex: String, valueColor: Color = Color.Unspecified) {
    val c = runCatching { Color(AColor.parseColor(hex)) }.getOrDefault(Color.Black)
    BasicComponent(
        title = title,
        endActions = {
            Box(
                Modifier
                    .size(18.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(c)
                    .border(1.dp, Hair, RoundedCornerShape(5.dp)),
            )
            Spacer(Modifier.width(8.dp))
            Text(hex, color = valueColor.takeOrElse { Sub }, style = COUITheme.textStyles.bodyS)
        },
    )
}

@Composable
private fun ModeChip(label: String, active: Boolean, onClick: () -> Unit) {
    Chip(selected = active, onClick = onClick, label = label)
}

/* ---------------- 底栏 ---------------- */

/**
 * 把记录页面的 backdrop 桥给 COUI 的 LocalMaterialBackdrop。
 * FloatingNavigationBar 只有拿到这个 provider 才会把胶囊填充换成背景模糊
 * （COUI 17 原生行为）；拿不到就退回不透明填充。
 */
@Composable
private fun rememberCouiMaterialBackdrop(backdrop: CouiLayerBackdrop?): MaterialBackdropProvider? =
    remember(backdrop) {
        if (backdrop != null && isRuntimeShaderSupported()) {
            object : MaterialBackdropProvider {
                override fun materialBackdrop(spec: MaterialBackdropSpec, shape: Shape): Modifier =
                    Modifier.couiViewBlur(backdrop = backdrop, style = spec.toViewBlur(), shape = shape)

                override fun animatedMaterialBackdrop(spec: () -> MaterialBackdropSpec, shape: Shape): Modifier =
                    Modifier.couiViewBlur(backdrop = backdrop, style = { spec().toViewBlur() }, shape = shape)
            }
        } else {
            null
        }
    }

private fun MaterialBackdropSpec.toViewBlur(): ViewBlurStyle =
    ViewBlurStyle(blurRadiusPx, layer1, mode1, layer2, mode2)

/**
 * 底栏入口：三档互斥，切换时旧的一整棵子树销毁（key），新的一种从零挂载。
 * 0 液态玻璃 / 1 COUI 悬浮 / 2 固定
 */
@Composable
private fun AppBottomBar(
    style: Int,
    selected: Int,
    onSelect: (Int) -> Unit,
    backdrop: LayerBackdrop?,
    couiBackdrop: CouiLayerBackdrop? = null,
    modifier: Modifier = Modifier,
) {
    key(style) {
        when (style) {
            0 -> GlassTabs(selected, onSelect, backdrop, modifier)
            1 -> CouiFloatingBar(selected, onSelect, couiBackdrop, modifier)
            else -> CouiFixedBar(selected, onSelect, modifier)
        }
    }
}

@Composable
private fun CouiFloatingBar(
    selected: Int,
    onSelect: (Int) -> Unit,
    backdrop: CouiLayerBackdrop?,
    modifier: Modifier = Modifier,
) {
    val provider = rememberCouiMaterialBackdrop(backdrop)
    CompositionLocalProvider(LocalMaterialBackdrop provides provider) {
        FloatingNavigationBar(modifier = modifier) {
            FloatingNavigationBarItem(
                selected = selected == 0,
                onClick = { onSelect(0) },
                icon = Icons.Filled.Info,
                label = Strings.info,
            )
            FloatingNavigationBarItem(
                selected = selected == 1,
                onClick = { onSelect(1) },
                icon = Icons.Filled.Home,
                label = Strings.home,
            )
            FloatingNavigationBarItem(
                selected = selected == 2,
                onClick = { onSelect(2) },
                icon = Icons.Filled.Settings,
                label = Strings.settings,
            )
            FloatingNavigationBarItem(
                selected = selected == 3,
                onClick = { onSelect(3) },
                icon = Icons.Filled.List,
                label = Strings.logs,
            )
            FloatingNavigationBarItem(
                selected = selected == 4,
                onClick = { onSelect(4) },
                icon = Icons.Filled.Face,
                label = Strings.about,
            )
        }
    }
}

@Composable
private fun CouiFixedBar(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    NavigationBar(modifier = modifier) {
        NavigationBarItem(
            selected = selected == 0,
            onClick = { onSelect(0) },
            icon = Icons.Filled.Info,
            label = Strings.info,
        )
        NavigationBarItem(
            selected = selected == 1,
            onClick = { onSelect(1) },
            icon = Icons.Filled.Home,
            label = Strings.home,
        )
        NavigationBarItem(
            selected = selected == 2,
            onClick = { onSelect(2) },
            icon = Icons.Filled.Settings,
            label = Strings.settings,
        )
        NavigationBarItem(
            selected = selected == 3,
            onClick = { onSelect(3) },
            icon = Icons.Filled.List,
            label = Strings.logs,
        )
        NavigationBarItem(
            selected = selected == 4,
            onClick = { onSelect(4) },
            icon = Icons.Filled.Face,
            label = Strings.about,
        )
    }
}

/** 液态玻璃悬浮底栏（基于 Kyant0 AndroidLiquidGlass 的 LiquidBottomTabs 实现） */
@Composable
private fun GlassTabs(
    selected: Int,
    onSelect: (Int) -> Unit,
    backdrop: LayerBackdrop?,
    modifier: Modifier = Modifier,
) {
    if (backdrop == null) return
    val dark = COUITheme.colorScheme.background.luminance() < 0.5f
    val tabs = listOf(
        Strings.info to Icons.Filled.Info,
        Strings.home to Icons.Filled.Home,
        Strings.settings to Icons.Filled.Settings,
        Strings.logs to Icons.Filled.List,
        Strings.about to Icons.Filled.Face,
    )
    LiquidBottomTabs(
        selectedTabIndex = { selected },
        onTabSelected = onSelect,
        backdrop = backdrop,
        tabsCount = tabs.size,
        isLightTheme = !dark,
        accentColor = if (dark) Color(0xFF0091FF) else Color(0xFF0088FF),
        // 这是盖在模糊层上面的那层色：要的是"白度"而不是不透明度。
        // 深色用 0x14 的白，出来就是深底上的磨砂白玻璃；浅色用近白。
        containerColor = if (dark) Color(0x14FFFFFF) else Color(0xFFFAFAFA).copy(alpha = 0.42f),
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 28.dp)
            .padding(bottom = 6.dp),
    ) {
        tabs.forEachIndexed { index, (label, icon) ->
            LiquidBottomTab(onClick = { onSelect(index) }) {
                Icon(
                    icon,
                    contentDescription = label,
                    tint = if (selected == index) {
                        COUITheme.colorScheme.labelPrimary
                    } else {
                        COUITheme.colorScheme.labelSecondary
                    },
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    label,
                    color = if (selected == index) {
                        COUITheme.colorScheme.labelPrimary
                    } else {
                        COUITheme.colorScheme.labelSecondary
                    },
                    style = COUITheme.textStyles.caption,
                )
            }
        }
    }
}

/* ---------------- 应用外壳 ---------------- */

@Composable
private fun App(
    statementAccepted: Boolean,
    onAcceptStatement: () -> Unit,
    onExitStatement: () -> Unit,
) {
    val ctx = LocalContext.current
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var detailOn by rememberSaveable { mutableStateOf(false) }
    var askDetail by remember { mutableStateOf(false) }
    var askLogHelp by remember { mutableStateOf(false) }
    var addServerDialog by remember { mutableStateOf(false) }
    var addServerValue by remember { mutableStateOf("") }
    var addServerError by remember { mutableStateOf(false) }
    var deleteServerTarget by remember { mutableStateOf<String?>(null) }
    var logTab by rememberSaveable { mutableIntStateOf(0) }
    var infoTab by rememberSaveable { mutableIntStateOf(0) }
    var infoMenuOpen by remember { mutableStateOf(false) }
    val infoMenuClick = rememberPreciseClickState()
    // 首页子页：null = 首页主界面；非 null = 该账号的挂机设置页（与信息页一样的子页切换）
    var homeAccountId by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val curVer = remember {
        runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "1.0"
        }.getOrDefault("1.0")
    }

    /* ---------------- 在线更新 ---------------- */
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var updateChecking by remember { mutableStateOf(false) }
    var updateChecked by remember { mutableStateOf(false) }
    var updateDialog by remember { mutableStateOf(false) }
    var updateDownloading by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableIntStateOf(0) }
    var updateNotice by remember { mutableStateOf("") }

    val checkUpdate: () -> Unit = {
        if (!updateChecking) {
            updateChecking = true
            updateNotice = ""
            scope.launch {
                val info = withContext(Dispatchers.IO) {
                    runCatching { UpdateManager.checkUpdate(curVer) }.getOrNull()
                }
                updateInfo = info
                updateChecking = false
                updateChecked = true
                if (info != null) updateDialog = true
            }
        }
    }
    // 每次进入应用自动检查一次更新，有新版本自动弹窗提示
    LaunchedEffect(Unit) { checkUpdate() }

    val titles = listOf(Strings.info, Strings.home, Strings.settings, Strings.logs, Strings.about)
    val scrollBehavior = COUIScrollBehavior()
    // 每页各记一个滚动位置：写在 pager item 里的话，切页回来时页面滚动位置
    // 和顶栏状态（大标题折叠 / 凝光）会不同步，表现为「标题突然变大、凝光消失」。
    val pageScrolls = listOf(
        rememberScrollState(),
        rememberScrollState(),
        rememberScrollState(),
        rememberScrollState(),
        rememberScrollState(),
    )
    val isDark = COUITheme.colorScheme.isDark
    val barBackdrop = rememberLayerBackdrop(backgroundColor = Bg)
    val barMode = UiPrefs.bar.value
    val pagerState = rememberPagerState(pageCount = { 5 })

    /* ---------------- 背景 ---------------- */
    // 0 浅色(纯白) / 1 深色(纯黑) / 2 自定义(相册图，可裁剪)
    val bgMode = BgPrefs.mode.value
    val bgPath = BgPrefs.path.value
    val bgRev = BgPrefs.revision.value
    val bgBackdrop = rememberLayerBackdrop(backgroundColor = Color.Black)
    // 纯 UI 资源跟着「窗口可见 + 内存压力」走：
    // 界面不在前台或被系统催内存，就把满屏位图放掉；任务资源一张不动（那是服务的活）
    val keepBg = AppVisibility.visible.value && !MemoryState.uiHidden
    val targetWidth = remember(ctx) { ctx.resources.displayMetrics.widthPixels }
    // 解码放 IO 线程，并按屏幕宽度降采样：原来是在组合里同步读盘 + 全尺寸解码
    val bgImageState = produceState<ImageBitmap?>(
        initialValue = null,
        bgPath, bgRev, bgMode, keepBg, targetWidth,
    ) {
        value = if (bgMode == 2 && keepBg) {
            val p = bgPath
            if (p == null) null else withContext(Dispatchers.IO) { decodeBackground(p, targetWidth) }
        } else {
            null
        }
    }
    val bgImage = bgImageState.value
    // 纸面：自定义图时透明（交给图片），否则用主题背景色。
    // 不钉纯白/纯黑——纯白纸上白卡片会直接消失，只剩分界线。
    val paper: Color = if (bgMode == 2 && bgImage != null) Color.Transparent else Bg
    // 自定义图 → 卡片走磨砂；浅色/深色纸面或系统不支持 RuntimeShader（Android 11/12）→ 保持主题实心卡片
    val frost: BgPrefs.Frost? =
        if (bgMode == 2 && bgImage != null && isRuntimeShaderSupported()) {
            BgPrefs.Frost(bgBackdrop)
        } else {
            null
        }

    // 相册选图 → 进裁剪 → 存盘后切到自定义
    var cropSource by remember { mutableStateOf<Bitmap?>(null) }
    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val bmp = withContext(Dispatchers.IO) { decodeForCrop(ctx, uri) }
                if (bmp != null) cropSource = bmp
            }
        }
    }

    // 定时刷新 Bot 快照与 Kotlin 账号列表，驱动 Compose state 刷新。
    LaunchedEffect(Unit) {
        while (true) {
            BotStore.refreshAll(ctx)
            // 只要有账号在挂机，就自动开启前台挂机服务
            if (BotStore.bots.value.any { it.running } && !BotState.running.value) {
                runCatching { KeepAliveService.start(ctx) }
            }
            delay(2000)
        }
    }

    // 每秒推进一次挂机在线时长时钟，驱动首页/详情页在线时间刷新。
    LaunchedEffect(Unit) {
        while (true) {
            AfkRuntime.tick.longValue++
            delay(1000)
        }
    }

    // pager 是唯一驱动源：滑动切页 → selected 跟着变；点底栏 → 动画滚到目标页
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { if (selected != it) selected = it }
    }
    // 切页时把顶栏对齐到该页自己的滚动位置
    LaunchedEffect(selected) {
        val st = scrollBehavior.state
        val limit = st.heightOffsetLimit
        val y = pageScrolls[selected].value.toFloat()
        st.heightOffset = (-y).coerceAtLeast(limit)
        st.contentOffset = y
    }
    val goPage: (Int) -> Unit = { i ->
        if (pagerState.currentPage != i) scope.launch { pagerState.animateScrollToPage(i) }
    }

    Box(Modifier.fillMaxSize()) {
        // 登录页作为覆盖层独占整屏；主界面 Scaffold 始终渲染。
        val loginState = AuthManager.state.value
        val loginActive = !AuthManager.uiHidden &&
            loginState !is LoginState.Idle && loginState !is LoginState.Done
        val homeSettingsOpen = selected == 1 && homeAccountId != null &&
            BotStore.authAccounts.value.any { it.id == homeAccountId }

        // 只有液态玻璃底栏（barMode 0）才需要 kyant 的记录层；
        // 默认的 COUI 悬浮底栏还挂着它，就是白白多一张满屏 GPU 纹理
        val backdrop = if (barMode == 0) rememberLayerBackdrop() else null

        // 登录页独占整屏：激活时不组合主界面 Scaffold（顶栏/底栏/Pager 全部隐藏）。
        if (loginActive) {
            LoginScreen(loginState, onBack = { AuthManager.dismissUi() })
        } else {
        Scaffold(
            containerColor = Color.Transparent,
            bottomBar = {
                if (barMode == 2) AppBottomBar(2, selected, { goPage(it) }, null)
            },
            topBar = {
                TopAppBar(
                    title = titles[selected],
                    largeTitle = titles[selected],
                    largeTitleFontSize = 40.sp,
                    scrollBehavior = scrollBehavior,
                    color = Color.Transparent,
                    // 凝光铺满整个顶栏（含大标题区域），内容从标题下面经过时是被糊掉的
                    glow = {
                        TopAppBarGlow(
                            backdrop = barBackdrop,
                            scrollOffsetPx = { scrollBehavior.state.glowScrollOffsetPx },
                            isDark = isDark,
                            baseColor = Bg,
                            // 不可见就关掉凝光：挂机时这层着色器一帧也不该跑
                            enabled = AppVisibility.visible.value,
                        )
                    },
                    actions = {
                        // 右上角悬浮按钮：信息页切换子页；首页的账号挂机设置页返回主首页
                        if (selected == 0) {
                            IconButton(
                                onClick = { infoMenuOpen = true },
                                modifier = Modifier
                                    .padding(end = 6.dp)
                                    .clip(CircleShape)
                                    .background(COUITheme.colorScheme.backgroundWithCard.copy(alpha = 0.72f))
                                    .preciseClickAnchor(infoMenuClick),
                            ) {
                                Icon(Icons.Filled.ArrowDropDown, contentDescription = Strings.switchInfoPage)
                            }
                        } else if (homeSettingsOpen) {
                            IconButton(
                                onClick = { homeAccountId = null },
                                modifier = Modifier
                                    .padding(end = 6.dp)
                                    .clip(CircleShape)
                                    .background(COUITheme.colorScheme.backgroundWithCard.copy(alpha = 0.72f)),
                            ) {
                                Icon(Icons.Filled.ArrowBack, contentDescription = Strings.backToHome)
                            }
                        }
                    },
                )
            },
        ) { pad ->
            // 记录层必须挂在「不滚动」的外层 Box 上：挂在 verticalScroll 容器上时，
            // 记录的 layer 会跟着滚动位移，玻璃底栏采样出来就是一坨重影。
            // 也不能把顶栏/底栏包进来，否则凝光会采到自己，糊成一块死色。
            CompositionLocalProvider(LocalFrostCard provides frost) {
            Box(Modifier.fillMaxSize()) {
            // 记录层只包「纸面 + 页面内容」：凝光、玻璃底栏、卡片磨砂都采它。
            // 底栏和对话框必须留在层外，否则会自己采样自己，凝光直接糊成一块死色。
            Box(
                Modifier
                    .fillMaxSize()
                    .layerBackdrop(barBackdrop)
                    .then(if (barMode == 0 && backdrop != null) Modifier.kyantLayerBackdrop(backdrop) else Modifier),
            ) {
                // 纸面画在记录层里：凝光、玻璃底栏、卡片磨砂都要采样到它
                Box(Modifier.fillMaxSize().layerBackdrop(bgBackdrop).background(paper)) {
                    if (bgMode == 2 && bgImage != null) {
                        Image(
                            bitmap = bgImage,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    // 五页全部提前组合好，切页是整页滑动而不是淡入
                    beyondViewportPageCount = 4,
                ) { index ->
                    Column(
                        Modifier
                            .fillMaxSize()
                            .nestedScroll(scrollBehavior.nestedScrollConnection)
                            .verticalScroll(pageScrolls[index])
                            .padding(bottom = pad.calculateBottomPadding())
                            .padding(horizontal = 16.dp),
                    ) {
                        Spacer(Modifier.height(pad.calculateTopPadding() + 6.dp))
                        when (index) {
                            0 -> InfoPage(
                                curVer = curVer,
                                infoTab = infoTab,
                                active = selected == 0,
                                onAddServer = {
                                    addServerValue = ""
                                    addServerError = false
                                    addServerDialog = true
                                },
                                onDeleteServer = { deleteServerTarget = it },
                            )
                            1 -> HomePage(
                                accountId = homeAccountId,
                                onOpenAccount = { homeAccountId = it },
                                onBack = { homeAccountId = null },
                            )
                            2 -> ModulePage(
                                onPickBackground = {
                                    pickImage.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                    )
                                },
                            )
                            3 -> LogPage(
                                logTab = logTab,
                                onTabChange = { logTab = it },
                                detailOn = detailOn,
                                onToggleDetail = {
                                    if (detailOn) {
                                        detailOn = false
                                        NativeBridge.setDetailLog(false)
                                    } else {
                                        askDetail = true
                                    }
                                },
                                onShowHelp = { askLogHelp = true },
                            )
                            else -> AboutPage(
                                curVer = curVer,
                                updateInfo = updateInfo,
                                updateChecking = updateChecking,
                                updateChecked = updateChecked,
                                onCheckUpdate = checkUpdate,
                            )
                        }
                        Spacer(Modifier.height(if (barMode == 2) 24.dp else 104.dp))
                    }
                }

            }

            // 浮动底栏画在内容之后、对话框之前：内容照旧从它后面过，
            // 对话框再压一层，就不至于被底栏盖住。
            if (barMode != 2) {
                AppBottomBar(
                    style = barMode,
                    selected = selected,
                    onSelect = { goPage(it) },
                    backdrop = backdrop,
                    couiBackdrop = barBackdrop,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                )
            }

            /* ---------------- 对话框 ----------------
             * 宿主还是外面那个 Scaffold（LocalDialogStates），所以必须写在它的内容层里；
             * 位置放在内容层的最后，图层就比三种底栏都高。
             * 不要再套一个 Scaffold 当宿主——那层空 Scaffold 会把页面点击全吃掉。
             */
            OverlayDialog(
                outsideMargin = dialogOutsideMargin(barMode),
                show = askDetail,
                title = Strings.detailLogWarnTitle,
                summary = Strings.detailLogWarnSummary,
                onDismissRequest = { askDetail = false },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(text = Strings.cancel, onClick = { askDetail = false }),
                    positive = DialogButtonBarAction(text = Strings.confirm, onClick = {
                        askDetail = false
                        detailOn = true
                        NativeBridge.setDetailLog(true)
                    }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            OverlayDialog(
                outsideMargin = dialogOutsideMargin(barMode),
                show = askLogHelp,
                title = Strings.logHelpTitle,
                summary = Strings.logHelpSummary,
                onDismissRequest = { askLogHelp = false },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(text = Strings.gotIt, onClick = { askLogHelp = false }),
                    positive = null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 更新提示：左边浏览器打开 release 页面，右边应用内下载并安装
            val pendingUpdate = updateInfo
            OverlayDialog(
                outsideMargin = dialogOutsideMargin(barMode),
                show = updateDialog && pendingUpdate != null,
                title = Strings.updateDialogTitle(pendingUpdate?.version ?: ""),
                summary = buildString {
                    if (pendingUpdate != null) {
                        if (pendingUpdate.notes.isNotBlank()) {
                            append(pendingUpdate.notes.trim())
                            append("\n\n")
                        }
                        append(Strings.updateFile(pendingUpdate.apkName))
                    }
                    if (updateDownloading) {
                        append("\n\n").append(Strings.downloadingProgress(updateProgress))
                    } else if (updateNotice.isNotBlank()) {
                        append("\n\n").append(updateNotice)
                    }
                },
                onDismissRequest = { if (!updateDownloading) updateDialog = false },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(
                        text = Strings.browserUpdate,
                        enabled = !updateDownloading && pendingUpdate != null,
                        onClick = {
                            pendingUpdate?.let {
                                UpdateManager.openBrowser(ctx, it.pageUrl.ifBlank { it.apkUrl })
                            }
                        },
                    ),
                    positive = DialogButtonBarAction(
                        text = if (updateDownloading) Strings.updating else Strings.updateNow,
                        recommended = true,
                        enabled = !updateDownloading && pendingUpdate != null,
                        onClick = {
                            if (pendingUpdate == null || updateDownloading) return@DialogButtonBarAction
                            updateDownloading = true
                            updateProgress = 0
                            updateNotice = ""
                            scope.launch {
                                val file = withContext(Dispatchers.IO) {
                                    UpdateManager.downloadApk(ctx, pendingUpdate) { p ->
                                        scope.launch { updateProgress = p }
                                    }
                                }
                                updateDownloading = false
                                if (file == null) {
                                    updateNotice = Strings.updateDownloadFailed
                                } else {
                                    val launched = UpdateManager.installApk(ctx, file)
                                    if (launched) {
                                        updateDialog = false
                                    } else {
                                        updateNotice = Strings.installPermissionTip
                                    }
                                }
                            }
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 首次启动的使用须知（COUI 原生 OverlayDialog）：关闭/返回/点外部都视为不同意并退出
            if (!statementAccepted) {
                OverlayDialog(
                    outsideMargin = dialogOutsideMargin(barMode),
                    show = true,
                    title = Strings.statementTitle,
                    summary = Strings.statementContent,
                    onDismissRequest = onExitStatement,
                ) {
                    DialogButtonBar(
                        negative = DialogButtonBarAction(
                            text = Strings.statementDisagree,
                            onClick = onExitStatement,
                        ),
                        positive = DialogButtonBarAction(
                            text = Strings.statementAgree,
                            recommended = true,
                            onClick = onAcceptStatement,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // 信息页「增加服务器信息」输入弹窗（COUI 原生 OverlayInputDialog）
            OverlayInputDialog(
                show = addServerDialog,
                title = Strings.serverDialogTitle,
                value = addServerValue,
                onValueChange = {
                    addServerValue = it
                    addServerError = false
                },
                label = Strings.serverDialogPlaceholder,
                summary = if (addServerError) Strings.serverAddressInvalid else null,
                summaryColor = Bad,
                negative = DialogButtonBarAction(
                    text = Strings.cancel,
                    onClick = {
                        addServerDialog = false
                        addServerError = false
                    },
                ),
                positive = DialogButtonBarAction(
                    text = Strings.confirm,
                    recommended = true,
                    onClick = {
                        val addr = ServerStore.normalize(addServerValue)
                        if (addr == null) {
                            addServerError = true
                        } else {
                            ServerStore.add(ctx, addr)
                            addServerDialog = false
                            addServerValue = ""
                            addServerError = false
                        }
                    },
                ),
                onDismissRequest = {
                    addServerDialog = false
                    addServerError = false
                },
            )

            // 删除服务器确认弹窗（标题「删除此服务器信息？」，左取消右删除）
            val pendingDelete = deleteServerTarget
            OverlayDialog(
                outsideMargin = dialogOutsideMargin(barMode),
                show = pendingDelete != null,
                title = Strings.deleteServerTitle,
                onDismissRequest = { deleteServerTarget = null },
            ) {
                DialogButtonBar(
                    negative = DialogButtonBarAction(
                        text = Strings.cancel,
                        onClick = { deleteServerTarget = null },
                    ),
                    positive = DialogButtonBarAction(
                        text = Strings.delete,
                        onClick = {
                            if (pendingDelete != null) ServerStore.remove(ctx, pendingDelete)
                            deleteServerTarget = null
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 信息页右上角悬浮按钮的下拉弹窗：主信息页 / 聊天信息 / 坐标信息 / 背包信息
            OverlayDropdownPopup(
                entry = DropdownEntry(
                    listOf(Strings.mainInfoPage, Strings.chatInfo, Strings.coordinateInfo, Strings.inventoryInfo).mapIndexed { i, text ->
                        DropdownItem(
                            text = text,
                            selected = i == infoTab,
                            onClick = { infoTab = i },
                        )
                    }
                ),
                show = infoMenuOpen,
                onDismiss = { infoMenuOpen = false },
                onDismissFinished = { infoMenuClick.clear() },
                maxHeight = null,
                dropdownColors = DropdownDefaults.dropdownColors(),
                renderInRootScaffold = true,
                preciseClickState = infoMenuClick,
            )
            }
            }
        }
        }

        // 裁剪页盖在最上层（含底栏），裁完才存盘
        val cropTarget = cropSource
        if (cropTarget != null) {
            CropBackgroundScreen(
                source = cropTarget,
                onCancel = {
                    cropSource = null
                    // 裁图源是 2200px 级软位图（几十 MB），取消就立刻还回去
                    if (!cropTarget.isRecycled) cropTarget.recycle()
                },
                onDone = { cropped ->
                    cropSource = null
                    // 压缩 JPEG + 算亮度都是重活，挪到 IO；写完再回主线程切状态
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            saveCustomBackground(ctx, cropped).also {
                                if (!cropped.isRecycled) cropped.recycle()
                                if (cropped !== cropTarget && !cropTarget.isRecycled) {
                                    cropTarget.recycle()
                                }
                            }
                        }
                        if (saved != null) {
                            BgPrefs.setCustom(ctx, saved.path)
                            BgPrefs.setLuma(ctx, saved.luma)
                        }
                    }
                },
            )
        }
    }
}

/* ---------------- 第 1 页：信息 ---------------- */

@Composable
private fun InfoPage(
    curVer: String,
    infoTab: Int,
    active: Boolean = true,
    onAddServer: () -> Unit = {},
    onDeleteServer: (String) -> Unit = {},
) {
    when (infoTab) {
        1 -> ChatInfoPage()
        2 -> CoordinateInfoPage()
        3 -> InventoryInfoPage(active = active)
        else -> MainInfoPage(
            curVer,
            active = active,
            onAddServer = onAddServer,
            onDeleteServer = onDeleteServer,
        )
    }
}

/** 递归统计文件/目录大小（字节）。 */
private fun dirSize(f: File): Long =
    if (f.isDirectory) f.listFiles()?.sumOf { dirSize(it) } ?: 0L else f.length()

/** 人类可读的文件大小。 */
private fun formatBytes(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024L * 1024L -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    else -> String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

/** 多行列表信息行：标题 + 下方逐行内容（文件列表 / 目录大小等）。 */
@Composable
private fun MultiLineInfoRow(title: String, lines: List<String>) {
    BasicComponent(
        title = title,
        summary = lines.joinToString("\n").ifEmpty { "—" },
    )
}

/** 服务器状态卡片的详情行：把 Ping 返回的 MOTD / 版本 / 协议 / 人数 / 模式 / 世界 / ID / 延迟都列出来。 */
private fun serverDetailLines(st: ServerPingState?): List<String> {
    if (st == null || st.online != true) return emptyList()
    val lines = mutableListOf<String>()
    val motd = st.motdLines
        .filter { it.isNotBlank() }
        .map { it.replace(Regex("§."), "") }
        .joinToString(" / ")
    if (motd.isNotBlank()) lines.add(Strings.serverInfoMotd(motd))
    val ver = st.version
    if (ver != null || st.protocol != null) {
        lines.add(Strings.serverInfoVersion(ver ?: "?", st.protocol))
    }
    if (st.playersOnline != null || st.playersMax != null) {
        lines.add(Strings.serverInfoPlayers(st.playersOnline, st.playersMax))
    }
    if (!st.gamemode.isNullOrBlank()) lines.add(Strings.serverInfoGamemode(st.gamemode))
    if (!st.edition.isNullOrBlank()) lines.add(Strings.serverInfoEdition(st.edition))
    if (!st.levelName.isNullOrBlank()) lines.add(Strings.serverInfoWorld(st.levelName))
    if (!st.serverId.isNullOrBlank()) lines.add(Strings.serverInfoServerId(st.serverId))
    if (st.latencyMs != null) lines.add(Strings.serverInfoLatency(st.latencyMs))
    if (lines.isEmpty()) lines.add(Strings.serverNoDetails)
    return lines
}

@Composable
private fun MainInfoPage(
    curVer: String,
    active: Boolean = true,
    onAddServer: () -> Unit = {},
    onDeleteServer: (String) -> Unit = {},
) {
    val ctx = LocalContext.current
    var logLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var chatLines by remember { mutableStateOf<List<String>>(emptyList()) }
    val servers = ServerStore.servers.value
    val foreground = AppVisibility.visible.value
    var pingStates by remember { mutableStateOf<Map<String, ServerPingState>>(emptyMap()) }

    // 服务器状态查询：每秒查一次；仅作 RakNet Ping 查询（不登录）；退后台/离开信息页立即停止
    LaunchedEffect(servers, active, foreground) {
        if (servers.isEmpty()) {
            pingStates = emptyMap()
            return@LaunchedEffect
        }
        if (!active || !foreground) return@LaunchedEffect
        while (isActive) {
            val started = System.currentTimeMillis()
            pingStates = pingServers(servers)
            val remain = 1000L - (System.currentTimeMillis() - started)
            delay(remain.coerceAtLeast(100L))
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            val pair = withContext(Dispatchers.IO) {
                val external = File(Environment.getExternalStorageDirectory(), LogPaths.ROOT_NAME)
                val root = if (external.exists()) external else File(ctx.filesDir, LogPaths.ROOT_NAME)
                val logs = runCatching {
                    root.listFiles()?.sortedBy { it.name }?.map { f ->
                        "${f.name}  ${formatBytes(dirSize(f))}"
                    }.orEmpty()
                }.getOrDefault(emptyList())
                val chatRoot = File(root, LogPaths.CHAT_DIR_NAME)
                val chats = runCatching {
                    chatRoot.listFiles()
                        ?.filter { it.isDirectory }
                        ?.sortedBy { it.name }
                        ?.map { d -> "${d.name}  ${formatBytes(dirSize(d))}" }
                        .orEmpty()
                }.getOrDefault(emptyList())
                logs to chats
            }
            logLines = pair.first
            chatLines = pair.second
            delay(3000)
        }
    }

    Group {
        item { InfoRow(Strings.version, curVer) }
        item { InfoRow(Strings.logDirectory, LogPaths.dir(ctx).absolutePath) }
        // 锁定文本：不替换成实际账号名
        item { InfoRow(Strings.chatDirectory, Strings.chatDirectoryPathHint) }
        item { InfoRow(Strings.supportedProtocols, "1.26.00~1.26.70") }
        item {
            MultiLineInfoRow(
                title = Strings.logSize,
                lines = logLines.ifEmpty { listOf(Strings.noFiles) },
            )
        }
        item {
            MultiLineInfoRow(
                title = Strings.recordSize,
                lines = chatLines.ifEmpty { listOf(Strings.noFiles) },
            )
        }
        item {
            val running = BotState.running.value
            InfoRow(
                title = Strings.foregroundAfkService,
                value = if (running) Strings.running else Strings.stopped,
                valueColor = if (running) Accent else Bad,
            )
        }
    }

    // 第二张卡片：全部已保存账号（离线也列出）+ 挂机状态
    val accounts = BotStore.authAccounts.value
    Group {
        if (accounts.isEmpty()) {
            item { InfoRow("", Strings.noAccountsHint) }
        } else {
            accounts.forEach { account ->
                val st = BotStore.botByGamertag(account.gamertag)?.status ?: "offline"
                item {
                    InfoRow(
                        title = account.gamertag,
                        value = Strings.statusText(st),
                        valueColor = when (st.lowercase(Locale.ROOT)) {
                            "online" -> Accent
                            "connecting" -> TextMain
                            else -> Bad
                        },
                    )
                }
            }
        }
    }

    // 第三张卡片：服务器状态（第一条为「增加服务器信息」，下方是已添加服务器的查询状态）
    Group {
        item {
            BasicComponent(
                title = Strings.addServerInfo,
                onClick = onAddServer,
            )
        }
        servers.forEach { address ->
            val st = pingStates[address]
            item {
                val details = serverDetailLines(st)
                BasicComponent(
                    title = address,
                    summary = details.takeIf { it.isNotEmpty() }?.joinToString("\n"),
                    onClick = { onDeleteServer(address) },
                    endActions = {
                        Text(
                            when {
                                st == null -> Strings.serverQuerying
                                st.online == true -> Strings.serverOnline
                                else -> Strings.serverOffline
                            },
                            color = when (st?.online) {
                                true -> Accent
                                false -> Bad
                                else -> Sub
                            },
                            style = COUITheme.textStyles.bodyS,
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun CoordinateInfoPage() {
    // 下拉项依在线账号决定，每条就是账号名字（与聊天信息页一致的切换卡片）
    val onlineNames = BotStore.authAccounts.value
        .filter { BotStore.botByGamertag(it.gamertag)?.status.equals("online", true) }
        .map { it.gamertag }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val current = picked?.takeIf { it in onlineNames } ?: onlineNames.firstOrNull()

    // 第一张卡片：不需要小标题，点击弹出 COUI 下拉切换在线账号
    Group(showDividers = false) {
        item {
            OverlayDropdownPreference(
                title = Strings.playerCoordinates,
                summary = if (current == null) Strings.noOnlineAccounts else Strings.tapSwitchAccount(current),
                items = onlineNames,
                selectedIndex = onlineNames.indexOf(current).coerceAtLeast(0),
                onSelectedIndexChange = { idx -> picked = onlineNames.getOrNull(idx) },
            )
        }
    }

    // 第二张卡片：该账号视野里全部玩家的位置（真实名字）
    val snap = current?.let { BotStore.botByGamertag(it) }
    val players = snap?.players.orEmpty()
    // bot 自己的坐标来自进服时的 StartGamePacket，只读一次；其他玩家来自 PlayerList/PlayerLocation
    Group(Strings.allPlayerPositions) {
        if (current == null) {
            item { InfoRow("", Strings.noOnlineAccounts) }
        } else if (players.isEmpty()) {
            item { InfoRow("", Strings.noPlayerPositions) }
        } else {
            players.forEach { p ->
                item {
                    val playerName = Regex("^未知玩家\\((\\d+)\\)$").matchEntire(p.name)?.let {
                        Strings.unknownPlayer(it.groupValues[1])
                    } ?: p.name
                    InfoRow(
                        title = playerName,
                        value = String.format(Locale.ROOT, "X %.2f  Y %.2f  Z %.2f", p.x, p.y, p.z),
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatInfoPage() {
    val ctx = LocalContext.current
    // 下拉项依在线账号决定，每条就是账号名字
    val onlineNames = BotStore.authAccounts.value
        .filter { BotStore.botByGamertag(it.gamertag)?.status.equals("online", true) }
        .map { it.gamertag }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    val current = picked?.takeIf { it in onlineNames } ?: onlineNames.firstOrNull()

    LaunchedEffect(current) {
        current?.let { ChatStore.ensureLoaded(ctx, it) }
    }

    // 第一张卡片：不需要小标题，点击标题行弹出 COUI 下拉切换在线账号
    Group(showDividers = false) {
        item {
            OverlayDropdownPreference(
                title = Strings.serverChatInfo,
                summary = if (current == null) Strings.noOnlineAccounts else Strings.tapSwitchAccount(current),
                items = onlineNames,
                selectedIndex = onlineNames.indexOf(current).coerceAtLeast(0),
                onSelectedIndexChange = { idx -> picked = onlineNames.getOrNull(idx) },
            )
        }
    }

    // 输入设置项卡片（夹在聊天切换卡片和聊天内容卡片中间），
    // 右侧原本的清除小悬浮键换成「发送」，发送账号即当前查看聊天数据的账号
    Group(showDividers = false) {
        item {
            InputView(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxWidth(),
                title = Strings.sendChat,
                label = Strings.inputChatMessage,
                singleLine = true,
                showClearButton = false,
                // 内部底色透明，露出外层 Group 的磨砂模糊效果
                colors = InputViewDefaults.inputViewColors(cardColor = Color.Transparent),
                trailingIcon = {
                    SendChatButton(
                        enabled = current != null && draft.isNotBlank(),
                        onClick = {
                            val acc = current ?: return@SendChatButton
                            val text = draft.trim()
                            if (text.isEmpty()) return@SendChatButton
                            if (ChatStore.send(acc, text)) {
                                draft = ""
                            } else {
                                LogStore.error(Strings.sendChatFailed(acc))
                            }
                        },
                    )
                },
            )
        }
    }

    // 始终只显示最新 20 条（按时间正序：旧在上、新在下）
    val msgs = ChatStore.messages.value[current].orEmpty().takeLast(20)
    val bodyText = when {
        current == null -> Strings.noOnlineAccounts
        msgs.isEmpty() -> Strings.noChatMessages
        else -> msgs.joinToString("\n") { "[${it.time}] ${MessageTranslator.translate(it.text)}" }
    }
    val headerText = current?.let { acc ->
        val path = ChatStore.latestFiles.value[acc]?.takeIf { it.isNotEmpty() }
            ?: (LogPaths.chatDir(ctx, acc).absolutePath + "/yyyy-MM-dd_HH-mm-ss.log")
        Strings.chatLogFileAt(path)
    }
    val chatFrost = LocalFrostCard.current
    val chatTextStyle = COUITheme.textStyles.bodyS.copy(
        fontFamily = FontFamily.Monospace,
        lineHeight = 16.sp,
    )
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 0.dp, bottom = 14.dp)
            .heightIn(max = 520.dp)
            .frostSurface(),
        colors = if (chatFrost != null) frostCardColors() else CardDefaults.defaultColors(),
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            // 文件路径提示行：比聊天文字更高亮；后面仍保留完整 20 条聊天
            if (headerText != null) {
                Text(
                    headerText,
                    color = COUITheme.colorScheme.labelPrimary,
                    style = chatTextStyle.copy(fontWeight = FontWeight.Bold),
                )
            }
            Text(
                bodyText,
                color = COUITheme.colorScheme.labelSecondary,
                style = chatTextStyle,
            )
        }
    }
}

/** 输入框右侧的「发送」小悬浮按键（替换原本的清除键）。 */
@Composable
private fun SendChatButton(enabled: Boolean, onClick: () -> Unit) {
    val bg = if (enabled) {
        COUITheme.colorScheme.green
    } else {
        COUITheme.colorScheme.labelSecondary.copy(alpha = 0.35f)
    }
    Box(
        modifier = Modifier
            .padding(end = 6.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            Strings.send,
            color = Color.White,
            style = COUITheme.textStyles.bodyS,
        )
    }
}

/* ---------------- 第 2 页：首页 ---------------- */

@Composable
private fun HomePage(
    accountId: String?,
    onOpenAccount: (String) -> Unit,
    onBack: () -> Unit,
) {
    val account = accountId?.let { id ->
        BotStore.authAccounts.value.firstOrNull { it.id == id }
    }
    if (account != null) {
        // 按账号 id 重建整棵设置页，避免两个账号的输入状态互相残留
        key(account.id) {
            AccountSettingsPage(account, onBack = onBack)
        }
    } else {
        BotHomePanel(onOpenAccount = { onOpenAccount(it.id) })
    }
}

/* ---------------- 第 3 页：设置 ---------------- */

@Composable
private fun ModulePage(onPickBackground: () -> Unit) {
    val ctx = LocalContext.current
    // 通知权限要到才起服务：授权回来再 start，避免请求和启动时序错开
    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) KeepAliveService.start(ctx) }
    var langOpen by remember { mutableStateOf(false) }
    val langClick = rememberPreciseClickState()

    Group(Strings.afkService) {
        item {
            SwitchPreference(
                checked = BotState.running.value,
                title = Strings.foregroundAfkService,
                summary = if (BotState.running.value) {
                    Strings.heartbeatInfo(
                        BotState.ticks.longValue,
                        BotState.intervalMs.longValue,
                    )
                } else {
                    Strings.serviceDescription
                },
                onCheckedChange = { on ->
                    if (!on) {
                        KeepAliveService.stop(ctx)
                    } else if (
                        android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU ||
                        ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) {
                        // Android 12 及以下没有运行时通知权限，直接起服务
                        KeepAliveService.start(ctx)
                    } else {
                        // 13 起通知要授权：拿不到也照样能起服务，只是通知不显示
                        notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
            )
        }
        item {
            SliderPreference(
                value = BotState.baseIntervalMs.longValue.toFloat(),
                onValueChange = { BotState.baseIntervalMs.longValue = it.toLong() },
                onValueChangeFinished = { },
                title = Strings.baseIntervalTitle,
                summary = Strings.baseIntervalSummary,
                valueText = "${BotState.baseIntervalMs.longValue} ms",
                valueRange = 200f..3000f,
            )
        }
        item {
            // 无法被攻击开关：开启=不修复（默认），关闭=修复；数值持久化在 SharedPreferences。
            SwitchPreference(
                checked = BotOptions.unattackable.value,
                title = Strings.unattackableTitle,
                summary = Strings.unattackableSummary,
                onCheckedChange = { on -> BotOptions.setUnattackable(ctx, on) },
            )
        }
    }

    // 外观卡片（原关于页，移到挂机服务下面）
    Group(Strings.appearance) {
        item {
            OverlayDropdownPreference(
                title = Strings.barStyle,
                items = listOf(Strings.barLiquidGlass, Strings.barCoui, Strings.barFixed),
                selectedIndex = UiPrefs.bar.value,
                onSelectedIndexChange = { i -> UiPrefs.setBar(ctx, i) },
            )
        }
        item {
            OverlayDropdownPreference(
                title = Strings.background,
                items = listOf(Strings.bgLight, Strings.bgDark, Strings.bgCustom),
                selectedIndex = BgPrefs.mode.value,
                summary = when (BgPrefs.mode.value) {
                    2 -> Strings.bgAlbum
                    1 -> Strings.bgPureBlack
                    else -> Strings.bgPureWhite
                },
                onSelectedIndexChange = { i ->
                    when (i) {
                        // 纸面色和主题必须配套，否则白纸配浅字直接看不见
                        0 -> {
                            BgPrefs.setMode(ctx, 0)
                            UiPrefs.set(ctx, 1)
                        }
                        1 -> {
                            BgPrefs.setMode(ctx, 1)
                            UiPrefs.set(ctx, 2)
                        }
                        // 自定义：先选图、再裁剪，存盘成功才真正切过去
                        else -> onPickBackground()
                    }
                },
            )
        }
        if (BgPrefs.mode.value == 2) {
            item {
                ArrowPreference(
                    title = Strings.changeBackgroundImage,
                    summary = Strings.changeBackgroundImageSummary,
                    onClick = onPickBackground,
                )
            }
        }
        item {
            // 卡片磨砂强度：拖动时实时生效，松手才落盘
            SliderPreference(
                value = BgPrefs.blur.value,
                onValueChange = { BgPrefs.blur.value = it },
                onValueChangeFinished = { BgPrefs.setBlur(ctx, BgPrefs.blur.value) },
                title = Strings.cardBlur,
                summary = Strings.cardBlurSummary,
                valueText = BgPrefs.blur.value.roundToInt().toString(),
                valueRange = 0f..120f,
            )
        }
        item {
            SliderPreference(
                value = BgPrefs.tint.value,
                onValueChange = { BgPrefs.tint.value = it },
                onValueChangeFinished = { BgPrefs.setTint(ctx, BgPrefs.tint.value) },
                title = Strings.cardTint,
                summary = when {
                    BgPrefs.tint.value < 45f -> Strings.tintDarkSummary
                    BgPrefs.tint.value > 55f -> Strings.tintLightSummary
                    else -> Strings.tintGlassSummary
                },
                valueText = BgPrefs.tint.value.roundToInt().toString(),
                valueRange = 0f..100f,
            )
        }
    }

    // 语言设置：点击弹出 COUI OverlayListPopup
    Group(showDividers = false) {
        item {
            ArrowPreference(
                title = Strings.language,
                modifier = Modifier.preciseClickAnchor(langClick),
                endActions = {
                    Text(
                        LangPrefs.lang.value.displayName,
                        color = Accent,
                        style = COUITheme.textStyles.bodyS,
                    )
                },
                onClick = { langOpen = true },
            )
        }
    }

    OverlayListPopup(
        show = langOpen,
        alignment = PopupPositionProvider.Align.End,
        onDismissRequest = { langOpen = false },
        onDismissFinished = { langClick.clear() },
        maxHeight = 420.dp,
        renderInRootScaffold = true,
        preciseClickState = langClick,
    ) {
        ListPopupColumn {
            AppLang.entries.forEachIndexed { index, lang ->
                DropdownImpl(
                    item = DropdownItem(
                        text = lang.displayName,
                        selected = lang == LangPrefs.lang.value,
                        onClick = {
                            LangPrefs.set(ctx, lang)
                            langOpen = false
                        },
                    ),
                    optionSize = AppLang.entries.size,
                    isSelected = lang == LangPrefs.lang.value,
                    index = index,
                    onSelectedIndexChange = {
                        LangPrefs.set(ctx, lang)
                        langOpen = false
                    },
                )
            }
        }
    }
}

/* ---------------- 第 4 页：日志 ---------------- */

@Composable
private fun LogPage(
    logTab: Int,
    onTabChange: (Int) -> Unit,
    detailOn: Boolean,
    onToggleDetail: () -> Unit,
    onShowHelp: () -> Unit,
) {
    val ctx = LocalContext.current
    var tip by remember { mutableStateOf("") }

    // 胶囊分段控件（可点可拖）
    SegmentButton(
        items = listOf(Strings.scriptLogs, Strings.errorLogs, Strings.detailedLogs),
        selectedIndex = logTab,
        onSelectedIndexChange = onTabChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 12.dp),
    )

    Group(showDividers = false) {
        item {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ModeChip(Strings.clearLogs, false) {
                    val dir = LogPaths.dir(ctx)
                    runCatching {
                        dir.listFiles()?.forEach { it.deleteRecursively() }
                    }
                    LogStore.clear()
                    tip = Strings.logsCleared
                }
                ModeChip(Strings.detailedLogs, detailOn) { onToggleDetail() }
                ModeChip(Strings.question, false) { onShowHelp() }
                Spacer(Modifier.weight(1f))
            }
        }
        if (tip.isNotEmpty()) {
            item {
                Text(
                    tip,
                    color = Sub,
                    style = COUITheme.textStyles.bodyS,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
    }

    val lines = when (logTab) {
        0 -> LogStore.all()
        1 -> LogStore.errors()
        // 详细日志只展示最近 50 条，避免超长卡片把模糊层撑爆
        else -> LogStore.detailed().takeLast(50)
    }
    val text = lines
        .map { "[${it.time}] [${it.level}] ${LogLocalizer.localize(it.text)}" }
        .ifEmpty {
            listOf(
                when (logTab) {
                    0 -> Strings.noLogs
                    1 -> Strings.noErrors
                    else -> Strings.noDetailedLogs
                }
            )
        }
        .joinToString("\n")
    val logFrost = LocalFrostCard.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp)
            .heightIn(max = 520.dp)
            .frostSurface(),
        colors = if (logFrost != null) frostCardColors() else CardDefaults.defaultColors(),
    ) {
        Text(
            text,
            color = COUITheme.colorScheme.labelSecondary,
            style = COUITheme.textStyles.bodyS.copy(
                fontFamily = FontFamily.Monospace,
                lineHeight = 16.sp,
            ),
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        )
    }
}

/* ---------------- 第 5 页：关于 ---------------- */

/** 从 assets 读取长文本（许可证正文），读取完成前返回空串。 */
@Composable
private fun rememberAssetText(asset: String): String {
    val ctx = LocalContext.current
    var text by remember(asset) { mutableStateOf("") }
    LaunchedEffect(asset) {
        text = withContext(Dispatchers.IO) {
            runCatching {
                ctx.assets.open(asset).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrDefault("")
        }
    }
    return text
}

@Composable
private fun AboutPage(
    curVer: String,
    updateInfo: UpdateInfo?,
    updateChecking: Boolean,
    updateChecked: Boolean,
    onCheckUpdate: () -> Unit,
) {
    val ctx = LocalContext.current
    var showApache by remember { mutableStateOf(false) }
    var showThirdParty by remember { mutableStateOf(false) }
    val apacheText = rememberAssetText("licenses/LICENSE-Apache-2.0.txt")
    // 第三方许可正文跟随当前语言切换
    val thirdPartyText = rememberAssetText(
        "licenses/THIRD_PARTY_LICENSES_${LangPrefs.lang.value.licenseCode}.txt",
    )

    // 检查更新卡片
    Group(showDividers = false) {
        item {
            val statusText = when {
                updateChecking -> Strings.checking
                updateInfo != null -> Strings.newVersion(updateInfo.version)
                updateChecked -> Strings.alreadyLatest
                else -> Strings.currentVersion(curVer)
            }
            ArrowPreference(
                title = Strings.checkUpdate,
                enabled = !updateChecking,
                endActions = {
                    Text(
                        statusText,
                        color = if (updateInfo != null || updateChecking) Accent else Sub,
                        style = COUITheme.textStyles.bodyS,
                    )
                },
                onClick = onCheckUpdate,
            )
        }
    }

    Group {
        item {
            ArrowPreference(
                title = Strings.aboutAuthor,
                endActions = {
                    Text("zhongqi", color = Accent, style = COUITheme.textStyles.bodyS)
                },
                onClick = {
                    runCatching {
                        ctx.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/zhongqi6568-byte")),
                        )
                    }
                },
            )
        }
        item {
            ArrowPreference(
                title = Strings.openSourceLicense,
                endActions = {
                    Text("Apache-2.0", color = Accent, style = COUITheme.textStyles.bodyS)
                },
                onClick = { showApache = true },
            )
        }
        item {
            ArrowPreference(
                title = Strings.thirdPartyLicense,
                onClick = { showThirdParty = true },
            )
        }
    }

    OverlayDialog(
        outsideMargin = dialogOutsideMargin(UiPrefs.bar.value),
        show = showApache,
        title = Strings.openSourceLicense + " · Apache-2.0",
        summary = apacheText,
        onDismissRequest = { showApache = false },
    ) {
        DialogButtonBar(
            negative = null,
            positive = DialogButtonBarAction(text = Strings.confirm, onClick = { showApache = false }),
            modifier = Modifier.fillMaxWidth(),
        )
    }

    OverlayDialog(
        outsideMargin = dialogOutsideMargin(UiPrefs.bar.value),
        show = showThirdParty,
        title = Strings.thirdPartyLicense,
        summary = thirdPartyText,
        onDismissRequest = { showThirdParty = false },
    ) {
        DialogButtonBar(
            negative = null,
            positive = DialogButtonBarAction(text = Strings.confirm, onClick = { showThirdParty = false }),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/* ---------------- 背景裁剪页 ---------------- */

/**
 * 相册选完图之后的裁剪页。
 * 裁剪框固定为屏幕比例（出来就是一张满屏背景），手指拖动 / 双指缩放选可见区域，
 * 图片始终按 cover 铺满框，框里不会露黑边。
 */
@Composable
private fun CropBackgroundScreen(
    source: Bitmap,
    onCancel: () -> Unit,
    onDone: (Bitmap) -> Unit,
) {
    val image = remember(source) { source.asImageBitmap() }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val margin = 20.dp
            // 框的比例 = 屏幕比例：裁出来的图直接铺满屏幕，不拉伸也不留白
            val frameW = maxWidth - margin * 2
            val frameH = frameW * (maxHeight.value / maxWidth.value)
            val fw = with(density) { frameW.toPx() }
            val fh = with(density) { frameH.toPx() }
            val bw = image.width.toFloat()
            val bh = image.height.toFloat()
            // cover：保证任何时候图都比框大
            val base = max(fw / bw, fh / bh)

            var scale by remember(fw, fh) { mutableFloatStateOf(1f) }
            var offset by remember(fw, fh) { mutableStateOf(Offset.Zero) }

            fun clamp(o: Offset, s: Float): Offset {
                val k = base * s
                val mx = ((bw * k - fw) / 2f).coerceAtLeast(0f)
                val my = ((bh * k - fh) / 2f).coerceAtLeast(0f)
                return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
            }

            fun cropRegion(): Bitmap {
                val k = base * scale
                val cw = (fw / k).roundToInt().coerceIn(1, image.width)
                val ch = (fh / k).roundToInt().coerceIn(1, image.height)
                val x = (bw / 2f - fw / (2f * k) - offset.x / k)
                    .roundToInt().coerceIn(0, image.width - cw)
                val y = (bh / 2f - fh / (2f * k) - offset.y / k)
                    .roundToInt().coerceIn(0, image.height - ch)
                val cropped = Bitmap.createBitmap(source, x, y, cw, ch)
                // 竖屏满屏图 1440px 宽足够，再大只是白占内存
                return if (cropped.width > 1440) {
                    val h = (cropped.height * 1440f / cropped.width).roundToInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(cropped, 1440, h, true)
                } else {
                    cropped
                }
            }

            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(fw, fh) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val ns = (scale * zoom).coerceIn(1f, 5f)
                            offset = clamp(offset + pan, ns)
                            scale = ns
                        }
                    },
            ) {
                val k = base * scale
                val w = bw * k
                val h = bh * k
                val left = (size.width - w) / 2f + offset.x
                val top = (size.height - h) / 2f + offset.y
                drawImage(
                    image = image,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(image.width, image.height),
                    dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                    dstSize = IntSize(w.roundToInt(), h.roundToInt()),
                    filterQuality = FilterQuality.Medium,
                )
            }

            // 框外压暗 + 1.5dp 白描边，让人一眼看出裁哪块
            Canvas(Modifier.fillMaxSize()) {
                val fl = (size.width - fw) / 2f
                val ft = (size.height - fh) / 2f
                val dim = Color.Black.copy(alpha = 0.62f)
                drawRect(dim, Offset.Zero, Size(size.width, ft.coerceAtLeast(0f)))
                drawRect(
                    dim,
                    Offset(0f, ft + fh),
                    Size(size.width, (size.height - ft - fh).coerceAtLeast(0f)),
                )
                drawRect(dim, Offset(0f, ft), Size(fl.coerceAtLeast(0f), fh))
                drawRect(
                    dim,
                    Offset(fl + fw, ft),
                    Size((size.width - fl - fw).coerceAtLeast(0f), fh),
                )
                drawRect(
                    color = Color.White.copy(alpha = 0.9f),
                    topLeft = Offset(fl, ft),
                    size = Size(fw, fh),
                    style = Stroke(width = 1.5f * density.density),
                )
            }

            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(Strings.cropBackground, color = Color.White, style = COUITheme.textStyles.headlineS)
                Spacer(Modifier.height(6.dp))
                Text(
                    Strings.cropGestureHint,
                    color = Color.White.copy(alpha = 0.65f),
                    style = COUITheme.textStyles.bodyS,
                )
            }

            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 22.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CropAction(Strings.cancel, false, Modifier.weight(1f), onCancel)
                CropAction(Strings.done, true, Modifier.weight(1f)) { onDone(cropRegion()) }
            }
        }
    }
}

/** 裁剪页底部按钮：不跟随主题，固定深底白字，避免浅色主题下糊成一片 */
@Composable
private fun CropAction(
    label: String,
    accent: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .height(50.dp)
            .clip(RoundedCornerShape(25.dp))
            .background(if (accent) Color(0xFF0A84FF) else Color.White.copy(alpha = 0.16f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, style = COUITheme.textStyles.buttonM)
    }
}
