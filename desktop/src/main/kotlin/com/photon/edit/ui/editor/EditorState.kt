package com.photon.edit.ui.editor

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.*
import com.photon.edit.PhotonApp
import com.photon.edit.data.MediaTools
import com.photon.edit.model.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.io.File
import kotlin.math.max

/** Что лежит в медиатеке. */
class BinItem(val uri: String, val name: String, val media: Media?, val audioMs: Long)

/** Состояние редактора на ПК: сам монтаж — в EditorViewModel, здесь окно вокруг него. */
class EditorState(val id: String) {
    val app = PhotonApp.instance
    val vm = EditorViewModel(app).also { it.desktop = true; it.open(id) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var tab by mutableStateOf(LeftTab.MEDIA)
    var exporting by mutableStateOf(false)
    var help by mutableStateOf(false)
    var full by mutableStateOf(false)
    var over by mutableStateOf(false)
    val bin = mutableStateListOf<BinItem>()

    // Лента
    var zoom by mutableFloatStateOf(0f)
    var scroll by mutableFloatStateOf(0f)
    var timelineBounds by mutableStateOf(Rect.Zero)

    // Перетаскивание из медиатеки
    var drag by mutableStateOf<BinItem?>(null)
    var dragAt by mutableStateOf(Offset.Zero)

    private val binFile = File(File(app.filesDir, "bin").apply { mkdirs() }, "$id.txt")

    init {
        scope.launch {
            val saved = withContext(Dispatchers.IO) { if (binFile.exists()) binFile.readLines() else emptyList() }
            import(saved.map { Uri.parse(it) }, silent = true)
        }
    }

    /** То, что уже стоит на ленте, тоже показываем в медиатеке. */
    fun syncBin() {
        val p = vm.project
        val have = bin.map { it.uri }.toSet()
        val media = (p.clips.map { it.reversedFrom?.media ?: it.media } + p.layers.mapNotNull { it.reversedFrom?.media ?: it.media }).distinctBy { it.uri }
        for (m in media) if (m.uri !in have) bin += BinItem(m.uri, MediaTools.displayName(app, Uri.parse(m.uri)), m, 0)
        for (a in p.audio.distinctBy { it.uri }) if (a.uri !in have && a.kind != AudioKind.SFX && bin.none { it.uri == a.uri }) bin += BinItem(a.uri, a.name, null, a.sourceMs)
    }

    private fun saveBin() { val l = bin.map { it.uri }; scope.launch(Dispatchers.IO) { runCatching { binFile.writeText(l.joinToString("\n")) } } }

    fun import(uris: List<Uri>, silent: Boolean = false) = scope.launch {
        var bad = 0
        for (u in uris) {
            if (bin.any { it.uri == u.toString() }) continue
            val m = MediaTools.probe(app, u)
            val d = if (m == null) MediaTools.audioDuration(app, u) else 0
            if (m != null || d > 0) { if (bin.none { it.uri == u.toString() }) bin += BinItem(u.toString(), MediaTools.displayName(app, u), m, d) } else bad++
        }
        if (bad > 0 && !silent) vm.message = "Часть файлов не открылась"
        saveBin()
    }

    fun removeFromBin(b: BinItem) { bin.remove(b); saveBin() }

    fun add(b: BinItem) { if (b.media != null) vm.insertMedia(listOf(Uri.parse(b.uri))) else vm.addAudio(Uri.parse(b.uri), AudioKind.MUSIC) }
    fun overlay(b: BinItem) { vm.addOverlayMedia(Uri.parse(b.uri)) }

    fun timeAt(x: Float, left: Float, density: Float): Long = ((x - left - ANCHOR * density) / zoom + scroll).toLong().coerceIn(0, max(0, vm.project.duration))

    /** Бросили на ленту: на главную дорожку — клипом, ниже — наложением. */
    fun dropOnTimeline(b: BinItem, p: Offset, density: Float) {
        val t = timeAt(p.x, timelineBounds.left, density)
        val onMain = p.y - timelineBounds.top < 92 * density
        when {
            b.media == null -> vm.addAudio(Uri.parse(b.uri), AudioKind.MUSIC, at = t)
            onMain || vm.project.clips.isEmpty() -> { vm.seek(t); add(b) }
            else -> { vm.seek(t); overlay(b) }
        }
    }

    /** Файлы из Проводника. */
    fun dropped(d: Dropped, p: Offset, density: Float) = scope.launch {
        if (d.files.isNotEmpty()) {
            val uris = d.files.map { Uri.fromFile(it) }
            import(uris).join()
            if (timelineBounds.contains(p)) uris.forEach { u -> bin.firstOrNull { it.uri == u.toString() }?.let { dropOnTimeline(it, p, density) } }
            else tab = LeftTab.MEDIA
        } else picture(d)
    }

    private fun picture(d: Dropped): Boolean {
        val img = d.image
        if (img != null) {
            scope.launch {
                val f = withContext(Dispatchers.IO) {
                    val b = java.awt.image.BufferedImage(img.getWidth(null), img.getHeight(null), java.awt.image.BufferedImage.TYPE_INT_ARGB)
                    b.createGraphics().apply { drawImage(img, 0, 0, null); dispose() }
                    app.store.newAssetFile("png").also { javax.imageio.ImageIO.write(b, "png", it) }
                }
                import(listOf(Uri.fromFile(f))).join()
                vm.addOverlayMedia(Uri.fromFile(f))
            }
            return true
        }
        if (d.url != null) { vm.addWebImage(d.url); return true }
        return false
    }

    fun paste(): Boolean {
        val t = runCatching { Toolkit.getDefaultToolkit().systemClipboard.getContents(null) }.getOrNull() ?: return false
        val d = read(t)
        if (d.files.isNotEmpty()) { import(d.files.map { Uri.fromFile(it) }); tab = LeftTab.MEDIA; return true }
        return picture(d)
    }

    /** Горячие клавиши. Пока курсор в поле ввода, работает только Esc. */
    fun key(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown || exporting) return false
        val ctrl = e.isCtrlPressed
        if (vm.typing) return false
        if (help) { help = false; return true }
        val frame = 1000L / 30
        when {
            e.key == Key.Escape -> if (full) full = false else if (vm.trial != null) vm.endTrial() else vm.select(null)
            e.key == Key.Spacebar -> vm.toggle()
            ctrl && e.key == Key.Z && e.isShiftPressed -> vm.redo()
            ctrl && e.key == Key.Z -> vm.undo()
            ctrl && e.key == Key.Y -> vm.redo()
            ctrl && e.key == Key.D -> vm.duplicateSelected()
            ctrl && e.key == Key.V -> return paste()
            ctrl && e.key == Key.E -> if (vm.project.clips.isNotEmpty()) { vm.pause(); exporting = true }
            ctrl && e.key == Key.S -> { vm.saveNow(); vm.message = "Проект сохранён" }
            ctrl && (e.key == Key.Equals || e.key == Key.Plus) -> zoomAround(1.25f)
            ctrl && e.key == Key.Minus -> zoomAround(.8f)
            ctrl && e.key == Key.Zero -> fitAll()
            ctrl -> return false
            e.key == Key.Delete || e.key == Key.Backspace -> vm.deleteSelected()
            e.key == Key.S || e.key == Key.B -> vm.split()
            e.key == Key.K -> vm.toggleKey()
            e.key == Key.R && vm.selClip != null -> vm.toggleReverse()
            e.key == Key.T -> { vm.addText() }
            e.key == Key.F -> full = !full
            e.key == Key.DirectionLeft -> { vm.pause(); vm.seek(vm.time - if (e.isShiftPressed) 1000 else frame) }
            e.key == Key.DirectionRight -> { vm.pause(); vm.seek(vm.time + if (e.isShiftPressed) 1000 else frame) }
            e.key == Key.DirectionUp -> jump(-1)
            e.key == Key.DirectionDown -> jump(1)
            e.key == Key.MoveHome -> vm.seek(0)
            e.key == Key.MoveEnd -> vm.seek(vm.project.duration)
            e.key == Key.F1 -> help = true
            else -> return false
        }
        return true
    }

    /** К соседней склейке. */
    private fun jump(dir: Int) {
        val cuts = (vm.project.spans.flatMap { listOf(it.visualStart, it.visualEnd) }).distinct().sorted()
        val t = vm.time
        (if (dir < 0) cuts.lastOrNull { it < t - 5 } else cuts.firstOrNull { it > t + 5 })?.let { vm.pause(); vm.seek(it) }
    }

    var viewW by mutableFloatStateOf(0f)
    fun zoomAround(k: Float, atPx: Float? = null) {
        val z = (zoom * k).coerceIn(.004f, 2f)
        val x = atPx ?: ((vm.time - scroll) * zoom)
        val ms = scroll + x / zoom
        zoom = z
        scroll = (ms - x / z).coerceAtLeast(0f)
    }

    fun fitAll() {
        val d = vm.project.duration
        if (d <= 0 || viewW <= 0) return
        zoom = ((viewW * .92f) / d).coerceIn(.004f, 2f)
        scroll = 0f
    }

    fun close() {
        vm.pause()
        vm.endTrial()
        // Дожидаемся записи: после этого окно может закрыться совсем.
        if (vm.loaded) kotlinx.coroutines.runBlocking { app.store.saveNow(vm.project) }
        scope.cancel()
        vm.close()
    }

    companion object { const val ANCHOR = 72 }
}

enum class LeftTab(val icon: String, val label: String) {
    MEDIA("folder", "Медиа"), AUDIO("music", "Звук"), TEXT("text", "Текст"), EFFECTS("effects", "Эффекты"), TRANSITIONS("transition", "Переходы"),
    PICTURES("image", "Картинки"), BEATS("beat", "На биты"),
}
