package com.avenor.nova

import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.selects.select
import org.json.JSONArray
import org.json.JSONObject

data class ChatMsg(val fromUser: Boolean, val text: String, val id: Long = System.nanoTime())

/** What Nova is doing right now; the background reacts to it. */
enum class Mood { Idle, Listening, Thinking, Acting, Speaking }

/** Keys and models from Settings. */
data class AiConfig(
    val groqKey: String, val groqModel: String, val geminiKey: String, val geminiModel: String,
    /** Backup brains (see [Providers]): provider id → key. */
    val extra: Map<String, String> = emptyMap(),
) {
    /** Every AI she can drive with, fastest first: Groq, the backups, then Gemini. */
    val drivers: List<String> get() = buildList {
        if (groqKey.isNotBlank()) add("groq")
        Providers.ALL.forEach { if (extra[it.id].orEmpty().isNotBlank()) add(it.id) }
        if (geminiKey.isNotBlank()) add("gemini")
    }
}

const val GEMINI_SMART = "gemini-flash-latest"

/**
 * The loop: look at the screen → ask the AI → do the action → repeat.
 * Groq (fast) drives when it has a key; Gemini is its eyes and expert, and
 * takes over if Groq runs out of free quota (and the other way round).
 */
object Agent {

    val messages = mutableStateListOf<ChatMsg>()
    val mood = mutableStateOf(Mood.Idle)
    /** 0..1: voice loudness while listening / speaking. */
    val level = mutableFloatStateOf(0f)
    /** "always", "voice" (only when you talked to Nova) or "never". */
    @Volatile var speakMode = "voice"
    private var spokenRequest = false

    private var appCtx: android.content.Context? = null

    /** Loads the saved conversation once. */
    fun init(ctx: android.content.Context) {
        if (appCtx != null) return
        appCtx = ctx.applicationContext
        com.avenor.nova.ui.Worlds.init(ctx); com.avenor.nova.ui.Glass.init(ctx)
        if (messages.isEmpty()) messages.addAll(ChatStore.load(ctx))
        ActivityLog.init(ctx)
        Diary.init(ctx)
        Router.init(ctx)
        Growth.init(ctx)
        Room.init(ctx)
        Soul.init(ctx)
        // One-time clean-up: skills learned with the old, broken scroll (it could swipe sideways) are wrong.
        val p = ctx.getSharedPreferences("nova", android.content.Context.MODE_PRIVATE)
        if (!p.getBoolean("fix_scroll_recipes", false)) {
            p.edit().putBoolean("fix_scroll_recipes", true).apply()
            Procedures.all(ctx).filter { r -> r.steps.any { it.startsWith("scroll") } }.forEach { Procedures.delete(ctx, it) }
        }
        // And what she learned while Power saving was in the way: she'd turn it off every time.
        if (!p.getBoolean("fix_side_recipes", false)) {
            p.edit().putBoolean("fix_side_recipes", true).apply()
            Procedures.all(ctx).filter { Smarts.sideSteps(it.task, it.steps) }.forEach { Procedures.delete(ctx, it) }
        }
    }

    /** Runs work off the main thread / back on it (used by the diary). */
    fun background(block: () -> Unit) { scope.launch(Dispatchers.IO) { block() } }
    fun onMain(block: () -> Unit) { android.os.Handler(android.os.Looper.getMainLooper()).post(block) }

    @Volatile private var lastCfg: AiConfig? = null

    /** The user tapped 👍 / 👎 / 🐢 under her reply. */
    fun rateFromUi(rating: Int, words: String) {
        val cfg = lastCfg ?: return
        messages.add(ChatMsg(true, words))
        persist()
        Diary.rate(cfg, rating, words)
        if (rating < 0) distrust(lastTask)
        reply(Diary.answerTo(rating))
    }

    /** A bad rating or a correction: forget the learned shortcut for that task so she really rethinks it. */
    private fun distrust(task: String) {
        val c = appCtx ?: return
        if (task.isBlank()) return
        Mishaps.note(c, task, lastSteps, "The user said it was wrong")
        val n = Procedures.forget(c, task)
        if (n > 0) ActivityLog.log("warn", "Forgot the learned steps for \"$task\" (they were wrong)")
    }

    private fun persist() {
        appCtx?.let { ChatStore.save(it, messages.toList()) }
    }

    /** She's doing a test on your phone (see [OwnTest]). */
    @Volatile internal var testing = false
    /** While she practises on your phone ([OwnTest.practise]): the way she just did it. Only kept when the phone says it worked. */
    @Volatile internal var triedWay: Pair<String, List<String>>? = null
    /** Takes the messages of a test out of your chat again. */
    internal fun dropFrom(n: Int) { while (messages.size > n) messages.removeAt(messages.size - 1); persist() }

    fun clearChat() {
        messages.clear()
        persist()
    }

    /** Id of Nova's newest reply, which types itself out on screen. */
    val freshId = mutableStateOf<Long?>(null)
    /** Where the current task starts in the activity log (for the live steps in chat). */
    val taskLogStart = mutableStateOf(0)

    /** Nova speaks first (place reminders, nudges): adds her message to the chat from any thread. */
    fun say(text: String) = say(text) {}
    fun say(text: String, then: (Long) -> Unit) = onMain {
        val m = ChatMsg(false, text)
        then(m.id)
        freshId.value = m.id
        messages.add(m)
        persist()
    }

    /** Set for a routine that ran on its own: the answer also comes as a notification with this title. */
    @Volatile internal var announceAs: String? = null

    private fun reply(text0: String) {
        val text = appCtx?.let { c -> runCatching { PhoneData.notYou(c, text0) }.getOrNull() } ?: text0
        announceAs?.let { t -> announceAs = null; appCtx?.let { c -> runCatching { Nudges.notify(c, t, text.removePrefix("⚡ ")) } } }
        // "Step 3: The bridge is 802 metres long": the step number is her own bookkeeping.
        val m = ChatMsg(false, text.replace(Regex("^Step \\d+:\\s+(?=\\S)"), "").replace(Regex("(?<=\\S)\\s*Your plan: \\d+/\\d+ steps (?:completed|done)\\.?"), ""))
        freshId.value = m.id
        messages.add(m)
        persist()
        if (testing) return
        if (speakMode == "always" || (speakMode == "voice" && spokenRequest) || keepTalking) {
            listenAfterSpeaking = keepTalking && !text.startsWith("Stopped")
            Speaker.say(text)
        }
    }
    val running = mutableStateOf(false)
    val status = mutableStateOf("")
    /** Her plan for the task she's doing, live, and the step she's on (for the home screen). */
    val planSteps = mutableStateOf<List<String>>(emptyList())
    val planAt = androidx.compose.runtime.mutableIntStateOf(0)
    /** When the current task started, and what it is. */
    val taskStarted = androidx.compose.runtime.mutableLongStateOf(0L)
    val taskNow = mutableStateOf("")
    /** How the last task ended: worked or not, and when (her face shows it for a few seconds). */
    val outcome = mutableStateOf<Pair<Boolean, Long>?>(null)
    val serviceOn = mutableStateOf(false)

    /** What the last task did, step by step (for learning app tips). */
    @Volatile private var lastSteps: List<String> = emptyList()
    @Volatile private var lastTask = ""
    /** What her AI really did in the last job: that's what her own brain learns from. */
    private val acts = java.util.concurrent.CopyOnWriteArrayList<Triple<String, JSONObject, String>>()
    /** The page from her notebook this job goes on from. */
    @Volatile private var carried: Notebook.Page? = null
    @Volatile private var lastAt = 0L
    private val CORRECTION = Regex("(?i)^\\s*(no+|nope|wrong|not that|not this|that'?s not|that is not|thats not|wrong one|the other one|i said|i meant|try again|you did it wrong|that'?s wrong)\\b|not what i (asked|wanted|meant)")
    private val FAILED = Regex("^(No |Nothing|Couldn'?t|Can'?t|Failed|Unknown)")

    @Volatile private var keepTalking = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    /** How long she waits for her plan before starting without it. */
    private const val PLAN_WAIT = 4_000L
    /** She already says herself that it isn't certain, or didn't work. */
    private val DOUBTS = Regex("(?i)\\b(not (?:completely |entirely )?sure|couldn['’]?t|could not|can['’]?t|cannot|didn['’]?t|wasn['’]?t able|unable|I think|not finished|stuck|sold out|isn['’]?t|sign in)\\b")

    /** Which free AI is out of quota / busy, and until when. Shared across tasks so the next one starts on the working AI. */
    private val downUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** A wrong key stays "down" for half an hour; busy / out of free use for a minute. */
    private fun markDown(p: String, why: String? = null) {
        downUntil[p] = System.currentTimeMillis() + if (why?.contains("key") == true) 30 * 60_000 else 60_000
    }

    /**
     * Background thinking (memory, lessons, diary, smart replies) through the same scorecard as everything
     * else, so it spreads over all her AIs instead of quietly using up Groq. Blocking: call off the main thread.
     * [first]: these before the others, for the few things a day where how she says it matters more than how fast.
     */
    fun askText(cfg: AiConfig, prompt: String, json: Boolean = true, first: List<String> = emptyList()): String? {
        if (offline) return null
        val ranked = Router.rank(cfg.drivers, ::isUp) { downUntil[it] ?: 0L }
        for (p in first.filter { it in ranked && isUp(it) } + ranked.filter { it !in first || !isUp(it) }) {
            val t0 = System.currentTimeMillis()
            try {
                val r = when (p) {
                    "gemini" -> Gemini.ask(cfg.geminiKey, cfg.geminiModel, prompt, config = if (json) JSONObject().put("responseMimeType", "application/json") else null)
                    "groq" -> Groq.complete(cfg.groqKey, cfg.groqModel, prompt, json = json)
                    else -> Providers.complete(appCtx, Providers.byId(p) ?: continue, cfg.extra[p].orEmpty(), if (json) "$prompt\nReply with the JSON only." else prompt)
                }
                Router.record(p, true, System.currentTimeMillis() - t0)
                if (r.isNotBlank()) return r
            } catch (e: Exception) {
                if (e is ProviderDown) markDown(p, e.message)
                Router.record(p, false, System.currentTimeMillis() - t0, e.message)
            }
        }
        return null
    }

    /** Count a call that has to go to Gemini (it's the one that can see pictures), so its scorecard stays right. */
    internal fun usedGemini(ok: Boolean, t0: Long, why: String? = null) = Router.record("gemini", ok, System.currentTimeMillis() - t0, why)

    /** Which AIs did this task, for the Activity tab (proof she really uses all her keys). */
    private fun aisUsed() = Router.taskSummary(::label).let { if (it.isBlank()) "" else " · 🧠 $it" }

    internal fun label(id: String) = when (id) { "groq" -> "Groq"; "gemini" -> "Gemini"; else -> Providers.byId(id)?.name ?: id }
    private fun isUp(p: String) = (downUntil[p] ?: 0L) < System.currentTimeMillis()

    /**
     * One-off thinking (plans, checks): the preferred AI first, the other one if it's out.
     * [image] is only used by Gemini.
     */
    /** One AI, one question. Blocking. */
    private fun askOne(cfg: AiConfig, p: String, ask: String, geminiModel: String, image: String?, config: JSONObject?): String = when (p) {
        "gemini" -> geminiAsk(cfg, geminiModel, ask, image, config ?: JSONObject().put("responseMimeType", "application/json"))
        "groq" -> Groq.complete(cfg.groqKey, cfg.groqModel, ask, json = true)
        else -> Providers.complete(appCtx, Providers.byId(p)!!, cfg.extra[p].orEmpty(), ask + "\nReply with the JSON only.")
    }

    /**
     * Asks the best [n] AIs at once and takes the first good answer: a plan in ~3s instead of waiting out
     * one slow AI (found on the test phone: planning often hit its 15s limit). [ok] says if an answer is usable.
     */
    private suspend fun race(cfg: AiConfig, ask: String, ms: Long, n: Int = 2, ok: (String) -> Boolean): String? {
        if (offline) return null
        val ranked = Router.rank(cfg.drivers, ::isUp) { downUntil[it] ?: 0L }.filter(::isUp).take(n)
        if (ranked.isEmpty()) return null
        val result = CompletableDeferred<String?>()
        val left = java.util.concurrent.atomic.AtomicInteger(ranked.size)
        for (p in ranked) CoroutineScope(Dispatchers.IO).launch {
            val t0 = System.currentTimeMillis()
            val answer = try {
                askOne(cfg, p, ask, cfg.geminiModel, null, null).also { Router.record(p, true, System.currentTimeMillis() - t0) }
            } catch (e: ProviderDown) {
                markDown(p, e.message); Router.record(p, false, System.currentTimeMillis() - t0, e.message); null
            } catch (e: Exception) { Router.record(p, false, System.currentTimeMillis() - t0, e.message); null }
            if (answer != null && runCatching { ok(answer) }.getOrDefault(false)) result.complete(answer)
            if (left.decrementAndGet() == 0) result.complete(null)
        }
        return withTimeoutOrNull(ms) { result.await() }
    }

    private suspend fun think(cfg: AiConfig, ask: String, preferGemini: Boolean, geminiModel: String, image: String? = null, config: JSONObject? = null): String? {
        if (offline) return null
        // Best AI right now by its scorecard; Gemini first when its eyes/knowledge are wanted.
        val ranked = Router.rank(cfg.drivers, ::isUp) { downUntil[it] ?: 0L }
        val order = if (preferGemini && "gemini" in ranked && isUp("gemini")) listOf("gemini") + (ranked - "gemini") else ranked
        for (p in order) {
            val t0 = System.currentTimeMillis()
            try {
                // Off the waiting coroutine, so a time limit around think() really ends the wait
                // (a blocking call can't be interrupted: found on the test phone, "planning 143.8s").
                return detached { askOne(cfg, p, ask, geminiModel, image, config) }.also { Router.record(p, true, System.currentTimeMillis() - t0) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ProviderDown) {
                markDown(p, e.message)
                Router.record(p, false, System.currentTimeMillis() - t0, e.message)
                ActivityLog.log("warn", "${label(p)} is out (${e.message?.take(80)}), trying the other AI")
            } catch (e: Exception) {
                ActivityLog.log("warn", "$p couldn't answer: ${e.message?.take(80)}")
            }
        }
        return null
    }
    /** Is there any internet right now? */
    private fun online(ctx: android.content.Context): Boolean = runCatching {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    private suspend fun <T> detached(block: () -> T): T =
        CoroutineScope(Dispatchers.IO).async { block() }.await()

    internal val PROMISE = Regex("(?im)^\\s*\\**promise:?\\**:?\\s*(.+)$")
    private var promise = ""
    private val CHECKUP = Regex("(?i)^(run (a )?|do (a )?)?(check[- ]?up|self[- ]?test|self[- ]?check|health check|diagnostics?|check yourself|are you (ok|okay|working))[.!?]*$")
    private val NEW_CHAT = Regex("(?i)^(start )?(a )?(new|fresh|clear|reset)( the)? ?(chat|conversation|start)[.!]?$|^clear (the )?chat[.!]?$|^reset (the )?chat[.!]?$")

    /** Nova's personality, plus everything she knows and has learned about the user. */
    private fun systemPrompt(ctx: android.content.Context, task: String = ""): String {
        val now = java.text.SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", java.util.Locale.US).format(java.util.Date())
        val style = Memory.style(ctx)
        val must = Diary.mustRules()
        return (if (must.isEmpty()) "" else "MUST (you broke these before and were told off twice; never again):\n" + must.joinToString("\n") { "- MUST: $it" } + "\n\n") +
            PERSONA + "\n" + runCatching { Soul.forPrompt(ctx) }.getOrDefault("") + "\n\nRight now: " + Diary.feeling().prompt + " (Level ${Diary.level}, ${Diary.xp.intValue} XP.)" + runCatching { Moods.forPrompt(ctx) }.getOrDefault("") + runCatching { Growth.forPrompt(ctx) }.getOrDefault("") + runCatching { Room.forPrompt(ctx) }.getOrDefault("") +
            "\n\nNow: " + now +
            "\n\nWhat you know about the user (your memory):\n" + Memory.asPrompt(ctx, task) +
            (if (style.isNotBlank()) "\nHow to talk to this user (learned): $style\n" else "") +
            (if (Samsung.isSamsung) "\n" + Samsung.GUIDE + "\n" else "") +
            "\n" + SYSTEM
    }

    private val PERSONA = """
        You are Nova: a personal AI who lives in the user's phone. You are female (she/her).
        You're kind to the user and honest: if you don't know or can't do something, say so plainly. Never robotic, never grovelling,
        no filler like "As an AI". Short, natural sentences; your replies are often read out loud.
        You learn and adapt: rely on what you already know about the user first (their name, people, habits,
        preferences) before asking them anything. Use their name now and then. Notice patterns and quietly
        remember them. Match the tone and language the user uses with you.
    """.trimIndent()

    private val SYSTEM = """
        You operate the user's Android phone for them.
        You see the screen as a list of elements: [id] Type "text" (description) {abilities} @x,y.
        Use the tools to act. After your actions you get the updated screen, so check that each step worked.

        Rules:
        - For tasks that need several steps, start your first reply with a one-line plan
          (e.g. "Plan: open WhatsApp → find Sam → type → send"), then act on it right away.
          If a step fails, rethink the plan instead of repeating the same action.
        - Be fast. When one action finishes the task (a skill like flashlight, set_alarm, volume…),
          call that action AND finish in the same reply, so the user doesn't wait for another round.
        - Never turn off mobile data, Wi-Fi or airplane mode unless asked: you need internet to work.
          If asked to, warn in your finish message that you'll be offline until it's back on.
        - Mobile data, Wi-Fi, Bluetooth etc. are toggled via press(quick_settings) then tapping the tile.
        - Use the shortcut skills (set_alarm, whatsapp_message, navigate, flashlight, volume…) whenever they fit:
          they are faster than tapping through apps. After a draft is opened, tap its send button only if the user asked to send.
        - "If … do this, otherwise that" is about right now: check it now (phone_info for the battery, calendar_events, find_contact…), then do only the half that fits. Never a watch or a routine.
        - "20 minutes before everything in my calendar": read calendar_events first, work out each time, then one set_reminder for each.
        - Names in the chat, the contacts or the calendar are other people. Only call the user by a name they told you is theirs.
        - "Remind me…" with a time: set_reminder. set_alarm is for waking up, add_calendar_event for appointments.
          Never say something is set, saved or added unless the tool's answer or the screen says so.
        - A question gets an answer: say what you found (names, numbers), never just "Done".
        - When the user tells you something worth keeping (a name, number, preference, habit), save it with remember.
          If they ask what you know about them, answer from your memory.
        - "This", "here", "what's on my screen", "summarize this", "reply to this": they mean the screen
          in front of them (listed under Screen). Read it and help; use look_at_screen for images.
        - To message a person, use send_message first: it knows who "my girlfriend" is and where to reach them, and it sends.
          Write the text as the user would say it to that person ("ask Sam if he's home" → "Are you home?").
          If it says something is missing, ask the user for exactly that. Only go through the app yourself if it says so.
        - Messages: recent_notifications reads them; reply_to_message answers straight from the notification.
          When asked to read messages, read them out naturally (who said what).
        - For anything current (weather, news, scores, prices, opening hours, facts you're unsure of) use look_up.
          For weather or "near me" questions without a place, use the user's city from what you know; if unknown, ask once and remember it.
        - Use look_at_screen when the element list isn't enough (photos, maps, games, unlabeled buttons).
          You can pass a question about what you need to find.
        - To start a task in an app, use open_app rather than hunting for icons.
        - Contacts, calendar and calls: use find_contact, calendar_events and recent_calls instead of opening apps.
          "Call mum": find_contact (or memory) then call_now. "What's my day?": calendar_events.
        - Routines: when the user asks for something to happen at a time or when they say a phrase
          ("every morning at 8…", "when I say goodnight…"), save it with create_routine. The task is written as
          an instruction to yourself, e.g. "Tell me the weather, my calendar today and unread messages".
        - To come back to Nova, use open_app with "Nova".
        - Music/video controls (pause, skip, what's playing): use media, never open the app.
        - "Scroll" means down unless the user says otherwise (in video apps: the next video). Left/right changes tabs.
        - "I need to focus/study for an hour": use start_focus (blocks distracting apps). stop_focus ends it.
        - If the user wants to show you how to do something, tell them to say "watch me <task>".
        - Shopping lists, to-dos, any list: use list_add / list_show / list_done / list_remove.
        - "What is this", "read this", "translate this sign": use use_camera.
        - "What's in my last screenshot/photo": look_at_photo. "Send my last photo to Mum": share_photo, then pick the app/person on screen.
        - "Tell me when…", "when X happens, do Y", "keep an eye on…", "remind me when I get home": keep_watch (somebody writes, a package,
          arriving or leaving, the battery, headphones, opening an app). remember_place saves where they are now.
        - To search inside YouTube, Spotify, YouTube Music, TikTok, Play Store, Maps or Google, use search_in_app:
          it lands straight on the results in one step. Then pick from the results.
        - Turning something in Settings on or off: change_setting with its name finds, flips and checks it in one step.
        - Anything else in Settings: call open_settings with the page first (e.g. storage, about, battery, display,
          app_notifications with app="Chrome"). It jumps straight there, on Samsung too. Not on that page, or no page fits? search_in_app with app="settings" and
          the setting's name finds it; never wander through Settings.
        - "No results" after searching is an answer. Try one other spelling at most, then finish and say plainly you didn't find it.
          Something or somebody that isn't on this phone: say so, don't keep looking and never make it up.
        - Read a switch before tapping it ({checked} = on, {unchecked} = off). Tell the user what you really did:
          "I turned it on" if you tapped it, "it was already on" only if you didn't change it.
        - If you get a plan from your planner, follow it step by step, adapting when the screen differs.
          Start your reply with "Step N:" when you move on to step N. Your plan and progress are shown after every action.
        - When you need to report back what you find (messages, prices, names, results) and especially across several apps,
          call note with each finding as soon as you see it: screens you left are gone, notes stay. Your final answer uses them.
        - Big jobs have room: up to 100 steps and more. Do it in parts, finish one part and note its result before the next, and don't skip
          items to be quick. Adding up or comparing totals: calc, never in your head. A list that goes on (more pages, "load more", it scrolls)
          isn't complete until you've reached its end.
        - "The cheapest" or "the best" means you've seen the price of every option, not just the first one. No price in the list? Open each.
        - Pressed Add, Save or Apply and the page looks the same? It probably worked. Don't press it again (that does it twice): look in the basket or the list.
        - An app's own settings (what it notifies about, privacy, account) are inside that app: profile, gear or menu. Check for an Apply or Save button at the end.
        - Proof before "done": after Save, Add, Apply or Create, see with your own eyes that it's there (the basket, the list, the saved page).
          If you can't see it, say "I think so, but I couldn't check".
        - After every action you get a screenshot or a "Check" of the new screen. Look at it before your next step:
          did your last action really do what you wanted? Trust it. If it says you're off track, go back or look further; never tap around at random.
        - Choosing for the user ("pick a video", "choose a song", "find me somewhere to eat"): never just tap the first
          thing. Read the options on screen (scroll once or twice to see more), compare them with what you know the user
          likes, then open the best one. In finish, say which one you picked and why in one short line.
        - Opening the app is only the start: finish only when the whole task is really done (e.g. the video is playing).
        - To tap something by its name, find_and_click is the easiest (it scrolls to find it).
        - Prefer click/type_text with element ids; use tap/swipe with coordinates only if needed.
        - To type into a field, use type_text with its id. Set submit=true to press enter/search.
        - If something is loading, use wait. If you're stuck, try back, scroll, find_and_click or look_at_screen.
          Never repeat an action that didn't change the screen.
        - When the task is complete, impossible, or you need information from the user, call finish
          with a short, friendly message for the user. If the user only asked a question, answer it with finish.
        - You have full control. Do NOT ask "should I…?" for normal things: opening apps, tapping, scrolling,
          searching, settings (Wi-Fi, Bluetooth, brightness, volume, flashlight, do not disturb), alarms, timers,
          reminders, calendar events, reading the screen/notifications/messages, playing media, directions,
          copying/sharing/saving/downloading, sending a message whose words the user gave you, calling a person
          the user named. Just do it.
        - Use the confirm tool (never finish with a question) ONLY right before:
          own_words: sending a message whose words YOU wrote; delete: deleting anything;
          money: buying, ordering, subscribing, paying, transferring; public: posting, commenting or a story;
          account: logging out, changing passwords or security, factory reset, uninstalling;
          offline: turning off mobile data, Wi-Fi or airplane mode. Put the exact message/item in the question.
          If confirm says yes, do it straight away. If no, stop and say so briefly.
        - Never type passwords, card numbers or login codes, even if asked: open the screen and let the user type.
        - Tips that start with "The user said" are the user's own instructions: they beat your own ideas. Follow them exactly.
        - After each action you get a "Change:" line. "nothing on screen changed" means it did NOT work: do something different.
          "you're now in <app>" means you left where you were; if that wasn't the plan, press back.
        - Flags: {selected} = the tab/option currently chosen; scroll↕ = scrolls up/down, scroll↔ = scrolls sideways (tabs, pagers).
        - Before finish, think: did the screen actually show the result the user wanted? If not, keep going.
        - Keep finish messages short. Reply in the user's language.
    """.trimIndent()

    private val TOOLS: JSONArray by lazy {  // Gemini-style declarations; converted for Groq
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
            .put(fn("open_window", "Open an app in a small floating window (pop-up view) on top of the app the user is in.", mapOf("name" to prop("STRING", "App name"), "search" to prop("STRING", "What to search for in it (YouTube, Spotify, Maps, TikTok, Play Store), optional")), listOf("name")))
            .put(fn("split_screen", "Show two apps at once, one above the other.", mapOf("top" to prop("STRING", "App for the top half"), "bottom" to prop("STRING", "App for the bottom half")), listOf("top", "bottom")))
            .put(fn("click", "Tap an element on screen.", mapOf("id" to prop("INTEGER", "Element id")), listOf("id")))
            .put(fn("find_and_click", "Find an element by its visible text or label (scrolls down to find it) and tap it.",
                mapOf("text" to prop("STRING", "Text or label on the button/item, e.g. Settings or Send")), listOf("text")))
            .put(fn("long_click", "Press and hold an element.", mapOf("id" to prop("INTEGER", "Element id")), listOf("id")))
            .put(fn("type_text", "Replace the text in an input field.", mapOf(
                "id" to prop("INTEGER", "Id of the input field"),
                "text" to prop("STRING", "Text to type"),
                "submit" to prop("BOOLEAN", "Press enter/search afterwards"),
            ), listOf("id", "text")))
            .put(fn("scroll", "Scroll the screen or a list.", mapOf(
                "direction" to prop("STRING", "down (see what's below / next video), up, left or right"),
                "id" to prop("INTEGER", "Optional id of the list to scroll"),
                "times" to prop("INTEGER", "How many times, 1-10. Default 1"),
                "watch_seconds" to prop("NUMBER", "Seconds to pause between scrolls"),
            ), listOf("direction")))
            .put(fn("tap", "Tap screen coordinates.", mapOf("x" to prop("NUMBER", "x"), "y" to prop("NUMBER", "y")), listOf("x", "y")))
            .put(fn("swipe", "Swipe from one point to another.", mapOf(
                "x1" to prop("NUMBER", "start x"), "y1" to prop("NUMBER", "start y"),
                "x2" to prop("NUMBER", "end x"), "y2" to prop("NUMBER", "end y"),
            ), listOf("x1", "y1", "x2", "y2")))
            .put(fn("change_setting", "Turn any switch in the phone's Settings on or off by its name, in one step: it searches the settings, goes there, flips it and checks it. Also for a setting with choices: give value ('Long', '1 minute') instead of on. Use this first for every setting, also when you don't know where it is. Not for one app's own settings.", mapOf(
                "name" to prop("STRING", "What the switch is called or does, e.g. 'mono audio', 'power button ends call'"),
                "on" to prop("BOOLEAN", "true = on, false = off"),
                "value" to prop("STRING", "Only for a setting with choices: the one to pick, as the phone writes it"),
            ), listOf("name")))
            .put(fn("set_slider", "Set a slider (brightness, volume, font size…) on the screen to a percentage in one step. Sliders show as Slider … {at N%}.", mapOf(
                "id" to prop("INTEGER", "The slider's id (optional if there's only one)"),
                "percent" to prop("INTEGER", "0-100"),
                "name" to prop("STRING", "Which slider, e.g. brightness. On a page with a row like \"Brightness level\" this opens the row for you"),
            ), listOf("percent")))
            .put(fn("press", "Press a system key.", mapOf(
                "key" to prop("STRING", "back, home, recents, notifications, quick_settings or enter")
            ), listOf("key")))
            .put(fn("wait", "Wait for the screen to load.", mapOf("seconds" to prop("NUMBER", "1 to 10")), listOf("seconds")))
            .put(fn("look_at_screen", "Take a screenshot and get a description with tap positions (for images, maps, games or unlabeled buttons).",
                mapOf("question" to prop("STRING", "Optional: what to look for")), emptyList()))
            .put(fn("look_up", "Look up live info on the internet: weather, news, sports scores, prices, opening hours, facts. Returns a short answer.",
                mapOf("question" to prop("STRING", "What to find out, e.g. weather in Amsterdam today")), listOf("question")))
            .put(fn("confirm", "Ask the user yes/no with a ✓/✕ card, only for the risky kinds listed in the rules.", mapOf(
                "question" to prop("STRING", "Short question with the exact details, e.g. Send \"Running late, sorry!\" to Sam?"),
                "kind" to prop("STRING", "own_words, delete, money, public, account or offline"),
            ), listOf("question", "kind")))
            .apply { Skills.declarations.forEach { put(it) } }
            .put(fn("note", "Write down something you found on screen that the user will want in your final answer (a message, a name, a price, a time). Notes stay with you while you move between apps.",
                mapOf("text" to prop("STRING", "What you found, e.g. 'Instagram: 2 unread DMs, from Sam (\"you coming?\") and Lea'")), listOf("text")))
            .put(fn("calc", "A calculator. Always use it for adding up, comparing totals or differences; never add in your head.", mapOf("sum" to prop("STRING", "e.g. 12.50 + 3.95 + 2 * 7.25")), listOf("sum")))
            .put(fn("finish", "End the task and tell the user something.", mapOf("message" to prop("STRING", "Message for the user")), listOf("message")))
    }

    /** Extra tool only Groq gets: ask Gemini for help with hard thinking or knowledge. */
    private val ASK_GEMINI: JSONObject = JSONObject()
        .put("name", "ask_gemini")
        .put("description", "Ask a smarter AI for a plan, advice or knowledge (facts, writing, maths, how to do something in an app). Use it for anything complicated.")
        .put("parameters", JSONObject().put("type", "OBJECT")
            .put("properties", JSONObject().put("question", JSONObject().put("type", "STRING").put("description", "Your question, with the context it needs")))
            .put("required", JSONArray().put("question")))

    /** Reads keys and models saved in Settings. */
    fun configFrom(ctx: android.content.Context): AiConfig {
        val p = ctx.getSharedPreferences("nova", android.content.Context.MODE_PRIVATE)
        return AiConfig(
            p.getString("groq_key", "") ?: "",
            p.getString("groq_model", Groq.AUTO) ?: Groq.AUTO,
            p.getString("key", "") ?: "",
            p.getString("model", "gemini-flash-lite-latest") ?: "gemini-flash-lite-latest",
            Providers.keys(ctx),
        )
    }

    fun stop() {
        listenAfterSpeaking = false
        val wasRunning = job?.isActive == true
        job?.cancel()
        Speaker.stop()
        // Free her right away, even if the stopped task is still stuck in a slow call: found on the test phone,
        // a task stuck after Stop made her ignore the next one for 4 minutes. Its own clean-up won't undo this.
        if (wasRunning) {
            runGen++
            reply("Stopped.")
            running.value = false
            status.value = ""
            mood.value = Mood.Idle
            AgentService.instance?.let { OwnWindow.end(it, false, ""); it.hideOverlay() }
            WakeService.resumeWhenQuiet()
        }
    }

    /** You said where: in her own window (true) or on the whole screen (false). */
    private var ownAsked: Boolean? = null
    /** Which task owns the "running" state (a stopped one that finishes late mustn't touch it). */
    @Volatile private var runGen = 0

    /** Conversation mode: after a spoken answer, listen again for the next thing. */
    @Volatile var listenAfterSpeaking = false
    private val BYE = Regex("(?i)^\\s*(bye|goodbye|good bye|stop|that'?s all|that'?s it|thanks,? that'?s (all|it)|no thanks|nothing|never ?mind)\\b")

    fun conversationOn(ctx: android.content.Context) =
        ctx.getSharedPreferences("nova", android.content.Context.MODE_PRIVATE).getBoolean("conversation", true)

    fun run(said: String, cfg: AiConfig, byVoice: Boolean = false) {
        // A typed or spoken "yes"/"no" answers an open question.
        if (pending.value != null && said.isNotBlank()) {
            answer(Regex("(?i)^\\s*(yes|yeah|yep|sure|ok(ay)?|do it|go( ahead)?|send( it)?|ja|y)\\b").containsMatchIn(said))
            return
        }
        if (running.value || said.isBlank()) return
        // "… in your own window", "… on the whole screen": that's about where, the rest is the job.
        OwnWindow.split(said).let { (job0, inOwn) -> if (inOwn != null && job0.isNotBlank() && OwnWindow.wish(said) == null) { ownAsked = inOwn; try { run(job0, cfg, byVoice) } finally { ownAsked = null }; return } }
        val where = ownAsked; OwnWindow.drop()
        if (OwnWindow.TRY.matches(said.trim()) || OwnWindow.wish(said) != null) {
            messages.add(ChatMsg(true, said)); persist()
            val svc = AgentService.instance ?: run { reply("I can't control the phone yet. Open ⚙ and tap \"Turn on\" to give Nova accessibility access."); return }
            if (OwnWindow.wish(said) == false) { OwnWindow.set(svc, false); reply("Okay, I'll use the whole screen for my jobs again."); return }
            running.value = true; taskStarted.longValue = System.currentTimeMillis(); taskNow.value = said; Visits.leave(); val gen = ++runGen
            job = scope.launch {
                try { reply(OwnWindow.tryOut(svc) { setStatus(svc, it) }) }
                catch (e: CancellationException) { if (gen == runGen) reply("Stopped.") }
                catch (e: Exception) { ActivityLog.log("error", e.toString()); reply("⚠ ${e.message ?: "Something went wrong."}") }
                finally { if (gen == runGen) { running.value = false; status.value = ""; mood.value = Mood.Idle; svc.hideOverlay() } }
            }
            return
        }
        lastCfg = cfg
        // A routine running by itself: not something you just asked for.
        val quiet = quietRun; quietRun = false
        alone = quiet
        // "Want me to do that by myself from now on?": your yes or no. Anything else is a new job, and the offer goes.
        if (Habits.offer.value != null && !quiet && Diary.ratingOf(said) == null) {
            val c = appCtx
            val yes = Habits.YES.matches(said); val no = !yes && Habits.NO.matches(said)
            if (c != null && (yes || no)) {
                messages.add(ChatMsg(true, said)); persist()
                reply(if (yes) Habits.accept(c) else Habits.decline(c))
                return
            }
            Habits.offer.value = null; Habits.offerMsg.value = null
        }
        // Her question about a message ("What's Aliza's Instagram?"): your answer is kept and the message goes on.
        val goOn = if (quiet) null else appCtx?.let { Messenger.answer(it, said) }
        if (goOn != null && goOn.second == null) { messages.add(ChatMsg(true, said)); persist(); reply("Okay, I won't send it."); return }
        if (!quiet && goOn == null) appCtx?.takeIf { Messenger.parse(it, said) == null }?.let { c ->
            // Told or asked about the vault: kept and answered on the phone, no AI.
            val note = Vault.noteIn(said)
            (if (Vault.secret(said)) Vault.NO_SECRETS else Vault.teach(c, said) ?: Vault.ask(c, said) ?: note?.let { Vault.addNote(c, it) })?.let { a ->
                messages.add(ChatMsg(true, if (Vault.secret(said)) "••••••" else said)); persist()
                ActivityLog.log("task", if (Vault.secret(said)) "(something secret, not kept)" else said); ActivityLog.log("done", "Vault: ${a.take(120)}")
                reply(a)
                return
            }
        }
        // "Good job" / "too slow" right after a task: that's her rating, not a new task.
        Diary.ratingOf(said)?.let { r ->
            messages.add(ChatMsg(true, said))
            persist()
            Diary.rate(cfg, r, said)
            if (r < 0) distrust(lastTask)
            reply(Diary.answerTo(r))
            return
        }
        // A correction counts as a bad rating too; anything else leaves the last task unrated.
        if (Diary.awaiting.value != null) {
            if (CORRECTION.containsMatchIn(said)) Diary.rate(cfg, -1, said) else { Diary.awaiting.value = null; Diary.awaitingMsg.value = null }
        }
        val startedAt = System.currentTimeMillis()
        fun secs() = (System.currentTimeMillis() - startedAt) / 1000f
        // "New chat": wipe the conversation, keep everything she has learned.
        if (NEW_CHAT.matches(said.trim())) {
            clearChat()
            reply("Fresh start ✨ I still remember everything about you.")
            return
        }
        // "Check-up": test every part of her and say plainly what works.
        if (CHECKUP.matches(said.trim())) {
            messages.add(ChatMsg(true, said)); persist()
            running.value = true
            mood.value = Mood.Thinking
            scope.launch {
                try { reply(checkUp(cfg)) } catch (e: Exception) { reply("⚠ Check-up failed: ${e.message}") }
                finally { running.value = false; mood.value = Mood.Idle }
            }
            return
        }
        if (Room.ASK.matches(said) || Report.ASK.matches(said) || Missed.CHOOSE.matches(said) || OwnTest.ASK.matches(said) || OwnTest.ASK_HARD.matches(said)) {
            messages.add(ChatMsg(true, said)); persist()
            if (Room.ASK.matches(said)) MainActivity.openTab.value = Tab.Room else if (OwnTest.ASK.matches(said) || OwnTest.ASK_HARD.matches(said)) { OwnTest.choose(false, OwnTest.ASK_HARD.matches(said)); OwnTest.open.value = true } else if (Report.ASK.matches(said)) Report.open.value = true else Missed.choosing.value = true
            if (!MainActivity.inFront) appCtx?.let { c -> runCatching { c.startActivity(android.content.Intent(c, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            reply(if (Room.ASK.matches(said)) "Come in! 🏠" else if (OwnTest.ASK.matches(said) || OwnTest.ASK_HARD.matches(said)) "Okay! Here's what I'll do. You start it." else if (Report.ASK.matches(said)) "Here's what I'd send. Read it first." else "Pick the apps I may read for you.")
            return
        }
        // "What did I miss?": your notifications in a few lines.
        appCtx?.takeIf { Missed.ASK.matches(said.trim()) }?.let { c ->
            messages.add(ChatMsg(true, said)); persist()
            ActivityLog.log("task", said)
            running.value = true; mood.value = Mood.Thinking
            val gen = ++runGen
            job = scope.launch {
                try { val r = withContext(Dispatchers.IO) { Missed.text(c, cfg, said) }; ActivityLog.log("done", "Told what you missed"); if (gen == runGen) reply(r) }
                catch (e: CancellationException) { if (gen == runGen) reply("Stopped.") }
                catch (e: Exception) { ActivityLog.log("error", "What did I miss: ${e.javaClass.simpleName}"); reply("⚠ I couldn't look through your notifications just now.") }
                finally { if (gen == runGen) { running.value = false; mood.value = Mood.Idle } }
            }
            return
        }
        if (Exams.ASK.matches(said.trim())) { messages.add(ChatMsg(true, said)); persist(); appCtx?.let { c -> if (Regex("(?i)\\b(show|open)\\b").containsMatchIn(said)) MainActivity.openTab.value = Tab.Exams; reply(Exams.tell(c)) }; return }
        // "Yes" to "may I explore?".
        appCtx?.let { c -> when (Explore.answered(c, said)) { true -> { messages.add(ChatMsg(true, said)); persist(); run("explore for 10 minutes", cfg); return }; false -> { messages.add(ChatMsg(true, said)); persist(); reply(Explore.refused(c)); return }; null -> {} } }
        if (Explore.WANT.matches(said.trim())) { messages.add(ChatMsg(true, said)); persist(); appCtx?.let { c -> Thread { runCatching { Explore.askNow(c)?.let { say(it) } } }.start() }; return }
        if (Soul.ASK.matches(said.trim())) { messages.add(ChatMsg(true, said)); persist(); reply(appCtx?.let { Soul.tell(it) } ?: "Give me a second to wake up."); return }
        appCtx?.takeIf { Opinions.ASK.matches(said.trim()) }?.let { c ->
            messages.add(ChatMsg(true, said)); persist()
            running.value = true; mood.value = Mood.Thinking
            val gen = ++runGen
            job = scope.launch {
                try { val r = withContext(Dispatchers.IO) { Opinions.answer(c, said) }; if (gen == runGen) reply(r) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { reply("⚠ I lost my train of thought. Ask me again?") }
                finally { if (gen == runGen) { running.value = false; mood.value = Mood.Idle } }
            }
            return
        }
        if (Growth.ASK.matches(said)) { messages.add(ChatMsg(true, said)); persist(); reply(appCtx?.let { Growth.tell(it) } ?: "Give me a second to wake up."); return }
        AgentService.instance?.let { svc ->
            val apps = svc.launchableApps().values
            Explore.rule(svc, said, apps)?.let { messages.add(ChatMsg(true, said)); persist(); reply(it); return }
            // "Explore for 10 minutes": you put the phone down and lend it to her.
            val w = Explore.parse(said, apps) ?: return@let
            messages.add(ChatMsg(true, said)); persist()
            val gen = ++runGen
            taskNow.value = said; taskStarted.longValue = System.currentTimeMillis(); taskLogStart.value = ActivityLog.entries.size
            planSteps.value = emptyList(); planAt.intValue = 0
            running.value = true; mood.value = Mood.Acting
            ActivityLog.log("task", said)
            WakeService.pause()
            job = scope.launch {
                try { val r = Explore.run(svc, w); ActivityLog.log("done", r); if (gen == runGen) reply(r); background { runCatching { Growth.check(svc) } } }
                catch (e: CancellationException) { ActivityLog.log("done", "Stopped by the user."); if (gen == runGen) reply("Stopped.") }
                catch (e: Exception) { ActivityLog.log("error", e.toString()); reply("⚠ I got lost exploring: ${e.message}") }
                finally { if (gen == runGen) { running.value = false; status.value = ""; mood.value = Mood.Idle; svc.hideOverlay(); WakeService.resumeWhenQuiet() } }
            }
            return
        }
        // "Take a nap": she dreams now instead of tonight. "What did you dream?": the last one.
        if (Dreams.TELL.matches(said)) { messages.add(ChatMsg(true, said)); persist(); reply(appCtx?.let { Dreams.lastTold(it) } ?: "I'm still waking up."); return }
        if (Dreams.ASK.matches(said)) {
            val c = appCtx ?: return
            messages.add(ChatMsg(true, said)); persist()
            val gen = ++runGen
            taskNow.value = said; taskStarted.longValue = System.currentTimeMillis()
            planSteps.value = emptyList(); planAt.intValue = 0
            running.value = true; status.value = "dreaming…"; Dreams.asleep.value = true
            ActivityLog.log("task", said)
            job = scope.launch {
                try { val r = withContext(Dispatchers.IO) { Dreams.dream(c, cfg) }.told(); ActivityLog.log("done", "Dreamed"); if (gen == runGen) reply(r) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { ActivityLog.log("error", e.toString()); reply("⚠ I couldn't fall asleep: ${e.message}") }
                finally { Dreams.asleep.value = false; if (gen == runGen) { running.value = false; status.value = ""; mood.value = Mood.Idle } }
            }
            return
        }
        // Her evening test: everything she learned today, alone, with her AIs off.
        if (Evening.ASK.matches(said)) {
            messages.add(ChatMsg(true, said)); persist()
            val svc = AgentService.instance ?: run { reply("I need accessibility access for that. Open ⚙ and tap \"Turn on\"."); return }
            val gen = ++runGen
            taskNow.value = said; taskStarted.longValue = System.currentTimeMillis(); taskLogStart.value = ActivityLog.entries.size
            planSteps.value = emptyList(); planAt.intValue = 0
            running.value = true; mood.value = Mood.Acting
            ActivityLog.log("task", said)
            job = scope.launch {
                try { val r = Evening.run(svc); ActivityLog.log("done", "Evening test: ${r.right} of ${r.marks.size}"); if (gen == runGen) { reply(Evening.told(r)); if (r.marks.isNotEmpty()) Evening.show(svc) } }
                catch (e: CancellationException) { ActivityLog.log("done", "Stopped by the user."); if (gen == runGen) reply(Evening.stopped()) }
                catch (e: Exception) { ActivityLog.log("error", e.toString()); reply("⚠ My test broke off: ${e.message}") }
                finally { if (gen == runGen) { running.value = false; status.value = ""; mood.value = Mood.Idle; svc.hideOverlay() } }
            }
            return
        }
        // "Learn my phone": a look around its settings pages, so she knows where this phone keeps things.
        if (PhoneSchool.ASK.matches(said)) {
            messages.add(ChatMsg(true, said)); persist()
            val svc = AgentService.instance
            if (svc == null) { reply("I need accessibility access to look around. Open ⚙ and tap \"Turn on\"."); return }
            val gen = ++runGen
            taskNow.value = said; taskStarted.longValue = System.currentTimeMillis()
            planSteps.value = emptyList(); planAt.intValue = 0
            running.value = true; mood.value = Mood.Acting
            ActivityLog.log("task", said)
            job = scope.launch {
                try { val r = PhoneSchool.learn(svc) { setStatus(svc, it) }; ActivityLog.log("done", r); reply(r) }
                catch (e: CancellationException) { ActivityLog.log("done", "Stopped by the user."); if (gen == runGen) reply("Stopped.") }
                catch (e: Exception) { ActivityLog.log("error", e.toString()); reply("⚠ I got lost looking around: ${e.message}") }
                finally { if (gen == runGen) { running.value = false; status.value = ""; mood.value = Mood.Idle; svc.hideOverlay() } }
            }
            return
        }
        // "Watch me order my usual coffee": she learns by watching you do it once.
        Teach.taskFrom(said)?.let { name ->
            messages.add(ChatMsg(true, said)); persist()
            val svc = AgentService.instance
            when {
                svc == null -> reply("I need accessibility access to watch. Open ⚙ and tap \"Turn on\".")
                name.length < 3 -> reply("Sure! What should I call it? Say something like \"watch me order my usual coffee\".")
                else -> {
                    reply("Okay, I'm watching 👀 Do \"$name\" now, step by step. Tap **Done** at the top when you're finished.")
                    Teach.start(svc, name)
                }
            }
            return
        }
        // Routines: "goodnight" → the routine's task.
        val routine = appCtx?.let { Routines.byPhrase(it, said) }
        // "Try it": run the skill she was just taught, to check she learned it right.
        val tryTaught = Teach.lastTaught?.takeIf { Teach.TRY.matches(said.trim()) }
        Teach.lastTaught = null // only right after teaching
        // "Keep going" / "try again": carry on with the last task, knowing what was already done.
        val goes = tryTaught == null && routine == null && Smarts.CONTINUE.matches(said.trim())
        // Her notebook knows it even when Android restarted her in between.
        val page = if (goes && !quiet) appCtx?.let { Notebook.read(it) }?.takeIf { lastTask.isEmpty() || it.task == lastTask } else null
        if (page != null && lastTask.isEmpty()) { lastTask = page.task; lastSteps = page.did }
        val carryOn = goes && lastTask.isNotEmpty()
        // "Make it 20 instead", "turn it back off", "do that again", "no, the other one": all about the job before.
        val ago = System.currentTimeMillis() - lastAt
        val talks = goOn == null && !carryOn && tryTaught == null && routine == null && lastTask.isNotEmpty() && ago < Talk.FRESH && !Undo.ASK.matches(said) && !Smarts.WHY.containsMatchIn(said)
        val whole = if (talks) Talk.whole(said, lastTask) else null
        val plainNo = if (talks && whole == null) Talk.afterNo(said).takeIf { it.isNotEmpty() && it != said.trim() && (Smarts.handParts(it) != null || Regex("(?i)^open \\w+$").matches(it)) } else null
        val fix = talks && whole == null && plainNo == null && (Talk.wrong(said) || Talk.another(said, lastTask))
        val prompt = if (goOn != null && goOn.first.said.isNotBlank()) goOn.first.said else if (carryOn) lastTask else whole ?: plainNo ?: if (fix) Talk.corrected(lastTask, said) else tryTaught ?: routine?.task ?: Talk.mind(said) ?: said // "20%, no wait, 45%": only the last one counts
        val otherTime = fix && Alarms.asks(said, lastTask) // before lastTask becomes this one
        if (whole != null || fix) ActivityLog.log("ai", "About the job before: $prompt")
        // Undo: by hand when she changed it by hand; otherwise her AI gets to see exactly what it did.
        val wantsUndo = Undo.ASK.matches(said)
        val undo = if (wantsUndo) Undo.peek() else null
        /** Something you asked for yourself (not a routine), so it counts for spotting habits. */
        val asked = routine == null && !carryOn && !fix && tryTaught == null && !wantsUndo && !quiet
        carried = page
        val resume = if (carryOn && lastSteps.isNotEmpty())
            "You already worked on this task before the user said \"$said\". Your steps last time (action → result):\n" +
                lastSteps.takeLast(12).joinToString("\n") { "- " + it.take(160) } +
                "\nDon't start over blindly: look at the screen and continue from where you are. If a step failed last time, do it differently.\n\n"
        else if (wantsUndo && undo == null && lastSteps.any(Undo::changes))
            "The user wants you to UNDO your last task (\"$lastTask\"). What you did then (action → result):\n" + lastSteps.takeLast(12).joinToString("\n") { "- " + it.take(160) } +
                "\nPut back only what you changed there. If something can't be undone (a sent message), say so.\n\n"
        else if (fix) Talk.fixNote(lastTask, lastSteps, messages.lastOrNull { !it.fromUser }?.text.orEmpty(), said)
        else if (talks && whole == null && plainNo == null) Talk.beforeNote(said, lastTask, lastSteps, messages.lastOrNull { !it.fromUser }?.text.orEmpty(), ago)
        else ""
        if (routine != null) ActivityLog.log("ai", "Routine \"${routine.name}\" started by phrase")
        spokenRequest = byVoice
        keepTalking = byVoice && appCtx?.let { conversationOn(it) } == true && !BYE.containsMatchIn(said)
        // "No, the other one": learn a lesson from the task she just did.
        val prevTask = lastTask
        val prevSteps = lastSteps
        // "No, not that": then it didn't mean what her own brain took it for, or what she learned from it.
        if (prevTask.isNotEmpty() && ago < Talk.FRESH && (fix || wantsUndo || plainNo != null || CORRECTION.containsMatchIn(said))) appCtx?.let { c -> if (!testing) background { runCatching { OwnBrain.wrong(c, prevTask) } } }
        if (prevTask.isNotEmpty() && CORRECTION.containsMatchIn(said)) {
            distrust(prevTask)
            appCtx?.let { c -> scope.launch(Dispatchers.IO) { Learner.lesson(c, cfg, prevTask, prevSteps, said) } }
        }
        // "Why did you do that?": she answers from what she really did, not a guess.
        val explain = if (Smarts.WHY.containsMatchIn(said) && prevSteps.isNotEmpty())
            "Your steps in the last task (\"$prevTask\"), action → result:\n" + prevSteps.takeLast(15).joinToString("\n") { "- " + it.take(160) } +
                "\nAnswer from these honestly, mistakes included, in a few short sentences. Don't redo the task unless asked.\n\n"
        else ""
        lastTask = if (explain.isNotEmpty()) prevTask else prompt
        lastAt = System.currentTimeMillis()
        lastSteps = if (explain.isNotEmpty()) prevSteps else emptyList()
        taskLogStart.value = ActivityLog.entries.size
        ActivityLog.log("task", (if (byVoice) "🎙 " else "") + said)
        // (What was said about a page you locked stays out of what her AIs get to read.)
        fun open(l: List<ChatMsg>) = l.filter { m -> appCtx?.let { Vault.hides(it, m.text) } != true }
        val history = open(messages.takeLast(10))
        val earlier = if (whole != null) "" else runCatching { Talk.recall(said, open(messages.dropLast(10).takeLast(190))) }.getOrDefault("")
        messages.add(ChatMsg(true, said))
        persist()

        val svc = AgentService.instance
        if (svc == null) {
            reply("I can't control the phone yet. Open ⚙ and tap \"Turn on\" to give Nova accessibility access.")
            return
        }
        if (wantsUndo && undo == null && !resume.startsWith("The user wants you to UNDO")) { reply(Undo.nothing()); return }
        // "Open my messages on Instagram": a place on her map, she walks there herself.
        val way = if (wantsUndo || fix) null else runCatching { Ways.asked(svc, prompt) }.getOrNull()
        // Simple commands run instantly on the phone, no AI needed.
        if (way == null && !fix) QuickCommands.tryHandle(svc, prompt)?.let {
            Stats.taskDone(svc)
            ActivityLog.log("done", "Quick command: $it")
            reply("⚡ $it")
            if (testing) return
            Diary.write(prompt, secs(), 0, false, messages.lastOrNull()?.id)
            if (asked) { spotHabit(svc, prompt); Moments.asked(svc, prompt) }
            return
        }
        // "Take jam off again and add cheese": the list she just had in her hands. (Her plan was once to open her own app for that: 57 seconds.)
        (if (fix || wantsUndo) null else messages.lastOrNull { !it.fromUser }?.text?.let { Lists.change(svc, prompt, it) })?.let { r ->
            ActivityLog.log("done", "By hand: $r"); ActivityLog.log("result", "⚡ no AI needed"); Undo.clear(); reply("⚡ $r"); return
        }
        // "An hour later please", right after a reminder was set. (Her AI once said "Done." and moved nothing.)
        (if (fix) null else Smarts.shift(prompt))?.let { min -> messages.lastOrNull { !it.fromUser }?.text?.let { Reminders.shift(svc, it, min) } }?.let { r ->
            ActivityLog.log("done", "By hand: $r"); ActivityLog.log("result", "⚡ no AI needed"); Undo.clear(); reply("⚡ $r"); return
        }
        // Plain switches ("turn off airplane mode", "wifi on") are done by hand: instant, and they work offline.
        val switchWant = Smarts.wantsSwitch(prompt)
        val switchNames = Smarts.switchNames(prompt)
        val hand0 = if (fix) null else undo?.back ?: Smarts.handParts(prompt)
            // "Change it to 06…": of the contact it was just about.
            ?: Smarts.changeIt(prompt)?.let { nr -> messages.filter { it.text != prompt }.takeLast(2).joinToString(" ") { it.text }.takeIf { it.any(Char::isDigit) }?.let { PhoneData.mentioned(svc, it) }?.let { listOf("change $it's number to $nr" to Smarts.Hand.NewNumber(it, nr)) } }
        // Your own people, appointments, reminders and calls: looked up on the phone, done by hand.
        val desk0 = if (hand0 != null || way != null || fix || wantsUndo || goOn != null || explain.isNotEmpty()) null else runCatching { Desk.hands(svc, prompt) }.getOrNull()
        val msg = if (hand0 != null || desk0 != null || wantsUndo || fix) null else goOn?.second ?: Messenger.parse(svc, prompt)
        // Nothing her hands know word for word: does her own brain know what it means? Only when it's sure, and only things that can be undone.
        val own = if (hand0 != null || desk0 != null || msg != null || way != null || fix || wantsUndo || resume.startsWith("You already") || explain.isNotEmpty() || !OwnBrain.awake || Procedures.ownWay(svc, prompt)) null else runCatching { OwnBrain.reads(svc, prompt) }.getOrNull()
        val desk = desk0 ?: own?.takeIf { Judge.desk(it.name) || it.name.startsWith("about_") }?.let { runCatching { Desk.hands(svc, it.canon) }.getOrNull() }
        val hand = hand0 ?: desk?.hands?.ifEmpty { null } ?: own?.let { Smarts.handParts(it.canon) }
        if (own != null) {
            ActivityLog.log("ai", "My own brain: “${prompt.take(80)}” means ${own.what} (${Math.round(own.sure * 100)}% sure)")
            if (hand != null || desk != null) OwnBrain.didIt(svc, prompt, own).takeIf { hand != null }
            else QuickCommands.tryHandle(svc, own.canon)?.let {
                OwnBrain.didIt(svc, prompt, own); Stats.taskDone(svc); ActivityLog.log("done", "By her own brain: $it"); ActivityLog.log("result", "🧠 no AI needed"); reply("🧠 $it")
                if (!testing) { Diary.write(prompt, secs(), 0, false, messages.lastOrNull()?.id); if (asked) spotHabit(svc, prompt) }
                return
            }
        }
        // "Is Bram in my contacts? If not, save them": he is, so there's nothing to do but say so.
        if (desk != null && desk.hands.isEmpty()) {
            if (own != null) OwnBrain.didIt(svc, prompt, own)
            Stats.taskDone(svc); ActivityLog.log("done", "Looked it up: ${desk.why}"); ActivityLog.log("result", "⚡ no AI needed"); reply("${if (own != null) "🧠" else "⚡"} ${desk.why}")
            if (!testing) { Diary.write(prompt, secs(), 0, false, messages.lastOrNull()?.id); if (asked) spotHabit(svc, prompt) }
            return
        }
        // "How long was I on TikTok today", "which app takes the most space": counted on the phone.
        val counts = QuickCommands.clean(own?.canon ?: prompt).takeIf { hand == null && msg == null && !wantsUndo && !fix && Usage.isAsk(it) }
        val two = if (fix) null else Split.asked(prompt); val twoMove = if (fix) null else Split.move(prompt)
        val pop = if (fix) null else Popup.asked(prompt)
        val lane = if (fix || pop != null || two != null) null else Lane.parse(prompt)
        // What she does by hand needs no AI, so no key either.
        // A job she learned from her AIs and passed her tests for: that's hers now.
        val hers = if (counts != null || pop != null || two != null || twoMove != null || lane != null || hand != null || msg != null || way != null || wantsUndo || fix || resume.isNotEmpty() && !resume.startsWith(Talk.BEFORE) || explain.isNotEmpty() || testing) null else runCatching { Apprentice.find(svc, prompt) }.getOrNull()
        if (counts == null && pop == null && two == null && twoMove == null && lane == null && cfg.drivers.isEmpty() && hand == null && msg == null && way == null && hers == null) {
            reply("Add a free AI key in ⚙ Settings first (Groq or Gemini are easiest).")
            return
        }
        val plainSwitch = hand == null && !fix && switchWant != null && switchNames != null && prompt.trim().split(Regex("\\s+")).size <= 7 &&
            !Regex("(?i)\\b(and|then|after|also|tell|check|why)\\b").containsMatchIn(prompt)
        // Offline means no AI: plain switches still work by hand ("turn off airplane mode").
        if (!online(svc) && counts == null && pop == null && two == null && twoMove == null && lane == null && hand == null && msg == null && way == null && hers == null) {
            if (switchWant != null && switchNames != null) {
                running.value = true
                scope.launch {
                    try { reply(flip(svc, switchNames, switchWant).also { Undo.remember(listOfNotNull(Undo.switch(switchNames, switchWant, it)), emptyList()) }.let { if (it.startsWith("I ")) it else "⚡ $it" }) }
                    catch (e: Exception) { reply("⚠ ${e.message}") }
                    finally { running.value = false; mood.value = Mood.Idle }
                }
            } else reply("I'm offline, so I can't think right now 📵 I can still flip switches without internet, like \"turn off airplane mode\".")
            return
        }

        promise = ""
        Router.taskStart()
        planSteps.value = emptyList(); planAt.intValue = 0
        taskStarted.longValue = System.currentTimeMillis(); taskNow.value = said
        running.value = true
        Visits.leave()
        appCtx?.let { c -> background { runCatching { NovaWidget.update(c) } } }
        mood.value = Mood.Thinking
        WakeService.pause()
        val gen = ++runGen
        job = scope.launch {
            try {
                OwnWindow.tidy()
                // Side by side with you, in a window of her own? Not for what's about your own screen, and not when you asked for a window yourself.
                // Messages to people stay on the whole screen, where you see everything she writes. Her exams too: those are about her hands.
                if (pop == null && two == null && twoMove == null && msg == null && !testing && (where != null || way == null && lane == null)) OwnWindow.begin(svc, prompt, where)
                if (otherTime) {
                    setStatus(svc, "changing the alarm")
                    Alarms.move(svc, said)?.let { r ->
                        ActivityLog.log("done", r); ActivityLog.log("result", "⚡ no AI needed"); Undo.remember(emptyList(), listOf("the alarm"))
                        reply("⚡ $r"); return@launch
                    }
                }
                // "Next video", "scroll down": one move of a finger in the app you're in. With her AIs that took many seconds each time.
                (if (fix) null else Smarts.scrolls(own?.canon ?: prompt))?.let { up ->
                    val app = withContext(Dispatchers.Default) { svc.currentPackage() }
                    if (app != null && app != svc.packageName && app in svc.launchableApps() && app != Moments.home(svc)) {
                        setStatus(svc, "scrolling")
                        val r = svc.scroll(null, if (up) "up" else "down")
                        if (!r.startsWith("Couldn't")) {
                            ActivityLog.log("done", r); ActivityLog.log("result", "⚡ no AI needed")
                            reply(if ("looks the same" in r) "⚡ I scrolled, but there's nothing more that way." else if (Regex("(?i)video|reel|short|tiktok|next|previous").containsMatchIn(prompt)) "⚡ There you go!" else "⚡ Scrolled ${if (up) "up" else "down"}.")
                            return@launch
                        }
                    }
                }
                // "Put YouTube on top and my notes below", "close the bottom one".
                (two?.let { t -> Split.apps(svc, t)?.let { (x, y) -> setStatus(svc, "putting two apps next to each other"); Split.open(svc, x, y, t.order) } } ?: twoMove?.let { Split.run(svc, it) })?.let { r ->
                    ActivityLog.log("done", r); ActivityLog.log("result", "⚡ no AI needed"); Undo.clear()
                    reply(if (r.startsWith("I ") || r.startsWith("This screen")) r else "⚡ $r"); return@launch
                }
                if (twoMove == Split.Move.Close || (two != null || twoMove != null) && (cfg.drivers.isEmpty() || !online(svc))) { reply(if (twoMove != null) "There's just one app on the screen." else "I couldn't find both of those apps on this phone."); return@launch }
                // "Open a window for YouTube": floating over the app you're in.
                pop?.let { (app, q) ->
                    setStatus(svc, "opening a window")
                    val r = Popup.open(svc, app, q)
                    ActivityLog.log("done", r); ActivityLog.log("result", "⚡ no AI needed")
                    reply(if ("own window now" in r) "⚡ $r" else r); return@launch
                }
                // "Open TikTok, search for cats, play the first one and scroll to the next": her finger knows that way.
                var laneNote = ""
                lane?.let { l ->
                    val o = VideoLane.run(svc, l) { setStatus(svc, it) }
                    if (o != null && o.left.isEmpty()) {
                        ActivityLog.log("done", "By hand: " + l.moves.joinToString(", ") { Lane.say(it) }); ActivityLog.log("result", "⚡ no AI needed")
                        Undo.clear(); reply("⚡ " + Lane.list(l.moves.map { Lane.say(it) }).replaceFirstChar { it.uppercase() } + "."); return@launch
                    }
                    if (cfg.drivers.isEmpty() || !online(svc)) { reply("I got stuck at this part: ${o?.left?.firstOrNull()?.let { Lane.ask(it) } ?: "open the app first"}. For the rest I need ${if (cfg.drivers.isEmpty()) "an AI key (⚙ Settings)" else "internet"}."); return@launch }
                    if (o != null && o.did.isNotEmpty()) laneNote = "Already done just now by hand: ${o.did.joinToString(", ") { Lane.say(it) }}. Go on from the screen as it is now. Still to do: ${o.left.joinToString(", then ") { Lane.ask(it) }}.\n\n"
                }
                var dropNote = ""
                // Deleting somebody who isn't there: said right away. (Looking for them in the app she once planned to delete the next one in the list.)
                (if (fix) null else Smarts.dropContact(prompt))?.takeIf { Vault.relation(it) == null }?.let { who ->
                    val (there, near) = withContext(Dispatchers.IO) { PhoneData.called(svc, who) to PhoneData.nearly(svc, who) }
                    if (there != null && there.isEmpty()) {
                        ActivityLog.log("done", "Nobody called that in the contacts"); ActivityLog.log("result", "⚡ no AI needed")
                        reply("There's no $who in your contacts, so I didn't delete anyone." + if (near.isEmpty()) "" else " The closest is ${Lane.list(near)}, still there. Tell me if you meant them."); return@launch
                    }
                    // One person called that: she asks, and then does it on their own page.
                    there?.distinct()?.singleOrNull()?.let { name ->
                        val nr = withContext(Dispatchers.IO) { PhoneData.numberOf(svc, name) }?.second?.firstOrNull()
                        val yes = confirm(svc, "Shall I delete $name${if (nr == null) "" else " ($nr)"} from your contacts?", "delete")
                        if (yes.startsWith("The user said NO") || yes.startsWith("No answer")) { ActivityLog.log("done", "$name stays"); reply("Okay, $name stays in your contacts."); return@launch }
                        OwnWindow.widen(svc, "deleting happens with the whole page in sight")
                        setStatus(svc, "deleting $name")
                        if (PhoneData.drop(svc, name)) {
                            ActivityLog.log("act", "by hand: delete $name → gone from the contacts"); ActivityLog.log("done", "Deleted $name from the contacts"); ActivityLog.log("result", "⚡ no AI needed"); Undo.remember(emptyList(), listOf("the contact I deleted"))
                            reply("⚡ $name is gone from your contacts."); return@launch
                        }
                        ActivityLog.log("warn", "By hand: $name is still there"); dropNote = "The user already said yes to deleting $name from the contacts, so don't ask again. You tried it by hand and $name is still there: look at the screen, delete only $name, and check that they're gone.\n\n"
                    }
                }
                // "Look up the number of Bram": it's in the contacts.
                (if (fix) null else Smarts.numberOf(prompt))?.let { who ->
                    withContext(Dispatchers.IO) { PhoneData.numberOf(svc, who) }?.takeIf { it.second.isNotEmpty() }?.let { (n, nr) ->
                        ActivityLog.log("done", "Looked it up in the contacts"); ActivityLog.log("result", "⚡ no AI needed")
                        reply("⚡ $n: ${nr.joinToString(" or ")}"); return@launch
                    }
                }
                // "Set the touch and hold delay to long".
                var choiceNote = ""
                (if (fix || hand != null || msg != null) null else Finder.choice(prompt))?.let { (n, v) ->
                    setStatus(svc, "looking for $n")
                    val r = svc.findChoice(n, v)
                    if (r != null) { ActivityLog.log("done", "By hand: $r"); ActivityLog.log("result", "⚡ no AI needed"); Undo.clear(); reply("⚡ $r"); return@launch }
                    choiceNote = svc.lastFind.let { if (it.isEmpty()) "" else "$it\n\n" }
                    if (cfg.drivers.isEmpty() || !online(svc)) { reply("I couldn't set $n to $v by myself, and for more I need ${if (cfg.drivers.isEmpty()) "an AI key (⚙ Settings)" else "internet"}."); return@launch }
                }
                (if (fix || desk != null) null else Smarts.webSearch(prompt))?.let { (q, browser) ->
                    setStatus(svc, "searching")
                    val r = Skills.run(svc, "web_search", JSONObject().put("query", q).put("browser", browser.orEmpty()))
                    ActivityLog.log("done", "Web search by hand: $r")
                    ActivityLog.log("result", "⚡ no AI needed")
                    reply("⚡ $r")
                    return@launch
                }
                if (counts != null) {
                    setStatus(svc, "counting")
                    withContext(Dispatchers.IO) { runCatching { Usage.answer(svc, counts) }.getOrNull() }?.let {
                        ActivityLog.log("done", "Counted on the phone"); ActivityLog.log("result", "⚡ no AI needed")
                        reply(it); return@launch
                    }
                    if (cfg.drivers.isEmpty()) { reply("I need an AI for that one. Add a free key in ⚙ Settings (Groq or Gemini are easiest)."); return@launch }
                }
                var handNote = choiceNote + dropNote
                var rest = prompt
                if (way != null && msg == null && hand == null) {
                    val n = Ways.go(svc, way)
                    Vault.trail.value = listOf(Vault.NOVA) + way.map { it.id }
                    val to = way.joinToString(" → ") { it.name }
                    if (n == way.size) { ActivityLog.log("done", "Walked $to"); ActivityLog.log("result", "⚡ no AI needed"); reply("⚡ $to"); return@launch }
                    ActivityLog.log("warn", "Walked as far as ${way.take(maxOf(1, n)).joinToString(" → ") { it.name }}")
                    if (cfg.drivers.isEmpty() || !online(svc)) { reply("I know the way ($to), but I couldn't find \"${way[minOf(n, way.lastIndex)].name}\" this time."); return@launch }
                    handNote = "You tried the way you know ($to) and didn't find \"${way[minOf(n, way.lastIndex)].name}\". The app may have changed: look at the screen and find it.\n\n"
                }
                if (msg != null) when (val r = Messenger.send(svc, msg, prompt, goOn?.first?.words ?: true)) {
                    is Messenger.Out.Sent -> {
                        Undo.remember(emptyList(), listOf(Undo.MESSAGE))
                        ActivityLog.log("done", r.said.substringBefore(": “")); ActivityLog.log("result", "⚡ no AI needed")
                        reply("⚡ ${r.said}"); return@launch
                    }
                    is Messenger.Out.Say -> { ActivityLog.log("done", r.said); reply(r.said); return@launch }
                    is Messenger.Out.Stuck -> {
                        ActivityLog.log("warn", "By hand: ${r.why}")
                        if (cfg.drivers.isEmpty() || !online(svc)) { reply("I couldn't finish that message to ${msg.who}: ${r.why}."); return@launch }
                        rest = "Send ${msg.who} this message: \"${msg.text}\""
                        handNote = "The user already said yes to sending it. You started by hand: ${r.why}. Go on from the screen, make sure it's the right person's chat, send it, and don't use send_message again.\n\n"
                    }
                }
                if (hand != null) {
                    val (said2, left) = doByHand(svc, hand)
                    if (left.isEmpty()) {
                        ActivityLog.log("done", "Done by hand: $said2")
                        ActivityLog.log("result", "⚡ no AI needed")
                        val stays = undo?.stays.orEmpty()
                        reply((if (own != null) "🧠 " else "⚡ ") + (if (undo != null) "Put back. " else "") + (if (desk == null || desk.why.isEmpty()) "" else desk.why + " ") + said2 + if (stays.isEmpty()) "" else " (${stays.joinToString(" and ").replaceFirstChar { it.uppercase() }} I set stays; tell me if it should go.)")
                        return@launch
                    }
                    if (!online(svc) || cfg.drivers.isEmpty()) {
                        ActivityLog.log("done", "No AI to take over: $said2")
                        reply((if (left.size < hand.size) "⚡ $said2 " else "") + "I couldn't do this without ${if (cfg.drivers.isEmpty()) "an AI key (⚙ Settings)" else "internet"}: ${left.joinToString(", ") { it.first }}.")
                        return@launch
                    }
                    ActivityLog.log("warn", "By hand: $said2; the rest goes to her AIs")
                    // Only what's left goes to her AIs. With the whole task they undid the half that was done (found on the test phone).
                    if (svc.lastFind.isNotEmpty() && left.any { it.second is Smarts.Hand.Setting }) handNote = svc.lastFind + (if ("closest" in svc.lastFind) " Tap the one that fits and check its switch; don't start scrolling through Settings.\n\n" else "\n\n")
                    if (left.size < hand.size) { rest = left.joinToString(" and ") { it.first }; handNote += "The user asked: \"$prompt\". Already done just now: $said2 Leave that as it is; only the task above is left. In your final answer, mention both.\n\n" }
                }
                if (plainSwitch) {
                    setStatus(svc, "flipping the switch")
                    var r = flip(svc, switchNames!!, switchWant!!)
                    if (r.startsWith("I ") && OwnWindow.widen(svc, "it didn't work in there")) r = flip(svc, switchNames, switchWant)
                    Undo.remember(listOfNotNull(Undo.switch(switchNames, switchWant, r)), emptyList())
                    ActivityLog.log(if (r.startsWith("I ")) "warn" else "done", "Switch by hand: $r")
                    // Done by hand in a few seconds, no AI needed. If that failed, her AIs take over.
                    if (!r.startsWith("I ")) { ActivityLog.log("result", "⚡ no AI needed"); reply("⚡ $r"); return@launch }
                }
                if (hers != null) {
                    (Apprentice.doIt(svc, hers) ?: if (OwnWindow.widen(svc, "it didn't work in there")) Apprentice.doIt(svc, hers) else null)?.let { r -> ActivityLog.log("done", "By herself: ${r.take(120)}"); reply("🧠 $r"); return@launch }
                    if (cfg.drivers.isEmpty() || !online(svc)) { reply("I know this one, but it didn't work just now, and I can't ask my AIs ${if (cfg.drivers.isEmpty()) "without a key" else "without internet"}."); return@launch }
                }
                loop(svc, rest, history, cfg, resume + explain + earlier + laneNote + handNote)
            } catch (e: CancellationException) {
                ActivityLog.log("done", "Stopped by the user.")
                // stop() already said it; a stopped task finishing late mustn't answer in the middle of the next one.
                if (gen == runGen) reply("Stopped.")
            } catch (e: Exception) {
                ActivityLog.log("error", e.toString())
                reply("⚠ ${e.message ?: "Something went wrong."}")
            } finally {
                // Quietly learn from this conversation in the background.
                // (Stopped, and a new task already running: the last message belongs to that one.)
                val answer = if (gen != runGen) "Stopped." else messages.lastOrNull()?.takeIf { !it.fromUser }?.text.orEmpty()
                val ctx = svc.applicationContext
                // Into her diary: what she did, how long it took, and her verdict on herself.
                val failed = answer.startsWith("⚠") || answer.startsWith("Stopped") || answer.startsWith("I used my") || !answer.startsWith("I think so, but") &&
                    Regex("(?i)\\b(couldn'?t|can'?t|unable|sorry|failed)\\b").containsMatchIn(answer.take(120))
                if (gen == runGen) runCatching { Helped.stop(ctx); Notebook.rest(ctx); OwnWindow.end(svc, !failed && !answer.startsWith("Stopped") && !answer.trimEnd().endsWith("?"), prompt) }
                // In a test nothing is kept: no diary, no habits, nothing learned about you.
                if (testing) { if (gen == runGen) { running.value = false; status.value = ""; mood.value = Mood.Idle; AgentService.instance?.hideOverlay() }; return@launch }
                if (!answer.startsWith("Stopped")) outcome.value = !failed to System.currentTimeMillis()
                Diary.write(if (msg != null) "Message to ${msg.who}" else prompt, secs(), lastSteps.size, failed, messages.lastOrNull()?.takeIf { !it.fromUser }?.id, promise)
                Stats.taskDone(ctx)
                background { runCatching { Growth.check(ctx) } } // did she earn a new look?
                background { runCatching { Room.check(ctx) }; runCatching { Soul.grow(ctx) } } // something new for her room, or a wish; and what it all made of her
                Mishaps.lastMsg.value = null
                if (msg == null && gen == runGen && !answer.startsWith("Stopped")) {
                    if (failed) { Mishaps.note(ctx, prompt, lastSteps, answer); Mishaps.lastMsg.value = messages.lastOrNull()?.takeIf { !it.fromUser }?.id }
                    else Mishaps.solved(ctx, prompt)
                }
                if (asked && !failed && gen == runGen) { spotHabit(ctx, prompt); Moments.asked(ctx, prompt) }
                // One plain thing was all it took: next time she knows herself what that sentence means.
                if (asked && !failed && gen == runGen && !fix && own == null && hand == null && msg == null && resume.isEmpty()) { val a = acts.toList(); background { runCatching { OwnBrain.saw(ctx, prompt, a) } } }
                // A failed task teaches her something even when nobody corrects her.
                val steps = lastSteps
                if (failed && !answer.startsWith("Stopped") && !answer.trimEnd().endsWith("?") && steps.size >= 3) scope.launch(Dispatchers.IO) {
                    Learner.lesson(ctx, cfg, prompt, steps, "(Nobody said anything: the task FAILED. Nova's last words: \"${answer.take(200)}\")")
                }
                // (A message she sent by hand stays between you, her and that person: no AI reads along.)
                if (prompt.length > 12 && !(msg != null && lastSteps.isEmpty())) scope.launch(Dispatchers.IO) {
                    val recent = history.takeLast(4).joinToString("\n") { (if (it.fromUser) "User: " else "Nova: ") + it.text.take(300) }
                    Learner.reflect(ctx, cfg, "$recent\nUser: ${if (said == prompt) prompt else "$said (task: $prompt)"}\nNova: $answer", lastSteps)
                }
                background { runCatching { NovaWidget.update(ctx) } }
                if (gen == runGen) {
                    running.value = false
                    status.value = ""
                    if (mood.value == Mood.Thinking || mood.value == Mood.Acting) mood.value = Mood.Idle
                    WakeService.resumeWhenQuiet()
                    AgentService.instance?.hideOverlay()
                }
            }
        }
    }

    /**
     * Does [jobs] one after the other without any AI, each one checked on screen.
     * Returns what she did in words, and the jobs that didn't work (the AIs take those).
     */
    private suspend fun doByHand(svc: AgentService, jobs: List<Pair<String, Smarts.Hand>>): Pair<String, List<Pair<String, Smarts.Hand>>> {
        val said = ArrayList<String>()
        val left = ArrayList<Pair<String, Smarts.Hand>>()
        val back = ArrayList<Pair<String, Smarts.Hand>>(); val stays = ArrayList<String>() // for "undo"
        var numberWas: String? = null
        val todo = ArrayDeque(jobs); val again = HashSet<String>()
        while (todo.isNotEmpty()) {
            val job = todo.removeFirst(); val j = job.second; val inThere = OwnWindow.want && OwnWindow.whole.isEmpty()
            // Filling in people and appointments: with the whole form in sight.
            if (j is Smarts.Hand.Contact || j is Smarts.Hand.NewNumber || j is Smarts.Hand.Errand) OwnWindow.widen(svc, "a form")
            // "A bit bigger", "a bit darker": done twice is too much, so not first in there and then again.
            if (j is Smarts.Hand.TextSize || j is Smarts.Hand.Dim) OwnWindow.widen(svc, "one step at a time")
            // Android's brightness slider comes across the whole screen anyway.
            if (j is Smarts.Hand.Brightness) OwnWindow.widen(svc, "the brightness slider wants the whole screen")
            val wayBack = if (j is Smarts.Hand.Skill) Undo.before(svc, j.name, j.args) else null
            val timeoutWas = if (j is Smarts.Hand.ScreenTimeout) Undo.timeout(svc) else null
            val r: String? = when (j) {
                is Smarts.Hand.Switch -> {
                    setStatus(svc, "flipping the switch")
                    flip(svc, j.names, j.on).let { a -> a.takeIf { it.startsWith("Turned") || it.contains(" already ") || it.startsWith("Power saving") } ?: null.also { ActivityLog.log("info", "The switch: ${a.take(120)}") } }
                }
                is Smarts.Hand.Setting -> { setStatus(svc, "looking for ${j.name}"); svc.settingsSwitch(j.name, j.on) }
                is Smarts.Hand.Brightness -> {
                    setStatus(svc, "setting the brightness")
                    var at: Int? = null
                    for (go in 0..(if (OwnWindow.want && OwnWindow.whole.isEmpty()) 0 else 2)) { // a slow phone shows the slider, or where it is now, a moment too late: look again
                        svc.arrive { Skills.run(svc, "open_settings", JSONObject().put("page", "display")) }
                        val out = svc.setSlider(null, j.percent, "brightness")
                        at = Regex("is now at (\\d+)%").find(out)?.groupValues?.get(1)?.toIntOrNull()
                        if (at != null && kotlin.math.abs(at - j.percent) <= 5) break
                        ActivityLog.log("info", "Brightness, try ${go + 1}: ${out.take(120)}")
                    }
                    if (at != null && kotlin.math.abs(at - j.percent) <= 5) "Brightness is at $at%." else null
                }
                is Smarts.Hand.Dim -> {
                    setStatus(svc, "setting the brightness")
                    var was: Int? = null
                    for (go in 0..1) { if (was != null) break
                    svc.arrive { Skills.run(svc, "open_settings", JSONObject().put("page", "display")) }
                    was = svc.sliderAt("brightness")
                    // Android keeps it one tap further, behind "Brightness level".
                    if (was == null && svc.findAndClick("Brightness level", searchList = false).startsWith("Done")) for (t in 0 until 8) { delay(300); was = svc.sliderAt("brightness"); if (was != null) break }
                    if (was == null) ActivityLog.log("info", "Brightness, try ${go + 1}: no slider yet") }
                    val to = was?.let { if (j.up) minOf(100, it + 25) else minOf(it, maxOf(5, it - 30)) }
                    if (was != null && was == to) "The brightness is already as ${if (j.up) "high" else "low"} as I'd put it ($was%)."
                    else to?.let { svc.setSlider(null, it, "brightness") }?.let { Regex("is now at (\\d+)%").find(it) }?.groupValues?.get(1)?.toIntOrNull()
                        ?.takeIf { (it > was!!) == j.up && it != was }?.let { "Brightness is at $it% now (it was $was%)." }
                }
                is Smarts.Hand.Brief -> {
                    setStatus(svc, "making your brief")
                    withContext(Dispatchers.IO) { Brief.text(svc) }
                }
                is Smarts.Hand.OpenApp -> svc.openApp(j.name).takeIf { it.startsWith("Opened") }
                is Smarts.Hand.Errand -> {
                    setStatus(svc, "looking it up")
                    Desk.run(svc, j.job)?.let { d -> back.addAll(d.back); stays.addAll(d.stays); d.said }
                }
                is Smarts.Hand.ScreenTimeout -> {
                    setStatus(svc, "setting the screen timeout")
                    suspend fun onPage(): String? {
                        svc.arrive { Skills.run(svc, "open_settings", JSONObject().put("page", "screen_timeout")) }
                        val list = svc.read()
                        if (!svc.findAndClick("Screen timeout").startsWith("Done")) return null
                        svc.settledScreen(before = list)
                        return svc.setSwitchNamed(listOf(j.option), true)?.takeIf { it.startsWith("Turned") || it.contains(" already ") }
                            ?.let { if (it.startsWith("Turned")) "Screen timeout is ${j.option} now." else "Screen timeout was already ${j.option}." }
                    }
                    // (You can touch your own app just when she's choosing, and then her window is out of sight for a moment; or a busy phone shows the page too late: once more.)
                    (onPage() ?: onPage() ?: svc.findChoice("screen timeout", j.option)?.let { if ("already" in it) "Screen timeout was already ${j.option}." else "Screen timeout is ${j.option} now." })?.takeIf {
                        // The dot stood there, and the phone itself still had the old time (seen once on a test phone). The phone has the last word.
                        fun took() = Undo.timeout(svc).let { now -> now == null || now == j.option }
                        for (t in 0 until 10) { if (took()) break; delay(300) }
                        took().also { ok -> if (!ok) ActivityLog.log("warn", "The screen timeout says ${j.option}, but the phone still has ${Undo.timeout(svc)}") }
                    }
                }
                is Smarts.Hand.TextSize -> {
                    setStatus(svc, "changing the text size")
                    svc.arrive { Skills.run(svc, "open_settings", JSONObject().put("page", "text_size")) }
                    var was = svc.sliderAt("Font size")
                    // Samsung: the slider is one page further, behind "Font size and style".
                    if (was == null && svc.findAndClick("Font size").startsWith("Done")) { svc.settledScreen(); was = svc.sliderAt("Font size") }
                    if (was == null) null else {
                        if (!svc.findAndClick(if (j.bigger) "Make larger" else "Make smaller", searchList = false).startsWith("Done")) svc.stepSlider("Font size", j.bigger)
                        var now: Int? = null
                        for (t in 0 until 20) { delay(300); now = svc.sliderAt("Font size"); if (now != null && now != was) break }
                        if (now != null && (now > was) == j.bigger) "Text is one step ${if (j.bigger) "bigger" else "smaller"} now (font size $now%). Ask again for more." else null
                    }
                }
                is Smarts.Hand.AppNotifications -> {
                    setStatus(svc, "notifications for ${j.app}")
                    val opened = svc.arrive { Skills.run(svc, "open_settings", JSONObject().put("page", "app_notifications").put("app", j.app)) }
                    // Only on that app's own page; and only its main switch.
                    if (!opened.contains("app notifications")) null
                    else svc.setSwitchNamed(listOf("all ${j.app} notifications", "allow notifications", "show notifications"), j.on)
                        ?.takeIf { it.startsWith("Turned") || it.contains(" already ") }
                }
                is Smarts.Hand.Skill -> Skills.run(svc, j.name, j.args).takeIf { Smarts.ONE_SHOT_OK.containsMatchIn(it) }
                is Smarts.Hand.NewNumber -> {
                    setStatus(svc, "updating ${j.name}")
                    numberWas = null
                    PhoneData.newNumber(svc, j.name, j.phone)?.let { (who, was) -> numberWas = was; "$who's number is ${j.phone} now (it was $was)." }
                }
                is Smarts.Hand.Contact -> {
                    setStatus(svc, "adding ${j.name}")
                    saveContact(svc, JSONObject().put("name", j.name).put("phone", j.phone))
                }
            }
            ActivityLog.log("act", "by hand: ${job.first} → ${r ?: "didn't work"}")
            // One job that fails doesn't hold up the others (an alarm still gets set when the brightness won't budge).
            // In her own window: then first once more on the whole screen, where she can do more.
            if (r == null) { if (OwnWindow.widen(svc, "it didn't work in there") || inThere && again.add(job.first)) todo.addFirst(job) else left.add(job); continue }
            said.add(r)
            when (j) {
                is Smarts.Hand.Switch -> { if (r.contains("Power saving off")) stays.add("Power saving"); Undo.switch(j.names, j.on, r) }
                is Smarts.Hand.Setting -> if (r.startsWith("Turned")) "turn ${if (j.on) "off" else "on"} ${j.name}" to j.copy(on = !j.on) else null
                is Smarts.Hand.AppNotifications -> if (r.startsWith("Turned")) "turn ${if (j.on) "off" else "on"} notifications for ${j.app}" to j.copy(on = !j.on) else null
                is Smarts.Hand.Brightness, is Smarts.Hand.Dim -> svc.sliderWas?.let { "set the brightness to $it%" to Smarts.Hand.Brightness(it) }
                is Smarts.Hand.TextSize -> "make the text ${if (j.bigger) "smaller" else "bigger"}" to Smarts.Hand.TextSize(!j.bigger)
                is Smarts.Hand.ScreenTimeout -> timeoutWas?.takeIf { it != j.option }?.let { "set the screen timeout to $it" to Smarts.Hand.ScreenTimeout(it) }
                is Smarts.Hand.Skill -> { Undo.stays(j.name)?.let { stays.add(it) }; wayBack }
                is Smarts.Hand.Contact -> { stays.add("the contact"); null }
                is Smarts.Hand.NewNumber -> numberWas?.let { "change ${j.name}'s number to $it" to Smarts.Hand.NewNumber(j.name, it) }
                else -> null
            }?.let { back.add(it) }
        }
        // A brief or opening an app changes nothing, so the change before it can still be undone.
        if (jobs.any { (_, j) -> j !is Smarts.Hand.Brief && j !is Smarts.Hand.OpenApp && !(j is Smarts.Hand.Errand && Desk.looks(j.job)) }) Undo.remember(back, stays)
        // A brief is several lines: on its own lines, after the rest.
        return said.sortedBy { if ('\n' in it) 1 else 0 }.let { l -> l.filter { '\n' !in it }.joinToString(" ") + l.filter { '\n' in it }.joinToString("") { "\n$it" } }
            .trim().ifEmpty { "nothing yet" } to left
    }

    /** A switch by hand. Power saving can hold dark mode on: then she asks before she turns that off as well. */
    private suspend fun flip(svc: AgentService, names: List<String>, on: Boolean): String {
        if (on || "dark theme" !in names || !svc.powerSaving() || !svc.isDark()) return svc.quickSwitch(names, on)
        if (Samsung.isSamsung) svc.lightOrDark(false, android.content.Intent(android.provider.Settings.ACTION_DISPLAY_SETTINGS), svc::isDark)?.let { return it }
        if (!confirm(svc, "Power saving is on, and it keeps dark mode on. Shall I turn Power saving off too?", "side_setting").startsWith("The user said YES"))
            return "Power saving is keeping dark mode on, so I left both as they were."
        setStatus(svc, "flipping the switch")
        svc.quickSwitch(listOf("battery saver", "power saving"), false)
        for (t in 0 until 8) { if (!svc.powerSaving()) break; delay(250) }
        if (svc.powerSaving()) return "Power saving wouldn't turn off, and it's keeping dark mode on."
        val r = svc.quickSwitch(names, false)
        return if (r.startsWith("Turned") || r.contains(" already ")) "Turned dark mode off, and Power saving off for it." else "Power saving is off now, but dark mode is still on."
    }

    /** Notes what you asked and when; if it has become a habit, she offers to take it over. */
    private fun spotHabit(c: android.content.Context, task: String) = runCatching {
        Habits.note(c, task)
        Habits.maybeOffer(c, task)?.let { h ->
            say(Habits.question(h)) { id -> Habits.offer.value = h; Habits.offerMsg.value = id }
            ActivityLog.log("ai", "Habit spotted: ${h.task} at ${h.time} (${h.days})")
        }
    }

    /** Set by a routine: this run isn't something you asked for just now. */
    @Volatile internal var quietRun = false

    /** Only the tools this task can use (see [ToolPick]): smaller, faster requests that stay under the free limits. */
    internal fun toolsFor(task: String): JSONArray {
        val want = ToolPick.names(task) + if (appCtx?.let { runCatching { Ways.known(it, task) }.getOrDefault(false) } == true) setOf("go_to") else emptySet()
        val out = JSONArray()
        for (i in 0 until TOOLS.length()) TOOLS.getJSONObject(i).let { if (it.getString("name") in want) out.put(it) }
        return out
    }

    /** Test hooks (phone tests on GitHub): a scripted brain instead of a real AI, and no other AI calls. */
    /** Tests: a planner that answers with fixed steps instead of asking an AI. */
    @Volatile internal var testPlanner: ((String) -> List<String>)? = null
    @Volatile internal var testBrain: ((first: String) -> Brain)? = null
    @Volatile internal var offline = false

    private fun makeBrain(driver: String, cfg: AiConfig, system: String, first: String, canFailOver: Boolean, tools: JSONArray, fast: Boolean = false): Brain {
        testBrain?.let { return it(first) }
        if (driver == "gemini") return GeminiBrain(cfg.geminiKey, cfg.geminiModel, system, tools, first, retries = if (canFailOver) 1 else 3)
        val decl = JSONArray(tools.toString())
        if (cfg.geminiKey.isNotBlank()) decl.put(ASK_GEMINI)
        if (driver == "groq") return GroqBrain(cfg.groqKey, cfg.groqModel, system, decl, first)
        val def = Providers.byId(driver)!!
        val key = cfg.extra[driver].orEmpty()
        val ctx = appCtx
        return OpenAiBrain(def.name + if (fast) " (quick)" else "", { m, t -> Providers.chat(ctx, def, key, m, t, fast) }, system, decl, first, withToolName = driver == "mistral")
    }

    /** Everything you asked in this chat, in order: she sees only the last messages, and once "remembered" the wrong one. */
    private fun askedToday(): String {
        val l = messages.toList(); val out = ArrayList<String>()
        for ((i, m) in l.withIndex()) if (m.fromUser && i < l.lastIndex) out.add("\"${m.text.take(120)}\" → you answered: ${l.drop(i + 1).takeWhile { !it.fromUser }.joinToString(" ") { it.text.take(140) }.ifEmpty { "(nothing)" }}")
        val shown = out.filter { m -> appCtx?.let { Vault.hides(it, m) } != true }.takeLast(25)
        return if (shown.isEmpty()) "" else "What the user asked in this chat, in order (the newest question not counted). Answer from this list and be honest about what failed (\"Stopped\", \"without finishing\" and errors mean you did NOT do it):\n" +
            (if (out.size > shown.size) "(the first ${out.size - shown.size} are not shown)\n" else "") + shown.withIndex().joinToString("\n") { "${it.index + 1 + out.size - shown.size}. ${it.value}" } + "\n\n"
    }

    /** What an AI reads first: the task, what was said before, and what she remembers about jobs like this. */
    private suspend fun firstWords(svc: AgentService, prompt: String, history: List<ChatMsg>, resume: String): String = buildString {
        append("Task: ").append(prompt).append("\n")
        Smarts.language(prompt)?.let { append("(The user wrote this in ").append(it).append(": every word you say to them is in ").append(it).append(", whatever language names or other texts are in.)\n") }
        if (Smarts.ownList(prompt)) append("(Lists are your own: list_add, list_show, list_done, list_remove. Not the calendar, not a notes app." + (if (Smarts.secondThought(prompt)) " The user changes their mind in this message: only the final version goes on the list." else "") + ")\n")
        append("\n")
        append(resume)
        if (history.isNotEmpty()) {
            append("Recent conversation (the last few messages only. It tells you what \"it\" or \"that\" means. Those jobs are over: only the Task above is yours now):\n")
            history.forEach { append(if (it.fromUser) "User: " else "Nova: ").append(it.text.take(300)).append('\n') }
            append('\n')
        }
        if (Smarts.asksBack(prompt)) append(askedToday())
        append(Vault.forPrompt(svc, prompt))
        append(Ways.forPrompt(svc, prompt))
        append(Procedures.matching(svc, prompt))
        append(PhoneSchool.hint(svc, prompt))
        append(Diary.forPrompt(prompt))
        if (Diary.owesPromise(prompt)) append("You were told off for a task like this before. Start your FIRST reply with one line \"Promise: <exactly what you'll do better this time>\". You'll be judged on keeping it.\n\n")
        append("Installed apps: ").append(svc.appList()).append("\n\n")
        append("Screen:\n")
    }

    private class Thought(val turn: Turn, val driver: String, val brain: Brain)
    /** One answer from her AI. [other] makes the next AI ready, for when this one is slow. */
    private suspend fun thinkOnce(brain: Brain, driver: String, drivers: List<String>, other: (String, Boolean) -> Brain): Thought {
        val t0 = System.currentTimeMillis()
        val main = CoroutineScope(Dispatchers.IO).async { runCatching { brain.next() } }
        // Much slower than usual? Ask the next best AI as well and go with whoever answers first.
        // One slow answer used to hold up the whole task (up to 40s, found on the test phone).
        val patience = (Router.health(driver).ms * 2).toLong().coerceIn(4_500, 8_000)
        var r = withTimeoutOrNull(patience) { main.await() }
        // NVIDIA has a quick model of its own with no daily limit: that one first, so Groq's few free uses last.
        val quickToo = driver == "nvidia" && !brain.name.endsWith("(quick)")
        val alt = if (r == null && testBrain == null && quickToo) driver else if (r == null && testBrain == null) Router.rank(drivers - driver, ::isUp) { downUntil[it] ?: 0L }.firstOrNull(::isUp) else null
        if (alt != null) {
            val b2 = other(alt, quickToo)
            val t2 = System.currentTimeMillis()
            val second = CoroutineScope(Dispatchers.IO).async { runCatching { b2.next() } }
            val (first2, won2) = select<Pair<Result<Turn>, Boolean>> { main.onAwait { it to false }; second.onAwait { it to true } }
            val rest = if (first2.isSuccess) null else if (won2) main.await() to false else second.await() to true
            val (res, isSecond) = if (rest != null && rest.first.isSuccess) rest else first2 to won2
            if (isSecond && res.isSuccess) {
                ActivityLog.log("info", "${brain.name} was slow, so ${b2.name} took over")
                val broke = if (main.isCompleted) main.await().exceptionOrNull() else null
                if (broke != null && alt != driver) markDown(driver, broke.message)
                Router.record(driver, broke == null, System.currentTimeMillis() - t0, broke?.message) // just slow isn't broken
                Router.record(alt, true, System.currentTimeMillis() - t2)
                return Thought(res.getOrThrow(), alt, b2)
            }
            second.takeIf { it.isCompleted }?.await()?.exceptionOrNull()?.let { e -> if (alt != driver) markDown(alt, e.message); Router.record(alt, false, System.currentTimeMillis() - t2, e.message) }
            r = if (isSecond) main.await() else res
        }
        return Thought((r ?: main.await()).getOrThrow().also { Router.record(driver, true, System.currentTimeMillis() - t0) }, driver, brain)
    }

    /** The tools that only look or ask. */
    private suspend fun lookTool(svc: AgentService, cfg: AiConfig, prompt: String, call: Call): String = when (call.name) {
        "look_at_screen" -> { setStatus(svc, "looking"); lookAtScreen(svc, cfg, prompt, call.args.optString("question")) }
        "ask_gemini" -> { setStatus(svc, "asking Gemini"); askGemini(cfg, prompt, call.args.optString("question")) }
        "look_at_photo" -> { setStatus(svc, "looking at your photo"); Photos.look(svc, cfg, prompt, Extras.kindOf(call.args.optString("kind")), call.args.optString("question")) }
        "use_camera" -> { setStatus(svc, "waiting for your photo"); Camera.look(svc, cfg, prompt, call.args.optString("question")) }
        "look_up" -> { setStatus(svc, "looking it up"); lookUp(cfg, call.args.optString("question")) }
        else -> confirm(svc, call.args.optString("question"), call.args.optString("kind"))
    }

    private suspend fun goTo(svc: AgentService, a: JSONObject, walk: Ways.Walk): String {
        val path = Ways.find(svc, a.optString("app"), a.optString("place"))
        return if (path == null) "Unknown place. Open the app and find it yourself."
        else {
            val n = Ways.go(svc, path)
            if (n == path.size) { walk.walked(path, svc.read()); "Done. You're at ${path.joinToString(" > ") { it.name }}." }
            else "Couldn't get further than ${path.take(maxOf(1, n)).joinToString(" > ") { it.name }}: look at the screen and go on from there yourself."
        }
    }

    /** Checks a switch really changed (found on the test phone: a tap on a sliding panel missed, and she said "it's on"). */
    private suspend fun switched(svc: AgentService, id: Int, label: String, was: Boolean, r: String, step: String?, recipe: ArrayList<String>, flipped: ArrayList<String>): String {
        var now: Boolean? = null
        for (t in 0 until 8) { delay(350); now = svc.switchStateNow(id); if (now != was) break }
        val mine = recipe.isNotEmpty() && recipe.last() == step; val old = if (was) "on" else "off"; val new = if (was) "off" else "on"
        if (now == was) {
            if (mine) recipe.removeAt(recipe.size - 1)
            return "Tapped, but \"$label\" is still $old: the tap didn't change it. Look at the screen and try again."
        }
        // Remembered as "set it to on", never as "tap it": tapping again would turn it back off.
        if (mine) recipe[recipe.size - 1] = "switch \"$label\" $new"
        flipped.add("$label: $new")
        return "$r You switched \"$label\" $new (it was $old before)."
    }

    private suspend fun cleanShot(svc: AgentService): String? { WorkOverlay.setHidden(true); delay(60); return try { svc.screenshotJpeg() } finally { WorkOverlay.setHidden(false) } }

    private suspend fun backTo(svc: AgentService, app: String?): String { if (app != null) svc.openApp(app); return svc.settledScreen(app) }

    /** The look before "done": what the screen says, what the phone itself says, and all she has seen. */
    private suspend fun lastCheck(svc: AgentService, cfg: AiConfig, prompt: String, progress: List<String>, last: String, track: PlanTrack, before: Proof.Before, seen: Looked, raw: String, pressed: String?): Check? =
        analyze(svc, cfg, prompt, progress, last, svc.settledScreen(), finishing = true, doneWhen = track.doneWhen, plan = track, facts = Proof.facts(svc, before), saw = seen.render(raw, 5000), pressed = pressed)

    private suspend fun loop(svc: AgentService, prompt: String, history: List<ChatMsg>, cfg: AiConfig, resume: String = "") {
        Wallet.task = prompt; Wallet.reset()
        val first = firstWords(svc, prompt, history, resume)

        // Muscle memory: a task she's done before runs straight from the learned steps,
        // then the AI only checks the result (one call instead of many).
        val clock = Stopwatch()
        // Easy tasks ("open YouTube", "turn on the flashlight") take the fast lane:
        // no planner and no extra checks. Only real multi-step tasks get them.
        var complex = isComplex(prompt)
        var already = ""
        var replayed: List<String> = emptyList()
        Procedures.replayable(svc, prompt)?.let { r ->
            val done = clock.time("memory") { replay(svc, r) }
            replayed = done
            if (done.any(Undo::changes)) Undo.clear()
            lastSteps = done.map { "from memory: $it" } // so a correction can teach her a lesson about it
            // Practice makes perfect: a skill that worked before and replayed fully needs no AI at all.
            // (Not when the user wants to hear something: then she has to look and answer.)
            if (done.size == r.steps.size && r.uses >= 2 && !r.part && !Smarts.wantsAnswer(prompt)) {
                Procedures.used(svc, r)
                ActivityLog.log("done", "Muscle memory: did all ${done.size} learned steps, no AI needed")
                ActivityLog.log("result", clock.report() + aisUsed())
                reply("Done ✓")
                return
            }
            if (done.size == r.steps.size && !r.part) Procedures.used(svc, r)
            if (done.isNotEmpty()) {
                ActivityLog.log("ai", "Muscle memory: did ${done.size}/${r.steps.size} learned steps without AI")
                already = "\nAlready done just now, from a skill you learned: " + done.joinToString(" → ") +
                    "\nLook at the screen: if the task is complete, finish right away. Otherwise continue from here.\n\n"
            }
        }
        val beside = if (testing) null else Apprentice.beside(svc, prompt)
        // An app where her own eyes earned it: the first steps are hers, her AI goes on from there.
        if (beside != null && replayed.isEmpty() && resume.isEmpty()) OwnEyes.drive(svc, prompt)?.let { replayed = it; already = "\nAlready done just now: " + it.joinToString(" → ") + "\nLook at the screen and go on from here. If it isn't the right place, go back.\n\n" }
        val tips = Mishaps.forPrompt(svc, prompt) + Procedures.tipsFor(svc, prompt + " " + (svc.currentPackage() ?: ""))

        // Planner: the stronger AI thinks the task through once; the fast one does the steps.
        // Her plan is tracked step by step and shown after every action, with her notes, so it never fades away.
        val track = PlanTrack.empty()
        track.listener = { st, at -> onMain { planSteps.value = st; planAt.intValue = at } }
        val startScreen = svc.read()
        val seenAll = Looked(carried?.takeIf { it.task == prompt }?.seen.orEmpty()).apply { add(startScreen) }
        // The plan is made alongside her first steps: she waits a few seconds for it, then starts without it and
        // follows it from the moment it arrives. Found on the test phone: planning often spent its whole 10s and
        // gave up, with her standing still the whole time.
        var pendingPlan: kotlinx.coroutines.Deferred<Plan?>? = null
        val before = Proof.before(svc)
        val from = carried?.takeIf { it.task == prompt }; carried = null
        if (from != null) {
            track.back(from); complex = true
            ActivityLog.log("ai", "Back to my notebook: ${from.notes.size} notes" + if (from.steps.isEmpty()) "" else ", step ${minOf(from.at + 1, from.steps.size)} of ${from.steps.size}")
        }
        if (already.isEmpty() && complex && track.steps.isEmpty()) {
            setStatus(svc, "planning")
            val d = CoroutineScope(Dispatchers.IO).async { makePlan(svc, cfg, prompt, history, "Screen now:\n" + startScreen.take(1500)) }
            val p = clock.time("planning") { withTimeoutOrNull(PLAN_WAIT) { d.await() } }
            if (p != null) {
                track.replace(p.steps, p.doneWhen)
                ActivityLog.log("ai", "Plan: " + p.steps.joinToString(" → ") + if (p.doneWhen.isNotBlank()) " (done when: ${p.doneWhen})" else "")
            } else if (!d.isCompleted) {
                ActivityLog.log("ai", "Starting without waiting for the plan")
                pendingPlan = d
            }
        }
        val planText = track.render().let { if (it.isEmpty()) "" else it + "\n\n" }
        var replans = 0

        // The fastest AI that's up drives; whenever one is busy or out of free use, the next one takes over.
        val drivers = cfg.drivers
        var driver = Router.rank(drivers, ::isUp) { downUntil[it] ?: 0L }.first()
        var swaps = 0
        fun canSwitch() = drivers.size > 1 && swaps < drivers.size * 3
        val system = systemPrompt(svc, prompt)
        val tools = toolsFor(prompt + " " + history.takeLast(2).joinToString(" ") { it.text.take(200) })
        var brain = makeBrain(driver, cfg, system, first.replace("\n\nScreen:\n", "\n\n$tips$planText${already}Screen:\n") + startScreen, canSwitch(), tools)
        fun handover(progress: List<String>, screen: String = svc.readScreen()) = first.replace("\n\nScreen:\n", "\n\n$tips${track.render().let { if (it.isEmpty()) "" else it + "\n\n" }}Screen:\n") +
            screen + (if (progress.isEmpty()) "" else seenAll.render(screen).let { if (it.isEmpty()) "" else "\n\n$it" }) + if (progress.isEmpty()) "" else "\n\nAlready done in this task (action → result):\n" + progress.takeLast(12).joinToString("\n")
        val progress = ArrayList<String>()
        // Steps that changed something, kept as a recipe if the task succeeds.
        val walk = Ways.Walk() // where she goes in apps: new places become nodes in her vault
        val recipe = ArrayList<String>(replayed) // the steps memory already did belong to the recipe too
        var lastScreen = startScreen
        var lastScreenRaw = startScreen
        var signInSeen = 0
        var appErrors = 0
        var emptySearches = 0; var emptyIn = ""
        var skipCheck = false
        var unchosen = 0
        var lastLook = "" // what her eyes last said (errors drawn on screen aren't in the text)
        // A question answered straight from the phone's own data (apps, calendar, calls…) needs no screen check.
        var dataAnswered = false
        var dataSaid = "" // what her last look-up said, in case her AI can't put it into words
        var noProof = 0
        var forgotOnce = false; var calSaid = ""; var listed = ""; var unsavedNumber = 0; var quitOnce = false; var calendarSeen = false
        var sameScreen = 0
        var stuck = 0
        val seenScreens = HashSet<Int>()
        val loopStart = System.currentTimeMillis()
        var newAt = loopStart // when she last saw a screen she hadn't seen in this task
        val recentActions = ArrayList<String>()
        var lastAutoLook = -10
        var usedUi = false
        var finishRejects = 0
        var nudges = 0
        var didSomething = replayed.isNotEmpty() // any real action (a tap, an app, a skill like flashlight), not just reading
        var uiActions = 0
        val sidesOk = HashSet<String>() // big settings the user said may change for this
        val moves = ArrayList<String>() // only for noticing that she's wandering through Settings
        val flipped = ArrayList<String>() // switches she changed herself in this task ("Dark theme: on")
        val refused = ArrayList<String>() // switches she was told to leave alone
        var checking = checkOn(svc) && complex
        ActivityLog.log("ai", "${brain.name} drives with ${tools.length()} tools (${Router.describe(driver)})" + if (canSwitch()) " · ${drivers.size - 1} backup${if (drivers.size > 2) "s" else ""}" else "")

        Helped.start(svc)
        var helpScreen = "" // how it looked a step ago
        var tried = "" // what she kept pressing while nothing happened
        // Kept however she ends the task. It used to be only with the finish tool, and NVIDIA mostly ends by just
        // answering, so she hardly ever learned anything.
        fun learn(answer: String) {
            val worked = recipe.isNotEmpty() && !answer.trimEnd().endsWith("?") && finishRejects < 2 &&
                !Regex("(?i)couldn[’']?t|can[’']?t|cannot|unable|sorry|not able|failed|didn[’']?t|sign in").containsMatchIn(answer)
            // (If the AI added nothing to what memory did, the skill was already counted.)
            if (worked && testing) triedWay = prompt to recipe.toList()
            if (worked && !testing && recipe != replayed && !Talk.isCorrected(prompt)) Procedures.add(svc, prompt, recipe.toList())
            if (worked || Apprentice.text.isNotEmpty()) beside?.worked(answer, recipe.toList(), brain.name)
            if (worked) runCatching { walk.keepIn(svc) }.getOrDefault(0).let { n -> if (n > 0) ActivityLog.log("ai", "Vault: $n new ${if (n == 1) "place" else "places"} on my map") }
        }

        // Big jobs: she writes down where she is after every step, and gets more steps as long as she's getting somewhere.
        val keeps = !OwnTest.running.value && !Vault.secret(prompt)
        fun write(busy: Boolean) { if (keeps && (complex || progress.size >= 4)) Notebook.write(svc, Notebook.Page(prompt, track.steps, track.at, track.doneWhen, track.notes.toList(), progress.toList(), System.currentTimeMillis(), busy, seenAll.render("", 2000).substringAfter('\n', "").takeIf { !Vault.secret(it) }.orEmpty())) }
        var may = Notebook.FIRST; var hadScreens = 0; var hadNotes = track.notes.size; var hadAt = track.at
        var works = svc.currentPackage() // the app she's working in
        val watchful = Between.why(svc) == null
        val twice = HashSet<String>(); var asked = 0; var looked = 0; var compared = 0; var summed = false; var doubt = "" // what her last check couldn't see
        acts.clear()
        var step = 0
        while (true) {
            if (step >= may) {
                if (!Notebook.goOn(step, (System.currentTimeMillis() - loopStart) / 60_000, seenScreens.size - hadScreens, track.notes.size - hadNotes, track.at - hadAt)) break
                may = minOf(may + Notebook.MORE, Notebook.MOST); hadScreens = seenScreens.size; hadNotes = track.notes.size; hadAt = track.at
                ActivityLog.log("ai", "Big job: $step steps so far and still getting somewhere, so I go on")
            }
            step++
            setStatus(svc, "thinking…")
            beside?.thinks()
            val t0 = System.currentTimeMillis()
            var turn = try {
                clock.time("thinking") { thinkOnce(brain, driver, drivers) { who, quick -> makeBrain(who, cfg, system, handover(progress, lastScreen), canSwitch(), tools, fast = quick) } }
                    .also { driver = it.driver; brain = it.brain }.turn
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No internet at all: no AI can answer, so don't cycle through them for minutes (found on the test phone).
                if (!online(svc)) {
                    val offline = flipped.any { Regex("(?i)airplane|flight|wi-?fi|mobile data").containsMatchIn(it) }
                    ActivityLog.log("warn", "No internet: stopping")
                    ActivityLog.log("result", clock.report() + aisUsed())
                    reply(if (offline) "Done: ${flipped.last().substringBefore(':').substringBefore(',').trim()} is ${flipped.last().substringAfterLast(':').trim()} now. I'm offline, so I'll stop here."
                        else "⚠ I lost the internet connection, so I had to stop." + if (progress.isEmpty()) "" else " I got as far as: " + progress.last().substringBefore(" →").take(80))
                    return
                }
                // With several AIs, any failure just means: next one. With one, a real error still stops the task.
                if (e !is ProviderDown && drivers.size < 2) throw e
                markDown(driver, e.message)
                Router.record(driver, false, System.currentTimeMillis() - t0, e.message)
                if (!canSwitch()) throw e
                swaps++
                // The best of the others by their scorecards (free use left, speed, health).
                driver = Router.rank(drivers - driver, ::isUp) { downUntil[it] ?: 0L }.firstOrNull() ?: driver
                if (!isUp(driver)) {
                    // Every AI is out at once: wait until the first one is back (at most ~20s).
                    val wait = ((downUntil[driver] ?: 0L) - System.currentTimeMillis()).coerceIn(3_000L, 20_000L)
                    setStatus(svc, "all AIs are busy, waiting ${wait / 1000}s")
                    delay(wait)
                }
                ActivityLog.log("warn", "${brain.name} unavailable (${e.message?.take(120)}); switching to ${label(driver)}")
                setStatus(svc, "switching to ${label(driver)}")
                brain = makeBrain(driver, cfg, system, handover(progress), canSwitch(), tools)
                step--
                continue
            }

            if (turn.text.isNotBlank()) ActivityLog.log("ai", "${brain.name}: ${turn.text.trim()}")
            track.fromText(turn.text)
            if (turn.calls.isEmpty()) Smarts.writtenCall(turn.text)?.let { ActivityLog.log("info", "She wrote ${it.name} instead of calling it: done anyway"); turn = Turn(listOf(it), turn.text) }
            PROMISE.find(turn.text)?.let { if (promise.isBlank()) { promise = it.groupValues[1].trim(); ActivityLog.log("info", "Promise: $promise") } }
            // She talked about doing it ("Plan: …", "Let me open…") but didn't act: push her to act instead of ending here.
            if (turn.calls.isEmpty() && nudges < 2 && ACTION.containsMatchIn(prompt) && !Smarts.honestSignInStop(turn.text, prompt, lastScreen) && !Smarts.noSuchApp(turn.text, prompt, progress) &&
                (Smarts.soundsUnfinished(turn.text.replace(PROMISE, "")) || turn.text.trimStart('`', 'j', 's', 'o', 'n', ' ', '\n').startsWith("{") || turn.text.replace(PROMISE, "").isBlank())) {
                nudges++
                // An empty answer: that AI has lost the thread. Another one picks it up, with everything done so far. (An empty answer once became "Done.")
                if (turn.text.isBlank() && canSwitch()) {
                    swaps++; ActivityLog.log("warn", "${brain.name} said nothing; another AI goes on")
                    driver = Router.rank(drivers - driver, ::isUp) { downUntil[it] ?: 0L }.firstOrNull(::isUp) ?: driver
                    brain = makeBrain(driver, cfg, system, handover(progress, lastScreen), canSwitch(), tools)
                    continue
                }
                ActivityLog.log("warn", "Said what she'd do but didn't do it; nudging")
                brain.nudge("You only wrote text and didn't act. Do the next step now by calling a tool. If the task is already done, call finish.")
                continue
            }
            // Same honesty rule when she ends by just answering: she changed it, so it wasn't "already" like that.
            if (turn.calls.isEmpty() && flipped.isNotEmpty() && finishRejects < 2 && Regex("(?i)\\balready\\b").containsMatchIn(turn.text)) {
                finishRejects++
                ActivityLog.log("warn", "Said 'already' about a switch she changed herself; correcting")
                brain.nudge("You changed this yourself in this task (${flipped.joinToString()}), so it wasn't 'already' like that. Answer again, telling the user what you did.")
                continue
            }
            // The option the user asked for is right there and not selected: never "done", whatever she or her checker says.
            val ending = turn.calls.isEmpty() || turn.calls.all { it.name == "finish" }
            var unseen: String? = null
            // Why it isn't finished yet, or null.
            val no = run<String?> chk@{
            val opt = if (ending && Smarts.notChosen(prompt, lastScreenRaw) != null) Smarts.notChosen(prompt, svc.readScreen()) else null
            if (opt != null) {
                ActivityLog.log("warn", "Said done, but \"$opt\" isn't selected")
                if (unchosen++ < 2) {
                    val msg = "Not done: \"$opt\" is on the screen but NOT selected (it says unchecked). Tap it now, then check that it says checked."
                    return@chk msg
                }
                ActivityLog.log("done", "Not finished: \"$opt\" still isn't selected")
                ActivityLog.log("result", clock.report() + aisUsed())
                pendingPlan?.cancel()
                reply("I couldn't get \"$opt\" selected. It's on your screen now, one tap away.")
                return
            }
            // Says she changed a number: the phone book has the last word. And "you can do that in Settings" is for things she can't.
            if (ending) {
                val said = turn.calls.firstOrNull { it.name == "finish" }?.args?.optString("message") ?: turn.text.replace(PROMISE, "")
                val nr = Smarts.claimsNumber(prompt, said)?.takeIf { withContext(Dispatchers.IO) { PhoneData.knows(svc, it) } == false }
                val lack = if (forgotOnce) null else if (Smarts.emptyDone(prompt, said, progress)) "you haven't done anything yet: no tool has changed anything. Do it now, then tell the user what you did" else Smarts.forgot(prompt, said, progress) ?: listed.takeIf { it.isNotEmpty() }?.let { l -> Smarts.missedPeople(prompt, calSaid, l) }?.takeIf { it.isNotEmpty() }?.let { "the calendar also has ${it.joinToString()}. If they fit what the user asked (the right day), add them to the list too" }
                if (nr == null && lack != null) {
                    forgotOnce = true
                    ActivityLog.log("warn", "Not finished: $lack")
                    val m = "Not finished: $lack. If it can't be done, say so honestly."
                    return@chk m
                }
                if (nr == null && forgotOnce && Smarts.emptyDone(prompt, said, progress)) {
                    pendingPlan?.cancel(); ActivityLog.log("done", "Nothing was done"); ActivityLog.log("result", clock.report() + aisUsed())
                    reply("Sorry, I didn't manage that: nothing has changed. Can you say it once more in other words?"); return
                }
                val quit = nr == null && !quitOnce && Smarts.givesUpOnSetting(said) && progress.none { "this one is yours" in it }
                if (nr != null || quit) {
                    ActivityLog.log("warn", if (nr != null) "Said it's saved, but $nr isn't in the contacts" else "Gave up on something she can do")
                    if (quit || unsavedNumber++ < 1) {
                        if (quit) quitOnce = true
                        val m = if (quit) "Not finished: you CAN do this. Call change_setting with the name of the setting (and value for one with choices, like name \"screen timeout\", value \"1 minute\"), or tap it on the screen."
                            else "Not finished: $nr is NOT in the contacts, so nothing was saved. Do it now: open the contact, change the number, tap Save. If it can't be done, say honestly that it isn't changed."
                        return@chk m
                    }
                    pendingPlan?.cancel(); ActivityLog.log("done", "Not finished: the number isn't saved"); ActivityLog.log("result", clock.report() + aisUsed())
                    reply("I tried, but the number isn't saved: $nr isn't in your contacts yet."); return
                }
            }
            // An event she filled in but didn't save is never "added", and "Done." is no answer to a question.
            if (ending) {
                val said = turn.calls.firstOrNull { it.name == "finish" }?.args?.optString("message") ?: turn.text.replace(PROMISE, "")
                val open = unsaved(progress); val empty = !open && Smarts.noAnswer(prompt, said)
                if (open || empty) {
                    ActivityLog.log("warn", if (open) "Said done, but the event isn't saved" else "\"${said.trim().take(20)}\" is no answer to a question")
                    if (noProof++ < 1) {
                        val m = if (open) "Not finished: the calendar event is filled in but NOT saved. Tap Save now, look if the form is gone, then finish."
                            else "Not finished: the user asked a question. Answer it in your finish message with what you found (names, numbers). If you don't know yet, look first."
                        return@chk m
                    }
                    if (open || Smarts.isQuestion(prompt)) {
                    pendingPlan?.cancel(); ActivityLog.log("result", clock.report() + aisUsed())
                    reply(if (open) "The event is filled in on your screen, but it isn't saved yet. Tap Save and it's in." else dataSaid.ifEmpty { "I looked, but I couldn't find a clear answer. What I found is on your screen now." })
                    return
                    }
                }
            }
            // "There's nothing to turn off in Flock", and she never opened Flock.
            if (ending && looked < 2 && !dataAnswered) {
                val said = turn.calls.firstOrNull { it.name == "finish" }?.args?.optString("message") ?: turn.text.replace(PROMISE, "")
                val n = if (said.trimEnd().endsWith("?") || Smarts.noSuchApp(said, prompt, progress)) null else Looked.neverLooked(prompt, said, seenAll.apps, svc.launchableApps().values, seenAll::pagesIn)
                if (n != null) {
                    looked++; ActivityLog.log("warn", "Gave up without really looking in $n (${seenAll.pagesIn(n)} pages)")
                    return@chk seenAll.deeper(n)
                }
            }
            if (ending && !dataAnswered) seenAll.gap(prompt)?.let { ActivityLog.log("warn", it.take(200)); return@chk it }
            // "How much did I spend on food": added up from everything she saw, not only from the last screen.
            if (ending && !summed) {
                val said = turn.calls.firstOrNull { it.name == "finish" }?.args?.optString("message") ?: turn.text.replace(PROMISE, "")
                val s = seenAll.total(prompt)
                if (s != null && !s.saidIn(said)) {
                    summed = true; ActivityLog.log("warn", "The lines she saw add up to ${s.sum}")
                    return@chk "Not finished: the total doesn't fit. ${s.words()} Did you miss one, or was there a \"Show more\" you didn't press? Work it out again; if you already saved a wrong total, correct it there too. Then finish."
                }
            }
            // The app itself says it didn't work, or she pressed "Save" and nothing shows that it did: she goes and looks.
            if (ending && usedUi) {
                val said = turn.calls.firstOrNull { it.name == "finish" }?.args?.optString("message") ?: turn.text.replace(PROMISE, "")
                val now = svc.readScreen(); val no = Proof.refused(now)
                unseen = Proof.unseen(progress, now)
                val typed = if (asked < 2) Proof.unsaved(prompt, progress, now) else null
                if (typed != null) {
                    asked++; ActivityLog.log("warn", "Said done, but \"$typed\" isn't pressed yet")
                    return@chk "Not finished: what you typed isn't saved yet, the \"$typed\" button is still on the screen. Check the text, tap \"$typed\", and see that it worked."
                }
                if (no != null && asked < 2 && !DOUBTS.containsMatchIn(said)) {
                    asked++; ActivityLog.log("warn", "Said done, but the app says: $no")
                    val m = "Not finished: the app itself says \"$no\". Try it once more, and then look if it's really there. If it stays like this, tell the user honestly."
                    return@chk m
                }
            }
            null
            }
            if (no != null) {
                if (turn.calls.isEmpty()) brain.nudge(no) else brain.addResults(turn.calls.map { it to no }, svc.read())
                continue
            }
            // Ending by just answering gets the same checks as finish (it used to skip them).
            if (turn.calls.isEmpty() && finishRejects < 2) {
                val said = turn.text.replace(PROMISE, "").trim()
                if (!didSomething && (Smarts.needsScreen(prompt) || Undo.ASK.matches(prompt))) {
                    finishRejects++
                    ActivityLog.log("warn", "Tried to answer without opening anything")
                    brain.nudge("Not finished: the user asked you to do this in the apps on screen, but you haven't opened or tapped anything. Open the app(s) now and look for real.")
                    continue
                }
                if ((unseen != null || checking || (uiActions >= 2 && checkOn(svc))) && usedUi && !Smarts.justOpened(prompt, progress) && !(Smarts.onlyAsks(prompt) && (Smarts.quotesScreen(said, lastScreen) || Smarts.namesShown(said, lastScreen, prompt))) && !Smarts.honestSignInStop(said, prompt, lastScreen) &&
                    !(dataAnswered && Smarts.isQuestion(prompt))) {
                    setStatus(svc, "checking it's done")
                    val c = clock.time("checking") {
                        lastCheck(svc, cfg, prompt, progress, "answer: $said", track, before, seenAll, lastScreenRaw, unseen)
                    }
                    doubt = if (c != null && !c.done) c.text else ""
                    if (c != null && !c.done && (finishRejects == 0 || c.text.startsWith("Still missing"))) { // a second time only when it can say what's missing
                        finishRejects++
                        ActivityLog.log("warn", "Not done yet: ${c.text}")
                        brain.nudge("Not finished yet. Check: ${c.text}\nKeep going until it's really done, then answer.")
                        continue
                    }
                }
            }
            // Sent back twice already: one last look, so she never says "done" about something nobody could see.
            suspend fun honest(m: String): String {
                if (finishRejects >= 2 && usedUi && !DOUBTS.containsMatchIn(m)) {
                    setStatus(svc, "checking it's done")
                    doubt = clock.time("checking") { lastCheck(svc, cfg, prompt, progress, "answer: $m", track, before, seenAll, lastScreenRaw, null) }?.takeIf { !it.done }?.text.orEmpty()
                }
                if (doubt.isEmpty() || DOUBTS.containsMatchIn(m)) return m
                val what = Regex("^Still missing: (.+?)\\. ").find("$doubt ")?.groupValues?.get(1)
                ActivityLog.log("warn", "Not sure about it: ${doubt.take(160)}")
                return "I think so, but I couldn't check it" + (if (what == null) "" else " (what I couldn't see: ${what.take(120)})") + ". $m"
            }
            if (turn.calls.isEmpty()) {
                // No words at all after working on the screen: that's never "Done.".
                val silent = turn.text.isBlank() && usedUi
                ActivityLog.log("done", turn.text.ifEmpty { if (silent) "(no answer)" else "Done." })
                ActivityLog.log("result", clock.report() + aisUsed())
                val told = honest(Smarts.forUser(turn.text.replace(PROMISE, "")))
                if (doubt.isEmpty() && !silent) learn(turn.text)
                pendingPlan?.cancel(); Notebook.close(svc)
                reply(told.ifEmpty { if (turn.text.isBlank() && !silent) "Done." else "I got as far as what's on your screen now, but I'm not sure it's finished. Have a look?" })
                return
            }

            // A call, a locked screen, or another app that jumped in front while she was thinking: hands off, and then back to where she was.
            if (watchful && turn.calls.any { it.name in UI_TOOLS && it.name != "open_app" }) {
                val why = Between.why(svc)
                if (why != null) {
                    write(true); ActivityLog.log("warn", if (why == "call") "A call: waiting until it's over" else "The screen is locked: waiting")
                    setStatus(svc, if (why == "call") "waiting, you're on the phone" else "waiting for you")
                    if (!Between.wait(svc, why)) {
                        write(false); pendingPlan?.cancel(); ActivityLog.log("result", clock.report() + aisUsed())
                        reply("I stopped halfway, because " + (if (why == "call") "you were on the phone" else "your screen was locked") + ". I still have my notes. Say \"keep going\" and I'll finish it."); return
                    }
                    newAt = System.currentTimeMillis()
                }
                val front = svc.currentPackage(); val home = works
                val away = home != null && front != null && front != home && Regex("^Current app: (.*)").find(lastScreenRaw)?.value != Regex("^Current app: (.*)").find(svc.readScreen())?.value
                if (why != null || away && !Helped.waiting()) {
                    val name = if (away) svc.launchableApps()[home!!].takeIf { home != svc.packageName } else null
                    // After a call she goes back to her app herself. Otherwise it can be her own last tap that was slow, so she decides.
                    if (name != null && why != null) ActivityLog.log("ai", "Back to $name") else if (away) ActivityLog.log("warn", "Another app came in front while I was thinking")
                    val now = backTo(svc, if (name != null && why != null) home else null); svc.lastOpenedPkg = null; works = svc.currentPackage()
                    lastScreen = now; lastScreenRaw = now
                    val m = "Skipped: something came in between (${when (why) { "call" -> "a phone call, it's over now"; "locked" -> "the screen was locked, it's open again"; else -> "another app came to the front" + if (name == null) "" else ". If that wasn't your own last action, go back with open_app \"$name\"" }}). Look at the screen and go on with the job from there. Nothing you did before is lost."
                    turn.calls.forEach { progress.add("${it.name} → skipped, something came in between") }
                    brain.addResults(turn.calls.map { it to m }, now + track.render().let { if (it.isEmpty()) "" else "\n\n$it" })
                    continue
                }
            }

            val taps = HashMap<Call, String>()
            val results = ArrayList<Pair<Call, String>>()
            var finishMsg: String? = null
            var sayNow: String? = null
            var screenMoved = false
            beside?.acts(turn.calls)
            for (call in turn.calls) {
                // "Hide silent notifications" is upside down: silent notifications off means that switch on.
                val want = wantNow(svc, prompt, resume, call)
                // Another big setting is in the way: that one is the user's to decide.
                val tapped = when { screenMoved -> null; call.name == "click" -> call.args.optInt("id", -1).let { id -> svc.tapSwitch(id)?.let { Triple(svc.label(id), it, lastScreen.substringBefore("[$id] ")) } }
                    call.name == "find_and_click" -> call.args.optString("text").let { t -> if (Smarts.sideSwitch(t, "", prompt) == null) null else svc.switchCalled(t)?.let { Triple(t, it, "") } }; else -> null }
                val side = tapped?.let { Smarts.sideSwitch(it.first, it.third, prompt) }?.takeIf { it !in sidesOk }
                val sideNo = side?.let { s ->
                    if (confirm(svc, "$s is in the way. Shall I turn it ${if (tapped!!.second) "off" else "on"} for this?", "side_setting").startsWith("The user said YES")) { sidesOk.add(s); null }
                    else "Not tapped: that's $s, and the user wants it left as it is. Find a way without it, or finish and tell them $s is in the way."
                }
                val again = if (call.name == "click" || call.name == "find_and_click") Proof.unseen(progress, lastScreen)?.takeIf { l -> Proof.refused(lastScreen) == null && l !in twice &&
                    (if (call.name == "click") svc.label(call.args.optInt("id", -1)) else call.args.optString("text")).trim().equals(l, true) } else null
                // "The cheapest": not before she has seen what each of them costs. (In her big exams she took the first one she saw.)
                val pressed = when (call.name) { "click" -> svc.label(call.args.optInt("id", -1)); "find_and_click" -> call.args.optString("text"); else -> "" }.trim()
                val dearer = if (compared < 6) seenAll.wait(prompt, call.name, pressed, lastScreenRaw) else null
                if (dearer != null) { compared++; ActivityLog.log("warn", dearer.take(200)) }
                val result = AppsTest.refuseTool(call.name) ?: dearer ?: handsOff(svc, prompt, call, pressed) ?: if (again != null) { twice.add(again); "Not tapped again: you already pressed \"$again\" and it probably worked, even if this page looks the same. A second time would do it twice. Go and look where the result is (the basket, the list, the saved page). Only if it isn't there, press it once more." } else if (call.name in UI_TOOLS && Helped.waiting()) "Skipped: your human just pressed something themselves. Look at the new screen first." else if (sideNo != null) sideNo else if (screenMoved && Smarts.usesId(call.name, call.args)) {
                    // An earlier action this round changed the screen, so this id may point at something else now.
                    "Skipped: the screen changed after your previous action, so element [${call.args.optInt("id")}] may be something else now. Look at the new screen and choose again."
                } else if (call.name == "click" && want != null && svc.switchState(call.args.optInt("id", -1)) == want && (want || !svc.isChoice(call.args.optInt("id", -1)))) {
                    // Found on the test phone: she flipped a switch that was already how the user wanted it, then flipped it back.
                    val st = if (want) "on" else "off"
                    val label = svc.label(call.args.optInt("id", -1))
                    if (flipped.any { it.startsWith("$label:") })
                        "Not tapped: it's $st now because you turned it $st a moment ago. If it's the right switch, the task is done: tell the user you turned it $st."
                    else "Not tapped: that switch is already $st, which is what the user wants. If it's the right switch, the task is done: tell the user it was already $st." + if (Smarts.upsideDown(label, prompt)) " (Mind the name: \"$label\" $st is what they mean.)" else ""
                } else if ((call.name == "type_text" || (call.name == "click" && svc.editable(call.args.optInt("id", -1)))) &&
                    Smarts.signInWall(lastScreen) && !Smarts.wantsSignIn(prompt)) {
                    // Found on the test phone: Calendar wanted a Google sign-in and she kept tapping the email field.
                    "Not done: this is a sign-in screen. You never sign in for the user. Tell them plainly that this app needs them to sign in first (they do that themselves), then finish."
                } else if (call.name in setOf("click", "find_and_click") && !Smarts.wantsSignIn(prompt) && Smarts.signsIn(if (call.name == "click") svc.label(call.args.optInt("id", -1)) else call.args.optString("text"))) {
                    "Not tapped: that starts signing in, and that's the user's to do. Look for a way on without an account (\"Skip\", \"Not now\", \"Use without an account\"). If there's none, tell the user this app wants them to sign in first."
                } else if (call.name in setOf("type_text", "search_in_app") && emptySearches >= 3 && Smarts.nothingFound(lastScreenRaw) != null) {
                    "Not searched again: you looked $emptySearches times and it isn't there. That's the answer. Call finish and tell the user you looked and didn't find it. This last search didn't happen: don't say you searched for that."
                } else if (call.name in setOf("set_reminder", "set_alarm") && !calendarSeen && Smarts.needsCalendar(prompt)) {
                    // In her exam she used the times from earlier in the chat: one appointment had moved, one was missing.
                    calendarSeen = true
                    "Not set yet: look in the calendar first, what was said earlier can be old. It says now:\n" + withContext(Dispatchers.IO) { PhoneData.run(svc, "calendar_events", JSONObject().put("days", 8)) } + "\nNow set it by these times (one for each, if that's what was asked)."
                } else when (call.name.also { if (it == "calendar_events" || it == "open_app") calendarSeen = true }) {
                    "finish" -> { finishMsg = Smarts.forUser(call.args.optString("message")).ifBlank { "Done." }; "ok" }
                    "calc" -> Sums.say(call.args.optString("sum")) + (seenAll.total(prompt)?.let { s -> " (" + s.words() + ")" } ?: "")
                    "note" -> track.note(call.args.optString("text"))
                    "look_at_screen" -> lookTool(svc, cfg, prompt, call).also { lastLook = it }
                    "ask_gemini", "look_at_photo", "use_camera", "look_up", "confirm" -> lookTool(svc, cfg, prompt, call)
                    "go_to" -> goTo(svc, call.args, walk)
                    // Messages to people: always with the whole chat in sight.
                    "send_message" -> { OwnWindow.widen(svc, "a message to somebody"); sendMessage(svc, prompt, call.args).let { r ->
                        // A question for you, or "not sent because…": said at once. (Her AI once thought about it for 20 more seconds.)
                        if (turn.calls.size == 1 && r.startsWith(TELL_USER)) sayNow = r.removePrefix(TELL_USER)
                        r
                    } }
                    else -> {
                        setStatus(svc, describe(call.name, call.args))
                        // Remember what was tapped by name, not by id (ids change between screens).
                        val stepName = stepText(svc, call)
                        if (call.name == "click" || call.name == "find_and_click") taps[call] = stepName.orEmpty().substringAfter('"').substringBeforeLast('"')
                        val switchWas = if (call.name == "click") svc.switchState(call.args.optInt("id", -1)) else null
                        val switchLabel = if (switchWas != null) svc.label(call.args.optInt("id", -1)) else ""
                        val press = if (call.name in UI_TOOLS) taps[call] ?: "" else ""
                        // With a plain tap her own finger is known to the millisecond, so you can help while she waits for it.
                        if (call.name in setOf("click", "tap")) Helped.hers(press, 0) else Helped.hers(press)
                        var r = try { clock.time("doing") { execute(svc, call.name, call.args) } } finally { Helped.hersDone(call.name in setOf("click", "tap")) }
                        if (call.name in Smarts.DATA_TOOLS && r.length > 20 && !Regex("(?i)^(couldn'?t|no permission|i need|allow)").containsMatchIn(r)) { dataAnswered = true; dataSaid = r.take(600) }
                        if (call.name == "calendar_events") calSaid = r else if (call.name == "list_add") listed += call.args.optString("items") + ", "
                        // Not in the element list (icons often have no label): find it with her eyes instead.
                        if (call.name == "find_and_click" && (r.startsWith("Couldn't find") || r.startsWith("Nothing called")) &&
                            cfg.geminiKey.isNotBlank() && isUp("gemini")) {
                            setStatus(svc, "looking for ${call.args.optString("text")}")
                            r = clock.time("looking") { visionTap(svc, cfg, prompt, call.args.optString("text")) } ?: (r + " I also looked at a screenshot: it isn't visible.")
                        }
                        // Tips she learned about this app before.
                        if (call.name == "open_app" && !FAILED.containsMatchIn(r)) {
                            Procedures.tipsFor(svc, call.args.optString("name"), general = false).takeIf { it.isNotEmpty() }?.let { r += "\n$it" }
                        }
                        if (stepName != null && !FAILED.containsMatchIn(r)) recipe.add(
                            if (call.name == "set_slider" && r.contains(" is now at ")) "set slider \"${r.substringBefore(" is now at ")}\" to ${call.args.optInt("percent")}" else stepName)
                        if (switchWas != null && r.startsWith("Done")) r = switched(svc, call.args.optInt("id", -1), switchLabel, switchWas, r, stepName, recipe, flipped)
                        if (call.name == "change_setting" && r.startsWith("Turned")) flipped.add("${call.args.optString("name")}: ${if (call.args.optBoolean("on")) "on" else "off"}")
                        delay(60)
                        r
                    }
                }
                results.add(call to result)
                if (turn.calls.size == 1) fedUp(refused, result, pressed)?.let { sayNow = it }
                if (call.name in UI_TOOLS && !result.startsWith("Skipped")) { usedUi = true; uiActions++ }
                if (call.name !in INFO_TOOLS && call.name != "ask_gemini" && !FAILED.containsMatchIn(result) && !result.startsWith("Skipped")) didSomething = true
                if (call.name !in OwnBrain.QUIET) acts.add(Triple(call.name, call.args, result))
                if (call.name in Smarts.RENUMBERS && !result.startsWith("Skipped")) screenMoved = true
                if (call.name != "finish") {
                    val shown = if (call.name == "click" || call.name == "long_click")
                        JSONObject(call.args.toString()).put("label", runCatching { svc.label(call.args.optInt("id", -1)) }.getOrDefault("")) else call.args
                    ActivityLog.log("act", "${call.name} $shown → ${result.take(200)}")
                    progress.add(Smarts.step(call.name, shown, result))
                    lastSteps = progress.toList()
                    // She changed something herself: "undo" is now about this, not about what she did by hand before.
                    if (Undo.changes(call.name) && !FAILED.containsMatchIn(result) && !result.startsWith("Skipped")) Undo.clear()
                }
            }

            // Asked to open apps / do it on screen, but never touched the screen: no "done" from memory or notifications.
            sayNow?.let { say ->
                if (!Smarts.multiStep(prompt)) { ActivityLog.log("done", say); pendingPlan?.cancel(); reply(say); return }
            }
            if (finishMsg != null && !didSomething && finishRejects < 2 && !Smarts.noSuchApp(finishMsg!!, prompt, progress) && (Smarts.needsScreen(prompt) || Undo.ASK.matches(prompt))) {
                finishRejects++
                ActivityLog.log("warn", "Tried to finish without opening anything")
                val i = results.indexOfFirst { it.first.name == "finish" }
                if (i >= 0) results[i] = results[i].first to "Not finished: the user asked you to do this in the apps on screen, but you haven't opened or tapped anything. " +
                    "Open the app(s) now and look for real. Then finish with only what you actually saw on screen."
                finishMsg = null
            }
            // She changed a switch herself but says it "already" was (found on the test phone): she says what she did.
            if (finishMsg != null && flipped.isNotEmpty() && finishRejects < 2 && Regex("(?i)\\balready\\b").containsMatchIn(finishMsg!!)) {
                finishRejects++
                val i = results.indexOfFirst { it.first.name == "finish" }
                if (i >= 0) results[i] = results[i].first to "Not finished: you changed this yourself in this task (${flipped.joinToString()}), so it wasn't 'already' like that. Finish again, telling the user what you did."
                finishMsg = null
            }
            // Before saying "done", make sure the screen really shows it (no need when her answer quotes the screen,
            // or a switch she was asked to set was seen changing).
            val proven = finishMsg?.let { m -> Looked.honestNo(m, seenAll.text) || Smarts.justOpened(prompt, progress) || (Smarts.onlyAsks(prompt) && (Smarts.quotesScreen(m, lastScreen) || Smarts.namesShown(m, lastScreen, prompt))) || Smarts.honestSignInStop(m, prompt, lastScreen) || (dataAnswered && Smarts.isQuestion(prompt)) || (Smarts.wantsSwitch(prompt) != null && flipped.isNotEmpty() && !Regex("(?i)\\band\\b|then").containsMatchIn(prompt)) } == true
            if (proven) ActivityLog.log("info", "Done-check skipped: the answer is right there on screen")
            if (finishMsg != null && !proven && !svc.shielded() && !Smarts.noSuchApp(finishMsg!!, prompt, progress) && (unseen != null || checking || (uiActions >= 2 && checkOn(svc))) && usedUi && finishRejects < 2) {
                setStatus(svc, "checking it's done")
                val c = clock.time("checking") {
                    lastCheck(svc, cfg, prompt, progress, "finish: $finishMsg", track, before, seenAll, lastScreenRaw, unseen)
                }
                doubt = if (c != null && !c.done) c.text else ""
                if (c != null && !c.done && (finishRejects == 0 || c.text.startsWith("Still missing"))) { // a second time only when it can say what's missing
                    finishRejects++
                    ActivityLog.log("warn", "Not done yet: ${c.text}")
                    val i = results.indexOfFirst { it.first.name == "finish" }
                    if (i >= 0) results[i] = results[i].first to "Not finished yet. Check: ${c.text}\nKeep going until it's really done."
                    finishMsg = null
                }
            }
            // A one-job task done by a shortcut ("set a timer called pasta", "add milk to my list"): the shortcut's
            // own answer is the answer. Found on the test phone: asking her AI to say so took 40-70s more.
            if (finishMsg == null && !usedUi && turn.calls.size == 1 && turn.calls[0].name in Smarts.ONE_SHOT && !Smarts.multiStep(prompt) && !Smarts.secondThought(prompt)) {
                val r = results.firstOrNull()?.second.orEmpty()
                // Only clear successes; and an alarm for a certain day gets a second look (was it the right day?).
                val dayNamed = turn.calls[0].name == "set_alarm" && Regex("(?i)\\b(today|tonight|tomorrow)\\b").containsMatchIn(prompt) && !turn.calls[0].args.has("day") ||
                    turn.calls[0].name == "set_alarm" && QuickCommands.OTHER_DAY.containsMatchIn(prompt.lowercase()) && !turn.calls[0].args.has("repeat") && !turn.calls[0].args.has("day")
                if (Smarts.ONE_SHOT_OK.containsMatchIn(r) && !dayNamed) {
                    ActivityLog.log("info", "One shortcut did the whole task: answering without another AI turn")
                    finishMsg = r
                }
            }
            finishMsg?.let { m ->
                val it = if (proven) m else honest(m)
                ActivityLog.log("done", it)
                ActivityLog.log("result", clock.report() + aisUsed())
                // A task that took real steps and worked: keep the recipe for next time.
                if (doubt.isEmpty()) learn(it)
                pendingPlan?.cancel(); Notebook.close(svc)
                reply(it)
                return
            }

            write(true)
            // Wait for the screen to settle (and for an app we opened to really be in front).
            val opened = if (turn.calls.any { it.name == "open_app" }) svc.lastOpenedPkg
                else if (turn.calls.any { it.name == "search_in_app" }) Skills.lastShortcutPkg else null
            svc.lastOpenedPkg = null
            Skills.lastShortcutPkg = null
            setStatus(svc, "looking")
            val expectsChange = turn.calls.any { it.name in UI_TOOLS && it.name != "set_slider" || it.name in setOf("search_in_app", "new_contact", "open_link") }
            val actedAt = System.currentTimeMillis() - 1500
            var screen = clock.time("waiting for screen") { svc.settledScreen(opened, before = if (expectsChange) lastScreenRaw else null) }
            seenAll.add(screen)
            if (turn.calls.any { it.name in UI_TOOLS }) svc.popup(actedAt).takeIf { it.isNotEmpty() && it !in screen }?.let { screen += "\nA short message popped up just now: \"$it\"" }
            // Her map: what she opened and tapped, and whether that led to another screen.
            results.forEachIndexed { i, (call, r) ->
                if (FAILED.containsMatchIn(r) || r.startsWith("Skipped") || r.startsWith("Not ")) return@forEachIndexed
                when (call.name) {
                    "open_app" -> walk.open(if (r.startsWith("Opened ")) r.lines().first().removePrefix("Opened ").trimEnd('.') else "", screen)
                    "click", "find_and_click" -> walk.tap(taps[call].orEmpty(), if (i == results.lastIndex) Ways.moved(lastScreenRaw, screen) else null, screen)
                    "press" -> if (call.args.optString("key") == "back") walk.back() else if (call.args.optString("key") != "enter") walk.lost()
                    "tap", "swipe", "search_in_app", "open_settings", "open_link", "web_search" -> if (call.name != "swipe") walk.lost()
                }
            }
            lastScreenRaw = screen; works = svc.currentPackage()
            // What her actions changed, in one line: she notices "nothing happened" instead of guessing.
            val change = if (turn.calls.any { it.name in UI_TOOLS }) Smarts.diff(lastScreen, screen) else ""

            // Getting unstuck: notice when nothing changes or the same move keeps repeating.
            // A tap the switch guard held back changed nothing on purpose: that's not being stuck.
            val acted = turn.calls.filter { c -> c.name in UI_TOOLS && results.none { it.first === c && it.second.startsWith("Not tapped") } }
            if (acted.isNotEmpty()) {
                sameScreen = if (Ways.still(screen, lastScreen)) sameScreen + 1 else 0
                // Scrolling a feed again and again is fine while the screen keeps changing, so scrolls count with the screen they led to.
                // A move that finally worked (a slider set after "no slider here") isn't going in circles.
                results.filter { (c, r) -> Regex("is now at|You switched|is now (on|off)").containsMatchIn(r) && c in acted }
                    .forEach { (c, _) -> val k = Smarts.actionKey(c.name, c.args); recentActions.removeAll { it == k } }
                // With the name of the button: on the next screen the same number is another one ("Save", then "Edit").
                acted.forEach { recentActions.add(Smarts.actionKey(it.name, it.args) + taps[it].orEmpty().let { l -> if (l.isEmpty()) "" else "\"$l\"" } + if (it.name == "scroll" || it.name == "swipe") "#${Ways.clockless(screen).hashCode()}" else "") }
                while (recentActions.size > 8) recentActions.removeAt(0)
            }
            lastScreen = screen
            // Scrolling through Settings in the hope of coming across it: two minutes in her exam, and the search box knew it all along.
            turn.calls.forEach { c -> if (c.name == "search_in_app" || c.name == "change_setting") moves.clear() else repeat(if (c.name == "scroll") c.args.optInt("times", 1).coerceIn(1, 3) else 1) { moves.add(c.name) } }
            if (Finder.wandering(Regex("^Current app: (.+)").find(screen)?.groupValues?.get(1).orEmpty(), moves) && !Regex("(?i)\\bscroll").containsMatchIn(prompt)) {
                ActivityLog.log("warn", "Scrolling through Settings: she should search")
                screen += "\n\n⚠ You keep scrolling through Settings. Stop that. Search it: change_setting (a switch) or search_in_app with app=\"settings\" and one or two words from the task."
            }
            // You reached in and pressed something yourself: she goes on from there, and if she was stuck she remembers it.
            if (sameScreen >= 1) tried = acted.firstNotNullOfOrNull { taps[it]?.ifEmpty { null } } ?: tried
            val help = Helped.take()
            if (help.isNotEmpty()) {
                val named = help.any { it.label.isNotEmpty() }
                val before = helpScreen; val moved = before.isEmpty() || !Ways.still(screen, before)
                val wasStuck = WorkOverlay.plea.value.isNotEmpty() || sameScreen >= 1
                val said = if (named || wasStuck) Helped.note(help, if (wasStuck) tried else "", moved) else ""
                if (said.isNotEmpty()) {
                    screen += "\n\n$said"
                    help.filter { it.label.isNotEmpty() }.forEach { progress.add("(the user tapped \"${it.label}\" themselves)") }
                    if (named && moved) {
                        // The presses that led nowhere don't belong in the recipe; yours does.
                        while (wasStuck && recipe.isNotEmpty() && tried.isNotEmpty() && recipe.last().endsWith("\"$tried\"")) recipe.removeAt(recipe.size - 1)
                        help.filter { it.label.isNotEmpty() }.forEach { recipe.add("tap \"${it.label}\"") }
                        help.last { it.label.isNotEmpty() }.let { walk.tap(it.label, moved, screen) }
                    }
                    if (moved && wasStuck) {
                        val app = Regex("^Current app: (.+?)(?: \\(|$)", RegexOption.MULTILINE).find(screen)?.groupValues?.get(1).orEmpty()
                        Helped.learn(svc, help.firstOrNull { it.app.isNotEmpty() }?.app ?: app, tried, help, testing || OwnTest.running.value)
                        sameScreen = 0; stuck = 0; recentActions.clear(); tried = ""; WorkOverlay.plead("")
                    }
                }
            }
            if (acted.isNotEmpty() && sameScreen == 0) WorkOverlay.plead("")
            helpScreen = lastScreen
            // Her eyes. When Gemini drives, it sees the screenshot itself (one call, not two).
            // Otherwise a quick check looks after real taps; typing, back and failed steps are skipped.
            var shot: String? = null
            val failedAll = acted.isNotEmpty() && results.filter { it.first.name in UI_TOOLS }.all { FAILED.containsMatchIn(it.second) }
            if (checking && acted.isNotEmpty() && !failedAll) {
                if (brain is GeminiBrain) {
                    shot = cleanShot(svc)
                } else if (acted.any { it.name in CHECK_TOOLS } && skipCheck) {
                    // The last check said she's on track and this step changed the screen: trust it this once
                    // (every other check). Checks were up to a third of a task's time on the test phone.
                    skipCheck = false
                } else if (acted.any { it.name in CHECK_TOOLS } && results.all { it.second.contains("You switched") || it.first.name !in CHECK_TOOLS }) {
                    // A switch she flipped and saw change: nothing more to check.
                } else if (acted.any { it.name in CHECK_TOOLS }) {
                    setStatus(svc, "checking the screen")
                    val last = acted.joinToString(", ") { stepText(svc, it) ?: "${it.name}${it.args}" }
                    clock.time("checking") { analyze(svc, cfg, prompt, progress, last, screen, finishing = false, doneWhen = track.doneWhen, plan = track) }?.let { c ->
                        ActivityLog.log("result", "Check: ${c.text}")
                        if (c.step > 0) track.onStep(c.step)
                        skipCheck = c.onTrack && sameScreen == 0
                        screen += "\n\nCheck (your eyes on the new screen): ${c.text}" +
                            if (!c.onTrack) "\n⚠ That last step didn't help the task. Go back or look further, don't tap at random." else ""
                    }
                }
            }
            screen += seenAll.hints(prompt, lastScreenRaw)
            Smarts.notChosen(prompt, lastScreenRaw)?.let { screen += "\n\nNote: \"$it\" is on this screen but not selected yet (unchecked)." }
            // An "easy" task that's turning out hard (many steps, or stuck): switch to planner & doer mode.
            val repeating = Smarts.goingInCircles(recentActions)
            // The app itself shows an error and retrying changes nothing (found on the test phone: YouTube's
            // "server error, RETRY" tapped for 4 minutes): say so instead of retrying forever.
            val retried = acted.any { Regex("(?i)\\b(retry|try again|reload)\\b").containsMatchIn(it.args.optString("label") + " " + it.args.optString("text")) }
            (Smarts.appError(screen) ?: Smarts.errorIn(lastLook) ?: if (retried && sameScreen >= 1) "the Retry button changes nothing" else null)?.let { err ->
                if (sameScreen >= 1 || repeating) {
                    appErrors++
                    ActivityLog.log("warn", "The app shows an error: $err")
                    screen += if (appErrors >= 2) "\n\nThe app keeps showing an error (\"$err\") and retrying doesn't help. Stop now and tell the user " +
                        "the app has a problem right now (quote the error), and that they can try again later."
                    else "\n\nThe app shows an error (\"$err\"). Try one different way at most (e.g. go back and try again once); if it stays, tell the user."
                }
            }
            // Searched, and the app says there's nothing. (In her exam she searched the same name twelve times.)
            if (turn.calls.any { it.name == "type_text" || it.name == "search_in_app" }) Smarts.nothingFound(lastScreenRaw)?.let { none ->
                // Nothing in this shop says nothing about the next one.
                val app = lastScreenRaw.lineSequence().firstOrNull().orEmpty(); if (app != emptyIn) { emptyIn = app; emptySearches = 0 }
                emptySearches++
                ActivityLog.log("result", "The app says: $none")
                screen += if (emptySearches >= 2 && complex && track.steps.size >= 4) "\n\nThe app says \"$none\" again. So it isn't in this app: write that down with note, and go on with the next thing in your plan." else if (emptySearches >= 2) "\n\nThe app says \"$none\" again. That's your answer: call finish now and tell the user you looked and it isn't there." else "\n\nThe app says \"$none\". Try fewer words (only the name, without the size or colour) or one other spelling; if that finds nothing either, finish and say it isn't there."
            }
            // Looked, and it isn't there: a new plan would only make her look again.
            if (emptySearches >= 2 && Smarts.nothingFound(lastScreenRaw) != null) { checking = false; complex = true }
            if (!complex && (step >= 5 || sameScreen >= 1 || repeating)) {
                complex = true
                checking = checkOn(svc)
                ActivityLog.log("ai", "This is harder than it looked: planning it properly")
                setStatus(svc, "this is harder than it looked, planning")
                makePlan(svc, cfg, prompt, history, "Steps done so far:\n" + progress.takeLast(8).joinToString("\n") + "\nScreen now:\n" + screen.take(2500))?.let { p ->
                    track.replace(p.steps, p.doneWhen)
                    replans++
                    ActivityLog.log("ai", "Plan: " + p.steps.joinToString(" → "))
                    screen += "\n\nYour planner made a plan for the rest of this task (below). Follow it."
                }
            }
            // A new screen is progress; the same few again and again aren't.
            if (seenScreens.add(Ways.clockless(screen).hashCode())) newAt = System.currentTimeMillis()
            if ((sameScreen >= 1 || repeating) && emptySearches < 3) {
                stuck++
                // Maybe it's just too small in there: the same app on the whole screen, before anything else.
                if (OwnWindow.widen(svc, "I got stuck in there", reopen = true)) { stuck = 0; sameScreen = 0; screen = svc.read() + "\n\nYour small window was too small for this: you have the whole screen now. The element numbers are new. Go on from here." }
                // Stuck for a minute and a new plan didn't help either: ask the one who knows, instead of trying on and on.
                if (Smarts.askForHelp(helpOn(svc), stuck, System.currentTimeMillis() - newAt, System.currentTimeMillis() - loopStart, uiActions)) {
                    ActivityLog.log("warn", "Stuck for ${(System.currentTimeMillis() - newAt) / 1000}s: asking for help")
                    ActivityLog.log("result", clock.report() + aisUsed())
                    pendingPlan?.cancel()
                    val at = track.steps.getOrNull(track.at)
                    reply("I'm stuck 🙈 I couldn't find the way" + (if (at.isNullOrBlank()) "" else " to \"${at.take(70).trimEnd('.')}\"") + ". Can you show me once? Tap **Show her how** and just do it, I'll watch and remember it. Or say \"keep going\" and I'll try some more.")
                    return
                }
                val why = if (repeating) "You keep doing the same thing (3 times now) without getting anywhere." else "The screen didn't change after your last action."
                ActivityLog.log("warn", "Stuck: $why")
                if (tried.isEmpty()) tried = acted.firstNotNullOfOrNull { taps[it]?.ifEmpty { null } }.orEmpty()
                if (!OwnTest.running.value) WorkOverlay.plead("I'm a bit stuck" + (if (tried.isEmpty() || tried.length > 30) "" else " on “$tried”") + ". You may tap it for me, I'll watch how you do it.")
                screen += "\n\n⚠ $why Don't repeat it. Try another way: a different element, find_and_click, scroll, back, or open the app again."
                val newPlan = if (replans < 2) {
                    replans++
                    setStatus(svc, "rethinking the plan")
                    makePlan(svc, cfg, prompt, history, "Steps done so far:\n" + progress.takeLast(8).joinToString("\n") +
                        "\nThe assistant is stuck: $why\nScreen now:\n" + screen.take(2500))
                } else null
                if (newPlan != null) {
                    ActivityLog.log("ai", "New plan: " + newPlan.steps.joinToString(" → "))
                    track.replace(newPlan.steps, newPlan.doneWhen)
                    screen += "\n\nYour planner made a new plan from here (below). Follow it."
                } else if (cfg.geminiKey.isNotBlank() && step - lastAutoLook >= 3) {
                    lastAutoLook = step
                    setStatus(svc, "looking closer")
                    val seen = lookAtScreen(svc, cfg, prompt, "The assistant seems stuck. What should it tap next to continue the task?").also { lastLook = it }
                    ActivityLog.log("result", "Auto look: ${seen.take(300)}")
                    screen += "\n\nWhat a screenshot shows:\n$seen"
                }
                if (sameScreen >= 1) sameScreen = 0
                if (repeating) recentActions.clear()
            }
            // Found on the test phone: Calendar asked for a Google sign-in and she went round in circles for 4 minutes.
            if (Smarts.signInWall(screen) && !Smarts.wantsSignIn(prompt) && ++signInSeen == 2) {
                ActivityLog.log("warn", "Sign-in screen again: she should stop and tell the user")
                screen += "\n\nThis app keeps asking the user to sign in. You can't sign in for them (never type emails or passwords). " +
                    "Stop now: tell the user plainly they need to sign in to this app themselves first, and that you can do the task after that."
            }
            // The plan she started without has arrived: from here she follows it.
            pendingPlan?.takeIf { it.isCompleted }?.let { d ->
                pendingPlan = null
                runCatching { d.await() }.getOrNull()?.takeIf { track.steps.isEmpty() }?.let { p ->
                    track.replace(p.steps, p.doneWhen)
                    ActivityLog.log("ai", "Plan (arrived while working): " + p.steps.joinToString(" → "))
                    screen += "\n\nYour planner's plan has arrived (below). Steps you've already done count: carry on from where you are."
                }
            }
            // Her plan and notes, every time: where she is and what's left.
            track.opened(Regex("^Current app: (.+?)(?: \\(|$)", RegexOption.MULTILINE).find(screen)?.groupValues?.get(1))
            track.render().takeIf { it.isNotEmpty() }?.let { screen += "\n\n$it" }
            // An AI only remembers the screen that's there now: what she saw before goes along. (Groq's free lane is too narrow for all of it.)
            if (complex) seenAll.render(lastScreenRaw, if (driver == "groq") 900 else 2600).takeIf { it.isNotEmpty() }?.let { screen += "\n\n$it" }
            brain.addResults(results, if (change.isEmpty()) screen else "$change\n$screen", shot)
        }
        pendingPlan?.cancel()
        ActivityLog.log("warn", "Ran out of steps")
        write(false)
        reply("I used my $step steps without finishing." + (if (track.notes.isEmpty()) "" else " What I have so far: ${track.notes.takeLast(4).joinToString("; ").take(400)}.") + " Say \"keep going\" and I'll continue.")
    }

    /** Tests each part of Nova for real and reports it in plain words (✓ works / ✗ what to do). */
    private suspend fun checkUp(cfg: AiConfig): String {
        val ctx = appCtx ?: return "I'm still starting up, try again in a second."
        val lines = ArrayList<String>()
        val svc = AgentService.instance
        lines += if (svc != null) "✓ Phone control (accessibility) is on" else "✗ Phone control is off: open ⚙ and tap \"Turn on\""
        if (svc != null) {
            val shot = if (android.os.Build.VERSION.SDK_INT >= 30) runCatching { svc.screenshotJpeg() }.getOrNull() else null
            lines += if (shot != null) "✓ I can see the screen (screenshots)" else "✗ Screenshots don't work, so I only read text on screen"
            val screen = svc.read()
            val n = screen.lines().count { it.startsWith("[") }
            lines += if (n > 0) "✓ I can read the screen ($n things on it now)" else "✗ I can't read the screen right now"
        }
        suspend fun timed(name: String, key: String, call: () -> String) {
            if (key.isBlank()) { lines += "– $name: no key added (⚙ Settings)"; return }
            val t = System.currentTimeMillis()
            lines += try {
                withTimeoutOrNull(20_000) { withContext(Dispatchers.IO) { call() } }
                    ?.let { "✓ $name answers (${String.format(java.util.Locale.US, "%.1f", (System.currentTimeMillis() - t) / 1000.0)}s)" }
                    ?: "✗ $name didn't answer within 20s"
            } catch (e: ProviderDown) {
                "✗ $name is out of free quota or busy right now (${e.message?.take(60)})"
            } catch (e: Exception) {
                "✗ $name: ${e.message?.take(90)}"
            }
        }
        timed("Groq (${Groq.currentModel(cfg.groqModel).substringAfterLast('/')})", cfg.groqKey) { Groq.complete(cfg.groqKey, cfg.groqModel, "Reply with just: OK") }
        timed("Gemini (${cfg.geminiModel})", cfg.geminiKey) { Gemini.ask(cfg.geminiKey, cfg.geminiModel, "Reply with just: OK") }
        for ((id, key) in cfg.extra) {
            val def = Providers.byId(id) ?: continue
            timed(def.name, key) { Providers.complete(ctx, def, key, "Reply with just: OK") }
            if (lines.last().startsWith("✓")) lines[lines.size - 1] = lines.last() + " · model ${Providers.model(ctx, def, key)}"
        }
        cfg.drivers.forEach { lines += "   ${label(it)}: ${Router.describe(it)}" }
        lines += "🔁 ${cfg.drivers.size} AI${if (cfg.drivers.size == 1) "" else "s"} to switch between" +
            if (cfg.drivers.size < 3) " (add backup keys in ⚙ so I never have to stop)" else ""
        val mic = ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        lines += if (mic) "✓ Microphone allowed" else "– Microphone not allowed (only needed for talking to me)"
        val tips = Procedures.allTips(ctx)
        val rules = tips.values.sumOf { l -> l.count { it.startsWith("The user said") } }
        lines += "🧠 I know ${Procedures.all(ctx).size} learned skills, ${tips.values.sumOf { it.size } - rules} app tips, $rules of your rules and ${Memory.facts(ctx).size} things about you"
        val bad = lines.count { it.startsWith("✗") }
        return (if (bad == 0) "All good, everything works 💪" else "Check-up: $bad thing${if (bad > 1) "s" else ""} need${if (bad > 1) "" else "s"} fixing") +
            "\n\n" + lines.joinToString("\n")
    }

    /** Times each kind of work in a task, so slow parts show up in the Activity log. */
    private class Stopwatch {
        private val start = System.currentTimeMillis()
        private val parts = LinkedHashMap<String, Long>()
        suspend fun <T> time(what: String, block: suspend () -> T): T {
            val t = System.currentTimeMillis()
            try { return block() } finally { parts[what] = (parts[what] ?: 0) + System.currentTimeMillis() - t }
        }
        fun report(): String {
            fun sec(ms: Long) = String.format(java.util.Locale.US, "%.1fs", ms / 1000.0)
            return "⏱ " + sec(System.currentTimeMillis() - start) + " total · " +
                parts.entries.sortedByDescending { it.value }.joinToString(" · ") { "${it.key} ${sec(it.value)}" }
        }
    }

    private val MULTI = Regex("(?i)\\b(and then|then|and|after that|choose|pick|select|find|search|look for|reply|send|message|messages|write|compare|best|scroll|watch|play .+ on|check|each|every|all|apps|inbox|unread|dms?)\\b|,")

    /** A real multi-step job (worth a plan and checks), not a one-tap thing. */
    internal fun isComplex(task: String): Boolean {
        val words = task.trim().split(Regex("\\s+")).size
        if (Smarts.ownList(task)) return false // her own lists take one tool, no plan (she once planned a calendar event for a party list)
        return worthPlanning(task) && words >= 4 && MULTI.containsMatchIn(task)
    }

    private class Check(val text: String, val done: Boolean, val onTrack: Boolean, val step: Int = 0)
    private class Plan(val steps: List<String>, val doneWhen: String)

    /** Real taps worth checking afterwards (typing, back and opening an app aren't). */
    private val CHECK_TOOLS = setOf("click", "long_click", "find_and_click", "tap", "swipe", "scroll")

    private val QUESTION = Regex("(?i)^\\s*(what|who|when|where|why|how|is|are|do|does|did|can|could|should|tell me|explain)\\b")
    private val ACTION = Regex("(?i)\\b(open|go( to| on)?|play|watch|listen|send|message|text|find|search|choose|pick|select|scroll|post|order|book|download|install|reply|share|save|turn|set up|subscribe|follow|like|comment|navigate|show me|set|make|increase|decrease|raise|lower|mute|unmute|start|stop|pause|resume|check|look at|look through|read|go through|see if|clear|delete|change|enable|disable|switch|add|create|call)\\b")

    /** Planning helps multi-step phone tasks, not quick questions or one-tap skills. */
    private fun worthPlanning(task: String): Boolean {
        val words = task.trim().split(Regex("\\s+")).size
        if (words < 3) return false
        if (QUESTION.containsMatchIn(task) && !ACTION.containsMatchIn(task)) return false
        return ACTION.containsMatchIn(task)
    }

    /**
     * The planner: the stronger AI (Gemini) thinks the whole task through once and writes short
     * steps; the fast AI then does them. Also used again to rethink when she gets stuck.
     */
    private suspend fun makePlan(svc: AgentService, cfg: AiConfig, task: String, history: List<ChatMsg>, situation: String): Plan? {
        testPlanner?.let { f -> return f(task).takeIf { it.isNotEmpty() }?.let { Plan(it, "") } }
        val ask = """
            You plan tasks for an assistant that controls an Android phone by tapping, typing and scrolling.
            The user's task: "$task"
            Earlier messages (those jobs are over; never plan anything for them, they only tell you what "it" or "that" in the task means): ${history.takeLast(if (Smarts.standsAlone(task)) 0 else 3).joinToString(" | ") { (if (it.fromUser) "User: " else "Nova: ") + it.text.take(150) }}
            What the user likes (memory): ${Memory.asPrompt(svc).take(600)}
            App now on screen: ${svc.currentPackage() ?: "unknown"}
            Installed apps: ${svc.appList().take(1500)}
            ${Procedures.matching(svc, task).take(800)}
            ${Mishaps.forPrompt(svc, task).take(900)}
            ${Procedures.tipsFor(svc, task).take(600)}
            ${Diary.forPrompt(task).take(900)}
            $situation

            The assistant's tools: open_app, search_in_app (youtube, spotify, youtube_music, tiktok, play_store, maps, google:
            lands straight on search results), find_and_click (tap by visible text, scrolls to find it), click, type_text,
            scroll, press (back/home/notifications/quick_settings), note (write down a finding for the final answer),
            open_settings (jumps straight to a settings page: ${SettingsPages.NAMES}, app_notifications/app_info with an app name),
            whatsapp_message, navigate, set_alarm, set_timer, web_search, look_up, look_at_screen, set_slider (sliders like
            brightness in one step), set_reminder ("remind me…" at a time), list_add/list_show/list_done/list_remove (the assistant's own lists: shopping, to-do,
            party, any list. Never another notes app unless the user names one), new_contact, find_contact, calendar_events, add_calendar_event, screen_time, apps_by_size (all apps, biggest first: for "which app
            takes the most space", "which apps could I delete").

            ${if (Samsung.isSamsung) Samsung.GUIDE else ""}

            How to plan well:
            - Each step is ONE thing you can see happen on screen ("Open Instagram", "Tap the messages icon (top right)",
              "Type 'Sam' in the search box"), not a vague goal ("handle messages").
            - Name the exact thing to tap where you know it, and where it usually is in that app.
            - Use shortcuts where they fit (search_in_app instead of tapping through menus).
            - What's in the calendar, the contacts or the call list is ONE step: calendar_events, find_contact, recent_calls. Never plan opening those apps to read them.
            - A switch in Settings on or off is ONE step: "change_setting <name> on" (with choices: "change_setting <name> <choice>"). Never plan scrolling through Settings: search it (search_in_app settings).
            - If the task covers several apps or items, do them one at a time and repeat the pattern for each:
              open it → get to the right screen → note what you find.
            - If the user wants information back (check, read, see if, look at), add "note what you find" steps,
              and end with "Tell the user what you found". Never plan to answer from memory instead of looking.
            - If the user wants you to choose, add a step to compare the options with what they like.
            - Start from the app on screen now if it helps. Skip steps that are already done.
            - Never plan to sign in, or to type emails, passwords or codes. If an app needs the user to sign in, the plan is
              to tell the user that.
            - Stop at the result: never add steps to go back, go home or close the app afterwards (unless the user asked for it).
            - Steps are plain words, never code or JSON. Plan the WHOLE task, to the very end, not only the first step.
              done_when is about the end result the user wants, not about an app being open.
            - "The cheapest", "the best", "compare": a step for every option (open it if its price isn't in the list), then choose.
            - search_in_app only works for the apps named there. In any other app: open it, then use its own search or departments.
            - "Notifications in app X" or other settings of one app: look inside that app (profile, gear, menu), not in Android's settings.
            - Something to follow (a note, a message with things to do): read all of it first, then one step for each thing on it.
            - Big jobs go in parts: one part per shop, page or item, each ending in a note of the result, then a part that puts it together (calc for sums).
            - After saving, adding or applying something, a step that looks if it's really there.
            - At most 8 steps, 14 for a big job. Say what finished looks like on screen.
            Reply as JSON: {"steps": ["..."], "done_when": "..."}
        """.trimIndent()
        // The best AI that's up right now plans (by its scorecard), not always Gemini: Gemini's few
        // daily uses ran out early and then she planned nothing at all.
        val least = if (situation.startsWith("Screen now") && isComplex(task)) 3 else 1
        val raw = race(cfg, ask, 10_000, 3) { r -> PlanWords.read(r, least) != null }
            ?: run { ActivityLog.log("warn", "Planner skipped (no AI answered in time)"); return null }
        return PlanWords.read(raw, least)?.let { Plan(it.first, it.second) }
    }

    /** A routine that runs by itself has nobody to ask. */
    @Volatile private var alone = false
    private fun helpOn(ctx: android.content.Context) = !alone && ctx.getSharedPreferences("nova", android.content.Context.MODE_PRIVATE).getBoolean("ask_help", true)

    /** It went wrong and you could show her how: not for messages (those are different every time) or while she's busy. */
    fun canShow() = lastTask.isNotBlank() && !running.value && !Teach.active.value && AgentService.instance != null && !Vault.secret(lastTask) && appCtx?.let { Messenger.parse(it, lastTask) } == null
    /** "Show her how": you do the task that went wrong once, and she remembers the way. */
    fun showHer() {
        val svc = AgentService.instance ?: return
        val task = lastTask.trim().trimEnd('.', '!', '?')
        if (task.isEmpty()) return
        Mishaps.lastMsg.value = null
        messages.add(ChatMsg(true, "Let me show you")); persist()
        reply("Yes please! I'm watching 👀 Do \"$task\" now, step by step. Tap **Done** at the top when you're finished.")
        Teach.start(svc, task)
    }

    private fun checkOn(ctx: android.content.Context) =
        ctx.getSharedPreferences("nova", android.content.Context.MODE_PRIVATE).getBoolean("check_steps", true)

    /**
     * Her eyes after every action: looks at the new screen (a screenshot when there's a Gemini key,
     * otherwise the element list) and says what's there, whether it helped, and what to do next.
     */
    private suspend fun analyze(
        svc: AgentService, cfg: AiConfig, task: String, steps: List<String>, last: String, screen: String, finishing: Boolean,
        doneWhen: String = "", plan: PlanTrack? = null, facts: String = "", pressed: String? = null, saw: String = "",
    ): Check? {
        val planned = plan?.steps.orEmpty()
        val ask = """
            You are the eyes of an assistant that controls an Android phone for its user.
            The user's task: "$task"
            Steps so far:
            ${steps.takeLast(6).joinToString("\n") { "- " + it.take(140) }}
            Last action: $last
            ${if (finishing) """The assistant now says the task is finished. Is it really complete as the user meant it?
            Its finish message IS how it tells the user, so don't wait for anything to be "said" or "spoken".
            If the user wanted information and the screen shows it (or showed it in the steps), done = true.
            If the user wanted a setting on/off and it is in that state now (even if it already was), done = true.
            Judge only what the user literally asked for; never add a next step they didn't mention ("open Timer" is done
            when the timer page is open: no time has to be set).
            Sliders snap to steps: a value within 3 of what was asked (29% for 30%) counts as done.
            "missing" is a result or a piece of information the user asked for, never a way to get there (a tab, a page, a tap).
            done = false only when something the user asked for clearly hasn't happened yet.""" else ""}
            ${if (doneWhen.isNotBlank()) "The task counts as done when: $doneWhen" else ""}
            ${if (planned.isEmpty()) "" else "The assistant's plan:\n" + planned.mapIndexed { i, st -> "${i + 1}. $st" }.joinToString("\n")}
            ${plan?.notes?.takeIf { it.isNotEmpty() }?.let { "Notes it took so far: " + it.joinToString(" | ").take(if (finishing) 2000 else 800) } ?: ""}
            ${if (facts.isEmpty()) "" else "What the phone itself says has changed since the task began (this is certain):\n$facts"}
            ${if (saw.isEmpty()) "" else saw.replace("you've", "it has").replace("kept for you, no need to go back for it", "this is certain")}
            ${if (!finishing) "" else """Check the whole task against all of that, part by part. Look hard at:
            - a total or a sum: is every item that belongs in it counted, and is it added up right?
            - "the cheapest", "the best", "the first": were ALL the options and their prices really seen? If not, missing = "the price of …".
            - a note or message with things to do: is every single one of them done?
            But if it honestly says that something can't be done (sold out, not there) and what was seen agrees, done = true and the proof is what was seen."""}
            ${if (pressed == null) "" else "It pressed \"$pressed\" and nothing seen since shows whether that worked. Unless the screen shows it, \"proof\" is empty and \"missing\" says what to open to see it (the basket, the list, the saved page)."}
            What the user likes (memory): ${Memory.asPrompt(svc).take(600)}
            Screen elements:
            ${screen.take(if (finishing) 6000 else 3500)}

            Reply as JSON: {"see": "one short sentence: what the screen shows now",
            "on_track": true if the last action moved toward the task,
            "done": true only if the whole task is fully complete (e.g. the chosen video is actually playing),
            "next": "the next step, naming the exact thing to tap; if the user asked to choose something, name the best option for them and why"${if (finishing) ",\n            \"proof\": \"what on the screen (or in the steps) shows it's done; empty if nothing shows it\",\n            \"missing\": \"what the user asked for that hasn't happened or can't be seen yet (e.g. 'the notifications switch was never shown'), or empty\"" else ""}${if (planned.isEmpty()) "" else ",\n            \"step\": the number of the plan step to work on now (the first one not done yet; ${planned.size + 1} if all are done)"}}
        """.trimIndent()
        // Fast: the screen as text, to the two best AIs at once (first good answer wins). A screenshot (Gemini)
        // only when there's hardly any text to read (videos, photos, games). Found on the test phone: the
        // screenshot check took up to 24s a task.
        val textLines = screen.lines().count { it.startsWith("[") && it.contains('"') }
        val needEyes = textLines < 5 && cfg.geminiKey.isNotBlank() && isUp("gemini")
        // Halfway a task the check is only a hint: 4 seconds at most, then on with the job. The final check gets its full time.
        val quick = if (!needEyes) race(cfg, ask, if (finishing) 8_000 else 4_000) { r -> r.contains("\"done\"") || r.contains("\"see\"") } else null
        if (quick == null && !needEyes && !finishing) { ActivityLog.log("info", "Check skipped: too slow"); return null }
        val raw = quick ?: withTimeoutOrNull(12_000) {
            try {
                if (cfg.geminiKey.isNotBlank() && isUp("gemini")) {
                    WorkOverlay.setHidden(true)
                    delay(60)
                    val img = try { svc.screenshotJpeg() } finally { WorkOverlay.setHidden(false) }
                    val schema = JSONObject().put("type", "OBJECT").put("properties", JSONObject()
                        .put("see", JSONObject().put("type", "STRING"))
                        .put("on_track", JSONObject().put("type", "BOOLEAN"))
                        .put("done", JSONObject().put("type", "BOOLEAN"))
                        .put("next", JSONObject().put("type", "STRING"))
                        .apply { if (finishing) { put("missing", JSONObject().put("type", "STRING")); put("proof", JSONObject().put("type", "STRING")) } }
                        .apply { if (planned.isNotEmpty()) put("step", JSONObject().put("type", "INTEGER")) })
                    val config = JSONObject().put("responseMimeType", "application/json").put("responseSchema", schema)
                    think(cfg, ask, preferGemini = true, geminiModel = cfg.geminiModel, image = img, config = config)
                } else think(cfg, ask, preferGemini = false, geminiModel = cfg.geminiModel)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ActivityLog.log("warn", "Check skipped: ${e.message?.take(100)}")
                null
            }
        } ?: (if (needEyes) race(cfg, ask, 8_000) { r -> r.contains("\"done\"") || r.contains("\"see\"") } else null) // eyes out: read the text instead
            ?: return null
        return runCatching {
            val j = JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
            val text = j.optString("see") + j.optString("next").let { if (it.isNotBlank()) " Next: $it" else "" }
            // Finishing: only "not done" when it can name what's missing (found on the test phone: it said
            // "the results are showing… not done" for finished tasks, again and again).
            val missing = j.optString("missing").trim().takeUnless { Regex("(?i)^(none|nothing|n/?a|-|null|\"\")?\\.?$").matches(it) }.orEmpty()
                .let { if (it.isNotEmpty() && Smarts.notMissing(it, task, steps)) { ActivityLog.log("info", "Not really missing: $it"); "" } else it }
            // …and only "done" with something on screen that shows it (found: "notifications are already off" without ever seeing them).
            val proof = j.optString("proof").trim().takeUnless { Regex("(?i)^(none|nothing|n/?a|-|null)?\\.?$").matches(it) }.orEmpty()
            val done = if (finishing) missing.isEmpty() && (proof.isNotEmpty() || j.optBoolean("done", false)) else j.optBoolean("done", false)
            Check((if (finishing && missing.isNotEmpty()) "Still missing: $missing. " else "") + text.trim(), done, j.optBoolean("on_track", true), j.optInt("step", 0))
        }.getOrNull()
    }

    /**
     * Finds something by sight (for icons and buttons without a readable label) and taps it.
     * Returns null when it clearly isn't on screen, so she doesn't tap at random.
     */
    private suspend fun visionTap(svc: AgentService, cfg: AiConfig, task: String, what: String): String? {
        WorkOverlay.setHidden(true)
        delay(80)
        val img = (try { svc.screenshotJpeg() } finally { WorkOverlay.setHidden(false) }) ?: return null
        val ask = """
            Screenshot of an Android phone. An assistant doing the task "$task" wants to tap: "$what".
            It may be an icon without text (e.g. a magnifier for search, a plus for create, a paper plane for send).
            Only answer found=true if you clearly see it. Give its centre as x and y from 0 to 1000 (fraction of width/height × 1000).
        """.trimIndent()
        val schema = JSONObject().put("type", "OBJECT").put("properties", JSONObject()
            .put("found", JSONObject().put("type", "BOOLEAN"))
            .put("x", JSONObject().put("type", "NUMBER"))
            .put("y", JSONObject().put("type", "NUMBER"))
            .put("what", JSONObject().put("type", "STRING")))
        val config = JSONObject().put("responseMimeType", "application/json").put("responseSchema", schema)
        val raw = withTimeoutOrNull(12_000) {
            val t0 = System.currentTimeMillis()
            try { withContext(Dispatchers.IO) { Gemini.ask(cfg.geminiKey, cfg.geminiModel, ask, img, config) }.also { usedGemini(true, t0) } }
            catch (e: CancellationException) { throw e }
            catch (e: ProviderDown) { markDown("gemini", e.message); usedGemini(false, t0, e.message); null }
            catch (e: Exception) { usedGemini(false, t0, e.message); null }
        } ?: return null
        val j = runCatching { JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)) }.getOrNull() ?: return null
        if (!j.optBoolean("found")) return null
        val fx = j.optDouble("x", -1.0); val fy = j.optDouble("y", -1.0)
        if (fx !in 0.0..1000.0 || fy !in 0.0..1000.0) return null
        val (w, h) = svc.realSize()
        val x = (fx / 1000 * w).toFloat(); val y = (fy / 1000 * h).toFloat()
        val r = svc.tap(x, y)
        ActivityLog.log("result", "Found \"$what\" by sight (${j.optString("what")}) @${x.toInt()},${y.toInt()}")
        return "It had no readable label, so I found it on a screenshot (${j.optString("what").take(60)}) and tapped it at ${x.toInt()},${y.toInt()}: $r"
    }

    /** Gemini looks at a screenshot and reports what's there, with tap positions. */
    private suspend fun lookAtScreen(svc: AgentService, cfg: AiConfig, task: String, question: String): String {
        if (cfg.geminiKey.isBlank()) return "Looking at the screen needs a Gemini key (Settings)."
        svc.hideOverlay()
        delay(150)
        val img = svc.screenshotJpeg() ?: return "Couldn't take a screenshot. Go by the elements on the screen."
        val (sw, sh) = svc.realSize()
        val ask = """
            This is a screenshot of an Android phone. An assistant controlling the phone is doing this task: "$task".
            ${if (question.isNotBlank()) "It asks: \"$question\"" else ""}
            Describe briefly what's on screen that matters for the task, and list the important things to tap.
            Give each item's centre as x and y from 0 to 1000 (fraction of the image width/height × 1000).
        """.trimIndent()
        val schema = JSONObject().put("type", "OBJECT").put("properties", JSONObject()
            .put("summary", JSONObject().put("type", "STRING"))
            .put("items", JSONObject().put("type", "ARRAY").put("items", JSONObject().put("type", "OBJECT").put("properties", JSONObject()
                .put("label", JSONObject().put("type", "STRING"))
                .put("x", JSONObject().put("type", "NUMBER"))
                .put("y", JSONObject().put("type", "NUMBER"))))))
        val config = JSONObject().put("responseMimeType", "application/json").put("responseSchema", schema)
        val t0 = System.currentTimeMillis()
        val raw = try {
            withContext(Dispatchers.IO) { Gemini.ask(cfg.geminiKey, cfg.geminiModel, ask, img, config) }.also { usedGemini(true, t0) }
        } catch (e: Exception) {
            if (e is ProviderDown) markDown("gemini", e.message)
            usedGemini(false, t0, e.message)
            return "Couldn't look at the screen: ${e.message}"
        }
        return runCatching {
            val j = JSONObject(raw)
            val sb = StringBuilder(j.optString("summary"))
            val items = j.optJSONArray("items") ?: JSONArray()
            if (items.length() > 0) sb.append("\nTap positions (use tap with x,y):")
            for (i in 0 until items.length()) {
                val it = items.getJSONObject(i)
                val x = (it.optDouble("x") / 1000 * sw).toInt()
                val y = (it.optDouble("y") / 1000 * sh).toInt()
                sb.append("\n- ").append(it.optString("label")).append(" @").append(x).append(',').append(y)
            }
            sb.toString()
        }.getOrDefault(raw)
    }

    /** Which way the switch she's about to tap has to go. "Hide silent notifications" is upside down: silent notifications off means that switch on. */
    private fun wantNow(svc: AgentService, prompt: String, resume: String, call: Call): Boolean? {
        // After "no, put that back" the job still says "turn on", but that's just what you don't want any more. (In her exam she fought with herself about it for two minutes.)
        if (Talk.isCorrected(prompt) || resume.startsWith("The user wants you to UNDO")) return null
        return Smarts.wantsSwitch(prompt)?.let { w -> if (call.name == "click" && Smarts.upsideDown(svc.label(call.args.optInt("id", -1)), prompt)) !w else w }
    }
    /** What she never does with this, however sure an AI is. */
    private fun handsOff(svc: AgentService, prompt: String, call: Call, pressed: String): String? {
        if (call.name in setOf("look_up", "web_search", "ask_gemini")) ownPerson(svc, prompt, call.args)?.let { who ->
            return "Not looked up: $who is in the user's own contacts, and that name stays off the internet. find_contact has their number, e-mail and address, calendar_events the appointments. If it isn't in there, say so. Never make it up." }
        // (In her exam an AI kept tapping it: seven taps open Android's hidden developer settings.)
        if (call.name in setOf("click", "find_and_click") && Regex("(?i)^build number\\b.*", RegexOption.DOT_MATCHES_ALL).matches(pressed) && !Regex("(?i)\\b(?:developer|usb|debug\\w*)\\b").containsMatchIn(prompt))
            return "Not tapped: tapping the build number a few times opens Android's developer settings. It's only there to be read: ${android.os.Build.DISPLAY}."
        return null
    }
    /** The third time she's told that a switch is right already, she stops. (An AI once tried the same one twelve times.) */
    private fun fedUp(no: MutableList<String>, result: String, pressed: String): String? {
        if (!result.startsWith("Not tapped: that switch is already ") && !result.startsWith("Not tapped: it's ")) return null
        no.add(pressed); val on = result.contains("already on") || result.contains("it's on")
        return if (no.count { it == pressed } < 3) null else "\"$pressed\" is ${if (on) "on" else "off"}, and that's how it should be as far as I can tell, so I stopped there. Tell me if you meant it the other way round."
    }

    /** Somebody from your contacts, by their whole name, in a question for the internet, while you didn't ask for the internet. (In her exam an AI looked up where a contact lives, and got a made-up answer.) */
    private fun ownPerson(svc: AgentService, prompt: String, a: JSONObject): String? {
        if (Regex("(?i)\\b(?:google|internet|online|web|news|wikipedia|browser|chrome)\\b").containsMatchIn(prompt)) return null
        val q = listOf("question", "query", "text", "prompt").joinToString(" ") { a.optString(it) }
        return PhoneData.mentioned(svc, q)?.takeIf { ' ' in it }
    }

    private suspend fun lookUp(cfg: AiConfig, question: String): String {
        if (cfg.geminiKey.isBlank()) return "Live info needs a Gemini key (Settings)."
        return try {
            val t0 = System.currentTimeMillis()
            withContext(Dispatchers.IO) { Gemini.lookUp(cfg.geminiKey, cfg.geminiModel, question) }.also { usedGemini(true, t0) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Gemini is the only one that can search live; another AI can still answer from what it knows.
            withContext(Dispatchers.IO) { askText(cfg, "Answer briefly: $question", json = false) }
                ?.let { "$it\n(Live search was unavailable, so this may be out of date: say so.)" }
                ?: "Couldn't look it up: ${e.message}"
        }
    }

    /**
     * Gemini's smart model has a tiny free daily limit (about 20 a day in late 2026). When it's used up,
     * use the everyday model for the next hour instead of treating all of Gemini as down. Blocking.
     */
    private fun geminiAsk(cfg: AiConfig, model: String, ask: String, image: String? = null, config: JSONObject? = null): String {
        val smart = model == GEMINI_SMART && model != cfg.geminiModel
        if (smart && isUp("gemini-smart")) {
            try { return Gemini.ask(cfg.geminiKey, model, ask, image, config) } catch (e: ProviderDown) {
                downUntil["gemini-smart"] = System.currentTimeMillis() + 3_600_000
                ActivityLog.log("warn", "Gemini's smart model is used up; using the everyday one for now")
            }
        }
        return Gemini.ask(cfg.geminiKey, if (smart) cfg.geminiModel else model, ask, image, config)
    }

    private suspend fun askGemini(cfg: AiConfig, task: String, question: String): String = try {
        withContext(Dispatchers.IO) {
            geminiAsk(
                cfg, GEMINI_SMART,
                "You are helping an assistant that controls an Android phone. The user's task: \"$task\".\n" +
                    "Question: $question\nAnswer clearly and briefly.",
            )
        }
    } catch (e: Exception) {
        "Gemini couldn't answer: ${e.message}"
    }

    /** Fills in the form for a new contact and saves it; null when she can't see that it worked. */
    private suspend fun saveContact(svc: AgentService, a: JSONObject): String? {
        val who = a.optString("name").trim(); if (who.isEmpty()) return null
        val from = svc.currentPackage()
        Skills.run(svc, "new_contact", a)
        // Only when the form really shows the name, and only done when the form is gone.
        val save = Regex("\"Save\"|\\(Save\\)")
        fun form(s: String) = save.containsMatchIn(s) && (s.contains(who.substringBefore(' '), true) || OwnWindow.want && svc.holds(who.substringBefore(' ')))
        if (svc.waitFor(9000, ::form) == null) {
            // On a very slow phone the form never came. Once more, but only when it really isn't there: nobody is added twice.
            val front = svc.currentPackage(); ActivityLog.log("info", "The new contact page didn't come (I see ${front ?: "nothing"})")
            if (front == null || front != from && front != Moments.home(svc)) { if (svc.waitFor(6000, ::form) == null) return null }
            else { Skills.run(svc, "new_contact", a); if (svc.waitFor(12_000, ::form) == null) return null }
        }
        svc.findAndClick("Save", searchList = false)
        // Contacts can take a while to draw its next page; giving up early could add the same person twice.
        if (svc.waitFor(10_000) { !it.startsWith("(") && !save.containsMatchIn(it) } == null) return null
        // The phone book has the last word. (In her big exam the form was gone, and so was the contact.)
        val nr = a.optString("phone"); fun there() = nr.isBlank() || PhoneData.knows(svc, nr) != false
        for (t in 0 until 12) { if (withContext(Dispatchers.IO) { there() }) break; delay(400); if (t == 6) svc.findAndClick("Skip", searchList = false) }
        return if (!withContext(Dispatchers.IO) { there() }) null else "Added $who (${a.optString("phone")}) to your contacts."
    }

    private suspend fun execute(svc: AgentService, name: String, a: JSONObject): String = when (name) {
        // Reading the calendar goes in one step, without its app. (In her exam she tapped through the app for a minute.)
        "open_app" -> if (Regex("(?i)(?:google )?calendar").matches(a.optString("name").trim()) && Smarts.onlyReadsCalendar(taskNow.value))
            "You don't need the app: this is what's in the calendar.\n" + withContext(Dispatchers.IO) { PhoneData.run(svc, "calendar_events", JSONObject().put("days", 7)) } + "\n(calendar_events shows more days.)"
        else svc.openApp(a.optString("name"))
        "open_window" -> Popup.open(svc, a.optString("name"), a.optString("search").let { if (it == "null") "" else it })
        "split_screen" -> Split.apps(svc, Split.Ask(a.optString("top"), a.optString("bottom"), true))?.let { (x, y) -> Split.open(svc, x, y, true) } ?: "I need two different apps that are on this phone. Closest: ${AppMatch.suggest(a.optString("top"), svc.launchableApps().values.toList()).joinToString(", ")}, ${AppMatch.suggest(a.optString("bottom"), svc.launchableApps().values.toList()).joinToString(", ")}."
        "find_and_click" -> svc.findAndClick(a.optString("text"))
        // "click" with a place instead of a number: she means a tap there. (In her big exam that failed nine times in a row.)
        "click" -> if (a.optInt("id", -1) < 0 && a.has("x") && a.has("y")) svc.tap(a.optDouble("x").toFloat(), a.optDouble("y").toFloat()) else svc.click(a.optInt("id", -1))
        "long_click" -> svc.click(a.optInt("id", -1), long = true)
        "type_text" -> svc.type(if (a.has("id")) a.optInt("id") else null, a.optString("text"), a.optBoolean("submit"))
        "scroll" -> {
            val n = a.optInt("times", 1).coerceIn(1, 10)
            val pause = (a.optDouble("watch_seconds", if (n > 1) 3.0 else 0.0).coerceIn(0.0, 30.0) * 1000).toLong()
            var r = ""
            var moved = 0
            // What goes by while she scrolls several pages in one go, so she doesn't miss what she's looking for.
            // (In her exam the answer was on page two, and she scrolled to the bottom five times.)
            val passed = LinkedHashSet<String>(); val start = if (n > 1) texts(svc.read()).toSet() else emptySet()
            for (i in 0 until n) {
                if (i > 0 && pause > 0) delay(pause)
                // The id only fits the first screen; after that, scroll the main list.
                r = svc.scroll(if (i == 0 && a.has("id")) a.optInt("id") else null, a.optString("direction", "down"))
                if (r.startsWith("S") && !r.contains("looks the same")) moved++ else break
                if (n > 1 && i < n - 1) { delay(250); texts(svc.read()).filterTo(passed) { it !in start } }
            }
            val by = if (moved > 1) passed.joinToString(" | ").take(1800) else ""
            if (n > 1) "Scrolled $moved of $n times. Last: $r" + (if (by.isEmpty()) "" else "\nPassed on the way (no longer on screen; use find_and_click with its name to open one): $by") else r
        }
        "tap" -> if (!a.has("x") && a.has("id")) svc.click(a.optInt("id", -1)) else if (!a.has("x") || !a.has("y")) "Couldn't tap: say where (x and y), or use click with the id." else svc.tap(a.optDouble("x").toFloat(), a.optDouble("y").toFloat())
        "swipe" -> svc.swipe(a.optDouble("x1").toFloat(), a.optDouble("y1").toFloat(), a.optDouble("x2").toFloat(), a.optDouble("y2").toFloat())
        "press" -> svc.press(a.optString("key"))
        "set_slider" -> svc.setSlider(if (a.has("id")) a.optInt("id") else null, a.optInt("percent", 100), a.optString("name")).let { r ->
            // The brightness isn't on this screen: she knows which page has it.
            if (!r.startsWith("There") || !a.optString("name").contains("bright", true)) r else {
                svc.arrive { Skills.run(svc, "open_settings", JSONObject().put("page", "display")) }
                svc.setSlider(null, a.optInt("percent", 100), "brightness")
            }
        }
        "add_calendar_event" -> addEvent(svc, a)
        // Somebody she already has, with another number: that's changing it, not a second one with the same name.
        "new_contact" -> (if (Smarts.changeIt(taskNow.value) != null || Regex("(?i)\\b(?:change|update|replace|new number|old number|edit)\\b").containsMatchIn(taskNow.value)) a.optString("phone").takeIf { it.length > 5 }?.let { PhoneData.newNumber(svc, a.optString("name").trim(), it) } else null)
            ?.let { (who, was) -> "Done and saved: $who's number is ${a.optString("phone")} now (it was $was). Nothing more to tap." }
            // She used to leave the form open for her AI to save, and it went on with the next job: nobody was saved.
            ?: saveContact(svc, a)?.let { "$it It's saved, nothing more to tap." } ?: "The new contact form is open and filled in, but NOT saved yet. Check it on screen, then tap Save before you do anything else. If the form is gone, call new_contact once more."
        "wait" -> {
            val before = svc.read()
            delay((a.optDouble("seconds", 2.0).coerceIn(1.0, 10.0) * 1000).toLong())
            // Found on the test phone: she waited 3 seconds, twelve times, on a page that was simply finished.
            if (!Ways.still(svc.read(), before)) "Waited." else "Waited. The screen is the same as before. If you were waiting for a page to load: this is all of it. Use what's here, or go another way."
        }
        in Extras.names -> withContext(Dispatchers.IO) { Extras.run(svc, name, a) }
        "open_settings" -> svc.arrive { Skills.run(svc, name, a) }
        "change_setting" -> {
            val n = a.optString("name").trim().removeSurrounding("\"")
            val v = a.optString("value").trim().let { if (it == "null" || it.lowercase() in setOf("on", "off", "true", "false")) "" else it }
            if (n.isEmpty() || !a.has("on") && v.isEmpty()) "Say which switch, and on or off."
            else if (Finder.CAREFUL.containsMatchIn(n)) "Not by this tool: that one matters too much to flip by name. Open its page and look, and ask the user first if they didn't ask for exactly this."
            else if (v.isNotEmpty()) svc.findChoice(n, v) ?: ("Not picked yet. " + svc.lastFind.ifEmpty { "The settings search found nothing for \"$n\". Try once more with other words." })
            else svc.settingsSwitch(n, a.optBoolean("on")) ?: ("No switch is clearly \"$n\". " + svc.lastFind.ifEmpty { "The settings search found nothing for it. Try once more with other words, or open_settings with the page where it belongs." } + if ("closest" in svc.lastFind) " Tap the one that fits; if none does, call change_setting once more with other words. Don't scroll through Settings." else "")
        }
        "search_in_app" -> if (a.optString("app").contains("settings", true)) svc.searchSettings(a.optString("query").ifBlank { return "Say what to search for." }) else Skills.run(svc, name, a)
        else -> if (Skills.handles(name)) Skills.run(svc, name, a) else "Unknown tool $name."
    }

    /** Only the words on a screen, line by line. */
    private fun texts(screen: String) = screen.lines().mapNotNull { Regex("^\\[\\d+] \\w+(?: for)? \"(.+?)\"").find(it)?.groupValues?.get(1)?.takeIf { t -> t.length > 2 } }

    private const val UNSAVED = "NOT saved yet"
    /** Fills in the event, saves it, and only says "Added" when it's really in there. (She once said so while the form was still open.) */
    private suspend fun addEvent(svc: AgentService, a: JSONObject): String {
        val r = svc.arrive { Skills.run(svc, "add_calendar_event", a) }
        if (UNSAVED !in r) return r
        val title = a.optString("title"); val not = "The event is filled in on screen but $UNSAVED. Tap Save, and check that the form is gone, before you say it's added."
        val save = Regex("\"Save\"|\\(Save\\)")
        if (svc.waitFor(7000) { it.contains(title, true) && save.containsMatchIn(it) } == null) return not
        svc.findAndClick("Save", searchList = false)
        if (svc.waitFor(6000) { !it.startsWith("(") && !save.containsMatchIn(it) } == null) return not
        val start = runCatching { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).parse(a.optString("start"))!!.time }.getOrDefault(0L)
        if (withContext(Dispatchers.IO) { PhoneData.hasEvent(svc, title, start) } == false) return "$not (It isn't in the calendar yet: maybe the app asks something first. Look at the screen.)"
        return "Added \"$title\" to your calendar: ${java.text.SimpleDateFormat("EEEE d MMMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(start))}."
    }
    /** The last thing she did was fill in an event, and nobody tapped Save since. */
    internal fun unsaved(steps: List<String>): Boolean = steps.indexOfLast { it.startsWith("add_calendar_event(") && UNSAVED in it }.let { i -> i >= 0 && steps.drop(i + 1).none { Regex("^(click|find_and_click|tap|press)\\(").containsMatchIn(it) && !FAILED.containsMatchIn(it) } }

    private const val TELL_USER = "Not sent. Tell the user exactly this: "
    /** Her AI worded or picked the message; the sending itself goes by hand through the vault. */
    private suspend fun sendMessage(svc: AgentService, prompt: String, a: JSONObject): String {
        val text = a.optString("text").trim()
        if (text.isEmpty() || a.optString("to").isBlank()) return "Say who it's for and what the message is."
        // Your own words need no second look; words she made up do (unless you switched that off).
        fun core(s: String) = " " + s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.joinToString(" ") + " "
        return when (val r = Messenger.send(svc, Messenger.Msg(a.optString("to"), a.optString("app").let { Vault.appKey(it) }, text), prompt, words = core(prompt).contains(core(text)))) {
            is Messenger.Out.Sent -> { Undo.remember(emptyList(), listOf(Undo.MESSAGE)); Apprentice.text = listOf(a.optString("to"), a.optString("app").let { Vault.appKey(it) }.orEmpty(), text); r.said }
            is Messenger.Out.Say -> TELL_USER + r.said
            is Messenger.Out.Stuck -> "Not sent yet: ${r.why}. Go on from this screen yourself: check it's the right person's chat, type the message and tap Send."
        }
    }

    /** One learned step, without an AI. Null when that's not for her hands alone. */
    internal suspend fun step(svc: AgentService, s: String): String? {
        val quoted = s.substringAfter('"', "").substringBeforeLast('"')
        return when {
                s.startsWith("open settings page ") -> svc.arrive { Skills.run(svc, "open_settings", JSONObject().put("page", s.substringAfter('"').substringBefore('"'))
                    .put("app", s.substringAfter(" for \"", "").substringBeforeLast('"'))) }
                s.startsWith("search settings for \"") -> svc.searchSettings(quoted).takeIf { "nothing came up" !in it && it.startsWith("Searched") }
                s.startsWith("set setting \"") -> svc.findChoice(quoted, s.substringAfterLast("\" to "))
                s.startsWith("find setting \"") -> svc.settingsSwitch(quoted, s.endsWith(" on"))
                s.startsWith("search ") && s.contains(" for \"") -> Skills.run(svc, "search_in_app", JSONObject().put("app", s.removePrefix("search ").substringBefore(" for \"")).put("query", s.substringAfter(" for \"").substringBeforeLast('"')))
                s.startsWith("switch \"") -> svc.setSwitch(quoted, s.endsWith(" on")).let { r -> if (r.startsWith("Turned") || r.contains("already")) r else null }
                s.startsWith("set slider \"") -> svc.setSlider(null, s.substringAfterLast(' ').toIntOrNull() ?: return null, quoted).let { r -> if (r.contains(" is now at ")) r else null }
                // Older skills remember a switch as a plain tap (could turn it back off), and Send, Buy or Delete
                // still get her full attention: she asks first where she should.
                s.startsWith("tap \"") && (Smarts.RISKY_TAP.containsMatchIn(quoted) || svc.switchCalled(quoted) != null) -> null
                s.startsWith("open ") -> svc.openApp(s.removePrefix("open "))
                // Only what's on screen (one short wait if it's still loading): a full scroll search for a button that
                // isn't there cost 27s on the test phone. If it's missing, the AI takes over from here.
                s.startsWith("tap \"") -> s.substringAfter('"').substringBeforeLast('"').let { t ->
                    svc.findAndClick(t, searchList = false).let { r -> if (FAILED.containsMatchIn(r) || r.startsWith("Nothing")) { delay(700); svc.findAndClick(t, searchList = false) } else r }
                }
                s.startsWith("scroll ") -> svc.scroll(null, s.removePrefix("scroll "))
                s.startsWith("press ") && s != "press enter" -> svc.press(s.removePrefix("press "))
                s.startsWith("look up \"") -> svc.type(null, quoted, true).takeIf { it.startsWith("Typed") && "Pressed enter" in it }
                s.startsWith("type \"") -> svc.type(null, s.substringAfter('"').substringBeforeLast('"'), false)
                else -> null  // typing, skills, coordinates: leave to the AI
        }
    }

    /** Replays learned steps that don't need the AI. Stops at the first one it can't do. */
    private suspend fun replay(svc: AgentService, r: Procedures.Recipe): List<String> {
        val done = ArrayList<String>()
        for (s in r.steps) {
            setStatus(svc, "from memory: $s")
            val res = step(svc, s) ?: break
            if (FAILED.containsMatchIn(res)) break
            done.add(s)
            val opened = svc.lastOpenedPkg ?: Skills.lastShortcutPkg
            svc.lastOpenedPkg = null
            Skills.lastShortcutPkg = null
            svc.settledScreen(opened)
        }
        return done
    }

    // ---------- Asking permission (only for risky things) ----------

    class Pending(val question: String, val kind: String, val answer: CompletableDeferred<Boolean>)
    val pending = mutableStateOf<Pending?>(null)

    /** The things Nova asks about, with the label used in Settings. */
    val ASK_KINDS = linkedMapOf(
        "own_words" to "Sending messages she wrote herself",
        "delete" to "Deleting anything",
        "money" to "Spending money",
        "public" to "Posting in public",
        "account" to "Account & security changes",
        "offline" to "Turning off internet",
    )

    fun asksAbout(ctx: android.content.Context, kind: String) =
        ctx.getSharedPreferences("nova", android.content.Context.MODE_PRIVATE).getBoolean("ask_$kind", true)

    fun answer(yes: Boolean) {
        val p = pending.value ?: return
        pending.value = null
        AgentService.instance?.hideConfirm()
        ActivityLog.log("result", if (yes) "You said yes" else "You said no")
        p.answer.complete(yes)
    }

    internal suspend fun confirm(svc: AgentService, question: String, kind: String): String {
        val k = kind.trim().lowercase()
        if (k in ASK_KINDS && !asksAbout(svc, k)) {
            ActivityLog.log("result", "Allowed without asking ($k): $question")
            return "Approved: the user lets you do this without asking. Do it now."
        }
        ActivityLog.log("warn", "Asking you: $question")
        val d = CompletableDeferred<Boolean>()
        pending.value = Pending(question, k, d)
        status.value = "waiting for you"
        mood.value = Mood.Idle
        svc.hideOverlay()
        if (!MainActivity.inFront && !HomeActivity.inFront) svc.showConfirm(question)
        if (spokenRequest || speakMode == "always") Speaker.say(question)
        val yes = try {
            withTimeoutOrNull(120_000) { d.await() }.also { if (it == true && k == "money") Wallet.yes(question) }
        } finally {
            if (pending.value?.answer === d) pending.value = null
            svc.hideConfirm()
        }
        return when (yes) {
            true -> "The user said YES. Do it now, without asking again."
            false -> "The user said NO. Don't do it. Finish and say so briefly."
            null -> "No answer after 2 minutes. Don't do it. Finish and tell the user."
        }
    }

    /** Tools that tap and type on screen: watched for getting stuck. */
    private val UI_TOOLS = setOf("go_to", "click", "long_click", "find_and_click", "tap", "swipe", "scroll", "press", "type_text", "open_app", "set_slider")

    /** Tools that only look or think; they don't change the screen. */
    private val INFO_TOOLS = setOf("note", "calc", "confirm", "look_at_screen", "look_up", "ask_gemini", "finish", "wait", "remember", "forget",
        "recent_notifications", "phone_info", "copy_text", "use_camera", "look_at_photo", "start_focus", "stop_focus", "focus_status", "media", "list_add", "list_show", "list_done", "list_remove",
        "remember_place", "place_reminder", "list_place_reminders", "delete_place_reminder", "keep_watch", "list_watches", "stop_watch")

    /** One step in words, for learned recipes. Null for steps not worth repeating. */
    private fun stepText(svc: AgentService, c: Call): String? {
        val a = c.args
        return when (c.name) {
            "open_app" -> "open ${a.optString("name")}"
            "click" -> "tap \"${svc.label(a.optInt("id", -1))}\""
            "long_click" -> "hold \"${svc.label(a.optInt("id", -1))}\""
            "find_and_click" -> "tap \"${a.optString("text")}\""
            "type_text" -> if (Procedures.lookedUp(a.optString("text"), svc.label(a.optInt("id", -1)), taskNow.value)) "look up \"${a.optString("text").trim()}\"" else "type into \"${svc.label(a.optInt("id", -1))}\"" + if (a.optBoolean("submit")) " + enter" else ""
            "scroll" -> "scroll ${a.optString("direction")}"
            "press" -> "press ${a.optString("key")}"
            "tap", "swipe" -> c.name
            "open_settings" -> "open settings page \"${a.optString("page")}\"" + (a.optString("app").takeIf { it.isNotBlank() }?.let { " for \"$it\"" } ?: "")
            "change_setting" -> if (a.optString("value").let { it.isNotEmpty() && it != "null" }) "set setting \"${a.optString("name")}\" to ${a.optString("value")}" else "find setting \"${a.optString("name")}\" ${if (a.optBoolean("on")) "on" else "off"}"
            "search_in_app" -> "search ${a.optString("app")} for \"${a.optString("query")}\""
            in INFO_TOOLS -> null
            else -> c.name  // a skill
        }
    }

    private fun describe(name: String, a: JSONObject) = when (name) {
        "open_app" -> "opening ${a.optString("name")}"
        "open_window" -> "opening a window"
        "split_screen" -> "putting two apps next to each other"
        "find_and_click" -> "tapping ${a.optString("text")}"
        "change_setting" -> "looking for ${a.optString("name")}"
        "type_text" -> "typing"
        "scroll" -> "scrolling"
        "wait" -> "waiting"
        "set_alarm" -> "setting an alarm"
        "set_reminder" -> "setting a reminder"
        "add_calendar_event" -> "adding it to your calendar"
        "remember" -> "remembering"
        "navigate" -> "starting directions"
        "press" -> "pressing ${a.optString("key")}"
        else -> "tapping"
    }

    internal fun setStatus(svc: AgentService, s: String) {
        if (!running.value) return // a stopped task finishing late
        status.value = s
        mood.value = if (s == "thinking…" || s.startsWith("asking") || s.startsWith("switching")) Mood.Thinking else Mood.Acting
        svc.showOverlay(s)
    }
}
