package tj.zehn.rmbt.ui.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import tj.zehn.rmbt.RmbtLocation
import tj.zehn.rmbt.RmbtLocationSource
import java.util.concurrent.atomic.AtomicReference

/**
 * One location lookup next to a test, started in [scope] at once: the core reads the fix through [source] as soon
 * as there is one (from its own thread), the history waits for it a little ([await]). Any failure is no fix.
 */
internal class TestLocation(scope: CoroutineScope, locate: suspend () -> RmbtLocation?) {

    private val latest = AtomicReference<RmbtLocation?>(null)

    private val lookup: Deferred<RmbtLocation?> = scope.async {
        try {
            locate()?.also(latest::set)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** For [tj.zehn.rmbt.RmbtConfig.location]: the fix once there is one, null until then. */
    val source = RmbtLocationSource { latest.get() }

    /** The fix, waiting at most [timeoutMs] for the lookup to end. */
    suspend fun await(timeoutMs: Long): RmbtLocation? = withTimeoutOrNull(timeoutMs) { lookup.await() }

    fun cancel() = lookup.cancel()
}
