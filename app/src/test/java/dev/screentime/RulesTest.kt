package dev.screentime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    private val mon = 2
    private val tue = 3
    private val launcher = setOf("a.game", "b.social", "c.maps")
    private val exempt = setOf("android.settings", "home.launcher")
    private fun now(millis: Long = 1_000L, day: Int = mon, min: Int = 12 * 60) = Now(millis, day, min)

    @Test fun dayWindow() {
        val s = Schedule("s", 9 * 60, 17 * 60, setOf(mon))
        assertTrue(Rules.scheduleActive(s, mon, 9 * 60))
        assertFalse(Rules.scheduleActive(s, mon, 17 * 60))
        assertFalse(Rules.scheduleActive(s, tue, 12 * 60))
    }

    @Test fun disabledScheduleNeverActive() {
        val s = Schedule("s", 9 * 60, 17 * 60, setOf(mon), enabled = false)
        assertFalse(Rules.scheduleActive(s, mon, 12 * 60))
    }

    @Test fun overnightWindowBelongsToStartDay() {
        val s = Schedule("s", 22 * 60, 7 * 60, setOf(mon))
        assertTrue(Rules.scheduleActive(s, mon, 23 * 60))
        assertTrue(Rules.scheduleActive(s, tue, 6 * 60))
        assertFalse(Rules.scheduleActive(s, mon, 6 * 60))
        assertFalse(Rules.scheduleActive(s, tue, 23 * 60))
        assertTrue(Rules.scheduleActive(Schedule("w", 22 * 60, 7 * 60, setOf(7)), 1, 60))
    }

    @Test fun equalStartAndEndNeverActive() {
        assertFalse(Rules.scheduleActive(Schedule("s", 600, 600, setOf(mon)), mon, 600))
    }

    @Test fun allowListBlocksEverythingElseButExempt() {
        val st = State(mode = Mode.ALLOW_LIST, selected = setOf("c.maps"), sessionEndsAt = 5_000L)
        assertEquals(Shield.SESSION, Rules.shield("a.game", st, now(), launcher, exempt))
        assertNull(Rules.shield("c.maps", st, now(), launcher, exempt))
        assertNull(Rules.shield("home.launcher", st, now(), launcher + "home.launcher", exempt))
    }

    @Test fun sessionEndsAndScheduleTakesOver() {
        val st = State(
            selected = setOf("a.game"),
            sessionEndsAt = 500L,
            schedules = listOf(Schedule("s", 0, 23 * 60, setOf(mon))),
        )
        assertEquals(Shield.SCHEDULE, Rules.shield("a.game", st, now(), launcher, exempt))
        assertNull(Rules.shield("a.game", st.copy(schedules = emptyList()), now(), launcher, exempt))
    }

    @Test fun scheduleCustomAppListOverridesFocusList() {
        val sched = Schedule("s", 9 * 60, 17 * 60, setOf(mon), mode = Mode.BLOCK_LIST, apps = setOf("b.social"))
        val st = State(selected = setOf("a.game"), schedules = listOf(sched))
        assertNull(Rules.shield("a.game", st, now(), launcher, exempt))
        assertEquals(Shield.SCHEDULE, Rules.shield("b.social", st, now(), launcher, exempt))
    }

    @Test fun intentionThenLimitStaysBlockedAfterTimeout() {
        var st = State(intentions = mapOf("b.social" to Intention(opensPerDay = 1, minutesPerOpen = 5)))
        assertEquals(Shield.INTENTION, Rules.shield("b.social", st, now(), launcher, exempt))
        st = Rules.useOpen(st, "b.social", 1_000L)!!
        assertNull(Rules.shield("b.social", st, now(millis = 2_000L), launcher, exempt))
        val later = now(millis = 1_000L + 5 * 60_000L)
        assertEquals(Shield.LIMIT_REACHED, Rules.shield("b.social", st, later, launcher, exempt))
        assertNull(Rules.useOpen(st, "b.social", later.millis))
        assertTrue(Rules.isLimitExhausted("b.social", st))
        assertTrue(Rules.isTamperGuardActive(st, later))
    }

    @Test fun cumulativeDailyTimeLimitOverridesActivePassAndWorksWithoutOpenCap() {
        val st = State(
            intentions = mapOf("b.social" to Intention(opensPerDay = 0, minutesPerOpen = 5, dailyMinutesLimit = 30)),
            passes = mapOf("b.social" to 999_999L),
        )
        val under = mapOf("b.social" to 29 * 60_000L)
        val reached = mapOf("b.social" to 30 * 60_000L)
        assertNull(Rules.shield("b.social", st, now(), launcher, exempt, under))
        assertFalse(Rules.isLimitExhausted("b.social", st, under))
        assertEquals(Shield.TIME_LIMIT_REACHED, Rules.shield("b.social", st, now(), launcher, exempt, reached))
        assertTrue(Rules.isLimitExhausted("b.social", st, reached))
        assertTrue(Rules.isTamperGuardActive(st, now(), reached))
    }

    @Test fun newDayResetsOpensOnlyForwardNeverBackward() {
        val st = State(
            opensDay = "2026-12-06",
            opensToday = mapOf("b.social" to 3),
            passes = mapOf("b.social" to 5_000L),
        )
        // Rolling device clock backward must NOT clear today's counters.
        assertEquals(3, Rules.opensToday(Rules.rollDay(st, "2026-12-05"), "b.social"))
        assertEquals(3, Rules.opensToday(Rules.rollDay(st, "2026-12-06"), "b.social"))
        // Rolling forward to the next day resets opens and passes.
        val next = Rules.rollDay(st, "2026-12-07")
        assertEquals(0, Rules.opensToday(next, "b.social"))
        assertTrue(next.passes.isEmpty())
    }

    @Test fun cannotWeakenLimitAfterTimeoutButCanTighten() {
        val base = Intention(opensPerDay = 3, minutesPerOpen = 5, dailyMinutesLimit = 30)
        // Weakening attempts must be rejected
        assertTrue(Rules.isWeakeningLimit(base, base.copy(opensPerDay = 4)))
        assertTrue(Rules.isWeakeningLimit(base, base.copy(opensPerDay = 0)))
        assertTrue(Rules.isWeakeningLimit(base, base.copy(minutesPerOpen = 10)))
        assertTrue(Rules.isWeakeningLimit(base, base.copy(dailyMinutesLimit = 45)))
        assertTrue(Rules.isWeakeningLimit(base, base.copy(dailyMinutesLimit = 0)))
        // Same or stricter is allowed
        assertFalse(Rules.isWeakeningLimit(base, base))
        assertFalse(Rules.isWeakeningLimit(base, base.copy(opensPerDay = 2, minutesPerOpen = 2, dailyMinutesLimit = 15)))
    }

    @Test fun strictModeTracksSessionAndStrictSchedules() {
        val strictSession = State(sessionEndsAt = 5_000L, sessionStrict = true)
        assertTrue(Rules.isStrictActive(strictSession, now(millis = 1_000L)))
        assertFalse(Rules.isStrictActive(strictSession, now(millis = 6_000L)))

        val strictSchedule = State(schedules = listOf(Schedule("s", 9 * 60, 17 * 60, setOf(mon), strict = true)))
        assertTrue(Rules.isStrictActive(strictSchedule, now(min = 12 * 60)))
        assertFalse(Rules.isStrictActive(strictSchedule, now(min = 18 * 60)))
    }

    @Test fun websiteNormalizationAndSubdomainMatching() {
        assertEquals("reddit.com", Rules.normalizeDomain("https://www.reddit.com/r/android?sort=top"))
        assertEquals("x.com", Rules.normalizeDomain("m.x.com/home"))
        assertNull(Rules.normalizeDomain("not a domain"))
        assertNull(Rules.normalizeDomain("localhost"))

        val domains = setOf("reddit.com", "youtube.com")
        assertEquals("reddit.com", Rules.matchedDomain("https://old.reddit.com/r/kotlin", domains))
        assertEquals("youtube.com", Rules.matchedDomain("youtube.com/shorts/abc", domains))
        assertNull(Rules.matchedDomain("notreddit.com", domains))

        val sessionOnly = State(blockedDomains = domains, blockWebsitesAlways = false, sessionEndsAt = 5_000L)
        assertEquals("reddit.com", Rules.shouldBlockWebsite("reddit.com", sessionOnly, now(millis = 1_000L)))
        assertNull(Rules.shouldBlockWebsite("reddit.com", sessionOnly, now(millis = 9_000L)))
    }

    @Test fun settingsTamperCatchesForceStopClearDataDeviceCareAndClock() {
        assertTrue(
            Rules.isSettingsTamper(
                pkg = "com.android.settings",
                visibleTexts = listOf("App info", "Screen Time", "Force stop", "Uninstall"),
                selfPkg = "dev.screentime",
                selfLabel = "Screen Time",
            ),
        )
        assertTrue(
            Rules.isSettingsTamper(
                pkg = "com.android.settings",
                visibleTexts = listOf("Storage", "Screen Time", "Clear data", "Clear cache"),
                selfPkg = "dev.screentime",
                selfLabel = "Screen Time",
            ),
        )
        assertTrue(
            Rules.isSettingsTamper(
                pkg = "com.android.settings",
                visibleTexts = listOf("Date and time", "Automatic date and time", "Set date"),
                selfPkg = "dev.screentime",
                selfLabel = "Screen Time",
            ),
        )
        assertTrue(
            Rules.isSettingsTamper(
                pkg = "com.samsung.android.lool",
                visibleTexts = listOf("Deep sleeping apps", "Screen Time"),
                selfPkg = "dev.screentime",
                selfLabel = "Screen Time",
            ),
        )
        assertFalse(
            Rules.isSettingsTamper(
                pkg = "com.android.settings",
                visibleTexts = listOf("Wi-Fi", "Bluetooth", "Display"),
                selfPkg = "dev.screentime",
                selfLabel = "Screen Time",
            ),
        )
        assertFalse(
            Rules.isSettingsTamper(
                pkg = "com.android.chrome",
                visibleTexts = listOf("Screen Time", "Uninstall"),
                selfPkg = "dev.screentime",
                selfLabel = "Screen Time",
            ),
        )
    }

    @Test fun streaksRollForwardCleanly() {
        val initial = State(
            opensDay = "2026-12-05",
            intentions = mapOf(
                "b.social" to Intention(opensPerDay = 1, minutesPerOpen = 5, streak = 3),
                "a.game" to Intention(opensPerDay = 1, minutesPerOpen = 5, streak = 2),
            ),
            brokenToday = setOf("a.game"),
        )
        val rolled = Rules.rollDay(initial, "2026-12-06")
        assertEquals(4, rolled.intentions.getValue("b.social").streak)
        assertEquals(0, rolled.intentions.getValue("a.game").streak)
        assertTrue(rolled.brokenToday.isEmpty())
    }

    @Test fun scheduleSkipUntilIgnoredWhenStrictAndEssentialAppsStayOpenInAllowList() {
        val regular = Schedule("r", 9 * 60, 17 * 60, setOf(mon), skipUntil = 5_000L)
        val strict = Schedule("s", 9 * 60, 17 * 60, setOf(mon), strict = true, skipUntil = 5_000L)
        assertFalse(Rules.scheduleActive(regular, mon, 12 * 60, nowMillis = 2_000L))
        assertTrue(Rules.scheduleActive(regular, mon, 12 * 60, nowMillis = 6_000L))
        assertTrue(Rules.scheduleActive(strict, mon, 12 * 60, nowMillis = 2_000L))

        val allowState = State(mode = Mode.ALLOW_LIST, selected = emptySet(), sessionEndsAt = 5_000L)
        assertNull(Rules.shield("c.maps", allowState, now(), launcher, exempt, essentialApps = setOf("c.maps")))
        assertEquals(Shield.SESSION, Rules.shield("a.game", allowState, now(), launcher, exempt, essentialApps = setOf("c.maps")))
    }
}
