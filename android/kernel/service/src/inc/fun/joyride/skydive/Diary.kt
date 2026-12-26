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
    private val known = ("error session.created session.started session.updated session.close session.context.appended turn.created turn.delta turn.done " +
        "delegation.created input_transcript.added output_transcript.added").split(' ').toSet()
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
        // Not Log.i, which releases leave out. See proguard-rules.pro.
        Log.println(Log.INFO, "HaloTiming", what)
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

    /** Forgets everything, also the lines that are still on their way. Blocks. */
    fun clear(context: Context) {
        val folder = context.getExternalFilesDir(null) ?: return
        worker.submit { synchronized(this) { for (name in listOf("halo-log.txt", "halo-log-old.txt")) File(folder, name).delete() } }.get()
        check(!File(folder, "halo-log.txt").exists() && !File(folder, "halo-log-old.txt").exists())
    }

    // Every word and sound is a line too, and what went well explains nothing.
    private val noise = Regex("live (?!link|voice).*|voice (?:begins|ended .*)|\\w+ done in .*|asking|text ready|speech ended|speaking|spoken|listening|say with .*|read aloud|sorted .*|window ready|still the same there|list (?:\\d+ things|allowed).*")

    /** The last [most] lines that say what Halo did and what went wrong. */
    fun recent(most: Int = 60): List<String> = runCatching { problems(File(folder ?: return emptyList(), "halo-log.txt").readLines(), most) }.getOrDefault(emptyList())
    fun problems(lines: List<String>, most: Int) = lines.filterNot { noise.matches(it.split(' ', limit = 3).getOrElse(2) { "" }) }.takeLast(most)

    // Copy only timing events we recognize. Never export arbitrary log lines, even from an older version.
    private val timing = Regex("""\d\d-\d\d \d\d:\d\d:\d\d\.\d{3} (?:session [\d.]+ (?:chatgpt|self) (?:chatgpt|self|phone)(?: (?:chatgpt|self))?|connected in \d+ ms|""" +
        """voice begins|voice ended \d+ ms ago|speech ended|text ready|asking(?: without a picture)?|answered(?: [a-z_]+){1,40}|""" +
        """command open|app (?:opened|unavailable)|request interrupted|(?:click|drag|draw|pinch|type_text|press_key) (?:done|refused) in \d+ ms|""" +
        """drew \d+(?: of \d+)?|nothing changed|main thread stalled \d+ ms|server request failed: [A-Za-z]+(?: \d+)?|""" +
        """no picture(?:: (?:locked|nothing has the focus|another display|(?:system window|app) without content|no app name|system screen|password field))?|""" +
        """(?:live voice refused|speech recognition failed): \d+|(?:Session ended|Connection lost|Connection timed out|Screen locked|Screen size changed|Max session length hit|""" +
        """Could not start\. Check (?:Settings → Providers|Halo Controls and try again)\.|ChatGPT didn't accept your sign-in\. Open Settings → Switch account\.|""" +
        """Your ChatGPT plan has no voice time left right now\.|Your phone has too little free memory for its own voice right now\. Close some apps and try again\.|The ChatGPT voice didn't start(?: \(error \d{3}\))?\. Try again, or choose another voice under Settings → Providers\.|""" +
        """Speech recognition failed \(\d+\)) · \d+ pictures)""")

    fun lastSession(lines: List<String>): String {
        val start = lines.indexOfLast { it.drop(19).startsWith("session ") }
        if (start < 0 || !timing.matches(lines[start])) return ""
        val recent = lines.drop(start + 1).filter { line ->
            timing.matches(line) && (!line.drop(19).startsWith("answered ") ||
                line.substringAfter("answered ").split(' ').all { ServerChat.known(it) == it })
        }.takeLast(200)
        return (listOf(lines[start]) + recent).joinToString("\n")
    }

    /** Queue behind the final events of the session, also when Settings opened in a new process. */
    fun lastSession(context: Context, done: (String?) -> Unit) {
        val app = context.applicationContext
        worker.execute {
            val text = runCatching {
                val dir = checkNotNull(app.getExternalFilesDir(null))
                fun read(name: String) = File(dir, name).let { if (it.exists()) it.readLines() else emptyList() }
                val current = read("halo-log.txt")
                lastSession(current).ifEmpty { lastSession(read("halo-log-old.txt") + current) }
            }.getOrNull()
            main.post { done(text) }
        }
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
