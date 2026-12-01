package android.opengl

import android.graphics.Bitmap
import org.lwjgl.opengl.GL11

object GLUtils {
    fun texImage2D(target: Int, level: Int, b: Bitmap, border: Int) {
        b.pixels.clear()
        GL11.glTexImage2D(target, level, GL11.GL_RGBA8, b.width, b.height, border, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, b.pixels)
    }
}
