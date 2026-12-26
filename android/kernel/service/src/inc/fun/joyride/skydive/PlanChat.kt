package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.ChatCredentials
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * The same conversation with a ChatGPT model, through the user's own ChatGPT plan instead of a server.
 * OpenAI's plan endpoint speaks the Responses format and always streams, so both directions are translated here.
 */
internal open class PlanChat(private val login: (refresh: Boolean) -> ChatCredentials, briefing: String, role: Role = Role.PHONE) :
    ServerChat("", "", role.model, briefing, role) {
    override fun send(body: JSONObject, wanted: Call): JSONObject {
        try { return signed(request(body, role, role.search), wanted) }
        catch (e: Refused) { if (e.status != 400 || !role.search) throw e }
        // It can be the search that the plan refuses, and most questions can be answered without it.
        return signed(request(body, role).apply { put("instructions", getString("instructions") + UNSEARCHED) }, wanted)
    }

    private fun signed(request: JSONObject, wanted: Call) = try { post(request, login(false), wanted) }
        catch (e: Refused) { if (e.status == 401 && wanted()) post(request, login(true), wanted) else throw e }

    /** One request. Only the tests replace it. */
    protected open fun post(body: JSONObject, credentials: ChatCredentials, wanted: Call): JSONObject {
        if (!wanted()) throw IOException()
        val request = URL(ADDRESS).openConnection() as HttpsURLConnection
        wanted.connection = request
        // A redirect could carry the sign-in and the screen to another host.
        request.instanceFollowRedirects = false
        request.connectTimeout = 10_000
        request.readTimeout = role.silence
        request.requestMethod = "POST"
        request.doOutput = true
        request.setRequestProperty("Content-Type", "application/json")
        request.setRequestProperty("Accept", "text/event-stream")
        request.setRequestProperty("originator", "halo")
        credentials.authorize(request)
        val bytes = body.toString().toByteArray()
        request.setFixedLengthStreamingMode(bytes.size)
        request.outputStream.use {
            if (!wanted()) throw IOException()
            it.write(bytes)
        }
        val status = request.responseCode
        if (status != 200) {
            // It can echo the request, so it is never logged.
            request.errorStream?.use { it.readNBytes(LIMIT) }
            throw Refused(status)
        }
        return request.inputStream.bufferedReader().use { answer(it.lineSequence(), wanted::offer) }
    }

    companion object {
        private const val ADDRESS = "https://chatgpt.com/backend-api/codex/responses"
        // ponytail: one fixed model. Read the plan's own list when OpenAI retires it.
        const val MODEL = "gpt-6.1-sol"
        private const val LIMIT = 262_144
        private const val UNSEARCHED = "\n\nThe web search doesn't work right now, so you can't search. When use_phone isn't possible either, say that you couldn't look it up."

        private fun JSONArray.objects() = List(length(), ::getJSONObject)
        private fun message(role: String, content: JSONArray) = JSONObject().put("type", "message").put("role", role).put("content", content)

        /** The Responses request for a chat completions [body]. With [search], the model may also search the web. */
        fun request(body: JSONObject, side: Role = Role.PHONE, search: Boolean = false): JSONObject {
            val input = JSONArray()
            var instructions = ""
            for (message in body.getJSONArray("messages").objects()) when (val role = message.getString("role")) {
                "system" -> instructions = message.getString("content")
                "user" -> input.put(message(role, JSONArray(message.getJSONArray("content").objects().map { part ->
                    if (part.getString("type") == "text") JSONObject().put("type", "input_text").put("text", part.getString("text"))
                    else JSONObject().put("type", "input_image").put("image_url", part.getJSONObject("image_url").getString("url"))
                })))
                "assistant" -> {
                    val text = message.optString("content")
                    if (text.isNotEmpty()) input.put(message(role, JSONArray().put(JSONObject().put("type", "output_text").put("text", text))))
                    for (call in message.optJSONArray("tool_calls")?.objects().orEmpty()) input.put(JSONObject().put("type", "function_call")
                        .put("call_id", call.getString("id")).put("name", call.getJSONObject("function").getString("name"))
                        .put("arguments", call.getJSONObject("function").optString("arguments", "{}")))
                }
                "tool" -> input.put(JSONObject().put("type", "function_call_output").put("call_id", message.getString("tool_call_id"))
                    .put("output", message.getString("content")))
            }
            val tools = JSONArray(body.optJSONArray("tools")?.objects().orEmpty().map { tool ->
                val function = tool.getJSONObject("function")
                JSONObject().put("type", "function").put("name", function.getString("name")).put("description", function.getString("description"))
                    .put("parameters", function.getJSONObject("parameters")).put("strict", false)
            })
            if (search) tools.put(JSONObject().put("type", "web_search").put("external_web_access", true).put("search_context_size", "low"))
            // The plan keeps nothing, so every request holds the whole conversation. It refuses a limit on the answer.
            return JSONObject().put("model", body.getString("model")).put("stream", true).put("store", false).put("instructions", instructions)
                .put("input", input).apply { if (tools.length() > 0) put("tools", tools).put("tool_choice", "auto").put("parallel_tool_calls", true) }
                .put("reasoning", JSONObject().put("effort", side.effort))
        }

        /** The web pages that a [part] of an answer names, in the chat completions format. A broken note is no reason to lose the answer. */
        private fun cited(part: JSONObject) = part.optJSONArray("annotations")?.let { all -> List(all.length(), all::optJSONObject) }.orEmpty().mapNotNull { note ->
            val url = note?.opt("url") as? String
            if (url == null || note.optString("type") != "url_citation" || !url.startsWith("https://") && !url.startsWith("http://")) null
            else JSONObject().put("type", "url_citation").put("url_citation", JSONObject().put("title", note.opt("title") as? String ?: "").put("url", url))
        }

        /** The finished answer from a stream of events, in the chat completions format. [first] gets the first action as soon as it is complete. */
        fun answer(lines: Sequence<String>, first: (JSONObject) -> Unit = {}): JSONObject {
            val text = StringBuilder()
            val calls = JSONArray()
            val sources = JSONArray()
            var searched = false
            var size = 0
            for (line in lines) {
                size += line.length
                // Every piece of text comes more than once, so this is more than any answer needs.
                if (size > 4 * LIMIT) throw IOException("Oversized answer")
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") continue
                // A piece that can't be read could be an action, so the rest must not run without it.
                val event = try { JSONObject(data) } catch (_: JSONException) { throw IOException("Unreadable answer") }
                when (event.optString("type")) {
                    "response.output_item.done" -> event.getJSONObject("item").let { item ->
                        when (item.optString("type")) {
                            // Why it will not do something is an answer too.
                            "message" -> { if (text.isNotEmpty()) text.append("\n"); item.getJSONArray("content").objects().forEach {
                                text.append(it.optString("text").ifEmpty { it.optString("refusal") })
                                cited(it).forEach(sources::put)
                                // A note that can't be read is still about something from outside.
                                if ((it.optJSONArray("annotations")?.length() ?: 0) > 0) searched = true
                            } }
                            // Also one that found nothing, or that no source is named for.
                            "web_search_call" -> searched = true
                            "function_call" -> {
                                val call = JSONObject().put("id", item.getString("call_id")).put("type", "function")
                                    .put("function", JSONObject().put("name", item.getString("name")).put("arguments", item.optString("arguments", "{}")))
                                if (calls.length() == 0) first(call)
                                calls.put(call)
                            }
                        }
                    }
                    "response.completed" -> {
                        val message = JSONObject().put("role", "assistant").put("content", text.toString())
                        if (calls.length() > 0) message.put("tool_calls", calls)
                        if (searched) message.put("searched", true)
                        if (sources.length() > 0) message.put("annotations", sources)
                        return JSONObject().put("choices", JSONArray().put(JSONObject().put("message", message)))
                    }
                    "response.failed", "response.incomplete", "error" -> throw IOException("No full answer")
                }
            }
            // Half an answer must not run.
            throw IOException("The answer ended early")
        }
    }
}
