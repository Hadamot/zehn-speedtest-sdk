package tj.zehn.rmbt.ui.screen

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import tj.zehn.rmbt.ui.R
import tj.zehn.rmbt.ui.model.MeasurementState
import tj.zehn.rmbt.ui.util.MeasurementPhases
import tj.zehn.rmbt.ui.util.ResultValueFormat

/**
 * The notification of a test: its step, live speed and progress with "Cancel" while it runs, then the result or
 * the failure when it ended while the test screen was not on screen. A tap opens the test screen, which shows the
 * result. One notification at a time, under [NOTIFICATION_ID].
 */
internal class MeasurementNotifications(private val context: Context) {

    private val manager = NotificationManagerCompat.from(context)

    init {
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.rmbt_sdk_notification_channel))
                .setShowBadge(false)
                .build()
        )
    }

    fun running(state: MeasurementUiState): Notification {
        val step = MeasurementPhases.of(state.state, false)?.let {
            context.getString(R.string.rmbt_measurement_phase_step, it.step, it.total, context.getString(it.title))
        }
        val speedPhase = state.state == MeasurementState.DOWNLOAD || state.state == MeasurementState.UPLOAD
        val speed = if (speedPhase && state.liveSpeedBps > 0) ResultValueFormat.speed(context, state.liveSpeedBps / 1000) else null
        val progress = MeasurementPhases.overallProgress(state.state, state.progress) ?: 0
        return builder()
            .setContentTitle(context.getString(R.string.rmbt_sdk_notification_running))
            .setContentText(listOfNotNull(step, speed).joinToString(" · "))
            .setProgress(100, progress, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(0, context.getString(R.string.rmbt_measurement_cancel), cancelIntent())
            .build()
    }

    fun finished(state: MeasurementUiState): Notification {
        val text = context.getString(
            R.string.rmbt_sdk_notification_result,
            ResultValueFormat.speed(context, state.downloadBps / 1000),
            ResultValueFormat.speed(context, state.uploadBps / 1000),
            ResultValueFormat.ping(context, state.pingNanos / 1e6),
        )
        return builder()
            .setContentTitle(context.getString(R.string.rmbt_sdk_notification_finished))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
    }

    fun failed(): Notification {
        val text = context.getString(R.string.rmbt_test_dialog_error_text)
        return builder()
            .setContentTitle(context.getString(R.string.rmbt_sdk_notification_failed))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .build()
    }

    /**
     * A background test's notification, before Android 12 only (its expedited job runs as a foreground service
     * there): silent, without progress or actions; it goes with the job.
     */
    fun background(): Notification = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.rmbt_ic_notification)
        .setContentTitle(context.getString(R.string.rmbt_sdk_notification_running))
        .setOngoing(true)
        .setSilent(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        .build()

    /** Posts [notification]; without the notification permission (Android 13+) it is not shown. */
    fun show(notification: Notification) {
        val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (allowed) manager.notify(NOTIFICATION_ID, notification)
    }

    private fun builder(): NotificationCompat.Builder = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.rmbt_ic_notification)
        .setContentIntent(screenIntent())
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

    /** Opens the test screen, or brings it back when it is still in the task. */
    private fun screenIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MeasurementActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun cancelIntent(): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, MeasurementCancelReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val NOTIFICATION_ID = 0x524d4254 // "RMBT"

        /** Apart from [NOTIFICATION_ID]: a background test never replaces the notification of the user's test. */
        const val BACKGROUND_NOTIFICATION_ID = NOTIFICATION_ID + 1
        private const val CHANNEL_ID = "rmbt_measurement"

        fun dismiss(context: Context) {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }
    }
}
