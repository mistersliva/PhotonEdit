package com.photon.edit.ui

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.photon.edit.R

/**
 * Идея оформления: белый луч раскладывается в спектр.
 * Поверхности нейтральные, чтобы единственным цветом на экране было видео.
 * Главные действия — «белый свет», типы дорожек — цвета спектра.
 */
object Ph {
    val ink = Color(0xFF0B0C0E)
    val s1 = Color(0xFF131518)
    val s2 = Color(0xFF1B1E22)
    val s3 = Color(0xFF262A2F)
    val s4 = Color(0xFF343940)
    val line = Color(0x14FFFFFF)
    val light = Color(0xFFF6F2EA)
    val text = Color(0xFFF1EEE8)
    val text2 = Color(0xFFA3A7AE)
    val text3 = Color(0xFF7C828A)
    val amber = Color(0xFFFFC257)
    val danger = Color(0xFFFF6B5E)

    val coral = Color(0xFFFF7A59)
    val teal = Color(0xFF3FCFB4)
    val blue = Color(0xFF6C9EFF)
    val violet = Color(0xFFB48CFF)
    val lime = Color(0xFFB6DB6A)

    val spectrum = listOf(coral, amber, lime, teal, blue, violet)
    val spectrumBrush = Brush.horizontalGradient(spectrum)
}

@OptIn(ExperimentalTextApi::class)
private fun vf(res: Int, w: Int) = Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

val Onest = FontFamily(vf(R.font.onest, 400), vf(R.font.onest, 500), vf(R.font.onest, 600), vf(R.font.onest, 700))
val Unbounded = FontFamily(vf(R.font.unbounded, 400), vf(R.font.unbounded, 500), vf(R.font.unbounded, 600))

object Type {
    val display = TextStyle(fontFamily = Unbounded, fontWeight = FontWeight(500), fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-.4).sp, color = Ph.text)
    val title = TextStyle(fontFamily = Onest, fontWeight = FontWeight(600), fontSize = 17.sp, lineHeight = 22.sp, color = Ph.text)
    val body = TextStyle(fontFamily = Onest, fontWeight = FontWeight(400), fontSize = 15.sp, lineHeight = 21.sp, color = Ph.text)
    val label = TextStyle(fontFamily = Onest, fontWeight = FontWeight(500), fontSize = 13.sp, lineHeight = 17.sp, color = Ph.text)
    val small = TextStyle(fontFamily = Onest, fontWeight = FontWeight(500), fontSize = 11.sp, lineHeight = 14.sp, color = Ph.text2)
    val time = TextStyle(fontFamily = Onest, fontWeight = FontWeight(600), fontSize = 13.sp, fontFeatureSettings = "tnum", color = Ph.text)
}

@Composable
fun PhotonTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Ph.light, onPrimary = Ph.ink, background = Ph.ink, surface = Ph.s1, onSurface = Ph.text,
            surfaceContainer = Ph.s2, surfaceContainerHigh = Ph.s2, secondary = Ph.amber, error = Ph.danger,
        ),
    ) {
        CompositionLocalProvider(
            LocalContentColor provides Ph.text,
            LocalTextSelectionColors provides TextSelectionColors(Ph.amber, Ph.amber.copy(alpha = .35f)),
            content = content,
        )
    }
}
