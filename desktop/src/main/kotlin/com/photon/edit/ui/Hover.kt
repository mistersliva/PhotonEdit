package com.photon.edit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

/** Подсветка под курсором. */
fun Modifier.hoverTint(radius: Int = 10) = composed {
    val src = remember { MutableInteractionSource() }
    val on by src.collectIsHoveredAsState()
    hoverable(src).then(if (on) Modifier.background(Ph.line, RoundedCornerShape(radius.dp)) else Modifier)
}

/** Подсказка с горячей клавишей. */
@Composable
fun Tip(text: String, content: @Composable () -> Unit) = TooltipArea(
    tooltip = { Box(Modifier.clip(RoundedCornerShape(9.dp)).background(Ph.s4).padding(horizontal = 10.dp, vertical = 6.dp)) { Txt(text, Type.small, color = Ph.text) } },
    delayMillis = 450, tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(8.dp, 8.dp), alignment = Alignment.BottomEnd), content = content,
)
