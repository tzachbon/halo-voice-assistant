package inc.`fun`.joyride

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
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

    /** What Halo said aloud, and what it did on the phone. */
    private val said = CopyOnWriteArrayList<String>()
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
        override fun whatsapp(number: String, text: String): Boolean { acts.add("whatsapp $number $text"); return true }
        override fun sms(number: String, text: String, sent: (Boolean) -> Unit) {
            acts.add("sms $number $text")
            main.postDelayed({ sent(textArrives) }, 300)
        }
    }

    @Before fun begin() {
        assumeTrue(ServerSettings(context).model.isEmpty())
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
        if (live) Look(context).source = Source.LIVE
        val direct = Outside().live
        Outside.now = Outside(
            live = if (real) direct else { owner, events -> object : Ears {
                init { turns = LiveTurns({ owner.asking || owner.pending }, Consent::closes, events::heard) {} }
                override val steady get() = true
                override fun listen(language: String, switch: Boolean) { hearing = events }
                override fun cancel() { hearing = null }
                override fun speak(text: String) { said.add(text) }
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
                    main.postDelayed({ started(id) }, 20)
                    main.postDelayed({ finished(id) }, 200)
                    return true
                }
                override fun stop() {}
                override fun shutdown() {}
            } },
            chat = { address, key, model, briefing -> object : ServerChat(address, key, model, briefing) {
                override fun send(body: JSONObject, wanted: () -> Boolean): JSONObject {
                    val messages = body.getJSONArray("messages")
                    val last = messages.getJSONObject(messages.length() - 1).getJSONArray("content")
                    asked.add(last.getJSONObject(0).getString("text"))
                    assertEquals("A request without a picture", 2, last.length())
                    return (answers.poll() ?: throw AssertionError("The server was asked too often: $asked"))()
                }
            } },
            phone = { TestPhone(it) })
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

    @After fun end() {
        driver.runOnMainSync { SkydiveForeground.active?.end() }
        Outside.now = Outside()
        Look(context).source = Source.OPENAI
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

    @Test fun anAnswerThatWasNotHeardEndsTheQuestion() {
        textDana()
        waitFor("Halo to listen") { hearing != null }
        driver.runOnMainSync { hearing!!.nothing() }
        hears(Phrases.noAnswer.english)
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
        hears("Texting Dana Levi: I'm late")
        hears("Sent.")
        assertEquals(listOf("sms 0501111111 I'm late"), acts.toList())
        assertEquals(1, asked.size)
    }

    @Test fun liveANoAfterTheYesStillStopsIt() {
        liveTextDana()
        user("yes")
        hears("Texting Dana Levi: I'm late")
        user("no, stop")
        hears("Cancelled.")
        settled()
        assertTrue(acts.isEmpty())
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
        assumeTrue(!context.getSharedPreferences("account", Context.MODE_PRIVATE).contains("session"))
        SystemClock.sleep(1_000)
        over()
    }

    @Test fun aTextThatFailsIsSaidAloud() {
        textArrives = false
        textDana()
        say("yes")
        hears("The message to Dana Levi wasn't sent.")
    }
}
