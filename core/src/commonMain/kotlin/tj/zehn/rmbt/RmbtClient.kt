package tj.zehn.rmbt

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import tj.zehn.rmbt.control.ControlClient
import tj.zehn.rmbt.control.RadioSample
import tj.zehn.rmbt.control.ResultMapper
import tj.zehn.rmbt.measure.Clock
import tj.zehn.rmbt.measure.MonotonicClock
import tj.zehn.rmbt.measure.medianServerNanos
import tj.zehn.rmbt.run.MeasurementRunner
import tj.zehn.rmbt.transport.Connector
import tj.zehn.rmbt.transport.RoutingConnector
import tj.zehn.rmbt.transport.webSocketConnector
import tj.zehn.rmbt.transport.socketConnector
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.ExperimentalTime

/**
 * Runs RMBT speed tests. One test at a time: [cancel] stops the running one. [close] releases the HTTP client and
 * the sockets' selector when the client is no longer needed.
 */
@OptIn(ExperimentalAtomicApi::class)
class RmbtClient internal constructor(
    private val config: RmbtConfig,
    private val httpClient: HttpClient = defaultHttpClient(),
    private val connector: Connector = RoutingConnector(socketConnector(), webSocketConnector(httpClient)),
    private val clock: Clock = MonotonicClock(),
) : AutoCloseable {
    /**
     * The running test. Set by the test's coroutine (a background thread) and read by [cancel] from any thread,
     * e.g. Swift's or the UI's, hence atomic; cleared when the test ends.
     */
    private val active = AtomicReference<Job?>(null)

    /** Made on first use and closed with this client: `HttpClient.config` creates a client of its own. */
    private val lazyControl = lazy { ControlClient(config.controlUrl, httpClient, config.apiKey, config.clientInfo) }
    private val control by lazyControl

    constructor() : this(RmbtConfig())

    constructor(config: RmbtConfig) : this(config, defaultHttpClient())

    fun start(): Flow<RmbtEvent> = channelFlow {
        val job = currentCoroutineContext()[Job]
        active.store(job)
        try {
            send(RmbtEvent.Finished(execute { trySend(it) }))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            send(RmbtEvent.Failed(error))
        } finally {
            active.compareAndSet(job, null)
        }
    }
        // The test never runs on the collector's thread (e.g. Android's main thread, where network
        // calls are forbidden); events still arrive in the collector's context.
        .flowOn(Dispatchers.Default)
        .buffer(Channel.UNLIMITED)

    // @Throws: without it a failed test (any exception but CancellationException) terminates an iOS app
    // instead of reaching Swift as an Error.
    @Throws(Throwable::class)
    suspend fun run(): RmbtResult = run {}

    @Throws(Throwable::class)
    suspend fun run(onEvent: (RmbtEvent) -> Unit): RmbtResult = when (val last = start().onEach(onEvent).last()) {
        is RmbtEvent.Finished -> last.result
        is RmbtEvent.Failed -> throw last.error
        else -> error("measurement ended without result")
    }

    /**
     * The operator/ISP the Control Server resolves from this device's IP (`/ip`), e.g. "Tcell", or null when it
     * doesn't know it: the test's [RmbtEvent.Server.provider], before a test, e.g. for a start screen. iOS doesn't
     * tell apps the carrier name (since iOS 16.4). Uses [RmbtConfig.clientUuid] when set; registers no client.
     * Since 0.3.0.
     */
    @Throws(Throwable::class)
    suspend fun provider(): String? = withContext(Dispatchers.Default) { control.provider(config.clientUuid) }

    fun cancel() {
        active.load()?.cancel()
    }

    /** Stops a running test and closes the connector and the HTTP client (also ones passed in). */
    override fun close() {
        cancel()
        (connector as? AutoCloseable)?.close()
        if (lazyControl.isInitialized()) control.close()
        httpClient.close()
    }

    private suspend fun execute(onEvent: (RmbtEvent) -> Unit): RmbtResult {
        val clientUuid = config.clientUuid ?: control.register(null)
        val requested = nowMillis()
        val startFix = locate()
        val radio = mutableListOf<RadioSample>()
        sampleRadio(radio)
        val ticket = control.requestTest(
            clientUuid, config.threads, config.tag, requested, ResultMapper.testRequestLocation(startFix),
        ).parsed()
        if (ticket.serverName.isNotBlank() || ticket.provider != null) {
            onEvent(RmbtEvent.Server(ticket.serverName, ticket.provider))
        }
        if (ticket.waitSec > 0) delay(ticket.waitSec * 1_000L)
        val measurement = coroutineScope {
            // The cells over the test, every second; stopped (and done writing) before the last sample.
            val sampler = config.radio?.let {
                launch {
                    while (isActive && radio.size < RADIO_MAX_SAMPLES) {
                        delay(RADIO_SAMPLE_MS)
                        sampleRadio(radio)
                    }
                }
            }
            try {
                MeasurementRunner(connector, clock, onEvent).run(TestPlan.params(config, ticket))
            } finally {
                sampler?.cancelAndJoin()
            }
        }
        sampleRadio(radio)
        onEvent(RmbtEvent.Phase(TestPhase.SUBMIT))
        val result = ResultMapper.map(
            measurement, ticket, clientUuid, config.clientInfo, config.networkType, nowMillis(), config.tag,
            locations = listOfNotNull(startFix, locate()), requestedMillis = requested, radio = radio,
        )
        control.submitResult(result)
        return RmbtResult(
            testUuid = ticket.testUuid,
            openTestUuid = ticket.openTestUuid,
            clientUuid = clientUuid,
            downloadMbps = measurement.download.mbps,
            uploadMbps = measurement.upload.mbps,
            pingMs = measurement.pings.medianServerNanos() / 1e6,
            serverName = ticket.serverName,
            provider = ticket.provider,
        )
    }

    /** The host's latest fix; a failing source sends none rather than failing the test. */
    private fun locate(): RmbtLocation? = config.location?.let { source -> runCatching { source.current() }.getOrNull() }

    /** The host's cells now, added to [samples]; a failing source adds none rather than failing the test. */
    private fun sampleRadio(samples: MutableList<RadioSample>) {
        val source = config.radio ?: return
        runCatching { source.current() }.getOrNull()?.takeIf { it.cells.isNotEmpty() }?.let {
            samples += RadioSample(nowMillis(), it)
        }
    }

    @OptIn(ExperimentalTime::class)
    private fun nowMillis(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()
}

/**
 * The client for the Control Server and the WebSocket transport. Its WebSocket frame queues are bounded: ktor's
 * default is unlimited, so the upload, which writes as fast as it can for the whole test, queued gigabytes of
 * frames faster than the network sent them (iOS killed the app at its memory limit, ~17 GB on a Mac). With a
 * bound the writer waits for the network, which is what the upload measures.
 */
internal fun defaultHttpClient(): HttpClient = HttpClient {
    install(WebSockets) {
        channels {
            outgoing = bounded(WEBSOCKET_QUEUE_FRAMES)
            incoming = bounded(WEBSOCKET_QUEUE_FRAMES)
        }
    }
}

/** How often the cells are read while a test runs, and at most how many times. */
internal const val RADIO_SAMPLE_MS = 1_000L
internal const val RADIO_MAX_SAMPLES = 300

/** 32 KiB frames ([TestPlan]'s WebSocket chunk cap): at most 1 MiB queued per direction and connection. */
internal const val WEBSOCKET_QUEUE_FRAMES = 32
