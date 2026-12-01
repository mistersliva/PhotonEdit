package com.photon.edit.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize

@Composable
fun PreviewSurface(vm: EditorViewModel, modifier: Modifier) {
    Canvas(modifier.onSizeChanged { vm.engine.size(it.width, it.height) }) {
        vm.engine.frame?.let { drawImage(it, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Medium) }
    }
}
