package com.photon.edit

import android.net.Uri
import com.photon.edit.data.PhotonFile
import com.photon.edit.engine.export.ExportSettings
import com.photon.edit.engine.export.Exporter
import java.io.File

/** Прочитать .photon, пересохранить его уже с ПК и собрать видео. */
fun main() {
    val dir = File(System.getProperty("shots.out")).apply { mkdirs() }
    var n = 0
    val p = File(System.getProperty("shots.media")).inputStream().use { PhotonFile.read(it) { e -> File(dir, "m${n++}.$e") } }
    File(dir, "back.photon").outputStream().use { o -> PhotonFile.write(p.copy(name = "С компьютера"), o) { Uri.parse(it).file().inputStream() } }
    val t = System.currentTimeMillis()
    Exporter(PhotonApp.instance, p, ExportSettings(), File(dir, "out.mp4")).run {}
    println("export ${p.duration} ms in ${System.currentTimeMillis() - t} ms")
    System.exit(0)
}
