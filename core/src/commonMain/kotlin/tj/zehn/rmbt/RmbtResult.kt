package tj.zehn.rmbt

data class RmbtResult(
    val testUuid: String,
    val openTestUuid: String?,
    val clientUuid: String,
    val downloadMbps: Double,
    val uploadMbps: Double,
    val pingMs: Double,
    val serverName: String,
    /** Operator/ISP the Control Server resolved from the client's IP, e.g. "Tcell"; null when unknown. Since 0.3.0. */
    val provider: String? = null,
)
