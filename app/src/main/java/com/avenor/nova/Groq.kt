package com.avenor.nova

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Minimal Groq client (OpenAI-style chat completions with tool calling). */
object Groq {

    const val AUTO = "auto"

    /**
     * With "auto", these are tried in order until one works. The free tier
     * limits tokens per minute, so models with roomy limits come first.
     */
    private val AUTO_MODELS = listOf(
        // Checked December 2026: Llama 3.3 70B, Llama 4 Scout and Qwen3 32B were retired for free keys.
        // Each model has its own free limit, so when one is used up she moves to the other.
        "openai/gpt-oss-120b",
        "openai/gpt-oss-20b",
    )
    @Volatile private var autoIndex = 0

    fun currentModel(setting: String) = if (setting.isBlank() || setting == AUTO) AUTO_MODELS[autoIndex] else setting

    /** Returns the assistant message. Blocking: call off the main thread. */
    fun chat(apiKey: String, modelSetting: String, messages: JSONArray, tools: JSONArray): JSONObject {
        var attempt = 0
        while (true) {
            attempt++
            val model = currentModel(modelSetting)
            val body = JSONObject()
                .put("model", model)
                .put("messages", messages)
                .put("tools", tools)
                .put("tool_choice", "auto")
                .put("temperature", 0.2)
                .put("max_completion_tokens", 1024)
            if (model.startsWith("openai/gpt-oss")) body.put("reasoning_effort", "low")

            val conn = URL("https://api.groq.com/openai/v1/chat/completions").openConnection() as HttpURLConnection
            var keep = false
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 10_000
                conn.readTimeout = 30_000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("Authorization", "Bearer $apiKey")
                try {
                    conn.outputStream.use { it.write(body.toString().toByteArray()) }
                } catch (e: java.io.IOException) {
                    throw Exception("No internet connection. Check Wi-Fi or mobile data.")
                }
                val code = try {
                    conn.responseCode
                } catch (e: java.net.SocketTimeoutException) {
                    throw ProviderDown("Groq took too long to answer.")
                } catch (e: java.io.IOException) {
                    throw Exception("No internet connection. Check Wi-Fi or mobile data.")
                }
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() } ?: ""

                if (code in 200..299) {
                    val msg = JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
                    msg.remove("reasoning")
                    msg.remove("executed_tools")
                    keep = true
                    return msg
                }

                val err = runCatching { JSONObject(text).getJSONObject("error") }.getOrNull()
                val errMsg = err?.optString("message") ?: text.take(300)
                val errCode = err?.optString("code") ?: ""

                // The model fumbled a tool call: just ask again.
                if (code == 400 && errCode == "tool_use_failed" && attempt < 3) continue

                // Model retired or unknown: in auto mode, move on to the next one.
                if ((code == 404 || errCode.contains("decommissioned") || errCode == "model_not_found") &&
                    (modelSetting.isBlank() || modelSetting == AUTO) && autoIndex < AUTO_MODELS.size - 1
                ) {
                    autoIndex++
                    attempt = 0
                    continue
                }
                // On auto, a used-up model doesn't mean Groq is: try its other model once.
                if (code == 429 && (modelSetting.isBlank() || modelSetting == AUTO) && attempt <= AUTO_MODELS.size - 1) {
                    autoIndex = (autoIndex + 1) % AUTO_MODELS.size
                    continue
                }
                when {
                    code == 401 -> throw Exception("Your Groq key isn't valid. Check it in Settings.")
                    code == 429 || code == 413 -> throw ProviderDown("Groq free limit reached for now.")
                    code >= 500 -> throw ProviderDown("Groq is busy right now.")
                    code == 404 -> throw Exception("Groq model \"$model\" isn't available. Set the Groq model to auto in Settings.")
                    else -> throw Exception("Groq: $errMsg")
                }
            } finally {
                if (!keep) conn.disconnect() // a good answer keeps the connection open for the next step
            }
        }
    }

    /** A single plain request (no tools), optionally asking for JSON. Blocking. */
    fun complete(apiKey: String, modelSetting: String, prompt: String, json: Boolean = false): String {
        var attempt = 0
        while (true) {
            attempt++
            val model = currentModel(modelSetting)
            val body = JSONObject()
                .put("model", model)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                .put("temperature", 0.3)
                .put("max_completion_tokens", 1024)
            // Without this it could think away its whole answer (found on the test phone: plans that never came).
            if (model.startsWith("openai/gpt-oss")) body.put("reasoning_effort", "low")
            if (json) body.put("response_format", JSONObject().put("type", "json_object"))
            val conn = URL("https://api.groq.com/openai/v1/chat/completions").openConnection() as HttpURLConnection
            var keep = false
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 10_000
                conn.readTimeout = 40_000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("Authorization", "Bearer $apiKey")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                // One model used up: Groq's other one has its own limit.
                if (code == 429 && (modelSetting.isBlank() || modelSetting == AUTO) && attempt < AUTO_MODELS.size) { autoIndex = (autoIndex + 1) % AUTO_MODELS.size; continue }
                if (code !in 200..299) throw ProviderDown(if (code == 429) "Groq free limit reached for now." else "Groq error $code")
                keep = true
                return JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message").let { Smarts.content(it) }
            } finally {
                if (!keep) conn.disconnect()
            }
        }
    }

    /** Converts our Gemini-style tool declarations to Groq/OpenAI format. */
    fun toolsFrom(declarations: JSONArray): JSONArray {
        fun lower(o: Any?): Any? = when (o) {
            is JSONObject -> JSONObject().also { out ->
                o.keys().forEach { k ->
                    val v = o.get(k)
                    out.put(k, if (k == "type" && v is String) v.lowercase() else lower(v))
                }
            }
            is JSONArray -> JSONArray().also { out -> for (i in 0 until o.length()) out.put(lower(o.get(i))) }
            else -> o
        }
        val out = JSONArray()
        for (i in 0 until declarations.length()) {
            val d = declarations.getJSONObject(i)
            val params = (d.optJSONObject("parameters")?.let { lower(it) as JSONObject })
                ?: JSONObject().put("type", "object").put("properties", JSONObject())
            out.put(
                JSONObject().put("type", "function").put(
                    "function",
                    JSONObject().put("name", d.getString("name")).put("description", d.getString("description")).put("parameters", params),
                )
            )
        }
        return out
    }
}
