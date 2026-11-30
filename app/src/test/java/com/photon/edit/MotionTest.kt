package com.photon.edit

import com.photon.edit.data.Beats
import com.photon.edit.engine.plan
import com.photon.edit.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.exp

class MotionTest {
    private fun media(d: Long) = Media("u", MediaKind.VIDEO, d, 1920, 1080, true)

    @Test fun easeStartsAndEndsExactly() {
        for (e in easePresets) if (!e.ease.hold) {
            assertEquals(0f, e.ease.at(0f), 0f)
            assertEquals(1f, e.ease.at(1f), 0f)
        }
        assertEquals(.5f, Ease().at(.5f), .01f)
        assertTrue("перелёт выходит за 1", (0..100).any { Ease(.2f, 0f, .2f, 1.45f).at(it / 100f) > 1.02f })
    }

    @Test fun keysInterpolateAndHoldOutside() {
        val keys = listOf(Keyframe(0, x = 0f, ease = Ease()), Keyframe(1000, x = 1f))
        assertEquals(.5f, poseAt(Transform(), 1f, keys, 500f).tr.x, .01f)
        assertEquals(0f, poseAt(Transform(), 1f, keys, -200f).tr.x, 0f)
        assertEquals(1f, poseAt(Transform(), 1f, keys, 5000f).tr.x, 0f)
    }

    @Test fun upsertReplacesNearbyKey() {
        val k = listOf(Keyframe(0), Keyframe(500)).upsert(Keyframe(510, scale = 2f))
        assertEquals(2, k.size)
        assertEquals(2f, k[1].scale, 0f)
        assertEquals(500, k[1].t)
    }

    @Test fun speedMapIsMonotonicAndCoversSource() {
        for (p in speedPresets) {
            val m = SpeedMap(4000, 1f, p.points)
            var last = -1.0
            var t = 0.0
            while (t <= m.duration) { val s = m.toSource(t); assertTrue(p.name, s >= last); last = s; t += 5 }
            assertEquals(p.name, 4000.0, m.toSource(m.duration), 30.0)
        }
        assertEquals(2000.0, SpeedMap(4000, 2f, emptyList()).duration, .01)
    }

    @Test fun transitionsOverlapClips() {
        val a = Clip(media = media(4000), trimEnd = 4000, transition = Transition("fade", 1000))
        val p = Project(clips = listOf(a, Clip(media = media(4000), trimEnd = 4000)))
        assertEquals(7000, p.duration)
        val mid = p.plan(3500)
        assertEquals("fade", mid.transition)
        assertEquals(.5f, mid.progress, .01f)
    }

    @Test fun findsBeatsAt120Bpm() {
        val n = 1600
        val env = FloatArray(n) { i -> 5f * exp(-(i % 50) / 6f) }
        val b = Beats.track(env, env)
        assertTrue("нашлось ${b.size}", b.size in 28..34)
        val steps = b.zipWithNext { x, y -> y - x }
        assertTrue(steps.drop(1).dropLast(1).all { abs(it - 500) <= 20 })
    }

    private fun clicks(times: List<Double>, ms: Int) = FloatArray(ms / 10).also { e ->
        for (t in times) for (k in 0..20) { val i = (t / 10).toInt() + k; if (i < e.size) e[i] = maxOf(e[i], 5f * exp(-k / 6f)) }
    }

    @Test fun followsTempoChange() {
        // 25 с на 100 уд/мин, потом 25 с на 140
        val times = ArrayList<Double>()
        var t = 0.0
        while (t < 25000) { times += t; t += 600.0 }
        while (t < 50000) { times += t; t += 60000.0 / 140 }
        val env = clicks(times, 50000)
        val c = Beats.curve(Beats.track(env, env))
        assertEquals(100f, Beats.bpmAt(c, 12000)!!, 3f)
        assertEquals(140f, Beats.bpmAt(c, 38000)!!, 4f)
    }

    @Test fun followsSlowRamp() {
        val times = ArrayList<Double>()
        var t = 0.0
        while (t < 60000) { times += t; t += 60000.0 / (100 + 50 * t / 60000) }
        val env = clicks(times, 60000)
        val c = Beats.curve(Beats.track(env, env))
        for (s in listOf(10000L, 30000L, 50000L)) assertEquals(100 + 50 * s / 60000f, Beats.bpmAt(c, s)!!, 6f)
    }

    @Test fun stretchInterpolates() {
        assertEquals(2f, poseAt(Transform(), 1f, listOf(Keyframe(0, sx = 3f, ease = Ease()), Keyframe(1000, sx = 1f)), 500f).tr.sx, .02f)
    }

    private val beats500 = (0..80).map { it * 500L }

    @Test fun beatEditPutsTransitionCentersOnBeats() {
        val p = Project(clips = List(5) { Clip(media = media(4000), trimEnd = 4000) } + List(2) { Clip(media = Media("i", MediaKind.IMAGE, 0, 10, 10), trimEnd = 3000) })
        for (every in listOf(1, 2, 4)) {
            val q = p.onBeats(beats500, every, listOf("fade"))
            for (s in q.spans.dropLast(1)) {
                val mid = s.end - s.outOverlap / 2
                assertTrue("every $every стык $mid", beats500.any { abs(it - mid) <= 2 })
                assertTrue(s.outOverlap > 0)
            }
            val mids = q.spans.dropLast(1).map { it.end - it.outOverlap / 2 }
            for (d in mids.zipWithNext { a, b -> b - a }) assertEquals(every * 500f, d.toFloat(), 4f)
        }
    }

    @Test fun beatEditKeepsShortMediaInside() {
        val p = Project(clips = List(6) { Clip(media = media(if (it % 2 == 0) 900 else 300), trimEnd = if (it % 2 == 0) 900 else 300) })
        val q = p.onBeats(beats500, 4, listOf("fade"))
        assertTrue(q.clips.all { it.trimEnd <= it.media.durationMs && it.duration >= MIN_DURATION })
    }

    @Test fun beatEditFollowsChangingTempo() {
        val b = ArrayList<Long>()
        var t = 0L
        while (t < 30000) { b += t; t += if (t < 8000) 600 else 400 }
        val q = Project(clips = List(8) { Clip(media = media(9000), trimEnd = 9000) }).onBeats(b, 2, emptyList())
        for (s in q.spans.dropLast(1)) assertTrue(b.any { abs(it - s.end) <= 2 })
    }
}
