package tj.zehn.rmbt.control

/**
 * What a test tells the Control Server about the app and the device. The device fields go with the result
 * (`/result` `model`, `device`, `product`, `os_version`, `api_level`, as the NetCheck apps send them), so the server's
 * statistics show the device; null sends none. Filled by [tj.zehn.rmbt.Platform.clientInfo] on Android and iOS.
 *
 * @param model the device model: `Build.MODEL` ("SM-S916B") on Android, the hardware identifier ("iPhone18,2") on iOS.
 * @param device `Build.DEVICE` ("dm2q") on Android, the device family ("iPhone", "iPad") on iOS.
 * @param product `Build.PRODUCT` ("dm2qxxx") on Android; null on iOS.
 * @param osVersion "17(S916BXXUAGZIF)" (release and build) on Android, "26.6.1" on iOS.
 * @param apiLevel the Android API level ("36"); null on iOS.
 */
data class ClientInfo(
    val platform: String = "SDK",
    val type: String = "DESKTOP",
    val language: String = "en",
    val timezone: String = "UTC",
    val model: String? = null,
    val device: String? = null,
    val product: String? = null,
    val osVersion: String? = null,
    val apiLevel: String? = null,
)
