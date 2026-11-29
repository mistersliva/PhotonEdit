package com.photon.edit.engine.gl

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20.*
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Минимальная обёртка EGL14. Конфиг с EGL_RECORDABLE, чтобы писать в MediaCodec. */
class Egl {
    val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: EGLContext
    private val dummy: EGLSurface

    init {
        val v = IntArray(2)
        check(EGL14.eglInitialize(display, v, 0, v, 1)) { "eglInitialize" }
        val base = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
        )
        config = choose(base + intArrayOf(EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE))
            ?: choose(base + intArrayOf(EGL14.EGL_NONE))
            ?: error("Нет подходящей конфигурации EGL")
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext" }
        dummy = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 2, EGL14.EGL_HEIGHT, 2, EGL14.EGL_NONE), 0)
        makeCurrent(null)
    }

    private fun choose(attr: IntArray): EGLConfig? {
        val out = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        return if (EGL14.eglChooseConfig(display, attr, 0, out, 0, 1, n, 0) && n[0] > 0) out[0] else null
    }

    fun createWindow(native: Any): EGLSurface? {
        val s = EGL14.eglCreateWindowSurface(display, config, native, intArrayOf(EGL14.EGL_NONE), 0)
        return if (s == null || s == EGL14.EGL_NO_SURFACE) null else s
    }

    fun makeCurrent(s: EGLSurface?): Boolean = EGL14.eglMakeCurrent(display, s ?: dummy, s ?: dummy, context)
    fun swap(s: EGLSurface): Boolean = EGL14.eglSwapBuffers(display, s)
    fun setTime(s: EGLSurface, ns: Long) = EGLExt.eglPresentationTimeANDROID(display, s, ns)
    fun destroy(s: EGLSurface) { EGL14.eglDestroySurface(display, s) }

    fun release() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, dummy)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }
}

class Program(vs: String, fs: String) {
    val id: Int
    private val locs = HashMap<String, Int>()

    init {
        val v = compile(GL_VERTEX_SHADER, vs)
        val f = compile(GL_FRAGMENT_SHADER, fs)
        id = glCreateProgram()
        glAttachShader(id, v); glAttachShader(id, f)
        glBindAttribLocation(id, 0, "aPos"); glBindAttribLocation(id, 1, "aTex")
        glLinkProgram(id)
        val ok = IntArray(1)
        glGetProgramiv(id, GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "link: " + glGetProgramInfoLog(id) }
        glDeleteShader(v); glDeleteShader(f)
    }

    private fun compile(type: Int, src: String): Int {
        val s = glCreateShader(type)
        glShaderSource(s, src.trimStart())
        glCompileShader(s)
        val ok = IntArray(1)
        glGetShaderiv(s, GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "shader: " + glGetShaderInfoLog(s) }
        return s
    }

    fun use() = glUseProgram(id)
    fun loc(n: String) = locs.getOrPut(n) { glGetUniformLocation(id, n) }
    fun f(n: String, x: Float) = glUniform1f(loc(n), x)
    fun f(n: String, x: Float, y: Float) = glUniform2f(loc(n), x, y)
    fun v3(n: String, v: FloatArray) = glUniform3fv(loc(n), 1, v, 0)
    fun arr(n: String, v: FloatArray) = glUniform1fv(loc("$n[0]"), v.size, v, 0)
    fun m4(n: String, m: FloatArray) = glUniformMatrix4fv(loc(n), 1, false, m, 0)
    fun tex(n: String, unit: Int, target: Int, tex: Int) {
        glActiveTexture(GL_TEXTURE0 + unit)
        glBindTexture(target, tex)
        glUniform1i(loc(n), unit)
    }
}

class Fbo(val w: Int, val h: Int) {
    val tex: Int
    private val fb: Int

    init {
        tex = genTexture(GL_TEXTURE_2D)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
        val a = IntArray(1)
        glGenFramebuffers(1, a, 0)
        fb = a[0]
        glBindFramebuffer(GL_FRAMEBUFFER, fb)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
    }

    fun bind() {
        glBindFramebuffer(GL_FRAMEBUFFER, fb)
        glViewport(0, 0, w, h)
    }

    fun release() {
        glDeleteTextures(1, intArrayOf(tex), 0)
        glDeleteFramebuffers(1, intArrayOf(fb), 0)
    }
}

fun genTexture(target: Int): Int {
    val a = IntArray(1)
    glGenTextures(1, a, 0)
    glBindTexture(target, a[0])
    glTexParameteri(target, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
    glTexParameteri(target, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
    glTexParameteri(target, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
    glTexParameteri(target, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
    return a[0]
}

fun genOes() = genTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)

class BitmapTexture(bmp: Bitmap) {
    val id: Int
    val w = bmp.width
    val h = bmp.height

    init {
        id = genTexture(GL_TEXTURE_2D)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
        GLUtils.texImage2D(GL_TEXTURE_2D, 0, bmp, 0)
        // Мипмапы для NPOT в ES2 гарантированы не везде — при ошибке откатываемся на LINEAR.
        glGetError()
        glGenerateMipmap(GL_TEXTURE_2D)
        if (glGetError() != GL_NO_ERROR) glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
    }

    fun release() = glDeleteTextures(1, intArrayOf(id), 0)
}

fun floats(vararg v: Float) = ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(v); position(0) }!!
