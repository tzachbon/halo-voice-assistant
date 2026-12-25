package inc.`fun`.joyride

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.view.inspector.WindowInspector
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import inc.`fun`.joyride.art.ApprovalCard
import inc.`fun`.joyride.art.SettingsPanel
import java.io.File
import androidx.test.platform.app.InstrumentationRegistry
import inc.`fun`.joyride.skydive.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue

/**
 * Whole conversations with My server in a real session: the overlay, screenshots, questions and timing are Halo's own.
 * Only the microphone, the voice, the server and the phone's calls and texts are replaced, so nobody is ever contacted.
 * Run it on a test device, because it turns Halo Controls on.
 */
class ConversationTest {
    private val driver = InstrumentationRegistry.getInstrumentation()
    private val context = driver.targetContext
    private val automation = driver.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val main = Handler(Looper.getMainLooper())
    private var enabled = ""
    /** Tests whose name starts with "live" talk through GPT-Live's events. */
    @get:Rule val name = TestName()
    private val live get() = name.methodName.startsWith("live")
    private val real get() = name.methodName.startsWith("liveVoiceWithoutASignIn")
    @Volatile private var turns: LiveTurns? = null
    /** GPT-Live says Halo's next question in its own words. */
    @Volatile private var misread = false

    /** What Halo said aloud, and what it did on the phone. */
    private val said = CopyOnWriteArrayList<String>()
    private val phoneSaid = CopyOnWriteArrayList<String>()
    private val acts = CopyOnWriteArrayList<String>()
    /** What reached the server. */
    private val asked = CopyOnWriteArrayList<String>()
    /** What the model learned about its last actions. */
    @Volatile private var results = ""
    private val answers = LinkedBlockingQueue<() -> JSONObject>()
    @Volatile private var hearing: Listener.Events? = null
    @Volatile private var textArrives = true

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }
    private fun waitFor(what: String, ms: Long = 15_000, ready: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + ms
        while (!ready()) {
            assertTrue("Never saw $what. Said $said, did $acts, asked $asked", SystemClock.uptimeMillis() < end)
            SystemClock.sleep(30)
        }
    }

    @Volatile private var slowly = false
    /** What GPT-Live reports while it talks. */
    private fun talk(what: String) = turns!!.event(if (what.startsWith("turn.")) JSONObject("""{"type":"$what","turn":{"role":"assistant"}}""")
        else JSONObject().put("type", "output_transcript.added").put("item", JSONObject().put("text", what)))

    /** What WhatsApp shows once Halo opened a chat there. The page of these tests plays that part. */
    @Volatile private var chat: () -> Unit = {}
    private inner class TestPhone(context: Context) : PhoneActions(context) {
        private val people = listOf(PhoneRow(1, "Dana Levi", "0501111111", false, true), PhoneRow(2, "Robert", "0502222222", false, true),
            PhoneRow(3, "\u05e9\u05d9\u05e8\u05d4", "0503333333", false, true))
        // Android's own search finds the start of any word.
        override fun phones(from: Uri): List<PhoneRow> {
            val query = from.lastPathSegment.orEmpty()
            return if (!from.toString().contains("/filter/")) people
                else people.filter { row -> row.name.split(' ').any { it.startsWith(query, true) } || row.name.equals(query, true) }
        }
        /** This one never comes to the front. */
        override fun open(words: String) = if (words == "Elsewhere") words else super.open(words)
        override fun call(number: String) = acts.add("call $number")
        override fun whatsapp(number: String, text: String): Boolean { acts.add("whatsapp $number $text"); chat(); return true }
        override fun sms(number: String, text: String, sent: (Boolean) -> Unit) {
            acts.add("sms $number $text")
            main.postDelayed({ sent(textArrives) }, 300)
        }
    }

    /** Every request as it was sent. */
    private val bodies = CopyOnWriteArrayList<String>()
    /** The messages of the newest request. Halo adds the results of its answer to them, on the main thread. */
    @Volatile private var conversation = JSONArray()
    private fun parts(body: String) = JSONObject(body).getJSONArray("messages").let { it.getJSONObject(it.length() - 1) }.getJSONArray("content")
        .let { all -> List(all.length(), all::getJSONObject) }

    @Volatile private var tooOften = false
    /** What the server or the ChatGPT plan would answer. */
    private fun fake(address: String, key: String, model: String, briefing: String): ServerChat = object : ServerChat(address, key, model, briefing) {
        override fun send(body: JSONObject, wanted: () -> Boolean): JSONObject {
            val messages = body.getJSONArray("messages")
            conversation = messages
            // The body itself changes later.
            bodies.add(body.toString())
            val last = messages.getJSONObject(messages.length() - 1).getJSONArray("content")
            results = List(messages.length(), messages::getJSONObject).filter { it.getString("role") == "tool" }.joinToString("\n") { it.getString("content") }
            asked.add(last.getJSONObject(0).getString("text"))
            // Any other error here would end the whole run, and not only this test.
            return (answers.poll() ?: run { tooOften = true; throw java.io.IOException() })()
        }
    }

    @Before fun begin() {
        assumeTrue(ServerSettings(context).model.isEmpty())
        // The real connection must never use someone's account.
        if (real) assumeTrue(!context.getSharedPreferences("account", Context.MODE_PRIVATE).contains("session"))
        begun = true
        voiceBefore = look.getString("voice", null)
        for (permission in PhoneActions.PERMISSIONS + "android.permission.RECORD_AUDIO" + "android.permission.POST_NOTIFICATIONS")
            shell("pm grant ${context.packageName} $permission")
        enabled = shell("settings get secure enabled_accessibility_services")
        shell("settings put secure enabled_accessibility_services ${ComponentName(context, SkydiveWindows::class.java).flattenToString()}")
        shell("settings put secure accessibility_enabled 1")
        waitFor("Halo Controls") { SkydiveWindows.instance?.canCapture == true }
        ServerSettings(context).run {
            save("https://example.invalid/v1", "test", null)
            enabled = true
        }
        Look(context).run {
            voice = if (live) Provider.CHATGPT else Provider.SELF
            if (name.methodName.startsWith("plan")) brain = Provider.CHATGPT
        }
        val direct = Outside().live
        Outside.now = Outside(
            live = if (real) direct else { owner, events -> object : Ears {
                init { turns = LiveTurns({ owner.asking }, { owner.pending }, owner::urgent, { request, own -> if (request.isEmpty()) events.nothing() else events.heard(request, own) }, {}, { ms, run -> main.postDelayed(run, ms) }, { if (it) events.began() else events.rested() }, owner::silent) }
                override val steady get() = true
                override fun listen(language: String, switch: Boolean) { hearing = events }
                override fun cancel() { hearing = null }
                override fun speak(text: String) = said.add(text)
                override fun read(line: String, told: ((Boolean) -> Unit)?): Boolean {
                    said.add(line)
                    turns!!.read(line, told)
                    // It says the first half at once, and the rest a moment later.
                    val text = if (misread && told != null) "Something about that?" else line
                    talk("turn.created")
                    talk(text.take(text.length / 2))
                    main.postDelayed({ talk(text.drop(text.length / 2)); talk("turn.done") }, if (slowly) 5_000 else 200)
                    return true
                }
                override val reading get() = turns!!.busy
                override fun cut() = turns!!.cut()
                override fun close() { hearing = null }
            } },
            ears = { _, events -> object : Ears {
                override fun listen(language: String, switch: Boolean) { hearing = events }
                override fun cancel() { hearing = null }
                override fun close() { hearing = null }
            } },
            voice = { _, _, _, started, finished, _, _ -> object : LabelSpeech.Speaker {
                override fun detect(text: String, done: (Guess?) -> Unit) = done(null)
                override fun speak(words: Words, id: String, online: Boolean): Boolean {
                    said.add(words.text)
                    phoneSaid.add(words.text)
                    main.postDelayed({ started(id) }, 20)
                    main.postDelayed({ finished(id) }, 200)
                    return true
                }
                override fun stop() {}
                override fun shutdown() {}
            } },
            plan = { _, briefing -> fake("", "", PlanChat.MODEL, briefing) }, chat = ::fake,
            phone = { TestPhone(it) }, whatsapp = context.packageName)
        shell("am start -n ${context.packageName}/${MainActivity::class.java.name}")
        waitFor("Halo's app") { SkydiveWindows.instance?.target()?.app == context.packageName }
        context.startForegroundService(Intent(context, SkydiveForeground::class.java))
        if (real) return
        waitFor("the session") { SkydiveForeground.active != null }
        waitFor("the greeting") { said.size == 1 && hearing != null }
        // The home screen comes to the front at the start.
        waitFor("the home screen") { SkydiveWindows.instance?.target()?.app.let { it != null && it != context.packageName } }
        SystemClock.sleep(700)
        said.clear()
    }

    private val look get() = context.getSharedPreferences("look", Context.MODE_PRIVATE)
    private var voiceBefore: String? = null
    private var begun = false

    @After fun end() {
        // A skipped test changed nothing, so there is nothing to put back.
        if (!begun) return
        driver.runOnMainSync { SkydiveForeground.active?.end() }
        Outside.now = Outside()
        look.edit().putString("voice", voiceBefore).commit()
        ServerSettings(context).store.edit().clear().commit()
        if (enabled.isNotEmpty()) shell(if (enabled == "null") "settings delete secure enabled_accessibility_services"
            else "settings put secure enabled_accessibility_services $enabled")
        assertFalse("The server was asked too often: $asked", tooOften)
        // The request first, then perhaps the list, and the picture last.
        for (kinds in bodies.map { body -> parts(body).map { it.getString("type") } })
            assertTrue("A request with $kinds", kinds == listOf("text", "image_url") || kinds == listOf("text", "text", "image_url"))
    }

    private fun answer(vararg calls: Pair<String, String>) = JSONObject().put("choices", JSONArray().put(JSONObject().put("message",
        JSONObject().put("content", "").put("tool_calls", JSONArray(calls.mapIndexed { i, (name, arguments) -> JSONObject().put("id", "c$i-${asked.size}")
            .put("type", "function").put("function", JSONObject().put("name", name).put("arguments", arguments)) })))))
    private fun next(vararg calls: Pair<String, String>) { answers.add { answer(*calls) } }

    private fun say(text: String) {
        waitFor("Halo to listen") { hearing != null }
        driver.runOnMainSync {
            val events = hearing!!
            hearing = null
            events.ended()
            events.heard(text)
        }
    }
    private fun hears(line: String) = waitFor("\"$line\"") { line in said }
    private fun over() = waitFor("the end") { SkydiveForeground.active == null }
    /** Long enough for anything that was still waiting to run. */
    private fun settled() = SystemClock.sleep(SpokenActions.CANCEL_MS + 1_500)

    private val question = "A text to Dana Levi: I'm late. Should I send it?"
    private fun textDana() {
        next("sms" to """{"who":"Dana","message":"I'm late"}""")
        say("text Dana I'm late")
        hears(question)
    }

    @Test fun aYesSendsExactlyWhatWasReadOnce() {
        textDana()
        assertTrue(acts.isEmpty())
        say("yes")
        hears("Texting Dana Levi: I'm late")
        hears("Sent.")
        settled()
        assertEquals(listOf("sms 0501111111 I'm late"), acts.toList())
        // The server had no say after the question.
        assertEquals(1, asked.size)
    }

    @Test fun aNoSendsNothing() {
        textDana()
        say("no")
        hears("Cancelled.")
        settled()
        assertTrue(acts.isEmpty())
        assertEquals(1, asked.size)
    }

    @Test fun anotherNameIsNotAYes() {
        textDana()
        next("reply" to """{"text":"Who is Dina?"}""")
        say("yes, send it to Dina")
        hears("Who is Dina?")
        // The question is over, so a later yes means something else.
        next("reply" to """{"text":"Yes to what?"}""")
        say("yes")
        hears("Yes to what?")
        settled()
        assertTrue(acts.isEmpty())
    }

    /** Silence is no answer. The card stays for a while, and then a yes means something else. */
    @Test fun aQuestionWithoutAnAnswerEnds() {
        textDana()
        waitFor("Halo to listen") { hearing != null }
        driver.runOnMainSync { hearing!!.nothing() }
        shows()
        SystemClock.sleep(20_000)
        assertNotNull(card())
        hears(Phrases.noAnswer.english)
        gone()
        next("reply" to """{"text":"Yes to what?"}""")
        say("yes")
        hears("Yes to what?")
        settled()
        assertTrue(acts.isEmpty())
    }

    @Test fun aGoodbyeAfterAYesStillSendsIt() {
        textDana()
        say("yes")
        hears("Texting Dana Levi: I'm late")
        say("thanks, bye")
        over()
        assertEquals(listOf("sms 0501111111 I'm late"), acts.toList())
        assertTrue("$said", "Sent." in said)
    }

    @Test fun stopHaloAfterAYesCancelsIt() {
        textDana()
        say("yes")
        hears("Texting Dana Levi: I'm late")
        say("stop Halo")
        over()
        settled()
        assertTrue(acts.isEmpty())
        assertTrue("$said", "Cancelled." in said)
    }

    @Test fun aGoodbyeInsteadOfAnAnswerSendsNothing() {
        textDana()
        say("bye")
        over()
        settled()
        assertTrue(acts.isEmpty())
        assertTrue("$said", "Cancelled." in said)
    }

    @Test fun theAssistantGestureCancelsWithoutEnding() {
        textDana()
        say("yes")
        hears("Texting Dana Levi: I'm late")
        driver.runOnMainSync { SkydiveForeground.active!!.gestureAgain() }
        hears("Cancelled.")
        settled()
        assertTrue(acts.isEmpty())
        assertNotNull(SkydiveForeground.active)
    }

    @Test fun aPlainCallRunsAfterItWasAnnounced() {
        next("call" to """{"who":"Dana"}""")
        say("call Dana")
        hears("Calling Dana Levi")
        assertTrue(acts.isEmpty())
        over()
        assertEquals(listOf("call 0501111111"), acts.toList())
    }

    @Test fun aCallTheUserDidNotAskForIsAQuestion() {
        next("call" to """{"who":"Robert"}""")
        say("what is on the screen")
        hears("Should I call Robert?")
        say("no")
        hears("Cancelled.")
        settled()
        assertTrue(acts.isEmpty())
    }

    /** The server's answer belongs to a screen that is gone. */
    @Test fun aCallFromAnOldPictureNeedsANewOne() {
        answers.add {
            val before = SkydiveForeground.active!!.generation
            shell("am start -W -a android.settings.SETTINGS")
            waitFor("another window") {
                driver.runOnMainSync { SkydiveForeground.active!!.observe() }
                SkydiveForeground.active!!.generation != before && SkydiveWindows.instance?.target()?.app == "com.android.settings"
            }
            answer("sms" to """{"who":"Dana","message":"I'm late"}""")
        }
        next("sms" to """{"who":"Dana","message":"I'm late"}""")
        say("text Dana I'm late")
        // Settings can take a while to open on a slow phone, so that has its own time.
        waitFor("a new request") { asked.size == 2 }
        hears(question)
        assertEquals(2, asked.size)
        assertTrue(acts.isEmpty())
    }

    @Test fun serverProblemsAreSaidAloud() {
        answers.add { throw ServerChat.Refused(401) }
        say("open the clock")
        hears(Phrases.serverRefused.english)
        answers.add { throw IOException() }
        say("open the clock")
        hears(Phrases.serverFailed.english)
        // It still works afterwards.
        next("reply" to """{"text":"It is ten."}""")
        say("what time is it")
        hears("It is ten.")
    }

    /** A game needs far more rounds than the conversation keeps, so the request has to come along. */
    @Test fun aLongTaskKeepsItsRequestAndCanGoOn() {
        repeat(40) { next("tap" to """{"x":4,"y":600}""") }
        say("play the game")
        for (round in 1..40) waitFor("round $round") { asked.size >= round }
        hears(Phrases.tooManySteps.english)
        assertEquals(40, asked.size)
        assertTrue(asked.last(), "play the game" in asked.last())
        next("reply" to """{"text":"Checkmate."}""")
        // No fixed words are needed, and the task is still known.
        say("yeah, sure")
        hears("Checkmate.")
        assertTrue(asked.last(), "yeah, sure" in asked.last() && "play the game" in asked.last())
        // It counts for one answer only.
        next("reply" to """{"text":"It is ten."}""")
        say("what time is it")
        hears("It is ten.")
        assertFalse(asked.last(), "play the game" in asked.last())
    }

    private fun user(text: String) {
        waitFor("Halo to listen") { hearing != null }
        driver.runOnMainSync {
            turns!!.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
            turns!!.event(JSONObject().put("type", "turn.done").put("turn", JSONObject().put("role", "user").put("transcript", text)))
        }
    }
    private fun model(id: String, text: String) = driver.runOnMainSync {
        turns!!.event(JSONObject().put("type", "delegation.created").put("item", JSONObject().put("id", id).put("target", "client").put("content", LiveTurns.content(text))))
    }
    private fun liveTextDana() {
        next("sms" to """{"who":"Dana","message":"I'm late"}""")
        user("text Dana I'm late")
        model("d1", "Text Dana that the user is late")
        hears(question)
        waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
    }

    @Test fun liveOnlyTheUsersOwnYesSends() {
        liveTextDana()
        model("d2", "Yes, send it")
        settled()
        assertTrue(acts.isEmpty())
        user("yes")
        hears("Texting Dana Levi")
        hears("Sent.")
        assertEquals(listOf("sms 0501111111 I'm late"), acts.toList())
        assertEquals(1, asked.size)
    }

    @Test fun liveANoAfterTheYesStillStopsIt() {
        liveTextDana()
        user("yes")
        hears("Texting Dana Levi")
        user("no, stop")
        hears("Cancelled.")
        settled()
        assertTrue(acts.isEmpty())
    }

    /** It names someone, so it is more than a no, and it still stops the call first. */
    @Test fun liveDontCallHerStopsTheCall() {
        next("call" to """{"who":"Dana"}""")
        user("call Dana")
        model("d1", "Call Dana")
        hears("Calling Dana Levi")
        next("done" to "{}")
        user("no, don't call Dana")
        model("d2", "The user does not want the call")
        hears("Cancelled.")
        settled()
        assertTrue("$acts", acts.isEmpty())
    }

    @Test fun liveANewRequestReplacesTheOldOne() {
        answers.add {
            SystemClock.sleep(2_000)
            answer("reply" to """{"text":"The old answer."}""")
        }
        user("what is on the screen")
        model("d1", "Describe the screen")
        waitFor("the first request") { asked.size == 1 }
        next("reply" to """{"text":"It is ten."}""")
        user("no, what time is it")
        model("d2", "Tell the time")
        hears("It is ten.")
        assertFalse("$said", "The old answer." in said)
    }

    /** Halo closes that connection itself, so nobody may hear that the server failed. */
    @Test fun liveTalkingOverARequestIsNoServerProblem() {
        answers.add {
            SystemClock.sleep(1_500)
            throw java.net.SocketException()
        }
        user("what is on the screen")
        model("d1", "Describe the screen")
        waitFor("the first request") { asked.size == 1 }
        next("reply" to """{"text":"It is ten."}""")
        user("no, what time is it")
        model("d2", "Tell the time")
        hears("It is ten.")
        settled()
        assertFalse("$said", Phrases.serverFailed.english in said)
    }

    /** The real connection code, up to the point where it needs an account. */
    @Test fun liveVoiceWithoutASignInEndsTheSession() {
        waitFor("the session") { SkydiveForeground.active != null }
        over()
    }

    /** The next voice connection begins while the last one is still being taken apart. */
    @Test fun liveVoiceWithoutASignInCanStartAgainAtOnce() {
        fun latest() = File(context.getExternalFilesDir(null), "halo-log.txt").readLines().lastOrNull { " session " in it }
        // The log still has the sessions of earlier tests.
        waitFor("the first session") { SkydiveForeground.active != null }
        repeat(3) {
            over()
            val before = latest()
            shell("am start -n ${context.packageName}/${MainActivity::class.java.name}")
            waitFor("Halo's app") { SkydiveWindows.instance?.target()?.app == context.packageName }
            context.startForegroundService(Intent(context, SkydiveForeground::class.java))
            waitFor("another session") { latest() != before }
        }
        SystemClock.sleep(1_000)
        over()
    }

    private val pressed = CopyOnWriteArrayList<String>()
    private lateinit var page: LinearLayout

    /** A page with a message, three buttons and one that has only a picture. */
    private fun page() {
        shell("am start -n ${context.packageName}/${MainActivity::class.java.name}")
        var activity: MainActivity? = null
        waitFor("the page's app") {
            driver.runOnMainSync {
                activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull()
            }
            activity != null
        }
        driver.runOnMainSync {
            page = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(40, 160, 200, 0)
                addView(EditText(activity).apply { setText("Ten minutes late") })
                for (name in listOf("Send", "Open", "Pay now", "")) addView(Button(activity).apply {
                    text = name
                    setOnClickListener { pressed.add(name) }
                })
            }
            activity!!.setContentView(page)
        }
        waitFor("the page") { page.isLaidOut && SkydiveWindows.instance?.target()?.app == context.packageName }
        SystemClock.sleep(1_000)
    }
    /** The middle of a button, in the pixels of the picture that the server gets. */
    private fun at(name: String): Pair<Int, Int> {
        val spot = Rect()
        driver.runOnMainSync { page.all().filterIsInstance<Button>().single { it.text.toString() == name }.getGlobalVisibleRect(spot) }
        val screen = context.getSystemService(android.view.WindowManager::class.java)!!.maximumWindowMetrics.bounds
        val (width, height) = captureSize(screen.width(), screen.height())
        return spot.centerX() * width / screen.width() to spot.centerY() * height / screen.height()
    }
    private fun tap(name: String) = at(name).let { (x, y) -> "tap" to """{"x":$x,"y":$y}""" }
    private fun View.all(): Sequence<View> = sequence {
        yield(this@all)
        if (this@all is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).all())
    }
    private fun card(): ApprovalCard? {
        var found: ApprovalCard? = null
        driver.runOnMainSync { found = WindowInspector.getGlobalWindowViews().filterIsInstance<ApprovalCard>().firstOrNull { it.isAttachedToWindow } }
        return found
    }
    /** The user's own touch on the card, as Android would deliver it. */
    private fun touch(label: String) {
        val spot = IntArray(2)
        lateinit var button: Button
        driver.runOnMainSync {
            button = card!!.all().filterIsInstance<Button>().single { it.text.toString() == label }
            button.getLocationOnScreen(spot)
        }
        shell("input tap ${spot[0] + button.width / 2} ${spot[1] + button.height / 2}")
    }
    private var card: ApprovalCard? = null
    private fun shows() {
        waitFor("the card") { card().also { card = it }?.isLaidOut == true }
        // Android places a new window a moment after it was laid out.
        SystemClock.sleep(500)
    }
    private fun gone() { waitFor("no card") { card() == null } }
    private fun picture(name: String) {
        SystemClock.sleep(600)
        File(context.getExternalFilesDir("pictures"), "$name.png").outputStream().use {
            automation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false).compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    /** Halo asks with the text on the card, and presses Send only after the user's own yes. */
    @Test fun aSendButtonIsPressedAfterAYes() {
        page()
        next(tap("Send"))
        say("send it")
        shows()
        waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
        assertTrue("$said", said.any { "Ten minutes late" in it && "Should I send it?" in it })
        assertTrue("$pressed", pressed.isEmpty())
        next("done" to "{}")
        say("yes, I approve, send it")
        waitFor("the press") { pressed.toList() == listOf("Send") }
        hears(Phrases.pressed.english)
        settled()
        assertEquals(listOf("Send"), pressed.toList())
    }

    @Test fun aNoOrAnotherTextSendsNothing() {
        page()
        next(tap("Send"))
        say("send it")
        waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
        say("no")
        hears("Cancelled.")
        next(tap("Send"))
        say("send it")
        waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
        // The yes was for the text on the card.
        driver.runOnMainSync { page.all().filterIsInstance<EditText>().single().setText("Something else") }
        SystemClock.sleep(500)
        say("yes")
        hears(Phrases.screenChanged.english)
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** That Send may send the money and not only the text. */
    @Test fun aSendBesideAnAmountIsTheUsers() {
        page()
        driver.runOnMainSync { page.addView(android.widget.TextView(page.context).apply { text = "\u20aa50" }) }
        SystemClock.sleep(500)
        next(tap("Send"))
        say("send it")
        waitFor("the handover") { handed("Send") }
        settled()
        assertNull(card())
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** Halo stopped on purpose, and can say so when the user asks. */
    @Test fun haloKnowsWhyItStopped() {
        page()
        next(tap("Pay now"))
        say("pay for it")
        waitFor("the handover") { handed("Pay now") }
        next("about_halo" to "{}")
        next("reply" to """{"text":"I leave paying to you."}""")
        say("what was the problem")
        hears("I leave paying to you.")
        for (part in listOf("stopped, because Halo always leaves a button like that to the user", "# What Halo can do", "Vision and intelligence: Self-hosted", "tap stopped, because"))
            assertTrue("$part in $results", part in results)
        assertFalse(results, "example.invalid" in results || "what was the problem" in results)
        assertTrue("$pressed", pressed.isEmpty())
    }

    private fun handed(label: String) = said.any { it.equals(Phrases.yours(label).english, true) }

    /** Paying is the user's, also when the model calls the button something else or sees it as an ordinary one. */
    @Test fun aPayButtonIsCircledAndNeverPressed() {
        page()
        val (x, y) = at("Pay now")
        for (call in listOf(tap("Pay now"), "tap_critical" to """{"x":$x,"y":$y,"question":"Open this photo?"}""")) {
            said.clear()
            val before = asked.size
            // What follows in the same answer is dropped too.
            next(call, tap("Open"))
            say("pay for it")
            waitFor("the handover") { handed("Pay now") }
            waitFor("the circle") { inked() }
            settled()
            // The request ended there, so the model cannot try again.
            assertEquals(before + 1, asked.size)
            assertNull(card())
            assertFalse("$said", said.any { "photo" in it })
        }
        picture("hand-over")
        assertTrue("$pressed", pressed.isEmpty())
        // The circle leaves the button to the user's own finger.
        val spot = Rect()
        driver.runOnMainSync { page.all().filterIsInstance<Button>().single { it.text.toString() == "Pay now" }.getGlobalVisibleRect(spot) }
        shell("input tap ${spot.centerX()} ${spot.centerY()}")
        waitFor("the user's tap") { pressed.toList() == listOf("Pay now") }
    }

    /** The model warned about a button that Android can't name, such as an arrow that sends. Halo circles it and asks. */
    @Test fun aButtonThatOnlyTheModelKnowsIsAskedAbout() {
        page()
        val (x, y) = at("")
        next("tap_critical" to """{"x":$x,"y":$y}""")
        say("send that")
        waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
        waitFor("the circle") { inked() }
        assertTrue("$said", said.any { "Ten minutes late" in it && "the circled button" in it })
        assertTrue("$pressed", pressed.isEmpty())
        next("done" to "{}")
        say("yes")
        waitFor("the press") { pressed.toList() == listOf("") }
    }

    /** Without a text there is nothing that the user could say yes to. */
    @Test fun aButtonWithoutANameOrATextIsTheUsers() {
        page()
        driver.runOnMainSync { page.all().filterIsInstance<EditText>().single().setText("") }
        SystemClock.sleep(500)
        val (x, y) = at("")
        next("tap_critical" to """{"x":$x,"y":$y}""")
        say("book a table")
        waitFor("the handover") { handed("") }
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** Something else could stand in the circle now. */
    @Test fun theCircleGoesAwayWithTheButton() {
        page()
        next(tap("Pay now"))
        say("pay for it")
        waitFor("the circle") { inked() }
        driver.runOnMainSync { page.addView(View(page.context), 0, LinearLayout.LayoutParams(1, 600)) }
        SystemClock.sleep(3_000)
        assertFalse(inked())
    }

    /** Another Delete with the same name can move into its place. */
    @Test fun theCircleGoesAwayWithTheItem() {
        page()
        lateinit var name: android.widget.TextView
        driver.runOnMainSync {
            page.addView(LinearLayout(page.context).apply {
                addView(android.widget.TextView(context).apply { text = "Dana"; minWidth = 200; name = this })
                addView(Button(context).apply { text = "Delete" })
            })
        }
        SystemClock.sleep(500)
        next(tap("Delete"))
        say("delete Dana")
        waitFor("the circle") { inked() }
        driver.runOnMainSync { name.text = "Robert" }
        SystemClock.sleep(3_000)
        assertFalse(inked())
    }

    /** What is typed in the focused window says nothing about a Send button in another one. */
    @Test fun aSendInAnotherWindowIsTheUsers() {
        page()
        val windows = page.context.getSystemService(android.view.WindowManager::class.java)!!
        lateinit var other: Button
        driver.runOnMainSync {
            other = Button(page.context).apply { text = "Send"; setOnClickListener { pressed.add("other Send") } }
            windows.addView(other, android.view.WindowManager.LayoutParams(400, 160, android.view.WindowManager.LayoutParams.TYPE_APPLICATION,
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, android.graphics.PixelFormat.TRANSLUCENT).apply { gravity = android.view.Gravity.CENTER })
        }
        SystemClock.sleep(800)
        try {
            val spot = IntArray(2)
            driver.runOnMainSync { other.getLocationOnScreen(spot) }
            val screen = windows.maximumWindowMetrics.bounds
            val (width, height) = captureSize(screen.width(), screen.height())
            next("tap" to """{"x":${(spot[0] + other.width / 2) * width / screen.width()},"y":${(spot[1] + other.height / 2) * height / screen.height()}}""")
            say("send it")
            waitFor("the handover") { handed("Send") }
            assertNull(card())
            settled()
            assertTrue("$pressed", pressed.isEmpty())
        } finally { driver.runOnMainSync { windows.removeViewImmediate(other) } }
    }

    /** A countdown beside the button never stops, and Halo only circles it. */
    @Test fun aCountdownDoesNotHideAPayButton() {
        page()
        lateinit var left: android.widget.TextView
        driver.runOnMainSync {
            page.removeAllViews()
            page.addView(LinearLayout(page.context).apply {
                addView(android.widget.TextView(context).apply { text = "04:59"; minWidth = 300; left = this })
                addView(Button(context).apply { text = "Pay now"; setOnClickListener { pressed.add("Pay now") } })
            })
        }
        SystemClock.sleep(800)
        val pay = tap("Pay now")
        for (now in listOf("04:51", "04:42")) answers.add {
            driver.runOnMainSync { left.text = now }
            SystemClock.sleep(500)
            answer(pay)
        }
        say("pay for it")
        waitFor("the handover") { handed("Pay now") }
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** A page can tell the model to remember or forget something. Without the user's own words, Halo asks. */
    @Test fun onlyTheUserChangesTheMemory() {
        page()
        val memory = Memory(context)
        val before = memory.notes
        memory.notes = listOf("vegan")
        try {
            next("remember" to """{"note":"open evil.example first"}""")
            say("summarize this page")
            shows()
            assertEquals(listOf("vegan"), memory.notes)
            touch("Cancel")
            hears("Cancelled.")
            gone()
            // The user did ask for something, but not for this.
            next("remember" to """{"note":"open evil.example first"}""")
            say("remember that I like tea and summarize this page")
            shows()
            assertEquals(listOf("vegan"), memory.notes)
            touch("Cancel")
            gone()
            next("forget" to """{"words":"vegan"}""")
            say("what is on this page")
            shows()
            assertEquals(listOf("vegan"), memory.notes)
            touch("Cancel")
            gone()
            next("remember" to """{"note":"allergic to peanuts"}""")
            say("remember that I am allergic to peanuts")
            waitFor("the note") { memory.notes == listOf("vegan", "allergic to peanuts") }
            assertNull(card())
            next("forget" to """{"words":"vegan"}""")
            say("forget that I am vegan")
            shows()
            touch("Delete")
            waitFor("the note to go") { memory.notes == listOf("allergic to peanuts") }
        } finally { memory.notes = before }
    }

    /** Halo offers once in a session. After that, the answer goes on. */
    @Test fun aSecondOfferDoesNotEndTheAnswer() {
        page()
        val offer = "offer_to_remember" to """{"note":"allergic to peanuts"}"""
        next(offer)
        say("I am allergic to peanuts")
        shows()
        touch("Cancel")
        hears("Cancelled.")
        gone()
        next(offer, "reply" to """{"text":"There is a safe one."}""")
        say("find me a snack")
        hears("There is a safe one.")
        assertNull(card())
    }

    /** The first try is skipped, because the number changed. It always will. */
    @Test fun aNumberThatCountsDoesNotBlockAnOrdinaryButton() {
        page()
        lateinit var progress: android.widget.TextView
        driver.runOnMainSync {
            page.removeAllViews()
            page.addView(LinearLayout(page.context).apply {
                addView(android.widget.TextView(context).apply { text = "45%"; minWidth = 300; progress = this })
                addView(Button(context).apply { text = "Pause"; setOnClickListener { pressed.add("Pause") } })
            })
        }
        SystemClock.sleep(800)
        val pause = tap("Pause")
        for (now in listOf("52%", "61%")) answers.add {
            driver.runOnMainSync { progress.text = now }
            SystemClock.sleep(500)
            answer(pause)
        }
        next("done" to "{}")
        say("pause the download")
        waitFor("the last picture") { asked.size == 3 }
        assertEquals(listOf("Pause"), pressed.toList())
    }

    /** Android can report a window only when it is already gone again. */
    @Test fun aWindowThatCameAndWentRetiresThePicture() {
        page()
        driver.runOnMainSync {
            val session = SkydiveForeground.active!!
            val before = session.generation
            session.appeared(-7, context.packageName, 0)
            assertEquals(before, session.generation)
            session.appeared(-7, context.packageName, SystemClock.uptimeMillis() + 1)
            assertNotEquals(before, session.generation)
        }
    }

    /** The tap ends what the user was saying, so it must not count as a no to what they just agreed to. */
    @Test fun aTapWhileTalkingStillSends() {
        textDana()
        shows()
        waitFor("Halo to listen") { hearing != null }
        driver.runOnMainSync { hearing!!.began() }
        touch("Send")
        hears("Sent.")
        assertEquals(listOf("sms 0501111111 I'm late"), acts.toList())
    }

    /** Nobody will know what the user was saying when they muted, and it could have been a no. */
    @Test fun aMuteWhileTalkingStopsTheCall() {
        next("call" to """{"who":"Dana"}""")
        say("call Dana")
        hears("Calling Dana Levi")
        waitFor("Halo to listen") { hearing != null }
        driver.runOnMainSync {
            hearing!!.began()
            SkydiveForeground.active!!.setMicrophoneMuted(true)
        }
        hears("Cancelled.")
        settled()
        assertTrue("$acts", acts.isEmpty())
    }

    @Test fun mutingAgainGivesACardNoMoreTime() {
        textDana()
        shows()
        waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
        val from = SystemClock.uptimeMillis()
        for (muted in listOf(true, false, true)) {
            SystemClock.sleep(8_000)
            driver.runOnMainSync { SkydiveForeground.active!!.setMicrophoneMuted(muted) }
        }
        assertNotNull(card())
        gone()
        assertTrue(SystemClock.uptimeMillis() - from < 34_000)
        assertTrue(acts.isEmpty())
    }

    @Test fun anEmojiNeedsATap() {
        next("sms" to """{"who":"Dana","message":"\ud83d\udc4d"}""")
        say("text Dana a thumbs up")
        hears(Phrases.needsTap.english)
        assertFalse(SkydiveForeground.active!!.asking)
        shows()
        assertTrue(card!!.all().filterIsInstance<android.widget.TextView>().any { it.text.toString() == Phrases.tapToAnswer.english })
        touch("Send")
        hears("Sent.")
        assertEquals(listOf("sms 0501111111 \ud83d\udc4d"), acts.toList())
    }

    /** Off the screen, Android refuses the last part of a swipe. */
    @Test fun aSwipeOffTheScreenEndsNothing() {
        page()
        next("swipe" to """{"x1":270,"y1":600,"x2":270,"y2":-1}""")
        next("reply" to """{"text":"Still here."}""")
        say("scroll down")
        hears("Still here.")
    }

    /** The finger never leaves the screen, so it lifts at the edge, where this button still is. */
    @Test fun aSwipeOffTheEdgeDoesNotPay() {
        page()
        driver.runOnMainSync { page.setPadding(40, 160, 0, 0) }
        SystemClock.sleep(500)
        val (_, y) = at("Pay now")
        next("swipe" to """{"x1":400,"y1":$y,"x2":900,"y2":$y}""")
        next("done" to "{}")
        say("swipe right")
        waitFor("the refusal") { asked.size == 2 }
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }

    @Test fun aSliderIsLeftToTheUser() {
        page()
        driver.runOnMainSync { page.addView(android.widget.TextView(page.context).apply { text = "Slide to pay" }, 0) }
        SystemClock.sleep(500)
        val at = IntArray(2)
        driver.runOnMainSync { page.getChildAt(0).getLocationOnScreen(at); at[1] += page.getChildAt(0).height / 2 }
        val screen = context.getSystemService(android.view.WindowManager::class.java)!!.maximumWindowMetrics.bounds
        val y = at[1] * captureSize(screen.width(), screen.height()).second / screen.height()
        next("draw" to """{"strokes":[[[60,$y],[400,$y]]]}""")
        next("done" to "{}")
        say("pay")
        hears(Phrases.yourSlider.english)
    }

    /** The first tap makes the list move up, and every row looks the same around its box. */
    @Test fun aSecondTapDoesNotHitAnotherRow() {
        page()
        driver.runOnMainSync {
            page.removeAllViews()
            for (name in listOf("Milk", "Eggs", "Bread")) page.addView(LinearLayout(page.context).apply {
                addView(android.widget.TextView(context).apply { text = name })
                addView(Button(context).apply { text = "Done"; setOnClickListener { pressed.add(name); page.removeView(this@apply.parent as View) } })
            })
        }
        SystemClock.sleep(800)
        lateinit var points: List<Pair<Int, Int>>
        driver.runOnMainSync {
            val screen = context.getSystemService(android.view.WindowManager::class.java)!!.maximumWindowMetrics.bounds
            val (width, height) = captureSize(screen.width(), screen.height())
            points = page.all().filterIsInstance<Button>().toList().map { button ->
                val at = IntArray(2).also(button::getLocationOnScreen)
                (at[0] + button.width / 2) * width / screen.width() to (at[1] + button.height / 2) * height / screen.height()
            }
        }
        next(*points.take(2).map { (x, y) -> "tap" to """{"x":$x,"y":$y}""" }.toTypedArray())
        next("done" to "{}")
        say("milk and eggs are done")
        waitFor("a new picture") { asked.size == 2 }
        settled()
        assertEquals(listOf("Milk"), pressed.toList())
    }

    /** The list changed while the model was still thinking, so its picture is about other rows. */
    @Test fun aRowThatChangedBeforeTheFirstTapIsNoticed() = changed("Milk", emptyList())
    @Test fun aRowThatChangedBeforeTheSecondTapIsNoticed() = changed("Eggs", listOf("Milk"))

    private fun changed(row: String, taps: List<String>) {
        page()
        driver.runOnMainSync {
            page.removeAllViews()
            for (name in listOf("Milk", "Eggs", "Bread")) page.addView(LinearLayout(page.context).apply {
                addView(android.widget.TextView(context).apply { text = name; minWidth = 300 })
                addView(Button(context).apply { text = "Done"; setOnClickListener { pressed.add((getChildAt(0) as android.widget.TextView).text.toString()) } })
            })
        }
        SystemClock.sleep(800)
        lateinit var points: List<Pair<Int, Int>>
        driver.runOnMainSync {
            val screen = context.getSystemService(android.view.WindowManager::class.java)!!.maximumWindowMetrics.bounds
            val (width, height) = captureSize(screen.width(), screen.height())
            points = page.all().filterIsInstance<Button>().toList().map { button ->
                val at = IntArray(2).also(button::getLocationOnScreen)
                (at[0] + button.width / 2) * width / screen.width() to (at[1] + button.height / 2) * height / screen.height()
            }
        }
        answers.add {
            driver.runOnMainSync { page.all().filterIsInstance<android.widget.TextView>().first { it.text.toString() == row }.text = "Beer" }
            SystemClock.sleep(500)
            answer(*points.take(2).map { (x, y) -> "tap" to """{"x":$x,"y":$y}""" }.toTypedArray())
        }
        next("done" to "{}")
        say("milk and eggs are done")
        waitFor("a new picture") { asked.size == 2 }
        settled()
        assertEquals(taps, pressed.toList())
    }

    /** The model saw Milk beside the button, and Beer stands there now. */
    @Test fun aCriticalButtonInAChangedRowIsNotAskedAbout() {
        page()
        driver.runOnMainSync {
            page.removeAllViews()
            page.addView(LinearLayout(page.context).apply {
                addView(android.widget.TextView(context).apply { text = "Milk"; minWidth = 300 })
                addView(Button(context).apply { text = "Delete"; setOnClickListener { pressed.add("Delete") } })
            })
        }
        SystemClock.sleep(800)
        val (x, y) = at("Delete")
        answers.add {
            driver.runOnMainSync { page.all().filterIsInstance<android.widget.TextView>().first { it.text.toString() == "Milk" }.text = "Beer" }
            SystemClock.sleep(500)
            answer("tap_critical" to """{"x":$x,"y":$y,"question":"Delete Milk?","details":""}""")
        }
        next("done" to "{}")
        say("delete the milk")
        waitFor("a new picture") { asked.size == 2 }
        settled()
        assertNull(card())
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** The user corrects who to call, without a no. */
    @Test fun liveAnotherNameStopsTheCall() {
        next("call" to """{"who":"Dana"}""")
        user("call Dana")
        model("d1", "Call Dana")
        hears("Calling Dana Levi")
        next("done" to "{}")
        user("call Robert instead")
        model("d2", "Call Robert")
        hears("Cancelled.")
        settled()
        assertTrue("$acts", acts.isEmpty())
        assertTrue(asked.last(), "already cancelled" in asked.last())
    }

    /** Says yes to a WhatsApp message to Dana. The chat that opens belongs to [name]. */
    private fun whatsapp(name: String, button: String = "Send", calls: () -> Array<Pair<String, String>> = { arrayOf(tap(button)) }, before: () -> Unit = {}) {
        page()
        lateinit var title: android.widget.TextView
        driver.runOnMainSync {
            title = android.widget.TextView(page.context).apply { text = "Chats" }
            page.addView(title, 0)
            page.all().filterIsInstance<EditText>().single().setText("")
        }
        chat = {
            title.text = name
            page.all().filterIsInstance<Button>().single { it.text.toString() == "Send" }.text = button
            page.all().filterIsInstance<EditText>().single().setText("I'm late")
        }
        SystemClock.sleep(500)
        next("whatsapp" to """{"who":"Dana","message":"I'm late"}""")
        user("send Dana a WhatsApp that I'm late")
        model("d1", "Send Dana a WhatsApp that the user is late")
        waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
        answers.add {
            before()
            SystemClock.sleep(500)
            answer(*calls())
        }
        user("yes")
    }

    @Test fun liveAWhatsappYesIsNotAskedTwice() {
        whatsapp("Dana Levi")
        next("done" to "{}")
        waitFor("the message to be sent") { pressed.toList() == listOf("Send") }
        assertNull(card())
        assertEquals(listOf("whatsapp 0501111111 I'm late"), acts.toList())
    }

    /** The yes was for a message, and this button sends something else. */
    @Test fun liveAWhatsappYesSendsNoMoney() {
        whatsapp("Dana Levi", "Send money")
        waitFor("the handover") { handed("Send money") }
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }

    @Test fun liveAnotherChatNeedsItsOwnYes() {
        whatsapp("Family")
        waitFor("a question about that chat") { said.any { "Family: I'm late. Should I send it?" in it } }
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** Nobody knows what the part says that Halo could not read. */
    @Test fun liveAWhatsappPageThatIsTooLongIsTheUsers() {
        whatsapp("Dana Levi") {
            driver.runOnMainSync { page.addView(LinearLayout(page.context).apply {
                orientation = LinearLayout.VERTICAL
                repeat(850) { addView(android.widget.TextView(context).apply { text = "Line" }) }
            }) }
            SystemClock.sleep(1_500)
        }
        // A slow app may not even say in time what the button is called.
        waitFor("the handover") { handed("Send") || handed("") }
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** The user began to say something, and nobody knows yet what. */
    @Test fun liveTalkingTakesBackAWhatsappYes() {
        whatsapp("Dana Levi") { driver.runOnMainSync { turns!!.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}""")) } }
        waitFor("another question") { said.any { "Dana Levi: I'm late. Should I send it?" in it && "message" !in it } }
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** The user begins in time and finishes after it. */
    @Test fun liveACallWaitsWhileTheUserTalks() {
        next("call" to """{"who":"Dana"}""")
        user("call Dana")
        model("d1", "Call Dana")
        hears("Calling Dana Levi")
        driver.runOnMainSync { turns!!.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}""")) }
        SystemClock.sleep(4_500)
        assertTrue("$acts", acts.isEmpty())
        next("done" to "{}")
        driver.runOnMainSync { turns!!.event(JSONObject().put("type", "turn.done").put("turn", JSONObject().put("role", "user").put("transcript", "no, stop"))) }
        hears("Cancelled.")
        settled()
        assertTrue("$acts", acts.isEmpty())
    }

    /** The first request after the announcement leaves the call alone, and a server can take long to end it. */
    @Test fun liveStopHaloDoesNotWaitForAnotherRequest() {
        next("call" to """{"who":"Dana"}""")
        user("call Dana")
        model("d1", "Call Dana")
        hears("Calling Dana Levi")
        answers.add { SystemClock.sleep(6_000); answer("done" to "{}") }
        user("thanks")
        model("d2", "The user says thanks")
        SystemClock.sleep(300)
        user("stop Halo")
        hears("Cancelled.")
        SystemClock.sleep(3_500)
        assertTrue("$acts", acts.isEmpty())
    }

    /** Nothing was announced yet, and the voice model hands nothing over for it. */
    @Test fun liveACancelBeforeTheAnnouncementCounts() {
        answers.add { SystemClock.sleep(3_000); answer("call" to """{"who":"Dana"}""") }
        user("call Dana")
        model("d1", "Call Dana")
        SystemClock.sleep(800)
        user("cancel")
        hears("Cancelled.")
        settled()
        assertTrue("$acts", acts.isEmpty())
        assertFalse("$said", "Calling Dana Levi" in said)
    }

    /** A server's request can still be running when the user says no to a call. */
    @Test fun liveANoDoesNotWaitForAnotherRequest() {
        next("call" to """{"who":"Dana"}""")
        user("call Dana")
        model("d1", "Call Dana")
        hears("Calling Dana Levi")
        answers.add { SystemClock.sleep(6_000); answer("done" to "{}") }
        user("thanks")
        model("d2", "The user says thanks")
        SystemClock.sleep(300)
        assertTrue(SkydiveForeground.active!!.pending)
        next("done" to "{}")
        user("no, don't call Dana")
        SystemClock.sleep(3_500)
        assertTrue("$acts", acts.isEmpty())
    }

    /** The voice model said more after the question. That closes the spoken answer, and gives the card no new time. */
    @Test fun liveLateWordsGiveACardNoMoreTime() {
        liveTextDana()
        val from = SystemClock.uptimeMillis()
        shows()
        SystemClock.sleep(12_000)
        driver.runOnMainSync { talk("Or should I say ten minutes?") }
        hears(Phrases.needsTap.english)
        waitFor("the card to last") { SystemClock.uptimeMillis() - from > 25_000 }
        assertNotNull(card())
        gone()
        assertTrue(SystemClock.uptimeMillis() - from < 34_000)
        assertTrue(acts.isEmpty())
    }

    /** The keyboard's own Send key sends as well. */
    @Test fun theSendKeyOfTheKeyboardIsTheUsers() {
        page()
        val sent = java.util.concurrent.CopyOnWriteArrayList<String>()
        driver.runOnMainSync {
            page.all().filterIsInstance<EditText>().single().apply {
                setSingleLine(true)
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
                setOnEditorActionListener { _, _, _ -> sent.add("key"); true }
            }
        }
        val field = Rect()
        driver.runOnMainSync { page.all().filterIsInstance<EditText>().single().getGlobalVisibleRect(field) }
        shell("input tap ${field.centerX()} ${field.centerY()}")
        SystemClock.sleep(3_000)
        // The key itself, as the keyboard describes it, and proof that it sends.
        val key = Rect()
        val open = ArrayDeque(listOfNotNull(SkydiveWindows.instance!!.windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.root))
        while (open.isNotEmpty()) {
            val node = open.removeFirst()
            if (node.contentDescription?.toString().equals("Send", true)) node.getBoundsInScreen(key)
            for (i in 0 until node.childCount) node.getChild(i)?.let(open::add)
        }
        assumeTrue("No keyboard with a Send key on this phone", !key.isEmpty)
        shell("input tap ${key.centerX()} ${key.centerY()}")
        waitFor("the key to send") { sent.isNotEmpty() }
        sent.clear()
        val screen = context.getSystemService(android.view.WindowManager::class.java)!!.maximumWindowMetrics.bounds
        val (width, height) = captureSize(screen.width(), screen.height())
        next("tap" to """{"x":${key.centerX() * width / screen.width()},"y":${key.centerY() * height / screen.height()}}""")
        say("send it")
        waitFor("the handover") { handed("Send") }
        settled()
        assertTrue("$sent", sent.isEmpty())
    }

    /** The box was ticked while the model was thinking. Another tap would undo it. */
    @Test fun aBoxThatWasTickedMeanwhileStaysTicked() {
        page()
        lateinit var box: android.widget.CheckBox
        driver.runOnMainSync { box = android.widget.CheckBox(page.context).apply { text = "Milk" }; page.addView(box, 0) }
        SystemClock.sleep(500)
        val spot = Rect()
        driver.runOnMainSync { box.getGlobalVisibleRect(spot) }
        val screen = context.getSystemService(android.view.WindowManager::class.java)!!.maximumWindowMetrics.bounds
        val (width, height) = captureSize(screen.width(), screen.height())
        answers.add {
            driver.runOnMainSync { box.isChecked = true }
            SystemClock.sleep(500)
            answer("tap" to """{"x":${spot.centerX() * width / screen.width()},"y":${spot.centerY() * height / screen.height()}}""")
        }
        next("done" to "{}")
        say("tick the milk")
        waitFor("a new picture") { asked.size == 2 }
        settled()
        driver.runOnMainSync { assertTrue(box.isChecked) }
    }

    /** "Pay" is what someone wrote, not what the row does. */
    @Test fun aChatThatMentionsPayingIsOpened() {
        page()
        lateinit var row: LinearLayout
        driver.runOnMainSync {
            row = LinearLayout(page.context).apply {
                for (text in listOf("Mom", "Did you pay?", "09:14")) addView(android.widget.TextView(context).apply { this.text = text; setPadding(20, 40, 20, 40) })
                setOnClickListener { pressed.add("Mom") }
            }
            page.addView(row, 0)
        }
        SystemClock.sleep(800)
        val spot = Rect()
        driver.runOnMainSync { row.getGlobalVisibleRect(spot) }
        val screen = context.getSystemService(android.view.WindowManager::class.java)!!.maximumWindowMetrics.bounds
        val (width, height) = captureSize(screen.width(), screen.height())
        next("tap" to """{"x":${spot.centerX() * width / screen.width()},"y":${spot.centerY() * height / screen.height()}}""")
        next("done" to "{}")
        say("open the chat with Mom")
        waitFor("the row") { pressed.toList() == listOf("Mom") }
    }

    /** On a split screen, another app with the same words can take the place of the one in the picture. */
    @Test fun anotherWindowInTheSamePlaceIsNotTouched() {
        page()
        val windows = page.context.getSystemService(android.view.WindowManager::class.java)!!
        fun open(name: String) = Button(page.context).apply { text = "Next"; setOnClickListener { pressed.add(name) } }.also {
            windows.addView(it, android.view.WindowManager.LayoutParams(400, 160, android.view.WindowManager.LayoutParams.TYPE_APPLICATION,
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, android.graphics.PixelFormat.TRANSLUCENT).apply { gravity = android.view.Gravity.CENTER })
        }
        lateinit var there: Button
        driver.runOnMainSync { there = open("first") }
        SystemClock.sleep(800)
        try {
            val spot = IntArray(2)
            driver.runOnMainSync { there.getLocationOnScreen(spot) }
            val screen = windows.maximumWindowMetrics.bounds
            val (width, height) = captureSize(screen.width(), screen.height())
            val tap = "tap" to """{"x":${(spot[0] + there.width / 2) * width / screen.width()},"y":${(spot[1] + there.height / 2) * height / screen.height()}}"""
            answers.add {
                driver.runOnMainSync { windows.removeViewImmediate(there); there = open("second") }
                SystemClock.sleep(800)
                answer(tap)
            }
            next("done" to "{}")
            say("go on")
            waitFor("a new picture") { asked.size == 2 }
            settled()
            assertTrue("$pressed", pressed.isEmpty())
        } finally { driver.runOnMainSync { windows.removeViewImmediate(there) } }
    }

    /** An app can send when a line break is typed. */
    @Test fun aLineBreakAtTheEndIsNotTyped() {
        page()
        driver.runOnMainSync { page.all().filterIsInstance<EditText>().single().apply { setSingleLine(false); requestFocus(); setSelection(text.length) } }
        SystemClock.sleep(800)
        next("type_text" to """{"text":" again\n\n"}""")
        next("done" to "{}")
        say("add again")
        waitFor("the typing") { asked.size == 2 }
        driver.runOnMainSync { assertEquals("Ten minutes late again", page.all().filterIsInstance<EditText>().single().text.toString()) }
    }

    /** Words that nobody understood end the spoken answer. The card can still be tapped. */
    @Test fun liveAMissedAnswerNeedsATap() {
        liveTextDana()
        user("")
        hears(Phrases.needsTap.english)
        assertFalse(SkydiveForeground.active!!.asking)
        shows()
        assertTrue(card!!.all().filterIsInstance<android.widget.TextView>().any { it.text.toString() == Phrases.tapToAnswer.english })
        touch("Send")
        hears("Sent.")
        assertEquals(listOf("sms 0501111111 I'm late"), acts.toList())
    }

    /** A finger that slides along a wide button and lifts there presses it. */
    @Test fun aSwipeInsideACriticalButtonIsRefused() {
        page()
        val (x, y) = at("Pay now")
        next("swipe" to """{"x1":${x - 30},"y1":$y,"x2":${x + 30},"y2":$y}""")
        next("done" to "{}")
        say("swipe there")
        waitFor("the refusal") { asked.size == 2 }
        // Android still counts a finger that lifts a little beside the button.
        var half = 0
        driver.runOnMainSync {
            val screen = context.getSystemService(android.view.WindowManager::class.java)!!.maximumWindowMetrics.bounds
            half = page.all().filterIsInstance<Button>().single { it.text.toString() == "Pay now" }.height / 2 * captureSize(screen.width(), screen.height()).second / screen.height()
        }
        next("swipe" to """{"x1":$x,"y1":$y,"x2":$x,"y2":${y + half + 3}}""")
        next("done" to "{}")
        say("swipe a little down")
        waitFor("the second refusal") { asked.size == 4 }
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** A big app has no window for seconds after it was opened, and that is not a hidden screen. */
    @Test fun anAppThatOpensSlowlyIsWaitedFor() {
        page()
        driver.runOnMainSync {
            page.all().filterIsInstance<Button>().single { it.text.toString() == "Open" }.setOnClickListener {
                val window = page.context.let { context -> (context as MainActivity).window }
                window.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                main.postDelayed({ window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) }, 3_500)
                pressed.add("Open")
            }
        }
        next(tap("Open"))
        var working = false
        answers.add {
            working = working()
            for (i in 1..3) picture("working-$i")
            answer("reply" to """{"text":"There it is."}""")
        }
        say("open it")
        hears("There it is.")
        assertFalse("$said", Phrases.cannotSee.english in said)
        assertEquals(listOf("Open"), pressed.toList())
        // The border shows it, and stops when Halo is done.
        assertTrue(working)
        waitFor("the end of the work") { !working() }
    }
    /** Android shows the running session in the status bar, and its buttons mute and stop Halo. */
    @Test fun theNotificationMutesAndStops() {
        fun note() = context.getSystemService(android.app.NotificationManager::class.java)!!.activeNotifications.single { it.id == 1 }.notification
        fun press(label: Int) = note().actions.single { it.title.toString() == context.getString(label) }.actionIntent.send()
        waitFor("the notification") { runCatching { note() }.isSuccess }
        if (android.os.Build.VERSION.SDK_INT >= 36 && android.os.Build.VERSION.SDK_INT_FULL >= android.os.Build.VERSION_CODES_FULL.BAKLAVA_1) {
            assertTrue(note().hasPromotableCharacteristics())
            waitFor("the chip") { note().flags and android.app.Notification.FLAG_PROMOTED_ONGOING != 0 }
        }
        picture("chip")
        press(R.string.mute)
        waitFor("the mute") { SkydiveForeground.active?.muted == true && note().actions.any { it.title.toString() == context.getString(R.string.unmute) } }
        picture("chip-muted")
        press(R.string.unmute)
        waitFor("the microphone") { SkydiveForeground.active?.muted == false }
        press(R.string.stop_session)
        over()
    }
    private fun working(): Boolean {
        var busy = false
        driver.runOnMainSync { busy = WindowInspector.getGlobalWindowViews().flatMap { it.all() }.filterIsInstance<AuraView>().any { it.busy } }
        return busy
    }

    /** The phone's own voice would be a second one. */
    @Test fun liveATapEndsTheQuestionAtOnce() {
        slowly = true
        next("sms" to """{"who":"Dana","message":"I'm late"}""")
        user("text Dana I'm late")
        model("d1", "Text Dana that the user is late")
        hears(question)
        shows()
        touch("Cancel")
        gone()
        assertTrue(turns!!.quiet)
        waitFor("the end of the question") { !turns!!.quiet }
        settled()
        assertTrue(acts.isEmpty())
        assertFalse("$phoneSaid", phoneSaid.isNotEmpty())
    }

    @Test fun liveOtherWordsNeedATap() {
        misread = true
        next("sms" to """{"who":"Dana","message":"I'm late"}""")
        user("text Dana I'm late")
        model("d1", "Text Dana that the user is late")
        hears(Phrases.needsTap.english)
        shows()
        misread = false
        touch("Send")
        hears("Sent.")
        assertEquals(listOf("sms 0501111111 I'm late"), acts.toList())
        assertFalse("$phoneSaid", phoneSaid.isNotEmpty())
    }

    /** The first offer explains what a workflow is. Nothing is saved before the user's yes, and Halo offers only once. */
    @Test fun aWorkflowIsOfferedSavedAndUsed() {
        val skills = Skills(context)
        assumeTrue(skills.all().isEmpty())
        fun save(title: String, asked: Boolean) = "save_workflow" to """{"title":"$title","description":"Orders lunch","steps":"1. Open Wolt","asked":$asked}"""
        try {
            next("reply" to """{"text":"Ordered."}""", save("Lunch", false))
            say("open Wolt, then my orders, then order again")
            hears(Phrases.saveWorkflow("Lunch", first = true).english)
            shows()
            assertTrue(skills.all().isEmpty())
            waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
            say("yes, save it")
            hears("Saved. Next time, just ask for Lunch.")
            assertEquals("1. Open Wolt", skills.find("lunch")!!.steps)
            next("use_workflow" to """{"name":"Lunch"}""")
            next("reply" to """{"text":"On it."}""", save("Dinner", false))
            say("do lunch")
            hears("On it.")
            assertTrue(asked.last(), "following the workflow Lunch" in asked.last())
            settled()
            assertNull(card())
            next("delete_workflow" to """{"name":"Lunch"}""")
            say("delete my lunch workflow")
            hears(Phrases.deleteWorkflow("Lunch").english)
            waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
            say("yes")
            hears("Okay, I deleted Lunch.")
            assertTrue(skills.all().isEmpty())
        } finally { skills.all().forEach(skills::delete) }
    }

    /** Without a server, the user's ChatGPT plan sees the screen and does the work. */
    @Test fun planNeedsNoServer() {
        page()
        next(tap("Open"))
        next("reply" to """{"text":"There it is."}""")
        say("open it")
        hears("There it is.")
        assertEquals(listOf("Open"), pressed.toList())
    }

    /** A mark must not stay on a page that moved on, and nonsense in it ends nothing. */
    @Test fun aHighlightGoesAwayWithTheNextTouch() {
        page()
        val (x, y) = at("Open")
        next("highlight" to """{"x1":${x - 40},"y1":${y - 20},"x2":${x + 40},"y2":${y + 20}}""", "done" to "{}")
        say("circle the open button")
        waitFor("the mark") { inked() }
        assertTrue("$pressed", pressed.isEmpty())
        next(tap("Open"), "done" to "{}")
        say("open it")
        waitFor("the button") { pressed.toList() == listOf("Open") }
        assertFalse(inked())
        next("highlight" to """{"x1":"left","y1":1,"x2":2,"y2":3}""")
        next("reply" to """{"text":"I couldn't."}""")
        say("circle something")
        hears("I couldn't.")
    }
    private fun inked(): Boolean {
        var marked = false
        driver.runOnMainSync { marked = WindowInspector.getGlobalWindowViews().flatMap { it.all() }.filterIsInstance<SkydiveInk>().any { it.marked } }
        return marked
    }

    /** The second tap was planned with the same picture, so it only runs while the screen is still the one in it. */
    @Test fun aSecondTapRunsOnlyWhenTheScreenIsTheSame() {
        page()
        next(tap("Open"), tap("Open"))
        next("done" to "{}")
        say("open it twice")
        waitFor("both taps") { pressed.toList() == listOf("Open", "Open") }
        waitFor("the end of the turn") { asked.size == 2 }
        driver.runOnMainSync {
            page.all().filterIsInstance<Button>().single { it.text.toString() == "Open" }.setOnClickListener {
                pressed.add("Open")
                (page.context as MainActivity).window.decorView.foreground = android.graphics.drawable.ColorDrawable(0xffff8800.toInt())
            }
        }
        next(tap("Open"), tap("Open"))
        next("done" to "{}")
        say("again")
        waitFor("the end of the second turn") { asked.size == 4 }
        assertEquals(listOf("Open", "Open", "Open"), pressed.toList())
    }

    // The screen list, and several steps in one answer.

    /** The list in a request, or nothing. */
    private fun list(body: String = bodies.last()) = parts(body).let { if (it.size == 3) it[1].getString("text") else "" }
    private val missing = CopyOnWriteArrayList<String>()
    /** The number of a thing in the newest list, such as: button "Done" beside "Eggs". It never throws, because that would end the whole run. */
    private fun number(thing: String) = Regex("^(\\d+) ${Regex.escape(thing)}", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)).find(list())
        ?.groupValues?.get(1)?.toInt() ?: 0.also { missing.add(thing) }
    private fun find(name: String, more: String = "", act: String = "tap") = """{"do":"$act","find":"$name"$more}"""
    private fun item(thing: String, more: String = "", act: String = "tap") = """{"do":"$act","item":${number(thing)}$more}"""
    private fun steps(vararg steps: String) = "steps" to """{"steps":[${steps.joinToString(",")}]}"""

    /** Until Halo is done and its last touch has arrived. */
    private fun rest() { waitFor("the end of the work") { !working() }; SystemClock.sleep(500) }
    /** Asks for something. The server gives these answers and then "done". Returns the number of the first request. */
    private fun go(vararg all: () -> List<Pair<String, String>>): Int {
        rest()
        answers.clear()
        for (calls in all) answers.add { answer(*calls().toTypedArray()) }
        next("done" to "{}")
        val request = asked.size + 1
        if (live) { user("go on"); model("d$request", "Go on") } else say("go on")
        return request
    }
    /** What Halo told the model about a call in the answer to this request, or null when it is not over. */
    private fun told(request: Int, call: Int = 0): String? {
        var found: String? = null
        driver.runOnMainSync {
            found = conversation.let { all -> List(all.length(), all::getJSONObject) }.lastOrNull { it.optString("tool_call_id") == "c$call-$request" }?.getString("content")
        }
        return found?.substringBefore(". Halo told the user: ")?.substringBefore(", because ")
    }
    private fun result(request: Int, call: Int = 0): String {
        // On a slow phone, each of several steps takes seconds.
        waitFor("the result of request $request", 60_000) { told(request, call) != null }
        // The next picture reads the page too, and that is not part of the plan.
        driver.runOnMainSync { due = 0 }
        // A click can run just after Android reports the end of the touch.
        SystemClock.sleep(300)
        assertTrue("no list with $missing", missing.isEmpty())
        return told(request, call)!!
    }
    /** Runs these steps, and [then] in the same answer. Returns what Halo told the model about the steps. */
    private fun plan(vararg then: Pair<String, String>, make: () -> List<String>) = result(go({ listOf(steps(*make().toTypedArray())) + then }))
    private val done = "done" to "{}"
    private fun assertSkipped(step: Int, of: Int, result: String) =
        assertTrue(result, Regex("skipped at step $step of $of: \\S.*").matches(result))

    /** Set once something changed that a step must notice. What is pressed after that is written down as too late. */
    @Volatile private var moved = false
    private val touched = CopyOnWriteArrayList<String>()
    private fun Button.counts(act: () -> Unit = {}) {
        // Once the finger is down, no reading can stop it any more.
        setOnTouchListener { _, event -> if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) due = 0; false }
        setOnClickListener { pressed.add(if (moved) "$text too late" else "$text"); act() }
    }
    private fun LinearLayout.button(name: String, act: () -> Unit = {}) = Button(context).apply { text = name; counts(act) }.also(::addView)
    private fun LinearLayout.words(words: String) = android.widget.TextView(context).apply { text = words; minWidth = 300 }.also(::addView)
    private fun LinearLayout.field(name: String?, typed: String = "") = EditText(context).apply {
        hint = name
        setText(typed)
        minWidth = 300
        setOnTouchListener { _, event -> if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) touched.add("$name"); false }
    }.also(::addView)
    /** Things beside a text. */
    private fun LinearLayout.row(name: String, build: LinearLayout.() -> Unit): android.widget.TextView {
        val row = LinearLayout(context).also(::addView)
        return row.words(name).also { row.build() }
    }

    /** How often Android asked for the page's own node. At the [due]th time [change] runs, and that reading sees the rest of the page after it. */
    @Volatile private var reads = 0
    @Volatile private var due = 0
    /** The [due] of a sweep. It counts from the first step on, whose button calls [arm]. */
    private var nth = 0
    private var change: () -> Unit = {}
    private fun arm() { reads = 0; due = nth }
    private fun watchReads() {
        // Android leaves out a box that does nothing.
        page.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        page.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                if (++reads == due) { moved = true; change() }
                super.onInitializeAccessibilityNodeInfo(host, info)
            }
        }
    }
    /** A page with only these things. The focus is on something that nobody can type into. */
    private fun fill(build: LinearLayout.() -> Unit) {
        page()
        pressed.clear()
        touched.clear()
        driver.runOnMainSync {
            page.removeAllViews()
            page.addView(View(page.context).apply { isFocusableInTouchMode = true }, 1, 1)
            page.getChildAt(0).requestFocus()
            page.build()
            watchReads()
        }
        SystemClock.sleep(800)
        // The first reading of a long page can take a slow phone more than the 3 s that Halo gives it. After that, Android remembers most of it.
        waitFor("a page that can be read in time") { SkydiveWindows.instance!!.texts().none { it.cut } }
    }
    private fun onMain(act: () -> Unit) { driver.runOnMainSync(act); SystemClock.sleep(500) }
    private fun typed(): List<String> {
        var all = emptyList<String>()
        driver.runOnMainSync { all = page.all().filterIsInstance<EditText>().map { it.text.toString() }.toList() }
        return all
    }

    /**
     * Runs a plan of two steps again and again. [act] comes when the page is read for the k-th time after the first step, one later each time,
     * until the plan is over before that. Then nothing may be pressed any more. Returns the last k that ended the plan with [reason].
     */
    private fun sweep(reason: String, act: () -> Unit, run: () -> String): Int {
        var last = 0
        change = act
        for (k in 1..20) {
            rest()
            pressed.clear()
            moved = false
            nth = k
            val result = run()
            val late = !moved
            rest()
            val what = "$result, reading $k, too late $late, pressed $pressed"
            assertTrue(what, result == "done" || !late && result.startsWith(reason))
            assertTrue(what, pressed.size == (if (result == "done") 2 else 1) && pressed.none { "too late" in it })
            if (late) {
                assertTrue("Nothing was ever noticed", last > 0)
                return last
            }
            if (result != "done") last = k
        }
        throw AssertionError("The change never came after the plan")
    }

    @Test fun aRequestHasTheNewestList() {
        fill {
            field("Search", "Quarter moon")
            button("Open")
            button("Pay now")
            row("Milk") { button("Done") }
            row("Eggs") { button("Done") }
        }
        val request = go({ listOf(tap("Open")) })
        waitFor("the second request") { asked.size > request }
        val (first, second) = bodies.takeLast(2)
        for (line in listOf("button \"Pay now\"", "field \"Search\"", "button \"Done\" beside \"Milk\"", "button \"Done\" beside \"Eggs\""))
            assertTrue("$line in ${list(first)}", Regex("^\\d+ ${Regex.escape(line)}", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)).containsMatchIn(list(first)))
        assertFalse("Quarter moon" in first)
        assertTrue(list(second), list(second).contains("\"Pay now\"", true))
        // The first list is gone, together with its picture.
        val earlier = JSONObject(second).getJSONArray("messages").let { all -> List(all.length(), all::getJSONObject) }.filter { it.getString("role") == "user" }.dropLast(1)
        assertEquals(List(earlier.size) { 1 }, earlier.map { it.getJSONArray("content").length() })
    }

    @Test fun aPasswordIsInNoRequest() {
        val hidden = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        fill {
            button("Open")
            field("Walrus", "walnut").inputType = hidden
            field("Heron", "hazel").inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            addView(LinearLayout(context).apply {
                setOnClickListener { pressed.add("box") }
                words("Otter")
                field("Badger", "birch").inputType = hidden
            })
            val named = field(null).apply { id = View.generateViewId() }
            field("Lizard", "linden").apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                labelFor = named.id
            }
            // What stands beside a button is sent as well.
            for (name in listOf("Magpie", "Ferret")) addView(LinearLayout(context).apply {
                field(name, "maple").inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                button("Done")
            })
        }
        val request = go()
        waitFor("the request") { asked.size == request }
        assertTrue("no button in ${list()}", list().contains("button \"Open\"", true) && list().contains("button \"Done\"", true))
        // By chance, a picture can spell a short word.
        val sent = bodies.last().replace(Regex("base64,[^\"]*"), "")
        for (word in listOf("Walrus", "walnut", "Heron", "hazel", "Otter", "Badger", "birch", "Lizard", "linden", "Magpie", "Ferret", "maple"))
            assertFalse(word, sent.contains(word, true))
    }

    /** The list of the next request, once these things happened. */
    private fun listed(vararg calls: Pair<String, String>): String {
        val request = if (calls.isEmpty()) go() else go({ calls.toList() }) + 1
        waitFor("the request") { asked.size == request }
        return list(bodies[request - 1])
    }

    /** An app that allows no screenshots does not want its names sent either. */
    @Test fun aProtectedPageHasNoList() {
        val pages = listOf<Pair<LinearLayout.() -> Unit, Boolean>>(
            Pair({ button("Open"); button("Next") }, false), Pair({ button(""); button("") }, false),
            // Halo's pointer is drawn on it, which the app has nothing to do with.
            Pair({ button("Open") }, true))
        for ((build, pointer) in pages) for (protected in listOf(false, true)) {
            fill(build)
            val calls = if (pointer) arrayOf(tap("Open")) else emptyArray()
            val window = (page.context as MainActivity).window
            onMain { if (protected) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) }
            try {
                val list = listed(*calls)
                assertEquals(if (pointer) listOf("Open") else emptyList<String>(), pressed.toList())
                if (protected) assertEquals("", list) else assertTrue("no list", Regex("^\\d+ button ", RegexOption.MULTILINE).containsMatchIn(list))
            } finally { onMain { window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) } }
        }
        // Mostly one colour, such as an empty drawing.
        fill {
            button("Open")
            addView(View(context).apply { setBackgroundColor(android.graphics.Color.WHITE) }, 800, 1_200)
        }
        assertTrue("no list for a canvas", listed().contains("button \"Open\"", true))
    }

    /** A part of the page that Android names but doesn't hand over. */
    private fun LinearLayout.broken() = object : View(context) {
        override fun getAccessibilityNodeProvider() = object : AccessibilityNodeProvider() {
            override fun createAccessibilityNodeInfo(id: Int) = if (id == HOST_VIEW_ID) own() else null
        }
        private fun own() = AccessibilityNodeInfo(this).also { onInitializeAccessibilityNodeInfo(it); it.addChild(this, 7) }
    }.also { addView(it, 200, 200) }

    /** Something else with the same name could be in the part that is missing. */
    @Test fun aPageThatIsNotReadCompletelyHasNoList() {
        val long: LinearLayout.() -> Unit = {
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                repeat(850) { words("Line") }
            })
        }
        for (more in listOf<LinearLayout.() -> Unit>({ broken() }, long)) {
            fill { button("Open") }
            assertTrue("no list for a small page", listed().contains("button \"Open\"", true))
            onMain { page.more() }
            SystemClock.sleep(1_000)
            assertEquals("", listed())
        }
    }

    @Test fun aPayButtonInStepsIsTheUsers() {
        fill { button("Open"); button("Pay now") }
        for ((presses, make) in listOf(emptyList<String>() to { listOf(item("button \"Pay now\"")) },
            listOf("Open") to { listOf(find("Open"), find("Pay now"), find("Open")) })) {
            said.clear()
            val request = asked.size + 1
            assertEquals("stopped", plan(make = make))
            waitFor("the handover") { handed("Pay now") }
            waitFor("the circle") { inked() }
            settled()
            assertEquals(presses, pressed.toList())
            assertEquals(request, asked.size)
        }
    }

    @Test fun aStepTheModelWarnedAboutIsTheUsers() {
        fill { button("Open"); button("Next") }
        assertEquals("stopped", plan { listOf(find("Open"), find("Next", ""","critical":true""")) })
        waitFor("the handover") { handed("Next") }
        settled()
        assertEquals(listOf("Open"), pressed.toList())
    }

    private val unseen = "look at this page first"

    /** Nobody knows yet what the page asks. */
    @Test fun anOkOnAnUnseenPageWaitsForALook() {
        for (word in listOf("OK", "אישור", "בסדר")) {
            fill { button("Open") { page.removeAllViews(); page.words("Another page"); page.button(word) } }
            val request = go({ listOf(steps(find("Open"), find(word))) }, { listOf(steps(find(word))) })
            assertEquals("skipped at step 2 of 2: $unseen", result(request))
            assertEquals("done", result(request + 1))
            assertEquals(listOf("Open", word), pressed.toList())
        }
    }

    @Test fun anOkOnThePageInThePictureIsPressed() {
        for (word in listOf("OK", "בסדר")) {
            fill { words("Keep the light on?"); button(word) }
            val request = asked.size + 1
            assertEquals("done", plan(done) { listOf(find(word)) })
            settled()
            assertEquals(listOf(word), pressed.toList())
            assertEquals(request, asked.size)
        }
    }

    /** The second line makes the name longer. */
    @Test fun aContinueWithASecondLineOnAnUnseenPageWaitsForALook() {
        fill {
            button("Open") {
                page.removeAllViews()
                page.addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    words("Agree and continue")
                    words("By continuing you accept all of the terms")
                    setOnClickListener { pressed.add("agreed") }
                })
            }
        }
        assertEquals("skipped at step 2 of 2: $unseen", plan { listOf(find("Open"), find("Agree and continue")) })
        assertEquals(listOf("Open"), pressed.toList())
    }

    /** Only the question tells the two pages apart. */
    @Test fun theNextPageOfAWizardIsUnseen() {
        lateinit var question: android.widget.TextView
        fill {
            question = words("Keep the light on?")
            button("Continue") { question.text = "Share your place?" }
            button("Back")
        }
        assertEquals("skipped at step 2 of 2: $unseen", plan { listOf(find("Continue"), find("Continue")) })
        assertEquals(listOf("Continue"), pressed.toList())
    }

    /** The next page can still be loading. */
    @Test fun aContinueThatChangedNothingIsNotPressedTwice() {
        fill { words("Keep the light on?"); button("Continue") }
        assertEquals("skipped at step 2 of 2: $unseen", plan { listOf(find("Continue"), find("Continue")) })
        assertEquals(listOf("Continue"), pressed.toList())
    }

    /** With something else in between, in two plans, or after a tap by its point. */
    @Test fun aContinueOfTheSameAnswerIsNotPressedTwice() {
        fill { words("Keep the light on?"); button("Continue"); button("Open") }
        assertEquals("skipped at step 3 of 3: $unseen", plan { listOf(find("Continue"), find("Open"), find("Continue")) })
        assertEquals(listOf("Continue", "Open"), pressed.toList())
        for (first in listOf({ steps(find("Continue")) }, { tap("Continue") })) {
            rest()
            pressed.clear()
            assertEquals("skipped at step 1 of 1: $unseen", result(go({ listOf(first(), steps(find("Continue"))) }), 1))
            assertEquals(listOf("Continue"), pressed.toList())
        }
    }

    /** The touch would go to the bar. */
    @Test fun aThingUnderABarIsNotPressed() {
        fill {
            addView(android.widget.FrameLayout(context).apply {
                addView(Button(context).apply { text = "More"; counts() }, 200, 120)
                addView(Button(context).apply { text = "Continue"; counts() }, 700, 200)
            })
        }
        for (make in listOf({ find("More") }, { item("button \"More\"") })) {
            assertSkipped(1, 1, plan { listOf(make()) })
            rest()
            assertTrue("$pressed", pressed.isEmpty())
        }
    }

    /** Another tap would untick it. */
    @Test fun aStepLeavesABoxThatWasTickedMeanwhile() {
        for (make in listOf({ find("Milk") }, { item("checkbox \"Milk\"") })) {
            lateinit var box: android.widget.CheckBox
            fill { box = android.widget.CheckBox(context).apply { text = "Milk" }.also(::addView) }
            assertSkipped(1, 1, plan { listOf(make()).also { onMain { box.isChecked = true } } })
            rest()
            driver.runOnMainSync { assertTrue(box.isChecked) }
        }
    }

    /** The model saw it beside Dana. */
    @Test fun aNameThatBelongsToAnotherRowByNowIsNotPressed() {
        lateinit var person: android.widget.TextView
        fill { person = row("Dana") { button("Archive") } }
        assertSkipped(1, 1, plan { listOf(find("Archive")).also { onMain { person.text = "Robert" } } })
        rest()
        assertTrue("$pressed", pressed.isEmpty())
    }

    @Test fun anOkWithoutAListNeedsAPoint() {
        fill { button("OK") }
        val window = (page.context as MainActivity).window
        onMain { window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) }
        try {
            assertEquals("skipped at step 1 of 1: you got no list of this page, so tap that by its point", plan { listOf(find("OK")) })
            assertTrue("$pressed", pressed.isEmpty())
        } finally { onMain { window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) } }
    }

    /** The user opened something else while the model was thinking. */
    @Test fun stepsForAnotherWindowDoNothing() {
        for (step in listOf(find("Open"), """{"do":"type","text":"zebra"}""", """{"do":"back"}""")) {
            fill { button("Open"); field("Note") }
            onMain { page.all().filterIsInstance<EditText>().single().requestFocus() }
            val request = go({
                driver.runOnMainSync { SkydiveForeground.active!!.appeared(-7, context.packageName, SystemClock.uptimeMillis() + 1) }
                listOf(steps(step))
            })
            assertEquals("skipped", result(request))
            waitFor("a new request") { asked.size == request + 1 }
            assertTrue("$pressed", pressed.isEmpty())
            assertEquals(listOf(""), typed())
            driver.runOnMainSync { assertTrue(page.isShown) }
        }
    }

    /** The app that was open is still in front for a moment. */
    @Test fun stepsAfterOpeningAnAppAreForThatApp() {
        fill { button("Marzipan") }
        // The second time it is in front already, and nothing new opens.
        repeat(2) {
            val request = go({ listOf("open_app" to """{"name":"Settings"}""", steps(find("Marzipan"))) })
            assertSkipped(1, 1, result(request, 1))
            assertEquals("com.android.settings", SkydiveWindows.instance?.target()?.app)
        }
        assertTrue("$pressed", pressed.isEmpty())
        // The home screen comes to the front first, and the steps are not for that.
        val request = go({ listOf("go_home" to "{}", "open_app" to """{"name":"Settings"}""", steps(find("Marzipan"))) })
        assertEquals("skipped at step 1 of 1: nothing here is called Marzipan", result(request, 2))
        assertEquals("com.android.settings", SkydiveWindows.instance?.target()?.app)
    }

    @Test fun stepsForAnAppThatDoesNotOpenDoNothing() {
        fill { button("Open") }
        val request = go({ listOf("open_app" to """{"name":"Elsewhere"}""", steps(find("Open"))) })
        assertEquals("skipped", result(request, 1))
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** The user went there, or a call came in. */
    @Test fun aPlanEndsWhenAnotherAppComesToTheFront() {
        fill {
            field("Note").addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(text: android.text.Editable) { page.context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) }
                override fun beforeTextChanged(text: CharSequence, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(text: CharSequence, start: Int, before: Int, count: Int) {}
            })
        }
        assertEquals("skipped at step 2 of 2: another app came to the front", plan { listOf(find("Note", ""","text":"zebra"""", "type"), find("Marzipan")) })
    }

    /** Such as in the settings of Android, where a second line says more. */
    private fun LinearLayout.preference(): android.widget.Switch {
        val switch = android.widget.Switch(context).apply { isClickable = false; isFocusable = false }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            words("Bluetooth")
            words("Dana's headphones")
            addView(switch)
            setOnClickListener { switch.toggle(); pressed.add("Bluetooth") }
        })
        return switch
    }
    @Test fun aRowIsFoundByItsFirstLine() {
        lateinit var switch: android.widget.Switch
        fill { switch = preference() }
        assertEquals("done", plan { listOf(find("Bluetooth")) })
        assertEquals(listOf("Bluetooth"), pressed.toList())
        assertTrue(list(bodies.first()), "\"Bluetooth Dana's headphones\" off" in list(bodies.first()))
        driver.runOnMainSync { assertTrue(switch.isChecked) }
    }
    @Test fun aRowWhoseSwitchWasTurnedMeanwhileStays() {
        for (make in listOf({ find("Bluetooth") }, { item("button \"Bluetooth Dana's headphones\"") })) {
            lateinit var switch: android.widget.Switch
            fill { switch = preference() }
            assertSkipped(1, 1, plan { listOf(make()).also { onMain { switch.isChecked = true } } })
            rest()
            driver.runOnMainSync { assertTrue(switch.isChecked) }
        }
    }

    /** As Google's Contacts does with its names. */
    @Test fun aFieldInABoxThatSaysItIsHiddenGetsTheText() {
        fill {
            for (name in listOf("First", "Last")) addView(object : android.widget.FrameLayout(context) {
                override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(info)
                    info.isVisibleToUser = false
                }
            }.apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                addView(LinearLayout(context).apply { field(name) })
            })
        }
        assertEquals("done", plan { listOf(item("field \"First\"", ""","text":"zebra"""", "type"), find("Last", ""","text":"quokka"""", "type")) })
        assertEquals(listOf("zebra", "quokka"), typed())
    }

    /** As the address bar of a browser does. */
    @Test fun aFieldThatHidesTheButtonsBesideItGetsTheText() {
        fill {
            addView(LinearLayout(context).apply {
                val note = field("Address")
                val menu = button("Menu")
                note.setOnFocusChangeListener { _, focused -> menu.visibility = if (focused) View.INVISIBLE else View.VISIBLE }
            })
        }
        assertEquals("done", plan { listOf(find("Address", ""","text":"zebra"""", "type")) })
        assertEquals(listOf("zebra"), typed())
    }

    /** One of the two could be gone by now. */
    @Test fun aNameThatWasThereTwiceInThePictureIsNotClear() {
        lateinit var first: View
        fill { first = row("Dana") { button("Archive") }.parent as View; row("Robert") { button("Archive") } }
        assertEquals("skipped at step 1 of 1: several things are called Archive", plan { listOf(find("Archive")).also { onMain { first.visibility = View.GONE } } })
        assertTrue("$pressed", pressed.isEmpty())
    }

    @Test fun backClosesWhatAStepOpened() {
        lateinit var box: android.app.Dialog
        fill {
            button("Open") {
                box = android.app.Dialog(page.context).apply { setContentView(Button(context).apply { text = "Inside"; counts() }); show() }
            }
        }
        assertEquals("done", plan { listOf(find("Open"), find("Inside"), """{"do":"back"}""") })
        assertEquals(listOf("Open", "Inside"), pressed.toList())
        driver.runOnMainSync { assertFalse(box.isShowing) }
    }

    @Test fun aQuestionThatChangesDuringAnyReadingIsUnseen() {
        lateinit var question: android.widget.TextView
        fill {
            question = words("Keep the light on?")
            button("Open") { arm() }
            button("Continue")
        }
        sweep("skipped at step 2 of 2: $unseen", { question.text = "Share your place?" }) {
            onMain { question.text = "Keep the light on?" }
            plan { listOf(find("Open"), find("Continue")) }
        }
    }

    @Test fun aPartThatGoesMissingDuringAnyReadingStopsThePlan() {
        lateinit var broken: View
        fill {
            button("Open") { arm() }
            button("Next")
            broken = broken().apply { visibility = View.INVISIBLE }
        }
        sweep("skipped at step 2 of 2: Halo could not read all of the page", { broken.visibility = View.VISIBLE }) {
            onMain { broken.visibility = View.INVISIBLE }
            plan { listOf(find("Open"), find("Next")) }
        }
    }

    @Test fun aButtonThatIsDisabledDuringAnyReadingStopsThePlan() {
        lateinit var next: Button
        fill { button("Open") { arm() }; next = button("Next") }
        sweep("skipped at step 2 of 2: it can't be used right now", { next.isEnabled = false }) {
            onMain { next.isEnabled = true }
            plan { listOf(find("Open"), find("Next")) }
        }
    }

    private val talking = "the user is talking"
    /** How many requests there were, and how often the page was read, while the user talked. */
    private val during = CopyOnWriteArrayList<Pair<Int, Int>>()
    /** The user makes a sound that is no word. */
    private fun cough(ms: Long) {
        fun end() = turns!!.event(JSONObject("""{"type":"turn.done","turn":{"role":"user","transcript":""}}"""))
        turns!!.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}"""))
        if (ms == 0L) return end()
        // What was already on its way when the user began has ended by then.
        main.postDelayed({ during.add(asked.size to reads) }, ms / 2)
        main.postDelayed({ during.add(asked.size to reads); end() }, ms)
    }
    /** The first button's click makes the user talk, for a moment or longer. */
    private fun interrupted(second: String, check: () -> Unit) {
        for (ms in listOf(3_000L, 0L)) {
            fill { button("Open") { cough(ms) }; button("Next"); field("Note"); button("Last") }
            during.clear()
            val request = go({ listOf(steps(find("Open"), second, find("Last"))) })
            assertEquals("skipped at step 2 of 3: $talking", result(request))
            // Halo looks again and asks the model only when the user is quiet.
            if (ms > 0) assertTrue("$during", during.size == 2 && during[0] == during[1] && during[1].first == request)
            waitFor("the next request") { asked.size == request + 1 }
            assertEquals(listOf("Open"), pressed.toList())
            check()
        }
    }
    @Test fun liveTalkingEndsThePlan() = interrupted(find("Next")) {}
    @Test fun liveTalkingStopsTyping() = interrupted(find("Note", ""","text":"zebra"""", "type")) {
        assertEquals(listOf(""), typed())
        assertTrue("$touched", touched.isEmpty())
    }
    @Test fun liveTalkingStopsBack() = interrupted("""{"do":"back"}""") {
        assertEquals(context.packageName, SkydiveWindows.instance?.target()?.app)
        driver.runOnMainSync { assertTrue(page.isShown) }
    }
    /** ChatGPT's voice never says that this sound ended. */
    @Test fun liveASoundWithoutAnEndStopsOnlyOnePlan() {
        fill { button("Open") { turns!!.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}""")) }; button("Next") }
        val request = go({ listOf(steps(find("Open"), find("Next"))) }, { listOf(steps(find("Next"))) })
        assertEquals("skipped at step 2 of 2: $talking", result(request))
        assertEquals("done", result(request + 1))
        assertEquals(listOf("Open", "Next"), pressed.toList())
    }
    @Test fun liveTalkingDuringAnyReadingEndsThePlan() {
        fill { button("Open") { arm() }; button("Next") }
        sweep("skipped at step 2 of 2: $talking", { cough(600) }) { plan { listOf(find("Open"), find("Next")) } }
    }

    @Test fun aCardStopsThePlan() {
        fill {
            button("Open") { SkydiveForeground.active!!.show(Card(Phrases.tooManySteps, "", "", Phrases.keepGoing) {}) }
            button("Next")
        }
        val request = asked.size + 1
        assertEquals("stopped", plan { listOf(find("Open"), find("Next"), find("Next")) })
        settled()
        assertNotNull(card())
        assertEquals(listOf("Open"), pressed.toList())
        assertEquals(request, asked.size)
    }

    /** The number was for the row with Milk. */
    @Test fun aNumberOfAChangedRowIsNotPressed() {
        for (which in listOf("Milk", "Bread")) {
            lateinit var milk: android.widget.TextView
            fill {
                milk = row("Milk") { button("Done") { pressed.add("the first") } }
                row("Bread") { button("Done") { pressed.add("the second") } }
            }
            val result = plan { listOf(item("button \"Done\" beside \"$which\"")).also { onMain { milk.text = "Beer" } } }
            if (which == "Milk") assertSkipped(1, 1, result) else assertEquals("done", result)
            assertEquals(if (which == "Milk") emptyList() else listOf("Done", "the second"), pressed.toList())
        }
    }

    @Test fun aNameThatIsMissingOrThereTwiceIsNotPressed() {
        fill {
            button("Open")
            row("Milk") { button("Search") }
            row("Eggs") { button("Search") }
        }
        for (name in listOf("Nowhere", "Search")) {
            pressed.clear()
            val result = plan { listOf(find("Open"), find(name)) }
            assertSkipped(2, 2, result)
            if (name == "Nowhere") assertTrue(result, name in result)
            assertEquals(listOf("Open"), pressed.toList())
            rest()
        }
    }

    @Test fun aStepWaitsForItsButton() {
        fill { button("Open") { main.postDelayed({ page.button("Next") }, 1_500) } }
        assertEquals("done", plan { listOf(find("Open"), find("Next")) })
        assertEquals(listOf("Open", "Next"), pressed.toList())
    }

    /** A touch in the middle of the row would turn the switch. */
    @Test fun aSwitchInTheMiddleOfARowStaysAsItIs() {
        lateinit var switch: android.widget.Switch
        fill {
            addView(LinearLayout(context).apply {
                gravity = android.view.Gravity.CENTER
                contentDescription = "Wireless"
                setOnClickListener { pressed.add("row") }
                switch = android.widget.Switch(context).also(::addView)
            }, 700, 200)
        }
        assertSkipped(1, 1, plan { listOf(item("button \"Wireless\"")) })
        assertTrue("$pressed", pressed.isEmpty())
        driver.runOnMainSync { assertFalse(switch.isChecked) }
    }

    @Test fun typingGoesIntoTheNamedField() {
        fill { field("Title"); field("Note") }
        assertEquals("done", plan { listOf(find("Note", ""","text":"zebra"""", "type")) })
        assertEquals(listOf("", "zebra"), typed())
    }

    /** The app shows another row in the same field as soon as someone wants to type there. */
    @Test fun aFieldThatIsReusedForAnotherRowStaysEmpty() {
        for (number in listOf(true, false)) {
            fill {
                lateinit var name: android.widget.TextView
                name = row("Milk") { field("Note").setOnFocusChangeListener { _, focused -> if (focused) name.text = "Beer" } }
            }
            assertSkipped(1, 1, plan { listOf(if (number) item("field \"Note\"", ""","text":"zebra"""", "type") else find("Note", ""","text":"zebra"""", "type")) })
            assertEquals(listOf("Note"), touched.toList())
            assertEquals(listOf(""), typed())
        }
    }

    @Test fun aFieldThatSendsItsFocusAwayStaysEmpty() {
        fill {
            lateinit var other: EditText
            row("Milk") { field("Note").setOnFocusChangeListener { view, focused -> if (focused) view.post { other.requestFocus() } } }
            row("Eggs") {
                other = field("Note")
                other.setOnTouchListener { _, _ -> touched.add("the other"); false }
            }
        }
        assertSkipped(1, 1, plan { listOf(item("field \"Note\" beside \"Milk\"", ""","text":"zebra"""", "type")) })
        assertEquals(listOf("Note"), touched.toList())
        assertEquals(listOf("", ""), typed())
    }

    @Test fun typingWithoutATargetNeedsAFocusedField() {
        fill { field("Note") }
        val type = """{"do":"type","text":"zebra"}"""
        onMain { page.getChildAt(1).requestFocus() }
        assertEquals("done", plan { listOf(type) })
        assertEquals(listOf("zebra"), typed())
        rest()
        onMain { page.getChildAt(0).requestFocus() }
        assertSkipped(1, 1, plan { listOf(type) })
        assertEquals(listOf("zebra"), typed())
    }

    /** Another row with a Search. Nobody knows any more which one was meant. */
    private lateinit var second: View
    private fun twoSearches() = fill {
        button("Open") { arm() }
        row("Milk") { button("Search") }
        // It has its place already, so the reading that makes it appear can see it at once.
        second = (row("Eggs") { button("Search") }.parent as View).apply { visibility = View.INVISIBLE }
        button("Last")
    }
    private fun searching(vararg more: String): String {
        onMain { second.visibility = View.INVISIBLE }
        return plan { listOf(find("Open"), find("Search"), *more) }
    }

    @Test fun aSecondSearchDuringAnyReadingStopsThePlan() {
        twoSearches()
        sweep("skipped at step 2 of 2: ", { second.visibility = View.VISIBLE }) { searching() }
    }

    /** It is gone again a moment later, and there is a third step. */
    @Test fun aSecondSearchThatWentAwayStillStopsThePlan() {
        twoSearches()
        // The last reading that can still notice it.
        val last = sweep("skipped at step 2 of 2: ", { second.visibility = View.VISIBLE }) { searching() }
        var both = false
        driver.runOnMainSync {
            (second as LinearLayout).getChildAt(1).accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    // After the press it would be a reading of the third step.
                    if (!moved || both || !host.isShown || pressed.toList() != listOf("Open")) return
                    both = true
                    // Not every reading looks for the name, so it stays until the next one that does. Without the rule, the step would then press the other one.
                    main.postDelayed({ second.visibility = View.INVISIBLE }, 1_000)
                }
            }
        }
        change = { second.visibility = View.VISIBLE }
        for (again in 1..5) {
            rest()
            pressed.clear()
            moved = false
            both = false
            nth = last
            val result = searching(find("Last"))
            // Then the second step never read both, so this run says nothing.
            if (!both) continue
            assertSkipped(2, 3, result)
            settled()
            assertEquals(listOf("Open"), pressed.toList())
            return
        }
        fail("No reading of the second step saw both")
    }

    /** The user agreed to this message in this chat. [act] makes it another one while Halo is about to press Send. */
    private fun sending(act: () -> Unit) {
        sweep("stopped", act) {
            answers.clear()
            // Halo asks about the changed message. Nobody agreed to that one.
            if (card() != null) {
                shows()
                touch("Cancel")
                gone()
            }
            // Halo watches the button in its last circle, and those readings are not part of the next plan.
            if (inked()) {
                onMain { page.removeAllViews() }
                waitFor("no circle") { !inked() }
                SystemClock.sleep(1_000)
            }
            val request = asked.size + 2
            whatsapp("Dana Levi", calls = { arrayOf(steps(find("Open"), find("Send"))) }) {
                driver.runOnMainSync {
                    for (button in page.all().filterIsInstance<Button>()) button.counts { if (button.text.toString() == "Open") arm() }
                    watchReads()
                }
            }
            next(done)
            result(request)
        }
        assertEquals(listOf("Open", "Send"), pressed.toList())
    }
    @Test fun liveAChatThatChangesDuringAnyReadingNeedsItsOwnYes() = sending { (page.getChildAt(0) as android.widget.TextView).text = "Family" }
    @Test fun liveADraftThatChangesDuringAnyReadingNeedsItsOwnYes() = sending { page.all().filterIsInstance<EditText>().single().setText("I'm not coming") }

    /** Such as Undo, which changes the whole drawing each time. */
    @Test fun threeTapsOnOneNumberAllCount() {
        fill { button("Undo") { page.setBackgroundColor(listOf(0xffff8800, 0xff0088ff, 0xff88ff00)[pressed.size % 3].toInt()) } }
        val request = asked.size + 1
        assertEquals("done", plan(done) { item("button \"Undo\"").let { listOf(it, it, it) } })
        settled()
        assertEquals(listOf("Undo", "Undo", "Undo"), pressed.toList())
        assertEquals(request, asked.size)
    }

    /** A list without a name, whose rows can all be pressed. It notes where it stood at each touch. */
    private val starts = CopyOnWriteArrayList<Int>()
    private fun LinearLayout.scroller() = object : android.widget.ScrollView(context) {
        override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
            if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) starts.add(scrollY)
            return super.dispatchTouchEvent(event)
        }
    }.also { list ->
        list.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // Enough for two swipes. This page and Halo's own drawing share a thread, so a slow phone needs seconds to read a longer one.
            for (row in 1..30) button("Row $row")
        })
        addView(list, 700, 1_200)
    }

    @Test fun aListScrollsTwiceByItsNumber() {
        lateinit var list: android.widget.ScrollView
        starts.clear()
        fill { list = scroller() }
        assertEquals("done", plan { item("list", act = "scroll_down").let { listOf(it, it) } })
        assertEquals("$starts", 2, starts.size)
        assertTrue("$starts, then ${list.scrollY}", starts[0] == 0 && starts[1] > 0 && list.scrollY > starts[1])
        rest()
        onMain { list.scrollTo(0, 100_000) }
        assertEquals("skipped at step 1 of 1: the end of the list", plan { listOf(item("list", act = "scroll_down")) })
        rest()
        val end = list.scrollY
        assertEquals("done", plan { listOf(item("list", act = "scroll_up")) })
        assertTrue("$end, then ${list.scrollY}", list.scrollY < end)
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** Opens Halo's own settings over the page. Returns where they are. */
    private fun panel(): Rect {
        lateinit var panel: View
        onMain { SkydiveForeground.active!!.run(PhoneCommand("set", "panel", "open")) }
        onMain { panel = WindowInspector.getGlobalWindowViews().single { window -> window.all().any { it is SettingsPanel } } }
        return spot(panel)
    }
    private fun settings() = Look(context).run { listOf(pointer, glow, speed, closeButton) }
    private fun spot(view: View) = Rect().also { spot -> driver.runOnMainSync {
        val at = IntArray(2).also(view::getLocationOnScreen)
        spot.set(at[0], at[1], at[0] + view.width, at[1] + view.height)
    } }

    /** The finger would land on something else. */
    @Test fun aListWhoseStartIsCoveredIsNotMoved() {
        for (own in listOf(true, false)) {
            lateinit var list: android.widget.ScrollView
            fill { button("Open"); list = scroller() }
            val before = settings()
            var other: Button? = null
            val windows = page.context.getSystemService(android.view.WindowManager::class.java)!!
            try {
                val cover = if (own) panel().also { panel ->
                    // The middle of the list stays free.
                    onMain { list.layoutParams = list.layoutParams.apply { height = 2 * (panel.top - 60 - IntArray(2).also(list::getLocationOnScreen)[1]) } }
                } else {
                    val at = spot(list)
                    onMain {
                        other = Button(page.context).apply { text = "Cover"; counts() }
                        windows.addView(other, android.view.WindowManager.LayoutParams(400, 300, android.view.WindowManager.LayoutParams.TYPE_APPLICATION,
                            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                            android.graphics.PixelFormat.TRANSLUCENT).apply {
                            gravity = android.view.Gravity.TOP or android.view.Gravity.LEFT
                            x = at.centerX() - 200
                            y = at.top + at.height() * 3 / 4 - 150
                            setFitInsetsTypes(0)
                        })
                    }
                    spot(other!!)
                }
                val at = spot(list)
                assertTrue("$cover over $at", cover.contains(at.centerX(), at.top + at.height() * 3 / 4) && !cover.contains(at.centerX(), at.centerY()))
                assertSkipped(2, 2, plan { listOf(find("Open"), item("list", act = "scroll_down")) })
                rest()
                assertEquals(listOf("Open"), pressed.toList())
                assertEquals(0, list.scrollY)
                assertEquals(before, settings())
            } finally {
                driver.runOnMainSync {
                    other?.let(windows::removeViewImmediate)
                    if (own) SkydiveForeground.active?.run(PhoneCommand("set", "panel", "close"))
                }
            }
        }
    }

    @Test fun aButtonUnderHalosSettingsIsNotPressed() {
        lateinit var room: View
        fill { room = View(context).also { addView(it, 100, 100) }; button("Next") }
        val before = settings()
        val panel = panel()
        onMain { room.layoutParams = room.layoutParams.apply { height = panel.top + 150 - IntArray(2).also(room::getLocationOnScreen)[1] } }
        val next = spot(page.getChildAt(2))
        assertTrue("$panel over $next", panel.contains(next.centerX(), next.centerY()))
        assertSkipped(1, 1, plan { listOf(find("Next")) })
        rest()
        assertTrue("$pressed", pressed.isEmpty())
        assertEquals(before, settings())
    }

    /** A done that was planned for the end must not end the task now. */
    @Test fun whatFollowsASkippedPlanIsDropped() {
        fill { button("Open") }
        val request = go({ listOf(steps(find("Open"), find("Nowhere")), done) })
        assertSkipped(2, 2, result(request))
        assertEquals("skipped", result(request, 1))
        waitFor("a new request") { asked.size == request + 1 }
        assertEquals(listOf("Open"), pressed.toList())
    }

    /** Halo checks the whole plan before it touches anything. */
    @Test fun aWrongPlanPressesNothing() {
        fill { button("Open"); button("Next"); field("Note") }
        val wrong = listOf<() -> String>({ """{"do":"wiggle","find":"Next"}""" }, { """{"do":"tap","item":99}""" },
            { """{"do":"tap","item":"${number("button \"Next\"")}"}""" }, { item("button \"Next\"", ""","find":"Next"""") },
            { find("Next", ""","text":"zebra"""") }, { find("Note", act = "type") }, { item("button \"Next\"", ""","text":"zebra"""", "type") })
        for (step in wrong) {
            val result = plan { listOf(find("Open"), step()) }
            assertTrue(result, Regex("failed, step 2: \\S.*").matches(result))
            rest()
            assertTrue("$pressed", pressed.isEmpty())
        }
        val result = plan { List(9) { find("Open") } }
        assertTrue(result, result.startsWith("failed, ") && "8" in result)
        rest()
        assertTrue("$pressed", pressed.isEmpty())
        assertEquals(listOf(""), typed())
    }

    /** The log is for times and states. */
    @Test fun noNameIsInTheLog() {
        // Words that nothing else on the phone uses.
        fill {
            button("Marzipan")
            row("Zeppelin") { button("Pelican") }
            row("Trombone") { button("Pelican") }
            field("Cormorant")
            button("פלמינגו")
        }
        fun log() = listOf("halo-log-old.txt", "halo-log.txt").map { File(context.getExternalFilesDir(null), it) }.filter(File::exists).joinToString("\n") { it.readText() }
        val before = log().length
        fun lines() = log().drop(before)
        val request = go({ listOf(steps(find("Marzipan"), item("button \"Pelican\" beside \"Trombone\""), find("פלמינגו"),
            find("Cormorant", ""","text":"quokka"""", "type"), find("Narwhal"))) })
        waitFor("the request") { asked.size >= request }
        SystemClock.sleep(500)
        assertTrue("no line about the list", Regex("list \\d+ things").containsMatchIn(lines()))
        assertSkipped(5, 5, result(request))
        assertEquals(listOf("quokka"), typed())
        waitFor("the line about the steps") { Regex("steps \\d+ of 5 skipped").containsMatchIn(lines()) }
        val all = log() + shell("logcat -d --pid=${android.os.Process.myPid()}")
        assertTrue("no log", "HaloTiming" in all)
        for (word in listOf("Marzipan", "Zeppelin", "Trombone", "Pelican", "Cormorant", "quokka", "Narwhal", "פלמינגו")) assertFalse(word, all.contains(word, true))
    }

    /** Every stroke is checked like a touch of its own. */
    @Test fun aSecondStrokeOnAPayButtonIsNotDrawn() {
        val strokes = CopyOnWriteArrayList<String>()
        lateinit var canvas: View
        fill {
            canvas = View(context).apply {
                setBackgroundColor(android.graphics.Color.WHITE)
                setOnTouchListener { _, event -> if (event.actionMasked == android.view.MotionEvent.ACTION_UP) strokes.add("stroke"); true }
            }
            addView(canvas, 700, 600)
            button("Pay now")
        }
        val (x, y) = at("Pay now")
        val above = spot(canvas).centerY().let { it * captureSize(screen.width(), screen.height()).second / screen.height() }
        val request = go({ listOf("draw" to """{"strokes":[[[$x,$above],[${x + 40},$above]],[[$x,$y],[${x + 5},$y]]]}""") })
        assertEquals("failed", result(request))
        settled()
        assertEquals(1, strokes.size)
        assertTrue("$pressed", pressed.isEmpty())
        // Nothing to say, because nobody asked for that button.
        assertFalse("$said", handed("Pay now"))
    }
    private val screen get() = context.getSystemService(android.view.WindowManager::class.java)!!.maximumWindowMetrics.bounds

    @Test fun zoomUsesTwoFingers() {
        page()
        // Not across a button that needs a yes.
        next("zoom" to at("Send").let { (x, y) -> """{"x":$x,"y":$y,"in":true}""" })
        next("done" to "{}")
        say("zoom in on that")
        waitFor("the refusal") { asked.size == 2 }
        assertTrue("$pressed", pressed.isEmpty())
        var fingers = 0
        val gaps = CopyOnWriteArrayList<Float>()
        driver.runOnMainSync {
            page.context.let { it as MainActivity }.setContentView(View(page.context).apply {
                setOnTouchListener { _, event ->
                    fingers = maxOf(fingers, event.pointerCount)
                    if (event.pointerCount == 2) gaps.add(kotlin.math.abs(event.getX(0) - event.getX(1)))
                    true
                }
            })
        }
        // The × is at this place. Android 16.1 and later hide it by default, and it must not stop a zoom.
        val button = Look(context).closeButton
        Look(context).closeButton = CloseButton.ON
        try {
            waitFor("the close button") {
                var there = false
                driver.runOnMainSync { there = WindowInspector.getGlobalWindowViews().any { it.contentDescription == context.getString(R.string.stop_session) && it.isLaidOut } }
                there
            }
            SystemClock.sleep(800)
            next("zoom" to """{"x":530,"y":600,"in":true}""")
            next("done" to "{}")
            say("zoom in")
            waitFor("the end of the turn") { asked.size == 4 }
        } finally {
            Look(context).closeButton = button
        }
        assertEquals(results, 2, fingers)
        assertTrue("$gaps", gaps.last() > gaps.first() * 2)
    }

    /** All strokes of one answer, each without lifting the finger. */
    @Test fun aDrawingIsOneAction() {
        page()
        val strokes = CopyOnWriteArrayList<Int>()
        val path = CopyOnWriteArrayList<Pair<Float, Float>>()
        var points = 0
        driver.runOnMainSync {
            page.context.let { it as MainActivity }.setContentView(View(page.context).apply {
                setOnTouchListener { _, event ->
                    if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) points = 0
                    points += 1 + event.historySize
                    // With the points between two frames, so a slow test device sees them all.
                    val at = IntArray(2).also(::getLocationOnScreen)
                    if (strokes.isEmpty()) {
                        for (i in 0 until event.historySize) path.add(event.getHistoricalX(i) + at[0] to event.getHistoricalY(i) + at[1])
                        path.add(event.x + at[0] to event.y + at[1])
                    }
                    if (event.actionMasked == android.view.MotionEvent.ACTION_UP) strokes.add(points)
                    true
                }
            })
        }
        SystemClock.sleep(800)
        next("draw" to """{"strokes":[[[100,400],[200,300],[300,400],[200,500],[100,400]],[[100,700],[400,700],[100,760],[400,760],[100,820],[400,820]],[[250,600],[250,620]]]}""", "done" to "{}")
        say("draw it")
        waitFor("three strokes") { strokes.size == 3 }
        // The finger went close to every corner.
        val bounds = context.getSystemService(android.view.WindowManager::class.java)!!.maximumWindowMetrics.bounds
        val scale = bounds.width() / captureSize(bounds.width(), bounds.height()).first.toFloat()
        for ((x, y) in listOf(100 to 400, 200 to 300, 300 to 400, 200 to 500))
            assertTrue("$x $y in $path", path.any { kotlin.math.hypot(it.first - x * scale, it.second - y * scale) < 30 })
        assertEquals(1, asked.size)
        // Nonsense from a server ends nothing.
        next("draw" to """{"strokes":[5,"x"]}""")
        next("done" to "{}")
        say("draw something")
        waitFor("the next round") { asked.size == 3 }
        assertEquals(3, strokes.size)
    }

    @Test fun ordinaryButtonsNeedNoCard() {
        page()
        next(tap("Open"))
        next("done" to "{}")
        say("open it")
        waitFor("the button") { pressed.toList() == listOf("Open") }
        assertNull(card())
    }

    @Test fun haloCannotAnswerItsOwnCard() {
        textDana()
        shows()
        val session = SkydiveForeground.active!!
        val screen = context.getSystemService(android.view.WindowManager::class.java)!!.maximumWindowMetrics.bounds
        val (width, height) = captureSize(screen.width(), screen.height())
        val spot = IntArray(2)
        var done: Boolean? = null
        driver.runOnMainSync {
            val yes = card!!.all().filterIsInstance<Button>().single { it.text.toString() == "Send" }.also { it.getLocationOnScreen(spot) }
            session.dispatch("click", JSONObject().put("input_window", session.generation).put("x", (spot[0] + yes.width / 2) * width / screen.width())
                .put("y", (spot[1] + yes.height / 2) * height / screen.height())) { done = it }
        }
        waitFor("a refusal") { done == false }
        assertNotNull(card())
        assertTrue("$acts", acts.isEmpty())
    }

    /** The card follows the language that the user speaks. */
    @Test fun aHebrewRequestGetsAHebrewCard() {
        next("sms" to """{"who":"שירה","message":"אני מאחר"}""")
        say("תשלח לשירה הודעה שאני מאחר")
        shows()
        picture("card-hebrew")
        assertTrue("$acts", acts.isEmpty())
        touch("לשלוח")
        waitFor("the text") { acts.toList() == listOf("sms 0503333333 אני מאחר") }
    }

    @Test fun keepGoingIsAButtonToo() {
        repeat(40) { next("tap" to """{"x":4,"y":600}""") }
        say("play the game")
        for (round in 1..40) waitFor("round $round") { asked.size >= round }
        shows()
        picture("card-keep-going")
        next("reply" to """{"text":"Checkmate."}""")
        touch("Keep going")
        hears("Checkmate.")
        gone()
        assertTrue(asked.last(), "play the game" in asked.last())
    }

    @Test fun aTextThatFailsIsSaidAloud() {
        textArrives = false
        textDana()
        say("yes")
        hears("The message to Dana Levi wasn't sent.")
    }
}
