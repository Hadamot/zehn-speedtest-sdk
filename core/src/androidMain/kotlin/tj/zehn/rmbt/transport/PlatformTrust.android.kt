package tj.zehn.rmbt.transport

import android.net.http.X509TrustManagerExtensions
import io.ktor.network.tls.TLSConfigBuilder
import java.security.KeyStore
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * ktor calls the two-argument `checkServerTrusted(chain, authType)`. When the host app has a network security config
 * with a `<domain-config>`, Android's trust manager refuses that call ("Domain specific configurations require that
 * hostname aware checkServerTrusted(X509Certificate[], String, String) is used") and every TLS test fails. Passing the
 * host on keeps the app's own rules (its CAs, pins, cleartext policy per domain) in force for the measurement servers.
 */
internal actual fun TLSConfigBuilder.trustPlatform(host: String) {
    trustManager = HostnameAwareTrustManager(platformTrustManager, host)
}

private val platformTrustManager: X509TrustManager by lazy {
    val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
    factory.init(null as KeyStore?)
    factory.trustManagers.filterIsInstance<X509TrustManager>().first()
}

/** Delegates every check to the platform; a certificate the platform rejects still throws. */
private class HostnameAwareTrustManager(
    private val platform: X509TrustManager,
    private val host: String,
) : X509TrustManager {
    private val extensions = X509TrustManagerExtensions(platform)

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        extensions.checkServerTrusted(chain, authType, host)
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
        platform.checkClientTrusted(chain, authType)

    override fun getAcceptedIssuers(): Array<X509Certificate> = platform.acceptedIssuers
}
