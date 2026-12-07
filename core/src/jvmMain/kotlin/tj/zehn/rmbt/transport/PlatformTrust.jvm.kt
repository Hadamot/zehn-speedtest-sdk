package tj.zehn.rmbt.transport

import io.ktor.network.tls.TLSConfigBuilder

// ktor's default (the JVM's trust store) already does it.
internal actual fun TLSConfigBuilder.trustPlatform(host: String) = Unit
