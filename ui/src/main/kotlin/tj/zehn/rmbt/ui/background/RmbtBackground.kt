package tj.zehn.rmbt.ui.background

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import tj.zehn.rmbt.ui.data.FusedLocationSource
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Settings of the background tests: [testsPerDay] tests between [fromHour] and [untilHour], device local time.
 * The hours are cut into [testsPerDay] equal parts (8–13, 13–18, 18–23 by default) and each part gets one test,
 * at a random moment of its own on every device, so devices don't test together.
 *
 * @param testsPerDay tests a day, 1 or more; each part of the hours is at least 90 minutes long.
 * @param fromHour the first hour of the tests, 0..23.
 * @param untilHour the hour the tests end, after [fromHour], up to 24 (midnight).
 * @param tag stored with every background test on the server, apart from the tests the user starts;
 *   `"<RmbtUiConfig.tag>-background"` by default (`"background"` without a tag).
 * @param keepInHistory add the background tests to the history the SDK's screens show. Off by default.
 */
data class RmbtBackgroundConfig(
    val testsPerDay: Int = 3,
    val fromHour: Int = 8,
    val untilHour: Int = 23,
    val tag: String? = null,
    val keepInHistory: Boolean = false,
) {
    init {
        require(fromHour in 0..23) { "fromHour must be 0..23, was $fromHour" }
        require(untilHour in (fromHour + 1)..24) { "untilHour must be after fromHour and at most 24, was $untilHour" }
        require(testsPerDay >= 1) { "testsPerDay must be at least 1, was $testsPerDay" }
        require((untilHour - fromHour) * 60 / testsPerDay >= MIN_SLOT_MINUTES) {
            "$testsPerDay tests in $fromHour:00–$untilHour:00 leave less than $MIN_SLOT_MINUTES minutes each"
        }
    }

    private companion object {
        const val MIN_SLOT_MINUTES = 90
    }
}

/**
 * Speed tests in the background, without a screen: [RmbtBackgroundConfig.testsPerDay] a day in the given hours
 * (3 between 8:00 and 23:00 by default), with the host's [tj.zehn.rmbt.ui.RmbtUiConfig] (server, API key) and the
 * client of the SDK's screens. Results go to the Control Server only (tagged, see [RmbtBackgroundConfig.tag]);
 * nothing is shown to the user.
 *
 * Turned on by the host, after the user agreed to it, and kept across restarts and app updates:
 * ```
 * RmbtBackground.enable(context)      // e.g. in Application.onCreate, once the user agreed
 * RmbtBackground.disable(context)     // the user turned it off
 * ```
 *
 * A periodic WorkManager job checks every hour whether this device's moment in the current part of the hours has
 * come; the test itself runs once per part. It runs on any network, on battery or charging; it is skipped while the
 * user runs a test on the SDK's screens, and a test the user starts stops a running background test.
 *
 * No test starts without the permission to get the location in the background: `ACCESS_FINE_LOCATION` or
 * `ACCESS_COARSE_LOCATION`, and on Android 10+ `ACCESS_BACKGROUND_LOCATION`. The SDK never asks for them; the host
 * app does, before or after [enable]. The part of the hours then stays untested, and a later check in it tests once
 * the permission is given.
 *
 * Android delays background work of an app that has not been used for a while, up to once a day. A
 * high-priority Firebase Cloud Messaging data message `{"rmbt": "wake"}` wakes the app; the host passes it on
 * from its `FirebaseMessagingService`, see [handleMessage].
 */
object RmbtBackground {

    /** The key of the wake-up message's data; its value is [MESSAGE_WAKE]. */
    const val MESSAGE_KEY = "rmbt"

    /** The value of [MESSAGE_KEY] in a wake-up message. */
    const val MESSAGE_WAKE = "wake"

    /**
     * Turns the background tests on with [config], or applies a new [config]. Safe to call on every app start: the
     * schedule is kept as it is.
     */
    fun enable(context: Context, config: RmbtBackgroundConfig = RmbtBackgroundConfig()) {
        val settings = BackgroundSettings.of(context)
        if (!settings.enabled || settings.config != config) {
            BackgroundLog.of(context).info(
                "Enabled: ${config.testsPerDay} tests a day, ${config.fromHour}:00–${config.untilHour}:00, " +
                    "tag ${config.tag ?: "<host tag>-background"}, history ${if (config.keepInHistory) "on" else "off"}"
            )
        }
        settings.enable(config)
        if (!FusedLocationSource(context).allowedInBackground()) {
            BackgroundLog.of(context).info("No test until the app may get the location in the background")
        }
        // The job only checks the schedule, which it reads from the settings: a new config needs no new job.
        scheduleChecks(context)
    }

    /** Turns the background tests off and stops a running one. */
    fun disable(context: Context) {
        if (isEnabled(context)) BackgroundLog.of(context).info("Disabled")
        BackgroundSettings.of(context).disable()
        val work = WorkManager.getInstance(context)
        work.cancelUniqueWork(PERIODIC_WORK)
        work.cancelUniqueWork(WAKE_WORK)
        BackgroundRuns.cancel()
    }

    /** Whether the background tests are on. */
    fun isEnabled(context: Context): Boolean = BackgroundSettings.of(context).enabled

    /**
     * What the background tests did, oldest first: checks, tests and their results, wake-up pushes, one line each
     * ("2026-12-07 15:42:10 I Test finished: download 45.2 Mbit/s, …"), about the last 500. Kept in the app's
     * private storage, also written to logcat (tag `RmbtSdk.Background`); e.g. for a debug screen or a support
     * report. Reads a file: call it off the main thread.
     */
    fun log(context: Context): List<String> = BackgroundLog.of(context).lines()

    /** Empties [log]. */
    fun clearLog(context: Context) = BackgroundLog.of(context).clear()

    /**
     * Handles a wake-up message: call it first from `FirebaseMessagingService.onMessageReceived` with
     * `message.data`. Returns false for other messages, which the host handles as before.
     *
     * When the background tests are on and the current part of the hours has had no test yet, it runs one now, as an
     * expedited job (send the message with high priority: Android lets an app woken by one start it). Outside the
     * hours, or when the part already had its test, it runs none. It also restores the periodic job if the system
     * dropped it. The message shows nothing to the user.
     */
    fun handleMessage(context: Context, data: Map<String, String>): Boolean {
        if (data[MESSAGE_KEY] != MESSAGE_WAKE) return false
        val log = BackgroundLog.of(context)
        val settings = BackgroundSettings.of(context)
        val config = settings.config
        if (!settings.enabled || config == null) {
            log.info("Wake-up push: background tests are off")
            return true
        }
        scheduleChecks(context)
        val zone = TimeZone.getDefault()
        val decision = BackgroundSchedule.check(
            nowMillis = System.currentTimeMillis(),
            config = config,
            zone = zone,
            seed = settings.seed,
            doneUpTo = settings.doneUpTo,
            wake = true,
        )
        log.info(
            "Wake-up push: " + when (decision) {
                BackgroundSchedule.Decision.OutsideHours -> "outside ${config.fromHour}:00–${config.untilHour}:00, no test"
                is BackgroundSchedule.Decision.AlreadyTested -> "${BackgroundSchedule.describe(decision.slot, zone)} already tested"
                is BackgroundSchedule.Decision.Waiting, is BackgroundSchedule.Decision.Due -> "test queued"
            }
        )
        if (decision is BackgroundSchedule.Decision.Due) {
            val request = OneTimeWorkRequestBuilder<BackgroundTestWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setConstraints(connected)
                .setInputData(workDataOf(BackgroundTestWorker.KEY_WAKE to true))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WAKE_WORK, ExistingWorkPolicy.KEEP, request)
        }
        return true
    }

    private fun scheduleChecks(context: Context) {
        val request = PeriodicWorkRequestBuilder<BackgroundTestWorker>(
            BackgroundSchedule.CHECK_PERIOD_MS,
            TimeUnit.MILLISECONDS,
        ).setConstraints(connected).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /**
     * Any network, Wi-Fi or mobile: waits for one instead of failing offline. Nothing else, so a test also runs
     * on battery and in Doze's maintenance windows.
     */
    private val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    private const val PERIODIC_WORK = "tj.zehn.rmbt.background"
    private const val WAKE_WORK = "tj.zehn.rmbt.background.wake"
}
