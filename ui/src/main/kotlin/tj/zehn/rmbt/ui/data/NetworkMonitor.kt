package tj.zehn.rmbt.ui.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import tj.zehn.rmbt.ui.model.NetworkKind

/** What the start screen shows about the current connection. */
internal data class NetworkState(
    val connected: Boolean,
    val kind: NetworkKind?,
    /**
     * Wi-Fi SSID (only when the host app holds the location permission) or mobile operator name;
     * null when unknown and for Ethernet.
     */
    val name: String?,
    /** Android signal level 0..4, or null when unknown. */
    val signalLevel: Int?,
    /** The mobile technology, when the SDK may read it (see [NetworkMonitor]); null for other networks. */
    val cell: CellTechnology? = null,
) {
    /** "4G" on a mobile network of a known technology, otherwise null. */
    val technology: String? get() = cell?.generation

    /** RMBT network type code sent with the test (see RmbtConfig.networkType). */
    val rmbtNetworkType: Int
        get() = when (kind) {
            NetworkKind.WIFI -> 99
            NetworkKind.ETHERNET -> 106
            NetworkKind.CELLULAR -> cell?.rmbtType ?: 105
            NetworkKind.OTHER, null -> 98
        }

    companion object {
        val OFFLINE = NetworkState(connected = false, kind = null, name = null, signalLevel = null)
    }
}

/**
 * The default network and its signal level, read without runtime permissions: Wi-Fi level from the
 * network capabilities (Android 10+), mobile level from the telephony service (Android 9+). The SDK asks for
 * no more, but uses what the host app holds: the location gives the Wi-Fi name (SSID), READ_PHONE_STATE the
 * mobile technology (2G..5G; Android 10 and older give it without).
 */
internal class NetworkMonitor(context: Context) {

    private val app = context.applicationContext
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val telephony = app.getSystemService(TelephonyManager::class.java)

    fun states(): Flow<NetworkState> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(current())
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                trySend(read(capabilities))
            }

            override fun onLost(network: Network) {
                trySend(current())
            }
        }
        trySend(current())
        connectivity.registerDefaultNetworkCallback(callback)
        val displayInfo = listenToDisplayInfo { trySend(current()) }
        // The mobile signal level has no callback without READ_PHONE_STATE; re-read it now and then.
        val poll = launch {
            while (isActive) {
                delay(SIGNAL_POLL_MS)
                trySend(current())
            }
        }
        awaitClose {
            poll.cancel()
            connectivity.unregisterNetworkCallback(callback)
            if (displayInfo != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                telephony?.unregisterTelephonyCallback(displayInfo)
            }
        }
    }.distinctUntilChanged()

    fun current(): NetworkState {
        val capabilities = connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
        return capabilities?.let { read(it) } ?: NetworkState.OFFLINE
    }

    private fun read(capabilities: NetworkCapabilities): NetworkState {
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return NetworkState.OFFLINE
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
                NetworkState(true, NetworkKind.WIFI, wifiName(), wifiLevel(capabilities))
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                NetworkState(true, NetworkKind.CELLULAR, operatorName(), mobileLevel(), cellTechnology())
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                NetworkState(true, NetworkKind.ETHERNET, null, null)
            else -> NetworkState(true, NetworkKind.OTHER, null, null)
        }
    }

    @Suppress("DEPRECATION")
    private fun wifiLevel(capabilities: NetworkCapabilities): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val rssi = capabilities.signalStrength
        if (rssi == NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) return null
        return WifiManager.calculateSignalLevel(rssi, SIGNAL_LEVELS)
    }

    private fun mobileLevel(): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        return runCatching { telephony?.signalStrength?.level }.getOrNull()
    }

    /** The SSID is hidden ("<unknown ssid>") unless the app may read the location. */
    @Suppress("DEPRECATION")
    private fun wifiName(): String? {
        val granted = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return null
        val ssid = runCatching { app.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid }.getOrNull()
        return ssid?.removeSurrounding("\"")?.takeIf { it.isNotBlank() && it != UNKNOWN_SSID }
    }

    /**
     * The data network's technology: with READ_PHONE_STATE, or on Android 10 and older, where the type needs no
     * permission; otherwise null, shown as "Mobile network". 5G NSA comes from the display info.
     */
    @SuppressLint("MissingPermission") // Checked just here; Android 10 and older need none for the type.
    private fun cellTechnology(): CellTechnology? {
        val phoneState = ContextCompat.checkSelfPermission(app, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
        val type = runCatching {
            @Suppress("DEPRECATION")
            when {
                phoneState -> telephony?.dataNetworkType
                Build.VERSION.SDK_INT < Build.VERSION_CODES.R -> telephony?.networkType
                else -> null
            }
        }.getOrNull() ?: return null
        return CellTechnology.of(type, displayOverride)
    }

    /**
     * 5G NSA shows only in the display info, which has a listener and no getter (Android 12+, with
     * READ_PHONE_STATE). Returns the listener to unregister, or null when not listening.
     */
    @SuppressLint("MissingPermission") // Checked just here.
    private fun listenToDisplayInfo(onChange: () -> Unit): TelephonyCallback? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val granted = ContextCompat.checkSelfPermission(app, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
        val telephony = telephony ?: return null
        if (!granted) return null
        val callback = DisplayInfoCallback(onChange)
        return runCatching { telephony.registerTelephonyCallback(app.mainExecutor, callback) }
            .map { callback }
            .getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private class DisplayInfoCallback(private val onChange: () -> Unit) :
        TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
            displayOverride = info.overrideNetworkType
            onChange()
        }
    }

    private fun operatorName(): String? = telephony?.networkOperatorName?.takeIf { it.isNotBlank() }

    private companion object {
        /**
         * The last display info override, for [current] too: it has no listener of its own. Kept for the process;
         * the start screen listens while shown, which is where a test starts.
         */
        @Volatile
        var displayOverride = 0

        const val SIGNAL_POLL_MS = 5_000L
        const val SIGNAL_LEVELS = 5
        const val UNKNOWN_SSID = "<unknown ssid>"
    }
}
