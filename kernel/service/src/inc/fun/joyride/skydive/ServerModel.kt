package inc.`fun`.joyride.skydive

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import android.view.Display
import inc.`fun`.joyride.Briefing
import inc.`fun`.joyride.PhoneCommand
import inc.`fun`.joyride.ServerSettings
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/** Answers with the user's own server: speech to text, one request with a picture, its actions, then a new picture. */
internal class ServerModel(private val owner: SkydiveForeground, private val ax: SkydiveWindows, private val settings: ServerSettings,
    private val language: () -> String) : AssistantModel, Listener.Events {
    private companion object {
        const val STEPS = 12
        // Long enough for most screens to finish changing. Android also refuses screenshots less than 333 ms apart.
        const val SETTLE_MS = 450L
        // A tap can open something else. Give the window time to change before the next action checks it.
        const val BETWEEN_MS = 250L
    }

    private class Picture(val epoch: Long, val data: String)

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val ears = Listener(owner, this)
    private lateinit var chat: ServerChat
    private var wanted = false
    private var task: Job? = null
    // Taken while speech is still being turned into text, to save time.
    private var early: Deferred<Picture?>? = null
    // What the model saw has moved, so points in that picture are no longer safe.
    private var moved = false

    override fun start() {
        scope.launch {
            try {
                check(ax.canCapture)
                chat = withContext(Dispatchers.IO) { ServerChat(settings.address, settings.key(), settings.model, Briefing.collect(owner)) }
                owner.connected(true)
            } catch (e: Exception) {
                Log.w("Joyride", "Server setup failed: " + e.javaClass.simpleName)
                owner.end("Could not start your server. Check ••• → Model.")
            }
        }
    }

    // Each picture reads the size of the screen, and a tap checks its window again.
    override fun resize(next: Pair<Int, Int>) {}
    override fun interrupt() {}
    override fun cover() { moved = true }

    private fun mark(what: String) { Log.i("HaloTiming", what) }

    override fun setRecording(enabled: Boolean, applied: () -> Unit) {
        wanted = enabled
        if (!enabled) ears.cancel() else if (task?.isActive != true) ears.listen(language())
        applied()
    }

    override fun loud(level: Float) = owner.heard(DoubleArray(VoiceSpectrum.BANDS) { level.toDouble() })
    override fun ended() {
        mark("speech ended")
        early = scope.async { picture() }
    }
    override fun nothing() {
        early = null
        if (wanted) ears.listen(language())
    }
    override fun failed(code: Int) {
        Log.w("Joyride", "Speech recognition failed: $code")
        owner.end("Speech recognition failed ($code)")
    }

    override fun heard(text: String) {
        mark("text ready")
        val first = early
        early = null
        task = scope.launch {
            try { work(text, first) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Log.w("Joyride", "Server request failed: " + e.javaClass.simpleName)
                owner.tell(if ((e as? ServerChat.Refused)?.status in listOf(401, 403)) Phrases.serverRefused else Phrases.serverFailed)
            }
            task = null
            // A spoken answer pauses the microphone and opens it again itself.
            if (wanted) ears.listen(language())
        }
    }

    private suspend fun work(request: String, first: Deferred<Picture?>?) {
        var text = request
        var next = first?.await() ?: picture()
        repeat(STEPS) {
            val seen = next
            moved = false
            owner.working()
            mark("asking")
            val body = chat.ask(text, seen?.data)
            val calls = chat.read(withContext(Dispatchers.IO) { chat.send(body) })
            mark("answered with ${calls.size}")
            var over = calls.isEmpty()
            var dropped = false
            for ((i, call) in calls.withIndex()) {
                if (i > 0 && !over && !dropped) delay(BETWEEN_MS)
                val outcome = if (over || dropped) "skipped" else act(call, seen)
                if (outcome == "finished") over = true
                // The screen is not what the model saw, so the rest was aimed at something else.
                if (outcome == "failed") dropped = true
                chat.result(call, outcome)
            }
            if (over) return
            delay(SETTLE_MS)
            next = picture()
            text = "The screen now."
        }
        owner.tell(Phrases.tooManySteps)
    }

    /** "finished" ends the turn, "failed" drops the rest of this reply. */
    private suspend fun act(call: ToolCall, seen: Picture?): String {
        val a = call.arguments
        fun command(verb: String, target: String, text: String = "") = PhoneCommand(verb, a.optString(target).trim(), text.trim())
        return when (call.name) {
            "reply" -> "finished".also { owner.answer(a.optString("text")) }
            "done" -> "finished"
            "call" -> "finished".also { owner.run(command("call", "who")) }
            "sms" -> "finished".also { owner.run(command("sms", "who", a.optString("message"))) }
            "open_app" -> "done".also {
                mark("open")
                moved = true
                owner.run(command("open", "name"))
            }
            "tap" -> input("click", seen, true) { put("x", a.getInt("x")).put("y", a.getInt("y")) }
            "swipe" -> input("drag", seen, true) {
                put("from_x", a.getInt("x1")).put("from_y", a.getInt("y1")).put("to_x", a.getInt("x2")).put("to_y", a.getInt("y2"))
            }
            "type_text" -> input("type_text", seen, false) { put("text", a.getString("text")) }
            "go_back" -> input("press_key", seen, false) { put("key", "back") }
            else -> "failed"
        }
    }

    /** The session refuses it when the window is no longer the one in the picture. */
    private suspend fun input(method: String, seen: Picture?, aimed: Boolean, fill: JSONObject.() -> Unit): String {
        if (seen == null || (aimed && moved)) return "failed"
        val params = try { JSONObject().put("input_window", seen.epoch).apply(fill) } catch (_: org.json.JSONException) { return "failed" }
        mark(method)
        val ok = suspendCancellableCoroutine { done -> owner.dispatch(method, params) { if (done.isActive) done.resume(it) } }
        if (method == "drag" || method == "press_key") moved = true
        return if (ok) "done" else "failed"
    }

    private suspend fun picture(): Picture? {
        repeat(3) {
            owner.observe()
            val epoch = owner.generation
            val shot = shoot()
            if (shot != null) {
                val (width, height) = SkydiveVideo.captureSize(shot.width, shot.height)
                val data = withContext(Dispatchers.Default) {
                    val small = Bitmap.createScaledBitmap(shot.copy(Bitmap.Config.ARGB_8888, false), width, height, true)
                    ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 75, it) }.toByteArray()
                        .let { Base64.encodeToString(it, Base64.NO_WRAP) }
                }
                if (epoch >= 0 && owner.frame(epoch, 0, width, height)) return Picture(epoch, data)
            }
            delay(350)
        }
        return null
    }

    private suspend fun shoot(): Bitmap? = withTimeoutOrNull(3_000) {
        suspendCancellableCoroutine { done ->
            ax.takeScreenshot(Display.DEFAULT_DISPLAY, ax.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) = result.hardwareBuffer.use {
                    val bitmap = Bitmap.wrapHardwareBuffer(it, result.colorSpace)
                    if (done.isActive) done.resume(bitmap)
                }
                override fun onFailure(code: Int) { if (done.isActive) done.resume(null) }
            })
        }
    }

    override fun close() {
        wanted = false
        scope.cancel()
        ears.close()
    }
}
