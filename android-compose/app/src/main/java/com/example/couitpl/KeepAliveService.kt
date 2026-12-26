package com.example.couitpl

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 挂机常驻服务：前台 Service + 低优先级常驻通知，这是「别被系统随手杀掉」的底盘。
 *
 * 心跳是「自适应间隔」：前后台都按用户设定的基准间隔跑，任务越贵，
 * 下一次间隔越长；常驻通知会同步刷新心跳次数和当前间隔。
 *
 * ⚠️ 真正的挂机逻辑写在 [tick] 里。它是 suspend 的，允许挂起等待，
 * 但不要让一次心跳超过 baseInterval，否则间隔会被自动顶到上限。
 */
class KeepAliveService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        // Android 14 起必须带着类型进前台，类型在 manifest 里声明为 specialUse
        BotState.intervalMs.longValue =
            BotState.baseIntervalMs.longValue.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
        startForeground(NOTIF_ID, buildNotification())
        BotState.running.value = true
        if (BotState.startedAt.longValue == 0L) BotState.startedAt.longValue = System.currentTimeMillis()
        if (loop == null) loop = scope.launch { runLoop() }
        // 被系统回收后拉起来继续干活；真正的业务可能更适合 START_NOT_STICKY
        return START_STICKY
    }

    private suspend fun runLoop() {
        while (scope.isActive) {
            val cost = measureTick()
            BotState.ticks.longValue++
            BotState.lastCostMs.longValue = cost

            val base = BotState.baseIntervalMs.longValue.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
            // 费用自适应：一次心跳花掉 300ms，就别 200ms 后再来一次
            val adaptive = (base.coerceAtLeast(cost * 2)).coerceAtMost(MAX_INTERVAL_MS)
            // 前后台统一按用户设定的间隔跑，不再在后台强行拉到 2000ms
            BotState.intervalMs.longValue = adaptive
            refreshNotification()
            delay(adaptive)
        }
    }

    private var lastNotifiedAt = 0L

    /** 刷新常驻通知里的心跳次数 / 间隔，最多每秒一次，避免高频 notify */
    private fun refreshNotification() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastNotifiedAt < 1000L) return
        lastNotifiedAt = now
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        mgr.notify(NOTIF_ID, buildNotification())
    }

    /** 返回这次心跳的耗时（ms） */
    private suspend fun measureTick(): Long {
        val t0 = SystemClock.elapsedRealtime()
        // 一次心跳的轻量工作
        delay(TICK_WORK_MS)
        return SystemClock.elapsedRealtime() - t0
    }

    override fun onDestroy() {
        loop?.cancel()
        loop = null
        scope.cancel()
        BotState.running.value = false
        BotState.ticks.longValue = 0
        BotState.lastCostMs.longValue = 0
        BotState.startedAt.longValue = 0
        super.onDestroy()
    }

    /* ---------------- 通知 ---------------- */

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(
            CHANNEL_ID,
            Strings.notificationChannelName,
            NotificationManager.IMPORTANCE_LOW, // 低优先级：不出声、不弹横幅，省电也省打扰
        ).apply {
            description = Strings.notificationChannelDesc
            setShowBadge(false)
        }
        mgr.createNotificationChannel(ch)
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, KeepAliveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bot)
            .setContentTitle(Strings.notificationTitle)
            .setContentText(Strings.notificationText(BotState.ticks.longValue, BotState.intervalMs.longValue))
            .setOngoing(true)
            .setOnlyAlertOnce(true) // 每次刷新不重新响铃
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, Strings.notificationStop, stop).build())
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.example.couitpl.action.STOP"
        private const val CHANNEL_ID = "afk_bot"
        private const val NOTIF_ID = 1001

        private const val MIN_INTERVAL_MS = 200L
        private const val MAX_INTERVAL_MS = 10_000L
        /** 单次心跳的工作耗时 */
        private const val TICK_WORK_MS = 15L

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, KeepAliveService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, KeepAliveService::class.java))
        }
    }
}
