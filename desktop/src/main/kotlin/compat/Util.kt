package android.util

import java.io.File
import java.io.FileOutputStream

object Log {
    fun d(tag: String, m: String) = println("$tag: $m")
    fun w(tag: String, m: String, t: Throwable? = null) { System.err.println("$tag W: $m"); t?.printStackTrace() }
    fun e(tag: String, m: String, t: Throwable? = null) { System.err.println("$tag E: $m"); t?.printStackTrace() }
}

/** Пишет во временный файл и подменяет им настоящий: обрыв питания не портит проект. */
class AtomicFile(private val f: File) {
    private val tmp = File(f.path + ".new")
    fun readFully(): ByteArray = f.readBytes()
    fun startWrite(): FileOutputStream = tmp.outputStream()
    fun finishWrite(s: FileOutputStream) {
        s.flush(); s.fd.sync(); s.close()
        java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }
    fun failWrite(s: FileOutputStream) { s.close(); tmp.delete() }
}

open class LruCache<K : Any, V : Any>(private val max: Int) {
    private val map = LinkedHashMap<K, V>(16, .75f, true)
    private var size = 0
    protected open fun sizeOf(key: K, value: V) = 1
    @Synchronized fun get(k: K): V? = map[k]
    @Synchronized fun put(k: K, v: V) {
        map.put(k, v)?.let { size -= sizeOf(k, it) }
        size += sizeOf(k, v)
        val it = map.entries.iterator()
        while (size > max && it.hasNext()) { val e = it.next(); if (e.key == k) break; size -= sizeOf(e.key, e.value); it.remove() }
    }
}
