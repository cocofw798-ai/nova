package com.avenor.nova

import android.accessibilityservice.AccessibilityService
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import com.avenor.nova.ui.Pal
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Home screen widget: her particle mind in her current mood, her level, and tap-to-talk. */
class NovaWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = render(ctx, mgr, ids)

    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == ACTION_TALK) talk(ctx) else super.onReceive(ctx, intent)
    }

    companion object {
        const val ACTION_TALK = "com.avenor.nova.TALK"

        /** Opens Nova listening: her small window if she's on, otherwise the app. */
        fun talk(ctx: Context) {
            val svc = AgentService.instance
            if (svc != null && !Agent.running.value) {
                MiniPanel.show(svc)
            } else {
                runCatching {
                    ctx.startActivity(Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_LISTEN, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }

        /** Redraws every Nova widget (after a task, a rating or a mood change). */
        fun update(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx) ?: return
            val ids = runCatching { mgr.getAppWidgetIds(ComponentName(ctx, NovaWidget::class.java)) }.getOrNull() ?: return
            if (ids.isNotEmpty()) render(ctx, mgr, ids)
        }

        private fun render(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
            runCatching {
                Diary.init(ctx)
                val feeling = Diary.feeling()
                val focus = Focus.isOn(ctx)
                val v = RemoteViews(ctx.packageName, R.layout.widget_nova)
                v.setImageViewBitmap(R.id.mind, mindBitmap(360, System.currentTimeMillis()))
                v.setTextViewText(R.id.mood, if (focus) "focus mode 🔒" else "feeling ${feeling.word}")
                v.setTextViewText(R.id.level, "LV ${Diary.level}" + if (Diary.streak.intValue > 1) "  ·  🔥${Diary.streak.intValue}" else "")
                val tap = PendingIntent.getBroadcast(ctx, 11, Intent(ctx, NovaWidget::class.java).setAction(ACTION_TALK),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                v.setOnClickPendingIntent(R.id.root, tap)
                mgr.updateAppWidget(ids, v)
            }.onFailure { ActivityLog.log("warn", "Widget: ${it.message}") }
        }

        /**
         * Her particle mind drawn with plain Android graphics (widgets can't run Compose):
         * a glowing core and a sphere of coloured points, tinted by her mood.
         */
        fun mindBitmap(size: Int, seed: Long): Bitmap {
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val cx = size / 2f; val cy = size / 2f; val r = size * 0.36f
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            // Soft glow behind
            p.shader = RadialGradient(cx, cy, r * 1.35f, intArrayOf(Pal.at(0.2f).copy(alpha = 0.55f).toArgb(),
                Pal.at(0.45f).copy(alpha = 0.18f).toArgb(), 0), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r * 1.35f, p)
            p.shader = null
            // Sphere of points (fibonacci sphere), slowly turned by time
            val n = 520
            val turn = (seed / 60_000.0 % 360) * PI / 180
            val tilt = 0.35
            val pts = ArrayList<FloatArray>(n)
            for (i in 0 until n) {
                val y = 1 - 2.0 * (i + 0.5) / n
                val rad = sqrt(1 - y * y)
                val th = i * PI * (3 - sqrt(5.0)) + turn
                val x = cos(th) * rad; val z = sin(th) * rad
                val y2 = y * cos(tilt) - z * sin(tilt); val z2 = y * sin(tilt) + z * cos(tilt)
                pts.add(floatArrayOf(x.toFloat(), y2.toFloat(), z2.toFloat(), (acos(y) / PI).toFloat()))
            }
            pts.sortBy { it[2] }
            for (q in pts) {
                val depth = (q[2] + 1f) / 2f
                val col = Pal.at(q[3] * 0.8f + 0.05f)
                p.color = col.copy(alpha = 0.18f + 0.82f * depth).toArgb()
                c.drawCircle(cx + q[0] * r, cy + q[1] * r, size * (0.0035f + 0.0065f * depth), p)
            }
            // Bright core
            p.maskFilter = BlurMaskFilter(size * 0.05f, BlurMaskFilter.Blur.NORMAL)
            p.color = Pal.at(0.1f).copy(alpha = 0.9f).toArgb()
            c.drawCircle(cx, cy, r * 0.22f, p)
            p.maskFilter = null
            p.color = android.graphics.Color.argb(235, 255, 246, 252)
            c.drawCircle(cx, cy, r * 0.09f, p)
            return bmp
        }
    }
}

/** Quick settings tile: swipe down, tap "Nova", talk. */
class NovaTile : TileService() {
    override fun onStartListening() {
        qsTile?.let {
            it.state = if (AgentService.instance != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= 29) it.subtitle = "Lv ${Diary.level} · ${Diary.feeling().word}"
            it.updateTile()
        }
    }

    override fun onClick() {
        val svc = AgentService.instance
        if (svc != null) {
            if (Build.VERSION.SDK_INT >= 31) svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            android.os.Handler(mainLooper).postDelayed({ NovaWidget.talk(this) }, 350)
        } else {
            val i = Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_LISTEN, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 12, i, PendingIntent.FLAG_IMMUTABLE))
            } else @Suppress("DEPRECATION") startActivityAndCollapse(i)
        }
    }
}
