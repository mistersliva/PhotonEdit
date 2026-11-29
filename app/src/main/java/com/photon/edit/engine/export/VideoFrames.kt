package com.photon.edit.engine.export

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.opengl.GLES20
import android.os.Build
import android.os.Handler
import android.view.Surface
import com.photon.edit.engine.gl.VideoTex
import com.photon.edit.engine.gl.genOes

/** Последовательное точное чтение кадров для экспорта. Все методы — в GL-потоке экспорта. */
class VideoFrames(ctx: Context, uri: String, private val startMs: Long, callbackHandler: Handler) {
    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val texId = genOes()
    private val st = SurfaceTexture(texId)
    private val surface = Surface(st)
    private val lock = Object()
    private var frameAvailable = false
    private val matrix = FloatArray(16)
    private val info = MediaCodec.BufferInfo()
    private var inputDone = false
    private var outputDone = false
    private var held = -1
    private var heldPts = 0L
    private var hasFrame = false
    private val w: Int
    private val h: Int

    init {
        extractor.setDataSource(ctx, Uri.parse(uri), null)
        val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
            ?: error("В файле нет видео")
        extractor.selectTrack(track)
        val fmt = extractor.getTrackFormat(track)
        val rot = if (fmt.containsKey(MediaFormat.KEY_ROTATION)) fmt.getInteger(MediaFormat.KEY_ROTATION) else 0
        val fw = fmt.getInteger(MediaFormat.KEY_WIDTH)
        val fh = fmt.getInteger(MediaFormat.KEY_HEIGHT)
        w = if (rot % 180 != 0) fh else fw
        h = if (rot % 180 != 0) fw else fh
        if (Build.VERSION.SDK_INT >= 31 && fmt.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
            val tr = fmt.getInteger(MediaFormat.KEY_COLOR_TRANSFER)
            if (tr == MediaFormat.COLOR_TRANSFER_HLG || tr == MediaFormat.COLOR_TRANSFER_ST2084)
                fmt.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }
        st.setOnFrameAvailableListener({ synchronized(lock) { frameAvailable = true; lock.notifyAll() } }, callbackHandler)
        codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, surface, null, 0)
        codec.start()
        extractor.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
    }

    /** Продвигает декодер до последнего кадра с pts <= ms. */
    fun advanceTo(ms: Long) {
        val target = ms * 1000 + 2000
        var guard = 0
        while (true) {
            if (held >= 0) {
                if (heldPts <= target || !hasFrame) {
                    show(held)
                    held = -1
                    continue
                } else return
            }
            if (outputDone) return
            feed()
            val o = codec.dequeueOutputBuffer(info, 4000)
            if (o >= 0) {
                guard = 0
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                if (info.size > 0) {
                    // Кадры до начала обрезки пропускаем без показа.
                    if (info.presentationTimeUs < startMs * 1000 - 60_000) codec.releaseOutputBuffer(o, false)
                    else { held = o; heldPts = info.presentationTimeUs }
                } else codec.releaseOutputBuffer(o, false)
            } else if (++guard > 1500) error("Декодер не отвечает")
        }
    }

    private fun feed() {
        while (!inputDone) {
            val i = codec.dequeueInputBuffer(0)
            if (i < 0) return
            val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
            if (n < 0) {
                codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                inputDone = true
            } else {
                codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                extractor.advance()
            }
        }
    }

    private fun show(index: Int) {
        synchronized(lock) { frameAvailable = false }
        codec.releaseOutputBuffer(index, true)
        synchronized(lock) {
            val until = System.currentTimeMillis() + 2500
            while (!frameAvailable && System.currentTimeMillis() < until) lock.wait(100)
        }
        st.updateTexImage()
        st.getTransformMatrix(matrix)
        hasFrame = true
    }

    fun tex(): VideoTex? = if (hasFrame) VideoTex(texId, matrix, w, h) else null

    fun release() {
        runCatching { codec.stop() }
        codec.release()
        extractor.release()
        surface.release()
        st.release()
        GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
    }
}
