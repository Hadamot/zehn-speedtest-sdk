package tj.zehn.rmbt.ui.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tj.zehn.rmbt.ui.model.MeasurementState

class NotificationThrottleTest {

    private val throttle = NotificationThrottle(intervalMs = 2_000)

    private fun state(state: MeasurementState, progress: Int, speedBps: Long = 0) =
        MeasurementUiState(state = state, progress = progress, liveSpeedBps = speedBps)

    @Test
    fun `the first state is posted`() {
        assertTrue(throttle.shouldPost(state(MeasurementState.INIT, 0), nowMs = 0))
    }

    @Test
    fun `new progress waits for the interval`() {
        throttle.shouldPost(state(MeasurementState.DOWNLOAD, 10), nowMs = 0)
        assertFalse(throttle.shouldPost(state(MeasurementState.DOWNLOAD, 20), nowMs = 500))
        assertFalse(throttle.shouldPost(state(MeasurementState.DOWNLOAD, 30), nowMs = 1_999))
        assertTrue(throttle.shouldPost(state(MeasurementState.DOWNLOAD, 40), nowMs = 2_000))
        assertFalse(throttle.shouldPost(state(MeasurementState.DOWNLOAD, 50), nowMs = 3_000))
    }

    @Test
    fun `a new step is posted at once`() {
        throttle.shouldPost(state(MeasurementState.DOWNLOAD, 100), nowMs = 0)
        assertTrue(throttle.shouldPost(state(MeasurementState.UPLOAD, 0), nowMs = 10))
    }

    @Test
    fun `a speed change alone is not posted`() {
        throttle.shouldPost(state(MeasurementState.DOWNLOAD, 10, speedBps = 1_000), nowMs = 0)
        assertFalse(throttle.shouldPost(state(MeasurementState.DOWNLOAD, 10, speedBps = 9_000), nowMs = 5_000))
    }
}
