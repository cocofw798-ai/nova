package com.avenor.nova

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class ChatMsg(val fromUser: Boolean, val text: String)

/** The "brain" loop: look at the screen → ask Gemini → do the action → repeat. */
object Agent {

    val messages = mutableStateListOf(
        ChatMsg(false, "Hi, I'm Nova. Tell me what to do on your phone, like \"open YouTube and search lo-fi music\" or \"turn on Wi-Fi\".")
    )
    val running = mutableStateOf(false)
    val status = mutableStateOf("")
    val serviceOn = mutableStateOf(false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private const val MAX_STEPS = 30

    private val SYSTEM = """
        You are Nova, an AI assistant that operates the user's Android phone for them.
        You see the screen as a list of elements: [id] Type "text" (description) {abilities} @x,y.
        Use the tools to act. After your actions you get the updated screen, so check that each step worked.

        Rules:
        - Be fast. When one action finishes the task (a skill like flashlight, set_alarm, volume…),
          call that action AND finish in the same reply, so the user doesn't wait for another round.
        - Never turn off mobile data, Wi-Fi or airplane mode unless asked: you need internet to work.
          If asked to, warn in your finish message that you'll be offline until it's back on.
        - Mobile data, Wi-Fi, Bluetooth etc. are toggled via press(quick_settings) then tapping the tile.
        - Use the shortcut skills (set_alarm, whatsapp_message, navigate, flashlight, volume…) whenever they fit:
          they are faster than tapping through apps. After a draft is opened, tap its send button only if the user asked to send.
        - When the user tells you something worth keeping (a name, number, preference), save it with remember.
        - Use look_at_screen when the element list isn't enough (photos, maps, games, unlabeled buttons).
        - To start a task in an app, use open_app rather than hunting for icons.
        - Prefer click/type_text with element ids; use tap/swipe with coordinates only if needed.
        - To type into a field, use type_text with its id. Set submit=true to press enter/search.
        - If something is loading, use wait. If you're stuck, try back or scroll.
        - When the task is complete, impossible, or you need information from the user, call finish
          with a short, friendly message for the user. If the user only asked a question, answer it with finish.
        - Before anything that sends money, buys something, deletes data or posts publicly,
          call finish and ask the user to confirm, unless they clearly already told you to do it.
        - Never type passwords or payment card details; ask the user to do it.
        - Keep finish messages short. Reply in the user's language.
    """.trimIndent()

    private val TOOLS: JSONArray by lazy {
        fun prop(type: String, desc: String) = JSONObject().put("type", type).put("description", desc)
        fun fn(name: String, desc: String, props: Map<String, JSONObject> = emptyMap(), required: List<String> = emptyList()): JSONObject {
            val f = JSONObject().put("name", name).put("description", desc)
            if (props.isNotEmpty()) {
                val p = JSONObject(); props.forEach { (k, v) -> p.put(k, v) }
                f.put("parameters", JSONObject().put("type", "OBJECT").put("properties", p).put("required", JSONArray(required)))
            }
            return f
        }
        JSONArray()
            .put(fn("open_app", "Open an installed app by its name.", mapOf("name" to prop("STRING", "App name, e.g. WhatsApp")), listOf("name")))
            .put(fn("click", "Tap an element on screen.", mapOf("id" to prop("INTEGER", "Element id")), listOf("id")))
            .put(fn("long_click", "Press and hold an element.", mapOf("id" to prop("INTEGER", "Element id")), listOf("id")))
            .put(fn("type_text", "Replace the text in an input field.", mapOf(
                "id" to prop("INTEGER", "Id of the input field"),
                "text" to prop("STRING", "Text to type"),
                "submit" to prop("BOOLEAN", "Press enter/search afterwards"),
            ), listOf("id", "text")))
            .put(fn("scroll", "Scroll the screen or a list.", mapOf(
                "direction" to prop("STRING", "up or down"),
                "id" to prop("INTEGER", "Optional id of the list to scroll"),
            ), listOf("direction")))
            .put(fn("tap", "Tap screen coordinates.", mapOf("x" to prop("NUMBER", "x"), "y" to prop("NUMBER", "y")), listOf("x", "y")))
            .put(fn("swipe", "Swipe from one point to another.", mapOf(
                "x1" to prop("NUMBER", "start x"), "y1" to prop("NUMBER", "start y"),
                "x2" to prop("NUMBER", "end x"), "y2" to prop("NUMBER", "end y"),
            ), listOf("x1", "y1", "x2", "y2")))
            .put(fn("press", "Press a system key.", mapOf(
                "key" to prop("STRING", "back, home, recents, notifications, quick_settings or enter")
            ), listOf("key")))
            .put(fn("wait", "Wait for the screen to load.", mapOf("seconds" to prop("NUMBER", "1 to 10")), listOf("seconds")))
            .put(fn("look_at_screen", "Take a screenshot and look at it (for images, maps, games or unlabeled buttons)."))
            .apply { Skills.declarations.forEach { put(it) } }
            .put(fn("finish", "End the task and tell the user something.", mapOf("message" to prop("STRING", "Message for the user")), listOf("message")))
    }

    fun stop() {
        job?.cancel()
    }

    fun run(prompt: String, apiKey: String, model: String) {
        if (running.value || prompt.isBlank()) return
        val history = messages.takeLast(6)
        messages.add(ChatMsg(true, prompt))

        val svc = AgentService.instance
        if (svc == null) {
            messages.add(ChatMsg(false, "I can't control the phone yet. Tap \"Turn on\" above to give Nova accessibility access."))
            return
        }
        // Simple commands run instantly on the phone, no AI needed.
        QuickCommands.tryHandle(svc, prompt)?.let {
            messages.add(ChatMsg(false, "⚡ $it"))
            return
        }
        if (apiKey.isBlank()) {
            messages.add(ChatMsg(false, "Add your free Gemini API key in Settings (⚙) first."))
            return
        }

        running.value = true
        job = scope.launch {
            try {
                loop(svc, prompt, history, apiKey, model)
            } catch (e: CancellationException) {
                messages.add(ChatMsg(false, "Stopped."))
            } catch (e: Exception) {
                messages.add(ChatMsg(false, "⚠ ${e.message ?: "Something went wrong."}"))
            } finally {
                running.value = false
                status.value = ""
                AgentService.instance?.hideOverlay()
            }
        }
    }

    private suspend fun loop(svc: AgentService, prompt: String, history: List<ChatMsg>, apiKey: String, model: String) {
        val contents = JSONArray()
        val first = buildString {
            append("Task: ").append(prompt).append("\n\n")
            if (history.size > 1) {
                append("Earlier chat (for context):\n")
                history.forEach { append(if (it.fromUser) "User: " else "Nova: ").append(it.text.take(300)).append('\n') }
                append('\n')
            }
            val facts = Memory.all(svc)
            if (facts.isNotEmpty()) append("What you know about the user:\n- ").append(facts.joinToString("\n- ")).append("\n\n")
            append("Installed apps: ").append(svc.appList()).append("\n\n")
            append("Screen:\n").append(svc.readScreen())
        }
        contents.put(userText(first))

        for (step in 1..MAX_STEPS) {
            setStatus(svc, "thinking…")
            val reply = withContext(Dispatchers.IO) { Gemini.generate(apiKey, model, SYSTEM, contents, TOOLS) }
            contents.put(reply)

            val parts = reply.optJSONArray("parts") ?: JSONArray()
            val calls = ArrayList<JSONObject>()
            val said = StringBuilder()
            for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                p.optJSONObject("functionCall")?.let { calls.add(it) }
                if (p.has("text") && !p.optBoolean("thought")) said.append(p.getString("text"))
            }

            if (calls.isEmpty()) {
                messages.add(ChatMsg(false, said.toString().trim().ifEmpty { "Done." }))
                return
            }

            val responses = JSONArray()
            val images = ArrayList<String>()
            var finishMsg: String? = null
            for (call in calls) {
                val name = call.optString("name")
                val args = call.optJSONObject("args") ?: JSONObject()
                val result = if (name == "finish") {
                    finishMsg = args.optString("message").ifBlank { "Done." }
                    "ok"
                } else if (name == "look_at_screen") {
                    setStatus(svc, "looking")
                    svc.hideOverlay()
                    delay(150)
                    val img = svc.screenshotJpeg()
                    if (img != null) { images.add(img); "Screenshot attached." } else "Screenshots need Android 11+ or failed."
                } else {
                    setStatus(svc, describe(name, args))
                    val r = execute(svc, name, args)
                    delay(400)
                    r
                }
                responses.put(JSONObject().put("functionResponse", JSONObject().apply {
                    put("name", name)
                    if (call.has("id")) put("id", call.get("id"))
                    put("response", JSONObject().put("result", result))
                }))
            }

            if (finishMsg != null) {
                messages.add(ChatMsg(false, finishMsg!!))
                return
            }

            delay(900) // let the screen settle
            forgetOldScreens(contents)
            responses.getJSONObject(responses.length() - 1)
                .getJSONObject("functionResponse").getJSONObject("response")
                .put("screen", svc.readScreen())
            images.forEach { b64 ->
                responses.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64)))
            }
            contents.put(JSONObject().put("role", "user").put("parts", responses))
        }
        messages.add(ChatMsg(false, "I used my $MAX_STEPS steps without finishing. Say \"keep going\" and I'll continue."))
    }

    private suspend fun execute(svc: AgentService, name: String, a: JSONObject): String = when (name) {
        "open_app" -> svc.openApp(a.optString("name"))
        "click" -> svc.click(a.optInt("id", -1))
        "long_click" -> svc.click(a.optInt("id", -1), long = true)
        "type_text" -> svc.type(if (a.has("id")) a.optInt("id") else null, a.optString("text"), a.optBoolean("submit"))
        "scroll" -> svc.scroll(if (a.has("id")) a.optInt("id") else null, a.optString("direction", "down"))
        "tap" -> svc.tap(a.optDouble("x").toFloat(), a.optDouble("y").toFloat())
        "swipe" -> svc.swipe(a.optDouble("x1").toFloat(), a.optDouble("y1").toFloat(), a.optDouble("x2").toFloat(), a.optDouble("y2").toFloat())
        "press" -> svc.press(a.optString("key"))
        in Skills.declarations.map { it.getString("name") } -> Skills.run(svc, name, a)
        "wait" -> { delay((a.optDouble("seconds", 2.0).coerceIn(1.0, 10.0) * 1000).toLong()); "Waited." }
        else -> "Unknown tool $name."
    }

    private fun describe(name: String, a: JSONObject) = when (name) {
        "open_app" -> "opening ${a.optString("name")}"
        "type_text" -> "typing"
        "scroll" -> "scrolling"
        "wait" -> "waiting"
        "set_alarm" -> "setting an alarm"
        "remember" -> "remembering"
        "navigate" -> "starting directions"
        "press" -> "pressing ${a.optString("key")}"
        else -> "tapping"
    }

    private fun setStatus(svc: AgentService, s: String) {
        status.value = s
        svc.showOverlay(s)
    }

    private fun userText(t: String) =
        JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", t)))

    /** Old screen dumps are replaced so we don't waste tokens (and free quota). */
    private fun forgetOldScreens(contents: JSONArray) {
        for (i in 0 until contents.length()) {
            val parts = contents.getJSONObject(i).optJSONArray("parts") ?: continue
            for (j in 0 until parts.length()) {
                if (parts.getJSONObject(j).has("inlineData")) {
                    parts.put(j, JSONObject().put("text", "(old screenshot removed)"))
                    continue
                }
                val resp = parts.getJSONObject(j).optJSONObject("functionResponse")?.optJSONObject("response") ?: continue
                if (resp.has("screen")) resp.put("screen", "(old screen removed)")
            }
        }
    }
}
