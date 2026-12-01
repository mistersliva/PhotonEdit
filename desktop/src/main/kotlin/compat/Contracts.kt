package androidx.activity.result.contract

import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import com.photon.edit.ui.Files

abstract class ActivityResultContract<I, O> { abstract fun open(input: I): O }

class ActivityResultContracts {
    class PickVisualMedia : ActivityResultContract<PickVisualMediaRequest, Uri?>() {
        sealed interface VisualMediaType
        object VideoOnly : VisualMediaType
        object ImageOnly : VisualMediaType
        object ImageAndVideo : VisualMediaType
        override fun open(input: PickVisualMediaRequest): Uri? =
            Files.pick(when (input.type) { VideoOnly -> Files.VIDEO; ImageOnly -> Files.IMAGE; else -> Files.VISUAL }, false).firstOrNull()
    }
    class OpenDocument : ActivityResultContract<Array<String>, Uri?>() {
        override fun open(input: Array<String>): Uri? = Files.pick(Files.AUDIO, false).firstOrNull()
    }
    class RequestPermission : ActivityResultContract<String, Boolean>() { override fun open(input: String) = true }
}
