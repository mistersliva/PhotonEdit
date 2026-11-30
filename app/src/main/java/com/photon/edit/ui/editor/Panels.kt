package com.photon.edit.ui.editor

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.photon.edit.data.MediaTools
import com.photon.edit.data.Sfx
import com.photon.edit.model.*
import com.photon.edit.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

@Composable
fun PanelContent(vm: EditorViewModel, p: Panel) {
    when (p) {
        Panel.AUDIO -> AudioPanel(vm)
        Panel.VOICE -> VoicePanel(vm)
        Panel.STICKERS -> PicturesPanel(vm)
        Panel.EFFECTS -> EffectsPanel(vm)
        Panel.EFFECT_AMOUNT -> EffectAmountPanel(vm)
        Panel.FILTERS -> FiltersPanel(vm)
        Panel.ADJUST -> AdjustPanel(vm)
        Panel.RATIO -> RatioPanel(vm)
        Panel.BACKGROUND -> BackgroundPanel(vm)
        Panel.SPEED -> SpeedPanel(vm)
        Panel.VOLUME -> VolumePanel(vm)
        Panel.FADE -> FadePanel(vm)
        Panel.TRANSFORM -> TransformPanel(vm)
        Panel.TRANSITION -> TransitionPanel(vm)
        Panel.TEXT_STYLE -> TextPanel(vm)
        Panel.ANIMATION -> AnimationPanel(vm)
        Panel.OPACITY -> OpacityPanel(vm)
        Panel.MOTION -> MotionPanel(vm)
        Panel.MASK -> MaskPanel(vm)
        Panel.CHROMA -> ChromaPanel(vm)
        Panel.BEATS -> BeatsPanel(vm)
        Panel.BEAT_EDIT -> BeatEditPanel(vm)
        Panel.MOTION_BLUR -> MotionBlurPanel(vm)
        Panel.NONE -> Unit
    }
}

@Composable
fun PanelShell(vm: EditorViewModel, title: String, action: (@Composable RowScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(54.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(title, Type.title, Modifier.weight(1f), lines = 1)
            action?.invoke(this)
            IconBtn("check", "Готово", size = 42.dp, tint = Ph.light) { vm.panel = Panel.NONE }
        }
        content()
    }
}

@Composable
fun TextAction(text: String, onClick: () -> Unit) {
    Box(Modifier.height(36.dp).tap(onClick = onClick).clip(RoundedCornerShape(12.dp)).background(Ph.s3).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) { Txt(text, Type.label, color = Ph.text2) }
}

// ---------- Миниатюры с реальным рендером ----------

private val thumbCache = android.util.LruCache<String, ImageBitmap>(160)

@Composable
private fun sourceFrame(vm: EditorViewModel, clip: Clip?): Bitmap? {
    val ctx = LocalContext.current
    return produceState<Bitmap?>(null, clip?.media?.uri, clip?.trimStart) { value = clip?.let { frameOf(ctx, it) } }.value
}

private suspend fun frameOf(ctx: Context, c: Clip): Bitmap? = withContext(Dispatchers.IO) {
    val b = if (c.media.kind == MediaKind.IMAGE) MediaTools.loadBitmap(ctx, c.media.uri, 256) else MediaTools.frame(ctx, c.media.uri, c.trimStart + (c.trimEnd - c.trimStart) / 3)
    b ?: return@withContext null
    val k = 200f / minOf(b.width, b.height)
    (if (k < 1) Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true) else b)
        .let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
}

@Composable
private fun LookTile(vm: EditorViewModel, key: String, frame: Bitmap?, label: String, selected: Boolean, make: (Bitmap) -> Triple<Project, Long, Map<String, Bitmap>>, onClick: () -> Unit) {
    val k = "$key:${frame?.hashCode()}"
    val img by produceState(thumbCache.get(k), k) {
        if (value == null && frame != null) {
            val (p, t, m) = make(frame)
            vm.engine.thumb(p, t, 168, m)?.asImageBitmap()?.let { thumbCache.put(k, it); value = it }
        }
    }
    Column(Modifier.width(72.dp).tap(desc = label, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).border(2.dp, if (selected) Ph.light else Color.Transparent, RoundedCornerShape(18.dp)).padding(if (selected) 4.dp else 0.dp).clip(RoundedCornerShape(if (selected) 14.dp else 18.dp)).background(Ph.s3)) {
            img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Spacer(Modifier.height(6.dp))
        Txt(label, Type.small, color = if (selected) Ph.text else Ph.text2, lines = 1)
    }
}

private val liveCache = android.util.LruCache<String, List<ImageBitmap>>(70)

/** Карточка с маленьким зацикленным видео: настоящий рендер на кадре из проекта. */
@Composable
private fun LiveTile(vm: EditorViewModel, key: String, frame: Bitmap?, label: String, selected: Boolean, times: List<Long>, make: (Bitmap) -> Pair<Project, Map<String, Bitmap>>, onClick: () -> Unit) {
    val k = "$key:${frame?.hashCode()}"
    val shots by produceState(liveCache.get(k) ?: emptyList(), k) {
        if (value.isEmpty() && frame != null) {
            val (p, m) = make(frame)
            val l = vm.engine.thumbs(p, times, 120, m).map { it.asImageBitmap() }
            if (l.isNotEmpty()) { liveCache.put(k, l); value = l }
        }
    }
    val tick = rememberInfiniteTransition(label = "live").animateFloat(0f, 1f, infiniteRepeatable(tween(times.size * 80, easing = LinearEasing)), label = "live")
    Column(Modifier.width(72.dp).tap(desc = label, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).border(2.dp, if (selected) Ph.light else Color.Transparent, RoundedCornerShape(18.dp)).padding(if (selected) 4.dp else 0.dp).clip(RoundedCornerShape(if (selected) 14.dp else 18.dp)).background(Ph.s3)) {
            if (shots.isNotEmpty()) Canvas(Modifier.fillMaxSize()) {
                val img = shots[(tick.value * shots.size).toInt().coerceIn(0, shots.lastIndex)]
                drawImage(img, dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()), filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium)
            }
        }
        Spacer(Modifier.height(6.dp))
        Txt(label, Type.small, color = if (selected) Ph.text else Ph.text2, lines = 1)
    }
}

private fun stillMedia(uri: String, b: Bitmap) = Media(uri, MediaKind.IMAGE, 0, b.width, b.height)
private fun lookProject(b: Bitmap, f: (Clip) -> Clip) = Project(ratio = Ratio.R1_1, clips = listOf(f(Clip(media = stillMedia("a", b), trimEnd = 2000, fill = true))))

// ---------- Фильтры ----------

@Composable
private fun FiltersPanel(vm: EditorViewModel) {
    val layer = vm.selLayer?.takeIf { it.kind == LayerKind.MEDIA }
    val clip = vm.targetClip
    val id = layer?.filterId ?: clip?.filterId ?: "none"
    val amount = layer?.filterAmount ?: clip?.filterAmount ?: 1f
    val frame = sourceFrame(vm, layer?.media?.let { Clip(media = it, trimEnd = it.durationMs) } ?: clip)
    var group by remember { mutableStateOf<String?>(null) }
    val list = Filters.all.filter { group == null || it.id == "none" || it.group == group }
    PanelShell(vm, "Фильтры", { if (vm.project.clips.size > 1 && layer == null) { TextAction("Ко всем") { vm.applyLookToAll() }; Spacer(Modifier.width(4.dp)) } }) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Все", group == null) { group = null }
            Filters.groups.forEach { g -> Chip(g, group == g) { group = g } }
        }
        Spacer(Modifier.height(12.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(list, key = { it.id }) { f ->
                LookTile(vm, "f:" + f.id, frame, f.name, id == f.id, { b -> Triple(lookProject(b) { it.copy(filterId = f.id) }, 0L, mapOf("a" to b)) }) { vm.setFilter(f.id) }
            }
        }
        if (id != "none") SliderRow("Сила", amount, 0f..1f, ::pct, Modifier.padding(top = 2.dp), default = 1f, onStart = vm::beginGesture, onEnd = vm::endGesture) { vm.setFilter(id, it) }
    }
}

// ---------- Цвет ----------

@Composable
private fun AdjustPanel(vm: EditorViewModel) {
    val layer = vm.selLayer?.takeIf { it.kind == LayerKind.MEDIA }
    val a = layer?.adjust ?: vm.targetClip?.adjust ?: Adjust()
    var i by remember { mutableIntStateOf(0) }
    val p = adjustParams[i]
    PanelShell(vm, "Цвет", {
        if (!a.isNeutral) { TextAction("Сбросить") { vm.setAdjust { Adjust() } }; Spacer(Modifier.width(6.dp)) }
        if (vm.project.clips.size > 1 && layer == null) { TextAction("Ко всем") { vm.applyLookToAll() }; Spacer(Modifier.width(4.dp)) }
    }) {
        Spacer(Modifier.height(8.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(adjustParams) { n, q ->
                val v = q.get(a)
                val on = n == i
                Column(Modifier.width(86.dp).tap(desc = q.name) { i = n }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.fillMaxSize()) {
                            drawCircle(if (on) Ph.s4 else Ph.s2)
                            if (v != 0f) drawArc(Ph.amber, -90f, 360f * v, false, Offset(2.dp.toPx(), 2.dp.toPx()), Size(size.width - 4.dp.toPx(), size.height - 4.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(2.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
                        }
                        if (v != 0f && on) Txt(pct(v), Type.time) else Icon(q.icon, 21.dp, if (on) Ph.text else Ph.text2)
                    }
                    Spacer(Modifier.height(6.dp))
                    Txt(q.name, Type.small, color = if (on) Ph.text else Ph.text2, lines = 1)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        SliderRow(p.name, p.get(a), if (p.bipolar) -1f..1f else 0f..1f, ::pct, origin = 0f, default = 0f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.setAdjust { p.set(it, v) } }
        Txt("Двойное касание слайдера возвращает ноль", Type.small, Modifier.padding(horizontal = 20.dp), color = Ph.text3)
    }
}

// ---------- Эффекты и переходы ----------

@Composable
private fun EffectsPanel(vm: EditorViewModel) {
    val frame = sourceFrame(vm, vm.project.spanAt(vm.time)?.clip)
    val cur = vm.selLayer?.takeIf { it.kind == LayerKind.EFFECT }
    var group by remember { mutableIntStateOf(Effects.groups.indexOfFirst { cur?.effectId in it.second }.coerceAtLeast(0)) }
    var amount by remember { mutableFloatStateOf(cur?.effectAmount ?: .6f) }
    val shown = Effects.groups[group].second.mapNotNull { id -> Effects.all.firstOrNull { it.id == id } }
    val trial = vm.trial
    DisposableEffect(Unit) { onDispose { vm.endTrial() } }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(54.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(if (trial != null) Effects.name(trial) else "Эффекты", Type.title, Modifier.weight(1f), lines = 1)
            if (trial != null) {
                TextAction("Убрать") { vm.endTrial() }
                Spacer(Modifier.width(8.dp))
                PrimaryButton(if (cur != null) "Заменить" else "Добавить", height = 38.dp) { vm.acceptTrial(amount); vm.panel = Panel.NONE }
                Spacer(Modifier.width(8.dp))
            } else IconBtn("check", "Готово", size = 42.dp, tint = Ph.light) { vm.panel = Panel.NONE }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Effects.groups.forEachIndexed { i, g -> Chip(g.first, group == i) { group = i } }
        }
        Spacer(Modifier.height(8.dp))
        val list = rememberLazyListState()
        LaunchedEffect(group) { list.scrollToItem(0) }
        LazyRow(state = list, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(shown, key = { it.id }) { e ->
                // Размытию по движению и шлейфу нужно движение: двигаем сам кадр.
                val moving = e.id == "mblur" || e.id == "echo"
                val selected = if (trial != null) trial == e.id else cur?.effectId == e.id
                LiveTile(vm, "e:" + e.id, frame, e.name, selected, List(12) { 1112L + it * 47 }, { b ->
                    lookProject(b) { c ->
                        if (!moving) c else c.copy(keys = listOf(Keyframe(0, x = -.3f, scale = 1.7f), Keyframe(1112, x = -.3f, scale = 1.7f), Keyframe(1394, x = .3f, scale = 1.7f), Keyframe(1676, x = -.3f, scale = 1.7f)))
                    }.copy(layers = listOf(Layer(id = "tile" + e.id, kind = LayerKind.EFFECT, start = 0, duration = 2000, effectId = e.id, effectAmount = .75f))) to mapOf("a" to b)
                }) { if (vm.trial == e.id) vm.endTrial() else vm.tryEffect(e.id, amount) }
            }
        }
        if (trial != null) SliderRow("Сила", amount, 0f..1f, ::pct, default = .6f, onStart = {}, onEnd = {}) { amount = it; vm.tryEffect(trial, it) }
        else Txt("Нажмите на эффект, и он покажется на вашем видео", Type.small, Modifier.padding(start = 20.dp, top = 10.dp), color = Ph.text3)
    }
}

@Composable
private fun EffectAmountPanel(vm: EditorViewModel) {
    val l = vm.selLayer ?: return
    PanelShell(vm, Effects.name(l.effectId)) {
        Spacer(Modifier.height(12.dp))
        SliderRow("Сила", l.effectAmount, 0f..1f, ::pct, default = .6f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.layer(l.id) { it.copy(effectAmount = v) } }
        SliderRow("Темп", (ln(l.effectSpeed) / ln(4f)).coerceIn(-1f, 1f), -1f..1f, { "${trimNum((4f.pow(it) * 100).roundToInt() / 100f)}×" }, origin = 0f, default = 0f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.layer(l.id) { it.copy(effectSpeed = 4f.pow(v)) } }
        if (l.effectId in Effects.onBeat) Txt(if (vm.project.beatTimes.isEmpty()) "Найдите биты в музыке, и эффект будет попадать в ритм" else "Срабатывает на битах музыки", Type.small, Modifier.padding(horizontal = 20.dp), color = Ph.text3)
    }
}

@Composable
private fun TransitionPanel(vm: EditorViewModel) {
    val i = vm.transitionIndex
    val a = vm.project.clips.getOrNull(i)
    val b = vm.project.clips.getOrNull(i + 1)
    if (a == null || b == null) { LaunchedEffect(Unit) { vm.panel = Panel.NONE }; return }
    val fa = sourceFrame(vm, a)
    val fb = sourceFrame(vm, b)
    val t = a.transition
    val max = (minOf(a.duration, b.duration) / 2).coerceIn(200, 2500).toFloat()
    PanelShell(vm, "Переход", { if (vm.project.clips.size > 2) { TextAction("Ко всем") { vm.setTransitionAll(t); vm.message = "Переход стоит на всех стыках" }; Spacer(Modifier.width(4.dp)) } }) {
        Spacer(Modifier.height(6.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(Transitions.all, key = { it.id }) { n ->
                LiveTile(vm, "t:${n.id}:${fb?.hashCode()}", if (fb == null) null else fa, n.name, t.id == n.id, List(14) { 940L + it * 85 }, { x ->
                    val y = fb!!
                    Project(ratio = Ratio.R1_1, clips = listOf(
                        Clip(media = stillMedia("a", x), trimEnd = 2000, fill = true, transition = Transition(n.id, 1000)),
                        Clip(media = stillMedia("b", y), trimEnd = 2000, fill = true),
                    )) to mapOf("a" to x, "b" to y)
                }) {
                    vm.setTransition(i, t.copy(id = n.id, durationMs = t.durationMs.coerceAtMost(max.toLong())))
                    if (n.id != "none") vm.previewTransition(i)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        if (t.id != "none") SliderRow("Длительность", t.durationMs.toFloat().coerceIn(100f, max), 100f..max, { "%.1f с".format(it / 1000) }, default = 600f.coerceAtMost(max), onStart = vm::beginGesture, onEnd = { vm.endGesture(); vm.previewTransition(i) }) { v ->
            vm.setTransition(i, t.copy(durationMs = (v / 50).roundToInt() * 50L))
        }
    }
}

// ---------- Формат и фон ----------

@Composable
private fun RatioPanel(vm: EditorViewModel) {
    PanelShell(vm, "Формат кадра") {
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Ratio.entries.forEach { r ->
                val on = vm.project.ratio == r
                Column(
                    Modifier.width(84.dp).height(128.dp).tap(desc = r.label) { vm.edit { it.copy(ratio = r) } }.clip(RoundedCornerShape(20.dp)).background(if (on) Ph.light else Ph.s2).padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        val w = if (r.value >= 1) 44f else 46f * r.value
                        val h = if (r.value >= 1) 44f / r.value else 46f
                        Box(Modifier.size(w.dp, h.dp).border(2.dp, if (on) Ph.ink else Ph.text2, RoundedCornerShape(5.dp)))
                    }
                    Txt(r.label, Type.time, color = if (on) Ph.ink else Ph.text)
                    Txt(r.hint, Type.small, color = if (on) Ph.ink.copy(alpha = .65f) else Ph.text2, lines = 1)
                }
            }
        }
    }
}

@Composable
private fun BackgroundPanel(vm: EditorViewModel) {
    val bg = vm.project.background
    PanelShell(vm, "Фон") {
        Segmented(listOf(BgKind.COLOR to "Цвет", BgKind.BLUR to "Размытие кадра"), bg.kind, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { k -> vm.edit { it.copy(background = bg.copy(kind = k)) } }
        Spacer(Modifier.height(18.dp))
        if (bg.kind == BgKind.COLOR) ColorRow(bg.color, { c -> vm.edit { it.copy(background = bg.copy(color = c)) } })
        else SliderRow("Размытие", bg.blur, 0f..1f, ::pct, default = .6f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.edit { it.copy(background = it.background.copy(blur = v)) } }
        Spacer(Modifier.height(10.dp))
        Txt("Фон виден, когда клип не заполняет кадр целиком.", Type.small, Modifier.padding(horizontal = 20.dp), color = Ph.text3)
    }
}

// ---------- Скорость, громкость ----------

@Composable
private fun SpeedPanel(vm: EditorViewModel) {
    val s = vm.selClip?.speed ?: vm.selLayer?.speed ?: vm.selAudio?.speed ?: return
    val dur = vm.selClip?.duration ?: vm.selLayer?.duration ?: vm.selAudio?.duration ?: 0
    // Логарифмическая шкала: 1× ровно посередине.
    val v = (ln(s) / ln(4f)).coerceIn(-1f, 1f)
    var tab by remember { mutableIntStateOf(if (vm.selClip?.curve?.isNotEmpty() == true) 1 else 0) }
    PanelShell(vm, "Скорость", { Txt("Длина " + formatTime(dur, true), Type.time, color = Ph.text2); Spacer(Modifier.width(6.dp)) }) {
        if (vm.selClip != null) {
            Segmented(listOf(0 to "Ровная", 1 to "Кривая"), tab, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { tab = it }
            Spacer(Modifier.height(8.dp))
            if (tab == 1) { VelocityEditor(vm); return@PanelShell }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f).forEach { q -> Chip("${trimNum(q)}×", abs(s - q) < .005f && vm.selClip?.curve.isNullOrEmpty()) { vm.setSpeed(q) } }
        }
        Spacer(Modifier.height(6.dp))
        SliderRow("Точно", v, -1f..1f, { "${trimNum((4f.pow(it) * 100).roundToInt() / 100f)}×" }, origin = 0f, default = 0f, onStart = vm::beginGesture, onEnd = vm::endGesture) { x -> vm.setSpeed((4f.pow(x) * 100).roundToInt() / 100f) }
        Txt("Тон голоса сохраняется на любой скорости", Type.small, Modifier.padding(horizontal = 20.dp), color = Ph.text3)
    }
}

@Composable
private fun VolumePanel(vm: EditorViewModel) {
    val c = vm.selClip; val l = vm.selLayer; val a = vm.selAudio
    val v = c?.let { if (it.muted) 0f else it.volume } ?: l?.volume ?: a?.volume ?: return
    fun set(x: Float) {
        c?.let { vm.clip(it.id) { q -> q.copy(volume = x, muted = x <= 0f) } }
        l?.let { vm.layer(it.id) { q -> q.copy(volume = x) } }
        a?.let { vm.audio(it.id) { q -> q.copy(volume = x) } }
    }
    PanelShell(vm, "Громкость", { TextAction(if (v > 0) "Выключить звук" else "Включить звук") { set(if (v > 0) 0f else 1f) }; Spacer(Modifier.width(4.dp)) }) {
        Spacer(Modifier.height(20.dp))
        // Левая половина — до 100, правая — усиление до 1000.
        SliderRow("Уровень", volumeToSlider(v), 0f..1f, { pct(sliderToVolume(it)) }, default = .5f, onStart = vm::beginGesture, onEnd = vm::endGesture) { set(sliderToVolume(it)) }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(.5f, 1f, 2f, 3f, 5f, 10f).forEach { q -> Chip(pct(q) + "%", abs(v - q) < .005f) { set(q) } }
        }
        if (v > 1.5f) Txt("На большой громкости звук может хрипеть", Type.small, Modifier.padding(start = 20.dp, top = 10.dp), color = Ph.text3)
    }
}

private fun sliderToVolume(x: Float) = if (x <= .5f) (x * 200).roundToInt() / 100f else 10f.pow((x - .5f) * 2).let { (it * 100).roundToInt() / 100f }
private fun volumeToSlider(v: Float) = if (v <= 1f) v / 2 else .5f + kotlin.math.log10(v.coerceAtMost(10f)) / 2

@Composable
private fun FadePanel(vm: EditorViewModel) {
    val a = vm.selAudio ?: return
    val max = (a.duration / 2f).coerceIn(100f, 8000f)
    PanelShell(vm, "Затухание") {
        Spacer(Modifier.height(12.dp))
        SliderRow("В начале", a.fadeInMs.toFloat().coerceAtMost(max), 0f..max, { "%.1f с".format(it / 1000) }, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.audio(a.id) { it.copy(fadeInMs = v.toLong()) } }
        Spacer(Modifier.height(8.dp))
        SliderRow("В конце", a.fadeOutMs.toFloat().coerceAtMost(max), 0f..max, { "%.1f с".format(it / 1000) }, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.audio(a.id) { it.copy(fadeOutMs = v.toLong()) } }
    }
}

// ---------- Кадр ----------

@Composable
private fun TransformPanel(vm: EditorViewModel) {
    val c = vm.selClip; val l = vm.selLayer
    val t = (c?.transform ?: l?.transform ?: return).let { b -> vm.poseKey()?.let { b.copy(x = it.x, y = it.y, scale = it.scale, rotation = it.rotation, sx = it.sx, sy = it.sy) } ?: b }
    fun pose(f: (Keyframe) -> Keyframe) = vm.setPose(f)
    fun set(f: (Transform) -> Transform) {
        c?.let { vm.clip(it.id) { q -> q.copy(transform = f(q.transform)) } }
        l?.let { vm.layer(it.id) { q -> q.copy(transform = f(q.transform)) } }
    }
    PanelShell(vm, "Кадр", { TextAction("Сбросить") { vm.beginGesture(); vm.setKeys(emptyList()); set { Transform() }; vm.endGesture() }; Spacer(Modifier.width(4.dp)) }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (c != null) {
                Square("fit", "Вписать", !c.fill, Modifier.weight(1f)) { vm.clip(c.id) { it.copy(fill = false) }; pose { it.copy(x = 0f, y = 0f, scale = 1f) } }
                Square("fill", "Заполнить", c.fill, Modifier.weight(1f)) { vm.clip(c.id) { it.copy(fill = true) }; pose { it.copy(x = 0f, y = 0f, scale = 1f) } }
            }
            Square("rotate", "На 90°", false, Modifier.weight(1f)) { pose { it.copy(rotation = ((it.rotation + 90f + 180f) % 360f) - 180f) } }
            Square("fliph", "Отразить", t.flipH, Modifier.weight(1f)) { set { it.copy(flipH = !it.flipH) } }
            Square("flipv", "Перевернуть", t.flipV, Modifier.weight(1f)) { set { it.copy(flipV = !it.flipV) } }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 12.dp)) {
        SliderRow("Размер", t.scale.coerceIn(.1f, 4f), .1f..4f, ::pct, origin = 1f, default = 1f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> pose { it.copy(scale = v) } }
        SliderRow("Поворот", t.rotation.coerceIn(-180f, 180f), -180f..180f, { "${it.roundToInt()}°" }, origin = 0f, default = 0f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> pose { it.copy(rotation = v) } }
        SliderRow("Растяг вбок", t.sx.coerceIn(.2f, 4f), .2f..4f, ::pct, origin = 1f, default = 1f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> pose { it.copy(sx = v) } }
        SliderRow("Растяг вверх", t.sy.coerceIn(.2f, 4f), .2f..4f, ::pct, origin = 1f, default = 1f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> pose { it.copy(sy = v) } }
        }
    }
}

@Composable
private fun Square(icon: String, label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.height(64.dp).tap(desc = label, onClick = onClick).clip(RoundedCornerShape(16.dp)).background(if (on) Ph.light else Ph.s2), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, 21.dp, if (on) Ph.ink else Ph.text)
        Spacer(Modifier.height(4.dp))
        Txt(label, Type.small.copy(fontSize = 10.sp), color = if (on) Ph.ink else Ph.text2, lines = 1)
    }
}

@Composable
private fun OpacityPanel(vm: EditorViewModel) {
    val l = vm.selLayer ?: return
    PanelShell(vm, "Вид") {
        if (l.shape != null) { ColorRow(l.shapeColor, { c -> vm.layer(l.id) { it.copy(shapeColor = c) } }); Spacer(Modifier.height(8.dp)) }
        Txt("Смешение", Type.small, Modifier.padding(start = 20.dp, bottom = 6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            blendModes.forEach { b -> Chip(b.name, l.blend == b.id) { vm.layer(l.id) { it.copy(blend = b.id) } } }
        }
        Spacer(Modifier.height(8.dp))
        SliderRow("Видимость", vm.poseKey()?.opacity ?: l.opacity, 0f..1f, ::pct, default = 1f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.setPose { it.copy(opacity = v) } }
        if (l.kind == LayerKind.MEDIA) {
            SliderRow("Скругление", l.corner, 0f..1f, ::pct, default = 0f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> vm.layer(l.id) { it.copy(corner = v) } }
        }
    }
}

// ---------- Звук ----------

@Composable
private fun AudioPanel(vm: EditorViewModel) {
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> u?.let { vm.addAudio(it, AudioKind.MUSIC) } }
    val video = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> u?.let { vm.addAudioFromVideo(it) } }
    PanelShell(vm, "Звук") {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigAction("folder", "Музыка с устройства", Ph.teal, Modifier.weight(1f)) { vm.pause(); file.launch(arrayOf("audio/*")) }
                BigAction("film", "Звук из видео", Ph.blue, Modifier.weight(1f)) { vm.pause(); video.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }
            }
            Spacer(Modifier.height(10.dp))
            BigAction("mic", "Записать голос", Ph.lime, Modifier.fillMaxWidth()) { vm.panel = Panel.VOICE }
            Spacer(Modifier.height(14.dp))
            Txt("Звуковые эффекты", Type.label, color = Ph.text2)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Sfx.all.forEach { s -> Chip(s.name, false, icon = s.icon) { vm.addSfx(s) } }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
fun BigAction(icon: String, label: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Row(modifier.height(58.dp).tap(onClick = onClick, desc = label).clip(RoundedCornerShape(18.dp)).background(Ph.s2).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, 22.dp, color)
        Spacer(Modifier.width(10.dp))
        Txt(label, Type.label, lines = 2)
    }
}

@Composable
private fun VoicePanel(vm: EditorViewModel) {
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) vm.startRecording() else vm.message = "Без доступа к микрофону запись не начнётся" }
    val level by animateFloatAsState(vm.recordLevel, label = "lvl")
    DisposableEffect(Unit) { onDispose { vm.stopRecording() } }
    PanelShell(vm, "Запись голоса") {
        Column(Modifier.fillMaxSize().padding(bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(
                Modifier.size(96.dp).tap(desc = if (vm.recording) "Остановить запись" else "Начать запись") {
                    if (vm.recording) vm.stopRecording()
                    else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.startRecording()
                    else ask.launch(Manifest.permission.RECORD_AUDIO)
                },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val r = 32.dp.toPx()
                    if (vm.recording) drawCircle(Ph.danger.copy(alpha = .25f), r + 4.dp.toPx() + level * 14.dp.toPx())
                    drawCircle(Ph.light, r + 5.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
                    if (vm.recording) drawRoundRect(Ph.danger, Offset(center.x - 13.dp.toPx(), center.y - 13.dp.toPx()), Size(26.dp.toPx(), 26.dp.toPx()), CornerRadius(7.dp.toPx()))
                    else drawCircle(Ph.danger, r - 1.dp.toPx())
                }
            }
            Spacer(Modifier.height(8.dp))
            Txt(if (vm.recording) "Идёт запись. Коснитесь, чтобы остановить" else "Коснитесь и говорите под видео", Type.label, color = Ph.text2)
        }
    }
}

// ---------- Картинки ----------

@Composable
private fun PicturesPanel(vm: EditorViewModel) {
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> u?.let { vm.addOverlayMedia(it) } }
    PanelShell(vm, "Картинки") {
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BigAction("search", "Найти в Pinterest", Ph.coral, Modifier.weight(1f)) { vm.pause(); vm.panel = Panel.NONE; vm.pinOpen = true }
            BigAction("image", "Из галереи", Ph.blue, Modifier.weight(1f)) { vm.pause(); gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        }
        Spacer(Modifier.height(14.dp))
        Txt("Фигуры", Type.label, Modifier.padding(horizontal = 20.dp), color = Ph.text2)
        Spacer(Modifier.height(4.dp))
        LazyVerticalGrid(GridCells.Adaptive(52.dp), Modifier.weight(1f), contentPadding = PaddingValues(12.dp, 0.dp, 12.dp, 12.dp)) {
            items(shapeIds) { s ->
                Box(Modifier.height(56.dp).tap(scaleTo = .8f, desc = s) { vm.addShape(s) }, contentAlignment = Alignment.Center) {
                    val img = remember(s) { vm.engine.text.shape(s, 0xFFF6F2EA, 96).asImageBitmap() }
                    Image(img, null, Modifier.size(34.dp))
                }
            }
        }
    }
}

// ---------- Анимация ----------

@Composable
private fun AnimationPanel(vm: EditorViewModel) {
    val l = vm.selLayer ?: return
    var tab by remember { mutableIntStateOf(0) }
    val max = (l.duration / 2f).coerceIn(150f, 2000f)
    fun preview(out: Boolean) { vm.seek(if (out) (l.end - 1100).coerceAtLeast(l.start) else l.start); vm.engine.play() }
    PanelShell(vm, "Анимация") {
        Segmented(listOf(0 to "Появление", 1 to "Исчезание", 2 to "Цикл"), tab, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { tab = it }
        Spacer(Modifier.height(14.dp))
        val items = (if (tab == 2) Anims.loop else Anims.inOut).filter { it.id != "type" || l.kind == LayerKind.TEXT }
        val cur = when (tab) { 0 -> l.animIn; 1 -> l.animOut; else -> l.animLoop }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items.forEach { n ->
                Chip(n.name, cur == n.id) {
                    vm.layer(l.id) { when (tab) { 0 -> it.copy(animIn = n.id, animInMs = if (n.id == "type" && it.animIn != "type") minOf(1200, it.duration / 2) else it.animInMs); 1 -> it.copy(animOut = n.id); else -> it.copy(animLoop = n.id) } }
                    if (n.id != "none") preview(tab == 1)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        if (tab < 2 && cur != "none") {
            val d = (if (tab == 0) l.animInMs else l.animOutMs).toFloat().coerceIn(100f, max)
            SliderRow("Длительность", d, 100f..max, { "%.1f с".format(it / 1000) }, default = 500f.coerceAtMost(max), onStart = vm::beginGesture, onEnd = { vm.endGesture(); preview(tab == 1) }) { v ->
                vm.layer(l.id) { if (tab == 0) it.copy(animInMs = v.toLong()) else it.copy(animOutMs = v.toLong()) }
            }
        }
    }
}

// ---------- Текст ----------

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private val fontFamilies by lazy {
    Fonts.all.associate { f ->
        f.id to FontFamily(Font(f.res, FontWeight(f.weight), variationSettings = if (f.weight != 400) FontVariation.Settings(FontVariation.weight(f.weight)) else FontVariation.Settings()))
    }
}

@Composable
private fun TextPanel(vm: EditorViewModel) {
    val l = vm.selLayer?.takeIf { it.kind == LayerKind.TEXT } ?: return
    val s = l.text ?: return
    val focus = remember { FocusRequester() }
    val fm = LocalFocusManager.current
    var tab by remember { mutableIntStateOf(0) }
    var field by remember(l.id) { mutableStateOf(TextFieldValue(s.text, TextRange(0, s.text.length))) }
    var focused by remember { mutableStateOf(false) }
    fun set(f: (TextSpec) -> TextSpec) = vm.layer(l.id) { it.copy(text = f(it.text!!)) }
    LaunchedEffect(vm.editingText) {
        if (vm.editingText == l.id) { vm.pause(); runCatching { focus.requestFocus() }; vm.editingText = null }
    }
    // Отмена шага меняет текст снаружи — подхватываем.
    LaunchedEffect(s.text) { if (s.text != field.text) field = TextFieldValue(s.text, TextRange(s.text.length)) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                field,
                { v ->
                    val old = field.text
                    field = v
                    if (v.text != old) set { it.copy(text = v.text) }
                },
                Modifier.weight(1f).focusRequester(focus).onFocusChanged { if (it.isFocused && !focused) vm.beginGesture() else if (!it.isFocused && focused) vm.endGesture(); focused = it.isFocused }
                    .clip(RoundedCornerShape(14.dp)).background(Ph.s3).padding(horizontal = 14.dp, vertical = 11.dp),
                textStyle = Type.body, maxLines = 2, cursorBrush = SolidColor(Ph.amber),
            )
            IconBtn("check", "Готово", size = 46.dp, tint = Ph.light) {
                fm.clearFocus()
                if (field.text.isBlank()) vm.deleteSelected() else vm.panel = Panel.NONE
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp)) {
            listOf("Стили", "Шрифт", "Цвет", "Обводка", "Плашка", "Тень", "Строка").forEachIndexed { i, n ->
                Column(Modifier.height(40.dp).tap { tab = i; fm.clearFocus() }.padding(horizontal = 10.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Txt(n, Type.label, color = if (tab == i) Ph.text else Ph.text3)
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.size(16.dp, 3.dp).clip(CircleShape).background(if (tab == i) Ph.amber else Color.Transparent))
                }
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 10.dp)) {
            when (tab) {
                0 -> LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(textPresets) { p ->
                        Column(Modifier.width(92.dp).tap(desc = p.name) { set { p.spec.copy(text = it.text, align = it.align) } }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(92.dp, 66.dp).clip(RoundedCornerShape(16.dp)).background(Ph.s3).padding(8.dp), contentAlignment = Alignment.Center) { PresetSample(vm, p) }
                            Spacer(Modifier.height(5.dp))
                            Txt(p.name, Type.small, lines = 1)
                        }
                    }
                }
                1 -> Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Fonts.all.forEach { f ->
                        val on = s.font == f.id
                        Box(Modifier.height(56.dp).tap(desc = f.name) { set { it.copy(font = f.id) } }.clip(RoundedCornerShape(16.dp)).background(if (on) Ph.light else Ph.s3).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                            Txt(f.name, Type.title.copy(fontFamily = fontFamilies[f.id], fontWeight = FontWeight(f.weight), fontSize = if (f.id == "pressstart") 11.sp else 17.sp), color = if (on) Ph.ink else Ph.text, lines = 1)
                        }
                    }
                }
                2 -> ColorRow(s.color, { c -> set { it.copy(color = c) } }, Modifier.padding(top = 10.dp))
                3 -> {
                    ColorRow(s.strokeColor, { c -> set { it.copy(strokeColor = c, strokeWidth = if (it.strokeWidth == 0f) .4f else it.strokeWidth) } })
                    SliderRow("Толщина", s.strokeWidth, 0f..1f, ::pct, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> set { it.copy(strokeWidth = v) } }
                }
                4 -> {
                    ColorRow(s.bgColor, { c -> set { it.copy(bgColor = c) } }, allowNone = true)
                    SliderRow("Скругление", s.bgRadius, 0f..1f, ::pct, default = .35f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> set { it.copy(bgRadius = v) } }
                }
                5 -> {
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Тень", !s.glow) { set { it.copy(glow = false, shadow = if (it.shadow == 0f) .5f else it.shadow) } }
                        Chip("Свечение", s.glow) { set { it.copy(glow = true, shadow = if (it.shadow == 0f) .8f else it.shadow) } }
                    }
                    Spacer(Modifier.height(8.dp))
                    ColorRow(s.shadowColor, { c -> set { it.copy(shadowColor = c, shadow = if (it.shadow == 0f) .6f else it.shadow) } })
                    SliderRow("Сила", s.shadow, 0f..1f, ::pct, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> set { it.copy(shadow = v) } }
                }
                6 -> {
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("alignl", "alignc", "alignr").forEachIndexed { i, ic ->
                            val on = s.align == i
                            Box(Modifier.size(46.dp, 36.dp).tap(desc = "Выравнивание") { set { it.copy(align = i) } }.clip(RoundedCornerShape(12.dp)).background(if (on) Ph.light else Ph.s3), contentAlignment = Alignment.Center) { Icon(ic, 18.dp, if (on) Ph.ink else Ph.text2) }
                        }
                        Chip("АБВ", s.uppercase) { set { it.copy(uppercase = !it.uppercase) } }
                    }
                    SliderRow("Размер", s.size, 24f..240f, { "${it.roundToInt()}" }, default = 84f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> set { it.copy(size = v) } }
                    SliderRow("Разрядка", s.letterSpacing, -.1f..(.6f), ::pct, origin = 0f, default = 0f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> set { it.copy(letterSpacing = v) } }
                    SliderRow("Интервал", s.lineHeight, .7f..2f, ::pct, default = 1f, onStart = vm::beginGesture, onEnd = vm::endGesture) { v -> set { it.copy(lineHeight = v) } }
                }
            }
        }
    }
}

@Composable
private fun PresetSample(vm: EditorViewModel, p: TextPreset) {
    val img by produceState<ImageBitmap?>(null, p) {
        value = withContext(Dispatchers.Default) { vm.engine.text.render(p.spec.copy(text = "Свет"), 1080f, .5f, 1f).asImageBitmap() }
    }
    img?.let { Image(it, null, Modifier.fillMaxSize().graphicsLayer {}, contentScale = ContentScale.Fit) }
}
