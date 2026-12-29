package com.mobileobs.media

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import com.mobileobs.domain.Layer
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject

data class PageSpec(val url: String, val css: String, val width: Int, val height: Int, val zoom: Float, val reload: Int)

fun Layer.pageSpec() = PageSpec(
    content.substringBefore('\n'), content.substringAfter('\n', ""),
    (if (camW > 0) camW else 800).coerceIn(100, 1920), (if (camH > 0) camH else 600).coerceIn(100, 1920),
    speed.coerceIn(0.5f, 3f), turn,
)

internal class Page(context: Context, spec: PageSpec, private val main: Handler) {
    var front: Bitmap = Bitmap.createBitmap(spec.width, spec.height, Bitmap.Config.ARGB_8888)
        private set
    private var back = Bitmap.createBitmap(spec.width, spec.height, Bitmap.Config.ARGB_8888)
    var version = 0L
        private set
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var window: Presentation? = null
    private var web: WebView? = null

    private val frame = object : Runnable {
        override fun run() {
            val view = web ?: return
            back.eraseColor(Color.TRANSPARENT)
            view.draw(Canvas(back))
            synchronized(this@Page) {
                front = back.also { back = front }
                version++
            }
            main.postDelayed(this, 66)
        }
    }

    init {
        runCatching { start(context, spec) }.onFailure { close() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun start(context: Context, spec: PageSpec) {
        val sink = ImageReader.newInstance(spec.width, spec.height, PixelFormat.RGBA_8888, 2)
        reader = sink
        sink.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, main)
        val screen = context.getSystemService(DisplayManager::class.java).createVirtualDisplay(
            "browser", spec.width, spec.height, (160 * spec.zoom).toInt(), sink.surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
        )
        display = screen
        val host = Presentation(context, screen.display)
        window = host
        val view = WebView(host.context)
        web = view
        view.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        view.setBackgroundColor(Color.TRANSPARENT)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
        }
        val style = "html,body{background:transparent!important;overflow:hidden}\n" + spec.css
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(page: WebView, url: String) {
                page.evaluateJavascript(
                    "(function(){var s=document.createElement('style');s.textContent=" +
                        JSONObject.quote(style) + ";document.head.appendChild(s)})()", null,
                )
            }
        }
        host.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        host.setContentView(view)
        host.show()
        view.loadUrl(spec.url)
        main.post(frame)
    }

    fun close() {
        main.removeCallbacks(frame)
        web?.destroy()
        web = null
        runCatching { window?.dismiss() }
        display?.release()
        reader?.close()
    }
}

internal object BrowserHub {
    private val main = Handler(Looper.getMainLooper())
    private val wants = ConcurrentHashMap<Any, Set<PageSpec>>()
    private val pages = ConcurrentHashMap<PageSpec, Page>()

    fun page(spec: PageSpec) = pages[spec]

    fun want(context: Context, owner: Any, specs: Set<PageSpec>) {
        if (wants[owner].orEmpty() == specs) return
        if (specs.isEmpty()) wants.remove(owner) else wants[owner] = specs
        val app = context.applicationContext
        main.post {
            val needed = wants.values.flatten().filter { it.url.startsWith("http") }.distinct().take(4)
            (pages.keys - needed.toSet()).forEach { pages.remove(it)?.close() }
            needed.forEach { if (!pages.containsKey(it)) pages[it] = Page(app, it, main) }
        }
    }
}
