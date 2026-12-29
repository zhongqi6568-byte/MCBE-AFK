package com.example.couitpl

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Build
import android.util.Log
import com.be.afk.FileLog
import com.be.afk.LogPaths
import com.be.afk.LogStore
import com.be.afk.NativeBridge

private const val TAG = "be_afk"

/**
 * Application 兼任两块全局信号：
 * 1. Activity 生命周期 → AppVisibility（挂机时「界面不在前台」必须能被服务知道）
 * 2. onTrimMemory → MemoryState（分级内存压力的唯一入口，
 *    别在 Activity 里各写一份，容易漏）
 */
class BotApp : Application() {

    override fun onCreate() {
        super.onCreate()
        FileLog.init(this)
        // Catch any Kotlin/Java throw that escapes the shell before the system kills us.
        // 尽早安装，保证语言加载/初始化阶段崩溃也能留下堆栈。
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, err ->
            FileLog.error("Uncaught ${err.javaClass.name}: ${err.message}")
            err.stackTrace.take(30).forEach { FileLog.error("  $it") }
            prevHandler?.uncaughtException(thread, err)
        }
        runCatching { LangPrefs.load(this) }.onFailure {
            FileLog.error("LangPrefs.load failed: ${it.javaClass.name}: ${it.message}")
            it.stackTrace.take(20).forEach { f -> FileLog.error("  $f") }
        }
        runCatching { MessageTranslator.init(this) }.onFailure {
            FileLog.error("MessageTranslator.init failed: ${it.javaClass.name}: ${it.message}")
            it.stackTrace.take(20).forEach { f -> FileLog.error("  $f") }
        }
        FileLog.info("App onCreate start")
        // Bring up the Rust core: point it at the app dir, build the tokio runtime.
        // Account persistence / re-login live in the Kotlin MinecraftAuth store; the
        // old Rust reqwest login/restore chain is dead code and must not run here
        // (it blocks and hangs on device).
        try {
            NativeBridge.setAccountsDir(filesDir.absolutePath)
            FileLog.info("setAccountsDir=${filesDir.absolutePath}")
            syncLogDir(this)
            // 详细日志默认关闭：开启后才记录收发数据包并写 be_afk.log
            NativeBridge.setDetailLog(false)
            NativeBridge.init()
            FileLog.info("Rust core initialized")
            Log.i(TAG, "Rust core initialized")
            LogStore.info(Strings.kernelInitialized)
        } catch (t: Throwable) {
            FileLog.error("core init failed: ${t.javaClass.simpleName}: ${t.message}")
            t.stackTrace.take(20).forEach { FileLog.error("  $it") }
            Log.e(TAG, "core init failed: ${t.javaClass.simpleName}: ${t.message}", t)
            LogStore.error(Strings.kernelInitFailed("${t.javaClass.simpleName}: ${t.message ?: ""}"))
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0

            override fun onActivityStarted(activity: android.app.Activity) {
                started++
                AppVisibility.visible.value = true
                // 回到前台：压力信号清零，纯 UI 资源可以重新拿回来
                if (MemoryState.level.intValue >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
                    MemoryState.level.intValue = 0
                }
            }

            override fun onActivityStopped(activity: android.app.Activity) {
                started = (started - 1).coerceAtLeast(0)
                if (started == 0) {
                    AppVisibility.visible.value = false
                    // 窗口不可见 = 纯 UI 资源可以放掉（任务资源不动）
                    if (MemoryState.level.intValue < ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
                        MemoryState.level.intValue =
                            ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
                    }
                }
            }

            override fun onActivityCreated(activity: android.app.Activity, state: android.os.Bundle?) = Unit
            override fun onActivityResumed(activity: android.app.Activity) {
                // 从「所有文件访问」授权页回来后目录会从私有目录切到 /sdcard/BotsFile/BotsLog，
                // 这里重新同步给内核。
                syncLogDir(activity)
            }
            override fun onActivityPaused(activity: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(activity: android.app.Activity, state: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) = Unit
        })
    }

    @Volatile
    private var lastLogDir: String? = null

    private fun syncLogDir(ctx: android.content.Context) {
        val path = LogPaths.dir(ctx).absolutePath
        if (path == lastLogDir) return
        lastLogDir = path
        NativeBridge.setLogDir(path)
        FileLog.info("setLogDir=$path")
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // 只升不降：压力信号是一次的，恢复要等界面重新可见
        if (level > MemoryState.level.intValue) MemoryState.level.intValue = level
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            AppVisibility.visible.value = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        ) {
            // 走到这里说明已经在被杀名单头部：让服务自己放慢心跳，减少唤醒
            BotState.intervalMs.longValue = BACKGROUND_MAX_INTERVAL_MS
        }
    }
}

/** 后台心跳上限：任务再慢也别超过这个（省电优先，任务本身应该可中断） */
const val BACKGROUND_MAX_INTERVAL_MS = 5000L
