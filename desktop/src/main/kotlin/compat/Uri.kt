package android.net

import java.io.File

/** Адрес файла: file:///… */
class Uri private constructor(private val s: String) {
    val path: String? get() = runCatching { file().path }.getOrNull()
    val lastPathSegment: String? get() = path?.let { File(it).name }
    fun file(): File = if (s.startsWith("file:")) File(java.net.URI(s)) else File(s)
    override fun toString() = s
    override fun equals(other: Any?) = other is Uri && other.s == s
    override fun hashCode() = s.hashCode()

    companion object {
        fun parse(s: String) = Uri(s)
        fun fromFile(f: File) = Uri(f.absoluteFile.toURI().toString())
    }
}
