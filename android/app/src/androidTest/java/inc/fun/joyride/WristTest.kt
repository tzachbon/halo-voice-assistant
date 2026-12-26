package inc.`fun`.joyride

import android.app.KeyguardManager
import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import inc.`fun`.joyride.skydive.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Sessions that begin on a watch. A stand-in plays the watch over the real messages: it holds the call, talks like GPT-Live and answers
 * Halo's questions. The model and the phone's calls and texts are replaced, so nobody is ever contacted. It locks the phone, so run it on a test device.
 */
class WristTest {
    private val driver = InstrumentationRegistry.getInstrumentation()
    private val context = driver.targetContext
    private val automation = driver.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText().trim() }

    private val acts = CopyOnWriteArrayList<String>()
    /** Every request to the model, whole. */
    private val asked = CopyOnWriteArrayList<String>()
    private val pictures = CopyOnWriteArrayList<Boolean>()
    private val answers = LinkedBlockingQueue<() -> JSONObject>()
    private var enabled = ""
    private var voiceBefore: String? = null
    private var keepBefore: Boolean? = null
    private var sendBefore: Set<String>? = null
    private lateinit var watch: Watch
    private var begun = false

    private fun waitFor(what: String, limit: Long = 15_000, ready: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + limit
        while (!ready()) {
            assertTrue("Never saw $what. Watch got ${watch.got.map { it.optString("type") + it.optString("text") + it.optString("reason") }}, did $acts", SystemClock.uptimeMillis() < end)
            SystemClock.sleep(30)
        }
    }

    /** The watch at the other end. */
    private inner class Watch(private val secure: Boolean = true) {
        private val pair = ParcelFileDescriptor.createSocketPair()
        val phone = Wrist(ParcelFileDescriptor.AutoCloseInputStream(pair[0]), ParcelFileDescriptor.AutoCloseOutputStream(pair[0].dup()))
        private val from = ParcelFileDescriptor.AutoCloseInputStream(pair[1])
        private val to = ParcelFileDescriptor.AutoCloseOutputStream(pair[1].dup())
        val got = CopyOnWriteArrayList<JSONObject>()
        /** Whether it is unlocked on the wrist now. */
        @Volatile var unlocked = secure
        /** Runs before it answers a question of the phone, such as with a "no" that was still on its way. Null keeps it silent. */
        @Volatile var beforePong: (() -> Unit)? = {}
        val card get() = got.lastOrNull { it.optString("type") in setOf("card", "closed") }?.takeIf { it.optString("type") == "card" }
        val lines get() = got.filter { it.optString("type") == "line" }.map { it.getString("text") }
        val ended get() = got.lastOrNull { it.optString("type") == "end" }

        fun tell(type: String, fill: JSONObject.() -> Unit = {}) { try { Frames.write(to, JSONObject().put("type", type).apply(fill)) } catch (_: IOException) {} }
        private fun event(event: JSONObject) = tell("event") { put("data", event.toString()) }
        /** The newest sentence of the user. GPT-Live names it in a handover. */
        var turn = 0
            private set
        fun user(text: String) {
            began()
            ends(text)
        }
        fun began() = event(JSONObject("""{"type":"turn.created","turn":{"id":"turn${++turn}","role":"user"}}"""))
        /** The end of a sentence whose beginning was already told with [began]. */
        fun ends(text: String) = event(JSONObject().put("type", "turn.done").put("turn", JSONObject().put("id", "turn$turn").put("role", "user").put("transcript", text)))
        /** Its microphone hears a voice, or that is over. The service reports the words much later. */
        fun voice(on: Boolean) = tell("voice") { put("on", on) }
        fun hands(id: String, text: String, from: Int = turn) = event(JSONObject().put("type", "delegation.created").put("item", JSONObject().put("id", id).put("target", "client").put("content", LiveTurns.content(text)).put("user_bidi_turn_id", "turn$from")))
        fun cut() { to.close(); from.close() }

        fun start() {
            Thread {
                while (true) {
                    val message = try { Frames.read(from) } catch (_: IOException) { null } ?: break
                    got.add(message)
                    when (message.optString("type")) {
                        "sdp" -> tell("open")
                        // The voice reads every line exactly as it was told to.
                        "send" -> Regex("add nothing: \"(.*)\"$", RegexOption.DOT_MATCHES_ALL).find(JSONObject(message.getString("data")).optJSONArray("content")
                            ?.optJSONObject(0)?.optString("text").orEmpty())?.let { line ->
                            event(JSONObject("""{"type":"turn.created","turn":{"role":"assistant"}}"""))
                            event(JSONObject().put("type", "output_transcript.added").put("item", JSONObject().put("text", line.groupValues[1])))
                            event(JSONObject("""{"type":"turn.done","turn":{"role":"assistant"}}"""))
                        }
                        // Below zero it only asks whether the watch is still there.
                        "ping" -> (if (message.getInt("n") < 0) ({}) else beforePong)?.let { before ->
                            before()
                            tell("pong") { put("n", message.getInt("n")).put("secure", unlocked) }
                        }
                    }
                }
            }.start()
            tell("hello") { put("v", Frames.VERSION).put("secure", secure) }
            tell("offer") { put("sdp", "v=0 watch") }
            assertTrue(phone.greet())
            driver.runOnMainSync { SkydiveForeground.start(context, phone) }
        }
    }

    private inner class TestPhone(context: Context) : PhoneActions(context) {
        private val people = listOf(PhoneRow(1, "Dana Levi", "0501111111", false, true), PhoneRow(2, "Robert", "0502222222", false, true))
        override fun phones(from: Uri) = from.lastPathSegment.orEmpty().let { query -> if ("/filter/" !in from.toString()) people else people.filter { it.name.startsWith(query, true) } }
        override fun call(number: String, locked: Boolean) = acts.add("call $number")
        override fun open(words: String) = if (words == "Google Maps") "Maps".also { acts.add("open $words") } else super.open(words)
        override fun whatsapp(number: String, text: String) = acts.add("whatsapp $number $text").also { chat() }
        override fun sms(number: String, text: String, sent: (Boolean) -> Unit) { acts.add("sms $number $text"); sent(true) }
    }

    /** Only writes down what would open the clock app. */
    private fun TestActions(context: Context) = QuickActions(object : android.content.ContextWrapper(context) {
        override fun startActivity(intent: android.content.Intent) { acts.add("${intent.action}") }
    })

    /** What someone says that asks for nothing. Everything else here is for the phone side. */
    private val chatter = setOf("great", "thanks")
    /** The sorter has no word for this one, so only its handover starts it. */
    @Volatile private var unsorted = ""
    private fun fake(briefing: String, role: Role): ServerChat = object : ServerChat("", "", "test", briefing, role) {
        override fun send(body: JSONObject, wanted: ServerChat.Call): JSONObject {
            if (role === Role.SORT) {
                val text = body.getJSONArray("messages").let { it.getJSONObject(it.length() - 1) }.getJSONArray("content").getJSONObject(0).getString("text")
                val sentence = text.substringAfter("The user says: ").substringBefore("\n")
                if (sentence == unsorted) throw IOException()
                return JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", if (sentence in chatter) "TALK" else "PHONE"))))
            }
            asked.add(body.toString())
            val messages = body.getJSONArray("messages")
            pictures.add("image_url" in messages.getJSONObject(messages.length() - 1).toString())
            return (answers.poll() ?: throw IOException())()
        }
    }
    private fun answer(vararg calls: Pair<String, String>) = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", "")
        .put("tool_calls", JSONArray(calls.mapIndexed { i, (name, arguments) -> JSONObject().put("id", "c$i-${asked.size}").put("type", "function")
            .put("function", JSONObject().put("name", name).put("arguments", arguments)) })))))
    private fun next(vararg calls: Pair<String, String>) { answers.add { answer(*calls) } }

    @Before fun begin() {
        assumeTrue(ServerSettings(context).model.isEmpty())
        begun = true
        val look = context.getSharedPreferences("look", Context.MODE_PRIVATE)
        voiceBefore = look.getString("voice", null)
        // Every session is kept otherwise, beside the user's own talks.
        keepBefore = look.all["keep_talks"] as? Boolean
        Look(context).keepTalks = false
        for (permission in PhoneActions.PERMISSIONS + "android.permission.POST_NOTIFICATIONS") shell("pm grant ${context.packageName} $permission")
        enabled = shell("settings get secure enabled_accessibility_services")
        shell("settings put secure enabled_accessibility_services ${ComponentName(context, SkydiveWindows::class.java).flattenToString()}")
        shell("settings put secure accessibility_enabled 1")
        watch = Watch()
        waitFor("Halo Controls") { SkydiveWindows.instance?.canCapture == true }
        ServerSettings(context).run { save("https://example.invalid/v1", "test", null); enabled = true }
        Look(context).voice = Provider.CHATGPT
        Memory(context).run { name = "Zelda"; remember("allergic to walnuts") }
        Outside.now = Outside(plan = { _, briefing, role -> fake(briefing, role) }, chat = { _, _, _, briefing, role -> fake(briefing, role) }, phone = { TestPhone(it) }, quick = { TestActions(it) }, trade = { "v=0 service" }, whatsapp = context.packageName)
        sendBefore = look.getStringSet("send_apps", null)?.toSet()
        // The page of these tests plays a messaging app.
        Look(context).sendApps = setOf(context.packageName)
        shell("svc power stayon false")
    }

    @After fun end() {
        // A skipped test changed nothing, so there is nothing to put back.
        if (!begun) return
        driver.runOnMainSync { SkydiveForeground.active?.end() }
        Outside.now = Outside()
        Memory(context).run { name = ""; notes.toList().forEach(::forget) }
        context.getSharedPreferences("look", Context.MODE_PRIVATE).edit().putString("voice", voiceBefore).remove("keep_talks")
            .apply { keepBefore?.let { putBoolean("keep_talks", it) }; if (sendBefore == null) remove("send_apps") else putStringSet("send_apps", sendBefore) }.commit()
        ServerSettings(context).store.edit().clear().commit()
        if (enabled.isNotEmpty()) shell(if (enabled == "null") "settings delete secure enabled_accessibility_services" else "settings put secure enabled_accessibility_services $enabled")
        // Last, because it can fail, and the next test needs all of the above.
        try { unlock() } finally { shell("svc power stayon true") }
    }

    private val shut get() = context.getSystemService(KeyguardManager::class.java)!!.isKeyguardLocked
    private fun lock() {
        shell("locksettings clear --old 1234")
        shell("locksettings set-pin 1234")
        shell("input keyevent 223")
        waitFor("a locked phone") { shut }
    }
    private fun unlock() {
        // Android needs a moment to forget the PIN, and until then it asks for it instead.
        val end = SystemClock.uptimeMillis() + 60_000
        while (shut || !context.getSystemService(PowerManager::class.java)!!.isInteractive) {
            assertTrue("The phone stays locked: ${shell("locksettings verify")}", SystemClock.uptimeMillis() < end)
            shell("locksettings clear --old 1234")
            shell("input keyevent 224")
            SystemClock.sleep(500)
            shell("wm dismiss-keyguard")
            SystemClock.sleep(1_000)
        }
    }
    private fun open(locked: Boolean = true, secure: Boolean = true) {
        if (locked) lock() else unlock()
        if (!secure) watch = Watch(secure = false)
        watch.start()
        waitFor("the greeting") { watch.lines.isNotEmpty() && watch.got.any { it.optString("type") == "sound" && it.optBoolean("mic") } }
    }
    private fun textDana() {
        next("sms" to """{"who":"Dana","message":"I'm late"}""")
        watch.user("text Dana I'm late")
        watch.hands("d1", "Text Dana that the user is late")
        waitFor("the question on the watch") { watch.card != null }
        waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
    }
    private fun says(line: String) = waitFor("\"$line\"") { line in watch.lines }
    /** Long enough for anything that was still waiting to go out. */
    private fun settled() = SystemClock.sleep(SpokenActions.CANCEL_MS + LiveTurns.TAIL_MS + Barrier.ANSWER_MS + 1_500)
    private fun over() = waitFor("the end") { SkydiveForeground.active == null && watch.ended != null }

    @Test fun aLockedPhoneSendsATextAfterAYesOnTheWatch() {
        open()
        textDana()
        assertEquals("I'm late", watch.card!!.getString("text"))
        assertTrue("$acts", acts.isEmpty())
        watch.user("yes")
        waitFor("the text") { acts.isNotEmpty() }
        settled()
        assertEquals(listOf("sms 0501111111 I'm late"), acts.toList())
        assertFalse("A picture of a locked phone", pictures.any { it })
    }

    @Test fun aTapOnTheWatchIsAYesToo() {
        open()
        textDana()
        val card = watch.card!!.getInt("id")
        watch.tell("answer") { put("card", card).put("yes", true) }
        waitFor("the text") { acts.isNotEmpty() }
        // That card is over, so tapping it again does nothing.
        watch.tell("answer") { put("card", card).put("yes", true) }
        settled()
        assertEquals(listOf("sms 0501111111 I'm late"), acts.toList())
    }

    /** It was said in time, and only the connection was slow. */
    @Test fun aNoThatArrivesLateStillCounts() {
        open()
        textDana()
        watch.beforePong = { watch.user("no, wait") }
        watch.user("yes")
        says("Cancelled.")
        settled()
        assertTrue("$acts", acts.isEmpty())
    }

    /** Runs [then] at the watch's first answer, and lets the watch answer right after [first]. */
    private fun once(first: () -> Unit, then: () -> Unit) {
        var done = false
        watch.beforePong = { if (!done) { done = true; first(); Thread(then).start() } }
    }
    /** A "no" that the watch hears now and the service reports 2.4 seconds later. */
    private fun slowNo() = once({ watch.voice(true) }) {
        SystemClock.sleep(1_200)
        watch.voice(false)
        SystemClock.sleep(1_200)
        watch.user("no, wait")
    }

    /** Only the microphone knows about it when the text is due. */
    @Test fun aNoThatTheServiceReportsLateStillCounts() {
        open()
        textDana()
        slowNo()
        watch.user("yes")
        says("Cancelled.")
        settled()
        assertTrue("$acts", acts.isEmpty())
    }

    /** It began during Halo's own voice, so it has no beginning of its own. */
    @Test fun aNoRightAfterHalosOwnVoiceStillCounts() {
        open()
        textDana()
        watch.user("yes")
        waitFor("the announcement") { SkydiveForeground.active?.pending == true }
        watch.voice(true)
        SystemClock.sleep(SpokenActions.CANCEL_MS + 2_400)
        watch.user("no, wait")
        watch.voice(false)
        says("Cancelled.")
        settled()
        assertTrue("$acts", acts.isEmpty())
    }

    @Test fun aNoiseOnTheWatchOnlyDelaysAText() {
        open()
        textDana()
        var since = 0L
        once({ watch.voice(true); since = SystemClock.uptimeMillis() }) { SystemClock.sleep(700); watch.voice(false) }
        watch.user("yes")
        waitFor("the text") { acts.isNotEmpty() }
        assertTrue("It did not wait", SystemClock.uptimeMillis() - since >= Unreported.REPORT_MS - 200)
        settled()
        assertEquals(1, acts.size)
    }

    /** Any of those noises could be a "no" that nobody reported yet. */
    @Test fun noiseAfterNoiseOnTheWatchCancelsAText() {
        open()
        textDana()
        once({ watch.voice(true) }) {
            while (Phrases.tooNoisy.english !in watch.lines && acts.isEmpty() && watch.ended == null) { SystemClock.sleep(700); watch.voice(false); SystemClock.sleep(100); watch.voice(true) }
        }
        watch.user("yes")
        waitFor("the end of the wait", 25_000) { Phrases.tooNoisy.english in watch.lines || acts.isNotEmpty() }
        settled()
        assertTrue("$acts", acts.isEmpty())
    }

    /** Halo dropped such texts before. */
    @Test fun thanksAfterTheYesDoesNotStopIt() {
        open()
        textDana()
        var once = true
        watch.beforePong = { if (once) { once = false; watch.user("thanks") } }
        watch.user("yes")
        waitFor("the text") { acts.isNotEmpty() }
        settled()
        assertEquals(1, acts.size)
    }

    @Test fun aWatchThatDoesNotAnswerSendsNothing() {
        open()
        textDana()
        watch.beforePong = null
        watch.user("yes")
        says(Phrases.watchSilent.english)
        settled()
        assertTrue("$acts", acts.isEmpty())
    }

    @Test fun aWatchThatWasTakenOffSendsNothing() {
        open()
        textDana()
        watch.beforePong = { watch.unlocked = false }
        watch.user("yes")
        over()
        settled()
        assertTrue("$acts", acts.isEmpty())
    }

    @Test fun aBrokenConnectionEndsItAndSendsNothing() {
        open()
        textDana()
        watch.beforePong = { watch.cut() }
        watch.user("yes")
        waitFor("the end") { SkydiveForeground.active == null }
        settled()
        assertTrue("$acts", acts.isEmpty())
    }

    /** On the phone a plain call needs no question. */
    @Test fun aCallFromTheWatchIsAlwaysAsked() {
        open()
        next("call" to """{"who":"Dana"}""")
        watch.user("call Dana")
        watch.hands("d1", "Call Dana")
        waitFor("the question on the watch") { watch.card != null }
        settled()
        assertTrue("$acts", acts.isEmpty())
        waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
        watch.user("yes")
        over()
        assertEquals(listOf("call 0501111111"), acts.toList())
    }

    @Test fun theScreenOfALockedPhoneIsLeftAlone() {
        open()
        for ((i, tool) in listOf("open_app" to """{"name":"Settings"}""", "tap" to """{"x":100,"y":100}""", "go_home" to "{}", "whatsapp" to """{"who":"Dana","message":"I'm late"}""").withIndex()) {
            val before = watch.lines.count { it == Phrases.unlockFirst.english }
            next(tool)
            watch.user("do it")
            watch.hands("d$i", "Do it")
            waitFor("${tool.first} to be refused") { watch.lines.count { it == Phrases.unlockFirst.english } > before }
        }
        assertTrue("$acts", acts.isEmpty())
        assertNull(watch.card)
    }

    /** None of these needs the screen. The model learns what Android did, also when that phone has no flashlight. */
    @Test fun aLockedPhoneControlsSoundAndLight() {
        open()
        val sound = context.getSystemService(AudioManager::class.java)!!
        val before = sound.getStreamVolume(AudioManager.STREAM_MUSIC)
        fun ask(i: Int, tool: Pair<String, String>, outcome: String) {
            next(tool)
            next("reply" to """{"text":"Did $i."}""")
            watch.user("do it")
            watch.hands("d$i", "Do it")
            says("Did $i.")
            assertTrue(asked.last(), outcome in asked.last())
        }
        try {
            assertTrue(shut)
            ask(1, "media" to """{"action":"pause"}""", "done, Halo sent pause")
            ask(2, "volume" to """{"action":"set","percent":100}""", "the media volume is 100 percent now")
            assertEquals(sound.getStreamMaxVolume(AudioManager.STREAM_MUSIC), sound.getStreamVolume(AudioManager.STREAM_MUSIC))
            val cameras = context.getSystemService(android.hardware.camera2.CameraManager::class.java)!!
            val light = cameras.cameraIdList.any { cameras.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ask(3, "flashlight" to """{"on":true}""", if (light) Phrases.flashlight(true).english else Phrases.noFlashlight.english)
            if (light) ask(4, "flashlight" to """{"on":false}""", Phrases.flashlight(false).english)
            assertTrue("The phone was unlocked", shut)
        } finally { sound.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0) }
        assertFalse(pictures.any { it })
    }

    /** The clock app would open behind the lock, where nobody sees whether it took the alarm. */
    @Test fun aLockedPhoneSetsNoAlarmAndNoTimer() {
        open()
        for ((i, tool) in listOf("set_alarm" to """{"hour":7,"minute":0}""", "set_timer" to """{"seconds":60}""").withIndex()) {
            val before = watch.lines.count { it == Phrases.unlockFirst.english }
            next(tool)
            watch.user("wake me")
            watch.hands("d$i", "Wake me")
            waitFor("${tool.first} to be refused") { watch.lines.count { it == Phrases.unlockFirst.english } > before }
        }
        settled()
        assertTrue("$acts", acts.isEmpty())
    }

    @Test fun aLockedPhoneReadsTheCalendarAndAddsAfterAYesOnTheWatch() {
        assumeTrue(TestCalendar.none(context))
        TestCalendar(context).use { calendar ->
            val at = java.time.LocalDateTime.parse("2027-03-14T09:00")
            CalendarActions(context).run { assertTrue(add(CalendarEvent("Dentist", at, at.plusHours(1), false), place()!!)) }
            open()
            next("calendar_read" to """{"from":"2027-03-14","to":"2027-03-14"}""")
            next("reply" to """{"text":"The dentist at nine."}""")
            watch.user("what do I have on 14 March")
            watch.hands("d1", "What is in the calendar on 14 March")
            says("The dentist at nine.")
            assertTrue(asked.last(), "09:00 to 10:00: Dentist" in asked.last())
            next("calendar_add" to """{"title":"Lunch with Dana","start":"2027-03-14T13:00"}""")
            next("done" to "{}")
            watch.user("add lunch with Dana that day at one")
            watch.hands("d2", "Add lunch with Dana on 14 March at 13:00")
            waitFor("the question on the watch") { watch.card != null }
            assertTrue("${watch.card}", "Lunch with Dana" in watch.card.toString() && "Calendar: Halo test" in watch.card.toString())
            waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
            assertEquals(listOf("Dentist"), calendar.titles())
            watch.user("yes, add it")
            says(Phrases.eventAdded.english)
            assertEquals(listOf("Dentist", "Lunch with Dana"), calendar.titles().sorted())
            assertTrue("The phone was unlocked", shut)
        }
    }

    /** Someone logs out on the phone, and Halo clears it. The watch has to hear why, and Android must not end the app. */
    @Test fun noSessionStartsWhileThePhoneIsCleared() {
        val cleared = kotlinx.coroutines.CompletableDeferred<Unit>()
        val over = CountDownLatch(1)
        driver.runOnMainSync { HaloUser.hold({ cleared.await() }) { over.countDown() } }
        try {
            watch.start()
            waitFor("a refusal") { watch.ended?.getString("reason") == "Open Halo on your phone first." }
            SystemClock.sleep(1_000)
            assertNull(SkydiveForeground.active)
        } finally {
            cleared.complete(Unit)
            assertTrue(over.await(10, TimeUnit.SECONDS))
        }
    }

    /** The user unlocks the phone while the model still thinks. They did not ask for anything on it. */
    @Test fun anOldRequestDoesNotStartAfterTheUnlock() {
        open()
        answers.add {
            unlock()
            // Said with an open phone, but it asks for nothing.
            watch.user("great")
            SystemClock.sleep(1_000)
            answer("open_app" to """{"name":"Settings"}""")
        }
        watch.user("open the settings")
        watch.hands("d1", "Open the settings")
        says(Phrases.unlockFirst.english)
        settled()
        assertNotEquals("com.android.settings", SkydiveWindows.instance?.target()?.app)
        // What the user says next doesn't go on with it either. They have to ask again.
        next("reply" to """{"text":"Hello."}""")
        watch.user("hello there")
        watch.hands("d3", "Hello there")
        says("Hello.")
        assertFalse(asked.last(), "This task is not finished" in asked.last())
        // A new request can use the screen, and sees it.
        next("done" to "{}")
        watch.user("what is on the screen")
        watch.hands("d2", "What is on the screen")
        waitFor("a picture") { pictures.last() }
    }

    /** Halo opens some apps without the model. The sentence began on a locked phone, so that must not happen after the unlock either. */
    @Test fun aSentenceThatBeganOnALockedPhoneOpensNothing() {
        open()
        watch.began()
        waitFor("the beginning") { SkydiveForeground.active?.bornAway == true }
        unlock()
        waitFor("the open phone") { driver.runOnMainSync { SkydiveForeground.active?.observe() }; SkydiveForeground.active?.away == false }
        next("open_app" to """{"name":"Google Maps"}""")
        watch.ends("open Google Maps")
        watch.hands("d1", "Open Google Maps")
        says(Phrases.unlockFirst.english)
        settled()
        assertTrue("$acts", acts.isEmpty())
    }

    /** Nobody could sort the sentence, and GPT-Live hands it over long after it. By then the phone is open. */
    @Test fun aLateRequestFromALockedPhoneSeesAndOpensNothing() {
        open()
        unsorted = "what is on my screen"
        watch.user(unsorted)
        waitFor("the beginning") { SkydiveForeground.active?.bornAway == true }
        unlock()
        waitFor("the open phone") { driver.runOnMainSync { SkydiveForeground.active?.observe() }; SkydiveForeground.active?.away == false }
        next("open_app" to """{"name":"Google Maps"}""")
        watch.hands("d1", "Look at the screen and open Google Maps")
        says(Phrases.unlockFirst.english)
        settled()
        assertFalse("A picture for the old request", pictures.any { it })
        assertTrue("$acts", acts.isEmpty())
        // The next sentence is from an open phone, and it is a task of its own.
        next("reply" to """{"text":"Hello."}""")
        watch.user("hello there")
        says("Hello.")
        assertEquals(false, SkydiveForeground.active?.bornAway)
        assertTrue("$pictures", pictures.last())
    }

    /** The rest of a request from a locked phone goes on by itself after the yes. The user unlocked the phone, but did not ask again. */
    private fun textAndThenMaps(yes: () -> Unit) {
        open()
        next("plan" to """{"parts":["text Dana","open Google Maps"]}""", "sms" to """{"who":"Dana","message":"I'm late"}""")
        watch.user("text Dana I'm late, then open Google Maps")
        watch.hands("d1", "Text Dana that the user is late, then open Google Maps")
        waitFor("the question on the watch") { watch.card != null }
        waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
        unlock()
        waitFor("the open phone") { driver.runOnMainSync { SkydiveForeground.active?.observe() }; SkydiveForeground.active?.away == false }
        next("open_app" to """{"name":"Google Maps"}""")
        yes()
        waitFor("the text") { acts.isNotEmpty() }
        says(Phrases.unlockFirst.english)
        settled()
        assertEquals(listOf("sms 0501111111 I'm late"), acts.toList())
        assertFalse("A picture for the old request", pictures.any { it })
    }
    @Test fun aSpokenYesDoesNotOpenTheScreenForTheRest() = textAndThenMaps { watch.user("yes") }
    @Test fun aTappedYesDoesNotOpenTheScreenForTheRest() = textAndThenMaps { watch.tell("answer") { put("card", watch.card!!.getInt("id")).put("yes", true) } }

    /** The user said yes to a text, and a text needs no screen. */
    @Test fun aLockRightAfterTheYesKeepsTheText() {
        open(locked = false)
        textDana()
        var agreed = false
        var dark = false
        val entered = CountDownLatch(1)
        val locked = CountDownLatch(1)
        val done = CountDownLatch(1)
        // Halo can't notice the lock before the yes, because its main thread waits here until the screen is off.
        Handler(Looper.getMainLooper()).post {
            entered.countDown()
            locked.await(4, TimeUnit.SECONDS)
            SkydiveForeground.active?.let { session ->
                session.watch.tapped(true)
                agreed = session.agreeing != null
                session.observe()
                dark = session.away
            }
            done.countDown()
        }
        assertTrue(entered.await(10, TimeUnit.SECONDS))
        shell("input keyevent 223")
        waitFor("a dark screen", 3_500) { !context.getSystemService(PowerManager::class.java)!!.isInteractive }
        locked.countDown()
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertTrue("The yes was already dealt with", agreed)
        assertTrue("Halo did not notice the lock", dark)
        waitFor("the text") { acts.isNotEmpty() }
        settled()
        assertEquals(listOf("sms 0501111111 I'm late"), acts.toList())
    }

    /** It was asked for on a locked phone, so it stays without the screen when its turn comes after the unlock. */
    @Test fun aRequestThatWaitedOnALockedPhoneOpensNothing() {
        open()
        val held = CountDownLatch(1)
        answers.add { held.await(20, TimeUnit.SECONDS); answer("reply" to """{"text":"It is ten."}""") }
        watch.user("what time is it")
        waitFor("the request") { asked.size == 1 }
        next("open_app" to """{"name":"Google Maps"}""")
        watch.user("then show me the map")
        says(Phrases.doneNext.english)
        unlock()
        waitFor("the open phone") { driver.runOnMainSync { SkydiveForeground.active?.observe() }; SkydiveForeground.active?.away == false }
        held.countDown()
        says("It is ten.")
        says(Phrases.unlockFirst.english)
        settled()
        assertFalse("A picture for the old request", pictures.any { it })
        assertTrue("$acts", acts.isEmpty())
    }

    @Test fun aLockedPhoneStillAnswersInSeveralSteps() {
        open()
        next("about_halo" to "{}")
        next("reply" to """{"text":"I can call and text."}""")
        watch.user("what can you do")
        watch.hands("d1", "What can Halo do")
        says("I can call and text.")
        assertTrue("The name is known", asked.first().contains("Zelda"))
    }

    @Test fun lockingThePhoneDoesNotEndTheTalk() {
        open(locked = false)
        lock()
        next("reply" to """{"text":"Four."}""")
        watch.user("two plus two")
        watch.hands("d1", "Two plus two")
        says("Four.")
        assertFalse(pictures.last())
    }

    /** It could be on anyone's wrist. */
    @Test fun aWatchWithoutAPinLearnsNothingAndDoesNothing() {
        open(locked = false, secure = false)
        // A model can name any tool, also one that it was not given.
        for ((i, tool) in listOf("sms" to """{"who":"Dana","message":"I'm late"}""", "remember" to """{"note":"likes tea"}""", "about_halo" to "{}", "open_app" to """{"name":"Settings"}""").withIndex()) {
            next(tool)
            next("reply" to """{"text":"No $i."}""")
            watch.user("remember that I like tea")
            watch.hands("d$i", "Do it")
            says("No $i.")
        }
        settled()
        assertTrue("$acts", acts.isEmpty())
        assertNull(watch.card)
        assertFalse(pictures.any { it })
        for (secret in listOf("Zelda", "walnuts")) {
            assertFalse("The model learned $secret", asked.any { secret in it })
            assertFalse("The watch learned $secret", watch.got.any { secret in it.toString() })
        }
        assertEquals(listOf("allergic to walnuts"), Memory(context).notes)
        assertFalse("sms was offered", asked.any { "\"name\":\"sms\"" in it.substringAfter("\"tools\"") })
    }

    /** Anyone could be talking there, so nothing of it stays. A watch with a PIN is the user's. */
    @Test fun aWatchWithoutAPinKeepsNoTalk() {
        val talks = Talks.of(context)
        assumeTrue(talks.none)
        Look(context).keepTalks = true
        try {
            for (secure in listOf(true, false)) {
                open(locked = false, secure = secure)
                watch.user("thanks")
                if (secure) waitFor("the talk to be kept") { !talks.none } else settled()
                driver.runOnMainSync { SkydiveForeground.active?.end() }
                over()
                assertEquals("$secure", if (secure) 1 else 0, talks.list().get().size)
                assertTrue(talks.deleteAll().get())
            }
        } finally { talks.deleteAll().get() }
    }

    /** These need no model on the user's own watch. */
    @Test fun aWatchWithoutAPinCannotUseTheShortWay() {
        open(locked = false, secure = false)
        for ((i, wish) in listOf("open Google Maps", "open the clock", "go home").withIndex()) {
            next("reply" to """{"text":"No $i."}""")
            watch.user(wish)
            watch.hands("d$i", wish)
            says("No $i.")
        }
        settled()
        assertTrue("$acts", acts.isEmpty())
    }

    @Test fun muteLastsAcrossAnAnswer() {
        open()
        watch.tell("mute") { put("on", true) }
        waitFor("the microphone to close") { watch.got.last { it.optString("type") == "sound" }.optBoolean("mic").not() }
        driver.runOnMainSync { SkydiveForeground.active!!.tell(Phrases.cancelled) }
        says("Cancelled.")
        SystemClock.sleep(2_000)
        assertFalse(watch.got.last { it.optString("type") == "sound" }.optBoolean("mic"))
    }

    @Test fun aPhoneCallEndsIt() {
        open()
        val sound = context.getSystemService(AudioManager::class.java)!!
        try {
            sound.mode = AudioManager.MODE_IN_COMMUNICATION
            over()
        } finally { sound.mode = AudioManager.MODE_NORMAL }
    }

    @Test fun aSecondSessionIsRefused() {
        open()
        val first = watch
        val second = Watch()
        second.start()
        watch = second
        waitFor("a refusal") { second.ended?.getString("reason").orEmpty().isNotEmpty() }
        assertNull(first.ended)
        assertNotNull(SkydiveForeground.active)
    }

    @Test fun nothingSecretGoesToTheWatch() {
        open()
        textDana()
        val all = watch.got.joinToString()
        for (secret in listOf("0502222222", "walnuts", "example.invalid", "Bearer")) assertFalse("The watch got $secret", secret in all)
    }

    /** While it is off, Android has nothing that it could start for a watch. */
    private fun listens() = context.packageManager.queryIntentServices(android.content.Intent("com.google.android.gms.wearable.CHANNEL_EVENT", Uri.parse("wear://phone/halo/talk"))
        .setPackage(context.packageName), android.content.pm.PackageManager.ResolveInfoFlags.of(0)).isNotEmpty()

    @Test fun theLinkIsOffUntilTheUserTurnsItOn() {
        assertFalse(WristService.on(context))
        assertFalse(listens())
        try {
            WristService.turn(context, true)
            waitFor("the link to be on") { WristService.on(context) && listens() }
        } finally { WristService.turn(context, false) }
        waitFor("the link to be off") { !WristService.on(context) && !listens() }
    }

    @Test fun turningTheLinkOffEndsATalk() {
        open()
        driver.runOnMainSync { WristService.turn(context, false) }
        over()
    }

    private val pressed = CopyOnWriteArrayList<String>()
    private lateinit var message: EditText
    private lateinit var send: Button
    /** What WhatsApp shows once Halo opened a chat there. The page plays that part. */
    @Volatile private var chat: () -> Unit = {}

    /** A chat with [name] on the phone's screen, with [text] written in it. */
    private fun page(name: String, text: String) {
        shell("am start -n ${context.packageName}/${MainActivity::class.java.name}")
        var activity: MainActivity? = null
        waitFor("the page's app") {
            driver.runOnMainSync { activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull() }
            activity != null
        }
        lateinit var title: TextView
        lateinit var page: LinearLayout
        driver.runOnMainSync {
            title = TextView(activity).apply { this.text = name }
            message = EditText(activity).apply { setText(text) }
            send = Button(activity).apply { this.text = "Send"; setOnClickListener { pressed.add(message.text.toString()) } }
            page = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 160, 200, 0); addView(title); addView(message); addView(send) }
            activity!!.setContentView(page)
        }
        chat = { title.text = "Dana Levi"; message.setText("I'm late") }
        waitFor("the page") { page.isLaidOut && SkydiveWindows.instance?.target()?.app == context.packageName }
        waitFor("a page that can be read") { SkydiveWindows.instance!!.texts().none { it.cut } }
        SystemClock.sleep(1_000)
    }
    /** The model taps Send, in the pixels of its picture. */
    private fun tapSend(): JSONObject {
        val spot = Rect()
        driver.runOnMainSync { send.getGlobalVisibleRect(spot) }
        val screen = context.getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.bounds
        val (width, height) = captureSize(screen.width(), screen.height())
        return answer("tap" to """{"x":${spot.centerX() * width / screen.width()},"y":${spot.centerY() * height / screen.height()}}""")
    }
    /** Halo asks on the watch whether to press Send for "Ten minutes late". */
    private fun askToSend() {
        open(locked = false)
        page("Dana Levi", "Ten minutes late")
        answers.add { tapSend() }
        watch.user("send it")
        watch.hands("d1", "Send it")
        waitFor("the question on the watch") { watch.card != null }
        waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
        assertTrue("$pressed", pressed.isEmpty())
    }
    /** The user said yes to a WhatsApp message, and Halo is about to press Send in that chat. */
    private fun whatsappToDana() {
        open(locked = false)
        page("Chats", "")
        next("whatsapp" to """{"who":"Dana","message":"I'm late"}""")
        answers.add { SystemClock.sleep(500); tapSend() }
        watch.user("send Dana a WhatsApp that I'm late")
        watch.hands("d1", "Send Dana a WhatsApp that the user is late")
        waitFor("the question on the watch") { watch.card != null }
        waitFor("the question to be open") { SkydiveForeground.active?.asking == true }
    }

    @Test fun sendOnThePhoneIsPressedOnceAfterAYesOnTheWatch() {
        askToSend()
        next("done" to "{}")
        watch.user("yes, send it")
        waitFor("the press") { pressed.isNotEmpty() }
        settled()
        assertEquals(listOf("Ten minutes late"), pressed.toList())
    }

    @Test fun aLateNoStopsThePressToo() {
        askToSend()
        watch.beforePong = { watch.user("no, wait") }
        watch.user("yes, send it")
        says("Cancelled.")
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** "Yes" and "no" in one breath. The report of the yes comes while the user already says no. */
    @Test fun aNoRightAfterTheYesStopsThePress() {
        askToSend()
        watch.voice(true)
        SystemClock.sleep(1_000)
        watch.user("yes, send it")
        SystemClock.sleep(700)
        watch.voice(false)
        SystemClock.sleep(1_300)
        watch.user("no, wait")
        says("Cancelled.")
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }

    /** The yes was for another text. The look at the screen has to come after the watch's answer. */
    @Test fun aPageThatChangesWhileTheWatchIsAskedIsNotPressed() {
        askToSend()
        watch.beforePong = { driver.runOnMainSync { message.setText("Something else") }; SystemClock.sleep(500) }
        watch.user("yes, send it")
        says(Phrases.screenChanged.english)
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }

    @Test fun aWatchThatDoesNotAnswerPressesNothing() {
        askToSend()
        watch.beforePong = null
        watch.user("yes, send it")
        says(Phrases.notPressed.english)
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }

    @Test fun aWhatsappMessageGoesOutAfterOneYesOnTheWatch() {
        whatsappToDana()
        next("done" to "{}")
        watch.user("yes")
        waitFor("the message") { pressed.isNotEmpty() }
        settled()
        assertEquals(listOf("I'm late"), pressed.toList())
    }

    @Test fun aLateNoStopsAWhatsappMessageToo() {
        whatsappToDana()
        watch.beforePong = { watch.user("no, wait") }
        watch.user("yes")
        waitFor("the chat") { acts.isNotEmpty() }
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }

    @Test fun aNoThatTheServiceReportsLateStopsAWhatsappMessageToo() {
        whatsappToDana()
        slowNo()
        watch.user("yes")
        waitFor("the chat") { acts.isNotEmpty() }
        settled()
        assertTrue("$pressed", pressed.isEmpty())
    }
}
