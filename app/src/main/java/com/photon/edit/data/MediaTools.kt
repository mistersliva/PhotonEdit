package com.photon.edit.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.photon.edit.model.Media
import com.photon.edit.model.MediaKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder
import java.util.Collections
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object MediaTools {
    fun persist(ctx: Context, uri: Uri) {
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    fun displayName(ctx: Context, uri: Uri): String {
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) return it.getString(0).substringBeforeLast('.')
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Звук"
    }

    suspend fun probe(ctx: Context, uri: Uri): Media? = withContext(Dispatchers.IO) {
        val mime = ctx.contentResolver.getType(uri).orEmpty()
        if (mime.startsWith("image/")) return@withContext probeImage(ctx, uri)
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, uri)
            if (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == null) {
                return@withContext if (mime.isEmpty()) probeImage(ctx, uri) else null
            }
            fun i(k: Int) = r.extractMetadata(k)?.toIntOrNull() ?: 0
            var w = i(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            var h = i(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            if (i(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0) { val t = w; w = h; h = t }
            Media(
                uri.toString(), MediaKind.VIDEO,
                max(100L, r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L),
                w, h, r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null,
            )
        } catch (e: Exception) {
            probeImage(ctx, uri)
        } finally {
            r.release()
        }
    }

    private fun probeImage(ctx: Context, uri: Uri): Media? = runCatching {
        var w = 0; var h = 0
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
            w = info.size.width; h = info.size.height
            d.setTargetSampleSize(max(1, max(w, h) / 64))
        }.recycle()
        Media(uri.toString(), MediaKind.IMAGE, 0, w, h)
    }.getOrNull()

    suspend fun audioDuration(ctx: Context, uri: Uri): Long = withContext(Dispatchers.IO) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        } catch (e: Exception) { 0 } finally { r.release() }
    }

    fun loadBitmap(ctx: Context, uri: String, maxSide: Int = 2048): Bitmap? = runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, Uri.parse(uri))) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val m = max(info.size.width, info.size.height)
            if (m > maxSide) {
                val k = maxSide.toFloat() / m
                d.setTargetSize(max(1, (info.size.width * k).toInt()), max(1, (info.size.height * k).toInt()))
            }
        }.let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
    }.getOrNull()

    fun frame(ctx: Context, uri: String, ms: Long): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, Uri.parse(uri))
            r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
        } catch (e: Exception) { null } finally { r.release() }
    }
}

/** Кэш миниатюр для ленты. Ключ — файл и отсчёт по STEP мс. */
class Thumbnails(private val ctx: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(2))
    private val cache = object : LruCache<String, ImageBitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 2
    }
    private val pending = Collections.synchronizedSet(HashSet<String>())

    /** Растёт при появлении новой миниатюры — таймлайн перерисовывается. */
    val version = mutableIntStateOf(0)

    fun get(media: Media, sourceMs: Long): ImageBitmap? {
        if (media.kind == MediaKind.IMAGE) {
            cache.get(media.uri)?.let { return it }
            request(media.uri) { MediaTools.loadBitmap(ctx, media.uri, 160) }
            return null
        }
        val step = step(media)
        val bucket = (sourceMs / step).coerceIn(0, max(0, (media.durationMs - 1) / step))
        val key = "${media.uri}#$bucket"
        cache.get(key)?.let { return it }
        request(key) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(ctx, Uri.parse(media.uri))
                r.getScaledFrameAtTime(bucket * step * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160)
            } finally { r.release() }
        }
        // Пока грузится — ближайшая готовая.
        for (d in 1L..6L) {
            cache.get("${media.uri}#${bucket - d}")?.let { return it }
            cache.get("${media.uri}#${bucket + d}")?.let { return it }
        }
        return null
    }

    private fun step(m: Media) = when { m.durationMs < 60_000 -> 1000L; m.durationMs < 300_000 -> 2000L; else -> 5000L }

    private fun request(key: String, load: () -> Bitmap?) {
        if (!pending.add(key)) return
        scope.launch {
            val b = runCatching { load() }.getOrNull()
            if (b != null) {
                val small = if (b.config == Bitmap.Config.RGB_565) b else b.copy(Bitmap.Config.RGB_565, false) ?: b
                cache.put(key, small.asImageBitmap())
                withContext(Dispatchers.Main) { version.intValue++ }
                pending.remove(key)
            }
            // При ошибке ключ остаётся в pending: повторять бессмысленно.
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
            val file = File(ctx.cacheDir, "wave_" + Integer.toHexString(uri.hashCode()))
            val peaks = if (file.exists()) file.readBytes().let { b -> FloatArray(b.size) { (b[it].toInt() and 255) / 255f } }
            else runCatching { decode(Uri.parse(uri)) }.getOrDefault(FloatArray(0)).also { p ->
                if (p.isNotEmpty()) file.writeBytes(ByteArray(p.size) { (p[it] * 255).toInt().coerceIn(0, 255).toByte() })
            }
            cache[uri] = peaks
            withContext(Dispatchers.Main) { version.intValue++ }
        }
        return null
    }

    private fun decode(uri: Uri): FloatArray {
        val ex = MediaExtractor()
        ex.setDataSource(ctx, uri, null)
        val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") } ?: return FloatArray(0)
        ex.selectTrack(track)
        val fmt = ex.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        val out = ArrayList<Float>()
        try {
            codec.configure(fmt, null, null, 0)
            codec.start()
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            var peak = 0f
            var count = 0
            val info = MediaCodec.BufferInfo()
            var inDone = false
            while (true) {
                if (!inDone) {
                    val i = codec.dequeueInputBuffer(5000)
                    if (i >= 0) {
                        val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 5000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    val b = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                    b.position(info.offset); b.limit(info.offset + info.size)
                    val per = rate / 50 * ch
                    fun feed(v: Float) {
                        peak = max(peak, abs(v))
                        if (++count >= per) { out += min(1f, peak); peak = 0f; count = 0 }
                    }
                    if (isFloat) { val s = b.asFloatBuffer(); while (s.hasRemaining()) feed(s.get()) }
                    else { val s = b.asShortBuffer(); while (s.hasRemaining()) feed(s.get() / 32768f) }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release(); ex.release()
        }
        val mx = max(.05f, out.maxOrNull() ?: 1f)
        return FloatArray(out.size) { out[it] / mx }
    }
}
