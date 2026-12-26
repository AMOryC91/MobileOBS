package com.mobileobs.media

import android.media.MediaCodecList
import javax.inject.Inject

class CodecProbe @Inject constructor() {
    fun encoders(): List<String> =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder }
            .flatMap { codec ->
                codec.supportedTypes
                    .filter { it.equals("video/avc", true) || it.equals("video/hevc", true) }
                    .map { type ->
                        val hw = if (codec.isHardwareAccelerated) "аппаратный" else "программный"
                        "$type: ${codec.name} ($hw)"
                    }
            }
}
