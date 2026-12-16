package tj.zehn.rmbt.ui.screen

import android.app.job.JobParameters
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JobStopTest {

    @Test
    fun `the user stopping the job in the background stops the test`() {
        assertTrue(stopCancelsTest(JobParameters.STOP_REASON_USER, screenVisible = false))
    }

    @Test
    fun `a user stop while the test screen is open leaves the test running`() {
        // HyperOS stops the job after ~10 s with STOP_REASON_USER while the user watches the test.
        assertFalse(stopCancelsTest(JobParameters.STOP_REASON_USER, screenVisible = true))
    }

    @Test
    fun `a stop by the system leaves the test running`() {
        listOf(
            JobParameters.STOP_REASON_CANCELLED_BY_APP,
            JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY,
            JobParameters.STOP_REASON_TIMEOUT,
            JobParameters.STOP_REASON_SYSTEM_PROCESSING,
            STOP_REASON_NONE,
        ).forEach { reason ->
            assertFalse(stopCancelsTest(reason, screenVisible = false))
            assertFalse(stopCancelsTest(reason, screenVisible = true))
        }
    }
}
