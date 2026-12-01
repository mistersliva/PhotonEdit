package androidx.compose.ui.text.font

import com.photon.edit.R

/** Шрифт из ресурсов с осями вариативности, как Font(resId) в Android. */
fun Font(resId: Int, weight: FontWeight = FontWeight.Normal, style: FontStyle = FontStyle.Normal, variationSettings: FontVariation.Settings = FontVariation.Settings()): Font =
    androidx.compose.ui.text.platform.Font("photon-$resId-${weight.weight}", R.fontData(resId), weight, style, variationSettings)
