package tj.zehn.rmbt.ui.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tj.zehn.rmbt.ui.model.MeasurementState

class MeasurementPhasesTest {

    @Test
    fun `each of the four steps is a quarter of the whole test`() {
        assertEquals(0, MeasurementPhases.overallProgress(MeasurementState.IDLE, 0))
        assertEquals(12, MeasurementPhases.overallProgress(MeasurementState.INIT, 50))
        assertEquals(25, MeasurementPhases.overallProgress(MeasurementState.PING, 0))
        assertEquals(62, MeasurementPhases.overallProgress(MeasurementState.DOWNLOAD, 50))
        assertEquals(100, MeasurementPhases.overallProgress(MeasurementState.UPLOAD, 100))
    }

    @Test
    fun `a step's progress out of range is clamped`() {
        assertEquals(50, MeasurementPhases.overallProgress(MeasurementState.DOWNLOAD, -5))
        assertEquals(100, MeasurementPhases.overallProgress(MeasurementState.UPLOAD, 140))
    }

    @Test
    fun `no progress once the test has ended`() {
        assertNull(MeasurementPhases.overallProgress(MeasurementState.FINISH, 100))
        assertNull(MeasurementPhases.overallProgress(MeasurementState.ERROR, 0))
        assertNull(MeasurementPhases.overallProgress(MeasurementState.ABORTED, 30))
    }
}
