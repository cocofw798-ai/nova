package com.avenor.nova.ui

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import com.avenor.nova.R

/** Nova's palette: deep plum night with a rose-magenta glow. */
object Nova {
    val Bg = Color(0xFF0D0810)
    val BgTop = Color(0xFF1E0F1F)
    val Glow = Color(0xFFC2418F)
    val Violet = Color(0xFF6F3BB0)
    val Rose = Color(0xFFE86AA6)
    val Pink = Color(0xFFF0A6CF)
    val PinkLight = Color(0xFFF8CFE4)
    val Text = Color(0xFFF6EEF3)
    val Muted = Color(0xFFAE97A8)
    val Faint = Color(0xFF6E5A69)
    val OnPink = Color(0xFF2B0F22)
    val Glass = Color(0x14FFFFFF)
    val GlassStrong = Color(0x22FFFFFF)
    val Border = Color(0x1FFFFFFF)
    val Danger = Color(0xFFFF8FA3)

    val PinkGradient = Brush.linearGradient(listOf(Color(0xFFF6BADB), Color(0xFFE58BBE)))

    val Serif = FontFamily(
        Font(R.font.instrument_serif),
        Font(R.font.instrument_serif_italic, style = FontStyle.Italic),
    )
}
