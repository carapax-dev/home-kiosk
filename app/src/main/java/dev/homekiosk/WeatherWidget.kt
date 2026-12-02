package dev.homekiosk

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.widget.RemoteViews
import org.json.JSONException
import java.io.IOException
import kotlin.math.min

/**
 * Widget de escritorio con la temperatura de Home Assistant en grande. Se pide
 * a HA al añadirlo, al guardar los ajustes y cada 15 minutos.
 */
class WeatherWidget : AppWidgetProvider() {

    override fun onEnabled(context: Context) = scheduleRefresh(context)

    override fun onDisabled(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(refreshIntent(context))
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        scheduleRefresh(context)
        ids.forEach { render(context, manager, it) }
        fetchAsync(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle,
    ) = render(context, manager, id)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_REFRESH) fetchAsync(context) else super.onReceive(context, intent)
    }

    /** Pide la temperatura en segundo plano y repinta todos los widgets. */
    private fun fetchAsync(context: Context) {
        val pending = goAsync()
        Thread {
            try {
                fetch(context)
                val manager = AppWidgetManager.getInstance(context)
                manager.getAppWidgetIds(ComponentName(context, WeatherWidget::class.java))
                    .forEach { render(context, manager, it) }
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        private const val TAG = "HomeKiosk"
        const val ACTION_REFRESH = "dev.homekiosk.action.REFRESH_WEATHER"
        private const val REFRESH_MS = 15 * 60 * 1000L

        /** Vuelve a pedir la temperatura (p. ej. tras guardar los ajustes). */
        fun refresh(context: Context) {
            context.sendBroadcast(Intent(context, WeatherWidget::class.java).setAction(ACTION_REFRESH))
        }

        private fun refreshIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, WeatherWidget::class.java).setAction(ACTION_REFRESH),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        /** Alarma inexacta: no despierta la tablet, se agrupa con las demás. */
        private fun scheduleRefresh(context: Context) {
            context.getSystemService(AlarmManager::class.java).setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME,
                SystemClock.elapsedRealtime() + REFRESH_MS,
                REFRESH_MS,
                refreshIntent(context),
            )
        }

        private fun fetch(context: Context) {
            val config = KioskConfig(context)
            val token = config.haToken
            if (token.isEmpty()) {
                config.weatherCache = null
                return
            }
            val base = HomeAssistantWeather.baseUrl(config.dashboardUrl)
            if (base == null) {
                config.weatherCache = "--°" to context.getString(R.string.widget_bad_url)
                return
            }
            config.weatherCache = try {
                val entity = config.weatherEntity.ifEmpty {
                    config.weatherAutoEntity
                        ?: HomeAssistantWeather.findWeatherEntity(base, token)
                            ?.also { config.weatherAutoEntity = it }
                }
                if (entity == null) {
                    "--°" to context.getString(R.string.widget_no_entity)
                } else {
                    HomeAssistantWeather.read(base, token, entity).let { it.temperature to it.subtitle }
                }
            } catch (e: HomeAssistantWeather.AuthException) {
                "--°" to context.getString(R.string.widget_bad_token)
            } catch (e: IOException) {
                Log.w(TAG, "No se pudo leer la temperatura de HA", e)
                // Conservar el último valor bueno; solo avisar si no hay ninguno.
                config.weatherCache ?: ("--°" to context.getString(R.string.widget_offline))
            } catch (e: JSONException) {
                Log.w(TAG, "Respuesta de HA inesperada", e)
                "--°" to context.getString(R.string.widget_no_entity)
            }
        }

        private fun render(context: Context, manager: AppWidgetManager, id: Int) =
            WidgetSizing.update(manager, id) { w, h -> build(context, w, h) }

        /**
         * «19,5°» mide unas 2,4 veces el tamaño de letra; en alto caben la
         * temperatura y el texto de debajo.
         */
        private fun build(context: Context, widthDp: Float, heightDp: Float): RemoteViews {
            val config = KioskConfig(context)
            val views = RemoteViews(context.packageName, R.layout.widget_weather)

            val big = min((widthDp - 24f) / 2.5f, (heightDp - 8f) / 1.6f).coerceAtLeast(28f)
            val small = (big * 0.2f).coerceIn(13f, 30f)
            views.setTextViewTextSize(R.id.temp, TypedValue.COMPLEX_UNIT_DIP, big)
            views.setTextViewTextSize(R.id.condition, TypedValue.COMPLEX_UNIT_DIP, small)

            val configured = config.haToken.isNotEmpty()
            val cache = config.weatherCache
            views.setTextViewText(R.id.temp, cache?.first ?: "--°")
            views.setTextViewText(
                R.id.condition,
                if (configured) cache?.second ?: context.getString(R.string.widget_loading)
                else context.getString(R.string.widget_setup),
            )

            // Toque: abre el kiosko; sin token, abre sus ajustes (con PIN si lo hay).
            val open = Intent(context, KioskActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(KioskActivity.EXTRA_OPEN_SETTINGS, !configured)
            views.setOnClickPendingIntent(
                R.id.root,
                PendingIntent.getActivity(
                    context, if (configured) 2 else 3, open,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            return views
        }
    }
}
