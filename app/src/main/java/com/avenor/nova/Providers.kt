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
    // Checked December 2026: Mistral (free API access ended), GitHub Models (retired July 2026) and
    // Cerebras (now only a paid trial) were dropped. These three still have a real free plan without a card.
    val ALL = listOf(
        ProviderDef(
            "nvidia", "NVIDIA", "https://integrate.api.nvidia.com/v1",
            // Tested with a free key on the test phone (Dec 2026): these answer with tool calls. gpt-oss, kimi-k2 and
            // llama-3.3 were retired ("end of life"), deepseek-v3.1 and qwen3-235b are gone.
            listOf("nvidia/nemotron-3.5-super-vl-120b-a12b", "qwen/qwen4-35b-a3b", "nvidia/nemotron-3.5-lightning-30b-a3b", "poolside/laguna-xs-2.1"),
            "https://build.nvidia.com/settings/api-keys", "Free, no card · about 40 requests a minute",
        ),
        ProviderDef(
            "openrouter", "OpenRouter", "https://openrouter.ai/api/v1",
            emptyList(), // picks its free (":free") models that can use tools
            "https://openrouter.ai/keys", "Free models · 50 requests a day",
        ),
        ProviderDef(
            "sambanova", "SambaNova", "https://api.sambanova.ai/v1",
            listOf("gpt-oss-120b", "DeepSeek-V3.1", "DeepSeek-V3.2", "Meta-Llama-3.3-70B-Instruct"),
            "https://cloud.sambanova.ai/apis", "Free · 20 requests a day per model (Nova uses several)",
        ),
    )

    fun byId(id: String) = ALL.firstOrNull { it.id == id }

    /** Keys the user added, by provider id. */
    fun keys(ctx: Context): Map<String, String> {
        val p = ctx.getSharedPreferences("nova", Context.MODE_PRIVATE)
        return ALL.associate { it.id to (p.getString("key_${it.id}", "") ?: "").trim() }.filterValues { it.isNotBlank() }
    }

    // ---------- Choosing a model ----------

    /** "Not found" can also be a bad hour. (On 30 December 2026 NVIDIA's best one was "not found" all evening, and back the same night.) */
    private const val GONE = 3 * 3_600_000L
    private val GOOD = listOf("nemotron-3.5-super", "qwen4", "glm-5", "kimi-k3", "deepseek-v4", "nemotron-3.5", "gpt-oss-120b", "deepseek-v3", "deepseek-chat", "kimi-k2", "qwen3-235b", "qwen-3-235b", "glm-4", "qwen3", "qwen-3",
        "llama-4-maverick", "llama-3.3-70b", "mistral-medium", "mistral-small", "gpt-oss", "gemma")
    private val NOT_CHAT = Regex("(?i)embed|whisper|tts|guard|rerank|vision-only|moderation|ocr|audio|image|transcribe|reward|parse|deepseek-r1|-r1\\b|thinking|detector|calibration|clip|translate|pii|starcoder|coder|decider|cosmos|guard|safety")

    /**
     * The model to use from what the service offers: the first preferred one it has, otherwise the best-looking
     * tool-capable chat model. [tools] are the ids known to support tool calls (empty = unknown).
     */
    fun pickModel(def: ProviderDef, available: List<String>, tools: Set<String> = emptySet()): String? = pickModels(def, available, tools).firstOrNull()

    /** Usable models, best first (she moves down the list when one hits its own limit). */
    fun pickModels(def: ProviderDef, available: List<String>, tools: Set<String> = emptySet()): List<String> {
        if (available.isEmpty()) return def.preferred
        val lower = available.associateBy { it.lowercase() }
        val out = LinkedHashSet<String>()
        // Preferred models always come first, listed or not: NVIDIA's list is incomplete and offered
        // models a free account can't run (found on the test phone: every call was "Not found").
        def.preferred.forEach { p -> lower[p.lowercase()]?.let { out.add(it) } }
        out.addAll(def.preferred)
        val ok = available.filter { !NOT_CHAT.containsMatchIn(it) }
            .filter { def.id != "openrouter" || it.endsWith(":free") }
            .filter { tools.isEmpty() || it in tools }
        GOOD.forEach { g -> ok.filter { it.lowercase().contains(g) }.forEach { out.add(it) } }
        if (out.isEmpty()) ok.firstOrNull()?.let { out.add(it) }
        return out.take(def.preferred.size + 3)
    }

    private val chosen = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
    /** "provider/model" → when it's usable again (each model has its own free limit on some services). */
    private val modelDown = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Asks the service which models it has (once a day) and ranks them. Blocking. */
    fun models(ctx: Context?, def: ProviderDef, key: String): List<String> {
        chosen[def.id]?.let { return it }
        val p = ctx?.getSharedPreferences("nova", Context.MODE_PRIVATE)
        val cached = p?.getString("models2_${def.id}", null)?.split('\n')?.filter { it.isNotBlank() }
        if (!cached.isNullOrEmpty() && System.currentTimeMillis() - (p.getLong("models2_${def.id}_at", 0)) < 86_400_000) {
            chosen[def.id] = cached; return cached
        }
        val (ids, toolIds) = runCatching { listModels(def, key) }.getOrDefault(emptyList<String>() to emptySet())
        val m = pickModels(def, ids, toolIds).ifEmpty { throw ProviderDown("${def.name}: no usable model") }
        chosen[def.id] = m
        p?.edit()?.putString("models2_${def.id}", m.joinToString("\n"))?.putLong("models2_${def.id}_at", System.currentTimeMillis())?.apply()
        return m
    }

    /** The model to use now: the best one that hasn't hit its limit. */
    fun model(ctx: Context?, def: ProviderDef, key: String): String {
        val all = models(ctx, def, key)
        val now = System.currentTimeMillis()
        return all.firstOrNull { (modelDown["${def.id}/$it"] ?: 0L) < now } ?: throw ProviderDown("${def.name}: all its free models are used up for now")
    }

    private fun modelOut(def: ProviderDef, model: String, ms: Long) { modelDown["${def.id}/$model"] = System.currentTimeMillis() + ms }

    /** Forget the model list (a model disappeared), so the next call asks again. */
    fun dropModel(ctx: Context?, def: ProviderDef) {
        chosen.remove(def.id)
        ctx?.getSharedPreferences("nova", Context.MODE_PRIVATE)?.edit()?.remove("models2_${def.id}")?.apply()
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
            // Read to the end and not disconnected: the next request reuses this connection (no new handshake every step).
            return code to text
        } catch (e: java.io.IOException) {
            conn.disconnect(); throw ProviderDown("no answer (${e.javaClass.simpleName})")
        } catch (e: ProviderDown) {
            conn.disconnect(); throw e
        }
    }

    private fun errorText(text: String) =
        runCatching { JSONObject(text).optJSONObject("error")?.optString("message") }.getOrNull()?.takeIf { it.isNotBlank() } ?: text.take(200)

    /** For the test phone: what the service says to listing models, one plain question and one tool call. Blocking. */
    fun probe(ctx: Context?, def: ProviderDef, key: String): String = buildString {
        val (ids, toolIds) = runCatching { listModels(def, key) }.getOrElse { append("models: failed ${it.message}\n"); emptyList<String>() to emptySet() }
        append("models listed: ${ids.size} (${toolIds.size} say they use tools)\n")
        val picked = pickModels(def, ids, toolIds)
        append("picked: ${picked.joinToString()}\n")
        // Every listed model gets a tool call, to see which ones really work on a free key.
        val tryAll = if (ids.size <= 40) (picked + ids.filter { !NOT_CHAT.containsMatchIn(it) && (def.id != "openrouter" || it.endsWith(":free")) }).distinct() else picked.take(3)
        for (m in tryAll) {
            val plain = JSONObject().put("model", m).put("max_tokens", 20)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Say hi")))
            if (tryAll.size <= 4) {
                val (c1, t1) = runCatching { http("POST", "${def.baseUrl}/chat/completions", key, plain.toString()) }.getOrElse { -1 to (it.message ?: "") }
                append("$m plain → $c1 ${if (c1 in 200..299) "ok" else errorText(t1).take(200)}\n")
            } else Thread.sleep(700) // stay under the free per-minute limit
            val tool = JSONObject().put("type", "function").put("function", JSONObject().put("name", "finish").put("description", "End the task")
                .put("parameters", JSONObject().put("type", "object").put("properties", JSONObject().put("message", JSONObject().put("type", "string"))).put("required", JSONArray().put("message"))))
            val withTool = JSONObject(plain.toString()).put("max_tokens", 200).put("tools", JSONArray().put(tool)).put("tool_choice", "auto")
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Call finish with the message hi")))
            if (m.contains("gpt-oss")) withTool.put("reasoning_effort", "low")
            val (c2, t2) = runCatching { http("POST", "${def.baseUrl}/chat/completions", key, withTool.toString()) }.getOrElse { -1 to (it.message ?: "") }
            append("$m tools → $c2 ${if (c2 in 200..299) (if (t2.contains("tool_calls")) "ok, called the tool" else "ok but no tool call") else errorText(t2).take(200)}\n")
        }
        // Speed with a real-sized request (a long screen and 30 tools, like one of her steps), for her preferred models.
        if (def.preferred.isNotEmpty()) {
            append("\n### Speed with a real-sized step\n")
            val tools = JSONArray()
            for (i in 0 until 30) tools.put(JSONObject().put("type", "function").put("function", JSONObject().put("name", "tool_$i")
                .put("description", "Does job number $i on the phone when the user asks for it; use only when it fits.")
                .put("parameters", JSONObject().put("type", "object").put("properties", JSONObject().put("text", JSONObject().put("type", "string"))))))
            tools.put(JSONObject().put("type", "function").put("function", JSONObject().put("name", "click").put("description", "Tap an element by id")
                .put("parameters", JSONObject().put("type", "object").put("properties", JSONObject().put("id", JSONObject().put("type", "integer"))).put("required", JSONArray().put("id")))))
            val screen = buildString {
                append("Current app: Settings\n")
                for (i in 0 until 60) append("[$i] Box \"Setting number $i with a longer description of what it does\" {tap} @540,${100 + i * 30}\n")
            }
            val sys = "You control an Android phone for the user. Look at the screen and call one tool. Be quick. ".repeat(25)
            for (m in def.preferred) {
                val times = ArrayList<String>()
                repeat(2) {
                    val body = JSONObject().put("model", m).put("max_tokens", 300).put("temperature", 0.2).put("tools", tools).put("tool_choice", "auto")
                        .put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", sys))
                            .put(JSONObject().put("role", "user").put("content", "Task: open setting number 42.\n$screen")))
                    val t0 = System.currentTimeMillis()
                    val (c, t) = runCatching { http("POST", "${def.baseUrl}/chat/completions", key, body.toString()) }.getOrElse { -1 to (it.message ?: "") }
                    val ms = System.currentTimeMillis() - t0
                    val right = t.contains("\"click\"") && t.contains("42")
                    times.add(if (c in 200..299) "${ms}ms${if (right) " ✓" else " ✗"}" else "error $c")
                    Thread.sleep(1500)
                }
                append("$m: ${times.joinToString(", ")}\n")
            }
            // A plan-sized question, with and without thinking first; and a step without thinking.
            append("\n### A plan, thinking vs. not\n")
            val planAsk = "You plan tasks for an assistant that controls an Android phone. Task: \"Turn on dark mode and set the brightness to 30%\". Installed apps: Settings, Clock, Chrome, Maps, YouTube.\n" +
                "$screen\nReply as JSON: {\"steps\": [\"...\"], \"done_when\": \"...\"}. Reply with the JSON only."
            for (m in def.preferred) for (think in listOf(true, false)) {
                fun ask(withTools: Boolean): String {
                    val body = JSONObject().put("model", m).put("max_tokens", 1024).put("temperature", 0.2)
                    if (!think) body.put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
                    if (withTools) body.put("tools", tools).put("tool_choice", "auto")
                    body.put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", sys))
                        .put(JSONObject().put("role", "user").put("content", if (withTools) "Task: open setting number 42.\n$screen" else planAsk)))
                    val t0 = System.currentTimeMillis()
                    val (c, t) = runCatching { http("POST", "${def.baseUrl}/chat/completions", key, body.toString()) }.getOrElse { -1 to (it.message ?: "") }
                    val ms = System.currentTimeMillis() - t0
                    Thread.sleep(1500)
                    if (c !in 200..299) return "error $c ${errorText(t).take(80)}"
                    val right = if (withTools) t.contains("\"click\"") && t.contains("42") else runCatching { Smarts.content(JSONObject(t).getJSONArray("choices").getJSONObject(0).getJSONObject("message")) }.getOrDefault("").contains("\"steps\"")
                    return "${ms}ms${if (right) " ✓" else " ✗"} (${runCatching { JSONObject(t).getJSONObject("usage").optInt("completion_tokens") }.getOrDefault(0)} tokens)"
                }
                append("$m ${if (think) "thinking" else "no thinking"}: plan ${ask(false)} · step ${ask(true)}\n")
            }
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
        val out = JSONObject().put("role", "assistant").put("content", Smarts.content(msg))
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

    /**
     * NVIDIA's quick models, measured on the test phone (Dec 2026): a plan in 0.8s, where the big one thought for
     * 14s and ran out of room. For plans, checks, and as the second runner when the big one is slow.
     */
    val QUICK = listOf("nvidia/nemotron-3.5-lightning-30b-a3b", "poolside/laguna-xs-2.1")
    private fun quick(def: ProviderDef): String? =
        if (def.id != "nvidia") null else QUICK.firstOrNull { (modelDown["${def.id}/$it"] ?: 0L) < System.currentTimeMillis() }

    /** One step with tools. Returns the assistant message. Blocking. [fast]: with a quick model, if the service has one. */
    fun chat(ctx: Context?, def: ProviderDef, key: String, messages: JSONArray, tools: JSONArray, fast: Boolean = false): JSONObject {
        var tries = 0
        while (true) {
            tries++
            val model = (if (fast) quick(def) else null) ?: model(ctx, def, key)
            val body = JSONObject().put("model", model).put("messages", messages).put("tools", tools)
                .put("tool_choice", "auto").put("temperature", 0.2).put("max_tokens", 1024)
            if (model.contains("gpt-oss")) body.put("reasoning_effort", "low")
            val (code, text) = http("POST", "${def.baseUrl}/chat/completions", key, body.toString())
            if (code in 200..299) {
                val msg = JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
                return clean(msg)
            }
            // Say what really went wrong (in Activity), so a broken service isn't just "used up".
            runCatching { ActivityLog.log("warn", "${def.name} · ${model.substringAfterLast('/')}: error $code ${errorText(text).take(160)}") }
            // This model hit its own limit: the service may have others with their own.
            if (code == 429 && tries < 8) { modelOut(def, model, 15 * 60_000); continue }
            // The model was retired or renamed: skip it, and ask for the list again next time.
            if ((code == 404 || code == 410 || text.contains("model", true) && code == 400 && text.contains("not", true)) && tries < 8) {
                modelOut(def, model, GONE); chosen.remove(def.id); continue
            }
            // That one model is broken right now on the service's side: use another for an hour.
            if (code in 400..599 && text.contains("DEGRADED", true) && tries < 8) { modelOut(def, model, 3_600_000); continue }
            if (code == 400 && text.contains("tool", true) && tries < 3) continue // fumbled a tool call: ask again
            // A hiccup on the service's side for this model (seen: NVIDIA 503 "content safety screening is temporarily
            // unavailable"): another model there usually still works, so don't give up on the whole service.
            if (code in 500..504 && tries < 4) { modelOut(def, model, 10 * 60_000); continue }
            fail(def, code, text)
        }
    }

    /** A single question without tools (plans, checks, check-up). Blocking. */
    fun complete(ctx: Context?, def: ProviderDef, key: String, prompt: String): String {
        var tries = 0
        while (true) {
            tries++
            val model = quick(def) ?: model(ctx, def, key)
            val body = JSONObject().put("model", model)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                .put("temperature", 0.3).put("max_tokens", 1024)
            // Short answers (a plan, a check) without a long think first: that's what made her planner miss its time limit.
            val quiet = def.id == "nvidia" && (model.contains("nemotron") || model.contains("qwen")) && model !in noQuiet
            if (quiet) body.put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
            if (model.contains("gpt-oss")) body.put("reasoning_effort", "low")
            val (code, text) = http("POST", "${def.baseUrl}/chat/completions", key, body.toString())
            if (code in 200..299) {
                val out = JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message").let { Smarts.content(it) }
                // Some models put the thinking in the answer itself.
                return out.substringAfterLast("</think>").trim()
            }
            if (code == 400 && quiet && tries < 4) { noQuiet.add(model); continue } // this model doesn't know that switch
            if (code == 429 && tries < 4) { modelOut(def, model, 15 * 60_000); continue }
            if ((code == 404 || code == 410) && tries < 4) { modelOut(def, model, GONE); continue }
            if (code in 500..504 && tries < 3) { modelOut(def, model, 10 * 60_000); continue }
            fail(def, code, text)
        }
    }
    /** Models that refuse the "don't think first" switch. */
    private val noQuiet: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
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
        return Turn(calls, Smarts.content(msg).trim())
    }

    override fun nudge(text: String) {
        messages.put(JSONObject().put("role", "user").put("content", text))
    }

    override fun addResults(results: List<Pair<Call, String>>, screen: String, image: String?) {
        if (screenAt >= 0) messages.getJSONObject(screenAt).put("content", "$withoutScreen\n(old screen removed)")
        if (results.any { it.first.id == Smarts.WRITTEN }) { screenAt = messages.length(); withoutScreen = results.joinToString("\n") { it.first.name + ": " + it.second }; nudge(Smarts.told(results, screen)); return }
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
