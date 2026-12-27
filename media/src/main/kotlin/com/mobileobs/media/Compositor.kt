package com.mobileobs.media

import android.content.Context
import android.graphics.*
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.view.Display
import com.mobileobs.domain.cameraBox
import android.net.Uri
import android.opengl.*
import android.opengl.Matrix
import android.view.Surface
import com.mobileobs.domain.Layer
import com.mobileobs.domain.LayerType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.flow.MutableStateFlow

class LastFrame(val pixels: ByteBuffer, val width: Int, val height: Int)

object SceneBus {
    val frameSize = MutableStateFlow(1280 to 720)
    val screenSize = MutableStateFlow(0 to 0)
    /** false, когда захваченное приложение не видно: держим последний кадр. */
    val captureVisible = MutableStateFlow(true)
    @Volatile var previewShown = false
    @Volatile var lastFrame: LastFrame? = null
    val gateOpen = MutableStateFlow(true)
    val layers = MutableStateFlow<List<Layer>>(emptyList())
    /** Размеры исходных картинок слоёв: нужны редактору для рамки выделения. */
    val sizes = MutableStateFlow<Map<Long, Pair<Int, Int>>>(emptyMap())
}

private const val OES = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
private const val VERTEX = "attribute vec2 p; attribute vec2 t; uniform mat4 m; varying vec2 v; attribute vec2 q; varying vec2 l;" +
    "void main(){ l=q; gl_Position=vec4(p,0.,1.); v=(m*vec4(t,0.,1.)).xy; }"

/** Все методы вызываются из одного потока (потока записи). */
internal class Compositor(private val context: Context, target: Surface, private val w: Int, private val h: Int,
    private val preview: Boolean = false) {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val eglContext: EGLContext
    private val window: EGLSurface
    private val textures = mutableMapOf<String, Triple<Int, Int, Int>>()
    private val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val screenMatrix = FloatArray(16)

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "EGL недоступен" }
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        EGL14.eglChooseConfig(display, intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, 0x3142 /* RECORDABLE */, 1, EGL14.EGL_NONE,
        ), 0, configs, 0, 1, count, 0)
        val config = configs[0] ?: error("Нет EGL-конфигурации")
        eglContext = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        window = EGL14.eglCreateWindowSurface(display, config, target, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, window, window, eglContext)) { "EGL: нет контекста" }
    }

    private val screenProgram = program(
        "#extension GL_OES_EGL_image_external : require\nprecision mediump float;" +
            "uniform samplerExternalOES s; uniform float a; varying vec2 v;" +
            "void main(){ gl_FragColor=texture2D(s,v)*a; }",
    )
    private val imageProgram = program(
        "precision mediump float; uniform sampler2D s; uniform float a,key,tol,soft; varying vec2 v;" +
            "void main(){ vec4 c=texture2D(s,v);" +
            "if(key>.5) c*=smoothstep(tol,tol+soft+.001,distance(c.rgb/max(c.a,.001),vec3(0.,1.,0.)));" +
            "gl_FragColor=c*a; }",
    )
    private val screenId = texture(OES)
    private val surfaceTexture = SurfaceTexture(screenId).apply { setDefaultBufferSize(w, h) }
    val screen = Surface(surfaceTexture)
    @Volatile private var hasFrame = false
    private var snappedAt = 0L
    private var uploaded: LastFrame? = null
    private val lastId by lazy { texture(GLES20.GL_TEXTURE_2D) }
    private val flip = FloatArray(16).also { Matrix.setIdentityM(it, 0); it[5] = -1f; it[13] = 1f }

    init { surfaceTexture.setOnFrameAvailableListener { hasFrame = true } }

    private val gate = AppGate(context)
    private var checkedAt = 0L
    private var heldFor = ""
    private var hasHeld = false
    private val heldId by lazy {
        texture(GLES20.GL_TEXTURE_2D).also {
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        }
    }
    private val heldBuffer by lazy {
        val ids = IntArray(1)
        GLES20.glGenFramebuffers(1, ids, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ids[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D, heldId, 0)
        ids[0]
    }
    private val full = Layer(sceneId = 0, type = LayerType.SCREEN, name = "")

    /** Пока открыто выбранное приложение, копируем кадр; иначе остаётся прошлая копия. */
    private fun hold(target: String) {
        if (target != heldFor) { heldFor = target; hasHeld = false }
        if (System.nanoTime() - checkedAt > 100_000_000) {
            checkedAt = System.nanoTime()
            SceneBus.gateOpen.value = gate.open(target)
        }
        if (!SceneBus.gateOpen.value || !hasFrame) return
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, heldBuffer)
        quad(full, screenProgram, OES, screenId, screenMatrix, 0, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        hasHeld = true
    }

    /** Копия кадра захвата для предпросмотра, пока сам редактор не на экране. */
    private fun snapshot(gated: Boolean) {
        if (!hasFrame || SceneBus.previewShown || System.nanoTime() - snappedAt < 500_000_000) return
        snappedAt = System.nanoTime()
        if (gated) quad(full, imageProgram, GLES20.GL_TEXTURE_2D, heldId, flip, 0, 0)
        else quad(full, screenProgram, OES, screenId, screenMatrix, 0, 0)
        val pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
        SceneBus.lastFrame = LastFrame(pixels, w, h)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
    }

    private fun drawLastFrame(layer: Layer, frame: LastFrame, source: Pair<Int, Int>) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lastId)
        if (frame !== uploaded) {
            frame.pixels.position(0)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, frame.width, frame.height, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, frame.pixels)
            uploaded = frame
        }
        quad(layer, imageProgram, GLES20.GL_TEXTURE_2D, lastId, flip, source.first, source.second)
    }
    private val cameraProgram = program(
        "#extension GL_OES_EGL_image_external : require\nprecision mediump float;" +
            "uniform samplerExternalOES s; uniform float a,r,b; uniform vec2 size; uniform vec3 bc; varying vec2 v,l;" +
            "void main(){ vec2 h=size*.5; float d=length(max(abs((l-.5)*size)-(h-r),0.))-r;" +
            "float mask=1.-smoothstep(-1.,1.,d); vec3 c=texture2D(s,v).rgb; if(b>0.&&d>-b) c=bc;" +
            "gl_FragColor=vec4(c,1.)*a*mask; }",
    )
    private val cameraId = texture(OES)
    @Volatile private var frameFrom: String? = null
    private val cameraTexture = SurfaceTexture(cameraId).apply {
        setDefaultBufferSize(1280, 720)
        setOnFrameAvailableListener { frameFrom = CameraHub.openId }
    }
    private val camera = Surface(cameraTexture)
    private val cameraMatrix = FloatArray(16)
    private val manager = context.getSystemService(CameraManager::class.java)
    private var cameraSize = 720 to 1280
    private var cameraSizeFor = ""

    /** Скрытый предпросмотр отпускает камеру. */
    fun cameraActive(on: Boolean) {
        if (on == attached) return
        attached = on
        if (on) CameraHub.add(camera) else CameraHub.remove(camera)
    }
    private var attached = false

    private fun orientedSize(id: String): Pair<Int, Int> {
        val rotation = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).rotation
        if (id + rotation != cameraSizeFor) {
            cameraSizeFor = id + rotation
            val sensor = runCatching {
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.SENSOR_ORIENTATION)
            }.getOrNull() ?: 90
            cameraSize = if ((sensor + rotation * 90) % 180 != 0) 720 to 1280 else 1280 to 720
        }
        return cameraSize
    }

    private val placeholder by lazy {
        val image = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 64f; color = Color.WHITE; textAlign = Paint.Align.CENTER }
        Canvas(image).apply { drawColor(0xFF2E4A62.toInt()); drawText("ЭКРАН", 320f, 200f, paint) }
        texture(GLES20.GL_TEXTURE_2D).also { GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, image, 0); image.recycle() }
    }

    private fun program(fragment: String): Int {
        val id = GLES20.glCreateProgram()
        listOf(GLES20.GL_VERTEX_SHADER to VERTEX, GLES20.GL_FRAGMENT_SHADER to fragment).forEach { (type, code) ->
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, code)
            GLES20.glCompileShader(shader)
            GLES20.glAttachShader(id, shader)
            GLES20.glDeleteShader(shader)
        }
        GLES20.glLinkProgram(id)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "Ошибка шейдера: ${GLES20.glGetProgramInfoLog(id)}" }
        return id
    }

    private fun texture(target: Int): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(target, ids[0])
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    private fun bitmap(layer: Layer): Bitmap? = runCatching {
        when (layer.type) {
            LayerType.COLOR -> Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(layer.color) }
            LayerType.IMAGE -> ImageDecoder.decodeBitmap(
                ImageDecoder.createSource(context.contentResolver, Uri.parse(layer.content)),
            ) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val side = maxOf(info.size.width, info.size.height)
                decoder.setTargetSampleSize(maxOf(1, side / 1280))
            }
            LayerType.SCREEN, LayerType.CAMERA, LayerType.TEXT, LayerType.BANNER -> null
        }
    }.getOrNull()

    private var screenSize = w to h
    private val gifs = mutableMapOf<String, Pair<Int, Anim>?>()

    private val videos = mutableMapOf<String, Video?>()
    private val videoProgram by lazy {
        program(
            "#extension GL_OES_EGL_image_external : require\nprecision mediump float;" +
                "uniform samplerExternalOES s; uniform float a,key,tol,soft; varying vec2 v;" +
                "void main(){ vec4 c=texture2D(s,v);" +
                "if(key>.5) c*=smoothstep(tol,tol+soft+.001,distance(c.rgb,vec3(0.,1.,0.)));" +
                "gl_FragColor=c*a; }",
        )
    }

    private fun report(layer: Layer, width: Int, height: Int) {
        if (preview && SceneBus.sizes.value[layer.id] != (width to height)) {
            SceneBus.sizes.value += layer.id to (width to height)
        }
    }

    private fun banner(layer: Layer) {
        val key = "${layer.id}|${layer.content}"
        val isVideo = key in videos ||
            context.contentResolver.getType(Uri.parse(layer.content))?.startsWith("video/") == true
        if (isVideo) {
            if (key !in videos) {
                val id = texture(OES)
                videos[key] = runCatching { Video(context, layer.content, id) }
                    .onFailure { GLES20.glDeleteTextures(1, intArrayOf(id), 0) }.getOrNull()
            }
            val video = videos[key] ?: return report(layer, 0, 0)
            report(layer, video.width, video.height)
            video.update(layer)
            if (layer.visible) {
                quad(layer, videoProgram, OES, video.textureId, video.matrix, video.width, video.height)
            }
            return
        }
        if (key !in gifs) gifs[key] = Anim.load(context, layer.content)?.let { texture(GLES20.GL_TEXTURE_2D) to it }
        val (id, anim) = gifs[key] ?: return report(layer, 0, 0)
        val bitmap = anim.bitmap
        report(layer, bitmap.width, bitmap.height)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        if (anim.advance(layer)) GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        if (layer.visible) {
            quad(layer, imageProgram, GLES20.GL_TEXTURE_2D, id, identity, bitmap.width, bitmap.height)
        }
    }

    fun draw() {
        if (preview) SceneBus.frameSize.value = w to h
        val source = SceneBus.screenSize.value.takeIf { it.first > 0 } ?: (w to h)
        if (source != screenSize) {
            screenSize = source
            if (!preview) surfaceTexture.setDefaultBufferSize(source.first, source.second)
        }
        val live = SceneBus.captureVisible.value
        if (live) {
            surfaceTexture.updateTexImage()
            surfaceTexture.getTransformMatrix(screenMatrix)
        }
        GLES20.glViewport(0, 0, w, h)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        val app = SceneBus.layers.value.find { it.type == LayerType.SCREEN }?.content.orEmpty()
        val gated = !preview && app.isNotEmpty()
        if (gated) hold(app)
        if (!preview && live && (!gated || hasHeld)) snapshot(gated)
        var layers = SceneBus.layers.value.sortedBy { it.order }
        if (layers.none { it.type == LayerType.SCREEN }) {
            layers = listOf(Layer(sceneId = 0, type = LayerType.SCREEN, name = "")) + layers
        }
        val used = mutableSetOf<String>()
        cameraActive(true)
        cameraTexture.updateTexImage()
        cameraTexture.getTransformMatrix(cameraMatrix)
        val activeCamera = layers.lastOrNull { it.type == LayerType.CAMERA && it.visible }
        CameraHub.want(context, activeCamera?.content, activeCamera?.fps ?: 0)
        for (layer in layers) {
            if (layer.type == LayerType.SCREEN) {
                if (preview && SceneBus.sizes.value[layer.id] != source) SceneBus.sizes.value += layer.id to source
                if (!layer.visible) continue
                val frame = SceneBus.lastFrame
                if (preview && frame != null) drawLastFrame(layer, frame, source)
                else if (preview) quad(layer, imageProgram, GLES20.GL_TEXTURE_2D, placeholder, identity, source.first, source.second)
                else if (gated) {
                    if (hasHeld) quad(layer, imageProgram, GLES20.GL_TEXTURE_2D, heldId, flip, source.first, source.second)
                } else quad(layer, screenProgram, OES, screenId, screenMatrix, source.first, source.second)
                continue
            }
            if (layer.type == LayerType.CAMERA) {
                val (sw, sh) = orientedSize(layer.content)
                if (preview && SceneBus.sizes.value[layer.id] != (sw to sh)) SceneBus.sizes.value += layer.id to (sw to sh)
                if (layer.visible && CameraHub.openId == layer.content && frameFrom == layer.content) {
                    quad(layer, cameraProgram, OES, cameraId, cameraMatrix, sw, sh)
                }
                continue
            }
            if (layer.type == LayerType.BANNER) { banner(layer); continue }
            val boxW = (layer.w * w).toInt()
            val boxH = (layer.h * h).toInt()
            val key = if (layer.type != LayerType.TEXT) "${layer.type}|${layer.color}|${layer.content}"
            else "$boxW|$boxH|" + layer.copy(id = 0, name = "", x = 0f, y = 0f, rotation = 0f, alpha = 1f, order = 0)
            used.add(key)
            val cached = textures.getOrPut(key) {
                val image = if (layer.type == LayerType.TEXT) textBitmap(layer, boxW, boxH, h) else bitmap(layer)
                if (image == null) Triple(0, 0, 0) else {
                    val id = texture(GLES20.GL_TEXTURE_2D)
                    GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, image, 0)
                    Triple(id, image.width, image.height).also { image.recycle() }
                }
            }
            val (id, bw, bh) = cached
            if (preview && SceneBus.sizes.value[layer.id] != (bw to bh)) SceneBus.sizes.value += layer.id to (bw to bh)
            if (layer.visible && id != 0) quad(layer, imageProgram, GLES20.GL_TEXTURE_2D, id, identity, bw, bh)
        }
        val banners = layers.filter { it.type == LayerType.BANNER }.map { "${it.id}|${it.content}" }
        (gifs.keys - banners.toSet()).toList().forEach { key ->
            gifs.remove(key)?.let { GLES20.glDeleteTextures(1, intArrayOf(it.first), 0) }
        }
        (videos.keys - banners.toSet()).toList().forEach { key ->
            videos.remove(key)?.let { it.release(); GLES20.glDeleteTextures(1, intArrayOf(it.textureId), 0) }
        }
        (textures.keys - used).forEach { key ->
            textures.remove(key)?.let { GLES20.glDeleteTextures(1, intArrayOf(it.first), 0) }
        }
        EGLExt.eglPresentationTimeANDROID(display, window, System.nanoTime())
        EGL14.eglSwapBuffers(display, window)
    }

    private fun quad(layer: Layer, program: Int, target: Int, id: Int, matrix: FloatArray, bw: Int, bh: Int) {
        var width = layer.w * w
        var height = layer.h * h
        val media = layer.type == LayerType.IMAGE || layer.type == LayerType.SCREEN || layer.type == LayerType.BANNER
        val srcW = bw * (1 - layer.cropL - layer.cropR)
        val srcH = bh * (1 - layer.cropT - layer.cropB)
        if (media && layer.scale == 0 && bw > 0) { // вписываем с сохранением пропорций
            val scale = minOf(width / srcW, height / srcH)
            width = srcW * scale
            height = srcH * scale
        }
        val isCamera = layer.type == LayerType.CAMERA
        if (isCamera) cameraBox(layer.shape, layer.fill, width, height, bw, bh).let { width = it.first; height = it.second }
        val cx = layer.x * w + layer.w * w / 2
        val cy = layer.y * h + layer.h * h / 2
        val angle = Math.toRadians(layer.rotation.toDouble())
        val c = cos(angle).toFloat()
        val s = sin(angle).toFloat()
        val points = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        for (i in 0 until 8 step 2) {
            val dx = points[i] * width / 2
            val dy = points[i + 1] * height / 2
            points[i] = (cx + dx * c - dy * s) / w * 2 - 1
            points[i + 1] = 1 - (cy + dx * s + dy * c) / h * 2
        }
        // Экран приходит из SurfaceTexture, а у Bitmap первая строка сверху
        val uv = if (target == OES) floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f)
        else floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
        val corners = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
        if (isCamera) {
            // Обрезка по центру без искажения, затем зеркало и поворот
            val scale = maxOf(width / bw, height / bh)
            val mirror = if (preview) layer.mirrorPreview else layer.mirrorRecord
            for (i in 0 until 8 step 2) {
                var u = (corners[i] - .5f) * width / (bw * scale)
                var v = (.5f - corners[i + 1]) * height / (bh * scale)
                if (mirror) u = -u
                repeat(layer.turn) { val old = u; u = v; v = -old }
                uv[i] = u + .5f
                uv[i + 1] = v + .5f
            }
        }
        if (media && bw > 0) { // обрезка, Fill и сдвиг внутри рамки
            var kx = 1f
            var ky = 1f
            if (layer.scale == 1) {
                val k = maxOf(width / srcW, height / srcH)
                kx = width / (srcW * k)
                ky = height / (srcH * k)
            }
            val oes = target == OES
            for (i in 0 until 8 step 2) {
                val u = .5f + (uv[i] - .5f) * kx + layer.panX * (1 - kx) / 2
                val top = if (oes) 1 - uv[i + 1] else uv[i + 1]
                val t = .5f + (top - .5f) * ky + layer.panY * (1 - ky) / 2
                uv[i] = layer.cropL + u * (1 - layer.cropL - layer.cropR)
                val y = layer.cropT + t * (1 - layer.cropT - layer.cropB)
                uv[i + 1] = if (oes) 1 - y else y
            }
        }
        GLES20.glUseProgram(program)
        GLES20.glBindTexture(target, id)
        (listOf("p" to points, "t" to uv) + if (isCamera) listOf("q" to corners) else emptyList()).forEach { (name, data) ->
            val buffer = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
            buffer.put(data).position(0)
            val at = GLES20.glGetAttribLocation(program, name)
            GLES20.glEnableVertexAttribArray(at)
            GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, buffer)
        }
        fun uniform(name: String, value: Float) =
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, name), value)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "m"), 1, false, matrix, 0)
        uniform("a", layer.alpha)
        if (isCamera) {
            val side = minOf(width, height)
            uniform("r", when (layer.shape) { 1 -> layer.radius * side; 3 -> side / 2; else -> 0f })
            uniform("b", layer.border * side)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "size"), width, height)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(program, "bc"), Color.red(layer.color) / 255f,
                Color.green(layer.color) / 255f, Color.blue(layer.color) / 255f)
        }
        uniform("key", if (layer.chroma) 1f else 0f)
        uniform("tol", layer.tolerance)
        uniform("soft", layer.smooth)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    fun release() {
        videos.values.forEach { it?.release() }
        cameraActive(false)
        camera.release()
        cameraTexture.release()
        screen.release()
        surfaceTexture.release()
        // Уничтожение контекста освобождает текстуры и программы
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, window)
        EGL14.eglDestroyContext(display, eglContext)
        EGL14.eglTerminate(display)
    }
}
