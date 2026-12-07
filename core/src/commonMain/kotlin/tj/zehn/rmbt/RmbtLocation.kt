package tj.zehn.rmbt

/**
 * A location fix of the device, sent to the Control Server with a test as the NetCheck apps do: the fix known when
 * the test is requested (`location` of `/testRequest`) and the fixes known by the end (`geoLocations` of `/result`;
 * the server stores the last one as the place of the test). Since 0.3.0.
 *
 * @param latitude WGS 84, degrees.
 * @param longitude WGS 84, degrees.
 * @param timeMillis when the fix was taken, epoch ms.
 * @param accuracy horizontal accuracy, meters, when known.
 * @param altitude meters, when known.
 * @param bearing direction of travel, degrees, when known.
 * @param speed meters per second, when known.
 * @param provider the source of the fix: "gps", "network", "fused".
 * @param mock a fix from a mock location app (Android).
 */
data class RmbtLocation(
    val latitude: Double,
    val longitude: Double,
    val timeMillis: Long,
    val accuracy: Double? = null,
    val altitude: Double? = null,
    val bearing: Double? = null,
    val speed: Double? = null,
    val provider: String? = null,
    val mock: Boolean = false,
) {
    /** A point the server can place: in range, timed, and not 0/0, which the server ignores as "no fix". */
    internal val isValid: Boolean
        get() = latitude in -90.0..90.0 && longitude in -180.0..180.0 && !(latitude == 0.0 && longitude == 0.0) &&
            timeMillis > 0
}

/**
 * The device's location for a test ([RmbtConfig.location]). Asked when the test is requested and again before the
 * result is sent, on a background thread: answer at once with the latest fix, or null without one. Since 0.3.0.
 */
fun interface RmbtLocationSource {
    fun current(): RmbtLocation?
}
