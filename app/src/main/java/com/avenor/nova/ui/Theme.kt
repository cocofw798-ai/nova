@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.avenor.nova.ui

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.avenor.nova.R

/** Nova's colours and letters. They follow the world she's in ([Worlds]), so every page does too. */
object Nova {
    private val l get() = Worlds.look
    val Text get() = l.text
    val Muted get() = l.muted
    val Faint get() = l.faint
    val Pink get() = l.accent
    val PinkLight get() = l.soft
    val OnPink get() = l.onButton
    val Danger get() = l.danger
    val Ok get() = l.ok
    val Warn get() = l.warn
    val Rose = Color(0xFFE86AA6)
    val Glow = Color(0xFFC2418F)
    val Violet = Color(0xFF6F3BB0)
    val Bg get() = l.sheet.second
    val BgTop get() = l.sheet.first
    val Glass get() = film(0x1CFFFFFF)
    val GlassStrong get() = film(0x2EFFFFFF)
    val Border get() = veil(0x2EFFFFFF)
    val PinkGradient: Brush get() = Brush.verticalGradient(l.button)
    /** An opaque sheet or window. */
    val Sheet: Brush get() = Brush.verticalGradient(listOf(l.sheet.first, l.sheet.second))
    val SheetColor get() = l.sheet.first

    private fun file(w: World) = when (w) { World.Sky -> R.font.onest; World.Home -> R.font.nunito; World.Liquid -> R.font.red_hat_display }
    /** Android skips a weight when it's exactly the one it set last, also when that was another font: so every one is a hair different. */
    private var own = 0
    @OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
    private fun family(id: Int, base: Int) = FontFamily(listOf(400, 500, 600, 700).flatMap { w ->
        // The same letters stand in for the slanted ones: these worlds have no fake italics.
        listOf(FontStyle.Normal, FontStyle.Italic).map { s -> Font(id, FontWeight(w), s, variationSettings = FontVariation.Settings(FontVariation.Setting("wght", maxOf(w + 50, base) + ++own * 0.01f))) }
    })
    private val sans = World.entries.associateWith { family(file(it), if (it == World.Home) 550 else if (it == World.Liquid) 500 else 400) }
    private val heads = World.entries.associateWith { family(file(it), if (it == World.Home) 800 else if (it == World.Liquid) 700 else 600) }
    /** Words. */
    val Sans: FontFamily get() = sans.getValue(Worlds.now)
    /** Titles and big numbers. */
    val Serif: FontFamily get() = heads.getValue(Worlds.now)
}

/** The size of a title. These letters are wider than the ones the pages were first made with. */
val Int.hs: TextUnit get() = (if (this > 18) this * 0.78f else this * 0.9f).sp

/** Her vault is a map of stars: it's always night in there, whatever the world outside looks like. */
object Night {
    val Text = Color(0xFFF6EEF3)
    val Muted = Color(0xFFC9B3C6)
    val Faint = Color(0xFFA58FA3)
    val Pink = Color(0xFFF0A6CF)
    val PinkLight = Color(0xFFF8CFE4)
    val OnPink = Color(0xFF2B0F22)
    val Glass = Color(0x1CFFFFFF)
    val GlassStrong = Color(0x2EFFFFFF)
    val Border = Color(0x2EFFFFFF)
    val Danger = Color(0xFFFF8FA3)
    val PinkGradient = Brush.linearGradient(listOf(Color(0xFFF6BADB), Color(0xFFE58BBE)))
    val Sky = Brush.verticalGradient(listOf(Color(0xFF1A0F2B), Color(0xFF0D0818)))
    val Serif get() = Nova.Serif
    val Sans get() = Nova.Sans
}

/** Everything of hers that's drawn, in the app and in her little windows, starts with this: the world's letters and colours. */
@androidx.compose.runtime.Composable
fun NovaLook(content: @androidx.compose.runtime.Composable () -> Unit) {
    androidx.compose.runtime.LaunchedEffect(Unit) { Worlds.tick() } // a window that opens after a while: is it still day?
    val base = androidx.compose.material3.Typography()
    fun androidx.compose.ui.text.TextStyle.ours() = copy(fontFamily = Nova.Sans, letterSpacing = 0.sp)
    val scheme = if (Worlds.look.light) androidx.compose.material3.lightColorScheme(primary = Nova.Pink, onPrimary = Color.White, surface = Nova.SheetColor, onSurface = Nova.Text, background = Nova.Bg, onBackground = Nova.Text)
        else androidx.compose.material3.darkColorScheme(primary = Nova.Pink, onPrimary = Nova.OnPink, surface = Nova.SheetColor, onSurface = Nova.Text, background = Nova.Bg, onBackground = Nova.Text)
    androidx.compose.material3.MaterialTheme(scheme, typography = base.copy(bodyLarge = base.bodyLarge.ours(), bodyMedium = base.bodyMedium.ours(), bodySmall = base.bodySmall.ours(), labelLarge = base.labelLarge.ours(), labelMedium = base.labelMedium.ours(), titleLarge = base.titleLarge.ours(), titleMedium = base.titleMedium.ours()), content = content)
}
