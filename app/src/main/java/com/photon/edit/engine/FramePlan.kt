package com.photon.edit.engine

import com.photon.edit.model.*
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Что именно должно быть на экране в момент t. Один и тот же план используют превью и экспорт. */
class MainItem(val span: ClipSpan, val sourceMs: Long, val localMs: Long)

class LayerItem(val layer: Layer, val localMs: Long, val sourceMs: Long, val anim: AnimState, val still: Boolean = false)

/** beat — секунд с последнего бита (или с начала такта, если биты не найдены). */
class EffectItem(val id: String, val amount: Float, val localSec: Float, val beat: Float, val key: String)

class FramePlan(
    val t: Long,
    val a: MainItem?,
    val b: MainItem?,
    val transition: String,
    val progress: Float,
    val layers: List<LayerItem>,
    val effects: List<EffectItem>,
) {
    fun copyLayers(l: List<LayerItem>) = FramePlan(t, a, b, transition, progress, l, effects)
}

data class AnimState(
    val alpha: Float = 1f,
    val dx: Float = 0f,
    val dy: Float = 0f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val reveal: Float = 1f,   // доля видимых символов («Печать»)
    val wipe: Float = 1f,     // видимая доля по ширине («Шторка»)
)

fun Project.plan(t: Long): FramePlan {
    val tt = t.coerceIn(0, max(0, duration - 1))
    val active = spans.filter { tt >= it.start && tt < it.end }
    val a = active.getOrNull(0)
    val b = active.getOrNull(1)
    val progress = if (a != null && b != null && a.outOverlap > 0)
        ((tt - b.start).toFloat() / a.outOverlap).coerceIn(0f, 1f) else 0f
    val visible = layers.filter { tt >= it.start && tt < it.end }
    return FramePlan(
        t = tt,
        a = a?.let { MainItem(it, it.sourceAt(tt), tt - it.start) },
        b = b?.let { MainItem(it, it.sourceAt(tt), tt - it.start) },
        transition = if (b != null) a!!.clip.transition.id else "none",
        progress = progress,
        layers = visible.filter { it.kind != LayerKind.EFFECT }.map {
            val local = tt - it.start
            LayerItem(it, local, it.sourceAt(tt), it.animAt(local))
        },
        effects = visible.filter { it.kind == LayerKind.EFFECT && it.effectId != null }
            .map {
                val sec = (tt - it.start) / 1000f * it.effectSpeed
                val i = beatTimes.binarySearch(tt).let { n -> if (n >= 0) n else -n - 2 }
                EffectItem(it.effectId!!, it.effectAmount, sec, if (i >= 0) (tt - beatTimes[i]) / 1000f else (sec * 1.8f % 1f) / 1.8f, it.id)
            },
    )
}

fun Layer.sourceAt(t: Long): Long {
    val src = trimStart + ((t - start) * speed).toLong()
    val limit = media?.durationMs?.takeIf { it > 0 } ?: Long.MAX_VALUE
    return src.coerceIn(0, max(0, limit - 1))
}

private fun easeOut(x: Float) = 1f - (1f - x).pow(3)
private fun backOut(x: Float): Float {
    val c = 1.9f
    return 1f + (c + 1f) * (x - 1f).pow(3) + c * (x - 1f).pow(2)
}

/** p: 0 — скрыто, 1 — на месте. */
private fun phase(id: String, p: Float): AnimState {
    val e = easeOut(p)
    val fade = min(1f, p * 2.2f)
    return when (id) {
        "fade" -> AnimState(alpha = e)
        "up" -> AnimState(alpha = fade, dy = (1 - e) * .16f)
        "down" -> AnimState(alpha = fade, dy = -(1 - e) * .16f)
        "left" -> AnimState(alpha = fade, dx = -(1 - e) * .4f)
        "right" -> AnimState(alpha = fade, dx = (1 - e) * .4f)
        "pop" -> AnimState(alpha = fade, scale = max(0f, backOut(p)))
        "zoom" -> AnimState(alpha = fade, scale = 1f + (1 - e) * 1.2f)
        "spin" -> AnimState(alpha = fade, scale = .4f + .6f * e, rotation = (1 - e) * -140f)
        "type" -> AnimState(reveal = p)
        "wipe" -> AnimState(wipe = e)
        else -> AnimState()
    }
}

fun Layer.animAt(local: Long): AnimState {
    var s = AnimState()
    val inMs = min(animInMs, duration)
    val outMs = min(animOutMs, duration)
    if (animIn != "none" && local < inMs) s = phase(animIn, local.toFloat() / inMs)
    val left = duration - local
    if (animOut != "none" && left < outMs) {
        val o = phase(animOut, left.toFloat() / outMs)
        s = AnimState(s.alpha * o.alpha, s.dx + o.dx, s.dy + o.dy, s.scale * o.scale, s.rotation + o.rotation, min(s.reveal, o.reveal), min(s.wipe, o.wipe))
    }
    val sec = local / 1000f
    val w = (sec * 2 * PI).toFloat()
    return when (animLoop) {
        "pulse" -> s.copy(scale = s.scale * (1f + .07f * sin(w * 1.1f)))
        "float" -> s.copy(dy = s.dy + .014f * sin(w * .5f))
        "swing" -> s.copy(rotation = s.rotation + 7f * sin(w * .8f))
        "jitter" -> s.copy(dx = s.dx + .004f * sin(w * 9f), dy = s.dy + .003f * sin(w * 11f + 1f), rotation = s.rotation + 1.4f * sin(w * 7f))
        "blink" -> s.copy(alpha = s.alpha * if (sec * 2f % 1f < .6f) 1f else .15f)
        "spin" -> s.copy(rotation = s.rotation + sec * 90f)
        else -> s
    }
}

/** Громкость клипа основной дорожки: на переходах звук перетекает из клипа в клип. */
fun ClipSpan.gainAt(t: Long): Float {
    if (!clip.audible || t < start || t >= end) return 0f
    var g = clip.volume
    if (inOverlap > 0 && t < start + inOverlap) g *= (t - start).toFloat() / inOverlap
    if (outOverlap > 0 && t > end - outOverlap) g *= (end - t).toFloat() / outOverlap
    return g
}

fun AudioItem.gainAt(t: Long): Float {
    if (t < start || t >= end) return 0f
    var g = volume
    if (fadeInMs > 0 && t - start < fadeInMs) g *= (t - start).toFloat() / fadeInMs
    if (fadeOutMs > 0 && end - t < fadeOutMs) g *= (end - t).toFloat() / fadeOutMs
    return g
}

fun AudioItem.sourceAt(t: Long): Long = (trimStart + ((t - start) * speed).toLong()).coerceIn(trimStart, max(trimStart, trimEnd - 1))

/** Базовый размер слоя в долях ширины/высоты холста при scale = 1. */
fun Layer.baseSize(canvasAspect: Float, measureText: (TextSpec, Float) -> Pair<Float, Float>): Pair<Float, Float> {
    val unitW = if (canvasAspect >= 1f) 1080f * canvasAspect else 1080f
    val unitH = unitW / canvasAspect
    return when (kind) {
        LayerKind.TEXT -> {
            val (w, h) = measureText(text ?: TextSpec(), unitW)
            w / unitW to h / unitH
        }
        LayerKind.STICKER -> {
            val s = 260f
            s / unitW to s / unitH
        }
        else -> {
            val a = media?.aspect ?: 1f
            // Вписать в 62% холста
            var w = unitW * .62f
            var h = w / a
            if (h > unitH * .62f) { h = unitH * .62f; w = h * a }
            w / unitW to h / unitH
        }
    }
}

fun clipBaseSize(mediaAspect: Float, canvasAspect: Float, fill: Boolean): Pair<Float, Float> {
    val wider = mediaAspect > canvasAspect
    return if (wider != fill) 1f to canvasAspect / mediaAspect else mediaAspect / canvasAspect to 1f
}

/** Итоговая поза: ключи + анимация появления/исчезания. Время дробное — нужно для размытия движения. */
fun Layer.poseAtLocal(local: Float, still: Boolean): Pose {
    val p = poseAt(transform, opacity, keys, local)
    if (still) return p
    val a = animAt(local.toLong())
    return Pose(p.tr.copy(x = p.tr.x + a.dx, y = p.tr.y + a.dy, scale = p.tr.scale * a.scale, rotation = p.tr.rotation + a.rotation), p.opacity * a.alpha)
}

fun Clip.poseAtLocal(local: Float): Pose = poseAt(transform, opacity, keys, local)
