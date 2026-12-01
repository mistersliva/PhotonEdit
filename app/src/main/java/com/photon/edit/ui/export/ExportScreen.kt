package com.photon.edit.ui.export

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.photon.edit.PhotonApp
import com.photon.edit.engine.export.ExportManager
import com.photon.edit.engine.export.ExportSettings
import com.photon.edit.engine.export.ExportState
import com.photon.edit.engine.export.Quality
import com.photon.edit.model.formatTime
import com.photon.edit.ui.*
import com.photon.edit.ui.editor.EditorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun ExportScreen(vm: EditorViewModel, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val state by ExportManager.state.collectAsState()
    val p = vm.project
    var s by remember { mutableStateOf(ExportSettings()) }
    val cover by produceState<Bitmap?>(null) {
        value = withContext(Dispatchers.IO) { android.graphics.BitmapFactory.decodeFile((ctx.applicationContext as PhotonApp).store.cover(p.id).path) }
    }
    // Уведомление о ходе экспорта — по желанию: отказ не мешает экспорту.
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(state is ExportState.Running) { view.keepScreenOn = state is ExportState.Running; onDispose { view.keepScreenOn = false } }

    val stage = when (state) { is ExportState.Running -> 1; is ExportState.Done -> 2; is ExportState.Failed -> 3; else -> 0 }
    Column(Modifier.fillMaxSize().background(Ph.ink).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (stage != 1) IconBtn(if (stage == 2) "close" else "back", "Закрыть", onClick = onClose) else Spacer(Modifier.width(44.dp))
            Txt(when (stage) { 1 -> "Экспорт"; 2 -> "Готово"; 3 -> "Не получилось"; else -> "Экспорт" }, Type.title)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
            val r = p.ratio.value
            val mw = maxWidth * .86f
            val mh = maxHeight * .94f
            val w = if (mw / mh > r) mh * r else mw
            val progress by animateFloatAsState((state as? ExportState.Running)?.progress ?: if (stage == 2) 1f else 0f, tween(300), label = "p")
            CoverFrame(cover, progress, stage, Modifier.size(w, w / r))
            if (stage == 1) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Txt("${(progress * 100).roundToInt()}%", Type.display.copy(fontSize = 44.sp, lineHeight = 52.sp, fontFeatureSettings = "tnum"))
                Txt((state as? ExportState.Running)?.stage ?: "", Type.label, color = Ph.text.copy(alpha = .8f))
            }
        }
        AnimatedContent(stage, label = "ex", transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) }) { st ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Ph.s1).padding(20.dp)) {
                when (st) {
                    0 -> Settings(vm, s, { s = it }) {
                        vm.saveNow()
                        ExportManager.start(ctx, p, s)
                        if (Build.VERSION.SDK_INT >= 33) notify.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    1 -> {
                        val run = state as? ExportState.Running
                        val left = run?.takeIf { it.progress > .04f }?.let { ((System.currentTimeMillis() - it.startedAt) * (1 - it.progress) / it.progress).toLong() }
                        Txt(if (left != null) "Осталось примерно ${formatTime(left + 500)}" else "Считаю время…", Type.title)
                        Spacer(Modifier.height(4.dp))
                        Txt("Можно свернуть приложение: экспорт продолжится.", Type.body, color = Ph.text2)
                        Spacer(Modifier.height(18.dp))
                        GhostButton("Отменить экспорт", Modifier.fillMaxWidth()) { ExportManager.cancel() }
                    }
                    2 -> {
                        val uri = (state as? ExportState.Done)?.uri
                        Txt("Видео в галерее", Type.title)
                        Spacer(Modifier.height(4.dp))
                        Txt("Папка Movies/Photon", Type.body, color = Ph.text2)
                        Spacer(Modifier.height(18.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GhostButton("Смотреть", Modifier.weight(1f), "play") { uri?.let { open(ctx, it, Intent.ACTION_VIEW) } }
                            PrimaryButton("Поделиться", Modifier.weight(1.25f), "share") { uri?.let { open(ctx, it, Intent.ACTION_SEND) } }
                        }
                    }
                    else -> {
                        Txt((state as? ExportState.Failed)?.message ?: "", Type.body)
                        Spacer(Modifier.height(18.dp))
                        PrimaryButton("Вернуться к настройкам", Modifier.fillMaxWidth()) { ExportManager.reset() }
                    }
                }
            }
        }
    }
}

private fun open(ctx: android.content.Context, uri: Uri, action: String) {
    val i = Intent(action).apply {
        if (action == Intent.ACTION_SEND) { type = "video/mp4"; putExtra(Intent.EXTRA_STREAM, uri) } else setDataAndType(uri, "video/mp4")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { ctx.startActivity(if (action == Intent.ACTION_SEND) Intent.createChooser(i, null) else i) }
}

/** Обложка «проявляется» снизу вверх, по контуру бежит спектр. */
@Composable
private fun CoverFrame(cover: Bitmap?, progress: Float, stage: Int, modifier: Modifier) {
    Box(modifier) {
        Box(Modifier.fillMaxSize().padding(8.dp).clip(RoundedCornerShape(20.dp)).background(Ph.s2)) {
            cover?.let {
                Image(
                    it.asImageBitmap(), null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().drawWithContent {
                        drawContent()
                        if (stage == 1) {
                            val y = size.height * (1 - progress)
                            drawRect(Ph.ink.copy(alpha = .74f), Offset.Zero, Size(size.width, y))
                            drawRect(Ph.ink.copy(alpha = .3f), Offset(0f, y), Size(size.width, size.height - y))
                            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.White.copy(alpha = .35f)), y - 40f, y), Offset(0f, y - 40f), Size(size.width, 40f))
                            drawLine(Color.White, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
                        }
                    },
                )
            }
        }
        if (stage == 1 || stage == 2) Canvas(Modifier.fillMaxSize()) {
            val sw = 3.dp.toPx()
            val path = Path().apply { addRoundRect(RoundRect(Rect(sw, sw, size.width - sw, size.height - sw), CornerRadius(26.dp.toPx()))) }
            val m = PathMeasure().apply { setPath(path, false) }
            val part = Path()
            m.getSegment(0f, m.length * progress, part, true)
            drawPath(part, Brush.sweepGradient(Ph.spectrum + Ph.spectrum.first()), style = Stroke(sw, cap = StrokeCap.Round))
        }
    }
}

@Composable
private fun Settings(vm: EditorViewModel, s: ExportSettings, set: (ExportSettings) -> Unit, onStart: () -> Unit) {
    val p = vm.project
    Column(Modifier.heightIn(max = 400.dp)) {
        Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState())) {
            Txt("Разрешение", Type.label, color = Ph.text2)
            Spacer(Modifier.height(6.dp))
            Segmented(listOf(720 to "720p", 1080 to "1080p", 1440 to "2K", 2160 to "4K"), s.shortSide, Modifier.fillMaxWidth()) { set(s.copy(shortSide = it)) }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Txt("Кадров в секунду", Type.label, color = Ph.text2)
                    Spacer(Modifier.height(6.dp))
                    Segmented(listOf(24 to "24", 30 to "30", 60 to "60"), s.fps, Modifier.fillMaxWidth()) { set(s.copy(fps = it)) }
                }
            }
            Spacer(Modifier.height(14.dp))
            Txt("Качество", Type.label, color = Ph.text2)
            Spacer(Modifier.height(6.dp))
            Segmented(Quality.entries.map { it to it.label }, s.quality, Modifier.fillMaxWidth()) { set(s.copy(quality = it)) }
            if (com.photon.edit.engine.export.Codecs.hevc) Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Txt("HEVC", Type.label)
                    Txt("Файл меньше, но старые устройства могут не открыть", Type.small)
                }
                Switch(s.hevc, { set(s.copy(hevc = it)) }, colors = SwitchDefaults.colors(checkedTrackColor = Ph.light, checkedThumbColor = Ph.ink, uncheckedTrackColor = Ph.s3, uncheckedThumbColor = Ph.text2, uncheckedBorderColor = Color.Transparent))
            }
        }
        Spacer(Modifier.height(14.dp))
        val mb = s.estimateBytes(p) / 1_000_000f
        val (w, h) = p.canvas(s.shortSide)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt("≈ ${if (mb < 10) "%.1f".format(mb) else mb.roundToInt()} МБ", Type.title)
                Txt("$w×$h · ${formatTime(p.duration)}", Type.small)
            }
            PrimaryButton("Сохранить видео", icon = "export", onClick = onStart)
        }
    }
}
