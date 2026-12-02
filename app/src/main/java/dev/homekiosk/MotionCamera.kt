package dev.homekiosk

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.Executors

/**
 * Cámara frontal a baja resolución conectada a un [MotionAnalyzer]. La usan el
 * kiosko (presencia) y los ajustes (prueba de sensibilidad).
 */
class MotionCamera(
    private val context: Context,
    private val owner: LifecycleOwner,
    val analyzer: MotionAnalyzer,
) {
    private val executor = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null

    fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

    /** Arranca la cámara si hay permiso y [stillWanted] sigue siendo cierto al tenerla lista. */
    fun start(stillWanted: () -> Boolean = { true }, onError: (Exception) -> Unit = {}) {
        if (!hasPermission()) return
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            // Puede haberse desenchufado o pausado mientras se preparaba la cámara.
            if (!stillWanted() || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                return@addListener
            }
            try {
                val cameraProvider = future.get()
                provider = cameraProvider
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                ResolutionStrategy(
                                    Size(320, 240),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                                ),
                            )
                            .build(),
                    )
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(executor, analyzer)

                val selector = when {
                    cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                    else -> CameraSelector.DEFAULT_BACK_CAMERA
                }
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(owner, selector, analysis)
                // Los primeros fotogramas traen la exposición ajustándose.
                analyzer.pause(WARMUP_MS)
            } catch (e: Exception) {
                Log.e(TAG, "No se pudo iniciar la cámara", e)
                onError(e)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun stop() {
        provider?.unbindAll()
    }

    fun shutdown() {
        stop()
        executor.shutdown()
    }

    private companion object {
        const val TAG = "HomeKiosk"
        const val WARMUP_MS = 1_500L
    }
}
