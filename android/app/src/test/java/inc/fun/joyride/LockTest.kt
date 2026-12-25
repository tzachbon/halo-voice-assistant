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

    /** Also a tool that is new, or one that the model made up. */
    @Test fun onlyAnswersAreAllowedOnALockedPhone() {
        val tools = List(ServerChat.TOOLS.length()) { ServerChat.TOOLS.getJSONObject(it).getJSONObject("function").getString("name") }
        assertTrue(tools.size > 20)
        assertEquals(listOf("reply", "done", "close").toSet(), (tools + Talk.TOOLS.let { all -> List(all.length()) { all.getJSONObject(it).getJSONObject("function").getString("name") } } + "brand_new")
            .filter { Lock.allows(it, turn(locked = true)) }.toSet())
        for (tool in tools) assertTrue(tool, Lock.allows(tool, turn()))
    }

    /** One made-up word for each thing that Halo knows. None may be in the whole request, or in what the new voice learns. */
    @Test fun aLockedRequestHasNothingPrivate() = runBlocking {
        val now = ZonedDateTime.of(2026, 12, 22, 14, 5, 0, 0, ZoneId.of("UTC"))
        val alarm = now.plusHours(17).toInstant().toEpochMilli()
        val facts = listOf("Zelda", "allergic to walnuts", "Dentist Quokka")
        val briefing = Briefing.text("Zelda", listOf("allergic to walnuts"), now, 83, false, alarm, listOf(Briefing.Event("Dentist Quokka", alarm, false))) +
            "\n\nWorkflows:\n- Marzipan: opens the shop"
        val secrets = listOf("Zelda", "walnuts", "Quokka", "07:05", "83%", "Marzipan", "Trombone", "Pelican", "Gazebo")
        val made = mutableListOf<String>()
        val chats = Lock.Chats({ briefing }) { ServerChat("https://example.com/v1", "", "some-model", it().also(made::add), Role.TALK) }
        val said = Said().also { it.facts = facts }
        fun halo(text: String, personal: Boolean = false) { if (personal) said.personal(text); said.add(HALO, text) }
        // A page, an old talk, and the conversation side with something from the memory.
        halo("The page says Trombone lessons.", true)
        halo("You talked about a Pelican in May.", true)
        halo("You can't eat that, because walnuts are in it.")
        halo("Hello Zelda.")
        // It never begins, so it isn't in there at all.
        said.personal("The Gazebo app is open.")
        said.add(YOU, "tell me about Rome")
        halo("Rome is warm in May.")
        // The open chat knows it, and a question was asked there before the lock.
        fun ask(chat: ServerChat, quotes: Quotes, text: String): String {
            val request = Request(turn(locked = true), Lane.ASK, text)
            return chat.ask(quotes.before(request) + text, null).toString()
        }
        val before = ask(chats.of(locked = false), Quotes(said), "what is next")
        for (secret in secrets - "Gazebo") assertTrue(secret, secret in before)
        chats.lock()
        val after = ask(chats.of(locked = true), Quotes(said, locked = true), "and in June?")
        val voice = LiveCall.body("v=0", said.recent()).toString()
        for (secret in secrets) {
            assertFalse("The locked request has $secret", secret in after)
            assertFalse("The new voice knows $secret", secret in voice)
        }
        // The talk itself goes on.
        for (part in listOf("Rome is warm in May.", "tell me about Rome")) assertTrue(part, part in after && part in voice)
        assertEquals(Lock.STRANGER, made.last())
        // A locked question finds the same chat after the unlock, and an open one a new one with the briefing.
        assertSame(chats.of(locked = true), chats.of(locked = true))
        assertTrue("Zelda" in ask(chats.of(locked = false), Quotes(said), "and now?"))
        val old = chats.of(locked = true)
        chats.lock()
        assertNotSame(old, chats.of(locked = true))
    }

    @Test fun oneTellingWordIsEnough() {
        val facts = listOf("Zelda", "", "allergic to walnuts", "The user has a dog, Max", "door code 471", "The user likes this")
        for (text in listOf("Hi Zelda!", "That has walnuts.", "It is 471.", "Is Max hungry?")) assertTrue(text, Lock.tells(text, facts))
        for (text in listOf("Rome is warm.", "This is about the user of a phone with that.", "")) assertFalse(text, Lock.tells(text, facts))
    }

    @Test fun theNewVoiceGetsTheNewestLinesThatFit() {
        val said = Said()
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
