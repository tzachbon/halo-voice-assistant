package inc.`fun`.joyride

import inc.`fun`.joyride.Tasks.State.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TasksTest {
    @get:Rule val temporary = TemporaryFolder()
    private val folder by lazy { File(temporary.root, "tasks") }
    private var now = 1_000L
    /** Always a new one, as after Android ended Halo. */
    private val tasks get() = Tasks(folder) { now++ }

    @Test fun aTaskOutlivesHaloAndGoesOnAfterItsLastStep() {
        val id = tasks.add(7, "Compare three hotels in Rome").id
        assertEquals(id, tasks.next()!!.id)
        assertNull(tasks.next())
        tasks.step(id, """[{"role":"user"}]""")
        tasks.recover("It kept stopping.")
        val task = tasks.next()!!
        assertEquals(listOf(7L, "Compare three hotels in Rome", """[{"role":"user"}]"""), listOf(task.talk, task.request, task.steps))
        tasks.complete(id, "The second one.")
        assertEquals(listOf("The second one."), tasks.untold().map { it.result })
        tasks.told(id)
        assertTrue(tasks.untold().isEmpty())
        assertEquals(COMPLETED, tasks.one(id)!!.state)
    }

    @Test fun aShareStaysSeparateAcrossRetriesAndIsForgottenAtTheEnd() {
        val task = tasks.add(7, "Translate", true, "Call Dana", "ChatGPT")
        tasks.next()
        tasks.recover("Stopped")
        assertEquals("Call Dana", tasks.next()!!.shared)
        assertEquals("ChatGPT", tasks.one(task.id)!!.destination)
        tasks.complete(task.id, "Answer")
        assertEquals("Translate", tasks.one(task.id)!!.request)
        assertFalse(File(folder, "${task.id}.json").readText().contains("Call Dana"))
        val cancelled = tasks.add(8, "Translate", true, "yes", "ChatGPT")
        tasks.cancel(cancelled.id)
        assertEquals("", tasks.one(cancelled.id)!!.shared)
    }

    @Test fun whatWasTypedIsKnownAsThat() {
        val id = tasks.add(7, "And in May?", typed = true).id
        assertTrue(tasks.one(id)!!.typed && tasks.works(7) && !tasks.works(8))
        tasks.next()
        assertTrue(tasks.works(7))
        tasks.complete(id, "Warm.")
        assertFalse(tasks.works(7))
        assertFalse(tasks.one(tasks.add(7, "Research").id)!!.typed)
    }

    @Test fun nothingComesBackAfterACancel() {
        val id = tasks.add(7, "Research").id
        tasks.next()
        tasks.cancel(id)
        // The answer was already on its way.
        assertNull(tasks.step(id, "[]"))
        assertNull(tasks.complete(id, "Done"))
        assertNull(tasks.resume(id))
        tasks.recover("")
        assertNull(tasks.next())
        assertEquals(CANCELLED, tasks.one(id)!!.state)
        assertTrue(tasks.untold().isEmpty())
    }

    @Test fun aTaskThatNeverGetsFurtherEnds() {
        val id = tasks.add(7, "Research").id
        repeat(Tasks.TRIES) {
            assertEquals(QUEUED, tasks.one(id)!!.state)
            tasks.next()
            // It begins, and nothing comes of it.
            tasks.step(id, "[]")
            tasks.recover("It kept stopping.")
        }
        assertEquals(FAILED, tasks.one(id)!!.state)
        assertEquals("It kept stopping.", tasks.untold().single().result)
        // One that gets a step further each time goes on.
        val other = tasks.add(7, "Research").id
        for (step in 1..10) {
            tasks.next()
            tasks.step(other, List(step) { "{}" }.toString())
            tasks.recover("")
        }
        assertEquals(QUEUED, tasks.one(other)!!.state)
    }

    @Test fun itWaitsForTheUserAndGoesOn() {
        val id = tasks.add(7, "Book a table").id
        tasks.next()
        tasks.wait(id, "I need your screen.")
        assertNull(tasks.next())
        tasks.told(id)
        tasks.resume(id)
        assertEquals(id, tasks.next()!!.id)
        tasks.complete(id, "Booked.")
        assertEquals("Booked.", tasks.untold().single().result)
    }

    @Test fun theOldestComesFirstAndADeletedTalkTakesItsTasksAlong() {
        val ids = listOf(7L, 8L, 7L).map { tasks.add(it, "Research").id }
        assertEquals(ids, tasks.all().map { it.id })
        assertEquals(ids[0], tasks.next()!!.id)
        tasks.delete(7)
        assertNull(tasks.complete(ids[0], "Done"))
        assertEquals(listOf(ids[1]), tasks.all().map { it.id })
        File(folder, "5.json").writeText("""{"id":5""")
        assertEquals(ids[1], tasks.next()!!.id)
        tasks.delete(null)
        assertTrue(tasks.all().isEmpty())
    }
}
