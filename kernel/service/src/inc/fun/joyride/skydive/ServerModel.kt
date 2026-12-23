package inc.`fun`.joyride.skydive

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.speech.SpeechRecognizer
import android.util.Base64
import android.util.Log
import android.view.Display
import inc.`fun`.joyride.Briefing
import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.PhoneCommand
import inc.`fun`.joyride.ServerSettings
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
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
        const val ANSWER_MS = 45_000L
        const val ACTION_MS = 5_000L
    }

    private class Picture(val epoch: Long, val data: String, val size: String)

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

    private val consent = Consent()
    private var switching = true
    private var failures = 0

    private fun mark(what: String) = Diary.note(what)

    private fun forgetEarly() {
        early?.cancel()
        early = null
    }

    override fun setRecording(enabled: Boolean, applied: () -> Unit) {
        wanted = enabled
        if (!enabled) forgetEarly()
        if (!enabled) ears.cancel() else if (task?.isActive != true) ears.listen(language(), switching)
        applied()
    }

    override fun loud(level: Float) = owner.heard(DoubleArray(VoiceSpectrum.BANDS) { level.toDouble() })
    override fun ended() {
        mark("speech ended")
        forgetEarly()
        early = scope.async { picture() }
    }
    override fun nothing() {
        mark("nothing heard")
        failures = 0
        forgetEarly()
        if (wanted) ears.listen(language(), switching)
    }
    override fun failed(code: Int) {
        mark("speech recognition failed: $code")
        forgetEarly()
        failures++
        // Android can only switch between languages that are both installed.
        if (code == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || code == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) switching = false
        when {
            // A missing language or a short network problem. Try again without switching languages.
            failures <= 3 -> scope.launch {
                delay(500L * failures)
                if (wanted && task?.isActive != true) ears.listen(language(), switch = false)
            }
            failures == 4 -> {
                owner.tell(Phrases.cannotHear)
                scope.launch {
                    delay(6_000)
                    owner.end("Speech recognition failed ($code)")
                }
            }
        }
    }

    override fun heard(text: String) {
        mark("text ready")
        failures = 0
        // Such as a question about which contact, or that a message was sent or cancelled.
        val line = owner.told
        owner.told = ""
        consent.heard(text)
        val first = early
        early = null
        task = scope.launch {
            try { work(if (line.isEmpty()) text else "Halo told the user: $line\n\nThe user: $text", first) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                mark("server request failed: " + e.javaClass.simpleName + ((e as? ServerChat.Refused)?.let { " ${it.status}" } ?: ""))
                val status = (e as? ServerChat.Refused)?.status
                owner.tell(when (status) {
                    null -> Phrases.serverFailed
                    401, 403 -> Phrases.serverRefused
                    else -> Phrases.serverError(status)
                })
            }
            task = null
            // A spoken answer pauses the microphone and opens it again itself.
            if (wanted) ears.listen(language(), switching)
        }
    }

    private suspend fun work(request: String, first: Deferred<Picture?>?) {
        var text = request
        val cancels = owner.cancels
        var next = first?.await() ?: picture()
        repeat(STEPS) {
            val seen = next
            owner.working()
            mark("asking")
            val body = chat.ask(if (seen == null) text else "$text\n\n(The picture is ${seen.size} pixels.)", seen?.data)
            val calls = chat.read(send(body))
            mark("answered with ${calls.size}")
            if (calls.isEmpty()) return owner.tell(Phrases.serverFailed)
            var over = false
            var dropped = false
            var said = false
            for ((i, call) in calls.withIndex()) {
                if (i > 0 && !dropped) delay(BETWEEN_MS)
                // What follows can depend on a call or message, such as an answer that it was sent.
                while (i > 0 && owner.pending) delay(BETWEEN_MS)
                val before = owner.told
                // The user cancelled what this answer started, so nothing else in it may run.
                if (owner.cancels != cancels) { dropped = true; over = true }
                val outcome = if (dropped) "skipped" else act(call, seen)
                // A call, a text or an answer ends the turn, but not before the rest of the same request ran.
                if (outcome == "finished" || outcome == "stopped") over = true
                said = outcome == "said"
                // The screen is not what the model saw, so the rest was aimed at something else.
                if (outcome in listOf("failed", "stopped", "skipped")) dropped = true
                chat.result(call, if (owner.told == before) outcome else "$outcome. Halo told the user: ${owner.told}")
            }
            if (over || said) return
            delay(SETTLE_MS)
            next = picture() ?: return owner.tell(Phrases.cannotSee)
            text = "The screen now."
        }
        owner.tell(Phrases.tooManySteps)
    }

    /** Stopping the session or waiting too long also ends the transfer. */
    private suspend fun send(body: JSONObject): JSONObject = withTimeoutOrNull(ANSWER_MS) {
        val answer = async(Dispatchers.IO) { chat.send(body) { isActive } }
        try { answer.await() } catch (e: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) { chat.abort() }
            throw e
        }
    } ?: throw IOException()

    /** Contacts someone the user asked for. Otherwise Halo asks first. */
    private fun contact(verb: String, call: ToolCall, opened: () -> Unit = {}) {
        val who = call.text("who")
        val text = if (verb == "call") "" else call.text("message")
        val person = consent.allows(verb, who)
        if (person == null) {
            consent.asking(verb, who)
            return owner.tell(Phrases.confirmPerson(verb == "call", who))
        }
        owner.run(PhoneCommand(verb, person, text), { consent.asking(verb, person, it, message = verb != "call" && text.isEmpty()) }, opened)
    }

    /** "finished" ends the turn, "said" ends it unless more follows. "failed", "skipped" and "stopped" drop the rest of this reply. */
    private suspend fun act(call: ToolCall, seen: Picture?): String {
        val a = call.arguments
        if (!call.complete) return "failed"
        fun command(verb: String, target: String, text: String = "") = PhoneCommand(verb, call.text(target), call.text(text))
        return when (call.name) {
            "reply" -> "finished".also { owner.answer(call.text("text")) }
            "done" -> "finished"
            // One question at a time, or a yes could mean either.
            "call", "sms" -> contact(call.name, call).let { if (consent.waiting) "stopped" else "finished" }
            "remember" -> "said".also { owner.run(command("remember", "note")) }
            "forget" -> "said".also { owner.run(command("forget", "words")) }
            "change_setting" -> "said".also { owner.run(command("set", "setting", "value")) }
            // Halo has already said why when nothing opened.
            "whatsapp", "open_app" -> {
                var opened = false
                moved = true
                if (call.name == "open_app") owner.run(command("open", "name"), opened = { opened = true })
                else contact("whatsapp", call) { opened = true }
                if (opened) "done" else "stopped"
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
        if (seen == null) return "failed"
        if (aimed && moved) return "skipped"
        val params = try { JSONObject().put("input_window", seen.epoch).apply(fill) } catch (_: org.json.JSONException) { return "failed" }
        val ok = withTimeoutOrNull(ACTION_MS) {
            suspendCancellableCoroutine { done -> owner.dispatch(method, params) { if (done.isActive) done.resume(it) } }
        } == true
        // The next point needs a new picture. Typing goes to the focused field, so it can follow.
        if (method != "type_text") moved = true
        return if (ok) "done" else "failed"
    }

    private suspend fun picture(): Picture? {
        repeat(3) {
            owner.observe()
            val epoch = owner.generation
            // From here on, a change also makes this picture old.
            moved = false
            val shot = shoot()
            if (shot != null) {
                val (width, height) = SkydiveVideo.captureSize(shot.width, shot.height)
                val data = withContext(Dispatchers.Default) {
                    val small = Bitmap.createScaledBitmap(shot.copy(Bitmap.Config.ARGB_8888, false), width, height, true)
                    ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 75, it) }.toByteArray()
                        .let { Base64.encodeToString(it, Base64.NO_WRAP) }
                }
                if (epoch >= 0 && owner.frame(epoch, 0, width, height)) return Picture(epoch, data, "${width}x$height")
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
