package com.photon.edit.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.photon.edit.model.*
import com.photon.edit.ui.*
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

// ---------- Движение ----------

@Composable
fun MotionPanel(vm: EditorViewModel) {
    val keys = vm.selKeys ?: return
    var tab by remember { mutableIntStateOf(if (keys.isEmpty()) 0 else 1) }
    val blur = vm.selClip?.motionBlur ?: vm.selLayer?.motionBlur ?: 0f
    PanelShell(vm, "Движение", {
        if (keys.isNotEmpty()) { TextAction("Убрать ключи") { vm.clearKeys() }; Spacer(Modifier.width(4.dp)) }
    }) {
        Segmented(listOf(0 to "Готовые", 1 to "Ключи", 2 to "Кривая"), tab, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { tab = it }
        Spacer(Modifier.height(10.dp))
        when (tab) {
            0 -> {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(motionPresets) { m ->
                        Column(
                            Modifier.size(78.dp, 70.dp).tap(desc = m.name) { vm.applyMotion(m) }.clip(RoundedCornerShape(18.dp)).background(Ph.s3),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(m.icon, 22.dp, Ph.amber)
                            Spacer(Modifier.height(6.dp))
                            Txt(m.name, Type.small, color = Ph.text, lines = 1)
                        }
                    }
                }
                SliderRow("Размытие", blur, 0f..1f, ::pct, Modifier.padding(top = 2.dp), default = .5f, onStart = vm::beginGesture, onEnd = vm::endGesture) { vm.setMotionBlur(it) }
            }
            1 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
                KeyBar(vm, keys)
                val p = vm.poseKey() ?: return@Column
                SliderRow("Размер", p.scale.coerceIn(.1f, 4f), .1f..4f, ::pct, origin = 1f, default = 1f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.setPose { it.copy(scale = v) } }
                SliderRow("Поворот", p.rotation.coerceIn(-360f, 360f), -360f..360f, { "${it.roundToInt()}°" }, origin = 0f, default = 0f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.setPose { it.copy(rotation = v) } }
                SliderRow("Растяг вбок", p.sx.coerceIn(.2f, 4f), .2f..4f, ::pct, origin = 1f, default = 1f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.setPose { it.copy(sx = v) } }
                SliderRow("Растяг вверх", p.sy.coerceIn(.2f, 4f), .2f..4f, ::pct, origin = 1f, default = 1f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.setPose { it.copy(sy = v) } }
                SliderRow("По ширине", p.x.coerceIn(-1.5f, 1.5f), -1.5f..1.5f, ::pct, origin = 0f, default = 0f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.setPose { it.copy(x = v) } }
                SliderRow("По высоте", p.y.coerceIn(-1.5f, 1.5f), -1.5f..1.5f, ::pct, origin = 0f, default = 0f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.setPose { it.copy(y = v) } }
                SliderRow("Видимость", p.opacity, 0f..1f, ::pct, default = 1f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.setPose { it.copy(opacity = v) } }
                SliderRow("Размытие", blur, 0f..1f, ::pct, default = .5f, onStart = vm::beginGesture, onEnd = vm::endGesture) { vm.setMotionBlur(it) }
            }
            else -> {
                val i = vm.segment()
                if (i < 0) Txt("Кривая задаёт характер движения между двумя ключами. Поставьте хотя бы два.", Type.body, Modifier.padding(20.dp), color = Ph.text2)
                else {
                    val e = keys[i].ease
                    Row(Modifier.fillMaxSize().padding(start = 16.dp, bottom = 10.dp)) {
                        EaseEditor(e, Modifier.width(132.dp).fillMaxHeight(), vm::beginGesture, vm::endGesture) { vm.setEase(it) }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(end = 12.dp)) {
                            Txt("Ключ ${i + 1} → ${i + 2}", Type.small, color = Ph.text2)
                            Spacer(Modifier.height(6.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                easePresets.forEach { q ->
                                    val on = q.ease == e
                                    Row(Modifier.height(34.dp).tap(desc = q.name) { vm.setEase(q.ease) }.clip(RoundedCornerShape(11.dp)).background(if (on) Ph.light else Ph.s3).padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Glyph(q.ease, if (on) Ph.ink else Ph.amber)
                                        Spacer(Modifier.width(6.dp))
                                        Txt(q.name, Type.small, color = if (on) Ph.ink else Ph.text2, lines = 1)
                                    }
                                }
                                if (keys.size > 2) Row(Modifier.height(34.dp).tap { vm.setEase(e, true) }.clip(RoundedCornerShape(11.dp)).background(Ph.s4).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) { Txt("На все отрезки", Type.small, color = Ph.text) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyBar(vm: EditorViewModel, keys: List<Keyframe>) {
    val here = vm.keyHere() != null
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconBtn("back", "Предыдущий ключ", size = 40.dp, iconSize = 18.dp, bg = Ph.s3, enabled = keys.isNotEmpty()) { vm.jumpKey(-1) }
        Row(
            Modifier.weight(1f).height(40.dp).tap(scaleTo = .97f, desc = if (here) "Удалить ключ под лучом" else "Поставить ключ под лучом") { vm.toggleKey() }.clip(RoundedCornerShape(14.dp)).background(if (here) Ph.amber else Ph.s3),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
        ) {
            Icon(if (here) "diamondfill" else "diamond", 17.dp, if (here) Ph.ink else Ph.amber)
            Spacer(Modifier.width(8.dp))
            Txt(if (here) "Удалить ключ" else "Поставить ключ", Type.label, color = if (here) Ph.ink else Ph.text)
        }
        IconBtn("chevron", "Следующий ключ", size = 40.dp, iconSize = 18.dp, bg = Ph.s3, enabled = keys.isNotEmpty()) { vm.jumpKey(1) }
    }
    if (keys.isNotEmpty()) Txt("Двигайте луч и меняйте кадр: ключи ставятся сами", Type.small, Modifier.padding(start = 20.dp, top = 6.dp), color = Ph.text3)
}

@Composable
private fun Glyph(e: Ease, c: Color) = Canvas(Modifier.size(18.dp, 16.dp)) {
    val p = Path()
    for (i in 0..16) {
        val x = i / 16f
        val y = if (e.hold) (if (i == 16) 1f else 0f) else e.at(x)
        val o = Offset(x * size.width, size.height * (1 - (y * .7f + .15f)))
        if (i == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
    }
    drawPath(p, c, style = Stroke(1.75.dp.toPx(), cap = StrokeCap.Round))
}

/** Редактор кривой: две ручки, как в графическом редакторе After Effects. */
@Composable
private fun EaseEditor(e: Ease, modifier: Modifier, onStart: () -> Unit, onEnd: () -> Unit, onChange: (Ease) -> Unit) {
    val cur by rememberUpdatedState(e)
    val change by rememberUpdatedState(onChange)
    Canvas(
        modifier.clip(RoundedCornerShape(16.dp)).background(Ph.ink).semantics { contentDescription = "Кривая движения" }.pointerInput(Unit) {
            val pad = 16.dp.toPx()
            awaitEachGesture {
                val d = awaitFirstDown()
                val w = size.width - 2 * pad
                val h = size.height.toFloat()
                fun pos(x: Float, y: Float) = Offset(pad + x * w, h * (1 - (y + .5f) / 2f))
                val first = (d.position - pos(cur.x1, cur.y1)).getDistance() <= (d.position - pos(cur.x2, cur.y2)).getDistance()
                onStart()
                var c = d
                while (true) {
                    val x = ((c.position.x - pad) / w).coerceIn(0f, 1f)
                    val y = ((1 - c.position.y / h) * 2f - .5f).coerceIn(-.5f, 1.5f)
                    change(if (first) cur.copy(x1 = x, y1 = y, hold = false) else cur.copy(x2 = x, y2 = y, hold = false))
                    c.consume()
                    val n = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                    if (!n.pressed) break
                    c = n
                }
                onEnd()
            }
        },
    ) {
        val pad = 16.dp.toPx()
        val w = size.width - 2 * pad
        fun pos(x: Float, y: Float) = Offset(pad + x * w, size.height * (1 - (y + .5f) / 2f))
        for (k in listOf(0f, 1f)) drawLine(Ph.s4, pos(0f, k), pos(1f, k), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        val p = Path()
        for (i in 0..60) {
            val x = i / 60f
            val o = pos(x, if (e.hold) (if (i == 60) 1f else 0f) else e.at(x))
            if (i == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
        }
        drawPath(p, Ph.amber, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
        if (!e.hold) {
            drawLine(Ph.text3, pos(0f, 0f), pos(e.x1, e.y1), 1.5.dp.toPx())
            drawLine(Ph.text3, pos(1f, 1f), pos(e.x2, e.y2), 1.5.dp.toPx())
            for (o in listOf(pos(e.x1, e.y1), pos(e.x2, e.y2))) { drawCircle(Ph.ink, 9.dp.toPx(), o); drawCircle(Ph.light, 7.dp.toPx(), o) }
        }
        for (o in listOf(pos(0f, 0f), pos(1f, 1f))) drawCircle(Ph.amber, 3.5.dp.toPx(), o)
    }
}

// ---------- Velocity ----------

@Composable
fun VelocityEditor(vm: EditorViewModel) {
    val c = vm.selClip ?: return
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Выкл", c.curve.isEmpty()) { vm.setCurve(emptyList()) }
        speedPresets.forEach { s -> Chip(s.name, c.curve == s.points) { vm.setCurve(s.points); vm.project.spanOf(c.id)?.let { vm.seek(it.start); vm.engine.play() } } }
    }
    Spacer(Modifier.height(8.dp))
    val pts = c.curve.ifEmpty { listOf(SpeedPoint(0f, c.speed), SpeedPoint(.5f, c.speed), SpeedPoint(1f, c.speed)) }
    SpeedCurve(pts, { vm.project.spanOf(c.id)?.let { s -> ((s.sourceAt(vm.time) - c.trimStart).toFloat() / (c.trimEnd - c.trimStart).coerceAtLeast(1)).takeIf { vm.time in s.start..s.end } } }, vm::beginGesture, vm::endGesture) { vm.setCurve(it) }
}

@Composable
private fun SpeedCurve(points: List<SpeedPoint>, playX: () -> Float?, onStart: () -> Unit, onEnd: () -> Unit, onChange: (List<SpeedPoint>) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val cur by rememberUpdatedState(points)
    val change by rememberUpdatedState(onChange)
    fun yOf(v: Float) = (ln(v) / ln(10f) + 1f) / 2f   // 0.1× → 0, 1× → 0.5, 10× → 1
    fun vOf(y: Float) = 10f.pow(y.coerceIn(0f, 1f) * 2 - 1)
    Canvas(
        Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = 10.dp).clip(RoundedCornerShape(16.dp)).background(Ph.ink)
            .semantics { contentDescription = "Кривая скорости. Двойное касание точки удаляет её." }
            .pointerInput(Unit) {
                val pad = 14.dp.toPx()
                var lastTap = 0L
                awaitEachGesture {
                    val d = awaitFirstDown()
                    val w = size.width - 2 * pad
                    val h = size.height - 2 * pad
                    fun pos(p: SpeedPoint) = Offset(pad + p.x * w, pad + h * (1 - yOf(p.v)))
                    var list = cur.sortedBy { it.x }
                    var i = list.indices.minBy { (pos(list[it]) - d.position).getDistance() }
                    val near = (pos(list[i]) - d.position).getDistance() < 26.dp.toPx()
                    if (near && d.uptimeMillis - lastTap < 300 && i != 0 && i != list.lastIndex && list.size > 2) {
                        change(list - list[i])
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        lastTap = 0
                        return@awaitEachGesture
                    }
                    lastTap = d.uptimeMillis
                    onStart()
                    if (!near) {
                        val x = ((d.position.x - pad) / w).coerceIn(.02f, .98f)
                        val np = SpeedPoint(x, vOf(1 - (d.position.y - pad) / h))
                        list = (list + np).sortedBy { it.x }
                        i = list.indexOf(np)
                        change(list)
                    }
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                        if (!c.pressed) break
                        if ((c.position - d.position).getDistance() < viewConfiguration.touchSlop / 2) continue
                        val lo = if (i == 0) 0f else list[i - 1].x + .02f
                        val hi = if (i == list.lastIndex) 1f else list[i + 1].x - .02f
                        val x = when (i) { 0 -> 0f; list.lastIndex -> 1f; else -> ((c.position.x - pad) / w).coerceIn(minOf(lo, hi), maxOf(lo, hi)) }
                        var v = vOf(1 - (c.position.y - pad) / h)
                        if (abs(yOf(v) - .5f) < .03f) v = 1f
                        list = list.toMutableList().also { it[i] = SpeedPoint(x, v) }
                        change(list)
                        c.consume()
                    }
                    onEnd()
                }
            },
    ) {
        val pad = 14.dp.toPx()
        val w = size.width - 2 * pad
        val h = size.height - 2 * pad
        drawLine(Ph.s4, Offset(pad, pad + h / 2), Offset(pad + w, pad + h / 2), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        playX()?.let { x -> drawLine(Color.White.copy(alpha = .5f), Offset(pad + x * w, 0f), Offset(pad + x * w, size.height), 1.5.dp.toPx()) }
        val pt = points.sortedBy { it.x }
        val p = Path()
        val fill = Path()
        for (i in 0..120) {
            val x = i / 120f
            val k = pt.indexOfLast { it.x <= x }.coerceIn(0, pt.lastIndex)
            val n = minOf(k + 1, pt.lastIndex)
            val f = if (n == k) 0f else ((x - pt[k].x) / (pt[n].x - pt[k].x).coerceAtLeast(.0001f)).coerceIn(0f, 1f)
            val s = (1 - kotlin.math.cos(f * Math.PI.toFloat())) / 2
            val o = Offset(pad + x * w, pad + h * (1 - yOf(pt[k].v + (pt[n].v - pt[k].v) * s)))
            if (i == 0) { p.moveTo(o.x, o.y); fill.moveTo(o.x, pad + h / 2); fill.lineTo(o.x, o.y) } else { p.lineTo(o.x, o.y); fill.lineTo(o.x, o.y) }
        }
        fill.lineTo(pad + w, pad + h / 2); fill.close()
        drawPath(fill, Ph.teal.copy(alpha = .16f))
        drawPath(p, Ph.teal, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
        points.forEach { q ->
            val o = Offset(pad + q.x * w, pad + h * (1 - yOf(q.v)))
            drawCircle(Ph.ink, 9.dp.toPx(), o); drawCircle(Ph.light, 7.dp.toPx(), o)
        }
    }
}

// ---------- Маска, хромакей, биты ----------

@Composable
fun MaskPanel(vm: EditorViewModel) {
    val m = vm.selClip?.mask ?: vm.selLayer?.mask ?: return
    PanelShell(vm, "Маска", {
        if (m.kind != MaskKind.NONE) { TextAction(if (m.invert) "Обычная" else "Инверсия") { vm.setMask { it.copy(invert = !it.invert) } }; Spacer(Modifier.width(4.dp)) }
    }) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MaskKind.entries.forEach { k -> Chip(k.label, m.kind == k) { vm.setMask { it.copy(kind = k) } } }
        }
        if (m.kind != MaskKind.NONE) Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 12.dp)) {
            @Composable
            fun row(label: String, v: Float, r: ClosedFloatingPointRange<Float>, def: Float, origin: Float = r.start, set: (MaskSpec, Float) -> MaskSpec) =
                SliderRow(label, v.coerceIn(r.start, r.endInclusive), r, ::pct, origin = origin, default = def, onStart = vm::beginGesture, onEnd = vm::endGesture) { x -> vm.setMask { set(it, x) } }
            row("Растушёвка", m.feather, 0f..1f, .05f) { s, x -> s.copy(feather = x) }
            if (m.kind != MaskKind.LINE) {
                if (m.kind != MaskKind.BAND) row("Ширина", m.w, .05f..2f, .6f) { s, x -> s.copy(w = x) }
                row("Высота", m.h, .05f..2f, .6f) { s, x -> s.copy(h = x) }
            }
            row("По ширине", m.x, -.7f..(.7f), 0f, 0f) { s, x -> s.copy(x = x) }
            row("По высоте", m.y, -.7f..(.7f), 0f, 0f) { s, x -> s.copy(y = x) }
            SliderRow("Поворот", m.rotation, -180f..180f, { "${it.roundToInt()}°" }, origin = 0f, default = 0f, onStart = vm::beginGesture, onEnd = vm::endGesture) { x -> vm.setMask { it.copy(rotation = x) } }
        }
    }
}

@Composable
fun ChromaPanel(vm: EditorViewModel) {
    val c = vm.selClip?.chroma ?: vm.selLayer?.chroma
    PanelShell(vm, "Хромакей") {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip("Выкл", c == null) { vm.setChroma(null) }
            Chip("По краям кадра", false, icon = "sparkles") { vm.autoChroma() }
            Chip("Зелёный", c?.color == 0xFF00C83C) { vm.setChroma((c ?: ChromaSpec()).copy(color = 0xFF00C83C)) }
            Chip("Синий", c?.color == 0xFF1446DC) { vm.setChroma((c ?: ChromaSpec()).copy(color = 0xFF1446DC)) }
            if (c != null) Box(Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(Color(c.color)))
        }
        if (c != null) {
            Spacer(Modifier.height(10.dp))
            SliderRow("Сила", c.similarity, 0f..1f, ::pct, default = .35f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.setChroma(c.copy(similarity = v)) }
            SliderRow("Мягкость", c.smooth, 0f..1f, ::pct, default = .15f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.setChroma(c.copy(smooth = v)) }
        } else Txt("Убирает однотонный фон. На основном клипе вместо него виден фон проекта, поэтому удобнее на наложении.", Type.small, Modifier.padding(20.dp), color = Ph.text3)
    }
}

@Composable
fun MotionBlurPanel(vm: EditorViewModel) {
    val c = vm.selClip ?: return
    PanelShell(vm, "Motion blur", {
        if (vm.project.clips.size > 1) { TextAction("Ко всем") { vm.blurToAll() }; Spacer(Modifier.width(4.dp)) }
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 12.dp)) {
            SliderRow("Видео", c.flowBlur, 0f..1f, ::pct, default = .5f, onStart = vm::beginGesture, onEnd = { vm.endGesture(); vm.peek() }) { vm.setFlowBlur(it) }
            Txt("Размывает то, что движется внутри самого видео", Type.small, Modifier.padding(horizontal = 20.dp), color = Ph.text3)
            Spacer(Modifier.height(8.dp))
            SliderRow("Ключи", c.motionBlur, 0f..1f, ::pct, default = .5f, onStart = vm::beginGesture, onEnd = { vm.endGesture(); vm.peek() }) { vm.setMotionBlur(it) }
            Txt("Размывает движение кадра, заданное ключами", Type.small, Modifier.padding(horizontal = 20.dp), color = Ph.text3)
        }
    }
}

private val beatMixes = listOf(
    "Микс" to listOf("punch", "stretch", "whip", "streak", "spin", "box", "warp", "fan", "zoom", "fall", "glitch"),
    "Без перехода" to emptyList(),
)

@Composable
fun BeatEditPanel(vm: EditorViewModel) {
    var every by remember { mutableIntStateOf(2) }
    var pick by remember { mutableStateOf("Микс") }
    val n = vm.project.beatTimes.size
    PanelShell(vm, "Переходы на биты", { Txt(if (n > 0) "Битов: $n" else "Биты найду сам", Type.small, color = Ph.text3); Spacer(Modifier.width(6.dp)) }) {
        Segmented(listOf(1 to "1 бит", 2 to "2 бита", 4 to "4 бита", 8 to "8 бит"), every, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { every = it }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            beatMixes.forEach { (name, _) -> Chip(name, pick == name) { pick = name } }
            Transitions.all.drop(1).forEach { t -> Chip(t.name, pick == t.id) { pick = t.id } }
        }
        Spacer(Modifier.height(14.dp))
        PrimaryButton("Расставить все клипы", Modifier.fillMaxWidth().padding(horizontal = 16.dp), icon = "beat", height = 50.dp) {
            val list = beatMixes.firstOrNull { it.first == pick }?.second ?: listOf(pick)
            vm.beatsThen { vm.beatEdit(every, list) }
        }
    }
}

@Composable
fun BeatsPanel(vm: EditorViewModel) {
    val a = vm.selAudio ?: return
    val curve = remember(a.beats) { com.photon.edit.data.Beats.curve(a.beats) }
    val lo = curve.minOfOrNull { it.second } ?: 0f
    val hi = curve.maxOfOrNull { it.second } ?: 0f
    PanelShell(vm, if (a.beats.isEmpty()) "Биты" else "Биты: ${a.beats.size}", {
        if (curve.isNotEmpty()) { Bpm(vm, a, curve); Spacer(Modifier.width(10.dp)) }
        if (a.beats.isNotEmpty()) { TextAction("Очистить") { vm.audio(a.id) { it.copy(beats = emptyList()) } }; Spacer(Modifier.width(4.dp)) }
    }) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Найти биты", a.beats.isEmpty(), icon = "beat") { vm.detectBeats() }
            Chip("Метка под лучом", false, icon = "plus") { vm.toggleBeatHere() }
            if (a.beats.size > 3) Chip("Через один", false) { vm.thinBeats(2) }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BigAction("link", "Склейки на бит", Ph.amber, Modifier.weight(1f)) { vm.snapCutsToBeats() }
            BigAction("cut", "Разрезать по битам", Ph.amber, Modifier.weight(1f)) { vm.cutAtBeats() }
        }
        Spacer(Modifier.height(10.dp))
        if (curve.isEmpty()) Txt("К битам прилипают обрезка и слои, а эффекты из группы «Бит» срабатывают на них сами. Темп может меняться по ходу песни.", Type.small, Modifier.padding(horizontal = 20.dp), color = Ph.text3)
        else {
            Txt(if (hi - lo < lo * .05f) "Темп ровный" else "Темп меняется: ${lo.roundToInt()}–${hi.roundToInt()}", Type.small, Modifier.padding(horizontal = 20.dp), color = Ph.text2)
            TempoGraph(vm, a, curve, lo, hi)
        }
    }
}

@Composable
private fun Bpm(vm: EditorViewModel, a: AudioItem, curve: List<Pair<Long, Float>>) {
    val bpm by remember(a, curve) { derivedStateOf { com.photon.edit.data.Beats.bpmAt(curve, a.trimStart + ((vm.time - a.start) * a.speed).toLong())?.let { (it * a.speed).roundToInt() } } }
    Txt("$bpm BPM", Type.time, color = Ph.amber)
}

/** Как темп меняется по дорожке. */
@Composable
private fun TempoGraph(vm: EditorViewModel, a: AudioItem, curve: List<Pair<Long, Float>>, lo: Float, hi: Float) {
    Canvas(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(Ph.ink).semantics { contentDescription = "График темпа" }) {
        val mid = (lo + hi) / 2
        val span = maxOf(hi - lo, mid * .12f)
        val from = a.trimStart.toFloat()
        val len = (a.trimEnd - a.trimStart).coerceAtLeast(1).toFloat()
        val p = Path()
        var first = true
        for ((t, v) in curve) {
            val x = (t - from) / len * size.width
            if (x < -20 || x > size.width + 20) continue
            val y = size.height * (.5f - (v - mid) / span * .7f)
            if (first) { p.moveTo(x, y); first = false } else p.lineTo(x, y)
        }
        drawPath(p, Ph.amber, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        val px = ((vm.time - a.start) * a.speed) / len * size.width
        if (px in 0f..size.width) drawLine(Color.White.copy(alpha = .6f), Offset(px, 0f), Offset(px, size.height), 1.5.dp.toPx())
    }
}
