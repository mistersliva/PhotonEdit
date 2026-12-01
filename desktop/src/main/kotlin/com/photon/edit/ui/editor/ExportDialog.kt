package com.photon.edit.ui.editor

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.photon.edit.PhotonApp
import com.photon.edit.engine.export.ExportManager
import com.photon.edit.engine.export.ExportSettings
import com.photon.edit.engine.export.ExportState
import com.photon.edit.engine.export.Quality
import com.photon.edit.model.formatTime
import com.photon.edit.ui.*
import java.awt.Desktop
import java.io.File
import kotlin.math.roundToInt

@Composable
fun ExportDialog(vm: EditorViewModel, onClose: () -> Unit) {
    val state by ExportManager.state.collectAsState()
    val p = vm.project
    var s by remember { mutableStateOf(ExportSettings()) }
    fun done() { ExportManager.reset(); onClose() }
    Box(Modifier.fillMaxSize().background(Ph.ink.copy(alpha = .86f)).tap(scaleTo = 1f) { if (state !is ExportState.Running) done() }, contentAlignment = Alignment.Center) {
        Column(Modifier.width(520.dp).tap(scaleTo = 1f) {}.clip(RoundedCornerShape(28.dp)).background(Ph.s2).padding(26.dp)) {
            when (val st = state) {
                is ExportState.Running -> {
                    val v by animateFloatAsState(st.progress, tween(300))
                    Txt("${(v * 100).roundToInt()}%", Type.display.copy(fontSize = 44.sp, lineHeight = 52.sp, fontFeatureSettings = "tnum"))
                    Spacer(Modifier.height(10.dp))
                    Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                        drawRoundRect(Ph.s4, cornerRadius = CornerRadius(size.height))
                        drawRoundRect(Ph.spectrumBrush, Offset.Zero, Size(size.width * v, size.height), CornerRadius(size.height))
                    }
                    Spacer(Modifier.height(14.dp))
                    val left = if (st.progress > .03f) ((System.currentTimeMillis() - st.startedAt) * (1 - st.progress) / st.progress).toLong() else null
                    Txt(if (left != null) "Осталось примерно ${formatTime(left + 500)}" else "Считаю время…", Type.body, color = Ph.text2)
                    Spacer(Modifier.height(20.dp))
                    GhostButton("Отменить экспорт", Modifier.fillMaxWidth(), height = 48.dp) { ExportManager.cancel() }
                }
                is ExportState.Done -> {
                    Txt("Готово", Type.display)
                    Spacer(Modifier.height(6.dp))
                    Txt(st.file.path, Type.body, color = Ph.text2)
                    Spacer(Modifier.height(20.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GhostButton("Смотреть", Modifier.weight(1f), "play", 48.dp) { runCatching { Desktop.getDesktop().open(st.file) } }
                        PrimaryButton("Показать в папке", Modifier.weight(1.3f), "folder", 48.dp) { runCatching { ProcessBuilder("explorer.exe", "/select,", st.file.path).start() } }
                    }
                    Spacer(Modifier.height(10.dp))
                    GhostButton("Вернуться к монтажу", Modifier.fillMaxWidth(), height = 48.dp) { done() }
                }
                is ExportState.Failed -> {
                    Txt("Не получилось", Type.display); Spacer(Modifier.height(8.dp)); Txt(st.message, Type.body, color = Ph.text2); Spacer(Modifier.height(20.dp))
                    PrimaryButton("Вернуться к настройкам", Modifier.fillMaxWidth(), height = 48.dp) { ExportManager.reset() }
                }
                ExportState.Idle -> {
                    Row(verticalAlignment = Alignment.CenterVertically) { Txt("Экспорт", Type.display, Modifier.weight(1f)); IconBtn("close", "Закрыть") { done() } }
                    Spacer(Modifier.height(14.dp))
                    @Composable fun part(t: String, c: @Composable () -> Unit) { Txt(t, Type.label, color = Ph.text2); Spacer(Modifier.height(6.dp)); c(); Spacer(Modifier.height(14.dp)) }
                    part("Разрешение") { Segmented(listOf(720 to "720p", 1080 to "1080p", 1440 to "2K", 2160 to "4K"), s.shortSide, Modifier.fillMaxWidth()) { s = s.copy(shortSide = it) } }
                    part("Кадров в секунду") { Segmented(listOf(24 to "24", 30 to "30", 60 to "60"), s.fps, Modifier.fillMaxWidth()) { s = s.copy(fps = it) } }
                    part("Качество") { Segmented(Quality.entries.map { it to it.label }, s.quality, Modifier.fillMaxWidth()) { s = s.copy(quality = it) } }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Txt("HEVC", Type.label); Txt("Файл меньше, но экспорт дольше", Type.small) }
                        Switch(s.hevc, { s = s.copy(hevc = it) }, colors = SwitchDefaults.colors(checkedTrackColor = Ph.light, checkedThumbColor = Ph.ink, uncheckedTrackColor = Ph.s3, uncheckedThumbColor = Ph.text2, uncheckedBorderColor = Color.Transparent))
                    }
                    Spacer(Modifier.height(18.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val mb = s.estimateBytes(p) / 1_000_000f
                        val (w, h) = p.canvas(s.shortSide)
                        Column(Modifier.weight(1f)) { Txt("≈ ${if (mb < 10) "%.1f".format(mb) else mb.roundToInt()} МБ", Type.title); Txt("$w×$h · ${formatTime(p.duration)}", Type.small) }
                        PrimaryButton("Сохранить видео", icon = "export") {
                            val dir = File(System.getProperty("user.home"), "Videos/Photon")
                            val f = Files.save("Сохранить видео", p.name.replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".mp4", dir) ?: return@PrimaryButton
                            vm.saveNow()
                            ExportManager.start(PhotonApp.instance, p, s, f)
                        }
                    }
                }
            }
        }
    }
}
