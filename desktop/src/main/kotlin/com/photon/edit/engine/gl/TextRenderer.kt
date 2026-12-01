package com.photon.edit.engine.gl

import android.content.Context
import android.graphics.Bitmap
import com.photon.edit.R
import com.photon.edit.model.Fonts
import com.photon.edit.model.TextSpec
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Data
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.FontVariation
import org.jetbrains.skia.MaskFilter
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.Path
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect
import org.jetbrains.skia.paragraph.Alignment
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.Paragraph
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.TextStyle
import org.jetbrains.skia.paragraph.TypefaceFontProvider
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.max

/** Рисует титры и фигуры в Bitmap. Единицы: короткая сторона холста = 1080. */
class TextRenderer(@Suppress("UNUSED_PARAMETER") context: Context) {
    private val provider = TypefaceFontProvider()
    private val fonts = FontCollection().setAssetFontManager(provider).setDefaultFontManager(FontMgr.default)
    private val natural = HashMap<String, Float>()
    private val sizes = ConcurrentHashMap<Pair<TextSpec, Float>, Pair<Float, Float>>()

    init {
        for (f in Fonts.all) {
            val base = FontMgr.default.makeFromData(Data.makeFromBytes(R.fontData(f.res))) ?: continue
            val face = if (f.weight != 400) base.makeClone(arrayOf(FontVariation("wght", f.weight.toFloat()))) else base
            provider.registerTypeface(face, "ph-" + f.id)
            val m = Font(face, 100f).metrics
            natural[f.id] = (m.descent - m.ascent) / 100f
        }
    }

    private fun shown(s: TextSpec) = (if (s.uppercase) s.text.uppercase() else s.text).ifEmpty { " " }

    private fun build(full: String, n: Int, s: TextSpec, k: Float, maxW: Float, paint: Paint): Paragraph {
        val align = when (s.align) { 0 -> Alignment.LEFT; 2 -> Alignment.RIGHT; else -> Alignment.CENTER }
        val id = Fonts.get(s.font).id
        fun style(p: Paint) = TextStyle().setFontFamilies(arrayOf("ph-$id", "Segoe UI", "Segoe UI Emoji")).setFontSize(s.size * k).setForeground(p)
            .setLetterSpacing(s.letterSpacing * s.size * k).setHeight((natural[id] ?: 1.2f) * s.lineHeight)
        fun make(w: Float): Paragraph {
            val b = ParagraphBuilder(ParagraphStyle().apply { alignment = align }, fonts)
            b.pushStyle(style(paint)); b.addText(full.substring(0, n)); b.popStyle()
            if (n < full.length) { b.pushStyle(style(Paint().apply { color = 0 })); b.addText(full.substring(n)); b.popStyle() }
            return b.build().layout(w)
        }
        val first = make(maxW)
        return make(ceil(first.maxIntrinsicWidth.coerceAtMost(first.longestLine).coerceIn(1f, maxW)) + 1f)
    }

    private fun padding(s: TextSpec, k: Float): Float {
        var p = s.size * .12f
        p += s.strokeWidth * s.size * .12f
        if (s.shadow > 0f) p += s.size * (if (s.glow) .45f else .22f)
        if ((s.bgColor ushr 24) and 255 > 0) p = max(p, s.size * .38f)
        return p * k
    }

    @Synchronized
    fun measure(s: TextSpec, unitW: Float): Pair<Float, Float> {
        val key = s.copy(color = 0, strokeColor = 0) to unitW
        sizes[key]?.let { return it }
        if (sizes.size > 400) sizes.clear()
        val t = shown(s)
        val l = build(t, t.length, s, 1f, unitW * .86f, Paint())
        val pad = padding(s, 1f)
        return (l.maxWidth + pad * 2 to l.height + pad * 2).also { sizes[key] = it }
    }

    @Synchronized
    fun render(s: TextSpec, unitW: Float, k: Float, reveal: Float): Bitmap {
        val full = shown(s)
        val maxW = (unitW * .86f * k).coerceAtLeast(8f)
        val n = if (reveal >= 1f) full.length else (full.length * reveal).toInt()
        val pad = padding(s, k)
        val box = build(full, full.length, s, k, maxW, Paint())
        val bw = (box.maxWidth + pad * 2).toInt().coerceIn(1, 8192)
        val bh = (box.height + pad * 2).toInt().coerceIn(1, 8192)
        return Bitmap.draw(bw, bh) { c ->
            if ((s.bgColor ushr 24) and 255 > 0) {
                val inset = pad - s.size * .3f * k
                val r = s.bgRadius * (s.size * 1.6f * k) / 2f
                c.drawRRect(RRect.makeXYWH(inset, inset, bw - 2 * inset, bh - 2 * inset, r), Paint().apply { color = s.bgColor.toInt(); isAntiAlias = true })
            }
            fun draw(color: Int, dy: Float = 0f, setup: Paint.() -> Unit) =
                build(full, n, s, k, maxW, Paint().apply { isAntiAlias = true; this.color = color; setup() }).paint(c, pad, pad + dy)
            fun blur(r: Float) = MaskFilter.makeBlur(FilterBlurMode.NORMAL, max(1f, r) * .57735f + .5f)
            if (s.shadow > 0f) {
                if (s.glow) {
                    draw(s.shadowColor.toInt()) { maskFilter = blur(s.size * .28f * k * s.shadow) }
                    draw(s.shadowColor.toInt()) { maskFilter = blur(s.size * .1f * k * s.shadow) }
                } else draw(s.shadowColor.toInt(), s.size * .05f * k) { alpha = (s.shadow * 255).toInt().coerceIn(0, 255); maskFilter = blur(s.size * .07f * k) }
            }
            if (s.strokeWidth > 0f) draw(s.strokeColor.toInt()) { mode = PaintMode.STROKE; strokeJoin = PaintStrokeJoin.ROUND; strokeWidth = s.strokeWidth * s.size * .22f * k }
            draw(s.color.toInt()) {}
        }
    }

    @Synchronized
    fun emoji(e: String, px: Int): Bitmap = Bitmap.draw(px, px) { c ->
        val b = ParagraphBuilder(ParagraphStyle().apply { alignment = Alignment.CENTER }, fonts)
        b.pushStyle(TextStyle().setFontFamilies(arrayOf("Segoe UI Emoji")).setFontSize(px * .74f)); b.addText(e)
        val p = b.build().layout(px.toFloat())
        p.paint(c, 0f, (px - p.height) / 2)
    }

    /** Векторные фигуры для слоёв. */
    fun shape(id: String, color: Long, px: Int): Bitmap = Bitmap.draw(px, px) { c: Canvas ->
        val p = Paint().apply { isAntiAlias = true; this.color = color.toInt() }
        val m = px * .08f
        val s = px - 2 * m
        fun poly(n: Int, inner: Float, rot: Double) = Path().apply {
            val total = if (inner > 0) n * 2 else n
            for (i in 0 until total) {
                val r = if (inner > 0 && i % 2 == 1) s / 2 * inner else s / 2
                val a = Math.PI * 2 * i / total + rot
                val x = px / 2f + (r * Math.cos(a)).toFloat()
                val y = px / 2f + (r * Math.sin(a)).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            closePath()
        }
        val stroke = { p.mode = PaintMode.STROKE; p.strokeWidth = px * .06f; p.strokeJoin = PaintStrokeJoin.ROUND; p.strokeCap = PaintStrokeCap.ROUND }
        when (id) {
            "circle" -> c.drawCircle(px / 2f, px / 2f, s / 2, p)
            "ring" -> { stroke(); c.drawCircle(px / 2f, px / 2f, s / 2 - px * .03f, p) }
            "square" -> c.drawRect(Rect.makeXYWH(m, m, s, s), p)
            "round" -> c.drawRRect(RRect.makeXYWH(m, m, s, s, s * .24f), p)
            "frame" -> { stroke(); c.drawRect(Rect.makeXYWH(m, m, s, s), p) }
            "triangle" -> c.drawPath(poly(3, 0f, -Math.PI / 2), p)
            "star" -> c.drawPath(poly(5, .45f, -Math.PI / 2), p)
            "burst" -> c.drawPath(poly(14, .78f, 0.0), p)
            "hex" -> c.drawPath(poly(6, 0f, 0.0), p)
            "line" -> c.drawRRect(RRect.makeXYWH(0f, px * .46f, px.toFloat(), px * .08f, px * .04f), p)
            "diamond" -> c.drawPath(poly(4, 0f, 0.0), p)
            "spark" -> c.drawPath(poly(4, .3f, -Math.PI / 2), p)
        }
    }
}
