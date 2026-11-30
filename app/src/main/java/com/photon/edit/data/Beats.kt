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

        val lagAt = tempo(on)
        val score = FloatArray(n)
        val from = IntArray(n) { -1 }
        for (i in 0 until n) {
            var m = 0f
            var mi = -1
            val lag = lagAt[i]
            val a = max(0, (i - lag * 2).toInt())
            val b = (i - lag / 2).toInt()
            for (j in a..b) {
                if (j < 0) break
                val d = ln((i - j) / lag)
                val v = score[j] - 60f * d * d
                if (v > m) { m = v; mi = j }
            }
            score[i] = on[i] + m
            from[i] = mi
        }
        val best = lagAt[n - 1].toInt()
        var i = (max(0, n - best * 2) until n).maxByOrNull { score[it] } ?: return emptyList()
        val out = ArrayList<Long>()
        while (i >= 0) {
            out += i * 10L
            i = from[i]
        }
        return out.reversed()
    }

    /**
     * Темп в каждый момент: автокорреляция в скользящем окне и самый плавный путь через неё (Витерби).
     * Песня может разгоняться, тормозить и менять темп посередине, доли идут следом.
     */
    private fun tempo(on: FloatArray): FloatArray {
        val n = on.size
        val lo = 31   // 194 уд/мин
        val hi = 86   // 70 уд/мин
        val k = hi - lo + 1
        val hop = 50
        val half = 300
        val w = max(1, (n + hop - 1) / hop)
        val gram = Array(w) { t ->
            val c = t * hop + hop / 2
            val a = max(0, min(c - half, n - 2 * half))
            val b = min(n, a + 2 * half)
            val row = FloatArray(k) { q ->
                val lag = lo + q
                var s = 0f
                for (i in a + lag until b) s += on[i] * on[i - lag]
                val oct = ln(lag / 50f) / ln(2f)
                s * exp(-.5f * (oct / .9f) * (oct / .9f)) / max(1, b - a - lag)
            }
            val mx = row.max()
            if (mx > 0) for (q in 0 until k) row[q] /= mx
            row
        }
        val acc = Array(w) { FloatArray(k) }
        val back = Array(w) { IntArray(k) }
        val lg = FloatArray(k) { ln((lo + it).toFloat()) }
        acc[0] = gram[0].copyOf()
        for (t in 1 until w) for (q in 0 until k) {
            var m = Float.NEGATIVE_INFINITY
            for (p in 0 until k) {
                val v = acc[t - 1][p] - 3f * kotlin.math.abs(lg[q] - lg[p])
                if (v > m) { m = v; back[t][q] = p }
            }
            acc[t][q] = m + gram[t][q]
        }
        var q = acc[w - 1].indices.maxBy { acc[w - 1][it] }
        val path = IntArray(w)
        for (t in w - 1 downTo 0) { path[t] = lo + q; if (t > 0) q = back[t][q] }
        return FloatArray(n) { i ->
            val x = ((i - hop / 2).toFloat() / hop).coerceIn(0f, (w - 1).toFloat())
            val t = x.toInt()
            val f = x - t
            path[t] * (1 - f) + path[min(w - 1, t + 1)] * f
        }
    }

    /** Темп по расстановке битов: пары «время, уд/мин», сглаженные по соседям. */
    fun curve(beats: List<Long>): List<Pair<Long, Float>> {
        if (beats.size < 3) return emptyList()
        val d = beats.zipWithNext { a, b -> b - a }
        return d.indices.map { i ->
            val near = d.subList(max(0, i - 4), min(d.size, i + 5)).sorted()
            // Среднее средней части окна: точнее медианы на сетке 10 мс.
            val mid = near.subList(near.size / 4, max(near.size / 4 + 1, near.size - near.size / 4))
            beats[i] to (60000.0 / mid.average()).toFloat()
        }
    }

    fun bpmAt(curve: List<Pair<Long, Float>>, t: Long): Float? = (curve.lastOrNull { it.first <= t } ?: curve.firstOrNull())?.second
}
