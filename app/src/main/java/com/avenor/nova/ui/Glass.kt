package com.avenor.nova.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Glass. The scenery behind a page is also painted very small and soft, a few times a second, and every glass
 * panel bends that one little picture. So the phone never has to blur the whole screen, however many panels there are.
 */
class Backdrop {
    /** The little picture, and how many screen pixels one of its pixels is. */
    var image by mutableStateOf<Bitmap?>(null)
        private set
    var scale = 1f
        private set
    var at by mutableStateOf(Offset.Zero)
    internal var shader: BitmapShader? = null

    fun set(b: Bitmap, screenWidth: Int) = set(b, screenWidth / b.width.toFloat())
    fun set(b: Bitmap, each: Float) {
        scale = each
        shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(scale, scale) })
            if (Build.VERSION.SDK_INT >= 33) filterMode = BitmapShader.FILTER_MODE_LINEAR
        }
        image = b
    }
}

val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

object Glass {
    /** The simple glass, in front of a world that stands still: costs next to nothing. For older phones, power saving, or when drawing gets slow. */
    val simple = mutableStateOf(false)

    /** How long the last frames took to draw, for the phone test and the slow-phone check. */
    object frames { private val l = FloatArray(600); private var n = 0; @Synchronized fun add(ms: Float) { l[n++ % 600] = ms }; @Synchronized fun take(): List<Float> = l.take(minOf(n, 600)).also { n = 0 } }

    fun init(c: Context) {
        val p = c.getSharedPreferences("nova", Context.MODE_PRIVATE)
        simple.value = p.getBoolean("glass_simple", false) || saving(c)
    }
    fun saving(c: Context) = runCatching { c.getSystemService(PowerManager::class.java).isPowerSaveMode }.getOrDefault(false)

    /** Bends the light at the edge like a thick lens, with a trace of colour, and lets it catch on the rim. */
    private const val LENS = """
uniform shader bg;
uniform float2 size; uniform float2 origin;
uniform float radius; uniform float edge; uniform float bend; uniform float dp;
uniform float4 top; uniform float4 low;
uniform float shine;
half4 main(float2 p) {
  float2 b = size * 0.5; float2 c = p - b;
  float2 q = abs(c) - b + radius;
  float d = radius - length(max(q, float2(0.0))) - min(max(q.x, q.y), 0.0);
  if (d < -0.5) return half4(0.0);
  float2 n = max(q.x, q.y) > 0.0 ? normalize(max(q, float2(0.0)) + float2(0.0001)) : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
  n *= float2(c.x < 0.0 ? -1.0 : 1.0, c.y < 0.0 ? -1.0 : 1.0);
  float e = clamp(1.0 - d / edge, 0.0, 1.0);
  float k = 1.0 - sqrt(max(0.0, 1.0 - e * e));
  float2 s = origin + p - n * k * bend;
  float2 split = n * k * bend * 0.07;
  half3 col = half3(bg.eval(s + split).r, bg.eval(s).g, bg.eval(s - split).b);
  half grey = dot(col, half3(0.299, 0.587, 0.114));
  col = clamp(mix(half3(grey), col, 1.3), half3(0.0), half3(1.0));
  half4 t = half4(mix(top, low, p.y / size.y));
  col = mix(col, t.rgb, t.a * half(1.0 - 0.45 * k));
  float up = -dot(n, float2(0.42, 0.91));
  float rim = 1.0 - smoothstep(0.0, 1.5 * dp, d);
  float glow = e * e * e;
  col += half3(half(shine * (rim * (0.16 + 0.62 * max(up, 0.0) + 0.26 * max(-up, 0.0)) + glow * (0.13 * max(up, 0.0) + 0.05 * max(-up, 0.0)))));
  float a = clamp(d + 0.5, 0.0, 1.0);
  return half4(min(col, half3(1.0)) * half(a), half(a));
}"""

    /** This phone can't bend it: the simple glass, instead of no app. */
    @Volatile internal var broken = false

    /** One panel's own copy of the lens. */
    internal class Lens {
        private var rt: Any? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        @RequiresApi(33)
        private fun bent(d: DrawScope, b: Backdrop, at: Offset, r: Float, edge: Float, bend: Float, look: Look, tint: Pair<Color, Color>) {
            val s = (rt as? RuntimeShader) ?: RuntimeShader(LENS).also { rt = it }
            s.setInputShader("bg", b.shader!!)
            s.setFloatUniform("size", d.size.width, d.size.height); s.setFloatUniform("origin", at.x - b.at.x, at.y - b.at.y)
            s.setFloatUniform("radius", r); s.setFloatUniform("edge", edge); s.setFloatUniform("bend", bend); s.setFloatUniform("dp", d.density)
            tint.first.let { s.setFloatUniform("top", it.red, it.green, it.blue, it.alpha) }; tint.second.let { s.setFloatUniform("low", it.red, it.green, it.blue, it.alpha) }; s.setFloatUniform("shine", if (look.light) 1.25f else 1f)
            paint.shader = s
            d.drawContext.canvas.nativeCanvas.drawRect(0f, 0f, d.size.width, d.size.height, paint)
        }

        private fun flat(d: DrawScope, b: Backdrop?, at: Offset, r: Float, look: Look, tint: Pair<Color, Color>): Unit = with(d) {
            val c = CornerRadius(r)
            val sh = b?.shader
            if (sh != null) {
                val n = drawContext.canvas.nativeCanvas
                n.save(); n.translate(b.at.x - at.x, b.at.y - at.y)
                paint.shader = sh; paint.isFilterBitmap = true
                n.drawRoundRect(at.x - b.at.x, at.y - b.at.y, at.x - b.at.x + size.width, at.y - b.at.y + size.height, r, r, paint)
                n.restore()
                drawRoundRect(Brush.verticalGradient(listOf(tint.first, tint.second)), cornerRadius = c)
            } else drawRoundRect(Brush.verticalGradient(listOf(look.sheet.first, look.sheet.second)), cornerRadius = c)
            rim(d, r)
        }

        fun draw(d: DrawScope, b: Backdrop?, at: Offset, r: Float, edge: Float, bend: Float, tint: Pair<Color, Color>?) {
            val look = Worlds.look; val t = tint ?: look.glass
            b?.image // redraw when there's a new little picture
            if (Build.VERSION.SDK_INT >= 33 && b?.shader != null && !simple.value && d.drawContext.canvas.nativeCanvas.isHardwareAccelerated && !broken && runCatching { bent(d, b, at, r, edge, bend, look, t) }.onFailure { broken = true }.isSuccess) return
            flat(d, b, at, r, look, t)
        }
    }

    /** The light on the edge of the simple glass. */
    internal fun rim(d: DrawScope, r: Float): Unit = with(d) {
        val w = 1.2.dp.toPx()
        drawRoundRect(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.60f), 0.35f to Color.White.copy(alpha = 0.18f), 1f to Color.White.copy(alpha = 0.30f)),
            Offset(w / 2, w / 2), Size(size.width - w, size.height - w), CornerRadius(maxOf(0f, r - w / 2)), style = Stroke(w))
    }

    /** Paints [w] small and soft: [px] pixels wide, blurred by [soft] of them. */
    internal fun small(w: World, hour: Int, t: Float, px: Int, soft: Int, size: IntSize): Bitmap {
        val h = (px * size.height / size.width.coerceAtLeast(1)).coerceIn(1, px * 4)
        val b = Bitmap.createBitmap(px, h, Bitmap.Config.ARGB_8888)
        CanvasDrawScope().draw(Density(px / 412f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(b.asImageBitmap()), Size(px.toFloat(), h.toFloat())) { Scenery.draw(this, w, hour, t) }
        val a = IntArray(px * h); b.getPixels(a, 0, px, 0, 0, px, h); b.recycle()
        return soften(a, px, h, soft)
    }

    /** Two passes of a box blur, in place. */
    internal fun soften(a: IntArray, w: Int, h: Int, r: Int): Bitmap {
        if (r > 0) repeat(2) { val tmp = IntArray(a.size); blur(a, tmp, w, h, r); blur(tmp, a, h, w, r) }
        return Bitmap.createBitmap(a, w, h, Bitmap.Config.ARGB_8888)
    }
    /** Along the rows, writing the result turned a quarter, so the second time it does the columns. */
    private fun blur(from: IntArray, to: IntArray, w: Int, h: Int, r: Int) {
        val n = 2 * r + 1
        for (y in 0 until h) {
            var cr = 0; var cg = 0; var cb = 0; val row = y * w
            for (i in -r..r) { val c = from[row + i.coerceIn(0, w - 1)]; cr += c shr 16 and 255; cg += c shr 8 and 255; cb += c and 255 }
            for (x in 0 until w) {
                to[x * h + y] = (255 shl 24) or (cr / n shl 16) or (cg / n shl 8) or (cb / n)
                val o = from[row + maxOf(0, x - r)]; val i = from[row + minOf(w - 1, x + r + 1)]
                cr += (i shr 16 and 255) - (o shr 16 and 255); cg += (i shr 8 and 255) - (o shr 8 and 255); cb += (i and 255) - (o and 255)
            }
        }
    }
}

/** A glass panel. [r]: how round; [bend]: how thick the glass is. [tint]: instead of the world's own. */
fun Modifier.glass(r: Dp = 28.dp, bend: Dp = 26.dp, shadow: Dp = 10.dp, tint: Pair<Color, Color>? = null): Modifier = composed {
    val back = LocalBackdrop.current
    val lens = remember { Glass.Lens() }
    var at by remember { mutableStateOf(Offset.Zero) }
    val dark = if (Worlds.look.light) Color(0xFF16324D) else Color.Black
    (if (shadow > 0.dp) Modifier.shadow(shadow, RoundedCornerShape(r), clip = false, ambientColor = dark.copy(alpha = 0.5f), spotColor = dark.copy(alpha = 0.5f)) else Modifier)
        .onGloballyPositioned { at = it.positionInWindow() }
        .drawBehind {
            val round = minOf(r.toPx(), size.minDimension / 2)
            lens.draw(this, back, at, round, minOf(bend.toPx() * 0.95f, size.minDimension / 2), bend.toPx() * 1.5f, tint)
        }
}

/** The world, soft and quiet, over whatever is underneath. */
fun Modifier.quiet(): Modifier = composed {
    val back = LocalBackdrop.current; val paint = remember { Paint().apply { isFilterBitmap = true } }
    drawBehind {
        back?.image; val sh = back?.shader
        if (sh != null) { paint.shader = sh; drawContext.canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint) } else drawRect(Nova.Sheet)
        drawRect(Worlds.look.veil)
    }
}

/** The world behind everything, and the little picture of it for the glass. [calm]: soft and quiet, behind a page you read. */
@Composable
fun WorldBackground(calm: Boolean, room: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val back = remember { Backdrop() }
    val w = Worlds.now; val hour = Worlds.hour
    var size by remember { mutableStateOf(IntSize.Zero) }
    val time = remember { mutableFloatStateOf(6f) }
    val simple by Glass.simple
    val still = remember(simple) { simple || motionOff(ctx) || Glass.saving(ctx) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); Worlds.tick() } }
    // The scenery moves slowly, so it needs only a few pictures a second. Behind a page you read, it stands still.
    LaunchedEffect(w, calm, still) { if (!still && !calm && w != World.Home) while (true) { val a = System.nanoTime(); delay(if (w == World.Liquid) 60 else 120); while (Typing.slow) delay(300); androidx.compose.runtime.withFrameNanos { }; time.floatValue += ((System.nanoTime() - a) / 1e9f).coerceAtMost(0.15f) } }
    val px = if (w == World.Liquid) 116 else 64
    remember(w, hour, size) { if (size != IntSize.Zero && w != World.Home) back.set(Glass.small(w, hour, time.floatValue, px, if (w == World.Liquid) 1 else 2, size), size.width); 0 }
    LaunchedEffect(w, hour, size, calm, still) {
        if (size == IntSize.Zero || still || calm || w == World.Home) return@LaunchedEffect
        while (true) { delay(if (w == World.Liquid) 125 else 500); while (Typing.slow) delay(300); val b = withContext(Dispatchers.Default) { Glass.small(w, hour, time.floatValue, px, if (w == World.Liquid) 1 else 2, size) }; back.set(b, size.width) }
    }
    CompositionLocalProvider(LocalBackdrop provides back) {
        Box(modifier.fillMaxSize().onSizeChanged { size = it }.onGloballyPositioned { back.at = it.positionInWindow() }) {
            if (w == World.Home) com.avenor.nova.RoomBehind(back, size, show = !calm)
            if (calm) Box(Modifier.fillMaxSize().quiet())
            else if (w != World.Home && size != IntSize.Zero) {
                // Painted at half size on a layer of its own and blown up: a quarter of the work, and when only Nova moves it isn't painted at all.
                val d = androidx.compose.ui.platform.LocalDensity.current
                Canvas(
                    Modifier.wrapContentSize(androidx.compose.ui.Alignment.TopStart, unbounded = true).requiredSize(with(d) { ((size.width + 1) / 2).toDp() }, with(d) { ((size.height + 1) / 2).toDp() })
                        .graphicsLayer { scaleX = 2f; scaleY = 2f; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f); compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen },
                ) { Scenery.draw(this, w, hour, time.floatValue) }
            }
            content()
        }
    }
}
