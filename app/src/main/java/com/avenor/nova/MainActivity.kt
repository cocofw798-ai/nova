package com.avenor.nova

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val NovaColors = lightColorScheme(
    primary = Color(0xFF1E3A5F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E4F5),
    onPrimaryContainer = Color(0xFF0F2742),
    secondaryContainer = Color(0xFFEDF1F6),
    background = Color(0xFFF7F9FC),
    surface = Color(0xFFF7F9FC),
    error = Color(0xFFB3261E),
)

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { MaterialTheme(colorScheme = NovaColors) { NovaScreen() } }
    }

    override fun onResume() {
        super.onResume()
        Agent.serviceOn.value = AgentService.instance != null
    }
}

private fun prefs(ctx: Context) = ctx.getSharedPreferences("nova", Context.MODE_PRIVATE)
private const val FAST_MODEL = "gemini-flash-lite-latest"
private const val SMART_MODEL = GEMINI_SMART
private const val DEFAULT_MODEL = FAST_MODEL

@Composable
private fun NovaScreen() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var apiKey by remember { mutableStateOf(prefs(ctx).getString("key", "") ?: "") }
    var model by remember { mutableStateOf(prefs(ctx).getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL) }
    var groqKey by remember { mutableStateOf(prefs(ctx).getString("groq_key", "") ?: "") }
    var groqModel by remember { mutableStateOf(prefs(ctx).getString("groq_model", Groq.AUTO) ?: Groq.AUTO) }
    var showSettings by remember { mutableStateOf(apiKey.isBlank() && groqKey.isBlank()) }
    var input by remember { mutableStateOf("") }
    val serviceOn by Agent.serviceOn
    val running by Agent.running
    val status by Agent.status

    fun send(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        input = ""
        Agent.run(t, AiConfig(groqKey, groqModel, apiKey, model))
    }

    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { send(it) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
    ) {
        // Top bar
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("✦ Nova", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { showSettings = !showSettings }) {
                Icon(if (showSettings) Icons.Filled.Close else Icons.Filled.Settings, "Settings", tint = MaterialTheme.colorScheme.primary)
            }
        }

        if (!serviceOn) {
            Card(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Let Nova control your phone", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Tap Turn on → Installed apps → Nova → switch it on.\n" +
                            "If it's greyed out: open Settings → Apps → Nova → ⋮ (top right) → Allow restricted settings, then try again.",
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row {
                        Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("Turn on") }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = {
                            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
                        }) { Text("App info") }
                    }
                }
            }
        }

        if (showSettings) {
            Card(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(16.dp)) {
                    Text("Settings", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Groq is the fast driver. Gemini is its eyes and expert. With both keys, Nova switches automatically when one runs out of free use.",
                        fontSize = 12.sp, color = Color(0xFF5B6B7F),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = groqKey, onValueChange = { groqKey = it.trim() },
                        label = { Text("Groq API key") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(onClick = {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.groq.com/keys")))
                    }) { Text("Get a free key from Groq →") }
                    OutlinedTextField(
                        value = apiKey, onValueChange = { apiKey = it.trim() },
                        label = { Text("Gemini API key") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(onClick = {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
                    }) { Text("Get a free key from Google AI Studio →") }
                    Text("Speed", fontSize = 13.sp, color = Color(0xFF5B6B7F))
                    Row {
                        FilterChip(
                            selected = model == FAST_MODEL, onClick = { model = FAST_MODEL },
                            label = { Text("⚡ Fast") },
                        )
                        Spacer(Modifier.width(8.dp))
                        FilterChip(
                            selected = model == SMART_MODEL, onClick = { model = SMART_MODEL },
                            label = { Text("🧠 Smart") },
                        )
                    }
                    OutlinedTextField(
                        value = model, onValueChange = { model = it.trim() },
                        label = { Text("Gemini model (advanced)") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = groqModel, onValueChange = { groqModel = it.trim() },
                        label = { Text("Groq model (advanced, auto = best free)") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = {
                        if (model.isBlank()) model = DEFAULT_MODEL
                        if (groqModel.isBlank()) groqModel = Groq.AUTO
                        prefs(ctx).edit().putString("key", apiKey).putString("model", model)
                            .putString("groq_key", groqKey).putString("groq_model", groqModel).apply()
                        showSettings = false
                    }) { Text("Save") }
                    Spacer(Modifier.height(10.dp))
                    Text("Made by Avenor Digital Studios", fontSize = 12.sp, color = Color(0xFF5B6B7F))
                }
            }
        }

        // Chat
        val listState = rememberLazyListState()
        LaunchedEffect(Agent.messages.size) {
            if (Agent.messages.isNotEmpty()) listState.animateScrollToItem(Agent.messages.size - 1)
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            state = listState,
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            itemsIndexed(Agent.messages) { _, m -> Bubble(m) }
        }

        if (running) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Nova is $status", fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { Agent.stop() }) { Text("Stop", color = MaterialTheme.colorScheme.error) }
            }
        }

        // Input
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = input, onValueChange = { input = it },
                placeholder = { Text("Ask Nova to do something…") },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(24.dp),
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { send(input) }),
                enabled = !running,
            )
            Spacer(Modifier.width(4.dp))
            if (input.isBlank()) {
                IconButton(enabled = !running, onClick = {
                    val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_PROMPT, "Tell Nova what to do")
                    runCatching { voice.launch(i) }
                }) { Text("🎤", fontSize = 22.sp) }
            } else {
                IconButton(enabled = !running, onClick = { send(input) }) {
                    Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun Bubble(m: ChatMsg) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = if (m.fromUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (m.fromUser) MaterialTheme.colorScheme.primary else Color.White,
            tonalElevation = if (m.fromUser) 0.dp else 1.dp,
            shadowElevation = if (m.fromUser) 0.dp else 1.dp,
            modifier = Modifier.widthIn(max = 300.dp),
        ) {
            Text(
                m.text,
                color = if (m.fromUser) Color.White else Color(0xFF1B2733),
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                fontSize = 15.sp,
            )
        }
    }
}
