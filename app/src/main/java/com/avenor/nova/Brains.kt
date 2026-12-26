package com.avenor.nova

import org.json.JSONArray
import org.json.JSONObject

data class Call(val id: String?, val name: String, val args: JSONObject)
data class Turn(val calls: List<Call>, val text: String)

/** One AI that drives the phone, step by step. */
interface Brain {
    val name: String
    /** Asks the AI for its next move. Blocking. */
    fun next(): Turn
    /** Tells the AI what its actions did, plus the screen now (and a screenshot, if it can see). */
    fun addResults(results: List<Pair<Call, String>>, screen: String, image: String? = null)
    /** A short push from the app itself (e.g. "you didn't act, call a tool"). */
    fun nudge(text: String)
}

class GeminiBrain(
    private val key: String,
    private val model: String,
    private val system: String,
    private val tools: JSONArray,
    firstMessage: String,
    private val retries: Int,
) : Brain {
    override val name = "Gemini"
    private val contents = JSONArray().put(
        JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", firstMessage)))
    )

    override fun next(): Turn {
        val reply = Gemini.generate(key, model, system, contents, tools, retries = retries)
        contents.put(reply)
        val parts = reply.optJSONArray("parts") ?: JSONArray()
        val calls = ArrayList<Call>()
        val said = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            p.optJSONObject("functionCall")?.let {
                calls.add(Call(it.optString("id").ifEmpty { null }, it.optString("name"), it.optJSONObject("args") ?: JSONObject()))
            }
            if (p.has("text") && !p.optBoolean("thought")) said.append(p.getString("text"))
        }
        return Turn(calls, said.toString().trim())
    }

    override fun nudge(text: String) {
        contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text))))
    }

    override fun addResults(results: List<Pair<Call, String>>, screen: String, image: String?) {
        if (results.any { it.first.id == Smarts.WRITTEN }) { nudge(Smarts.told(results, screen)); return }
        // Old screens are dropped so we don't waste tokens (and free quota).
        for (i in 0 until contents.length()) {
            val parts = contents.getJSONObject(i).optJSONArray("parts") ?: continue
            for (j in 0 until parts.length()) {
                // Old screenshots too: only the newest one matters.
                if (parts.getJSONObject(j).has("inlineData")) {
                    parts.put(j, JSONObject().put("text", "(old screenshot removed)"))
                    continue
                }
                val resp = parts.getJSONObject(j).optJSONObject("functionResponse")?.optJSONObject("response") ?: continue
                if (resp.has("screen")) resp.put("screen", "(old screen removed)")
            }
        }
        val parts = JSONArray()
        results.forEachIndexed { i, (call, result) ->
            val response = JSONObject().put("result", result)
            if (i == results.size - 1) response.put("screen", screen)
            parts.put(JSONObject().put("functionResponse", JSONObject().apply {
                put("name", call.name)
                call.id?.let { put("id", it) }
                put("response", response)
            }))
        }
        if (image != null) {
            parts.put(JSONObject().put("text", "Screenshot of the screen now. Check it shows what you expected before your next step."))
            parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", image)))
        }
        contents.put(JSONObject().put("role", "user").put("parts", parts))
    }
}

class GroqBrain(
    private val key: String,
    private val model: String,
    system: String,
    declarations: JSONArray,
    firstMessage: String,
) : Brain {
    override val name = "Groq"
    private val tools = Groq.toolsFrom(declarations)
    private val messages = JSONArray()
        .put(JSONObject().put("role", "system").put("content", system))
        .put(JSONObject().put("role", "user").put("content", firstMessage))
    private val screenIdx = ArrayList<Int>()

    override fun next(): Turn {
        val msg = Groq.chat(key, model, messages, tools)
        if (msg.isNull("content")) msg.put("content", "")
        messages.put(msg)
        val calls = ArrayList<Call>()
        msg.optJSONArray("tool_calls")?.let { tc ->
            for (i in 0 until tc.length()) {
                val c = tc.getJSONObject(i)
                val f = c.getJSONObject("function")
                val args = runCatching { JSONObject(f.optString("arguments").ifBlank { "{}" }) }.getOrDefault(JSONObject())
                calls.add(Call(c.optString("id"), f.optString("name"), args))
            }
        }
        return Turn(calls, Smarts.content(msg).trim())
    }

    override fun nudge(text: String) {
        messages.put(JSONObject().put("role", "user").put("content", text))
    }

    override fun addResults(results: List<Pair<Call, String>>, screen: String, image: String?) {
        if (results.any { it.first.id == Smarts.WRITTEN }) { screenIdx.forEach { messages.getJSONObject(it).put("content", "(old screen removed)") }; screenIdx.add(messages.length()); nudge(Smarts.told(results, screen)); return }
        screenIdx.forEach { messages.getJSONObject(it).put("content", "(old screen removed)") }
        results.forEach { (call, result) ->
            messages.put(JSONObject().put("role", "tool").put("tool_call_id", call.id).put("content", result))
        }
        screenIdx.add(messages.length())
        messages.put(JSONObject().put("role", "user").put("content", "Screen now:\n$screen"))
    }
}
