package android.graphics

import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.io.OutputStream
import java.nio.Buffer
import java.nio.ByteBuffer

/** Растр RGBA 8888 (premultiplied) в прямой памяти: её же принимает OpenGL. */
class Bitmap private constructor(val width: Int, val height: Int, val pixels: ByteBuffer) {
    enum class Config { ARGB_8888, RGB_565 }
    enum class CompressFormat { JPEG, PNG }

    val config: Config get() = Config.ARGB_8888

    fun copyPixelsFromBuffer(b: Buffer) {
        val s = (b as ByteBuffer).duplicate()
        s.rewind(); s.limit(width * height * 4)
        pixels.clear(); pixels.put(s); pixels.clear()
    }

    @Suppress("UNUSED_PARAMETER")
    fun copy(c: Config, mutable: Boolean): Bitmap = this
    fun recycle() = Unit

    /** ARGB, как в Android. */
    fun getPixel(x: Int, y: Int): Int {
        val i = (y * width + x) * 4
        fun c(k: Int) = pixels.get(i + k).toInt() and 255
        return (c(3) shl 24) or (c(0) shl 16) or (c(1) shl 8) or c(2)
    }

    fun eraseColor(argb: Int) {
        for (i in 0 until width * height) {
            pixels.put(i * 4, (argb shr 16).toByte()); pixels.put(i * 4 + 1, (argb shr 8).toByte())
            pixels.put(i * 4 + 2, argb.toByte()); pixels.put(i * 4 + 3, (argb ushr 24).toByte())
        }
    }

    fun bytes() = ByteArray(width * height * 4).also { val d = pixels.duplicate(); d.clear(); d.get(it) }
    fun skia(): Image = Image.makeRaster(info(width, height), bytes(), width * 4)

    fun compress(f: CompressFormat, quality: Int, o: OutputStream): Boolean {
        val img = skia()
        val data = img.encodeToData(if (f == CompressFormat.PNG) EncodedImageFormat.PNG else EncodedImageFormat.JPEG, quality) ?: return false
        o.write(data.bytes)
        img.close()
        return true
    }

    companion object {
        fun info(w: Int, h: Int) = ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.PREMUL)

        @Suppress("UNUSED_PARAMETER")
        fun createBitmap(w: Int, h: Int, c: Config) = Bitmap(w, h, ByteBuffer.allocateDirect(w * h * 4).order(java.nio.ByteOrder.nativeOrder()))

        @Suppress("UNUSED_PARAMETER")
        fun createScaledBitmap(b: Bitmap, w: Int, h: Int, filter: Boolean): Bitmap = from(b.skia(), w, h)

        /** Из картинки Skia с масштабированием. */
        fun from(img: Image, w: Int = img.width, h: Int = img.height): Bitmap = draw(w, h) {
            it.drawImageRect(img, Rect.makeWH(img.width.toFloat(), img.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), if (w < img.width) SamplingMode.MITCHELL else SamplingMode.LINEAR, null, true)
        }

        fun draw(w: Int, h: Int, f: (org.jetbrains.skia.Canvas) -> Unit): Bitmap {
            val out = createBitmap(w, h, Config.ARGB_8888)
            val s = Surface.makeRaster(info(w, h))
            f(s.canvas)
            val b = org.jetbrains.skia.Bitmap().apply { allocPixels(info(w, h)) }
            s.readPixels(b, 0, 0)
            out.copyPixelsFromBuffer(ByteBuffer.wrap(b.readPixels()!!))
            b.close(); s.close()
            return out
        }
    }
}
