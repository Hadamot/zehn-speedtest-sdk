package tj.zehn.rmbt

import android.os.Build
import tj.zehn.rmbt.control.ClientInfo
import java.util.Locale
import java.util.TimeZone

actual object Platform {
    actual val defaultTransport: Transport = Transport.TCP
    actual val defaultNetworkType: Int = 99
    // Read on each use, not once: the app's language can change while it runs (a language picked in its settings),
    // and the Control Server words its texts in the language sent.
    actual val clientInfo: ClientInfo get() = ClientInfo(
        platform = "Android",
        type = "MOBILE",
        language = Locale.getDefault().language,
        timezone = TimeZone.getDefault().id,
        model = Build.MODEL,
        device = Build.DEVICE,
        product = Build.PRODUCT,
        // As NetCheck sends it: "16(OS3.0.304.0.WPRMIXM)".
        osVersion = "${Build.VERSION.RELEASE}(${Build.VERSION.INCREMENTAL})",
        apiLevel = Build.VERSION.SDK_INT.toString(),
    )
}
