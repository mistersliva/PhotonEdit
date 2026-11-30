package com.photon.edit.model

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.sin

/** Кривая Безье между двумя ключами, как в After Effects: (0,0) → (1,1). */
@Serializable
data class Ease(val x1: Float = .33f, val y1: Float = .33f, val x2: Float = .67f, val y2: Float = .67f, val hold: Boolean = false) {
    fun at(p: Float): Float {
        if (hold) return 0f
        if (p <= 0f) return 0f
        if (p >= 1f) return 1f
        var lo = 0f
        var hi = 1f
        var u = p
        repeat(18) {
            val x = bez(u, x1, x2)
            if (abs(x - p) < .0005f) return bez(u, y1, y2)
            if (x < p) lo = u else hi = u
            u = (lo + hi) / 2
        }
        return bez(u, y1, y2)
    }

    private fun bez(u: Float, a: Float, b: Float): Float {
        val v = 1 - u
        return 3 * v * v * u * a + 3 * v * u * u * b + u * u * u
    }
}

class EasePreset(val name: String, val ease: Ease)

val easePresets = listOf(
    EasePreset("Линейно", Ease()),
    EasePreset("Плавно", Ease(.42f, 0f, .58f, 1f)),
    EasePreset("Рывок", Ease(.9f, 0f, .1f, 1f)),
    EasePreset("Торможение", Ease(.05f, .75f, .1f, 1f)),
    EasePreset("Разгон", Ease(.8f, 0f, .95f, .3f)),
    EasePreset("Перелёт", Ease(.2f, 0f, .2f, 1.45f)),
    EasePreset("Замах", Ease(.6f, -.4f, .3f, 1f)),
    EasePreset("Отскок", Ease(.6f, -.35f, .25f, 1.45f)),
    EasePreset("Стоп", Ease(hold = true)),
)

/** Ключ хранит сразу всё: положение, размер, поворот, видимость. t — мс от начала элемента. */
@Serializable
data class Keyframe(
    val t: Long,
    val x: Float = 0f,
    val y: Float = 0f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val opacity: Float = 1f,
    val ease: Ease = Ease(.42f, 0f, .58f, 1f),
    val sx: Float = 1f,
    val sy: Float = 1f,
)

data class Pose(val tr: Transform, val opacity: Float)

fun poseAt(base: Transform, opacity: Float, keys: List<Keyframe>, t: Float): Pose {
    if (keys.isEmpty()) return Pose(base, opacity)
    fun of(k: Keyframe) = Pose(base.copy(x = k.x, y = k.y, scale = k.scale, rotation = k.rotation, sx = k.sx, sy = k.sy), k.opacity)
    if (t <= keys.first().t) return of(keys.first())
    if (t >= keys.last().t) return of(keys.last())
    val i = keys.indexOfLast { it.t <= t }
    val a = keys[i]
    val b = keys[i + 1]
    val p = a.ease.at((t - a.t) / max(1f, (b.t - a.t).toFloat()))
    fun l(u: Float, v: Float) = u + (v - u) * p
    return Pose(
        base.copy(x = l(a.x, b.x), y = l(a.y, b.y), scale = max(.001f, l(a.scale, b.scale)), rotation = l(a.rotation, b.rotation), sx = max(.01f, l(a.sx, b.sx)), sy = max(.01f, l(a.sy, b.sy))),
        l(a.opacity, b.opacity).coerceIn(0f, 1f),
    )
}

/** Вставить или заменить ключ; близкие (±25 мс) считаются одним. */
fun List<Keyframe>.upsert(k: Keyframe): List<Keyframe> {
    val old = firstOrNull { abs(it.t - k.t) <= KEY_EPS }
    return (filter { it !== old } + if (old != null) k.copy(t = old.t, ease = old.ease) else k).sortedBy { it.t }
}

const val KEY_EPS = 25L

fun List<Keyframe>.shift(d: Long) = if (isEmpty() || d == 0L) this else map { it.copy(t = it.t + d) }
fun List<Keyframe>.stretch(k: Float) = if (isEmpty() || k == 1f) this else map { it.copy(t = (it.t * k).roundToLong()) }

// ---------- Velocity ----------

/** x — доля исходника 0..1, v — скорость. */
@Serializable
data class SpeedPoint(val x: Float, val v: Float)

class SpeedMap(private val srcLen: Long, private val speed: Float, private val curve: List<SpeedPoint>) {
    private val cum: DoubleArray?
    val duration: Double

    init {
        if (curve.size < 2 || srcLen <= 0) {
            cum = null
            duration = srcLen / speed.toDouble()
        } else {
            val c = DoubleArray(N + 1)
            for (i in 0 until N) c[i + 1] = c[i] + srcLen.toDouble() / N / value((i + .5f) / N)
            cum = c
            duration = c[N]
        }
    }

    private fun value(x: Float): Float {
        if (x <= curve.first().x) return curve.first().v
        if (x >= curve.last().x) return curve.last().v
        val i = curve.indexOfLast { it.x <= x }
        val a = curve[i]
        val b = curve[i + 1]
        val p = (x - a.x) / max(.0001f, b.x - a.x)
        val s = (1 - cos(p * PI.toFloat())) / 2
        return (a.v + (b.v - a.v) * s).coerceIn(.1f, 10f)
    }

    /** Время на ленте → смещение в исходнике, мс. */
    fun toSource(t: Double): Double {
        val c = cum ?: return t * speed
        if (t <= 0) return t * value(0f)
        if (t >= duration) return srcLen + (t - duration) * value(1f)
        var lo = 0
        var hi = N
        while (hi - lo > 1) { val m = (lo + hi) / 2; if (c[m] <= t) lo = m else hi = m }
        val f = (t - c[lo]) / max(1e-9, c[hi] - c[lo])
        return (lo + f) * srcLen / N
    }

    fun speedAt(t: Double): Float = if (cum == null) speed else value((toSource(t) / srcLen).toFloat().coerceIn(0f, 1f))

    private companion object { const val N = 160 }
}

class SpeedPreset(val name: String, val points: List<SpeedPoint>)

private fun pts(vararg v: Pair<Float, Float>) = v.map { SpeedPoint(it.first, it.second) }

val speedPresets = listOf(
    SpeedPreset("Монтаж", pts(0f to 3f, .3f to 3f, .5f to .4f, .7f to 3f, 1f to 3f)),
    SpeedPreset("Герой", pts(0f to 4f, .35f to 3.5f, .45f to .35f, .65f to .35f, .75f to 1f, 1f to 1f)),
    SpeedPreset("Пуля", pts(0f to 5f, .42f to 5f, .46f to .25f, .54f to .25f, .58f to 5f, 1f to 5f)),
    SpeedPreset("Разгон", pts(0f to .4f, .5f to 1f, 1f to 5f)),
    SpeedPreset("Торможение", pts(0f to 5f, .5f to 1f, 1f to .4f)),
    SpeedPreset("Волна", pts(0f to 2.5f, .25f to .5f, .5f to 2.5f, .75f to .5f, 1f to 2.5f)),
    SpeedPreset("Вспышка", pts(0f to 1f, .4f to 1f, .5f to 6f, .6f to 1f, 1f to 1f)),
)

// ---------- Маски, хромакей, смешение ----------

@Serializable
enum class MaskKind(val label: String) { NONE("Нет"), CIRCLE("Круг"), RECT("Прямоугольник"), LINE("Линия"), BAND("Полоса"), HEART("Сердце"), STAR("Звезда") }

@Serializable
data class MaskSpec(
    val kind: MaskKind = MaskKind.NONE,
    val x: Float = 0f, val y: Float = 0f,
    val w: Float = .6f, val h: Float = .6f,
    val rotation: Float = 0f,
    val feather: Float = .05f,
    val invert: Boolean = false,
)

@Serializable
data class ChromaSpec(val color: Long = 0xFF00C83C, val similarity: Float = .35f, val smooth: Float = .15f)

val blendModes = listOf(
    Named("normal", "Обычное"), Named("screen", "Экран"), Named("add", "Сложение"), Named("overlay", "Перекрытие"),
    Named("multiply", "Умножение"), Named("softlight", "Мягкий свет"), Named("dodge", "Осветление"), Named("lighten", "Светлее"),
    Named("darken", "Темнее"), Named("difference", "Разница"), Named("exclusion", "Исключение"),
)

// ---------- Готовые движения ----------

/** Собирает ключи для элемента длиной d мс вокруг исходной позы. beats — доли в мс от начала элемента. */
class MotionPreset(val name: String, val icon: String, val make: (Keyframe, Long, List<Long>) -> List<Keyframe>)

private val punch = Ease(.05f, .8f, .1f, 1f)
private val smooth = Ease(.42f, 0f, .58f, 1f)
private val jerk = Ease(.9f, 0f, .1f, 1f)
private val over = Ease(.2f, 0f, .2f, 1.45f)

val motionPresets = listOf(
    MotionPreset("Удар", "zap") { b, d, _ ->
        listOf(b.copy(t = 0, scale = b.scale * 1.45f, ease = punch), b.copy(t = minOf(d, 420)))
    },
    MotionPreset("Бит-зум", "music") { b, d, beats ->
        val marks = beats.filter { it in 0 until d }.ifEmpty { (0 until d step 500).toList() }
        marks.flatMapIndexed { i, t ->
            val next = marks.getOrElse(i + 1) { d }
            val back = minOf(t + 320, next - 30)
            if (back <= t + 30) listOf(b.copy(t = t, scale = b.scale * 1.18f, ease = punch)) else listOf(b.copy(t = t, scale = b.scale * 1.18f, ease = punch), b.copy(t = back, ease = Ease(hold = true)))
        }
    },
    MotionPreset("Тряска", "glitch") { b, d, _ ->
        val n = (minOf(d, 900) / 45).toInt()
        (0..n).map { i ->
            val k = 1f - i.toFloat() / n
            b.copy(t = i * 45L, x = b.x + sin(i * 2.4f) * .035f * k, y = b.y + cos(i * 3.1f) * .025f * k, rotation = b.rotation + sin(i * 1.9f) * 3f * k, scale = b.scale * (1f + .09f * k), ease = Ease())
        }
    },
    MotionPreset("Рывок", "trending") { b, d, _ ->
        listOf(b.copy(t = 0, scale = b.scale, ease = jerk), b.copy(t = d, scale = b.scale * 1.5f))
    },
    MotionPreset("Влёт", "wind") { b, d, _ ->
        listOf(b.copy(t = 0, x = b.x - 1.1f, rotation = b.rotation - 8f, ease = over), b.copy(t = minOf(d, 620)))
    },
    MotionPreset("Подъём", "up") { b, d, _ ->
        listOf(b.copy(t = 0, y = b.y + .9f, scale = b.scale * .8f, opacity = 0f, ease = over), b.copy(t = minOf(d, 620)))
    },
    MotionPreset("Вихрь", "rotate") { b, d, _ ->
        listOf(b.copy(t = 0, rotation = b.rotation - 200f, scale = b.scale * 2.6f, ease = punch), b.copy(t = minOf(d, 750)))
    },
    MotionPreset("Растяг", "stretch") { b, d, _ ->
        listOf(b.copy(t = 0, sx = b.sx * 2.6f, sy = b.sy * .72f, ease = over), b.copy(t = minOf(d, 560)))
    },
    MotionPreset("Растяг вверх", "stretchv") { b, d, _ ->
        listOf(b.copy(t = 0, sx = b.sx * .72f, sy = b.sy * 2.4f, ease = over), b.copy(t = minOf(d, 560)))
    },
    MotionPreset("Бит-растяг", "stretch") { b, d, beats ->
        val marks = beats.filter { it in 0 until d }.ifEmpty { (0 until d step 500).toList() }
        marks.flatMapIndexed { i, t ->
            val wide = i % 2 == 0
            val hit = b.copy(t = t, sx = b.sx * if (wide) 1.4f else .9f, sy = b.sy * if (wide) .9f else 1.4f, ease = punch)
            val back = minOf(t + 340, marks.getOrElse(i + 1) { d } - 30)
            if (back <= t + 30) listOf(hit) else listOf(hit, b.copy(t = back, ease = Ease(hold = true)))
        }
    },
    MotionPreset("Желе", "anim") { b, d, _ ->
        val n = (minOf(d, 1000) / 125).toInt().coerceAtLeast(1)
        (0..n).map { i ->
            val k = (1f - i.toFloat() / n) * .3f * if (i % 2 == 0) 1f else -1f
            b.copy(t = i * 125L, sx = b.sx * (1 + k), sy = b.sy * (1 - k * .8f), ease = smooth)
        }
    },
    MotionPreset("Наезд", "expand") { b, d, _ -> listOf(b.copy(t = 0, ease = smooth), b.copy(t = d, scale = b.scale * 1.22f)) },
    MotionPreset("Отъезд", "fit") { b, d, _ -> listOf(b.copy(t = 0, scale = b.scale * 1.22f, ease = smooth), b.copy(t = d)) },
    MotionPreset("Качание", "anim") { b, d, _ ->
        (0..(d / 600).toInt()).map { i -> b.copy(t = i * 600L, rotation = b.rotation + if (i % 2 == 0) -4f else 4f, scale = b.scale * 1.12f, ease = smooth) }
    },
    MotionPreset("Вылет", "share") { b, d, _ ->
        listOf(b.copy(t = maxOf(0, d - 450), ease = Ease(.6f, -.4f, .3f, 1f)), b.copy(t = d, x = b.x + 1.1f, rotation = b.rotation + 10f))
    },
)
