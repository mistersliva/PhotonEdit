package com.photon.edit.engine.export

import android.content.Context
import com.photon.edit.ff.Ff
import org.bytedeco.ffmpeg.avfilter.AVFilterContext
import org.bytedeco.ffmpeg.avfilter.AVFilterGraph
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.avcodec.AVPacket
import org.bytedeco.ffmpeg.global.avcodec.*
import org.bytedeco.ffmpeg.global.avfilter.*
import org.bytedeco.ffmpeg.global.avformat.*
import org.bytedeco.ffmpeg.global.avutil.*
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.Pointer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Декодирует отрезок аудио в 44.1 кГц стерео с учётом скорости (без изменения тона). */
class AudioReader(@Suppress("UNUSED_PARAMETER") ctx: Context, uri: String, startMs: Long, endMs: Long, speed: Float) {
    private val fmt: AVFormatContext = Ff.open(uri)
    private val st = Ff.stream(fmt, AVMEDIA_TYPE_AUDIO) ?: run { avformat_close_input(fmt); error("Нет аудио") }
    private val dec = Ff.decoder(st, 1)
    private val pkt: AVPacket = av_packet_alloc()
    private val frame: AVFrame = av_frame_alloc()
    private val got: AVFrame = av_frame_alloc()
    private val graph: AVFilterGraph = avfilter_graph_alloc()
    private val src: AVFilterContext
    private val sink: AVFilterContext
    private val base = if (st.start_time() == AV_NOPTS_VALUE) 0L else st.start_time()
    private val tb = st.time_base().num().toDouble() / st.time_base().den()
    private val endSec = endMs / 1000.0
    private var flushed = false
    private var done = false
    private var out = ShortArray(1 shl 15)
    private var outPos = 0
    private var outLen = 0

    init {
        val lay = BytePointer(128L)
        if (dec.ch_layout().order() == AV_CHANNEL_ORDER_UNSPEC) av_channel_layout_default(dec.ch_layout(), dec.ch_layout().nb_channels())
        av_channel_layout_describe(dec.ch_layout(), lay, 128L)
        val args = "time_base=${st.time_base().num()}/${st.time_base().den()}:sample_rate=${dec.sample_rate()}:sample_fmt=${av_get_sample_fmt_name(dec.sample_fmt()).string}:channel_layout=${lay.string}"
        src = AVFilterContext(null)
        sink = AVFilterContext(null)
        check(avfilter_graph_create_filter(src, avfilter_get_by_name("abuffer"), "in", args, null as Pointer?, graph) >= 0) { "abuffer" }
        check(avfilter_graph_create_filter(sink, avfilter_get_by_name("abuffersink"), "out", null, null as Pointer?, graph) >= 0) { "abuffersink" }
        val off = base * tb
        val chain = buildString {
            append("atrim=start=%.6f:end=%.6f,asetpts=PTS-STARTPTS".format(Locale.US, off + startMs / 1000.0, off + endSec))
            var k = speed.toDouble()
            // Один atempo ускоряет до 100×, но замедляет только вдвое — для большего ставим цепочку.
            while (k < .5) { append(",atempo=0.5"); k /= .5 }
            if (kotlin.math.abs(k - 1) > .0005) append(",atempo=%.5f".format(Locale.US, k))
            append(",aresample=$OUT_RATE,aformat=sample_fmts=s16:channel_layouts=stereo")
        }
        val outputs = avfilter_inout_alloc()
        val inputs = avfilter_inout_alloc()
        outputs.name(av_strdup(BytePointer("in"))); outputs.filter_ctx(src); outputs.pad_idx(0); outputs.next(null)
        inputs.name(av_strdup(BytePointer("out"))); inputs.filter_ctx(sink); inputs.pad_idx(0); inputs.next(null)
        check(avfilter_graph_parse_ptr(graph, chain, inputs, outputs, null as Pointer?) >= 0) { "фильтр звука" }
        check(avfilter_graph_config(graph, null as Pointer?) >= 0) { "граф звука" }
        if (startMs > 0) av_seek_frame(fmt, st.index(), base + ((startMs / 1000.0 - .1).coerceAtLeast(0.0) / tb).toLong(), AVSEEK_FLAG_BACKWARD)
    }

    private fun feed(f: AVFrame?) { av_buffersrc_add_frame_flags(src, f, AV_BUFFERSRC_FLAG_KEEP_REF) }

    private fun pump() {
        // Сначала забираем готовое из фильтров.
        while (true) {
            val r = av_buffersink_get_frame(sink, got)
            if (r < 0) { if (r == AVERROR_EOF) done = true; break }
            val n = got.nb_samples() * 2
            val sb = got.data(0).capacity(n * 2L).asByteBuffer().order(ByteOrder.nativeOrder()).asShortBuffer()
            if (outPos > 0 && outLen + n > out.size) { System.arraycopy(out, outPos, out, 0, outLen - outPos); outLen -= outPos; outPos = 0 }
            if (outLen + n > out.size) out = out.copyOf(max(out.size * 2, outLen + n))
            sb.get(out, outLen, n)
            outLen += n
            av_frame_unref(got)
        }
        if (done || flushed) { if (flushed && outLen == outPos) done = true; return }
        val r = av_read_frame(fmt, pkt)
        if (r < 0) { finish(); return }
        if (pkt.stream_index() == st.index()) {
            val past = pkt.pts() != AV_NOPTS_VALUE && (pkt.pts() - base) * tb > endSec + .3
            if (past) { av_packet_unref(pkt); finish(); return }
            avcodec_send_packet(dec, pkt)
            while (avcodec_receive_frame(dec, frame) == 0) { frame.pts(frame.best_effort_timestamp()); feed(frame); av_frame_unref(frame) }
        }
        av_packet_unref(pkt)
    }

    private fun finish() {
        avcodec_send_packet(dec, null as AVPacket?)
        while (avcodec_receive_frame(dec, frame) == 0) { frame.pts(frame.best_effort_timestamp()); feed(frame); av_frame_unref(frame) }
        feed(null)
        flushed = true
    }

    /** Добавляет сэмплы в mix (стерео), начиная с кадра off. */
    fun mixInto(mix: FloatArray, off: Int, frames: Int, g0: Float, g1: Float) {
        var guard = 0
        while (outLen - outPos < frames * 2 && !done && guard++ < 20000) pump()
        val n = min(frames, (outLen - outPos) / 2)
        for (i in 0 until n) {
            val g = g0 + (g1 - g0) * i / frames
            mix[(off + i) * 2] += out[outPos++] * g
            mix[(off + i) * 2 + 1] += out[outPos++] * g
        }
        if (outPos == outLen) { outPos = 0; outLen = 0 }
    }

    fun next(dst: FloatArray): Boolean {
        var guard = 0
        while (outLen - outPos < 2 && !done && guard++ < 20000) pump()
        if (outLen - outPos < 2) return false
        dst[0] = out[outPos++].toFloat(); dst[1] = out[outPos++].toFloat()
        if (outPos == outLen) { outPos = 0; outLen = 0 }
        return true
    }

    fun prime() {
        var guard = 0
        while (outLen - outPos < 4096 && !done && guard++ < 400) pump()
    }

    fun release() {
        avfilter_graph_free(graph)
        av_frame_free(frame); av_frame_free(got)
        av_packet_free(pkt)
        avcodec_free_context(dec)
        avformat_close_input(fmt)
    }
}
