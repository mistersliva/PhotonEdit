package com.photon.edit.engine.export

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.photon.edit.data.MediaTools
import com.photon.edit.engine.PreviewEngine
import com.photon.edit.engine.gl.Compositor
import com.photon.edit.engine.gl.FrameSource
import com.photon.edit.engine.gl.GlContext
import com.photon.edit.engine.gl.TextRenderer
import com.photon.edit.engine.gl.VideoTex
import com.photon.edit.engine.gl.genTexture
import com.photon.edit.engine.plan
import com.photon.edit.ff.Encoder
import com.photon.edit.ff.VideoReader
import com.photon.edit.model.MediaKind
import com.photon.edit.model.Project
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.lwjgl.opengl.GL11
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

object Codecs { val hevc = true }

sealed interface ExportState {
    data object Idle : ExportState
    data class Running(val projectId: String, val progress: Float, val stage: String, val startedAt: Long) : ExportState
    data class Done(val projectId: String, val file: File) : ExportState
    data class Failed(val projectId: String, val message: String) : ExportState
}

object ExportManager {
    private val flow = MutableStateFlow<ExportState>(ExportState.Idle)
    val state: StateFlow<ExportState> = flow
    private var current: Exporter? = null

    fun start(ctx: Context, p: Project, s: ExportSettings, out: File) {
        if (flow.value is ExportState.Running) return
        val started = System.currentTimeMillis()
        val ex = Exporter(ctx, p, s, out)
        current = ex
        flow.value = ExportState.Running(p.id, 0f, "Готовлю", started)
        thread(name = "export") {
            flow.value = try {
                ex.run { v -> flow.value = ExportState.Running(p.id, v, "Собираю кадры", started) }
                ExportState.Done(p.id, out)
            } catch (e: InterruptedException) {
                ExportState.Idle
            } catch (e: Throwable) {
                Log.e("Photon", "export", e)
                ExportState.Failed(p.id, e.message?.takeIf { it.any { c -> c in 'а'..'я' } } ?: "Не удалось собрать видео.")
            }
            current = null
        }
    }

    fun cancel() { current?.cancelled = true }
    fun reset() { if (flow.value !is ExportState.Running) flow.value = ExportState.Idle }
}

/** Рендер проекта в MP4. Блокирующий. */
class Exporter(private val ctx: Context, private val p: Project, private val s: ExportSettings, private val out: File) {
    @Volatile var cancelled = false

    private class Source(uri: String) {
        private val r = VideoReader(uri)
        private val size = r.fit(4096)
        private val buf = ByteBuffer.allocateDirect(size.first * size.second * 4).order(ByteOrder.nativeOrder())
        private val tex = genTexture(GL11.GL_TEXTURE_2D)
        private var ready = false

        fun at(ms: Long) {
            if (!r.frameAt(ms.toDouble()) || !r.ready) return
            r.rgba(buf, size.first, size.second)
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex)
            buf.clear()
            if (!ready) GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, size.first, size.second, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf)
            else GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, size.first, size.second, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf)
            ready = true
        }

        fun tex(): VideoTex? {
            if (!ready) return null
            val turn = r.rotation % 180 != 0
            return VideoTex(tex, PreviewEngine.texMatrix(r.rotation), if (turn) size.second else size.first, if (turn) size.first else size.second)
        }

        fun release() { r.close(); GL11.glDeleteTextures(tex) }
    }

    fun run(progress: (Float) -> Unit) {
        val (w, h) = p.canvas(s.shortSide)
        val tmp = File(out.absoluteFile.parentFile.apply { mkdirs() }, out.nameWithoutExtension + ".part.mp4")
        var gl: GlContext? = null
        var enc: Encoder? = null
        val sources = HashMap<String, Source>()
        val images = HashMap<String, Bitmap?>()
        val session = MixSession(ctx, p, 0)
        try {
            gl = GlContext()
            val comp = Compositor(TextRenderer(ctx), fine = true)
            enc = Encoder(tmp, w, h, s.fps, s.bitrate(p), s.hevc, !session.silent)
            val src = object : FrameSource {
                override fun video(itemId: String): VideoTex? = sources[itemId]?.tex()
                override fun image(uri: String): Bitmap? = images.getOrPut(uri) { MediaTools.loadBitmap(ctx, uri, 4096) }
            }
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            val mix = FloatArray(2048)
            val frames = (p.duration * s.fps / 1000).toInt().coerceAtLeast(1)
            val total = p.duration * OUT_RATE / 1000
            fun sound(untilMs: Long) {
                if (session.silent) return
                while (session.pos < minOf(total, untilMs * OUT_RATE / 1000)) {
                    val n = minOf(1024L, total - session.pos).toInt()
                    session.mix(mix, n)
                    for (i in 0 until n * 2) mix[i] = MixSession.limit(mix[i])
                    enc!!.audio(mix, n)
                }
            }
            for (n in 0 until frames) {
                if (cancelled) throw InterruptedException()
                val t = n * 1000L / s.fps
                val plan = p.plan(t)
                val live = HashSet<String>()
                fun need(id: String, uri: String, ms: Long) { live += id; sources.getOrPut(id) { Source(uri) }.at(ms) }
                listOfNotNull(plan.a, plan.b).forEach { m -> if (m.span.clip.media.kind == MediaKind.VIDEO) need(m.span.clip.id, m.span.clip.media.uri, m.sourceMs) }
                plan.layers.forEach { l -> if (l.layer.isVideo) need(l.layer.id, l.layer.media!!.uri, l.sourceMs) }
                sources.keys.filter { it !in live }.forEach { sources.remove(it)?.release() }
                comp.render(p, plan, src, w, h)?.let { comp.readInto(it, w, h, buf) }
                enc!!.video(buf)
                sound(t + 1000L / s.fps)
                progress((n + 1f) / frames)
            }
            sound(p.duration)
            enc!!.finish()
            enc!!.close(); enc = null
            comp.release()
            java.nio.file.Files.move(tmp.toPath(), out.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally {
            session.release()
            sources.values.forEach { runCatching { it.release() } }
            runCatching { enc?.close() }
            runCatching { gl?.close() }
            tmp.delete()
        }
    }
}
