package tj.zehn.rmbt.ui.screen

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tj.zehn.rmbt.RmbtConfig
import tj.zehn.rmbt.RmbtEvent
import tj.zehn.rmbt.RmbtLocation
import tj.zehn.rmbt.RmbtResult
import tj.zehn.rmbt.TestPhase
import tj.zehn.rmbt.control.ClientInfo
import tj.zehn.rmbt.ui.RmbtUi
import tj.zehn.rmbt.ui.RmbtUiConfig
import tj.zehn.rmbt.ui.data.NetworkState
import tj.zehn.rmbt.ui.data.TestRecordSink
import tj.zehn.rmbt.ui.model.GeoPoint
import tj.zehn.rmbt.ui.model.MeasurementState
import tj.zehn.rmbt.ui.model.NetworkKind
import tj.zehn.rmbt.ui.model.TestRecord

@OptIn(ExperimentalCoroutinesApi::class)
class MeasurementControllerTest {

    private val events = Channel<RmbtEvent>(Channel.UNLIMITED)
    private val store = FakeStore(clientUuid = "client-1")
    private val wifi = NetworkState(connected = true, kind = NetworkKind.WIFI, name = "Home", signalLevel = 3)
    private var startedWith: RmbtConfig? = null

    @Before
    fun setUp() {
        RmbtUi.configure(RmbtUiConfig(controlUrl = "https://control.example", apiKey = "key", tag = "probe"))
    }

    @After
    fun tearDown() {
        RmbtUi.configure(RmbtUiConfig())
    }

    @Test
    fun `starts the test with the host settings, the stored client and the network`() = runTest {
        val controller = newController()
        runCurrent()

        val config = startedWith!!
        assertEquals("https://control.example", config.controlUrl)
        assertEquals("key", config.apiKey)
        assertEquals("probe", config.tag)
        assertEquals("client-1", config.clientUuid)
        assertEquals(99, config.networkType)
        controller.cancel()
    }

    @Test
    fun `connecting moves toward the next step by time and never reaches it`() = runTest {
        val controller = newController()
        runCurrent()
        assertEquals(MeasurementState.INIT, controller.uiState.value.state)
        assertEquals(wifi, controller.uiState.value.network)
        assertEquals(0, controller.uiState.value.progress)

        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(18, controller.uiState.value.progress) // 30 * (1 - 1/e)

        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(29, controller.uiState.value.progress)
        controller.cancel()
    }

    @Test
    fun `each step of connecting the core reaches raises the progress`() = runTest {
        val controller = newController()
        runCurrent()

        send(RmbtEvent.Phase(TestPhase.INIT))
        assertEquals(30, controller.uiState.value.progress)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(49, controller.uiState.value.progress)

        send(RmbtEvent.Phase(TestPhase.DOWN_PRETEST))
        assertEquals(50, controller.uiState.value.progress)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(99, controller.uiState.value.progress)
        assertEquals(MeasurementState.INIT, controller.uiState.value.state)
        controller.cancel()
    }

    @Test
    fun `the server is shown once the core reports it`() = runTest {
        val controller = newController()
        runCurrent()
        assertNull(controller.uiState.value.serverName)

        send(RmbtEvent.Server("Tojiktelecom (Dushanbe)"))

        assertEquals("Tojiktelecom (Dushanbe)", controller.uiState.value.serverName)
        controller.cancel()
    }

    @Test
    fun `the operator the server resolved is shown with the server`() = runTest {
        val controller = newController()
        runCurrent()
        assertNull(controller.uiState.value.provider)

        send(RmbtEvent.Server("", provider = "Tcell"))

        assertNull(controller.uiState.value.serverName)
        assertEquals("Tcell", controller.uiState.value.provider)
        controller.cancel()
    }

    @Test
    fun `a network without its own name is stored with the operator the server resolved`() = runTest {
        newController(network = wifi.copy(name = null))
        runCurrent()

        send(RmbtEvent.Finished(RESULT.copy(provider = "Tcell")))

        assertEquals("Tcell", store.records.single().networkName)
    }

    @Test
    fun `the test sends the language read when it starts`() = runTest {
        val controller = newController(clientInfo = { ClientInfo(language = "tg") })
        runCurrent()

        assertEquals("tg", startedWith!!.clientInfo.language)
        controller.cancel()
    }

    @Test
    fun `each ping moves the progress and shows the median so far`() = runTest {
        val controller = newController()
        runCurrent()
        send(RmbtEvent.Phase(TestPhase.PING))
        assertEquals(0, controller.uiState.value.progress)

        send(RmbtEvent.Ping(fraction = 0.25, medianMs = 12.5))
        assertEquals(25, controller.uiState.value.progress)
        assertEquals(12_500_000L, controller.uiState.value.pingNanos)

        // No progress by time any more: only the pings move it.
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(25, controller.uiState.value.progress)

        send(RmbtEvent.Ping(fraction = 1.0, medianMs = 11.0))
        assertEquals(100, controller.uiState.value.progress)
        assertEquals(11_000_000L, controller.uiState.value.pingNanos)

        // The ping stays during the download.
        send(RmbtEvent.Phase(TestPhase.DOWNLOAD))
        assertEquals(11_000_000L, controller.uiState.value.pingNanos)
        assertEquals(0, controller.uiState.value.progress)
        controller.cancel()
    }

    @Test
    fun `each new step starts from zero`() = runTest {
        val controller = newController()
        runCurrent()
        advanceTimeBy(2_000)

        send(RmbtEvent.Phase(TestPhase.PING))

        assertEquals(MeasurementState.PING, controller.uiState.value.state)
        assertEquals(0, controller.uiState.value.progress)
        controller.cancel()
    }

    @Test
    fun `download progress moves the curve and the chart, a stale step is ignored`() = runTest {
        val controller = newController()
        runCurrent()
        send(RmbtEvent.Phase(TestPhase.DOWNLOAD))

        send(RmbtEvent.Progress(TestPhase.DOWNLOAD, fraction = 0.25, mbps = 40.0))
        send(RmbtEvent.Progress(TestPhase.DOWNLOAD, fraction = 0.5, mbps = 50.0))
        send(RmbtEvent.Progress(TestPhase.UPLOAD, fraction = 0.9, mbps = 1.0))

        val state = controller.uiState.value
        assertEquals(MeasurementState.DOWNLOAD, state.state)
        assertEquals(50, state.progress)
        assertEquals(50_000_000L, state.liveSpeedBps)
        assertEquals(listOf(25 to 40_000_000L, 50 to 50_000_000L), state.chart.map { it.progress to it.value })
        controller.cancel()
    }

    @Test
    fun `the last download speed stays as the download result during the upload`() = runTest {
        val controller = newController()
        runCurrent()
        send(RmbtEvent.Phase(TestPhase.DOWNLOAD))
        send(RmbtEvent.Progress(TestPhase.DOWNLOAD, fraction = 1.0, mbps = 48.0))

        send(RmbtEvent.Phase(TestPhase.UP_PRETEST))

        val state = controller.uiState.value
        assertEquals(MeasurementState.UPLOAD, state.state)
        assertEquals(48_000_000L, state.downloadBps)
        assertEquals(0L, state.liveSpeedBps)
        assertTrue(state.chart.isEmpty())
        controller.cancel()
    }

    @Test
    fun `a finished test is stored and opens the result`() = runTest {
        val controller = newController()
        runCurrent()

        send(RmbtEvent.Finished(RESULT.copy(provider = "Tcell")))

        assertEquals(MeasurementOutcome.Finished("test-1"), controller.outcome.value)
        val state = controller.uiState.value
        assertEquals(MeasurementState.FINISH, state.state)
        assertEquals(100, state.progress)
        assertEquals(45_200_000L, state.downloadBps)
        assertEquals(12_100_000L, state.uploadBps)
        assertEquals(18_000_000L, state.pingNanos)

        assertEquals("client-2", store.clientUuid)
        val record = store.records.single()
        assertEquals("test-1", record.testUuid)
        assertEquals("open-1", record.openTestUuid)
        assertEquals(NOW, record.timeMillis)
        assertEquals(45.2, record.downloadMbps, 0.0)
        assertEquals(12.1, record.uploadMbps, 0.0)
        assertEquals(18.0, record.pingMs, 0.0)
        assertEquals("Dushanbe", record.serverName)
        assertEquals(NetworkKind.WIFI, record.network)
        assertEquals("Home", record.networkName)
        assertEquals(3, record.signalLevel)
    }

    @Test
    fun `the location found during the test is stored with it`() = runTest {
        newController(locate = { FIX })
        runCurrent()

        send(RmbtEvent.Finished(RESULT))

        assertEquals(GeoPoint(latitude = 38.5598, longitude = 68.787, accuracyMeters = 12f), store.records.single().location)
    }

    @Test
    fun `the core gets the location once it is found`() = runTest {
        val fix = CompletableDeferred<RmbtLocation>()
        newController(locate = { fix.await() })
        runCurrent()
        val source = startedWith!!.location!!

        assertNull(source.current())
        fix.complete(FIX)
        runCurrent()

        assertEquals(FIX, source.current())
    }

    @Test
    fun `no location goes to the core when the host turned it off`() = runTest {
        RmbtUi.configure(RmbtUiConfig(sendLocation = false))
        newController(locate = { FIX })
        runCurrent()

        send(RmbtEvent.Finished(RESULT))

        assertNull(startedWith!!.location)
        // The history still has it: it stays on the device.
        assertEquals(38.5598, store.records.single().location!!.latitude, 0.0)
    }

    @Test
    fun `a location that never comes holds the result back only briefly`() = runTest {
        val controller = newController(locate = { awaitCancellation() })
        runCurrent()

        send(RmbtEvent.Finished(RESULT))
        assertTrue(store.records.isEmpty())

        advanceTimeBy(3_001)
        runCurrent()

        assertNull(store.records.single().location)
        assertEquals(MeasurementOutcome.Finished("test-1"), controller.outcome.value)
    }

    @Test
    fun `a failing location lookup stores the test without a point`() = runTest {
        val controller = newController(locate = { error("no play services") })
        runCurrent()

        send(RmbtEvent.Finished(RESULT))

        assertNull(store.records.single().location)
        assertEquals(MeasurementOutcome.Finished("test-1"), controller.outcome.value)
    }

    @Test
    fun `a failed test reports the error and stores nothing`() = runTest {
        val controller = newController()
        runCurrent()
        val error = IllegalStateException("control server unreachable")

        send(RmbtEvent.Failed(error))

        assertEquals(MeasurementState.ERROR, controller.uiState.value.state)
        assertSame(error, (controller.outcome.value as MeasurementOutcome.Failed).error)
        assertTrue(store.records.isEmpty())
        assertEquals("client-1", store.clientUuid)
    }

    @Test
    fun `runs until it has an outcome`() = runTest {
        val controller = newController()
        runCurrent()
        assertTrue(controller.isRunning)
        assertNull(controller.outcome.value)

        send(RmbtEvent.Finished(RESULT))

        assertFalse(controller.isRunning)
    }

    @Test
    fun `cancel stops the test and ignores later events`() = runTest {
        val controller = newController()
        runCurrent()

        controller.cancel()
        send(RmbtEvent.Finished(RESULT))

        assertEquals(MeasurementState.ABORTED, controller.uiState.value.state)
        assertEquals(MeasurementOutcome.Cancelled, controller.outcome.value)
        assertFalse(controller.isRunning)
        assertTrue(store.records.isEmpty())
    }

    @Test
    fun `cancel while the location is awaited stores nothing`() = runTest {
        val controller = newController(locate = { awaitCancellation() })
        runCurrent()
        send(RmbtEvent.Finished(RESULT))

        // E.g. "Cancel" in the notification just as the test ended.
        controller.cancel()
        advanceTimeBy(5_000)
        runCurrent()

        assertEquals(MeasurementOutcome.Cancelled, controller.outcome.value)
        assertTrue(store.records.isEmpty())
    }

    @Test
    fun `cancel after the test finished keeps the result`() = runTest {
        val controller = newController()
        runCurrent()
        send(RmbtEvent.Finished(RESULT))

        // E.g. the cancel dialog confirmed just after the result arrived.
        controller.cancel()

        assertEquals(MeasurementState.FINISH, controller.uiState.value.state)
        assertEquals(MeasurementOutcome.Finished("test-1"), controller.outcome.value)
    }

    @Test
    fun `cancel after the test failed keeps the error`() = runTest {
        val controller = newController()
        runCurrent()
        send(RmbtEvent.Failed(IllegalStateException("down")))

        controller.cancel()

        assertEquals(MeasurementState.ERROR, controller.uiState.value.state)
        assertTrue(controller.outcome.value is MeasurementOutcome.Failed)
    }

    private fun TestScope.newController(
        locate: suspend () -> RmbtLocation? = { null },
        network: NetworkState = wifi,
        clientInfo: () -> ClientInfo = { ClientInfo() },
    ) = MeasurementController(
        // Cancelled when the test ends, as the session's scope is when the outcome has been shown.
        scope = backgroundScope,
        store = store,
        startNetwork = network,
        startTest = { config ->
            startedWith = config
            events.receiveAsFlow()
        },
        locate = locate,
        clientInfo = clientInfo,
        elapsedRealtime = { testScheduler.currentTime },
        now = { NOW },
    )

    private fun TestScope.send(event: RmbtEvent) {
        events.trySend(event)
        runCurrent()
    }

    private class FakeStore(var clientUuid: String?) : TestRecordSink {
        val records = mutableListOf<TestRecord>()

        override suspend fun clientUuid(): String? = clientUuid

        override suspend fun saveClientUuid(uuid: String) {
            clientUuid = uuid
        }

        override suspend fun add(record: TestRecord) {
            records += record
        }
    }

    private companion object {
        const val NOW = 1_764_050_400_000L
        val FIX = RmbtLocation(38.5598, 68.787, timeMillis = NOW, accuracy = 12.0, provider = "fused")
        val RESULT = RmbtResult(
            testUuid = "test-1",
            openTestUuid = "open-1",
            clientUuid = "client-2",
            downloadMbps = 45.2,
            uploadMbps = 12.1,
            pingMs = 18.0,
            serverName = "Dushanbe",
        )
    }
}
