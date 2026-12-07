package tj.zehn.rmbt.ui.screen

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import tj.zehn.rmbt.Platform
import tj.zehn.rmbt.RmbtClient
import tj.zehn.rmbt.RmbtConfig
import tj.zehn.rmbt.RmbtEvent
import tj.zehn.rmbt.RmbtResult
import tj.zehn.rmbt.TestPhase
import tj.zehn.rmbt.control.ClientInfo
import tj.zehn.rmbt.ui.RmbtUi
import tj.zehn.rmbt.ui.data.FusedLocationSource
import tj.zehn.rmbt.ui.data.HistoryStore
import tj.zehn.rmbt.ui.data.NetworkMonitor
import tj.zehn.rmbt.ui.data.NetworkState
import tj.zehn.rmbt.ui.data.TestRecordSink
import tj.zehn.rmbt.ui.model.GeoPoint
import tj.zehn.rmbt.ui.model.MeasurementState
import tj.zehn.rmbt.ui.model.NetworkKind
import tj.zehn.rmbt.ui.model.TestRecord
import tj.zehn.rmbt.ui.view.SpeedPoint
import java.util.Locale
import java.util.TimeZone
import kotlin.math.exp
import kotlin.math.roundToInt

/** What the test screen shows. Speeds in bit/s, ping in ns, as the copied views expect. */
internal data class MeasurementUiState(
    val network: NetworkState = NetworkState.OFFLINE,
    val state: MeasurementState = MeasurementState.IDLE,
    /** Progress of the current step, 0..100. */
    val progress: Int = 0,
    /** Live speed of the running download or upload. */
    val liveSpeedBps: Long = 0,
    val downloadBps: Long = 0,
    val uploadBps: Long = 0,
    /** The median ping so far: updated after each ping, final once the pings are done. */
    val pingNanos: Long = 0,
    /** The measurement server, once the Control Server has picked it. */
    val serverName: String? = null,
    /** The operator/ISP the Control Server resolved from the client's IP, once it has answered; null when unknown. */
    val provider: String? = null,
    /** Live speed points of the running download or upload, for the chart. */
    val chart: List<SpeedPoint> = emptyList(),
)

/** How the test ended; kept until the screen has reacted, so a recreated screen still sees it. */
internal sealed interface MeasurementOutcome {
    data class Finished(val testUuid: String) : MeasurementOutcome
    data class Failed(val error: Throwable) : MeasurementOutcome

    /** Stopped by the user, on the test screen or in the notification. */
    data object Cancelled : MeasurementOutcome
}

/**
 * Runs one test, started on creation, in [scope]. Not tied to a screen: [MeasurementSession] keeps it for the
 * process and [MeasurementJobService] keeps the process running, so the test goes on while the app is in the
 * background; the test screen only shows it. The real dependencies come from [create] ([RmbtClient], the device
 * history, the current network); tests pass fakes.
 *
 * @param scope where the test runs; the main thread, as the state is read there.
 * @param startTest starts the test with the given settings, [RmbtClient.start] by default.
 * @param locate the device location, or null when it is not available; asked once, while the test runs.
 * @param clientInfo what the test tells the Control Server about the app, read when the test starts: the
 *   language the screens are in now, so the server's texts follow a language picked while the app runs.
 * @param elapsedRealtime monotonic clock for the progress by time, in ms.
 * @param now wall clock for the stored test time, in ms.
 */
internal class MeasurementController internal constructor(
    private val scope: CoroutineScope,
    private val store: TestRecordSink,
    private val startNetwork: NetworkState,
    private val startTest: (RmbtConfig) -> Flow<RmbtEvent>,
    private val locate: suspend () -> GeoPoint? = { null },
    private val clientInfo: () -> ClientInfo = { Platform.clientInfo },
    private val elapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
    private val now: () -> Long = System::currentTimeMillis,
) {

    private val _uiState = MutableStateFlow(MeasurementUiState(network = startNetwork))
    val uiState: StateFlow<MeasurementUiState> = _uiState.asStateFlow()

    private val _outcome = MutableStateFlow<MeasurementOutcome?>(null)
    val outcome: StateFlow<MeasurementOutcome?> = _outcome.asStateFlow()

    private var test: Job? = null

    /** Looked up next to the test, so it is usually there when the test ends; null on any failure. */
    private val location: Deferred<GeoPoint?> = scope.async {
        try {
            locate()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
    private var ticker: Job? = null

    init {
        test = scope.launch { run() }
    }

    /** True until the test has an [outcome]. */
    val isRunning: Boolean get() = _outcome.value == null

    /** Stops the running test; a test that already finished or failed keeps its outcome. */
    fun cancel() {
        if (!isRunning) return
        ticker?.cancel()
        location.cancel()
        test?.cancel()
        _uiState.update { it.copy(state = MeasurementState.ABORTED) }
        _outcome.value = MeasurementOutcome.Cancelled
    }

    private suspend fun run() {
        val ui = RmbtUi.config
        val config = RmbtConfig(
            controlUrl = ui.controlUrl,
            apiKey = ui.apiKey,
            clientUuid = store.clientUuid(),
            tag = ui.tag,
            networkType = startNetwork.rmbtNetworkType,
            clientInfo = clientInfo(),
        )
        enter(MeasurementState.INIT)
        startTest(config).collect { event ->
            when (event) {
                is RmbtEvent.Phase -> onPhase(event.phase)
                is RmbtEvent.Server -> _uiState.update {
                    it.copy(serverName = event.name.takeIf(String::isNotBlank), provider = event.provider)
                }
                is RmbtEvent.Ping -> onPing(event)
                is RmbtEvent.Progress -> onProgress(event)
                is RmbtEvent.Finished -> onFinished(event.result)
                is RmbtEvent.Failed -> {
                    ticker?.cancel()
                    _uiState.update { it.copy(state = MeasurementState.ERROR) }
                    _outcome.value = MeasurementOutcome.Failed(event.error)
                }
            }
        }
    }

    private fun onPhase(phase: TestPhase) {
        val state = MeasurementState.of(phase)
        when (phase) {
            // Connecting has steps of its own: each one reached raises the progress.
            TestPhase.INIT -> if (_uiState.value.state == MeasurementState.INIT) connecting(OPENING_CONNECTIONS)
            TestPhase.DOWN_PRETEST -> if (_uiState.value.state == MeasurementState.INIT) connecting(PRETEST)
            // The last download value stays as the download result until the test ends.
            TestPhase.UP_PRETEST -> _uiState.update { it.copy(downloadBps = it.liveSpeedBps) }
            TestPhase.SUBMIT -> _uiState.update { it.copy(progress = 100, uploadBps = it.liveSpeedBps) }
            else -> Unit
        }
        if (state != _uiState.value.state) enter(state)
    }

    private fun enter(state: MeasurementState) {
        ticker?.cancel()
        _uiState.update { it.copy(state = state, progress = 0, liveSpeedBps = 0, chart = emptyList()) }
        if (state == MeasurementState.INIT) connecting(REQUESTING_TICKET)
    }

    /**
     * Connecting reports no progress of its own, only the steps it reaches: asking the Control Server, opening
     * the connections, the pretest. Each step starts at its [ConnectingStep.from]; in between, the progress
     * creeps toward the next step's start by time and never reaches it, so it moves without running ahead.
     */
    private fun connecting(step: ConnectingStep) {
        ticker?.cancel()
        _uiState.update { it.copy(progress = maxOf(it.progress, step.from)) }
        val start = elapsedRealtime()
        ticker = scope.launch {
            while (isActive) {
                val elapsed = elapsedRealtime() - start
                val progress = step.progressAfter(elapsed)
                _uiState.update {
                    if (it.state == MeasurementState.INIT) it.copy(progress = maxOf(it.progress, progress)) else it
                }
                delay(TICK_MS)
            }
        }
    }

    /** The pings have their own progress: each ping done, with the median so far as the ping value. */
    private fun onPing(event: RmbtEvent.Ping) {
        _uiState.update {
            if (it.state != MeasurementState.PING) {
                it
            } else {
                it.copy(
                    progress = (event.fraction * 100).roundToInt().coerceIn(0, 100),
                    pingNanos = (event.medianMs * 1_000_000).toLong(),
                )
            }
        }
    }

    private fun onProgress(event: RmbtEvent.Progress) {
        val state = MeasurementState.of(event.phase)
        val progress = (event.fraction * 100).roundToInt().coerceIn(0, 100)
        val speed = (event.mbps * 1_000_000).toLong()
        _uiState.update {
            if (it.state != state) {
                it
            } else {
                it.copy(progress = progress, liveSpeedBps = speed, chart = it.chart + SpeedPoint(progress, speed))
            }
        }
    }

    private suspend fun onFinished(result: RmbtResult) {
        ticker?.cancel()
        // The test takes far longer than a fix; a missing one never holds the result back for long.
        val point = withTimeoutOrNull(LOCATION_WAIT_MS) { location.await() }
        store.saveClientUuid(result.clientUuid)
        store.add(
            TestRecord(
                testUuid = result.testUuid,
                openTestUuid = result.openTestUuid,
                timeMillis = now(),
                timezone = TimeZone.getDefault().id,
                downloadMbps = result.downloadMbps,
                uploadMbps = result.uploadMbps,
                pingMs = result.pingMs,
                serverName = result.serverName,
                network = startNetwork.kind ?: NetworkKind.OTHER,
                // The Wi-Fi name needs the location permission and the operator name a SIM: without them the
                // network is named by the operator/ISP the Control Server resolved from the client's IP.
                networkName = startNetwork.name ?: result.provider,
                signalLevel = startNetwork.signalLevel,
                location = point,
                technology = startNetwork.technology,
            )
        )
        _uiState.update {
            it.copy(
                state = MeasurementState.FINISH,
                progress = 100,
                downloadBps = (result.downloadMbps * 1_000_000).toLong(),
                uploadBps = (result.uploadMbps * 1_000_000).toLong(),
                pingNanos = (result.pingMs * 1_000_000).toLong(),
            )
        }
        _outcome.value = MeasurementOutcome.Finished(result.testUuid)
    }

    companion object {
        /** A test with the real dependencies: [RmbtClient], the device history and the network at the start. */
        fun create(context: Context, scope: CoroutineScope): MeasurementController {
            val app = context.applicationContext
            // Read now: the controller outlives the screen, so it keeps no reference to it.
            val language = screenLanguage(context)
            return MeasurementController(
                scope = scope,
                store = HistoryStore.get(app),
                startNetwork = NetworkMonitor(app).current(),
                startTest = { config ->
                    // A client per test, closed with it: it owns sockets' threads and an HTTP client.
                    val client = RmbtClient(config)
                    client.start().onCompletion { client.close() }
                },
                locate = FusedLocationSource(app)::current,
                clientInfo = { Platform.clientInfo.copy(language = language) },
            )
        }

        /**
         * The language of the screen that starts the test (an SDK screen with the host's
         * [tj.zehn.rmbt.ui.RmbtUiConfig.wrapContext] applied, or the host's activity), so an app that switches its
         * language itself sends that one, not the system's.
         */
        private fun screenLanguage(context: Context): String =
            context.resources.configuration.locales[0]?.language?.takeIf(String::isNotEmpty)
                ?: Locale.getDefault().language

        private const val TICK_MS = 100L
        private const val LOCATION_WAIT_MS = 3_000L

        /** The steps of connecting and the progress, 0..100, each one starts at. */
        internal val REQUESTING_TICKET = ConnectingStep(from = 0, until = 30)
        internal val OPENING_CONNECTIONS = ConnectingStep(from = 30, until = 50)
        internal val PRETEST = ConnectingStep(from = 50, until = 100)
    }
}

/**
 * A step of connecting, from [from] up to (not including) [until], the next step's start. The progress after
 * `t` ms in the step is `from + (until - from)(1 - e^(-t / 1 s))`: two thirds of the way after a second.
 */
internal data class ConnectingStep(val from: Int, val until: Int) {
    fun progressAfter(elapsedMs: Long): Int {
        val share = 1 - exp(-elapsedMs.coerceAtLeast(0) / CREEP_MS)
        return (from + (until - from) * share).toInt().coerceAtMost(until - 1)
    }

    private companion object {
        const val CREEP_MS = 1_000.0
    }
}
