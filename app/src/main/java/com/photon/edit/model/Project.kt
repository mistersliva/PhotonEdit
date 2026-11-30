package com.photon.edit.model

import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

fun newId(): String = UUID.randomUUID().toString().take(12)

const val MIN_DURATION = 100L

@Serializable
data class Transform(
    val x: Float = 0f,          // смещение центра в долях ширины холста
    val y: Float = 0f,          // смещение центра в долях высоты холста (вниз положительное)
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    /** Растяг: отдельный множитель по ширине и высоте. */
    val sx: Float = 1f,
    val sy: Float = 1f,
)

@Serializable
data class Adjust(
    val exposure: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val fade: Float = 0f,
    val sharpen: Float = 0f,
    val vignette: Float = 0f,
    val grain: Float = 0f,
) {
    val isNeutral get() = this == NEUTRAL

    companion object {
        val NEUTRAL = Adjust()
    }
}

@Serializable
enum class MediaKind { VIDEO, IMAGE }

@Serializable
data class Media(
    val uri: String,
    val kind: MediaKind,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val hasAudio: Boolean = false,
) {
    val aspect get() = if (width > 0 && height > 0) width.toFloat() / height else 1f
}

@Serializable
data class ReverseInfo(val media: Media, val trimStart: Long, val trimEnd: Long)

@Serializable
data class Transition(val id: String = "none", val durationMs: Long = 600)

@Serializable
data class Clip(
    val id: String = newId(),
    val media: Media,
    val trimStart: Long = 0,
    val trimEnd: Long,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val muted: Boolean = false,
    val transform: Transform = Transform(),
    val fill: Boolean = false,
    val filterId: String = "none",
    val filterAmount: Float = 1f,
    val adjust: Adjust = Adjust(),
    /** Переход к следующему клипу. */
    val transition: Transition = Transition(),
    val opacity: Float = 1f,
    val keys: List<Keyframe> = emptyList(),
    val motionBlur: Float = 0f,
    /** Размытие по движению внутри самого видео. */
    val flowBlur: Float = 0f,
    /** Кривая скорости (velocity). Пусто — постоянная speed. */
    val curve: List<SpeedPoint> = emptyList(),
    val mask: MaskSpec = MaskSpec(),
    val chroma: ChromaSpec? = null,
    /** Исходник до реверса, чтобы вернуть как было. */
    val reversedFrom: ReverseInfo? = null,
) {
    val map: SpeedMap by lazy(LazyThreadSafetyMode.PUBLICATION) { SpeedMap(trimEnd - trimStart, speed, curve) }
    val duration: Long get() = max(MIN_DURATION, map.duration.roundToLong())
    val audible get() = media.hasAudio && !muted && volume > 0f
}

@Serializable
enum class LayerKind { TEXT, STICKER, MEDIA, EFFECT }

@Serializable
data class TextSpec(
    val text: String = "Текст",
    val font: String = "onest",
    val color: Long = 0xFFFFFFFF,
    val strokeColor: Long = 0xFF000000,
    val strokeWidth: Float = 0f,       // 0..1
    val bgColor: Long = 0x00000000,
    val bgRadius: Float = 0.35f,
    val shadow: Float = 0f,            // 0..1
    val shadowColor: Long = 0xFF000000,
    val glow: Boolean = false,
    val align: Int = 1,                // 0 слева, 1 центр, 2 справа
    val letterSpacing: Float = 0f,
    val lineHeight: Float = 1f,
    val size: Float = 84f,             // в единицах холста, короткая сторона = 1080
    val uppercase: Boolean = false,
)

@Serializable
data class Layer(
    val id: String = newId(),
    val kind: LayerKind,
    val start: Long,
    val duration: Long,
    val transform: Transform = Transform(),
    val opacity: Float = 1f,
    val text: TextSpec? = null,
    val emoji: String? = null,
    val media: Media? = null,
    val trimStart: Long = 0,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val corner: Float = 0f,
    val filterId: String = "none",
    val filterAmount: Float = 1f,
    val adjust: Adjust = Adjust(),
    val effectId: String? = null,
    val effectAmount: Float = 0.6f,
    val animIn: String = "none",
    val animInMs: Long = 500,
    val animOut: String = "none",
    val animOutMs: Long = 500,
    val animLoop: String = "none",
    val keys: List<Keyframe> = emptyList(),
    val motionBlur: Float = 0f,
    val blend: String = "normal",
    val mask: MaskSpec = MaskSpec(),
    val chroma: ChromaSpec? = null,
    val effectSpeed: Float = 1f,
    val reversedFrom: ReverseInfo? = null,
    val shape: String? = null,
    val shapeColor: Long = 0xFFF6F2EA,
) {
    val end get() = start + duration
    val isVideo get() = media?.kind == MediaKind.VIDEO
    val trimEnd get() = trimStart + (duration * speed).roundToLong()
    val audible get() = isVideo && media!!.hasAudio && volume > 0f
}

@Serializable
enum class AudioKind { MUSIC, VOICE, SFX, EXTRACTED }

@Serializable
data class AudioItem(
    val id: String = newId(),
    val kind: AudioKind,
    val uri: String,
    val name: String,
    val sourceMs: Long,
    val start: Long,
    val trimStart: Long = 0,
    val trimEnd: Long,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val fadeInMs: Long = 0,
    val fadeOutMs: Long = 0,
    /** Биты, мс в исходном файле. */
    val beats: List<Long> = emptyList(),
) {
    val duration: Long get() = max(MIN_DURATION, ((trimEnd - trimStart) / speed).roundToLong())
    val end get() = start + duration
}

@Serializable
enum class Ratio(val label: String, val w: Int, val h: Int, val hint: String) {
    R9_16("9:16", 9, 16, "Вертикаль"),
    R16_9("16:9", 16, 9, "Широкое"),
    R1_1("1:1", 1, 1, "Квадрат"),
    R4_5("4:5", 4, 5, "Лента"),
    R3_4("3:4", 3, 4, "Портрет"),
    R4_3("4:3", 4, 3, "Классика"),
    R21_9("21:9", 21, 9, "Кино");

    val value get() = w.toFloat() / h

    companion object {
        fun closest(aspect: Float): Ratio = entries.minBy { kotlin.math.abs(kotlin.math.ln(it.value / aspect)) }
    }
}

@Serializable
enum class BgKind { COLOR, BLUR }

@Serializable
data class Background(val kind: BgKind = BgKind.COLOR, val color: Long = 0xFF000000, val blur: Float = 0.6f)

/** Положение клипа на основной дорожке с учётом нахлёста переходов. */
class ClipSpan(
    val clip: Clip,
    val index: Int,
    val start: Long,
    val end: Long,
    val inOverlap: Long,
    val outOverlap: Long,
) {
    fun sourceAt(t: Long): Long =
        (clip.trimStart + clip.map.toSource((t - start).toDouble()).toLong()).coerceIn(clip.trimStart, max(clip.trimStart, clip.trimEnd - 1))

    /** Границы блока на таймлайне: середины нахлёстов, чтобы блоки стояли встык. */
    val visualStart get() = start + inOverlap / 2
    val visualEnd get() = end - outOverlap / 2
}

@Serializable
data class Project(
    val id: String = newId(),
    val name: String = "Новый проект",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val ratio: Ratio = Ratio.R9_16,
    val background: Background = Background(),
    val clips: List<Clip> = emptyList(),
    val layers: List<Layer> = emptyList(),
    val audio: List<AudioItem> = emptyList(),
) {
    val spans: List<ClipSpan> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val out = ArrayList<ClipSpan>(clips.size)
        var t = 0L
        var inOverlap = 0L
        clips.forEachIndexed { i, c ->
            val next = clips.getOrNull(i + 1)
            val overlap = if (next != null && c.transition.id != "none")
                min(c.transition.durationMs, min(c.duration, next.duration) / 2) else 0L
            out += ClipSpan(c, i, t, t + c.duration, inOverlap, overlap)
            t += c.duration - overlap
            inOverlap = overlap
        }
        out
    }

    val duration: Long
        get() = spans.lastOrNull()?.end
            ?: max(layers.maxOfOrNull { it.end } ?: 0L, audio.maxOfOrNull { it.end } ?: 0L)

    /** Биты всех музыкальных дорожек на ленте. */
    val beatTimes: List<Long> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        audio.flatMap { a -> a.beats.filter { it in a.trimStart until a.trimEnd }.map { a.start + ((it - a.trimStart) / a.speed).toLong() } }.distinct().sorted()
    }

    fun spanOf(id: String) = spans.firstOrNull { it.clip.id == id }

    /** Главный клип в момент t (на переходе — тот, чья половина сейчас). */
    fun spanAt(t: Long): ClipSpan? =
        spans.firstOrNull { t >= it.visualStart && t < it.visualEnd } ?: if (t >= duration) spans.lastOrNull() else spans.firstOrNull()

    fun canvas(shortSide: Int): Pair<Int, Int> {
        val r = ratio.value
        val (w, h) = if (r >= 1f) (shortSide * r).toInt() to shortSide else shortSide to (shortSide / r).toInt()
        return (w / 2 * 2) to (h / 2 * 2)
    }
}

fun formatTime(ms: Long, tenths: Boolean = false): String {
    val t = max(0, ms)
    val m = t / 60000
    val s = t / 1000 % 60
    return if (tenths) "%d:%02d.%d".format(m, s, t / 100 % 10) else "%d:%02d".format(m, s)
}

/**
 * Все стыки на биты: каждый клип длится every долей, середина перехода попадает ровно в бит.
 * trans — какие переходы ставить по очереди (пусто — обычные склейки).
 */
fun Project.onBeats(beats: List<Long>, every: Int, trans: List<String>): Project {
    if (beats.size < 2 || clips.size < 2) return this
    val step = beats.zipWithNext { a, b -> b - a }.sorted().let { it[it.size / 2] }
    val ov = if (trans.isEmpty()) 0L else (step * .4f).toLong().coerceIn(100, 500)
    var start = 0L
    var inOv = 0L
    val out = ArrayList<Clip>(clips.size)
    clips.forEachIndexed { i, c ->
        val next = clips.getOrNull(i + 1) ?: run { out += c.copy(transition = Transition()); return@forEachIndexed }
        // Короткий сосед сжал бы нахлёст и сдвинул середину с бита; чётный — чтобы она была целой.
        val o = min(ov, next.duration / 2) / 2 * 2
        val ratio = (c.trimEnd - c.trimStart).toDouble() / c.duration
        val room = if (c.media.kind == MediaKind.IMAGE) 60_000L else ((c.media.durationMs - c.trimStart) / ratio).toLong()
        val seen = start + inOv / 2   // с этого момента клип главный
        val after = beats.filter { it >= seen + max(MIN_DURATION, step * 65 / 100) }
        val want = after.getOrNull(every - 1)
        val half = if (o >= 40) o / 2 else 0L
        val beat = after.lastOrNull { (want == null || it <= want) && it - start + half <= room }
        val d = if (beat != null) beat + half - start else c.duration
        val n = if (beat != null) c.copy(trimEnd = c.trimStart + (d * ratio).roundToLong()) else c
        val use = if (beat != null && o >= 40) o else 0L
        out += n.copy(transition = if (use > 0) Transition(trans[i % trans.size], use) else Transition())
        start += n.duration - use
        inOv = use
    }
    return copy(clips = out)
}
