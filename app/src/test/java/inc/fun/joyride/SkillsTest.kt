package inc.`fun`.joyride

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SkillsTest {
    @get:Rule val folder = TemporaryFolder()
    private val skills by lazy { Skills(folder.root) }

    @Test fun aWorkflowComesBackAsItWasSaved() {
        assertTrue(skills.save("Order my \"usual\"", "Orders lunch: soup \\ bread", "1. Open Wolt\n2. Tap Order again\n---\n3. Ask me how many"))
        val saved = skills.all().single()
        assertEquals(Skill("order-my-usual", "Order my \"usual\"", "Orders lunch: soup \\ bread", "1. Open Wolt\n2. Tap Order again\n---\n3. Ask me how many", workflow = true), saved)
        assertEquals(saved, skills.find("order my \"USUAL\""))
        assertEquals(saved, skills.find("usual"))
        // The same title never replaces one by accident.
        assertFalse(skills.save("order my \"usual\"", "", "1. Open Wolt"))
        assertTrue(skills.save("order my \"usual\"", "", "1. Open Wolt", saved))
        assertEquals("1. Open Wolt", skills.all().single().steps)
        skills.delete(saved)
        assertTrue(skills.all().isEmpty() && folder.root.list()!!.isEmpty())
    }

    @Test fun aHebrewTitleGetsAValidFolder() {
        assertTrue(skills.save("בוקר טוב", "", "לפתוח חדשות") && skills.save("לילה טוב", "", "לכבות אור"))
        assertEquals(setOf("workflow", "workflow-2"), skills.all().map { it.name }.toSet())
        assertEquals("לכבות אור", skills.find("לילה")!!.steps)
        assertNull(skills.find("טוב"))
    }

    @Test fun skillsFromElsewhereAreRead() {
        val skill = Skill.parse("---\r\nname: trip-plan\r\ndescription: >\r\n  Plans a trip.\r\n  Use when: the user travels.\r\nmetadata:\r\n  author: someone\r\nlicense: MIT\r\n---\r\n# Trip\r\nAsk where to.")!!
        assertEquals(Skill("trip-plan", "trip plan", "Plans a trip. Use when: the user travels.", "# Trip\nAsk where to."), skill)
    }

    @Test fun badFilesAreLeftOut() {
        for (bad in listOf("", "Open Wolt", "---\nname: a", "---\nname: ../../evil\ndescription: x\n---\nsteps", "---\nname: Big\n---\nsteps", "---\nname: empty\n---\n"))
            assertNull(bad, Skill.parse(bad))
        File(folder.root, "other").mkdirs()
        File(folder.root, "other/SKILL.md").writeText(Skill("not-other", "x", "x", "x").file())
        assertTrue(skills.all().isEmpty())
        assertFalse(skills.save("Long", "", "x".repeat(Skills.LONGEST + 1)) || skills.save(" ", "", "steps") || skills.save("Empty", "", " "))
    }

    @Test fun stepsStayOutOfTheBriefingUntilTheyAreNeeded() {
        assertTrue("no workflows yet" in skills.briefing())
        // OpenAI voice can't save one.
        assertEquals("", skills.briefing(steps = true))
        // A skill from elsewhere is not a workflow of the user's own.
        skills.save("Trip", "Plans a trip", "Ask where to", workflow = false)
        assertTrue("no workflows yet" in skills.briefing() && "Trip: Plans a trip" in skills.briefing())
        skills.save("Lunch", "Orders lunch", "Open Wolt")
        assertFalse("no workflows yet" in skills.briefing())
        assertEquals(mapOf("Lunch" to true, "Trip" to false), skills.all().associate { it.title to it.workflow })
        assertTrue("Lunch: Orders lunch" in skills.briefing() && "Open Wolt" !in skills.briefing())
        assertTrue("Open Wolt" in skills.briefing(steps = true))
    }

    @Test fun aYesToSavingIsNoYesToPaying() {
        for (yes in listOf("yes", "yes, save it", "sure, remember that", "כן, תשמור את זה")) assertTrue(yes, Consent.keeps(yes))
        for (other in listOf("no", "yes but call it lunch", "pay it")) assertFalse(other, Consent.keeps(other))
        assertFalse(Consent.approves("save it"))
        assertTrue(Consent.declines("no, don't save it"))
        for (yes in listOf("yes, change it", "update it", "save it", "\u05db\u05df, \u05dc\u05e9\u05e0\u05d5\u05ea")) assertTrue(yes, Consent.keeps(yes, change = true))
        assertFalse(Consent.keeps("yes, change it"))
    }

    /** The folder of the first is what the second one is called. */
    @Test fun anExactTitleComesBeforeAFolder() {
        assertTrue(skills.save("Lunch run", "", "one") && skills.save("Lunch-run", "", "two"))
        assertEquals("one", skills.find("Lunch run")!!.steps)
        assertEquals("two", skills.find("lunch-run")!!.steps)
    }
}
