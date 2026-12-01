package androidx.activity.compose

import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

class Launcher<I>(private val f: (I) -> Unit) { fun launch(i: I) = f(i) }

@Composable
fun <I, O> rememberLauncherForActivityResult(c: ActivityResultContract<I, O>, onResult: (O) -> Unit): Launcher<I> {
    val cb by rememberUpdatedState(onResult)
    return remember { Launcher { i -> cb(c.open(i)) } }
}
