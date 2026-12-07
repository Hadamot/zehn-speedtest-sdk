package tj.zehn.rmbt.control

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class SettingsRequest(
    val uuid: String?,
    val type: String,
    val name: String = "RMBT",
    val language: String,
    @SerialName("plattform") val platform: String,
    @SerialName("terms_and_conditions_accepted") val termsAccepted: Boolean = true,
    @SerialName("terms_and_conditions_accepted_version") val termsVersion: Int = 6,
)

@Serializable
internal data class SettingsResponse(val settings: List<SettingsItem> = emptyList(), val error: List<String> = emptyList())

@Serializable
internal data class SettingsItem(val uuid: String)

@Serializable
internal data class TestRequest(
    val uuid: String,
    val type: String,
    val language: String,
    @SerialName("plattform") val platform: String,
    val time: Long,
    val timezone: String,
    val client: String = "RMBTws",
    val version: String = "0.3",
    @SerialName("num_threads") val threads: Int? = null,
    val tag: String? = null,
    /** The device's fix when the test is requested, as NetCheck sends it; omitted without one. */
    val location: TestRequestLocation? = null,
)

/** `location` of `/testRequest`: NetCheck's keys ("lat", "long"), unlike the result's `geoLocations`. */
@Serializable
internal data class TestRequestLocation(
    val lat: Double,
    val long: Double,
    val time: Long,
    val accuracy: Double? = null,
    val altitude: Double? = null,
    val bearing: Double? = null,
    val speed: Double? = null,
    val provider: String? = null,
)

/** `/ip`: the address the Control Server sees, asked before a test (the start screen). */
@Serializable
internal data class IpRequest(
    val uuid: String?,
    @SerialName("plattform") val platform: String,
)

@Serializable
internal data class IpResponse(
    val ip: String? = null,
    /** Operator/ISP of the client's IP (ASN, IP prefix), e.g. "Tcell"; absent when the server doesn't know it. */
    val provider: String? = null,
    val error: List<String> = emptyList(),
)
