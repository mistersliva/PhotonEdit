package com.photon.edit.engine.export

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.photon.edit.MainActivity
import com.photon.edit.R
import com.photon.edit.model.Project
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.concurrent.thread

sealed interface ExportState {
    data object Idle : ExportState
    data class Running(val projectId: String, val progress: Float, val stage: String, val startedAt: Long) : ExportState
    data class Done(val projectId: String, val uri: Uri) : ExportState
    data class Failed(val projectId: String, val message: String) : ExportState
}

/** Экспорт переживает сворачивание приложения: работает под foreground-сервисом. */
object ExportManager {
    private val flow = MutableStateFlow<ExportState>(ExportState.Idle)
    val state: StateFlow<ExportState> = flow
    private var current: Exporter? = null

    fun start(ctx: Context, p: Project, s: ExportSettings) {
        if (flow.value is ExportState.Running) return
        val app = ctx.applicationContext
        val started = System.currentTimeMillis()
        val ex = Exporter(app, p, s)
        current = ex
        flow.value = ExportState.Running(p.id, 0f, "Готовлю", started)
        runCatching { ContextCompat.startForegroundService(app, Intent(app, ExportService::class.java)) }
        thread(name = "export") {
            flow.value = try {
                val uri = ex.run { v, stage -> flow.value = ExportState.Running(p.id, v, stage, started) }
                ExportState.Done(p.id, uri)
            } catch (e: InterruptedException) {
                ExportState.Idle
            } catch (e: Throwable) {
                Log.e("Photon", "export", e)
                ExportState.Failed(p.id, e.message?.takeIf { it.any { c -> c in 'а'..'я' } } ?: "Не удалось собрать видео. Попробуйте разрешение ниже.")
            }
            current = null
        }
    }

    fun cancel() { current?.cancelled = true }
    fun reset() { if (flow.value !is ExportState.Running) flow.value = ExportState.Idle }
}

class ExportService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("export", "Экспорт видео", NotificationManager.IMPORTANCE_LOW))
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        runCatching { ServiceCompat.startForeground(this, 1, note(0f, "Готовлю"), type) }
        thread(name = "export-note") {
            var last = -1
            while (true) {
                val s = ExportManager.state.value as? ExportState.Running ?: break
                val pc = (s.progress * 100).toInt()
                if (pc != last) { last = pc; runCatching { nm.notify(1, note(s.progress, s.stage)) } }
                Thread.sleep(400)
            }
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        ExportManager.cancel()
        stopSelf()
    }

    private fun note(p: Float, stage: String): Notification = NotificationCompat.Builder(this, "export")
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle("Экспорт видео")
        .setContentText(stage)
        .setProgress(100, (p * 100).toInt(), false)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE))
        .build()
}
