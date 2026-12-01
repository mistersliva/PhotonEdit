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

private sealed interface Hit {
    data object Empty : Hit
    data object Ghost : Hit
    data object MuteAll : Hit
    data class Trans(val index: Int) : Hit
    data class Key(val t: Long) : Hit
    data class Item(val sel: Selection) : Hit
    data class Handle(val sel: Selection, val left: Boolean) : Hit
}

private class Reorder(val from: Int, val x: Float, val to: Int, val downX: Float)

@Composable
fun Timeline(vm: EditorViewModel, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val measurer = rememberTextMeasurer(64)
    val decay = rememberSplineBasedDecay<Float>()
    var zoom by remember { mutableFloatStateOf(with(density) { 64.dp.toPx() } / 1000f) } // px на мс
    var scrollY by remember { mutableFloatStateOf(0f) }
    var reorder by remember { mutableStateOf<Reorder?>(null) }
    var snapX by remember { mutableStateOf<Long?>(null) }
    val viewOffset = remember { Animatable(0f) } // мс
    val lanes = remember(vm.project, density) { Lanes(vm.project, density) }
    val curLanes by rememberUpdatedState(lanes)
    val fling = remember { arrayOfNulls<Job>(1) }
    // Выбранный слой всегда виден: прокручиваем дорожки к нему.
    var viewH by remember { mutableIntStateOf(0) }
    LaunchedEffect(vm.selection, viewH) {
        val s = vm.selection ?: return@LaunchedEffect
        val r = lanes.layers[s.id] ?: lanes.audio[s.id] ?: return@LaunchedEffect
        val pad = with(density) { 10.dp.toPx() }
        val to = when {
            r.bottom + pad - scrollY > viewH -> r.bottom + pad - viewH
            r.top - pad - scrollY < lanes.mainTop + lanes.mainH -> r.top - pad - lanes.mainTop - lanes.mainH
            else -> scrollY
        }.coerceIn(0f, max(0f, lanes.height - viewH))
        if (to != scrollY) Animatable(scrollY).animateTo(to) { scrollY = value }
    }
    val icons = remember { listOf("volume", "mute", "motion", "reverse", "transition", "split", "speed", "filters", "music", "mic", "zap", "text", "effects", "image", "film") }
    val painters: Map<String, VectorPainter> = icons.associateWith { rememberVectorPainter(Ico.get(it)) }

    Canvas(
        modifier
            .clipToBounds()
            .onSizeChanged { viewH = it.height }
            .semantics { contentDescription = "Монтажная лента" }
            .pointerInput(Unit) {
                val handleW = 26.dp.toPx()
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fling[0]?.cancel()
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    fun xOf(ms: Float) = w / 2 + (ms - vm.time + viewOffset.value) * zoom
                    fun msAt(x: Float) = (x - w / 2) / zoom + vm.time - viewOffset.value

                    fun rectOf(s: Selection): Rect? {
                        val l = curLanes
                        val r = when (s.kind) {
                            SelKind.CLIP -> vm.project.spanOf(s.id)?.let { Rect(it.visualStart.toFloat(), l.mainTop, it.visualEnd.toFloat(), l.mainTop + l.mainH) }
                            SelKind.LAYER -> l.layers[s.id]
                            SelKind.AUDIO -> l.audio[s.id]
                        } ?: return null
                        // Основная дорожка закреплена, прокручиваются только слои под ней.
                        val dy = if (s.kind == SelKind.CLIP) 0f else scrollY
                        return Rect(xOf(r.left), r.top - dy, xOf(r.right), r.bottom - dy)
                    }

                    fun hit(p: Offset): Hit {
                        vm.selection?.let { s ->
                            rectOf(s)?.let { r ->
                                if ((s.kind == SelKind.CLIP || p.y > curLanes.mainTop + curLanes.mainH) && p.y in r.top - 6 * density.density..r.bottom + 6 * density.density) {
                                    val inner = min(handleW * .45f, r.width * .25f)
                                    if (p.x in r.left - handleW..r.left + inner) return Hit.Handle(s, true)
                                    if (p.x in r.right - inner..r.right + handleW) return Hit.Handle(s, false)
                                }
                            }
                        }
                        // Ромбы ключей на выбранном элементе
                        vm.selection?.let { s ->
                            val r = rectOf(s)
                            if (r != null && p.y in r.center.y..r.bottom + 8 * density.density) {
                                val start = if (s.kind == SelKind.LAYER) vm.selLayer?.start else vm.project.spanOf(s.id)?.start
                                if (start != null) vm.selKeys?.minByOrNull { abs(xOf((start + it.t).toFloat()) - p.x) }?.let { k ->
                                    if (abs(xOf((start + k.t).toFloat()) - p.x) < 14 * density.density) return Hit.Key(start + k.t)
                                }
                            }
                        }
                        if (p.y < curLanes.ruler) return Hit.Empty
                        val l = curLanes
                        val ms = msAt(p.x)
                        if (p.y in l.mainTop..l.mainTop + l.mainH) {
                            val bx = xOf(0f) - 34 * density.density
                            if (vm.project.clips.isNotEmpty() && abs(p.x - bx) < 26 * density.density) return Hit.MuteAll
                            val sp = vm.project.spans
                            for (i in 0 until sp.lastIndex) if (vm.selection?.id != sp[i].clip.id && vm.selection?.id != sp[i + 1].clip.id && abs(xOf(sp[i].visualEnd.toFloat()) - p.x) < 17 * density.density) return Hit.Trans(i)
                            return sp.firstOrNull { ms >= it.visualStart && ms < it.visualEnd }?.let { Hit.Item(Selection(SelKind.CLIP, it.clip.id)) } ?: Hit.Empty
                        }
                        val y = p.y + scrollY
                        val minMs = 22 * density.density / zoom
                        fun inside(r: Rect) = y in r.top..r.bottom && ms >= r.left && ms <= max(r.right, r.left + minMs)
                        l.layers.entries.firstOrNull { inside(it.value) }?.let { return Hit.Item(Selection(SelKind.LAYER, it.key)) }
                        l.audio.entries.firstOrNull { inside(it.value) }?.let { return Hit.Item(Selection(SelKind.AUDIO, it.key)) }
                        l.ghostTop?.let { g -> if (y in g..g + l.ghostH && ms >= 0 && ms <= vm.project.duration) return Hit.Ghost }
                        return Hit.Empty
                    }

                    val target = hit(down.position)
                    var mode = ""
                    var last = down.position
                    val total = { last - down.position }

                    // Фаза определения жеста
                    val decided = try {
                        withTimeout(340) {
                            while (true) {
                                val e = awaitPointerEvent()
                                if (e.changes.count { it.pressed } >= 2) { mode = "zoom"; break }
                                val c = e.changes.firstOrNull { it.id == down.id } ?: e.changes.first()
                                last = c.position
                                if (!c.pressed) { mode = "tap"; break }
                                val d = total()
                                if (d.getDistance() > slop) {
                                    mode = when {
                                        target is Hit.Handle && abs(d.x) > abs(d.y) * .6f -> "trim"
                                        abs(d.y) > abs(d.x) * 1.2f -> "vscroll"
                                        target is Hit.Item && target.sel == vm.selection && target.sel.kind != SelKind.CLIP -> "move"
                                        else -> "scrub"
                                    }
                                    break
                                }
                            }
                            true
                        }
                    } catch (_: PointerEventTimeoutCancellationException) { false }

                    if (!decided) {
                        mode = when {
                            target is Hit.Item && target.sel.kind == SelKind.CLIP && vm.project.clips.size > 1 -> "reorder"
                            target is Hit.Item && target.sel.kind != SelKind.CLIP -> "move"
                            target is Hit.Handle -> "trim"
                            else -> "scrub"
                        }
                        if (mode == "move" || mode == "reorder") haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (mode == "move") vm.select((target as Hit.Item).sel)
                    }
                    if (mode != "tap" && vm.playing) vm.pause()

                    when (mode) {
                        "tap" -> when (target) {
                            is Hit.Trans -> { vm.select(null); vm.transitionIndex = target.index; vm.panel = Panel.TRANSITION }
                            is Hit.Item -> {
                                val same = vm.selection == target.sel
                                vm.select(if (same) null else target.sel)
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            Hit.Ghost -> { vm.select(null); vm.panel = Panel.AUDIO }
                            Hit.MuteAll -> {
                                val mute = vm.project.clips.any { !it.muted }
                                vm.edit { p -> p.copy(clips = p.clips.map { it.copy(muted = mute) }) }
                            }
                            Hit.Empty -> vm.select(null)
                            is Hit.Handle -> Unit
                            is Hit.Key -> { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); vm.seek(target.t) }
                        }

                        "scrub" -> {
                            val vt = VelocityTracker()
                            val t0 = vm.time
                            val x0 = last.x
                            var moved = false
                            while (true) {
                                val e = awaitPointerEvent()
                                if (e.changes.count { it.pressed } >= 2) { mode = "zoom"; break }
                                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                vt.addPosition(c.uptimeMillis, c.position)
                                last = c.position
                                if (abs(last.x - x0) > 1f) moved = true
                                if (moved) vm.seek((t0 - (last.x - x0) / zoom).toLong(), true)
                                c.consume()
                            }
                            if (mode == "scrub" && moved) {
                                val v = -vt.calculateVelocity().x / zoom
                                fling[0] = scope.launch {
                                    if (abs(v) > 300) AnimationState(vm.time.toFloat(), v).animateDecay(decay) {
                                        vm.seek(value.toLong(), true)
                                        if (value < 0 || value > vm.project.duration) cancelAnimation()
                                    }
                                    vm.seek(vm.time)
                                }
                            }
                        }

                        "vscroll" -> {
                            val maxY = max(0f, curLanes.height - h)
                            val y0 = scrollY
                            val py = last.y
                            while (true) {
                                val e = awaitPointerEvent()
                                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                scrollY = (y0 - (c.position.y - py)).coerceIn(0f, maxY)
                                c.consume()
                            }
                        }

                        "reorder" -> {
                            val from = vm.project.clips.indexOfFirst { it.id == (target as Hit.Item).sel.id }
                            val cell = 58 * density.density
                            fun toIndex(x: Float) = (from + ((x - down.position.x) / cell).roundToInt()).coerceIn(0, vm.project.clips.lastIndex)
                            reorder = Reorder(from, down.position.x, from, down.position.x)
                            while (true) {
                                val e = awaitPointerEvent()
                                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                val to = toIndex(c.position.x)
                                if (to != reorder?.to) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                reorder = Reorder(from, c.position.x, to, down.position.x)
                                c.consume()
                            }
                            reorder?.let { r ->
                                val id = vm.project.clips[r.from].id
                                vm.moveClip(r.from, r.to)
                                vm.project.spanOf(id)?.let { vm.seek(it.visualStart + 1) }
                            }
                            reorder = null
                        }

                        "move", "trim" -> {
                            val sel = if (target is Hit.Handle) target.sel else (target as Hit.Item).sel
                            val left = (target as? Hit.Handle)?.left ?: true
                            val p0 = vm.project
                            val time0 = vm.time
                            val stops = snapStops(p0, sel, time0)
                            // Край идёт точно за пальцем, даже если жест начался рывком.
                            val x0 = if (mode == "trim") down.position.x else last.x
                            val snapMs = 9 * density.density / zoom
                            var lastSnap: Long? = null
                            // Палец у края экрана — лента едет сама, чем ближе к краю, тем быстрее.
                            var scrolled = 0f
                            var posX = last.x
                            val zone = 56.dp.toPx()
                            var lastTick = System.nanoTime()
                            val drag = TimelineDrag(vm, sel, left, mode == "move", vm.stretchMode && mode == "trim")
                            vm.beginGesture()

                            fun snap(v: Long): Long {
                                val s = stops.minByOrNull { abs(it - v) }?.takeIf { abs(it - v) < snapMs }
                                if (s != null && s != lastSnap) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                lastSnap = s
                                snapX = s
                                return s ?: v
                            }

                            while (true) {
                                val edge = if (posX > w - zone) ((posX - w + zone) / zone) else if (posX < zone) -((zone - posX) / zone) else 0f
                                val pushing = edge != 0f && abs(posX - x0) > slop
                                val e = if (pushing) withTimeoutOrNull(12) { awaitPointerEvent() } else awaitPointerEvent()
                                val nowTick = System.nanoTime()
                                val dt = min(48f, (nowTick - lastTick) / 1e6f)
                                lastTick = nowTick
                                if (e != null) {
                                    val c = e.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!c.pressed) break
                                    posX = c.position.x
                                    c.consume()
                                }
                                if (pushing) {
                                    val k = edge.coerceIn(-1.2f, 1.2f)
                                    val next = scrolled + k * abs(k) * .7f * density.density * dt / zoom
                                    // Дальше предела материала не едем: край упёрся, и лента стоит.
                                    val (lo, hi) = scrollLimit(vm.project, sel, left, mode == "move", time0, drag.shrink, (posX - w / 2) / zoom, 48 * density.density / zoom)
                                    scrolled = if (k > 0) min(next, max(scrolled, hi)) else max(next, min(scrolled, lo))
                                }
                                val dms = ((posX - x0) / zoom + scrolled).toLong()
                                drag.apply(dms, ::snap)
                                val view = drag.shrink - scrolled
                                if (viewOffset.value != view) scope.launch { viewOffset.snapTo(view) }
                            }
                            snapX = null
                            vm.endGesture()
                            val back = if (sel.kind == SelKind.CLIP && left && mode == "trim") {
                                // Плейхед остаётся на том же материале, вид плавно возвращается.
                                val want = time0 - drag.shrink + scrolled.toLong()
                                vm.seek(want)
                                (vm.time - want).toFloat()
                            } else if (scrolled != 0f) {
                                // Уехали вместе с краем — там и остаёмся, без рывка назад.
                                val want = time0 + scrolled.toLong()
                                vm.seek(want)
                                (vm.time - want).toFloat()
                            } else { vm.seek(vm.time); 0f }
                            scope.launch { viewOffset.snapTo(back); viewOffset.animateTo(0f, spring(stiffness = 500f)) }
                        }
                    }

                    if (mode == "zoom") {
                        val minZ = 6.dp.toPx() / 1000f
                        val maxZ = 520.dp.toPx() / 1000f
                        var size0 = 0f
                        val z0 = zoom
                        while (true) {
                            val e = awaitPointerEvent()
                            if (e.changes.count { it.pressed } < 2) break
                            val s = e.calculateCentroidSize()
                            if (size0 == 0f) size0 = s
                            else if (s > 0f) zoom = (z0 * s / size0).coerceIn(minZ, maxZ)
                            e.changes.forEach { it.consume() }
                        }
                        while (currentEvent.changes.any { it.pressed }) awaitPointerEvent()
                    }
                }
            },
    ) {
        vm.thumbs.version.intValue; vm.waves.version.intValue // перерисовать при догрузке
        val maxY = max(0f, lanes.height - size.height)
        val sy = min(scrollY, maxY)
        val r = reorder
        val ctx = TlDraw(this, vm, lanes, zoom, vm.time.toFloat() - viewOffset.value, sy, measurer, painters)
        if (r != null) ctx.reorder(r.from, r.to, r.x, r.downX) else {
            clipRect(top = lanes.mainTop + lanes.mainH + 3.dp.toPx()) { translate(top = -sy) { ctx.lanes() } }
            ctx.content()
            ctx.ruler()
            snapX?.let { s ->
                val x = ctx.x(s.toFloat())
                drawLine(Ph.amber, Offset(x, lanes.ruler), Offset(x, size.height), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
            }
            ctx.playhead()
        }
    }
}

/** Пределы автопрокрутки, мс: край не должен отстать от пальца больше чем на slack. */
private fun scrollLimit(p: Project, sel: Selection, left: Boolean, move: Boolean, time0: Long, shrink: Long, finger: Float, slack: Float): Pair<Float, Float> {
    val (a, b) = when (sel.kind) {
        SelKind.CLIP -> p.spanOf(sel.id)?.let { it.start to it.end }
        SelKind.LAYER -> p.layers.firstOrNull { it.id == sel.id }?.let { it.start to it.end }
        SelKind.AUDIO -> p.audio.firstOrNull { it.id == sel.id }?.let { it.start to it.end }
    } ?: (0L to 0L)
    if (move) return (if (a <= 0) Float.MAX_VALUE else -Float.MAX_VALUE) to Float.MAX_VALUE
    val at = (if (left) a else b) - time0 + shrink - finger
    return at - slack to at + slack
}
