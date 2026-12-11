package tj.zehn.rmbt.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import tj.zehn.rmbt.ui.screen.RmbtHistoryActivity
import tj.zehn.rmbt.RmbtConfig
import tj.zehn.rmbt.ui.data.HistoryStore
import tj.zehn.rmbt.ui.screen.SpeedtestActivity

/**
 * Settings of the ready-made screens.
 *
 * @param controlUrl Control Server base URL; the Tojiktelecom backend by default.
 * @param apiKey sent as `X-Api-Key`, identifies the host app at a gateway.
 * @param tag free label stored with every test on the server.
 * @param appName shown in the shared result ("<appName> speed test result"); the host app's label by default.
 * @param requestLocationPermission ask for the location on "Start" when the host app declares
 *   `ACCESS_FINE_LOCATION` or `ACCESS_COARSE_LOCATION` in its manifest and holds neither; the test then
 *   runs whatever the answer. With the permission the result shows where the test ran on a map (the host
 *   app also sets its Maps API key, `com.google.android.geo.API_KEY`). Turn off when the host asks itself.
 * @param requestNotificationPermission ask on "Start" (Android 13+) for the notifications, unless allowed: the
 *   test runs in a background job and shows its progress, a "Cancel" action and the result in a
 *   notification. The test runs whatever the answer, only the notification is then not shown. Turn off when
 *   the host asks itself.
 * @param sendLocation send the device's location with each test to the Control Server, as the NetCheck app does
 *   (the place of the test on the server's map), whenever the host app holds a location permission; background
 *   tests only with `ACCESS_BACKGROUND_LOCATION` (Android 10+), which the SDK never asks for. The history keeps
 *   the place of the test either way. Since 0.3.0.
 * @param wrapContext applied to the base context of every SDK screen, e.g. to show it in the language the
 *   host app chose itself (`Context.createConfigurationContext` with the app's locale). Unchanged by default.
 */
data class RmbtUiConfig(
    val controlUrl: String = RmbtConfig.DEFAULT_CONTROL_URL,
    val apiKey: String? = null,
    val tag: String? = null,
    val appName: String? = null,
    val requestLocationPermission: Boolean = true,
    val requestNotificationPermission: Boolean = true,
    val sendLocation: Boolean = true,
    val wrapContext: (Context) -> Context = { it },
)

/**
 * Entry point of the speed test screens copied from open-rmbt-android: start screen, running test,
 * result and history.
 *
 * ```
 * RmbtUi.configure(RmbtUiConfig(apiKey = "my-app"))   // optional
 * RmbtUi.start(context)
 * ```
 *
 * The screens can also be embedded: [tj.zehn.rmbt.ui.screen.RmbtHomeFragment] and
 * [tj.zehn.rmbt.ui.screen.RmbtHistoryFragment].
 */
object RmbtUi {

    @Volatile
    var config: RmbtUiConfig = RmbtUiConfig()
        private set

    fun configure(config: RmbtUiConfig) {
        this.config = config
    }

    /** Opens the start screen with the bottom navigation (start screen, history). */
    fun start(context: Context) {
        context.startActivity(intent(context))
    }

    /** Opens the test history as a screen of its own, with a back arrow. */
    fun startHistory(context: Context) {
        context.startActivity(historyIntent(context))
    }

    /** Intent of the test history screen. */
    fun historyIntent(context: Context): Intent = Intent(context, RmbtHistoryActivity::class.java).apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Intent of the start screen, e.g. for a launcher shortcut or a notification. */
    fun intent(context: Context): Intent = Intent(context, SpeedtestActivity::class.java).apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /**
     * The client UUID the Control Server assigned to this device at its first test, the screens' and the background
     * tests' alike (`client.uuid` on the server, the client of every test there); null before the first test. E.g.
     * for the host's backend to tell its user's tests on the server. Reads storage off the main thread.
     */
    suspend fun clientUuid(context: Context): String? = HistoryStore.get(context).clientUuid()
}
