package com.photon.edit.ui.home

import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.photon.edit.PhotonApp
import com.photon.edit.data.MediaTools
import com.photon.edit.data.PhotonFile
import com.photon.edit.model.*
import com.photon.edit.ui.*
import com.photon.edit.ui.editor.dropFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val formats = listOf(Ratio.R9_16 to "Reels, Shorts", Ratio.R16_9 to "YouTube", Ratio.R1_1 to "Пост")

@Composable
fun DesktopHome(open: MutableList<File>, onOpen: (String) -> Unit) {
    val app = PhotonApp.instance
    val scope = rememberCoroutineScope()
    val projects by app.store.projects.collectAsState()
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var rename by remember { mutableStateOf<Project?>(null) }
    var delete by remember { mutableStateOf<Project?>(null) }
    var over by remember { mutableStateOf(false) }

    fun create(uris: List<Uri>, ratio: Ratio?) = scope.launch {
        if (uris.isEmpty()) return@launch
        busy = "Открываю"
        val clips = uris.mapNotNull { u -> MediaTools.probe(app, u)?.let { m -> Clip(media = m, trimEnd = if (m.kind == MediaKind.VIDEO) m.durationMs else 3000) } }
        busy = null
        if (clips.isEmpty()) { error = "Эти файлы не открываются. Выберите видео или фото."; return@launch }
        val p = Project(name = "Проект ${(projects?.size ?: 0) + 1}", ratio = ratio ?: Ratio.closest(clips.first().media.aspect), clips = clips)
        app.store.saveNow(p)
        onOpen(p.id)
    }

    fun import(f: File) = scope.launch {
        busy = "Открываю проект"
        val r = withContext(Dispatchers.IO) { runCatching { f.inputStream().buffered().use { PhotonFile.read(it) { ext -> app.store.newAssetFile(ext) } } } }
        busy = null
        r.onSuccess { app.store.saveNow(it); onOpen(it.id) }.onFailure { error = "Этот файл не похож на проект Photon." }
    }

    fun take(files: List<File>) {
        val ph = files.firstOrNull { it.extension.equals("photon", true) }
        if (ph != null) import(ph) else create(files.map { Uri.fromFile(it) }, null)
    }

    fun export(p: Project) {
        val f = Files.save("Сохранить проект", p.name.replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".photon") ?: return
        scope.launch {
            busy = "Сохраняю проект"
            val r = withContext(Dispatchers.IO) { runCatching { f.outputStream().buffered().use { o -> PhotonFile.write(p, o) { u -> Uri.parse(u).file().inputStream() } } } }
            busy = null
            r.onFailure { error = "Не удалось сохранить: ${it.message}" }
        }
    }

    LaunchedEffect(Unit) { if (open.isNotEmpty()) { val l = open.toList(); open.clear(); take(l) } }

    Box(Modifier.fillMaxSize().dragAndDropTarget({ true }, remember { dropFiles({ over = it }) { _, l, _ -> take(l) } })) {
        LazyVerticalGrid(
            GridCells.Adaptive(210.dp), Modifier.fillMaxSize().widthIn(max = 1500.dp).align(Alignment.TopCenter),
            contentPadding = PaddingValues(40.dp, 28.dp, 40.dp, 40.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Mark(Modifier.size(32.dp)); Spacer(Modifier.width(12.dp)); Txt("Photon", Type.display, Modifier.weight(1f))
                    GhostButton("Открыть файл .photon", icon = "folder", height = 42.dp) { Files.pick("*.photon", false).firstOrNull()?.let { import(it.file()) } }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.height(250.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Hero(Modifier.weight(1f).fillMaxHeight()) { create(Files.pick(Files.VISUAL, true), null) }
                    Column(Modifier.width(220.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        formats.forEach { (r, sub) ->
                            Row(Modifier.weight(1f).fillMaxWidth().tap(scaleTo = .98f, desc = "Новый проект ${r.label}") { create(Files.pick(Files.VISUAL, true), r) }.clip(RoundedCornerShape(20.dp)).background(Ph.s2).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(34.dp), contentAlignment = Alignment.Center) {
                                    Box(Modifier.size(if (r.value >= 1) 28.dp else (28 * r.value).dp, if (r.value >= 1) (28 / r.value).dp else 28.dp).border(1.75.dp, Ph.light, RoundedCornerShape(4.dp)))
                                }
                                Spacer(Modifier.width(14.dp))
                                Column { Txt(r.hint, Type.label); Txt("${r.label} · $sub", Type.small) }
                            }
                        }
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.Bottom) {
                    Txt("Проекты", Type.display.copy(fontSize = 18.sp), Modifier.weight(1f))
                    projects?.size?.takeIf { it > 0 }?.let { Txt("$it", Type.time, color = Ph.text3) }
                }
            }
            if (projects?.isEmpty() == true) item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).border(1.dp, Ph.line, RoundedCornerShape(22.dp)).padding(22.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon("film", 26.dp, Ph.text3); Spacer(Modifier.width(14.dp))
                    Txt("Здесь появятся ваши монтажи. Видео и фото можно просто перетащить в это окно.", Type.body, color = Ph.text2)
                }
            }
            items(projects.orEmpty(), key = { it.id }) { p ->
                var menu by remember { mutableStateOf(false) }
                Box {
                    Card(p, app.store.cover(p.id), { menu = true }) { onOpen(p.id) }
                    Box(Modifier.align(Alignment.TopEnd)) {
                        DropdownMenu(menu, { menu = false }, containerColor = Ph.s2) {
                            MenuItem("edit", "Переименовать") { menu = false; rename = p }
                            MenuItem("copy", "Создать копию") { menu = false; app.store.duplicate(p) }
                            MenuItem("share", "Сохранить в файл .photon") { menu = false; export(p) }
                            MenuItem("trash", "Удалить", Ph.danger) { menu = false; delete = p }
                        }
                    }
                }
            }
        }
        if (over) Box(Modifier.fillMaxSize().padding(16.dp).border(2.dp, Ph.amber, RoundedCornerShape(28.dp)).background(Ph.ink.copy(alpha = .75f), RoundedCornerShape(28.dp)), contentAlignment = Alignment.Center) { Txt("Отпустите, чтобы начать новый проект", Type.display) }
        busy?.let { b ->
            Box(Modifier.fillMaxSize().background(Ph.ink.copy(alpha = .75f)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator(color = Ph.light, strokeWidth = 3.dp); Spacer(Modifier.height(14.dp)); Txt(b, Type.label) }
            }
        }
    }
    rename?.let { p -> NameDialog("Название проекта", p.name, "Сохранить", { rename = null }) { app.store.rename(p, it) } }
    delete?.let { p -> ConfirmDialog("Удалить «${p.name}»?", "Монтаж исчезнет насовсем. Исходные видео и фото останутся на диске.", "Удалить", { delete = null }) { app.store.delete(p.id) } }
    error?.let { e -> SheetDialog({ error = null }) { Txt(e, Type.body); Spacer(Modifier.height(18.dp)); PrimaryButton("Понятно", Modifier.fillMaxWidth(), height = 46.dp) { error = null } } }
}

@Composable
fun MenuItem(icon: String, text: String, tint: Color = Ph.text, hint: String = "", enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.width(250.dp).height(38.dp).hoverTint().tap(enabled, 1f, onClick = onClick).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        val c = if (enabled) tint else Ph.text3
        Icon(icon, 17.dp, c); Spacer(Modifier.width(12.dp)); Txt(text, Type.label, Modifier.weight(1f), color = c, lines = 1)
        if (hint.isNotEmpty()) Txt(hint, Type.small, color = Ph.text3)
    }
}

@Composable
private fun Hero(modifier: Modifier, onClick: () -> Unit) {
    val t by rememberInfiniteTransition().animateFloat(0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing)))
    Box(modifier.tap(scaleTo = .99f, desc = "Новый проект", onClick = onClick).clip(RoundedCornerShape(28.dp)).background(Ph.s1)) {
        Canvas(Modifier.fillMaxSize()) { beams(t) }
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Txt("Новый проект", Type.display); Spacer(Modifier.height(2.dp)); Txt("Выберите видео и фото или перетащите их сюда", Type.label, color = Ph.text2) }
            Box(Modifier.size(56.dp).clip(CircleShape).background(Ph.light), contentAlignment = Alignment.Center) { Icon("plus", 26.dp, Ph.ink) }
        }
    }
}

@Composable
private fun Card(p: Project, cover: File, onMenu: () -> Unit, onClick: () -> Unit) {
    val img by produceState<ImageBitmap?>(null, p.id, p.updatedAt) {
        value = withContext(Dispatchers.IO) { runCatching { org.jetbrains.skia.Image.makeFromEncoded(cover.readBytes()).toComposeImageBitmap() }.getOrNull() }
    }
    Box(Modifier.fillMaxWidth().aspectRatio(1.1f).tap(scaleTo = .98f, desc = p.name, onClick = onClick).clip(RoundedCornerShape(22.dp)).background(Ph.s2)) {
        img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Icon("film", 30.dp, Ph.s4) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.45f to Color.Transparent, 1f to Color(0xE6000000))))
        Box(Modifier.align(Alignment.TopStart).padding(10.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x99000000)).padding(horizontal = 7.dp, vertical = 3.dp)) { Txt(formatTime(p.duration), Type.time.copy(fontSize = 11.sp)) }
        IconBtn("more", "Действия с проектом", Modifier.align(Alignment.TopEnd).padding(4.dp), 38.dp, 20.dp, onClick = onMenu)
        Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) { Txt(p.name, Type.label, lines = 1); Txt(ago(p.updatedAt), Type.small, lines = 1) }
    }
}

private fun ago(t: Long): String {
    val m = (System.currentTimeMillis() - t) / 60000
    return when {
        m < 1 -> "Только что"
        m < 60 -> "$m мин назад"
        m < 60 * 24 -> "${m / 60} ч назад"
        m < 60 * 48 -> "Вчера"
        else -> java.text.SimpleDateFormat("d MMMM", java.util.Locale.forLanguageTag("ru")).format(java.util.Date(t))
    }
}
