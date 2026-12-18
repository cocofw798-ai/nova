package com.avenor.nova

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** An AI service is busy, rate-limited or out of free quota: worth switching to the other one. */
class ProviderDown(msg: String) : Exception(msg)

/** Minimal Gemini REST client (no SDK, so the app stays tiny). */
object Gemini {

    /**
     * Thinking makes Gemini slow. We ask for as little as possible; different
     * model versions accept different settings, so fall back until one works.
     */
    private val THINKING = listOf(
        JSONObject().put("thinkingLevel", "minimal"),
        JSONObject().put("thinkingLevel", "low"),
        JSONObject().put("thinkingBudget", 0),
        null,
    )
    private val thinkingMode = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /**
     * Sends the conversation and returns the model's reply content (role "model").
     * Blocking: call off the main thread.
     */
    fun generate(
        apiKey: String,
        model: String,
        system: String?,
        contents: JSONArray,
        tools: JSONArray? = null,
        config: JSONObject? = null,
        retries: Int = 3,
        rawTools: JSONArray? = null,
    ): JSONObject {
        fun body(): String {
            val b = JSONObject().put("contents", contents)
            if (system != null) b.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            if (tools != null) b.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", tools)))
            if (rawTools != null) b.put("tools", rawTools)
            val gen = config?.let { JSONObject(it.toString()) } ?: JSONObject()
            THINKING[thinkingMode[model] ?: 0]?.let { gen.put("thinkingConfig", it) }
            if (gen.length() > 0) b.put("generationConfig", gen)
            return b.toString()
        }

        var attempt = 0
        while (true) {
            attempt++
            val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 15_000
                conn.readTimeout = 60_000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("x-goog-api-key", apiKey)
                try {
                    conn.outputStream.use { it.write(body().toByteArray()) }
                } catch (e: java.io.IOException) {
                    throw Exception("No internet connection. Check Wi-Fi or mobile data.")
                }

                val code = try {
                    conn.responseCode
                } catch (e: java.net.SocketTimeoutException) {
                    if (attempt < retries) continue
                    throw ProviderDown("Gemini took too long to answer.")
                } catch (e: java.io.IOException) {
                    throw Exception("No internet connection. Check Wi-Fi or mobile data.")
                }
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() } ?: ""

                if (code in 200..299) {
                    val json = JSONObject(text)
                    val cand = json.optJSONArray("candidates")?.optJSONObject(0)
                        ?: throw Exception("Gemini gave no answer (${json.optJSONObject("promptFeedback")?.optString("blockReason") ?: "unknown reason"})")
                    val content = cand.optJSONObject("content")
                        ?: throw Exception("Gemini stopped: ${cand.optString("finishReason")}")
                    if (!content.has("role")) content.put("role", "model")
                    if (!content.has("parts")) content.put("parts", JSONArray())
                    return content
                }

                // This model doesn't accept our thinking setting: try the next one.
                val mode = thinkingMode[model] ?: 0
                if (code == 400 && mode < THINKING.size - 1 && text.contains("think", ignoreCase = true)) {
                    thinkingMode[model] = mode + 1
                    attempt--
                    continue
                }

                // Busy / rate limited: wait and retry.
                if ((code == 429 || code >= 500) && attempt < retries) {
                    Thread.sleep(3_000L * attempt)
                    continue
                }
                val msg = runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrNull() ?: text.take(300)
                when {
                    code == 429 -> throw ProviderDown("Gemini free limit reached. Wait a minute and try again.")
                    code >= 500 -> throw ProviderDown("Gemini is busy right now.")
                }
                throw Exception(
                    when (code) {
                        400 -> if (msg.contains("API key", true)) "Your Gemini key isn't valid. Check it in Settings." else "Gemini: $msg"
                        403 -> "Your Gemini key was refused. Check it in Settings."
                        404 -> "Gemini model \"$model\" not found. Change it in Settings."
                        else -> "Gemini error $code: $msg"
                    }
                )
            } finally {
                conn.disconnect()
            }
        }
    }

    /** Answers a question using Google Search, for live info. */
    fun lookUp(apiKey: String, model: String, question: String): String {
        val today = java.text.SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", java.util.Locale.US).format(java.util.Date())
        val prompt = "Now is $today. Search the web and answer briefly (1-3 sentences, include key numbers): $question"
        val contents = JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt))))
        val reply = generate(apiKey, model, null, contents, rawTools = JSONArray().put(JSONObject().put("google_search", JSONObject())))
        val out = StringBuilder()
        val rp = reply.getJSONArray("parts")
        for (i in 0 until rp.length()) {
            val p = rp.getJSONObject(i)
            if (p.has("text") && !p.optBoolean("thought")) out.append(p.getString("text"))
        }
        return out.toString().trim().ifEmpty { "No answer found." }
    }

    /** Plain text answer to a single prompt (optionally with an image). */
    fun ask(apiKey: String, model: String, prompt: String, jpegBase64: String? = null, config: JSONObject? = null): String {
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (jpegBase64 != null) parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", jpegBase64)))
        val reply = generate(apiKey, model, null, JSONArray().put(JSONObject().put("role", "user").put("parts", parts)), config = config)
        val out = StringBuilder()
        val rp = reply.getJSONArray("parts")
        for (i in 0 until rp.length()) {
            val p = rp.getJSONObject(i)
            if (p.has("text") && !p.optBoolean("thought")) out.append(p.getString("text"))
        }
        return out.toString().trim()
    }
}
