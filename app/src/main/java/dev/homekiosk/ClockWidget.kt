package dev.homekiosk

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
import android.widget.RemoteViews
import kotlin.math.min

/**
 * Widget de escritorio con la hora y la fecha en grande. La hora la mueve el
 * propio sistema (TextClock), así que no necesita actualizaciones.
 */
class ClockWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> WidgetSizing.update(manager, id) { w, h -> build(context, w, h) } }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle,
    ) = WidgetSizing.update(manager, id) { w, h -> build(context, w, h) }

    /**
     * «14:05» mide unas 2,6 veces el tamaño de letra; en alto caben la hora y
     * la fecha. Se usa el mayor tamaño que cumple las dos cosas.
     */
    private fun build(context: Context, widthDp: Float, heightDp: Float): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_clock)
        val big = min((widthDp - 32f) / 2.7f, (heightDp - 8f) / 1.55f).coerceAtLeast(32f)
        val small = (big * 0.2f).coerceIn(14f, 34f)
        views.setTextViewTextSize(R.id.clock, TypedValue.COMPLEX_UNIT_DIP, big)
        views.setTextViewTextSize(R.id.date, TypedValue.COMPLEX_UNIT_DIP, small)

        val open = Intent(context, KioskActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        views.setOnClickPendingIntent(
            R.id.root,
            PendingIntent.getActivity(context, 1, open, PendingIntent.FLAG_IMMUTABLE),
        )
        return views
    }
}
