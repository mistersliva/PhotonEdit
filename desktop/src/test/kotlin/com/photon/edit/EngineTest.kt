package com.photon.edit

import android.graphics.Bitmap
import android.net.Uri
import com.photon.edit.data.MediaTools
import com.photon.edit.engine.export.AudioReader
import com.photon.edit.engine.export.ExportSettings
import com.photon.edit.engine.export.Exporter
import com.photon.edit.engine.export.Reverser
import com.photon.edit.engine.gl.Compositor
import com.photon.edit.engine.gl.FrameSource
import com.photon.edit.engine.gl.GlContext
import com.photon.edit.engine.gl.TextRenderer
import com.photon.edit.engine.gl.VideoTex
import com.photon.edit.engine.plan
import com.photon.edit.ff.Encoder
import com.photon.edit.ff.VideoReader
import com.photon.edit.model.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class EngineTest {
    private val dir = File(System.getProperty("photon.dir") ?: "build/test-data").apply { mkdirs() }
    private val app = PhotonApp.instance

    /** 3 с, 30 к/с: яркость кадра растёт с номером, звук 440 Гц, в первой секунде тишина. */
    private val sample: File by lazy {
        val f = File(dir, "проба видео.mp4")
        Encoder(f, 320, 180, 30, 2_000_000, false, true, crf = 10).use { e ->
            val b = ByteBuffer.allocateDirect(320 * 180 * 4).order(ByteOrder.nativeOrder())
            val pcm = FloatArray(1470 * 2)
            for (n in 0 until 90) {
                val v = (20 + n * 2).toByte()
                for (i in 0 until 320 * 180) { b.put(i * 4, v); b.put(i * 4 + 1, v); b.put(i * 4 + 2, v); b.put(i * 4 + 3, -1) }
                e.video(b)
                for (i in 0 until 1470) { val t = n * 1470 + i; val s = if (n < 30) 0f else (sin(2 * PI * 440 * t / 44100) * .5).toFloat(); pcm[i * 2] = s; pcm[i * 2 + 1] = s }
                e.audio(pcm, 1470)
            }
            e.finish()
        }
        f
    }
    private val uri get() = Uri.fromFile(sample)

    private fun level(r: VideoReader): Int {
        val b = ByteBuffer.allocateDirect(320 * 180 * 4)
        r.rgba(b, 320, 180)
        return b.get((90 * 320 + 160) * 4).toInt() and 255
    }

    @Test fun probesCyrillicPath() = runBlocking {
        val m = MediaTools.probe(app, uri)!!
        assertEquals(MediaKind.VIDEO, m.kind)
        assertEquals(320, m.width); assertEquals(180, m.height)
        assertTrue(m.hasAudio)
        assertTrue("${m.durationMs}", abs(m.durationMs - 3000) < 80)
    }

    @Test fun seeksFrameAccurately() {
        VideoReader(uri.toString()).use { r ->
            for (n in listOf(0, 45, 10, 89, 30, 31, 32, 2, 60)) {
                r.frameAt(n * 1000.0 / 30 + 1)
                assertEquals("кадр $n", 20 + n * 2.0, level(r).toDouble(), 3.0)
            }
            r.frameAt(99999.0)
            assertEquals(20 + 89 * 2.0, level(r).toDouble(), 3.0)
        }
    }

    private fun read(from: Long, to: Long, speed: Float): Pair<Int, FloatArray> {
        val r = AudioReader(app, uri.toString(), from, to, speed)
        val out = ArrayList<Float>()
        val f = FloatArray(2)
        while (r.next(f)) out += f[0] / 32768f
        r.release()
        return out.size to out.toFloatArray()
    }

    @Test fun audioTrimAndSpeed() {
        val (n1, a) = read(500, 2500, 1f)
        assertEquals(2.0, n1 / 44100.0, .03)
        // Тон начинается на первой секунде, то есть через 0,5 с от начала куска.
        val on = a.indexOfFirst { abs(it) > .1f } / 44100.0
        assertEquals(.5, on, .04)
        assertEquals(1.0, read(500, 2500, 2f).first / 44100.0, .06)
        assertEquals(8.0, read(500, 2500, .25f).first / 44100.0, .3)
        // Тон при ускорении прежний.
        val fast = read(1500, 2900, 2f).second
        var z = 0
        for (i in 5000 until 25000) if (fast[i - 1] < 0 && fast[i] >= 0) z++
        assertEquals(440.0, z / (20000 / 44100.0), 12.0)
    }

    @Test fun allShadersRender() {
        val gl = GlContext()
        try {
            val text = TextRenderer(app)
            val c = Compositor(text, fine = true)
            val pic = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
            for (y in 0 until 256) for (x in 0 until 256) { val i = (y * 256 + x) * 4; pic.pixels.put(i, x.toByte()); pic.pixels.put(i + 1, y.toByte()); pic.pixels.put(i + 2, (if ((x / 16 + y / 16) % 2 == 0) 200 else 40).toByte()); pic.pixels.put(i + 3, -1) }
            val src = object : FrameSource {
                override fun video(itemId: String): VideoTex? = null
                override fun image(uri: String): Bitmap = pic
            }
            val m = Media("a", MediaKind.IMAGE, 0, 256, 256)
            fun check(name: String, p: Project, t: Long) {
                for (k in 0..3) c.render(p, p.plan(t + k * 33), src, 128, 128)
                val tex = c.render(p, p.plan(t + 132), src, 128, 128)
                assertNotNull(name, tex)
                val b = c.read(tex!!, 128, 128)
                val set = (0 until 128 step 9).flatMap { y -> (0 until 128 step 9).map { b.getPixel(it, y) } }.toSet()
                assertTrue("$name пустой", set.size > 3)
            }
            val base = Project(ratio = Ratio.R1_1, clips = listOf(Clip(media = m, trimEnd = 3000)))
            for (e in Effects.all) check("эффект ${e.id}", base.copy(layers = listOf(Layer(kind = LayerKind.EFFECT, start = 0, duration = 3000, effectId = e.id, effectAmount = .7f))), 700)
            for (tr in Transitions.all.drop(1)) check("переход ${tr.id}", Project(ratio = Ratio.R1_1, clips = listOf(Clip(media = m, trimEnd = 2000, transition = Transition(tr.id, 1000)), Clip(media = m, trimEnd = 2000))), 1180)
            for (b in blendModes) check("смешение ${b.id}", base.copy(layers = listOf(Layer(kind = LayerKind.MEDIA, media = m, start = 0, duration = 3000, blend = b.id, transform = Transform(x = .2f)))), 500)
            check("маска+хромакей+движение", base.copy(clips = listOf(Clip(media = m, trimEnd = 3000, flowBlur = 1f, motionBlur = 1f, filterId = "tealorange", mask = MaskSpec(MaskKind.HEART), chroma = ChromaSpec(), keys = listOf(Keyframe(0, sx = 2f), Keyframe(2000, x = .4f, rotation = 40f))))), 300)
            check("текст", base.copy(layers = textPresets.map { Layer(kind = LayerKind.TEXT, start = 0, duration = 3000, text = it.spec.copy(text = "Свет 🔥")) }), 900)
            val t = c.render(base, base.plan(0), src, 128, 128)!!
            val px = c.read(t, 128, 128)
            // Верх-низ не перепутаны: зелёный растёт вниз, красный — вправо.
            assertTrue(((px.getPixel(64, 120) shr 8) and 255) > ((px.getPixel(64, 8) shr 8) and 255) + 100)
            assertTrue(((px.getPixel(120, 64) shr 16) and 255) > ((px.getPixel(8, 64) shr 16) and 255) + 100)
        } finally { gl.close() }
    }

    @Test fun exportsProject() = runBlocking {
        val m = MediaTools.probe(app, uri)!!
        val p = Project(
            ratio = Ratio.R16_9,
            clips = listOf(Clip(media = m, trimEnd = 2000, transition = Transition("fade", 400)), Clip(media = m, trimStart = 1000, trimEnd = 3000, speed = 2f)),
            layers = listOf(Layer(kind = LayerKind.TEXT, start = 200, duration = 800, text = TextSpec(text = "Привет"))),
        )
        val out = File(dir, "вывод.mp4")
        Exporter(app, p, ExportSettings(shortSide = 360, fps = 30), out).run {}
        val q = MediaTools.probe(app, Uri.fromFile(out))!!
        assertEquals(640, q.width); assertEquals(360, q.height)
        assertTrue(q.hasAudio)
        assertEquals(p.duration.toDouble(), q.durationMs.toDouble(), 60.0)
        VideoReader(Uri.fromFile(out).toString()).use { r ->
            r.frameAt(1200.0)
            val b = ByteBuffer.allocateDirect(640 * 360 * 4); r.rgba(b, 640, 360)
            assertEquals(20 + 36 * 2.0, (b.get((40 * 640 + 60) * 4).toInt() and 255).toDouble(), 5.0)
        }
        val hevc = File(dir, "hevc.mp4")
        Exporter(app, p, ExportSettings(shortSide = 240, fps = 24, hevc = true), hevc).run {}
        assertNotNull(MediaTools.probe(app, Uri.fromFile(hevc)))
    }

    @Test fun reverses() = runBlocking {
        val m = MediaTools.probe(app, uri)!!
        val out = File(dir, "rev.mp4")
        val r = Reverser(app).run(m, 0, 3000, out) {}
        assertEquals(3000.0, r.durationMs.toDouble(), 60.0)
        VideoReader(r.uri).use { v ->
            v.frameAt(1.0); assertTrue(level(v) > 190)
            v.frameAt(2950.0); assertTrue(level(v) < 32)
        }
        val a = AudioReader(app, r.uri, 0, 3000, 1f)
        val f = FloatArray(2); var n = 0; var first = 0.0; var tail = 0.0
        while (a.next(f)) { if (n in 10000..60000) first += abs(f[0]); if (n in 100000..125000) tail += abs(f[0]); n++ }
        a.release()
        assertTrue("$first $tail", first > tail * 20)
    }

    @Test fun photonFileRoundTrip() = runBlocking {
        val m = MediaTools.probe(app, uri)!!
        val p = Project(name = "Тест", clips = listOf(Clip(media = m, trimEnd = 1000), Clip(media = m, trimStart = 500, trimEnd = 900)), audio = listOf(AudioItem(kind = AudioKind.MUSIC, uri = m.uri, name = "а", sourceMs = 3000, start = 0, trimEnd = 900)))
        val bytes = java.io.ByteArrayOutputStream().also { o -> com.photon.edit.data.PhotonFile.write(p, o) { Uri.parse(it).file().inputStream() } }.toByteArray()
        var made = 0
        val q = com.photon.edit.data.PhotonFile.read(bytes.inputStream()) { ext -> made++; File(dir, "imp$made.$ext") }
        assertEquals("одно и то же видео лежит один раз", 1, made)
        assertNotEquals(p.id, q.id)
        assertEquals(p.duration, q.duration)
        assertNotEquals(m.uri, q.clips[0].media.uri)
        assertEquals(q.clips[0].media.uri, q.audio[0].uri)
        assertEquals(sample.length(), Uri.parse(q.clips[0].media.uri).file().length())
        // Чужой или битый файл не оставляет мусора.
        val left = File(dir, "bad.mp4")
        val z = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(z).use { it.putNextEntry(java.util.zip.ZipEntry("media/../../evil.mp4")); it.write(1); it.closeEntry() }
        assertTrue(runCatching { com.photon.edit.data.PhotonFile.read(z.toByteArray().inputStream()) { left } }.isFailure)
        assertFalse(left.exists())
    }
}
