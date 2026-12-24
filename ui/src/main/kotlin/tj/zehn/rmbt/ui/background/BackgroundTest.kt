package tj.zehn.rmbt.ui.background

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import tj.zehn.rmbt.Platform
import tj.zehn.rmbt.RmbtConfig
import tj.zehn.rmbt.RmbtLocation
import tj.zehn.rmbt.RmbtRadio
import tj.zehn.rmbt.RmbtRadioSource
import tj.zehn.rmbt.RmbtResult
import tj.zehn.rmbt.control.ClientInfo
import tj.zehn.rmbt.ui.RmbtUi
import tj.zehn.rmbt.ui.RmbtUiConfig
import tj.zehn.rmbt.ui.data.NetworkState
import tj.zehn.rmbt.ui.data.TestLocation
import tj.zehn.rmbt.ui.data.TestRecordSink
import tj.zehn.rmbt.ui.model.GeoPoint
import tj.zehn.rmbt.ui.model.NetworkKind
import tj.zehn.rmbt.ui.model.TestRecord
import java.util.concurrent.atomic.AtomicReference

/** How a background test ended. */
internal sealed interface BackgroundOutcome {
    data class Finished(val result: RmbtResult) : BackgroundOutcome
    data class Failed(val error: Throwable) : BackgroundOutcome

    /** Not run, or stopped by a test the user started. */
    data class Skipped(val reason: String) : BackgroundOutcome
}

/**
 * One background test, with the host's [tj.zehn.rmbt.ui.RmbtUiConfig] and the client UUID of the SDK's screens, so
 * the server sees one client. Run by [BackgroundTestWorker]; the real dependencies come from there, tests pass fakes.
 *
 * @param markRun records that the test of the current part of the hours starts ([BackgroundSettings.doneUpTo]); a
 *   failed test counts too, so a failing server is tried again in the next part, not on every check.
 * @param foregroundRunning whether the user is running a test on the SDK's screens.
 * @param locationAllowed whether the app may get the location in the background
 *   ([tj.zehn.rmbt.ui.data.FusedLocationSource.allowedInBackground]); without it no test starts and the part of the
 *   hours stays untested, so a later check in it tests once the permission is given.
 * @param runTest runs a test, [tj.zehn.rmbt.RmbtClient.run] by default.
 * @param locate the device location or null, looked up next to the test; null without the background location
 *   permission. Sent with the test ([tj.zehn.rmbt.ui.RmbtUiConfig.sendLocation]), kept with
 *   [RmbtBackgroundConfig.keepInHistory].
 * @param radio the mobile cells, read by the core while the test runs; sent as the location is.
 * @param log the steps, for [BackgroundLog]; the outcome is the caller's to log.
 */
internal class BackgroundTest(
    private val store: TestRecordSink,
    private val markRun: () -> Unit,
    private val network: suspend () -> NetworkState,
    private val foregroundRunning: suspend () -> Boolean,
    private val locationAllowed: () -> Boolean = { true },
    private val runTest: suspend (RmbtConfig) -> RmbtResult,
    private val locate: suspend () -> RmbtLocation? = { null },
    private val radio: RmbtRadioSource? = null,
    private val clientInfo: () -> ClientInfo = { Platform.clientInfo },
    private val now: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
) {

    suspend fun run(config: RmbtBackgroundConfig): BackgroundOutcome {
        if (foregroundRunning()) return BackgroundOutcome.Skipped("a test of the screens is running")
        if (!locationAllowed()) return BackgroundOutcome.Skipped(NO_LOCATION_PERMISSION)
        val network = network()
        if (!network.connected) return BackgroundOutcome.Skipped("offline")
        val ui = RmbtUi.config
        val started = now()
        markRun()
        // Looked up only when something takes it; cancelled with the test, it never holds the job back.
        val wanted = ui.sendLocation || config.keepInHistory
        return coroutineScope {
            val location = TestLocation(this, if (wanted) locate else { -> null })
            try {
                test(config, ui, network, started, location)
            } finally {
                location.cancel()
            }
        }
    }

    private suspend fun test(
        config: RmbtBackgroundConfig,
        ui: RmbtUiConfig,
        network: NetworkState,
        started: Long,
        location: TestLocation,
    ): BackgroundOutcome {
        // What the core read last, for the log: whether the test went with cells.
        val cells = AtomicReference<RmbtRadio?>(null)
        val radio = radio?.takeIf { ui.sendLocation && network.kind == NetworkKind.CELLULAR }?.let { source ->
            RmbtRadioSource { source.current()?.also(cells::set) }
        }
        val settings = RmbtConfig(
            controlUrl = ui.controlUrl,
            apiKey = ui.apiKey,
            clientUuid = store.clientUuid(),
            tag = config.tag ?: backgroundTag(ui.tag),
            networkType = network.rmbtNetworkType,
            clientInfo = clientInfo(),
            location = location.source.takeIf { ui.sendLocation },
            radio = radio,
        )
        log(
            "Test starts: ${network.kind ?: "unknown network"}${network.technology?.let { " $it" }.orEmpty()}, " +
                "server ${settings.controlUrl}, tag ${settings.tag}, client ${settings.clientUuid ?: "new"}, " +
                "language ${settings.clientInfo.language}"
        )
        val result = try {
            // A wake-up's run and the hourly check may meet in one part of the hours: one test is enough.
            BackgroundRuns.exclusive { runTest(settings) } ?: return BackgroundOutcome.Skipped("another background test is running")
        } catch (cancelled: CancellationException) {
            // The worker was stopped: pass it on. Otherwise a test the user started stopped this one.
            if (!currentCoroutineContext().isActive) throw cancelled
            return BackgroundOutcome.Skipped("stopped by a test of the screens")
        } catch (e: Exception) {
            return BackgroundOutcome.Failed(e)
        }
        store.saveClientUuid(result.clientUuid)
        if (ui.sendLocation) {
            log(if (location.source.current() != null) "Location sent with the test" else "No location to send")
        }
        if (radio != null) {
            // Counts only: the cell's identity is a location too, kept out of the log.
            log(
                cells.get()?.cells?.let { all ->
                    val serving = all.count { it.registered }
                    "Cells sent with the test: $serving serving, ${all.size - serving} neighbouring"
                } ?: "No cells to send: no ACCESS_FINE_LOCATION (and ACCESS_BACKGROUND_LOCATION) or the location is off"
            )
        }
        if (config.keepInHistory) {
            val point = location.await(LOCATION_WAIT_MS)?.let(GeoPoint::of)
            store.add(TestRecord.of(result, network, timeMillis = started, location = point))
        }
        return BackgroundOutcome.Finished(result)
    }

    companion object {
        /** The host's tag with "-background", so the server tells background tests from the user's. */
        fun backgroundTag(hostTag: String?): String = hostTag?.let { "$it-background" } ?: "background"

        private const val LOCATION_WAIT_MS = 3_000L

        const val NO_LOCATION_PERMISSION = "no permission to get the location in the background"
    }
}

/**
 * The running background test of this process, if any: one at a time, and a test the user starts can stop it. Two
 * tests at once would share the connection and both measure less.
 */
internal object BackgroundRuns {

    private val running = AtomicReference<Job?>(null)

    /** Stops the running background test, if any. */
    fun cancel() {
        running.get()?.cancel()
    }

    /**
     * Runs [block] as the background test, or returns null at once while another one runs. Throws
     * [CancellationException] when [cancel] stops it.
     */
    suspend fun <T : Any> exclusive(block: suspend () -> T): T? = coroutineScope {
        val test = async(start = CoroutineStart.LAZY) { block() }
        if (!running.compareAndSet(null, test)) {
            // Never started, but the scope would wait for it.
            test.cancel()
            return@coroutineScope null
        }
        try {
            test.await()
        } finally {
            running.compareAndSet(test, null)
        }
    }
}
