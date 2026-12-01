package com.photon.edit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Density
import com.photon.edit.ui.Ph
import com.photon.edit.ui.PhotonTheme
import java.io.File
import javax.swing.SwingUtilities

/** Окно без окна: рисует интерфейс в картинку и жмёт мышью, не трогая рабочий стол. */
class Stage(private val w: Int, private val h: Int, private val density: Float = 1f, content: @Composable () -> Unit) {
    private lateinit var scene: ImageComposeScene

    init {
        ui { scene = ImageComposeScene(w, h, Density(density)) { PhotonTheme { Box(Modifier.fillMaxSize().background(Ph.ink)) { content() } } } }
    }

    private fun ui(f: () -> Unit) { if (SwingUtilities.isEventDispatchThread()) f() else SwingUtilities.invokeAndWait(f) }

    fun run(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { ui { scene.render(System.nanoTime()) }; Thread.sleep(12) }
    }

    fun shot(f: File) = ui { f.writeBytes(scene.render(System.nanoTime()).encodeToData()!!.bytes) }

    private fun send(t: PointerEventType, p: Offset, pressed: Boolean, right: Boolean = false, scroll: Offset = Offset.Zero, ctrl: Boolean = false, button: Boolean = false) = ui {
        scene.sendPointerEvent(
            t, p, scroll, buttons = PointerButtons(isPrimaryPressed = pressed && !right, isSecondaryPressed = pressed && right),
            keyboardModifiers = PointerKeyboardModifiers(isCtrlPressed = ctrl), button = if (button) (if (right) PointerButton.Secondary else PointerButton.Primary) else null,
        )
    }

    fun click(x: Float, y: Float, right: Boolean = false) {
        val p = Offset(x, y)
        send(PointerEventType.Move, p, false); run(40)
        send(PointerEventType.Press, p, true, right, button = true); run(40)
        send(PointerEventType.Release, p, false, right, button = true); run(250)
    }

    fun dragTo(x0: Float, y0: Float, x1: Float, y1: Float, hold: Long = 0) {
        send(PointerEventType.Move, Offset(x0, y0), false); run(30)
        send(PointerEventType.Press, Offset(x0, y0), true, button = true); run(30)
        for (i in 1..12) { send(PointerEventType.Move, Offset(x0 + (x1 - x0) * i / 12, y0 + (y1 - y0) * i / 12), true); run(20) }
        run(hold)
        send(PointerEventType.Release, Offset(x1, y1), false, button = true); run(250)
    }

    fun wheel(x: Float, y: Float, dy: Float, ctrl: Boolean = false) { send(PointerEventType.Scroll, Offset(x, y), false, scroll = Offset(0f, dy), ctrl = ctrl); run(60) }
    fun hover(x: Float, y: Float) { send(PointerEventType.Move, Offset(x, y), false); run(120) }

    fun close() = ui { scene.close() }
}
