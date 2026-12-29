package com.example.couitpl

import android.content.Intent
import android.net.Uri
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.be.afk.AfkConfig
import com.be.afk.AfkConfigStore
import com.be.afk.AfkRuntime
import com.be.afk.BotStore
import com.be.afk.LogStore
import com.be.afk.ProtocolVersions
import com.be.afk.auth.AccountStore
import com.be.afk.auth.AuthAccount
import com.be.afk.auth.AuthManager
import com.be.afk.auth.LoginState
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.ButtonMaterial
import io.github.suqi8.coui.kmp.effect.LocalMaterialBackdrop
import io.github.suqi8.coui.kmp.basic.InputView
import io.github.suqi8.coui.kmp.basic.InputViewDefaults
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import io.github.suqi8.coui.kmp.overlay.OverlayDialog
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.preference.ListPreference
import io.github.suqi8.coui.kmp.preference.ListPreferenceEntry
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "be_afk"

/**
 * 首页业务面板：登录入口 + 挂机账号卡片。每个账号一行，显示状态与在线时间，
 * 点击进入该账号独立的挂机配置页（与信息页一样在页面内切换子页）；账号之间互不串联。
 */
@Composable
fun BotHomePanel(onOpenAccount: (AuthAccount) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val accounts = BotStore.authAccounts.value
    val loginState = AuthManager.state.value
    val busy = loginState is LoginState.Requesting ||
        loginState is LoginState.Authorizing ||
        loginState is LoginState.Finishing

    Group {
        item {
            ArrowPreference(
                title = if (busy) Strings.loggingIn else Strings.loginMicrosoft,
                summary = Strings.loginHint,
                onClick = { AuthManager.startLogin(ctx) },
            )
        }

        val status = when (loginState) {
            is LoginState.Requesting -> Strings.loginOpening
            is LoginState.Authorizing -> Strings.loginAuthorizing
            is LoginState.Finishing -> Strings.loginFinishing
            is LoginState.Done -> Strings.loginDone(loginState.gamertag)
            is LoginState.Error -> Strings.loginFailed(loginState.message)
            LoginState.Idle -> ""
        }
        if (status.isNotEmpty()) item { InfoRow(Strings.status, status) }
    }

    // 账号卡片与挂机卡片中间：全部上线 / 全部下线（透明材质 + 背景模糊 + 按压缩放）
    Group(showDividers = false) {
        item {
            val buttonBackdrop = rememberFrostButtonBackdrop()
            // 浅色模式下透明白色会和白色卡片融为一体，切换成可见的按钮配色
            val buttonColors = if (COUITheme.colorScheme.isDark) {
                ButtonDefaults.buttonColorsTransparent()
            } else {
                ButtonDefaults.buttonColors()
            }
            CompositionLocalProvider(LocalMaterialBackdrop provides buttonBackdrop) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            val list = BotStore.authAccounts.value
                            if (list.isEmpty()) return@Button
                            LogStore.info(Strings.logStartingAll)
                            scope.launch(Dispatchers.IO) {
                                for (a in list) {
                                    val snap = BotStore.botByGamertag(a.gamertag)
                                    if (snap?.status.equals("online", true) ||
                                        snap?.status.equals("connecting", true)
                                    ) {
                                        continue
                                    }
                                    val cfg = AfkConfigStore.get(ctx, a.id)
                                    BotStore.pushBot(ctx, a, cfg)
                                    BotStore.startBot(a)
                                    LogStore.info(
                                        Strings.logStartAfk(a.gamertag, cfg.host, cfg.port, cfg.protocol),
                                    )
                                    if (cfg.joinDelay > 0) delay(cfg.joinDelay * 1000L)
                                }
                                BotStore.refreshBots(ctx)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = buttonColors,
                        material = ButtonMaterial.Auto,
                        materialBackdrop = true,
                        pressScaleEnabled = true,
                    ) {
                        Text(Strings.startAll, style = COUITheme.textStyles.bodyS)
                    }
                    Button(
                        onClick = {
                            val list = BotStore.authAccounts.value
                            if (list.isEmpty()) return@Button
                            LogStore.info(Strings.logStoppingAll)
                            scope.launch(Dispatchers.IO) {
                                for (a in list) {
                                    BotStore.stopBot(a)
                                    LogStore.info(Strings.logForceStopAfk(a.gamertag))
                                }
                                BotStore.refreshBots(ctx)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = buttonColors,
                        material = ButtonMaterial.Auto,
                        materialBackdrop = true,
                        pressScaleEnabled = true,
                    ) {
                        Text(Strings.stopAll, style = COUITheme.textStyles.bodyS)
                    }
                }
            }
        }
    }

    Group(Strings.afk) {
        if (accounts.isEmpty()) {
            item { InfoRow("", Strings.noAccountsHint) }
        } else {
            accounts.forEach { a ->
                item { AccountCard(a, onClick = { onOpenAccount(a) }) }
            }
        }
    }
}

@Composable
private fun AccountCard(a: AuthAccount, onClick: () -> Unit) {
    // 读时钟触发每秒刷新在线时长
    @Suppress("UNUSED_EXPRESSION") val tick = AfkRuntime.tick.longValue
    val snap = BotStore.botByGamertag(a.gamertag)
    val status = snap?.status ?: "offline"
    val statusText = Strings.statusText(status)
    val uptime = AfkRuntime.uptimeText(snap?.onlineSinceMs ?: 0L)
    ArrowPreference(
        title = a.gamertag,
        summary = Strings.accountSummary(statusText, uptime),
        onClick = onClick,
    )
}

/* ---------------- 账号挂机设置页（首页内子页，样式同信息页切换） ---------------- */

@Composable
fun AccountSettingsPage(account: AuthAccount, onBack: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler(onBack = onBack)
    val scope = rememberCoroutineScope()

    val saved = remember(account.id) { AfkConfigStore.get(ctx, account.id) }
    var host by remember(account.id) { mutableStateOf(saved.host) }
    var port by remember(account.id) { mutableStateOf(saved.port.toString()) }
    var reconnectMin by remember(account.id) { mutableStateOf(saved.reconnectMin.toString()) }
    var reconnectMax by remember(account.id) { mutableStateOf(saved.reconnectMax.toString()) }
    var joinDelay by remember(account.id) { mutableStateOf(saved.joinDelay.toString()) }
    var protocol by remember(account.id) { mutableStateOf(saved.protocol) }
    var showRemoveConfirm by remember { mutableStateOf(false) }
    var refreshing by remember(account.id) { mutableStateOf(false) }
    val localOutput = remember(account.id) { mutableStateListOf<String>() }
    val stamp = remember { SimpleDateFormat("HH:mm:ss", Locale.ROOT) }

    val snap = BotStore.botByGamertag(account.gamertag)
    val running = snap?.status.equals("online", true) || snap?.status.equals("connecting", true)
    val statusText = Strings.statusText(snap?.status ?: "offline")
    @Suppress("UNUSED_EXPRESSION") val tick = AfkRuntime.tick.longValue

    fun appendOutput(line: String) {
        localOutput.add("[${stamp.format(Date())}] $line")
        while (localOutput.size > 50) localOutput.removeAt(0)
    }

    // 点击账号进入本页时自动静默刷新一次登录凭证（未过期时直接复用缓存，不弹微软页面）
    LaunchedEffect(account.id) {
        refreshing = true
        val result = withContext(Dispatchers.IO) { BotStore.refreshCredentials(ctx, account) }
        refreshing = false
        if (result.creds == null) appendOutput(Strings.refreshLoginFailed)
    }

    // 收集当前输入为配置（与旧界面相同的默认值与范围约束）
    fun currentConfig(): AfkConfig {
        val portVal = port.toIntOrNull() ?: 19132
        val minVal = reconnectMin.toIntOrNull() ?: 10
        val maxVal = reconnectMax.toIntOrNull() ?: 30
        val delayVal = joinDelay.toIntOrNull() ?: 5
        return AfkConfig(
            host = host.trim().ifBlank { "127.0.0.1" },
            port = portVal.coerceIn(1, 65535),
            reconnectMin = minVal.coerceIn(0, maxVal),
            reconnectMax = maxVal.coerceIn(minVal, 9999),
            joinDelay = delayVal.coerceIn(0, 3600),
            protocol = protocol,
        )
    }

    val doRemove = {
        if (running) BotStore.stopBot(account)
        AccountStore.remove(ctx, account.id)
        BotStore.refreshAuthAccounts(ctx)
        AfkConfigStore.remove(ctx, account.id)
        LogStore.info(Strings.logRemoveAccount(account.gamertag))
        BotStore.refreshBots(ctx)
        onBack()
    }

    Box(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            // 卡片一：连接设置（无分类小字）
            Group {
                item {
                    InputView(
                        value = host,
                        onValueChange = { host = it },
                        modifier = Modifier.fillMaxWidth(),
                        title = Strings.serverAddress,
                        singleLine = true,
                        maxCount = 30,
                        showClearButton = true,
                        colors = InputViewDefaults.inputViewColors(cardColor = Color.Transparent),
                    )
                }
                item {
                    InputView(
                        value = port,
                        onValueChange = { port = it.filter { c -> c.isDigit() }.take(10) },
                        modifier = Modifier.fillMaxWidth(),
                        title = Strings.port,
                        singleLine = true,
                        maxCount = 10,
                        showClearButton = true,
                        colors = InputViewDefaults.inputViewColors(cardColor = Color.Transparent),
                    )
                }
                item {
                    ListPreference(
                        entries = ProtocolVersions.all.map { ListPreferenceEntry(text = Strings.protocolVersionLabel(it.version, it.protocol)) },
                        selectedIndex = ProtocolVersions.indexOf(protocol),
                        onSelectedIndexChange = { protocol = ProtocolVersions.all[it].protocol },
                        title = Strings.protocolMc,
                        cancelButtonText = Strings.cancel,
                    )
                }
            }

            // 登录凭证：静默刷新（过期才走网络；失败需重新登录该账号）
            Group {
                item {
                    ArrowPreference(
                        title = if (refreshing) Strings.refreshingLogin else Strings.refreshLogin,
                        summary = Strings.refreshLoginHint,
                        onClick = {
                            if (!refreshing) {
                                refreshing = true
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        BotStore.refreshCredentials(ctx, account)
                                    }
                                    refreshing = false
                                    appendOutput(
                                        if (result.creds != null) Strings.refreshLoginDone
                                        else Strings.refreshLoginFailed,
                                    )
                                }
                            }
                        },
                    )
                }
            }

            // 卡片二：掉线重连 / 多号上线间隔
            Group {
                item {
                    InputView(
                        value = reconnectMin,
                        onValueChange = { reconnectMin = it.filter { c -> c.isDigit() }.take(4) },
                        modifier = Modifier.fillMaxWidth(),
                        title = Strings.reconnectMin,
                        singleLine = true,
                        maxCount = 4,
                        showClearButton = true,
                        colors = InputViewDefaults.inputViewColors(cardColor = Color.Transparent),
                    )
                }
                item {
                    InputView(
                        value = reconnectMax,
                        onValueChange = { reconnectMax = it.filter { c -> c.isDigit() }.take(4) },
                        modifier = Modifier.fillMaxWidth(),
                        title = Strings.reconnectMax,
                        singleLine = true,
                        maxCount = 4,
                        showClearButton = true,
                        colors = InputViewDefaults.inputViewColors(cardColor = Color.Transparent),
                    )
                }
                item {
                    InputView(
                        value = joinDelay,
                        onValueChange = { joinDelay = it.filter { c -> c.isDigit() }.take(4) },
                        modifier = Modifier.fillMaxWidth(),
                        title = Strings.joinDelay,
                        singleLine = true,
                        maxCount = 4,
                        showClearButton = true,
                        colors = InputViewDefaults.inputViewColors(cardColor = Color.Transparent),
                    )
                }
            }

            // 卡片三：四个并排按键（COUI Button）
            Group(showDividers = false) {
                item {
                    val buttonBackdrop = rememberFrostButtonBackdrop()
                    CompositionLocalProvider(LocalMaterialBackdrop provides buttonBackdrop) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AccountActionButton(
                            label = Strings.save,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val cfg = currentConfig()
                                AfkConfigStore.save(ctx, account.id, cfg)
                                host = cfg.host
                                port = cfg.port.toString()
                                reconnectMin = cfg.reconnectMin.toString()
                                reconnectMax = cfg.reconnectMax.toString()
                                joinDelay = cfg.joinDelay.toString()
                                LogStore.info(Strings.logSaveConfig(account.gamertag, cfg.host, cfg.port))
                                appendOutput(Strings.savedConfig(cfg.host, cfg.port, cfg.protocol))
                            },
                        )
                        AccountActionButton(
                            label = if (running) Strings.stopAfk else Strings.startAfk,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (running) {
                                    BotStore.stopBot(account)
                                    LogStore.info(Strings.logStopAfk(account.gamertag))
                                    appendOutput(Strings.stoppedAfk)
                                } else {
                                    val cfg = currentConfig()
                                    AfkConfigStore.save(ctx, account.id, cfg)
                                    // 凭证提取与 Rust 启动都放到 IO 线程，避免阻塞主线程造成 ANR。
                                    scope.launch(Dispatchers.IO) {
                                        BotStore.pushBot(ctx, account, cfg)
                                        BotStore.startBot(account)
                                    }
                                    LogStore.info(
                                        Strings.logStartAfk(account.gamertag, cfg.host, cfg.port, cfg.protocol),
                                    )
                                    appendOutput(Strings.startedAfk(cfg.host, cfg.port, cfg.protocol))
                                }
                                BotStore.refreshBots(ctx)
                            },
                        )
                        AccountActionButton(
                            label = Strings.forceStop,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                // 无条件停掉该账号的挂机进程（含被拒/掉线后的自动重连等待）
                                BotStore.stopBot(account)
                                LogStore.info(Strings.logForceStopAfk(account.gamertag))
                                appendOutput(Strings.forceStoppedAfk)
                                BotStore.refreshBots(ctx)
                            },
                        )
                        AccountActionButton(
                            label = Strings.removeAccount,
                            modifier = Modifier.weight(1f),
                            onClick = { showRemoveConfirm = true },
                        )
                    }
                    }
                }
            }

            // 卡片四：挂机状态 + 最近 10 行输出（仅显示，不落盘）
            val output = (snap?.log.orEmpty() + localOutput)
                .takeLast(10)
                .joinToString("\n") { LogLocalizer.localize(it) }
                .ifEmpty { Strings.noOutput }
            Group {
                item {
                    InfoRow(
                        title = Strings.afkStatus,
                        value = statusText,
                        valueColor = when {
                            snap?.status.equals("online", true) -> Accent
                            snap?.status.equals("connecting", true) -> TextMain
                            else -> Bad
                        },
                    )
                }
                item {
                    Text(
                        output,
                        color = Sub,
                        style = COUITheme.textStyles.bodyS.copy(
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 16.sp,
                        ),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
        }

        OverlayDialog(
            show = showRemoveConfirm,
            title = Strings.removeAccount,
            summary = Strings.removeConfirm(account.gamertag),
            onDismissRequest = { showRemoveConfirm = false },
        ) {
            DialogButtonBar(
                negative = DialogButtonBarAction(text = Strings.cancel, onClick = { showRemoveConfirm = false }),
                positive = DialogButtonBarAction(text = Strings.ok, onClick = {
                    showRemoveConfirm = false
                    doRemove()
                }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 账号设置页的 COUI 按键（四键并排时自动缩放文字以适配宽度）。 */
@Composable
private fun AccountActionButton(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        minWidth = 0.dp,
        minHeight = 44.dp,
        insideMargin = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
    ) {
        Text(
            label,
            style = COUITheme.textStyles.bodyS,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(
                minFontSize = 8.sp,
                maxFontSize = 13.sp,
                stepSize = 1.sp,
            ),
        )
    }
}

/* ---------------- 微软登录全屏页 ---------------- */

@Composable
fun LoginScreen(login: LoginState, onBack: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler(onBack = onBack)
    val openInBrowser: () -> Unit = {
        val uri = (login as? LoginState.Authorizing)?.uri
        if (uri != null) runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri))) }
    }

    Box(Modifier.fillMaxSize().background(Bg).statusBarsPadding()) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = Strings.back)
                }
                Text(Strings.microsoftLogin)
            }

            when (login) {
                is LoginState.Requesting -> Text(Strings.loginOpening)
                is LoginState.Authorizing -> {
                    LoginWebView(login.uri, Modifier.weight(1f).fillMaxWidth())
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onBack) { Text(Strings.back) }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = openInBrowser) { Text(Strings.openInBrowser) }
                    }
                }
                is LoginState.Finishing -> Text(Strings.loginFinishing)
                is LoginState.Error -> Text(Strings.loginFailed(login.message))
                else -> {}
            }
        }
    }
}

@Composable
private fun LoginWebView(uri: String, modifier: Modifier = Modifier.fillMaxWidth().height(420.dp)) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val redirect = Uri.parse(AuthManager.redirectUri())
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.databaseEnabled = true
                settings.setSupportZoom(true)
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView, request: WebResourceRequest
                    ): Boolean {
                        val url = request.url ?: return false
                        if (isAuthRedirect(url, redirect)) {
                            AuthManager.submitCode(
                                ctx,
                                url.getQueryParameter("code") ?: "",
                                url.getQueryParameter("state"),
                                url.getQueryParameter("error"),
                                url.getQueryParameter("error_description"),
                            )
                            return true
                        }
                        return false
                    }

                    override fun onReceivedError(
                        view: WebView, errorCode: Int, description: String, failingUrl: String
                    ) {
                        Log.e("be_afk_auth", "WebView error $errorCode: $description url=$failingUrl")
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        Log.i("be_afk_auth", "WebView page finished: $url")
                    }
                }
                loadUrl(uri)
            }
        },
    )
}

private fun isAuthRedirect(url: Uri, redirect: Uri): Boolean =
    url.scheme == redirect.scheme && url.host == redirect.host && url.path == redirect.path
