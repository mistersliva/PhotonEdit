package com.photon.edit.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.photon.edit.engine.export.AudioReader
import com.photon.edit.ff.Ff
import com.photon.edit.ff.VideoReader
import com.photon.edit.model.Media
import com.photon.edit.model.MediaKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bytedeco.ffmpeg.global.avformat.avformat_close_input
import org.bytedeco.ffmpeg.global.avutil.AVMEDIA_TYPE_AUDIO
import org.bytedeco.ffmpeg.global.avutil.AVMEDIA_TYPE_VIDEO
import org.jetbrains.skia.Image
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object MediaTools {
    private val stills = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif", "heic", "heif", "avif", "img", "tif", "tiff")

    @Suppress("UNUSED_PARAMETER") fun persist(ctx: Context, uri: Uri) = Unit
    @Suppress("UNUSED_PARAMETER") fun displayName(ctx: Context, uri: Uri): String = uri.lastPathSegment?.substringBeforeLast('.') ?: "Звук"

    suspend fun probe(ctx: Context, uri: Uri): Media? = withContext(Dispatchers.IO) {
        val f = uri.file()
        if (!f.exists()) return@withContext null
        if (f.extension.lowercase() in stills) probeImage(uri)?.let { return@withContext it }
        runCatching {
            val fmt = Ff.open(uri.toString())
            try {
                val v = Ff.stream(fmt, AVMEDIA_TYPE_VIDEO) ?: return@runCatching null
                val hasAudio = Ff.stream(fmt, AVMEDIA_TYPE_AUDIO) != null
                VideoReader(uri.toString(), 1).use { r ->
                    val turn = r.rotation % 180 != 0
                    val d = max(r.durationMs, 0)
                    val w = if (turn) r.height else r.width
                    val h = if (turn) r.width else r.height
                    // Один кадр без длительности — это картинка.
                    if (d < 60 && !hasAudio) Media(uri.toString(), MediaKind.IMAGE, 0, w, h) else Media(uri.toString(), MediaKind.VIDEO, max(100, d), w, h, hasAudio)
                }.also { check(v.index() >= 0) }
            } finally { avformat_close_input(fmt) }
        }.getOrNull() ?: probeImage(uri)
    }

    private fun decode(uri: String): Image? = runCatching { Image.makeFromEncoded(Uri.parse(uri).file().readBytes()) }.getOrNull()

    private fun probeImage(uri: Uri): Media? = decode(uri.toString())?.let { Media(uri.toString(), MediaKind.IMAGE, 0, it.width, it.height) }

    @Suppress("UNUSED_PARAMETER")
    suspend fun audioDuration(ctx: Context, uri: Uri): Long = withContext(Dispatchers.IO) {
        runCatching {
            val f = Ff.open(uri.toString())
            try { if (Ff.stream(f, AVMEDIA_TYPE_AUDIO) == null) 0 else Ff.durationMs(f) } finally { avformat_close_input(f) }
        }.getOrDefault(0)
    }

    @Suppress("UNUSED_PARAMETER")
    fun loadBitmap(ctx: Context, uri: String, maxSide: Int = 2048): Bitmap? = runCatching {
        val img = decode(uri) ?: return@runCatching VideoReader(uri, 1).use { r -> r.frameAt(0.0); if (r.ready) grab(r, maxSide) else null }
        val k = min(1f, maxSide.toFloat() / max(img.width, img.height))
        Bitmap.from(img, max(1, (img.width * k).toInt()), max(1, (img.height * k).toInt())).also { img.close() }
    }.getOrNull()

    /** Кадр под декодером с учётом поворота съёмки. */
    fun grab(r: VideoReader, maxSide: Int): Bitmap {
        val (w, h) = r.fit(maxSide)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        r.rgba(b.pixels, w, h)
        b.pixels.clear()
        if (r.rotation == 0) return b
        val turn = r.rotation % 180 != 0
        return Bitmap.draw(if (turn) h else w, if (turn) w else h) { c ->
            c.translate((if (turn) h else w) / 2f, (if (turn) w else h) / 2f)
            c.rotate(r.rotation.toFloat())
            c.drawImage(b.skia(), -w / 2f, -h / 2f)
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun frame(ctx: Context, uri: String, ms: Long): Bitmap? = runCatching { VideoReader(uri).use { r -> r.frameAt(ms.toDouble()); if (r.ready) grab(r, 4096) else null } }.getOrNull()
}

/** Кэш миниатюр для ленты. */
class Thumbnails(private val ctx: Context) {
    private val lane = Executors.newSingleThreadExecutor { r -> Thread(r, "photon-thumbs").apply { isDaemon = true } }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + lane)
    private val cache = object : LruCache<String, ImageBitmap>(96 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val pending = Collections.synchronizedSet(HashSet<String>())
    private val open = object : LinkedHashMap<String, VideoReader>(8, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, VideoReader>): Boolean { val full = size > 4; if (full) e.value.close(); return full }
    }
    val version = mutableIntStateOf(0)

    fun get(media: Media, sourceMs: Long): ImageBitmap? {
        if (media.kind == MediaKind.IMAGE) {
            cache.get(media.uri)?.let { return it }
            request(media.uri) { MediaTools.loadBitmap(ctx, media.uri, 320) }
            return null
        }
        val step = if (media.durationMs < 60_000) 1000L else if (media.durationMs < 300_000) 2000L else 5000L
        val bucket = (sourceMs / step).coerceIn(0, max(0, (media.durationMs - 1) / step))
        val key = "${media.uri}#$bucket"
        cache.get(key)?.let { return it }
        request(key) {
            val r = open.getOrPut(media.uri) { VideoReader(media.uri, 2) }
            if (r.keyframeAt(bucket * step.toDouble())) MediaTools.grab(r, 240) else null
        }
        for (d in 1L..6L) {
            cache.get("${media.uri}#${bucket - d}")?.let { return it }
            cache.get("${media.uri}#${bucket + d}")?.let { return it }
        }
        return null
    }

    private fun request(key: String, load: () -> Bitmap?) {
        if (!pending.add(key)) return
        scope.launch {
            val b = runCatching { load() }.getOrNull() ?: return@launch
            cache.put(key, b.asImageBitmap())
            pending.remove(key)
            withContext(Dispatchers.Main) { version.intValue++ }
        }
    }
}

/** Пики громкости, 50 отсчётов в секунду. */
class Waveforms(private val ctx: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val cache = Collections.synchronizedMap(HashMap<String, FloatArray>())
    private val pending = Collections.synchronizedSet(HashSet<String>())
    val version = mutableIntStateOf(0)

    fun get(uri: String): FloatArray? {
        cache[uri]?.let { return it }
        if (pending.add(uri)) scope.launch {
            val src = Uri.parse(uri).file()
            val file = File(ctx.cacheDir, "wave_" + Integer.toHexString((uri + src.length() + src.lastModified()).hashCode()))
            val peaks = if (file.exists()) file.readBytes().let { b -> FloatArray(b.size) { (b[it].toInt() and 255) / 255f } }
            else runCatching { decode(uri) }.getOrDefault(FloatArray(0)).also { p ->
                if (p.isNotEmpty()) file.writeBytes(ByteArray(p.size) { (p[it] * 255).roundToInt().coerceIn(0, 255).toByte() })
            }
            cache[uri] = peaks
            withContext(Dispatchers.Main) { version.intValue++ }
        }
        return null
    }

    private fun decode(uri: String): FloatArray {
        val r = AudioReader(ctx, uri, 0, 24 * 3600_000L, 1f)
        val out = ArrayList<Float>()
        try {
            val f = FloatArray(2)
            var peak = 0f
            var n = 0
            while (r.next(f)) {
                peak = max(peak, max(abs(f[0]), abs(f[1])) / 32768f)
                if (++n == 882) { out += min(1f, peak); peak = 0f; n = 0 }
            }
        } finally { r.release() }
        val mx = max(.05f, out.maxOrNull() ?: 1f)
        return FloatArray(out.size) { out[it] / mx }
    }
}
