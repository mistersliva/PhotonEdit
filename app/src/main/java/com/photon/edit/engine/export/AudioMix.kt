package com.photon.edit.engine.export

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import com.photon.edit.engine.gainAt
import com.photon.edit.model.LayerKind
import com.photon.edit.model.Project
import com.photon.edit.model.SpeedMap
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import kotlin.math.max
import kotlin.math.min

const val OUT_RATE = 44100

/** Декодирует отрезок аудио в 44.1 кГц стерео с учётом скорости (без изменения тона). */
class AudioReader(ctx: Context, uri: String, private val startMs: Long, private val endMs: Long, speed: Float) {
    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var inDone = false
    private var done = false
    private var rate: Int
    private var ch: Int
    private var isFloat = false
    private var sonic: SonicAudioProcessor? = null
    private val speedK = speed
    private var out = ShortArray(1 shl 15)
    private var outPos = 0
    private var outLen = 0

    init {
        extractor.setDataSource(ctx, Uri.parse(uri), null)
        val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
            ?: error("Нет аудио")
        extractor.selectTrack(track)
        val f = extractor.getTrackFormat(track)
        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        codec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(f, null, null, 0)
        codec.start()
        extractor.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
    }

    private fun setupSonic() {
        sonic = SonicAudioProcessor().apply {
            setSpeed(speedK)
            setOutputSampleRateHz(OUT_RATE)
            configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
            flush(AudioProcessor.StreamMetadata.DEFAULT)
        }
    }

    private fun push(b: ByteBuffer) {
        val s = b.order(ByteOrder.nativeOrder()).asShortBuffer()
        val need = outLen + s.remaining()
        if (outPos > 0 && need > out.size) { System.arraycopy(out, outPos, out, 0, outLen - outPos); outLen -= outPos; outPos = 0 }
        if (outLen + s.remaining() > out.size) out = out.copyOf(max(out.size * 2, outLen + s.remaining()))
        val n = s.remaining()
        s.get(out, outLen, n)
        outLen += n
    }

    private fun pump() {
        // Подаём столько, сколько декодер готов взять, и ждём только выход — так он работает конвейером.
        while (!inDone) {
            val i = codec.dequeueInputBuffer(0)
            if (i < 0) break
            val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
            if (n < 0 || extractor.sampleTime > endMs * 1000 + 200_000) {
                codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true
            } else { codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0); extractor.advance() }
        }
        val o = codec.dequeueOutputBuffer(info, 2000)
        if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            val f = codec.outputFormat
            rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
        } else if (o >= 0) {
            if (info.size > 0) {
                if (sonic == null) setupSonic()
                val b = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                b.position(info.offset); b.limit(info.offset + info.size)
                val bytes = if (isFloat) 4 else 2
                val frames = info.size / bytes / ch
                val skip = ((startMs * 1000 - info.presentationTimeUs) * rate / 1_000_000L).coerceIn(0, frames.toLong()).toInt()
                val keep = ((endMs * 1000 - info.presentationTimeUs) * rate / 1_000_000L).coerceIn(0, frames.toLong()).toInt()
                if (keep > skip) {
                    val st = ByteBuffer.allocateDirect((keep - skip) * 4).order(ByteOrder.nativeOrder())
                    val base = info.offset
                    for (f in skip until keep) {
                        for (c in 0..1) {
                            val idx = base + (f * ch + min(c, ch - 1)) * bytes
                            st.putShort(if (isFloat) (b.getFloat(idx).coerceIn(-1f, 1f) * 32767).toInt().toShort() else b.getShort(idx))
                        }
                    }
                    st.flip()
                    val sn = sonic!!
                    if (sn.isActive) {
                        while (st.hasRemaining()) { sn.queueInput(st); drain(sn) }
                    } else push(st)
                }
            }
            codec.releaseOutputBuffer(o, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                sonic?.takeIf { it.isActive }?.let { it.queueEndOfStream(); drain(it) }
                done = true
            }
        }
    }

    private fun drain(s: SonicAudioProcessor) {
        while (true) {
            val b = s.output
            if (!b.hasRemaining()) return
            push(b)
            b.position(b.limit())
        }
    }

    /** Добавляет сэмплы в mix (стерео), начиная с кадра off. */
    fun mixInto(mix: FloatArray, off: Int, frames: Int, g0: Float, g1: Float) {
        var guard = 0
        while (outLen - outPos < frames * 2 && !done && guard++ < 3000) pump()
        val n = min(frames, (outLen - outPos) / 2)
        for (i in 0 until n) {
            val g = g0 + (g1 - g0) * i / frames
            mix[(off + i) * 2] += out[outPos++] * g
            mix[(off + i) * 2 + 1] += out[outPos++] * g
        }
        if (outPos == outLen) { outPos = 0; outLen = 0 }
    }

    /** Следующий стерео-кадр в dst[0..1]; false — данных больше нет. */
    fun next(dst: FloatArray): Boolean {
        var guard = 0
        while (outLen - outPos < 2 && !done && guard++ < 3000) pump()
        if (outLen - outPos < 2) return false
        dst[0] = out[outPos++].toFloat(); dst[1] = out[outPos++].toFloat()
        if (outPos == outLen) { outPos = 0; outLen = 0 }
        return true
    }

    /** Разогреть декодер заранее, чтобы вступить без паузы. */
    fun prime() {
        var guard = 0
        while (outLen - outPos < 4096 && !done && guard++ < 200) pump()
    }

    fun release() {
        runCatching { codec.stop() }
        codec.release(); extractor.release()
    }
}

/** Закодированный AAC во временном файле. */
class EncodedAudio(val format: MediaFormat, val file: File, val samples: List<Sample>) {
    class Sample(val offset: Long, val size: Int, val ptsUs: Long)
}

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

class AudioMix(private val ctx: Context, private val p: Project, private val totalMs: Long) {
    /** null — звука нет. */
    fun encode(progress: (Float) -> Unit, cancelled: () -> Boolean): EncodedAudio? {
        val session = MixSession(ctx, p, 0)
        if (session.silent) return null
        val total = totalMs * OUT_RATE / 1000
        val mix = FloatArray(2048)
        try {
            return AacWriter(ctx).write(total) { b, frames ->
                if (cancelled()) throw InterruptedException()
                session.mix(mix, frames)
                for (i in 0 until frames * 2) b.putShort((MixSession.limit(mix[i]) * 32767).toInt().toShort())
                progress((session.pos.toFloat() / total).coerceAtMost(1f))
            }
        } finally { session.release() }
    }
}

/** Пишет PCM 44.1 стерео в AAC во временный файл. */
class AacWriter(private val ctx: Context) {
    fun write(total: Long, fill: (ByteBuffer, Int) -> Unit): EncodedAudio? {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, OUT_RATE, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        enc.start()
        val file = File.createTempFile("mix", ".aac", ctx.cacheDir)
        val raf = RandomAccessFile(file, "rw")
        val samples = ArrayList<EncodedAudio.Sample>()
        var outFormat: MediaFormat? = null
        val info = MediaCodec.BufferInfo()
        val chunk = 1024
        var pos = 0L
        var eos = false
        try {
            while (true) {
                if (!eos) {
                    val i = enc.dequeueInputBuffer(0)
                    if (i >= 0) {
                        if (pos >= total) {
                            enc.queueInputBuffer(i, 0, 0, pos * 1_000_000 / OUT_RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eos = true
                        } else {
                            val b = enc.getInputBuffer(i)!!.order(ByteOrder.nativeOrder())
                            b.clear()
                            fill(b, chunk)
                            enc.queueInputBuffer(i, 0, chunk * 4, pos * 1_000_000 / OUT_RATE, 0)
                            pos += chunk
                        }
                    }
                }
                val o = enc.dequeueOutputBuffer(info, 2000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) outFormat = enc.outputFormat
                else if (o >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val b = enc.getOutputBuffer(o)!!
                        val bytes = ByteArray(info.size)
                        b.position(info.offset); b.get(bytes)
                        samples += EncodedAudio.Sample(raf.filePointer, info.size, max(0, info.presentationTimeUs))
                        raf.write(bytes)
                    }
                    enc.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } catch (e: Throwable) {
            file.delete()
            throw e
        } finally {
            runCatching { enc.stop() }
            enc.release()
            raf.close()
        }
        return outFormat?.let { EncodedAudio(it, file, samples) }
    }
}
