package com.mobileobs.media

import android.content.Context
import android.graphics.*
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.view.Display
import com.mobileobs.domain.cameraBox
import com.mobileobs.domain.Backdrop
import com.mobileobs.domain.OutputSettings
import com.mobileobs.domain.contentSize
import com.mobileobs.domain.coverVisible
import com.mobileobs.domain.fadeStep
import com.mobileobs.domain.fitBox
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

/** Защита от попадания панели в кадр. rects: доли экрана (лево, верх, право, низ). */
class PanelMask(val freeze: Boolean, val rects: List<FloatArray> = emptyList())

object SceneBus {
    val panelMask = MutableStateFlow<PanelMask?>(null)
    /** Последняя маска, с которой композитор уже отдал кадр. */
    @Volatile var panelMaskSeen: PanelMask? = null
    /** null: по слою сцены, "": весь экран, иначе пакет приложения. */
    @Volatile var captureApp: String? = null
    val frameSize = MutableStateFlow(1280 to 720)
    val screenSize = MutableStateFlow(0 to 0)
    /** false, когда захваченное приложение не видно: держим последний кадр. */
    val captureVisible = MutableStateFlow(true)
    @Volatile var previewShown = false
    @Volatile var lastFrame: LastFrame? = null
    val gateOpen = MutableStateFlow(true)
    /** Оформление выхода: фон, масштаб и положение меняются на лету. */
    val output = MutableStateFlow(OutputSettings())
    /** Захват без композитора, как в 0.2.0. Действует со следующего запуска захвата. */
    val directCapture = MutableStateFlow(false)
    val captureInfo = MutableStateFlow("")
    /** Приватность: размывается кадр, уходящий в запись и эфир. */
    val privacy = MutableStateFlow(false)
    /** true, пока идёт прямой захват без композитора: сцены и приватность недоступны. */
    val directSession = MutableStateFlow(false)
    val layers = MutableStateFlow<List<Layer>>(emptyList())
    /** Размеры исходных картинок слоёв: нужны редактору для рамки выделения. */
    val sizes = MutableStateFlow<Map<Long, Pair<Int, Int>>>(emptyMap())
}

private const val OES = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
private const val VERTEX = "attribute vec2 p; attribute vec2 t; uniform mat4 m; varying vec2 v; attribute vec2 q; varying vec2 l;" +
    "void main(){ l=q; gl_Position=vec4(p,0.,1.); v=(m*vec4(t,0.,1.)).xy; }"

/** Все методы вызываются из одного потока (потока записи). */
internal class Compositor(private val context: Context, target: Surface, private var w: Int, private var h: Int,
    private val preview: Boolean = false,
    /** true: сцена укладывается на выходной холст (эфир, запись, их предпросмотр). */
    private val composed: Boolean = !preview) {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val eglContext: EGLContext
    private var window: EGLSurface
    private val targets = mutableMapOf<Surface, EGLSurface>()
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
        targets[target] = window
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
    private var lastStamp = 0L
    /** Сколько разных кадров реально пришло с экрана. */
    var screenFrames = 0L
        private set
    private var snappedAt = 0L
    private var uploaded: LastFrame? = null
    private val lastId by lazy { texture(GLES20.GL_TEXTURE_2D) }
    private val flip = FloatArray(16).also { Matrix.setIdentityM(it, 0); it[5] = -1f; it[13] = 1f }

    init { surfaceTexture.setOnFrameAvailableListener { hasFrame = true } }

    private val full = Layer(sceneId = 0, type = LayerType.SCREEN, name = "")

    // Выбранное приложение, как в 0.6.0
    private val gate = AppGate(context)
    private var checkedAt = 0L
    private var heldFor = ""
    private var hasHeld = false

    /** Пока открыто выбранное приложение, копируем кадр; иначе остаётся прошлая копия. */
    private fun hold(target: String, source: Pair<Int, Int>) {
        // Старая копия остаётся в кадре, пока не откроют новое приложение
        if (target != heldFor) { heldFor = target; checkedAt = 0L; SceneBus.gateOpen.value = false }
        if (System.nanoTime() - checkedAt > 100_000_000) {
            checkedAt = System.nanoTime()
            SceneBus.gateOpen.value = gate.open(target)
        }
        if (SceneBus.gateOpen.value) keep(source)
    }

    private fun keep(source: Pair<Int, Int>) {
        if (screenFrames == 0L) return
        // Размер меняется только вместе с новым кадром: поворот чужого приложения не стирает копию
        held.resize(source.first, source.second)
        val canvasW = w
        val canvasH = h
        w = source.first
        h = source.second
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, held.fbo)
        GLES20.glViewport(0, 0, w, h)
        quad(full, screenProgram, OES, screenId, screenMatrix, 0, 0)
        w = canvasW
        h = canvasH
        hasHeld = true
    }

    /** Копия кадра захвата для предпросмотра, пока сам редактор не на экране. */
    private fun snapshot(gated: Boolean) {
        if (!hasFrame || System.nanoTime() - snappedAt < 500_000_000) return
        snappedAt = System.nanoTime()
        if (gated) quad(full, imageProgram, GLES20.GL_TEXTURE_2D, held.id, flip, 0, 0)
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
    private var bufferSize = 1280 to 720

    /** Скрытый предпросмотр отпускает камеру. */
    fun cameraActive(on: Boolean) {
        if (on == attached) return
        attached = on
        if (on) CameraHub.add(camera) else CameraHub.remove(camera)
    }
    private var attached = false

    private fun orientedSize(id: String): Pair<Int, Int> {
        val rotation = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).rotation
        val sizeKey = "$id|$rotation|$bufferSize"
        if (sizeKey != cameraSizeFor) {
            cameraSizeFor = sizeKey
            val sensor = runCatching {
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.SENSOR_ORIENTATION)
            }.getOrNull() ?: 90
            cameraSize = if ((sensor + rotation * 90) % 180 != 0) bufferSize.second to bufferSize.first else bufferSize
        }
        return cameraSize
    }

    private var placeholderTexture = 0
    private var placeholderSize = 0 to 0

    /** Заглушка экрана в пропорциях источника: градиент приложения, свечение и значок экрана. */
    private fun placeholder(source: Pair<Int, Int>): Int {
        val k = 960f / maxOf(source.first, source.second, 1)
        val size = (source.first * k).toInt().coerceAtLeast(2) to (source.second * k).toInt().coerceAtLeast(2)
        if (size == placeholderSize) return placeholderTexture
        val w = size.first.toFloat()
        val h = size.second.toFloat()
        val u = minOf(w, h)
        val cx = w / 2
        val cy = h / 2 - u * 0.09f
        val image = Bitmap.createBitmap(size.first, size.second, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, w, h,
            intArrayOf(0xFF2C2F37.toInt(), 0xFF121317.toInt(), 0xFF000000.toInt(), 0xFF1B1D23.toInt()),
            floatArrayOf(0f, 0.35f, 0.75f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = RadialGradient(cx, cy, u * 0.6f, 0x33D9DCE3, 0x00D9DCE3, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        // Расходящиеся кольца: «сигнал в эфир»
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = u * 0.003f
        for (ring in 1..4) {
            paint.color = ((0x30 - ring * 0x09) shl 24) or 0xD9DCE3
            canvas.drawCircle(cx, cy, u * (0.11f + ring * 0.09f), paint)
        }

        paint.style = Paint.Style.FILL
        paint.color = 0x1FFFFFFF
        canvas.drawCircle(cx, cy, u * 0.14f, paint)
        paint.style = Paint.Style.STROKE
        paint.color = 0xFFF4F5F8.toInt()
        paint.strokeWidth = u * 0.012f
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawRoundRect(cx - u * 0.085f, cy - u * 0.062f, cx + u * 0.085f, cy + u * 0.047f,
            u * 0.016f, u * 0.016f, paint)
        canvas.drawLine(cx - u * 0.04f, cy + u * 0.078f, cx + u * 0.04f, cy + u * 0.078f, paint)
        paint.style = Paint.Style.FILL
        val play = Path()
        play.moveTo(cx - u * 0.02f, cy - u * 0.038f)
        play.lineTo(cx + u * 0.032f, cy - u * 0.008f)
        play.lineTo(cx - u * 0.02f, cy + u * 0.022f)
        play.close()
        canvas.drawPath(play, paint)

        paint.textAlign = Paint.Align.CENTER
        paint.textSize = u * 0.072f
        paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        canvas.drawText("Ваш экран", cx, cy + u * 0.27f, paint)
        paint.color = 0xFFA4A8B2.toInt()
        paint.textSize = u * 0.038f
        paint.typeface = Typeface.DEFAULT
        canvas.drawText("Появится при записи или эфире", cx, cy + u * 0.34f, paint)

        if (placeholderTexture == 0) placeholderTexture = texture(GLES20.GL_TEXTURE_2D)
        else GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, placeholderTexture)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, image, 0)
        image.recycle()
        placeholderSize = size
        return placeholderTexture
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
            LayerType.SCREEN, LayerType.CAMERA, LayerType.TEXT, LayerType.BANNER, LayerType.BROWSER -> null
        }
    }.getOrNull()

    private val browsers = mutableMapOf<PageSpec, Pair<Int, Long>>()

    private fun browser(layer: Layer) {
        val spec = layer.pageSpec()
        report(layer, spec.width, spec.height)
        val page = BrowserHub.page(spec) ?: return
        var (id, seen) = browsers[spec] ?: (texture(GLES20.GL_TEXTURE_2D) to 0L)
        synchronized(page) {
            if (page.version != seen) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, page.front, 0)
                seen = page.version
            }
        }
        browsers[spec] = id to seen
        if (seen > 0) quad(layer, imageProgram, GLES20.GL_TEXTURE_2D, id, identity, spec.width, spec.height)
    }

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

    /** Следующий draw() пойдёт в этот Surface. */
    fun target(surface: Surface, width: Int, height: Int) {
        window = targets.getOrPut(surface) {
            val id = IntArray(1)
            EGL14.eglQueryContext(display, eglContext, EGL14.EGL_CONFIG_ID, id, 0)
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_CONFIG_ID, id[0], EGL14.EGL_NONE), 0, configs, 0, 1, IntArray(1), 0)
            EGL14.eglCreateWindowSurface(display, configs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
        }
        check(EGL14.eglMakeCurrent(display, window, window, eglContext)) { "EGL: выход недоступен" }
        w = width
        h = height
    }

    fun forget(surface: Surface) { targets.remove(surface)?.let { EGL14.eglDestroySurface(display, it) } }

    /** Вызывать до создания и изменения VirtualDisplay. */
    fun sourceSize(width: Int, height: Int) { surfaceTexture.setDefaultBufferSize(width, height) }

    fun draw() {
        val canvasW = w
        val canvasH = h
        val captured = SceneBus.screenSize.value.takeIf { it.first > 0 }
        if (composed) {
            val metrics = context.resources.displayMetrics
            val real = captured ?: (metrics.widthPixels to metrics.heightPixels)
            val (cw, ch) = contentSize(canvasW, canvasH, real.first, real.second)
            scene.resize(cw, ch)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, scene.fbo)
            w = cw
            h = ch
        }
        if (preview) SceneBus.frameSize.value = w to h
        val source = captured ?: (w to h)
        if (!preview) {
            // Забираем кадры всегда: иначе очередь встаёт и на выходе остаётся чёрный экран
            surfaceTexture.updateTexImage()
            surfaceTexture.getTransformMatrix(screenMatrix)
            val stamp = surfaceTexture.timestamp
            if (stamp != lastStamp) { lastStamp = stamp; screenFrames++ }
        }
        val app = SceneBus.captureApp
            ?: SceneBus.layers.value.find { it.type == LayerType.SCREEN }?.content.orEmpty()
        val gated = !preview && app.isNotEmpty()
        val mask = if (preview) null else SceneBus.panelMask.value
        // Пока панель открыта, копия выбранного приложения не обновляется: в ней не должно быть панели
        if (gated && mask == null) hold(app, source)
        else if (!preview && mask == null) keep(source) // чтобы переход с «Весь экран» не давал чёрный кадр
        val shielded = mask?.let { shield(it, gated, source) }
        if (mask == null) {
            frozen = false
            if (!preview && screenFrames > 0) sawClean = true
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, if (composed) scene.fbo else 0)
        GLES20.glViewport(0, 0, w, h)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        if (!preview && mask == null && screenFrames > 0 && (!gated || hasHeld)) snapshot(gated)
        var layers = SceneBus.layers.value.sortedBy { it.order }
        if (layers.none { it.type == LayerType.SCREEN }) {
            layers = listOf(Layer(sceneId = 0, type = LayerType.SCREEN, name = "")) + layers
        }
        val used = mutableSetOf<String>()
        cameraActive(true)
        cameraTexture.updateTexImage()
        cameraTexture.getTransformMatrix(cameraMatrix)
        val cam = layers.lastOrNull { it.type == LayerType.CAMERA && it.visible }
        val wantedSize = if (cam != null && cam.camW > 0) cam.camW to cam.camH else 1280 to 720
        if (wantedSize != bufferSize) {
            bufferSize = wantedSize
            cameraTexture.setDefaultBufferSize(wantedSize.first, wantedSize.second)
            CameraHub.refresh()
        }
        CameraHub.want(context, cam?.content, cam?.fps ?: 0)
        val pages = layers.filter { it.type == LayerType.BROWSER && it.visible }.map { it.pageSpec() }.toSet()
        BrowserHub.want(context, this, pages)
        (browsers.keys - pages).toList().forEach { key ->
            browsers.remove(key)?.let { GLES20.glDeleteTextures(1, intArrayOf(it.first), 0) }
        }
        for (layer in layers) {
            if (layer.type == LayerType.BROWSER) { if (layer.visible) browser(layer); continue }
            if (layer.type == LayerType.SCREEN) {
                if (preview && SceneBus.sizes.value[layer.id] != source) SceneBus.sizes.value += layer.id to source
                if (!layer.visible) continue
                val frame = SceneBus.lastFrame
                if (preview && frame != null) drawLastFrame(layer, frame, source)
                else if (preview) quad(layer, imageProgram, GLES20.GL_TEXTURE_2D, placeholder(source), identity, source.first, source.second)
                else if (mask != null) {
                    // Нет чистого кадра: оставляем чёрный фон, а не экран с панелью
                    shielded?.let {
                        quad(layer, imageProgram, GLES20.GL_TEXTURE_2D, it.id, flip, it.width, it.height)
                    }
                } else if (gated) {
                    if (hasHeld) quad(layer, imageProgram, GLES20.GL_TEXTURE_2D, held.id, flip, held.width, held.height)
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
            val textH = 1080
            val textW = textH * w / h
            val boxW = (layer.w * textW).toInt()
            val boxH = (layer.h * textH).toInt()
            val key = if (layer.type != LayerType.TEXT) "${layer.type}|${layer.color}|${layer.content}"
            else "$boxW|$boxH|" + layer.copy(id = 0, name = "", x = 0f, y = 0f, rotation = 0f, alpha = 1f, order = 0)
            used.add(key)
            val cached = textures.getOrPut(key) {
                val image = if (layer.type == LayerType.TEXT) textBitmap(layer, boxW, boxH, textH) else bitmap(layer)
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
        if (composed) {
            if (!preview) applyPrivacy()
            w = canvasW
            h = canvasH
            compose()
        }
        EGLExt.eglPresentationTimeANDROID(display, window, System.nanoTime())
        EGL14.eglSwapBuffers(display, window)
        if (mask != null) SceneBus.panelMaskSeen = mask
    }

    private fun quad(layer: Layer, program: Int, target: Int, id: Int, matrix: FloatArray, bw: Int, bh: Int) {
        var width = layer.w * w
        var height = layer.h * h
        val media = layer.type == LayerType.IMAGE || layer.type == LayerType.SCREEN || layer.type == LayerType.BANNER || layer.type == LayerType.BROWSER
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
                val stretch = layer.scale == 2
                var u = (corners[i] - .5f) * if (stretch) 1f else width / (bw * scale)
                var v = (.5f - corners[i + 1]) * if (stretch) 1f else height / (bh * scale)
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
        (if (isCamera) listOf("p", "t", "q") else listOf("p", "t")).forEach {
            GLES20.glDisableVertexAttribArray(GLES20.glGetAttribLocation(program, it))
        }
    }

    /** Внеэкранная текстура. */
    private inner class Frame {
        var width = 0
        var height = 0
        var id = 0
        var fbo = 0

        fun resize(newW: Int, newH: Int) {
            if (newW == width && newH == height) return
            if (id == 0) {
                id = texture(GLES20.GL_TEXTURE_2D)
                val ids = IntArray(1)
                GLES20.glGenFramebuffers(1, ids, 0)
                fbo = ids[0]
            }
            width = newW
            height = newH
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, newW, newH, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, id, 0)
            check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                "OpenGL: не создан буфер ${newW}x$newH"
            }
        }
    }

    private val scene = Frame()
    private val held = Frame()
    private val blurA = Frame()
    private val blurB = Frame()

    /** 9-точечный гаусс по одной оси за проход. */
    private val blurProgram by lazy {
        program(
            "precision mediump float; uniform sampler2D s; uniform vec2 d; uniform float gain; varying vec2 v;" +
                "void main(){ vec3 c=texture2D(s,v).rgb*.227027;" +
                "c+=(texture2D(s,v+d*1.384615).rgb+texture2D(s,v-d*1.384615).rgb)*.316216;" +
                "c+=(texture2D(s,v+d*3.230769).rgb+texture2D(s,v-d*3.230769).rgb)*.070270;" +
                "gl_FragColor=vec4(c*gain,1.); }",
        )
    }
    private val copyProgram by lazy {
        program(
            "precision mediump float; uniform sampler2D s; uniform float gain; varying vec2 v;" +
                "void main(){ gl_FragColor=vec4(texture2D(s,v).rgb*gain,1.); }",
        )
    }

    /** Прямоугольник в текущем viewport; visX/visY вырезают центр текстуры. */
    private fun pass(program: Int, id: Int, visX: Float = 1f, visY: Float = 1f, gain: Float = 1f,
        dx: Float = 0f, dy: Float = 0f) {
        GLES20.glUseProgram(program)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        val points = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        val u0 = .5f - visX / 2
        val v0 = .5f - visY / 2
        val uv = floatArrayOf(u0, v0, u0 + visX, v0, u0, v0 + visY, u0 + visX, v0 + visY)
        val attributes = listOf("p" to points, "t" to uv).map { (name, data) ->
            val buffer = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
            buffer.put(data).position(0)
            val at = GLES20.glGetAttribLocation(program, name)
            GLES20.glEnableVertexAttribArray(at)
            GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, buffer)
            at to buffer
        }
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "m"), 1, false, identity, 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "gain"), gain)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "d"), dx, dy)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        attributes.forEach { GLES20.glDisableVertexAttribArray(it.first) }
    }

    private val privacyA = Frame()
    private val privacyB = Frame()
    private val privacyMid = Frame()
    private var privacyAmount = 0f
    private var privacyAt = 0L

    /** Сильное размытие всей сцены с плавным переходом. Вызывается до compose(). */
    private fun applyPrivacy() {
        val on = SceneBus.privacy.value
        val now = System.nanoTime()
        // Новый композитор при включённой приватности сразу размыт: чёткий кадр не уходит
        privacyAmount = if (privacyAt == 0L) { if (on) 1f else 0f }
        else fadeStep(privacyAmount, on, (now - privacyAt) / 1e9f)
        privacyAt = now
        if (privacyAmount <= 0f) return
        val soft = strongBlur(scene)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, scene.fbo)
        GLES20.glViewport(0, 0, scene.width, scene.height)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendColor(0f, 0f, 0f, privacyAmount)
        GLES20.glBlendFunc(GLES20.GL_CONSTANT_ALPHA, GLES20.GL_ONE_MINUS_CONSTANT_ALPHA)
        pass(copyProgram, soft.id)
    }

    /** Сильно размытая уменьшенная копия кадра. */
    private fun strongBlur(from: Frame): Frame {
        // Короткая сторона всегда 45 px: сила размытия не зависит от разрешения
        val k = 45f / minOf(from.width, from.height)
        val smallW = maxOf(2, Math.round(from.width * k))
        val smallH = maxOf(2, Math.round(from.height * k))
        privacyMid.resize(smallW * 4, smallH * 4)
        privacyA.resize(smallW, smallH)
        privacyB.resize(smallW, smallH)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glViewport(0, 0, smallW * 4, smallH * 4)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, privacyMid.fbo)
        pass(copyProgram, from.id)
        GLES20.glViewport(0, 0, smallW, smallH)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, privacyA.fbo)
        pass(copyProgram, privacyMid.id)
        repeat(4) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, privacyB.fbo)
            pass(blurProgram, privacyA.id, dx = 1.4f / smallW)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, privacyA.fbo)
            pass(blurProgram, privacyB.id, dy = 1.4f / smallH)
        }
        return privacyA
    }

    private val clean = Frame()
    private var frozen = false
    /** Был ли кадр без панели: только тогда текущий экран можно заморозить. */
    private var sawClean = false

    /** Копия экрана без панели: замороженная или с размытыми областями. */
    private fun shield(mask: PanelMask, gated: Boolean, source: Pair<Int, Int>): Frame? {
        if (mask.freeze && frozen) return clean
        if (screenFrames == 0L || (gated && !hasHeld) || (mask.freeze && !sawClean)) return null
        val size = if (gated) held.width to held.height else source
        clean.resize(size.first, size.second)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, clean.fbo)
        GLES20.glViewport(0, 0, clean.width, clean.height)
        if (gated) pass(copyProgram, held.id)
        else {
            val canvasW = w
            val canvasH = h
            w = clean.width
            h = clean.height
            quad(full, screenProgram, OES, screenId, screenMatrix, 0, 0)
            w = canvasW
            h = canvasH
        }
        if (mask.freeze) frozen = true
        else {
            frozen = false
            val soft = strongBlur(clean)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, clean.fbo)
            GLES20.glViewport(0, 0, clean.width, clean.height)
            GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
            mask.rects.forEach { (l, t, r, b) ->
                val x = kotlin.math.floor(l * clean.width).toInt()
                val y = kotlin.math.floor((1 - b) * clean.height).toInt()
                GLES20.glScissor(x, y, kotlin.math.ceil(r * clean.width).toInt() - x,
                    kotlin.math.ceil((1 - t) * clean.height).toInt() - y)
                pass(copyProgram, soft.id)
            }
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        }
        return clean
    }

    /** Фон (чёрный или размытая копия) и целый кадр сцены поверх. */
    private fun compose() {
        val o = SceneBus.output.value
        val box = fitBox(w, h, scene.width, scene.height, o.scale, o.posY)
        val covers = box.w >= w - 2 && box.h >= h - 2
        GLES20.glDisable(GLES20.GL_BLEND)
        val blurred = o.backdrop == Backdrop.BLUR && !covers
        if (blurred) {
            val smallW = maxOf(2, w / 8)
            val smallH = maxOf(2, h / 8)
            blurA.resize(smallW, smallH)
            blurB.resize(smallW, smallH)
            val (visX, visY) = coverVisible(w, h, scene.width, scene.height)
            GLES20.glViewport(0, 0, smallW, smallH)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, blurA.fbo)
            pass(copyProgram, scene.id, visX, visY)
            val step = 0.3f + o.blur * 1.2f
            repeat(1 + (o.blur * 5).toInt()) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, blurB.fbo)
                pass(blurProgram, blurA.id, dx = step / smallW)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, blurA.fbo)
                pass(blurProgram, blurB.id, dy = step / smallH)
            }
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, w, h)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        if (blurred) pass(copyProgram, blurA.id, gain = 1f - o.dim)
        // В OpenGL ось Y направлена вверх
        GLES20.glViewport(Math.round(box.x), Math.round(h - box.y - box.h), Math.round(box.w), Math.round(box.h))
        pass(copyProgram, scene.id)
    }

    fun idle() {
        cameraActive(false)
        BrowserHub.want(context, this, emptySet())
    }

    fun release() {
        BrowserHub.want(context, this, emptySet())
        videos.values.forEach { it?.release() }
        cameraActive(false)
        camera.release()
        cameraTexture.release()
        screen.release()
        surfaceTexture.release()
        // Уничтожение контекста освобождает текстуры и программы
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        targets.values.forEach { EGL14.eglDestroySurface(display, it) }
        EGL14.eglDestroyContext(display, eglContext)
        EGL14.eglTerminate(display)
    }
}
