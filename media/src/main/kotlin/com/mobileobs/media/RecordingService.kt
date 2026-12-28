package com.mobileobs.media

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.mobileobs.domain.VideoSettings

class RecordingService : Service() {
    private var recorder: ScreenRecorder? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> if (recorder == null) start(intent)
                else if (intent.getBooleanExtra("record", false)) recorder?.recordWanted = true
            RECORD -> recorder?.recordWanted = true
            PAUSE -> recorder?.let { it.paused = !it.paused }
            STOP -> recorder?.let { it.recordWanted = false; it.paused = false }
            STOP_STREAM -> Streamer.stop()
        }
        if (recorder == null) stopSelf()
        return START_NOT_STICKY
    }

    private fun start(intent: Intent) {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel("rec", "Запись экрана", NotificationManager.IMPORTANCE_LOW),
            )
            val stop = PendingIntent.getService(
                this, 0, command(this, STOP), PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = Notification.Builder(this, "rec")
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setContentTitle("Mobile OBS захватывает экран")
                .addAction(Notification.Action.Builder(null, "Stop Recording", stop).build())
                .addAction(Notification.Action.Builder(null, "Stop Streaming",
                    PendingIntent.getService(this, 1, command(this, STOP_STREAM), PendingIntent.FLAG_IMMUTABLE)).build())
                .build()
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (Build.VERSION.SDK_INT >= 30 &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            ) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (Build.VERSION.SDK_INT >= 30 &&
                checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            ) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            startForeground(1, notification, type)
            @Suppress("DEPRECATION")
            val data = intent.getParcelableExtra<Intent>("data") ?: error("Нет разрешения")
            val projection = getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(intent.getIntExtra("code", Activity.RESULT_CANCELED), data)
                ?: error("MediaProjection недоступен")
            val settings = VideoSettings(
                intent.getIntExtra("height", 720),
                intent.getIntExtra("fps", 30),
                intent.getIntExtra("bitrate", 4000),
            )
            recorder = ScreenRecorder(this, projection, settings) {
                Handler(Looper.getMainLooper()).post {
                    recorder = null
                    running.value = false
                    finishing.value = false
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }.also {
                it.recordWanted = intent.getBooleanExtra("record", true)
                it.audioKbps = intent.getIntExtra("audio", 128)
                it.keyframeSeconds = intent.getIntExtra("gop", 2)
                running.value = true
                it.start()
            }
        } catch (e: Exception) {
            Recorder.state.value = RecordingState(message = "Ошибка запуска: ${e.message}")
            Streamer.stop("Ошибка запуска: ${e.message}")
        }
    }

    override fun onDestroy() {
        recorder?.let {
            it.stopRequested = true
            it.join(4000)
        }
        super.onDestroy()
    }

    companion object {
        const val START = "start"
        const val PAUSE = "pause"
        const val STOP = "stop"
        const val RECORD = "record"
        const val STOP_STREAM = "stopStream"
        val running = kotlinx.coroutines.flow.MutableStateFlow(false)
        /** Захват закрывается: новый запуск пока невозможен. */
        val finishing = kotlinx.coroutines.flow.MutableStateFlow(false)

        fun command(context: Context, action: String): Intent =
            Intent(context, RecordingService::class.java).setAction(action)

        fun start(context: Context, code: Int, data: Intent, video: VideoSettings, record: Boolean, audio: Int, gop: Int) {
            context.startForegroundService(
                command(context, START).putExtra("code", code).putExtra("data", data)
                    .putExtra("height", video.height).putExtra("fps", video.fps)
                    .putExtra("bitrate", video.bitrateKbps).putExtra("record", record)
                    .putExtra("audio", audio).putExtra("gop", gop),
            )
        }
    }
}
