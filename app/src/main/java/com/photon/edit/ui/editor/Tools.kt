package com.photon.edit.ui.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.photon.edit.model.*
import com.photon.edit.ui.*
import kotlinx.coroutines.delay

class ToolActions(val addMain: () -> Unit, val addOverlay: () -> Unit, val replace: () -> Unit)

class Tool(val icon: String, val label: String, val tint: Color = Ph.text, val enabled: Boolean = true, val active: Boolean = false, val run: () -> Unit)

fun toolsFor(vm: EditorViewModel, a: ToolActions, kind: String): List<Tool> {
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
fun Toast(vm: EditorViewModel, modifier: Modifier) {
    val m = vm.message
    LaunchedEffect(m) { if (m != null) { delay(2400); if (vm.message == m) vm.message = null } }
    var last by remember { mutableStateOf("") }
    if (m != null) last = m
    AnimatedVisibility(m != null, modifier, enter = fadeIn() + slideInVertically { -it / 2 }, exit = fadeOut()) {
        Box(Modifier.padding(horizontal = 24.dp).clip(RoundedCornerShape(14.dp)).background(Ph.light).padding(horizontal = 16.dp, vertical = 10.dp)) { Txt(last, Type.label, color = Ph.ink) }
    }
}
