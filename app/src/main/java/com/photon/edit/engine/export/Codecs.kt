package com.photon.edit.engine.export

import android.media.MediaCodecList
import android.media.MediaFormat

object Codecs {
    val hevc by lazy {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { c -> c.isEncoder && c.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, true) } }
    }
}
