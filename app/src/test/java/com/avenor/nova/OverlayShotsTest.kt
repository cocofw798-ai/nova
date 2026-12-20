package com.avenor.nova

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pictures of what floats over other apps: the "Nova is…" island and the teach pill. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h300dp-night-xxhdpi")
class OverlayShotsTest {
    @get:Rule val rule = createComposeRule()

    private fun shot(name: String) {
        rule.mainClock.advanceTimeBy(1500)
        rule.onRoot().captureRoboImage("screens/$name.png")
    }

    @Test fun island() {
        ActivityLog.log("act", "open_app {\"name\":\"YouTube\"} → Opened YouTube.")
        ActivityLog.log("act", "click {\"id\":4,\"label\":\"Search\"} → Done.")
        ActivityLog.log("result", "Check: search results for lo-fi are showing")
        WorkOverlay.status.value = "picking a video for you"
        rule.mainClock.autoAdvance = false // her animations never stop, so drive the clock by hand
        rule.setContent {
            Box(Modifier.fillMaxSize().background(Color(0xFF3A4A5A)).padding(12.dp)) { WorkOverlay.Island() }
        }
        shot("9_island_working")
    }

    @Test fun teachPill() {
        Teach.begin("order my usual coffee", emptyMap(), emptySet())
        rule.mainClock.autoAdvance = false // her animations never stop, so drive the clock by hand
        rule.setContent {
            Box(Modifier.fillMaxSize().background(Color(0xFF3A4A5A)).padding(12.dp), contentAlignment = Alignment.CenterEnd) { WorkOverlay.TeachPill() }
        }
        shot("10_teach_pill")
        Teach.active.value = false
    }
}
