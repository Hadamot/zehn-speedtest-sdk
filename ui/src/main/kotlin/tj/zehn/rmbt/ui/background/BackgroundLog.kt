package tj.zehn.rmbt.ui.background

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What the background tests did, for checking them on a device without a debugger: each event goes to logcat (tag
 * [TAG]) and to a small file in the host app's private storage (not backed up), the last [MAX_LINES] lines, oldest
 * first. Read by [RmbtBackground.log]. Never holds the API key.
 *
 * @param logcat where the lines also go, `android.util.Log` by default; tests pass none.
 */
internal class BackgroundLog(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val logcat: (warning: Boolean, message: String, error: Throwable?) -> Unit = ::toLogcat,
) {

    private val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun info(message: String) = add(warning = false, message = message, error = null)

    fun warn(message: String, error: Throwable? = null) = add(warning = true, message = message, error = error)

    /** The lines, oldest first. */
    fun lines(): List<String> = synchronized(LOCK) {
        if (file.exists()) file.readLines() else emptyList()
    }

    fun clear() {
        synchronized(LOCK) { file.delete() }
    }

    private fun add(warning: Boolean, message: String, error: Throwable?) {
        logcat(warning, message, error)
        val text = if (error == null) message else "$message: $error"
        val line = "${time.format(Date(now()))} ${if (warning) "W" else "I"} ${text.replace('\n', ' ')}"
        synchronized(LOCK) {
            // A full disk must not stop a test: the line is then only in logcat.
            runCatching {
                file.parentFile?.mkdirs()
                file.appendText(line + "\n")
                // Trimmed in batches, not on every line: the file stays between MAX_LINES and MAX_LINES + TRIM_EVERY.
                val lines = file.readLines()
                if (lines.size > MAX_LINES + TRIM_EVERY) {
                    file.writeText(lines.takeLast(MAX_LINES).joinToString("\n", postfix = "\n"))
                }
            }
        }
    }

    companion object {
        const val TAG = "RmbtSdk.Background"
        const val MAX_LINES = 500
        private const val TRIM_EVERY = 50
        private const val FILE = "rmbt_background.log"

        /** One lock for the file, shared by the worker, the push handler and the host reading it. */
        private val LOCK = Any()

        fun of(context: Context) = BackgroundLog(File(context.applicationContext.noBackupFilesDir, FILE))

        private fun toLogcat(warning: Boolean, message: String, error: Throwable?) {
            if (warning) Log.w(TAG, message, error) else Log.i(TAG, message)
        }
    }
}
