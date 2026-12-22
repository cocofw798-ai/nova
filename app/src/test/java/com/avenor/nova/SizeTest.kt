package com.avenor.nova

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Measures how big one request to the AI is (free plans limit tokens per minute). */
@RunWith(RobolectricTestRunner::class)
class SizeTest {
    @Test fun requestSize() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val tools = Agent::class.java.getDeclaredMethod("getTOOLS").apply { isAccessible = true }.invoke(Agent) as JSONArray
        val system = Agent::class.java.getDeclaredMethod("systemPrompt", Context::class.java, String::class.java).apply { isAccessible = true }.invoke(Agent, ctx, "") as String
        val groqTools = Groq.toolsFrom(tools).toString()
        val picked = Groq.toolsFrom(Agent.toolsFor("open tiktok and scroll")).toString()
        println("PICKED tiktokTools=${Agent.toolsFor("open tiktok and scroll").length()} chars=${picked.length} ~tokens=${(picked.length + system.length) / 4}")
        println("SIZE tools=${tools.length()} groqToolsChars=${groqTools.length} systemChars=${system.length} ~tokens=${(groqTools.length + system.length) / 4}")
    }
}
