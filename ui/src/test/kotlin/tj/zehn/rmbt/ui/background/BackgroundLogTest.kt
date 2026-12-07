package tj.zehn.rmbt.ui.background

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.Calendar

class BackgroundLogTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val mirrored = mutableListOf<String>()

    // 15:42:10 in the default zone, the one the lines are written in.
    private var now = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.DECEMBER, 7, 15, 42, 10)
    }.timeInMillis

    private fun newLog() = BackgroundLog(
        file = folder.root.resolve("logs/rmbt_background.log"),
        now = { now },
        logcat = { warning, message, _ -> mirrored += "${if (warning) "W" else "I"} $message" },
    )

    @Test
    fun `one line per event with the time and the level, oldest first`() {
        val log = newLog()

        log.info("Check: 08:00–13:00 tests at 11:05")
        now += 60_000
        log.warn("Test failed", IOException("unreachable"))

        assertEquals(
            listOf(
                "2026-12-07 15:42:10 I Check: 08:00–13:00 tests at 11:05",
                "2026-12-07 15:43:10 W Test failed: java.io.IOException: unreachable",
            ),
            log.lines(),
        )
        assertEquals(listOf("I Check: 08:00–13:00 tests at 11:05", "W Test failed"), mirrored)
    }

    @Test
    fun `kept across instances, as a new process reads it`() {
        newLog().info("Enabled")

        assertEquals(1, newLog().lines().size)
    }

    @Test
    fun `keeps about the last 500 lines`() {
        val log = newLog()

        repeat(BackgroundLog.MAX_LINES + 120) { log.info("line $it") }

        val lines = log.lines()
        assertTrue(lines.size in BackgroundLog.MAX_LINES..BackgroundLog.MAX_LINES + 50)
        assertTrue(lines.last().endsWith("line ${BackgroundLog.MAX_LINES + 119}"))
    }

    @Test
    fun `a line break in a message keeps it on one line`() {
        val log = newLog()

        log.warn("Test failed", IllegalStateException("first\nsecond"))

        assertEquals(1, log.lines().size)
    }

    @Test
    fun `cleared`() {
        val log = newLog()
        log.info("Enabled")

        log.clear()

        assertEquals(emptyList<String>(), log.lines())
    }
}
