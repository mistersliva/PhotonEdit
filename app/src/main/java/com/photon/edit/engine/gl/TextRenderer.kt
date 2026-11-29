package com.photon.edit.engine.gl

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import androidx.core.content.res.ResourcesCompat
import com.photon.edit.model.FontDef
import com.photon.edit.model.Fonts
import com.photon.edit.model.TextSpec
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.max

/** Рисует титры и эмодзи в Bitmap. Единицы: короткая сторона холста = 1080. */
class TextRenderer(private val context: Context) {
    private val faces = ConcurrentHashMap<String, Typeface>()
    private val sizes = ConcurrentHashMap<Pair<TextSpec, Float>, Pair<Float, Float>>()

    fun typeface(id: String): Typeface = faces.getOrPut(id) {
        val f: FontDef = Fonts.get(id)
        runCatching { ResourcesCompat.getFont(context, f.res) }.getOrNull() ?: Typeface.DEFAULT_BOLD
    }

    private fun paint(s: TextSpec, k: Float) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = typeface(s.font)
        // Вариативные шрифты: вес задаётся осью wght.
        Fonts.get(s.font).weight.let { if (it != 400) fontVariationSettings = "'wght' $it" }
        textSize = s.size * k
        letterSpacing = s.letterSpacing
        color = s.color.toInt()
    }

    private fun shown(s: TextSpec) = (if (s.uppercase) s.text.uppercase() else s.text).ifEmpty { " " }

    private fun layout(text: CharSequence, s: TextSpec, p: TextPaint, maxW: Int): StaticLayout {
        val align = when (s.align) { 0 -> Layout.Alignment.ALIGN_NORMAL; 2 -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_CENTER }
        fun build(w: Int) = StaticLayout.Builder.obtain(text, 0, text.length, p, w)
            .setAlignment(align).setLineSpacing(0f, s.lineHeight).setIncludePad(false).build()
        val first = build(maxW)
        var w = 0f
        for (i in 0 until first.lineCount) w = max(w, first.getLineWidth(i))
        return build(ceil(w).toInt().coerceIn(1, maxW) + 1)
    }

    private fun padding(s: TextSpec, k: Float): Float {
        var p = s.size * .12f
        p += s.strokeWidth * s.size * .12f
        if (s.shadow > 0f) p += s.size * (if (s.glow) .45f else .22f)
        if (Color.alpha(s.bgColor.toInt()) > 0) p = max(p, s.size * .38f)
        return p * k
    }

    fun measure(s: TextSpec, unitW: Float): Pair<Float, Float> {
        val key = s.copy(color = 0, strokeColor = 0) to unitW
        sizes[key]?.let { return it }
        if (sizes.size > 400) sizes.clear()
        val l = layout(shown(s), s, paint(s, 1f), (unitW * .86f).toInt())
        val pad = padding(s, 1f)
        return (l.width + pad * 2 to l.height + pad * 2).also { sizes[key] = it }
    }

    fun render(s: TextSpec, unitW: Float, k: Float, reveal: Float): Bitmap {
        val full = shown(s)
        val p = paint(s, k)
        val maxW = (unitW * .86f * k).toInt().coerceAtLeast(8)
        val n = if (reveal >= 1f) full.length else (full.length * reveal).toInt()
        val l = layout(full, s, p, maxW)
        val pad = padding(s, k)
        val bw = (l.width + pad * 2).toInt().coerceIn(1, 4096)
        val bh = (l.height + pad * 2).toInt().coerceIn(1, 4096)
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        if (Color.alpha(s.bgColor.toInt()) > 0) {
            val inset = pad - s.size * .3f * k
            val r = s.bgRadius * (s.size * 1.6f * k) / 2f
            c.drawRoundRect(inset, inset, bw - inset, bh - inset, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = s.bgColor.toInt() })
        }
        fun draw(color: Int, setup: TextPaint.() -> Unit) {
            val tp = paint(s, k).apply { this.color = color; setup() }
            val span = SpannableString(full)
            if (n < full.length) span.setSpan(ForegroundColorSpan(Color.TRANSPARENT), n, full.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            layout(span, s, tp, maxW).draw(c)
        }
        c.translate(pad, pad)
        if (s.shadow > 0f) {
            if (s.glow) {
                draw(s.shadowColor.toInt()) { maskFilter = BlurMaskFilter(max(1f, s.size * .28f * k * s.shadow), BlurMaskFilter.Blur.NORMAL) }
                draw(s.shadowColor.toInt()) { maskFilter = BlurMaskFilter(max(1f, s.size * .1f * k * s.shadow), BlurMaskFilter.Blur.NORMAL) }
            } else {
                c.save()
                c.translate(0f, s.size * .05f * k)
                draw(s.shadowColor.toInt()) { alpha = (s.shadow * 255).toInt().coerceIn(0, 255); maskFilter = BlurMaskFilter(max(1f, s.size * .07f * k), BlurMaskFilter.Blur.NORMAL) }
                c.restore()
            }
        }
        if (s.strokeWidth > 0f) draw(s.strokeColor.toInt()) {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeWidth = s.strokeWidth * s.size * .22f * k
        }
        draw(s.color.toInt()) {}
        return bmp
    }

    fun emoji(e: String, px: Int): Bitmap {
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = px * .78f; textAlign = Paint.Align.CENTER }
        val fm = p.fontMetrics
        Canvas(bmp).drawText(e, px / 2f, px / 2f - (fm.ascent + fm.descent) / 2f, p)
        return bmp
    }

    /** Векторные фигуры для слоёв. */
    fun shape(id: String, color: Long, px: Int): Bitmap {
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toInt() }
        val m = px * .08f
        val s = px - 2 * m
        fun poly(n: Int, inner: Float, rot: Double) = android.graphics.Path().apply {
            val total = if (inner > 0) n * 2 else n
            for (i in 0 until total) {
                val r = if (inner > 0 && i % 2 == 1) s / 2 * inner else s / 2
                val a = Math.PI * 2 * i / total + rot
                val x = px / 2f + (r * Math.cos(a)).toFloat()
                val y = px / 2f + (r * Math.sin(a)).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
        val stroke = { p.style = Paint.Style.STROKE; p.strokeWidth = px * .06f; p.strokeJoin = Paint.Join.ROUND; p.strokeCap = Paint.Cap.ROUND }
        when (id) {
            "circle" -> c.drawCircle(px / 2f, px / 2f, s / 2, p)
            "ring" -> { stroke(); c.drawCircle(px / 2f, px / 2f, s / 2 - px * .03f, p) }
            "square" -> c.drawRect(m, m, px - m, px - m, p)
            "round" -> c.drawRoundRect(m, m, px - m, px - m, s * .24f, s * .24f, p)
            "frame" -> { stroke(); c.drawRect(m, m, px - m, px - m, p) }
            "triangle" -> c.drawPath(poly(3, 0f, -Math.PI / 2), p)
            "star" -> c.drawPath(poly(5, .45f, -Math.PI / 2), p)
            "burst" -> c.drawPath(poly(14, .78f, 0.0), p)
            "hex" -> c.drawPath(poly(6, 0f, 0.0), p)
            "line" -> c.drawRoundRect(0f, px * .46f, px.toFloat(), px * .54f, px * .04f, px * .04f, p)
            "diamond" -> c.drawPath(poly(4, 0f, 0.0), p)
            "spark" -> c.drawPath(poly(4, .3f, -Math.PI / 2), p)
        }
        return bmp
    }
}
