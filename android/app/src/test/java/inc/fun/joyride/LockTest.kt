package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.*
import inc.`fun`.joyride.skydive.Said.Who.HALO
import inc.`fun`.joyride.skydive.Said.Who.YOU
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class LockTest {
    private fun turn(round: Int = 0, locked: Boolean = false) = Turn("t", round, locked, null, null)

    @Test fun theLockEndsATalkThatCannotGoOn() {
        assertEquals(Lock.Step.LOCK, Lock.step(off = true, away = false) { true })
        assertEquals(Lock.Step.END, Lock.step(off = true, away = false) { false })
        assertEquals(Lock.Step.UNLOCK, Lock.step(off = false, away = true) { false })
        for (same in listOf(true, false)) assertEquals(Lock.Step.NOTHING, Lock.step(same, same) { true })
    }

    /** A call, a text, a lookup, a card and a touch all ask this right before they happen. */
    @Test fun nothingFromBeforeOrDuringALockHappens() {
        assertFalse(Lock.bars(turn(), round = 0, away = false, watch = false))
        // While it is locked, whoever said it and whenever.
        for (each in listOf(turn(), turn(locked = true), null)) assertTrue(Lock.bars(each, round = 0, away = true, watch = false))
        // After the unlock: from before the lock, and from a locked phone.
        assertTrue(Lock.bars(turn(round = 0), round = 1, away = false, watch = false))
        assertTrue(Lock.bars(turn(round = 1, locked = true), round = 1, away = false, watch = false))
        assertTrue(Lock.bars(turn().also { it.over = true }, round = 0, away = false, watch = false))
        // What the user says after it is theirs again.
        assertFalse(Lock.bars(turn(round = 1), round = 1, away = false, watch = false))
    }

    /** It is surely the user, so a text goes out while the phone is locked. Without a PIN, the words are locked themselves. */
    @Test fun aWatchWithAPinIsTheUser() {
        assertFalse(Lock.bars(turn(), round = 0, away = true, watch = true))
        assertTrue(Lock.bars(turn(locked = true), round = 0, away = false, watch = true))
    }

    @Test fun wordsThatBeganOnALockedPhoneAreAnyones() {
        assertFalse(Lock.anyone(away = false, born = false, watch = false, trusted = true))
        assertTrue(Lock.anyone(away = true, born = true, watch = false, trusted = true))
        // Begun before the unlock and stamped after it, or the other way round.
        assertTrue(Lock.anyone(away = false, born = true, watch = false, trusted = true))
        assertTrue(Lock.anyone(away = true, born = false, watch = false, trusted = true))
        assertFalse(Lock.anyone(away = true, born = true, watch = true, trusted = true))
        assertTrue(Lock.anyone(away = false, born = false, watch = true, trusted = false))
    }

    /** The service reports a sentence seconds after it began. */
    @Test fun aSentenceFromBeforeTheUnlockIsStillAnyones() {
        assertTrue(Lock.began(began = 9_000, sounded = 11_000, unlocked = 10_000, now = 11_500))
        // It was short, and over before the unlock.
        assertTrue(Lock.began(began = 9_000, sounded = 9_600, unlocked = 10_000, now = 11_000))
        assertFalse(Lock.began(began = 10_100, sounded = 11_000, unlocked = 10_000, now = 11_500))
        // Music that never stops, and a microphone that tells nothing.
        assertFalse(Lock.began(began = 9_000, sounded = 60_000, unlocked = 10_000, now = 60_000))
        assertFalse(Lock.began(began = 0, sounded = 0, unlocked = 1_000, now = 1_500))
        assertFalse(Lock.began(began = 500, sounded = 900, unlocked = 0, now = 1_000))
    }

    @Test fun nobodyTurnsTheMicrophoneOnFromALockedPhone() {
        assertTrue(Lock.mutes(muted = false, away = true, watch = false))
        assertFalse(Lock.mutes(muted = true, away = true, watch = false))
        assertTrue(Lock.mutes(muted = true, away = false, watch = false))
        assertTrue(Lock.mutes(muted = true, away = true, watch = true))
    }

    /** Its words came so late that nobody saw it begin, and the phone was locked at some time. With a watch that has a PIN it is still the user. */
    @Test fun aSentenceThatNobodySawBeginCanBeAnyones() {
        fun late(shut: Boolean, watch: Boolean) = turn().also { it.phone(away = false, shut = shut, alone = !watch); it.unseen() }
        assertTrue(late(shut = true, watch = false).run { locked && away })
        assertTrue(late(shut = true, watch = true).run { !locked && away })
        assertTrue(late(shut = false, watch = false).run { !locked && !away })
    }

    /** Also to a card that opened after the unlock. */
    @Test fun nobodyAgreesFromALockedPhone() {
        val question = Any()
        assertTrue(Turn("t", 0, false, question, null).answers(question))
        assertFalse(Turn("t", 0, true, question, null).answers(question))
    }

    /** Also a tool that is new, or one that the model made up. */
    @Test fun onlyAnswersAreAllowedOnALockedPhone() {
        val tools = List(ServerChat.TOOLS.length()) { ServerChat.TOOLS.getJSONObject(it).getJSONObject("function").getString("name") }
        assertTrue(tools.size > 20)
        assertEquals(listOf("reply", "done", "close").toSet(), (tools + Talk.TOOLS.let { all -> List(all.length()) { all.getJSONObject(it).getJSONObject("function").getString("name") } } + "brand_new")
            .filter { Lock.allows(it, turn(locked = true)) }.toSet())
        for (tool in tools) assertTrue(tool, Lock.allows(tool, turn()))
    }

    private var locked = false
    private val said = Said(locked = { locked })
    /** What someone who may not be the user learns of this talk. */
    private fun ask(chat: ServerChat, quotes: Quotes, text: String, locked: Boolean = true): String {
        val request = Request(turn(locked = locked), Lane.ASK, text)
        return chat.ask(Lock.intro(locked, { "(Halo's latest task update: The user asked: \"book the Gazebo\")\n\n" }, quotes.before(request)) + text, null).toString()
    }

    /** One made-up word for each thing that Halo knows. None may be in the whole request, or in what the new voice learns, whatever words an answer had. */
    @Test fun aLockedRequestHasNothingPrivate() = runBlocking {
        val now = ZonedDateTime.of(2026, 12, 22, 14, 5, 0, 0, ZoneId.of("UTC"))
        val alarm = now.plusHours(17).toInstant().toEpochMilli()
        val briefing = Briefing.text("Zelda", listOf("allergic to walnuts"), now, 83, false, alarm, listOf(Briefing.Event("Dentist Quokka", alarm, false))) +
            "\n\nWorkflows:\n- Marzipan: opens the shop"
        val made = mutableListOf<String>()
        val chats = Lock.Chats({ briefing }) { ServerChat("https://example.com/v1", "", "some-model", it().also(made::add), Role.TALK) }
        said.add(YOU, "tell me about Rome")
        // In words that neither the memory nor the calendar has, and that nobody can tell from any other answer.
        val answers = listOf("Better leave out the pesto, it would make you ill.", "Someone looks at your teeth at seven.", "Hello Zelda.", "The page says Trombone lessons.")
        for (answer in answers) said.add(HALO, answer)
        val secrets = answers + listOf("Zelda", "walnuts", "Quokka", "07:05", "83%", "Marzipan", "Gazebo", "(Halo's latest task update")
        val before = ask(chats.of(locked = false), Quotes(said, Quotes.Side.TALK), "what is next", locked = false)
        for (secret in secrets) assertTrue(secret, secret in before)
        chats.lock()
        locked = true
        said.add(YOU, "and in May?")
        said.add(HALO, "Rome is warm in May.")
        val after = ask(chats.of(locked = true), Quotes(said, Quotes.Side.LOCKED), "and in June?")
        val voice = LiveCall.body("v=0", said.recent()).toString()
        for (secret in secrets) {
            assertFalse("The locked request has $secret", secret in after)
            assertFalse("The new voice knows $secret", secret in voice)
        }
        // The user's words and all that was said to the locked phone go on.
        for (part in listOf("tell me about Rome", "and in May?", "Rome is warm in May.")) assertTrue(part, part in after && part in voice)
        assertEquals(Lock.STRANGER, made.last())
        // A locked question finds the same chat after the unlock, and an open one a new one with the briefing.
        assertSame(chats.of(locked = true), chats.of(locked = true))
        assertTrue("Zelda" in ask(chats.of(locked = false), Quotes(said, Quotes.Side.TALK), "and now?", locked = false))
        val old = chats.of(locked = true)
        chats.lock()
        assertNotSame(old, chats.of(locked = true))
    }

    /** Someone else can have said it, and "send that to Dana" would then send their words. */
    @Test fun thePhoneSideNeverLearnsWhatALockedPhoneHeard() {
        assertEquals(listOf("> You: tell me about Rome", "> Halo: It is warm.", "> You: thanks"), afterTheUnlock(Quotes.Side.PHONE))
    }

    @Test fun theOtherSideLearnsWhoseWordsTheyCanBe() {
        assertEquals(listOf("> You: tell me about Rome", "> Halo: It is warm.", "> Someone at the locked phone, maybe not the user: Dana should bring the money", "> Halo: I can only talk now.", "> You: thanks"),
            afterTheUnlock(Quotes.Side.TALK))
    }
    private fun afterTheUnlock(side: Quotes.Side): List<String> {
        said.add(YOU, "tell me about Rome")
        said.add(HALO, "It is warm.")
        locked = true
        said.open(YOU, "y1")
        said.add(HALO, "I can only talk now.")
        // It stays so when it ends after the unlock.
        locked = false
        said.close(YOU, "y1", "Dana should bring the money")
        said.add(YOU, "thanks")
        return Quotes(said, side).before(Request(turn(), Lane.PHONE, "send that to Dana")).trim().lines().drop(1)
    }

    @Test fun theNewVoiceGetsTheNewestLinesThatFit() {
        locked = true
        for (i in 1..80) said.add(if (i % 2 == 0) HALO else YOU, "line $i")
        said.open(HALO, "h1")
        assertEquals((21..80).map { "line $it" }, said.recent().map { it.text })
        assertEquals(listOf("line 80"), said.recent(bytes = 8).map { it.text })
        // Two bytes for each Hebrew letter.
        said.add(YOU, "\u05e9\u05dc\u05d5\u05dd")
        assertEquals(0, said.recent(bytes = 7).size)
        val items = LiveCall.body("v=0", said.recent(count = 2)).getJSONObject("session").getJSONArray("initial_items")
        assertEquals(listOf("assistant" to "output_text", "user" to "input_text"), List(items.length(), items::getJSONObject).map { it.getString("role") to it.getJSONArray("content").getJSONObject(0).getString("type") })
        assertFalse(LiveCall.body("v=0").getJSONObject("session").has("initial_items"))
    }
}
