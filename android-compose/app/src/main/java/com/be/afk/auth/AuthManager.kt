package com.be.afk.auth

import com.example.couitpl.Strings

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import com.be.afk.BotStore
import com.be.afk.LogStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.lenni0451.commons.httpclient.HttpClient
import net.raphimc.minecraftauth.MinecraftAuth
import net.raphimc.minecraftauth.bedrock.BedrockAuthManager
import net.raphimc.minecraftauth.msa.data.MsaConstants
import net.raphimc.minecraftauth.msa.data.MsaEnvironment
import net.raphimc.minecraftauth.msa.exception.MsaRequestException
import net.raphimc.minecraftauth.msa.model.MsaApplicationConfig
import net.raphimc.minecraftauth.msa.model.MsaToken
import net.raphimc.minecraftauth.msa.request.MsaAuthCodeTokenRequest
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import javax.net.ssl.SSLException

/** Sign-in progress the Compose shell observes. Mirrors the old Rust login states. */
sealed class LoginState {
    object Idle : LoginState()
    object Requesting : LoginState()
    /** WebView 正在打开微软授权页；[state] 随机串用于回调 CSRF 校验。 */
    data class Authorizing(val uri: String, val state: String) : LoginState()
    object Finishing : LoginState()
    data class Done(val gamertag: String) : LoginState()
    data class Error(val message: String) : LoginState()
}

/**
 * Microsoft / Xbox / Bedrock sign-in via the OAuth **authorization code** flow:
 * open the authorize page in a WebView, the redirect back to the desktop client
 * URL carries a `code`, we exchange that code for an MSA token and finish the
 * Bedrock login, then persist the serialized manager to [AccountStore].
 * The Rust core no longer owns sign-in.
 *
 * Flow design referenced from LeviLauncher (Apache-2.0); the Kotlin code here
 * is an independent implementation, and the sign-in chain itself comes from
 * MinecraftAuth (LGPL-3.0).
 */
object AuthManager {
    private const val TAG = "be_afk_auth"
    // 客户端版本标识；登录链阶段主要用于标题/PlayFab 协商。
    private const val GAME_VERSION = "1.21.110"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    val state = mutableStateOf<LoginState>(LoginState.Idle)

    /** 登录页是否被用户收起；收起后后台换链继续，成功后自动落盘。 */
    @Volatile
    var uiHidden: Boolean = false
        private set

    /** 本次授权待校验的 state；授权回调必须与它一致。 */
    @Volatile
    private var pendingState: String = ""

    private fun appConfig() = MsaApplicationConfig(
        MsaConstants.BEDROCK_ANDROID_TITLE_ID,
        MsaConstants.SCOPE_TITLE_AUTH,
        null,
        MsaEnvironment.LIVE.nativeClientUrl,
        MsaEnvironment.LIVE,
    )

    /** 授权回调（redirect）地址，WebView 用它判断是否命中回跳。 */
    fun redirectUri(): String = appConfig().redirectUri

    private fun buildAuthorizeUrl(state: String): String {
        val cfg = appConfig()
        return Uri.parse(cfg.environment.authorizeUrl).buildUpon()
            .appendQueryParameter("client_id", cfg.clientId)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("response_mode", "query")
            .appendQueryParameter("scope", cfg.scope)
            .appendQueryParameter("redirect_uri", cfg.redirectUri)
            .appendQueryParameter("state", state)
            .appendQueryParameter("display", "touch")
            .appendQueryParameter("prompt", "select_account")
            .build()
            .toString()
    }

    /** 打开授权页：生成随机 state 并把 WebView 指向 authorize URL。 */
    fun startLogin(ctx: Context) {
        cancel()
        val appCtx = ctx.applicationContext
        uiHidden = false
        pendingState = UUID.randomUUID().toString().replace("-", "")
        val uri = buildAuthorizeUrl(pendingState)
        Log.i(TAG, "opening Microsoft authorize page, state=${pendingState.take(8)}")
        LogStore.info(Strings.logLoginOpening)
        state.value = LoginState.Authorizing(uri, pendingState)
    }

    /**
     * WebView 命中 redirect 后回调：校验 state/error/state，再用 code 换 token。
     * 由 WebViewClient 在主线程调用。
     */
    fun submitCode(ctx: Context, code: String, returnedState: String?, error: String?, errorDescription: String?) {
        if (state.value !is LoginState.Authorizing) return
        if (pendingState != returnedState) {
            fail(Strings.loginAuthStateFailed)
            return
        }
        if (!error.isNullOrBlank()) {
            fail(if (!errorDescription.isNullOrBlank()) errorDescription else error)
            return
        }
        if (code.isBlank()) {
            fail(Strings.loginNoCode)
            return
        }

        val appCtx = ctx.applicationContext
        job = scope.launch {
            try {
                withContext(Dispatchers.Main) { state.value = LoginState.Finishing }
                val http: HttpClient = MinecraftAuth.createHttpClient("be-afk/0.2 Android").setReadTimeout(15000)
                val cfg = appConfig()

                Log.i(TAG, "exchanging authorization code for MSA token")
                LogStore.info(Strings.logLoginExchangingMsa)
                val token: MsaToken = http.executeAndHandle(MsaAuthCodeTokenRequest(cfg, code))

                Log.i(TAG, "MSA token authorized, building Bedrock auth")
                LogStore.info(Strings.logLoginExchangingGame)
                val auth = BedrockAuthManager.create(http, GAME_VERSION).msaApplicationConfig(cfg).login(token)

                val profile = auth.xboxUserProfile.upToDate
                Log.i(TAG, "xbox profile: ${profile?.id}")
                // 主动刷新 multiplayer token：该 holder 是懒加载，不访问它就不会被
                // 换取，落盘 JSON 里会是空的，内核随后只能回退离线身份。
                val mp = auth.minecraftMultiplayerToken.upToDate
                Log.i(TAG, "multiplayer token loaded: ${mp != null}")
                val cert = auth.minecraftCertificateChain.upToDate
                val settings = profile?.settings.orEmpty()
                val gamertag = settings["Gamertag"]?.takeIf { it.isNotBlank() }
                    ?: cert?.identityDisplayName
                    ?: Strings.loginDefaultName
                val msaUserId = profile?.id?.takeIf { it.isNotBlank() }
                    ?: cert?.identityXuid
                    ?: cert?.identityUuid?.toString()
                    ?: throw IllegalStateException(Strings.loginNoAccountId)
                val xuid = cert?.identityXuid.orEmpty()

                val serialized = BedrockAuthManager.toJson(auth).toString()
                val account = AccountStore.addOrUpdate(
                    appCtx, msaUserId, gamertag, cert?.identityDisplayName.orEmpty(),
                    xuid, serialized,
                )
                Log.i(TAG, "account saved: ${account.gamertag} (${account.id})")
                LogStore.info(Strings.loginAccountSaved(account.gamertag))
                BotStore.refreshAuthAccounts(appCtx)
                uiHidden = false
                withContext(Dispatchers.Main) { state.value = LoginState.Done(account.gamertag) }
            } catch (c: CancellationException) {
                LogStore.info(Strings.loginCancelled)
                uiHidden = false
                withContext(Dispatchers.Main) { state.value = LoginState.Idle }
            } catch (t: Throwable) {
                Log.e(TAG, "login failed", t)
                fail(describe(t))
            }
        }
    }

    private fun fail(message: String) {
        LogStore.error(Strings.loginFailed(message))
        uiHidden = false
        state.value = LoginState.Error(message)
    }

    fun cancel() {
        job?.cancel()
        job = null
    }

    /** 返回登录页：只收起全屏 UI，后台换链继续，成功后自动落盘。 */
    fun dismissUi() {
        uiHidden = true
        state.value = LoginState.Idle
    }

    /** 真正中止登录流程并回到空闲状态。 */
    fun backToIdle() {
        cancel()
        uiHidden = false
        pendingState = ""
        state.value = LoginState.Idle
    }

    private fun describe(t: Throwable): String = when (t) {
        is UnknownHostException -> Strings.loginErrNetwork
        is SocketTimeoutException -> Strings.loginErrTimeout
        is SSLException -> Strings.loginErrSsl
        is MsaRequestException -> when (t.error?.lowercase()) {
            "invalid_grant", "expired_token", "bad_verification_code" -> Strings.loginErrSessionExpired
            "access_denied", "authorization_declined" -> Strings.loginErrDenied
            else -> t.errorMessage ?: Strings.loginErrMicrosoft
        }
        else -> "${t.javaClass.simpleName}: ${t.message ?: Strings.loginErrRetry}"
    }
}
