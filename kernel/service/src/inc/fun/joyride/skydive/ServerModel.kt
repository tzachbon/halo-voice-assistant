package inc.`fun`.joyride.skydive

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.SystemClock
import android.speech.SpeechRecognizer
import android.util.Base64
import android.util.Log
import android.view.Display
import inc.`fun`.joyride.Briefing
import inc.`fun`.joyride.ChatLogin
import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.PhoneCommand
import inc.`fun`.joyride.ServerSettings
import inc.`fun`.joyride.Skills
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.coroutines.resume

/** Answers with a ChatGPT model or the user's own server: speech to text, one request with a picture, its actions, then a new picture. */
internal class ServerModel(private val owner: SkydiveForeground, private val ax: SkydiveWindows, private val settings: ServerSettings,
    private val language: () -> String) : AssistantModel, Listener.Events {
    private companion object {
        // About two minutes. A game or a long form needs many, and the user can always stop it or say "go on".
        const val STEPS = 40
        // Long enough for most screens to finish changing. Android also refuses screenshots less than 333 ms apart.
        const val SETTLE_MS = 450L
        // A tap can open something else. Give the window time to change before the next action checks it.
        const val BETWEEN_MS = 250L
        const val ANSWER_MS = 45_000L
        const val ACTION_MS = 5_000L
        // A big app can take seconds to open, and has no window that Halo can use until then.
        const val OPENING_MS = 8_000L
    }

    private class Picture(val epoch: Long, val moves: Int, val data: String, val size: String)

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val live = Look(owner).voice == Provider.CHATGPT
    private val plan = Look(owner).brain == Provider.CHATGPT
    private val ears = if (live) Outside.now.live(owner, this) else Outside.now.ears(owner, this)
    private lateinit var chat: ServerChat
    private var wanted = false
    private var task: Job? = null
    // Taken while speech is still being turned into text, to save time.
    private var early: Deferred<Picture?>? = null
    // Changes when something moved, so points in an older picture are no longer safe.
    private var moves = 0

    override fun start() {
        scope.launch {
            try {
                check(ax.canCapture)
                chat = withContext(Dispatchers.IO) {
                    val briefing = Briefing.collect(owner)
                    if (plan) Outside.now.plan(ChatLogin(owner)::access, briefing) else Outside.now.chat(settings.address, settings.key(), settings.model, briefing)
                }
                ears.open()
                owner.connected(true)
            } catch (e: Exception) {
                Log.w("Joyride", "Server setup failed: " + e.javaClass.simpleName)
                val status = (e as? LiveCall.Refused)?.status
                if (status != null) Diary.note("live voice refused: $status")
                owner.end(when {
                    !live -> "Could not start. Check Settings → Providers."
                    status == 429 -> "Your ChatGPT plan has no voice time left right now."
                    else -> "The ChatGPT voice didn't start" + (status?.let { " (error $it)" } ?: "") + ". Try again, or choose another voice under Settings → Providers."
                })
            }
        }
    }

    // Each picture reads the size of the screen, and a tap checks its window again.
    override fun resize(next: Pair<Int, Int>) {}
    override fun interrupt() {}
    override fun cover() {
        moves++
    }

    private var heard = ""
    private var switching = true
    private var failures = 0
    // What Halo was doing when it asked whether to keep going. It counts for the next thing the user says.
    private var paused = ""

    private fun mark(what: String) = Diary.note(what)

    private fun forgetEarly() {
        early?.cancel()
        early = null
    }

    override fun setRecording(enabled: Boolean, applied: () -> Unit) {
        wanted = enabled
        if (!enabled) forgetEarly()
        if (!enabled) ears.cancel() else if (ears.steady || task?.isActive != true) ears.listen(language(), switching)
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
        owner.missed()
        if (wanted) ears.listen(language(), switching)
    }
    override fun failed(code: Int) {
        mark("speech recognition failed: $code")
        forgetEarly()
        owner.missed()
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

    override fun speak(text: String): Boolean {
        return live && ears.speak(text)
    }
    override val talks get() = live
    override fun read(line: String, must: List<String>, told: ((Boolean) -> Unit)?) = live && ears.read(line, must, told)
    override val reading get() = ears.reading
    override fun cut() = ears.cut()
    override fun note(text: String) = ears.note(text)
    override val hears get() = true
    override fun approved(question: Question) {
        mark("approved by touch")
        if (!ears.steady) ears.cancel()
        turn { go(question) }
    }

    private suspend fun go(question: Question) {
        if (!question.act()) return
        delay(SETTLE_MS)
        work("${question.after} Do what is left of the request, if anything: $doing", null, doing)
    }

    // The workflow that is being followed. A long one can outlast the conversation that is kept.
    private var workflow = ""
    // The user's own request, also after a yes.
    private var doing = ""

    override val linger get() = if (live) 2_500L else 0L

    override fun heard(text: String, said: String) {
        mark("text ready")
        failures = 0
        // Such as a question about which contact, or that a message was sent or cancelled.
        val line = owner.told
        owner.told = ""
        val unfinished = paused
        paused = ""
        heard = said
        Voices.spoken(language(), said)?.let(owner::follow)
        // That picture shows the card.
        if (owner.carding) forgetEarly()
        val question = owner.question()
        val first = early
        early = null
        turn {
            if (question == null && owner.pending && (Consent.refuses(said, true) || Consent.refuses(said, false))) {
                first?.cancel()
                owner.cancelPending()
            } else if (question != null && question.refused(said)) {
                first?.cancel()
                owner.tell(Phrases.cancelled)
            } else if (question != null && question.agreed(said)) {
                // The server has no part in this, so it cannot change who or what.
                first?.cancel()
                go(question)
            } else if (Consent.closes(said)) {
                // Works also when the server does not.
                first?.cancel()
                // It was not a yes, so the user hears that nothing was sent.
                if (question != null) owner.tell(Phrases.cancelled)
                // After "thanks, bye" a text the user agreed to is still sent. "Stop" and "close" cancel it.
                owner.leave(keep = Consent.parts(said))
            } else work((if (line.isEmpty()) text else "Halo told the user: $line\n\nThe user: $text") + if (unfinished.isEmpty()) "" else
                "\n\n(Halo paused this task to ask whether to keep going. Continue it if the user wants that, in any words: $unfinished)", first,
                if (unfinished.isEmpty()) text else "$unfinished The user then said: $text")
        }
    }

    private fun turn(body: suspend () -> Unit) {
        // Someone who can interrupt can also ask for something else before the last request is done.
        val last = task
        task = scope.launch {
            last?.cancelAndJoin()
            owner.working(true)
            try { body() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                mark("server request failed: " + e.javaClass.simpleName + ((e as? ServerChat.Refused)?.let { " ${it.status}" } ?: ""))
                val status = (e as? ServerChat.Refused)?.status
                owner.tell(if (plan) Phrases.planFailed(status) else when (status) {
                    null -> Phrases.serverFailed
                    401, 403 -> Phrases.serverRefused
                    else -> Phrases.serverError(status)
                })
            } finally { owner.working(false) }
            task = null
            ears.done()
            // A spoken answer pauses the microphone and opens it again itself.
            if (wanted) ears.listen(language(), switching)
        }
    }

    /** [root] is what the user asked for, when [request] says more. */
    private suspend fun work(request: String, first: Deferred<Picture?>?, root: String = request) {
        doing = root
        workflow = ""
        var text = request
        var next = first?.await() ?: picture()
        repeat(STEPS) {
            val seen = next
            mark(if (seen == null) "asking without a picture" else "asking")
            val body = chat.ask("$text\n\n" + (seen?.let { "(The picture is ${it.size} pixels.)" } ?: ServerChat.HIDDEN), seen?.data)
            val calls = chat.read(send(body))
            mark("answered " + calls.joinToString(" ") { ServerChat.known(it.name) })
            if (calls.isEmpty()) return owner.tell(Phrases.serverFailed)
            var over = false
            var dropped = false
            var said = false
            var told = 0
            try { for ((i, call) in calls.withIndex()) {
                if (i > 0 && !dropped) delay(BETWEEN_MS)
                val before = owner.told
                val outcome = if (dropped) "skipped" else act(call, seen)
                // An answer ends the turn, but not before the rest of the same request ran.
                if (outcome == "finished" || outcome == "stopped") over = true
                said = outcome == "said"
                // The screen is not what the model saw, so the rest was aimed at something else.
                if (outcome in listOf("failed", "stopped", "skipped")) dropped = true
                chat.result(call, if (owner.told == before) outcome else "$outcome. Halo told the user: ${owner.told}")
                told++
            } } finally {
                // An interrupted answer would otherwise make the server refuse the next request.
                for (call in calls.drop(told)) chat.result(call, "stopped, because the user said something else")
            }
            if (over || said) return
            delay(SETTLE_MS)
            next = picture(acted = true) ?: return owner.tell(Phrases.cannotSee)
            // A long task can outlast the conversation that is kept.
            text = "The screen now. The request was: $root" +
                if (workflow.isEmpty()) "" else "\nYou are following the workflow $workflow. Load it again if you no longer see its steps."
        }
        mark("step limit")
        paused = root
        owner.tell(Phrases.tooManySteps)
        // Any spoken answer works as well, and goes to the server in the user's own words.
        owner.show(Card(Phrases.tooManySteps, "", "", Phrases.keepGoing, Phrases.stopHere) { how ->
            if (how == Card.Answer.YES) {
                paused = ""
                if (!ears.steady) ears.cancel()
                turn { work("The user wants you to keep going with this task: $root", null, root) }
            } else if (how == Card.Answer.NO) {
                paused = ""
                owner.tell(Phrases.stopped)
            }
        })
    }

    /** Stopping the session or waiting too long also ends the transfer. */
    private suspend fun send(body: JSONObject): JSONObject = withTimeoutOrNull(ANSWER_MS) {
        val answer = async(Dispatchers.IO) { chat.send(body) { isActive } }
        try { answer.await() } catch (e: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) { chat.abort() }
            throw e
        }
    } ?: throw IOException()

    /** "finished" ends the turn, "said" ends it unless more follows. "failed", "skipped" and "stopped" drop the rest of this reply. */
    private suspend fun act(call: ToolCall, seen: Picture?): String {
        val a = call.arguments
        if (!call.complete) return "failed"
        fun command(verb: String, target: String, text: String = "") = PhoneCommand(verb, call.text(target), call.text(text))
        return when (call.name) {
            "reply" -> "finished".also { owner.answer(call.text("text")) }
            "done" -> "finished"
            "close" -> "finished".also { owner.leave(keep = false) }
            // Halo asks about it or waits before it runs, so nothing that follows can count on it.
            "call", "sms", "whatsapp" -> {
                owner.observe()
                if (seen == null) return "stopped".also { owner.tell(Phrases.cannotSee) }
                // The next picture lets the model ask again.
                if (outdated(seen.epoch, owner.generation)) return "skipped"
                run(command(call.name, "who", if (call.name == "call") "" else "message"), heard)
                "stopped"
            }
            "remember" -> "said".also { run(command("remember", "note")) }
            "forget" -> "said".also { run(command("forget", "words")) }
            // Halo asks the user, so nothing follows until they answer.
            "offer_to_remember" -> "stopped".also { owner.offerMemory(call.text("note")) }
            "save_workflow" -> "stopped".also { owner.saveWorkflow(call.text("title"), call.text("description"), call.text("steps"), a.optBoolean("asked")) }
            "delete_workflow" -> "stopped".also { owner.deleteWorkflow(call.text("name")) }
            "use_workflow" -> Skills(owner).find(call.text("name"))?.let {
                workflow = it.title
                "The steps of ${it.title}:\n${it.steps}"
            } ?: "There is no such workflow. Tell the user."
            "change_setting" -> "said".also { run(command("set", "setting", "value")) }
            // Halo has already said why when nothing opened.
            "open_app" -> {
                moves++
                if (run(command("open", "name"))) "done" else "stopped"
            }
            "tap" -> input("click", seen, true) { put("x", a.getInt("x")).put("y", a.getInt("y")) }
            "tap_critical" -> input("click", seen, true) {
                put("x", a.getInt("x")).put("y", a.getInt("y")).put("question", call.text("question")).put("details", call.text("details"))
            }
            "swipe" -> input("drag", seen, true) {
                put("from_x", a.getInt("x1")).put("from_y", a.getInt("y1")).put("to_x", a.getInt("x2")).put("to_y", a.getInt("y2"))
            }
            "type_text" -> input("type_text", seen, false) { put("text", a.getString("text")) }
            "go_back" -> input("press_key", seen, false) { put("key", "back") }
            else -> "failed"
        }
    }

    /** Waits until Halo knows what to say, so the server learns that too. True when an app came to the front. */
    private suspend fun run(command: PhoneCommand, request: String? = null): Boolean = suspendCancellableCoroutine { done ->
        owner.run(command, request) { if (done.isActive) done.resume(it) }
    }

    /** The session refuses it when the window is no longer the one in the picture. */
    private suspend fun input(method: String, seen: Picture?, aimed: Boolean, fill: JSONObject.() -> Unit): String {
        if (seen == null) return "failed"
        if (aimed && seen.moves != moves) return "skipped"
        val params = try { JSONObject().put("input_window", seen.epoch).apply(fill) } catch (_: org.json.JSONException) { return "failed" }
        val ok = withTimeoutOrNull(ACTION_MS) {
            suspendCancellableCoroutine { done -> owner.dispatch(method, params) { if (done.isActive) done.resume(it) } }
        } == true
        // The next point needs a new picture. Typing goes to the focused field, so it can follow.
        if (method != "type_text") moves++
        // The rest waits for the answer. After a yes, Halo presses it itself.
        return if (ok) "done" else if (owner.carding) "stopped" else "failed"
    }

    /** After Halo [acted], an app can still be opening, which is worth waiting for. */
    private suspend fun picture(acted: Boolean = false): Picture? {
        val end = SystemClock.uptimeMillis() + OPENING_MS
        var left = 3
        var opening = false
        while (left > 0) {
            owner.observe()
            val epoch = owner.generation
            if (epoch >= 0 && opening) {
                // The first picture of a new window is often still empty.
                opening = false
                delay(SETTLE_MS)
                continue
            }
            val before = moves
            val shot = if (epoch < 0) null else shoot()
            if (shot != null) {
                val (width, height) = SkydiveVideo.captureSize(shot.width, shot.height)
                val data = withContext(Dispatchers.Default) {
                    val small = Bitmap.createScaledBitmap(shot.copy(Bitmap.Config.ARGB_8888, false), width, height, true)
                    ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 75, it) }.toByteArray()
                        .let { Base64.encodeToString(it, Base64.NO_WRAP) }
                }
                if (epoch >= 0 && owner.frame(epoch, 0, width, height)) return Picture(epoch, before, data, "${width}x$height")
            }
            if (epoch < 0 && acted && ax.opening && SystemClock.uptimeMillis() < end) opening = true else left--
            delay(350)
        }
        mark("no picture" + if (owner.generation < 0) ": ${ax.hidden}" else "")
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
