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
private class Lanes(p: Project, d: Density) {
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
                            var shrink = 0L
                            // Палец у края экрана — лента едет сама, чем ближе к краю, тем быстрее.
                            var scrolled = 0f
                            var posX = last.x
                            val zone = 56.dp.toPx()
                            var lastTick = System.nanoTime()
                            val stretch = vm.stretchMode && mode == "trim"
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
                                    val (lo, hi) = scrollLimit(vm.project, sel, left, mode == "move", time0, shrink, (posX - w / 2) / zoom, 48 * density.density / zoom)
                                    scrolled = if (k > 0) min(next, max(scrolled, hi)) else max(next, min(scrolled, lo))
                                }
                                val dms = ((posX - x0) / zoom + scrolled).toLong()
                                if (mode == "move") when (sel.kind) {
                                    SelKind.LAYER -> p0.layers.first { it.id == sel.id }.let { l ->
                                        val a = snap(l.start + dms)
                                        val b = if (a != l.start + dms) a else snap(l.end + dms) - l.duration
                                        vm.layer(sel.id) { it.copy(start = max(0, b)) }
                                    }
                                    SelKind.AUDIO -> p0.audio.first { it.id == sel.id }.let { l ->
                                        val a = snap(l.start + dms)
                                        val b = if (a != l.start + dms) a else snap(l.end + dms) - l.duration
                                        vm.audio(sel.id) { it.copy(start = max(0, b)) }
                                    }
                                    else -> Unit
                                } else when (sel.kind) {
                                    SelKind.CLIP -> if (stretch) {
                                        val s = p0.spanOf(sel.id)!!
                                        val o = s.clip
                                        if (left) {
                                            val d = o.duration - (snap(s.start + dms) - s.start)
                                            vm.clip(sel.id) { vm.stretched(o, d) }
                                            vm.project.spanOf(sel.id)?.let { n -> shrink = o.duration - n.clip.duration; vm.engine.seek(n.start, true) }
                                        } else {
                                            vm.clip(sel.id) { vm.stretched(o, snap(s.end + dms) - s.start) }
                                            vm.project.spanOf(sel.id)?.let { n -> vm.engine.seek(n.end - 40, true) }
                                        }
                                    } else {
                                        val s = p0.spanOf(sel.id)!!
                                        val o = s.clip
                                        val video = o.media.kind == MediaKind.VIDEO
                                        val k = (o.trimEnd - o.trimStart).toFloat() / o.duration // средняя скорость с учётом кривой
                                        if (left) {
                                            val edge = snap(s.start + dms) - s.start
                                            val src = (edge * k).toLong()
                                            val ns = if (video) (o.trimStart + src).coerceIn(0, o.trimEnd - (MIN_DURATION * k).toLong())
                                            else (o.trimStart + src).coerceIn(o.trimEnd - 60_000, o.trimEnd - MIN_DURATION)
                                            vm.clip(sel.id) { val n = it.copy(trimStart = ns, reversedFrom = o.reversedFrom); n.copy(keys = o.keys.shift(n.duration - o.duration)) }
                                            vm.project.spanOf(sel.id)?.let { n ->
                                                shrink = o.duration - n.clip.duration
                                                vm.engine.seek(n.start, true)
                                            }
                                        } else {
                                            val edge = snap(s.end + dms) - s.start
                                            val ne = (o.trimStart + (edge * k).toLong()).coerceIn(o.trimStart + (MIN_DURATION * k).toLong(), if (video) o.media.durationMs else o.trimStart + 60_000)
                                            vm.clip(sel.id) { it.copy(trimEnd = ne) }
                                            vm.project.spanOf(sel.id)?.let { n -> vm.engine.seek(n.end - 40, true) }
                                        }
                                    }
                                    SelKind.LAYER -> if (stretch && p0.layers.first { it.id == sel.id }.isVideo) {
                                        val o = p0.layers.first { it.id == sel.id }
                                        val src = o.duration * o.speed
                                        val end = if (left) o.end else snap(o.end + dms)
                                        val st = if (left) snap(o.start + dms).coerceAtLeast(0) else o.start
                                        val sp = (src / (end - st).coerceAtLeast(MIN_DURATION)).coerceIn(.1f, 8f)
                                        val d = max(MIN_DURATION, (src / sp).toLong())
                                        vm.layer(sel.id) { it.copy(speed = sp, duration = d, start = if (left) max(0, o.end - d) else o.start, keys = o.keys.stretch(d.toFloat() / o.duration)) }
                                    } else {
                                        val o = p0.layers.first { it.id == sel.id }
                                        val bound = if (o.isVideo) o.media!!.durationMs else Long.MAX_VALUE
                                        if (left) {
                                            val minStart = if (o.isVideo) max(0, o.start - (o.trimStart / o.speed).toLong()) else 0L
                                            val ns = snap(o.start + dms).coerceIn(minStart, o.end - MIN_DURATION)
                                            vm.layer(sel.id) { it.copy(start = ns, duration = o.end - ns, trimStart = if (o.isVideo) o.trimStart + ((ns - o.start) * o.speed).toLong() else 0, keys = o.keys.shift(o.start - ns)) }
                                        } else {
                                            val maxD = if (bound == Long.MAX_VALUE) bound else ((bound - o.trimStart) / o.speed).toLong()
                                            val nd = (snap(o.end + dms) - o.start).coerceIn(MIN_DURATION, maxD)
                                            vm.layer(sel.id) { it.copy(duration = nd) }
                                        }
                                    }
                                    SelKind.AUDIO -> if (stretch) {
                                        val o = p0.audio.first { it.id == sel.id }
                                        val end = if (left) o.end else snap(o.end + dms)
                                        val st = if (left) snap(o.start + dms).coerceAtLeast(0) else o.start
                                        val sp = ((o.trimEnd - o.trimStart).toFloat() / (end - st).coerceAtLeast(MIN_DURATION)).coerceIn(.1f, 8f)
                                        vm.audio(sel.id) { val n = it.copy(speed = sp); if (left) n.copy(start = max(0, o.end - n.duration)) else n }
                                    } else {
                                        val o = p0.audio.first { it.id == sel.id }
                                        if (left) {
                                            val minStart = max(0, o.start - (o.trimStart / o.speed).toLong())
                                            val ns = snap(o.start + dms).coerceIn(minStart, o.end - MIN_DURATION)
                                            vm.audio(sel.id) { it.copy(start = ns, trimStart = o.trimStart + ((ns - o.start) * o.speed).toLong()) }
                                        } else {
                                            val nd = (snap(o.end + dms) - o.start).coerceAtLeast(MIN_DURATION)
                                            vm.audio(sel.id) { it.copy(trimEnd = min(o.sourceMs, o.trimStart + (nd * o.speed).toLong())) }
                                        }
                                    }
                                }
                                val view = shrink - scrolled
                                if (viewOffset.value != view) scope.launch { viewOffset.snapTo(view) }
                            }
                            snapX = null
                            vm.endGesture()
                            val back = if (sel.kind == SelKind.CLIP && left && mode == "trim") {
                                // Плейхед остаётся на том же материале, вид плавно возвращается.
                                val want = time0 - shrink + scrolled.toLong()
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

private fun snapStops(p: Project, sel: Selection, time: Long): List<Long> = buildList {
    add(0L); add(time)
    addAll(p.beatTimes)
    p.spans.forEach { if (it.clip.id != sel.id) { add(it.visualStart); add(it.visualEnd) } }
    p.layers.forEach { if (it.id != sel.id) { add(it.start); add(it.end) } }
    p.audio.forEach { if (it.id != sel.id) { add(it.start); add(it.end) } }
}

private class TlDraw(
    val d: DrawScope, val vm: EditorViewModel, val lanes: Lanes, val zoom: Float, val time: Float, val sy: Float,
    val tm: TextMeasurer, val icons: Map<String, VectorPainter>,
) {
    private val w = d.size.width
    private val p = vm.project
    private fun px(v: Float) = v * d.density
    fun x(ms: Float) = w / 2 + (ms - time) * zoom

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
        val first = max(0L, ((time - w / 2 / zoom) / step).toLong() - 1)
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
    fun playhead() = with(d) {
        val cx = w / 2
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
