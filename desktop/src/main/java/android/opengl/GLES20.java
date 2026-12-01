package android.opengl;

import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/** OpenGL ES 2 поверх настольного OpenGL: ровно те вызовы, которые нужны композитору. */
public final class GLES20 {
    private GLES20() {}

    public static final int GL_BLEND = GL11.GL_BLEND, GL_CLAMP_TO_EDGE = 0x812F, GL_COLOR_ATTACHMENT0 = 0x8CE0, GL_COLOR_BUFFER_BIT = 0x4000,
        GL_COMPILE_STATUS = 0x8B81, GL_CONSTANT_ALPHA = 0x8003, GL_DEPTH_TEST = 0x0B71, GL_FLOAT = 0x1406, GL_FRAGMENT_SHADER = 0x8B30,
        GL_FRAMEBUFFER = 0x8D40, GL_LINEAR = 0x2601, GL_LINEAR_MIPMAP_LINEAR = 0x2703, GL_LINK_STATUS = 0x8B82, GL_NO_ERROR = 0, GL_ONE = 1,
        GL_ONE_MINUS_CONSTANT_ALPHA = 0x8004, GL_ONE_MINUS_SRC_ALPHA = 0x0303, GL_RGBA = 0x1908, GL_TEXTURE0 = 0x84C0, GL_TEXTURE_2D = 0x0DE1,
        GL_TEXTURE_MAG_FILTER = 0x2800, GL_TEXTURE_MIN_FILTER = 0x2801, GL_TEXTURE_WRAP_S = 0x2802, GL_TEXTURE_WRAP_T = 0x2803,
        GL_TRIANGLE_STRIP = 5, GL_UNSIGNED_BYTE = 0x1401, GL_VERTEX_SHADER = 0x8B31;

    public static void glActiveTexture(int t) { GL13.glActiveTexture(t); }
    public static void glAttachShader(int p, int s) { GL20.glAttachShader(p, s); }
    public static void glBindAttribLocation(int p, int i, String n) { GL20.glBindAttribLocation(p, i, n); }
    public static void glBindFramebuffer(int t, int f) { GL30.glBindFramebuffer(t, f); }
    public static void glBindTexture(int t, int x) { GL11.glBindTexture(t, x); }
    public static void glBlendColor(float r, float g, float b, float a) { GL14.glBlendColor(r, g, b, a); }
    public static void glBlendFunc(int a, int b) { GL11.glBlendFunc(a, b); }
    public static void glClear(int m) { GL11.glClear(m); }
    public static void glClearColor(float r, float g, float b, float a) { GL11.glClearColor(r, g, b, a); }
    public static void glCompileShader(int s) { GL20.glCompileShader(s); }
    public static int glCreateProgram() { return GL20.glCreateProgram(); }
    public static int glCreateShader(int t) { return GL20.glCreateShader(t); }
    public static void glDeleteFramebuffers(int n, int[] a, int o) { for (int i = 0; i < n; i++) GL30.glDeleteFramebuffers(a[o + i]); }
    public static void glDeleteShader(int s) { GL20.glDeleteShader(s); }
    public static void glDeleteTextures(int n, int[] a, int o) { for (int i = 0; i < n; i++) GL11.glDeleteTextures(a[o + i]); }
    public static void glDisable(int c) { GL11.glDisable(c); }
    public static void glDrawArrays(int m, int f, int n) { GL11.glDrawArrays(m, f, n); }
    public static void glEnable(int c) { GL11.glEnable(c); }
    public static void glEnableVertexAttribArray(int i) { GL20.glEnableVertexAttribArray(i); }
    public static void glFramebufferTexture2D(int t, int a, int tt, int x, int l) { GL30.glFramebufferTexture2D(t, a, tt, x, l); }
    public static void glGenFramebuffers(int n, int[] a, int o) { for (int i = 0; i < n; i++) a[o + i] = GL30.glGenFramebuffers(); }
    public static void glGenTextures(int n, int[] a, int o) { for (int i = 0; i < n; i++) a[o + i] = GL11.glGenTextures(); }
    public static void glGenerateMipmap(int t) { GL30.glGenerateMipmap(t); }
    public static int glGetError() { return GL11.glGetError(); }
    public static String glGetProgramInfoLog(int p) { return GL20.glGetProgramInfoLog(p); }
    public static void glGetProgramiv(int p, int n, int[] o, int off) { o[off] = GL20.glGetProgrami(p, n); }
    public static String glGetShaderInfoLog(int s) { return GL20.glGetShaderInfoLog(s); }
    public static void glGetShaderiv(int s, int n, int[] o, int off) { o[off] = GL20.glGetShaderi(s, n); }
    public static int glGetUniformLocation(int p, String n) { return GL20.glGetUniformLocation(p, n); }
    public static void glLinkProgram(int p) { GL20.glLinkProgram(p); }
    public static void glReadPixels(int x, int y, int w, int h, int f, int t, Buffer b) { GL11.glReadPixels(x, y, w, h, f, t, (ByteBuffer) b); }

    /** GLSL ES 1.00 → GLSL 1.30: она понимает precision и старый синтаксис. Внешних текстур на ПК нет. */
    public static void glShaderSource(int s, String src) {
        String t = src.replace("#extension GL_OES_EGL_image_external : require", "").replace("samplerExternalOES", "sampler2D");
        GL20.glShaderSource(s, "#version 130\n" + t);
    }

    public static void glTexImage2D(int t, int l, int f, int w, int h, int b, int ff, int tt, Buffer d) {
        GL11.glTexImage2D(t, l, f == GL_RGBA ? GL11.GL_RGBA8 : f, w, h, b, ff, tt, (ByteBuffer) d);
    }
    public static void glTexParameteri(int t, int n, int v) { GL11.glTexParameteri(t, n, v); }
    public static void glUniform1f(int l, float x) { GL20.glUniform1f(l, x); }
    public static void glUniform1fv(int l, int n, float[] v, int o) { GL20.glUniform1fv(l, v); }
    public static void glUniform1i(int l, int x) { GL20.glUniform1i(l, x); }
    public static void glUniform2f(int l, float x, float y) { GL20.glUniform2f(l, x, y); }
    public static void glUniform3f(int l, float x, float y, float z) { GL20.glUniform3f(l, x, y, z); }
    public static void glUniform3fv(int l, int n, float[] v, int o) { GL20.glUniform3fv(l, v); }
    public static void glUniform4f(int l, float x, float y, float z, float w) { GL20.glUniform4f(l, x, y, z, w); }
    public static void glUniformMatrix4fv(int l, int n, boolean t, float[] m, int o) { GL20.glUniformMatrix4fv(l, t, m); }
    public static void glUseProgram(int p) { GL20.glUseProgram(p); }
    public static void glVertexAttribPointer(int i, int s, int t, boolean n, int st, Buffer b) { GL20.glVertexAttribPointer(i, s, t, n, st, (FloatBuffer) b); }
    public static void glViewport(int x, int y, int w, int h) { GL11.glViewport(x, y, w, h); }
}
