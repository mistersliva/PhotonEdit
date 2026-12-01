package com.photon.edit.ui.editor

import com.photon.edit.model.*
import kotlin.math.max
import kotlin.math.min

/** Перемещение и обрезка элемента от состояния на начало жеста. */
class TimelineDrag(private val vm: EditorViewModel, private val sel: Selection, private val left: Boolean, private val move: Boolean, private val stretch: Boolean) {
    private val p0 = vm.project

    /** На сколько укоротился клип при обрезке слева: соседи сдвигаются, вид это учитывает. */
    var shrink = 0L
        private set

    fun apply(dms: Long, snap: (Long) -> Long) {
        if (move) when (sel.kind) {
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
    }
}

fun snapStops(p: Project, sel: Selection, time: Long): List<Long> = buildList {
    add(0L); add(time)
    addAll(p.beatTimes)
    p.spans.forEach { if (it.clip.id != sel.id) { add(it.visualStart); add(it.visualEnd) } }
    p.layers.forEach { if (it.id != sel.id) { add(it.start); add(it.end) } }
    p.audio.forEach { if (it.id != sel.id) { add(it.start); add(it.end) } }
}

