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

/** Есть ли на устройстве H.264-энкодер с таким размером и частотой. */
fun avcSupports(width: Int, height: Int, fps: Int): Boolean =
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { codec ->
        codec.isEncoder && codec.supportedTypes.any { it.equals("video/avc", true) } &&
            codec.getCapabilitiesForType("video/avc").videoCapabilities
                ?.areSizeAndRateSupported(width, height, fps.toDouble()) == true
    }
