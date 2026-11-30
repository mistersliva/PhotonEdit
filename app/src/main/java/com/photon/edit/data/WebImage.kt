package com.photon.edit.data

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object WebImage {
    private const val LIMIT = 25L * 1024 * 1024

    /** Pinterest отдаёт превью; просим крупную версию. */
    fun candidates(url: String): List<String> {
        val m = Regex("^(https://i\\.pinimg\\.com)/[^/]+/(.+)$").find(url) ?: return listOf(url)
        val (host, path) = m.destructured
        return listOf("$host/originals/$path", "$host/736x/$path", url).distinct()
    }

    fun download(url: String, out: File): File {
        var last: Exception? = null
        for (u in candidates(url)) try { return fetch(u, out) } catch (e: IOException) { last = e; out.delete() }
        throw last ?: IOException("empty")
    }

    private fun fetch(url: String, out: File): File {
        val c = URL(url).openConnection() as HttpURLConnection
        if (!url.startsWith("https://")) throw IOException("https only")
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        try {
            if (c.responseCode != 200 || c.contentType?.startsWith("image/") != true) throw IOException("HTTP ${c.responseCode} ${c.contentType}")
            var n = 0L
            c.inputStream.use { i ->
                out.outputStream().use { o ->
                    val b = ByteArray(1 shl 16)
                    while (true) {
                        val k = i.read(b)
                        if (k < 0) break
                        n += k
                        if (n > LIMIT) throw IOException("too big")
                        o.write(b, 0, k)
                    }
                }
            }
            return out
        } finally { c.disconnect() }
    }
}
