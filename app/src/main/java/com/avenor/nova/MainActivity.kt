package com.avenor.nova

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.avenor.nova.ui.GlowFrame
import com.avenor.nova.ui.Nova
import com.avenor.nova.ui.NovaCore
import com.avenor.nova.ui.ReactiveBackground
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.core.animateDpAsState
import com.avenor.nova.ui.AuroraBackground
import com.avenor.nova.ui.Kind
import com.avenor.nova.ui.MindData
import com.avenor.nova.ui.MiniMind
import com.avenor.nova.ui.Pal
import com.avenor.nova.ui.ParticleMind
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_LISTEN = "listen"
        const val EXTRA_TAB = "tab"
        /** Opens the page where you choose which apps she may read. */
        const val EXTRA_CHOOSE = "choose_apps"
        /** A tab to switch to (from the widget's Lists button). */
        val openTab = mutableStateOf<Tab?>(null)
        /** True while Nova's own screen is in front. */
        @Volatile var inFront = false
        /** Bumped each time Nova is opened as the assistant: the screen starts listening. */
        val listenRequests = mutableIntStateOf(0)
        /** Screenshot tests open a given tab / sheet straight away. */
        internal var startTab: Tab? = null
        internal var brainSays = "" // for the pictures
        internal var startSheet: String? = null
        /** Test hook: show the backup brains list opened. */
        internal var backupsOpen = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        Speaker.init(this)
        Agent.init(this)
        Nudges.schedule(this)
        Focus.init(this)
        WhatsNew.check(this)
        handle(intent)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Nova.Pink, onPrimary = Nova.OnPink,
                    surface = Color(0xFF170D18), onSurface = Nova.Text,
                    background = Nova.Bg, onBackground = Nova.Text,
                ),
            ) { NovaApp(this) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onPause() {
        inFront = false
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        inFront = true
        Agent.serviceOn.value = AgentService.instance != null
        if (WakeService.enabled(this) && WakeService.instance == null &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) WakeService.start(this)
    }

    private fun handle(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_CHOOSE, false) == true) { intent.removeExtra(EXTRA_CHOOSE); Missed.choosing.value = true }
        intent?.getStringExtra(EXTRA_TAB)?.let { t -> runCatching { Tab.valueOf(t) }.getOrNull()?.let { openTab.value = it } }
        val fromAssistant = intent?.getBooleanExtra(EXTRA_LISTEN, false) == true || intent?.action == Intent.ACTION_ASSIST
        if (fromAssistant) {
            // Show on top of the lock screen when opened with the side button.
            if (Build.VERSION.SDK_INT >= 27) {
                setShowWhenLocked(true)
                setTurnScreenOn(true)
            }
            listenRequests.intValue++
        }
    }

    /** Commands need the phone unlocked: ask the user to unlock first. */
    fun unlockThen(action: () -> Unit) {
        val km = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        if (km.isKeyguardLocked) {
            km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    action()
                }
            })
        } else action()
    }
}

private fun prefs(ctx: Context) = ctx.getSharedPreferences("nova", Context.MODE_PRIVATE)
private const val FAST_MODEL = "gemini-flash-lite-latest"
private const val SMART_MODEL = GEMINI_SMART

private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> "Good morning"
    in 12..17 -> "Good afternoon"
    in 18..22 -> "Good evening"
    else -> "Good night"
}

@Composable
private fun NovaApp(activity: MainActivity) {
    val ctx = LocalContext.current
    val p = remember { prefs(ctx) }
    var geminiKey by remember { mutableStateOf(p.getString("key", "") ?: "") }
    var geminiModel by remember { mutableStateOf(p.getString("model", FAST_MODEL) ?: FAST_MODEL) }
    var groqKey by remember { mutableStateOf(p.getString("groq_key", "") ?: "") }
    var groqModel by remember { mutableStateOf(p.getString("groq_model", Groq.AUTO) ?: Groq.AUTO) }
    var speakMode by remember { mutableStateOf(p.getString("speak", "voice") ?: "voice") }
    var autoListen by remember { mutableStateOf(p.getBoolean("auto_listen", false)) }
    var wakeWord by remember { mutableStateOf(p.getBoolean("wake_word", false)) }
    val wakePermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.RECORD_AUDIO] == true) {
            p.edit().putBoolean("wake_word", true).apply()
            wakeWord = true
            WakeService.start(ctx)
        } else {
            wakeWord = false
        }
    }
    fun setWake(on: Boolean) {
        if (on) {
            val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            wakePermissions.launch(perms.toTypedArray())
        } else {
            p.edit().putBoolean("wake_word", false).apply()
            wakeWord = false
            WakeService.stop(ctx)
        }
    }
    var showSettings by remember { mutableStateOf(MainActivity.startSheet == "settings" || (MainActivity.startSheet == null && geminiKey.isBlank() && groqKey.isBlank())) }
    var showMemory by remember { mutableStateOf(MainActivity.startSheet == "memory") }
    var tab by remember { mutableStateOf(MainActivity.startTab ?: Tab.Overview) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val uiScope = rememberCoroutineScope()
    LaunchedEffect(speakMode) { Agent.speakMode = speakMode }

    var input by remember { mutableStateOf("") }
    var transcript by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf("") }
    val mood by Agent.mood
    val level by Agent.level
    val running by Agent.running
    val status by Agent.status
    val serviceOn by Agent.serviceOn

    fun send(text: String, byVoice: Boolean) {
        val t = text.trim()
        if (t.isEmpty()) return
        input = ""
        transcript = ""
        tab = Tab.Chat
        activity.unlockThen { Agent.run(t, AiConfig(groqKey, groqModel, geminiKey, geminiModel, Providers.keys(ctx)), byVoice) }
    }

    val voice = remember {
        VoiceInput(
            ctx,
            onPartial = { transcript = it },
            onFinal = { send(it, true) },
            onFail = { hint = it; transcript = "" },
        )
    }
    DisposableEffect(Unit) { onDispose { voice.destroy() } }

    val systemVoice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { send(it, true) }
    }
    fun startListening() {
        hint = ""
        transcript = ""
        if (!voice.start()) runCatching { systemVoice.launch(Voice.recognizeIntent(ctx)) }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startListening() else hint = "Nova needs the microphone to hear you."
    }
    fun listen() {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startListening()
        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    val wantTab by MainActivity.openTab
    LaunchedEffect(wantTab) { wantTab?.let { tab = it; MainActivity.openTab.value = null } }
    val listenRequests by MainActivity.listenRequests
    LaunchedEffect(listenRequests) { if (listenRequests > 0 && !running) { tab = Tab.Chat; listen() } }
    LaunchedEffect(Unit) { if (autoListen && listenRequests == 0) listen() }
    LaunchedEffect(Unit) { Updater.check() }
    LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Exams.check(ctx) } } }
    LaunchedEffect(hint) {
        if (hint.isNotEmpty()) {
            kotlinx.coroutines.delay(3500)
            hint = ""
        }
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        scrimColor = Color(0x99000000),
        drawerContent = {
            NovaDrawer(
                current = tab,
                onTab = { tab = it; uiScope.launch { drawer.close() } },
                onMemory = { tab = Tab.Vault; uiScope.launch { drawer.close() } },
                onSettings = { showSettings = true; uiScope.launch { drawer.close() } },
            )
        },
    ) {
    Box(Modifier.fillMaxSize().background(Nova.Bg)) {
        AuroraBackground(mood)

        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            TopBar(
                title = tab.title,
                showClear = tab == Tab.Chat && Agent.messages.isNotEmpty(),
                onMenu = { uiScope.launch { drawer.open() } },
                onClear = { Agent.clearChat() },
                onMemory = { tab = Tab.Vault },
                onSettings = { showSettings = true },
            )

            FocusBanner()
            AnimatedVisibility(!serviceOn) {
                AccessBanner(onTurnOn = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(
                    targetState = tab,
                    transitionSpec = {
                        (fadeIn(tween(450)) + slideInVertically(tween(450)) { it / 12 }) togetherWith fadeOut(tween(200))
                    },
                    label = "tab",
                ) { t ->
                    when (t) {
                        Tab.Overview -> Overview(
                            onAsk = { listen() },
                            onInbox = { tab = Tab.Inbox },
                            onReply = { who -> input = "Reply to $who: " },
                            onMemory = { tab = Tab.Vault },
                            onTab = { tab = it },
                            onSuggest = { input = it; tab = Tab.Chat },
                            onRun = { send(it, false) },
                        )
                        Tab.Inbox -> InboxPage(onReply = { who -> input = "Reply to $who: " })
                        Tab.Activity -> ActivityPage()
                        Tab.Diary -> DiaryPage()
                        Tab.Room -> RoomPage()
                        Tab.Exams -> ExamsPage()
                        Tab.Brain -> BrainPage(MainActivity.brainSays)
                        Tab.Vault -> VaultPage(onMemories = { showMemory = true })
                        Tab.Lists -> ListsPage(onSuggest = { input = it; tab = Tab.Chat })
                        Tab.Routines -> RoutinesPage(onSuggest = { input = it; tab = Tab.Chat })
                        Tab.Chat -> if (Agent.messages.isEmpty()) Hero(onSuggestion = { send(it, false) }) else Chat()
                    }
                }
            }

            val pending by Agent.pending
            AnimatedVisibility(
                pending != null,
                enter = fadeIn(tween(250)) + slideInVertically(spring(dampingRatio = 0.7f)) { it },
                exit = fadeOut(tween(150)),
            ) { pending?.let { ConfirmCard(it.question) } }

            LiveLine(mood = mood, running = running, status = status, transcript = transcript, hint = hint)

            InputBar(
                value = input,
                onValue = { input = it },
                mood = mood,
                level = level,
                running = running,
                onSend = { send(input, false) },
                onMic = {
                    when {
                        running -> Agent.stop()
                        mood == Mood.Listening -> voice.stop()
                        mood == Mood.Speaking -> Speaker.stop()
                        input.isNotBlank() -> send(input, false)
                        else -> listen()
                    }
                },
            )
        }

        if (showMemory) MemorySheet(onClose = { showMemory = false })
        if (Scrapbook.open.value) ScrapbookSheet { Scrapbook.open.value = false }
        if (Report.open.value) ReportSheet { Report.open.value = false }
        if (OwnTest.open.value) OwnTestSheet { OwnTest.open.value = false }
        if (Missed.choosing.value) MissedSheet { Missed.choosing.value = false }

        // The settings lie on top of everything, so they step aside for these pages (and come back afterwards).
        if (showSettings && !Report.open.value && !OwnTest.open.value && !Missed.choosing.value) {
            SettingsSheet(
                groqKey, { groqKey = it }, geminiKey, { geminiKey = it },
                geminiModel, { geminiModel = it }, groqModel, { groqModel = it },
                speakMode, { speakMode = it }, autoListen, { autoListen = it },
                wakeWord, { setWake(it) },
                serviceOn = serviceOn,
                onClose = {
                    if (geminiModel.isBlank()) geminiModel = FAST_MODEL
                    if (groqModel.isBlank()) groqModel = Groq.AUTO
                    p.edit().putString("key", geminiKey).putString("model", geminiModel)
                        .putString("groq_key", groqKey).putString("groq_model", groqModel)
                        .putString("speak", speakMode).putBoolean("auto_listen", autoListen).apply()
                    showSettings = false
                },
            )
        }
    }
    }
}

// ---------- Top ----------

@Composable
private fun TopBar(
    title: String, showClear: Boolean, onMenu: () -> Unit, onClear: () -> Unit, onMemory: () -> Unit, onSettings: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassCircle(onClick = onMenu) {
            Canvas(Modifier.size(16.dp)) {
                val w = size.width
                for (i in 0..2) {
                    val y = size.height * (0.2f + i * 0.3f)
                    drawLine(Nova.Text, Offset(0f, y), Offset(if (i == 1) w * 0.7f else w, y), strokeWidth = 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        MiniMind(Agent.mood.value, Modifier.size(40.dp))
        Spacer(Modifier.width(4.dp))
        Column {
            Text("Nova", color = Nova.Faint, fontSize = 11.sp, letterSpacing = 1.sp)
            Text(title, fontFamily = Nova.Serif, fontSize = 24.sp, color = Nova.Text, lineHeight = 24.sp)
        }
        Spacer(Modifier.weight(1f))
        AnimatedVisibility(showClear, enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(Pal.Pink.copy(alpha = 0.14f))
                    .border(0.6.dp, Pal.Pink.copy(alpha = 0.4f), RoundedCornerShape(50))
                    .clickable(onClick = onClear).padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) { Text("＋ New chat", color = Nova.Text, fontSize = 12.sp) }
        }
        Spacer(Modifier.width(10.dp))
        GlassCircle(onClick = onMemory) { Text("✧", color = Nova.Pink, fontSize = 18.sp) }
        Spacer(Modifier.width(10.dp))
        GlassCircle(onClick = onSettings) { GearIcon() }
    }
}

@Composable
private fun GlassCircle(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(42.dp).clip(CircleShape).background(Nova.Glass).border(1.dp, Nova.Border, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun GearIcon() {
    Canvas(Modifier.size(18.dp)) {
        val c = Offset(size.width / 2, size.height / 2)
        val r = size.minDimension / 2
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            val dx = kotlin.math.cos(a).toFloat()
            val dy = kotlin.math.sin(a).toFloat()
            drawLine(Nova.Text, Offset(c.x + dx * r * 0.55f, c.y + dy * r * 0.55f), Offset(c.x + dx * r * 0.95f, c.y + dy * r * 0.95f), strokeWidth = r * 0.28f)
        }
        drawCircle(Nova.Text, r * 0.62f, c, style = Stroke(r * 0.22f))
    }
}

@Composable
private fun AccessBanner(onTurnOn: () -> Unit) {
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()
            .clip(RoundedCornerShape(20.dp)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Let Nova use your phone", color = Nova.Text, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            Text("Installed apps → Nova → switch on", color = Nova.Muted, fontSize = 12.sp)
        }
        PinkPill("Turn on", onTurnOn)
    }
}

@Composable
internal fun PinkPill(label: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(Nova.PinkGradient).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    ) { Text(label, color = Nova.OnPink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp) }
}

// ---------- Empty state ----------

@Composable
private fun rememberMindNodes(context: String = "", limit: Int = 14): List<com.avenor.nova.ui.MindNode> {
    val ctx = LocalContext.current
    val mv by Memory.version
    val rv by Routines.version
    val pv by Procedures.version
    return remember(mv, rv, pv, context, limit) { MindData.nodes(ctx, context, limit) }
}

private val Mono = FontFamily.Monospace

/** Small readouts beside her: her state on the left, her train of thought on the right. */
@Composable
private fun MindReadouts(memories: Int) {
    val ctx = LocalContext.current
    val pv by Procedures.version
    val skills = remember(pv) { Procedures.all(ctx).size }
    val mood = Agent.mood.value
    val start by Agent.taskLogStart
    val running by Agent.running
    val trace = if (running) ActivityLog.entries.drop(start).filter { it.kind != "task" }.takeLast(4).map { prettyStep(it.text).take(24) }
    else listOf("awake", "$memories memories", "$skills skills")
    val blink = rememberInfiniteTransition(label = "blink")
    val on by blink.animateFloat(0f, 1f, infiniteRepeatable(tween(600, easing = LinearEasing), RepeatMode.Reverse), label = "b")
    val faint = Color(0xFF6F6380)
    val muted = Color(0xFFA898B6)
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
        Column(Modifier.weight(1f)) {
            Text("// STATE", color = faint, fontSize = 9.sp, fontFamily = Mono)
            Text(buildAnnotatedString {
                append("MOOD  "); withStyle(SpanStyle(color = Pal.Pink)) {
                    append(when (mood) { Mood.Idle -> "calm"; Mood.Listening -> "listening"; Mood.Thinking -> "thinking"; Mood.Acting -> "working"; Mood.Speaking -> "talking" })
                }
            }, color = muted, fontSize = 10.sp, fontFamily = Mono)
            Text(buildAnnotatedString { append("MEM   "); withStyle(SpanStyle(color = Nova.Text)) { append("$memories") } }, color = muted, fontSize = 10.sp, fontFamily = Mono)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("POWER ", color = muted, fontSize = 10.sp, fontFamily = Mono)
                val e = when (mood) { Mood.Idle -> 0.3f; Mood.Listening, Mood.Speaking -> 0.6f + Agent.level.floatValue * 0.4f; else -> 0.9f }
                val ew by animateFloatAsState(e, tween(400), label = "ew")
                Box(Modifier.width(60.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x1FFFFFFF))) {
                    Box(Modifier.fillMaxWidth(ew).fillMaxHeight().background(Pal.Accent))
                }
            }
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            Text("TRACE //", color = faint, fontSize = 9.sp, fontFamily = Mono)
            trace.forEachIndexed { i, line ->
                val last = i == trace.lastIndex
                Text(if (last) "$line${if (on > 0.5f) "_" else " "}" else "$line ›",
                    color = if (last) Nova.Text else if (i == trace.lastIndex - 1) Color(0xFF8FE9F5) else muted,
                    fontSize = 10.sp, fontFamily = Mono, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Hero(onSuggestion: (String) -> Unit) {
    val ctx = LocalContext.current
    val date = remember { SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(Date()).uppercase() }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    Column(Modifier.fillMaxSize()) {
        MindReadouts(remember { Memory.facts(ctx).size })
        AnimatedVisibility(shown, Modifier.weight(1f), enter = fadeIn(tween(1100)) + androidx.compose.animation.scaleIn(tween(1100, easing = FastOutSlowInEasing), 0.7f)) {
            com.avenor.nova.ui.NovaBlob(com.avenor.nova.ui.currentFace(), Modifier.fillMaxSize(), cells = 28)
        }
        AnimatedVisibility(shown, enter = fadeIn(tween(700)) + slideInVertically(tween(700, easing = FastOutSlowInEasing)) { it / 3 }) {
            Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp)) {
                Text(date, color = Nova.Muted, fontSize = 11.sp, letterSpacing = 2.sp)
                Spacer(Modifier.height(6.dp))
                Text(greeting(), fontFamily = Nova.Serif, fontSize = 42.sp, lineHeight = 44.sp, color = Nova.Text)
                Text(buildAnnotatedString {
                    append("What can I ")
                    withStyle(SpanStyle(brush = Pal.Accent)) { append("do for you?") }
                }, fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 26.sp, color = Nova.PinkLight)
                Spacer(Modifier.height(18.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Open YouTube", "Focus for 25 minutes", "What did I miss?", "Show my shopping list", "Flashlight on", "Pause the music").forEachIndexed { i, it ->
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(Pal.at(i * 0.18f).copy(alpha = 0.12f))
                                .clickable { onSuggestion(it) }.padding(horizontal = 14.dp, vertical = 9.dp),
                        ) { Text(it, color = Nova.Text, fontSize = 13.sp) }
                    }
                }
            }
        }
    }
}

// ---------- Chat ----------

@Composable
private fun Chat() {
    val running by Agent.running
    val mood = Agent.mood.value
    val mindH by animateDpAsState(if (running || mood == Mood.Thinking || mood == Mood.Acting) 190.dp else 130.dp, tween(600), label = "mindH")
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().height(mindH), contentAlignment = Alignment.Center) {
            com.avenor.nova.ui.NovaBlob(com.avenor.nova.ui.currentFace(), Modifier.fillMaxHeight().aspectRatio(1f), cells = 26)
        }
        ChatList(Modifier.weight(1f))
    }
}

@Composable
private fun ChatList(modifier: Modifier) {
    val listState = rememberLazyListState()
    LaunchedEffect(Agent.messages.size) {
        if (Agent.messages.isNotEmpty()) listState.animateScrollToItem(Agent.messages.size - 1)
    }
    LazyColumn(
        modifier.fillMaxSize().padding(horizontal = 14.dp),
        state = listState,
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(Agent.messages, key = { it.id }) { m ->
            var shown by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { shown = true }
            AnimatedVisibility(
                shown,
                enter = fadeIn(tween(350)) + slideInVertically(spring(dampingRatio = 0.8f, stiffness = 300f)) { it / 2 },
                modifier = Modifier.animateItem(),
            ) { Bubble(m) }
        }
        if (Agent.running.value) item(key = "live") { Box(Modifier.animateItem()) { LiveSteps() } }
    }
    val running by Agent.running
    LaunchedEffect(running) { if (running) listState.animateScrollToItem(Agent.messages.size) }
}

/** While Nova works: her steps appear one by one, like watching her think. */
@Composable
private fun LiveSteps() {
    val start by Agent.taskLogStart
    val steps = ActivityLog.entries.drop(start).filter { it.kind != "task" && it.kind != "done" }.takeLast(6)
    val shape = RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp)
    GlowFrame(active = true, shape = shape, modifier = Modifier.widthIn(max = 320.dp)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MiniMind(Agent.mood.value, Modifier.size(34.dp))
                Spacer(Modifier.width(6.dp))
                Text("Nova is ${Agent.status.value.ifEmpty { "thinking…" }}", fontFamily = Nova.Serif, fontStyle = FontStyle.Italic,
                    color = Nova.PinkLight, fontSize = 16.sp, maxLines = 1)
            }
            steps.forEach { e ->
                key(e.time, e.text) {
                    var vis by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { vis = true }
                    AnimatedVisibility(vis, enter = fadeIn(tween(400)) + slideInVertically(tween(400)) { it / 2 }) {
                        Row(Modifier.padding(top = 6.dp)) {
                            Text(
                                when (e.kind) { "act" -> "→"; "warn" -> "!"; "error" -> "✕"; "result" -> "◦"; else -> "✦" },
                                color = if (e.kind == "warn") Color(0xFFE2B45A) else Nova.Pink, fontSize = 12.sp, modifier = Modifier.width(16.dp),
                            )
                            Text(prettyStep(e.text), color = Nova.Muted, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2)
                        }
                    }
                }
            }
        }
    }
}

/** "find_and_click {"text":"Send"} → Done." becomes "tap Send · Done." */
private fun prettyStep(raw: String): String {
    val name = raw.substringBefore(' ')
    val args = runCatching { org.json.JSONObject(raw.substringAfter(' ').substringBefore(" → ")) }.getOrNull()
    val result = raw.substringAfter(" → ", "").take(60)
    val what = when (name) {
        "open_app" -> "open ${args?.optString("name")}"
        "find_and_click" -> "tap \"${args?.optString("text")}\""
        "click" -> "tap"
        "type_text" -> "type \"${args?.optString("text")?.take(30)}\""
        "scroll" -> "scroll ${args?.optString("direction")}"
        "press" -> "press ${args?.optString("key")}"
        else -> return raw.take(110)
    }
    return if (result.isNotEmpty()) "$what · $result" else what
}

/** Turns **bold**, *italic*, `code`, # headings and - lists into styled text. */
private fun md(src: String): AnnotatedString = buildAnnotatedString {
    src.lines().forEachIndexed { li, raw ->
        if (li > 0) append("\n")
        var line = raw
        val heading = line.trimStart().startsWith("#")
        if (heading) line = line.trimStart().trimStart('#').trimStart()
        val bullet = Regex("^\\s*[-*•]\\s+").find(line)
        if (bullet != null) { withStyle(SpanStyle(color = Nova.Pink)) { append("•  ") }; line = line.substring(bullet.range.last + 1) }
        if (heading) pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = Color.White))
        mdInline(line)
        if (heading) pop()
    }
}

private val mdRe = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__|`([^`]+)`|(?<![\\w*])\\*(?!\\s)(.+?)(?<!\\s)\\*(?![\\w*])|(?<![\\w_])_(?!\\s)(.+?)(?<!\\s)_(?![\\w_])")

private fun AnnotatedString.Builder.mdInline(s: String) {
    var i = 0
    for (m in mdRe.findAll(s)) {
        append(s.substring(i, m.range.first))
        val g = m.groupValues
        when {
            g[1].isNotEmpty() || g[2].isNotEmpty() ->
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = Color.White)) { append(g[1].ifEmpty { g[2] }) }
            g[3].isNotEmpty() ->
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = Color(0x22FFFFFF), fontSize = 13.sp)) { append(g[3]) }
            else -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(g[4].ifEmpty { g[5] }) }
        }
        i = m.range.last + 1
    }
    append(s.substring(i))
}

@Composable
private fun Bubble(m: ChatMsg) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (m.fromUser) Arrangement.End else Arrangement.Start) {
        if (m.fromUser) {
            val shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp)
            Box(
                Modifier.widthIn(max = 300.dp).clip(shape)
                    .background(Brush.linearGradient(listOf(Pal.Pink.copy(alpha = 0.16f), Pal.Purple.copy(alpha = 0.14f))))
                    .border(0.6.dp, Brush.linearGradient(listOf(Pal.Pink.copy(alpha = 0.5f), Pal.Purple.copy(alpha = 0.3f))), shape)
                    .padding(horizontal = 15.dp, vertical = 10.dp),
            ) {
                Column {
                    Text("› MISSION", color = Pal.Pink, fontSize = 9.sp, fontFamily = Mono, letterSpacing = 1.5.sp)
                    Text(m.text, color = Nova.Text, fontSize = 15.sp, modifier = Modifier.padding(top = 2.dp))
                }
            }
        } else {
            val ctx = LocalContext.current
            val mv by Memory.version
            val used = remember(m.id, mv) { MindData.nodes(ctx, m.text, 30).filter { it.hot }.take(3) }
            val full = remember(m.text) { md(m.text) }
            Column(
                Modifier.widthIn(max = 330.dp)
                    .drawBehind {
                        drawRect(Brush.verticalGradient(listOf(Pal.Pink, Pal.Purple, Pal.Cyan.copy(alpha = 0.2f))), size = androidx.compose.ui.geometry.Size(1.5.dp.toPx(), size.height))
                    }
                    .padding(start = 14.dp, top = 2.dp, bottom = 2.dp),
            ) {
                val run = remember(m.id, ActivityLog.entries.size) { Runs.forReply(Runs.from(ActivityLog.entries.toList()).take(30), m.text) }
                if (run == null) Text("NOVA", color = Pal.Pink, fontSize = 9.sp, fontFamily = Mono, letterSpacing = 1.5.sp)
                else Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("REPORT", color = Pal.Pink, fontSize = 9.sp, fontFamily = Mono, letterSpacing = 1.5.sp)
                    Text(
                        "  ${if (run.ok) "✓" else "✕"} ${run.secs}s · ${run.steps} action${if (run.steps == 1) "" else "s"}",
                        color = if (run.ok) Color(0xFF7FE0A8) else Nova.Danger, fontSize = 9.sp, fontFamily = Mono,
                    )
                }
                val fresh = Agent.freshId.value == m.id
                var shownChars by remember(m.id) { mutableStateOf(if (fresh) 0 else full.length) }
                LaunchedEffect(m.id) {
                    if (fresh) {
                        val words = Regex("\\S+\\s*").findAll(full.text).map { it.range.last + 1 }.toList()
                        for (end in words) { shownChars = end; kotlinx.coroutines.delay(38) }
                        shownChars = full.length
                        if (Agent.freshId.value == m.id) Agent.freshId.value = null
                    }
                }
                val n = shownChars.coerceIn(0, full.length)
                Text(
                    buildAnnotatedString {
                        append(full.subSequence(0, n))
                        withStyle(SpanStyle(color = Color.Transparent, background = Color.Transparent)) { append(full.text.substring(n)) }
                    },
                    color = Color(0xFFE4D8EE), fontSize = 16.sp, lineHeight = 23.sp, modifier = Modifier.padding(top = 3.dp),
                )
                // "How did I do?" under her latest reply, until you answer.
                if (Diary.awaitingMsg.value == m.id && n >= full.length) {
                    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("How did I do?", color = Nova.Muted, fontSize = 11.sp, fontFamily = Nova.Serif, fontStyle = FontStyle.Italic)
                        listOf(Triple("👍", 1, "Good"), Triple("👎", -1, "Bad"), Triple("🐢", -1, "Too slow")).forEach { (icon, r, words) ->
                            Text(
                                "$icon $words", color = Nova.Text, fontSize = 11.sp,
                                modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0x14FFFFFF))
                                    .border(0.6.dp, Color(0x22FFFFFF), RoundedCornerShape(50))
                                    .clickable { Agent.rateFromUi(r, if (words == "Too slow") "too slow" else words.lowercase()) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                // It went wrong: one tap makes a report without anything private in it.
                if (Mishaps.lastMsg.value == m.id && n >= full.length) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (Agent.canShow()) PinkPill("Show her how") { Agent.showHer() }
                    QuietPill("Report a problem") { Report.open.value = true }
                }
                // A habit she could take over: one tap for yes or no.
                if (Habits.offerMsg.value == m.id && Habits.offer.value != null && n >= full.length) {
                    val c = LocalContext.current
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PinkPill("Yes, do it") { Agent.say(Habits.accept(c)) }
                        Text("No thanks", color = Nova.Text, fontSize = 13.sp,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0x14FFFFFF)).border(0.6.dp, Color(0x22FFFFFF), RoundedCornerShape(50))
                                .clickable { Agent.say(Habits.decline(c)) }.padding(horizontal = 16.dp, vertical = 9.dp))
                    }
                }
                if (used.isNotEmpty() && n >= full.length) {
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        used.forEach { u ->
                            Text(
                                "◆ ${u.label.uppercase()} · ${u.kind.title.uppercase()}",
                                color = u.kind.color, fontSize = 9.sp, fontFamily = Mono, letterSpacing = 0.5.sp, maxLines = 1,
                                modifier = Modifier.clip(RoundedCornerShape(7.dp)).background(u.kind.color.copy(alpha = 0.1f))
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------- Asking permission ----------

@Composable
private fun ConfirmCard(question: String) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    GlowFrame(active = true, shape = RoundedCornerShape(26.dp), modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp).fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Text("✦  Nova asks", color = Nova.Pink, fontSize = 12.sp, letterSpacing = 1.sp)
            Text(question, color = Nova.Text, fontSize = 16.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 6.dp, bottom = 14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(Nova.GlassStrong)
                        .clickable { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); Agent.answer(false) }
                        .padding(horizontal = 20.dp, vertical = 11.dp),
                ) { Text("✕  No", color = Nova.Text, fontSize = 14.sp) }
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(Nova.PinkGradient)
                        .clickable { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); Agent.answer(true) }
                        .padding(horizontal = 20.dp, vertical = 11.dp),
                ) { Text("✓  Yes", color = Nova.OnPink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

// ---------- Live status line ----------

@Composable
private fun LiveLine(mood: Mood, running: Boolean, status: String, transcript: String, hint: String) {
    val big = mood == Mood.Listening && transcript.isNotEmpty()
    val text = when {
        mood == Mood.Listening -> transcript.ifEmpty { "Listening…" }
        running -> "Nova is ${status.ifEmpty { "thinking…" }}"
        mood == Mood.Speaking -> "Speaking…"
        hint.isNotEmpty() -> hint
        else -> ""
    }
    val pulsing = running || (mood == Mood.Listening && transcript.isEmpty())
    val pulse = rememberInfiniteTransition(label = "pulse")
    val a by pulse.animateFloat(0.45f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse), label = "a")
    AnimatedContent(
        targetState = text,
        transitionSpec = { (fadeIn(tween(250)) + slideInVertically { it / 2 }) togetherWith (fadeOut(tween(150)) + slideOutVertically { -it / 2 }) },
        label = "live",
    ) { t ->
        if (t.isEmpty()) {
            Spacer(Modifier.height(4.dp))
        } else {
            Text(
                t,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
                textAlign = TextAlign.Center,
                fontFamily = Nova.Serif, fontStyle = FontStyle.Italic,
                fontSize = if (big) 24.sp else 18.sp,
                color = (if (big) Nova.Text else Nova.PinkLight).copy(alpha = if (pulsing) a else 1f),
            )
        }
    }
}

// ---------- Input + orb ----------

/** Little bars that dance with your voice (and gently breathe when quiet). */
@Composable
private fun VoiceBars(mood: Mood, level: Float, modifier: Modifier = Modifier) {
    val t = com.avenor.nova.ui.rememberTime(if (mood == Mood.Idle) 0.5f else 2f)
    val lv by animateFloatAsState(level, tween(90), label = "vb")
    Canvas(modifier.size(18.dp, 20.dp)) {
        val n = 6
        val bw = 1.6.dp.toPx()
        val gap = (size.width - bw * n) / (n - 1)
        for (i in 0 until n) {
            val wave = (kotlin.math.sin(t.value * 4f + i * 0.9f) + 1f) / 2f
            val amp = if (mood == Mood.Listening || mood == Mood.Speaking) 0.3f + 0.7f * lv else 0.25f
            val h = size.height * (0.2f + 0.8f * wave * amp)
            val x = i * (bw + gap)
            drawRoundRect(Pal.at(i / 10f + t.value * 0.05f), Offset(x, (size.height - h) / 2), Size(bw, h), CornerRadius(bw / 2))
        }
    }
}

@Composable
private fun InputBar(
    value: String, onValue: (String) -> Unit, mood: Mood, level: Float, running: Boolean,
    onSend: () -> Unit, onMic: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlowFrame(
            active = running || mood == Mood.Listening || value.isNotBlank(),
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.weight(1f),
            inner = Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 18.dp, vertical = 14.dp),
            width = 1.dp,
        ) {
            VoiceBars(mood, level, Modifier.align(Alignment.CenterStart))
            Box(Modifier.padding(start = 26.dp)) {
            if (value.isEmpty()) Text("Give Nova a mission…", color = Nova.Faint, fontSize = 15.sp)
            BasicTextField(
                value = value, onValueChange = onValue, enabled = !running,
                textStyle = TextStyle(color = Nova.Text, fontSize = 15.sp),
                cursorBrush = SolidColor(Nova.Pink),
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSend() }),
                modifier = Modifier.fillMaxWidth(),
            )
            }
        }
        Spacer(Modifier.width(10.dp))
        Orb(mood, level, running, hasText = value.isNotBlank(), onClick = onMic)
    }
}

@Composable
private fun Orb(mood: Mood, level: Float, running: Boolean, hasText: Boolean, onClick: () -> Unit) {
    val active = mood == Mood.Listening || mood == Mood.Speaking
    val scale by animateFloatAsState(
        if (active) 1f + level * 0.22f else if (running) 0.94f else 1f,
        spring(dampingRatio = 0.5f, stiffness = 400f), label = "orb",
    )
    val loop = rememberInfiniteTransition(label = "loop")
    val r1 by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "r1")
    val spin by loop.animateFloat(0f, 360f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "spin")

    Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height / 2)
            val base = size.minDimension / 2 * 0.86f
            if (active) {
                for (k in 0..1) {
                    val f = (r1 + k * 0.5f) % 1f
                    drawCircle(Nova.Pink.copy(alpha = (1f - f) * (0.25f + level * 0.5f)), base * (1f + f * 0.55f), c, style = Stroke(2.dp.toPx()))
                }
            }
            if (running) {
                drawArc(
                    brush = Brush.sweepGradient(listOf(Color.Transparent, Nova.Pink, Color.Transparent), c),
                    startAngle = spin, sweepAngle = 220f, useCenter = false,
                    topLeft = Offset(c.x - base * 1.12f, c.y - base * 1.12f), size = Size(base * 2.24f, base * 2.24f),
                    style = Stroke(2.5.dp.toPx()),
                )
            }
        }
        Box(
            Modifier.size(54.dp).scale(scale).clip(CircleShape)
                .background(Pal.Orb)
                .clickable(remember { MutableInteractionSource() }, indication = ripple(color = Color.White), onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(22.dp)) {
                val w = size.width
                val h = size.height
                val col = Nova.OnPink
                when {
                    running || mood == Mood.Speaking ->
                        drawRoundRect(col, Offset(w * 0.22f, h * 0.22f), Size(w * 0.56f, h * 0.56f), CornerRadius(w * 0.12f))
                    hasText -> {
                        drawLine(col, Offset(w / 2, h * 0.85f), Offset(w / 2, h * 0.15f), strokeWidth = w * 0.12f)
                        drawLine(col, Offset(w / 2, h * 0.12f), Offset(w * 0.2f, h * 0.42f), strokeWidth = w * 0.12f)
                        drawLine(col, Offset(w / 2, h * 0.12f), Offset(w * 0.8f, h * 0.42f), strokeWidth = w * 0.12f)
                    }
                    else -> {
                        drawRoundRect(col, Offset(w * 0.35f, 0f), Size(w * 0.3f, h * 0.6f), CornerRadius(w * 0.15f))
                        drawArc(
                            color = col, startAngle = 0f, sweepAngle = 180f, useCenter = false,
                            topLeft = Offset(w * 0.2f, h * 0.2f), size = Size(w * 0.6f, h * 0.55f), style = Stroke(w * 0.09f),
                        )
                        drawLine(col, Offset(w / 2, h * 0.75f), Offset(w / 2, h * 0.95f), strokeWidth = w * 0.09f)
                    }
                }
            }
        }
    }
}

// ---------- Settings ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(
    groqKey: String, onGroq: (String) -> Unit,
    geminiKey: String, onGemini: (String) -> Unit,
    geminiModel: String, onGeminiModel: (String) -> Unit,
    groqModel: String, onGroqModel: (String) -> Unit,
    speakMode: String, onSpeak: (String) -> Unit,
    autoListen: Boolean, onAutoListen: (Boolean) -> Unit,
    wakeWord: Boolean, onWakeWord: (Boolean) -> Unit,
    serviceOn: Boolean,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF160C17),
        contentColor = Nova.Text,
        scrimColor = Color(0x99000000),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 22.dp).padding(bottom = 30.dp)) {
            // The title takes the first focus. It used to go to the Groq key: keyboard open, and a swipe over it typed into the key.
            Text("Settings", fontFamily = Nova.Serif, fontSize = 36.sp, color = Nova.Text, modifier = Modifier.focusable())
            Spacer(Modifier.height(14.dp))

            Section("Brains", "Groq is the fast driver; Gemini is its eyes and expert. With both, Nova switches automatically when one runs out of free use.")
            NovaField(groqKey, onGroq, "Groq API key", secret = true)
            LinkText("Get a free Groq key →") { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.groq.com/keys"))) }
            NovaField(geminiKey, onGemini, "Gemini API key", secret = true)
            LinkText("Get a free Gemini key →") { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))) }
            Text("Gemini speed", color = Nova.Muted, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice("⚡ Fast", geminiModel == FAST_MODEL) { onGeminiModel(FAST_MODEL) }
                Choice("🧠 Smart · few uses a day", geminiModel == SMART_MODEL) { onGeminiModel(SMART_MODEL) }
            }
            Spacer(Modifier.height(16.dp))
            BackupBrains()

            Spacer(Modifier.height(22.dp))
            Section("Voice", "Say \"Hey Nova\" or hold the side button to talk to Nova from anywhere.")
            val wakeState by WakeService.state
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Wake up on \"Hey Nova\"", color = Nova.Text, fontSize = 14.sp)
                    Text(
                        when {
                            !wakeWord -> "Opens a mini window over any app. Works offline; nothing is sent until it hears its name."
                            wakeState == "listening" || wakeState == "paused" -> "On: listening for \"Hey Nova\""
                            wakeState == "saving" -> "On, resting to save battery"
                            wakeState == "loading" -> "Starting…"
                            else -> wakeState
                        },
                        color = Nova.Muted, fontSize = 12.sp, lineHeight = 16.sp,
                    )
                }
                Switch(
                    checked = wakeWord, onCheckedChange = onWakeWord,
                    colors = SwitchDefaults.colors(checkedTrackColor = Nova.Rose, checkedThumbColor = Color.White, uncheckedTrackColor = Nova.Glass),
                )
            }
            if (wakeWord) {
                PrefSwitch("Only while the screen is on", "Saves the most battery", "wake_screen_only") { WakeService.instance?.refreshSaver() }
                PrefSwitch("Rest when battery is under 20%", "Unless it's charging", "wake_low_battery") { WakeService.instance?.refreshSaver() }
            }
            PrefSwitch("Conversation mode", "After she answers out loud, she listens again. Say \"bye\" to stop.", "conversation") {}
            PrefSwitch("Check every step", "After each tap she looks at the screen and checks it's right. Smarter, a little slower.", "check_steps") {}
            PrefSwitch("Nova messages you first", "Good morning, low battery, a meeting coming up", "proactive") { Nudges.schedule(ctx); Explore.plan(ctx) }
            PrefSwitch("She comes over herself", "When she wants something or has news, she peeks in from the side of your screen with a picture instead of sending a text. Tap her, or swipe her away. Never in a call, a full-screen video, a bank app, while you type or focus.", "visits") { if (!Visits.on(ctx)) Visits.leave() }
            if (BackTap.has(ctx)) {
                PrefSwitch("Two taps on the back call her", "Tap the back of your phone twice in any app: she peeks in, and a tap on her opens a little chat without leaving the app. Not on the screen, on the back.", "back_tap") { BackTap.sync(ctx) }
                TapTeach()
            }
            PrefSwitch("Moods", "Sleepy at night, hungry when the battery is nearly empty, over the moon after a good grade. It shows in her face and her room, never in how well she works.", "moods") { Moods.refresh(ctx) }
            PrefSwitch("Help in the moment", "Change the same thing in an app on three days (volume, rotation, brightness), or ask her for it there, and next time she offers it. She only does it after your yes. Stays on your phone.", "moments") { if (!Moments.on(ctx)) Moments.forgetAll(ctx) }
            PrefSwitch("Her opinion on messages", "A small notification with what she thinks of a message you got. Only for the apps you pick; one of her AIs reads those. Never banks, codes or locked people, and she never answers for you.", "opinions") { if (Missed.allowed(ctx).isEmpty() && Opinions.on(ctx)) Missed.choosing.value = true }
            PrefSwitch("Spot my habits", "She offers to take over what you ask at the same time every day. Stays on your phone.", "habits") {}
            PrefSwitch("Dreams", "At night, while charging, she goes over her day and learns from it.", "dreams") { Dreams.schedule(ctx) }
            var exploreSet by remember { mutableIntStateOf(0) }
            PrefSwitch("A hobby of her own", "She picks something she's curious about and reads about it on Wikipedia while the phone charges, two or three times a day at most. Only the subject goes out, nothing about you.", "hobby") {}
            PrefSwitch("Ask to explore", "She asks if she may look around in your apps for a few minutes: when you plug in the phone, and by herself about once a day. Say no and she waits longer.", "explore_ask") { Explore.plan(ctx); exploreSet++ }
            ExploreAsk(exploreSet)
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { QuietPill("Apps she may read") { Missed.choosing.value = true }; QuietPill("Report a problem") { Report.open.value = true } }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp)) { QuietPill("Test her on this phone") { OwnTest.open.value = true } }
            PrefSwitch("Ask for help", "Stuck for about a minute? Then she asks you to show her once, instead of trying on and on. She remembers it.", "ask_help") {}
            EarsAllow()
            LocationAllow()
            FocusAllow()
            PhotosAllow()
            Spacer(Modifier.height(12.dp))
            Text("Nova speaks its answers", color = Nova.Muted, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice("When I talk", speakMode == "voice") { onSpeak("voice") }
                Choice("Always", speakMode == "always") { onSpeak("always") }
                Choice("Never", speakMode == "never") { onSpeak("never") }
            }
            Spacer(Modifier.height(12.dp))
            val voices = remember { Speaker.voices() }
            if (voices.isNotEmpty()) {
                var current by remember { mutableStateOf(Speaker.currentVoice()) }
                Text("Her voice (tap to hear)", color = Nova.Muted, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    voices.forEachIndexed { i, v ->
                        Choice("Voice ${i + 1}", current == v.name) {
                            Speaker.setVoice(v.name)
                            current = v.name
                            Speaker.say("Hi, I'm Nova. Is this the voice you like?")
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Listen as soon as Nova opens", color = Nova.Text, fontSize = 14.sp)
                    Text("Handy if you open Nova with a side-button double press", color = Nova.Muted, fontSize = 12.sp)
                }
                Switch(
                    checked = autoListen, onCheckedChange = onAutoListen,
                    colors = SwitchDefaults.colors(checkedTrackColor = Nova.Rose, checkedThumbColor = Color.White, uncheckedTrackColor = Nova.Glass),
                )
            }
            Spacer(Modifier.height(12.dp))
            Steps(
                "Make Nova your assistant",
                listOf(
                    "Tap the button below → Digital assistant app → pick Nova",
                    "Then: Settings → Advanced features → Side button → Press and hold → Digital assistant",
                    "No such option? Use Double press → Open app → Nova, and switch on \"Listen as soon as Nova opens\"",
                ),
            )
            Spacer(Modifier.height(8.dp))
            PinkPill("Open assistant settings") {
                val tries = listOf(Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS)
                for (a in tries) if (runCatching { ctx.startActivity(Intent(a)) }.isSuccess) break
            }

            Spacer(Modifier.height(22.dp))
            var dataOk by remember { mutableStateOf(PhoneData.allGranted(ctx)) }
            val dataPerms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { dataOk = PhoneData.allGranted(ctx) }
            Section("Phone data", if (dataOk) "On: Nova can read your contacts, calendar and calls, and call people for you."
                else "Let Nova read your contacts, calendar and calls, so \"call mum\" and \"what's my day?\" just work.")
            if (!dataOk) PinkPill("Allow") { dataPerms.launch(PhoneData.PERMISSIONS) }

            Spacer(Modifier.height(22.dp))
            var useOk by remember { mutableStateOf(Usage.allowed(ctx)) }
            val useAsk = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { useOk = Usage.allowed(ctx) }
            Section("App use", if (useOk) "On: ask \"how long was I on TikTok today?\" or \"what's taking up my space?\". Counted on your phone. Only for a bigger question do the app names and minutes go to her AI."
                else "Optional. For \"how long was I on TikTok today?\" and the real size of your apps. She only sees minutes and sizes, never what you do in an app. Tap Allow, find Nova in the list, switch it on.")
            if (!useOk) PinkPill("Allow") { runCatching { useAsk.launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } }

            Spacer(Modifier.height(22.dp))
            Section("What Nova asks first", "Everything else she just does. Switch one off and she'll do it without asking.")
            Agent.ASK_KINDS.forEach { (kind, label) ->
                var on by remember { mutableStateOf(Agent.asksAbout(ctx, kind)) }
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, color = Nova.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = on,
                        onCheckedChange = {
                            on = it
                            ctx.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putBoolean("ask_$kind", it).apply()
                        },
                        colors = SwitchDefaults.colors(checkedTrackColor = Nova.Rose, checkedThumbColor = Color.White, uncheckedTrackColor = Nova.Glass),
                    )
                }
            }
            Text(
                "She never types passwords, card numbers or login codes. You do those yourself.",
                color = Nova.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp),
            )

            Spacer(Modifier.height(22.dp))
            Section("Phone control", if (serviceOn) "On: Nova can tap, type and scroll for you." else "Off: Nova can't control the phone yet.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PinkPill(if (serviceOn) "Accessibility settings" else "Turn on") { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50))
                        .clickable { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                ) { Text("App info", color = Nova.Text, fontSize = 13.sp) }
            }
            Text(
                "Greyed out? App info → ⋮ → Allow restricted settings.",
                color = Nova.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp),
            )

            Spacer(Modifier.height(22.dp))
            val latest by Updater.latest
            val reachable by Updater.reachable
            val upStatus by Updater.status
            val upScope = rememberCoroutineScope()
            Section("Updates", "You have version 1.${Updater.current}." + when {
                latest != null && Updater.hasUpdate -> " Version 1.$latest is ready."
                reachable == true -> " You're up to date."
                reachable == false -> " Nova can't check by itself yet, but the download link always has the newest version."
                else -> ""
            })
            if (upStatus.isNotEmpty()) Text(upStatus, color = Nova.PinkLight, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (Updater.hasUpdate) PinkPill("Install update") { upScope.launch { Updater.install(ctx) } }
                else PinkPill("Check now") { upScope.launch { Updater.check() } }
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(Nova.Glass).border(1.dp, Nova.Border, RoundedCornerShape(50))
                        .clickable { Updater.openDownload(ctx) }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                ) { Text("Download page", color = Nova.Text, fontSize = 13.sp) }
            }

            Spacer(Modifier.height(22.dp))
            Section("Advanced", null)
            NovaField(geminiModel, onGeminiModel, "Gemini model")
            NovaField(groqModel, onGroqModel, "Groq model (auto = best free)")

            Spacer(Modifier.height(24.dp))
            PinkPill("Save") { onClose() }
            Spacer(Modifier.height(18.dp))
            Text("Made by Avenor Digital Studios", color = Nova.Faint, fontSize = 12.sp)
        }
    }
}

/** When she'll ask to explore, what's in the way, and a button to hear it right now. */
@Composable
private fun ExploreAsk(changed: Int) {
    val ctx = LocalContext.current
    var look by remember { mutableIntStateOf(0) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) look++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    var said by remember { mutableStateOf<String?>(null) }
    val (text, fix) = remember(look, changed) { Explore.outlook(ctx) }
    Text(said ?: "🧭 $text", color = if (fix) Nova.Pink else Nova.Muted, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 6.dp))
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QuietPill("Ask me now") {
            said = "One moment, she's thinking about how to ask…"
            Thread { val r = runCatching { Explore.askNow(ctx.applicationContext) }.getOrElse { "That didn't work. Try again in a minute." }; Agent.onMain { said = r ?: "She asked! Look at your notifications."; look++ } }.start()
        }
        if (fix) QuietPill("Fix it") { runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) } }
    }
}

@Composable
private fun PrefSwitch(title: String, sub: String, key: String, default: Boolean = true, onChange: () -> Unit) {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(ctx.getSharedPreferences("nova", Context.MODE_PRIVATE).getBoolean(key, default)) }
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Nova.Text, fontSize = 14.sp)
            Text(sub, color = Nova.Muted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Switch(
            checked = on,
            onCheckedChange = {
                on = it
                ctx.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putBoolean(key, it).apply()
                onChange()
            },
            colors = SwitchDefaults.colors(checkedTrackColor = Nova.Rose, checkedThumbColor = Color.White, uncheckedTrackColor = Nova.Glass),
        )
    }
}

@Composable
private fun Section(title: String, sub: String?) {
    Text(title, fontFamily = Nova.Serif, fontSize = 24.sp, color = Nova.PinkLight)
    if (sub != null) Text(sub, color = Nova.Muted, fontSize = 12.sp, lineHeight = 17.sp)
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun Steps(title: String, steps: List<String>) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Nova.Glass)
            .border(1.dp, Nova.Border, RoundedCornerShape(18.dp)).padding(14.dp),
    ) {
        Text(title, color = Nova.Text, fontWeight = FontWeight.Medium, fontSize = 14.sp)
        steps.forEachIndexed { i, s ->
            Text("${i + 1}. $s", color = Nova.Muted, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier.clip(shape)
            .then(if (selected) Modifier.background(Nova.PinkGradient) else Modifier.background(Nova.Glass).border(1.dp, Nova.Border, shape))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            label, color = if (selected) Nova.OnPink else Nova.Text, fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

/** Extra free AIs: when one is busy or out of free use, Nova moves on to the next instead of stopping. */
@Composable
internal fun BackupBrains() {
    val ctx = LocalContext.current
    val p = remember { prefs(ctx) }
    val keys = remember { mutableStateMapOf<String, String>().apply { Providers.ALL.forEach { put(it.id, p.getString("key_${it.id}", "") ?: "") } } }
    var open by remember { mutableStateOf(MainActivity.backupsOpen) }
    val added = keys.values.count { it.isNotBlank() }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Nova.Glass)
            .border(1.dp, Nova.Border, RoundedCornerShape(18.dp)).clickable { open = !open }.padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("🔁 Backup brains", color = Nova.Text, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                Text(
                    if (added == 0) "Add free keys so Nova never stops when Groq or Gemini are busy"
                    else "$added added · she switches to the next one when an AI runs out",
                    color = Nova.Muted, fontSize = 12.sp, lineHeight = 17.sp,
                )
            }
            Text(if (open) "▴" else "▾", color = Nova.Pink, fontSize = 18.sp)
        }
    }
    if (open) {
        Spacer(Modifier.height(10.dp))
        Providers.ALL.forEach { d ->
            Text(d.name + if (keys[d.id].orEmpty().isNotBlank()) "  ✓" else "", color = Nova.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(d.hint, color = Nova.Muted, fontSize = 12.sp)
            Spacer(Modifier.height(4.dp))
            NovaField(keys[d.id].orEmpty(), { v ->
                keys[d.id] = v
                p.edit().putString("key_${d.id}", v).remove("model_${d.id}").apply()
            }, "${d.name} key", secret = true)
            LinkText("Get a free ${d.name} key →") { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(d.keyUrl))) }
        }
        Text("Say \"check-up\" to test them all.", color = Nova.Muted, fontSize = 12.sp)
    }
    // Proof she really uses them: requests per AI today, from her scorecards.
    val used = remember(added) {
        Router.init(ctx)
        val ids = Agent.configFrom(ctx).drivers
        Router.usedToday(ids).entries.joinToString("  ·  ") { "${Agent.label(it.key)} ${it.value}" }
    }
    if (used.isNotBlank()) {
        Spacer(Modifier.height(8.dp))
        Text("Used today:  $used", color = Nova.Muted, fontSize = 12.sp)
    }
}

@Composable
private fun LinkText(label: String, onClick: () -> Unit) {
    Text(label, color = Nova.Pink, fontSize = 13.sp, modifier = Modifier.clickable(onClick = onClick).padding(vertical = 6.dp))
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun NovaField(value: String, onValue: (String) -> Unit, label: String, secret: Boolean = false) {
    OutlinedTextField(
        value = value, onValueChange = { onValue(it.trim()) },
        label = { Text(label) }, singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Nova.Pink, unfocusedBorderColor = Nova.Border,
            focusedLabelColor = Nova.Pink, unfocusedLabelColor = Nova.Muted,
            focusedTextColor = Nova.Text, unfocusedTextColor = Nova.Text, cursorColor = Nova.Pink,
            focusedContainerColor = Nova.Glass, unfocusedContainerColor = Nova.Glass,
        ),
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
    )
}

// ---------- Memory ----------

/** Her whole mind as one web, with filters by kind. */
@Composable
private fun MindWeb() {
    val ctx = LocalContext.current
    val all = rememberMindNodes("", 18)
    val pv by Procedures.version
    val mv by Memory.version
    val skills = remember(pv) { Procedures.all(ctx).size }
    val tips = remember(pv) { Procedures.allTips(ctx).values.sumOf { it.size } }
    val facts = remember(mv) { Memory.facts(ctx).size }
    var filter by remember { mutableStateOf<Kind?>(null) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        listOf("$facts" to "MEMORIES", "$skills" to "SKILLS", "$tips" to "APP TIPS").forEach { (n, l) ->
            Text(buildAnnotatedString {
                withStyle(SpanStyle(color = Nova.Text, fontSize = 13.sp)) { append(n) }
                append(" $l")
            }, color = Nova.Muted, fontSize = 9.sp, fontFamily = Mono)
        }
    }
    val kinds = all.groupBy { it.kind }
    if (kinds.isNotEmpty()) {
        Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            kinds.forEach { (k, list) ->
                val on = filter == k
                Text(
                    "${k.title} ${list.size}",
                    color = if (on) Color(0xFF1A0814) else k.color, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) k.color else k.color.copy(alpha = 0.14f))
                        .clickable { filter = if (on) null else k }.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
    val shown = all.map { if (filter != null && it.kind == filter) it.copy(hot = true, detail = it.kind.title) else it.copy(hot = false) }
        .filter { filter == null || it.kind == filter }
    ParticleMind(Mood.Idle, 0f, shown, Modifier.fillMaxWidth().height(280.dp), hud = false, dust = false, bodyScale = 0.85f)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MemorySheet(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val version by Memory.version
    val facts = remember(version) { Memory.facts(ctx) }
    val style = remember(version) { Memory.style(ctx) }
    var confirmClear by remember { mutableStateOf(false) }
    val titles = mapOf(
        "me" to "About you", "people" to "Your people", "likes" to "Likes & dislikes",
        "habits" to "Habits & routines", "places" to "Places", "other" to "Other",
    )
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF160C17),
        contentColor = Nova.Text,
        scrimColor = Color(0x99000000),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 22.dp).padding(bottom = 30.dp)) {
            Text("Memory", fontFamily = Nova.Serif, fontSize = 36.sp, color = Nova.Text)
            Text(
                "What Nova has learned about you. It stays on this phone, and she uses it to help you. Tap ✕ to forget something.",
                color = Nova.Muted, fontSize = 12.sp, lineHeight = 17.sp,
            )
            Spacer(Modifier.height(14.dp))
            MindWeb()
            Spacer(Modifier.height(16.dp))

            if (style.isNotBlank()) {
                Section("How she talks to you", null)
                Text(
                    style, fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 18.sp, lineHeight = 23.sp, color = Nova.PinkLight,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Nova.Glass)
                        .border(1.dp, Nova.Border, RoundedCornerShape(18.dp)).padding(14.dp),
                )
                Spacer(Modifier.height(18.dp))
            }

            if (facts.isEmpty()) {
                Text(
                    "Nothing yet. Just talk to her: she learns as you go. You can also say \"remember that…\"",
                    fontFamily = Nova.Serif, fontStyle = FontStyle.Italic, fontSize = 20.sp, color = Nova.PinkLight,
                )
            }
            Memory.kinds.forEach { kind ->
                val group = facts.filter { it.kind == kind }
                if (group.isNotEmpty()) {
                    Section(titles[kind] ?: kind, null)
                    group.reversed().forEach { f ->
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(16.dp)).background(Nova.Glass)
                                .border(1.dp, Nova.Border, RoundedCornerShape(16.dp)).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(f.text, color = Nova.Text, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).clickable { Memory.delete(ctx, f) },
                                contentAlignment = Alignment.Center,
                            ) { Text("✕", color = Nova.Muted, fontSize = 14.sp) }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }

            val procV by Procedures.version
            val recipes = remember(procV) { Procedures.all(ctx) }
            if (recipes.isNotEmpty()) {
                Section("Skills she learned", "Tasks she worked out once and now does faster.")
                recipes.reversed().forEach { r ->
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(16.dp)).background(Nova.Glass)
                            .border(1.dp, Nova.Border, RoundedCornerShape(16.dp)).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text(r.task, color = Nova.Text, fontSize = 14.sp, lineHeight = 19.sp)
                            Text(r.steps.joinToString(" → "), color = Nova.Muted, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 3)
                        }
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).clickable { Procedures.delete(ctx, r) },
                            contentAlignment = Alignment.Center,
                        ) { Text("✕", color = Nova.Muted, fontSize = 14.sp) }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            val appTips = remember(procV) { Procedures.allTips(ctx) }
            if (appTips.isNotEmpty()) {
                Section("What she knows about your apps", null)
                appTips.forEach { (app, list) ->
                    list.forEach { tip ->
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(16.dp)).background(Nova.Glass)
                                .border(1.dp, Nova.Border, RoundedCornerShape(16.dp)).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(app.replaceFirstChar { it.uppercase() } + ": " + tip, color = Nova.Text, fontSize = 13.sp, lineHeight = 18.sp,
                                modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).clickable { Procedures.deleteTip(ctx, app, tip) },
                                contentAlignment = Alignment.Center,
                            ) { Text("✕", color = Nova.Muted, fontSize = 14.sp) }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            if (facts.isNotEmpty() || style.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                if (!confirmClear) {
                    Text(
                        "Forget everything", color = Nova.Danger, fontSize = 14.sp,
                        modifier = Modifier.clickable { confirmClear = true }.padding(vertical = 8.dp),
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Sure? This can't be undone.", color = Nova.Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        PinkPill("Forget all") { Memory.clear(ctx); confirmClear = false }
                    }
                }
            }
        }
    }
}
