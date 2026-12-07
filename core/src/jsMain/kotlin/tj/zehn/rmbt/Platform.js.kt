package tj.zehn.rmbt

import tj.zehn.rmbt.control.ClientInfo

actual object Platform {
    actual val defaultTransport: Transport = Transport.WEBSOCKET
    actual val defaultNetworkType: Int = 98
    // Read on each use, not once: the app's language can change while it runs (a language picked in its settings),
    // and the Control Server words its texts in the language sent.
    actual val clientInfo: ClientInfo get() = ClientInfo(
        platform = "Browser",
        type = "DESKTOP",
        language = js("(globalThis.navigator && navigator.language || 'en').slice(0, 2)") as String,
        timezone = js("Intl.DateTimeFormat().resolvedOptions().timeZone") as String,
    )
}
