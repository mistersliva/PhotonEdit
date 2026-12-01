package com.photon.edit

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.photon.edit.ui.Ph
import com.photon.edit.ui.PhotonTheme
import com.photon.edit.ui.editor.DesktopEditor
import com.photon.edit.ui.editor.EditorState
import com.photon.edit.ui.home.DesktopHome
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Dimension
import java.io.File

private interface Dwm : StdCallLibrary {
    fun DwmSetWindowAttribute(hwnd: Pointer, attr: Int, value: IntByReference, size: Int): Int
}

/** Тёмная рамка окна под цвет приложения. */
private fun darkTitle(handle: Long) = runCatching {
    val d = Native.load("dwmapi", Dwm::class.java)
    d.DwmSetWindowAttribute(Pointer(handle), 20, IntByReference(1), 4)
    d.DwmSetWindowAttribute(Pointer(handle), 35, IntByReference(0x0E0C0B), 4)
}

fun main(args: Array<String>) {
    Thread.setDefaultUncaughtExceptionHandler { t, e ->
        System.err.println("Поток ${t.name}"); e.printStackTrace()
        runCatching { File(PhotonApp.dir, "error.log").appendText("${java.util.Date()} ${t.name}\n${e.stackTraceToString()}\n") }
    }
    application {
        val state = rememberWindowState(placement = WindowPlacement.Maximized, position = WindowPosition(Alignment.Center), size = DpSize(1440.dp, 900.dp))
        var editor by remember { mutableStateOf<EditorState?>(null) }
        val icon = remember { BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(object {}.javaClass.getResourceAsStream("/photon.png")!!.readBytes()).toComposeImageBitmap()) }
        val opened = remember { args.mapNotNull { a -> File(a).takeIf { it.exists() } }.toMutableList() }
        fun close() { editor?.close(); editor = null }
        Window(
            onCloseRequest = { close(); Thread.sleep(150); exitApplication() }, state = state, title = "Photon", icon = icon,
            onPreviewKeyEvent = { editor?.key(it) ?: false },
        ) {
            LaunchedEffect(Unit) { window.minimumSize = Dimension(1100, 680); darkTitle(window.windowHandle) }
            PhotonTheme {
                Box(Modifier.fillMaxSize().background(Ph.ink)) {
                    AnimatedContent(editor, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }) { e ->
                        if (e == null) DesktopHome(opened) { id -> editor = EditorState(id) }
                        else DesktopEditor(e) { close() }
                    }
                }
            }
        }
    }
}
