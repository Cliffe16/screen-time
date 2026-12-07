package dev.screentime

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class AppUsage(val pkg: String, val timeMs: Long, val opens: Int)

data class DayUsage(
    val date: String,
    val dayLabel: String,
    val totalMs: Long,
    val pickups: Int,
    val perApp: List<AppUsage>,
)

/** Reads accurate per-day screen time, per-app durations, app opens, and device pickups from UsageEvents. */
object UsageStatsHelper {

    private const val SCREEN_INTERACTIVE = 15 // UsageEvents.Event.SCREEN_INTERACTIVE (API 28+)
    private const val KEYGUARD_HIDDEN = 18    // UsageEvents.Event.KEYGUARD_HIDDEN (API 28+)

    fun todayUsageMillis(ctx: Context): Map<String, Long> {
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return emptyMap()
        val now = System.currentTimeMillis()
        val start = dayStartMillis(0)
        return computeDay(usm, start, now, emptySet()).perApp.associate { it.pkg to it.timeMs }
    }

    fun todayTotalMillis(ctx: Context): Long {
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return 0L
        val now = System.currentTimeMillis()
        val start = dayStartMillis(0)
        return computeDay(usm, start, now, Store.exemptApps(ctx) - "com.android.settings").totalMs
    }

    /** Returns the last 7 local calendar days ordered oldest -> today. */
    fun last7Days(ctx: Context): List<DayUsage> {
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return emptyList()
        val now = System.currentTimeMillis()
        val excluded = Store.exemptApps(ctx) - "com.android.settings"
        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val dayFmt = SimpleDateFormat("EEE", Locale.getDefault())
        return (6 downTo 0).map { offset ->
            val start = dayStartMillis(offset)
            val end = if (offset == 0) now else dayStartMillis(offset - 1)
            val d = computeDay(usm, start, end, excluded)
            d.copy(
                date = dateFmt.format(start),
                dayLabel = if (offset == 0) "Today" else dayFmt.format(start),
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun computeDay(
        usm: UsageStatsManager,
        startMs: Long,
        endMs: Long,
        excluded: Set<String>,
    ): DayUsage {
        if (endMs <= startMs) return DayUsage("", "", 0L, 0, emptyList())
        // Look back slightly before midnight to capture an app that was already open when the day started.
        val events = runCatching { usm.queryEvents(startMs - 5 * 60_000L, endMs) }.getOrNull()
            ?: return DayUsage("", "", 0L, 0, emptyList())

        val e = UsageEvents.Event()
        val durations = mutableMapOf<String, Long>()
        val opens = mutableMapOf<String, Int>()
        var activePkg: String? = null
        var activeSince = 0L
        var interactivePickups = 0
        var lastInteractiveTs = 0L
        var unlockPickups = 0

        fun closeActive(at: Long) {
            val pkg = activePkg ?: return
            val clampedStart = activeSince.coerceAtLeast(startMs)
            val delta = (at - clampedStart).coerceAtLeast(0L)
            if (delta in 1L..(12 * 3_600_000L) && pkg !in excluded) {
                durations[pkg] = (durations[pkg] ?: 0L) + delta
            }
            activePkg = null
            activeSince = 0L
        }

        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            val ts = e.timeStamp
            when (e.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                    if (activePkg != null && activePkg != e.packageName) {
                        closeActive(ts)
                    }
                    if (activePkg != e.packageName) {
                        activePkg = e.packageName
                        activeSince = ts
                        if (ts >= startMs && e.packageName !in excluded) {
                            opens[e.packageName] = (opens[e.packageName] ?: 0) + 1
                        }
                    }
                }
                UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                    if (activePkg == e.packageName) closeActive(ts)
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> closeActive(ts)
                SCREEN_INTERACTIVE -> {
                    if (ts >= startMs && ts - lastInteractiveTs > 5_000L) {
                        interactivePickups++
                        lastInteractiveTs = ts
                    }
                }
                KEYGUARD_HIDDEN -> {
                    if (ts >= startMs) unlockPickups++
                }
            }
        }
        // Cap an unclosed foreground session at endMs so active usage is never dropped mid-session.
        if (activePkg != null && endMs - activeSince < 12 * 3_600_000L) {
            closeActive(endMs)
        }

        val perApp = (durations.keys + opens.keys)
            .filter { (durations[it] ?: 0L) >= 1_000L || (opens[it] ?: 0) > 0 }
            .map { AppUsage(it, durations[it] ?: 0L, opens[it] ?: 0) }
            .sortedByDescending { it.timeMs }

        val pickups = when {
            unlockPickups > 0 -> unlockPickups
            interactivePickups > 0 -> interactivePickups
            else -> opens.values.sum()
        }

        return DayUsage(
            date = "",
            dayLabel = "",
            totalMs = perApp.sumOf { it.timeMs },
            pickups = pickups,
            perApp = perApp,
        )
    }

    private fun dayStartMillis(daysAgo: Int): Long = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, -daysAgo)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
