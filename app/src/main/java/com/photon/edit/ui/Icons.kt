package com.photon.edit.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Единый набор контурных иконок: сетка 24, линия 1.75, скруглённые концы. */
object Ico {
    private val paths: Map<String, String> = mapOf(
        "back" to "M15 5l-7 7 7 7",
        "chevron" to "M9 6l6 6-6 6",
        "down" to "M6 9l6 6 6-6",
        "close" to "M6 6l12 12M18 6L6 18",
        "check" to "M5 12.5l4.5 4.5L19 7.5",
        "plus" to "M12 5v14M5 12h14",
        "minus" to "M5 12h14",
        "more" to "M5 12h.01M12 12h.01M19 12h.01",
        "undo" to "M9 14L4 9l5-5M4 9h10a6 6 0 0 1 0 12h-3",
        "redo" to "M15 14l5-5-5-5M20 9H10a6 6 0 0 0 0 12h3",
        "expand" to "M9 4H4v5M15 4h5v5M9 20H4v-5M15 20h5v-5",
        "export" to "M12 15V4M7.5 8.5L12 4l4.5 4.5M5 15v3a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-3",
        "share" to "M8.6 13.5l6.8 4M15.4 6.5l-6.8 4M18 8a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM6 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM18 22a3 3 0 1 0 0-6 3 3 0 0 0 0 6z",
        "split" to "M12 3v18M8 8L4 12l4 4M16 8l4 4-4 4",
        "cut" to "M6 9a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM6 21a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM20 4L8.1 15.9M14.5 14.5L20 20M8.1 8.1L12 12",
        "trash" to "M4 7h16M10 11v6M14 11v6M6 7l1 12a2 2 0 0 0 2 2h6a2 2 0 0 0 2-2l1-12M9 7V4h6v3",
        "copy" to "M10 8h9a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2h-9a2 2 0 0 1-2-2v-9a2 2 0 0 1 2-2zM4 16a2 2 0 0 1-1-1.7V5a2 2 0 0 1 2-2h9.300a2 2 0 0 1 1.700 1",
        "speed" to "M12 14l4-4M3.300 19a10 10 0 1 1 17.400 0",
        "volume" to "M11 5L6 9H3v6h3l5 4V5zM15.500 8.500a5 5 0 0 1 0 7M18.500 5.500a9 9 0 0 1 0 13",
        "mute" to "M11 5L6 9H3v6h3l5 4V5zM22 9l-6 6M16 9l6 6",
        "music" to "M9 18V5l12-2v13M6 21a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM18 19a3 3 0 1 0 0-6 3 3 0 0 0 0 6z",
        "mic" to "M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3zM19 10v2a7 7 0 0 1-14 0v-2M12 19v3",
        "text" to "M4 7V4h16v3M9 20h6M12 4v16",
        "sticker" to "M15.500 3H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2V8.500L15.500 3zM15 3v6h6M8 13h.01M16 13h.01M9.500 16.500c1.500 1.300 3.500 1.300 5 0",
        "overlay" to "M3 5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v2M7 9a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H9a2 2 0 0 1-2-2V9zM3 5v9a2 2 0 0 0 2 2",
        "effects" to "M12 3l1.900 5.600a2 2 0 0 0 1.300 1.300L21 12l-5.800 2.100a2 2 0 0 0-1.300 1.300L12 21l-1.900-5.600a2 2 0 0 0-1.300-1.300L3 12l5.800-2.100a2 2 0 0 0 1.300-1.300L12 3z",
        "sparkles" to "M10 4l1.600 4.400L16 10l-4.400 1.600L10 16l-1.600-4.400L4 10l4.400-1.600L10 4zM19 15v6M16 18h6M19 3v3M17.500 4.500h3",
        "filters" to "M12 14a5.500 5.500 0 1 0 0-11 5.500 5.500 0 0 0 0 11zM8 21a5.500 5.500 0 1 0 0-11 5.500 5.500 0 0 0 0 11zM16 21a5.500 5.500 0 1 0 0-11 5.500 5.500 0 0 0 0 11z",
        "adjust" to "M4 7h9M17 7h3M4 17h3M11 17h9M15 9.500a2.500 2.500 0 1 0 0-5 2.500 2.500 0 0 0 0 5zM9 19.500a2.500 2.500 0 1 0 0-5 2.500 2.500 0 0 0 0 5z",
        "ratio" to "M6 2v14a2 2 0 0 0 2 2h14M2 6h14a2 2 0 0 1 2 2v14",
        "background" to "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM3 11l8-8M3 18L18 3M7 21L21 7M14 21l7-7",
        "transform" to "M4 4h4v4H4zM16 4h4v4h-4zM4 16h4v4H4zM16 16h4v4h-4zM8 6h8M8 18h8M6 8v8M18 8v8",
        "rotate" to "M20 11a8 8 0 1 0-2.300 6.300M20 4v7h-7",
        "fliph" to "M12 3v18M8 7L3 17h5V7zM16 7l5 10h-5V7z",
        "flipv" to "M3 12h18M7 8L17 3v5H7zM7 16l10 5v-5H7z",
        "fit" to "M3 8V5a2 2 0 0 1 2-2h3M16 3h3a2 2 0 0 1 2 2v3M21 16v3a2 2 0 0 1-2 2h-3M8 21H5a2 2 0 0 1-2-2v-3M8 9h8v6H8z",
        "fill" to "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM8 12h8M13 9l3 3-3 3M11 9l-3 3 3 3",
        "replace" to "M4 9a8 8 0 0 1 14-3l2 2M20 4v4h-4M20 15a8 8 0 0 1-14 3l-2-2M4 20v-4h4",
        "freeze" to "M12 2v20M3.300 7l17.400 10M20.700 7L3.300 17M9 3.500l3 3 3-3M9 20.500l3-3 3 3",
        "anim" to "M4 12a8 8 0 0 1 8-8M12 20a8 8 0 0 0 8-8M15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0zM4 16v.01M6.500 19v.01M17.500 5v.01M20 8v.01",
        "opacity" to "M12 3s-6.500 6-6.500 11a6.500 6.500 0 0 0 13 0C18.500 9 12 3 12 3zM12 3v17.500M12 10l4 3.500M12 14.500l5 3.500",
        "edit" to "M12 20h9M16.500 3.500a2.100 2.100 0 0 1 3 3L7 19l-4 1 1-4L16.500 3.500z",
        "style" to "M4 20l5.500-14h1L16 20M6 15h8M19 9v6M16 12h6",
        "font" to "M3 18L7.500 6h1L13 18M4.500 14h7M18 18a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM21 12v6",
        "palette" to "M12 3a9 9 0 1 0 0 18c1.200 0 1.800-.9 1.500-1.900-.5-1.600.4-3.100 2-3.100H18a3 3 0 0 0 3-3c0-5.500-4-10-9-10zM7.500 12h.01M10 7.500h.01M15 8h.01",
        "alignl" to "M4 6h16M4 12h10M4 18h13",
        "alignc" to "M4 6h16M7 12h10M5.500 18h13",
        "alignr" to "M4 6h16M10 12h10M7 18h13",
        "up" to "M12 19V5M6 11l6-6 6 6",
        "fade" to "M3 19L12 6l9 13M3 19h18",
        "extract" to "M4 4h10v6M4 4v16h16v-6M9 15V9.500M16 11V4l5 1.500M13.500 13a2.500 2.500 0 1 0 0-.01",
        "folder" to "M3 6a2 2 0 0 1 2-2h4l2 3h8a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6z",
        "film" to "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM7.500 3v18M16.500 3v18M3 12h18M3 7.500h4.500M3 16.500h4.500M16.500 7.500H21M16.500 16.500H21",
        "image" to "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM9 11a2 2 0 1 0 0-4 2 2 0 0 0 0 4zM21 15l-4-4L6 21",
        "camera" to "M14.500 4h-5L7.500 7H4a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V9a2 2 0 0 0-2-2h-3.500l-2-3zM12 17a4 4 0 1 0 0-8 4 4 0 0 0 0 8z",
        "sun" to "M12 16a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM12 2v2M12 20v2M4.900 4.900l1.400 1.400M17.700 17.700l1.400 1.400M2 12h2M20 12h2M4.900 19.100l1.400-1.400M17.700 6.300l1.400-1.400",
        "contrast" to "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 3v18M12 8h5.500M12 12h9M12 16h7",
        "droplet" to "M12 3s-6.500 6-6.500 11a6.500 6.500 0 0 0 13 0C18.500 9 12 3 12 3z",
        "thermo" to "M14 14.500V5a2.500 2.500 0 0 0-5 0v9.500a4.500 4.500 0 1 0 5 0zM11.500 9v8",
        "highlights" to "M12 17a5 5 0 0 1 0-10v10zM16 7h5M16 12h5M16 17h5M6 4v.01M3 12h.01M6 20v.01",
        "moon" to "M20.500 14A8.500 8.500 0 0 1 10 3.500a8.500 8.500 0 1 0 10.500 10.500z",
        "cloud" to "M17 19H7.500a5.500 5.500 0 1 1 1.700-10.700A6 6 0 0 1 20.800 12 3.600 3.600 0 0 1 17 19z",
        "triangle" to "M12 4l9 16H3L12 4zM12 4v16",
        "vignette" to "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM12 17.500a5.500 5.500 0 1 0 0-11 5.500 5.500 0 0 0 0 11z",
        "grain" to "M5 5h.01M12 4h.01M19 6h.01M8 9h.01M15 10h.01M4 13h.01M11 14h.01M19 14h.01M7 18h.01M14 19h.01M20 20h.01",
        "wind" to "M3 9h11a3 3 0 1 0-3-3M3 14h15a3 3 0 1 1-3 3M3 19h6",
        "circle" to "M12 20a8 8 0 1 0 0-16 8 8 0 0 0 0 16z",
        "pointer" to "M5 4l14 7-6 2-2 6L5 4z",
        "bell" to "M6 9a6 6 0 0 1 12 0c0 6 2 7 2 7H4s2-1 2-7zM10 20a2 2 0 0 0 4 0",
        "zap" to "M13 2L4 14h7l-1 8 9-12h-7l1-8z",
        "trending" to "M3 17l6-6 4 4 8-8M15 7h6v6",
        "glitch" to "M3 6h10M17 6h4M3 10h4M10 10h11M3 14h13M19 14h2M3 18h7M14 18h7",
        "keyboard" to "M4 6h16a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2zM6 10h.01M10 10h.01M14 10h.01M18 10h.01M7 14h10",
        "transition" to "M4 5l8 7-8 7V5zM20 5l-8 7 8 7V5z",
        "layers" to "M12 3l9 5-9 5-9-5 9-5zM3 13l9 5 9-5",
        "front" to "M12 3l9 5-9 5-9-5 9-5zM3 16l9 5 9-5",
        "corner" to "M4 20v-8a8 8 0 0 1 8-8h8",
        "play" to "M8 5.500v13l10.500-6.500L8 5.500z",
        "pause" to "M8.500 5v14M15.500 5v14",
        "diamond" to "M12 4l7 8-7 8-7-8 7-8z",
        "diamondfill" to "M12 4l7 8-7 8-7-8 7-8z",
        "reverse" to "M11 6l-7 6 7 6V6zM20 6l-7 6 7 6V6z",
        "beat" to "M4 10v4M8 6v12M12 3v18M16 8v8M20 10v4",
        "mask" to "M12 17a5 5 0 1 0 0-10 5 5 0 0 0 0 10zM3 7V3h4M17 3h4v4M21 17v4h-4M7 21H3v-4",
        "wand" to "M5 20L15.500 9.500M14 4v3M12.500 5.500h3M20 9v3M18.500 10.500h3M19.500 3v2M18.500 4h2",
        "motion" to "M4 18C9 18 8 6 14 6M14 6l6 3.500-6 3.500V6zM4 18h.01",
        "shapes" to "M8 3l5 8H3l5-8zM17.500 21a3.500 3.500 0 1 0 0-7 3.500 3.500 0 0 0 0 7zM4 14h7v7H4z",
        "alert" to "M12 9v4M12 17h.01M10.300 4L2.500 18a2 2 0 0 0 1.700 3h15.600a2 2 0 0 0 1.700-3L13.700 4a2 2 0 0 0-3.400 0z",
        "stretch" to "M8 8l-4 4 4 4M16 8l4 4-4 4M4 12h16M12 4v4M12 16v4",
        "stretchv" to "M8 8l4-4 4 4M8 16l4 4 4-4M12 4v16M4 12h4M16 12h4",
        "mblur" to "M14.500 17a5 5 0 1 0 0-10 5 5 0 0 0 0 10zM2 8.500h5M4 12h3M2 15.500h5",
        "search" to "M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14zM20 20l-4-4",
        "pin" to "M12 15v6M8 3h8l-1 6 3 4v2H6v-2l3-4-1-6z",
        "skipback" to "M19 6l-9 6 9 6V6zM5 5v14",
        "skipnext" to "M5 6l9 6-9 6V6zM19 5v14",
        "link" to "M8 12h8M9 7H7a5 5 0 0 0 0 10h2M15 7h2a5 5 0 0 1 0 10h-2",
    )
    private val filled = setOf("play", "diamondfill")
    private val cache = HashMap<String, ImageVector>()

    fun get(name: String): ImageVector = cache.getOrPut(name) {
        val nodes = PathParser().parsePathString(paths[name] ?: paths["circle"]!!).toNodes()
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
            nodes,
            fill = if (name in filled) SolidColor(Color.White) else null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = if (name == "pause") 3.4f else if (name == "more" || name == "grain") 2.4f else 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
    }
}

@Composable
fun Icon(name: String, size: Dp = 22.dp, tint: Color = Ph.text, desc: String? = null, modifier: Modifier = Modifier) {
    Image(Ico.get(name), desc, modifier.size(size), colorFilter = ColorFilter.tint(tint))
}
