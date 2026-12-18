package com.avenor.nova

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Minimal Gemini REST client (no SDK, so the app stays tiny). */
object Gemini {

    /** Sends the conversation and returns the model's reply content (role "model"). Blocking: call off the main thread. */
    fun generate(
        apiKey: String,
        model: String,
        system: String,
        contents: JSONArray,
        tools: JSONArray,
    ): JSONObject {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", tools)))
            .toString()

        var attempt = 0
        while (true) {
            attempt++
            val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 20_000
                conn.readTimeout = 90_000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("x-goog-api-key", apiKey)
                conn.outputStream.use { it.write(body.toByteArray()) }

                val code = conn.responseCode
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

                // Busy / rate limited: wait and retry a couple of times.
                if ((code == 429 || code >= 500) && attempt < 3) {
                    Thread.sleep(4_000L * attempt)
                    continue
                }
                val msg = runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrNull() ?: text.take(300)
                throw Exception(
                    when (code) {
                        400 -> if (msg.contains("API key", true)) "Your Gemini key isn't valid. Check it in Settings." else "Gemini: $msg"
                        403 -> "Your Gemini key was refused. Check it in Settings."
                        404 -> "Model \"$model\" not found. Change it in Settings."
                        429 -> "Gemini free limit reached. Wait a minute and try again."
                        else -> "Gemini error $code: $msg"
                    }
                )
            } finally {
                conn.disconnect()
            }
        }
    }
}
