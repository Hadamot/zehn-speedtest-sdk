package tj.zehn.rmbt

import platform.Foundation.NSLocale
import platform.Foundation.NSTimeZone
import platform.Foundation.currentLocale
import platform.Foundation.languageCode
import platform.Foundation.localTimeZone
import tj.zehn.rmbt.control.ClientInfo

actual object Platform {
    // ktor has no TLS sockets on Kotlin/Native ("TLS sessions are not supported on Native platform"), so the
    // encrypted test goes over a secure WebSocket (URLSession) instead of TLS over TCP.
    actual val defaultTransport: Transport = Transport.WEBSOCKET
    actual val defaultNetworkType: Int = 99
    // Read on each use, not once: the app's language can change while it runs (a language picked in its settings),
    // and the Control Server words its texts in the language sent.
    actual val clientInfo: ClientInfo get() = ClientInfo(
        platform = "iOS",
        type = "MOBILE",
        language = NSLocale.currentLocale.languageCode,
        timezone = NSTimeZone.localTimeZone.name,
    )
}
