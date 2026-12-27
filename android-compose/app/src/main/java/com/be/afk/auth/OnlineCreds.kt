package com.be.afk.auth

import android.util.Base64
import com.be.afk.FileLog
import com.be.afk.LogStore
import com.google.gson.JsonParser
import net.lenni0451.commons.httpclient.HttpClient
import net.raphimc.minecraftauth.MinecraftAuth
import net.raphimc.minecraftauth.bedrock.BedrockAuthManager
import java.security.interfaces.ECPrivateKey

/**
 * Online identity material extracted from the persisted MinecraftAuth session,
 * handed to the Rust core for an authenticated Bedrock connection.
 *
 * The session key pair is ECDSA P-384 (secp384r1), matching the bedrock-rs
 * `p384::SecretKey`. The private scalar is base64 of the 48-byte big-endian
 * scalar; [mpToken] is the multiplayer signedToken bound to that session public
 * key.
 */
data class OnlineCreds(
    val privB64: String,
    val mpToken: String,
    val mojangJwt: String,
    val identityJwt: String,
    val xuid: String,
    val name: String,
)

/** Extraction outcome: [creds] null when the bot must fall back to offline. */
data class ExtractionResult(
    val creds: OnlineCreds?,
    /** Human-readable note, written into the core log for the detail page. */
    val diag: String,
    /** 静默刷新后新的序列化会话；未发生刷新时为 null，由调用方回写 AccountStore。 */
    val updatedSerialized: String? = null,
    /** 本次提取是否真的触发了静默刷新。 */
    val refreshed: Boolean = false,
)

object OnlineCredsExtractor {
    private const val GAME_VERSION = "1.21.110"

    /**
     * 恢复并静默刷新在线身份：反序列化 [BedrockAuthManager] 后调用 token holder 的
     * `upToDate`，缓存过期时 MinecraftAuth 会自动用保存的 refreshToken 完成
     * MSA -> Xbox -> Minecraft 换链；未过期时直接复用缓存，不发网络请求。
     * [ExtractionResult.diag] 携带成功/失败原因；[creds] 为空表示无法建立在线身份。
     */
    fun fromSerialized(serialized: String, fallbackName: String): ExtractionResult {
        if (serialized.isBlank()) {
            val m = "Online: 会话凭证为空（serialized 空白），回退离线"
            LogStore.error(m)
            return ExtractionResult(null, m)
        }
        try {
            val http: HttpClient = MinecraftAuth.createHttpClient("be-afk/0.2 Android")
                .setReadTimeout(15000)
            val json = JsonParser.parseString(serialized).asJsonObject
            val auth = BedrockAuthManager.fromJson(http, GAME_VERSION, json)

            val pair = auth.sessionKeyPair
                ?: run {
                    val m = "Online: sessionKeyPair 为空，回退离线"
                    LogStore.error(m); return ExtractionResult(null, m)
                }
            val priv = pair.private
            if (priv !is ECPrivateKey) {
                val m = "Online: 会话私钥类型非 ECPrivateKey（实际 ${priv?.javaClass?.name}），回退离线"
                LogStore.error(m); return ExtractionResult(null, m)
            }
            val scalar = priv.s
                ?: run {
                    val m = "Online: 私钥标量 getS() 为 null，回退离线"
                    LogStore.error(m); return ExtractionResult(null, m)
                }
            val privB64 = Base64.encodeToString(padScalar(scalar.toByteArray()), Base64.NO_WRAP)

            // 静默刷新：过期才走网络，未过期直接用缓存。证书链与 multiplayer token
            // 各自独立过期，两个 holder 都要 ensure 一遍。
            val chain = auth.minecraftCertificateChain.upToDate
            val mp = auth.minecraftMultiplayerToken.upToDate
            val updated = BedrockAuthManager.toJson(auth).toString()
            val refreshed = updated != serialized

            val token = mp?.token
            if (token.isNullOrBlank()) {
                val m = "Online: multiplayer token 为空（刷新未返回有效 token），回退离线"
                LogStore.error(m); return ExtractionResult(null, m)
            }

            // 1.26.50+ 的 BDS 做在线认证时必须带证书链（自签 CA + Mojang 证书 + 身份证书），
            // 仅带 Token 会直接被 Disconnect NotAuthenticated；链由 MinecraftAuth 从
            // https://multiplayer.minecraft.net/authentication 获取并缓存在会话里。
            val mojangJwt = chain?.mojangJwt.orEmpty()
            val identityJwt = chain?.identityJwt.orEmpty()
            if (mojangJwt.isBlank() || identityJwt.isBlank()) {
                val m = "Online: 证书链为空（mojangJwt/identityJwt 缺失），无法完成在线认证，回退离线"
                LogStore.error(m); return ExtractionResult(null, m)
            }

            val xuid = chain?.identityXuid.orEmpty()
            val name = chain?.identityDisplayName ?: fallbackName

            val m = if (refreshed) {
                "Online: 登录凭证已静默刷新（xuid=$xuid, name=$name）"
            } else {
                "Online: 凭证有效，无需刷新（xuid=$xuid, name=$name）"
            }
            if (refreshed) {
                LogStore.info(m)
            } else {
                FileLog.info(m)
            }
            return ExtractionResult(
                OnlineCreds(privB64, token, mojangJwt, identityJwt, xuid, name),
                m,
                updatedSerialized = if (refreshed) updated else null,
                refreshed = refreshed,
            )
        } catch (t: Throwable) {
            val raw = "${t.message.orEmpty()} ${t.cause?.message.orEmpty()}"
            val m = if (raw.contains("refresh token", true) ||
                raw.contains("invalid_grant", true) ||
                raw.contains("expired", true)
            ) {
                "Online: 登录凭证已过期且无法静默刷新，请重新登录该账号（${t.javaClass.simpleName}: ${t.message}）"
            } else {
                "Online: 静默刷新/提取凭证失败：${t.javaClass.simpleName}: ${t.message}"
            }
            LogStore.error(m)
            return ExtractionResult(null, m)
        }
    }

    /** Trim BigInteger sign bytes and left-pad the scalar to 48 bytes (P-384). */
    private fun padScalar(bytes: ByteArray): ByteArray {
        var start = 0
        while (start < bytes.size - 1 && bytes[start] == 0.toByte()) start++
        val trimmed = bytes.copyOfRange(start, bytes.size)
        if (trimmed.size >= 48) return trimmed.copyOfRange(trimmed.size - 48, trimmed.size)
        return ByteArray(48 - trimmed.size) + trimmed
    }
}
