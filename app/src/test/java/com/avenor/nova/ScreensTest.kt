package com.avenor.nova

import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pictures of every screen (for the user's morning summary). Recorded on GitHub, not on the phone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
class ScreensTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    companion object {
        init {
            // Runs before the activity starts: sample data so the screens aren't empty.
            val c: Context = ApplicationProvider.getApplicationContext()
            c.getSharedPreferences("nova", Context.MODE_PRIVATE).edit().putString("key", "demo").putString("groq_key", "demo").apply()
        }
    }

    @Before fun data() {
        val c: Context = ApplicationProvider.getApplicationContext()
        Memory.add(c, "My name is Coco", "me")
        Memory.add(c, "Mum is called Sarah", "people")
        Memory.add(c, "Likes lo-fi music on Spotify", "likes")
        Lists.add(c, "shopping", "Milk, Eggs, Strawberries, Pasta")
        Lists.toggle(c, "shopping", "Eggs")
        Lists.add(c, "todo", "Call the bank, Book the dentist")
    }

    private fun shot(name: String) {
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(2500)
        rule.onRoot().captureRoboImage("screens/$name.png", RoborazziOptions())
    }

    @Test fun a_overview() { shot("1_overview") }

    @Test fun b_chat() {
        Agent.say("Hey Coco! ✨ What can I do for you?")
        MainActivity.startTab = Tab.Chat
        rule.activityRule.scenario.recreate()
        shot("2_chat")
    }

    @Test fun c_lists() {
        MainActivity.startTab = Tab.Lists
        rule.activityRule.scenario.recreate()
        shot("3_lists")
    }

    @Test fun d_diary() {
        val c: Context = ApplicationProvider.getApplicationContext()
        Diary.init(c)
        Diary.write("open youtube and play lo-fi", 4.2f, 3, false, null)
        Diary.write("send mum a message", 11.8f, 6, false, null)
        MainActivity.startTab = Tab.Diary
        rule.activityRule.scenario.recreate()
        shot("4_diary")
    }

    @Test fun e_focus() {
        Focus.endsAt.longValue = System.currentTimeMillis() + 42 * 60_000L
        MainActivity.startTab = Tab.Overview
        rule.activityRule.scenario.recreate()
        shot("5_focus_banner")
        Focus.endsAt.longValue = 0L
    }

    @Test fun f_settings() {
        MainActivity.startSheet = "settings"
        rule.activityRule.scenario.recreate()
        shot("6_settings")
        MainActivity.startSheet = null
    }

    @Test fun g_widget() {
        val bmp = NovaWidget.mindBitmap(360, 0L)
        bmp.captureRoboImage("screens/7_widget_mind.png")
    }
}
