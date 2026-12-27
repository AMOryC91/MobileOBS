package com.mobileobs.media

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Environment
import android.provider.MediaStore
import com.mobileobs.domain.PauseClock
import java.nio.ByteBuffer

/** Локальный файл со своими паузами и таймером. */
internal class Mp4Output(private val context: Context, video: MediaFormat, audio: MediaFormat?) {
    private val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "OBS_${System.currentTimeMillis()}.mp4")
        put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
        put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/MobileOBS")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }) ?: error("Не удалось создать файл")
    private val file = context.contentResolver.openFileDescriptor(uri, "rw") ?: error("Не удалось открыть файл")
    private val muxer = MediaMuxer(file.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val videoTrack = muxer.addTrack(video)
    private val audioTrack = audio?.let { muxer.addTrack(it) } ?: -1
    private var clock: PauseClock? = null
    private var base = 0L
    private var paused = false
    private var needKey = false
    private var lastVideo = -1L
    private var lastAudio = -1L
    var seconds = 0L
        private set

    init { muxer.start() }

    fun pause(value: Boolean, now: Long) {
        val c = clock ?: return
        if (value == paused) return
        paused = value
        if (value) c.pause(now) else { c.resume(now); needKey = true }
    }

    fun write(isVideo: Boolean, data: ByteBuffer, info: MediaCodec.BufferInfo) {
        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        if (clock == null) {
            if (!isVideo || !key) return
            base = info.presentationTimeUs
            clock = PauseClock(base)
        }
        if (info.presentationTimeUs < base || (!isVideo && audioTrack < 0)) return
        var pts = clock?.map(info.presentationTimeUs) ?: return
        if (isVideo) {
            if (needKey && !key) return
            needKey = false
            pts = maxOf(pts, lastVideo + 1)
            lastVideo = pts
            seconds = pts / 1_000_000
        } else {
            pts = maxOf(pts, lastAudio + 1)
            lastAudio = pts
        }
        val meta = MediaCodec.BufferInfo().apply { set(info.offset, info.size, pts, info.flags) }
        muxer.writeSampleData(if (isVideo) videoTrack else audioTrack, data.duplicate(), meta)
    }

    /** true, если файл сохранён. */
    fun close(): Boolean {
        val saved = lastVideo >= 0 && runCatching { muxer.stop() }.isSuccess
        runCatching { muxer.release() }
        runCatching { file.close() }
        return runCatching {
            if (saved) context.contentResolver.update(
                uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null,
            ) else context.contentResolver.delete(uri, null, null)
            saved
        }.getOrDefault(false)
    }
}
