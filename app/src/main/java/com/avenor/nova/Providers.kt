package com.avenor.nova

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Backup brains: free AI services that speak the same language as Groq (OpenAI-style chat with tools).
 * With a few keys added, Nova moves on to the next one whenever one is busy or out of free use,
 * so she (almost) never has to stop.
 */
data class ProviderDef(
    val id: String,
    val name: String,
    val baseUrl: String,
    /** Good tool-using models, best first. Free model names change, so the real list is asked for and these are only preferences. */
    val preferred: List<String>,
    val keyUrl: String,
    val hint: String,
    /** Where the list of models is (GitHub keeps it somewhere else). */
    val modelsUrl: String = "$baseUrl/models",
)

object Providers {
    val ALL = listOf(
        ProviderDef(
            "cerebras", "Cerebras", "https://api.cerebras.ai/v1",
            listOf("gpt-oss-120b", "llama-3.3-70b", "qwen-3-235b-a22b-instruct-2507", "qwen-3-32b", "llama-4-scout-17b-16e-instruct", "llama3.1-8b"),
            "https://cloud.cerebras.ai", "Very fast, big free daily limit",
        ),
        ProviderDef(
            "mistral", "Mistral", "https://api.mistral.ai/v1",
            listOf("mistral-medium-latest", "mistral-small-latest", "mistral-large-latest"),
            "https://console.mistral.ai/api-keys", "Free \"Experiment\" plan",
        ),
        ProviderDef(
            "openrouter", "OpenRouter", "https://openrouter.ai/api/v1",
            emptyList(), // picks one of its free (":free") models that can use tools
            "https://openrouter.ai/keys", "Many free models in one key",
        ),
        ProviderDef(
            "github", "GitHub Models", "https://models.github.ai/inference",
            listOf("openai/gpt-4.1-mini", "openai/gpt-4o-mini", "openai/gpt-4.1", "meta/Llama-3.3-70B-Instruct"),
            "https://github.com/settings/personal-access-tokens/new", "Free with GitHub (token with \"Models\" access)",
            modelsUrl = "https://models.github.ai/catalog/models",
        ),
        ProviderDef(
            "sambanova", "SambaNova", "https://api.sambanova.ai/v1",
            listOf("Meta-Llama-3.3-70B-Instruct", "Llama-4-Maverick-17B-128E-Instruct", "DeepSeek-V3.1", "DeepSeek-V3-0324", "Qwen3-32B"),
            "https://cloud.sambanova.ai/apis", "Free tier",
        ),
        ProviderDef(
            "nvidia", "NVIDIA", "https://integrate.api.nvidia.com/v1",
            listOf("meta/llama-3.3-70b-instruct", "qwen/qwen3-235b-a22b", "mistralai/mistral-medium-3-instruct", "meta/llama-4-maverick-17b-128e-instruct"),
            "https://build.nvidia.com/settings/api-keys", "Free credits",
        ),
    )

    fun byId(id: String) = ALL.firstOrNull { it.id == id }

    /** Keys the user added, by provider id. */
    fun keys(ctx: Context): Map<String, String> {
        val p = ctx.getSharedPreferences("nova", Context.MODE_PRIVATE)
        return ALL.associate { it.id to (p.getString("key_${it.id}", "") ?: "").trim() }.filterValues { it.isNotBlank() }
    }

    // ---------- Choosing a model ----------

    private val GOOD = listOf("gpt-oss-120b", "llama-3.3-70b", "qwen3-235b", "qwen-3-235b", "deepseek-v3", "deepseek-chat", "mistral-medium",
        "gpt-4.1-mini", "gpt-4o-mini", "llama-4-maverick", "qwen3", "qwen-3", "glm", "kimi", "mistral-small", "llama-4-scout", "gpt-oss")
    private val NOT_CHAT = Regex("(?i)embed|whisper|tts|guard|rerank|vision-only|moderation|ocr|audio|image|transcribe|reward|parse")

    /**
     * The model to use from what the service offers: the first preferred one it has, otherwise the best-looking
     * tool-capable chat model. [tools] are the ids known to support tool calls (empty = unknown).
     */
    fun pickModel(def: ProviderDef, available: List<String>, tools: Set<String> = emptySet()): String? {
        if (available.isEmpty()) return def.preferred.firstOrNull()
        val lower = available.associateBy { it.lowercase() }
        def.preferred.forEach { p -> lower[p.lowercase()]?.let { return it } }
        val ok = available.filter { !NOT_CHAT.containsMatchIn(it) }
            .filter { def.id != "openrouter" || it.endsWith(":free") }
            .filter { tools.isEmpty() || it in tools }
        GOOD.forEach { g -> ok.firstOrNull { it.lowercase().contains(g) }?.let { return it } }
        return ok.firstOrNull()
    }

    private val chosen = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Asks the service which models it has (once a day) and picks one. Blocking. */
    fun model(ctx: Context?, def: ProviderDef, key: String): String {
        chosen[def.id]?.let { return it }
        val p = ctx?.getSharedPreferences("nova", Context.MODE_PRIVATE)
        val cached = p?.getString("model_${def.id}", null)
        if (cached != null && System.currentTimeMillis() - (p.getLong("model_${def.id}_at", 0)) < 86_400_000) {
            chosen[def.id] = cached; return cached
        }
        val (ids, toolIds) = runCatching { listModels(def, key) }.getOrDefault(emptyList<String>() to emptySet())
        val m = pickModel(def, ids, toolIds) ?: throw ProviderDown("${def.name}: no usable model")
        chosen[def.id] = m
        p?.edit()?.putString("model_${def.id}", m)?.putLong("model_${def.id}_at", System.currentTimeMillis())?.apply()
        return m
    }

    /** Forget the chosen model (it disappeared), so the next call picks again. */
    fun dropModel(ctx: Context?, def: ProviderDef) {
        chosen.remove(def.id)
        ctx?.getSharedPreferences("nova", Context.MODE_PRIVATE)?.edit()?.remove("model_${def.id}")?.apply()
    }

    private fun listModels(def: ProviderDef, key: String): Pair<List<String>, Set<String>> {
        val text = http("GET", def.modelsUrl, key, null).second
        val arr = runCatching { JSONObject(text).getJSONArray("data") }.getOrElse { JSONArray(text) }
        val ids = ArrayList<String>(); val tools = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            ids.add(id)
            val sp = o.optJSONArray("supported_parameters") ?: o.optJSONArray("capabilities")
            if (sp != null && (0 until sp.length()).any { sp.optString(it).contains("tool") }) tools.add(id)
        }
        return ids to tools
    }

    // ---------- Talking to it ----------

    private fun http(method: String, url: String, key: String, body: String?): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 10_000
            conn.readTimeout = 40_000
            conn.setRequestProperty("Authorization", "Bearer $key")
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                try { conn.outputStream.use { it.write(body.toByteArray()) } } catch (e: java.io.IOException) { throw ProviderDown("no connection") }
            }
            val code = try { conn.responseCode } catch (e: java.io.IOException) { throw ProviderDown("no answer (${e.javaClass.simpleName})") }
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            return code to text
        } finally {
            conn.disconnect()
        }
    }

    /** Every problem becomes [ProviderDown], so Nova simply moves on to the next AI. */
    private fun fail(def: ProviderDef, code: Int, text: String): Nothing {
        val msg = runCatching { JSONObject(text).optJSONObject("error")?.optString("message") }.getOrNull()?.takeIf { it.isNotBlank() } ?: text.take(160)
        throw ProviderDown(when (code) {
            401, 403 -> "${def.name}: the key isn't valid"
            429, 402 -> "${def.name}: free limit reached for now"
            else -> "${def.name} error $code: ${msg.take(120)}"
        })
    }

    /** Only the fields every service accepts, when sending her own earlier replies back. */
    fun clean(msg: JSONObject): JSONObject {
        val out = JSONObject().put("role", "assistant").put("content", msg.optString("content", ""))
        msg.optJSONArray("tool_calls")?.let { tc ->
            val a = JSONArray()
            for (i in 0 until tc.length()) {
                val c = tc.getJSONObject(i); val f = c.optJSONObject("function") ?: continue
                a.put(JSONObject().put("id", c.optString("id").ifBlank { "call$i" }).put("type", "function")
                    .put("function", JSONObject().put("name", f.optString("name")).put("arguments", f.optString("arguments", "{}"))))
            }
            if (a.length() > 0) out.put("tool_calls", a)
        }
        return out
    }

    /** One step with tools. Returns the assistant message. Blocking. */
    fun chat(ctx: Context?, def: ProviderDef, key: String, messages: JSONArray, tools: JSONArray): JSONObject {
        var tries = 0
        while (true) {
            tries++
            val model = model(ctx, def, key)
            val body = JSONObject().put("model", model).put("messages", messages).put("tools", tools)
                .put("tool_choice", "auto").put("temperature", 0.2).put("max_tokens", 1024)
            if (model.contains("gpt-oss")) body.put("reasoning_effort", "low")
            val (code, text) = http("POST", "${def.baseUrl}/chat/completions", key, body.toString())
            if (code in 200..299) {
                val msg = JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
                return clean(msg)
            }
            // The model was retired or renamed: pick again once.
            if ((code == 404 || text.contains("model", true) && code == 400 && text.contains("not", true)) && tries < 2) {
                dropModel(ctx, def); continue
            }
            if (code == 400 && text.contains("tool", true) && tries < 2) continue // fumbled a tool call: ask again
            fail(def, code, text)
        }
    }

    /** A single question without tools (plans, checks, check-up). Blocking. */
    fun complete(ctx: Context?, def: ProviderDef, key: String, prompt: String): String {
        val body = JSONObject().put("model", model(ctx, def, key))
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
            .put("temperature", 0.3).put("max_tokens", 1024)
        val (code, text) = http("POST", "${def.baseUrl}/chat/completions", key, body.toString())
        if (code !in 200..299) fail(def, code, text)
        return JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
    }
}

/**
 * Drives the phone with any OpenAI-style service. The screen goes inside the last tool result
 * (some services refuse a user message straight after tool results).
 */
class OpenAiBrain(
    override val name: String,
    private val send: (JSONArray, JSONArray) -> JSONObject,
    system: String,
    declarations: JSONArray,
    firstMessage: String,
    private val withToolName: Boolean = false,
) : Brain {
    private val tools = Groq.toolsFrom(declarations)
    private val messages = JSONArray()
        .put(JSONObject().put("role", "system").put("content", system))
        .put(JSONObject().put("role", "user").put("content", firstMessage))
    /** Index of the message holding the latest screen, and its text without the screen. */
    private var screenAt = -1
    private var withoutScreen = ""

    override fun next(): Turn {
        val msg = send(messages, tools)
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
        return Turn(calls, msg.optString("content").trim())
    }

    override fun nudge(text: String) {
        messages.put(JSONObject().put("role", "user").put("content", text))
    }

    override fun addResults(results: List<Pair<Call, String>>, screen: String, image: String?) {
        if (screenAt >= 0) messages.getJSONObject(screenAt).put("content", "$withoutScreen\n(old screen removed)")
        results.forEachIndexed { i, (call, result) ->
            val last = i == results.size - 1
            val m = JSONObject().put("role", "tool").put("tool_call_id", call.id)
                .put("content", if (last) "$result\n\nScreen now:\n$screen" else result)
            if (withToolName) m.put("name", call.name)
            if (last) { screenAt = messages.length(); withoutScreen = result }
            messages.put(m)
        }
    }
}
