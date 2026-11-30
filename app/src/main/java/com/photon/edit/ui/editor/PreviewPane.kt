package com.photon.edit.ui.editor

import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.photon.edit.engine.poseAtLocal
import com.photon.edit.engine.baseSize
import com.photon.edit.engine.clipBaseSize
import com.photon.edit.model.*
import com.photon.edit.ui.Ico
import com.photon.edit.ui.Ph
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** Рамка элемента на холсте, в px. */
private class Box2(val c: Offset, val w: Float, val h: Float, val rot: Float) {
    fun local(p: Offset): Offset {
        val a = -rot * PI.toFloat() / 180
        val d = p - c
        return Offset(d.x * cos(a) - d.y * sin(a), d.x * sin(a) + d.y * cos(a))
    }

    fun contains(p: Offset, pad: Float) = local(p).let { abs(it.x) <= w / 2 + pad && abs(it.y) <= h / 2 + pad }
    /** Рамка с отступом: на мелком тексте ручки не перекрывают его. */
    fun padded(d: Float) = Box2(c, max(w + 14 * d, 86 * d), max(h + 14 * d, 46 * d), rot)

    fun corner(sx: Int, sy: Int): Offset {
        val a = rot * PI.toFloat() / 180
        val d = Offset(sx * w / 2, sy * h / 2)
        return c + Offset(d.x * cos(a) - d.y * sin(a), d.x * sin(a) + d.y * cos(a))
    }
}

@Composable
fun PreviewPane(vm: EditorViewModel, modifier: Modifier = Modifier, interactive: Boolean = true, corner: Int = 14) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val r = vm.project.ratio.value
        val fitW = if (maxWidth / maxHeight > r) maxHeight * r else maxWidth
        val fitH = fitW / r
        Box(Modifier.size(fitW, fitH).clip(RoundedCornerShape(corner.dp)).background(Color.Black)) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        isOpaque = true
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { vm.engine.attach(st, w, h) }
                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { vm.engine.attach(st, w, h) }
                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { vm.engine.detach(st); return false }
                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (interactive) Canvas2(vm, Modifier.fillMaxSize(), fitW, fitH)
    }
}

@Composable
private fun Canvas2(vm: EditorViewModel, modifier: Modifier, fitW: androidx.compose.ui.unit.Dp, fitH: androidx.compose.ui.unit.Dp) {
    val haptic = LocalHapticFeedback.current
    var guideX by remember { mutableStateOf(false) }
    var guideY by remember { mutableStateOf(false) }
    val del = rememberVectorPainter(Ico.get("close"))
    val rot = rememberVectorPainter(Ico.get("rotate"))
    val ed = rememberVectorPainter(Ico.get("edit"))
    val dup = rememberVectorPainter(Ico.get("copy"))

    fun boxOf(l: Layer, cw: Float, ch: Float, o: Offset): Box2 {
        val (bw, bh) = l.baseSize(cw / ch, vm.engine.text::measure)
        val t = l.poseAtLocal((vm.time - l.start).toFloat(), !vm.playing).tr
        return Box2(o + Offset((.5f + t.x) * cw, (.5f + t.y) * ch), bw * t.scale * t.sx * cw, bh * t.scale * t.sy * ch, t.rotation)
    }

    fun boxOf(c: Clip, cw: Float, ch: Float, o: Offset): Box2 {
        val (bw, bh) = clipBaseSize(c.media.aspect, cw / ch, c.fill)
        val t = c.poseAtLocal((vm.time - (vm.project.spanOf(c.id)?.start ?: 0L)).toFloat()).tr
        return Box2(o + Offset((.5f + t.x) * cw, (.5f + t.y) * ch), bw * t.scale * t.sx * cw, bh * t.scale * t.sy * ch, t.rotation)
    }

    val curW by rememberUpdatedState(fitW)
    val curH by rememberUpdatedState(fitH)
    Canvas(
        modifier.clipToBounds().semantics { contentDescription = "Кадр. Касание выбирает элемент, два пальца меняют размер." }.pointerInput(Unit) {
            var lastTap = 0L
            awaitEachGesture {
                val down = awaitFirstDown()
                val cw = curW.toPx(); val ch = curH.toPx()
                val o = Offset((size.width - cw) / 2, (size.height - ch) / 2)
                val hr = 22.dp.toPx()
                val p = down.position
                val sel = vm.selLayer?.takeIf { it.kind != LayerKind.EFFECT && vm.time >= it.start && vm.time < it.end }
                // Угловые кнопки выбранного слоя
                if (sel != null) {
                    val b = boxOf(sel, cw, ch, o).padded(density)
                    fun near(q: Offset) = (p - q).getDistance() < hr
                    if (near(b.corner(1, 1))) {
                        // Масштаб и поворот одной ручкой
                        vm.pause(); vm.beginGesture()
                        val v0 = p - b.c
                        val d0 = max(1f, v0.getDistance())
                        val a0 = atan2(v0.y, v0.x)
                        val t0 = vm.poseKey() ?: return@awaitEachGesture
                        while (true) {
                            val e = awaitPointerEvent()
                            val c = e.changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) break
                            val v = c.position - b.c
                            val ang = snapAngle(t0.rotation + (atan2(v.y, v.x) - a0) * 180 / PI.toFloat())
                            vm.setPose { it.copy(scale = (t0.scale * v.getDistance() / d0).coerceIn(.1f, 8f), rotation = ang) }
                            c.consume()
                        }
                        vm.endGesture()
                        return@awaitEachGesture
                    }
                    val act: (() -> Unit)? = when {
                        near(b.corner(-1, -1)) -> ({ vm.deleteSelected() })
                        near(b.corner(1, -1)) -> ({ if (sel.kind == LayerKind.TEXT) { vm.panel = Panel.TEXT_STYLE; vm.editingText = sel.id } else vm.duplicateSelected() })
                        else -> null
                    }
                    if (act != null) {
                        while (awaitPointerEvent().changes.any { it.pressed }) Unit
                        act()
                        return@awaitEachGesture
                    }
                }

                fun topLayer(): Layer? = vm.project.layers.lastOrNull {
                    it.kind != LayerKind.EFFECT && vm.time >= it.start && vm.time < it.end && boxOf(it, cw, ch, o).contains(p, 6.dp.toPx())
                }

                var moving: Selection? = null
                var started = false
                var px = 0f; var py = 0f; var scale = 1f; var rotAcc = 0f
                var t0 = Keyframe(0)
                var pan = Offset.Zero
                while (true) {
                    val e = awaitPointerEvent()
                    if (e.changes.none { it.pressed }) break
                    pan += e.calculatePan()
                    val two = e.changes.count { it.pressed } >= 2
                    if (!started && (pan.getDistance() > viewConfiguration.touchSlop || two)) {
                        val inSel = sel != null && (two || boxOf(sel, cw, ch, o).padded(density).contains(p, 8.dp.toPx()))
                        val hit = if (inSel) sel else topLayer()
                        moving = when {
                            hit != null -> Selection(SelKind.LAYER, hit.id)
                            vm.selClip != null -> vm.selection
                            two && vm.selection == null -> vm.project.spanAt(vm.time)?.let { Selection(SelKind.CLIP, it.clip.id) }
                            else -> null
                        }
                        started = true
                        if (moving != null) {
                            vm.pause()
                            vm.select(moving)
                            vm.beginGesture()
                            t0 = vm.poseKey() ?: Keyframe(0)
                        }
                        e.calculateCentroidSize()
                        continue
                    }
                    if (started && moving != null) {
                        val d = e.calculatePan()
                        px += d.x / cw; py += d.y / ch
                        scale *= e.calculateZoom()
                        rotAcc += e.calculateRotation()
                        var nx = t0.x + px
                        var ny = t0.y + py
                        val sx = abs(nx) < .014f
                        val sy = abs(ny) < .010f
                        if (sx) nx = 0f
                        if (sy) ny = 0f
                        if (sx && !guideX || sy && !guideY) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        guideX = sx; guideY = sy
                        vm.setPose { it.copy(x = nx, y = ny, scale = (t0.scale * scale).coerceIn(.1f, 10f), rotation = snapAngle(t0.rotation + rotAcc)) }
                        e.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                }
                guideX = false; guideY = false
                if (moving != null) vm.endGesture()
                else if (!started) {
                    val hit = topLayer()
                    val now = System.currentTimeMillis()
                    if (hit != null) {
                        if (hit.kind == LayerKind.TEXT && vm.selection?.id == hit.id && now - lastTap < 350) { vm.panel = Panel.TEXT_STYLE; vm.editingText = hit.id }
                        else vm.select(Selection(SelKind.LAYER, hit.id))
                    } else if (vm.panel == Panel.NONE) {
                        val inCanvas = p.x in o.x..o.x + cw && p.y in o.y..o.y + ch
                        if (vm.selection != null) vm.select(null)
                        else if (inCanvas) vm.toggle()
                    }
                    lastTap = now
                }
            }
        },
    ) {
        val cw = fitW.toPx(); val ch = fitH.toPx()
        val o = Offset((size.width - cw) / 2, (size.height - ch) / 2)
        val t = vm.time
        if (guideX) drawLine(Ph.amber, Offset(o.x + cw / 2, o.y), Offset(o.x + cw / 2, o.y + ch), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f)))
        if (guideY) drawLine(Ph.amber, Offset(o.x, o.y + ch / 2), Offset(o.x + cw, o.y + ch / 2), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f)))
        if (vm.playing || fitW < 130.dp) return@Canvas
        val l = vm.selLayer
        if (l != null && l.kind != LayerKind.EFFECT && t >= l.start && t < l.end) {
            val b = boxOf(l, cw, ch, o).padded(density)
            rotate(b.rot, b.c) {
                val tl = Offset(b.c.x - b.w / 2, b.c.y - b.h / 2)
                drawRoundRect(Color.Black.copy(alpha = .4f), tl, Size(b.w, b.h), CornerRadius(4.dp.toPx()), style = Stroke(3.dp.toPx()))
                drawRoundRect(Ph.light, tl, Size(b.w, b.h), CornerRadius(4.dp.toPx()), style = Stroke(1.5.dp.toPx()))
            }
            fun knob(c: Offset, painter: androidx.compose.ui.graphics.vector.VectorPainter) {
                val r = 12.dp.toPx()
                drawCircle(Color.Black.copy(alpha = .35f), r + 1.5.dp.toPx(), c)
                drawCircle(Ph.light, r, c)
                val s = 14.dp.toPx()
                translate(c.x - s / 2, c.y - s / 2) { with(painter) { draw(Size(s, s), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Ph.ink)) } }
            }
            knob(b.corner(-1, -1), del)
            knob(b.corner(1, -1), if (l.kind == LayerKind.TEXT) ed else dup)
            knob(b.corner(1, 1), rot)
        }
        val c = vm.selClip
        val span = c?.let { vm.project.spanOf(it.id) }
        if (c != null && span != null && t >= span.start && t <= span.end) {
            val b = boxOf(c, cw, ch, o)
            // Если клип больше кадра, рамку показываем по краю кадра.
            val lim = b.rot == 0f
            val x0 = if (lim) max(o.x, b.c.x - b.w / 2) else b.c.x - b.w / 2
            val y0 = if (lim) max(o.y, b.c.y - b.h / 2) else b.c.y - b.h / 2
            val x1 = if (lim) minOf(o.x + cw, b.c.x + b.w / 2) else b.c.x + b.w / 2
            val y1 = if (lim) minOf(o.y + ch, b.c.y + b.h / 2) else b.c.y + b.h / 2
            if (x1 > x0 && y1 > y0) rotate(b.rot, b.c) { drawRoundRect(Ph.light, Offset(x0, y0), Size(x1 - x0, y1 - y0), CornerRadius(14.dp.toPx()), style = Stroke(1.5.dp.toPx())) }
        }
    }
}

private fun snapAngle(a: Float): Float {
    val n = ((a % 360) + 540) % 360 - 180
    val k = (n / 90f).roundToInt() * 90f
    return if (abs(n - k) < 3.5f) k else n
}

