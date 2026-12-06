package dev.screentime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log

/** Foreground service that checks the foreground app once a second and shows [BlockActivity] when a rule matches. */
class MonitorService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var lastQuery = 0L
    private var foreground: String? = null
    private var lastShield = Pair("", 0L)
    private var lastFallbackNotifAt = 0L
    private var lastWidgetRefreshAt = 0L
    private var lastNotifText = ""
    private var apps = Triple(emptySet<String>(), emptySet<String>(), 0L) // launcher, exempt, loadedAt
    private var essentialApps = emptySet<String>()
    private var usageCache = Pair(emptyMap<String, Long>(), 0L)

    private val tick = object : Runnable {
        override fun run() {
            runCatching { check() }.onFailure { Log.w("ScreenTime", "monitor tick failed", it) }
            handler.postDelayed(this, 1_000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }

    private fun check() {
        val now = Store.now()
        var state = Store.load(this)
        val today = Store.today()
        if (state.opensDay != today) state = Store.update(this) { Rules.rollDay(it, today) }

        updateOngoingNotification(state, now)
        if (now.millis - lastWidgetRefreshAt > 60_000L) {
            lastWidgetRefreshAt = now.millis
            FocusWidgetProvider.refreshAll(this)
        }

        foreground = latestForeground(now.millis) ?: foreground
        val pkg = foreground ?: return
        if (pkg == packageName) return

        if (now.millis - apps.third > 60_000L) {
            apps = Triple(Store.launcherApps(this), Store.exemptApps(this), now.millis)
            essentialApps = Store.essentialApps(this)
        }
        val needsUsage = state.intentions.values.any { it.dailyMinutesLimit > 0 }
        if (needsUsage && now.millis - usageCache.second > 15_000L) {
            usageCache = UsageStatsHelper.todayUsageMillis(this) to now.millis
        }
        val usageMap = if (needsUsage) usageCache.first else emptyMap()
        val shield = Rules.shield(pkg, state, now, apps.first, apps.second, usageMap, essentialApps) ?: return

        // Usage events can lag; don't relaunch the shield for the same app every tick.
        if (lastShield.first == pkg && now.millis - lastShield.second < 2_000L) return
        lastShield = pkg to now.millis
        val blockIntent = BlockActivity.intent(this, pkg, shield)
        runCatching { startActivity(blockIntent) }.onFailure { err ->
            Log.w("ScreenTime", "Background shield launch failed; falling back to notification", err)
            postFallbackNotification(pkg, blockIntent, now.millis)
        }
    }

    @Suppress("DEPRECATION") // MOVE_TO_FOREGROUND has the same value as ACTIVITY_RESUMED (API 29+).
    private fun latestForeground(nowMillis: Long): String? {
        val usm = getSystemService(UsageStatsManager::class.java) ?: return null
        val from = if (lastQuery == 0L) nowMillis - 60_000L else lastQuery - 10_000L
        lastQuery = nowMillis
        val events = usm.queryEvents(from, nowMillis)
        val e = UsageEvents.Event()
        var latest: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) latest = e.packageName
        }
        return latest
    }

    private fun statusText(state: State, now: Now): String = when {
        state.sessionEndsAt > now.millis -> {
            val mins = ((state.sessionEndsAt - now.millis) / 60_000L).coerceAtLeast(1)
            val prefix = if (state.sessionStrict) "Strict focus" else "Focus active"
            "$prefix · $mins min left"
        }
        else -> {
            val sched = state.schedules.firstOrNull { Rules.scheduleActive(it, now.dayOfWeek, now.minuteOfDay, now.millis) }
            if (sched != null) {
                val title = sched.name.ifBlank { "Schedule" }
                "$title active until ${hhmm(sched.endMin)}"
            } else {
                "Watching for blocked apps"
            }
        }
    }

    private fun buildOngoingNotification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("Screen Time is on")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun updateOngoingNotification(state: State, now: Now) {
        val text = statusText(state, now)
        if (text == lastNotifText) return
        lastNotifText = text
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(ID, buildOngoingNotification(text))
    }

    private fun postFallbackNotification(pkg: String, blockIntent: Intent, nowMs: Long) {
        if (nowMs - lastFallbackNotifAt < 5_000L) return
        lastFallbackNotifAt = nowMs
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ALERTS, "Block alerts", NotificationManager.IMPORTANCE_HIGH))
        val pi = PendingIntent.getActivity(this, 2, blockIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("${Store.label(this, pkg)} is blocked")
            .setContentText("Tap to open the pause screen")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(ALERT_ID, n)
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Protection", NotificationManager.IMPORTANCE_LOW))
        val text = statusText(Store.load(this), Store.now())
        lastNotifText = text
        val n = buildOngoingNotification(text)
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(ID, n)
    }

    companion object {
        private const val CHANNEL = "protection"
        private const val CHANNEL_ALERTS = "block_alerts"
        private const val ID = 1
        private const val ALERT_ID = 2
        private const val ACTION_STOP = "dev.screentime.STOP"

        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, MonitorService::class.java))
        fun stop(ctx: Context) = ctx.startService(Intent(ctx, MonitorService::class.java).setAction(ACTION_STOP))
    }
}
