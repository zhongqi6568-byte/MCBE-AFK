package com.be.afk

import android.content.Context
import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 日志与聊天文件统一放在 /sdcard/BotsFile/ 下：
 * - 日志：/sdcard/BotsFile/BotsLog/
 * - 聊天：/sdcard/BotsFile/ChatMessages/<账号名>/
 *
 * Android 11+ 写公共目录需要「所有文件访问」权限（MANAGE_EXTERNAL_STORAGE）；
 * Android 10 用旧版 READ/WRITE_EXTERNAL_STORAGE + requestLegacyExternalStorage；
 * 没拿到时退回应用私有目录 filesDir/BotsFile，文件不会丢。
 */
object LogPaths {
    const val DIR_NAME = "BotsLog"
    const val ROOT_NAME = "BotsFile"
    const val CHAT_DIR_NAME = "ChatMessages"

    /** 当前系统版本下是否已拿到写公共目录所需权限 */
    fun hasPublicAccess(ctx: Context): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ctx.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }

    private fun root(ctx: Context): File {
        if (hasPublicAccess(ctx)) {
            val primary = File(Environment.getExternalStorageDirectory(), ROOT_NAME)
            if ((primary.exists() || primary.mkdirs()) && primary.canWrite()) return primary
        }
        return File(ctx.filesDir, ROOT_NAME).also { it.mkdirs() }
    }

    fun dir(ctx: Context): File = File(root(ctx), DIR_NAME).also { it.mkdirs() }

    fun chatDir(ctx: Context, account: String): File {
        val safe = account.replace('/', '_').replace('\\', '_').ifBlank { "unknown" }
        return File(File(root(ctx), CHAT_DIR_NAME), safe).also { it.mkdirs() }
    }
}

/**
 * Shell-side on-disk diagnostic log.
 *
 * The in-memory [LogStore] is gone once the process is killed by a native crash,
 * and logcat can miss the app's own early lines. This mirrors shell lifecycle
 * and JNI boundary events to `app_debug.log` under [LogPaths.dir], so after a
 * crash the last Kotlin-side steps before the abort survive.
 */
object FileLog {
    private const val NAME = "app_debug.log"
    private const val MAX_BYTES = 200_000L
    private val stamp = SimpleDateFormat("HH:mm:ss", Locale.ROOT)

    @Volatile
    private var ctx: Context? = null

    /** Store the application context once at startup. */
    fun init(context: Context) {
        ctx = context.applicationContext
    }

    // 每次写都现算目录：授权前后 LogPaths.dir 会变，不能缓存死。
    private fun file(): File? {
        val dir = ctx?.let { LogPaths.dir(it) } ?: return null
        return File(dir, NAME)
    }

    @Synchronized
    fun write(level: String, msg: String) {
        val f = file() ?: return
        try {
            f.appendText("[${stamp.format(Date())}] [$level] $msg\n")
            if (f.length() > MAX_BYTES) {
                val keep = f.readLines().drop(200).joinToString("\n")
                f.writeText(keep)
            }
        } catch (_: Throwable) {
            // Diagnostic only: must never throw on top of the real flow.
        }
    }

    fun info(msg: String) = write("I", msg)
    fun error(msg: String) = write("E", msg)

    /** Return this log's text for a snapshot, best-effort. */
    fun dump(): String = try {
        file()?.readText() ?: ""
    } catch (_: Throwable) {
        ""
    }
}
