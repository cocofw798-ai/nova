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

    /** Nova at the edge of the screen, and what she looks like once she's in. */
    private fun visit(name: String, v: Visits.Visit, step: VisitOverlay.Step, says: String = "", glad: Boolean = true) {
        VisitOverlay.step.value = step; VisitOverlay.says.value = says; VisitOverlay.glad.value = glad
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF27445C), Color(0xFF7A4E63), Color(0xFFC98A5B))))) {
                Box(Modifier.padding(top = 30.dp)) { VisitOverlay.Visitor(v, {}, {}, {}) }
            }
        }
        shot(name)
        VisitOverlay.step.value = VisitOverlay.Step.Peek; VisitOverlay.says.value = ""
    }
    private val drawn = Room.Wish(7, "a little cactus in a pink pot", "", "It doesn't need much either.", "asked", art = com.avenor.nova.ui.Signs.pack(org.json.JSONObject("{\"rows\":[\"....gg....\",\"....gg..g.\",\".g..gg..g.\",\".g..gg.gg.\",\".gggggg...\",\"....gg....\",\"....gg....\",\"..pppppp..\",\"..pppppp..\",\"...pppp...\"],\"colours\":{\"g\":\"#3FAE6B\",\"p\":\"#FF8FB8\"}}")))
    @Test fun visitPeek() = visit("40_visit_peek", Visits.wish(drawn), VisitOverlay.Step.Peek)
    @Test fun visitWish() = visit("41_visit_wish", Visits.wish(drawn), VisitOverlay.Step.In)
    @Test fun visitHelp() = visit("42_visit_help", Moments.visit(Moments.Offer("k", "sound", "TikTok at your usual volume? That's 20%.", "set the volume to 20%"), "x"), VisitOverlay.Step.In)
    @Test fun visitExplore() = visit("45_visit_explore", Visits.explore("I keep walking past the clock. Can I peek inside for ten minutes?"), VisitOverlay.Step.In)
    @Test fun visitGlad() = visit("43_visit_glad", Visits.wish(drawn), VisitOverlay.Step.Answered, "Yesss! Thank you! I'll keep a spot free for it.")
    @Test fun signs() {
        val all = listOf("gift", "door", "compass", "letter", "book", "star", "sprout", "target", "mirror", "dim", "bright", "battery", "rotate", "sound", "help", "heart", "cross")
        rule.mainClock.autoAdvance = false
        rule.setContent { Column(Modifier.fillMaxSize().background(Color(0xFFFFF8EC)).padding(10.dp)) { for (r in all.chunked(6)) Row { for (n in r) Box(Modifier.size(62.dp), contentAlignment = Alignment.Center) { VisitOverlay.Pic(com.avenor.nova.ui.Signs.of(n), 48.dp) } }; Row { for (g in listOf(9.1, 5.3, 10.0)) Box(Modifier.size(62.dp), contentAlignment = Alignment.Center) { VisitOverlay.Pic(com.avenor.nova.ui.Signs.grade(g), 48.dp) } } } }
        shot("44_signs")
    }
}
