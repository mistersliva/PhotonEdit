package com.photon.edit.engine.gl

import android.graphics.Bitmap
import android.opengl.GLES11Ext
import android.opengl.GLES20.*
import android.opengl.Matrix
import com.photon.edit.engine.*
import com.photon.edit.model.*
import kotlin.math.ceil
import kotlin.math.max

/** Кадр видео в виде внешней текстуры. */
class VideoTex(val tex: Int, val matrix: FloatArray, val width: Int, val height: Int)

interface FrameSource {
    /** null — кадр ещё не готов. */
    fun video(itemId: String): VideoTex?
    fun image(uri: String): Bitmap?
}

/** Собирает кадр: фон → клипы → переход → эффекты → слои. Живёт в одном GL-потоке. */
class Compositor(private val text: TextRenderer) {
    private val pos = floats(-.5f, -.5f, .5f, -.5f, -.5f, .5f, .5f, .5f)
    private val tex = floats(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f)
    private val fullPos = floats(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val fullTex = floats(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
    private val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val flipV = FloatArray(16).also {
        Matrix.setIdentityM(it, 0); Matrix.translateM(it, 0, 0f, 1f, 0f); Matrix.scaleM(it, 0, 1f, -1f, 1f)
    }
    private val flipY = FloatArray(16).also { Matrix.setIdentityM(it, 0); Matrix.scaleM(it, 0, 1f, -1f, 1f) }
    private val zero = FloatArray(11)
    private val zero3 = FloatArray(3)

    private val layerOes by lazy { Program(Shaders.VERT, Shaders.layer(true)) }
    private val layer2d by lazy { Program(Shaders.VERT, Shaders.layer(false)) }
    private val blit by lazy { Program(Shaders.VERT, Shaders.BLIT) }
    private val copy by lazy { Program(Shaders.VERT, Shaders.COPY) }
    private val blur by lazy { Program(Shaders.VERT, Shaders.BLUR) }
    private val programs = HashMap<String, Program>()

    private val fbos = HashMap<String, Fbo>()
    private val bitmaps = object : LinkedHashMap<String, BitmapTexture>(16, .75f, true) {}
    private val uploaded = HashMap<String, Bitmap>()
    private var w = 0
    private var h = 0

    private fun fbo(name: String, fw: Int = w, fh: Int = h): Fbo {
        fbos[name]?.let { if (it.w == fw && it.h == fh) return it; it.release() }
        return Fbo(fw, fh).also { fbos[name] = it }
    }

    /** Рисует кадр в текстуру. null — нет нужного кадра, стоит оставить предыдущий. */
    fun render(project: Project, plan: FramePlan, src: FrameSource, width: Int, height: Int): Int? {
        w = width; h = height
        glDisable(GL_DEPTH_TEST)
        if (!mainReady(plan.a, src) || !mainReady(plan.b, src)) return null

        var scene = fbo("A")
        drawMain(scene, project, plan.a, src, plan.t)
        if (plan.b != null) {
            val b = fbo("B")
            drawMain(b, project, plan.b, src, plan.t)
            val out = fbo("T")
            out.bind()
            glDisable(GL_BLEND)
            val p = programs.getOrPut("t:" + plan.transition) { Program(Shaders.VERT, Shaders.transition(plan.transition)) }
            p.use()
            p.tex("uTex", 0, GL_TEXTURE_2D, scene.tex)
            p.tex("uTex2", 1, GL_TEXTURE_2D, b.tex)
            p.f("uRes", w.toFloat(), h.toFloat()); p.f("uTime", plan.t / 1000f); p.f("uP", plan.progress)
            fullscreen(p)
            scene = out
        }
        for ((i, e) in plan.effects.withIndex()) {
            val out = fbo("E" + i % 2)
            out.bind()
            glDisable(GL_BLEND)
            val p = programs.getOrPut("e:" + e.id) { Program(Shaders.VERT, Shaders.effect(e.id)) }
            p.use()
            p.tex("uTex", 0, GL_TEXTURE_2D, scene.tex)
            p.f("uRes", w.toFloat(), h.toFloat()); p.f("uTime", e.localSec); p.f("uP", e.amount); p.f("uBeat", e.beat)
            fullscreen(p)
            scene = out
        }
        for (l in plan.layers) scene = drawLayer(scene, l, src, plan.t)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        return scene.tex
    }

    fun present(texture: Int, vw: Int, vh: Int) {
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glViewport(0, 0, vw, vh)
        glDisable(GL_BLEND)
        blit.use()
        blit.tex("uTex", 0, GL_TEXTURE_2D, texture)
        fullscreen(blit)
    }

    fun read(texture: Int, rw: Int, rh: Int): Bitmap {
        val f = fbo("R", rw, rh)
        f.bind()
        glDisable(GL_BLEND)
        blit.use()
        blit.tex("uTex", 0, GL_TEXTURE_2D, texture)
        // Переворачиваем: glReadPixels отдаёт строки снизу вверх.
        blit.m4("uMvp", flipY)
        blit.m4("uTexM", identity)
        glEnableVertexAttribArray(0); glEnableVertexAttribArray(1)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, fullPos)
        glVertexAttribPointer(1, 2, GL_FLOAT, false, 0, fullTex)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        val buf = java.nio.ByteBuffer.allocateDirect(rw * rh * 4)
        glReadPixels(0, 0, rw, rh, GL_RGBA, GL_UNSIGNED_BYTE, buf)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        return Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(buf) }
    }

    private fun mainReady(m: MainItem?, src: FrameSource): Boolean {
        m ?: return true
        val c = m.span.clip
        return if (c.media.kind == MediaKind.VIDEO) src.video(c.id) != null else src.image(c.media.uri) != null
    }

    private fun drawMain(target: Fbo, project: Project, m: MainItem?, src: FrameSource, t: Long) {
        val bg = project.background
        target.bind()
        glDisable(GL_BLEND)
        glClearColor(((bg.color shr 16) and 255) / 255f, ((bg.color shr 8) and 255) / 255f, (bg.color and 255) / 255f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        m ?: return
        val c = m.span.clip
        val canvasA = w.toFloat() / h
        val vt = if (c.media.kind == MediaKind.VIDEO) src.video(c.id) else null
        val bt = if (vt == null) imageTex(c.media.uri, src) else null
        val aspect = vt?.takeIf { it.width > 0 && it.height > 0 }?.let { it.width.toFloat() / it.height } ?: c.media.aspect

        val (bw, bh) = clipBaseSize(aspect, canvasA, c.fill)
        val local = m.localMs.toFloat()
        val tr = c.poseAtLocal(local).tr
        val covers = c.keys.isEmpty() && c.mask.kind == MaskKind.NONE && c.chroma == null && c.opacity >= 1f && tr.rotation == 0f && bw * tr.scale >= .999f && bh * tr.scale >= .999f && tr.x == 0f && tr.y == 0f
        if (bg.kind == BgKind.BLUR && !covers) {
            val sw = max(8, w / 8); val sh = max(8, h / 8)
            val s1 = fbo("S1", sw, sh); val s2 = fbo("S2", sw, sh)
            s1.bind()
            val (fw, fh) = clipBaseSize(aspect, canvasA, true)
            quad(vt, bt, sw, sh, Pose(Transform(flipH = tr.flipH, flipV = tr.flipV), 1f), fw, fh, Look(c.filterId, c.filterAmount, c.adjust), t)
            glDisable(GL_BLEND)
            blur.use()
            val passes = 1 + (bg.blur * 3).toInt()
            repeat(passes) { i ->
                val r = 1f + i * .8f
                s2.bind()
                blur.tex("uTex", 0, GL_TEXTURE_2D, s1.tex); blur.f("uDir", r / sw, 0f); blur.f("uP", 1f); fullscreen(blur)
                s1.bind()
                blur.tex("uTex", 0, GL_TEXTURE_2D, s2.tex); blur.f("uDir", 0f, r / sh); blur.f("uP", if (i == passes - 1) .72f else 1f); fullscreen(blur)
            }
            target.bind()
            blit.use()
            blit.tex("uTex", 0, GL_TEXTURE_2D, s1.tex)
            fullscreen(blit)
        }
        val look = Look(c.filterId, c.filterAmount, c.adjust, mask = c.mask, chroma = c.chroma)
        composite(target, "normal", c.motionBlur, c.keys.isNotEmpty(), { o -> c.poseAtLocal(local + o) }) { pose -> quad(vt, bt, w, h, pose, bw, bh, look, t) }
    }

    /** Цвет, форма и вырезание элемента. */
    private class Look(
        val filterId: String, val filterAmount: Float, val adjust: Adjust,
        val corner: Float = 0f, val wipe: Float = 1f, val mask: MaskSpec = MaskSpec(), val chroma: ChromaSpec? = null,
    )

    /** Рисует элемент с размытием движения и режимом наложения; возвращает буфер, где теперь сцена. */
    private fun composite(scene: Fbo, blend: String, mb: Float, moving: Boolean, pose: (Float) -> Pose, draw: (Pose) -> Unit): Fbo {
        val half = mb * 32f // половина выдержки, мс
        val a = pose(-half); val b = pose(half)
        val blurred = mb > .01f && moving && (
            kotlin.math.abs(a.tr.x - b.tr.x) * w + kotlin.math.abs(a.tr.y - b.tr.y) * h +
                kotlin.math.abs(a.tr.scale - b.tr.scale) * w * .5f + kotlin.math.abs(a.tr.rotation - b.tr.rotation) * w * .006f > 1.5f)
        if (!blurred && blend == "normal") {
            scene.bind()
            draw(pose(0f))
            return scene
        }
        val acc = fbo("L")
        acc.bind()
        glClearColor(0f, 0f, 0f, 0f); glClear(GL_COLOR_BUFFER_BIT)
        if (!blurred) draw(pose(0f)) else {
            val one = fbo("M")
            val n = 14
            for (i in 0 until n) {
                one.bind()
                glClearColor(0f, 0f, 0f, 0f); glClear(GL_COLOR_BUFFER_BIT)
                draw(pose(-half + 2 * half * (i + .5f) / n))
                acc.bind()
                glEnable(GL_BLEND)
                glBlendColor(0f, 0f, 0f, 1f / (i + 1))
                glBlendFunc(GL_CONSTANT_ALPHA, GL_ONE_MINUS_CONSTANT_ALPHA)
                copy.use(); copy.tex("uTex", 0, GL_TEXTURE_2D, one.tex); fullscreen(copy)
            }
        }
        if (blend == "normal") {
            scene.bind()
            glEnable(GL_BLEND)
            glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
            copy.use(); copy.tex("uTex", 0, GL_TEXTURE_2D, acc.tex); fullscreen(copy)
            return scene
        }
        val out = if (scene === fbos["P0"]) fbo("P1") else fbo("P0")
        out.bind()
        glDisable(GL_BLEND)
        val p = programs.getOrPut("b:$blend") { Program(Shaders.VERT, Shaders.blend(blend)) }
        p.use()
        p.tex("uTex", 0, GL_TEXTURE_2D, scene.tex); p.tex("uTex2", 1, GL_TEXTURE_2D, acc.tex)
        fullscreen(p)
        return out
    }

    private fun drawLayer(scene: Fbo, item: LayerItem, src: FrameSource, t: Long): Fbo {
        val l = item.layer
        val canvasA = w.toFloat() / h
        val (bw, bh) = l.baseSize(canvasA, text::measure)
        val a = item.anim
        val now = l.poseAtLocal(item.localMs.toFloat(), item.still)
        if (now.opacity <= .002f || now.tr.scale <= .001f) return scene
        val unitW = if (canvasA >= 1f) 1080f * canvasA else 1080f
        val px = w / unitW
        val vt: VideoTex?
        val bt: BitmapTexture?
        val k = quality(px * now.tr.scale)
        when (l.kind) {
            LayerKind.TEXT -> {
                val spec = l.text ?: return scene
                vt = null
                val reveal = if (a.reveal >= 1f) 1f else ceil(a.reveal * spec.text.length) / max(1, spec.text.length)
                if (reveal <= 0f) return scene
                bt = cached("txt:$k:$reveal:$unitW:${spec.hashCode()}") { text.render(spec, unitW, k, reveal) }
            }
            LayerKind.STICKER -> {
                vt = null
                val side = (260 * k).toInt().coerceIn(32, 1024)
                bt = if (l.shape != null) cached("shp:$k:${l.shape}:${l.shapeColor}") { text.shape(l.shape, l.shapeColor, side) }
                else cached("emo:$k:${l.emoji}") { text.emoji(l.emoji ?: "", side) }
            }
            else -> {
                val m = l.media ?: return scene
                if (m.kind == MediaKind.VIDEO) { vt = src.video(l.id) ?: return scene; bt = null }
                else { vt = null; bt = imageTex(m.uri, src) ?: return scene }
            }
        }
        val look = Look(l.filterId, l.filterAmount, l.adjust, if (l.kind == LayerKind.MEDIA) l.corner * .5f else 0f, a.wipe, l.mask, l.chroma)
        val local = item.localMs.toFloat()
        val moving = l.keys.isNotEmpty() || l.animIn != "none" || l.animOut != "none" || l.animLoop != "none"
        return composite(scene, l.blend, l.motionBlur, moving, { o -> l.poseAtLocal((local + o).coerceAtLeast(0f), item.still) }) { pose -> quad(vt, bt, w, h, pose, bw, bh, look, t) }
    }

    private fun quality(k: Float) = when { k <= .5f -> .5f; k <= 1f -> 1f; k <= 1.5f -> 1.5f; k <= 2f -> 2f; else -> 3f }

    private fun quad(vt: VideoTex?, bt: BitmapTexture?, cw: Int, ch: Int, pose: Pose, baseW: Float, baseH: Float, look: Look, t: Long) {
        val tr = pose.tr
        val filterId = look.filterId
        val adjust = look.adjust
        val p = if (vt != null) layerOes else layer2d
        p.use()
        val pw = baseW * tr.scale * cw; val ph = baseH * tr.scale * ch
        val m = FloatArray(16); val proj = FloatArray(16); val mvp = FloatArray(16)
        Matrix.orthoM(proj, 0, 0f, cw.toFloat(), ch.toFloat(), 0f, -1f, 1f)
        Matrix.setIdentityM(m, 0)
        Matrix.translateM(m, 0, (.5f + tr.x) * cw, (.5f + tr.y) * ch, 0f)
        Matrix.rotateM(m, 0, tr.rotation, 0f, 0f, 1f)
        Matrix.scaleM(m, 0, pw * if (tr.flipH) -1f else 1f, ph * if (tr.flipV) -1f else 1f, 1f)
        Matrix.multiplyMM(mvp, 0, proj, 0, m, 0)
        p.m4("uMvp", mvp)
        p.m4("uTexM", vt?.matrix ?: flipV)
        if (vt != null) p.tex("uTex", 0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, vt.tex)
        else p.tex("uTex", 0, GL_TEXTURE_2D, (bt ?: return).id)
        val f = Filters.get(filterId)
        val graded = filterId != "none" || !adjust.isNeutral
        p.f("uGrade", if (graded) 1f else 0f)
        p.f("uFilter", if (filterId == "none") 0f else look.filterAmount)
        p.arr("uF", if (graded) f.adjust.array() else zero)
        p.v3("uFs", if (graded) f.shadowTint else zero3)
        p.v3("uFh", if (graded) f.highlightTint else zero3)
        p.arr("uA", if (graded) adjust.array() else zero)
        p.f("uOpacity", pose.opacity)
        p.f("uPremul", if (vt != null) 0f else 1f)
        p.f("uWipe", look.wipe)
        p.f("uSize", pw, ph)
        p.f("uCorner", look.corner * minOf(pw, ph))
        val tw = vt?.width ?: bt!!.w; val th = vt?.height ?: bt!!.h
        p.f("uTexel", 1f / max(1, tw), 1f / max(1, th))
        p.f("uTime", (t % 100000) / 1000f)
        val mk = look.mask
        p.f("uMask", mk.kind.ordinal.toFloat())
        if (mk.kind != MaskKind.NONE) {
            glUniform4f(p.loc("uMaskP"), mk.x, mk.y, mk.w, mk.h)
            glUniform3f(p.loc("uMaskQ"), Math.toRadians(mk.rotation.toDouble()).toFloat(), mk.feather * .5f, if (mk.invert) 1f else 0f)
        }
        val ck = look.chroma
        glUniform3f(p.loc("uKeyP"), if (ck != null) 1f else 0f, (ck?.similarity ?: 0f) * .5f, (ck?.smooth ?: 0f) * .4f)
        if (ck != null) glUniform3f(p.loc("uKey"), ((ck.color shr 16) and 255) / 255f, ((ck.color shr 8) and 255) / 255f, (ck.color and 255) / 255f)
        glEnable(GL_BLEND)
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        glEnableVertexAttribArray(0); glEnableVertexAttribArray(1)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, pos)
        glVertexAttribPointer(1, 2, GL_FLOAT, false, 0, tex)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun Adjust.array() = floatArrayOf(exposure, contrast, saturation, temperature, tint, highlights, shadows, fade, sharpen, vignette, grain)

    private fun fullscreen(p: Program) {
        p.m4("uMvp", identity); p.m4("uTexM", identity)
        glEnableVertexAttribArray(0); glEnableVertexAttribArray(1)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, fullPos)
        glVertexAttribPointer(1, 2, GL_FLOAT, false, 0, fullTex)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun imageTex(uri: String, src: FrameSource): BitmapTexture? {
        val bmp = src.image(uri) ?: return null
        if (uploaded[uri] !== bmp) { bitmaps.remove("img:$uri")?.release(); uploaded[uri] = bmp }
        return cached("img:$uri") { bmp }
    }

    private fun cached(key: String, make: () -> Bitmap): BitmapTexture {
        bitmaps[key]?.let { return it }
        while (bitmaps.size >= 40) {
            val k = bitmaps.keys.first()
            bitmaps.remove(k)?.release()
            uploaded.remove(k.removePrefix("img:"))
        }
        return BitmapTexture(make()).also { bitmaps[key] = it }
    }

    fun release() {
        fbos.values.forEach { it.release() }; fbos.clear()
        bitmaps.values.forEach { it.release() }; bitmaps.clear()
    }
}
