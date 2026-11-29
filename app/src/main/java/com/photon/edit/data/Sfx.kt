package com.photon.edit.data

import android.content.Context
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** Встроенные звуки синтезируются на устройстве — без чужих записей и лицензий. */
object Sfx {
    class Def(val id: String, val name: String, val icon: String, val ms: Int, val gen: (Int, Float, Float, Random) -> Float)

    private const val RATE = 44100
    private fun tone(f: Float, t: Float) = sin(2 * PI.toFloat() * f * t)
    private fun noise(r: Random) = r.nextFloat() * 2 - 1
    private var lp = 0f

    private fun low(x: Float, k: Float): Float { lp += (x - lp) * k; return lp }

    val all = listOf(
        Def("whoosh", "Вжух", "wind", 600) { _, _, p, r -> low(noise(r), .02f + .3f * sin(PI.toFloat() * p)) * sin(PI.toFloat() * p).pow(2) * 1.6f },
        Def("pop", "Хлопок", "circle", 140) { _, t, p, _ -> tone(700f * (1 - p * .7f), t) * exp(-p * 5f) },
        Def("click", "Щелчок", "pointer", 60) { _, t, p, r -> (noise(r) * .6f + tone(2400f, t) * .5f) * exp(-p * 12f) },
        Def("ding", "Динь", "bell", 1400) { _, t, p, _ -> (tone(1318.5f, t) * .5f + tone(2637f, t) * .25f + tone(3956f, t) * .12f) * exp(-p * 5f) },
        Def("hit", "Удар", "zap", 900) { _, t, p, r -> (tone(52f + 110f * exp(-t * 22f), t) * 1.1f + noise(r) * .5f * exp(-t * 40f)) * exp(-p * 4.5f) },
        Def("riser", "Нарастание", "trending", 1800) { _, t, p, r -> (low(noise(r), .05f + .4f * p) * .7f + tone(180f + 900f * p * p, t) * .25f) * p * p },
        Def("shutter", "Затвор", "camera", 260) { _, t, _, r -> noise(r) * (exp(-t * 90f) + .8f * exp(-abs(t - .12f) * 110f)) * .8f },
        Def("glitch", "Сбой", "glitch", 420) { i, t, p, r -> (if ((i / 1200) % 3 == 0) noise(r) else tone(if ((i / 700) % 2 == 0) 440f else 1230f, t).let { if (it > 0) 1f else -1f }) * .35f * (1 - p) },
        Def("chime", "Переливы", "sparkles", 1500) { _, t, p, _ ->
            var s = 0f
            floatArrayOf(1046.5f, 1318.5f, 1568f, 2093f).forEachIndexed { k, f -> val q = t - k * .11f; if (q > 0) s += tone(f, q) * exp(-q * 4f) * .3f }
            s * min(1f, (1 - p) * 8)
        },
        Def("typing", "Печать", "keyboard", 1000) { _, t, _, r -> val q = t % .125f; noise(r) * exp(-q * 160f) * .7f },
    )

    fun file(ctx: Context, d: Def): Uri {
        val f = File(File(ctx.filesDir, "sfx").apply { mkdirs() }, d.id + ".wav")
        if (!f.exists()) {
            val n = RATE * d.ms / 1000
            val r = Random(7)
            lp = 0f
            val b = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
                .putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(n * 2)
            for (i in 0 until n) {
                val p = i.toFloat() / n
                val edge = min(1f, min(i, n - i) / 60f)
                b.putShort((d.gen(i, i.toFloat() / RATE, p, r) * edge * .8f * 32767).toInt().coerceIn(-32768, 32767).toShort())
            }
            f.writeBytes(b.array())
        }
        return Uri.fromFile(f)
    }
}
