package com.photon.edit.ui.editor

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.GestureDetector
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.photon.edit.ui.*
import java.net.URLEncoder

private const val HOME = "https://www.pinterest.com/"

/** Картинка под точкой: сверху у Pinterest прозрачные накладки, поэтому смотрим всю стопку элементов. */
private fun pickScript(x: Float, y: Float) = """
(function(){
  var l = document.elementsFromPoint($x, $y), best = '';
  function src(i){ var s = i.currentSrc || i.src || ''; if (i.srcset) { var p = i.srcset.split(',').pop().trim().split(' ')[0]; if (p) s = p; } return s; }
  for (var k = 0; k < l.length && !best; k++) {
    var e = l[k], i = e.tagName === 'IMG' ? e : null;
    if (!i && k < 4) { var q = e.querySelectorAll ? e.querySelectorAll('img') : []; if (q.length === 1) i = q[0]; }
    if (i && i.getBoundingClientRect().width > 60) best = src(i);
  }
  return best;
})()"""

/** Pinterest внутри приложения: удержание картинки выбирает её для видео. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PinBrowser(onClose: () -> Unit, onPick: (String) -> Unit) {
    val fm = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<String?>(null) }
    var web by remember { mutableStateOf<WebView?>(null) }

    fun go() {
        fm.clearFocus()
        picked = null
        val q = query.trim()
        web?.loadUrl(if (q.isEmpty()) HOME else HOME + "search/pins/?q=" + URLEncoder.encode(q, "UTF-8"))
    }

    BackHandler { if (picked != null) picked = null else if (web?.canGoBack() == true) web?.goBack() else onClose() }
    DisposableEffect(Unit) { onDispose { web?.destroy(); web = null } }

    Column(Modifier.fillMaxSize().background(Ph.ink).pointerInput(Unit) { detectTapGestures { } }.safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn("close", "Закрыть", onClick = onClose)
            Row(Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(14.dp)).background(Ph.s2).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon("search", 18.dp, Ph.text3)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Txt("Поиск в Pinterest", Type.body, color = Ph.text3, lines = 1)
                    BasicTextField(query, { query = it }, Modifier.fillMaxWidth(), textStyle = Type.body, singleLine = true, cursorBrush = SolidColor(Ph.amber), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go() }))
                }
            }
            Spacer(Modifier.width(8.dp))
            TextAction("Найти") { go() }
            Spacer(Modifier.width(8.dp))
        }
        Box(Modifier.fillMaxWidth().height(3.dp)) { if (loading) LinearProgressIndicator(Modifier.fillMaxSize(), color = Ph.amber, trackColor = Ph.s2) }
        Box(Modifier.weight(1f)) {
            AndroidView({ c ->
                WebView(c).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    webViewClient = object : WebViewClient() {
                        // Только обычные страницы: ссылки вида intent:// и pinterest:// не открываем.
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.scheme != "https"
                        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) { loading = true; failed = false }
                        override fun onPageFinished(view: WebView, url: String?) { loading = false }
                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) { if (request.isForMainFrame) { failed = true; loading = false } }
                    }
                    val det = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
                        override fun onLongPress(e: MotionEvent) {
                            val d = resources.displayMetrics.density
                            evaluateJavascript(pickScript(e.x / d, e.y / d)) { r ->
                                val u = runCatching { org.json.JSONTokener(r).nextValue() as? String }.getOrNull().orEmpty()
                                if (u.startsWith("https://")) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); picked = u }
                            }
                        }
                    })
                    setOnTouchListener { _, e -> det.onTouchEvent(e); false }
                    setOnLongClickListener { true }
                    isHapticFeedbackEnabled = false
                    loadUrl(HOME)
                    web = this
                }
            }, Modifier.fillMaxSize())
            if (failed) Column(Modifier.fillMaxSize().background(Ph.ink), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Txt("Pinterest не открылся", Type.title)
                Spacer(Modifier.height(4.dp))
                Txt("Проверьте интернет", Type.body, color = Ph.text2)
                Spacer(Modifier.height(16.dp))
                PrimaryButton("Повторить", height = 46.dp) { failed = false; web?.reload() }
            }
            androidx.compose.animation.AnimatedVisibility(picked != null, Modifier.align(Alignment.BottomCenter), enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
                var last by remember { mutableStateOf("") }
                picked?.let { last = it }
                Row(Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(22.dp)).background(Ph.s2).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt("Картинка выбрана", Type.label, Modifier.weight(1f).padding(start = 6.dp))
                    GhostButton("Отмена", height = 44.dp) { picked = null }
                    Spacer(Modifier.width(8.dp))
                    PrimaryButton("На видео", height = 44.dp) { onPick(last) }
                }
            }
        }
        Txt("Войдите в Pinterest по почте и удерживайте нужную картинку", Type.small, Modifier.fillMaxWidth().padding(vertical = 8.dp), color = Ph.text2, align = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
