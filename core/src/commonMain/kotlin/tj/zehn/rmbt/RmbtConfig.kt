package tj.zehn.rmbt

import tj.zehn.rmbt.control.ClientInfo

data class RmbtConfig(
    val controlUrl: String = DEFAULT_CONTROL_URL,
    val apiKey: String? = null,
    val clientUuid: String? = null,
    val transport: Transport = Platform.defaultTransport,
    val threads: Int? = null,
    val durationSec: Int? = null,
    val tag: String? = null,
    val networkType: Int = Platform.defaultNetworkType,
    val clientInfo: ClientInfo = Platform.clientInfo,
    val measurementHost: String? = null,
    /** The device's location, sent with the test ([RmbtLocation]); null sends none. Since 0.3.0. */
    val location: RmbtLocationSource? = null,
    /** The mobile cells, sent with a mobile test ([RmbtRadio]); null sends none. Since 0.4.0. */
    val radio: RmbtRadioSource? = null,
) {
    constructor() : this(DEFAULT_CONTROL_URL, apiKey = null)

    constructor(controlUrl: String, apiKey: String?) : this(controlUrl, apiKey, clientUuid = null)

    /** Without the API key: configurations end up in logs. */
    override fun toString(): String =
        "RmbtConfig(controlUrl=$controlUrl, apiKey=${if (apiKey == null) "null" else "***"}, clientUuid=$clientUuid, " +
            "transport=$transport, threads=$threads, durationSec=$durationSec, tag=$tag, networkType=$networkType, " +
            "clientInfo=$clientInfo, measurementHost=$measurementHost, location=${if (location == null) "null" else "set"}, " +
            "radio=${if (radio == null) "null" else "set"})"

    companion object {
        const val DEFAULT_CONTROL_URL = "https://speedtest.tojiktelecom.tj/RMBTControlServer"
    }
}
