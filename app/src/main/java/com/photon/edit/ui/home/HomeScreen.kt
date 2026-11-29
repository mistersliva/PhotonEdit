package com.photon.edit.ui.home

import android.content.Context
import android.net.Uri
import android.text.format.DateUtils
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.photon.edit.PhotonApp
import com.photon.edit.data.MediaTools
import com.photon.edit.model.Clip
import com.photon.edit.model.MediaKind
import com.photon.edit.model.Project
import com.photon.edit.model.Ratio
import com.photon.edit.model.formatTime
import com.photon.edit.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.sin

private class Starter(val ratio: Ratio, val title: String, val sub: String)

private val starters = listOf(
    Starter(Ratio.R9_16, "Вертикаль", "Reels, Shorts"),
    Starter(Ratio.R1_1, "Квадрат", "Пост"),
    Starter(Ratio.R16_9, "Широкое", "YouTube"),
)

@Composable
fun HomeScreen(shared: List<Uri>, onSharedUsed: () -> Unit, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as PhotonApp
    val scope = rememberCoroutineScope()
    val projects by app.store.projects.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var ratio by remember { mutableStateOf<Ratio?>(null) }
    var menu by remember { mutableStateOf<Project?>(null) }
    var rename by remember { mutableStateOf<Project?>(null) }
    var delete by remember { mutableStateOf<Project?>(null) }

    fun create(uris: List<Uri>, forced: Ratio?, copy: Boolean) = scope.launch {
        busy = true
        val clips = uris.mapNotNull { u ->
            val uri = if (copy) copyIn(ctx, app, u) ?: return@mapNotNull null else u.also { MediaTools.persist(ctx, it) }
            MediaTools.probe(ctx, uri)?.let { m -> Clip(media = m, trimEnd = if (m.kind == MediaKind.VIDEO) m.durationMs else 3000) }
        }
        busy = false
        if (clips.isEmpty()) { error = "Эти файлы не открываются. Выберите видео или фото."; return@launch }
        val n = (app.store.projects.value?.size ?: 0) + 1
        val p = Project(name = "Проект $n", ratio = forced ?: Ratio.closest(clips.first().media.aspect), clips = clips)
        app.store.saveNow(p)
        onOpen(p.id)
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(40)) { if (it.isNotEmpty()) create(it, ratio, false) }
    fun pick(r: Ratio?) { ratio = r; picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }

    LaunchedEffect(shared) { if (shared.isNotEmpty()) { create(shared, null, true); onSharedUsed() } }

    LazyVerticalGrid(
        GridCells.Adaptive(156.dp), Modifier.fillMaxSize(),
        contentPadding = WindowInsets.safeDrawing.asPaddingValues().let { PaddingValues(16.dp, it.calculateTopPadding() + 8.dp, 16.dp, it.calculateBottomPadding() + 28.dp) },
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Mark(Modifier.size(30.dp))
                Spacer(Modifier.width(10.dp))
                Txt("Photon", Type.display)
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { Hero { pick(null) } }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                starters.forEach { s -> StarterCard(s, Modifier.weight(1f)) { pick(s.ratio) } }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.padding(top = 18.dp, bottom = 2.dp), verticalAlignment = Alignment.Bottom) {
                Txt("Проекты", Type.display.copy(fontSize = androidx.compose.ui.unit.TextUnit(17f, androidx.compose.ui.unit.TextUnitType.Sp)), Modifier.weight(1f))
                projects?.size?.takeIf { it > 0 }?.let { Txt("$it", Type.time, color = Ph.text3) }
            }
        }
        val list = projects
        if (list != null && list.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).border(1.dp, Ph.line, RoundedCornerShape(22.dp)).padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon("film", 26.dp, Ph.text3)
                Spacer(Modifier.width(14.dp))
                Txt("Здесь появятся ваши монтажи. Всё сохраняется само.", Type.body, color = Ph.text2)
            }
        }
        items(list.orEmpty(), key = { it.id }) { p ->
            ProjectCard(p, app.store.cover(p.id), Modifier.animateItem(), { menu = p }) { onOpen(p.id) }
        }
    }

    if (busy) Box(Modifier.fillMaxSize().background(Ph.ink.copy(alpha = .7f)), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = Ph.light, strokeWidth = 3.dp)
    }
    menu?.let { p ->
        SheetDialog({ menu = null }) {
            Txt(p.name, Type.title, lines = 1)
            Txt("${formatTime(p.duration)} · ${p.ratio.label}", Type.label, color = Ph.text2)
            Spacer(Modifier.height(12.dp))
            MenuRow("edit", "Переименовать") { rename = p; menu = null }
            MenuRow("copy", "Создать копию") { app.store.duplicate(p); menu = null }
            MenuRow("trash", "Удалить", Ph.danger) { delete = p; menu = null }
        }
    }
    rename?.let { p -> NameDialog("Название проекта", p.name, "Сохранить", { rename = null }) { app.store.rename(p, it) } }
    delete?.let { p -> ConfirmDialog("Удалить «${p.name}»?", "Монтаж исчезнет насовсем. Исходные видео и фото останутся в галерее.", "Удалить", { delete = null }) { app.store.delete(p.id) } }
    error?.let { e ->
        SheetDialog({ error = null }) {
            Txt(e, Type.body); Spacer(Modifier.height(18.dp)); PrimaryButton("Понятно", Modifier.fillMaxWidth(), height = 48.dp) { error = null }
        }
    }
}

/** Файлы из «Поделиться» доступны временно — копируем внутрь приложения. */
private suspend fun copyIn(ctx: Context, app: PhotonApp, u: Uri): Uri? = withContext(Dispatchers.IO) {
    runCatching {
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(ctx.contentResolver.getType(u)) ?: "mp4"
        val f = app.store.newAssetFile(ext)
        ctx.contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
        Uri.fromFile(f)
    }.getOrNull()
}

@Composable
fun MenuRow(icon: String, text: String, tint: Color = Ph.text, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(52.dp).tap(scaleTo = .98f, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, 21.dp, tint); Spacer(Modifier.width(14.dp)); Txt(text, Type.body, color = tint)
    }
}

/** Знак: луч, призма, четыре дорожки спектра. */
@Composable
fun Mark(modifier: Modifier) = Canvas(modifier) {
    val u = size.width / 24f
    val sw = 2.4f * u
    drawLine(Ph.light, Offset(1.5f * u, 12 * u), Offset(8 * u, 12 * u), sw, StrokeCap.Round)
    drawPrism(Offset(8 * u, 4 * u), Size(4.2f * u, 16 * u))
    listOf(Ph.coral, Ph.amber, Ph.teal, Ph.blue).forEachIndexed { i, c ->
        val y = (5.4f + i * 4.4f) * u
        val dy = (i - 1.5f) * 1.3f * u
        drawLine(c, Offset(15.5f * u, y), Offset((if (i in 1..2) 22.5f else 21f) * u, y + dy), sw, StrokeCap.Round)
    }
}

private fun DrawScope.drawPrism(at: Offset, s: Size) {
    val p = Path().apply {
        moveTo(at.x, at.y); lineTo(at.x + s.width, at.y + s.height * .16f)
        lineTo(at.x + s.width, at.y + s.height * .84f); lineTo(at.x, at.y + s.height); close()
    }
    drawPath(p, Ph.light)
    drawPath(p, Ph.light, style = Stroke(s.width * .3f, join = androidx.compose.ui.graphics.StrokeJoin.Round))
}

@Composable
private fun Hero(onClick: () -> Unit) {
    val inf = rememberInfiniteTransition(label = "hero")
    val t by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing)), label = "t")
    Box(Modifier.fillMaxWidth().height(224.dp).tap(scaleTo = .98f, desc = "Новый проект", onClick = onClick).clip(RoundedCornerShape(28.dp)).background(Ph.s1)) {
        Canvas(Modifier.fillMaxSize()) { beams(t) }
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt("Новый проект", Type.display)
                Spacer(Modifier.height(2.dp))
                Txt("Выберите видео и фото", Type.label, color = Ph.text2)
            }
            Box(Modifier.size(56.dp).clip(CircleShape).background(Ph.light), contentAlignment = Alignment.Center) { Icon("plus", 26.dp, Ph.ink) }
        }
    }
}

/** Луч входит слева, за призмой превращается в цветные дорожки монтажа. */
private fun DrawScope.beams(t: Float) {
    val w = size.width
    val px = w * .24f
    val cy = size.height * .33f
    val ph = 92.dp.toPx()
    val rowH = 15.dp.toPx()
    val gap = 6.dp.toPx()
    val colors = listOf(Ph.coral, Ph.amber, Ph.teal, Ph.blue, Ph.violet)
    val top = cy - (rowH * 5 + gap * 4) / 2
    // Свечение спектра за дорожками
    colors.forEachIndexed { i, c ->
        val y = top + i * (rowH + gap) + rowH / 2
        val fan = Path().apply {
            moveTo(px + 8.dp.toPx(), cy + (i - 2) * 7.dp.toPx())
            lineTo(px + 44.dp.toPx(), y - rowH / 2); lineTo(w, y - rowH / 2 - (2 - i) * 3.dp.toPx())
            lineTo(w, y + rowH / 2 + (i - 2) * 3.dp.toPx()); lineTo(px + 44.dp.toPx(), y + rowH / 2); close()
        }
        drawPath(fan, Brush.horizontalGradient(listOf(c.copy(alpha = .34f), c.copy(alpha = .03f)), px, w))
    }
    // Входящий луч
    drawLine(Brush.horizontalGradient(listOf(Color.Transparent, Ph.light), 0f, px), Offset(0f, cy), Offset(px, cy), 2.5.dp.toPx())
    drawLine(Brush.horizontalGradient(listOf(Color.Transparent, Ph.light.copy(alpha = .16f)), 0f, px), Offset(0f, cy), Offset(px, cy), 12.dp.toPx())
    // Дорожки-клипы
    val segs = listOf(
        listOf(.0f to .30f, .33f to .62f, .65f to 1.1f), listOf(.06f to .40f, .50f to .78f), listOf(.0f to .52f, .56f to 1.1f),
        listOf(.14f to .44f, .58f to .90f), listOf(.03f to .26f, .34f to .74f),
    )
    val x0 = px + 44.dp.toPx()
    val tw = w - x0
    val clip = Path().apply { addRoundRect(RoundRect(Rect(x0, 0f, w, size.height), CornerRadius.Zero)) }
    clipPath(clip) {
        segs.forEachIndexed { i, row ->
            val y = top + i * (rowH + gap)
            val drift = sin((t + i * .13f) * 6.2832f) * 7.dp.toPx()
            row.forEach { (a, b) ->
                drawRoundRect(colors[i], Offset(x0 + a * tw + drift, y), Size((b - a) * tw - 3.dp.toPx(), rowH), CornerRadius(5.dp.toPx()))
            }
        }
        // Бегущий луч-плейхед
        val hx = x0 + tw * t
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = .28f), Color.Transparent), hx - 26.dp.toPx(), hx + 26.dp.toPx()), Offset(hx - 26.dp.toPx(), top - 8.dp.toPx()), Size(52.dp.toPx(), rowH * 5 + gap * 4 + 16.dp.toPx()))
        drawLine(Color.White, Offset(hx, top - 8.dp.toPx()), Offset(hx, top + rowH * 5 + gap * 4 + 8.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
    }
    drawPrism(Offset(px, cy - ph / 2), Size(13.dp.toPx(), ph))
    // Мягкое затемнение под текст
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Ph.s1), size.height * .5f, size.height * .72f), Offset(0f, size.height * .5f), Size(w, size.height * .5f))
}

@Composable
private fun StarterCard(s: Starter, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.tap(onClick = onClick, desc = "Новый проект ${s.ratio.label}").clip(RoundedCornerShape(20.dp)).background(Ph.s2).padding(14.dp)) {
        Box(Modifier.height(30.dp), contentAlignment = Alignment.CenterStart) {
            val r = s.ratio.value
            val h = if (r >= 1) 28f / r else 28f
            Box(Modifier.size((if (r >= 1) 28f else 28f * r).dp.coerceAtLeast(15.dp), h.dp.coerceAtLeast(15.dp)).border(1.75.dp, Ph.light, RoundedCornerShape(4.dp)))
        }
        Spacer(Modifier.height(10.dp))
        Txt(s.title, Type.label, lines = 1)
        Txt(s.sub, Type.small, lines = 1)
    }
}

@Composable
private fun ProjectCard(p: Project, cover: File, modifier: Modifier, onMenu: () -> Unit, onClick: () -> Unit) {
    val img by produceState<ImageBitmap?>(null, p.id, p.updatedAt) {
        value = withContext(Dispatchers.IO) { android.graphics.BitmapFactory.decodeFile(cover.path)?.asImageBitmap() }
    }
    Box(modifier.fillMaxWidth().aspectRatio(.82f).tap(scaleTo = .97f, desc = p.name, onClick = onClick).clip(RoundedCornerShape(22.dp)).background(Ph.s2)) {
        img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Icon("film", 30.dp, Ph.s4) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.45f to Color.Transparent, 1f to Color(0xE6000000))))
        Box(Modifier.align(Alignment.TopStart).padding(10.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x99000000)).padding(horizontal = 7.dp, vertical = 3.dp)) {
            Txt(formatTime(p.duration), Type.time.copy(fontSize = Type.small.fontSize))
        }
        IconBtn("more", "Действия с проектом", Modifier.align(Alignment.TopEnd).padding(4.dp), 40.dp, 20.dp, onClick = onMenu)
        Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
            Txt(p.name, Type.label, lines = 1)
            val now = System.currentTimeMillis()
            Txt(if (now - p.updatedAt < DateUtils.MINUTE_IN_MILLIS) "Только что" else DateUtils.getRelativeTimeSpanString(p.updatedAt, now, DateUtils.MINUTE_IN_MILLIS).toString(), Type.small, lines = 1)
        }
    }
}
