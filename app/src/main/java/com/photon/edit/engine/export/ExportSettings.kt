package com.photon.edit.engine.export

import com.photon.edit.model.Project

enum class Quality(val label: String, val factor: Float) { SMALL("Компактное", .6f), NORMAL("Обычное", 1f), HIGH("Высокое", 1.7f) }

data class ExportSettings(val shortSide: Int = 1080, val fps: Int = 30, val quality: Quality = Quality.NORMAL, val hevc: Boolean = false) {
    fun bitrate(p: Project): Int {
        val (w, h) = p.canvas(shortSide)
        val k = if (hevc) .062f else .105f
        return (w.toLong() * h * fps * k * quality.factor).toLong().coerceIn(1_000_000, 90_000_000).toInt()
    }

    fun estimateBytes(p: Project): Long = (bitrate(p) + 192_000L) / 8 * p.duration / 1000
}
