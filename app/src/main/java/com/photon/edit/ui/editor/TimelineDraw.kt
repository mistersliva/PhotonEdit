package com.photon.edit.ui.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.photon.edit.model.*
import com.photon.edit.ui.Ico
import com.photon.edit.ui.Ph
import com.photon.edit.ui.Type
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

fun layerColor(k: LayerKind) = when (k) {
    LayerKind.TEXT -> Ph.amber
    LayerKind.STICKER -> Ph.coral
    LayerKind.MEDIA -> Ph.blue
    LayerKind.EFFECT -> Ph.violet
}

fun audioColor(k: AudioKind) = if (k == AudioKind.VOICE) Ph.lime else Ph.teal

/** Геометрия дорожек в px, без учёта горизонтального положения. */
class Lanes(p: Project, d: Density) {
    val ruler = with(d) { 24.dp.toPx() }
    val mainH = with(d) { 56.dp.toPx() }
    private val layerH = with(d) { 30.dp.toPx() }
    private val audioH = with(d) { 36.dp.toPx() }
    private val gap = with(d) { 6.dp.toPx() }
    val mainTop = ruler
    val layers = HashMap<String, Rect>()   // left/right заполняются в мс
    val audio = HashMap<String, Rect>()
    val ghostTop: Float?
    val height: Float

    init {
        var y = mainTop + mainH + gap * 1.6f
        fun pack(items: List<Triple<String, Long, Long>>, h: Float, out: HashMap<String, Rect>) {
            val ends = ArrayList<Long>()
            for ((id, s, e) in items.sortedWith(compareBy({ it.second }, { it.first }))) {
                var lane = ends.indexOfFirst { it <= s }
                if (lane < 0) { lane = ends.size; ends += 0L }
                ends[lane] = e
                val top = y + lane * (h + gap)
                out[id] = Rect(s.toFloat(), top, e.toFloat(), top + h)
            }
            y += ends.size * (h + gap)
        }
        pack(p.layers.filter { it.kind == LayerKind.EFFECT }.map { Triple(it.id, it.start, it.end) }, layerH, layers)
        pack(p.layers.filter { it.kind == LayerKind.TEXT }.map { Triple(it.id, it.start, it.end) }, layerH, layers)
        pack(p.layers.filter { it.kind == LayerKind.STICKER || it.kind == LayerKind.MEDIA }.map { Triple(it.id, it.start, it.end) }, layerH, layers)
        ghostTop = if (p.audio.isEmpty() && p.clips.isNotEmpty()) y.also { y += audioH + gap } else null
        pack(p.audio.map { Triple(it.id, it.start, it.end) }, audioH, audio)
        height = y + gap
    }

    val ghostH get() = audioH
}

class TlDraw(
    val d: DrawScope, val vm: EditorViewModel, val lanes: Lanes, val zoom: Float, val time: Float, val sy: Float,
    val tm: TextMeasurer, val icons: Map<String, VectorPainter>,
    /** Где на экране момент time. На телефоне это центр под лучом. */
    val anchor: Float = d.size.width / 2,
) {
    private val w = d.size.width
    private val p = vm.project
    private fun px(v: Float) = v * d.density
    fun x(ms: Float) = anchor + (ms - time) * zoom

    private fun icon(name: String, cx: Float, cy: Float, s: Float, c: Color) = with(d) {
        val painter = icons[name] ?: return@with
        translate(cx - s / 2, cy - s / 2) { with(painter) { draw(Size(s, s), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(c)) } }
    }

    private fun label(s: String, x: Float, cy: Float, maxW: Float, c: Color, style: androidx.compose.ui.text.TextStyle = Type.small) {
        if (maxW < px(14f)) return
        val l = tm.measure(s, style, TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = maxW.toInt()))
        d.drawText(l, c, Offset(x, cy - l.size.height / 2f))
    }

    fun ruler() = with(d) {
        drawRect(Ph.ink, Offset.Zero, Size(w, lanes.ruler))
        val steps = longArrayOf(100, 200, 500, 1000, 2000, 5000, 10000, 15000, 30000, 60000, 120000, 300000)
        val step = steps.firstOrNull { it * zoom > px(64f) } ?: 600000L
        val first = max(0L, ((time - anchor / zoom) / step).toLong() - 1)
        var i = first
        while (true) {
            val ms = i * step
            val cx = x(ms.toFloat())
            if (cx > w || ms > p.duration + step * 40) break
            val t = if (step < 1000) formatTime(ms, true) else formatTime(ms)
            val l = tm.measure(t, Type.small.copy(fontFeatureSettings = "tnum"))
            drawText(l, Ph.text3, Offset(cx - l.size.width / 2f, (lanes.ruler - l.size.height) / 2))
            for (k in 1..3) drawCircle(Ph.s4, px(1.1f), Offset(cx + step * zoom * k / 4f, lanes.ruler / 2))
            i++
        }
    }

    fun content() = with(d) {
        val top = lanes.mainTop
        val h = lanes.mainH
        val spans = p.spans
        if (spans.isNotEmpty()) {
            val bx = x(0f) - px(34f)
            val muted = p.clips.all { it.muted }
            drawRoundRect(Ph.s2, Offset(bx - px(22f), top + px(6f)), Size(px(44f), h - px(12f)), CornerRadius(px(12f)))
            icon(if (muted) "mute" else "volume", bx, top + h / 2, px(19f), if (muted) Ph.text3 else Ph.text)
        }
        // Выбранный клип рисуем последним, чтобы соседи не закрывали ручки.
        for (s in spans.sortedBy { it.clip.id == vm.selection?.id }) clipBlock(s, top, h)
        for (i in 0 until spans.lastIndex) {
            val cx = x(spans[i].visualEnd.toFloat())
            if (cx < -px(40f) || cx > w + px(40f)) continue
            // У выбранного клипа на стыке ручка обрезки — кнопку перехода прячем.
            if (vm.selection?.id == spans[i].clip.id || vm.selection?.id == spans[i + 1].clip.id) continue
            val on = spans[i].outOverlap > 0
            val active = vm.panel == Panel.TRANSITION && vm.transitionIndex == i
            val c = Offset(cx, top + h / 2)
            val sz = px(24f)
            drawRoundRect(Ph.ink, Offset(c.x - sz / 2 - px(2f), c.y - sz / 2 - px(2f)), Size(sz + px(4f), sz + px(4f)), CornerRadius(px(9f)))
            drawRoundRect(if (on || active) Ph.light else Ph.s4, Offset(c.x - sz / 2, c.y - sz / 2), Size(sz, sz), CornerRadius(px(8f)))
            if (on) icon("transition", c.x, c.y, px(15f), Ph.ink)
            else drawLine(if (active) Ph.ink else Ph.text2, Offset(c.x, c.y - px(5f)), Offset(c.x, c.y + px(5f)), px(2f), StrokeCap.Round)
        }
    }

    fun lanes() = with(d) {
        for (l in p.layers) layerBlock(l)
        lanes.ghostTop?.let { g ->
            val a = x(0f); val b = x(p.duration.toFloat())
            val path = Path().apply { addRoundRect(RoundRect(a, g, b, g + lanes.ghostH, CornerRadius(px(10f)))) }
            drawPath(path, Ph.s1)
            val lx = max(a, 0f) + px(12f)
            clipRect(a, g, b, g + lanes.ghostH) {
                icon("music", lx + px(8f), g + lanes.ghostH / 2, px(15f), Ph.text3)
                label("Добавить звук", lx + px(24f), g + lanes.ghostH / 2, b - lx, Ph.text3, Type.label)
            }
        }
        for (a in p.audio) audioBlock(a)
    }

    private fun clipBlock(s: ClipSpan, top: Float, h: Float) = with(d) {
        val a = x(s.visualStart.toFloat()) + px(1f)
        val b = x(s.visualEnd.toFloat()) - px(1f)
        if (b < -px(30f) || a > w + px(30f)) return@with
        val c = s.clip
        val selected = vm.selection == Selection(SelKind.CLIP, c.id)
        val r = CornerRadius(if (selected) 0f else px(9f))
        val path = Path().apply { addRoundRect(RoundRect(a, top, max(a + 1f, b), top + h, r)) }
        clipPath(path) {
            drawRect(Ph.s2, Offset(a, top), Size(b - a, h))
            val tw = h
            val first = max(0, floor((0f - a) / tw).toInt())
            var i = first
            while (true) {
                val tx = a + i * tw
                if (tx > b || tx > w) break
                val ms = s.visualStart + ((i + .5f) * tw / zoom).toLong()
                val img = vm.thumbs.get(c.media, s.sourceAt(min(ms, s.end)))
                if (img != null) {
                    val side = min(img.width, img.height)
                    drawImage(img, IntOffset((img.width - side) / 2, (img.height - side) / 2), IntSize(side, side), IntOffset(tx.roundToInt(), top.roundToInt()), IntSize(tw.roundToInt() + 1, h.roundToInt()))
                }
                i++
            }
            // Плашки состояния
            val badges = buildList {
                if (c.muted && c.media.hasAudio) add("mute" to "")
                if (c.curve.isNotEmpty()) add("motion" to "") else if (c.speed != 1f) add("speed" to "${trimNum(c.speed)}×")
                if (c.reversedFrom != null) add("reverse" to "")
                if (c.filterId != "none") add("filters" to "")
            }
            if (selected || badges.isNotEmpty()) {
                var bx = max(a, 0f) + px(6f)
                val by = top + px(6f)
                val bh = px(18f)
                val list = if (selected) listOf("" to formatTime(c.duration, true)) + badges else badges
                for ((ic, t) in list) {
                    val m = if (t.isNotEmpty()) tm.measure(t, Type.small.copy(fontFeatureSettings = "tnum")) else null
                    val bw = (m?.size?.width ?: 0) + (if (ic.isNotEmpty()) px(13f) else 0f) + px(9f) + if (ic.isNotEmpty() && m != null) px(3f) else 0f
                    if (bx + bw > b) break
                    drawRoundRect(Color(0xB30B0C0E), Offset(bx, by), Size(bw, bh), CornerRadius(px(6f)))
                    var ix = bx + px(4.5f)
                    if (ic.isNotEmpty()) { icon(ic, ix + px(6.5f), by + bh / 2, px(12f), Ph.text); ix += px(16f) }
                    if (m != null) drawText(m, Ph.text, Offset(ix, by + (bh - m.size.height) / 2))
                    bx += bw + px(4f)
                }
            }
        }
        if (selected) frame(a, top, b, top + h, if (vm.stretchMode) Ph.amber else Ph.light)
        keyMarks(c.keys, s.start, a, b, top + h, selected)
    }

    private fun layerBlock(l: Layer) = with(d) {
        val lr = lanes.layers[l.id] ?: return@with
        val a = x(lr.left); val b = max(x(lr.right), a + px(6f))
        if (b < -px(30f) || a > w + px(30f)) return@with
        val col = layerColor(l.kind)
        val selected = vm.selection == Selection(SelKind.LAYER, l.id)
        val h = lr.height
        val path = Path().apply { addRoundRect(RoundRect(a, lr.top, b, lr.bottom, CornerRadius(if (selected) 0f else px(8f)))) }
        clipPath(path) {
            drawRect(Ph.ink, Offset(a, lr.top), Size(b - a, h))
            drawRect(col.copy(alpha = if (selected) 1f else .24f), Offset(a, lr.top), Size(b - a, h))
            if (!selected) drawRect(col, Offset(a, lr.top), Size(px(3f), h))
            val fg = if (selected) Ph.ink else col
            var tx = max(a, 0f) + px(10f)
            when (l.kind) {
                LayerKind.MEDIA -> l.media?.let { m ->
                    vm.thumbs.get(m, l.trimStart)?.let { img ->
                        val side = min(img.width, img.height)
                        drawImage(img, IntOffset((img.width - side) / 2, (img.height - side) / 2), IntSize(side, side), IntOffset(tx.toInt() - px(4f).toInt(), (lr.top + px(3f)).toInt()), IntSize((h - px(6f)).toInt(), (h - px(6f)).toInt()))
                    }
                    tx += h - px(4f)
                    label(if (m.kind == MediaKind.VIDEO) "Видео" else "Фото", tx, lr.center.y, b - tx - px(4f), fg)
                }
                LayerKind.STICKER -> label(l.emoji ?: "", tx, lr.center.y, b - tx, fg, Type.label)
                LayerKind.TEXT -> {
                    icon("text", tx + px(6f), lr.center.y, px(13f), fg)
                    label(l.text?.text?.replace('\n', ' ') ?: "", tx + px(18f), lr.center.y, b - tx - px(22f), fg)
                }
                LayerKind.EFFECT -> {
                    icon("effects", tx + px(6f), lr.center.y, px(13f), fg)
                    label(Effects.name(l.effectId), tx + px(18f), lr.center.y, b - tx - px(22f), fg)
                }
            }
            // Метки анимации входа и выхода
            if (l.animIn != "none") drawRect(fg.copy(alpha = .3f), Offset(a, lr.bottom - px(3f)), Size(min(l.animInMs, l.duration) * zoom, px(3f)))
            if (l.animOut != "none") { val ww = min(l.animOutMs, l.duration) * zoom; drawRect(fg.copy(alpha = .3f), Offset(b - ww, lr.bottom - px(3f)), Size(ww, px(3f))) }
        }
        if (selected) frame(a, lr.top, b, lr.bottom, if (vm.stretchMode) Ph.amber else Ph.light)
        keyMarks(l.keys, l.start, a, b, lr.bottom, selected)
    }

    private fun audioBlock(s: AudioItem) = with(d) {
        val lr = lanes.audio[s.id] ?: return@with
        val a = x(lr.left); val b = max(x(lr.right), a + px(6f))
        if (b < -px(30f) || a > w + px(30f)) return@with
        val col = audioColor(s.kind)
        val selected = vm.selection == Selection(SelKind.AUDIO, s.id)
        val h = lr.height
        val path = Path().apply { addRoundRect(RoundRect(a, lr.top, b, lr.bottom, CornerRadius(if (selected) 0f else px(9f)))) }
        clipPath(path) {
            drawRect(Ph.ink, Offset(a, lr.top), Size(b - a, h))
            drawRect(col.copy(alpha = if (selected) .34f else .2f), Offset(a, lr.top), Size(b - a, h))
            val peaks = vm.waves.get(s.uri)
            if (peaks != null && peaks.isNotEmpty()) {
                val step = px(3f)
                var xx = max(a, floor(0f / step) * step)
                xx = a + floor((xx - a) / step) * step
                val base = lr.bottom - px(3f)
                val maxH = h - px(16f)
                while (xx < b && xx < w) {
                    val ms = s.trimStart + (xx - a) / zoom * s.speed
                    val i0 = (ms / 20f).toInt()
                    val i1 = max(i0 + 1, ((ms + step / zoom * s.speed) / 20f).toInt())
                    var pk = 0f
                    for (k in i0 until min(i1, peaks.size)) if (k >= 0) pk = max(pk, peaks[k])
                    val rel = ((xx - a) / zoom).toLong()
                    var g = s.volume
                    if (s.fadeInMs > 0 && rel < s.fadeInMs) g *= rel.toFloat() / s.fadeInMs
                    val left = s.duration - rel
                    if (s.fadeOutMs > 0 && left < s.fadeOutMs) g *= left.toFloat() / s.fadeOutMs
                    val bh = max(px(1.5f), min(1f, pk * g) * maxH)
                    drawRoundRect(col.copy(alpha = .9f), Offset(xx, base - bh), Size(px(2f), bh), CornerRadius(px(1f)))
                    xx += step
                }
            }
            for (bt in s.beats) if (bt in s.trimStart..s.trimEnd) {
                val cx = a + (bt - s.trimStart) / s.speed * zoom
                if (cx > -4f && cx < w + 4f) drawCircle(Ph.amber, px(2.4f), Offset(cx, lr.bottom - px(4f)))
            }
            val tx = max(a, 0f) + px(8f)
            icon(when (s.kind) { AudioKind.VOICE -> "mic"; AudioKind.SFX -> "zap"; else -> "music" }, tx + px(5f), lr.top + px(9f), px(11f), Ph.text)
            label(s.name, tx + px(15f), lr.top + px(9f), b - tx - px(20f), Ph.text)
        }
        if (selected) frame(a, lr.top, b, lr.bottom, if (vm.stretchMode) Ph.amber else Ph.light)
    }

    /**
     * Рамка выбора одним цельным контуром: внешний прямоугольник вместе с ручками минус окно клипа.
     * Так между рамкой и ручкой не остаётся щелей на скруглениях.
     */
    private fun frame(a: Float, t: Float, b: Float, bt: Float, c: Color) = with(d) {
        val hw = px(15f)
        val line = px(2.5f)
        val path = Path().apply {
            fillType = PathFillType.EvenOdd
            addRoundRect(RoundRect(a - hw, t - line, b + hw, bt + line, CornerRadius(px(10f))))
            addRoundRect(RoundRect(a, t, b, bt, CornerRadius(px(4f))))
        }
        drawPath(path, c)
        val ch = min(px(9f), (bt - t) / 4.5f)
        for (cx in listOf(a - hw / 2, b + hw / 2))
            drawLine(Ph.ink.copy(alpha = .85f), Offset(cx, (t + bt) / 2 - ch), Offset(cx, (t + bt) / 2 + ch), px(2.5f), StrokeCap.Round)
    }

    /** Ромбы ключевых кадров по нижнему краю блока. */
    private fun keyMarks(keys: List<Keyframe>, start: Long, a: Float, b: Float, bottom: Float, selected: Boolean) = with(d) {
        val s = px(if (selected) 6f else 3.5f)
        val y = bottom - px(if (selected) 8f else 5f)
        for (k in keys) {
            val cx = x((start + k.t).toFloat())
            if (cx < a - 2f || cx > b + 2f || cx < -20f || cx > w + 20f) continue
            val here = selected && abs(start + k.t - vm.time) <= KEY_EPS
            fun rhomb(q: Float) = Path().apply { moveTo(cx, y - q); lineTo(cx + q, y); lineTo(cx, y + q); lineTo(cx - q, y); close() }
            drawPath(rhomb(s + px(1.5f)), Ph.ink)
            drawPath(rhomb(s), if (here) Ph.light else Ph.amber)
        }
    }

    /** Плейхед — луч света с мягким ореолом. */
    fun playhead(cx: Float = w / 2) = with(d) {
        val g = px(16f)
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = .13f), Color.Transparent), cx - g, cx + g), Offset(cx - g, lanes.ruler), Size(g * 2, size.height - lanes.ruler))
        drawLine(Color.Black.copy(alpha = .35f), Offset(cx, px(8f)), Offset(cx, size.height), px(4f))
        drawLine(Color.White, Offset(cx, px(8f)), Offset(cx, size.height), px(2f), StrokeCap.Round)
        drawRoundRect(Color.White, Offset(cx - px(4.5f), px(4f)), Size(px(9f), px(13f)), CornerRadius(px(4.5f)))
    }

    fun reorder(from: Int, to: Int, fx: Float, downX: Float) = with(d) {
        val cell = px(58f)
        val side = px(52f)
        val top = lanes.mainTop + px(8f)
        val x0 = fx
        val order = p.clips.indices.toMutableList().apply { add(to, removeAt(from)) }
        // Ряд закреплён так, чтобы исходная ячейка была под местом касания.
        val base = downX - from * cell
        label("Перетащите клип на новое место", px(20f), px(12f), w - px(40f), Ph.text2, Type.label)
        order.forEachIndexed { i, idx ->
            if (idx == from) {
                drawRoundRect(Ph.s2, Offset(base + i * cell - side / 2, top), Size(side, side), CornerRadius(px(10f)))
            } else square(p.clips[idx], base + i * cell - side / 2, top, side, .75f)
        }
        rotate(2f, Offset(x0, top + side / 2)) {
            val s2 = side * 1.16f
            square(p.clips[from], x0 - s2 / 2, top - px(6f), s2, 1f)
            drawRoundRect(Ph.light, Offset(x0 - s2 / 2, top - px(6f)), Size(s2, s2), CornerRadius(px(11f)), style = Stroke(px(2f)))
        }
    }

    private fun square(c: Clip, x: Float, y: Float, s: Float, alpha: Float) = with(d) {
        val path = Path().apply { addRoundRect(RoundRect(x, y, x + s, y + s, CornerRadius(px(10f)))) }
        clipPath(path) {
            drawRect(Ph.s3, Offset(x, y), Size(s, s))
            vm.thumbs.get(c.media, c.trimStart)?.let { img ->
                val side = min(img.width, img.height)
                drawImage(img, IntOffset((img.width - side) / 2, (img.height - side) / 2), IntSize(side, side), IntOffset(x.toInt(), y.toInt()), IntSize(s.toInt() + 1, s.toInt() + 1), alpha = alpha)
            }
        }
    }
}

fun trimNum(v: Float): String = "%.2f".format(java.util.Locale.US, v).trimEnd('0').trimEnd('.')
