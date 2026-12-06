package dev.screentime

/** Pure blocking rules: no Android types, so they run in plain JUnit tests. */

enum class Mode { BLOCK_LIST, ALLOW_LIST }

enum class Shield { SESSION, SCHEDULE, LIMIT_REACHED, INTENTION }

/** Minutes are minutes after midnight. Days use java.util.Calendar numbering (1 = Sunday .. 7 = Saturday). */
data class Schedule(val id: String, val startMin: Int, val endMin: Int, val days: Set<Int>)

data class Intention(val opensPerDay: Int, val minutesPerOpen: Int)

data class State(
    val mode: Mode = Mode.BLOCK_LIST,
    /** Apps picked by the user: blocked in BLOCK_LIST mode, allowed in ALLOW_LIST mode. */
    val selected: Set<String> = emptySet(),
    val sessionEndsAt: Long = 0L,
    // shortcut: schedules reuse the session's mode and app selection; give each its own list if users need it.
    val schedules: List<Schedule> = emptyList(),
    val intentions: Map<String, Intention> = emptyMap(),
    val opensDay: String = "",
    val opensToday: Map<String, Int> = emptyMap(),
    /** Package -> epoch millis until which an "open anyway" pass lets it through. */
    val passes: Map<String, Long> = emptyMap(),
)

/** A moment in local time, split the way the rules need it. */
data class Now(val millis: Long, val dayOfWeek: Int, val minuteOfDay: Int)

object Rules {

    fun scheduleActive(s: Schedule, dayOfWeek: Int, minuteOfDay: Int): Boolean = when {
        s.startMin < s.endMin -> dayOfWeek in s.days && minuteOfDay >= s.startMin && minuteOfDay < s.endMin
        s.startMin > s.endMin -> when {
            minuteOfDay >= s.startMin -> dayOfWeek in s.days
            // Before the end time an overnight window belongs to the day it started on.
            minuteOfDay < s.endMin -> previousDay(dayOfWeek) in s.days
            else -> false
        }
        else -> false
    }

    fun previousDay(dayOfWeek: Int): Int = if (dayOfWeek == 1) 7 else dayOfWeek - 1

    /** Apps the session or a schedule blocks, before exemptions. */
    fun targets(state: State, launcherApps: Set<String>): Set<String> = when (state.mode) {
        Mode.BLOCK_LIST -> state.selected
        Mode.ALLOW_LIST -> launcherApps - state.selected
    }

    /**
     * Which shield to show for [pkg], or null to let it through.
     * Priority: exempt or passed > session > schedule > daily limit reached > intention.
     */
    fun shield(pkg: String, state: State, now: Now, launcherApps: Set<String>, exempt: Set<String>): Shield? {
        if (pkg in exempt) return null
        if ((state.passes[pkg] ?: 0L) > now.millis) return null
        val targeted = pkg in targets(state, launcherApps)
        if (targeted && state.sessionEndsAt > now.millis) return Shield.SESSION
        if (targeted && state.schedules.any { scheduleActive(it, now.dayOfWeek, now.minuteOfDay) }) return Shield.SCHEDULE
        val intention = state.intentions[pkg] ?: return null
        return if (opensToday(state, pkg) >= intention.opensPerDay) Shield.LIMIT_REACHED else Shield.INTENTION
    }

    fun opensToday(state: State, pkg: String): Int = state.opensToday[pkg] ?: 0

    /** Records one "open anyway" for an intention app; null when today's opens are used up. */
    fun useOpen(state: State, pkg: String, nowMillis: Long): State? {
        val intention = state.intentions[pkg] ?: return null
        val used = opensToday(state, pkg)
        if (used >= intention.opensPerDay) return null
        return state.copy(
            opensToday = state.opensToday + (pkg to used + 1),
            passes = state.passes + (pkg to nowMillis + intention.minutesPerOpen * 60_000L),
        )
    }

    /** Clears daily counters when the calendar day changes. */
    fun rollDay(state: State, today: String): State =
        if (state.opensDay == today) state else state.copy(opensDay = today, opensToday = emptyMap())
}
