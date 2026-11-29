package com.photon.edit

import android.app.Application
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import com.photon.edit.data.ProjectStore
import com.photon.edit.data.Thumbnails
import com.photon.edit.data.Waveforms
import com.photon.edit.engine.gl.TextRenderer
import com.photon.edit.ui.Ph
import com.photon.edit.ui.PhotonTheme
import com.photon.edit.ui.editor.EditorScreen
import com.photon.edit.ui.home.HomeScreen

class PhotonApp : Application() {
    val store by lazy { ProjectStore(this) }
    val thumbs by lazy { Thumbnails(this) }
    val waves by lazy { Waveforms(this) }
    val text by lazy { TextRenderer(this) }
}

class MainActivity : ComponentActivity() {
    private var shared by mutableStateOf<List<Uri>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) readShare(intent)
        setContent {
            PhotonTheme {
                var open by rememberSaveable { mutableStateOf<String?>(null) }
                Box(Modifier.fillMaxSize().background(Ph.ink)) {
                    AnimatedContent(
                        open, label = "nav",
                        transitionSpec = { (fadeIn(tween(220)) + scaleIn(tween(260), .97f)) togetherWith fadeOut(tween(140)) },
                    ) { id ->
                        if (id == null) HomeScreen(shared, { shared = emptyList() }) { open = it }
                        else EditorScreen(id) { open = null }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readShare(intent)
    }

    private fun readShare(i: Intent?) {
        shared = when (i?.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> return
        }
    }
}
