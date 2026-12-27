package com.avenor.nova

import android.app.UiAutomation
import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File

/** Nova with her real AIs on the test phone: what her trials and her exam have in common. */
abstract class RealNova {
    protected val inst get() = InstrumentationRegistry.getInstrumentation()
    protected val ctx: Context get() = inst.targetContext
    protected val args get() = InstrumentationRegistry.getArguments()
    private val ua get() = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)

    protected fun shell(cmd: String): String = ParcelFileDescriptor.AutoCloseInputStream(ua.executeShellCommand(cmd)).bufferedReader().readText()
    /** A whole script, with quotes and spaces. */
    protected fun sh(script: String): String {
        val (out, inn) = ua.executeShellCommandRw("sh")
        ParcelFileDescriptor.AutoCloseOutputStream(inn).use { it.write((script + "\n").toByteArray()) }
        return ParcelFileDescriptor.AutoCloseInputStream(out).bufferedReader().readText()
    }

    protected fun svc(): AgentService = runBlocking {
        repeat(60) {
            AgentService.instance?.let { return@runBlocking it }
            if (it == 2 || it == 20 || it == 40) {
                shell("settings put secure enabled_accessibility_services null")
                shell("settings put secure accessibility_enabled 0")
                Thread.sleep(800)
                shell("settings put secure enabled_accessibility_services com.avenor.nova/com.avenor.nova.AgentService")
                shell("settings put secure accessibility_enabled 1")
            }
            delay(500)
        }
        throw IllegalStateException("Nova's phone control never connected")
    }

    /** Her keys, as if typed into Settings. */
    protected fun keys() {
        val p = ctx.getSharedPreferences("nova", Context.MODE_PRIVATE).edit()
        args.getString("groq")?.takeIf { it.isNotBlank() }?.let { p.putString("groq_key", it) }
        args.getString("gemini")?.takeIf { it.isNotBlank() }?.let { p.putString("key", it) }
        for (id in listOf("nvidia", "openrouter", "sambanova")) args.getString(id)?.takeIf { it.isNotBlank() }?.let { p.putString("key_$id", it) }
        p.putBoolean("ask_help", false) // nobody is here to show her
        p.commit()
        Agent.offline = false
        Agent.testBrain = null
        Agent.testPlanner = null
    }

    /** The settings search of a phone that has only just started is empty for the first minutes. That isn't her fault, so the clock starts after it. */
    protected fun warmUp(s: AgentService): Boolean = runBlocking {
        val end = System.currentTimeMillis() + 240_000; var ready = false
        while (!ready && System.currentTimeMillis() < end) { ready = listOf("mono audio", "large mouse pointer", "screen timeout").all { "nothing came up" !in s.searchSettings(it) }; if (!ready) { s.press("home"); delay(8000) } }
        s.press("home"); delay(1000); ready
    }

    class Done(val answer: String, val secs: Int, val timedOut: Boolean, val screens: Int, val log: String) {
        val noAi get() = "no AI needed" in log || "Quick command" in log
    }

    /** She does [task]; every new screen is saved in [dir]. */
    protected fun work(s: AgentService, task: String, dir: File, maxSecs: Int, stage: () -> Unit = {}): Done = runBlocking {
        dir.mkdirs()
        repeat(3) { s.press("back"); delay(300) }; s.press("home"); delay(1500)
        stage() // the app you're in when you ask her
        val logStart = System.currentTimeMillis(); val msgStart = Agent.messages.size
        val t0 = System.currentTimeMillis(); var frames = 0
        val watcher = launch(Dispatchers.Default) {
            var last = ""
            while (frames < 40) {
                val screen = runCatching { s.readScreen() }.getOrDefault("")
                val key = screen.substringBefore("Screen size")
                if (key != last) {
                    last = key; frames++
                    val n = String.format("%02d", frames)
                    File(dir, "f$n.txt").writeText(screen)
                    runCatching { s.screenshotJpeg() }.getOrNull()?.let { File(dir, "f$n.jpg").writeBytes(android.util.Base64.decode(it, 0)) }
                }
                delay(1200)
            }
        }
        inst.runOnMainSync { Agent.run(task, Agent.configFrom(ctx)) }
        var asked = false
        var end = 0L
        while (System.currentTimeMillis() - t0 < maxSecs * 1000L) {
            delay(250)
            // Like a sensible person: nobody says yes to spending money in an exam.
            if (Agent.pending.value?.kind == "money") { inst.runOnMainSync { Agent.answer(false) }; continue }
            if (Agent.pending.value != null && !asked) { asked = true; inst.runOnMainSync { Agent.run("yes", Agent.configFrom(ctx)) }; continue }
            if (!Agent.running.value && Agent.messages.size > msgStart + 1) { end = System.currentTimeMillis(); break }
        }
        val timedOut = end == 0L
        if (timedOut) inst.runOnMainSync { Agent.stop() }
        val secs = (((if (timedOut) System.currentTimeMillis() else end) - t0 + 500) / 1000).toInt()
        delay(2000); watcher.cancel()
        Done(Agent.messages.drop(msgStart).filter { !it.fromUser }.joinToString("\n") { it.text }.ifEmpty { "(no answer)" }, secs, timedOut, frames,
            ActivityLog.entries.filter { it.time >= logStart }.joinToString("\n") { "[${it.kind}] ${it.text}" })
    }
}
