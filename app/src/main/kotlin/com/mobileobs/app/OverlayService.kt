package com.mobileobs.app

import android.annotation.SuppressLint
import android.app.Dialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.ImageView
import android.widget.Toast
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import com.mobileobs.media.PanelMask
import com.mobileobs.media.RecordingService
import com.mobileobs.media.SceneBus
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.mobileobs.core.ObsTheme
import com.mobileobs.core.ObsGradientColors
import com.mobileobs.core.ObsGradientStops
import androidx.compose.ui.graphics.toArgb
import com.mobileobs.domain.SceneRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Плавающий логотип и стеклянная панель поверх других приложений. */
@AndroidEntryPoint
class OverlayService : Service(), LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
    @Inject lateinit var scenes: SceneRepository

    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val viewModelStore = ViewModelStore()
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private val prefs by lazy { getSharedPreferences("overlay", 0) }
    private var bubble: ImageView? = null
    private var panel: Dialog? = null
    private lateinit var place: WindowManager.LayoutParams

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("overlay", "Плавающая панель", NotificationManager.IMPORTANCE_LOW))
        val close = PendingIntent.getService(this, 2,
            Intent(this, OverlayService::class.java).setAction(CLOSE), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, "overlay")
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("Панель Mobile OBS включена")
            .addAction(Notification.Action.Builder(null, "Убрать", close).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(2, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(2, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CLOSE || !android.provider.Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (bubble == null) showBubble()
        running.value = true
        return START_NOT_STICKY
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    /** Положение хранится долями свободного места, поэтому переживает поворот экрана. */
    private fun position() {
        val m = resources.displayMetrics
        place.x = (prefs.getFloat("x", 0f) * (m.widthPixels - place.width)).roundToInt()
        place.y = (prefs.getFloat("y", 0.3f) * (m.heightPixels - place.height)).roundToInt()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        val view = ImageView(this).apply {
            setImageResource(R.drawable.logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "Панель Mobile OBS"
            val ring = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF111216.toInt())
            }
            background = ring
            foreground = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), 0xFFD9DCE3.toInt())
            }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            alpha = 0.92f
        }
        place = WindowManager.LayoutParams(dp(52), dp(52),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        position()
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragged = false
        view.setOnTouchListener { _: View, e: MotionEvent ->
            val m = resources.displayMetrics
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = place.x; startY = place.y; dragged = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop) dragged = true
                    if (dragged && panel == null) {
                        place.x = (startX + e.rawX - downX).toInt().coerceIn(0, maxOf(0, m.widthPixels - place.width))
                        place.y = (startY + e.rawY - downY).toInt().coerceIn(0, maxOf(0, m.heightPixels - place.height))
                        windows.updateViewLayout(view, place)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragged) prefs.edit()
                        .putFloat("x", place.x.toFloat() / maxOf(1, m.widthPixels - place.width))
                        .putFloat("y", place.y.toFloat() / maxOf(1, m.heightPixels - place.height))
                        .apply()
                    else if (e.actionMasked == MotionEvent.ACTION_UP) toggle()
                }
            }
            true
        }
        windows.addView(view, place)
        bubble = view
    }

    private var opening: Job? = null
    private val handler = Handler(Looper.getMainLooper())
    private val unmask = Runnable { SceneBus.panelMask.value = null }

    private fun toggle() { if (panel == null && opening?.isActive != true) showPanel() else hidePanel() }

    /** Снимает защиту с запасом: кадры с панелью успевают пройти через захват. */
    private fun release() {
        handler.removeCallbacks(unmask)
        handler.postDelayed(unmask, 600)
        bubble?.visibility = View.VISIBLE
    }

    /** true, когда захват не идёт или композитор уже отдал кадр с этой маской. */
    private suspend fun applied(mask: PanelMask): Boolean {
        handler.removeCallbacks(unmask)
        SceneBus.panelMask.value = mask
        repeat(40) {
            if (!RecordingService.running.value || SceneBus.panelMaskSeen === mask) return true
            delay(25)
        }
        return false
    }

    private fun refuse(text: String) {
        panel?.dismiss()
        panel = null
        release()
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    private fun area(view: View): FloatArray {
        val real = DisplayMetrics()
        @Suppress("DEPRECATION")
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(real)
        val at = IntArray(2)
        view.getLocationOnScreen(at)
        val pad = dp(16)
        return floatArrayOf(
            ((at[0] - pad).toFloat() / real.widthPixels).coerceIn(0f, 1f),
            ((at[1] - pad).toFloat() / real.heightPixels).coerceIn(0f, 1f),
            ((at[0] + view.width + pad).toFloat() / real.widthPixels).coerceIn(0f, 1f),
            ((at[1] + view.height + pad).toFloat() / real.heightPixels).coerceIn(0f, 1f),
        )
    }

    private fun showPanel() {
        if (RecordingService.running.value && SceneBus.directSession.value) {
            return refuse("Прямой захват: панель нельзя скрыть от зрителей, поэтому она не открыта")
        }
        val freeze = hideMode(this) == HideMode.FREEZE
        val dialog = Dialog(ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_NoActionBar))
        val window = dialog.window ?: return
        window.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        val blur = Build.VERSION.SDK_INT >= 31 && windows.isCrossWindowBlurEnabled
        window.setBackgroundDrawable(GradientDrawable().apply {
            cornerRadius = dp(28).toFloat()
            // Без системного размытия стекло плотнее, чтобы текст читался
            // Тот же градиент, что и на главном экране; с размытием он полупрозрачный
            orientation = GradientDrawable.Orientation.TL_BR
            val alpha = if (blur) 0x99 else 0xF0
            setColors(ObsGradientColors.map { (it.toArgb() and 0xFFFFFF) or (alpha shl 24) }.toIntArray(),
                ObsGradientStops.toFloatArray())
            setStroke(dp(1), Color.argb(70, 217, 220, 227))
        })
        val view = ComposeView(dialog.context).apply {
            setContent { ObsTheme { OverlayPanel(scenes, ::selectScene, ::record, ::hidePanel) } }
        }
        // Без системной анимации окно исчезает сразу и не выходит за защищённую область
        window.setWindowAnimations(0)
        window.setElevation(0f)
        dialog.setContentView(view)
        // Только после setContentView: раньше у окна ещё нет DecorView, и вызов падает с NPE
        if (Build.VERSION.SDK_INT >= 31) window.setBackgroundBlurRadius(dp(32))
        window.decorView.setViewTreeLifecycleOwner(this)
        window.decorView.setViewTreeViewModelStoreOwner(this)
        window.decorView.setViewTreeSavedStateRegistryOwner(this)
        val m = resources.displayMetrics
        // Размер фиксирован, чтобы размываемая область не менялась вместе с содержимым
        window.setLayout(minOf(dp(360), m.widthPixels - dp(24)), minOf(dp(560), m.heightPixels - dp(48)))
        panel = dialog
        opening = scope.launch {
            if (freeze) {
                // Сначала убираем логотип, чтобы замороженный кадр был чистым
                bubble?.visibility = View.INVISIBLE
                delay(400)
                if (!applied(PanelMask(true))) return@launch refuse("Не удалось заморозить кадр, панель не открыта")
                dialog.show()
                bubble?.visibility = View.VISIBLE
            } else {
                // Окно сначала прозрачное: узнаём его место и включаем размытие до показа
                window.attributes = window.attributes.apply { alpha = 0f }
                dialog.show()
                delay(100)
                val rects = listOfNotNull(area(window.decorView), bubble?.let { area(it) })
                if (!applied(PanelMask(false, rects))) return@launch refuse("Не удалось включить размытие, панель не открыта")
                window.attributes = window.attributes.apply { alpha = 1f }
            }
            window.decorView.run {
                alpha = 0f; scaleX = 0.9f; scaleY = 0.9f
                animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start()
            }
        }
    }

    private fun hidePanel() {
        opening?.cancel()
        val dialog = panel ?: return release()
        panel = null
        if (!dialog.isShowing) return release()
        dialog.window?.decorView?.animate()?.alpha(0f)?.scaleX(0.9f)?.scaleY(0.9f)?.setDuration(140)
            ?.withEndAction { dialog.dismiss(); if (panel == null) release() }?.start()
    }

    private fun selectScene(id: Long) { scope.launch { scenes.select(id) } }

    private fun record() {
        startActivity(Intent(this, CaptureRequestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        hidePanel()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // При повороте старая область неверна: закрываем панель и на это время размываем всё
        if (panel != null) {
            if (SceneBus.panelMask.value?.freeze == false) {
                SceneBus.panelMask.value = PanelMask(false, listOf(floatArrayOf(0f, 0f, 1f, 1f)))
            }
            opening?.cancel()
            panel?.dismiss()
            panel = null
            release()
        }
        bubble?.let { position(); windows.updateViewLayout(it, place) }
    }

    override fun onDestroy() {
        running.value = false
        opening?.cancel()
        panel?.dismiss()
        panel = null
        release()
        bubble?.let { windows.removeView(it) }
        bubble = null
        registry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CLOSE = "close"
        val running = MutableStateFlow(false)
    }
}
