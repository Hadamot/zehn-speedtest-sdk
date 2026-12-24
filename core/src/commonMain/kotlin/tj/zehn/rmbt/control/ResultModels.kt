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
    /** The mobile cells and their signals during a mobile test; null for none. */
    val radioInfo: RadioInfoBody? = null,
    // The operators, "436-05" (the server's MCC-MNC format) and names; with a mobile test's cells only.
    @SerialName("telephony_network_operator") val networkOperator: String? = null,
    @SerialName("telephony_network_operator_name") val networkOperatorName: String? = null,
    @SerialName("telephony_network_sim_operator") val simOperator: String? = null,
    @SerialName("telephony_network_sim_operator_name") val simOperatorName: String? = null,
)

/**
 * `radioInfo` of `/result`, as open-rmbt-control reads it: the cells once each, the signals of the serving ones over
 * time, each naming its cell by [RadioCellBody.uuid].
 */
@Serializable
internal data class RadioInfoBody(val cells: List<RadioCellBody>, val signals: List<RadioSignalBody>)

/** One of `radioInfo.cells`: a row of `radio_cell`. */
@Serializable
internal data class RadioCellBody(
    val uuid: String,
    /** "2G".."5G", the server's `NetworkGroupName`. */
    val technology: String,
    val registered: Boolean,
    /** A serving cell of the data SIM: the server takes the test's cell, band and signal from these. */
    val active: Boolean,
    @SerialName("primary_data_subscription") val primaryDataSubscription: String = "true",
    val mcc: Int? = null,
    val mnc: Int? = null,
    @SerialName("area_code") val areaCode: Long? = null,
    @SerialName("location_id") val locationId: Long? = null,
    @SerialName("primary_scrambling_code") val primaryScramblingCode: Int? = null,
    @SerialName("channel_number") val channelNumber: Int? = null,
)

/** One of `radioInfo.signals`: a row of `radio_signal`. The server needs [timeNs] (it adds it to the test's time). */
@Serializable
internal data class RadioSignalBody(
    @SerialName("cell_uuid") val cellUuid: String,
    /** The Android `NETWORK_TYPE_*` code; the server sets the test's network type from the signals' types. */
    @SerialName("network_type_id") val networkTypeId: Int,
    /** After the test was requested, ns. */
    @SerialName("time_ns") val timeNs: Long,
    val signal: Int? = null,
    @SerialName("bit_error_rate") val bitErrorRate: Int? = null,
    @SerialName("lte_rsrp") val lteRsrp: Int? = null,
    @SerialName("lte_rsrq") val lteRsrq: Int? = null,
    @SerialName("lte_rssnr") val lteRssnr: Int? = null,
    @SerialName("lte_cqi") val lteCqi: Int? = null,
    @SerialName("nr_ss_rsrp") val nrSsRsrp: Int? = null,
    @SerialName("nr_ss_rsrq") val nrSsRsrq: Int? = null,
    @SerialName("nr_ss_sinr") val nrSsSinr: Int? = null,
    @SerialName("timing_advance") val timingAdvance: Int? = null,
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
