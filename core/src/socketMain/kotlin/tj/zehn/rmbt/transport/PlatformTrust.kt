package tj.zehn.rmbt.transport

import io.ktor.network.tls.TLSConfigBuilder

/**
 * Checks the server certificate of [host] against the platform's trusted CAs (the platform default when there is
 * nothing to add).
 */
internal expect fun TLSConfigBuilder.trustPlatform(host: String)
