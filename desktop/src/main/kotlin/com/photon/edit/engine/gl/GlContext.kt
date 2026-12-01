package com.photon.edit.engine.gl

import org.lwjgl.glfw.GLFW.*
import org.lwjgl.opengl.GL
import org.lwjgl.system.MemoryUtil.NULL

/** Невидимое окно с контекстом OpenGL. Создаётся и живёт в одном потоке. */
class GlContext {
    private val win: Long

    init {
        synchronized(lock) {
            if (!inited) { check(glfwInit()) { "glfwInit" }; inited = true }
            glfwDefaultWindowHints()
            glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
            win = glfwCreateWindow(16, 16, "photon", NULL, NULL)
        }
        check(win != NULL) { "Видеокарта не дала OpenGL. Обновите драйвер." }
        glfwMakeContextCurrent(win)
        GL.createCapabilities()
    }

    fun close() {
        glfwMakeContextCurrent(NULL)
        GL.setCapabilities(null)
        synchronized(lock) { glfwDestroyWindow(win) }
    }

    private companion object {
        val lock = Any()
        var inited = false
    }
}
