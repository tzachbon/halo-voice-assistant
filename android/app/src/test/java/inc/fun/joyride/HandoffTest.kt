package inc.`fun`.joyride

import org.junit.Assert.*
import org.junit.Test

class HandoffTest {
    @Test fun theUserLeavesTheRestToHalo() {
        for (said in listOf("Continue in the background.", "Let me know when you're done.", "I'll come back to this later.", "תמשיך לבד ותעדכן אותי כשסיימת.",
            "Okay, continue in the background and let me know when you're done", "תמשיך ברקע")) assertEquals(said, "", Handoff.read(said))
    }
    @Test fun whatComesBeforeIsTheTask() {
        assertEquals("Compare three hotels in Rome", Handoff.read("Compare three hotels in Rome and let me know when you're done"))
        assertEquals("תבדוק מה מזג האוויר ברומא", Handoff.read("תבדוק מה מזג האוויר ברומא ותעדכן אותי כשסיימת"))
    }
    @Test fun aSentenceOfItsOwnCountsToo() = assertEquals("Find a cheap flight to Rome", Handoff.read("Find a cheap flight to Rome. Let me know when it's ready"))
    @Test fun otherWordsAreNoHandoff() {
        for (said in listOf("What is in the background of this picture?", "Tell Dana to let me know when you're done with it", "Tell Dana to let me know when you're done", "Text Dana I'll be back later", "Continue", "I'll come back later than Dana",
            "Text Dana I'll be there later", "play music in the background", "")) assertNull(said, Handoff.read(said))
    }
}
