package com.photon.edit.data

import android.content.Context
import com.photon.edit.engine.export.AudioReader
import com.photon.edit.engine.export.OUT_RATE
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Поиск битов: огибающая атак → темп по автокорреляции → расстановка долей динамическим программированием. */
object Beats {
    private const val HOP = OUT_RATE / 100 // 10 мс

    fun detect(ctx: Context, uri: String, durationMs: Long): List<Long> {
        val r = AudioReader(ctx, uri, 0, durationMs, 1f)
        val low = ArrayList<Float>()
        val all = ArrayList<Float>()
        try {
            val f = FloatArray(2)
            var lp1 = 0f
            var lp2 = 0f
            var el = 0.0
            var ea = 0.0
            var n = 0
            while (r.next(f)) {
                val x = (f[0] + f[1]) / 65536f
                lp1 += (x - lp1) * .022f
                lp2 += (lp1 - lp2) * .022f
                el += lp2 * lp2
                ea += x * x
                if (++n == HOP) {
                    low += ln(1.0 + 4000 * el / HOP).toFloat()
                    all += ln(1.0 + 1000 * ea / HOP).toFloat()
                    el = 0.0; ea = 0.0; n = 0
                }
            }
        } finally { r.release() }
        return track(low.toFloatArray(), all.toFloatArray())
    }

    /** Отдельно от декодирования — чтобы проверялось тестом. */
    fun track(low: FloatArray, all: FloatArray): List<Long> {
        val n = min(low.size, all.size)
        if (n < 150) return emptyList()
        val flux = FloatArray(n)
        for (i in 2 until n) flux[i] = 1.6f * max(0f, low[i] - low[i - 2]) + max(0f, all[i] - all[i - 2])
        // Вычитаем местное среднее и нормируем
        val pre = DoubleArray(n + 1)
        for (i in 0 until n) pre[i + 1] = pre[i] + flux[i]
        val on = FloatArray(n) { i ->
            val a = max(0, i - 40)
            val b = min(n, i + 41)
            max(0f, flux[i] - ((pre[b] - pre[a]) / (b - a)).toFloat())
        }
        val std = sqrt(on.fold(0.0) { s, v -> s + v * v } / n).toFloat()
        if (std < 1e-4f) return emptyList()
        for (i in on.indices) on[i] /= std

        // Темп 70–190 уд/мин, предпочтение около 120
        var best = 50
        var bestV = -1.0
        for (lag in 31..86) {
            var s = 0.0
            for (i in lag until n) s += on[i] * on[i - lag]
            val oct = ln(lag / 50.0) / ln(2.0)
            val v = s / (n - lag) * exp(-.5 * (oct / .9) * (oct / .9))
            if (v > bestV) { bestV = v; best = lag }
        }

        val score = FloatArray(n)
        val from = IntArray(n) { -1 }
        for (i in 0 until n) {
            var m = 0f
            var mi = -1
            val a = max(0, i - best * 2)
            val b = i - best / 2
            for (j in a..b) {
                if (j < 0) break
                val d = ln((i - j).toFloat() / best)
                val v = score[j] - 60f * d * d
                if (v > m) { m = v; mi = j }
            }
            score[i] = on[i] + m
            from[i] = mi
        }
        var i = (max(0, n - best * 2) until n).maxByOrNull { score[it] } ?: return emptyList()
        val out = ArrayList<Long>()
        while (i >= 0) {
            out += i * 10L
            i = from[i]
        }
        return out.reversed()
    }
}
