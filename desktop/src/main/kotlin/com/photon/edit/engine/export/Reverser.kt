package com.photon.edit.engine.export

import android.content.Context
import android.net.Uri
import com.photon.edit.data.MediaTools
import com.photon.edit.ff.Encoder
import com.photon.edit.ff.VideoReader
import com.photon.edit.model.Media
import com.photon.edit.model.MediaKind
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Реверс: читаем кусками с конца, кадры куска пишем в обратном порядке. */
class Reverser(private val ctx: Context) {
    @Volatile var cancelled = false

    fun run(m: Media, from: Long, to: Long, out: File, progress: (Float) -> Unit): Media {
        VideoReader(m.uri).use { r ->
            val fps = r.fps.roundToInt().coerceIn(10, 60)
            val n = ((to - from) * fps / 1000).toInt().coerceAtLeast(2)
            val turn = r.rotation % 180 != 0
            val (fw, fh) = r.fit(1920)
            val w = if (turn) fh else fw
            val h = if (turn) fw else fh
            // Звук целиком в память: 10 минут стерео — около 100 МБ, длиннее не разворачиваем.
            val pcm = if (m.hasAudio && to - from <= 600_000) sound(m.uri, from, to) else null
            Encoder(out, w, h, fps, 0, false, pcm != null, crf = 16).use { enc ->
                var k = n
                var sent = 0
                val buf = FloatArray(2048)
                var left = (pcm?.size ?: 0) / 2
                while (k > 0) {
                    val a = max(0, k - CHUNK)
                    val shots = (a until k).map { i ->
                        if (cancelled) throw InterruptedException()
                        r.frameAt(from + i * 1000.0 / fps)
                        MediaTools.grab(r, 1920)
                    }
                    for (s in shots.reversed()) {
                        enc.video(s.pixels)
                        sent++
                        val until = (sent * 44100L / fps)
                        while (pcm != null && left > 0 && pcm.size / 2 - left < until) {
                            val c = min(1024, left)
                            for (i in 0 until c) { val q = (left - 1 - i) * 2; buf[i * 2] = pcm[q] / 32768f; buf[i * 2 + 1] = pcm[q + 1] / 32768f }
                            enc.audio(buf, c)
                            left -= c
                        }
                    }
                    k = a
                    progress((n - k).toFloat() / n)
                }
                enc.finish()
            }
            return Media(Uri.fromFile(out).toString(), MediaKind.VIDEO, n * 1000L / fps, w, h, pcm != null)
        }
    }

    private fun sound(uri: String, from: Long, to: Long): ShortArray {
        val r = AudioReader(ctx, uri, from, to, 1f)
        try {
            var a = ShortArray(1 shl 16)
            var n = 0
            val f = FloatArray(2)
            while (r.next(f)) {
                if (n + 2 > a.size) a = a.copyOf(a.size * 2)
                a[n++] = f[0].toInt().toShort(); a[n++] = f[1].toInt().toShort()
            }
            return a.copyOf(n)
        } finally { r.release() }
    }

    private companion object { const val CHUNK = 24 }
}
