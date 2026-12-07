package dev.screentime

/** Pure blocking rules: no Android types, so they run in plain JUnit tests. */

enum class Mode { BLOCK_LIST, ALLOW_LIST }

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class Shield {
    SESSION,
    SCHEDULE,
    LIMIT_REACHED,
    TIME_LIMIT_REACHED,
    INTENTION,
    WEBSITE,
    STRICT_LOCK,
}

/** Minutes are minutes after midnight. Days use java.util.Calendar numbering (1 = Sunday .. 7 = Saturday). */
data class Schedule(
    val id: String,
    val startMin: Int,
    val endMin: Int,
    val days: Set<Int>,
    val name: String = "",
    val enabled: Boolean = true,
    val strict: Boolean = false,
    /** Epoch millis until which this schedule was ended early ("End for today"); ignored if strict. */
    val skipUntil: Long = 0L,
    /** Optional per-schedule override; null reuses the Focus tab's mode and app list. */
    val mode: Mode? = null,
    val apps: Set<String>? = null,
)

/**
 * Per-app daily budget.
 * [opensPerDay] <= 0 means no open-count cap (time-only limit).
 * [dailyMinutesLimit] <= 0 means no cumulative daily time cap.
 */
data class Intention(
    val opensPerDay: Int = 3,
    val minutesPerOpen: Int = 5,
    val dailyMinutesLimit: Int = 0,
    val streak: Int = 0,
)

data class State(
    val mode: Mode = Mode.BLOCK_LIST,
    /** Apps picked by the user: blocked in BLOCK_LIST mode, allowed in ALLOW_LIST mode. */
    val selected: Set<String> = emptySet(),
    val sessionEndsAt: Long = 0L,
    val sessionStrict: Boolean = false,
    val schedules: List<Schedule> = emptyList(),
    val intentions: Map<String, Intention> = emptyMap(),
    val opensDay: String = "",
    val opensToday: Map<String, Int> = emptyMap(),
    /** Package -> epoch millis until which an "open anyway" pass lets it through. */
    val passes: Map<String, Long> = emptyMap(),
    /** Packages whose daily limit was broken today (resets streak on day rollover). */
    val brokenToday: Set<String> = emptySet(),
    /** Normalized lowercase domains (e.g. "reddit.com") blocked inside supported browsers. */
    val blockedDomains: Set<String> = emptySet(),
    /** When true, blockedDomains are always blocked; otherwise only during active sessions or schedules. */
    val blockWebsitesAlways: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Seconds to wait before "Open anyway" becomes tappable (0 = instant). */
    val shieldCountdownSec: Int = 5,
)

/** A moment in local time, split the way the rules need it. */
data class Now(val millis: Long, val dayOfWeek: Int, val minuteOfDay: Int)

object Rules {

    private val SETTINGS_PKGS = setOf(
        "com.android.settings",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.samsung.android.packageinstaller",
        "com.samsung.android.lool", // Samsung Device Care (sleeping / deep sleeping apps)
    )

    private val SELF_TAMPER_KEYWORDS = listOf(
        "force stop",
        "uninstall",
        "clear data",
        "clear storage",
        "usage data",
        "usage access",
        "appear on top",
        "display over other apps",
        "installed apps",
        "downloaded apps",
        "accessibility",
        "deactivate",
        "disable",
        "revoke",
        "restricted",
        "app info",
        "sleeping apps",
        "deep sleeping",
    )

    private val CLOCK_TAMPER_KEYWORDS = listOf(
        "date and time",
        "set date",
        "set time",
        "automatic date and time",
    )

    fun scheduleActive(s: Schedule, dayOfWeek: Int, minuteOfDay: Int, nowMillis: Long = 0L): Boolean {
        if (!s.enabled) return false
        if (!s.strict && nowMillis > 0L && s.skipUntil > nowMillis) return false
        return when {
            s.startMin < s.endMin -> dayOfWeek in s.days && minuteOfDay >= s.startMin && minuteOfDay < s.endMin
            s.startMin > s.endMin -> when {
                minuteOfDay >= s.startMin -> dayOfWeek in s.days
                // Before the end time an overnight window belongs to the day it started on.
                minuteOfDay < s.endMin -> previousDay(dayOfWeek) in s.days
                else -> false
            }
            else -> false
        }
    }

    /** Epoch millis when the currently active window of [s] ends (used for "End for today"). */
    fun activeWindowEndMillis(s: Schedule, now: Now): Long {
        val remainingMin = when {
            s.startMin < s.endMin -> (s.endMin - now.minuteOfDay).coerceAtLeast(1)
            now.minuteOfDay >= s.startMin -> (24 * 60 - now.minuteOfDay) + s.endMin
            else -> (s.endMin - now.minuteOfDay).coerceAtLeast(1)
        }
        return now.millis + remainingMin * 60_000L
    }

    fun previousDay(dayOfWeek: Int): Int = if (dayOfWeek == 1) 7 else dayOfWeek - 1

    /** Apps the Focus session blocks, before exemptions. */
    fun targets(state: State, launcherApps: Set<String>, essentialApps: Set<String> = emptySet()): Set<String> =
        when (state.mode) {
            Mode.BLOCK_LIST -> state.selected
            Mode.ALLOW_LIST -> launcherApps - state.selected - essentialApps
        }

    /** Apps a specific schedule blocks, falling back to the Focus selection when custom apps aren't set. */
    fun scheduleTargets(
        s: Schedule,
        state: State,
        launcherApps: Set<String>,
        essentialApps: Set<String> = emptySet(),
    ): Set<String> {
        val m = s.mode ?: if (s.apps != null) Mode.BLOCK_LIST else state.mode
        val picked = s.apps ?: state.selected
        return when (m) {
            Mode.BLOCK_LIST -> picked
            Mode.ALLOW_LIST -> launcherApps - picked - essentialApps
        }
    }

    /** First active schedule currently targeting [pkg], or null. */
    fun activeScheduleFor(
        pkg: String,
        state: State,
        now: Now,
        launcherApps: Set<String>,
        essentialApps: Set<String> = emptySet(),
    ): Schedule? = state.schedules.firstOrNull { s ->
        scheduleActive(s, now.dayOfWeek, now.minuteOfDay, now.millis) && pkg in scheduleTargets(s, state, launcherApps, essentialApps)
    }

    /** True when either a strict focus session or a strict schedule is active right now. */
    fun isStrictActive(state: State, now: Now): Boolean =
        (state.sessionStrict && state.sessionEndsAt > now.millis) ||
            state.schedules.any { it.strict && scheduleActive(it, now.dayOfWeek, now.minuteOfDay, now.millis) }

    /** True when [pkg] has exhausted either its daily time limit or its daily opens budget today. */
    fun isLimitExhausted(pkg: String, state: State, usageTodayMs: Map<String, Long> = emptyMap()): Boolean {
        val limit = state.intentions[pkg] ?: return false
        val timeUp = limit.dailyMinutesLimit > 0 && (usageTodayMs[pkg] ?: 0L) >= limit.dailyMinutesLimit * 60_000L
        val opensUp = limit.opensPerDay > 0 && opensToday(state, pkg) >= limit.opensPerDay
        return timeUp || opensUp
    }

    /** True when any configured app limit has already timed out today. */
    fun hasExhaustedLimit(state: State, usageTodayMs: Map<String, Long> = emptyMap()): Boolean =
        state.intentions.keys.any { isLimitExhausted(it, state, usageTodayMs) }

    /** True when tamper protections (Settings/Date-Time/Import lock) should engage. */
    fun isTamperGuardActive(state: State, now: Now, usageTodayMs: Map<String, Long> = emptyMap()): Boolean =
        isStrictActive(state, now) || hasExhaustedLimit(state, usageTodayMs)

    /**
     * Prevents weakening a daily limit once it is exhausted today (or during strict mode).
     * Tightening (fewer opens, shorter pass, smaller daily cap) is always allowed.
     */
    fun isWeakeningLimit(old: Intention, updated: Intention): Boolean {
        // Opens cap weakened: removed cap (old > 0 -> new == 0) or raised allowed opens
        if (old.opensPerDay > 0 && (updated.opensPerDay == 0 || updated.opensPerDay > old.opensPerDay)) return true
        // Pass length weakened while opens cap active
        if (old.opensPerDay > 0 && updated.minutesPerOpen > old.minutesPerOpen) return true
        // Daily time cap weakened: removed cap (old > 0 -> new == 0) or raised daily minutes
        if (old.dailyMinutesLimit > 0 && (updated.dailyMinutesLimit == 0 || updated.dailyMinutesLimit > old.dailyMinutesLimit)) return true
        return false
    }

    /**
     * Which shield to show for [pkg], or null to let it through.
     * Priority: exempt > focus session > schedule > daily time limit > active pass > daily opens limit > intention.
     */
    fun shield(
        pkg: String,
        state: State,
        now: Now,
        launcherApps: Set<String>,
        exempt: Set<String>,
        usageTodayMs: Map<String, Long> = emptyMap(),
        essentialApps: Set<String> = emptySet(),
    ): Shield? {
        if (pkg in exempt) return null
        if (state.sessionEndsAt > now.millis && pkg in targets(state, launcherApps, essentialApps)) return Shield.SESSION
        if (activeScheduleFor(pkg, state, now, launcherApps, essentialApps) != null) return Shield.SCHEDULE
        val intention = state.intentions[pkg] ?: return null
        if (intention.dailyMinutesLimit > 0) {
            val usedMs = usageTodayMs[pkg] ?: 0L
            if (usedMs >= intention.dailyMinutesLimit * 60_000L) return Shield.TIME_LIMIT_REACHED
        }
        if ((state.passes[pkg] ?: 0L) > now.millis) return null
        if (intention.opensPerDay <= 0) return null
        return if (opensToday(state, pkg) >= intention.opensPerDay) Shield.LIMIT_REACHED else Shield.INTENTION
    }

    fun opensToday(state: State, pkg: String): Int = state.opensToday[pkg] ?: 0

    /** Records one "open anyway" for an intention app; null when today's opens are used up. */
    fun useOpen(state: State, pkg: String, nowMillis: Long): State? {
        val intention = state.intentions[pkg] ?: return null
        if (intention.opensPerDay <= 0) return null
        val used = opensToday(state, pkg)
        if (used >= intention.opensPerDay) return null
        return state.copy(
            opensToday = state.opensToday + (pkg to used + 1),
            passes = state.passes + (pkg to nowMillis + intention.minutesPerOpen * 60_000L),
        )
    }

    /**
     * Clears daily counters ONLY when the calendar day moves forward (yyyy-MM-dd).
     * Rolling the device clock backward can never reset today's counters.
     */
    fun rollDay(state: State, today: String): State {
        if (state.opensDay.isNotEmpty() && today <= state.opensDay) return state
        val updatedIntentions = if (state.opensDay.isEmpty()) {
            state.intentions
        } else {
            state.intentions.mapValues { (pkg, i) ->
                if (pkg in state.brokenToday) i.copy(streak = 0) else i.copy(streak = i.streak + 1)
            }
        }
        return state.copy(
            opensDay = today,
            opensToday = emptyMap(),
            passes = emptyMap(),
            brokenToday = emptySet(),
            intentions = updatedIntentions,
        )
    }

    /** Normalizes user input or a URL bar string into a bare lowercase domain, or null if invalid. */
    fun normalizeDomain(raw: String): String? {
        val trimmed = raw.trim().lowercase()
        if (trimmed.isEmpty() || trimmed.contains(' ')) return null
        val noScheme = trimmed.substringAfter("://", trimmed)
        val host = noScheme.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
            .removePrefix("www.").removePrefix("m.").trimEnd('.')
        if (host.length < 3 || '.' !in host) return null
        if (!host.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }) return null
        if (host.startsWith('.') || host.startsWith('-') || host.endsWith('-')) return null
        return host
    }

    /** Returns the first blocked domain matching [urlOrText] (exact or subdomain), or null. */
    fun matchedDomain(urlOrText: String, blockedDomains: Set<String>): String? {
        if (blockedDomains.isEmpty()) return null
        val host = normalizeDomain(urlOrText) ?: return null
        return blockedDomains.firstOrNull { d -> host == d || host.endsWith(".$d") }
    }

    /** Returns the matched blocked domain if website blocking is currently active for [urlOrText]. */
    fun shouldBlockWebsite(urlOrText: String, state: State, now: Now): String? {
        if (state.blockedDomains.isEmpty()) return null
        val active = state.blockWebsitesAlways ||
            state.sessionEndsAt > now.millis ||
            state.schedules.any { scheduleActive(it, now.dayOfWeek, now.minuteOfDay, now.millis) }
        if (!active) return null
        return matchedDomain(urlOrText, state.blockedDomains)
    }

    /**
     * Detects attempts inside Settings, Package Installer, or Samsung Device Care to force-stop,
     * clear data, uninstall, put to sleep, revoke permissions, or change the device date/time.
     */
    fun isSettingsTamper(pkg: String, visibleTexts: List<String>, selfPkg: String, selfLabel: String): Boolean {
        if (pkg !in SETTINGS_PKGS) return false
        val joined = visibleTexts.joinToString("\n").lowercase()
        if (pkg == "com.android.settings" && CLOCK_TAMPER_KEYWORDS.any { joined.contains(it) }) {
            return true
        }
        val mentionsSelf = joined.contains(selfPkg.lowercase()) || joined.contains(selfLabel.lowercase())
        if (!mentionsSelf) return false
        return SELF_TAMPER_KEYWORDS.any { joined.contains(it) }
    }
}
