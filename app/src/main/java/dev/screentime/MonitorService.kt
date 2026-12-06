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

/** Foreground service that checks the foreground app once a second and shows [BlockActivity] when a rule matches. */
class MonitorService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var lastQuery = 0L
    private var foreground: String? = null
    private var lastShield = Pair("", 0L)
    private var apps = Triple(emptySet<String>(), emptySet<String>(), 0L) // launcher, exempt, loadedAt

    private val tick = object : Runnable {
        override fun run() {
            runCatching { check() }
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
        foreground = latestForeground(now.millis) ?: foreground
        val pkg = foreground ?: return
        if (pkg == packageName) return

        var state = Store.load(this)
        val today = Store.today()
        if (state.opensDay != today) state = Store.update(this) { Rules.rollDay(it, today) }

        if (now.millis - apps.third > 60_000L) apps = Triple(Store.launcherApps(this), Store.exemptApps(this), now.millis)
        val shield = Rules.shield(pkg, state, now, apps.first, apps.second) ?: return

        // Usage events can lag; don't relaunch the shield for the same app every tick.
        if (lastShield.first == pkg && now.millis - lastShield.second < 2_000L) return
        lastShield = pkg to now.millis
        startActivity(BlockActivity.intent(this, pkg, shield))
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

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Protection", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("Screen Time is on")
            .setContentText("Watching for blocked apps")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(ID, n)
    }

    companion object {
        private const val CHANNEL = "protection"
        private const val ID = 1
        private const val ACTION_STOP = "dev.screentime.STOP"

        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, MonitorService::class.java))
        fun stop(ctx: Context) = ctx.startService(Intent(ctx, MonitorService::class.java).setAction(ACTION_STOP))
    }
}
