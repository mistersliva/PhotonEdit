package com.photon.edit.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import com.photon.edit.engine.export.MixSession
import com.photon.edit.engine.export.OUT_RATE
import com.photon.edit.model.Project
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.max

/**
 * Звук превью: один AudioTrack, в который непрерывно пишется готовый микс.
 * Раньше каждый клип играл свой плеер, и на подстройках синхронизации звук прерывался.
 * Позиция AudioTrack — главные часы воспроизведения, видео подстраивается под неё.
 */
class AudioOut(private val ctx: Context) {
    private class Run {
        @Volatile var stop = false
        @Volatile var track: AudioTrack? = null
        @Volatile var startMs = 0L
        @Volatile var started = false
        @Volatile var failed = false
    }

    private val openers = Executors.newFixedThreadPool(2)
    private var run: Run? = null

    val failed get() = run?.failed == true

    /** Положение на ленте, мс; null — звук ещё не пошёл. */
    fun position(): Double? {
        val r = run ?: return null
        val t = r.track ?: return null
        if (!r.started) return null
        val head = runCatching { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(0L)
        return if (head == 0L) null else r.startMs + head * 1000.0 / OUT_RATE
    }

    fun start(p: Project, fromMs: Long) {
        stop()
        val r = Run().also { it.startMs = fromMs }
        run = r
        // Микшер считает на полторы секунды вперёд, чтобы медленный декодер на частых склейках не дошёл до уха.
        val queue = ArrayBlockingQueue<ShortArray>(AHEAD)
        thread(name = "photon-mix") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
            var session: MixSession? = null
            try {
                session = MixSession(ctx, p, fromMs, openers)
                val mix = FloatArray(CHUNK * 2)
                while (!r.stop) {
                    session.mix(mix, CHUNK)
                    val pcm = ShortArray(CHUNK * 2) { (MixSession.limit(mix[it]) * 32767).toInt().toShort() }
                    while (!r.stop && !queue.offer(pcm, 100, TimeUnit.MILLISECONDS)) Unit
                }
            } catch (e: Exception) {
                if (!r.stop) { Log.w("Photon", "mix", e); r.failed = true }
            } finally { session?.release() }
        }
        thread(name = "photon-audio") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            var track: AudioTrack? = null
            try {
                val minBuf = AudioTrack.getMinBufferSize(OUT_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                val size = max(minBuf * 2, OUT_RATE * 4 / 5)
                track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(OUT_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(size).setTransferMode(AudioTrack.MODE_STREAM).build()
                r.track = track
                var queued = 0
                var dips = 0
                while (!r.stop && !r.failed) {
                    val pcm = queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                    if (!r.started) {
                        // Сначала наполняем буфер, потом запускаем.
                        val n = track.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
                        queued += n
                        if (n < pcm.size || queued * 2 >= size - 4096) {
                            if (r.stop) break
                            track.play()
                            r.started = true
                            if (n in 0 until pcm.size) track.write(pcm, n, pcm.size - n, AudioTrack.WRITE_BLOCKING)
                            dips = track.underrunCount
                        }
                    } else {
                        if (track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING) < 0) error("AudioTrack")
                        if (track.underrunCount != dips) { dips = track.underrunCount; Log.w("Photon", "audio underrun $dips, ahead=${queue.size}") }
                    }
                }
            } catch (e: Exception) {
                if (!r.stop) { Log.w("Photon", "audio out", e); r.failed = true }
            } finally {
                runCatching { track?.pause(); track?.flush() }
                r.track = null
                track?.release()
            }
        }
    }

    fun stop() {
        val r = run ?: return
        run = null
        r.stop = true
        // Пауза сразу снимает блокировку write и обрывает звук без хвоста.
        runCatching { r.track?.pause(); r.track?.flush() }
    }

    fun release() {
        stop()
        openers.shutdown()
    }

    private companion object {
        const val CHUNK = 1024
        const val AHEAD = 64
    }
}
