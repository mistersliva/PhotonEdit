package com.photon.edit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.dp
import kotlin.math.sin

@Composable
fun MenuRow(icon: String, text: String, tint: Color = Ph.text, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(52.dp).tap(scaleTo = .98f, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, 21.dp, tint); Spacer(Modifier.width(14.dp)); Txt(text, Type.body, color = tint)
    }
}

/** Знак: луч, призма, четыре дорожки спектра. */
@Composable
fun Mark(modifier: Modifier) = Canvas(modifier) {
    val u = size.width / 24f
    val sw = 2.4f * u
    drawLine(Ph.light, Offset(1.5f * u, 12 * u), Offset(8 * u, 12 * u), sw, StrokeCap.Round)
    drawPrism(Offset(8 * u, 4 * u), Size(4.2f * u, 16 * u))
    listOf(Ph.coral, Ph.amber, Ph.teal, Ph.blue).forEachIndexed { i, c ->
        val y = (5.4f + i * 4.4f) * u
        val dy = (i - 1.5f) * 1.3f * u
        drawLine(c, Offset(15.5f * u, y), Offset((if (i in 1..2) 22.5f else 21f) * u, y + dy), sw, StrokeCap.Round)
    }
}

fun DrawScope.drawPrism(at: Offset, s: Size) {
    val p = Path().apply {
        moveTo(at.x, at.y); lineTo(at.x + s.width, at.y + s.height * .16f)
        lineTo(at.x + s.width, at.y + s.height * .84f); lineTo(at.x, at.y + s.height); close()
    }
    drawPath(p, Ph.light)
    drawPath(p, Ph.light, style = Stroke(s.width * .3f, join = androidx.compose.ui.graphics.StrokeJoin.Round))
}

/** Луч входит слева, за призмой превращается в цветные дорожки монтажа. */
fun DrawScope.beams(t: Float) {
    val w = size.width
    val px = w * .24f
    val cy = size.height * .33f
    val ph = 92.dp.toPx()
    val rowH = 15.dp.toPx()
    val gap = 6.dp.toPx()
    val colors = listOf(Ph.coral, Ph.amber, Ph.teal, Ph.blue, Ph.violet)
    val top = cy - (rowH * 5 + gap * 4) / 2
    // Свечение спектра за дорожками
    colors.forEachIndexed { i, c ->
        val y = top + i * (rowH + gap) + rowH / 2
        val fan = Path().apply {
            moveTo(px + 8.dp.toPx(), cy + (i - 2) * 7.dp.toPx())
            lineTo(px + 44.dp.toPx(), y - rowH / 2); lineTo(w, y - rowH / 2 - (2 - i) * 3.dp.toPx())
            lineTo(w, y + rowH / 2 + (i - 2) * 3.dp.toPx()); lineTo(px + 44.dp.toPx(), y + rowH / 2); close()
        }
        drawPath(fan, Brush.horizontalGradient(listOf(c.copy(alpha = .34f), c.copy(alpha = .03f)), px, w))
    }
    // Входящий луч
    drawLine(Brush.horizontalGradient(listOf(Color.Transparent, Ph.light), 0f, px), Offset(0f, cy), Offset(px, cy), 2.5.dp.toPx())
    drawLine(Brush.horizontalGradient(listOf(Color.Transparent, Ph.light.copy(alpha = .16f)), 0f, px), Offset(0f, cy), Offset(px, cy), 12.dp.toPx())
    // Дорожки-клипы
    val segs = listOf(
        listOf(.0f to .30f, .33f to .62f, .65f to 1.1f), listOf(.06f to .40f, .50f to .78f), listOf(.0f to .52f, .56f to 1.1f),
        listOf(.14f to .44f, .58f to .90f), listOf(.03f to .26f, .34f to .74f),
    )
    val x0 = px + 44.dp.toPx()
    val tw = w - x0
    val clip = Path().apply { addRoundRect(RoundRect(Rect(x0, 0f, w, size.height), CornerRadius.Zero)) }
    clipPath(clip) {
        segs.forEachIndexed { i, row ->
            val y = top + i * (rowH + gap)
            val drift = sin((t + i * .13f) * 6.2832f) * 7.dp.toPx()
            row.forEach { (a, b) ->
                drawRoundRect(colors[i], Offset(x0 + a * tw + drift, y), Size((b - a) * tw - 3.dp.toPx(), rowH), CornerRadius(5.dp.toPx()))
            }
        }
        // Бегущий луч-плейхед
        val hx = x0 + tw * t
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = .28f), Color.Transparent), hx - 26.dp.toPx(), hx + 26.dp.toPx()), Offset(hx - 26.dp.toPx(), top - 8.dp.toPx()), Size(52.dp.toPx(), rowH * 5 + gap * 4 + 16.dp.toPx()))
        drawLine(Color.White, Offset(hx, top - 8.dp.toPx()), Offset(hx, top + rowH * 5 + gap * 4 + 8.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
    }
    drawPrism(Offset(px, cy - ph / 2), Size(13.dp.toPx(), ph))
    // Мягкое затемнение под текст
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Ph.s1), size.height * .5f, size.height * .72f), Offset(0f, size.height * .5f), Size(w, size.height * .5f))
}
