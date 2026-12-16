package tj.zehn.rmbt.ui.screen

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import tj.zehn.rmbt.ui.RmbtUi
import tj.zehn.rmbt.ui.model.MeasurementState
import tj.zehn.rmbt.ui.util.MeasurementPhases

/**
 * Keeps the process running while [MeasurementSession]'s test runs, so the test ends even with the app in the
 * background, closed from the recent apps or the screen off. A JobScheduler job, not a foreground service, so the
 * host app has no foreground service type to declare in Google Play: on Android 14+ a user-initiated data transfer
 * job (what Google Play recommends for a network transfer the user started), on 12–13 an expedited job, before
 * that a job without delay. JobScheduler holds a wake lock while the job runs.
 *
 * The notification shows the test's progress with "Cancel", then the result when the test ended while its screen
 * was not open.
 */
internal class MeasurementJobService : JobService() {

    private val scope = MainScope()
    private lateinit var notifications: MeasurementNotifications
    private var watching: Job? = null

    // The notification in the language of the SDK's screens.
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RmbtUi.config.wrapContext(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        notifications = MeasurementNotifications(this)
    }

    override fun onStartJob(params: JobParameters): Boolean {
        val controller = MeasurementSession.current.value
        if (controller == null || !controller.isRunning) {
            // Ended before the job started: only the outcome is left to show.
            controller?.let { end(it, it.outcome.value) }
            return false
        }
        val running = notifications.running(controller.uiState.value)
        val throttle = NotificationThrottle(UPDATE_INTERVAL_MS)
        throttle.shouldPost(controller.uiState.value, SystemClock.elapsedRealtime())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // A user-initiated job must show its notification at once; it stays when the job ends and then
            // shows the outcome, or is removed.
            setNotification(params, MeasurementNotifications.NOTIFICATION_ID, running, JOB_END_NOTIFICATION_POLICY_DETACH)
        } else {
            notifications.show(running)
        }
        watching = scope.launch {
            val progress = launch {
                controller.uiState.collect { state ->
                    if (throttle.shouldPost(state, SystemClock.elapsedRealtime())) {
                        notifications.show(notifications.running(state))
                    }
                }
            }
            val outcome = controller.outcome.filterNotNull().first()
            progress.cancel()
            jobFinished(params, false)
            end(controller, outcome)
        }
        return true
    }

    /**
     * Stopped by the system (e.g. the network is gone) or by the user (Task Manager, Android 14+). The test then
     * runs on without the job while the process lives, unless the user stopped it; see [stopCancelsTest].
     */
    override fun onStopJob(params: JobParameters): Boolean {
        watching?.cancel()
        watching = null
        val reason = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) params.stopReason else STOP_REASON_NONE
        val cancels = stopCancelsTest(reason, screenVisible = MeasurementSession.screenVisible)
        // For the host app's developers: some firmware stops the job early, see stopCancelsTest.
        Log.w(TAG, "Speed test job stopped, reason $reason: " + if (cancels) "test cancelled" else "test goes on")
        if (cancels) MeasurementSession.current.value?.cancel()
        MeasurementNotifications.dismiss(this)
        return false
    }

    /** A change of network is the test's own business: it fails or goes on by itself. */
    override fun onNetworkChanged(params: JobParameters) = Unit

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** Leaves the outcome in the notification unless the test screen shows it; see [notificationAfter]. */
    private fun end(controller: MeasurementController, outcome: MeasurementOutcome?) {
        val shown = MeasurementSession.current.value !== controller || MeasurementSession.screenVisible
        when (notificationAfter(outcome, shownOnScreen = shown)) {
            Ending.REMOVE -> MeasurementNotifications.dismiss(this)
            Ending.RESULT -> notifications.show(notifications.finished(controller.uiState.value))
            Ending.ERROR -> notifications.show(notifications.failed())
        }
    }

    companion object {
        private const val TAG = "RmbtSdk"
        private const val UPDATE_INTERVAL_MS = 2_000L

        /**
         * The job's id. JobScheduler ids are per app, shared with the host app's own jobs; WorkManager counts its
         * ids up from 0, far from this one.
         */
        private const val JOB_ID = 0x524d4254 // "RMBT"

        /** Starts the job for the session's test; without it the test runs while the process does. */
        fun start(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val component = ComponentName(context, MeasurementJobService::class.java)
            val job = JobInfo.Builder(JOB_ID, component)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .apply {
                    when {
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> setUserInitiated(true)
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> setExpedited(true)
                        else -> setOverrideDeadline(0)
                    }
                }
                .build()
            try {
                if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) {
                    Log.w(TAG, "Speed test runs without its job: not scheduled")
                }
            } catch (e: RuntimeException) {
                // E.g. a user-initiated job started while the app is not visible.
                Log.w(TAG, "Speed test runs without its job", e)
            }
        }
    }
}

/** "Cancel" in the test's notification. */
internal class MeasurementCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        MeasurementSession.current.value?.cancel()
    }
}

/** No stop reason: before Android 12, which has none. */
internal const val STOP_REASON_NONE = -1

/**
 * Whether the job's stop with [stopReason] also stops the test: only when the user stopped it (Task Manager,
 * Android 14+) and the test screen is not open. Xiaomi's HyperOS stops an app's jobs after about 10 seconds with
 * [JobParameters.STOP_REASON_USER] although nobody did anything, while the user watches the test; someone who has the
 * test screen open has not stopped the test from Task Manager, so it goes on, without the job.
 */
internal fun stopCancelsTest(stopReason: Int, screenVisible: Boolean): Boolean =
    stopReason == JobParameters.STOP_REASON_USER && !screenVisible

/** What the job leaves in the notification when the test ends, see [notificationAfter]. */
internal enum class Ending { REMOVE, RESULT, ERROR }

/**
 * The notification left after the test: none when it was cancelled or the test screen shows the outcome,
 * otherwise the result or the failure, to be opened later.
 */
internal fun notificationAfter(outcome: MeasurementOutcome?, shownOnScreen: Boolean): Ending = when {
    shownOnScreen -> Ending.REMOVE
    outcome is MeasurementOutcome.Finished -> Ending.RESULT
    outcome is MeasurementOutcome.Failed -> Ending.ERROR
    else -> Ending.REMOVE
}

/**
 * Spaces out the running test's notification updates. Android logs every post of a notification (and rate-limits
 * them), so a post on every state change floods the host app's logcat for nothing: a new step is posted at once,
 * new progress at most once per [intervalMs], and a state the notification already shows not at all.
 */
internal class NotificationThrottle(private val intervalMs: Long) {
    private var phase: MeasurementState? = null
    private var progress = -1
    private var postedAtMs = 0L

    /** Whether [state] is worth posting at [nowMs]; when it is, it counts as posted. */
    fun shouldPost(state: MeasurementUiState, nowMs: Long): Boolean {
        val overall = MeasurementPhases.overallProgress(state.state, state.progress) ?: 0
        val due = when {
            state.state != phase -> true
            overall == progress -> false
            else -> nowMs - postedAtMs >= intervalMs
        }
        if (due) {
            phase = state.state
            progress = overall
            postedAtMs = nowMs
        }
        return due
    }
}
