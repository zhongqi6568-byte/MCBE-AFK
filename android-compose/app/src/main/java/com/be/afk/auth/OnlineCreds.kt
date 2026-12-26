package com.be.afk.auth

import android.util.Base64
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
    val xuid: String,
    val name: String,
)

/** Extraction outcome: [creds] null when the bot must fall back to offline. */
data class ExtractionResult(
    val creds: OnlineCreds?,
    /** Human-readable note, written into the core log for the detail page. */
    val diag: String,
)

object OnlineCredsExtractor {
    private const val GAME_VERSION = "1.21.110"

    /**
     * Recover cached online identity from the serialized [BedrockAuthManager].
     * [ExtractionResult.diag] carries the success/failure reason so it can be
     * shown on the detail page; [creds] is null when falling back to offline.
     */
    fun fromSerialized(serialized: String, fallbackName: String): ExtractionResult {
        if (serialized.isBlank()) {
            val m = "Online: 会话凭证为空（serialized 空白），回退离线"
            LogStore.error(m)
            return ExtractionResult(null, m)
        }
        try {
            val http: HttpClient = MinecraftAuth.createHttpClient("be-afk/0.2 Android")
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

            val token = auth.minecraftMultiplayerToken.cached?.token
            if (token.isNullOrBlank()) {
                val m = "Online: 缓存 multiplayer token 为空（旧账号未加载或已过期），回退离线"
                LogStore.error(m); return ExtractionResult(null, m)
            }

            val chain = auth.minecraftCertificateChain.cached
            val xuid = chain?.identityXuid.orEmpty()
            val name = chain?.identityDisplayName ?: fallbackName

            val m = "Online: 凭证提取成功（xuid=$xuid, name=$name）"
            LogStore.info(m)
            return ExtractionResult(OnlineCreds(privB64, token, xuid, name), m)
        } catch (t: Throwable) {
            val m = "Online: 提取凭证异常：${t.javaClass.simpleName}: ${t.message}"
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
