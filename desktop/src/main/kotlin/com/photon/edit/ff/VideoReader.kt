package com.photon.edit.ff

import android.net.Uri
import org.bytedeco.ffmpeg.avcodec.AVCodecContext
import org.bytedeco.ffmpeg.avcodec.AVPacket
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avformat.AVStream
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.avformat.AVInputFormat
import org.bytedeco.ffmpeg.global.avcodec.*
import org.bytedeco.ffmpeg.global.avformat.*
import org.bytedeco.ffmpeg.global.avutil.*
import org.bytedeco.ffmpeg.global.swscale.*
import org.bytedeco.ffmpeg.swscale.SwsContext
import org.bytedeco.ffmpeg.swscale.SwsFilter
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.DoublePointer
import org.bytedeco.javacpp.IntPointer
import org.bytedeco.javacpp.PointerPointer
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

object Ff {
    init { av_log_set_level(AV_LOG_ERROR) }

    fun open(uri: String): AVFormatContext {
        val path = Uri.parse(uri).file().path
        val f = AVFormatContext(null)
        val p = BytePointer(path, Charsets.UTF_8)
        if (avformat_open_input(f, p, null as AVInputFormat?, null as AVDictionary?) < 0) throw IOException("Не открывается: $path")
        if (avformat_find_stream_info(f, null as PointerPointer<*>?) < 0) { avformat_close_input(f); throw IOException("Не читается: $path") }
        return f
    }

    fun stream(f: AVFormatContext, type: Int): AVStream? {
        val i = av_find_best_stream(f, type, -1, -1, null as PointerPointer<*>?, 0)
        if (i < 0) return null
        val s = f.streams(i)
        // Обложка альбома в музыке — не видео.
        return if (type == AVMEDIA_TYPE_VIDEO && s.disposition() and AV_DISPOSITION_ATTACHED_PIC != 0) null else s
    }

    fun decoder(s: AVStream, threads: Int): AVCodecContext {
        val codec = avcodec_find_decoder(s.codecpar().codec_id()) ?: throw IOException("Нет декодера")
        val c = avcodec_alloc_context3(codec)
        avcodec_parameters_to_context(c, s.codecpar())
        c.thread_count(threads)
        if (avcodec_open2(c, codec, null as AVDictionary?) < 0) throw IOException("Декодер не открылся")
        return c
    }

    fun rotation(s: AVStream): Int {
        val par = s.codecpar()
        for (i in 0 until par.nb_coded_side_data()) {
            val sd = par.coded_side_data().position(i.toLong())
            if (sd.type() == AV_PKT_DATA_DISPLAYMATRIX) {
                val deg = -av_display_rotation_get(IntPointer(sd.data()))
                par.coded_side_data().position(0)
                return if (deg.isNaN()) 0 else (((deg / 90).roundToInt() * 90) % 360 + 360) % 360
            }
        }
        return 0
    }

    fun durationMs(f: AVFormatContext): Long = if (f.duration() > 0) f.duration() / 1000 else 0
}

/** Последовательный декодер видео с точной перемоткой. Один поток. */
class VideoReader(uri: String, threads: Int = 0) : AutoCloseable {
    private val fmt = Ff.open(uri)
    private val st = Ff.stream(fmt, AVMEDIA_TYPE_VIDEO) ?: run { avformat_close_input(fmt); throw IOException("Нет видео") }
    private val ctx = Ff.decoder(st, threads)
    private val pkt: AVPacket = av_packet_alloc()
    private var cur: AVFrame = av_frame_alloc()
    private var next: AVFrame = av_frame_alloc()
    private var hasCur = false
    private var hasNext = false
    private var eof = false
    private var drained = false
    private var curMs = 0.0
    private var nextMs = 0.0
    private var sws: SwsContext? = null
    private val tb = st.time_base().num() * 1000.0 / st.time_base().den()
    private val base = if (st.start_time() == AV_NOPTS_VALUE) 0L else st.start_time()

    val rotation = Ff.rotation(st)
    val width: Int = ctx.width().let { w -> val sar = st.sample_aspect_ratio(); if (sar.num() > 0 && sar.den() > 0) max(2, w * sar.num() / sar.den()) else w }
    val height: Int = ctx.height()
    val durationMs: Long = if (st.duration() > 0) (st.duration() * tb).toLong() else Ff.durationMs(fmt)
    val fps: Double = st.avg_frame_rate().let { if (it.num() > 0 && it.den() > 0) it.num().toDouble() / it.den() else 30.0 }

    /** Время показанного кадра, мс. */
    val shownMs get() = curMs

    private fun decode(dst: AVFrame): Boolean {
        while (true) {
            val r = avcodec_receive_frame(ctx, dst)
            if (r == 0) return true
            if (r == AVERROR_EOF) { drained = true; return false }
            if (eof) return false
            val n = av_read_frame(fmt, pkt)
            if (n < 0) {
                eof = true
                avcodec_send_packet(ctx, null as AVPacket?)
                // После конца дочитываем кадры, которые ещё в декодере.
                val q = avcodec_receive_frame(ctx, dst)
                if (q == 0) { eof = false; pending = true; return true }
                return false
            }
            if (pkt.stream_index() == st.index()) avcodec_send_packet(ctx, pkt)
            av_packet_unref(pkt)
        }
    }

    private var pending = false

    private fun ms(f: AVFrame): Double = f.best_effort_timestamp().let { if (it == AV_NOPTS_VALUE) nextMs + 1000 / fps else (it - base) * tb }

    private fun seek(msWant: Double) {
        av_seek_frame(fmt, st.index(), base + (msWant / tb).toLong(), AVSEEK_FLAG_BACKWARD)
        avcodec_flush_buffers(ctx)
        hasCur = false; hasNext = false; eof = false; drained = false; pending = false
    }

    private fun fetch() {
        if (hasNext || drained) return
        if (decode(next)) { nextMs = ms(next); hasNext = true } else drained = true
    }

    /** Встать на кадр, видимый в момент t. true — кадр сменился. */
    fun frameAt(t: Double): Boolean {
        if (hasCur && t >= curMs - .5 && (hasNext && t < nextMs - .5 || !hasNext && drained)) return false
        if (!hasCur || t < curMs - .5 || t > curMs + 1500) {
            val far = hasCur && t > curMs + 1500
            if (!hasCur || t < curMs - .5 || far) if (hasCur || t > 0) seek(max(0.0, t))
        }
        var changed = false
        while (true) {
            fetch()
            if (!hasNext) break
            if (hasCur && nextMs > t + .5) break
            val x = cur; cur = next; next = x
            curMs = nextMs
            hasCur = true; hasNext = false
            changed = true
            if (nextMs > t + .5) break
        }
        return changed
    }

    /** Быстро: ближайший опорный кадр не позже t. */
    fun keyframeAt(t: Double): Boolean {
        seek(max(0.0, t))
        fetch()
        if (!hasNext) return false
        val x = cur; cur = next; next = x
        curMs = nextMs; hasCur = true; hasNext = false
        return true
    }

    val ready get() = hasCur

    fun rgba(dst: ByteBuffer, w: Int, h: Int) {
        val f = cur
        sws = sws_getCachedContext(sws, f.width(), f.height(), f.format(), w, h, AV_PIX_FMT_RGBA, SWS_BILINEAR, null as SwsFilter?, null as SwsFilter?, null as DoublePointer?)
        val cs = when (f.colorspace()) { AVCOL_SPC_BT709 -> SWS_CS_ITU709; AVCOL_SPC_BT2020_NCL, AVCOL_SPC_BT2020_CL -> SWS_CS_BT2020; AVCOL_SPC_UNSPECIFIED -> if (f.height() >= 720) SWS_CS_ITU709 else SWS_CS_ITU601; else -> SWS_CS_ITU601 }
        sws_setColorspaceDetails(sws, sws_getCoefficients(cs), if (f.color_range() == AVCOL_RANGE_JPEG) 1 else 0, sws_getCoefficients(SWS_CS_DEFAULT), 1, 0, 1 shl 16, 1 shl 16)
        dst.clear()
        val p = PointerPointer<BytePointer>(4).put(0, BytePointer(dst))
        val l = IntPointer(w * 4, 0, 0, 0)
        sws_scale(sws, f.data(), f.linesize(), 0, f.height(), p, l)
        p.close(); l.close()
    }

    /** Размер для показа: не больше maxSide по длинной стороне. */
    fun fit(maxSide: Int): Pair<Int, Int> {
        val k = minOf(1.0, maxSide.toDouble() / max(width, height))
        return max(2, (width * k).roundToInt() / 2 * 2) to max(2, (height * k).roundToInt() / 2 * 2)
    }

    override fun close() {
        sws?.let { sws_freeContext(it) }
        av_frame_free(cur); av_frame_free(next)
        av_packet_free(pkt)
        avcodec_free_context(ctx)
        avformat_close_input(fmt)
    }
}
