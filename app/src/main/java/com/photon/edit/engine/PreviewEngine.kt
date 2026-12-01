package com.photon.edit.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaFormat
import android.net.Uri
import android.opengl.EGLSurface
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import com.photon.edit.data.MediaTools
import com.photon.edit.engine.gl.Compositor
import com.photon.edit.engine.gl.Egl
import com.photon.edit.engine.gl.FrameSource
import com.photon.edit.engine.gl.TextRenderer
import com.photon.edit.engine.gl.VideoTex
import com.photon.edit.engine.gl.genOes
import com.photon.edit.model.*
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Превью. Плееры декодируют видео в SurfaceTexture, GL-поток собирает кадр тем же Compositor, что и экспорт.
 * Все публичные методы — с главного потока.
 */
class PreviewEngine(private val ctx: Context, val text: TextRenderer) {
    private val main = Handler(Looper.getMainLooper())
    private val glThread = HandlerThread("photon-gl").apply { start() }
    private val gl = Handler(glThread.looper)
    private val io = Executors.newFixedThreadPool(2)

    private var egl: Egl? = null
    private var compositor: Compositor? = null
    private var window: EGLSurface? = null
    private var viewW = 0
    private var viewH = 0

    @Volatile private var project = Project()
    @Volatile private var timeMs = 0L
    private val renderQueued = AtomicBoolean(false)
    private val images = ConcurrentHashMap<String, Bitmap>()
    private val imagesLoading = ConcurrentHashMap.newKeySet<String>()

    @Volatile var playing = false
        private set
    private var lastNanos = 0L
    private var exactTime = 0.0
    private var released = false
    private var scrubbing = false

    /** Выбранный слой на паузе показываем без анимации появления, иначе в начале его не видно. */
    @Volatile var staticLayer: String? = null
        set(v) { field = v; invalidate() }

    var onTime: (Long) -> Unit = {}
    var onPlaying: (Boolean) -> Unit = {}

    private val sources = ArrayList<VideoSource>()
    private val audio = AudioOut(ctx)
    private var waitSince = 0L

    init {
        gl.post {
            runCatching {
                egl = Egl()
                compositor = Compositor(text)
            }.onFailure { Log.e("Photon", "gl init", it) }
        }
    }

    // ---------- Поверхность ----------

    /** Вызывается и при появлении поверхности, и при смене её размера. */
    fun attach(st: SurfaceTexture, w: Int, h: Int) {
        gl.post {
            val e = egl ?: return@post
            // При смене размера EGL-поверхность пересоздаём: старая держит буфер прежнего размера.
            window?.let { e.makeCurrent(null); e.destroy(it) }
            window = runCatching { e.createWindow(Surface(st)) }.getOrNull()
            viewW = w; viewH = h
            draw()
        }
        gl.postDelayed({ draw() }, 60)
    }

    fun detach(st: SurfaceTexture) {
        val latch = CountDownLatch(1)
        gl.post {
            window?.let { egl?.makeCurrent(null); egl?.destroy(it) }
            window = null
            latch.countDown()
        }
        latch.await(500, TimeUnit.MILLISECONDS)
        st.release()
    }

    // ---------- Управление ----------

    fun setProject(p: Project) {
        val old = project
        project = p
        preloadImages(p)
        if (timeMs > p.duration) setTime(p.duration)
        if (playing && soundKey(old) != soundKey(p)) restartAudio()
        sync(false)
        invalidate()
    }

    /** То, от чего зависит звук: если не поменялось, микс не перезапускаем. */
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

    private var audioStarted = false

    /** Отрезок, который крутится по кругу (пример эффекта). */
    var loop: LongRange? = null

    fun play() {
        if (playing || project.duration <= 0) return
        if (timeMs >= project.duration - 40) setTime(0)
        playing = true
        lastNanos = 0
        restartAudio()
        onPlaying(true)
        sync(false)
        Choreographer.getInstance().postFrameCallback(tick)
    }

    fun pause() {
        if (!playing) return
        playing = false
        sources.forEach { it.player.playWhenReady = false }
        audio.stop()
        onPlaying(false)
        sync(false)
    }

    fun seek(t: Long, scrub: Boolean = false) {
        scrubbing = scrub
        setTime(t.coerceIn(0, project.duration))
        sync(true)
        invalidate()
    }

    private fun setTime(t: Long) {
        timeMs = t
        exactTime = t.toDouble()
    }

    private val tick = object : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            if (!playing || released) return
            val dt = if (lastNanos == 0L) 0.0 else min(100.0, (now - lastNanos) / 1e6)
            lastNanos = now
            if (!audioStarted) {
                // Ждём первый кадр видео (но не дольше секунды), затем запускаем звук — он ведёт часы.
                val ids = project.plan(timeMs).let { p -> listOfNotNull(p.a, p.b) }.filter { it.span.clip.media.kind == MediaKind.VIDEO }.map { it.span.clip.id }
                val ready = ids.all { id -> sources.any { it.itemId == id && (it.ready || it.failed) && it.player.playbackState == Player.STATE_READY } }
                if (ready || System.currentTimeMillis() - waitSince > 1000) {
                    audioStarted = true
                    audio.start(project, timeMs)
                } else {
                    sync(false)
                    Choreographer.getInstance().postFrameCallback(this)
                    return
                }
            }
            val head = audio.position()
            if (head != null) {
                val next = exactTime + dt
                val diff = head - next
                exactTime = if (abs(diff) > 150) head else next + diff * .1
            } else if (audio.failed) exactTime += dt
            timeMs = exactTime.toLong()
            loop?.let { l ->
                if (timeMs >= l.last) {
                    setTime(l.first)
                    onTime(timeMs)
                    lastNanos = 0
                    restartAudio()
                    sync(true)
                    Choreographer.getInstance().postFrameCallback(this)
                    return
                }
            }
            if (timeMs >= project.duration) {
                setTime(project.duration)
                onTime(timeMs)
                invalidate()
                pause()
                return
            }
            onTime(timeMs)
            sync(false)
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    // ---------- Синхронизация плееров ----------

    private class Need(val id: String, val uri: String, val posMs: Long, val active: Boolean, val speed: Float)

    private fun sync(seeked: Boolean) {
        if (released) return
        val p = project
        val t = min(timeMs, max(0, p.duration - 1))
        val needs = LinkedHashMap<String, Need>()
        for (s in p.spans) {
            if (s.clip.media.kind != MediaKind.VIDEO) continue
            val active = t >= s.start && t < s.end
            val preroll = !active && t < s.start && s.start - t < 1500
            if (active || preroll)
                needs[s.clip.id] = Need(s.clip.id, s.clip.media.uri, if (active) s.sourceAt(t) else s.clip.trimStart, active, if (active) s.clip.map.speedAt((t - s.start).toDouble()) else s.clip.map.speedAt(0.0))
        }
        for (l in p.layers) {
            if (!l.isVideo) continue
            val active = t >= l.start && t < l.end
            val preroll = !active && t < l.start && l.start - t < 1000
            if (active || preroll) needs[l.id] = Need(l.id, l.media!!.uri, if (active) l.sourceAt(t) else l.trimStart, active, l.speed)
        }
        // Освободить ненужные
        sources.forEach { if (it.itemId != null && it.itemId !in needs.keys) it.unassign() }
        val ordered = needs.values.sortedByDescending { it.active }.take(MAX_SOURCES)
        for (n in ordered) {
            var s = sources.firstOrNull { it.itemId == n.id && it.uri == n.uri }
            if (s == null) {
                s = sources.firstOrNull { it.itemId == null && it.uri == n.uri }
                    ?: sources.firstOrNull { it.itemId == null }
                    ?: if (sources.size < MAX_SOURCES) VideoSource().also { sources += it } else null
                s?.assign(n.id, n.uri, n.posMs)
            }
            s?.update(n, seeked)
        }
    }

    private inner class VideoSource {
        @Volatile var itemId: String? = null
        var uri: String? = null
        /** Декодер сообщил о кадре и кадр действительно попал в текстуру. */
        val ready get() = rendered && latched
        @Volatile private var rendered = false
        @Volatile private var latched = false
        var failed = false
        @Volatile var vw = 0
        @Volatile var vh = 0
        private var lastSeek = -1L
        private var seeking = false
        private var seekAt = 0L
        private var queued = -1L
        private var lastDrift = 0L

        // GL
        private var texId = 0
        var st: SurfaceTexture? = null
        private val pending = AtomicBoolean(false)
        val matrix = FloatArray(16)
        private var surface: Surface? = null

        val player: ExoPlayer = ExoPlayer.Builder(ctx, sdrRenderers(ctx))
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(1500, 4000, 80, 120).build())
            .build().apply {
                // Звук идёт через AudioOut, плееры только рисуют кадры.
                trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
            }

        init {
            player.setSeekParameters(SeekParameters.EXACT)
            player.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    rendered = true
                    finishSeek()
                    invalidate()
                }

                override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) { vw = videoSize.width; vh = videoSize.height }

                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY || state == Player.STATE_ENDED) finishSeek()
                }

                override fun onPlayerError(error: PlaybackException) {
                    Log.w("Photon", "player ${error.errorCodeName}", error)
                    failed = true
                    main.postDelayed({ if (!released && failed && itemId != null) { failed = false; player.prepare() } }, 700)
                }
            })
            gl.post {
                texId = genOes()
                val s = SurfaceTexture(texId)
                s.setOnFrameAvailableListener({ pending.set(true); invalidate() }, gl)
                st = s
                val sf = Surface(s)
                main.post {
                    surface = sf
                    if (released) sf.release() else {
                        player.setVideoSurface(sf)
                        // Плеер готовим только теперь: иначе первый кадр уходит мимо и экран остаётся чёрным.
                        uri?.let { prepare(it, maxOf(0, lastSeek)) }
                    }
                }
            }
        }

        fun assign(id: String, u: String, pos: Long) {
            val same = uri == u && player.playbackState != Player.STATE_IDLE
            itemId = id
            failed = false
            if (!same) {
                rendered = false; latched = false
                uri = u
                lastSeek = pos
                if (surface != null) prepare(u, pos)
                val check = object : Runnable {
                    var tries = 0
                    override fun run() {
                        if (released || ready || itemId != id || tries++ > 6) return
                        if (!playing) seekNow(maxOf(0, lastSeek))
                        main.postDelayed(this, 500)
                    }
                }
                main.postDelayed(check, 500)
            } else seekNow(pos)
        }

        private fun prepare(u: String, pos: Long) {
            player.setMediaItem(MediaItem.fromUri(u), pos)
            player.prepare()
            lastSeek = pos
            seeking = true
            seekAt = System.currentTimeMillis()
        }

        fun update(n: Need, seeked: Boolean) {
            if (playing && n.active && audioStarted) {
                val drift = (player.currentPosition - n.posMs) / max(.2f, n.speed)
                val now = System.currentTimeMillis()
                if (player.playbackState == Player.STATE_READY && abs(drift) > 420 && now - lastDrift > 900) {
                    lastDrift = now
                    seekNow(n.posMs)
                }
                // Мелкое расхождение убираем темпом, без перемоток.
                val fix = if (abs(drift) < 14) 1f else 1f - (drift / 500f).coerceIn(-.22f, .22f)
                setSpeed(player, (n.speed * fix).coerceIn(.1f, 12f))
                player.playWhenReady = true
            } else {
                player.playWhenReady = false
                if (abs(n.posMs - lastSeek) > 8 && (seeked || !playing || !n.active)) requestSeek(n.posMs)
            }
        }

        private fun requestSeek(pos: Long) {
            if (seeking && System.currentTimeMillis() - seekAt < 700) {
                queued = pos
                // Если декодер промолчит, отложенная перемотка не должна потеряться.
                main.postDelayed({ if (!released && queued == pos) seekNow(pos) }, 760)
                return
            }
            seekNow(pos)
        }

        private fun seekNow(pos: Long) {
            queued = -1
            lastSeek = pos
            if (surface == null) return
            seeking = true
            seekAt = System.currentTimeMillis()
            player.seekTo(pos)
        }

        private fun finishSeek() {
            seeking = false
            val q = queued
            if (q >= 0 && q != lastSeek) seekNow(q)
        }

        fun unassign() {
            itemId = null
            queued = -1
            player.playWhenReady = false
        }

        /** GL-поток. */
        fun latch() {
            if (pending.getAndSet(false)) st?.let { runCatching { it.updateTexImage(); it.getTransformMatrix(matrix); latched = true }.onFailure { e -> Log.w("Photon", "latch", e) } }
        }

        fun tex() = VideoTex(texId, matrix, vw, vh)

        fun release() {
            player.release()
            gl.post { st?.release(); surface?.release() }
        }
    }

    private val frameSource = object : FrameSource {
        override fun video(itemId: String): VideoTex? =
            snapshot.firstOrNull { it.itemId == itemId && it.ready }?.tex()

        override fun image(uri: String): Bitmap? = images[uri]
    }
    @Volatile private var snapshot: List<VideoSource> = emptyList()

    // ---------- Отрисовка ----------

    fun invalidate() {
        if (released) return
        if (Looper.myLooper() == Looper.getMainLooper()) snapshot = sources.toList()
        if (renderQueued.compareAndSet(false, true)) {
            gl.post { renderQueued.set(false); draw() }
        }
    }

    private fun draw() {
        val e = egl ?: return
        val c = compositor ?: return
        val win = window ?: return
        if (viewW <= 0 || viewH <= 0) return
        try {
            e.makeCurrent(win)
            snapshot.forEach { it.latch() }
            val p = project
            val began = System.nanoTime()
            val live = playing
            // Тяжёлые эффекты на слабом GPU: во время игры снижаем разрешение, на паузе кадр снова полный.
            val short = (min(min(viewW, viewH), 1080) * if (live) resScale else 1f).toInt()
            val (cw, ch) = p.canvas(max(64, short))
            val st = staticLayer
            var plan = p.plan(timeMs)
            if (!playing && st != null) plan = plan.copyLayers(plan.layers.map { if (it.layer.id == st) LayerItem(it.layer, it.localMs, it.sourceMs, AnimState(), true) else it })
            val tex = c.render(p, plan, frameSource, cw, ch) ?: return
            c.present(tex, viewW, viewH)
            // Ждём GPU, иначе не узнать, сколько на самом деле стоит кадр.
            if (live) android.opengl.GLES20.glFinish()
            val ms = (System.nanoTime() - began) / 1e6f
            e.swap(win)
            if (live) adapt(ms)
        } catch (x: Exception) {
            Log.e("Photon", "draw", x)
        }
    }

    private var resScale = 1f
    private var cost = 0f
    private var sinceStep = 0

    private fun adapt(ms: Float) {
        cost = if (cost == 0f) ms else cost * .85f + ms * .15f
        if (++sinceStep < 12) return
        val next = when {
            cost > 20f && resScale > .5f -> resScale * .75f
            cost < 4f && resScale < 1f -> min(1f, resScale / .75f)
            else -> return
        }
        resScale = next
        sinceStep = 0
        cost = 0f
    }

    /** Мини-рендер для карточек фильтров, эффектов и переходов: тот же шейдер, что и в кадре. */
    suspend fun thumb(p: Project, t: Long, size: Int, bitmaps: Map<String, Bitmap>): Bitmap? = suspendCancellableCoroutine { cont ->
        val ok = gl.post {
            val out = runCatching {
                val e = egl ?: return@runCatching null
                e.makeCurrent(null)
                val c = thumbCompositor ?: Compositor(text).also { thumbCompositor = it }
                val src = object : FrameSource {
                    override fun video(itemId: String): VideoTex? = null
                    override fun image(uri: String): Bitmap? = bitmaps[uri]
                }
                c.render(p, p.plan(t), src, size, size)?.let { c.read(it, size, size) }
            }.onFailure { Log.w("Photon", "thumb", it) }.getOrNull()
            if (cont.isActive) cont.resume(out)
        }
        if (!ok && cont.isActive) cont.resume(null)
    }

    /** Несколько кадров подряд — живая карточка эффекта. */
    suspend fun thumbs(p: Project, times: List<Long>, size: Int, bitmaps: Map<String, Bitmap>): List<Bitmap> = suspendCancellableCoroutine { cont ->
        val ok = gl.post {
            val out = ArrayList<Bitmap>()
            if (cont.isActive) runCatching {
                val e = egl ?: return@runCatching
                e.makeCurrent(null)
                val c = thumbCompositor ?: Compositor(text).also { thumbCompositor = it }
                val src = object : FrameSource {
                    override fun video(itemId: String): VideoTex? = null
                    override fun image(uri: String): Bitmap? = bitmaps[uri]
                }
                for (t in times) c.render(p, p.plan(t), src, size, size)?.let { out += c.read(it, size, size) }
            }.onFailure { Log.w("Photon", "thumbs", it) }
            if (cont.isActive) cont.resume(out)
        }
        if (!ok && cont.isActive) cont.resume(emptyList())
    }

    private var thumbCompositor: Compositor? = null

    private fun preloadImages(p: Project) {
        val need = p.clips.filter { it.media.kind == MediaKind.IMAGE }.map { it.media.uri } +
            p.layers.filter { it.media?.kind == MediaKind.IMAGE }.map { it.media!!.uri }
        images.keys.filter { it !in need }.forEach { images.remove(it) }
        need.distinct().forEach { u ->
            if (!images.containsKey(u) && imagesLoading.add(u)) io.execute {
                val b = MediaTools.loadBitmap(ctx, u, 1920) ?: Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF1C1F23.toInt()) }
                images[u] = b
                imagesLoading.remove(u)
                invalidate()
            }
        }
    }

    fun release() {
        if (released) return
        released = true
        playing = false
        sources.forEach { it.release() }
        audio.release()
        io.shutdown()
        gl.post {
            runCatching { compositor?.release(); thumbCompositor?.release() }
            window?.let { egl?.makeCurrent(null); egl?.destroy(it) }
            egl?.release()
            egl = null
            glThread.quitSafely()
        }
    }

    private companion object {
        const val MAX_SOURCES = 5

        fun setSpeed(p: ExoPlayer, s: Float) {
            if (abs(p.playbackParameters.speed - s) > s * .02f) p.playbackParameters = PlaybackParameters(s)
        }

        /** Просим декодер отдавать HDR-видео в SDR, иначе превью выглядит блёклым. */
        fun sdrRenderers(ctx: Context) = object : DefaultRenderersFactory(ctx) {
            override fun buildVideoRenderers(
                context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean,
                eventHandler: Handler, eventListener: VideoRendererEventListener, allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>,
            ) {
                out.add(object : MediaCodecVideoRenderer(
                    context, codecAdapterFactory, mediaCodecSelector, allowedVideoJoiningTimeMs, true, eventHandler, eventListener, 50,
                ) {
                    override fun getMediaFormat(
                        format: Format, codecMimeType: String, codecMaxValues: CodecMaxValues, codecOperatingRate: Float,
                        deviceNeedsNoPostProcessWorkaround: Boolean, tunnelingAudioSessionId: Int,
                    ): MediaFormat {
                        val f = super.getMediaFormat(format, codecMimeType, codecMaxValues, codecOperatingRate, deviceNeedsNoPostProcessWorkaround, tunnelingAudioSessionId)
                        if (Build.VERSION.SDK_INT >= 31 && format.colorInfo?.colorTransfer.let { it == C.COLOR_TRANSFER_HLG || it == C.COLOR_TRANSFER_ST2084 })
                            f.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                        return f
                    }
                })
            }
        }.setEnableDecoderFallback(true)
    }
}
