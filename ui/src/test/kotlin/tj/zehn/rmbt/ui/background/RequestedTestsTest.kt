package tj.zehn.rmbt.ui.background

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RequestedTestsTest {

    private val now = 1_765_000_000_000L
    private val minute = 60_000L

    @Test
    fun `the first request tests`() {
        assertEquals(RequestedTests.Decision.Accepted, RequestedTests.check(now, "a", lastMillis = 0, lastId = null))
        assertEquals(RequestedTests.Decision.Accepted, RequestedTests.check(now, null, lastMillis = 0, lastId = null))
    }

    @Test
    fun `a request delivered twice tests once, whenever the copy comes`() {
        val last = now - 2 * 60 * minute

        assertEquals(RequestedTests.Decision.Duplicate, RequestedTests.check(now, "a", lastMillis = last, lastId = "a"))
    }

    @Test
    fun `requests test at most once every 15 minutes`() {
        val last = now - 14 * minute

        assertEquals(RequestedTests.Decision.TooSoon(last), RequestedTests.check(now, "b", lastMillis = last, lastId = "a"))
        assertEquals(RequestedTests.Decision.TooSoon(last), RequestedTests.check(now, null, lastMillis = last, lastId = null))
        assertEquals(
            RequestedTests.Decision.Accepted,
            RequestedTests.check(now, "b", lastMillis = now - 15 * minute, lastId = "a"),
        )
    }

    @Test
    fun `a clock set back holds no request back`() {
        assertEquals(
            RequestedTests.Decision.Accepted,
            RequestedTests.check(now, "b", lastMillis = now + 60 * minute, lastId = "a"),
        )
    }

    @Test
    fun `a blank id is no id, a long one is cut`() {
        assertNull(RequestedTests.idOf(null))
        assertNull(RequestedTests.idOf("  "))
        assertEquals("x1", RequestedTests.idOf(" x1 "))
        assertEquals(64, RequestedTests.idOf("y".repeat(100))?.length)
    }
}
