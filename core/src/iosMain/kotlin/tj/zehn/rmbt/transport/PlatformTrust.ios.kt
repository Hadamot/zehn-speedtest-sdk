package tj.zehn.rmbt.transport

import io.ktor.network.tls.TLSConfigBuilder

// ktor has no TLS sockets on Kotlin/Native: the encrypted test goes over a secure WebSocket (see Platform.ios.kt).
internal actual fun TLSConfigBuilder.trustPlatform(host: String) = Unit
