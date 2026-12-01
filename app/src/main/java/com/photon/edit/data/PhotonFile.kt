package com.photon.edit.data

import com.photon.edit.model.Media
import com.photon.edit.model.Project
import com.photon.edit.model.newId
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Проект вместе с видео, фото и музыкой одним файлом: zip с project.json и папкой media. */
object PhotonFile {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private const val MAX_FILES = 2000
    private const val MAX_BYTES = 64L * 1024 * 1024 * 1024

    private fun Project.remap(f: (String) -> String): Project {
        fun m(x: Media) = x.copy(uri = f(x.uri))
        return copy(
            clips = clips.map { c -> c.copy(media = m(c.media), reversedFrom = c.reversedFrom?.let { it.copy(media = m(it.media)) }) },
            layers = layers.map { l -> l.copy(media = l.media?.let(::m), reversedFrom = l.reversedFrom?.let { it.copy(media = m(it.media)) }) },
            audio = audio.map { it.copy(uri = f(it.uri)) },
        )
    }

    /** name — имя файла по адресу, если известно: нужно расширение. */
    fun write(p: Project, out: OutputStream, name: (String) -> String? = { null }, open: (String) -> InputStream) {
        val names = LinkedHashMap<String, String>()
        val packed = p.remap { u -> names.getOrPut(u) { "media/${names.size}." + ext(name(u) ?: u) } }
        ZipOutputStream(out).use { z ->
            // Видео уже сжато: только складываем.
            z.setLevel(Deflater.NO_COMPRESSION)
            z.putNextEntry(ZipEntry("project.json")); z.write(json.encodeToString(Project.serializer(), packed).toByteArray()); z.closeEntry()
            for ((u, n) in names) {
                z.putNextEntry(ZipEntry(n))
                open(u).use { it.copyTo(z, 1 shl 16) }
                z.closeEntry()
            }
        }
    }

    private fun ext(u: String) = u.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase().takeIf { it.length in 2..4 && it.all { c -> c in 'a'..'z' || c in '0'..'9' } } ?: "bin"

    /** Имена из архива как пути не используем: каждый файл получает новое имя от newFile. */
    fun read(input: InputStream, newFile: (String) -> File): Project {
        var project: Project? = null
        val files = HashMap<String, String>()
        var total = 0L
        val made = ArrayList<File>()
        try {
            ZipInputStream(input).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.name == "project.json") project = json.decodeFromString(Project.serializer(), String(z.readNBytesSafe(32 * 1024 * 1024)))
                    else if (!e.isDirectory && e.name.startsWith("media/")) {
                        check(files.size < MAX_FILES) { "Слишком много файлов" }
                        val f = newFile(ext(e.name))
                        made += f
                        f.outputStream().use { o ->
                            val b = ByteArray(1 shl 16)
                            while (true) {
                                val n = z.read(b)
                                if (n < 0) break
                                total += n
                                check(total < MAX_BYTES) { "Слишком большой файл" }
                                o.write(b, 0, n)
                            }
                        }
                        files[e.name] = f.absoluteFile.toURI().toString()
                    }
                }
            }
            val p = checkNotNull(project) { "Нет проекта внутри" }
            return p.remap { u -> checkNotNull(files[u]) { "Не хватает файла" } }.copy(id = newId(), updatedAt = System.currentTimeMillis())
        } catch (e: Exception) {
            made.forEach { it.delete() }
            throw e
        }
    }

    private fun InputStream.readNBytesSafe(max: Int): ByteArray {
        val o = java.io.ByteArrayOutputStream()
        val b = ByteArray(1 shl 14)
        while (true) { val n = read(b); if (n < 0) break; o.write(b, 0, n); check(o.size() < max) { "Слишком большой проект" } }
        return o.toByteArray()
    }
}
