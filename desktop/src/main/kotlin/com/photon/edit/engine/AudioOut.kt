package com.photon.edit.engine

import android.content.Context
import android.util.Log
import com.photon.edit.engine.export.MixSession
import com.photon.edit.engine.export.OUT_RATE
import com.photon.edit.model.Project
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread

/** Звук превью: единый микс в одну линию; её позиция — главные часы. */
class AudioOut(private val ctx: Context) {
    private class Run {
        @Volatile var stop = false
        @Volatile var line: SourceDataLine? = null
        @Volatile var startMs = 0L
        @Volatile var started = false
        @Volatile var failed = false
    }

    private val openers = Executors.newFixedThreadPool(2) { r -> Thread(r, "photon-open").apply { isDaemon = true } }
    private var run: Run? = null

    val failed get() = run?.failed == true

    fun position(): Double? {
        val r = run ?: return null
        val l = r.line ?: return null
        if (!r.started) return null
        val n = l.longFramePosition
        return if (n == 0L) null else r.startMs + n * 1000.0 / OUT_RATE
    }

    fun start(p: Project, fromMs: Long) {
        stop()
        val r = Run().also { it.startMs = fromMs }
        run = r
        val queue = ArrayBlockingQueue<ByteArray>(AHEAD)
        thread(name = "photon-mix", isDaemon = true) {
            var session: MixSession? = null
            try {
                session = MixSession(ctx, p, fromMs, openers)
                val mix = FloatArray(CHUNK * 2)
                while (!r.stop) {
                    session.mix(mix, CHUNK)
                    val b = ByteArray(CHUNK * 4)
                    for (i in 0 until CHUNK * 2) { val v = (MixSession.limit(mix[i]) * 32767).toInt(); b[i * 2] = v.toByte(); b[i * 2 + 1] = (v shr 8).toByte() }
                    while (!r.stop && !queue.offer(b, 100, TimeUnit.MILLISECONDS)) Unit
                }
            } catch (e: Throwable) {
                if (!r.stop) { Log.w("Photon", "mix", e); r.failed = true }
            } finally { session?.release() }
        }
        thread(name = "photon-audio", isDaemon = true, priority = Thread.MAX_PRIORITY) {
            var line: SourceDataLine? = null
            try {
                val f = AudioFormat(OUT_RATE.toFloat(), 16, 2, true, false)
                line = AudioSystem.getSourceDataLine(f)
                line.open(f, OUT_RATE * 4 / 5)
                r.line = line
                while (!r.stop && !r.failed) {
                    val b = queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                    if (!r.started) { line.start(); r.started = true }
                    line.write(b, 0, b.size)
                }
            } catch (e: Throwable) {
                // Нет звуковой карты — играем по обычным часам.
                if (!r.stop) { Log.w("Photon", "audio out: ${e.message}"); r.failed = true }
            } finally {
                r.line = null
                runCatching { line?.stop(); line?.flush(); line?.close() }
            }
        }
    }

    fun stop() {
        val r = run ?: return
        run = null
        r.stop = true
        runCatching { r.line?.stop(); r.line?.flush() }
    }

    fun release() { stop(); openers.shutdown() }

    private companion object {
        const val CHUNK = 1024
        const val AHEAD = 32
    }
}
