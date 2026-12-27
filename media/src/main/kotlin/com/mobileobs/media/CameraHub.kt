package com.mobileobs.media

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.*
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow

/** Одна камера, кадры идут сразу во все композиторы (предпросмотр и запись). */
object CameraHub {
    val status = MutableStateFlow("")
    @Volatile var openId: String? = null
        private set
    private val handler = Handler(HandlerThread("camera").apply { start() }.looper)
    private val surfaces = linkedSetOf<Surface>()
    @Volatile private var wanted: String? = null
    private var context: Context? = null
    private var device: CameraDevice? = null
    private var generation = 0
    private val retry = Runnable { restart() }

    /** Список камер: id и подпись. */
    fun cameras(context: Context): List<Pair<String, String>> = runCatching {
        val manager = context.getSystemService(CameraManager::class.java)
        manager.cameraIdList.map { id ->
            val facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            id to when (facing) {
                CameraCharacteristics.LENS_FACING_FRONT -> "Передняя $id"
                CameraCharacteristics.LENS_FACING_BACK -> "Задняя $id"
                else -> "Внешняя $id"
            }
        }
    }.getOrDefault(emptyList())

    /** Разрешения (до 1080p) и FPS, которые заявляет камера. */
    fun modes(context: Context, id: String): Pair<List<android.util.Size>, List<Int>> = runCatching {
        val info = context.getSystemService(CameraManager::class.java).getCameraCharacteristics(id)
        val sizes = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
            .getOutputSizes(android.graphics.SurfaceTexture::class.java)
            .filter { it.width <= 1920 && it.height <= 1080 }.sortedByDescending { it.width * it.height }
        val rates = info.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)!!
            .map { it.upper }.distinct().sorted()
        sizes to rates
    }.getOrDefault(emptyList<android.util.Size>() to emptyList())

    fun refresh() { handler.post { restart() } }

    @Volatile private var fps = 0

    fun want(c: Context, id: String?, rate: Int) {
        if (id == wanted && rate == fps) return
        wanted = id
        fps = rate
        handler.post { context = c.applicationContext; restart() }
    }

    fun add(surface: Surface) { handler.post { if (surfaces.add(surface)) restart() } }

    /** Ждёт закрытия камеры, чтобы Surface можно было освободить. */
    fun remove(surface: Surface) {
        val done = CountDownLatch(1)
        handler.post { if (surfaces.remove(surface)) restart(); done.countDown() }
        done.await(1, TimeUnit.SECONDS)
    }

    private fun close() {
        generation++
        openId = null
        device?.close()
        device = null
    }

    private fun fail(gen: Int, message: String) {
        if (gen != generation) return
        close()
        status.value = message
        handler.postDelayed(retry, 3000)
    }

    @SuppressLint("MissingPermission")
    private fun restart() {
        handler.removeCallbacks(retry)
        close()
        status.value = ""
        val c = context ?: return
        val id = wanted ?: return
        if (surfaces.isEmpty()) return
        val gen = generation
        if (c.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return fail(gen, "Нет разрешения на камеру")
        }
        runCatching {
            c.getSystemService(CameraManager::class.java).openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (gen != generation) return camera.close()
                    device = camera
                    runCatching { start(camera, id, gen) }.onFailure { fail(gen, "Камера: ${it.message}") }
                }
                override fun onDisconnected(camera: CameraDevice) { camera.close(); fail(gen, "Камера отключена") }
                override fun onError(camera: CameraDevice, error: Int) { camera.close(); fail(gen, "Ошибка камеры $error") }
            }, handler)
        }.onFailure { fail(gen, "Камера недоступна: ${it.message}") }
    }

    @Suppress("DEPRECATION")
    private fun start(camera: CameraDevice, id: String, gen: Int) {
        val targets = surfaces.toList()
        camera.createCaptureSession(targets, object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (gen != generation) return
                runCatching {
                    val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
                    targets.forEach { request.addTarget(it) }
                    context?.getSystemService(CameraManager::class.java)?.getCameraCharacteristics(id)
                        ?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                        ?.filter { it.upper == fps }?.maxByOrNull { it.lower }
                        ?.let { request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
                    session.setRepeatingRequest(request.build(), null, handler)
                    openId = id
                }.onFailure { fail(gen, "Камера: ${it.message}") }
            }
            override fun onConfigureFailed(session: CameraCaptureSession) =
                fail(gen, "Конфигурация камеры не поддерживается")
        }, handler)
    }
}
