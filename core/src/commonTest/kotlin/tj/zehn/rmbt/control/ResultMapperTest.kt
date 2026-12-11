package tj.zehn.rmbt.control

import tj.zehn.rmbt.RmbtLocation
import tj.zehn.rmbt.measure.PingSample
import tj.zehn.rmbt.measure.Rate
import tj.zehn.rmbt.measure.Sample
import tj.zehn.rmbt.run.Measurement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResultMapperTest {
    private val ticket = TestTicket.Parsed("t-1", "tok", "h", 8081, true, true, "S", 7, 2, 2, 0)
    private val measurement = Measurement(
        threads = 2,
        download = Rate(bytes = 1_250_000.0, nanos = 1_000_000_000),
        upload = Rate(bytes = 125_000.0, nanos = 1_000_000_000),
        downloadSamples = listOf(
            listOf(Sample(50_000_000, 10), Sample(120_000_000, 20), Sample(150_000_000, 30), Sample(260_000_000, 40)),
            listOf(Sample(90_000_000, 5)),
        ),
        uploadSamples = listOf(listOf(Sample(1_000_000_000, 7)), emptyList()),
        pings = listOf(PingSample(3_000_000, 2_000_000, 100), PingSample(1_000_000, 900_000, 600)),
    )

    private val result = ResultMapper.map(measurement, ticket, clientUuid = "c-1", info = ClientInfo(), networkType = 98, timeMillis = 5)

    @Test
    fun convertsRatesToKilobitsAndBytes() {
        assertEquals(10_000, result.speedDownloadKbps)
        assertEquals(1_000, result.speedUploadKbps)
        assertEquals(1_250_000, result.bytesDownload)
        assertEquals(1_000_000_000, result.nsecDownload)
    }

    @Test
    fun totalsLastBytesOfEveryThread() {
        assertEquals(45, result.totalBytesDownload)
        assertEquals(7, result.totalBytesUpload)
    }

    @Test
    fun reportsShortestClientPingAndRelativePingTimes() {
        assertEquals(1_000_000, result.pingShortestNanos)
        assertEquals(listOf(0L, 500L), result.pings.map { it.timeNs })
    }

    @Test
    fun keepsOneSpeedDetailPerIntervalPlusLast() {
        val firstThread = result.speedDetail.filter { it.direction == "download" && it.thread == 0 }

        assertEquals(listOf(10L, 20L, 40L), firstThread.map { it.bytes })
    }

    @Test
    fun marksEncryptionAndToken() {
        assertEquals("TLS", result.encryption)
        assertEquals("tok", result.testToken)
    }

    @Test
    fun sendsNoGeoLocationsWithoutAFix() {
        assertNull(result.geoLocations)
    }

    @Test
    fun sendsEachFixOnceOldestFirstWithTimesFromTheRequest() {
        val start = RmbtLocation(38.5598, 68.787, timeMillis = 9_000, accuracy = 35.0, provider = "fused")
        val end = RmbtLocation(38.56, 68.788, timeMillis = 12_500, speed = 1.5, mock = true)

        val sent = ResultMapper.map(
            measurement, ticket, "c-1", ClientInfo(), 98, timeMillis = 20_000,
            locations = listOf(end, start, start), requestedMillis = 10_000,
        ).geoLocations!!

        assertEquals(listOf(38.5598, 38.56), sent.map { it.latitude })
        // Taken before the request: 0, not negative.
        assertEquals(listOf(0L, 2_500_000_000L), sent.map { it.timeNs })
        assertEquals(listOf(9_000L, 12_500L), sent.map { it.tstamp })
        assertEquals(GeoLocationBody(38.56, 68.788, 12_500, 2_500_000_000, speed = 1.5, mock = true), sent[1])
    }

    @Test
    fun dropsFixesTheServerCannotPlace() {
        val bad = listOf(
            RmbtLocation(0.0, 0.0, timeMillis = 1),
            RmbtLocation(91.0, 10.0, timeMillis = 1),
            RmbtLocation(Double.NaN, 10.0, timeMillis = 1),
            RmbtLocation(38.0, 68.0, timeMillis = 0),
        )

        assertNull(ResultMapper.geoLocations(bad, requestedMillis = 0))
        assertNull(ResultMapper.testRequestLocation(bad[0]))
    }

    @Test
    fun sendsTheDeviceAsNetCheckDoesSoTheStatisticsShowIt() {
        val info = ClientInfo(
            platform = "Android", model = "SM-S916B", device = "dm2q", product = "dm2qxxx",
            osVersion = "17(S916BXXUAGZIF)", apiLevel = "37",
        )

        val json = ControlClient.JSON.encodeToString(
            ResultRequest.serializer(),
            ResultMapper.map(measurement, ticket, "c-1", info, 13, timeMillis = 5),
        )

        listOf(
            "\"model\":\"SM-S916B\"", "\"device\":\"dm2q\"", "\"product\":\"dm2qxxx\"",
            "\"os_version\":\"17(S916BXXUAGZIF)\"", "\"api_level\":\"37\"", "\"network_type\":13",
        ).forEach { assertTrue(it in json, "$it in $json") }
    }

    @Test
    fun sendsNoDeviceFieldsItDoesNotKnow() {
        val json = ControlClient.JSON.encodeToString(
            ResultRequest.serializer(),
            ResultMapper.map(measurement, ticket, "c-1", ClientInfo(model = " "), 98, timeMillis = 5),
        )

        listOf("model", "device", "product", "os_version", "api_level").forEach {
            assertFalse("\"$it\"" in json, "$it in $json")
        }
    }
}
