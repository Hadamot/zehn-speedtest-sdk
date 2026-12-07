package tj.zehn.rmbt.ui.screen

import android.content.Context
import androidx.annotation.MainThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tj.zehn.rmbt.ui.background.BackgroundRuns

/**
 * The test of this process, if any: running, or ended and not yet shown. It outlives the test screen, so the
 * test goes on when the screen is closed or recreated; [MeasurementJobService] keeps the process alive meanwhile.
 * Used on the main thread only.
 */
internal object MeasurementSession {

    private class Entry(val controller: MeasurementController, val scope: CoroutineScope)

    private var entry: Entry? = null

    private val _current = MutableStateFlow<MeasurementController?>(null)
    val current: StateFlow<MeasurementController?> = _current.asStateFlow()

    /** Whether the test screen is on screen; the service then leaves the result to it instead of a notification. */
    var screenVisible: Boolean = false

    /** Starts a test, or returns the running one: one test at a time. */
    @MainThread
    fun start(context: Context): MeasurementController {
        entry?.controller?.takeIf { it.isRunning }?.let { return it }
        entry?.let { release(context, it.controller) }
        // Two tests at once would share the connection and both measure less: the user's test goes first.
        BackgroundRuns.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val controller = MeasurementController.create(context, scope)
        entry = Entry(controller, scope)
        _current.value = controller
        MeasurementJobService.start(context)
        return controller
    }

    /**
     * Forgets [controller] once its outcome has been shown, with its notification; cancels it if it still runs.
     * Does nothing when [controller] is not the current test.
     */
    @MainThread
    fun release(context: Context, controller: MeasurementController) {
        val ending = entry?.takeIf { it.controller === controller } ?: return
        ending.controller.cancel()
        ending.scope.cancel()
        entry = null
        _current.value = null
        MeasurementNotifications.dismiss(context)
    }
}
