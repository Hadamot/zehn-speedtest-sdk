package tj.zehn.rmbt.ui.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import tj.zehn.rmbt.RmbtLocation
import kotlin.coroutines.resume

/**
 * The device location for a test, from the fused location provider of Google Play services.
 * Never asks for the permission itself: without a location permission, without Play services or
 * with location turned off it returns null and the test runs and is stored without a point.
 */
internal class FusedLocationSource(context: Context) {

    private val app = context.applicationContext

    @SuppressLint("MissingPermission") // Checked with hasPermission() right before.
    suspend fun current(): RmbtLocation? {
        val fine = app.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        if (!fine && !app.hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) return null
        if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(app) != ConnectionResult.SUCCESS) return null

        val request = CurrentLocationRequest.Builder()
            .setPriority(if (fine) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY)
            // A fix from the last minutes is still where the test runs and comes back at once.
            .setMaxUpdateAgeMillis(MAX_FIX_AGE_MS)
            .setDurationMillis(FIX_TIMEOUT_MS)
            .build()
        val cancel = CancellationTokenSource()
        val location = try {
            LocationServices.getFusedLocationProviderClient(app)
                .getCurrentLocation(request, cancel.token)
                .awaitOrNull(cancel)
        } catch (_: SecurityException) {
            null // The permission was revoked between the check and the call.
        }
        return location?.toRmbtLocation()
    }

    /**
     * Whether a test without a screen (a background test) may ask: a location permission, and on Android 10+
     * `ACCESS_BACKGROUND_LOCATION` too, without which a background app gets no location. The SDK never asks for
     * them; the host app may hold them.
     */
    fun allowedInBackground(): Boolean {
        val foreground = app.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
            app.hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        return foreground &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || app.hasPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
    }

    /** The fields NetCheck sends ([tj.zehn.rmbt.RmbtLocation]). */
    private fun Location.toRmbtLocation() = RmbtLocation(
        latitude = latitude,
        longitude = longitude,
        timeMillis = time,
        accuracy = if (hasAccuracy()) accuracy.toDouble() else null,
        altitude = if (hasAltitude()) altitude else null,
        bearing = if (hasBearing()) bearing.toDouble() else null,
        speed = if (hasSpeed()) speed.toDouble() else null,
        provider = provider,
        mock = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) isMock else @Suppress("DEPRECATION") isFromMockProvider,
    )

    private companion object {
        const val MAX_FIX_AGE_MS = 2 * 60_000L
        const val FIX_TIMEOUT_MS = 20_000L
    }
}

/**
 * The location permissions to ask for before a test: those the host app declares in its manifest,
 * or none when it already holds one of them (coarse is enough for the map point).
 */
internal fun locationPermissionsToRequest(context: Context): Array<String> {
    val location = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    if (location.any { context.hasPermission(it) }) return emptyArray()
    val declared = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        }
        info.requestedPermissions
    }.getOrNull().orEmpty()
    return location.filter { it in declared }.toTypedArray()
}

/**
 * The notification permission to ask for before a test (Android 13+), or none when it is allowed. Without it
 * the test still runs in the background, but its notification is not shown.
 */
internal fun notificationPermissionToRequest(context: Context): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !context.hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
        arrayOf(Manifest.permission.POST_NOTIFICATIONS)
    } else {
        emptyArray()
    }

internal fun Context.hasPermission(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

/** The task's result, or null when it failed or was cancelled; cancelling the coroutine cancels the task. */
private suspend fun <T> Task<T>.awaitOrNull(cancel: CancellationTokenSource): T? =
    suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel.cancel() }
        addOnCompleteListener { task -> cont.resume(if (task.isSuccessful) task.result else null) }
    }
