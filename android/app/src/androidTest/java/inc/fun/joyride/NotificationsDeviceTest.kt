package inc.`fun`.joyride

import android.app.Notification
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Halo's notification code against Android's own notifications. */
class NotificationsDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var phone: TestNotices
    private val halo = Notices(context, skip = "")
    private fun mine() = halo.read("")!!.filter { it.app == context.packageName }

    @Before fun open() { phone = TestNotices(context) }
    @After fun close() { phone.close() }

    @Test fun itFindsMessagesAndLeavesOutTheRest() {
        phone.message(1, "Dana", "Lunch?")
        phone.message(2, "Omer", "Who is in?", group = "Football")
        phone.post(3, phone.builder("Parcel", "It arrives today").build())
        phone.post(4, phone.builder("Playing", "A song").setOngoing(true).build())
        phone.post(5, phone.builder("4 new", "").setGroup("all").setGroupSummary(true).build())
        val found = mine()
        assertEquals(setOf("Dana: Lunch? true", "Football: Omer: Who is in? true", "Parcel: It arrives today false"), found.map { "${it.from}: ${it.text} ${it.replies}" }.toSet())
        assertEquals("Newest first", found.map { it.at }.sortedDescending(), found.map { it.at })
        assertEquals("An ID stays with its notification", found.map { it.id }.toSet(), mine().map { it.id }.toSet())
        assertEquals("Halo leaves out its own", 0, Notices(context).read("")!!.count { it.app == context.packageName })
        assertEquals(3, halo.read(found[0].label)!!.count { it.app == context.packageName })
        assertEquals(0, halo.read("Some other app").orEmpty().size)
    }

    /** The user agreed to an answer to Dana. By then the app can show another chat in the same place. */
    @Test fun anAnswerGoesOnlyToWhoItWasReadBackFor() {
        phone.message(1, "Dana", "Lunch?")
        val dana = mine().single()
        phone.message(1, "Robert", "Are you there?")
        assertFalse(halo.reply(dana, "On my way"))
        phone.message(1, "Dana", "Hello?")
        assertTrue("A newer message from the same person", halo.reply(dana, "On my way"))
        TestNotices.until("the answer") { phone.replies.isNotEmpty() }
        assertEquals(listOf("Dana: On my way"), phone.replies.toList())
        phone.cancel(1)
        assertFalse(halo.reply(dana, "On my way"))
        assertEquals(1, phone.replies.size)
    }

    /** The name is the same, and the app's own ID says that it is another person. */
    @Test fun anotherChatWithTheSameNameGetsNothing() {
        phone.message(1, "Dana", "Lunch?", chat = "dana-1")
        phone.message(2, "Dana", "Meeting at ten", chat = "dana-2")
        val (first, second) = mine().sortedBy { it.chat }
        assertEquals(listOf("dana-1", "dana-2"), listOf(first.chat, second.chat))
        assertTrue(halo.twin(first) && halo.twin(second))
        phone.message(1, "Dana", "Lunch?", chat = "dana-2")
        assertFalse(halo.reply(first, "On my way"))
        assertTrue(halo.reply(second, "I'll be there"))
        TestNotices.until("the answer") { phone.replies.isNotEmpty() }
        assertEquals(listOf("Dana: I'll be there"), phone.replies.toList())
    }

    /** It looks like a message from one person, and an answer would reach everyone. */
    @Test fun aGroupWithoutANameCannotBeAnswered() {
        phone.message(1, "Dana", "Who is in?", group = "")
        val group = mine().single()
        assertFalse(group.replies)
        assertFalse(halo.reply(group, "Me"))
    }

    /** A newer message came while Halo asked. The user has not heard it, so it stays. */
    @Test fun aNewerMessageIsNotRemoved() {
        phone.message(1, "Dana", "Lunch?")
        val old = mine().single()
        phone.message(1, "Dana", "Call me, it is urgent")
        assertFalse(halo.dismiss(old))
        assertTrue(phone.shown(1))
        assertTrue(halo.dismiss(mine().single()))
    }

    /** What is new does not fit any more. It is what counts, for the text and for the removal. */
    @Test fun aNewMessageAfterALongOneIsReadAndNotRemoved() {
        val long = "This is a very long message. ".repeat(14)
        phone.chat(1, "Dana", listOf(long))
        val old = mine().single()
        phone.chat(1, "Dana", listOf(long, "Call me, it is urgent"))
        assertTrue(mine().single().text, mine().single().text.endsWith("Call me, it is urgent"))
        assertFalse(halo.dismiss(old))
        assertTrue(phone.shown(1))
        // What the user wrote themselves is not Dana's.
        phone.chat(1, "Dana", listOf("Lunch?", "On my way"), mine = 1)
        assertEquals("Lunch? / You: On my way", mine().single().text)
    }

    /** Android hides the name of a private message, and leaves its reply button. */
    @Test fun aMessageWithoutANameCannotBeAnswered() {
        phone.message(1, "", "Hidden")
        val hidden = mine().single()
        assertEquals("", hidden.from)
        assertFalse(hidden.replies || halo.reply(hidden, "Hi"))
        // Only what the user wrote themselves.
        phone.chat(1, "Dana", listOf("On my way"), mine = 0)
        assertEquals("You: On my way", mine().single().text)
        assertTrue(mine().single().run { from.isEmpty() && !replies })
    }

    @Test fun onlyTheRightOneIsRemoved() {
        phone.message(1, "Dana", "Lunch?")
        phone.message(2, "Robert", "Hi")
        val dana = mine().single { it.from == "Dana" }
        assertTrue(halo.dismiss(dana))
        TestNotices.until("it to be gone") { !phone.shown(1) }
        assertTrue(phone.shown(2))
        assertFalse(halo.dismiss(dana))
        phone.post(3, phone.builder("Stays", "No swipe").setFlag(Notification.FLAG_NO_CLEAR, true).build())
        assertFalse(halo.dismiss(mine().single { it.from == "Stays" }))
        assertTrue(phone.shown(3))
    }
}
