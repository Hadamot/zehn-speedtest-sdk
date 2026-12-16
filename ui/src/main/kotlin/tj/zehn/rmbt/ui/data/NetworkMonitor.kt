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
import android.telephony.CellSignalStrengthCdma
import android.telephony.CellSignalStrengthGsm
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.CellSignalStrengthTdscdma
import android.telephony.CellSignalStrengthWcdma
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
 * network capabilities (Android 10+), mobile level from the telephony service (Android 9+). The mobile technology
 * (2G..5G) needs none either: the data network type on Android 10 and older, the display info on Android 12+, the
 * serving cells' kinds otherwise (Android 10+); READ_PHONE_STATE, when the host holds it, reads the type itself. The
 * SDK asks for no more; the location gives the Wi-Fi name (SSID). The mobile values are the data SIM's.
 */
internal class NetworkMonitor(context: Context) {

    private val app = context.applicationContext
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val telephony = app.getSystemService(TelephonyManager::class.java)?.let(::forDataSubscription)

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

    /**
     * [current], once the display info has come (Android 12+, at most [DISPLAY_INFO_WAIT_MS]): the technology for a
     * test started without the start screen, e.g. in the background.
     */
    suspend fun currentWithDisplayInfo(): NetworkState {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val received = CompletableDeferred<Unit>()
            val callback = listenToDisplayInfo { received.complete(Unit) }
            if (callback != null) {
                try {
                    withTimeoutOrNull(DISPLAY_INFO_WAIT_MS) { received.await() }
                } finally {
                    runCatching { telephony?.unregisterTelephonyCallback(callback) }
                }
            }
        }
        return current()
    }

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
     * The data network's technology, null when unknown (shown as "Mobile network", sent as any mobile network):
     * 1. the data network type, with READ_PHONE_STATE or on Android 10 and older, where it needs no permission;
     * 2. the display info's network type, Android 12+ (no permission), once its listener has heard it;
     * 3. the serving cells' kinds, Android 10+ (no permission).
     * 5G NSA comes from the display info, or from LTE and NR cells together.
     */
    @SuppressLint("MissingPermission") // Checked just here; Android 10 and older need none for the type.
    private fun cellTechnology(): CellTechnology? {
        val phoneState = ContextCompat.checkSelfPermission(app, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
        val display = displayInfo?.takeIf { it.subscriptionId == subscriptionId }
        val type = runCatching {
            @Suppress("DEPRECATION")
            when {
                phoneState -> telephony?.dataNetworkType
                Build.VERSION.SDK_INT < Build.VERSION_CODES.R -> telephony?.networkType
                else -> null
            }
        }.getOrNull()
        type?.let { CellTechnology.of(it, display?.overrideType ?: 0) }?.let { return it }
        display?.let { CellTechnology.of(it.networkType, it.overrideType) }?.let { return it }
        return servingCellTechnology()
    }

    /** From the kinds of the serving cells' signal strengths: Android 10+, no permission. */
    private fun servingCellTechnology(): CellTechnology? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val strengths = runCatching { telephony?.signalStrength?.cellSignalStrengths }.getOrNull() ?: return null
        val cells = strengths.mapNotNullTo(mutableSetOf()) {
            when (it) {
                is CellSignalStrengthNr -> ServingCell.NR
                is CellSignalStrengthLte -> ServingCell.LTE
                is CellSignalStrengthWcdma -> ServingCell.WCDMA
                is CellSignalStrengthTdscdma -> ServingCell.TDSCDMA
                is CellSignalStrengthGsm -> ServingCell.GSM
                is CellSignalStrengthCdma -> ServingCell.CDMA
                else -> null
            }
        }
        return CellTechnology.ofServingCells(cells)
    }

    /**
     * The display info (the data network type, and 5G NSA) has a listener and no getter: Android 12+, with no
     * permission for an app targeting Android 12+ (READ_PHONE_STATE before). The listener hears the current value at
     * once. Returns the listener to unregister, or null when not listening.
     */
    @SuppressLint("MissingPermission") // None needed from Android 12 for an app targeting it; refused otherwise.
    private fun listenToDisplayInfo(onChange: () -> Unit): TelephonyCallback? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val telephony = telephony ?: return null
        val callback = DisplayInfoCallback(subscriptionId, onChange)
        // A SecurityException for an app targeting Android 11 or lower without READ_PHONE_STATE.
        return runCatching { telephony.registerTelephonyCallback(app.mainExecutor, callback) }
            .map { callback }
            .getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private class DisplayInfoCallback(private val subscriptionId: Int, private val onChange: () -> Unit) :
        TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
            displayInfo = DisplayInfo(subscriptionId, info.networkType, info.overrideNetworkType)
            onChange()
        }
    }

    /** The data SIM's subscription, whose network a test uses; invalid without a SIM. */
    private val subscriptionId: Int get() = SubscriptionManager.getDefaultDataSubscriptionId()

    /** The telephony service of the data SIM (on a dual-SIM phone the default one may be the other). */
    private fun forDataSubscription(base: TelephonyManager): TelephonyManager {
        val id = SubscriptionManager.getDefaultDataSubscriptionId()
        if (id == SubscriptionManager.INVALID_SUBSCRIPTION_ID) return base
        return runCatching { base.createForSubscriptionId(id) }.getOrDefault(base)
    }

    /** What the display info listener heard last, for the subscription it listened to. */
    private data class DisplayInfo(val subscriptionId: Int, val networkType: Int, val overrideType: Int)

    private fun operatorName(): String? = telephony?.networkOperatorName?.takeIf { it.isNotBlank() }

    private companion object {
        /**
         * The last display info, for [current] too: it has no getter. Kept for the process; the start screen listens
         * while shown, which is where a test starts, and [currentWithDisplayInfo] listens for a moment.
         */
        @Volatile
        var displayInfo: DisplayInfo? = null

        const val DISPLAY_INFO_WAIT_MS = 1_000L

        const val SIGNAL_POLL_MS = 5_000L
        const val SIGNAL_LEVELS = 5
        const val UNKNOWN_SSID = "<unknown ssid>"
    }
}
