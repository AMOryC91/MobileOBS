package com.mobileobs.media

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView

/** Предпросмотр тем же Compositor, что и запись. Экран заменён заглушкой (иначе рекурсия). */
class ScenePreviewView(context: Context, private val w: Int, private val h: Int,
    private val composed: Boolean = false) :
    TextureView(context), TextureView.SurfaceTextureListener {
    @Volatile private var running = false
    private var thread: Thread? = null

    init { surfaceTextureListener = this }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        st.setDefaultBufferSize(w, h)
        val surface = Surface(st)
        running = true
        thread = Thread {
            var gl: Compositor? = null
            runCatching {
                gl = Compositor(context.applicationContext, surface, w, h, preview = true, composed = composed)
                while (running) {
                    SceneBus.previewShown = windowVisibility == VISIBLE
                    if (windowVisibility == VISIBLE) gl?.draw() else gl?.cameraActive(false)
                    Thread.sleep(33)
                }
            }.onFailure { android.util.Log.e("Preview", "render", it) }
            SceneBus.previewShown = false
            runCatching { gl?.release() }
            surface.release()
        }.also { it.start() }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        st.setDefaultBufferSize(w, h)
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        running = false
        thread?.join(1000)
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
}
