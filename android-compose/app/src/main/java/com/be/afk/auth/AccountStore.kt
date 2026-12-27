package com.be.afk.auth

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.util.UUID

/**
 * One signed-in Microsoft/Bedrock account. [serialized] is the
 * `BedrockAuthManager` JSON produced by MinecraftAuth; it carries every token
 * needed to refresh the session later.
 */
data class AuthAccount(
    val id: String,
    val msUserId: String,
    val gamertag: String,
    val username: String,
    val xuid: String,
    val serialized: String,
    val active: Boolean,
)

/**
 * Persisted multi-account store.
 * Lives entirely in the Kotlin shell; the Rust core no longer owns sign-in.
 * Storage layout referenced from LeviLauncher's MsftAccountStore (Apache-2.0).
 */
object AccountStore {
    private val gson = Gson()
    private val listType = object : TypeToken<List<AuthAccount>>() {}.type

    private fun file(ctx: Context): File {
        val dir = File(ctx.filesDir, "xal")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "Accounts.json")
    }

    @Synchronized
    fun list(ctx: Context): List<AuthAccount> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return try {
            val arr = gson.fromJson<List<AuthAccount>>(f.readText(), listType)
            arr ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    @Synchronized
    fun find(ctx: Context, id: String): AuthAccount? = list(ctx).firstOrNull { it.id == id }

    @Synchronized
    fun active(ctx: Context): AuthAccount? = list(ctx).firstOrNull { it.active }

    @Synchronized
    fun addOrUpdate(
        ctx: Context,
        msUserId: String,
        gamertag: String,
        username: String,
        xuid: String,
        serialized: String,
    ): AuthAccount {
        val current = list(ctx).toMutableList()
        val existing = current.firstOrNull { it.msUserId == msUserId }
        val saved = if (existing != null) {
            val updated = existing.copy(
                gamertag = gamertag.ifBlank { existing.gamertag },
                username = username.ifBlank { existing.username },
                xuid = xuid.ifBlank { existing.xuid },
                serialized = serialized.ifBlank { existing.serialized },
            )
            current[current.indexOf(existing)] = updated
            updated
        } else {
            val account = AuthAccount(
                id = UUID.randomUUID().toString(),
                msUserId = msUserId,
                gamertag = gamertag,
                username = username,
                xuid = xuid,
                serialized = serialized,
                active = current.isEmpty(),
            )
            current.add(account)
            account
        }
        save(ctx, current)
        return saved
    }

    /** 静默刷新后用新的序列化会话覆盖保存，账号身份字段保持不变。 */
    @Synchronized
    fun updateSerialized(ctx: Context, id: String, serialized: String) {
        val current = list(ctx).toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0 || current[idx].serialized == serialized) return
        current[idx] = current[idx].copy(serialized = serialized)
        save(ctx, current)
    }

    @Synchronized
    fun remove(ctx: Context, id: String) {
        val current = list(ctx).toMutableList()
        current.removeAll { it.id == id }
        if (current.isNotEmpty() && current.none { it.active }) current.first().copy(active = true).let {
            current[current.indexOfFirst { a -> a.id == it.id }] = it
        }
        save(ctx, current)
    }

    @Synchronized
    fun setActive(ctx: Context, id: String) {
        val current = list(ctx).toMutableList()
        current.forEachIndexed { i, a ->
            current[i] = a.copy(active = a.id == id)
        }
        save(ctx, current)
    }

    private fun save(ctx: Context, accounts: List<AuthAccount>) {
        file(ctx).writeText(gson.toJson(accounts))
    }
}
