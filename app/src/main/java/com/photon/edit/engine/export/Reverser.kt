package com.photon.edit.engine.export

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import com.photon.edit.engine.gl.Compositor
import com.photon.edit.engine.gl.Egl
import com.photon.edit.engine.gl.FrameSource
import com.photon.edit.engine.gl.TextRenderer
import com.photon.edit.engine.gl.VideoTex
import com.photon.edit.engine.plan
import com.photon.edit.model.Clip
import com.photon.edit.model.Media
import com.photon.edit.model.MediaKind
import com.photon.edit.model.Project
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Реверс: отрезок перекодируется так, что каждый кадр ключевой, после чего
 * кадры просто записываются в файл в обратном порядке. Звук разворачивается по сэмплам.
 */
class Reverser(private val ctx: Context) {
    @Volatile var cancelled = false

    fun run(m: Media, from: Long, to: Long, out: File, progress: (Float) -> Unit): Media {
        val (w, h) = size(m)
        val fps = fps(m)
        val frames = ((to - from) * fps / 1000).toInt().coerceAtLeast(2)
        val raw = File.createTempFile("rev", ".h264", ctx.cacheDir)
        var audio: EncodedAudio? = null
        var muxer: MediaMuxer? = null
        try {
            val offsets = ArrayList<Long>()
            val sizes = ArrayList<Int>()
            val fmt = encode(m, from, w, h, fps, frames, raw, offsets, sizes) { progress(it * .85f) }
            if (m.hasAudio) audio = runCatching { reverseAudio(m.uri, from, to) { progress(.85f + it * .1f) } }.getOrElse { if (it is InterruptedException) throw it else null }

            val mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux
            val vt = mux.addTrack(fmt)
            val at = audio?.let { mux.addTrack(it.format) } ?: -1
            mux.start()
            val info = MediaCodec.BufferInfo()
            RandomAccessFile(raw, "r").use { r ->
                val a = audio?.let { RandomAccessFile(it.file, "r") }
                var ai = 0
                fun audioUpTo(us: Long) {
                    audio ?: return
                    while (ai < audio.samples.size && audio.samples[ai].ptsUs <= us) {
                        val s = audio.samples[ai++]
                        val b = ByteArray(s.size)
                        a!!.seek(s.offset); a.readFully(b)
                        info.set(0, s.size, s.ptsUs, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                        mux.writeSampleData(at, ByteBuffer.wrap(b), info)
                    }
                }
                val n = offsets.size
                for (i in 0 until n) {
                    if (cancelled) throw InterruptedException()
                    val pts = i * 1_000_000L / fps
                    audioUpTo(pts)
                    val k = n - 1 - i
                    val b = ByteArray(sizes[k])
                    r.seek(offsets[k]); r.readFully(b)
                    info.set(0, b.size, pts, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    mux.writeSampleData(vt, ByteBuffer.wrap(b), info)
                }
                audioUpTo(Long.MAX_VALUE)
                a?.close()
            }
            mux.stop()
            progress(1f)
            return Media(Uri.fromFile(out).toString(), MediaKind.VIDEO, offsets.size * 1000L / fps, w, h, audio != null)
        } catch (e: Throwable) {
            out.delete()
            throw e
        } finally {
            runCatching { muxer?.release() }
            raw.delete()
            audio?.file?.delete()
        }
    }

    private fun size(m: Media): Pair<Int, Int> {
        val k = min(1f, 1080f / min(m.width, m.height).coerceAtLeast(1))
        return ((m.width * k).toInt() / 2 * 2).coerceAtLeast(16) to ((m.height * k).toInt() / 2 * 2).coerceAtLeast(16)
    }

    private fun fps(m: Media): Int {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(ctx, Uri.parse(m.uri), null)
            val f = (0 until ex.trackCount).map { ex.getTrackFormat(it) }.first { it.getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
            (if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) f.getInteger(MediaFormat.KEY_FRAME_RATE) else 30).coerceIn(24, 60)
        } catch (e: Exception) { 30 } finally { ex.release() }
    }

    private fun encode(m: Media, from: Long, w: Int, h: Int, fps: Int, frames: Int, raw: File, offsets: MutableList<Long>, sizes: MutableList<Int>, progress: (Float) -> Unit): MediaFormat {
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, (w.toLong() * h * fps * .3f).toLong().coerceIn(4_000_000, 60_000_000).toInt())
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 0)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val cb = HandlerThread("rev-frames").apply { start() }
        var egl: Egl? = null
        var dec: VideoFrames? = null
        var outFmt: MediaFormat? = null
        val file = RandomAccessFile(raw, "rw")
        val info = MediaCodec.BufferInfo()
        val sync = Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }
        fun drain(end: Boolean) {
            var idle = 0
            while (true) {
                val o = enc.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                if (o == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!end || ++idle > 500) return }
                else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) outFmt = enc.outputFormat
                else if (o >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        if (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME == 0) error("Кодек этого устройства не поддерживает реверс")
                        val b = ByteArray(info.size)
                        enc.getOutputBuffer(o)!!.apply { position(info.offset); get(b) }
                        offsets += file.filePointer; sizes += b.size
                        file.write(b)
                    }
                    enc.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
        try {
            enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val input = enc.createInputSurface()
            enc.start()
            egl = Egl()
            val win = egl.createWindow(input) ?: error("Нет поверхности кодека")
            egl.makeCurrent(win)
            val comp = Compositor(TextRenderer(ctx))
            val d = VideoFrames(ctx, m.uri, from, Handler(cb.looper))
            dec = d
            val project = Project(clips = listOf(Clip(id = "r", media = m, trimEnd = m.durationMs, fill = true)))
            val plan = project.plan(0)
            val src = object : FrameSource {
                override fun video(itemId: String): VideoTex? = d.tex()
                override fun image(uri: String): Bitmap? = null
            }
            for (n in 0 until frames) {
                if (cancelled) throw InterruptedException()
                d.advanceTo(from + n * 1000L / fps)
                comp.render(project, plan, src, w, h)?.let { comp.present(it, w, h) }
                enc.setParameters(sync)
                egl.setTime(win, n * 1_000_000_000L / fps)
                egl.swap(win)
                drain(false)
                progress((n + 1f) / frames)
            }
            enc.signalEndOfInputStream()
            drain(true)
            comp.release()
            egl.makeCurrent(null)
            egl.destroy(win)
            return outFmt ?: error("Кодек не ответил")
        } finally {
            runCatching { dec?.release() }
            runCatching { enc.stop() }
            enc.release()
            runCatching { egl?.release() }
            cb.quitSafely()
            file.close()
        }
    }

    private fun reverseAudio(uri: String, from: Long, to: Long, progress: (Float) -> Unit): EncodedAudio? {
        val pcm = File.createTempFile("rev", ".pcm", ctx.cacheDir)
        val total = (to - from) * OUT_RATE / 1000
        try {
            val reader = AudioReader(ctx, uri, from, to, 1f)
            var n = 0L
            try {
                pcm.outputStream().buffered(1 shl 16).use { o ->
                    val f = FloatArray(2)
                    val b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                    while (n < total && reader.next(f)) {
                        if (n % 8192 == 0L && cancelled) throw InterruptedException()
                        b.clear(); b.putShort(f[0].toInt().toShort()); b.putShort(f[1].toInt().toShort())
                        o.write(b.array())
                        n++
                    }
                }
            } finally { reader.release() }
            if (n == 0L) return null
            RandomAccessFile(pcm, "r").use { r ->
                var left = n
                return AacWriter(ctx).write(n) { out, frames ->
                    if (cancelled) throw InterruptedException()
                    val take = min(left, frames.toLong()).toInt()
                    val buf = ByteArray(take * 4)
                    if (take > 0) { r.seek((left - take) * 4); r.readFully(buf) }
                    for (i in take - 1 downTo 0) {
                        // PCM в файле little-endian; у Android порядок тот же.
                        out.put(buf, i * 4, 4)
                    }
                    repeat(frames - take) { out.putInt(0) }
                    left -= take
                    progress(1f - left.toFloat() / n)
                }
            }
        } finally { pcm.delete() }
    }
}
