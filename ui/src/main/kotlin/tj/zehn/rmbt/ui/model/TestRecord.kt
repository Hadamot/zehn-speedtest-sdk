package tj.zehn.rmbt.ui.model

import tj.zehn.rmbt.RmbtLocation
import tj.zehn.rmbt.RmbtResult
import tj.zehn.rmbt.ui.data.NetworkState
import java.util.TimeZone

/** Kind of network a test ran on. */
internal enum class NetworkKind { WIFI, CELLULAR, ETHERNET, OTHER }

/** A point on the map; [accuracyMeters] is the radius the device is within, when known. */
internal data class GeoPoint(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float? = null,
) {
    companion object {
        /** The point of [location] for the history and the map. */
        fun of(location: RmbtLocation): GeoPoint =
            GeoPoint(location.latitude, location.longitude, location.accuracy?.toFloat())
    }
}

/** One finished test as the history and the result screen show it. */
internal data class TestRecord(
    val testUuid: String,
    val openTestUuid: String?,
    val timeMillis: Long,
    val timezone: String,
    val downloadMbps: Double,
    val uploadMbps: Double,
    val pingMs: Double,
    val serverName: String,
    val network: NetworkKind,
    val networkName: String?,
    /** Android signal level 0..4 when the test started, or null when unknown. */
    val signalLevel: Int?,
    /** Where the device was when the test started; null without the location permission or a fix. */
    val location: GeoPoint? = null,
    /** Mobile generation, e.g. "4G", when known; null for other networks and older records. */
    val technology: String? = null,
) {
    val downloadClass: Classification get() = Classification.ofDownload(downloadMbps)
    val uploadClass: Classification get() = Classification.ofUpload(uploadMbps)
    val pingClass: Classification get() = Classification.ofPing(pingMs)

    companion object {
        /** The record of [result], a test started on [network]. */
        fun of(result: RmbtResult, network: NetworkState, timeMillis: Long, location: GeoPoint?): TestRecord = TestRecord(
            testUuid = result.testUuid,
            openTestUuid = result.openTestUuid,
            timeMillis = timeMillis,
            timezone = TimeZone.getDefault().id,
            downloadMbps = result.downloadMbps,
            uploadMbps = result.uploadMbps,
            pingMs = result.pingMs,
            serverName = result.serverName,
            network = network.kind ?: NetworkKind.OTHER,
            // The Wi-Fi name needs the location permission and the operator name a SIM: without them the network is
            // named by the operator/ISP the Control Server resolved from the client's IP.
            networkName = network.name ?: result.provider,
            signalLevel = network.signalLevel,
            location = location,
            technology = network.technology,
        )
    }
}
