package dev.screentime

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Compact home-screen widget showing focus/schedule status, today's screen time, and a 1-tap 30m Focus start. */
class FocusWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id -> appWidgetManager.updateAppWidget(id, buildViews(context)) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_QUICK_FOCUS) {
            val now = Store.now()
            val state = Store.load(context)
            if (state.sessionEndsAt <= now.millis) {
                Store.update(context) { it.copy(sessionEndsAt = now.millis + 30 * 60_000L) }
                runCatching { MonitorService.start(context) }.exceptionOrNull()
            }
            refreshAll(context)
        }
    }

    companion object {
        private const val ACTION_QUICK_FOCUS = "dev.screentime.WIDGET_QUICK_FOCUS"

        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, FocusWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val views = buildViews(ctx)
            ids.forEach { mgr.updateAppWidget(it, views) }
        }

        private fun buildViews(ctx: Context): RemoteViews {
            val state = Store.load(ctx)
            val now = Store.now()
            val activeSession = state.sessionEndsAt > now.millis
            val activeSchedule = state.schedules.firstOrNull { Rules.scheduleActive(it, now.dayOfWeek, now.minuteOfDay, now.millis) }

            val title = when {
                activeSession -> {
                    val mins = ((state.sessionEndsAt - now.millis) / 60_000L).coerceAtLeast(1)
                    if (state.sessionStrict) "Strict Focus · ${mins}m left" else "Focus · ${mins}m left"
                }
                activeSchedule != null -> "${activeSchedule.name.ifBlank { "Schedule" }} · until ${hhmm(activeSchedule.endMin)}"
                else -> "Screen Time"
            }

            val todayMs = if (Store.hasUsageAccess(ctx)) runCatching { UsageStatsHelper.todayTotalMillis(ctx) }.getOrDefault(0L) else 0L
            val usagePart = if (todayMs >= 60_000L) "Today: ${formatDuration(todayMs)}" else "Ready"
            val subtitle = when {
                activeSession || activeSchedule != null -> "$usagePart · Apps blocked"
                state.selected.isEmpty() -> "$usagePart · Pick apps in app"
                else -> "$usagePart · ${state.selected.size} apps"
            }

            val openIntent = PendingIntent.getActivity(
                ctx, 10, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val quickIntent = PendingIntent.getBroadcast(
                ctx, 11, Intent(ctx, FocusWidgetProvider::class.java).setAction(ACTION_QUICK_FOCUS),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            return RemoteViews(ctx.packageName, R.layout.widget_focus).apply {
                setTextViewText(R.id.widget_title, title)
                setTextViewText(R.id.widget_subtitle, subtitle)
                setOnClickPendingIntent(R.id.widget_root, openIntent)
                if (activeSession || state.selected.isEmpty()) {
                    setTextViewText(R.id.widget_action, "Open")
                    setOnClickPendingIntent(R.id.widget_action, openIntent)
                } else {
                    setTextViewText(R.id.widget_action, "Focus 30m")
                    setOnClickPendingIntent(R.id.widget_action, quickIntent)
                }
            }
        }
    }
}
