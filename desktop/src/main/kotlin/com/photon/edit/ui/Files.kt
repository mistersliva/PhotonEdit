package com.photon.edit.ui

import android.net.Uri
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** Системные диалоги выбора файлов. */
object Files {
    const val VIDEO = "*.mp4;*.mov;*.mkv;*.webm;*.avi;*.m4v;*.ts;*.3gp"
    const val IMAGE = "*.jpg;*.jpeg;*.png;*.webp;*.bmp;*.gif"
    const val VISUAL = "$VIDEO;$IMAGE"
    const val AUDIO = "*.mp3;*.wav;*.m4a;*.aac;*.flac;*.ogg;*.opus;*.wma"
    const val ANY = "$VISUAL;$AUDIO"

    /** Тесты подменяют диалог. */
    var fake: List<File>? = null
    private var lastDir: String? = null

    fun pick(mask: String, multiple: Boolean): List<Uri> {
        fake?.let { f -> return f.map { Uri.fromFile(it) } }
        val d = FileDialog(null as Frame?, "Выберите файлы", FileDialog.LOAD)
        d.file = mask
        d.isMultipleMode = multiple
        lastDir?.let { d.directory = it }
        d.isVisible = true
        if (d.files.isNotEmpty()) lastDir = d.directory
        return d.files.map { Uri.fromFile(it) }
    }

    fun save(title: String, name: String, dir: File? = null): File? {
        val d = FileDialog(null as Frame?, title, FileDialog.SAVE)
        d.file = name
        dir?.let { d.directory = it.apply { mkdirs() }.path }
        d.isVisible = true
        val f = d.file ?: return null
        val ext = name.substringAfterLast('.')
        return File(d.directory, if (f.endsWith(".$ext", true)) f else "$f.$ext")
    }
}
