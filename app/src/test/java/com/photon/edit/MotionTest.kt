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
}
