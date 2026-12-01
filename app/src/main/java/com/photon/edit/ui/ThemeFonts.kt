package com.photon.edit.ui

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.photon.edit.R

@OptIn(ExperimentalTextApi::class)
private fun vf(res: Int, w: Int) = Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

val Onest = FontFamily(vf(R.font.onest, 400), vf(R.font.onest, 500), vf(R.font.onest, 600), vf(R.font.onest, 700))
val Unbounded = FontFamily(vf(R.font.unbounded, 400), vf(R.font.unbounded, 500), vf(R.font.unbounded, 600))
