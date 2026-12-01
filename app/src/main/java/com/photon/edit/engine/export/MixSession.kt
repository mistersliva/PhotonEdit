package com.photon.edit.engine.export

import android.content.Context
import com.photon.edit.engine.gainAt
import com.photon.edit.model.LayerKind
import com.photon.edit.model.Project
import com.photon.edit.model.SpeedMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import kotlin.math.max
import kotlin.math.min

const val OUT_RATE = 44100

/** Отрезок звука на ленте. */
class AudioSeg(val uri: String, val start: Long, val end: Long, val trimStart: Long, val trimEnd: Long, val speed: Float, val map: SpeedMap?, val gain: (Long) -> Float)

fun Project.audioSegs(): List<AudioSeg> {
    val out = ArrayList<AudioSeg>()
    spans.filter { it.clip.audible }.forEach { s ->
        val c = s.clip
        out += AudioSeg(c.media.uri, s.start, s.end, c.trimStart, c.trimEnd, c.speed, c.map.takeIf { c.curve.size > 1 }) { s.gainAt(it) }
    }
    layers.filter { it.kind == LayerKind.MEDIA && it.audible }.forEach { l -> out += AudioSeg(l.media!!.uri, l.start, l.end, l.trimStart, l.trimEnd, l.speed, null) { l.volume } }
    audio.filter { it.volume > 0f }.forEach { a -> out += AudioSeg(a.uri, a.start, a.end, a.trimStart, a.trimEnd, a.speed, null) { a.gainAt(it) } }
    return out.filter { it.start < duration }
}

/**
 * Единый сведённый поток 44.1 кГц стерео, начиная с fromMs.
 * Его пишет и превью (AudioTrack), и экспорт (AAC), поэтому склейки звучат без пауз и одинаково.
 */
class MixSession(private val ctx: Context, project: Project, fromMs: Long, private val background: ExecutorService? = null) {
    private class Live(val seg: AudioSeg) {
        var future: Future<AudioReader?>? = null
        var reader: AudioReader? = null
        var failed = false
        var srcFrame = 0L          // сколько кадров исходника уже прочитано (для кривой скорости)
        var srcBase = 0.0
        val a = FloatArray(2)
        val b = FloatArray(2)
        var started = false
    }

    private val segs = project.audioSegs().filter { it.end > fromMs }.map { Live(it) }
    val silent get() = segs.isEmpty()

    /** Следующий кадр, который вернёт mix(). */
    var pos = fromMs * OUT_RATE / 1000
        private set

    private fun open(l: Live, at: Long): AudioReader? = try {
        val s = l.seg
        val off = max(0L, at - s.start)
        if (s.map != null) {
            l.srcBase = s.map.toSource(off.toDouble())
            AudioReader(ctx, s.uri, s.trimStart + l.srcBase.toLong(), s.trimEnd, 1f)
        } else AudioReader(ctx, s.uri, s.trimStart + (off * s.speed).toLong(), s.trimEnd, s.speed)
    } catch (e: Exception) { null }

    fun mix(buf: FloatArray, frames: Int) {
        buf.fill(0f, 0, frames * 2)
        val fromMs = pos * 1000 / OUT_RATE
        for (l in segs) {
            val s = l.seg
            val sf = s.start * OUT_RATE / 1000
            val ef = s.end * OUT_RATE / 1000
            if (pos >= ef) { close(l); continue }
            if (l.failed) continue
            if (pos + frames <= sf) {
                // Открываем заранее в фоне — к моменту вступления декодер уже тёплый.
                if (background != null && l.future == null && sf - pos < OUT_RATE * 3L / 2) l.future = background.submit<AudioReader?> { open(l, s.start)?.also { it.prime() } }
                continue
            }
            if (l.reader == null) {
                l.reader = l.future?.let { f -> runCatching { f.get() }.getOrNull() } ?: open(l, max(fromMs, s.start))
                if (l.reader == null) { l.failed = true; continue }
            }
            val off = max(0L, sf - pos).toInt()
            val n = min(frames.toLong(), ef - pos).toInt() - off
            if (n <= 0) continue
            // Громкость на краях блока, внутри — плавно: без ступенек на затуханиях.
            val g0 = s.gain((fromMs + off * 1000L / OUT_RATE).coerceIn(s.start, s.end - 1))
            val g1 = s.gain((fromMs + (off + n) * 1000L / OUT_RATE).coerceIn(s.start, s.end - 1))
            if (s.map == null) l.reader!!.mixInto(buf, off, n, g0, g1) else varispeed(l, buf, off, n, g0, g1)
        }
        pos += frames
    }

    /** Кривая скорости: тон плывёт вместе со скоростью, как на плёнке, зато без щелчков. */
    private fun varispeed(l: Live, buf: FloatArray, off: Int, n: Int, g0: Float, g1: Float) {
        val r = l.reader!!
        val map = l.seg.map!!
        val k = OUT_RATE / 1000.0
        if (!l.started) { l.started = true; r.next(l.a); r.next(l.b); l.srcFrame = 0 }
        val w0 = (map.toSource((pos + off) / k - l.seg.start) - l.srcBase) * k
        val w1 = (map.toSource((pos + off + n) / k - l.seg.start) - l.srcBase) * k
        for (i in 0 until n) {
            val want = w0 + (w1 - w0) * i / n
            var alive = true
            while (want >= l.srcFrame + 1 && alive) {
                l.a[0] = l.b[0]; l.a[1] = l.b[1]
                alive = r.next(l.b)
                l.srcFrame++
            }
            if (!alive) return
            val f = (want - l.srcFrame).toFloat().coerceIn(0f, 1f)
            val g = g0 + (g1 - g0) * i / n
            buf[(off + i) * 2] += (l.a[0] + (l.b[0] - l.a[0]) * f) * g
            buf[(off + i) * 2 + 1] += (l.a[1] + (l.b[1] - l.a[1]) * f) * g
        }
    }

    private fun close(l: Live) {
        l.reader?.release(); l.reader = null
        l.future?.let { f -> l.future = null; if (!l.started) runCatching { f.get()?.release() } }
        l.failed = true
    }

    fun release() = segs.forEach { l ->
        val r = l.reader
        l.reader = null
        r?.release()
        l.future?.let { f -> if (r == null) runCatching { f.get()?.release() } }
    }

    companion object {
        /** Мягкий лимитер, чтобы сумма дорожек не хрипела. */
        fun limit(v: Float): Float {
            val x = v / 32768f
            return if (x > .9f) .9f + .1f * kotlin.math.tanh((x - .9f) / .1f) else if (x < -.9f) -.9f + .1f * kotlin.math.tanh((x + .9f) / .1f) else x
        }
    }
}
