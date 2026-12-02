package dev.homekiosk

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlin.math.abs

/**
 * Botón flotante sobre las demás apps para volver al kiosko. Solo se ve
 * mientras no hay ninguna pantalla del kiosko delante (ver [KioskApp]).
 *
 * Se arranca desde el kiosko, en primer plano, y se queda vivo: Android no deja
 * arrancar servicios cuando la app ya está en segundo plano.
 */
class ReturnBubbleService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var config: KioskConfig
    private var bubble: ImageView? = null
    private lateinit var params: WindowManager.LayoutParams

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        config = KioskConfig(this)
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
        instance = this
        update()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        update()
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // Al girar, volver a colocarlo en la misma proporción de pantalla.
        bubble?.let { place(); windowManager.updateViewLayout(it, params) }
    }

    override fun onDestroy() {
        instance = null
        removeBubble()
        super.onDestroy()
    }

    /** Muestra el botón si no hay ninguna pantalla del kiosko delante. */
    fun update() {
        if (KioskApp.kioskVisible || !Settings.canDrawOverlays(this)) removeBubble() else showBubble()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        if (bubble != null) return
        val size = resources.getDimensionPixelSize(R.dimen.bubble_size)
        val pad = size / 4
        val view = ImageView(this).apply {
            setImageResource(R.drawable.ic_home)
            setBackgroundResource(R.drawable.bg_fab)
            setPadding(pad, pad, pad, pad)
            alpha = IDLE_ALPHA
            elevation = 6 * resources.displayMetrics.density
            contentDescription = getString(R.string.back_to_kiosk)
        }
        params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        place()

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX; downY = ev.rawY
                    startX = params.x; startY = params.y
                    dragging = false
                    v.alpha = 1f
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        params.x = (startX + dx.toInt()).coerceIn(0, maxX())
                        params.y = (startY + dy.toInt()).coerceIn(0, maxY())
                        windowManager.updateViewLayout(v, params)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    v.alpha = IDLE_ALPHA
                    if (dragging) {
                        config.bubblePosition = params.x.toFloat() / maxX() to params.y.toFloat() / maxY()
                    } else {
                        openKiosk()
                    }
                }
                MotionEvent.ACTION_CANCEL -> v.alpha = IDLE_ALPHA
            }
            true
        }
        try {
            windowManager.addView(view, params)
            bubble = view
        } catch (e: Exception) {
            // Sin permiso de superposición (se pudo quitar mientras tanto).
            android.util.Log.w("HomeKiosk", "No se pudo mostrar el botón flotante", e)
        }
    }

    private fun removeBubble() {
        bubble?.let { runCatching { windowManager.removeView(it) } }
        bubble = null
    }

    /** Coloca el botón donde se dejó; la primera vez, en el borde derecho. */
    private fun place() {
        val (fx, fy) = config.bubblePosition
        val margin = resources.getDimensionPixelSize(R.dimen.fab_margin)
        params.x = if (fx < 0) maxX() - margin / 2 else (fx * maxX()).toInt()
        params.y = if (fy < 0) (maxY() * 0.7f).toInt() else (fy * maxY()).toInt()
    }

    /** Ancho y alto de la pantalla entera, con la orientación actual. */
    private fun screen(): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= 30) {
            windowManager.currentWindowMetrics.bounds.let { it.width() to it.height() }
        } else {
            resources.displayMetrics.let { it.widthPixels to it.heightPixels }
        }

    private fun maxX() = (screen().first - params.width).coerceAtLeast(1)
    private fun maxY() = (screen().second - params.height).coerceAtLeast(1)

    private fun openKiosk() {
        startActivity(
            Intent(this, KioskActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        )
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.bubble_channel), NotificationManager.IMPORTANCE_MIN),
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_home)
            .setContentTitle(getString(R.string.bubble_notification))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "bubble"
        private const val NOTIFICATION_ID = 1
        private const val IDLE_ALPHA = 0.7f

        /** El servicio en marcha, para enseñar u ocultar el botón sin rearrancarlo. */
        var instance: ReturnBubbleService? = null
            private set

        /** Arranca el servicio. Solo desde una pantalla en primer plano. */
        fun start(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            if (instance != null) return
            try {
                context.startForegroundService(Intent(context, ReturnBubbleService::class.java))
            } catch (e: Exception) {
                android.util.Log.w("HomeKiosk", "No se pudo arrancar el botón flotante", e)
            }
        }
    }
}
