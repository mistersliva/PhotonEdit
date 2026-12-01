package com.photon.edit.ff

import org.bytedeco.ffmpeg.avcodec.AVCodecContext
import org.bytedeco.ffmpeg.avcodec.AVPacket
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avformat.AVIOContext
import org.bytedeco.ffmpeg.avformat.AVStream
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.global.avcodec.*
import org.bytedeco.ffmpeg.global.avformat.*
import org.bytedeco.ffmpeg.global.avutil.*
import org.bytedeco.ffmpeg.global.swscale.*
import org.bytedeco.ffmpeg.swscale.SwsContext
import org.bytedeco.ffmpeg.swscale.SwsFilter
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.DoublePointer
import org.bytedeco.javacpp.FloatPointer
import org.bytedeco.javacpp.IntPointer
import org.bytedeco.javacpp.PointerPointer
import java.io.File
import java.nio.ByteBuffer

/** MP4: H.264/HEVC + AAC 44.1 стерео. Кадры RGBA сверху вниз. */
class Encoder(out: File, private val w: Int, private val h: Int, fps: Int, bitrate: Int, hevc: Boolean, audio: Boolean, crf: Int? = null) : AutoCloseable {
    private val fmt = AVFormatContext(null)
    private val vc: AVCodecContext
    private val vs: AVStream
    private var ac: AVCodecContext? = null
    private var asx: AVStream? = null
    private val vf: AVFrame = av_frame_alloc()
    private val af: AVFrame = av_frame_alloc()
    private val pkt: AVPacket = av_packet_alloc()
    private var sws: SwsContext? = null
    private var n = 0L
    private var apts = 0L
    private var header = false
    private val path = BytePointer(out.path, Charsets.UTF_8)
    private val abuf = FloatArray(2048)
    private var afill = 0

    init {
        ok(avformat_alloc_output_context2(fmt, null, BytePointer("mp4"), path), "формат")
        val codec = avcodec_find_encoder_by_name(if (hevc) "libx265" else "libx264") ?: error("Нет кодировщика видео")
        vc = avcodec_alloc_context3(codec)
        vc.width(w); vc.height(h); vc.pix_fmt(AV_PIX_FMT_YUV420P)
        vc.time_base().num(1).den(fps)
        vc.framerate().num(fps).den(1)
        vc.gop_size(fps * 2)
        vc.max_b_frames(2)
        vc.color_primaries(AVCOL_PRI_BT709); vc.color_trc(AVCOL_TRC_BT709); vc.colorspace(AVCOL_SPC_BT709); vc.color_range(AVCOL_RANGE_MPEG)
        if (hevc) vc.codec_tag('h'.code or ('v'.code shl 8) or ('c'.code shl 16) or ('1'.code shl 24))
        val opt = AVDictionary(null)
        av_dict_set(opt, "preset", "fast", 0)
        if (hevc) av_dict_set(opt, "x265-params", "log-level=none", 0)
        if (crf != null) av_dict_set(opt, "crf", crf.toString(), 0) else { vc.bit_rate(bitrate.toLong()); vc.rc_max_rate(bitrate * 2L); vc.rc_buffer_size(bitrate * 2) }
        vc.flags(vc.flags() or AV_CODEC_FLAG_GLOBAL_HEADER)
        ok(avcodec_open2(vc, codec, opt), "Кодировщик не принял ${w}×$h. Выберите разрешение ниже.")
        vs = avformat_new_stream(fmt, null)
        avcodec_parameters_from_context(vs.codecpar(), vc)
        vs.time_base(vc.time_base())
        vf.format(AV_PIX_FMT_YUV420P); vf.width(w); vf.height(h)
        vf.colorspace(AVCOL_SPC_BT709); vf.color_range(AVCOL_RANGE_MPEG); vf.color_primaries(AVCOL_PRI_BT709); vf.color_trc(AVCOL_TRC_BT709)
        ok(av_frame_get_buffer(vf, 0), "кадр")
        if (audio) {
            val aac = avcodec_find_encoder(AV_CODEC_ID_AAC)
            val c = avcodec_alloc_context3(aac)
            c.sample_rate(44100); c.sample_fmt(AV_SAMPLE_FMT_FLTP); c.bit_rate(192_000)
            av_channel_layout_default(c.ch_layout(), 2)
            c.time_base().num(1).den(44100)
            c.flags(c.flags() or AV_CODEC_FLAG_GLOBAL_HEADER)
            ok(avcodec_open2(c, aac, null as AVDictionary?), "AAC")
            val s = avformat_new_stream(fmt, null)
            avcodec_parameters_from_context(s.codecpar(), c)
            s.time_base(c.time_base())
            af.format(AV_SAMPLE_FMT_FLTP); af.nb_samples(1024); af.sample_rate(44100)
            av_channel_layout_default(af.ch_layout(), 2)
            ok(av_frame_get_buffer(af, 0), "звук")
            ac = c; asx = s
        }
        val io = AVIOContext(null)
        ok(avio_open(io, path, AVIO_FLAG_WRITE), "Не удалось создать файл")
        fmt.pb(io)
        val mo = AVDictionary(null)
        av_dict_set(mo, "movflags", "+faststart", 0)
        ok(avformat_write_header(fmt, mo), "заголовок")
        header = true
    }

    private fun ok(r: Int, what: String) { if (r < 0) throw IllegalStateException(what) }

    private fun drain(c: AVCodecContext, s: AVStream) {
        while (avcodec_receive_packet(c, pkt) == 0) {
            av_packet_rescale_ts(pkt, c.time_base(), s.time_base())
            pkt.stream_index(s.index())
            ok(av_interleaved_write_frame(fmt, pkt), "Не удалось записать файл. Проверьте место на диске.")
        }
    }

    fun video(rgba: ByteBuffer) {
        av_frame_make_writable(vf)
        sws = sws_getCachedContext(sws, w, h, AV_PIX_FMT_RGBA, w, h, AV_PIX_FMT_YUV420P, SWS_BILINEAR or SWS_ACCURATE_RND, null as SwsFilter?, null as SwsFilter?, null as DoublePointer?)
        sws_setColorspaceDetails(sws, sws_getCoefficients(SWS_CS_DEFAULT), 1, sws_getCoefficients(SWS_CS_ITU709), 0, 0, 1 shl 16, 1 shl 16)
        rgba.clear()
        val p = PointerPointer<BytePointer>(4).put(0, BytePointer(rgba))
        val l = IntPointer(w * 4, 0, 0, 0)
        sws_scale(sws, p, l, 0, h, vf.data(), vf.linesize())
        p.close(); l.close()
        vf.pts(n++)
        ok(avcodec_send_frame(vc, vf), "видео")
        drain(vc, vs)
    }

    /** Стерео, −1..1. */
    fun audio(pcm: FloatArray, frames: Int) {
        for (i in 0 until frames * 2) {
            abuf[afill++] = pcm[i]
            if (afill == 2048) flushAudio(1024)
        }
    }

    private fun flushAudio(frames: Int) {
        val c = ac ?: return
        av_frame_make_writable(af)
        val l = FloatPointer(af.data(0)); val r = FloatPointer(af.data(1))
        for (i in 0 until 1024) { l.put(i.toLong(), if (i < frames) abuf[i * 2] else 0f); r.put(i.toLong(), if (i < frames) abuf[i * 2 + 1] else 0f) }
        af.pts(apts); apts += 1024
        afill = 0
        ok(avcodec_send_frame(c, af), "звук")
        drain(c, asx!!)
    }

    fun finish() {
        if (afill > 0) flushAudio(afill / 2)
        avcodec_send_frame(vc, null as AVFrame?); drain(vc, vs)
        ac?.let { avcodec_send_frame(it, null as AVFrame?); drain(it, asx!!) }
        ok(av_write_trailer(fmt), "Не удалось дописать файл")
        header = false
    }

    override fun close() {
        sws?.let { sws_freeContext(it) }
        av_frame_free(vf); av_frame_free(af); av_packet_free(pkt)
        avcodec_free_context(vc); ac?.let { avcodec_free_context(it) }
        fmt.pb()?.let { if (!it.isNull) avio_closep(it) }
        avformat_free_context(fmt)
    }
}
