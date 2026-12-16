package tj.zehn.rmbt.ui.background

/**
 * Tests the server asks for with a push ([RmbtBackground.MESSAGE_TEST]), apart from the schedule: at once, in any
 * hour, without using up the current part of the hours. A request delivered twice (same id) tests once, and requests
 * test at most once every [MIN_INTERVAL_MS], so a server sending too many doesn't drain the battery or the data plan.
 */
internal object RequestedTests {

    /** The least time between two requested tests. */
    const val MIN_INTERVAL_MS = 15 * 60 * 1000L

    /** What a request decides, see [check]. */
    sealed interface Decision {
        data object Accepted : Decision
        data object Duplicate : Decision
        data class TooSoon(val lastMillis: Long) : Decision
    }

    /**
     * Whether a request with [id] (null without one) tests, given the last accepted request: at [lastMillis] (0 before
     * the first) with [lastId].
     */
    fun check(nowMillis: Long, id: String?, lastMillis: Long, lastId: String?): Decision {
        if (id != null && id == lastId) return Decision.Duplicate
        // A clock set back accepts: a request is never held back for longer than the interval.
        if (lastMillis != 0L && nowMillis >= lastMillis && nowMillis - lastMillis < MIN_INTERVAL_MS) {
            return Decision.TooSoon(lastMillis)
        }
        return Decision.Accepted
    }

    /** A request's id, null when blank. */
    fun idOf(raw: String?): String? = raw?.trim()?.takeIf(String::isNotEmpty)?.take(MAX_ID_LENGTH)

    private const val MAX_ID_LENGTH = 64
}
