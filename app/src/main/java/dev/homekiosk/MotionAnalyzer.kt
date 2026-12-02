package dev.homekiosk

import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Detecta movimiento comparando fotogramas consecutivos de la cámara.
 *
 * Reduce el plano de luminancia (Y) a una rejilla de [GRID_W]x[GRID_H] celdas
 * con su brillo medio y cuenta cuántas celdas cambian más de un umbral respecto
 * al fotograma anterior. Si cambian suficientes, hay movimiento.
 *
 * Antes de comparar se descuenta el cambio de brillo de toda la imagen: la
 * autoexposición de la cámara, una luz que se enciende o la propia pantalla al
 * atenuarse cambian todas las celdas a la vez y no son presencia.
 *
 * Todo ocurre en memoria: no se guarda ni se envía ninguna imagen.
 */
class MotionAnalyzer(
    private val sensitivity: () -> Int,
    private val onMotion: () -> Unit,
    /** Cada análisis: celdas que han cambiado y cuántas hacen falta. Para calibrar. */
    private val onLevel: ((changed: Int, needed: Int) -> Unit)? = null,
) : ImageAnalysis.Analyzer {

    private var previous: IntArray? = null
    private var lastAnalysis = 0L

    @Volatile private var ignoreUntil = 0L

    /**
     * Ignora el movimiento durante [millis] y empieza de cero. Se usa al atenuar
     * o encender la pantalla: su luz cambia la imagen de la cámara.
     */
    fun pause(millis: Long) {
        ignoreUntil = SystemClock.elapsedRealtime() + millis
    }

    override fun analyze(image: ImageProxy) {
        try {
            val now = SystemClock.elapsedRealtime()
            if (now - lastAnalysis < ANALYSIS_INTERVAL_MS) return
            lastAnalysis = now

            val grid = lumaGrid(image)
            val prev = previous
            previous = grid
            if (prev == null || now < ignoreUntil) return

            // Cambio medio de toda la imagen: se descuenta celda a celda.
            var shift = 0
            for (i in grid.indices) shift += grid[i] - prev[i]
            shift /= grid.size
            // Un salto global muy grande es la exposición reajustándose: esperar al siguiente.
            if (abs(shift) > MAX_GLOBAL_SHIFT) return

            val sens = sensitivity().coerceIn(1, 10)
            val cellThreshold = CELL_THRESHOLD[sens - 1]
            val needed = MIN_CELLS[sens - 1]

            var changed = 0
            for (i in grid.indices) {
                if (abs(grid[i] - prev[i] - shift) > cellThreshold) changed++
            }
            onLevel?.invoke(changed, needed)
            if (changed >= needed) onMotion()
        } finally {
            image.close()
        }
    }

    private fun lumaGrid(image: ImageProxy): IntArray {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val width = image.width
        val height = image.height

        val sums = IntArray(GRID_W * GRID_H)
        val counts = IntArray(GRID_W * GRID_H)
        // Muestrear 1 de cada STEP píxeles en cada eje basta y es barato.
        var y = 0
        while (y < height) {
            val gy = y * GRID_H / height
            val rowStart = y * rowStride
            var x = 0
            while (x < width) {
                val gx = x * GRID_W / width
                val idx = gy * GRID_W + gx
                sums[idx] += buffer.get(rowStart + x * pixelStride).toInt() and 0xFF
                counts[idx]++
                x += STEP
            }
            y += STEP
        }
        for (i in sums.indices) {
            sums[i] = if (counts[i] == 0) 0 else (sums[i].toFloat() / counts[i]).roundToInt()
        }
        return sums
    }

    companion object {
        private const val GRID_W = 16
        private const val GRID_H = 12
        private const val STEP = 4
        private const val ANALYSIS_INTERVAL_MS = 250L
        private const val MAX_GLOBAL_SHIFT = 40

        /** Por sensibilidad 1..10: diferencia de brillo para que una celda cuente como cambiada. */
        private val CELL_THRESHOLD = intArrayOf(40, 34, 29, 25, 21, 18, 15, 12, 10, 8)

        /** Por sensibilidad 1..10: celdas cambiadas (de 192) para dar movimiento. */
        private val MIN_CELLS = intArrayOf(24, 18, 13, 9, 6, 4, 3, 2, 1, 1)
    }
}
