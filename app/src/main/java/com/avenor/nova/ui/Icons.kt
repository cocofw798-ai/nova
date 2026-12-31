package com.avenor.nova.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Small line drawings, all in one hand: 24 by 24. */
object Ic {
    const val mic = "M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3zM5 11a7 7 0 0 0 14 0M12 18v3"
    const val keys = "M5.5 6h13a3 3 0 0 1 3 3v6a3 3 0 0 1-3 3h-13a3 3 0 0 1-3-3V9a3 3 0 0 1 3-3zM6.5 10h.01M10 10h.01M14 10h.01M17.5 10h.01M8 14h8"
    const val grid = "M6 4h2.5a2 2 0 0 1 2 2v2.5a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2zM15.5 4H18a2 2 0 0 1 2 2v2.5a2 2 0 0 1-2 2h-2.5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2zM6 13.500h2.500a2 2 0 0 1 2 2V18a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-2.500a2 2 0 0 1 2-2zM15.500 13.500H18a2 2 0 0 1 2 2V18a2 2 0 0 1-2 2h-2.500a2 2 0 0 1-2-2v-2.500a2 2 0 0 1 2-2z"
    const val home = "M4 11l8-7 8 7v8a1.500 1.500 0 0 1-1.500 1.500h-13A1.500 1.500 0 0 1 4 19z"
    const val moon = "M20 14.500A8.500 8.500 0 0 1 9.500 4a8.500 8.500 0 1 0 10.500 10.500z"
    const val eye = "M2.500 12S6 5.500 12 5.500 21.500 12 21.500 12 18 18.500 12 18.500 2.500 12 2.500 12zM12 9.200a2.800 2.800 0 1 0 0 5.600 2.800 2.800 0 0 0 0-5.600z"
    const val cal = "M7 5h10a3 3 0 0 1 3 3v9a3 3 0 0 1-3 3H7a3 3 0 0 1-3-3V8a3 3 0 0 1 3-3zM4 10h16M8.500 3v4M15.500 3v4"
    const val stop = "M9 6.500h6a2.500 2.500 0 0 1 2.500 2.500v6a2.500 2.500 0 0 1-2.500 2.500H9a2.500 2.500 0 0 1-2.500-2.500V9A2.500 2.500 0 0 1 9 6.500z"
    const val ok = "M5 12.500l4.500 4.500L19 7.500"
    const val bell = "M6 16v-5a6 6 0 0 1 12 0v5l1.500 2h-15zM10 20.500h4"
    const val clock = "M12 5.500a7.500 7.500 0 1 0 0 15 7.500 7.500 0 0 0 0-15zM12 9v4l2.500 1.500M9.500 2.500h5"
    const val star = "M12 3.500l2.500 5.600 6 .600-4.500 4 1.300 6L12 16.600l-5.300 3.100 1.300-6-4.500-4 6-.600z"
    const val chat = "M7 4h10a3 3 0 0 1 3 3v6a3 3 0 0 1-3 3h-5l-4.500 4v-4H7a3 3 0 0 1-3-3V7a3 3 0 0 1 3-3z"
    const val inbox = "M4 13l2.500-7.500h11L20 13v4.500a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zM4 13h4.500l1.500 2.500h4l1.500-2.500H20"
    const val loop = "M5 12a7 7 0 0 1 12-5l2 2M19 4.500V9h-4.500M19 12a7 7 0 0 1-12 5l-2-2M5 19.500V15h4.500"
    const val list = "M4.500 6.500l1.300 1.300L8 5.300M4.500 12.500l1.300 1.300L8 11.300M4.500 18.500l1.300 1.300L8 17.300M11.500 7H20M11.500 13H20M11.500 19H20"
    const val pen = "M5 19l1-4L16 5a2.100 2.100 0 0 1 3 3L9 18zM14 7l3 3"
    const val web = "M12 3.500a2.200 2.200 0 1 0 0 4.400 2.200 2.200 0 0 0 0-4.400zM5.500 15.500a2.200 2.200 0 1 0 0 4.400 2.200 2.200 0 0 0 0-4.400zM18.500 15.500a2.200 2.200 0 1 0 0 4.400 2.200 2.200 0 0 0 0-4.400zM11 7.800l-4.400 7.900M13 7.800l4.400 7.900M7.800 17.700h8.400"
    const val brain = "M12 5.500a3 3 0 0 0-5.500.700A3 3 0 0 0 4.500 11a3.200 3.200 0 0 0 1 5A3.300 3.300 0 0 0 12 18zM12 5.500a3 3 0 0 1 5.500.700A3 3 0 0 1 19.500 11a3.200 3.200 0 0 1-1 5A3.300 3.300 0 0 1 12 18zM12 5.500V18M8.500 10.500c1.200 0 2 .800 2 2M15.500 10.500c-1.200 0-2 .800-2 2"
    const val pulse = "M3 12h4l2.500-7 5 14L17 12h4"
    const val dial = "M4.500 17a8.500 8.500 0 1 1 15 0M12 14.500l4-5M7 20h10"
    const val sliders = "M4 8h7M17 8h3M4 16h3M13 16h7M14 5.700a2.300 2.300 0 1 0 0 4.600 2.300 2.300 0 0 0 0-4.600zM10 13.700a2.300 2.300 0 1 0 0 4.600 2.300 2.300 0 0 0 0-4.600z"
    const val close = "M6.500 6.500l11 11M17.500 6.500l-11 11"
    const val back = "M14.500 5.500L8 12l6.500 6.500"
    const val send = "M12 19V5.500M6 11.500l6-6 6 6"
    const val globe = "M12 3.500a8.500 8.500 0 1 0 0 17 8.500 8.500 0 0 0 0-17zM3.500 12h17M12 3.500c2.800 2.500 4 5.500 4 8.500s-1.200 6-4 8.500c-2.800-2.500-4-5.500-4-8.500s1.200-6 4-8.500z"
    const val sun = "M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM12 2.800v1.700M12 19.500v1.700M2.800 12h1.700M19.500 12h1.700M5.500 5.500l1.200 1.200M17.300 17.300l1.200 1.200M18.500 5.500l-1.200 1.200M6.700 17.300l-1.200 1.200"
    const val drop = "M12 3.500c3.500 4 6 7 6 10.200a6 6 0 0 1-12 0c0-3.200 2.500-6.200 6-10.200zM9 14a3 3 0 0 0 3 3"
    const val phone = "M8 3h8a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM10.500 18h3"
    const val battery = "M5 8h11a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4a2 2 0 0 1 2-2zM20.500 11v2M6.500 11.500v1M9.500 11.500v1"
    const val wifi = "M3.500 9.500a12 12 0 0 1 17 0M6.500 12.800a7.800 7.800 0 0 1 11 0M9.500 16a3.500 3.500 0 0 1 5 0M12 19h.01"
    const val music = "M9 18V6l10-2v12M6.500 15.500a2.500 2.500 0 1 0 0 5 2.500 2.500 0 0 0 0-5zM16.500 13.500a2.500 2.500 0 1 0 0 5 2.500 2.500 0 0 0 0-5z"
    const val camera = "M8.500 6.500L10 4.500h4l1.500 2H18a2 2 0 0 1 2 2V17a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V8.500a2 2 0 0 1 2-2zM12 9.500a3.300 3.300 0 1 0 0 6.600 3.300 3.300 0 0 0 0-6.600z"
    const val hand = "M8 12V6.500a1.500 1.500 0 0 1 3 0V11V5a1.500 1.500 0 0 1 3 0v6V6.500a1.500 1.500 0 0 1 3 0V14a6 6 0 0 1-6 6.500c-2.500 0-3.800-1-5-3l-2-3.500a1.500 1.500 0 0 1 2.500-1.500z"

    /** The drawing that goes with a job. */
    fun of(task: String): String {
        val t = task.lowercase(); fun has(vararg w: String) = w.any { it in t }
        return when {
            has("dark", "night", "bedtime") -> moon
            has("timer", "alarm", "remind", "focus") -> clock
            has("weather", "bright", "light") -> sun
            has("battery", "charge", "power") -> battery
            has("wifi", "wi-fi", "bluetooth", "airplane", "hotspot") -> wifi
            has("message", "reply", "text", "whatsapp", "miss") -> chat
            has("music", "song", "spotify", "youtube", "playlist") -> music
            has("photo", "camera", "screenshot", "picture") -> camera
            has("calendar", "appointment", "meeting") -> cal
            has("list", "shopping", "note") -> list
            has("call", "contact", "storage", "space", "open ") -> phone
            else -> star
        }
    }
}

@Composable
fun Icon24(path: String, color: Color = Nova.Text, size: Dp = 24.dp, weight: Float = 1.9f, fill: Boolean = path == Ic.stop) {
    val p = remember(path) { PathParser().parsePathString(path).toPath() }
    Canvas(Modifier.size(size)) {
        scale(this.size.width / 24f, androidx.compose.ui.geometry.Offset.Zero) {
            if (fill) drawPath(p, color)
            drawPath(p, color, style = Stroke(weight, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
