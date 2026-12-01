package android.media

import android.content.Context
import java.io.File
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.TargetDataLine
import kotlin.concurrent.thread
import kotlin.math.abs

/** Запись микрофона в WAV (расширение файла для FFmpeg не важно). */
@Suppress("UNUSED_PARAMETER")
class MediaRecorder(c: Context? = null) {
    object AudioSource { const val MIC = 1 }
    object OutputFormat { const val MPEG_4 = 2 }
    object AudioEncoder { const val AAC = 3 }

    private var path = ""
    private var line: TargetDataLine? = null
    private var writer: Thread? = null
    @Volatile private var peak = 0

    fun setAudioSource(v: Int) = Unit
    fun setOutputFormat(v: Int) = Unit
    fun setAudioEncoder(v: Int) = Unit
    fun setAudioSamplingRate(v: Int) = Unit
    fun setAudioEncodingBitRate(v: Int) = Unit
    fun setOutputFile(p: String) { path = p }

    fun prepare() { line = AudioSystem.getTargetDataLine(FMT).also { it.open(FMT) } }

    fun start() {
        val l = line!!
        l.start()
        val src = object : AudioInputStream(l) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = super.read(b, off, len)
                var m = 0
                for (i in off until off + n - 1 step 2) m = maxOf(m, abs((b[i + 1].toInt() shl 8) or (b[i].toInt() and 255)))
                peak = maxOf(peak, m)
                return n
            }
        }
        writer = thread(name = "photon-mic") { AudioSystem.write(src, AudioFileFormat.Type.WAVE, File(path)) }
    }

    val maxAmplitude: Int get() = peak.also { peak = 0 }
    fun stop() { line?.stop(); line?.close(); writer?.join(2000) }
    fun release() { line?.close() }

    private companion object { val FMT = AudioFormat(44100f, 16, 1, true, false) }
}
