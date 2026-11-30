package tj.zehn.rmbt.ui.screen

import org.junit.Assert.assertEquals
import org.junit.Test

class MeasurementEndingTest {

    private val finished = MeasurementOutcome.Finished("test-1")
    private val failed = MeasurementOutcome.Failed(IllegalStateException("down"))

    @Test
    fun `an outcome the screen shows leaves no notification`() {
        assertEquals(Ending.REMOVE, notificationAfter(finished, shownOnScreen = true))
        assertEquals(Ending.REMOVE, notificationAfter(failed, shownOnScreen = true))
    }

    @Test
    fun `an outcome in the background stays in the notification`() {
        assertEquals(Ending.RESULT, notificationAfter(finished, shownOnScreen = false))
        assertEquals(Ending.ERROR, notificationAfter(failed, shownOnScreen = false))
    }

    @Test
    fun `a cancelled or unknown test leaves no notification`() {
        assertEquals(Ending.REMOVE, notificationAfter(MeasurementOutcome.Cancelled, shownOnScreen = false))
        assertEquals(Ending.REMOVE, notificationAfter(null, shownOnScreen = false))
    }
}
