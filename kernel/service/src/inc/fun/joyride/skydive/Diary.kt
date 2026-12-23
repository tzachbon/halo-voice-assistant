package inc.`fun`.joyride.skydive

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

/**
 * A log kept on the phone, to find out why Halo was slow or stuck. It holds times, states and error names.
 * Never pass it anything that was said, typed, read or seen, or an address or key. Only this app and adb can read it:
 * adb shell cat /sdcard/Android/data/dev.tzach.joyride/files/halo-log.txt
 */
internal object Diary {
    private const val LIMIT = 512L * 1024
    private const val BEAT_MS = 500L
    private const val STALL_MS = 400L
    private val clock = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS")
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Halo-log").apply { isDaemon = true } }
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val word = Regex("\"(?:type|status|op|code)\":\"([a-z0-9_.]{1,48})\"")
    private val known = ("begin delta ready cancelled succeeded skipped failed stale_context invalid_command input input.accepted input.text.append error " +
        "session.created session.close computer.annotations.clear computer.click computer.command.results computer.commands computer.confirm " +
        "computer.double_click computer.drag computer.hangup computer.hold computer.hotkey computer.ink computer.inspect computer.label " +
        "computer.label.updated computer.move computer.press computer.release computer.safety.finished computer.safety.started computer.scroll " +
        "computer.sleep computer.stop computer.text computer.wait session.started session.updated session.context.appended turn.created turn.delta " +
        "turn.done delegation.created input_transcript.added output_transcript.added").split(' ').toSet()
    @Volatile private var folder: File? = null
    private var expected = 0L

    fun open(context: Context) {
        if (folder != null) return
        folder = context.applicationContext.getExternalFilesDir(null) ?: return
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // The message can hold private text, so keep only the type and the places.
            val at = error.stackTrace.take(12).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
            runCatching { write("crash ${error.javaClass.name} at $at") }
            before?.uncaughtException(thread, error)
        }
    }

    fun note(what: String) {
        Log.i("HaloTiming", what)
        val at = LocalDateTime.now()
        runCatching { worker.execute { runCatching { write(what, at) } } }
    }

    /** The kinds of messages in protocol JSON. Only words from the list are written, so nothing private can pass as one. */
    fun kinds(json: String) = word.findAll(json).map { it.groupValues[1] }.map { if (it in known) it else "other" }.take(12).joinToString(" ")

    @Synchronized private fun write(what: String, at: LocalDateTime = LocalDateTime.now()) {
        val file = File(folder ?: return, "halo-log.txt")
        if (file.length() > LIMIT) file.renameTo(File(folder, "halo-log-old.txt"))
        file.appendText("${clock.format(at)} $what\n")
    }

    private val beat = object : Runnable {
        override fun run() {
            val late = SystemClock.uptimeMillis() - expected
            if (late > STALL_MS) note("main thread stalled $late ms")
            expected = SystemClock.uptimeMillis() + BEAT_MS
            main.postDelayed(this, BEAT_MS)
        }
    }

    /** Watches for a frozen main thread during a session. */
    fun watch(on: Boolean) {
        main.removeCallbacks(beat)
        if (!on) return
        expected = SystemClock.uptimeMillis() + BEAT_MS
        main.postDelayed(beat, BEAT_MS)
    }
}
