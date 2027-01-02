package com.avenor.nova

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import androidx.compose.runtime.mutableStateOf
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Her music box. She makes up a little tune for every day, the same one all day, and a slower, lower version of it at night.
 * The notes are worked out on the phone; there's no sound file and nothing comes from the internet.
 * It only makes a sound when you tap it. When she winds it up herself, you only see the notes.
 */
object MusicBox {
    /** [at] and [beats] in beats; [midi]: 69 is an A of 440 Hz; [loud] 0..1. */
    data class Note(val at: Double, val midi: Int, val loud: Double)
    data class Tune(val name: String, val notes: List<Note>, val beat: Double, val beats: Int)
    enum class Did { Plays, Stopped, Quiet, Muted, Busy }

    const val RATE = 22050
    private val FIRST = listOf("Sleepy", "Tiny", "Midnight", "Golden", "Quiet", "Floating", "Little", "Velvet", "Blinking", "Faraway", "Soft")
    private val LAST = listOf("Comet", "Pixel", "Lantern", "Snowflake", "Moth", "Planet", "Teacup", "Firefly", "Cloud", "Star", "Puddle", "Moon", "Button")
    /** Steps of the scale each bar is built on: home, and back home at the end. */
    private val WAYS = listOf(listOf(0, 5, 3, 4), listOf(0, 3, 0, 4), listOf(0, 2, 3, 4), listOf(5, 3, 0, 4), listOf(0, 4, 5, 3))
    private val MAJOR = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private fun tone(step: Int) = MAJOR[Math.floorMod(step, 7)] + 12 * Math.floorDiv(step, 7)

    fun today(hour: Int, day: Long = System.currentTimeMillis().let { (it + java.util.TimeZone.getDefault().getOffset(it)) / 86_400_000L }): Tune {
        val r = kotlin.random.Random(day * 131 + 17); val night = hour >= 21 || hour < 6
        // Day by day through both lists: a name only comes back after months.
        val name = FIRST[Math.floorMod(day, FIRST.size.toLong()).toInt()] + " " + LAST[Math.floorMod(day, LAST.size.toLong()).toInt()]
        val root = 72 + r.nextInt(6) - if (night) 5 else 0
        val way = WAYS[r.nextInt(WAYS.size)]
        // Three beats in a bar. A line of four bars; the second half of it can end at home.
        var step = 4
        fun line(chords: List<Int>, home: Boolean): List<Note> = chords.flatMapIndexed { b, c ->
            val l = ArrayList<Note>()
            if (home && b == 3) { l.add(Note(b * 3.0, root, 1.0)); step = 4 } else {
                step = listOf(c, c + 2, c + 4, c + 7, c - 3).filter { it in 0..9 }.minByOrNull { abs(it - step) * 2 + r.nextInt(4) } ?: 4
                l.add(Note(b * 3.0, root + tone(step), 1.0))
                val way1 = if (step > 6) -1 else if (step < 2) 1 else if (r.nextBoolean()) 1 else -1
                when (r.nextInt(4)) {
                    0 -> l.add(Note(b * 3 + 2.0, root + tone(step + way1), .8))
                    1 -> { l.add(Note(b * 3 + 1.0, root + tone(step + way1), .75)); l.add(Note(b * 3 + 2.0, root + tone(step + way1 * 2), .85)) }
                    2 -> { l.add(Note(b * 3 + 1.0, root + tone(step + way1), .75)); l.add(Note(b * 3 + 1.5, root + tone(step + way1 * 2), .7)); l.add(Note(b * 3 + 2.0, root + tone(step + way1), .85)) }
                    else -> l.add(Note(b * 3 + 1.0, root + tone(step + way1 * 2), .8))
                }
            }
            l
        }
        val a = line(way, false); val end = line(way.take(2) + listOf(4, 0), true); val b = line(way.reversed(), false)
        fun List<Note>.from(bar: Int) = map { it.copy(at = it.at + bar * 3) }
        val song = a + end.from(4) + b.from(8) + end.from(12)
        // Soft and low below it: a chord, one note at a time.
        val under = (way + way.take(2) + listOf(4, 0) + way.reversed() + way.take(2) + listOf(4, 0)).flatMapIndexed { i, c ->
            listOf(0, 2, 4).mapIndexed { k, up -> Note(i * 3.0 + k, root - 12 + tone(c + up), if (k == 0) .42 else .26) }
        }
        return Tune(name, (song + under).sortedBy { it.at }, if (night) 0.40 else 0.31, 48)
    }

    /** The sound itself: every note is a little metal tooth that's plucked and rings out. */
    fun sound(t: Tune): ShortArray {
        val out = FloatArray(((t.beats * t.beat + 1.8) * RATE).toInt())
        for (n in t.notes) {
            val from = (n.at * t.beat * RATE).toInt(); val f = 440.0 * 2.0.pow((n.midi - 69) / 12.0); val w = 2 * PI * f / RATE
            val len = min((1.7 * RATE).toInt(), out.size - from); var body = n.loud; var ting = n.loud * .30
            val fade = Math.exp(-3.4 / RATE); val quick = Math.exp(-16.0 / RATE)
            for (i in 0 until len) {
                val soft = min(1.0, i / 60.0) * min(1.0, (len - i) / 400.0) // no clicks
                out[from + i] += (soft * (body * sin(w * i) + ting * sin(w * 3.98 * i))).toFloat(); body *= fade; ting *= quick
            }
        }
        val top = out.maxOf { abs(it) }.coerceAtLeast(1e-6f)
        return ShortArray(out.size) { (out[it] / top * 0.34f * 32767).toInt().toShort() }
    }

    /** You hear it. */
    val plays = mutableStateOf(false)
    /** She wound it up for herself: only the notes, no sound. */
    val hums = mutableStateOf(false)
    @Volatile private var turn = 0
    private var asked = 0L

    /** You tapped it. With the phone on silent she asks first: a second tap means yes. */
    @Synchronized
    fun tap(c: Context, hour: Int, music: Boolean? = null): Did {
        if (plays.value) { stop(); return Did.Stopped }
        val am = c.getSystemService(AudioManager::class.java) ?: return Did.Busy
        if (am.mode != AudioManager.MODE_NORMAL || (music ?: am.isMusicActive)) return Did.Busy
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) return Did.Muted
        val now = SystemClock.elapsedRealtime()
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL && (asked == 0L || now - asked > 20_000)) { asked = now; return Did.Quiet }
        asked = 0L
        val looks = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        // A call, a video, an alarm: whoever wants to be heard goes first.
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(looks).setOnAudioFocusChangeListener { if (it < 0) stop() }.build()
        if (am.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return Did.Busy
        val mine = ++turn; plays.value = true
        Thread({
            runCatching { ring(today(hour), looks, mine) }
            runCatching { am.abandonAudioFocusRequest(focus) }
            if (turn == mine) plays.value = false
        }, "music box").start()
        return Did.Plays
    }

    fun stop() { turn++; plays.value = false }

    private fun ring(t: Tune, looks: AudioAttributes, mine: Int) {
        val s = sound(t); if (turn != mine) return
        val size = maxOf(AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), 8192)
        val track = AudioTrack(looks, AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(), size, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE)
        try {
            track.play(); var i = 0
            while (i < s.size && turn == mine) { val n = track.write(s, i, min(2048, s.size - i)); if (n <= 0) break; i += n }
            if (turn == mine) { track.stop(); Thread.sleep(size * 1000L / 2 / RATE) } // lets the last bit ring out
            else { for (v in 4 downTo 0) { track.setVolume(v / 5f); Thread.sleep(16) }; track.pause(); track.flush() }
        } finally { track.release() }
    }

    /** What she says when you tapped it. */
    fun says(d: Did, hour: Int): String = when (d) {
        Did.Plays -> today(hour).name.let { listOf("This one's called “$it”. I made it up today.", "Shh, listen. “$it”.", "“$it”. Tomorrow there's a new one.").random() }
        Did.Stopped -> "Okay, lid closed."
        Did.Quiet -> "Shh, your phone's on silent. Tap it again if I may play it out loud."
        Did.Muted -> "I'm playing, but your media volume is all the way down."
        Did.Busy -> "Something else is playing already. I'll wait my turn."
    }
}
