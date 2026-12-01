package com.photon.edit.ui.editor

import android.app.Application
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.photon.edit.PhotonApp
import com.photon.edit.data.MediaTools
import com.photon.edit.data.Sfx
import com.photon.edit.engine.PreviewEngine
import com.photon.edit.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min

enum class SelKind { CLIP, LAYER, AUDIO }
data class Selection(val kind: SelKind, val id: String)

enum class Panel {
    NONE, AUDIO, STICKERS, EFFECTS, FILTERS, ADJUST, RATIO, BACKGROUND, SPEED, VOLUME, TRANSFORM, TRANSITION,
    TEXT_STYLE, ANIMATION, OPACITY, EFFECT_AMOUNT, FADE, VOICE, MOTION, MASK, CHROMA, BEATS, MOTION_BLUR, BEAT_EDIT,
}

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val ph = app as PhotonApp
    val engine = PreviewEngine(app, ph.text)
    val thumbs = ph.thumbs
    val waves = ph.waves

    var project by mutableStateOf(Project())
        private set
    var loaded by mutableStateOf(false)
        private set
    var time by mutableLongStateOf(0L)
        private set
    var playing by mutableStateOf(false)
        private set
    private val selState = mutableStateOf<Selection?>(null)
    var selection: Selection?
        get() = selState.value
        private set(v) {
            selState.value = v
            engine.staticLayer = v?.takeIf { it.kind == SelKind.LAYER }?.id
        }
    var panel by mutableStateOf(Panel.NONE)
    var transitionIndex by mutableStateOf(-1)
    var editingText by mutableStateOf<String?>(null)
    var busy by mutableStateOf<String?>(null)
    var busyCancel by mutableStateOf<(() -> Unit)?>(null)
    var message by mutableStateOf<String?>(null)

    /** Курсор в текстовом поле: горячие клавиши молчат. */
    var typing = false
    var desktop = false

    private val undoStack = ArrayDeque<Project>()
    private val redoStack = ArrayDeque<Project>()
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    private var gesture: Project? = null
    private var saveJob: Job? = null

    val selClip by derivedStateOf { selection?.takeIf { it.kind == SelKind.CLIP }?.let { s -> project.clips.firstOrNull { it.id == s.id } } }
    val selLayer by derivedStateOf { selection?.takeIf { it.kind == SelKind.LAYER }?.let { s -> project.layers.firstOrNull { it.id == s.id } } }
    val selAudio by derivedStateOf { selection?.takeIf { it.kind == SelKind.AUDIO }?.let { s -> project.audio.firstOrNull { it.id == s.id } } }

    /** Клип, к которому применяются фильтры и коррекция, если ничего не выбрано — тот, что под плейхедом. */
    val targetClip: Clip? get() = selClip ?: project.spanAt(time)?.clip

    init {
        engine.onTime = { time = it }
        engine.onPlaying = { playing = it }
    }

    // ---------- Загрузка ----------

    fun open(id: String) {
        if (loaded) return
        viewModelScope.launch {
            val p = ph.store.load(id) ?: return@launch
            project = p
            engine.setProject(p)
            engine.seek(0)
            loaded = true
        }
    }

    private fun apply(p: Project) {
        if (trial != null) endTrial()
        project = p.copy(updatedAt = System.currentTimeMillis())
        engine.setProject(project)
        if (time > project.duration) seek(project.duration)
        val s = selection
        if (s != null && when (s.kind) {
                SelKind.CLIP -> project.clips.none { it.id == s.id }
                SelKind.LAYER -> project.layers.none { it.id == s.id }
                SelKind.AUDIO -> project.audio.none { it.id == s.id }
            }
        ) select(null)
        saveJob?.cancel()
        saveJob = viewModelScope.launch { delay(700); ph.store.save(project) }
    }

    private fun push(prev: Project) {
        undoStack.addLast(prev)
        if (undoStack.size > 80) undoStack.removeFirst()
        redoStack.clear()
        canUndo = true; canRedo = false
    }

    /** Разовое изменение — один шаг отмены. Внутри жеста шаг пишется один раз, в endGesture. */
    fun edit(f: (Project) -> Project) {
        val prev = project
        val next = f(prev)
        if (next == prev) return
        if (gesture == null) push(prev)
        apply(next)
    }

    fun beginGesture() { if (gesture == null) gesture = project }
    fun endGesture() {
        val g = gesture ?: return
        gesture = null
        if (g != project) push(g)
    }

    fun undo() {
        val p = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(project)
        apply(p)
        canUndo = undoStack.isNotEmpty(); canRedo = true
    }

    fun redo() {
        val p = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(project)
        apply(p)
        canRedo = redoStack.isNotEmpty(); canUndo = true
    }

    // ---------- Воспроизведение ----------

    fun seek(t: Long, scrub: Boolean = false) {
        val c = t.coerceIn(0, project.duration)
        time = c
        engine.seek(c, scrub)
    }

    fun toggle() = if (playing) engine.pause() else engine.play()
    fun pause() = engine.pause()

    fun select(s: Selection?) {
        if (selection == s) return
        endTrial()
        stretchMode = false
        selection = s
        if (panel != Panel.NONE) panel = Panel.NONE
    }

    // ---------- Изменения элементов ----------

    fun clip(id: String, f: (Clip) -> Clip) = edit { p -> p.copy(clips = p.clips.map { if (it.id == id) f(it) else it }) }
    fun layer(id: String, f: (Layer) -> Layer) = edit { p -> p.copy(layers = p.layers.map { if (it.id == id) f(it) else it }) }
    fun audio(id: String, f: (AudioItem) -> AudioItem) = edit { p -> p.copy(audio = p.audio.map { if (it.id == id) f(it) else it }) }

    fun insertMedia(uris: List<Uri>) = viewModelScope.launch {
        if (uris.isEmpty()) return@launch
        busy = "Добавляю"
        val clips = uris.mapNotNull { makeClip(it) }
        busy = null
        if (clips.size < uris.size) message = "Часть файлов не открылась"
        if (clips.isEmpty()) return@launch
        val span = project.spanAt(time)
        val at = when {
            span == null -> 0
            time - span.start > span.clip.duration / 2 -> span.index + 1
            else -> span.index
        }
        edit { p -> p.copy(clips = p.clips.toMutableList().apply { addAll(at, clips) }) }
        project.spanOf(clips.first().id)?.let { seek(it.visualStart) }
    }

    private suspend fun makeClip(uri: Uri): Clip? {
        MediaTools.persist(getApplication(), uri)
        val m = MediaTools.probe(getApplication(), uri) ?: return null
        return Clip(media = m, trimEnd = if (m.kind == MediaKind.VIDEO) m.durationMs else 3000)
    }

    fun replaceMedia(uri: Uri) = viewModelScope.launch {
        val c = selClip ?: return@launch
        val n = makeClip(uri) ?: run { message = "Файл не открылся"; return@launch }
        val need = c.trimEnd - c.trimStart
        val end = if (n.media.kind == MediaKind.VIDEO) min(need, n.media.durationMs) else need
        clip(c.id) { it.copy(media = n.media, trimStart = 0, trimEnd = max(MIN_DURATION, end), reversedFrom = null) }
    }

    fun addOverlayMedia(uri: Uri) = viewModelScope.launch {
        val c = makeClip(uri) ?: run { message = "Файл не открылся"; return@launch }
        addLayer(Layer(kind = LayerKind.MEDIA, start = freeStart(), duration = if (c.media.kind == MediaKind.VIDEO) c.media.durationMs else 3000, media = c.media))
    }

    private fun freeStart() = min(time, max(0, project.duration - 500))

    private fun addLayer(l: Layer) {
        val fit = if (project.duration > 0) l.copy(duration = min(l.duration, max(500, project.duration - l.start))) else l
        edit { it.copy(layers = it.layers + fit) }
        panel = Panel.NONE
        selection = Selection(SelKind.LAYER, fit.id)
        engine.pause()
    }

    fun addText(spec: TextSpec = TextSpec(), editNow: Boolean = true) {
        val l = Layer(kind = LayerKind.TEXT, start = freeStart(), duration = 3000, text = spec)
        addLayer(l)
        if (editNow) { panel = Panel.TEXT_STYLE; editingText = l.id }
    }

    fun addEffect(id: String) {
        val cur = selLayer
        if (cur != null && cur.kind == LayerKind.EFFECT) layer(cur.id) { it.copy(effectId = id) }
        else {
            val l = Layer(kind = LayerKind.EFFECT, start = freeStart(), duration = 3000, effectId = id)
            val fit = l.copy(duration = min(l.duration, max(500, project.duration - l.start)))
            edit { it.copy(layers = it.layers + fit) }
            selection = Selection(SelKind.LAYER, fit.id)
        }
    }

    // ---------- Пример эффекта ----------

    /** Эффект, который сейчас показывается на видео, но ещё не добавлен. */
    var trial by mutableStateOf<String?>(null)
        private set
    private var trialFrom = 0L
    private var trialBack = 0L

    fun tryEffect(id: String, amount: Float = .6f) {
        if (project.duration <= 0) return
        if (trial == null) { trialBack = time; trialFrom = min(time, max(0, project.duration - 2600)) }
        val cur = selLayer?.takeIf { it.kind == LayerKind.EFFECT }
        trial = id
        val to = min(project.duration, trialFrom + 2600)
        val l = Layer(id = "trial", kind = LayerKind.EFFECT, start = trialFrom, duration = to - trialFrom, effectId = id, effectAmount = amount, effectSpeed = cur?.effectSpeed ?: 1f)
        engine.setProject(project.copy(layers = project.layers.filter { it.id != cur?.id } + l))
        engine.loop = trialFrom..to
        if (!playing) { engine.seek(trialFrom); engine.play() }
    }

    fun endTrial() {
        if (trial == null) return
        trial = null
        engine.loop = null
        engine.pause()
        engine.setProject(project)
        seek(trialBack)
    }

    fun acceptTrial(amount: Float) {
        val id = trial ?: return
        val from = trialBack
        endTrial()
        seek(from)
        beginGesture()
        addEffect(id)
        selLayer?.let { l -> layer(l.id) { it.copy(effectAmount = amount) } }
        endGesture()
    }

    /** Проиграть кусочек вокруг луча, чтобы увидеть размытие в движении. */
    fun peek() {
        val s = selClip?.let { project.spanOf(it.id) } ?: project.spanAt(time) ?: return
        val from = time.coerceIn(s.start, max(s.start, s.end - 1500))
        seek(from)
        engine.play()
    }

    fun setFlowBlur(v: Float) { selClip?.let { c -> clip(c.id) { it.copy(flowBlur = v) } } }

    fun blurToAll() {
        val c = selClip ?: return
        edit { p -> p.copy(clips = p.clips.map { it.copy(flowBlur = c.flowBlur, motionBlur = c.motionBlur) }) }
        message = "Применено ко всем клипам"
    }

    // ---------- Растяг времени ----------

    /** Ручки выбранного элемента меняют скорость вместо обрезки. */
    var pinOpen by mutableStateOf(false)
    var stretchMode by mutableStateOf(false)

    /** Длина d мс при том же куске исходника: меняется только скорость. */
    fun stretched(c: Clip, d: Long): Clip {
        val src = (c.trimEnd - c.trimStart).toFloat()
        val n = if (c.media.kind == MediaKind.IMAGE) c.copy(trimEnd = c.trimStart + d.coerceIn(MIN_DURATION, 60_000))
        else if (c.curve.size > 1) {
            // Кривая сохраняет форму; крайние значения упрутся в 0.1–10×.
            val k = c.duration.toFloat() / d.coerceAtLeast(MIN_DURATION)
            c.copy(curve = c.curve.map { it.copy(v = (it.v * k).coerceIn(.1f, 10f)) })
        } else c.copy(speed = (src / d.coerceAtLeast(MIN_DURATION)).coerceIn(.1f, 8f))
        return n.copy(keys = c.keys.stretch(n.duration.toFloat() / c.duration))
    }

    fun addAudioFromVideo(uri: Uri) = viewModelScope.launch {
        val m = MediaTools.probe(getApplication(), uri)
        if (m == null) { message = "Файл не открылся"; return@launch }
        if (!m.hasAudio) { message = "В этом видео нет звука"; return@launch }
        addAudio(uri, AudioKind.EXTRACTED, "Звук: " + MediaTools.displayName(getApplication(), uri))
    }

    /** Картинка из Pinterest: сохраняем в проект и кладём наложением. */
    fun addWebImage(url: String) = viewModelScope.launch {
        busy = "Скачиваю картинку"
        val r = withContext(Dispatchers.IO) { runCatching { com.photon.edit.data.WebImage.download(url, ph.store.newAssetFile("img")) } }
        busy = null
        val f = r.getOrElse { android.util.Log.w("Photon", "web image", it); message = "Картинка не скачалась. Проверьте интернет."; null } ?: return@launch
        addOverlayMedia(Uri.fromFile(f))
    }

    fun addAudio(uri: Uri, kind: AudioKind, name: String? = null, at: Long = time) = viewModelScope.launch {
        MediaTools.persist(getApplication(), uri)
        val d = MediaTools.audioDuration(getApplication(), uri)
        if (d <= 0) { message = "Этот звук не открывается"; return@launch }
        val a = AudioItem(kind = kind, uri = uri.toString(), name = name ?: MediaTools.displayName(getApplication(), uri), sourceMs = d, start = min(at, max(0, project.duration - 300)), trimEnd = d)
        val room = max(500, project.duration - a.start)
        edit { it.copy(audio = it.audio + a.copy(trimEnd = min(d, room))) }
        panel = Panel.NONE
        selection = Selection(SelKind.AUDIO, a.id)
    }

    fun addSfx(d: Sfx.Def) = viewModelScope.launch {
        val u = withContext(Dispatchers.IO) { Sfx.file(getApplication(), d) }
        addAudio(u, AudioKind.SFX, d.name)
    }

    fun extractAudio() {
        val c = selClip ?: return
        if (!c.media.hasAudio) { message = "В этом клипе нет звука"; return }
        val span = project.spanOf(c.id) ?: return
        val a = AudioItem(kind = AudioKind.EXTRACTED, uri = c.media.uri, name = "Звук клипа", sourceMs = c.media.durationMs, start = span.start, trimStart = c.trimStart, trimEnd = c.trimEnd, speed = (c.trimEnd - c.trimStart).toFloat() / c.duration, volume = c.volume)
        edit { p -> p.copy(audio = p.audio + a, clips = p.clips.map { if (it.id == c.id) it.copy(muted = true) else it }) }
        selection = Selection(SelKind.AUDIO, a.id)
    }

    fun freezeFrame() {
        val c = selClip ?: return
        val span = project.spanOf(c.id) ?: return
        if (c.media.kind != MediaKind.VIDEO) return
        val local = time - span.start
        if (local < 0 || time > span.end) { message = "Поставьте луч на нужный кадр клипа"; return }
        viewModelScope.launch {
            busy = "Замораживаю кадр"
            val uri = withContext(Dispatchers.IO) { MediaTools.frame(getApplication(), c.media.uri, span.sourceAt(time))?.let { ph.store.saveBitmap(it) } }
            busy = null
            uri ?: run { message = "Не удалось взять кадр"; return@launch }
            val still = c.copy(id = newId(), media = Media(uri.toString(), MediaKind.IMAGE, 0, c.media.width, c.media.height), trimStart = 0, trimEnd = 2000, speed = 1f, curve = emptyList(), keys = emptyList(), reversedFrom = null, transition = Transition(), transform = c.poseNow(local), opacity = 1f)
            val cutAt = span.sourceAt(time)
            val parts = buildList {
                if (local >= MIN_DURATION) add(c.firstPart(cutAt))
                add(still)
                if (c.duration - local >= MIN_DURATION) add(c.secondPart(cutAt, local).copy(id = if (local >= MIN_DURATION) newId() else c.id))
            }
            edit { p -> p.copy(clips = p.clips.flatMap { if (it.id == c.id) parts else listOf(it) }) }
            selection = Selection(SelKind.CLIP, still.id)
        }
    }

    fun canSplit(): Boolean {
        val m = MIN_DURATION
        selLayer?.let { return time - it.start >= m && it.end - time >= m }
        selAudio?.let { return time - it.start >= m && it.end - time >= m }
        val s = selClip?.let { project.spanOf(it.id) } ?: project.spanAt(time) ?: return false
        return time - s.start >= m && s.end - time >= m
    }

    fun split() {
        if (!canSplit()) { message = "Поставьте луч внутрь элемента"; return }
        val t = time
        selLayer?.let { l ->
            val d = t - l.start
            val b = l.copy(id = newId(), start = t, duration = l.duration - d, trimStart = l.trimStart + (d * l.speed).toLong(), animIn = "none", keys = l.keys.shift(-d))
            edit { p -> p.copy(layers = p.layers.flatMap { if (it.id == l.id) listOf(l.copy(duration = d, animOut = "none"), b) else listOf(it) }) }
            selection = Selection(SelKind.LAYER, b.id)
            return
        }
        selAudio?.let { a ->
            val cut = a.trimStart + ((t - a.start) * a.speed).toLong()
            val b = a.copy(id = newId(), start = t, trimStart = cut, fadeInMs = 0)
            edit { p -> p.copy(audio = p.audio.flatMap { if (it.id == a.id) listOf(a.copy(trimEnd = cut, fadeOutMs = 0), b) else listOf(it) }) }
            selection = Selection(SelKind.AUDIO, b.id)
            return
        }
        val s = selClip?.let { project.spanOf(it.id) } ?: project.spanAt(t) ?: return
        val c = s.clip
        val cut = s.sourceAt(t)
        val b = c.secondPart(cut, t - s.start)
        edit { p -> p.copy(clips = p.clips.flatMap { if (it.id == c.id) listOf(c.firstPart(cut), b) else listOf(it) }) }
        if (selection != null) selection = Selection(SelKind.CLIP, b.id)
    }

    fun deleteSelected() {
        val s = selection ?: return
        panel = Panel.NONE
        when (s.kind) {
            SelKind.CLIP -> {
                if (project.clips.size == 1 && (project.layers.isNotEmpty() || project.audio.isNotEmpty())) message = "Это был последний клип. Слои остались, добавьте новое видео."
                edit { p -> p.copy(clips = p.clips.filter { it.id != s.id }) }
            }
            SelKind.LAYER -> edit { p -> p.copy(layers = p.layers.filter { it.id != s.id }) }
            SelKind.AUDIO -> edit { p -> p.copy(audio = p.audio.filter { it.id != s.id }) }
        }
        selection = null
    }

    fun duplicateSelected() {
        selClip?.let { c ->
            val n = c.copy(id = newId())
            edit { p -> p.copy(clips = p.clips.flatMap { if (it.id == c.id) listOf(c.copy(transition = Transition()), n) else listOf(it) }) }
            selection = Selection(SelKind.CLIP, n.id)
        }
        selLayer?.let { l ->
            val n = l.copy(id = newId(), transform = l.transform.copy(x = l.transform.x + .04f, y = l.transform.y + .03f))
            edit { p -> p.copy(layers = p.layers + n) }
            selection = Selection(SelKind.LAYER, n.id)
        }
        selAudio?.let { a ->
            val n = a.copy(id = newId(), start = a.end)
            edit { p -> p.copy(audio = p.audio + n) }
            selection = Selection(SelKind.AUDIO, n.id)
        }
    }

    fun moveClip(from: Int, to: Int) {
        if (from == to) return
        edit { p -> p.copy(clips = p.clips.toMutableList().apply { add(to, removeAt(from)) }) }
    }

    fun setCurve(points: List<SpeedPoint>) {
        val c = selClip ?: return
        clip(c.id) { val n = it.copy(curve = points.sortedBy { p -> p.x }); n.copy(keys = it.keys.stretch(n.duration.toFloat() / it.duration)) }
    }

    // ---------- Движение: поза и ключи ----------

    /** Время внутри выбранного элемента. */
    fun localTime(): Long {
        selLayer?.let { return (time - it.start).coerceIn(0, it.duration) }
        val s = selClip?.let { project.spanOf(it.id) } ?: return 0
        return (time - s.start).coerceIn(0, s.clip.duration)
    }

    val selKeys: List<Keyframe>? get() = selClip?.keys ?: selLayer?.takeIf { it.kind != LayerKind.EFFECT }?.keys

    fun poseKey(): Keyframe? {
        val t = localTime()
        val p = selClip?.let { poseAt(it.transform, it.opacity, it.keys, t.toFloat()) }
            ?: selLayer?.let { poseAt(it.transform, it.opacity, it.keys, t.toFloat()) } ?: return null
        return Keyframe(t, p.tr.x, p.tr.y, p.tr.scale, p.tr.rotation, p.opacity, sx = p.tr.sx, sy = p.tr.sy)
    }

    fun keyHere(): Keyframe? { val t = localTime(); return selKeys?.firstOrNull { kotlin.math.abs(it.t - t) <= KEY_EPS } }

    /** Есть ключи — правка пишется в ключ под лучом, нет — меняет весь элемент. */
    fun setPose(f: (Keyframe) -> Keyframe) {
        val k = f(poseKey() ?: return)
        fun tr(t: Transform) = t.copy(x = k.x, y = k.y, scale = k.scale, rotation = k.rotation, sx = k.sx, sy = k.sy)
        selClip?.let { c -> clip(c.id) { if (it.keys.isEmpty()) it.copy(transform = tr(it.transform), opacity = k.opacity) else it.copy(keys = it.keys.upsert(k)) } }
        selLayer?.let { l -> layer(l.id) { if (it.keys.isEmpty()) it.copy(transform = tr(it.transform), opacity = k.opacity) else it.copy(keys = it.keys.upsert(k)) } }
    }

    fun setKeys(keys: List<Keyframe>) {
        selClip?.let { c -> clip(c.id) { it.copy(keys = keys) } }
        selLayer?.let { l -> layer(l.id) { it.copy(keys = keys) } }
    }

    fun toggleKey() {
        val keys = selKeys ?: return
        val here = keyHere()
        pause()
        if (here != null) {
            if (keys.size == 1) clearKeys() else setKeys(keys - here)
        } else setKeys((keys + (poseKey() ?: return)).sortedBy { it.t })
    }

    /** Убрать все ключи, оставив элемент там, где он сейчас. */
    fun clearKeys() {
        val k = poseKey() ?: return
        fun tr(t: Transform) = t.copy(x = k.x, y = k.y, scale = k.scale, rotation = k.rotation, sx = k.sx, sy = k.sy)
        selClip?.let { c -> clip(c.id) { it.copy(keys = emptyList(), transform = tr(it.transform), opacity = k.opacity) } }
        selLayer?.let { l -> layer(l.id) { it.copy(keys = emptyList(), transform = tr(it.transform), opacity = k.opacity) } }
    }

    private fun selStart() = selLayer?.start ?: selClip?.let { project.spanOf(it.id)?.start } ?: 0L

    fun jumpKey(dir: Int) {
        val keys = selKeys ?: return
        val t = localTime()
        val k = if (dir > 0) keys.firstOrNull { it.t > t + KEY_EPS } else keys.lastOrNull { it.t < t - KEY_EPS }
        if (k != null) { pause(); seek(selStart() + k.t) }
    }

    /** Ключ, с которого начинается отрезок под лучом. */
    fun segment(): Int {
        val keys = selKeys ?: return -1
        if (keys.size < 2) return -1
        return keys.indexOfLast { it.t <= localTime() + KEY_EPS }.coerceIn(0, keys.size - 2)
    }

    fun setEase(e: Ease, all: Boolean = false) {
        val keys = selKeys ?: return
        val i = segment()
        setKeys(keys.mapIndexed { n, k -> if (all || n == i) k.copy(ease = e) else k })
    }

    fun applyMotion(m: MotionPreset) {
        val start = selStart()
        val base: Keyframe
        val d: Long
        val c = selClip
        val l = selLayer
        if (c != null) { base = Keyframe(0, c.transform.x, c.transform.y, c.transform.scale, c.transform.rotation, c.opacity, sx = c.transform.sx, sy = c.transform.sy); d = c.duration }
        else if (l != null) { base = Keyframe(0, l.transform.x, l.transform.y, l.transform.scale, l.transform.rotation, l.opacity, sx = l.transform.sx, sy = l.transform.sy); d = l.duration }
        else return
        val keys = m.make(base, d, project.beatTimes.map { it - start }).filter { it.t in 0..d }.distinctBy { it.t }.sortedBy { it.t }
        setKeys(keys)
        if ((c?.motionBlur ?: l?.motionBlur ?: 0f) == 0f) setMotionBlur(.5f)
        seek(start + (keys.first().t - 250).coerceAtLeast(0))
        engine.play()
    }

    fun setMotionBlur(v: Float) {
        selClip?.let { c -> clip(c.id) { it.copy(motionBlur = v) } }
        selLayer?.let { l -> layer(l.id) { it.copy(motionBlur = v) } }
    }

    fun setMask(f: (MaskSpec) -> MaskSpec) {
        selClip?.let { c -> clip(c.id) { it.copy(mask = f(it.mask)) } }
        selLayer?.let { l -> layer(l.id) { it.copy(mask = f(it.mask)) } }
    }

    fun setChroma(v: ChromaSpec?) {
        selClip?.let { c -> clip(c.id) { it.copy(chroma = v) } }
        selLayer?.let { l -> layer(l.id) { it.copy(chroma = v) } }
    }

    /** Определить цвет фона по краям кадра. */
    fun autoChroma() = viewModelScope.launch {
        val m = selClip?.media ?: selLayer?.media ?: return@launch
        val at = selClip?.let { c -> project.spanOf(c.id)?.sourceAt(time) } ?: selLayer?.trimStart ?: 0L
        val b = withContext(Dispatchers.IO) { if (m.kind == MediaKind.IMAGE) MediaTools.loadBitmap(getApplication(), m.uri, 256) else MediaTools.frame(getApplication(), m.uri, at) }
        b ?: return@launch
        var rr = 0L; var g = 0L; var bl = 0L; var n = 0
        val px = max(1, b.width / 40)
        for (x in 0 until b.width step px) for (y in listOf(b.height / 50, b.height / 12)) {
            val p = b.getPixel(x, y)
            rr += (p shr 16) and 255; g += (p shr 8) and 255; bl += p and 255; n++
        }
        setChroma((selClip?.chroma ?: selLayer?.chroma ?: ChromaSpec()).copy(color = 0xFF000000 or ((rr / n) shl 16) or ((g / n) shl 8) or (bl / n)))
    }

    // ---------- Реверс ----------

    fun toggleReverse() {
        val c = selClip
        val l = selLayer
        val back = c?.reversedFrom ?: l?.reversedFrom
        if (back != null) {
            c?.let { x -> clip(x.id) { it.copy(media = back.media, trimStart = back.trimStart, trimEnd = back.trimEnd, curve = it.curve.mirror(), reversedFrom = null) } }
            l?.let { x -> layer(x.id) { it.copy(media = back.media, trimStart = back.trimStart, reversedFrom = null) } }
            return
        }
        val media = c?.media ?: l?.media ?: return
        if (media.kind != MediaKind.VIDEO) return
        val from = c?.trimStart ?: l!!.trimStart
        val to = min(c?.trimEnd ?: l!!.trimEnd, media.durationMs)
        val id = c?.id ?: l!!.id
        pause()
        val rev = com.photon.edit.engine.export.Reverser(getApplication())
        busy = "Разворачиваю видео"
        busyCancel = { rev.cancelled = true }
        viewModelScope.launch {
            val out = ph.store.newAssetFile("mp4")
            val res = withContext(Dispatchers.IO) {
                runCatching { rev.run(media, from, to, out) { p -> busy = "Разворачиваю видео: ${(p * 100).toInt()}%" } }
            }
            busy = null; busyCancel = null
            res.onFailure { e ->
                if (e !is InterruptedException) { android.util.Log.e("Photon", "reverse", e); message = e.message?.takeIf { it.any { ch -> ch in 'а'..'я' } } ?: "Не удалось развернуть это видео" }
            }
            val m = res.getOrNull() ?: return@launch
            val info = ReverseInfo(media, from, to)
            if (c != null) clip(id) { it.copy(media = m, trimStart = 0, trimEnd = m.durationMs, curve = it.curve.mirror(), reversedFrom = info) }
            else layer(id) { it.copy(media = m, trimStart = 0, duration = min(it.duration, (m.durationMs / it.speed).toLong()), reversedFrom = info) }
            project.spanOf(id)?.let { seek(it.start) }
        }
    }

    private fun List<SpeedPoint>.mirror() = map { it.copy(x = 1 - it.x) }.sortedBy { it.x }

    // ---------- Биты ----------

    fun detectBeats() { selAudio?.let { findBeats(it) {} } }

    private fun findBeats(a: AudioItem, done: () -> Unit) {
        busy = "Слушаю ритм"
        viewModelScope.launch {
            val b = withContext(Dispatchers.IO) { runCatching { com.photon.edit.data.Beats.detect(getApplication(), a.uri, a.sourceMs) }.getOrDefault(emptyList()) }
            busy = null
            if (b.isEmpty()) { message = "Чёткого ритма не нашлось. Поставьте метки вручную."; return@launch }
            audio(a.id) { it.copy(beats = b) }
            done()
        }
    }

    fun thinBeats(every: Int) { selAudio?.let { a -> audio(a.id) { it.copy(beats = it.beats.filterIndexed { i, _ -> i % every == 0 }) } } }

    fun toggleBeatHere() {
        val a = selAudio ?: return
        if (time !in a.start until a.end) { message = "Поставьте луч внутрь дорожки"; return }
        val src = a.trimStart + ((time - a.start) * a.speed).toLong()
        audio(a.id) { x ->
            val near = x.beats.firstOrNull { kotlin.math.abs(it - src) < 60 }
            x.copy(beats = if (near != null) x.beats - near else (x.beats + src).sorted())
        }
    }

    /** Подогнать длину клипов, чтобы каждая склейка попала на бит. */
    fun snapCutsToBeats() {
        val beats = project.beatTimes
        if (beats.size < 2) { message = "Сначала найдите биты"; return }
        edit { p ->
            var t = 0L
            val clips = p.clips.mapIndexed { i, c ->
                val overlap = p.spans[i].outOverlap
                val want = t + c.duration - overlap / 2
                val ratio = (c.trimEnd - c.trimStart).toDouble() / c.duration
                val maxDur = if (c.media.kind == MediaKind.IMAGE) 60_000.0 else (c.media.durationMs - c.trimStart) / ratio
                // Конец последнего клипа — не склейка, его длину не трогаем.
                val b = if (i == p.clips.lastIndex) null else beats.filter { it > t + 200 && it - t + overlap / 2 <= maxDur }.minByOrNull { kotlin.math.abs(it - want) }
                val d = if (b != null) b - t + overlap / 2 else c.duration
                val n = if (b != null) c.copy(trimEnd = c.trimStart + (d * ratio).toLong()) else c
                t += n.duration - overlap
                n
            }
            p.copy(clips = clips)
        }
        message = "Склейки стоят на битах"
    }

    /** Разрезать клипы на каждом бите. */
    fun cutAtBeats() {
        val beats = project.beatTimes
        if (beats.isEmpty()) { message = "Сначала найдите биты"; return }
        edit { p ->
            p.copy(clips = p.spans.flatMap { s ->
                val marks = beats.filter { it > s.start + s.inOverlap + 150 && it < s.end - s.outOverlap - 150 }
                var rest = s.clip
                var done = 0L
                val out = ArrayList<Clip>()
                for (b in marks) {
                    val local = b - s.start - done
                    if (local < 150 || rest.duration - local < 150) continue
                    val cut = rest.trimStart + rest.map.toSource(local.toDouble()).toLong()
                    out += rest.firstPart(cut)
                    rest = rest.secondPart(cut, local)
                    done += local
                }
                out + rest
            })
        }
        message = "Разрезано по битам"
    }

    /** Одна кнопка: все стыки на биты и переход на каждом. */
    fun beatEdit(every: Int, trans: List<String>) {
        val beats = project.beatTimes
        if (beats.size < 2) { message = "Сначала найдите биты"; return }
        if (project.clips.size < 2) { message = "Нужно хотя бы два клипа"; return }
        val next = project.onBeats(beats, every, trans)
        edit { next }
        val miss = next.spans.dropLast(1).count { s -> beats.none { kotlin.math.abs(it - (s.end - s.outOverlap / 2)) <= 12 } }
        message = if (miss == 0) "Готово: все стыки на битах" else "Готово. Стыков мимо бита: $miss (клип слишком короткий или музыка кончилась)"
        seek(0)
        engine.play()
    }

    /** Биты могут быть не найдены — тогда сначала слушаем самую длинную музыку. */
    fun beatsThen(done: () -> Unit) {
        if (project.beatTimes.size >= 2) { done(); return }
        val a = project.audio.filter { it.kind == AudioKind.MUSIC || it.kind == AudioKind.EXTRACTED }.maxByOrNull { it.duration }
        if (a == null) { message = "Сначала добавьте музыку"; return }
        findBeats(a, done)
    }

    fun addShape(id: String) = addLayer(Layer(kind = LayerKind.STICKER, start = freeStart(), duration = 3000, shape = id))

    fun bringToFront(id: String) = edit { p ->
        val l = p.layers.firstOrNull { it.id == id } ?: return@edit p
        p.copy(layers = p.layers - l + l)
    }

    fun setSpeed(v: Float) {
        selClip?.let { c -> clip(c.id) { val n = it.copy(speed = v, curve = emptyList()); n.copy(keys = it.keys.stretch(n.duration.toFloat() / it.duration)) } }
        selLayer?.let { l ->
            layer(l.id) {
                val src = it.duration * it.speed
                val d = max(MIN_DURATION, (src / v).toLong())
                it.copy(speed = v, duration = d, keys = it.keys.stretch(d.toFloat() / it.duration))
            }
        }
        selAudio?.let { a -> audio(a.id) { it.copy(speed = v) } }
    }

    fun setTransition(index: Int, t: Transition) {
        val c = project.clips.getOrNull(index) ?: return
        clip(c.id) { it.copy(transition = t) }
    }

    fun previewTransition(index: Int) {
        val s = project.spans.getOrNull(index) ?: return
        seek(max(0, s.end - s.outOverlap - 500))
        engine.play()
    }

    fun setTransitionAll(t: Transition) = edit { p -> p.copy(clips = p.clips.mapIndexed { i, c -> if (i < p.clips.lastIndex) c.copy(transition = t) else c }) }

    fun setFilter(id: String, amount: Float? = null) {
        selLayer?.takeIf { it.kind == LayerKind.MEDIA }?.let { l -> layer(l.id) { it.copy(filterId = id, filterAmount = amount ?: it.filterAmount) }; return }
        targetClip?.let { c -> clip(c.id) { it.copy(filterId = id, filterAmount = amount ?: it.filterAmount) } }
    }

    fun setAdjust(f: (Adjust) -> Adjust) {
        selLayer?.takeIf { it.kind == LayerKind.MEDIA }?.let { l -> layer(l.id) { it.copy(adjust = f(it.adjust)) }; return }
        targetClip?.let { c -> clip(c.id) { it.copy(adjust = f(it.adjust)) } }
    }

    fun applyLookToAll() {
        val c = targetClip ?: return
        edit { p -> p.copy(clips = p.clips.map { it.copy(filterId = c.filterId, filterAmount = c.filterAmount, adjust = c.adjust) }) }
        message = "Применено ко всем клипам"
    }

    // ---------- Запись голоса ----------

    var recording by mutableStateOf(false)
        private set
    var recordLevel by mutableFloatStateOf(0f)
        private set
    private var recorder: MediaRecorder? = null
    private var recFile: File? = null
    private var recStart = 0L

    fun startRecording() {
        if (recording) return
        val f = ph.store.newAssetFile("m4a")
        try {
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(getApplication<Application>()) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(44100)
            r.setAudioEncodingBitRate(160_000)
            r.setOutputFile(f.path)
            r.prepare(); r.start()
            recorder = r
        } catch (e: Exception) {
            message = "Микрофон недоступен"
            return
        }
        recFile = f
        recStart = time
        recording = true
        engine.play()
        viewModelScope.launch {
            while (recording) {
                recordLevel = (recorder?.let { runCatching { it.maxAmplitude }.getOrDefault(0) } ?: 0) / 32767f
                delay(60)
                if (!playing && time >= project.duration) stopRecording()
            }
            recordLevel = 0f
        }
    }

    fun stopRecording() {
        if (!recording) return
        recording = false
        engine.pause()
        val ok = runCatching { recorder?.stop() }.isSuccess
        recorder?.release()
        recorder = null
        val f = recFile ?: return
        if (ok && f.length() > 0) addAudio(Uri.fromFile(f), AudioKind.VOICE, "Голос", recStart)
    }

    fun rename(n: String) = edit { it.copy(name = n) }

    fun saveNow() {
        saveJob?.cancel()
        if (loaded) ph.store.save(project)
    }

    override fun onCleared() {
        if (recording) { recording = false; runCatching { recorder?.stop() }; recorder?.release() }
        saveNow()
        engine.release()
    }
}

private fun Clip.poseNow(local: Long) = poseAt(transform, opacity, keys, local.toFloat()).tr

/** Части клипа при разрезе: кривая скорости и ключи делятся вместе с ним. */
private fun Clip.firstPart(cut: Long) = copy(trimEnd = cut, transition = Transition(), curve = slice(trimStart, cut), reversedFrom = null)

private fun Clip.secondPart(cut: Long, local: Long) = copy(id = newId(), trimStart = cut, curve = slice(cut, trimEnd), keys = keys.shift(-local), reversedFrom = null)

private fun Clip.slice(a: Long, b: Long): List<SpeedPoint> {
    if (curve.size < 2) return curve
    val len = (trimEnd - trimStart).toFloat()
    val x0 = (a - trimStart) / len
    val x1 = (b - trimStart) / len
    if (x1 - x0 < .001f) return emptyList()
    fun at(x: Float) = map.speedAt(timeOf(x))
    return listOf(SpeedPoint(0f, at(x0))) + curve.filter { it.x > x0 + .01f && it.x < x1 - .01f }.map { SpeedPoint((it.x - x0) / (x1 - x0), it.v) } + SpeedPoint(1f, at(x1))
}

private fun Clip.timeOf(x: Float): Double {
    val target = (trimEnd - trimStart) * x.toDouble()
    var lo = 0.0
    var hi = map.duration
    repeat(40) { val m = (lo + hi) / 2; if (map.toSource(m) < target) lo = m else hi = m }
    return lo
}
