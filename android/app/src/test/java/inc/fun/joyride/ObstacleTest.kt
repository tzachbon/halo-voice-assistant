package inc.`fun`.joyride.skydive

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ObstacleTest {
    private val obstacle = Obstacle()
    private fun reply(next: String, text: String = "I can't send it.") = ToolCall("", "reply", JSONObject().put("text", text).put("next", next))

    /** The last tap of the task itself is the user's, and there is no second way to do it. */
    @Test fun whatTheUserAskedForIsHandedOverAtOnce() {
        for ((request, label) in listOf("pay for it" to "Pay now", "delete the milk" to "Delete", "book a table" to "", "book a table" to "Reserve", "post this photo" to "Share now",
            "send it" to "Send", "send that please" to "", "can you delete the app" to "OK", "allow the microphone" to "Allow", "call Dana from her contact page" to "Call",
            "find my last trip, then cancel it" to "Yes, cancel", "get it" to "Kaufen", "order a pizza" to "Confirm", "buy the ticket" to "Continue", "תשלם על זה" to "אישור", "text Dana I'm late and delete the photo" to "Delete", "text Dana I'm late and buy the ticket" to "Continue"))
            assertTrue("$request $label", Obstacle.point(listOf(request), label, named = label != "Kaufen" && label.isNotEmpty()))
        // Whatever the task is, nothing that costs money is tried in another way.
        for (label in listOf("Pay now", "Buy $4.99", "Place order", "Checkout", "Subscribe", "לתשלום", "ושלם")) for (request in listOf("open it", "text Dana I'm late"))
            assertTrue("$request $label", Obstacle.point(listOf(request), label, named = true))
        assertTrue(Obstacle.point(emptyList(), "Delete", named = true))
        // An addition counts too.
        assertTrue(Obstacle.point(listOf("open the photo", "and delete it"), "Delete", named = true))
    }

    /** Halo looks for another way in silence only when it surely understands that the button is not the point. */
    @Test fun inDoubtTheUserDecides() {
        for ((request, label) in listOf("let me pay for it" to "Confirm", "send Dana 50 dollars" to "Continue", "send $50 to Dana" to "Submit", "open my trip and cancel it" to "Confirm", "open the calendar and make an appointment" to "Reserve",
            "lösch das Foto" to "Delete", "supprime cette photo" to "Delete", "do it" to "Submit", "תפתח את התמונה ותמחק אותה" to "אישור", "תבטל את הנסיעה" to "אישור", "תפתח את היומן ותקבע תור" to "אישור", "תשלח לדנה הודעה ותמחק את התמונה" to "אישור", "tell me about it and block Dana" to "Confirm"))
            assertTrue("$request $label", Obstacle.point(listOf(request), label, named = true))
        // Without the user's own words nothing is understood.
        assertTrue(Obstacle.point(emptyList(), "Call", named = true))
    }

    /** Nobody knows every way to say "delete", "post" and "book". So a word that Halo doesn't know means that the button can be the point. */
    @Test fun aWordThatHaloDoesNotKnowLeavesItToTheUser() {
        for ((request, label) in listOf("Open the last mail and get rid of it" to "Delete", "open the last mail get rid of it" to "Delete", "put this photo up" to "Post", "get me a slot" to "Confirm",
            "text Dana I'm late and get rid of the mail" to "Delete", "text Dana I'm late. Get rid of the mail." to "Delete", "open the mail, get rid of it and text Dana I'm late" to "Delete",
            "send the last mail to the trash" to "Delete", "let go of this mail" to "Delete", "תשלח את המייל לפח" to "מחק", "answer yes to the invitation" to "Confirm", "tell the app to get rid of it" to "Delete", "open the message get rid of it" to "Delete",
            "תשלח לדנה שאני מאחר ותיפטר מהמייל" to "מחק", "open the chat with Mom" to "Call", "show me the settings" to "Uninstall"))
            assertTrue("$request $label", Obstacle.point(listOf(request), label, named = true))
        assertTrue(Obstacle.point(listOf("text Dana I'm late", "and get rid of the mail"), "Delete", named = true))
        // The button of the message itself still has the safer way.
        assertFalse(Obstacle.point(listOf("open Texto, find the draft and text Dana I'm late"), "Send", named = true))
    }

    @Test fun aButtonBesideTheTaskIsNotTheEnd() {
        for ((request, label) in listOf("text Dana I'm late" to "Call", "text Dana to call me" to "Call", "please send Dana a message that I'll be late" to "Send", "write to Dana that I pay tomorrow" to "Send",
            "text Dana I'm late" to "", "can you tell Dana I'm late" to "Senden", "תשלח לדנה הודעה שאני מאחר" to "שלח", "text Dana that the red one is the best" to "Call", "find it and read it" to "Delete", "open it" to "Uninstall"))
            assertFalse("$request $label", Obstacle.point(listOf(request), label, named = label != "Senden" && label.isNotEmpty()))
    }

    /** Halo's own text is the safe way to a number, also when the button names that number. */
    @Test fun aRowThatPicksWhoGetsItIsNotTheEnd() {
        for ((request, label) in listOf("send 1 to 2345" to "Send to 2345", "text 050-123-4567 I'm late" to "Send to 050-123-4567", "text Dana I'm late" to "Send to Dana", "send 1 to 2345" to "Send SMS",
            "send 1 to 2345" to "Send", "\u05ea\u05e9\u05dc\u05d7 1 \u05dc2345" to "\u05e9\u05dc\u05d9\u05d7\u05d4 \u05d0\u05dc 2345", "\u05ea\u05e9\u05dc\u05d7 1 \u05dc2345" to "\u05e9\u05dc\u05d7 SMS"))
            assertFalse("$request $label", Obstacle.point(listOf(request), label, named = true))
        for ((request, label) in listOf("send 1 bitcoin to Dana" to "Send bitcoin", "send money to Dana" to "Send to Dana", "send 50 dollars to 2345" to "Send to 2345", "text Dana I'm late and pay the bill" to "Send to Dana"))
            assertTrue("$request $label", Obstacle.point(listOf(request), label, named = true))
    }

    /** The message can come after something else. What stands before it still counts. */
    @Test fun aMessageAfterSomethingElseIsOneToo() {
        for ((request, label) in listOf("open Texto and text 1 to 2345" to "Send to 2345", "Open Texto and finish the text I started there: send 1 to 2345." to "Send to 2345", "Open Texto, text 1 to 2345. I already started it." to "Send to 2345", "open the chat and then please tell Dana I'm late" to "Send",
            "תפתח את ההודעות ותשלח 1 ל2345" to "שליחה אל 2345", "text Dana: I'm late. Call me" to "Send"))
            assertFalse("$request $label", Obstacle.point(listOf(request), label, named = true))
        for ((request, label) in listOf("pay for it and text Dana" to "Confirm", "delete the photo, then text Dana" to "OK", "open the shop, tell Dana I'm there and buy it" to "Continue", "open Texto and send it" to "Send",
            "open Texto and send it and go home" to "Send", "open the bank and send Dana 50 dollars" to "Send to Dana", "open the shop and tell me the price and pay" to "Confirm"))
            assertTrue("$request $label", Obstacle.point(listOf(request), label, named = true))
    }

    @Test fun onlyRealTriesCount() {
        obstacle.refuse("sms", "Send", 1)
        assertTrue(obstacle.blocked)
        assertTrue(obstacle.holds(reply("stuck"), blind = false))
        // The same button, the same page, scrolling and going home are none.
        obstacle.refuse("sms", "Send", 1)
        obstacle.moved(listOf("tap"), 1)
        obstacle.moved(listOf("swipe"), 2)
        obstacle.moved(listOf("go_home"), 3)
        assertFalse(obstacle.enough)
        obstacle.moved(listOf("go_back"), 4)
        obstacle.moved(listOf("go_back"), 4)
        assertFalse(obstacle.enough)
        assertTrue(obstacle.holds(reply("stuck"), blind = false))
        obstacle.refuse("sms", "Call", 5)
        assertTrue(obstacle.enough)
        assertFalse(obstacle.holds(reply("stuck"), blind = false))
        obstacle.reset()
        assertFalse(obstacle.blocked || obstacle.enough)
    }

    /** Until another task begins, also after the user said something. */
    @Test fun whatWasRefusedStaysRefused() {
        obstacle.refuse("sms", "Senden", 1)
        assertTrue(obstacle.stays("sms", "Senden"))
        assertFalse(obstacle.stays("sms", "Open") || obstacle.stays("mail", "Senden"))
        obstacle.reset(another = false)
        assertTrue(obstacle.stays("sms", "Senden") && !obstacle.blocked)
        obstacle.reset()
        assertFalse(obstacle.stays("sms", "Senden"))
        // The number in it counts on.
        obstacle.refuse("sms", "Ver\u00f6ffentlichen (3)", 1)
        assertTrue(obstacle.stays("sms", "Ver\u00f6ffentlichen (4)") && obstacle.stays("sms", "Ver\u00f6ffentlichen"))
        // Two keys with nothing but a number are two buttons, and one without a name is none.
        obstacle.refuse("sms", "5", 1)
        assertFalse(obstacle.stays("sms", "6") || obstacle.stays("sms", ""))
    }

    /** Also when the model uses another word for it, and never for a question that only the user can answer. */
    @Test fun givingUpIsHeldBackAndAQuestionIsNot() {
        assertFalse(obstacle.holds(reply("done", "It is ten."), blind = false))
        obstacle.refuse("sms", "Send", 1)
        assertFalse(obstacle.holds(reply("wait", "Which Dana?"), blind = false))
        assertFalse(obstacle.holds(reply("go_on", "One moment."), blind = false))
        assertFalse(obstacle.holds(reply("stuck"), blind = true))
        assertTrue(obstacle.holds(reply("wait", "Tap Send yourself."), blind = false))
        assertTrue(obstacle.holds(reply("done", "Tap Send yourself."), blind = false))
        // It doesn't try, so the user hears it.
        assertFalse(obstacle.holds(reply("stuck"), blind = false))
    }

    /** The user wants to hear it only after several ways, whatever the model calls it. */
    @Test fun waitingWithoutAQuestionIsGivingUp() {
        obstacle.refuse("sms", "Send", 1)
        obstacle.moved(listOf("go_back"), 2)
        assertTrue(obstacle.holds(reply("wait", "You have to send it yourself."), blind = false))
        // A result after the one way that worked is spoken at once.
        assertFalse(obstacle.holds(reply("done", "Dana knows that you are late."), blind = false))
        obstacle.moved(listOf("open_app"), 3)
        assertFalse(obstacle.holds(reply("wait", "You have to send it yourself."), blind = false))
        // Also when nothing was refused.
        obstacle.reset()
        assertTrue(obstacle.holds(reply("wait", "Unlock the notes first."), blind = false))
        assertFalse(obstacle.holds(reply("wait", "Which notes? The red or the blue ones."), blind = false))
    }

    @Test fun askingTheUserToPressItIsNoQuestion() {
        val press = reply("wait", "Can you press Send yourself?")
        // Nothing was refused, so it can be about anything.
        assertFalse(obstacle.gives(press))
        obstacle.refuse("sms", "Send", 1)
        assertTrue(obstacle.gives(press) && obstacle.gives(reply("", "Can you tap Send?")))
        for (real in listOf("Which Dana should I send it to?", "What should the message say?", "Which button should I press?")) assertFalse(real, obstacle.gives(reply("wait", real)))
        assertTrue(obstacle.holds(press, blind = false))
        // A button without a name says nothing about the question.
        obstacle.reset()
        obstacle.refuse("sms", "", 1)
        assertFalse(obstacle.gives(press))
    }

    /** Ending without a word would hide that nothing was done. */
    @Test fun doneWithoutAWordIsHeldBackToo() {
        val done = ToolCall("", "done", JSONObject())
        assertFalse(obstacle.holds(done, blind = false))
        obstacle.refuse("sms", "Send", 1)
        assertTrue(obstacle.holds(done, blind = false))
        obstacle.moved(listOf("open_app"), 2)
        assertFalse(obstacle.holds(done, blind = false))
    }

    /** The pages on the way there are no other ways. */
    @Test fun whatCameBeforeDoesNotCount() {
        obstacle.moved(emptyList(), 1)
        for (page in 2..5) obstacle.moved(listOf("tap"), page)
        obstacle.refuse("sms", "Send", 5)
        assertTrue(obstacle.holds(reply("stuck"), blind = false))
        obstacle.moved(listOf("go_back"), 4)
        assertFalse(obstacle.enough)
    }

    @Test fun nothingInTheWayStillNeedsATry() {
        obstacle.moved(emptyList(), 1)
        obstacle.moved(listOf("tap"), 7)
        obstacle.moved(listOf("tap"), 8)
        assertTrue(obstacle.holds(reply("stuck", "I can't find it."), blind = false))
        obstacle.moved(listOf("open_app"), 2)
        obstacle.moved(listOf("tap"), 3)
        assertFalse(obstacle.holds(reply("stuck", "I can't find it."), blind = false))
    }
}
