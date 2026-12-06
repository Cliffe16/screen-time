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
        val st = State(selected = setOf("a.game"), sessionEndsAt = 500L,
            schedules = listOf(Schedule("s", 0, 23 * 60, setOf(mon))))
        assertEquals(Shield.SCHEDULE, Rules.shield("a.game", st, now(), launcher, exempt))
        assertNull(Rules.shield("a.game", st.copy(schedules = emptyList()), now(), launcher, exempt))
    }

    @Test fun intentionThenLimit() {
        var st = State(intentions = mapOf("b.social" to Intention(opensPerDay = 1, minutesPerOpen = 5)))
        assertEquals(Shield.INTENTION, Rules.shield("b.social", st, now(), launcher, exempt))
        st = Rules.useOpen(st, "b.social", 1_000L)!!
        assertNull(Rules.shield("b.social", st, now(millis = 2_000L), launcher, exempt))
        val later = now(millis = 1_000L + 5 * 60_000L)
        assertEquals(Shield.LIMIT_REACHED, Rules.shield("b.social", st, later, launcher, exempt))
        assertNull(Rules.useOpen(st, "b.social", later.millis))
    }

    @Test fun newDayResetsOpens() {
        val st = State(opensDay = "2026-12-05", opensToday = mapOf("b.social" to 3))
        assertEquals(0, Rules.opensToday(Rules.rollDay(st, "2026-12-06"), "b.social"))
        assertEquals(3, Rules.opensToday(Rules.rollDay(st, "2026-12-05"), "b.social"))
    }
}
