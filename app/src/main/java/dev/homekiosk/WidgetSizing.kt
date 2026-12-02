package dev.homekiosk

import android.appwidget.AppWidgetManager
import android.os.Build
import android.util.SizeF
import android.widget.RemoteViews

/**
 * Pinta un widget con un diseño por cada tamaño que anuncia el launcher (uno
 * por orientación en Android 12+), para que el texto llene el hueco real.
 */
object WidgetSizing {

    fun update(
        manager: AppWidgetManager,
        id: Int,
        build: (widthDp: Float, heightDp: Float) -> RemoteViews,
    ) {
        val options = manager.getAppWidgetOptions(id)
        val sizes: List<SizeF>? = if (Build.VERSION.SDK_INT >= 31) {
            @Suppress("DEPRECATION")
            options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
        } else null

        val views = if (Build.VERSION.SDK_INT >= 31 && !sizes.isNullOrEmpty()) {
            RemoteViews(sizes.associateWith { build(it.width, it.height) })
        } else {
            val w = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 300)
            val h = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 150)
            build(w.toFloat(), h.toFloat())
        }
        manager.updateAppWidget(id, views)
    }
}
