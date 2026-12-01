package android.content

import java.io.File

open class Context {
    val filesDir: File get() = com.photon.edit.PhotonApp.dir
    val cacheDir: File get() = File(filesDir, "cache").apply { mkdirs() }
}
