package com.photon.edit.engine

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.photon.edit.data.MediaTools
import com.photon.edit.engine.gl.Compositor
import com.photon.edit.engine.gl.FrameSource
import com.photon.edit.engine.gl.GlContext
import com.photon.edit.engine.gl.TextRenderer
import com.photon.edit.engine.gl.VideoTex
import com.photon.edit.ff.VideoReader
import com.photon.edit.model.*
import kotlinx.coroutines.suspendCancellableCoroutine
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.lwjgl.opengl.GL11
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Превью на ПК: FFmpeg декодирует, OpenGL собирает кадр тем же Compositor, результат уходит картинкой в Compose. */
class PreviewEngine(private val ctx: Context, val text: TextRenderer) {
    private val gl = Executors.newSingleThreadExecutor { r -> Thread(r, "photon-gl").apply { isDaemon = true } }
    private val io = Executors.newFixedThreadPool(2) { r -> Thread(r, "photon-io").apply { isDaemon = true } }
    private var glc: GlContext? = null
    private var compositor: Compositor? = null
    private var thumbCompositor: Compositor? = null
    @Volatile private var viewW = 0
    @Volatile private var viewH = 0

    /** Кадр для показа. */
    var frame by mutableStateOf<ImageBitmap?>(null)
        private set
    var glError by mutableStateOf<String?>(null)
        private set

    @Volatile private var project = Project()
    @Volatile private var timeMs = 0L
    private val renderQueued = AtomicBoolean(false)
    private val images = ConcurrentHashMap<String, Bitmap>()
    private val imagesLoading = ConcurrentHashMap.newKeySet<String>()

    @Volatile var playing = false
        private set
    private var lastNanos = 0L
    private var exactTime = 0.0
    @Volatile private var released = false

    @Volatile var staticLayer: String? = null
        set(v) { field = v; invalidate() }
    var loop: LongRange? = null
    var onTime: (Long) -> Unit = {}
    var onPlaying: (Boolean) -> Unit = {}

    private val sources = ArrayList<VideoSource>()
    @Volatile private var snapshot: List<VideoSource> = emptyList()
    private val audio = AudioOut(ctx)
    private var waitSince = 0L
    private var audioStarted = false

    init {
        gl.execute {
            runCatching { glc = GlContext(); compositor = Compositor(text, fine = true) }
                .onFailure { e -> Log.e("Photon", "gl", e); SwingUtilities.invokeLater { glError = e.message ?: "OpenGL недоступен" } }
        }
    }

    fun size(w: Int, h: Int) { if (w != viewW || h != viewH) { viewW = w; viewH = h; invalidate() } }

    // ---------- Управление ----------

    fun setProject(p: Project) {
        val old = project
        project = p
        preloadImages(p)
        if (timeMs > p.duration) setTime(p.duration)
        if (playing && soundKey(old) != soundKey(p)) restartAudio()
        sync()
        invalidate()
    }

    private fun soundKey(p: Project): List<Any> = listOf(
        p.audio.map { it.copy(beats = emptyList()) },
        p.spans.map { s -> listOf(s.start, s.end, s.inOverlap, s.outOverlap, s.clip.media.uri, s.clip.trimStart, s.clip.trimEnd, s.clip.speed, s.clip.curve, s.clip.volume, s.clip.muted) },
        p.layers.filter { it.audible }.map { listOf(it.start, it.duration, it.trimStart, it.speed, it.volume, it.media!!.uri) },
    )

    private fun restartAudio() {
        audio.stop()
        audioStarted = false
        waitSince = System.currentTimeMillis()
    }

    private var clock: Thread? = null

    fun play() {
        if (playing || project.duration <= 0) return
        if (timeMs >= project.duration - 40) setTime(0)
        playing = true
        lastNanos = 0
        restartAudio()
        onPlaying(true)
        sync()
        val busy = AtomicBoolean(false)
        clock = thread(name = "photon-clock", isDaemon = true) {
            val me = Thread.currentThread()
            while (playing && !released && clock === me) {
                Thread.sleep(7)
                if (busy.compareAndSet(false, true)) SwingUtilities.invokeLater { busy.set(false); if (clock === me) tick() }
            }
        }
    }

    fun pause() {
        if (!playing) return
        playing = false
        clock = null
        audio.stop()
        onPlaying(false)
        sync()
        invalidate()
    }

    @Suppress("UNUSED_PARAMETER")
    fun seek(t: Long, scrub: Boolean = false) {
        setTime(t.coerceIn(0, project.duration))
        if (playing) restartAudio()
        sync()
        invalidate()
    }

    private fun setTime(t: Long) { timeMs = t; exactTime = t.toDouble() }

    private fun tick() {
        if (!playing || released) return
        val now = System.nanoTime()
        val dt = if (lastNanos == 0L) 0.0 else min(100.0, (now - lastNanos) / 1e6)
        lastNanos = now
        if (!audioStarted) {
            val ids = project.plan(timeMs).let { p -> listOfNotNull(p.a, p.b) }.filter { it.span.clip.media.kind == MediaKind.VIDEO }.map { it.span.clip.id }
            if (ids.all { id -> sources.any { it.id == id && (it.ready || it.failed) } } || System.currentTimeMillis() - waitSince > 1000) {
                audioStarted = true
                audio.start(project, timeMs)
            } else { sync(); return }
        }
        val head = audio.position()
        if (head != null) {
            val next = exactTime + dt
            val diff = head - next
            exactTime = if (abs(diff) > 150) head else next + diff * .06
        } else if (audio.failed) exactTime += dt
        timeMs = exactTime.toLong()
        loop?.let { l ->
            if (timeMs >= l.last) { setTime(l.first); onTime(timeMs); lastNanos = 0; restartAudio(); sync(); return }
        }
        if (timeMs >= project.duration) {
            setTime(project.duration)
            onTime(timeMs)
            pause()
            return
        }
        onTime(timeMs)
        sync()
        invalidate()
    }

    // ---------- Источники ----------

    private fun sync() {
        if (released) return
        val p = project
        val t = min(timeMs, max(0, p.duration - 1))
        class Need(val id: String, val uri: String, val pos: Double, val active: Boolean)
        val needs = LinkedHashMap<String, Need>()
        for (s in p.spans) {
            if (s.clip.media.kind != MediaKind.VIDEO) continue
            val active = t >= s.start && t < s.end
            if (active || t < s.start && s.start - t < 1500)
                needs[s.clip.id] = Need(s.clip.id, s.clip.media.uri, (if (active) s.sourceAt(t) else s.clip.trimStart).toDouble(), active)
        }
        for (l in p.layers) {
            if (!l.isVideo) continue
            val active = t >= l.start && t < l.end
            if (active || t < l.start && l.start - t < 1000) needs[l.id] = Need(l.id, l.media!!.uri, (if (active) l.sourceAt(t) else l.trimStart).toDouble(), active)
        }
        val ordered = needs.values.sortedByDescending { it.active }.take(MAX)
        val gone = sources.filter { s -> ordered.none { it.id == s.id && it.uri == s.uri } }
        gone.forEach { it.release() }
        sources.removeAll(gone)
        for (n in ordered) (sources.firstOrNull { it.id == n.id } ?: VideoSource(n.id, n.uri).also { sources += it }).want(n.pos)
        snapshot = sources.toList()
    }

    private inner class VideoSource(val id: String, val uri: String) {
        @Volatile var ready = false
        @Volatile var failed = false
        private val lock = Object()
        private var target = 0.0
        private var asked = 0
        @Volatile private var stop = false

        // Готовый кадр
        private var front: ByteBuffer? = null
        private var fw = 0
        private var fh = 0
        private var version = 0
        private var rot = 0

        // GL
        private var tex = 0
        private var tw = 0
        private var th = 0
        private var shown = 0

        fun want(pos: Double) = synchronized(lock) { if (target != pos || asked == 0) { target = pos; asked++; lock.notifyAll() } }

        private val worker = thread(name = "photon-video", isDaemon = true) {
            var r: VideoReader? = null
            try {
                r = VideoReader(uri)
                val (w, h) = r.fit(1920)
                var back: ByteBuffer = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
                var done = 0
                while (!stop) {
                    val t = synchronized(lock) {
                        while (!stop && asked == done) lock.wait()
                        done = asked
                        target
                    }
                    if (stop) break
                    if (r.frameAt(t) && r.ready) {
                        r.rgba(back, w, h)
                        synchronized(lock) {
                            val old = front ?: ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
                            front = back; back = old
                            fw = w; fh = h; rot = r.rotation
                            version++
                        }
                        ready = true
                        invalidate()
                    }
                }
            } catch (e: Throwable) {
                Log.w("Photon", "video $uri: ${e.message}")
                failed = true
            } finally { runCatching { r?.close() } }
        }

        /** GL-поток. */
        fun latch(): VideoTex? {
            synchronized(lock) {
                val b = front ?: return null
                if (tex == 0) tex = com.photon.edit.engine.gl.genTexture(GL11.GL_TEXTURE_2D)
                if (version != shown) {
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex)
                    b.clear()
                    if (tw != fw || th != fh) {
                        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, fw, fh, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, b)
                        tw = fw; th = fh
                    } else GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, fw, fh, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, b)
                    shown = version
                }
                return VideoTex(tex, texMatrix(rot), if (rot % 180 == 0) fw else fh, if (rot % 180 == 0) fh else fw)
            }
        }

        fun release() {
            stop = true
            synchronized(lock) { lock.notifyAll() }
            gl.execute { if (tex != 0) GL11.glDeleteTextures(tex) }
        }
    }

    private val frameSource = object : FrameSource {
        override fun video(itemId: String): VideoTex? = snapshot.firstOrNull { it.id == itemId && it.ready }?.latch()
        override fun image(uri: String): Bitmap? = images[uri]
    }

    // ---------- Отрисовка ----------

    fun invalidate() {
        if (released) return
        if (renderQueued.compareAndSet(false, true)) gl.execute { renderQueued.set(false); draw() }
    }

    private var pixels: ByteBuffer? = null
    private val ring = arrayOfNulls<org.jetbrains.skia.Bitmap>(3)
    private var ringAt = 0

    private fun draw() {
        val c = compositor ?: return
        if (viewW <= 0 || viewH <= 0) return
        try {
            val p = project
            val (cw, ch) = p.canvas(max(64, min(min(viewW, viewH), 1080)))
            val st = staticLayer
            var plan = p.plan(timeMs)
            if (!playing && st != null) plan = plan.copyLayers(plan.layers.map { if (it.layer.id == st) LayerItem(it.layer, it.localMs, it.sourceMs, AnimState(), true) else it })
            val tex = c.render(p, plan, frameSource, cw, ch) ?: return
            val need = cw * ch * 4
            val buf = pixels?.takeIf { it.capacity() == need } ?: ByteBuffer.allocateDirect(need).order(ByteOrder.nativeOrder()).also { pixels = it }
            c.readInto(tex, cw, ch, buf)
            // Три картинки по кругу: в ту, что на экране, не пишем.
            ringAt = (ringAt + 1) % 3
            val info = ImageInfo(cw, ch, ColorType.RGBA_8888, ColorAlphaType.OPAQUE)
            val bmp = ring[ringAt]?.takeIf { it.width == cw && it.height == ch } ?: org.jetbrains.skia.Bitmap().also { it.allocPixels(info); ring[ringAt] = it }
            val arr = ByteArray(need)
            buf.clear(); buf.get(arr)
            bmp.installPixels(info, arr, cw * 4)
            bmp.notifyPixelsChanged()
            val img = bmp.asComposeImageBitmap()
            SwingUtilities.invokeLater { frame = img }
        } catch (x: Throwable) {
            Log.e("Photon", "draw", x)
        }
    }

    suspend fun thumb(p: Project, t: Long, size: Int, bitmaps: Map<String, Bitmap>): Bitmap? = thumbs(p, listOf(t), size, bitmaps).firstOrNull()

    suspend fun thumbs(p: Project, times: List<Long>, size: Int, bitmaps: Map<String, Bitmap>): List<Bitmap> = suspendCancellableCoroutine { cont ->
        gl.execute {
            val out = ArrayList<Bitmap>()
            if (cont.isActive && glc != null) runCatching {
                val c = thumbCompositor ?: Compositor(text).also { thumbCompositor = it }
                val src = object : FrameSource {
                    override fun video(itemId: String): VideoTex? = null
                    override fun image(uri: String): Bitmap? = bitmaps[uri]
                }
                for (t in times) c.render(p, p.plan(t), src, size, size)?.let { out += c.read(it, size, size) }
            }.onFailure { Log.w("Photon", "thumbs", it) }
            if (cont.isActive) cont.resume(out)
        }
    }

    private fun preloadImages(p: Project) {
        val need = p.clips.filter { it.media.kind == MediaKind.IMAGE }.map { it.media.uri } + p.layers.filter { it.media?.kind == MediaKind.IMAGE }.map { it.media!!.uri }
        images.keys.filter { it !in need }.forEach { images.remove(it) }
        need.distinct().forEach { u ->
            if (!images.containsKey(u) && imagesLoading.add(u)) io.execute {
                images[u] = MediaTools.loadBitmap(ctx, u, 2560) ?: Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF1C1F23.toInt()) }
                imagesLoading.remove(u)
                invalidate()
            }
        }
    }

    fun release() {
        if (released) return
        playing = false
        sources.forEach { it.release() }
        sources.clear()
        released = true
        audio.release()
        io.shutdown()
        gl.execute { runCatching { compositor?.release(); thumbCompositor?.release(); glc?.close() } }
        gl.shutdown()
    }

    companion object {
        private const val MAX = 6

        /** Кадр хранится сверху вниз; поворот съёмки — через матрицу. */
        fun texMatrix(rot: Int): FloatArray {
            val m = FloatArray(16)
            android.opengl.Matrix.setIdentityM(m, 0)
            android.opengl.Matrix.translateM(m, 0, .5f, .5f, 0f)
            android.opengl.Matrix.rotateM(m, 0, -rot.toFloat(), 0f, 0f, 1f)
            android.opengl.Matrix.scaleM(m, 0, 1f, -1f, 1f)
            android.opengl.Matrix.translateM(m, 0, -.5f, -.5f, 0f)
            return m
        }
    }
}
