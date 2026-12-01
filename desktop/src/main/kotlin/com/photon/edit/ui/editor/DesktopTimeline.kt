package com.photon.edit.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.photon.edit.model.*
import com.photon.edit.ui.Files
import com.photon.edit.ui.Ico
import com.photon.edit.ui.Ph
import com.photon.edit.ui.home.MenuItem
import java.awt.Cursor
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private sealed interface DHit {
    data object Empty : DHit
    data object Ruler : DHit
    data object Ghost : DHit
    data object Mute : DHit
    data class Trans(val index: Int) : DHit
    data class Key(val t: Long) : DHit
    data class Item(val sel: Selection) : DHit
    data class Handle(val sel: Selection, val left: Boolean) : DHit
}

/** Лента для мыши: луч ходит по ленте, колесо прокручивает и масштабирует, правая кнопка открывает действия. */
@Composable
fun DesktopTimeline(s: EditorState, modifier: Modifier = Modifier) {
    val vm = s.vm
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val measurer = rememberTextMeasurer(64)
    var scrollY by remember { mutableFloatStateOf(0f) }
    var snapX by remember { mutableStateOf<Long?>(null) }
    var insert by remember { mutableStateOf<Int?>(null) }
    var viewH by remember { mutableIntStateOf(0) }
    var cursor by remember { mutableIntStateOf(Cursor.DEFAULT_CURSOR) }
    var menuAt by remember { mutableStateOf<Offset?>(null) }
    var nudge by remember { mutableFloatStateOf(0f) } // сдвиг вида при обрезке слева, мс
    val lanes = remember(vm.project, density) { Lanes(vm.project, density) }
    val cur by rememberUpdatedState(lanes)
    val anchor = EditorState.ANCHOR * density.density
    val names = remember { listOf("volume", "mute", "motion", "reverse", "transition", "split", "speed", "filters", "music", "mic", "zap", "text", "effects", "image", "film") }
    val painters: Map<String, VectorPainter> = names.associateWith { rememberVectorPainter(Ico.get(it)) }

    fun xOf(ms: Float) = anchor + (ms - s.scroll - nudge) * s.zoom
    fun msAt(x: Float) = (x - anchor) / s.zoom + s.scroll + nudge
    fun maxScroll() = max(0f, vm.project.duration - (s.viewW - anchor) / s.zoom * .5f)

    // Луч не уходит за край во время игры.
    LaunchedEffect(Unit) {
        snapshotFlow { vm.time to vm.playing }.collect { (t, play) ->
            if (play && s.viewW > 0) {
                val x = xOf(t.toFloat())
                if (x > s.viewW * .92f || x < anchor - 1) s.scroll = max(0f, t - (s.viewW - anchor) * .1f / s.zoom)
            }
        }
    }
    LaunchedEffect(vm.selection, viewH) {
        val r = vm.selection?.let { lanes.layers[it.id] ?: lanes.audio[it.id] } ?: return@LaunchedEffect
        val pad = 10 * density.density
        if (r.bottom + pad - scrollY > viewH) scrollY = r.bottom + pad - viewH
        else if (r.top - pad - scrollY < lanes.mainTop + lanes.mainH) scrollY = max(0f, r.top - pad - lanes.mainTop - lanes.mainH)
    }

    fun rectOf(sel: Selection): Rect? {
        val l = cur
        val r = when (sel.kind) {
            SelKind.CLIP -> vm.project.spanOf(sel.id)?.let { Rect(it.visualStart.toFloat(), l.mainTop, it.visualEnd.toFloat(), l.mainTop + l.mainH) }
            SelKind.LAYER -> l.layers[sel.id]
            SelKind.AUDIO -> l.audio[sel.id]
        } ?: return null
        val dy = if (sel.kind == SelKind.CLIP) 0f else scrollY
        return Rect(xOf(r.left), r.top - dy, xOf(r.right), r.bottom - dy)
    }

    fun hit(p: Offset): DHit {
        val d = density.density
        val l = cur
        vm.selection?.let { sel ->
            rectOf(sel)?.let { r ->
                if ((sel.kind == SelKind.CLIP || p.y > l.mainTop + l.mainH) && p.y in r.top - 4 * d..r.bottom + 4 * d) {
                    val inner = min(5 * d, r.width * .25f)
                    if (p.x in r.left - 17 * d..r.left + inner) return DHit.Handle(sel, true)
                    if (p.x in r.right - inner..r.right + 17 * d) return DHit.Handle(sel, false)
                }
                if (p.y in r.center.y..r.bottom + 6 * d) {
                    val start = if (sel.kind == SelKind.LAYER) vm.selLayer?.start else vm.project.spanOf(sel.id)?.start
                    if (start != null) vm.selKeys?.minByOrNull { abs(xOf((start + it.t).toFloat()) - p.x) }?.let { k -> if (abs(xOf((start + k.t).toFloat()) - p.x) < 8 * d) return DHit.Key(start + k.t) }
                }
            }
        }
        if (p.y < l.ruler) return DHit.Ruler
        val ms = msAt(p.x)
        if (p.y in l.mainTop..l.mainTop + l.mainH) {
            val sp = vm.project.spans
            if (sp.isNotEmpty() && abs(p.x - (xOf(0f) - 34 * d)) < 22 * d) return DHit.Mute
            for (i in 0 until sp.lastIndex) if (vm.selection?.id != sp[i].clip.id && vm.selection?.id != sp[i + 1].clip.id && abs(xOf(sp[i].visualEnd.toFloat()) - p.x) < 13 * d) return DHit.Trans(i)
            return sp.firstOrNull { ms >= it.visualStart && ms < it.visualEnd }?.let { DHit.Item(Selection(SelKind.CLIP, it.clip.id)) } ?: DHit.Empty
        }
        val y = p.y + scrollY
        if (p.y < l.mainTop + l.mainH) return DHit.Empty
        val minMs = 10 * d / s.zoom
        fun inside(r: Rect) = y in r.top..r.bottom && ms >= r.left && ms <= max(r.right, r.left + minMs)
        l.layers.entries.firstOrNull { inside(it.value) }?.let { return DHit.Item(Selection(SelKind.LAYER, it.key)) }
        l.audio.entries.firstOrNull { inside(it.value) }?.let { return DHit.Item(Selection(SelKind.AUDIO, it.key)) }
        l.ghostTop?.let { g -> if (y in g..g + l.ghostH && ms >= 0 && ms <= vm.project.duration) return DHit.Ghost }
        return DHit.Empty
    }

    Box(modifier) {
        Canvas(
            Modifier.fillMaxSize().clipToBounds().semantics { contentDescription = "Монтажная лента" }
                .onSizeChanged { viewH = it.height; s.viewW = it.width.toFloat() }
                .pointerHoverIcon(PointerIcon(Cursor(cursor)))
                .onPointerEvent(PointerEventType.Scroll) { e ->
                    val c = e.changes.first()
                    val dy = c.scrollDelta.y
                    val dx = c.scrollDelta.x
                    val maxY = max(0f, cur.height - size.height)
                    when {
                        e.keyboardModifiers.isCtrlPressed -> s.zoomAround(if (dy < 0) 1.15f else 1 / 1.15f, c.position.x - anchor)
                        e.keyboardModifiers.isShiftPressed || dx != 0f || maxY <= 0f -> s.scroll = (s.scroll + (if (dx != 0f) dx else dy) * 70 * density.density / s.zoom).coerceIn(0f, maxScroll())
                        else -> scrollY = (scrollY + dy * 40 * density.density).coerceIn(0f, maxY)
                    }
                }
                .onPointerEvent(PointerEventType.Move) { e ->
                    if (!e.buttons.isPrimaryPressed) cursor = when (hit(e.changes.first().position)) {
                        is DHit.Handle -> Cursor.E_RESIZE_CURSOR
                        is DHit.Key, is DHit.Trans, DHit.Mute, DHit.Ghost -> Cursor.HAND_CURSOR
                        else -> Cursor.DEFAULT_CURSOR
                    }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        var e = awaitPointerEvent()
                        while (e.type != PointerEventType.Press) e = awaitPointerEvent()
                        focus.clearFocus()
                        val down = e.changes.first()
                        val target = hit(down.position)
                        if (e.buttons.isSecondaryPressed) {
                            if (target is DHit.Item) vm.select(target.sel)
                            if (target is DHit.Item || target is DHit.Handle) menuAt = down.position
                            return@awaitEachGesture
                        }
                        if (vm.playing && target !is DHit.Mute) vm.pause()
                        val w = size.width.toFloat()
                        val d = density.density

                        /** Ведём указатель; у края экрана лента едет сама. */
                        suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.follow(auto: Boolean, f: (Float) -> Unit) {
                            var x = down.position.x
                            var last = System.nanoTime()
                            while (true) {
                                val out = if (!auto) 0f else if (x > w - 30 * d) (x - w + 30 * d) / (30 * d) else if (x < 30 * d) (x - 30 * d) / (30 * d) else 0f
                                val ev = if (out != 0f) withTimeoutOrNull(12) { awaitPointerEvent() } else awaitPointerEvent()
                                val now = System.nanoTime()
                                val dt = min(40f, (now - last) / 1e6f)
                                last = now
                                if (ev != null) {
                                    if (!ev.buttons.isPrimaryPressed) break
                                    x = ev.changes.first().position.x
                                    ev.changes.forEach { it.consume() }
                                }
                                if (out != 0f) s.scroll = (s.scroll + out.coerceIn(-2f, 2f) * .5f * d * dt / s.zoom).coerceIn(0f, max(s.scroll, maxScroll()))
                                f(x)
                            }
                        }

                        when (target) {
                            DHit.Ruler, DHit.Empty -> {
                                if (target == DHit.Empty) vm.select(null)
                                vm.seek(msAt(down.position.x).toLong(), true)
                                follow(true) { x -> vm.seek(msAt(x).toLong(), true) }
                                vm.seek(vm.time)
                            }
                            DHit.Ghost -> { vm.select(null); s.tab = LeftTab.AUDIO }
                            DHit.Mute -> { val m = vm.project.clips.any { !it.muted }; vm.edit { p -> p.copy(clips = p.clips.map { it.copy(muted = m) }) } }
                            is DHit.Trans -> { vm.transitionIndex = target.index; s.tab = LeftTab.TRANSITIONS }
                            is DHit.Key -> vm.seek(target.t)
                            is DHit.Item, is DHit.Handle -> {
                                val sel = if (target is DHit.Handle) target.sel else (target as DHit.Item).sel
                                val left = (target as? DHit.Handle)?.left ?: true
                                val trim = target is DHit.Handle
                                vm.select(sel)
                                val ms0 = msAt(down.position.x)
                                var begun = false
                                val stops = snapStops(vm.project, sel, vm.time)
                                val snapMs = 7 * d / s.zoom
                                fun snap(v: Long): Long { val q = stops.minByOrNull { abs(it - v) }?.takeIf { abs(it - v) < snapMs }; snapX = q; return q ?: v }
                                var tool: TimelineDrag? = null
                                val from = vm.project.clips.indexOfFirst { it.id == sel.id }
                                follow(true) { x ->
                                    if (!begun && abs(x - down.position.x) < 4 * d) return@follow
                                    if (!begun) {
                                        begun = true
                                        if (trim || sel.kind != SelKind.CLIP) { vm.beginGesture(); tool = TimelineDrag(vm, sel, left, !trim, trim && vm.stretchMode) }
                                    }
                                    val g = tool
                                    if (g != null) {
                                        g.apply((msAt(x) - nudge - ms0).toLong(), ::snap)
                                        // Клип обрезают слева: держим край под курсором, а не съезжаем влево.
                                        if (trim && left && sel.kind == SelKind.CLIP) nudge = -g.shrink.toFloat()
                                    } else {
                                        val t = msAt(x)
                                        val others = vm.project.spans
                                        insert = others.count { t > (it.visualStart + it.visualEnd) / 2f }
                                    }
                                }
                                snapX = null
                                val g = tool
                                if (g != null) {
                                    vm.endGesture()
                                    if (nudge != 0f) { s.scroll = max(0f, s.scroll + nudge); nudge = 0f; vm.seek(vm.time) } else vm.seek(vm.time)
                                } else insert?.let { i ->
                                    val to = if (i > from) i - 1 else i
                                    insert = null
                                    if (from >= 0 && to != from) vm.moveClip(from, to.coerceIn(0, vm.project.clips.lastIndex))
                                }
                            }
                        }
                    }
                },
        ) {
            if (s.zoom <= 0f) return@Canvas
            vm.thumbs.version.intValue; vm.waves.version.intValue
            val sy = min(scrollY, max(0f, lanes.height - size.height))
            val ctx = TlDraw(this, vm, lanes, s.zoom, s.scroll + nudge, sy, measurer, painters, anchor)
            clipRect(top = lanes.mainTop + lanes.mainH + 3.dp.toPx()) { translate(top = -sy) { ctx.lanes() } }
            ctx.content()
            ctx.ruler()
            snapX?.let { v -> val x = ctx.x(v.toFloat()); drawLine(Ph.amber, Offset(x, lanes.ruler), Offset(x, size.height), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))) }
            insert?.let { i ->
                val sp = vm.project.spans
                val x = ctx.x(if (i < sp.size) sp[i].visualStart.toFloat() else sp.last().visualEnd.toFloat())
                drawRoundRect(Ph.amber, Offset(x - 2.dp.toPx(), lanes.mainTop - 4.dp.toPx()), Size(4.dp.toPx(), lanes.mainH + 8.dp.toPx()), CornerRadius(2.dp.toPx()))
            }
            // Куда упадёт файл из медиатеки.
            if (s.drag != null && s.timelineBounds.contains(s.dragAt)) {
                val x = s.dragAt.x - s.timelineBounds.left
                drawLine(Ph.amber, Offset(x, lanes.ruler), Offset(x, size.height), 2.dp.toPx())
            }
            val px = ctx.x(vm.time.toFloat())
            if (px >= anchor - 2 && px <= size.width) ctx.playhead(px)
        }
        val at = menuAt
        Box(Modifier.offset { at?.let { IntOffset(it.x.toInt(), it.y.toInt()) } ?: IntOffset.Zero }) {
            DropdownMenu(at != null, { menuAt = null }, containerColor = Ph.s2) {
                val actions = ToolActions({}, {}, { Files.pick(Files.VISUAL, false).firstOrNull()?.let(vm::replaceMedia) })
                val kind = when {
                    vm.selClip != null -> "clip:" + vm.selClip!!.media.kind
                    vm.selLayer != null -> "layer:" + vm.selLayer!!.kind
                    vm.selAudio != null -> "audio"
                    else -> "none"
                }
                val hints = mapOf("split" to "S", "copy" to "Ctrl+D", "trash" to "Delete", "reverse" to "R")
                toolsFor(vm, actions, kind).forEach { t -> MenuItem(t.icon, t.label, t.tint, hints[t.icon].orEmpty(), t.enabled) { menuAt = null; t.run() } }
            }
        }
    }
}
