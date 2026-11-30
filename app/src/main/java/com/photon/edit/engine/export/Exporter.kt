package com.photon.edit.engine.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import com.photon.edit.data.MediaTools
import com.photon.edit.engine.gl.Compositor
import com.photon.edit.engine.gl.Egl
import com.photon.edit.engine.gl.FrameSource
import com.photon.edit.engine.gl.TextRenderer
import com.photon.edit.engine.gl.VideoTex
import com.photon.edit.engine.plan
import com.photon.edit.model.MediaKind
import com.photon.edit.model.Project
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

enum class Quality(val label: String, val factor: Float) { SMALL("Компактное", .6f), NORMAL("Обычное", 1f), HIGH("Высокое", 1.7f) }

data class ExportSettings(val shortSide: Int = 1080, val fps: Int = 30, val quality: Quality = Quality.NORMAL, val hevc: Boolean = false) {
    fun bitrate(p: Project): Int {
        val (w, h) = p.canvas(shortSide)
        val k = if (hevc) .062f else .105f
        return (w.toLong() * h * fps * k * quality.factor).toLong().coerceIn(1_000_000, 90_000_000).toInt()
    }

    fun estimateBytes(p: Project): Long = (bitrate(p) + 192_000L) / 8 * p.duration / 1000

    companion object {
        val hevcSupported by lazy {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { c -> c.isEncoder && c.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, true) } }
        }
    }
}

/** Рендер проекта в MP4. Блокирующий, вызывать в фоновом потоке. */
class Exporter(private val ctx: Context, private val p: Project, private val s: ExportSettings) {
    @Volatile var cancelled = false

    fun run(progress: (Float, String) -> Unit): Uri {
        val file = File(ctx.cacheDir, "export_${System.currentTimeMillis()}.mp4")
        var audio: EncodedAudio? = null
        try {
            progress(0f, "Свожу звук")
            audio = AudioMix(ctx, p, p.duration).encode({ progress(it * .08f, "Свожу звук") }) { cancelled }
            renderVideo(file, audio) { progress(.08f + it * .91f, "Собираю кадры") }
            progress(.995f, "Сохраняю в галерею")
            return publish(file).also { progress(1f, "Готово") }
        } finally {
            audio?.file?.delete()
            file.delete()
        }
    }

    private fun renderVideo(file: File, audio: EncodedAudio?, progress: (Float) -> Unit) {
        val (w, h) = p.canvas(s.shortSide)
        val mime = if (s.hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val fmt = MediaFormat.createVideoFormat(mime, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, s.bitrate(p))
            setInteger(MediaFormat.KEY_FRAME_RATE, s.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }
        val enc = MediaCodec.createEncoderByType(mime)
        val callbacks = HandlerThread("export-frames").apply { start() }
        val handler = Handler(callbacks.looper)
        var egl: Egl? = null
        var muxer: MediaMuxer? = null
        var started = false
        val decoders = HashMap<String, VideoFrames>()
        val images = HashMap<String, Bitmap?>()
        try {
            try {
                enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            } catch (e: Exception) {
                throw IllegalStateException("Устройство не умеет кодировать $w×$h. Выберите разрешение ниже.", e)
            }
            val input = enc.createInputSurface()
            enc.start()
            egl = Egl()
            val win = egl.createWindow(input) ?: error("Не удалось создать поверхность кодека")
            egl.makeCurrent(win)
            val comp = Compositor(TextRenderer(ctx), fine = true)
            muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val mux = muxer
            var vTrack = -1
            var aTrack = -1
            var aIdx = 0
            val raf = audio?.let { RandomAccessFile(it.file, "r") }
            val info = MediaCodec.BufferInfo()

            fun writeAudio(until: Long) {
                audio ?: return
                while (aIdx < audio.samples.size && audio.samples[aIdx].ptsUs <= until) {
                    val a = audio.samples[aIdx++]
                    val bytes = ByteArray(a.size)
                    raf!!.seek(a.offset); raf.readFully(bytes)
                    mux.writeSampleData(aTrack, ByteBuffer.wrap(bytes), MediaCodec.BufferInfo().apply { set(0, a.size, a.ptsUs, MediaCodec.BUFFER_FLAG_KEY_FRAME) })
                }
            }

            fun drain(end: Boolean) {
                while (true) {
                    val o = enc.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                    if (o == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!end) return else if (cancelled) throw InterruptedException() }
                    else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        vTrack = mux.addTrack(enc.outputFormat)
                        if (audio != null) aTrack = mux.addTrack(audio.format)
                        mux.start()
                        started = true
                    } else if (o >= 0) {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            writeAudio(info.presentationTimeUs)
                            mux.writeSampleData(vTrack, enc.getOutputBuffer(o)!!, info)
                        }
                        enc.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { writeAudio(Long.MAX_VALUE); return }
                    }
                }
            }

            val source = object : FrameSource {
                override fun video(itemId: String): VideoTex? = decoders[itemId]?.tex()
                override fun image(uri: String): Bitmap? = images.getOrPut(uri) { MediaTools.loadBitmap(ctx, uri, 2560) }
            }
            val frames = (p.duration * s.fps / 1000).toInt().coerceAtLeast(1)
            for (n in 0 until frames) {
                if (cancelled) throw InterruptedException()
                val t = n * 1000L / s.fps
                val plan = p.plan(t)
                val live = HashSet<String>()
                fun need(id: String, uri: String, start: Long, src: Long) {
                    live += id
                    decoders.getOrPut(id) { VideoFrames(ctx, uri, start, handler) }.advanceTo(src)
                }
                listOfNotNull(plan.a, plan.b).forEach { m ->
                    val c = m.span.clip
                    if (c.media.kind == MediaKind.VIDEO) need(c.id, c.media.uri, c.trimStart, m.sourceMs)
                }
                plan.layers.forEach { l -> if (l.layer.isVideo) need(l.layer.id, l.layer.media!!.uri, l.layer.trimStart, l.sourceMs) }
                decoders.keys.filter { it !in live }.forEach { decoders.remove(it)?.release() }

                val tex = comp.render(p, plan, source, w, h)
                if (tex != null) comp.present(tex, w, h)
                egl.setTime(win, n * 1_000_000_000L / s.fps)
                egl.swap(win)
                drain(false)
                progress((n + 1f) / frames)
            }
            enc.signalEndOfInputStream()
            drain(true)
            raf?.close()
            mux.stop()
            started = false
            comp.release()
            egl.makeCurrent(null)
            egl.destroy(win)
        } finally {
            decoders.values.forEach { runCatching { it.release() } }
            runCatching { enc.stop() }
            enc.release()
            if (started) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { egl?.release() }
            callbacks.quitSafely()
        }
    }

    private fun publish(file: File): Uri {
        val cr = ctx.contentResolver
        val name = "Photon_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".mp4"
        val v = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Photon")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v) ?: error("Галерея недоступна")
        try {
            cr.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o, 1 shl 16) } }
            cr.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            cr.delete(uri, null, null)
            throw e
        }
        return uri
    }
}
