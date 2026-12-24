package tj.zehn.rmbt

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import tj.zehn.rmbt.measure.StepClock
import tj.zehn.rmbt.transport.Connection
import tj.zehn.rmbt.transport.Connector
import tj.zehn.rmbt.transport.Endpoint
import tj.zehn.rmbt.transport.FakeRmbtServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RmbtClientTest {
    private val paths = mutableListOf<String>()
    private val bodies = mutableMapOf<String, String>()
    private val ticket = """{"test_uuid":"t-1","test_token":"t-1_1_x","test_server_address":"h","test_server_port":1,
        "test_server_type":"RMBThttp","test_server_name":"Local","test_duration":"1","test_numthreads":"2",
        "test_numpings":"3","test_wait":0,"open_test_uuid":"O1","provider":" Tcell ","error":[]}"""

    private fun client(
        resultBody: String = """{"error":[]}""",
        connector: Connector = Connector { FakeRmbtServer(httpUpgrade = true) },
        location: RmbtLocationSource? = null,
        radio: RmbtRadioSource? = null,
        networkType: Int = Platform.defaultNetworkType,
    ): RmbtClient {
        val engine = MockEngine { request ->
            val path = request.url.encodedPath.substringAfterLast('/')
            paths += path
            bodies[path] = (request.body as TextContent).text
            val body = when (path) {
                "settings" -> """{"settings":[{"uuid":"c-1"}]}"""
                "testRequest" -> ticket
                else -> resultBody
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        }
        return RmbtClient(
            config = RmbtConfig(
                controlUrl = "http://control/RMBTControlServer", transport = Transport.TCP, networkType = networkType,
                location = location, radio = radio,
            ),
            httpClient = HttpClient(engine),
            connector = connector,
            clock = StepClock(500_000_000),
        )
    }

    @Test
    fun providerAsksOnlyTheIpCheck() = runTest {
        val provider = client(resultBody = """{"ip":"10.230.1.5","provider":"Tcell"}""").provider()

        assertEquals("Tcell", provider)
        assertEquals(listOf("ip"), paths)
    }

    @Test
    fun runRegistersMeasuresAndSubmits() = runTest {
        val result = client().run()

        assertEquals(listOf("settings", "testRequest", "result"), paths)
        assertEquals("c-1", result.clientUuid)
        assertEquals("Local", result.serverName)
        assertEquals("Tcell", result.provider)
        assertTrue(result.downloadMbps > 0)
        assertEquals(2.0, result.pingMs)
    }

    @Test
    fun sendsTheFixOfTheRequestAndTheLatestWithTheResult() = runTest {
        // No fix yet when the test is requested, one by the end: as on a phone that looks it up next to the test.
        val fixes = ArrayDeque(listOf(null, RmbtLocation(38.5598, 68.787, timeMillis = 9_000, provider = "fused")))

        client(location = { fixes.removeFirst() }).run()

        assertTrue("location" !in bodies.getValue("testRequest"), bodies.getValue("testRequest"))
        val result = bodies.getValue("result")
        assertTrue(""""geoLocations":[{"geo_lat":38.5598,"geo_long":68.787,"tstamp":9000,""" in result, result)
    }

    @Test
    fun aFailingLocationSourceSendsNoneAndTheTestGoesOn() = runTest {
        val result = client(location = { error("no permission") }).run()

        assertEquals("c-1", result.clientUuid)
        assertTrue("geoLocations" !in bodies.getValue("result"))
    }

    @Test
    fun sendsTheServingCellWithAMobileResult() = runTest {
        val serving = RmbtCell(
            RmbtCellTechnology.LTE, registered = true, mcc = 436, mnc = 5, areaCode = 101, cellId = 26_000_001,
            pci = 7, channel = 1_300, signal = RmbtCellSignal(rsrp = -95, rsrq = -11),
        )

        client(radio = { RmbtRadio(listOf(serving), networkOperator = "43605") }, networkType = 13).run()

        val result = bodies.getValue("result")
        assertTrue(""""radioInfo":{"cells":[{"uuid":""" in result, result)
        assertTrue(""""technology":"4G","registered":true,"active":true,""" in result, result)
        assertTrue(""""area_code":101,"location_id":26000001,"primary_scrambling_code":7,"channel_number":1300""" in result, result)
        assertTrue(""""network_type_id":13,""" in result, result)
        assertTrue(""""lte_rsrp":-95,"lte_rsrq":-11""" in result, result)
        assertTrue(""""telephony_network_operator":"436-05"""" in result, result)
    }

    @Test
    fun aFailingRadioSourceSendsNoCellsAndTheTestGoesOn() = runTest {
        val result = client(radio = { error("no permission") }, networkType = 13).run()

        assertEquals("c-1", result.clientUuid)
        assertTrue("radioInfo" !in bodies.getValue("result"))
    }

    @Test
    fun reportsTheServerBeforeTheMeasurement() = runTest {
        val events = client().start().toList()

        val server = events.indexOf(RmbtEvent.Server("Local", provider = "Tcell"))
        assertTrue(server >= 0)
        assertTrue(server < events.indexOf(RmbtEvent.Phase(TestPhase.INIT)))
        assertEquals(1, events.count { it is RmbtEvent.Server })
    }

    @Test
    fun startEmitsPhasesAndEndsWithFinished() = runTest {
        val events = client().start().toList()

        assertEquals(TestPhase.SUBMIT, events.filterIsInstance<RmbtEvent.Phase>().last().phase)
        assertIs<RmbtEvent.Finished>(events.last())
    }

    @Test
    fun startEndsWithFailedWhenSubmitIsRejected() = runTest {
        val events = client(resultBody = """{"error":["rejected"]}""").start().toList()

        assertIs<RmbtEvent.Failed>(events.last())
    }

    @Test
    fun runWithCallbackReportsEveryEvent() = runTest {
        val events = mutableListOf<RmbtEvent>()

        client().run { events += it }

        assertIs<RmbtEvent.Finished>(events.last())
        assertTrue(events.any { it is RmbtEvent.Phase })
    }

    @Test
    fun cancelStopsTheRunningTest() = runTest {
        val connecting = CompletableDeferred<Unit>()
        val hanging = Connector {
            connecting.complete(Unit)
            awaitCancellation()
        }
        val client = client(connector = hanging)
        val collecting = launch { runCatching { client.start().toList() } }

        connecting.await()
        client.cancel()

        // The test runs on Dispatchers.Default: wait in real time, not in the test's virtual time.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            withTimeout(5_000) { collecting.join() }
        }
    }

    @Test
    fun closeClosesTheConnectorAndTheHttpClient() {
        val connector = ClosableConnector()
        val client = client(connector = connector)

        client.close()

        assertTrue(connector.closed)
    }

    private class ClosableConnector : Connector, AutoCloseable {
        var closed = false

        override suspend fun connect(endpoint: Endpoint): Connection = awaitCancellation()

        override fun close() {
            closed = true
        }
    }
}
