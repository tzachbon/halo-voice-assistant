package inc.`fun`.joyride.skydive

import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject

/**
 * Decides what a GPT-Live event means for Halo. The voice model hands over work in its own words, so those never count as
 * the user's. Only the transcript of the user's turn can answer a question from Halo.
 */
internal class LiveTurns(private val asking: () -> Boolean, private val closes: (String) -> Boolean,
    /** Work to do, with what the user really said, or an empty text when that is not known. */
    private val work: (request: String, said: String) -> Unit, private val send: (JSONObject) -> Unit,
    private val now: () -> Long = SystemClock::uptimeMillis) {
    companion object {
        private const val LONGEST = 500
        // The service reads anything without a channel aloud, so what must stay silent needs this one.
        private const val SILENT = "commentary"
        // The end of a sentence can still be playing this long after its last words arrived as text.
        private const val TAIL_MS = 3_000L
        // Never silent for longer, in case the end of the sentence was not reported.
        private const val STALE_MS = 10_000L

        fun content(text: String): JSONArray = JSONArray().put(JSONObject().put("type", "input_text").put("text", text))

        /** The service takes at most 500 bytes at a time. */
        fun chunks(text: String): List<String> {
            val all = mutableListOf(StringBuilder())
            for (word in text.split(' ')) {
                val next = if (all.last().isEmpty()) word else " $word"
                if (all.last().isNotEmpty() && (all.last().toString() + next).toByteArray().size > LONGEST) all.add(StringBuilder(word))
                else all.last().append(next)
            }
            return all.map { it.toString() }
        }
    }

    private var said = ""
    private var waiting: Pair<String, String>? = null
    // The user's turn was already dealt with, so the voice model's own request for it is a repeat.
    private var handled = false
    // Whether the user began to talk after the question.
    private var begun = false
    private var current: String? = null

    private var hushed = false
    // When the voice model last said something in a turn that is still open.
    private var talked: Long? = null
    private var stale: Long? = null

    /** Whether the voice model must not be heard: Halo asks something itself, or the model is still in a sentence from then. */
    val quiet get() = hushed || stale?.let { now() - it < STALE_MS } == true

    fun hush(on: Boolean) {
        if (on == hushed) return
        hushed = on
        stale = now().takeIf { !on && talked?.let { last -> it - last < TAIL_MS } == true }
    }

    fun event(event: JSONObject) {
        when (event.optString("type")) {
            "turn.created" -> if (event.optJSONObject("turn")?.optString("role") == "user") {
                handled = false
                begun = asking()
            } else {
                // A new sentence, so the one from before is over.
                talked = null
                stale = null
            }
            "turn.done" -> event.optJSONObject("turn")?.let {
                if (it.optString("role") == "user") heard(it.optString("transcript").trim()) else {
                    talked = null
                    stale = null
                }
            }
            "output_transcript.added" -> talked = now()
            "delegation.created" -> event.optJSONObject("item")?.let { item ->
                val parts = item.optJSONArray("content") ?: JSONArray()
                val text = (0 until parts.length()).joinToString(" ") { parts.optJSONObject(it)?.optString("text").orEmpty() }.trim()
                val id = item.optString("id")
                if (id.isEmpty() || item.optString("target", "client") != "client") return
                when {
                    handled -> drop(id)
                    // It can arrive before the words it came from. Only those can answer the question.
                    asking() -> { waiting?.let { drop(it.first) }; waiting = id to text }
                    else -> start(id, text)
                }
            }
        }
    }

    private fun heard(text: String) {
        if (text.isEmpty()) return
        val open = asking()
        val answer = open && begun
        val held = waiting.also { waiting = null }
        if (answer || closes(text)) {
            handled = true
            said = ""
            current = held?.first
            return work(text, text)
        }
        // Words from before the question say nothing about it.
        said = if (open) "" else text
        held?.let { start(it.first, it.second) }
    }

    private fun start(id: String, text: String) {
        current?.let(::drop)
        current = id
        work(text.ifEmpty { said }, said)
        said = ""
    }

    private fun drop(id: String) = append(id, SILENT, "Halo already took care of this. Say nothing about it.")

    private fun append(id: String?, channel: String, text: String) {
        for (part in chunks(text)) send(JSONObject().put("type", if (id == null) "session.context.append" else "delegation.context.append").apply {
            if (id != null) put("delegation_item_id", id)
            put("channel", channel)
            put("content", content(part))
        })
    }

    /** Says [text] aloud in the voice of the model. */
    fun speak(text: String) = append(current, "speakable", text)

    /** Something the model should know but not say. */
    fun note(text: String) = append(null, SILENT, text)

    /** The work is over, also when there was nothing to say. */
    fun done() {
        current?.let { append(it, SILENT, "This is finished. Say nothing more about it.") }
        current = null
    }
}
