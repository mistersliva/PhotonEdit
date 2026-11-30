package com.photon.edit.ui.editor

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.LifecycleEventEffect
import com.photon.edit.engine.export.ExportManager
import com.photon.edit.engine.export.ExportState
import com.photon.edit.model.*
import com.photon.edit.ui.*
import com.photon.edit.ui.export.ExportScreen
import kotlinx.coroutines.delay

private val TimelineH = 244.dp
private val ToolbarH = 76.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(id: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as android.app.Application
    val store = remember { ViewModelStore() }
    val vm = remember { ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[EditorViewModel::class.java] }
    DisposableEffect(Unit) { onDispose { store.clear() } }
    LaunchedEffect(id) { vm.open(id) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.pause(); vm.saveNow() }

    var exporting by remember { mutableStateOf(ExportManager.state.value.let { it is ExportState.Running && it.projectId == id }) }
    var full by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }

    val main = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(40)) { vm.insertMedia(it) }
    val overlay = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::addOverlayMedia) }
    val replace = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::replaceMedia) }
    val visual = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
    val actions = remember {
        ToolActions({ vm.pause(); main.launch(visual) }, { vm.pause(); overlay.launch(visual) }, { vm.pause(); replace.launch(visual) })
    }

    BackHandler {
        when {
            exporting -> if (ExportManager.state.value !is ExportState.Running) { exporting = false; ExportManager.reset() }
            full -> full = false
            vm.pinOpen -> vm.pinOpen = false
            vm.panel != Panel.NONE -> vm.panel = Panel.NONE
            vm.selection != null -> vm.select(null)
            else -> { vm.pause(); vm.saveNow(); onClose() }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Ph.ink)) {
        val wide = maxWidth > maxHeight && maxWidth > 600.dp
        // Пока открыта клавиатура, убираем ленту и транспорт: место отдаём кадру.
        val typing = vm.panel == Panel.TEXT_STYLE && WindowInsets.isImeVisible
        val deckW = if (maxWidth > 900.dp) 480.dp else 400.dp
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            if (wide) {
                Row(Modifier.weight(1f)) {
                    Column(Modifier.weight(1f)) {
                        TopBar(vm, { rename = true }, { vm.pause(); vm.saveNow(); onClose() }) { vm.pause(); exporting = true }
                        Stage(vm, Modifier.weight(1f))
                        Transport(vm) { full = true }
                        Spacer(Modifier.navigationBarsPadding())
                    }
                    Box(Modifier.width(deckW).fillMaxHeight()) { Deck(vm, actions, Modifier.fillMaxSize(), true) }
                }
            } else {
                TopBar(vm, { rename = true }, { vm.pause(); vm.saveNow(); onClose() }) { vm.pause(); exporting = true }
                Stage(vm, Modifier.weight(1f))
                if (!typing) Transport(vm) { full = true }
                Deck(vm, actions, Modifier.fillMaxWidth(), false)
            }
        }
        Toast(vm, Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 62.dp))
        vm.busy?.let { b ->
            Box(Modifier.fillMaxSize().background(Ph.ink.copy(alpha = .78f)).tap(scaleTo = 1f) {}, contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Ph.light, strokeWidth = 3.dp)
                    Spacer(Modifier.height(14.dp)); Txt(b, Type.label)
                    vm.busyCancel?.let { c -> Spacer(Modifier.height(18.dp)); GhostButton("Отменить", height = 44.dp, onClick = c) }
                }
            }
        }
        AnimatedVisibility(full, enter = fadeIn(), exit = fadeOut()) { FullPreview(vm) { full = false } }
        AnimatedVisibility(vm.pinOpen, enter = fadeIn(tween(160)) + slideInVertically(spring(stiffness = 500f)) { it / 8 }, exit = fadeOut(tween(120))) {
            PinBrowser({ vm.pinOpen = false }) { url -> vm.pinOpen = false; vm.addWebImage(url) }
        }
        AnimatedVisibility(exporting, enter = fadeIn(tween(180)) + slideInVertically(spring(stiffness = 500f)) { it / 8 }, exit = fadeOut()) {
            ExportScreen(vm) { exporting = false; ExportManager.reset() }
        }
    }
    if (rename) NameDialog("Название проекта", vm.project.name, "Сохранить", { rename = false }) { vm.rename(it) }
}

class ToolActions(val addMain: () -> Unit, val addOverlay: () -> Unit, val replace: () -> Unit)

@Composable
private fun TopBar(vm: EditorViewModel, onRename: () -> Unit, onBack: () -> Unit, onExport: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn("back", "Назад к проектам", onClick = onBack)
        Txt(vm.project.name, Type.title, Modifier.weight(1f).tap(scaleTo = .99f, desc = "Переименовать", onClick = onRename).padding(vertical = 8.dp), lines = 1)
        Spacer(Modifier.width(8.dp))
        Row(
            Modifier.height(38.dp).tap(desc = "Изменить формат кадра") { vm.select(null); vm.panel = if (vm.panel == Panel.RATIO) Panel.NONE else Panel.RATIO }
                .clip(RoundedCornerShape(13.dp)).background(Ph.s2).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon("ratio", 16.dp, Ph.text2); Spacer(Modifier.width(6.dp)); Txt(vm.project.ratio.label, Type.time)
        }
        Spacer(Modifier.width(8.dp))
        Row(
            Modifier.height(38.dp).tap(vm.project.clips.isNotEmpty(), desc = "Экспорт", onClick = onExport).clip(RoundedCornerShape(13.dp))
                .background(if (vm.project.clips.isNotEmpty()) Ph.light else Ph.s3).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { Txt("Экспорт", Type.label, color = if (vm.project.clips.isNotEmpty()) Ph.ink else Ph.text3) }
        Spacer(Modifier.width(8.dp))
    }
}

@Composable
private fun Stage(vm: EditorViewModel, modifier: Modifier) {
    Box(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        PreviewPane(vm, Modifier.fillMaxSize())
    }
}

@Composable
private fun Transport(vm: EditorViewModel, onFull: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp)) {
        val total = formatTime(vm.project.duration)
        Txt2(vm, total, Modifier.align(Alignment.CenterStart).padding(start = 10.dp))
        Box(
            Modifier.align(Alignment.Center).size(46.dp).tap(desc = if (vm.playing) "Пауза" else "Воспроизвести") { vm.toggle() }.clip(CircleShape).background(Ph.s2),
            contentAlignment = Alignment.Center,
        ) { Icon(if (vm.playing) "pause" else "play", 22.dp) }
        KeyButton(vm, Modifier.align(Alignment.Center).offset(x = (-54).dp))
        Row(Modifier.align(Alignment.CenterEnd)) {
            IconBtn("undo", "Отменить", enabled = vm.canUndo, iconSize = 20.dp, size = 42.dp) { vm.undo() }
            IconBtn("redo", "Вернуть", enabled = vm.canRedo, iconSize = 20.dp, size = 42.dp) { vm.redo() }
            IconBtn("expand", "На весь экран", iconSize = 19.dp, size = 42.dp, onClick = onFull)
        }
    }
}

/** Ромб: поставить или убрать ключ под лучом. Появляется, когда выбран элемент, который можно двигать. */
@Composable
private fun KeyButton(vm: EditorViewModel, modifier: Modifier) {
    if (vm.selKeys == null) return
    val here by remember { derivedStateOf { vm.keyHere() != null } }
    IconBtn(if (here) "diamondfill" else "diamond", if (here) "Убрать ключ" else "Поставить ключ", modifier, 40.dp, 20.dp, tint = Ph.amber) { vm.toggleKey() }
}

@Composable
private fun Txt2(vm: EditorViewModel, total: String, modifier: Modifier) {
    // Отдельная функция: перерисовывается только счётчик, а не вся панель.
    val s = buildAnnotatedString {
        append(formatTime(vm.time, true))
        pushStyle(SpanStyle(color = Ph.text3)); append("  / $total"); pop()
    }
    androidx.compose.foundation.text.BasicText(s, modifier, Type.time)
}

/** Нижняя часть: лента + панель инструментов; панель настройки выезжает поверх, не закрывая основную дорожку. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Deck(vm: EditorViewModel, actions: ToolActions, modifier: Modifier, wide: Boolean) {
    val textPanel = vm.panel == Panel.TEXT_STYLE
    val typing = textPanel && WindowInsets.isImeVisible && !wide
    Box(modifier.then(if (textPanel) Modifier.imePadding() else Modifier)) {
        if (!typing) Column(if (wide) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().then(if (wide) Modifier.weight(1f) else Modifier.height(TimelineH))) {
                if (vm.project.clips.isEmpty() && vm.loaded) EmptyTimeline(actions.addMain)
                else {
                    Timeline(vm, Modifier.fillMaxSize())
                    Box(
                        Modifier.align(Alignment.TopEnd).padding(top = 30.dp, end = 10.dp).size(44.dp).tap(desc = "Добавить клип", onClick = actions.addMain)
                            .clip(RoundedCornerShape(14.dp)).background(Ph.light),
                        contentAlignment = Alignment.Center,
                    ) { Icon("plus", 22.dp, Ph.ink) }
                }
            }
            Toolbar(vm, actions)
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
        AnimatedVisibility(
            vm.panel != Panel.NONE, Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(spring(dampingRatio = .85f, stiffness = 420f)) { it } + fadeIn(tween(120)),
            exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(160)),
        ) {
            var shown by remember { mutableStateOf(vm.panel) }
            if (vm.panel != Panel.NONE) shown = vm.panel
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)).background(Ph.s1)
                    .border(1.dp, Ph.line, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    // Пустое место панели не должно пропускать касания на ленту под ней.
                    .pointerInput(Unit) { detectTapGestures { } },
            ) {
                Box(Modifier.fillMaxWidth().height(if (typing) 106.dp else TimelineH + ToolbarH - 88.dp)) { PanelContent(vm, shown) }
                if (!textPanel) Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                else Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars.exclude(WindowInsets.ime)))
            }
        }
    }
}

@Composable
private fun EmptyTimeline(onAdd: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Txt("Лента пуста", Type.title)
        Spacer(Modifier.height(4.dp))
        Txt("Добавьте видео или фото, чтобы начать монтаж", Type.body, color = Ph.text2)
        Spacer(Modifier.height(16.dp))
        PrimaryButton("Добавить", icon = "plus", height = 48.dp, onClick = onAdd)
    }
}

private class Tool(val icon: String, val label: String, val tint: Color = Ph.text, val enabled: Boolean = true, val active: Boolean = false, val run: () -> Unit)

@Composable
private fun Toolbar(vm: EditorViewModel, a: ToolActions) {
    val kind = when {
        vm.selClip != null -> "clip:" + vm.selClip!!.media.kind
        vm.selLayer != null -> "layer:" + vm.selLayer!!.kind
        vm.selAudio != null -> "audio"
        else -> "root"
    }
    AnimatedContent(
        kind, Modifier.fillMaxWidth().height(ToolbarH),
        transitionSpec = {
            val dir = if (targetState == "root") -1 else 1
            (fadeIn(tween(160)) + slideInHorizontally(spring(stiffness = 600f)) { dir * it / 10 }) togetherWith fadeOut(tween(90))
        }, label = "tools",
    ) { k ->
        val tools = toolsFor(vm, a, k)
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            if (k != "root") {
                Box(Modifier.padding(start = 10.dp).size(36.dp, 52.dp).tap(desc = "Снять выделение") { vm.select(null) }.clip(RoundedCornerShape(12.dp)).background(Ph.s2), contentAlignment = Alignment.Center) { Icon("back", 18.dp, Ph.text2) }
            }
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp)) {
                tools.filter { it.icon != "trash" }.forEach { t -> ToolButton(t) }
            }
            // «Удалить» всегда под рукой, листать до него не нужно.
            tools.firstOrNull { it.icon == "trash" }?.let { t ->
                Box(Modifier.width(1.dp).height(36.dp).background(Ph.line))
                ToolButton(t)
            }
        }
    }
}

@Composable
private fun ToolButton(t: Tool) {
    Column(
        Modifier.width(74.dp).height(64.dp).tap(t.enabled, .9f, t.label, t.run).graphicsLayer { alpha = if (t.enabled) 1f else .35f },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Icon(t.icon, 23.dp, t.tint)
            if (t.active) Box(Modifier.offset(4.dp, (-2).dp).size(6.dp).clip(CircleShape).background(Ph.amber))
        }
        Spacer(Modifier.height(6.dp))
        Txt(t.label, Type.small, color = if (t.tint == Ph.text) Ph.text2 else t.tint, lines = 1)
    }
}

private fun toolsFor(vm: EditorViewModel, a: ToolActions, kind: String): List<Tool> {
    fun open(p: Panel): () -> Unit = { vm.panel = p }
    val split = Tool("split", "Разделить", enabled = true) { vm.split() }
    val delete = Tool("trash", "Удалить", Ph.danger) { vm.deleteSelected() }
    val dup = Tool("copy", "Копия") { vm.duplicateSelected() }
    return when {
        kind == "root" -> listOf(
            Tool("cut", "Правка", enabled = vm.project.clips.isNotEmpty()) { vm.project.spanAt(vm.time)?.let { vm.select(Selection(SelKind.CLIP, it.clip.id)) } },
            Tool("music", "Звук", run = open(Panel.AUDIO)),
            Tool("beat", "На биты", enabled = vm.project.clips.size > 1, run = open(Panel.BEAT_EDIT)),
            Tool("text", "Текст") { vm.addText() },
            Tool("image", "Картинки", run = open(Panel.STICKERS)),
            Tool("overlay", "Наложение", run = a.addOverlay),
            Tool("effects", "Эффекты", run = open(Panel.EFFECTS)),
            Tool("filters", "Фильтры", run = open(Panel.FILTERS)),
            Tool("adjust", "Цвет", run = open(Panel.ADJUST)),
            Tool("ratio", "Формат", run = open(Panel.RATIO)),
            Tool("background", "Фон", run = open(Panel.BACKGROUND)),
            Tool("mic", "Голос", run = open(Panel.VOICE)),
        )
        kind.startsWith("clip") -> {
            val c = vm.selClip
            val video = c?.media?.kind == MediaKind.VIDEO
            listOfNotNull(
                split,
                Tool("motion", "Движение", active = !c?.keys.isNullOrEmpty(), run = open(Panel.MOTION)),
                Tool("speed", "Скорость", active = c?.speed != 1f || c.curve.isNotEmpty(), run = open(Panel.SPEED)).takeIf { video },
                Tool("stretch", "Растянуть", active = vm.stretchMode) { vm.stretchMode = !vm.stretchMode; vm.message = if (vm.stretchMode) "Тяните за край: длина меняется вместе со скоростью" else "Край снова обрезает" }.takeIf { video },
                Tool("mblur", "Motion blur", active = c != null && (c.flowBlur > 0f || (c.motionBlur > 0f && c.keys.isNotEmpty())), run = open(Panel.MOTION_BLUR)),
                Tool("reverse", "Реверс", active = c?.reversedFrom != null) { vm.toggleReverse() }.takeIf { video },
                Tool(if (c?.muted == true) "mute" else "volume", "Громкость", run = open(Panel.VOLUME)).takeIf { video && c!!.media.hasAudio },
                Tool("filters", "Фильтры", active = c?.filterId != "none", run = open(Panel.FILTERS)),
                Tool("adjust", "Цвет", active = c?.adjust?.isNeutral == false, run = open(Panel.ADJUST)),
                Tool("transform", "Кадр", run = open(Panel.TRANSFORM)),
                Tool("mask", "Маска", active = c != null && c.mask.kind != MaskKind.NONE, run = open(Panel.MASK)),
                Tool("wand", "Хромакей", active = c?.chroma != null, run = open(Panel.CHROMA)),
                delete,
                dup,
                Tool("replace", "Заменить", run = a.replace),
                Tool("extract", "Отделить звук") { vm.extractAudio() }.takeIf { video && c!!.media.hasAudio },
                Tool("freeze", "Стоп-кадр") { vm.freezeFrame() }.takeIf { video },
            )
        }
        kind == "layer:EFFECT" -> listOf(Tool("effects", "Заменить", run = open(Panel.EFFECTS)), Tool("adjust", "Сила и темп", run = open(Panel.EFFECT_AMOUNT)), split, dup, delete)
        kind == "layer:TEXT" -> listOf(
            Tool("edit", "Изменить") { vm.panel = Panel.TEXT_STYLE; vm.editingText = vm.selLayer?.id },
            Tool("style", "Стиль", run = open(Panel.TEXT_STYLE)),
            Tool("motion", "Движение", active = !vm.selLayer?.keys.isNullOrEmpty(), run = open(Panel.MOTION)),
            Tool("anim", "Анимация", active = vm.selLayer?.animated == true, run = open(Panel.ANIMATION)),
            Tool("opacity", "Вид", active = vm.selLayer?.blend != "normal", run = open(Panel.OPACITY)), Tool("mask", "Маска", active = vm.selLayer?.mask?.kind != MaskKind.NONE, run = open(Panel.MASK)), split, dup,
            Tool("front", "Наверх") { vm.selLayer?.let { vm.bringToFront(it.id) } }, delete,
        )
        kind == "layer:STICKER" -> listOf(
            Tool("motion", "Движение", active = !vm.selLayer?.keys.isNullOrEmpty(), run = open(Panel.MOTION)),
            Tool("anim", "Анимация", active = vm.selLayer?.animated == true, run = open(Panel.ANIMATION)),
            Tool("opacity", "Вид", active = vm.selLayer?.blend != "normal", run = open(Panel.OPACITY)), Tool("mask", "Маска", active = vm.selLayer?.mask?.kind != MaskKind.NONE, run = open(Panel.MASK)), Tool("transform", "Кадр", run = open(Panel.TRANSFORM)), split, dup,
            Tool("front", "Наверх") { vm.selLayer?.let { vm.bringToFront(it.id) } }, delete,
        )
        kind == "layer:MEDIA" -> {
            val l = vm.selLayer
            listOfNotNull(
                split,
                Tool("anim", "Анимация", active = l?.animated == true, run = open(Panel.ANIMATION)),
                Tool("motion", "Движение", active = !l?.keys.isNullOrEmpty(), run = open(Panel.MOTION)),
                Tool("opacity", "Вид", active = l?.blend != "normal", run = open(Panel.OPACITY)),
                Tool("mask", "Маска", active = l != null && l.mask.kind != MaskKind.NONE, run = open(Panel.MASK)),
                Tool("wand", "Хромакей", active = l?.chroma != null, run = open(Panel.CHROMA)),
                Tool("reverse", "Реверс", active = l?.reversedFrom != null) { vm.toggleReverse() }.takeIf { l?.isVideo == true },
                Tool("speed", "Скорость", active = l?.speed != 1f, run = open(Panel.SPEED)).takeIf { l?.isVideo == true },
                Tool("stretch", "Растянуть", active = vm.stretchMode) { vm.stretchMode = !vm.stretchMode; vm.message = if (vm.stretchMode) "Тяните за край: длина меняется вместе со скоростью" else "Край снова обрезает" }.takeIf { l?.isVideo == true },
                Tool("volume", "Громкость", run = open(Panel.VOLUME)).takeIf { l?.isVideo == true && l.media!!.hasAudio },
                Tool("filters", "Фильтры", active = l?.filterId != "none", run = open(Panel.FILTERS)),
                Tool("adjust", "Цвет", active = l?.adjust?.isNeutral == false, run = open(Panel.ADJUST)),
                Tool("transform", "Кадр", run = open(Panel.TRANSFORM)), dup,
                Tool("front", "Наверх") { l?.let { vm.bringToFront(it.id) } }, delete,
            )
        }
        kind == "audio" -> {
            val s = vm.selAudio
            listOf(
                Tool("beat", "Биты", active = !s?.beats.isNullOrEmpty(), run = open(Panel.BEATS)), split, Tool("volume", "Громкость", run = open(Panel.VOLUME)),
                Tool("fade", "Затухание", active = (s?.fadeInMs ?: 0) + (s?.fadeOutMs ?: 0) > 0, run = open(Panel.FADE)),
                Tool("speed", "Скорость", active = s?.speed != 1f, run = open(Panel.SPEED)), Tool("stretch", "Растянуть", active = vm.stretchMode) { vm.stretchMode = !vm.stretchMode; vm.message = if (vm.stretchMode) "Тяните за край: длина меняется вместе со скоростью" else "Край снова обрезает" }, dup, delete,
            )
        }
        else -> emptyList()
    }
}

private val Layer.animated get() = animIn != "none" || animOut != "none" || animLoop != "none"

@Composable
private fun Toast(vm: EditorViewModel, modifier: Modifier) {
    val m = vm.message
    LaunchedEffect(m) { if (m != null) { delay(2400); if (vm.message == m) vm.message = null } }
    var last by remember { mutableStateOf("") }
    if (m != null) last = m
    AnimatedVisibility(m != null, modifier, enter = fadeIn() + slideInVertically { -it / 2 }, exit = fadeOut()) {
        Box(Modifier.padding(horizontal = 24.dp).clip(RoundedCornerShape(14.dp)).background(Ph.light).padding(horizontal = 16.dp, vertical = 10.dp)) { Txt(last, Type.label, color = Ph.ink) }
    }
}

@Composable
private fun FullPreview(vm: EditorViewModel, onClose: () -> Unit) {
    val ctx = LocalContext.current
    DisposableEffect(Unit) {
        val win = (ctx as? android.app.Activity)?.window
        val c = win?.let { WindowCompat.getInsetsController(it, it.decorView) }
        c?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { c?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).tap(scaleTo = 1f, desc = "Воспроизвести или остановить") { vm.toggle() }) {
        PreviewPane(vm, Modifier.fillMaxSize(), interactive = false, corner = 0)
        IconBtn("close", "Закрыть", Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp), bg = Color(0x66000000), onClick = onClose)
        Row(
            Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(0x8C000000)).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBtn(if (vm.playing) "pause" else "play", "Воспроизвести") { vm.toggle() }
            LightSlider(vm.time.toFloat(), 0f..vm.project.duration.coerceAtLeast(1).toFloat(), Modifier.weight(1f), color = Ph.light, default = -1f, desc = "Позиция", onStart = { vm.pause() }) { vm.seek(it.toLong(), true) }
            Txt(formatTime(vm.time), Type.time, Modifier.padding(horizontal = 10.dp))
        }
    }
}
