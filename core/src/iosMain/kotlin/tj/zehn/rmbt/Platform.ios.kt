package tj.zehn.rmbt

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.useContents
import platform.Foundation.NSLocale
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSTimeZone
import platform.Foundation.currentLocale
import platform.Foundation.languageCode
import platform.Foundation.localTimeZone
import platform.posix.uname
import platform.posix.utsname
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
        model = model,
        device = model?.takeWhile(Char::isLetter)?.takeIf { it.startsWith("i") && it.length > 1 },
        osVersion = osVersion,
    )

    /** The hardware identifier, "iPhone18,2" as NetCheck sends it; the simulated device's in the Simulator. */
    @OptIn(ExperimentalForeignApi::class)
    private val model: String? by lazy {
        (NSProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"] as? String)
            ?: memScoped {
                val system = alloc<utsname>()
                if (uname(system.ptr) == 0) system.machine.toKString().takeIf(String::isNotBlank) else null
            }
    }

    /** "26.6.1", or "27.2" without a patch version. */
    @OptIn(ExperimentalForeignApi::class)
    private val osVersion: String by lazy {
        NSProcessInfo.processInfo.operatingSystemVersion.useContents {
            listOf(majorVersion, minorVersion, patchVersion).let { if (patchVersion == 0L) it.dropLast(1) else it }
                .joinToString(".")
        }
    }
}
