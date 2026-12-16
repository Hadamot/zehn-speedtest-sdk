package tj.zehn.rmbt.ui.background

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import kotlin.random.Random

/**
 * Whether the background tests are on, with which [RmbtBackgroundConfig], this device's [seed] and the last part of
 * the hours tested; in the host app's private storage, so a process started by WorkManager or a push knows them.
 */
internal class BackgroundSettings(private val prefs: SharedPreferences) {

    val enabled: Boolean get() = prefs.getBoolean(KEY_ENABLED, false)

    /** The config last enabled; null before the first [enable]. */
    val config: RmbtBackgroundConfig?
        get() {
            if (!prefs.contains(KEY_TESTS_PER_DAY)) return null
            return runCatching {
                RmbtBackgroundConfig(
                    testsPerDay = prefs.getInt(KEY_TESTS_PER_DAY, 0),
                    fromHour = prefs.getInt(KEY_FROM_HOUR, 0),
                    untilHour = prefs.getInt(KEY_UNTIL_HOUR, 0),
                    tag = prefs.getString(KEY_TAG, null),
                    keepInHistory = prefs.getBoolean(KEY_KEEP_IN_HISTORY, false),
                )
            }.getOrNull()
        }

    /** This device's random number, picked once: its moments in the parts of the hours, see [BackgroundSchedule]. */
    val seed: Long
        get() = if (prefs.contains(KEY_SEED)) {
            prefs.getLong(KEY_SEED, 0)
        } else {
            Random.nextLong().also { prefs.edit().putLong(KEY_SEED, it).apply() }
        }

    /**
     * The key of the last part of the hours a background test started in ([Slot.key]); 0 before the first. Written
     * at once (set off the main thread): the process of a background test may end soon after it.
     */
    var doneUpTo: Long
        get() = prefs.getLong(KEY_DONE_UP_TO, 0)
        @SuppressLint("ApplySharedPref")
        set(value) {
            prefs.edit().putLong(KEY_DONE_UP_TO, value).commit()
        }

    /** When the last test the server asked for was accepted ([RequestedTests]); 0 before the first. */
    val lastRequestMillis: Long get() = prefs.getLong(KEY_LAST_REQUEST_MILLIS, 0)

    /** The id of the last accepted test request, null without one. */
    val lastRequestId: String? get() = prefs.getString(KEY_LAST_REQUEST_ID, null)

    /** Records an accepted test request. Written at once: a duplicate push may come in the next moment. */
    @SuppressLint("ApplySharedPref")
    fun recordRequest(timeMillis: Long, id: String?) {
        prefs.edit().putLong(KEY_LAST_REQUEST_MILLIS, timeMillis).putString(KEY_LAST_REQUEST_ID, id).commit()
    }

    fun enable(config: RmbtBackgroundConfig) {
        prefs.edit()
            .putBoolean(KEY_ENABLED, true)
            .putInt(KEY_TESTS_PER_DAY, config.testsPerDay)
            .putInt(KEY_FROM_HOUR, config.fromHour)
            .putInt(KEY_UNTIL_HOUR, config.untilHour)
            .putString(KEY_TAG, config.tag)
            .putBoolean(KEY_KEEP_IN_HISTORY, config.keepInHistory)
            .apply()
    }

    fun disable() {
        prefs.edit().putBoolean(KEY_ENABLED, false).apply()
    }

    companion object {
        private const val PREFS = "tj.zehn.rmbt.ui.background"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_TESTS_PER_DAY = "tests_per_day"
        private const val KEY_FROM_HOUR = "from_hour"
        private const val KEY_UNTIL_HOUR = "until_hour"
        private const val KEY_TAG = "tag"
        private const val KEY_KEEP_IN_HISTORY = "keep_in_history"
        private const val KEY_SEED = "seed"
        private const val KEY_DONE_UP_TO = "done_up_to"
        private const val KEY_LAST_REQUEST_MILLIS = "last_request_millis"
        private const val KEY_LAST_REQUEST_ID = "last_request_id"

        fun of(context: Context) =
            BackgroundSettings(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE))
    }
}
