package tj.zehn.rmbt.ui.background

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class BackgroundScheduleTest {

    private val zone = TimeZone.getTimeZone("Asia/Dushanbe")
    private val config = RmbtBackgroundConfig()

    @Test
    fun `three parts between 8 and 23 by default`() {
        assertNull(slot(7, 59))
        assertEquals(Slot(2026120700, at(8, 0), at(13, 0)), slot(8, 0))
        assertEquals(2026120700L, slot(12, 59)?.key)
        assertEquals(Slot(2026120701, at(13, 0), at(18, 0)), slot(13, 0))
        assertEquals(Slot(2026120702, at(18, 0), at(23, 0)), slot(22, 59))
        assertNull(slot(23, 0))
    }

    @Test
    fun `a part's keys grow with the days`() {
        val tomorrow = BackgroundSchedule.slotAt(at(8, 0) + DAY_MS, config, zone)

        assertEquals(2026120800L, tomorrow?.key)
    }

    @Test
    fun `the last part takes the minutes left over`() {
        // 900 minutes in 7 parts: 128 each, 4 left over for the last.
        val config = RmbtBackgroundConfig(testsPerDay = 7, fromHour = 8, untilHour = 23)

        assertEquals(Slot(2026120706, at(20, 48), at(23, 0)), BackgroundSchedule.slotAt(at(22, 59), config, zone))
    }

    @Test
    fun `each device has its own moment, early enough for a check after it`() {
        val slot = slot(8, 0)!!
        val moments = (1L..200L).map { BackgroundSchedule.plannedTime(slot, seed = it * 7919) }

        assertTrue(moments.all { it >= slot.startMillis && it < slot.endMillis - BackgroundSchedule.CHECK_PERIOD_MS })
        // Spread over the part, not bunched at its start.
        assertTrue(moments.toSet().size > 190)
        assertTrue(moments.any { it - slot.startMillis > 3 * HOUR_MS })
        assertEquals(moments.first(), BackgroundSchedule.plannedTime(slot, seed = 7919))
    }

    @Test
    fun `tests once the moment has come and once per part`() {
        val slot = slot(8, 0)!!
        val moment = BackgroundSchedule.plannedTime(slot, SEED)

        assertNull(due(moment - 1, doneUpTo = 0))
        assertEquals(slot, due(moment, doneUpTo = 0))
        assertNull(due(moment, doneUpTo = slot.key))
        assertNull(due(at(23, 30), doneUpTo = 0))
    }

    @Test
    fun `a check says why it doesn't test`() {
        val slot = slot(8, 0)!!
        val moment = BackgroundSchedule.plannedTime(slot, SEED)
        fun check(now: Long, doneUpTo: Long = 0) = BackgroundSchedule.check(now, config, zone, SEED, doneUpTo, wake = false)

        assertEquals(BackgroundSchedule.Decision.OutsideHours, check(at(6, 0)))
        assertEquals(BackgroundSchedule.Decision.Waiting(slot, moment), check(slot.startMillis))
        assertEquals(BackgroundSchedule.Decision.AlreadyTested(slot), check(moment, doneUpTo = slot.key))
        assertEquals(BackgroundSchedule.Decision.Due(slot), check(moment))
        assertEquals("08:00–13:00", BackgroundSchedule.describe(slot, zone))
    }

    @Test
    fun `a wake-up tests the part at once, but not outside the hours or twice`() {
        val slot = slot(8, 0)!!

        assertEquals(slot, due(slot.startMillis, doneUpTo = 0, wake = true))
        assertNull(due(slot.startMillis, doneUpTo = slot.key, wake = true))
        assertNull(due(at(6, 0), doneUpTo = 0, wake = true))
    }

    @Test
    fun `hourly checks make three tests a day, all between 8 and 23`() {
        for (seed in listOf(1L, 42L, -7L, 123_456_789L, Long.MAX_VALUE)) {
            var doneUpTo = 0L
            val tests = mutableListOf<Long>()
            // A check every hour, at an odd minute, from midnight to midnight.
            var time = at(0, 17)
            while (time < at(0, 0) + DAY_MS) {
                BackgroundSchedule.slotToTest(time, config, zone, seed, doneUpTo, wake = false)?.let {
                    doneUpTo = it.key
                    tests += time
                }
                time += HOUR_MS
            }
            assertEquals("seed $seed", 3, tests.size)
            assertTrue(tests.all { it >= at(8, 0) && it < at(23, 0) })
        }
    }

    @Test
    fun `the parts must leave room for a test`() {
        RmbtBackgroundConfig(testsPerDay = 10, fromHour = 8, untilHour = 23)
        assertThrows(IllegalArgumentException::class.java) { RmbtBackgroundConfig(testsPerDay = 11) }
        assertThrows(IllegalArgumentException::class.java) { RmbtBackgroundConfig(fromHour = 23, untilHour = 8) }
        assertThrows(IllegalArgumentException::class.java) { RmbtBackgroundConfig(testsPerDay = 0) }
        assertNotNull(RmbtBackgroundConfig(testsPerDay = 1, fromHour = 0, untilHour = 24))
    }

    private fun slot(hour: Int, minute: Int) = BackgroundSchedule.slotAt(at(hour, minute), config, zone)

    private fun due(now: Long, doneUpTo: Long, wake: Boolean = false) =
        BackgroundSchedule.slotToTest(now, config, zone, SEED, doneUpTo, wake)

    /** 7 December 2026, [hour]:[minute] in Dushanbe. */
    private fun at(hour: Int, minute: Int): Long = Calendar.getInstance(zone).apply {
        clear()
        set(2026, Calendar.DECEMBER, 7, hour, minute)
    }.timeInMillis

    private companion object {
        const val SEED = 2026L
        const val HOUR_MS = 60 * 60 * 1000L
        const val DAY_MS = 24 * HOUR_MS
    }
}
