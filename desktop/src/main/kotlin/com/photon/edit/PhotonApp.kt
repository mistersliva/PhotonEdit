package com.photon.edit

import com.photon.edit.data.ProjectStore
import com.photon.edit.data.Thumbnails
import com.photon.edit.data.Waveforms
import com.photon.edit.engine.gl.TextRenderer
import java.io.File

class PhotonApp : android.app.Application() {
    val store by lazy { ProjectStore(this) }
    val thumbs by lazy { Thumbnails(this) }
    val waves by lazy { Waveforms(this) }
    val text by lazy { TextRenderer(this) }

    companion object {
        /** Проекты и кэш: %APPDATA%/Photon. Тесты подставляют свою папку. */
        val dir: File by lazy {
            File(System.getProperty("photon.dir") ?: ((System.getenv("APPDATA") ?: System.getProperty("user.home")) + "/Photon")).apply { mkdirs() }
        }
        val instance by lazy { PhotonApp() }
    }
}
