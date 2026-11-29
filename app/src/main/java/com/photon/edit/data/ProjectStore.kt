package com.photon.edit.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.AtomicFile
import com.photon.edit.model.MediaKind
import com.photon.edit.model.Project
import com.photon.edit.model.newId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.max

class ProjectStore(private val ctx: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val dir = File(ctx.filesDir, "projects").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val state = MutableStateFlow<List<Project>?>(null)
    val projects: StateFlow<List<Project>?> = state

    init {
        scope.launch { lock.withLock { reload() } }
    }

    private fun reload() {
        state.value = (dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
            .mapNotNull { f -> runCatching { json.decodeFromString<Project>(String(AtomicFile(f).readFully())) }.getOrNull() }
            .sortedByDescending { it.updatedAt }
    }

    fun cover(id: String) = File(dir, "$id.jpg")

    suspend fun load(id: String): Project? = withContext(Dispatchers.IO) {
        runCatching { json.decodeFromString<Project>(String(AtomicFile(File(dir, "$id.json")).readFully())) }.getOrNull()
    }

    fun save(p: Project) {
        scope.launch { saveNow(p) }
    }

    suspend fun saveNow(p: Project) = withContext(Dispatchers.IO) {
        lock.withLock {
            val f = AtomicFile(File(dir, "${p.id}.json"))
            val s = f.startWrite()
            try {
                s.write(json.encodeToString(Project.serializer(), p).toByteArray())
                f.finishWrite(s)
            } catch (e: Exception) {
                f.failWrite(s)
            }
            makeCover(p)
            reload()
        }
    }

    private fun makeCover(p: Project) {
        val c = p.clips.firstOrNull() ?: return
        val stamp = File(dir, "${p.id}.cover")
        val key = c.media.uri + c.trimStart
        if (cover(p.id).exists() && stamp.exists() && stamp.readText() == key) return
        val b = if (c.media.kind == MediaKind.IMAGE) MediaTools.loadBitmap(ctx, c.media.uri, 1280)
        else MediaTools.frame(ctx, c.media.uri, c.trimStart + 100)
        b ?: return
        val k = 640f / max(b.width, b.height)
        val small = if (k < 1f) Bitmap.createScaledBitmap(b, max(1, (b.width * k).toInt()), max(1, (b.height * k).toInt()), true) else b
        cover(p.id).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 84, it) }
        stamp.writeText(key)
    }

    fun delete(id: String) = scope.launch {
        lock.withLock {
            listOf("json", "jpg", "cover").forEach { File(dir, "$id.$it").delete() }
            reload()
        }
    }

    fun duplicate(p: Project) = scope.launch {
        saveNow(p.copy(id = newId(), name = p.name + " — копия", createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
    }

    fun rename(p: Project, name: String) = scope.launch { saveNow(p.copy(name = name)) }

    fun newAssetFile(ext: String) = File(File(ctx.filesDir, "assets").apply { mkdirs() }, newId() + "." + ext)

    fun saveBitmap(b: Bitmap): Uri {
        val f = newAssetFile("png")
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.fromFile(f)
    }
}
