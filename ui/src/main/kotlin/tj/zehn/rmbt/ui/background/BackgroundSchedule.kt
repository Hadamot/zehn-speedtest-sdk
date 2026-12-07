package tj.zehn.rmbt.ui.background

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.random.Random

/**
 * One of the day's [RmbtBackgroundConfig.testsPerDay] equal parts of the hours from
 * [RmbtBackgroundConfig.fromHour] to [RmbtBackgroundConfig.untilHour], local time: one test in each.
 *
 * @param key `yyyyMMdd * 100 + index`, growing with time, so "done up to" is one number.
 */
internal data class Slot(val key: Long, val startMillis: Long, val endMillis: Long)

/**
 * When the background tests run: one in each [Slot] of the day, at a moment of its own on every device (from
 * the seed), so devices don't test together. [RmbtBackground]'s periodic job checks every [CHECK_PERIOD_MS] and
 * tests once the moment of the current slot has come; a wake-up push tests at once.
 */
internal object BackgroundSchedule {

    /** How often the periodic job checks; a slot's moment leaves at least one check after it. */
    const val CHECK_PERIOD_MS = 60 * 60 * 1000L

    /** The slot [timeMillis] is in, or null outside the hours of the tests. */
    fun slotAt(timeMillis: Long, config: RmbtBackgroundConfig, zone: TimeZone): Slot? {
        val calendar = Calendar.getInstance(zone).apply { this.timeInMillis = timeMillis }
        val minute = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
        val from = config.fromHour * 60
        val until = config.untilHour * 60
        if (minute < from || minute >= until) return null
        val length = (until - from) / config.testsPerDay
        val index = ((minute - from) / length).coerceAtMost(config.testsPerDay - 1)
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        val midnight = calendar.timeInMillis
        val start = midnight + (from + index * length) * MINUTE_MS
        // The last slot takes the minutes the division left over.
        val end = if (index == config.testsPerDay - 1) midnight + until * MINUTE_MS else start + length * MINUTE_MS
        val day = calendar.get(Calendar.YEAR) * 10_000 + (calendar.get(Calendar.MONTH) + 1) * 100 +
            calendar.get(Calendar.DAY_OF_MONTH)
        return Slot(key = day * 100L + index, startMillis = start, endMillis = end)
    }

    /** This device's moment in [slot]: early enough for a periodic check to come after it. */
    fun plannedTime(slot: Slot, seed: Long): Long {
        val room = (slot.endMillis - slot.startMillis - CHECK_PERIOD_MS).coerceAtLeast(1)
        return slot.startMillis + Random(seed xor (slot.key * MIX)).nextLong(room)
    }

    /** What a check at a moment decides, see [check]. */
    sealed interface Decision {
        data object OutsideHours : Decision
        data class AlreadyTested(val slot: Slot) : Decision
        data class Waiting(val slot: Slot, val plannedMillis: Long) : Decision
        data class Due(val slot: Slot) : Decision
    }

    /**
     * Whether to test now: outside the hours no, the slot already tested ([doneUpTo] is the key of the last one) no,
     * its moment not yet come wait, otherwise test. A [wake]-up tests the slot at once.
     */
    fun check(
        nowMillis: Long,
        config: RmbtBackgroundConfig,
        zone: TimeZone,
        seed: Long,
        doneUpTo: Long,
        wake: Boolean,
    ): Decision {
        val slot = slotAt(nowMillis, config, zone) ?: return Decision.OutsideHours
        if (slot.key <= doneUpTo) return Decision.AlreadyTested(slot)
        val planned = plannedTime(slot, seed)
        if (!wake && nowMillis < planned) return Decision.Waiting(slot, planned)
        return Decision.Due(slot)
    }

    /** The slot to test now, or null; see [check]. */
    fun slotToTest(
        nowMillis: Long,
        config: RmbtBackgroundConfig,
        zone: TimeZone,
        seed: Long,
        doneUpTo: Long,
        wake: Boolean,
    ): Slot? = (check(nowMillis, config, zone, seed, doneUpTo, wake) as? Decision.Due)?.slot

    /** "13:00–18:00", local time. */
    fun describe(slot: Slot, zone: TimeZone): String = "${clock(slot.startMillis, zone)}–${clock(slot.endMillis, zone)}"

    /** "15:42", local time. */
    fun clock(timeMillis: Long, zone: TimeZone): String =
        SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = zone }.format(Date(timeMillis))

    private const val MINUTE_MS = 60_000L

    /** Spreads neighbouring slot keys over the seed's bits. */
    private const val MIX = -0x61c8864680b583ebL
}
