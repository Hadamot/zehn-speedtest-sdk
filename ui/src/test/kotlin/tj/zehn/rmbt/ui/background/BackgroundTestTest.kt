package tj.zehn.rmbt.ui.background

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tj.zehn.rmbt.RmbtConfig
import tj.zehn.rmbt.RmbtCell
import tj.zehn.rmbt.RmbtCellTechnology
import tj.zehn.rmbt.RmbtLocation
import tj.zehn.rmbt.RmbtRadio
import tj.zehn.rmbt.RmbtRadioSource
import tj.zehn.rmbt.RmbtResult
import tj.zehn.rmbt.control.ClientInfo
import tj.zehn.rmbt.ui.RmbtUi
import tj.zehn.rmbt.ui.RmbtUiConfig
import tj.zehn.rmbt.ui.data.NetworkState
import tj.zehn.rmbt.ui.data.TestRecordSink
import tj.zehn.rmbt.ui.model.GeoPoint
import tj.zehn.rmbt.ui.model.NetworkKind
import tj.zehn.rmbt.ui.model.TestRecord
import java.io.IOException

class BackgroundTestTest {

    private val store = FakeStore(clientUuid = "client-1")
    private val mobile = NetworkState(connected = true, kind = NetworkKind.CELLULAR, name = null, signalLevel = 2)
    private var network = mobile
    private var foregroundRunning = false
    private var locationAllowed = true
    private var runs = 0
    private val logged = mutableListOf<String>()
    private val startedWith = mutableListOf<RmbtConfig>()
    private var runTest: suspend (RmbtConfig) -> RmbtResult = { RESULT }
    private var locate: suspend () -> RmbtLocation? = { null }
    private var lookups = 0
    private var radio: RmbtRadioSource? = null

    @Before
    fun setUp() {
        RmbtUi.configure(RmbtUiConfig(controlUrl = "https://control.example", apiKey = "secret-api-key", tag = "mytelecom-android"))
    }

    @After
    fun tearDown() {
        RmbtUi.configure(RmbtUiConfig())
    }

    @Test
    fun `runs with the host's server, the screens' client and a background tag`() = runTest {
        val outcome = newTest().run(RmbtBackgroundConfig())

        assertEquals(BackgroundOutcome.Finished(RESULT), outcome)
        val config = startedWith.single()
        assertEquals("https://control.example", config.controlUrl)
        assertEquals("secret-api-key", config.apiKey)
        assertEquals("client-1", config.clientUuid)
        assertEquals("mytelecom-android-background", config.tag)
        assertEquals(105, config.networkType)
        assertEquals("tg", config.clientInfo.language)
        assertEquals(1, runs)
        assertEquals(
            listOf(
                "Test starts: CELLULAR, server https://control.example, tag mytelecom-android-background, " +
                    "client client-1, language tg",
                "No location to send",
            ),
            logged,
        )
        // The API key is the host's: never in the log.
        assertTrue(logged.none { "secret-api-key" in it })
    }

    @Test
    fun `sends the location found next to the test and keeps it in the history when asked`() = runTest {
        locate = { FIX }
        var sent: RmbtLocation? = null
        runTest = { config ->
            yield() // The lookup runs next to the test.
            sent = config.location?.current()
            RESULT
        }

        newTest().run(RmbtBackgroundConfig(keepInHistory = true))

        assertEquals(FIX, sent)
        assertEquals(GeoPoint(38.5598, 68.787, 20f), store.records.single().location)
        assertEquals("Location sent with the test", logged.last())
    }

    @Test
    fun `sends the cells of a mobile test and logs how many, not which`() = runTest {
        val cells = RmbtRadio(
            listOf(
                RmbtCell(RmbtCellTechnology.LTE, registered = true, areaCode = 101, cellId = 26_000_001),
                RmbtCell(RmbtCellTechnology.LTE, registered = false, pci = 210),
            )
        )
        radio = RmbtRadioSource { cells }
        var sent: RmbtRadio? = null
        runTest = { config ->
            sent = config.radio?.current()
            RESULT
        }

        newTest().run(RmbtBackgroundConfig())

        assertEquals(cells, sent)
        assertEquals("Cells sent with the test: 1 serving, 1 neighbouring", logged.last())
        assertTrue(logged.none { "26000001" in it })
    }

    @Test
    fun `says why a mobile test went without cells`() = runTest {
        radio = RmbtRadioSource { null }

        newTest().run(RmbtBackgroundConfig())

        assertTrue(logged.last(), logged.last().startsWith("No cells to send"))
    }

    @Test
    fun `no cells with a Wi-Fi test or when the host sends no location`() = runTest {
        radio = RmbtRadioSource { error("not asked") }
        network = NetworkState(connected = true, kind = NetworkKind.WIFI, name = null, signalLevel = 3)
        newTest().run(RmbtBackgroundConfig())

        network = mobile
        RmbtUi.configure(RmbtUiConfig(sendLocation = false))
        newTest().run(RmbtBackgroundConfig())

        assertNull(startedWith[0].radio)
        assertNull(startedWith[1].radio)
    }

    @Test
    fun `no location is looked up when the host sends none and the history keeps none`() = runTest {
        RmbtUi.configure(RmbtUiConfig(sendLocation = false))
        locate = { FIX }

        newTest().run(RmbtBackgroundConfig())

        assertNull(startedWith.single().location)
        assertEquals(0, lookups)
    }

    @Test
    fun `a location that never comes doesn't hold the test back`() = runTest {
        locate = { awaitCancellation() }

        val outcome = newTest().run(RmbtBackgroundConfig(keepInHistory = true))

        assertEquals(BackgroundOutcome.Finished(RESULT), outcome)
        assertNull(store.records.single().location)
    }

    @Test
    fun `keeps the client the server assigned and stays out of the history by default`() = runTest {
        store.clientUuid = null

        newTest().run(RmbtBackgroundConfig())

        assertNull(startedWith.single().clientUuid)
        assertEquals("client-2", store.clientUuid)
        assertTrue(store.records.isEmpty())
    }

    @Test
    fun `adds the test to the history when asked, named by the operator`() = runTest {
        newTest().run(RmbtBackgroundConfig(keepInHistory = true))

        val record = store.records.single()
        assertEquals("test-1", record.testUuid)
        assertEquals(NOW, record.timeMillis)
        assertEquals(NetworkKind.CELLULAR, record.network)
        assertEquals("Tcell", record.networkName)
        assertNull(record.location)
    }

    @Test
    fun `uses the tag of the config`() = runTest {
        newTest().run(RmbtBackgroundConfig(tag = "probe"))

        assertEquals("probe", startedWith.single().tag)
    }

    @Test
    fun `the tag without a host tag`() {
        assertEquals("background", BackgroundTest.backgroundTag(null))
    }

    @Test
    fun `skips while the user runs a test`() = runTest {
        foregroundRunning = true

        val outcome = newTest().run(RmbtBackgroundConfig())

        assertTrue(outcome is BackgroundOutcome.Skipped)
        assertTrue(startedWith.isEmpty())
        assertEquals(0, runs)
    }

    @Test
    fun `skips offline without counting a run`() = runTest {
        network = NetworkState.OFFLINE

        val outcome = newTest().run(RmbtBackgroundConfig())

        assertTrue(outcome is BackgroundOutcome.Skipped)
        assertTrue(startedWith.isEmpty())
        assertEquals(0, runs)
    }

    @Test
    fun `does not start without the background location permission, leaving the part untested`() = runTest {
        locationAllowed = false

        val outcome = newTest().run(RmbtBackgroundConfig())

        assertEquals(BackgroundOutcome.Skipped("no permission to get the location in the background"), outcome)
        assertTrue(startedWith.isEmpty())
        assertEquals(0, runs)
        assertEquals(0, lookups)
    }

    @Test
    fun `a failed test counts as a run and keeps nothing`() = runTest {
        runTest = { throw IOException("unreachable") }

        val outcome = newTest().run(RmbtBackgroundConfig(keepInHistory = true))

        // Compared by type and message: coroutines may hand over a copy with the recovered stack trace.
        val error = (outcome as BackgroundOutcome.Failed).error
        assertTrue(error is IOException)
        assertEquals("unreachable", error.message)
        assertEquals(1, runs)
        assertEquals("client-1", store.clientUuid)
        assertTrue(store.records.isEmpty())
    }

    @Test
    fun `a test the user starts stops it`() = runTest {
        val started = CompletableDeferred<Unit>()
        runTest = {
            started.complete(Unit)
            awaitCancellation()
        }
        val outcome = async { newTest().run(RmbtBackgroundConfig(keepInHistory = true)) }
        started.await()

        BackgroundRuns.cancel()

        assertTrue(outcome.await() is BackgroundOutcome.Skipped)
        assertTrue(store.records.isEmpty())
    }

    @Test
    fun `stopping the worker cancels the test`() = runTest {
        val started = CompletableDeferred<Unit>()
        var testCancelled = false
        runTest = {
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                testCancelled = true
            }
        }
        val worker = launch { newTest().run(RmbtBackgroundConfig()) }
        started.await()

        worker.cancel()
        worker.join()

        assertTrue(worker.isCancelled)
        assertTrue(testCancelled)
    }

    @Test
    fun `one background test at a time`() = runTest {
        val started = CompletableDeferred<Unit>()
        runTest = {
            started.complete(Unit)
            awaitCancellation()
        }
        val first = async { newTest().run(RmbtBackgroundConfig()) }
        started.await()

        val second = newTest().run(RmbtBackgroundConfig())

        assertTrue(second is BackgroundOutcome.Skipped)
        assertEquals(1, startedWith.size)
        first.cancel()
    }

    private fun newTest() = BackgroundTest(
        store = store,
        markRun = { runs++ },
        network = { network },
        foregroundRunning = { foregroundRunning },
        locationAllowed = { locationAllowed },
        runTest = { config ->
            startedWith += config
            runTest(config)
        },
        locate = {
            lookups++
            locate()
        },
        radio = radio,
        clientInfo = { ClientInfo(platform = "Android", type = "MOBILE", language = "tg", timezone = "Asia/Dushanbe") },
        now = { NOW },
        log = { logged += it },
    )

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
        val FIX = RmbtLocation(38.5598, 68.787, timeMillis = 1_000, accuracy = 20.0, provider = "fused")
        const val NOW = 1_765_090_800_000L
        val RESULT = RmbtResult(
            testUuid = "test-1",
            openTestUuid = "open-1",
            clientUuid = "client-2",
            downloadMbps = 45.2,
            uploadMbps = 12.1,
            pingMs = 18.0,
            serverName = "Dushanbe",
            provider = "Tcell",
        )
    }
}
