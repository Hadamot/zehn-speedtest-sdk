package tj.zehn.rmbt.ui.background

import android.content.Context
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tj.zehn.rmbt.Platform
import tj.zehn.rmbt.RmbtClient
import tj.zehn.rmbt.ui.RmbtUi
import tj.zehn.rmbt.ui.data.FusedLocationSource
import tj.zehn.rmbt.ui.data.HistoryStore
import tj.zehn.rmbt.ui.data.NetworkMonitor
import tj.zehn.rmbt.ui.screen.MeasurementNotifications
import tj.zehn.rmbt.ui.screen.MeasurementSession
import java.util.Locale
import java.util.TimeZone

/**
 * Checks the schedule every hour and runs a [BackgroundTest] when this device's moment in the current part of the
 * hours has come ([BackgroundSchedule]); run with [KEY_WAKE] by a wake-up push ([RmbtBackground.handleMessage]), it
 * tests the current part at once. Always succeeds, whatever the test's outcome: a failed test waits for the next
 * part instead of being retried, which would add tests.
 */
internal class BackgroundTestWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext
        val log = BackgroundLog.of(app)
        val wake = inputData.getBoolean(KEY_WAKE, false)
        val run = if (wake) "Wake-up run" else "Check"
        val settings = BackgroundSettings.of(app)
        val config = settings.config
        if (!settings.enabled || config == null) {
            log.info("$run: background tests are off")
            return Result.success()
        }
        val zone = TimeZone.getDefault()
        val slot = when (val decision = BackgroundSchedule.check(
            nowMillis = System.currentTimeMillis(),
            config = config,
            zone = zone,
            seed = settings.seed,
            doneUpTo = settings.doneUpTo,
            wake = wake,
        )) {
            BackgroundSchedule.Decision.OutsideHours -> {
                log.info("$run: outside ${config.fromHour}:00–${config.untilHour}:00, no test")
                return Result.success()
            }
            is BackgroundSchedule.Decision.AlreadyTested -> {
                log.info("$run: ${BackgroundSchedule.describe(decision.slot, zone)} already tested")
                return Result.success()
            }
            is BackgroundSchedule.Decision.Waiting -> {
                log.info(
                    "$run: ${BackgroundSchedule.describe(decision.slot, zone)} tests at " +
                        BackgroundSchedule.clock(decision.plannedMillis, zone)
                )
                return Result.success()
            }
            is BackgroundSchedule.Decision.Due -> decision.slot
        }
        log.info("$run: test of ${BackgroundSchedule.describe(slot, zone)}")
        val language = language(app)
        val outcome = try {
            BackgroundTest(
                store = HistoryStore.get(app),
                markRun = { settings.doneUpTo = slot.key },
                network = { NetworkMonitor(app).current() },
                foregroundRunning = {
                    withContext(Dispatchers.Main) { MeasurementSession.current.value?.isRunning == true }
                },
                locationAllowed = { FusedLocationSource(app).allowedInBackground() },
                runTest = { rmbtConfig ->
                    // A client per test, closed with it: it owns the sockets' threads and an HTTP client.
                    val client = RmbtClient(rmbtConfig)
                    try {
                        client.run()
                    } finally {
                        client.close()
                    }
                },
                clientInfo = { Platform.clientInfo.copy(language = language) },
                locate = {
                    val source = FusedLocationSource(app)
                    if (source.allowedInBackground()) source.current() else null
                },
                log = log::info,
            ).run(config)
        } catch (stopped: CancellationException) {
            // WorkManager stopped the job: the system's limit, a lost constraint, or disable().
            log.warn("Test stopped: ${stopReasonOf()}")
            throw stopped
        }
        when (outcome) {
            is BackgroundOutcome.Finished -> with(outcome.result) {
                log.info(
                    "Test finished: download ${"%.1f".format(Locale.US, downloadMbps)} Mbit/s, " +
                        "upload ${"%.1f".format(Locale.US, uploadMbps)} Mbit/s, ping ${"%.0f".format(Locale.US, pingMs)} ms, " +
                        "server $serverName, operator ${provider ?: "unknown"}, test $testUuid"
                )
            }
            is BackgroundOutcome.Failed -> log.warn("Test failed, next one in the next part", outcome.error)
            is BackgroundOutcome.Skipped -> log.info("Test skipped: ${outcome.reason}")
        }
        return Result.success()
    }

    /** Why WorkManager stopped this job, Android 12+; "unknown" before. */
    private fun stopReasonOf(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return "unknown"
        return when (val reason = stopReason) {
            WorkInfo.STOP_REASON_CANCELLED_BY_APP -> "cancelled by the app"
            WorkInfo.STOP_REASON_TIMEOUT -> "time limit"
            WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY -> "network lost"
            WorkInfo.STOP_REASON_DEVICE_STATE -> "device state, e.g. Doze"
            WorkInfo.STOP_REASON_QUOTA -> "background quota"
            WorkInfo.STOP_REASON_APP_STANDBY -> "app standby"
            WorkInfo.STOP_REASON_SYSTEM_PROCESSING -> "system processing"
            WorkInfo.STOP_REASON_USER -> "stopped by the user"
            else -> "code $reason"
        }
    }

    /**
     * Before Android 12 an expedited job runs as a foreground service, which needs a notification: a silent one
     * while the test runs. Not used from Android 12 on.
     */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val context = RmbtUi.config.wrapContext(applicationContext)
        return ForegroundInfo(MeasurementNotifications.BACKGROUND_NOTIFICATION_ID, MeasurementNotifications(context).background())
    }

    companion object {
        /** Input of a run started by a wake-up push: test the current part of the hours at once. */
        const val KEY_WAKE = "wake"

        /** The language the host shows the SDK's screens in ([tj.zehn.rmbt.ui.RmbtUiConfig.wrapContext]). */
        private fun language(context: Context): String =
            RmbtUi.config.wrapContext(context).resources.configuration.locales[0]?.language?.takeIf(String::isNotEmpty)
                ?: Locale.getDefault().language
    }
}
