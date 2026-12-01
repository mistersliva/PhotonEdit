package com.photon.edit.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlin.math.abs
import kotlin.math.roundToInt

/** На телефоне у панели есть кнопка «Готово», на ПК панель всегда открыта. */
val LocalPanelDone = staticCompositionLocalOf { true }

@Composable
fun Txt(text: String, style: TextStyle = Type.body, modifier: Modifier = Modifier, color: Color = style.color, lines: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Unspecified) {
    BasicText(text, modifier, style.copy(color = color, textAlign = align), overflow = TextOverflow.Ellipsis, maxLines = lines)
}

/** Нажатие с лёгкой пружиной: интерфейс ощущается физическим. */
fun Modifier.tap(enabled: Boolean = true, scaleTo: Float = .94f, desc: String? = null, onClick: () -> Unit) = composed {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) scaleTo else 1f, spring(dampingRatio = .55f, stiffness = 900f), label = "tap")
    graphicsLayer { scaleX = s; scaleY = s }
        .clickable(src, null, enabled, role = Role.Button, onClickLabel = desc, onClick = onClick)
        .then(if (desc != null) Modifier.semantics { contentDescription = desc } else Modifier)
}

@Composable
fun IconBtn(icon: String, desc: String, modifier: Modifier = Modifier, size: Dp = 44.dp, iconSize: Dp = 22.dp, tint: Color = Ph.text, bg: Color = Color.Transparent, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.size(size).tap(enabled, .88f, desc, onClick).clip(CircleShape).background(bg),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, iconSize, if (enabled) tint else Ph.text3.copy(alpha = .55f)) }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, icon: String? = null, height: Dp = 52.dp, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        modifier.height(height).tap(enabled, .96f, onClick = onClick).clip(RoundedCornerShape(height / 2.6f))
            .background(if (enabled) Ph.light else Ph.s3).padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        val c = if (enabled) Ph.ink else Ph.text3
        if (icon != null) { Icon(icon, 19.dp, c); Spacer(Modifier.width(8.dp)) }
        Txt(text, Type.title, color = c, lines = 1)
    }
}

@Composable
fun GhostButton(text: String, modifier: Modifier = Modifier, icon: String? = null, height: Dp = 52.dp, tint: Color = Ph.text, onClick: () -> Unit) {
    Row(
        modifier.height(height).tap(scaleTo = .96f, onClick = onClick).clip(RoundedCornerShape(height / 2.6f)).background(Ph.s3).padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, 19.dp, tint); Spacer(Modifier.width(8.dp)) }
        Txt(text, Type.title, color = tint, lines = 1)
    }
}

@Composable
fun Chip(text: String, selected: Boolean, modifier: Modifier = Modifier, icon: String? = null, onClick: () -> Unit) {
    val bg by animateColorAsState(if (selected) Ph.light else Ph.s3, label = "chip")
    val fg by animateColorAsState(if (selected) Ph.ink else Ph.text2, label = "chipfg")
    Row(
        modifier.height(36.dp).tap(onClick = onClick).clip(RoundedCornerShape(12.dp)).background(bg).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) { Icon(icon, 16.dp, fg); Spacer(Modifier.width(6.dp)) }
        Txt(text, Type.label, color = fg, lines = 1)
    }
}

@Composable
fun <T> Segmented(items: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    BoxWithConstraints(modifier.height(44.dp).clip(RoundedCornerShape(14.dp)).background(Ph.s2).padding(4.dp)) {
        val w = maxWidth / items.size
        val idx = items.indexOfFirst { it.first == selected }.coerceAtLeast(0)
        val x by animateDpAsState(w * idx, spring(dampingRatio = .8f, stiffness = 600f), label = "seg")
        Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(x.roundToPx(), 0) }.width(w).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(Ph.s4))
        Row {
            items.forEach { (v, label) ->
                Box(Modifier.width(w).fillMaxHeight().tap(scaleTo = .97f) { onSelect(v) }, contentAlignment = Alignment.Center) {
                    Txt(label, Type.label, color = if (v == selected) Ph.text else Ph.text2, lines = 1)
                }
            }
        }
    }
}

/**
 * Слайдер с крупной зоной касания. Двойной тап сбрасывает к базовому значению,
 * на базовом значении есть лёгкий щелчок.
 */
@Composable
fun LightSlider(
    value: Float, range: ClosedFloatingPointRange<Float>, modifier: Modifier = Modifier,
    origin: Float = range.start, default: Float = origin, color: Color = Ph.amber, desc: String = "",
    onStart: () -> Unit = {}, onEnd: () -> Unit = {}, onChange: (Float) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val cur by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val start by rememberUpdatedState(onStart)
    val end by rememberUpdatedState(onEnd)
    var active by remember { mutableStateOf(false) }
    val thumb by animateDpAsState(if (active) 13.dp else 10.dp, label = "thumb")
    val span = range.endInclusive - range.start
    Canvas(
        modifier.height(40.dp)
            .semantics {
                contentDescription = desc
                progressBarRangeInfo = ProgressBarRangeInfo(value, range)
                setProgress { v -> start(); change(v.coerceIn(range.start, range.endInclusive)); end(); true }
            }
            .pointerInput(range) {
                var lastTap = 0L
                val pad = 12.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val w = size.width - pad * 2
                    fun at(x: Float) = (range.start + ((x - pad) / w).coerceIn(0f, 1f) * span)
                    val now = down.uptimeMillis
                    val fracThumb = pad + (cur - range.start) / span * w
                    // Тап рядом с ручкой — тянем относительно, в стороне — прыжок к точке.
                    var base = if (abs(down.position.x - fracThumb) < 26.dp.toPx()) cur else at(down.position.x)
                    val x0 = down.position.x
                    var started = false
                    if (now - lastTap < 280) {
                        start(); change(default); end()
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        lastTap = 0
                        while (awaitPointerEvent().changes.any { it.pressed }) Unit
                        return@awaitEachGesture
                    }
                    lastTap = now
                    if (base != cur) { start(); started = true; active = true; change(base) }
                    var last = base
                    while (true) {
                        val e = awaitPointerEvent()
                        val c = e.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        val dx = c.position.x - x0
                        if (!started && abs(dx) < viewConfiguration.touchSlop / 2) continue
                        if (!started) { start(); started = true; active = true; base = cur }
                        var v = (base + dx / w * span).coerceIn(range.start, range.endInclusive)
                        if (abs(v - default) < span * .018f) {
                            if (last != default) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            v = default
                        }
                        if (v != last) { change(v); last = v }
                        c.consume()
                    }
                    active = false
                    if (started) end()
                }
            },
    ) {
        val pad = 12.dp.toPx()
        val w = size.width - pad * 2
        val cy = size.height / 2
        val th = 4.dp.toPx()
        fun x(v: Float) = pad + (v - range.start) / span * w
        drawRoundRect(Ph.s4, Offset(pad, cy - th / 2), Size(w, th), CornerRadius(th))
        val a = x(origin); val b = x(value)
        drawRoundRect(color, Offset(minOf(a, b), cy - th / 2), Size(abs(b - a), th), CornerRadius(th))
        if (default > range.start && default < range.endInclusive)
            drawRoundRect(Ph.text3, Offset(x(default) - 1.dp.toPx(), cy - 6.dp.toPx()), Size(2.dp.toPx(), 12.dp.toPx()), CornerRadius(2f))
        drawCircle(Ph.s1, thumb.toPx() + 3.dp.toPx(), Offset(b, cy))
        drawCircle(Ph.light, thumb.toPx(), Offset(b, cy))
    }
}

@Composable
fun SliderRow(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, show: (Float) -> String,
    modifier: Modifier = Modifier, origin: Float = range.start, default: Float = origin,
    onStart: () -> Unit, onEnd: () -> Unit, onChange: (Float) -> Unit,
) {
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(label, Type.label, Modifier.width(92.dp), color = Ph.text2, lines = 1)
        LightSlider(value, range, Modifier.weight(1f), origin, default, desc = label, onStart = onStart, onEnd = onEnd, onChange = onChange)
        Txt(show(value), Type.time, Modifier.width(52.dp), align = TextAlign.End, lines = 1)
    }
}

fun pct(v: Float) = "${(v * 100).roundToInt()}"

@Composable
fun ColorRow(selected: Long, onSelect: (Long) -> Unit, modifier: Modifier = Modifier, allowNone: Boolean = false) {
    Row(modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (allowNone) {
            val on = (selected ushr 24) == 0L
            Box(Modifier.size(36.dp).tap(desc = "Без цвета") { onSelect(0x00000000) }.clip(CircleShape).background(Ph.s3).border(2.dp, if (on) Ph.light else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) { Icon("close", 16.dp, Ph.text2) }
        }
        com.photon.edit.model.paletteColors.forEach { c ->
            val on = c == selected
            Box(
                Modifier.size(36.dp).tap(desc = "Цвет") { onSelect(c) }.border(2.dp, if (on) Ph.light else Color.Transparent, CircleShape).padding(if (on) 5.dp else 2.dp)
                    .clip(CircleShape).background(Color(c)).border(1.dp, Ph.line, CircleShape),
            )
        }
    }
}

@Composable
fun SheetDialog(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Ph.s2).padding(22.dp), content = content)
    }
}

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var v by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(initial, androidx.compose.ui.text.TextRange(0, initial.length))) }
    val f = remember { FocusRequester() }
    LaunchedEffect(Unit) { f.requestFocus() }
    SheetDialog(onDismiss) {
        Txt(title, Type.title)
        Spacer(Modifier.height(14.dp))
        BasicTextField(
            v, { v = it }, Modifier.fillMaxWidth().focusRequester(f).clip(RoundedCornerShape(14.dp)).background(Ph.ink).padding(14.dp),
            textStyle = Type.body, singleLine = true, cursorBrush = SolidColor(Ph.amber),
        )
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GhostButton("Отмена", Modifier.weight(1f), height = 48.dp, onClick = onDismiss)
            PrimaryButton(confirm, Modifier.weight(1f), height = 48.dp, enabled = v.text.isNotBlank()) { onDone(v.text.trim()); onDismiss() }
        }
    }
}

@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    SheetDialog(onDismiss) {
        Txt(title, Type.title)
        Spacer(Modifier.height(8.dp))
        Txt(body, Type.body, color = Ph.text2)
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GhostButton("Отмена", Modifier.weight(1f), height = 48.dp, onClick = onDismiss)
            GhostButton(confirm, Modifier.weight(1f), height = 48.dp, tint = Ph.danger) { onDismiss(); onConfirm() }
        }
    }
}

@Composable
fun rippleClick(onClick: () -> Unit): Modifier = Modifier.clickable(remember { MutableInteractionSource() }, ripple(color = Ph.light), onClick = onClick)
