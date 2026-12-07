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
import android.os.PowerManager
import android.util.Log

/** Foreground service that checks visible apps once a second and shows [BlockActivity] when a rule matches. */
class MonitorService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var lastQuery = 0L
    /** Tracks currently resumed packages -> timestamp of resume (supports split-screen and long motionless sessions). */
    private val resumedPackages = linkedMapOf<String, Long>()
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
        if (intent?.action == ACTION_CHECK_NOW) {
            // Reset caches so an expiring pass or daily limit is enforced immediately on wake.
            usageCache = Pair(emptyMap(), 0L)
            lastShield = Pair("", 0L)
        }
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

        val pm = getSystemService(PowerManager::class.java)
        if (pm != null && !pm.isInteractive) return

        // Update active foreground packages from UsageEvents AND union with live Accessibility windows.
        updateResumedFromUsageEvents(now.millis)
        val liveA11yPkgs = GuardAccessibilityService.visibleAppPackages()
        val visiblePkgs: Set<String> = if (liveA11yPkgs.isNotEmpty()) {
            // Accessibility windows are ground truth for all visible panes (including split-screen & pop-up view).
            liveA11yPkgs
        } else {
            resumedPackages.keys.toSet()
        }

        // If our own BlockActivity is actively showing and no other blocked pane is visible alongside it, wait.
        val otherVisible = visiblePkgs - packageName
        if (otherVisible.isEmpty()) {
            lastShield = Pair("", 0L)
            return
        }

        if (now.millis - apps.third > 60_000L) {
            apps = Triple(Store.launcherApps(this), Store.exemptApps(this), now.millis)
            essentialApps = Store.essentialApps(this)
        }
        val needsUsage = state.intentions.values.any { it.dailyMinutesLimit > 0 }
        val watchingTimeLimited = otherVisible.any { (state.intentions[it]?.dailyMinutesLimit ?: 0) > 0 }
        val refreshMs = if (watchingTimeLimited) 3_000L else 15_000L
        if (needsUsage && now.millis - usageCache.second > refreshMs) {
            usageCache = UsageStatsHelper.todayUsageMillis(this) to now.millis
        }
        val usageMap = if (needsUsage) usageCache.first else emptyMap()

        // Find any visible package that should be blocked right now.
        var matchPkg: String? = null
        var matchShield: Shield? = null
        // Prefer the most recently resumed blocked app.
        val ordered = otherVisible.sortedByDescending { resumedPackages[it] ?: 0L }
        for (pkg in ordered) {
            val s = Rules.shield(pkg, state, now, apps.first, apps.second, usageMap, essentialApps)
            if (s != null) {
                matchPkg = pkg
                matchShield = s
                break
            }
        }
        if (matchPkg == null || matchShield == null) {
            lastShield = Pair("", 0L)
            return
        }

        // Don't spam-relaunch if BlockActivity is already covering the screen for this exact app.
        val multiPane = otherVisible.size > 1 || (BlockActivity.isVisible && liveA11yPkgs.contains(matchPkg))
        if (BlockActivity.isVisible && !multiPane && lastShield.first == matchPkg) return
        if (lastShield.first == matchPkg && now.millis - lastShield.second < 600L) return

        lastShield = matchPkg to now.millis
        if (multiPane) GuardAccessibilityService.collapseToHome()
        val blockIntent = BlockActivity.intent(this, matchPkg, matchShield)
        runCatching { startActivity(blockIntent) }.onFailure { err ->
            Log.w("ScreenTime", "Background shield launch failed; falling back to notification", err)
            GuardAccessibilityService.collapseToHome()
            postFallbackNotification(matchPkg, blockIntent, now.millis)
        }
    }

    @Suppress("DEPRECATION") // MOVE_TO_FOREGROUND / MOVE_TO_BACKGROUND match ACTIVITY_RESUMED / ACTIVITY_PAUSED.
    private fun updateResumedFromUsageEvents(nowMillis: Long) {
        val usm = getSystemService(UsageStatsManager::class.java) ?: return
        val from = if (lastQuery == 0L) nowMillis - 120_000L else lastQuery - 2_000L
        lastQuery = nowMillis
        val events = runCatching { usm.queryEvents(from, nowMillis) }.getOrNull() ?: return
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            val pkg = e.packageName ?: continue
            if (pkg in TRANSIENT_OVERLAY_PKGS) continue
            when (e.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                    resumedPackages[pkg] = e.timeStamp
                }
                UsageEvents.Event.MOVE_TO_BACKGROUND,
                UsageEvents.Event.ACTIVITY_STOPPED,
                -> {
                    val resumedAt = resumedPackages[pkg] ?: 0L
                    if (e.timeStamp >= resumedAt) resumedPackages.remove(pkg)
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                    resumedPackages.clear()
                }
            }
        }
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
            .setSmallIcon(R.drawable.ic_stat_shield)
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
            .setSmallIcon(R.drawable.ic_stat_shield)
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
        private const val ACTION_CHECK_NOW = "dev.screentime.CHECK_NOW"

        /** System overlays/keyboards that briefly gain focus without leaving the underlying app. */
        private val TRANSIENT_OVERLAY_PKGS = setOf(
            "com.android.systemui",
            "com.samsung.android.honeyboard",
            "com.google.android.inputmethod.latin",
            "com.samsung.android.app.cocktailbarservice",
        )

        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, MonitorService::class.java))
        fun checkNow(ctx: Context) = ctx.startForegroundService(Intent(ctx, MonitorService::class.java).setAction(ACTION_CHECK_NOW))
        fun stop(ctx: Context) = ctx.startService(Intent(ctx, MonitorService::class.java).setAction(ACTION_STOP))
    }
}
