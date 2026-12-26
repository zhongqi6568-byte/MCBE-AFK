package com.example.couitpl

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.be.afk.FileLog
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** GitHub 最新 release 的更新信息。 */
data class UpdateInfo(
    val version: String,
    val tag: String,
    val name: String,
    val notes: String,
    val apkName: String,
    val apkUrl: String,
    val pageUrl: String,
)

/**
 * 在线检查更新 / 应用内下载 APK / 调起系统安装。
 * 接口：https://api.github.com/repos/zhongqi6568-byte/MCBE-AFK/releases/latest
 */
object UpdateManager {
    private const val REPO_API =
        "https://api.github.com/repos/zhongqi6568-byte/MCBE-AFK/releases/latest"
    private const val REPO_PAGE = "https://github.com/zhongqi6568-byte/MCBE-AFK"
    private const val UA = "MCBE-AFK-Android"

    fun normalizeVersion(v: String): String =
        v.trim().removePrefix("v").removePrefix("V")

    fun apkFileName(version: String): String = "MCBE-AFK-$version.apk"

    /** 语义化版本比较：返回 >0 表示 a 比 b 新。 */
    fun compareVersions(a: String, b: String): Int {
        fun parts(v: String): List<Int> =
            v.trim().removePrefix("v").removePrefix("V")
                .split('.', '-', '_', '+')
                .map { s -> Regex("\\d+").find(s)?.value?.toIntOrNull() ?: 0 }
        val pa = parts(a)
        val pb = parts(b)
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    private fun openUrl(rawUrl: String, accept: String? = null): HttpURLConnection {
        var current = URL(rawUrl)
        for (i in 0 until 6) {
            val conn = current.openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", UA)
            if (!accept.isNullOrEmpty()) conn.setRequestProperty("Accept", accept)
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (!loc.isNullOrBlank()) {
                    current = URL(current, loc)
                    continue
                }
            }
            return conn
        }
        throw IOException("Too many redirects")
    }

    /** 拉取最新 release；不判断版本高低。 */
    fun fetchLatest(): UpdateInfo? = runCatching<UpdateInfo?> {
        val conn = openUrl(REPO_API, "application/vnd.github+json")
        try {
            if (conn.responseCode !in 200..299) {
                FileLog.error("update api http ${conn.responseCode}")
                return@runCatching null
            }
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val o = JSONObject(text)
            val tag = o.optString("tag_name").ifBlank { o.optString("name") }
            val version = normalizeVersion(tag)
            if (version.isBlank()) return@runCatching null
            val pageUrl = o.optString("html_url").ifBlank { REPO_PAGE }
            val notes = o.optString("body").trim()
            val expected = apkFileName(version)
            var apkUrl = ""
            var apkName = expected
            val assets = o.optJSONArray("assets")
            if (assets != null) {
                var fallbackUrl = ""
                var fallbackName = ""
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val n = a.optString("name")
                    val u = a.optString("browser_download_url")
                    if (u.isBlank()) continue
                    if (n.equals(expected, ignoreCase = true)) {
                        apkName = n
                        apkUrl = u
                        break
                    }
                    if (fallbackUrl.isBlank() &&
                        n.startsWith("MCBE-AFK-", ignoreCase = true) &&
                        n.endsWith(".apk", ignoreCase = true)
                    ) {
                        fallbackUrl = u
                        fallbackName = n
                    }
                }
                if (apkUrl.isBlank() && fallbackUrl.isNotBlank()) {
                    apkUrl = fallbackUrl
                    apkName = fallbackName
                }
            }
            if (apkUrl.isBlank()) {
                apkUrl = "$REPO_PAGE/releases/download/$tag/$expected"
            }
            UpdateInfo(
                version = version,
                tag = tag,
                name = o.optString("name"),
                notes = notes,
                apkName = apkName,
                apkUrl = apkUrl,
                pageUrl = pageUrl,
            )
        } finally {
            conn.disconnect()
        }
    }.onFailure {
        FileLog.error("fetchLatest failed: ${it.javaClass.simpleName}: ${it.message}")
    }.getOrNull()

    /** 只有远端版本比当前版本高时才返回更新信息。 */
    fun checkUpdate(currentVersion: String): UpdateInfo? {
        val latest = fetchLatest() ?: return null
        return if (compareVersions(latest.version, normalizeVersion(currentVersion)) > 0) latest else null
    }

    /** 下载更新 APK 到 filesDir/updates；已下载完成则直接复用。 */
    fun downloadApk(
        ctx: Context,
        info: UpdateInfo,
        onProgress: (Int) -> Unit,
    ): File? = runCatching {
        val dir = File(ctx.filesDir, "updates").also { it.mkdirs() }
        val safeName = info.apkName.ifBlank { apkFileName(info.version) }
            .replace('/', '_').replace('\\', '_')
        val target = File(dir, safeName)
        if (target.exists() && target.length() > 0) {
            onProgress(100)
            return@runCatching target
        }
        val temp = File(dir, "$safeName.part")
        val conn = openUrl(info.apkUrl, "application/octet-stream")
        try {
            if (conn.responseCode !in 200..299) {
                FileLog.error("update download http ${conn.responseCode} ${info.apkUrl}")
                return@runCatching null
            }
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                temp.outputStream().use { out ->
                    val buf = ByteArray(16 * 1024)
                    var sum = 0L
                    var last = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        sum += n
                        if (total > 0) {
                            val p = ((sum * 100) / total).toInt().coerceIn(0, 100)
                            if (p != last) {
                                last = p
                                onProgress(p)
                            }
                        }
                    }
                }
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            onProgress(100)
            target
        } finally {
            conn.disconnect()
        }
    }.onFailure {
        FileLog.error("downloadApk failed: ${it.javaClass.simpleName}: ${it.message}")
    }.getOrNull()

    /** 调起系统安装器；未授予「安装未知应用」权限时跳转设置页并返回 false。 */
    fun installApk(ctx: Context, apk: File): Boolean {
        if (!apk.exists() || apk.length() <= 0) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !ctx.packageManager.canRequestPackageInstalls()
        ) {
            runCatching {
                ctx.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${ctx.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            return false
        }
        return runCatching {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            true
        }.onFailure {
            FileLog.error("installApk failed: ${it.javaClass.simpleName}: ${it.message}")
        }.getOrDefault(false)
    }

    /** 默认浏览器打开链接。 */
    fun openBrowser(ctx: Context, url: String): Boolean = runCatching {
        val u = url.ifBlank { REPO_PAGE }
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }.onFailure {
        FileLog.error("openBrowser failed: ${it.javaClass.simpleName}: ${it.message}")
    }.getOrDefault(false)
}
