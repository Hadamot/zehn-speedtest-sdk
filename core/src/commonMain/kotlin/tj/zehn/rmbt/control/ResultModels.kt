package tj.zehn.rmbt.control

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class ResultRequest(
    val platform: String,
    @SerialName("client_uuid") val clientUuid: String,
    @SerialName("client_name") val clientName: String = "RMBT",
    @SerialName("client_version") val clientVersion: String = "0.3",
    @SerialName("client_language") val language: String = "en",
    val time: Long,
    @SerialName("test_token") val testToken: String,
    @SerialName("test_port_remote") val portRemote: Int,
    @SerialName("test_bytes_download") val bytesDownload: Long,
    @SerialName("test_bytes_upload") val bytesUpload: Long,
    @SerialName("test_total_bytes_download") val totalBytesDownload: Long,
    @SerialName("test_total_bytes_upload") val totalBytesUpload: Long,
    @SerialName("test_encryption") val encryption: String?,
    @SerialName("test_nsec_download") val nsecDownload: Long,
    @SerialName("test_nsec_upload") val nsecUpload: Long,
    @SerialName("test_num_threads") val threads: Int,
    @SerialName("num_threads_ul") val threadsUpload: Int,
    @SerialName("test_speed_download") val speedDownloadKbps: Long,
    @SerialName("test_speed_upload") val speedUploadKbps: Long,
    @SerialName("test_ping_shortest") val pingShortestNanos: Long,
    @SerialName("network_type") val networkType: Int,
    val pings: List<PingBody>,
    @SerialName("speed_detail") val speedDetail: List<SpeedBody>,
    val tag: String? = null,
    /** The device's fixes during the test, oldest first; the server keeps the last as the test's place. */
    val geoLocations: List<GeoLocationBody>? = null,
    // The device, as the NetCheck apps send it; the server's statistics show `model`. Omitted when null.
    val model: String? = null,
    val device: String? = null,
    val product: String? = null,
    @SerialName("os_version") val osVersion: String? = null,
    @SerialName("api_level") val apiLevel: String? = null,
)

/** One of `geoLocations` of `/result`, with NetCheck's keys. */
@Serializable
internal data class GeoLocationBody(
    @SerialName("geo_lat") val latitude: Double,
    @SerialName("geo_long") val longitude: Double,
    /** When the fix was taken, epoch ms. */
    val tstamp: Long,
    /** When the fix was taken after the test was requested, ns; 0 for an older fix. */
    @SerialName("time_ns") val timeNs: Long,
    val accuracy: Double? = null,
    val altitude: Double? = null,
    val bearing: Double? = null,
    val speed: Double? = null,
    val provider: String? = null,
    @SerialName("mock_location") val mock: Boolean = false,
)

@Serializable
internal data class PingBody(
    val value: Long,
    @SerialName("value_server") val valueServer: Long,
    @SerialName("time_ns") val timeNs: Long,
)

@Serializable
internal data class SpeedBody(val direction: String, val thread: Int, val time: Long, val bytes: Long)

@Serializable
internal data class ErrorResponse(val error: List<String> = emptyList())
