package com.photon.edit.ui.editor

import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.geometry.Offset
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File

/** Файлы, картинка или ссылка из перетаскивания и буфера обмена. */
class Dropped(val files: List<File>, val image: java.awt.Image?, val url: String?)

fun read(t: Transferable): Dropped {
    val files = if (t.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) runCatching { (t.getTransferData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>() }.getOrDefault(emptyList()) else emptyList()
    val image = if (files.isEmpty() && t.isDataFlavorSupported(DataFlavor.imageFlavor)) runCatching { t.getTransferData(DataFlavor.imageFlavor) as java.awt.Image }.getOrNull() else null
    val url = if (files.isEmpty() && image == null && t.isDataFlavorSupported(DataFlavor.stringFlavor)) runCatching { (t.getTransferData(DataFlavor.stringFlavor) as String).trim().lines().first() }.getOrNull()?.takeIf { it.startsWith("https://") } else null
    return Dropped(files, image, url)
}

/** Перетаскивание из Проводника и браузера. */
fun dropFiles(onOver: (Boolean) -> Unit, onDrop: (Offset, List<File>, Dropped) -> Unit) = object : DragAndDropTarget {
    override fun onEntered(event: DragAndDropEvent) = onOver(true)
    override fun onExited(event: DragAndDropEvent) = onOver(false)
    override fun onEnded(event: DragAndDropEvent) = onOver(false)
    override fun onDrop(event: DragAndDropEvent): Boolean {
        onOver(false)
        val d = read(event.awtTransferable)
        val loc = (event.nativeEvent as? java.awt.dnd.DropTargetDropEvent)?.location
        onDrop(Offset(loc?.x?.toFloat() ?: 0f, loc?.y?.toFloat() ?: 0f), d.files, d)
        return true
    }
}
