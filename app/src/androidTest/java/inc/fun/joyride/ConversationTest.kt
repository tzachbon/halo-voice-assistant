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
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import inc.`fun`.joyride.art.ApprovalCard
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
    private val real get() = name.methodName == "liveVoiceWithoutASignInEndsTheSession"
    @Volatile private var turns: LiveTurns? = null
    /** GPT-Live says Halo's next question in its own words. */
    @Volatile private var misread = false

    /** What Halo said aloud, and what it did on the phone. */
    private val said = CopyOnWriteArrayList<String>()
    private val phoneSaid = CopyOnWriteArrayList<String>()
    private val acts = CopyOnWriteArrayList<String>()
    /** What reached the server. */
    private val asked = CopyOnWriteArrayList<String>()
    private val answers = LinkedBlockingQueue<() -> JSONObject>()
    @Volatile private var hearing: Listener.Events? = null
    @Volatile private var textArrives = true

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }
    private fun waitFor(what: String, ready: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 15_000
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
        override fun call(number: String) = acts.add("call $number")
        override fun whatsapp(number: String, text: String): Boolean { acts.add("whatsapp $number $text"); chat(); return true }
        override fun sms(number: String, text: String, sent: (Boolean) -> Unit) {
            acts.add("sms $number $text")
            main.postDelayed({ sent(textArrives) }, 300)
        }
    }

    /** What the server or the ChatGPT plan would answer. */
    private fun fake(address: String, key: String, model: String, briefing: String): ServerChat = object : ServerChat(address, key, model, briefing) {
        override fun send(body: JSONObject, wanted: () -> Boolean): JSONObject {
            val messages = body.getJSONArray("messages")
            val last = messages.getJSONObject(messages.length() - 1).getJSONArray("content")
            asked.add(last.getJSONObject(0).getString("text"))
            assertEquals("A request without a picture", 2, last.length())
            return (answers.poll() ?: throw AssertionError("The server was asked too often: $asked"))()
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
        context.startForegroundService(Intent(context, SkydiveForeground::class.java).putExtra("task", ""))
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

    /** The real connection code, up to the point where it needs an account. */
    @Test fun liveVoiceWithoutASignInEndsTheSession() {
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
        val (width, height) = SkydiveVideo.captureSize(screen.width(), screen.height())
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

    @Test fun aSendButtonWaitsForAYesOnTheCard() {
        page()
        // The server did not even say that this one matters.
        next(tap("Send"))
        say("send it")
        shows()
        picture("card-send")
        assertTrue("$said", said.any { "Ten minutes late" in it && "Send this message?" in it })
        assertTrue("$pressed", pressed.isEmpty())
        next("done" to "{}")
        touch("Send")
        waitFor("the button") { pressed.toList() == listOf("Send") }
        gone()
        waitFor("the rest of the request") { asked.size == 2 }
        assertTrue(asked.last(), "said yes" in asked.last() && "send it" in asked.last())
        settled()
        assertEquals(listOf("Send"), pressed.toList())
    }

    @Test fun aSpokenYesPressesItToo() {
        page()
        driver.runOnMainSync { page.addView(android.widget.TextView(page.context).apply { text = "Friday 20:00" }, 0) }
        SystemClock.sleep(500)
        val (x, y) = at("")
        // A button without a name, which only the server can know about.
        next("tap_critical" to """{"x":$x,"y":$y,"question":"Book the table?","details":"Example bistro, 20:00"}""")
        say("book a table")
        hears("In ${context.applicationInfo.loadLabel(context.packageManager)}: Example bistro, 20:00. Book the table?")
        waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
        shows()
        picture("card-book")
        next("done" to "{}")
        say("yes, book it")
        waitFor("the button") { pressed.toList() == listOf("") }
        gone()
    }

    /** Android knows what the button does, so a harmless question from a model must not stand in for that. */
    @Test fun aQuestionCannotHideWhatTheButtonDoes() {
        page()
        val (x, y) = at("Pay now")
        next("tap_critical" to """{"x":$x,"y":$y,"question":"Open this photo?","details":""}""")
        say("open the photo")
        shows()
        assertTrue("$said", said.any { "Pay now?" in it })
        waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
        next("done" to "{}")
        // A yes to something else is a new request.
        say("delete it")
        waitFor("the next request") { asked.size == 2 }
        gone()
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** A question about the same thing can still name another amount. */
    @Test fun theLabelIsReadWhenTheModelNamesAnotherAmount() {
        page()
        driver.runOnMainSync { page.all().filterIsInstance<Button>().single { it.text.toString() == "Pay now" }.text = "Continue to payment with Mastercard 1,900.00" }
        SystemClock.sleep(500)
        val (x, y) = at("Continue to payment with Mastercard 1,900.00")
        next("tap_critical" to """{"x":$x,"y":$y,"question":"Pay 900 shekels?","details":"Only 19 shekels"}""")
        say("pay for it")
        shows()
        // Android draws the letters of a button as capitals.
        assertTrue("$said", said.any { it.contains("Mastercard 1,900.00", true) && "Pay now?" in it })
        assertTrue("$said", said.none { "shekels" in it })
        touch("Cancel")
        gone()
    }

    /** What was typed is part of what the user agreed to, also when it was changed by hand. */
    @Test fun aChangedAmountIsNotPaid() {
        page()
        next(tap("Pay now"))
        say("pay for it")
        shows()
        driver.runOnMainSync { page.all().filterIsInstance<EditText>().first().setText("Twenty minutes late") }
        SystemClock.sleep(500)
        touch("Pay")
        hears(Phrases.screenChanged.english)
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** A total stands far from the button that pays it. */
    @Test fun aTotalThatChangedIsNotPaid() {
        page()
        lateinit var total: android.widget.TextView
        driver.runOnMainSync { total = android.widget.TextView(page.context).apply { text = "Total $20" }; page.addView(total, 0) }
        SystemClock.sleep(500)
        next(tap("Pay now"))
        say("pay for it")
        shows()
        driver.runOnMainSync { total.text = "Total $200" }
        SystemClock.sleep(500)
        touch("Pay")
        hears(Phrases.screenChanged.english)
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** Halo does not know this button, and the model names another amount than it shows. */
    @Test fun aQuestionWithAnotherAmountIsNotAsked() {
        page()
        driver.runOnMainSync { page.all().filterIsInstance<Button>().single { it.text.toString() == "Open" }.text = "Continue 900"; page.addView(android.widget.TextView(page.context).apply { text = "2 pizzas" }, 0) }
        SystemClock.sleep(500)
        val (x, y) = at("Continue 900")
        next("tap_critical" to """{"x":$x,"y":$y,"question":"Pay 9 dollars?","details":"2 pizzas"}""")
        say("go on")
        shows()
        assertTrue("$said", said.any { it.contains("Continue 900", true) && "2 pizzas" in it && "Pay now?" in it })
        assertTrue("$said", said.none { "9 dollars" in it })
        touch("Cancel")
        gone()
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

    /** The button names no amount, but the page does. */
    @Test fun anAmountThatIsNotOnThePageIsLeftOut() {
        page()
        driver.runOnMainSync { page.addView(android.widget.TextView(page.context).apply { text = "Total \u20aa1,900" }, 0) }
        SystemClock.sleep(500)
        val (x, y) = at("Pay now")
        next("tap_critical" to """{"x":$x,"y":$y,"question":"Pay 900 shekels?","details":"Total 900"}""")
        say("pay for it")
        shows()
        assertTrue("$said", said.any { "Pay now?" in it } && said.none { "900" in it })
        touch("Cancel")
        gone()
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

    /** The page shows its price as a picture, so nothing can prove what the model read there. */
    @Test fun aPaymentWithoutAPriceOnThePageSaysSo() {
        page()
        val (x, y) = at("")
        next("tap_critical" to """{"x":$x,"y":$y,"question":"Should I pay 269 shekels","details":"Total 269"}""")
        say("pay for it")
        shows()
        assertTrue("$said", said.any { "Pay now?" in it && Phrases.noPrice.english in it } && said.none { "269" in it })
        picture("card-no-price")
        touch("Cancel")
        gone()
    }

    /** The words stay the same, and still something else would be bought. */
    @Test fun aBoxThatWasTickedIsNotPaid() {
        page()
        lateinit var box: android.widget.CheckBox
        driver.runOnMainSync { box = android.widget.CheckBox(page.context).apply { text = "Every month" }; page.addView(box, 0) }
        SystemClock.sleep(500)
        next(tap("Pay now"))
        say("pay for it")
        shows()
        driver.runOnMainSync { box.isChecked = true }
        SystemClock.sleep(500)
        touch("Pay")
        hears(Phrases.screenChanged.english)
        settled()
        assertTrue("$pressed", pressed.isEmpty())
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
        val y = at[1] * SkydiveVideo.captureSize(screen.width(), screen.height()).second / screen.height()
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
            val (width, height) = SkydiveVideo.captureSize(screen.width(), screen.height())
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
            val (width, height) = SkydiveVideo.captureSize(screen.width(), screen.height())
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

    /** A dialog that comes and goes can have changed what the button does. */
    @Test fun aWindowInBetweenEndsTheQuestion() {
        page()
        next(tap("Pay now"))
        say("pay for it")
        shows()
        lateinit var dialog: android.app.AlertDialog
        driver.runOnMainSync { dialog = android.app.AlertDialog.Builder(page.context).setMessage("New price").show() }
        SystemClock.sleep(400)
        driver.runOnMainSync { dialog.dismiss() }
        hears(Phrases.screenChanged.english)
        gone()
        settled()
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
    private fun whatsapp(name: String, before: () -> Unit = {}) {
        page()
        lateinit var title: android.widget.TextView
        driver.runOnMainSync {
            title = android.widget.TextView(page.context).apply { text = "Chats" }
            page.addView(title, 0)
            page.all().filterIsInstance<EditText>().single().setText("")
        }
        chat = {
            title.text = name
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
            answer(tap("Send"))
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

    @Test fun liveAnotherChatNeedsItsOwnYes() {
        whatsapp("Family")
        shows()
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** The user began to say something, and nobody knows yet what. */
    @Test fun liveTalkingTakesBackAWhatsappYes() {
        whatsapp("Dana Levi") { driver.runOnMainSync { turns!!.event(JSONObject("""{"type":"turn.created","turn":{"role":"user"}}""")) } }
        shows()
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

    /** Words that nobody understood end the spoken answer. The card can still be tapped. */
    @Test fun liveAMissedAnswerNeedsATap() {
        liveTextDana()
        user("")
        hears(Phrases.needsTap.english)
        assertFalse(SkydiveForeground.active!!.asking)
        shows()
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
            half = page.all().filterIsInstance<Button>().single { it.text.toString() == "Pay now" }.height / 2 * SkydiveVideo.captureSize(screen.width(), screen.height()).second / screen.height()
        }
        next("swipe" to """{"x1":$x,"y1":$y,"x2":$x,"y2":${y + half + 3}}""")
        next("done" to "{}")
        say("swipe a little down")
        waitFor("the second refusal") { asked.size == 4 }
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }

    @Test fun cancelAndNoPressNothing() {
        page()
        next(tap("Pay now"))
        say("pay for it")
        shows()
        touch("Cancel")
        hears("Cancelled.")
        gone()
        next(tap("Pay now"))
        say("pay for it")
        shows()
        waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
        said.clear()
        say("no, don't pay")
        hears("Cancelled.")
        gone()
        settled()
        assertTrue("$pressed", pressed.isEmpty())
        assertEquals(2, asked.size)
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
        SystemClock.sleep(800)
        next("zoom" to """{"x":530,"y":600,"in":true}""")
        next("done" to "{}")
        say("zoom in")
        waitFor("the end of the turn") { asked.size == 4 }
        assertEquals(2, fingers)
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
        val scale = bounds.width() / SkydiveVideo.captureSize(bounds.width(), bounds.height()).first.toFloat()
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

    /** What the user agreed to is gone, so a yes must not press what is there now. */
    @Test fun anotherScreenEndsTheQuestion() {
        page()
        next(tap("Send"))
        say("send it")
        shows()
        shell("am start -W -a android.settings.SETTINGS")
        hears(Phrases.screenChanged.english)
        gone()
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** The text changed after Halo read it. */
    @Test fun anotherMessageIsNotSent() {
        page()
        next(tap("Send"))
        say("send it")
        shows()
        driver.runOnMainSync { page.all().filterIsInstance<EditText>().single().setText("Something else") }
        SystemClock.sleep(500)
        touch("Send")
        hears(Phrases.screenChanged.english)
        assertTrue("$pressed", pressed.isEmpty())
    }

    @Test fun haloCannotAnswerItsOwnCard() {
        page()
        next(tap("Send"))
        say("send it")
        shows()
        val session = SkydiveForeground.active!!
        val screen = context.getSystemService(android.view.WindowManager::class.java)!!.maximumWindowMetrics.bounds
        val (width, height) = SkydiveVideo.captureSize(screen.width(), screen.height())
        val spot = IntArray(2)
        var done: Boolean? = null
        driver.runOnMainSync {
            val yes = card!!.all().filterIsInstance<Button>().single { it.text.toString() == "Send" }.also { it.getLocationOnScreen(spot) }
            session.dispatch("click", JSONObject().put("input_window", session.generation).put("x", (spot[0] + yes.width / 2) * width / screen.width())
                .put("y", (spot[1] + yes.height / 2) * height / screen.height())) { done = it }
        }
        waitFor("a refusal") { done == false }
        assertNotNull(card())
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** OpenAI voice has no tools, so it says it with a command and then clicks. */
    @Test fun aCommandBeforeTheClickAsksToo() {
        page()
        next("done" to "{}")
        say("hi")
        waitFor("a picture") { asked.size == 1 }
        SystemClock.sleep(700)
        val (x, y) = at("")
        next("done" to "{}")
        driver.runOnMainSync {
            val session = SkydiveForeground.active!!
            session.run(PhoneCommand.parse("@confirm/he \u05dc\u05e9\u05dc\u05dd 269 \u05e9\u05e7\u05dc\u05d9\u05dd? | \u05d7\u05e0\u05d5\u05ea \u05dc\u05d3\u05d5\u05d2\u05de\u05d4, \u05d0\u05d5\u05d6\u05e0\u05d9\u05d5\u05ea")!!)
            session.dispatch("click", JSONObject().put("input_window", session.generation).put("x", x).put("y", y)) {}
        }
        shows()
        picture("card-hebrew")
        assertTrue("$pressed", pressed.isEmpty())
        touch("\u05db\u05df")
        waitFor("the button") { pressed.toList() == listOf("") }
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
