package inc.`fun`.joyride

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/**
 * What Halo goes on with after its session ended: one JSON file for each task, so it outlives the app. The file is the truth, and whoever works
 * on a task only follows it. It is written after every step and before the next one begins.
 */
internal class Tasks(private val folder: File, private val now: () -> Long = System::currentTimeMillis) {
    enum class State { QUEUED, RUNNING, WAITING, COMPLETED, FAILED, CANCELLED }

    companion object {
        // Android can end Halo in the middle of a step. A task that always ends that way must not come back forever.
        const val TRIES = 3
    }

    /** [talk] is the talk that it came from, and gets the [result]. [steps] is the conversation with the model until now. */
    data class Task(val id: Long, val talk: Long, val request: String, val state: State = State.QUEUED, val steps: String = "[]", val result: String = "",
        val tries: Int = 0,
        /** When it ended, or began to wait for the user. */
        val at: Long = 0,
        /** Whether the talk has the result. */
        val told: Boolean = false,
        /** The user typed it and waits for the answer, so Halo may ask back. */
        val typed: Boolean = false,
        /** Outside text, separate from the user's question. Kept only while queued or running. */
        val shared: String = "", val destination: String = "") {
        internal fun json() = JSONObject().put("id", id).put("talk", talk).put("request", request).put("state", state.name).put("steps", JSONArray(steps))
            .put("result", result).put("tries", tries).put("at", at).put("told", told).put("typed", typed)
            .apply { if (shared.isNotEmpty() && (state == State.QUEUED || state == State.RUNNING)) put("shared", shared).put("destination", destination) }.toString()

        internal companion object {
            fun of(json: String) = runCatching { JSONObject(json).run {
                Task(getLong("id"), getLong("talk"), getString("request"), State.valueOf(getString("state")), getJSONArray("steps").toString(), getString("result"),
                    getInt("tries"), getLong("at"), getBoolean("told"), optBoolean("typed"), optString("shared"), optString("destination"))
            } }.getOrNull()
        }
    }

    private fun file(id: Long) = File(folder, "$id.json")

    /** Whole or not at all, also when Android ends Halo in the middle of it. */
    private fun write(task: Task) = task.also {
        folder.mkdirs()
        val next = File(folder, "${task.id}.new")
        next.writeText(task.json())
        Files.move(next.toPath(), file(task.id).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    @Synchronized fun one(id: Long) = file(id).takeIf(File::exists)?.let { runCatching { it.readText() }.getOrNull() }?.let(Task::of)
    /** The oldest first. */
    @Synchronized fun all() = folder.listFiles().orEmpty().mapNotNull { it.name.removeSuffix(".json").toLongOrNull() }.sorted().mapNotNull(::one)

    @Synchronized fun add(talk: Long, request: String, typed: Boolean = false, shared: String = "", destination: String = "") = write(Task(generateSequence(now()) { it + 1 }.first { !file(it).exists() }, talk, request, typed = typed, shared = shared, destination = destination))
    /** Whether something of this [talk] still goes on by itself. */
    fun works(talk: Long) = all().any { it.talk == talk && (it.state == State.QUEUED || it.state == State.RUNNING) }

    /** Null when the task is gone or its state is none of [from], such as after the user cancelled it. Then the caller has to stop. */
    @Synchronized private fun change(id: Long, vararg from: State, to: Task.() -> Task) = one(id)?.takeIf { it.state in from }?.let { write(it.to()) }

    /** Takes the oldest task that can go on. */
    @Synchronized fun next() = all().firstOrNull { it.state == State.QUEUED }?.let { change(it.id, State.QUEUED) { copy(state = State.RUNNING, tries = tries + 1) } }
    /** Everything in [steps] is done, so it never has to be done again. Only something new in it counts as progress. */
    fun step(id: Long, steps: String) = change(id, State.RUNNING) { copy(steps = steps, tries = if (JSONArray(steps).length() == JSONArray(this.steps).length()) tries else 0) }
    fun complete(id: Long, result: String) = change(id, State.RUNNING) { copy(state = State.COMPLETED, result = result, at = now(), told = false) }
    fun fail(id: Long, why: String) = change(id, State.RUNNING) { copy(state = State.FAILED, result = why, at = now(), told = false) }
    /** Only the user can do what comes next, such as something on the screen or a yes. */
    fun wait(id: Long, why: String) = change(id, State.RUNNING) { copy(state = State.WAITING, result = why, at = now(), told = false) }
    /** The user did it. */
    fun resume(id: Long) = change(id, State.WAITING) { copy(state = State.QUEUED, result = "", tries = 0) }
    fun cancel(id: Long) = change(id, State.QUEUED, State.RUNNING, State.WAITING) { copy(state = State.CANCELLED, result = "", at = now()) }

    /** Call this when Halo starts and nothing works on a task yet. What was running goes on after its last whole step. [why] is for one that never gets further. */
    @Synchronized fun recover(why: String) = all().filter { it.state == State.RUNNING }.forEach { task ->
        change(task.id, State.RUNNING) { if (tries >= TRIES) copy(state = State.FAILED, result = why, at = now(), told = false) else copy(state = State.QUEUED) }
    }

    /** What the talk still has to get. */
    @Synchronized fun untold() = all().filter { !it.told && it.result.isNotEmpty() }
    @Synchronized fun told(id: Long) = one(id)?.let { write(it.copy(told = true)) }

    /** The talk was deleted, or with null all of them. False when something is still there. What works on one of its tasks learns that with its next step. */
    @Synchronized fun delete(talk: Long?) = if (talk == null) folder.deleteRecursively() || !folder.exists() else all().filter { it.talk == talk }.all { file(it.id).delete() }
}
