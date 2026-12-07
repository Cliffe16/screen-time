package dev.screentime

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings

/**
 * Restarts protection after device reboot, app update, clock/timezone change,
 * or wakes [MonitorService] immediately when an app's open pass expires.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in ACTIONS) return
        FocusWidgetProvider.refreshAll(context)
        if (!Store.hasUsageAccess(context) || !Settings.canDrawOverlays(context)) return
        if (action == ACTION_PASS_EXPIRED) {
            runCatching { MonitorService.checkNow(context) }.exceptionOrNull()
        } else {
            runCatching { MonitorService.start(context) }.exceptionOrNull()
        }
    }

    companion object {
        const val ACTION_PASS_EXPIRED = "dev.screentime.PASS_EXPIRED"

        private val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            ACTION_PASS_EXPIRED,
        )

        /** Schedules an alarm right when an open pass expires so Doze/Samsung throttling cannot delay re-blocking. */
        fun schedulePassExpiry(ctx: Context, pkg: String, triggerAtMillis: Long) {
            val am = ctx.getSystemService(AlarmManager::class.java) ?: return
            val pi = PendingIntent.getBroadcast(
                ctx,
                pkg.hashCode(),
                Intent(ctx, BootReceiver::class.java).setAction(ACTION_PASS_EXPIRED),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            // Fire 500ms after pass expiry so now.millis > passExpiry is guaranteed on wake.
            val at = triggerAtMillis + 500L
            runCatching {
                if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                } else {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                }
            }.exceptionOrNull()
        }
    }
}
