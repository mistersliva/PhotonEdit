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
