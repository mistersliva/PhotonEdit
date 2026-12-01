package com.photon.edit.ui.editor

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.photon.edit.model.*
import com.photon.edit.ui.*
import com.photon.edit.ui.home.MenuItem
import java.awt.Cursor
import java.awt.Desktop
import java.net.URI

@Composable
fun DesktopEditor(s: EditorState, onClose: () -> Unit) {
    val vm = s.vm
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    var rename by remember { mutableStateOf(false) }
    var leftW by remember { mutableStateOf(330.dp) }
    var rightW by remember { mutableStateOf(350.dp) }
    var bottomH by remember { mutableStateOf(290.dp) }
    LaunchedEffect(vm.project) { if (vm.loaded) s.syncBin() }
    LaunchedEffect(vm.loaded, s.viewW) { if (vm.loaded && s.zoom == 0f && s.viewW > 0) s.fitAll() }
    // Общие панели просят открыть соседнюю — на ПК она живёт слева.
    LaunchedEffect(vm.panel) {
        val t = when (vm.panel) {
            Panel.AUDIO, Panel.VOICE -> LeftTab.AUDIO
            Panel.STICKERS -> LeftTab.PICTURES
            Panel.EFFECTS -> LeftTab.EFFECTS
            Panel.BEAT_EDIT -> LeftTab.BEATS
            Panel.TRANSITION -> LeftTab.TRANSITIONS
            else -> null
        }
        if (t != null) s.tab = t
    }
    LaunchedEffect(vm.pinOpen) {
        if (vm.pinOpen) {
            vm.pinOpen = false
            runCatching { Desktop.getDesktop().browse(URI("https://www.pinterest.com/")) }
            vm.message = "Скопируйте картинку и нажмите Ctrl+V или перетащите её сюда"
        }
    }

    CompositionLocalProvider(LocalPanelDone provides false) {
        Box(
            Modifier.fillMaxSize().background(Ph.ink)
                .dragAndDropTarget({ true }, remember { dropFiles({ s.over = it }) { p, _, d -> s.dropped(d, p, density.density) } }),
        ) {
            Column(Modifier.fillMaxSize()) {
                TopBar(s, { rename = true }, onClose)
                Row(Modifier.weight(1f)) {
                    Rail(s)
                    Box(Modifier.width(leftW).fillMaxHeight().background(Ph.s1)) { LeftPanel(s) }
                    Grip(true) { leftW = (leftW + it).coerceIn(260.dp, 560.dp) }
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        Box(
                            Modifier.weight(1f).fillMaxWidth().padding(14.dp).pointerInput(Unit) { awaitEachGesture { awaitFirstDown(false, PointerEventPass.Initial); focus.clearFocus() } },
                        ) {
                            PreviewPane(vm, Modifier.fillMaxSize())
                            vm.engine.glError?.let { e -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Txt(e, Type.title, color = Ph.danger) } }
                        }
                        Transport(s)
                    }
                    Grip(true) { rightW = (rightW - it).coerceIn(300.dp, 560.dp) }
                    Box(Modifier.width(rightW).fillMaxHeight().background(Ph.s1)) { Inspector(s) }
                }
                Grip(false) { bottomH = (bottomH - it).coerceIn(180.dp, 560.dp) }
                Column(Modifier.fillMaxWidth().height(bottomH)) {
                    TimelineBar(s)
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (vm.loaded && vm.project.clips.isEmpty()) Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                            Txt("Лента пуста", Type.title); Spacer(Modifier.height(4.dp)); Txt("Перетащите сюда видео и фото", Type.body, color = Ph.text2)
                        }
                        DesktopTimeline(s, Modifier.fillMaxSize().onGloballyPositioned { s.timelineBounds = it.boundsInWindow() })
                    }
                }
            }
            s.drag?.let { b ->
                Box(Modifier.offset { IntOffset(s.dragAt.x.toInt() - 40, s.dragAt.y.toInt() - 28) }.size(96.dp, 64.dp).graphicsLayer { alpha = .9f; rotationZ = -3f }.clip(RoundedCornerShape(12.dp)).border(2.dp, Ph.light, RoundedCornerShape(12.dp)).background(Ph.s3)) { Thumb(s, b) }
            }
            if (s.over) Box(Modifier.fillMaxSize().padding(10.dp).border(2.dp, Ph.amber, RoundedCornerShape(22.dp)))
            Toast(vm, Modifier.align(Alignment.TopCenter).padding(top = 66.dp))
            vm.busy?.let { b ->
                Box(Modifier.fillMaxSize().background(Ph.ink.copy(alpha = .78f)).tap(scaleTo = 1f) {}, contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = Ph.light, strokeWidth = 3.dp); Spacer(Modifier.height(14.dp)); Txt(b, Type.label)
                        vm.busyCancel?.let { c -> Spacer(Modifier.height(18.dp)); GhostButton("Отменить", height = 44.dp, onClick = c) }
                    }
                }
            }
            AnimatedVisibility(s.full, enter = fadeIn(), exit = fadeOut()) {
                Box(Modifier.fillMaxSize().background(Color.Black).tap(scaleTo = 1f) { vm.toggle() }) {
                    PreviewPane(vm, Modifier.fillMaxSize(), interactive = false, corner = 0)
                    IconBtn("close", "Закрыть", Modifier.align(Alignment.TopEnd).padding(16.dp), bg = Color(0x66000000)) { s.full = false }
                }
            }
            AnimatedVisibility(s.exporting, enter = fadeIn(), exit = fadeOut()) { ExportDialog(vm) { s.exporting = false } }
            AnimatedVisibility(s.help, enter = fadeIn(), exit = fadeOut()) { HelpOverlay { s.help = false } }
        }
    }
    if (rename) NameDialog("Название проекта", vm.project.name, "Сохранить", { rename = false }) { vm.rename(it) }
}

/** Разделитель панелей. */
@Composable
private fun Grip(vertical: Boolean, onDrag: (androidx.compose.ui.unit.Dp) -> Unit) {
    val d = LocalDensity.current
    val cb by rememberUpdatedState(onDrag)
    Box(
        (if (vertical) Modifier.width(5.dp).fillMaxHeight() else Modifier.height(5.dp).fillMaxWidth()).background(Ph.ink).hoverTint(0)
            .pointerHoverIcon(PointerIcon(Cursor(if (vertical) Cursor.E_RESIZE_CURSOR else Cursor.N_RESIZE_CURSOR)))
            .pointerInput(Unit) { detectDragGestures { c, o -> c.consume(); cb(with(d) { (if (vertical) o.x else o.y).toDp() }) } },
    )
}

@Composable
private fun TopBar(s: EditorState, onRename: () -> Unit, onBack: () -> Unit) {
    val vm = s.vm
    var ratio by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Tip("К проектам") { IconBtn("back", "К проектам", onClick = onBack) }
        Mark(Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Txt(vm.project.name, Type.title, Modifier.widthIn(max = 420.dp).tap(scaleTo = 1f, desc = "Переименовать", onClick = onRename).padding(6.dp), lines = 1)
        Spacer(Modifier.weight(1f))
        Tip("Отменить · Ctrl+Z") { IconBtn("undo", "Отменить", enabled = vm.canUndo, iconSize = 20.dp) { vm.undo() } }
        Tip("Вернуть · Ctrl+Y") { IconBtn("redo", "Вернуть", enabled = vm.canRedo, iconSize = 20.dp) { vm.redo() } }
        Tip("Горячие клавиши · F1") { IconBtn("keyboard", "Горячие клавиши", iconSize = 20.dp) { s.help = true } }
        Spacer(Modifier.width(6.dp))
        Box {
            Row(Modifier.height(38.dp).tap(desc = "Формат кадра") { ratio = true }.clip(RoundedCornerShape(13.dp)).background(Ph.s2).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon("ratio", 16.dp, Ph.text2); Spacer(Modifier.width(8.dp)); Txt(vm.project.ratio.label, Type.time)
            }
            DropdownMenu(ratio, { ratio = false }, containerColor = Ph.s2) {
                Ratio.entries.forEach { r -> MenuItem("ratio", "${r.label}  ${r.hint}", if (r == vm.project.ratio) Ph.amber else Ph.text) { ratio = false; vm.edit { it.copy(ratio = r) } } }
            }
        }
        Spacer(Modifier.width(10.dp))
        PrimaryButton("Экспорт", icon = "export", height = 38.dp, enabled = vm.project.clips.isNotEmpty()) { vm.pause(); s.exporting = true }
        Spacer(Modifier.width(6.dp))
    }
}

@Composable
private fun Rail(s: EditorState) {
    Column(Modifier.width(76.dp).fillMaxHeight().padding(vertical = 6.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        LeftTab.entries.forEach { t ->
            val on = s.tab == t
            Column(Modifier.padding(vertical = 2.dp).size(66.dp, 60.dp).clip(RoundedCornerShape(16.dp)).background(if (on) Ph.s3 else Color.Transparent).hoverTint(16).tap(desc = t.label) { s.tab = t }, Arrangement.Center, Alignment.CenterHorizontally) {
                Icon(t.icon, 21.dp, if (on) Ph.light else Ph.text2)
                Spacer(Modifier.height(5.dp))
                Txt(t.label, Type.small, color = if (on) Ph.text else Ph.text2, lines = 1)
            }
        }
    }
}

@Composable
private fun LeftPanel(s: EditorState) {
    val vm = s.vm
    when (s.tab) {
        LeftTab.MEDIA -> MediaBin(s)
        LeftTab.AUDIO -> if (vm.panel == Panel.VOICE) PanelContent(vm, Panel.VOICE) else PanelContent(vm, Panel.AUDIO)
        LeftTab.TEXT -> TextLibrary(s)
        LeftTab.EFFECTS -> PanelContent(vm, Panel.EFFECTS)
        LeftTab.PICTURES -> PanelContent(vm, Panel.STICKERS)
        LeftTab.BEATS -> PanelContent(vm, Panel.BEAT_EDIT)
        LeftTab.TRANSITIONS -> {
            val n = vm.project.clips.size
            if (n < 2) Hint("Переходы", "Нужно хотя бы два клипа на ленте.")
            else {
                // Не выбран стык — берём ближайший к лучу.
                if (vm.transitionIndex !in 0 until n - 1) {
                    val i = vm.project.spans.dropLast(1).indices.minBy { kotlin.math.abs(vm.project.spans[it].visualEnd - vm.time) }
                    SideEffect { vm.transitionIndex = i }
                } else key(vm.transitionIndex) { PanelContent(vm, Panel.TRANSITION) }
            }
        }
    }
}

@Composable
private fun Hint(title: String, text: String) = Column(Modifier.padding(20.dp)) { Txt(title, Type.title); Spacer(Modifier.height(8.dp)); Txt(text, Type.body, color = Ph.text2) }

@Composable
private fun MediaBin(s: EditorState) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(58.dp).padding(start = 20.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt("Медиа", Type.title, Modifier.weight(1f))
            PrimaryButton("Добавить", icon = "plus", height = 38.dp) { s.import(Files.pick(Files.ANY, true)) }
        }
        if (s.bin.isEmpty()) Column(Modifier.fillMaxSize().padding(16.dp).border(1.dp, Ph.line, RoundedCornerShape(20.dp)), Arrangement.Center, Alignment.CenterHorizontally) {
            Icon("folder", 30.dp, Ph.text3); Spacer(Modifier.height(10.dp)); Txt("Перетащите сюда видео, фото и музыку", Type.label, color = Ph.text2, align = androidx.compose.ui.text.style.TextAlign.Center)
        } else LazyVerticalGrid(GridCells.Adaptive(132.dp), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(s.bin, key = { it.uri }) { b -> BinTile(s, b) }
        }
    }
}

@Composable
private fun Thumb(s: EditorState, b: BinItem) {
    s.vm.thumbs.version.intValue
    val img = b.media?.let { s.vm.thumbs.get(it, it.durationMs / 4) }
    if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    else Box(Modifier.fillMaxSize().background(if (b.media == null) Ph.teal.copy(alpha = .22f) else Ph.s3), contentAlignment = Alignment.Center) { Icon(if (b.media == null) "music" else "film", 24.dp, if (b.media == null) Ph.teal else Ph.text3) }
}

@Composable
private fun BinTile(s: EditorState, b: BinItem) {
    val density = LocalDensity.current.density
    var at by remember { mutableStateOf(Offset.Zero) }
    var menu by remember { mutableStateOf(false) }
    Column(
        Modifier.onGloballyPositioned { at = Offset(it.boundsInWindow().left, it.boundsInWindow().top) }
            .pointerInput(b) {
                detectDragGestures(
                    onDragStart = { s.drag = b; s.dragAt = at + it },
                    onDrag = { c, _ -> c.consume(); s.dragAt = at + c.position },
                    onDragEnd = { if (s.timelineBounds.contains(s.dragAt)) s.dropOnTimeline(b, s.dragAt, density); s.drag = null },
                    onDragCancel = { s.drag = null },
                )
            },
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(14.dp)).background(Ph.s3)) {
            Thumb(s, b)
            val d = b.media?.durationMs ?: b.audioMs
            if (d > 0) Box(Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xB30B0C0E)).padding(horizontal = 5.dp, vertical = 2.dp)) { Txt(formatTime(d), Type.small, color = Ph.text) }
            Box(Modifier.align(Alignment.BottomEnd).padding(5.dp)) { Tip("На ленту") { Box(Modifier.size(28.dp).tap(desc = "На ленту") { s.add(b) }.clip(CircleShape).background(Ph.light), contentAlignment = Alignment.Center) { Icon("plus", 16.dp, Ph.ink) } } }
            Box(Modifier.align(Alignment.TopEnd)) {
                IconBtn("more", "Ещё", Modifier.padding(3.dp), 28.dp, 16.dp, bg = Color(0x800B0C0E)) { menu = true }
                DropdownMenu(menu, { menu = false }, containerColor = Ph.s2) {
                    MenuItem("plus", "На ленту") { menu = false; s.add(b) }
                    if (b.media != null) MenuItem("overlay", "Наложением") { menu = false; s.overlay(b) }
                    if (b.media?.hasAudio == true) MenuItem("extract", "Только звук") { menu = false; s.vm.addAudioFromVideo(Uri.parse(b.uri)) }
                    MenuItem("trash", "Убрать из медиа", Ph.danger) { menu = false; s.removeFromBin(b) }
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        Txt(b.name, Type.small, lines = 1)
    }
}

@Composable
private fun TextLibrary(s: EditorState) {
    val vm = s.vm
    PanelShell(vm, "Текст") {
        PrimaryButton("Добавить текст", Modifier.fillMaxWidth().padding(horizontal = 16.dp), icon = "plus", height = 44.dp) { vm.addText() }
        Spacer(Modifier.height(16.dp))
        Txt("Стили", Type.label, Modifier.padding(horizontal = 20.dp), color = Ph.text2)
        Spacer(Modifier.height(8.dp))
        LazyVerticalGrid(GridCells.Adaptive(120.dp), Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(textPresets) { p ->
                Column(Modifier.tap(desc = p.name) { vm.addText(p.spec.copy(text = "Текст")) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(78.dp).clip(RoundedCornerShape(16.dp)).background(Ph.s3).hoverTint(16).padding(10.dp), contentAlignment = Alignment.Center) { PresetSample(vm, p) }
                    Spacer(Modifier.height(5.dp)); Txt(p.name, Type.small, lines = 1)
                }
            }
        }
    }
}

// ---------- Свойства справа ----------

private val own = setOf(Panel.AUDIO, Panel.VOICE, Panel.STICKERS, Panel.EFFECTS, Panel.BEAT_EDIT, Panel.TRANSITION, Panel.NONE)

@Composable
private fun Inspector(s: EditorState) {
    val vm = s.vm
    val actions = remember {
        ToolActions({ vm.insertMedia(Files.pick(Files.VISUAL, true)) }, { Files.pick(Files.VISUAL, false).firstOrNull()?.let(vm::addOverlayMedia) }, { Files.pick(Files.VISUAL, false).firstOrNull()?.let(vm::replaceMedia) })
    }
    val kind = when {
        vm.selClip != null -> "clip:" + vm.selClip!!.media.kind
        vm.selLayer != null -> "layer:" + vm.selLayer!!.kind
        vm.selAudio != null -> "audio"
        else -> "root"
    }
    val fallback = when {
        kind.startsWith("clip") -> Panel.TRANSFORM
        kind == "layer:TEXT" -> Panel.TEXT_STYLE
        kind == "layer:EFFECT" -> Panel.EFFECT_AMOUNT
        kind.startsWith("layer") -> Panel.TRANSFORM
        kind == "audio" -> Panel.VOLUME
        else -> Panel.FILTERS
    }
    var shown by remember(kind) { mutableStateOf(fallback) }
    if (vm.panel !in own) shown = vm.panel
    val title = when {
        kind.startsWith("clip") -> if (vm.selClip?.media?.kind == MediaKind.VIDEO) "Клип" else "Фото"
        kind == "layer:TEXT" -> "Текст"
        kind == "layer:EFFECT" -> Effects.name(vm.selLayer?.effectId)
        kind == "layer:STICKER" -> "Фигура"
        kind == "layer:MEDIA" -> "Наложение"
        kind == "audio" -> vm.selAudio?.name ?: "Звук"
        else -> "Проект"
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(50.dp).padding(start = 20.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(title, Type.title, Modifier.weight(1f), lines = 1)
            if (kind != "root") Tip("Снять выделение · Esc") { IconBtn("close", "Снять выделение", size = 36.dp, iconSize = 17.dp) { vm.select(null) } }
        }
        val tools = toolsFor(vm, actions, kind).filter { kind != "root" || it.icon in setOf("filters", "adjust", "background", "ratio") }.let { l ->
            if (kind == "layer:EFFECT") l + Tool("effects", "Другой") { vm.panel = Panel.EFFECTS } else l
        }.distinctBy { it.label }
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp), maxItemsInEachRow = 5) {
            tools.forEach { t ->
                Column(Modifier.weight(1f).height(54.dp).hoverTint(12).tap(t.enabled, .94f, t.label, t.run), Arrangement.Center, Alignment.CenterHorizontally) {
                    Box(contentAlignment = Alignment.TopEnd) {
                        Icon(t.icon, 19.dp, t.tint)
                        if (t.active) Box(Modifier.offset(4.dp, (-2).dp).size(6.dp).clip(CircleShape).background(Ph.amber))
                    }
                    Spacer(Modifier.height(5.dp))
                    Txt(if (t.icon == "extract") "Звук" else t.label, Type.small.copy(fontSize = androidx.compose.ui.unit.TextUnit(10f, androidx.compose.ui.unit.TextUnitType.Sp)), color = if (t.tint == Ph.text) Ph.text2 else t.tint, lines = 1)
                }
            }
            repeat((5 - tools.size % 5) % 5) { Spacer(Modifier.weight(1f)) }
        }
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().height(1.dp).background(Ph.line))
        Box(Modifier.weight(1f).fillMaxWidth()) { key(kind, shown, vm.selection?.id) { PanelContent(vm, shown) } }
    }
}

// ---------- Управление ----------

@Composable
private fun Transport(s: EditorState) {
    val vm = s.vm
    Box(Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 16.dp)) {
        Row(Modifier.align(Alignment.CenterStart)) {
            Clock(vm)
        }
        Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Tip("В начало · Home") { IconBtn("skipback", "В начало", size = 38.dp, iconSize = 18.dp) { vm.seek(0) } }
            Tip("Кадр назад · ←") { IconBtn("back", "Кадр назад", size = 38.dp, iconSize = 18.dp) { vm.pause(); vm.seek(vm.time - 33) } }
            Tip("Пробел") { Box(Modifier.size(46.dp).tap(desc = if (vm.playing) "Пауза" else "Воспроизвести") { vm.toggle() }.clip(CircleShape).background(Ph.light), contentAlignment = Alignment.Center) { Icon(if (vm.playing) "pause" else "play", 21.dp, Ph.ink) } }
            Tip("Кадр вперёд · →") { IconBtn("chevron", "Кадр вперёд", size = 38.dp, iconSize = 18.dp) { vm.pause(); vm.seek(vm.time + 33) } }
            Tip("В конец · End") { IconBtn("skipnext", "В конец", size = 38.dp, iconSize = 18.dp) { vm.seek(vm.project.duration) } }
        }
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
            if (vm.selKeys != null) {
                val here by remember { derivedStateOf { vm.keyHere() != null } }
                Tip("Ключ · K") { IconBtn(if (here) "diamondfill" else "diamond", "Ключ", size = 40.dp, iconSize = 20.dp, tint = Ph.amber) { vm.toggleKey() } }
            }
            Tip("На весь экран · F") { IconBtn("expand", "На весь экран", size = 40.dp, iconSize = 19.dp) { s.full = true } }
        }
    }
}

@Composable
private fun Clock(vm: EditorViewModel) {
    Row { Txt(formatTime(vm.time, true), Type.time); Txt("  / " + formatTime(vm.project.duration, true), Type.time, color = Ph.text3) }
}

@Composable
private fun TimelineBar(s: EditorState) {
    val vm = s.vm
    Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        val any = vm.selection != null
        Tip("Разрезать · S") { IconBtn("split", "Разрезать", size = 36.dp, iconSize = 18.dp, enabled = vm.project.clips.isNotEmpty()) { vm.split() } }
        Tip("Удалить · Delete") { IconBtn("trash", "Удалить", size = 36.dp, iconSize = 18.dp, enabled = any, tint = Ph.danger) { vm.deleteSelected() } }
        Tip("Копия · Ctrl+D") { IconBtn("copy", "Копия", size = 36.dp, iconSize = 18.dp, enabled = any) { vm.duplicateSelected() } }
        Tip("Реверс · R") { IconBtn("reverse", "Реверс", size = 36.dp, iconSize = 18.dp, enabled = vm.selClip?.media?.kind == MediaKind.VIDEO || vm.selLayer?.isVideo == true) { vm.toggleReverse() } }
        Tip("Растянуть: край меняет скорость") { IconBtn("stretch", "Растянуть", size = 36.dp, iconSize = 18.dp, tint = if (vm.stretchMode) Ph.amber else Ph.text) { vm.stretchMode = !vm.stretchMode } }
        Spacer(Modifier.weight(1f))
        Tip("Показать всё · Ctrl+0") { IconBtn("fit", "Показать всё", size = 36.dp, iconSize = 18.dp) { s.fitAll() } }
        IconBtn("minus", "Мельче", size = 32.dp, iconSize = 16.dp) { s.zoomAround(.8f) }
        val v = (kotlin.math.ln(s.zoom.coerceAtLeast(.004f) / .004f) / kotlin.math.ln(500f))
        LightSlider(v.coerceIn(0f, 1f), 0f..1f, Modifier.width(140.dp), color = Ph.text3, default = -1f, desc = "Масштаб ленты") { x -> s.zoomAround(.004f * Math.pow(500.0, x.toDouble()).toFloat() / s.zoom) }
        IconBtn("plus", "Крупнее", size = 32.dp, iconSize = 16.dp) { s.zoomAround(1.25f) }
    }
}

private val keysHelp = listOf(
    "Пробел" to "Играть или остановить", "S или B" to "Разрезать под лучом", "Delete" to "Удалить выбранное", "Ctrl+D" to "Копия",
    "← →" to "На кадр, с Shift на секунду", "↑ ↓" to "К соседней склейке", "Home, End" to "В начало, в конец", "K" to "Поставить или убрать ключ",
    "T" to "Добавить текст", "R" to "Реверс клипа", "F" to "На весь экран", "Esc" to "Снять выделение",
    "Ctrl+Z, Ctrl+Y" to "Отменить, вернуть", "Ctrl+V" to "Вставить картинку или файлы", "Ctrl+S" to "Сохранить проект", "Ctrl+E" to "Экспорт",
    "Ctrl+колесо" to "Масштаб ленты", "Shift+колесо" to "Прокрутка ленты вбок", "Ctrl+0" to "Вся лента целиком", "Правая кнопка" to "Действия с элементом",
)

@Composable
private fun HelpOverlay(onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Ph.ink.copy(alpha = .82f)).tap(scaleTo = 1f, onClick = onClose), contentAlignment = Alignment.Center) {
        Column(Modifier.width(720.dp).clip(RoundedCornerShape(28.dp)).background(Ph.s2).padding(28.dp)) {
            Txt("Горячие клавиши", Type.display)
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                keysHelp.chunked(10).forEach { col ->
                    Column(Modifier.weight(1f), Arrangement.spacedBy(9.dp)) {
                        col.forEach { (k, t) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(122.dp)) { Box(Modifier.clip(RoundedCornerShape(8.dp)).background(Ph.s4).padding(horizontal = 9.dp, vertical = 4.dp)) { Txt(k, Type.small, color = Ph.text) } }
                                Txt(t, Type.label, color = Ph.text2, lines = 2)
                            }
                        }
                    }
                }
            }
        }
    }
}
