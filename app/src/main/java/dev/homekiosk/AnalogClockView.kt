package dev.homekiosk

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Reloj analógico sencillo para el reposo: marcas de las horas, agujas blancas
 * y segundero azul sobre fondo transparente. Se redibuja cada segundo solo
 * mientras está a la vista.
 */
class AnalogClockView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(140, 255, 255, 255)
        strokeCap = Paint.Cap.ROUND
    }
    private val hand = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeCap = Paint.Cap.ROUND
    }
    private val second = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = SECOND_COLOR
        strokeCap = Paint.Cap.ROUND
    }
    private val calendar = Calendar.getInstance()

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) / 2f * 0.96f
        if (r <= 0f) return

        // Marcas: las de 12, 3, 6 y 9 más largas y gruesas.
        for (i in 0 until 60) {
            val major = i % 15 == 0
            val hour = i % 5 == 0
            if (!hour && r < 120f) continue
            val inner = r * when {
                major -> 0.84f
                hour -> 0.88f
                else -> 0.95f
            }
            tick.strokeWidth = r * when {
                major -> 0.035f
                hour -> 0.022f
                else -> 0.008f
            }
            val a = Math.toRadians(i * 6.0)
            canvas.drawLine(
                cx + (inner * sin(a)).toFloat(), cy - (inner * cos(a)).toFloat(),
                cx + (r * sin(a)).toFloat(), cy - (r * cos(a)).toFloat(),
                tick,
            )
        }

        calendar.timeInMillis = System.currentTimeMillis()
        val s = calendar.get(Calendar.SECOND)
        val m = calendar.get(Calendar.MINUTE) + s / 60f
        val h = calendar.get(Calendar.HOUR) + m / 60f

        drawHand(canvas, cx, cy, h * 30f, r * 0.52f, r * 0.055f, hand)
        drawHand(canvas, cx, cy, m * 6f, r * 0.78f, r * 0.035f, hand)
        drawHand(canvas, cx, cy, s * 6f, r * 0.86f, r * 0.012f, second, tail = r * 0.14f)
        canvas.drawCircle(cx, cy, r * 0.035f, second)

        // Siguiente segundo en punto, solo si se ve.
        if (isShown) postInvalidateDelayed(1000L - System.currentTimeMillis() % 1000L)
    }

    private fun drawHand(
        canvas: Canvas, cx: Float, cy: Float, degrees: Float, length: Float, width: Float,
        paint: Paint, tail: Float = 0f,
    ) {
        val a = Math.toRadians(degrees.toDouble())
        val dx = sin(a).toFloat()
        val dy = -cos(a).toFloat()
        paint.strokeWidth = width
        canvas.drawLine(cx - dx * tail, cy - dy * tail, cx + dx * length, cy + dy * length, paint)
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) invalidate()
    }

    private companion object {
        val SECOND_COLOR = Color.parseColor("#03A9F4")
    }
}
