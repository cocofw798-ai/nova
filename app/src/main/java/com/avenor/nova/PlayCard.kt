package com.avenor.nova

import com.avenor.nova.ui.ink
import com.avenor.nova.ui.Nova
import com.avenor.nova.ui.veil
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avenor.nova.ui.Signs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Her tiny games ([Play]), small enough for the card she stands in. */
object PlayCard {
    /** Tests: under which cup the star is, and what she throws. */
    @Volatile internal var fixed: Int? = null

    @Composable
    fun Table(v: Visits.Visit, done: (Int, String) -> Unit) = when (v.game) {
        Play.Game.Cups -> Cups(done)
        Play.Game.Hands -> Hands(done)
        Play.Game.Quiz -> v.find?.quiz?.let { Quiz(it, done) } ?: Unit
        null -> Unit
    }

    @Composable
    private fun Say(t: String) = Text(t, color = Nova.Text, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)

    /** She shows where the star is, puts the cups down and shuffles. Fair: it stays under the cup you saw. */
    @Composable
    private fun Cups(done: (Int, String) -> Unit) {
        val star = remember { fixed ?: (0..2).random() }
        val slots = remember { mutableStateListOf(0, 1, 2) }
        var up by remember { mutableIntStateOf(star) } // the cup that's lifted; -1 for none
        var moving by remember { mutableStateOf(setOf<Int>()) }
        var ready by remember { mutableStateOf(false) }
        var over by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) {
            delay(1300); up = -1; delay(500)
            repeat(6) {
                val a = (0..2).random(); val b = (a + (1..2).random()) % 3
                moving = setOf(a, b); val s = slots[a]; slots[a] = slots[b]; slots[b] = s
                delay(330)
            }
            moving = emptySet(); delay(120); ready = true
        }
        Column {
            Say(if (over) "…" else if (ready) "Where's my star?" else if (up >= 0) "Watch the star…" else "Round and round!")
            Box(Modifier.padding(top = 10.dp).size(196.dp, 84.dp)) {
                for (i in 0..2) {
                    val x by animateDpAsState((66 * slots[i]).dp, tween(300, easing = FastOutSlowInEasing), label = "x")
                    // Two cups that change places don't go through each other: one goes round the front.
                    val dip by animateDpAsState(if (i in moving && i == moving.max()) 8.dp else 0.dp, tween(150), label = "dip")
                    val lift by animateDpAsState(if (up == i) (-24).dp else 0.dp, tween(260), label = "lift")
                    Box(Modifier.offset(x = x, y = 24.dp + dip).size(62.dp, 58.dp).semantics { contentDescription = "Cup ${slots[i] + 1}" }.clickable(remember { MutableInteractionSource() }, null, enabled = ready && !over) {
                        over = true; up = i
                        scope.launch { delay(750); if (i != star) { up = star; delay(700) }; done(if (i == star) 1 else -1, "") }
                    }, contentAlignment = Alignment.BottomCenter) {
                        if (i == star && up == i) VisitOverlay.Pic(remember { Signs.of("star") }, 26.dp)
                        Box(Modifier.offset(y = lift)) { VisitOverlay.Pic(remember { Signs.of("cup") }, 52.dp) }
                    }
                }
            }
        }
    }

    @Composable
    private fun Hands(done: (Int, String) -> Unit) {
        var you by remember { mutableIntStateOf(-1) }
        var her by remember { mutableIntStateOf(-1) }
        var line by remember { mutableStateOf("One, two, three…") }
        val scope = rememberCoroutineScope()
        Column {
            Say(line)
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (you < 0) Play.HANDS.forEachIndexed { i, n -> Hand(i, Modifier.semantics { contentDescription = n }.clickable {
                    you = i; her = fixed ?: (0..2).random() // hers is drawn like a lot: she doesn't look at yours
                    val w = Play.beats(you, her)
                    scope.launch {
                        delay(1100)
                        if (w == 0) { line = "Same! Again!"; you = -1; her = -1 } else done(w, if (w > 0) "${Play.HANDS[you].replaceFirstChar { it.uppercase() }} beats ${Play.HANDS[her]}" else "${Play.HANDS[her].replaceFirstChar { it.uppercase() }} beats ${Play.HANDS[you]}")
                    }
                }) } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) { Hand(you, Modifier); Small("you") }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) { Hand(her, Modifier); Small("me") }
                }
            }
        }
    }
    @Composable
    private fun Small(t: String) = Text(t, color = ink(0xFFD9BFD8), fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
    @Composable
    private fun Hand(i: Int, modifier: Modifier) = Box(Modifier.size(60.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFFFFF8EC)).then(modifier), contentAlignment = Alignment.Center) { VisitOverlay.Pic(remember(i) { Signs.of(Play.HANDS[i.coerceIn(0, 2)]) }, 40.dp) }

    @Composable
    private fun Quiz(q: Hobby.Quiz, done: (Int, String) -> Unit) {
        val all = remember { (q.wrong + q.right).shuffled() }
        var said by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        Column {
            Say(q.q)
            all.forEach { a ->
                val c = if (said.isEmpty()) veil(0x1FFFFFFF) else if (a == q.right) Color(0xFF3F9E6B) else if (a == said) Color(0xFF9E3F5C) else veil(0x14FFFFFF)
                Text(a, color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c).clickable(enabled = said.isEmpty()) {
                    said = a; scope.launch { delay(1000); done(if (a == q.right) 1 else -1, q.right) }
                }.padding(horizontal = 14.dp, vertical = 11.dp))
            }
        }
    }
}
