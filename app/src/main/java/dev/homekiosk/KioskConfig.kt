package dev.homekiosk

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONException

/** Ajustes del kiosko, guardados en SharedPreferences. */
class KioskConfig(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("kiosk", Context.MODE_PRIVATE)

    /** URL del panel de Home Assistant que se muestra a pantalla completa. */
    var dashboardUrl: String
        get() = prefs.getString(KEY_URL, DEFAULT_URL) ?: DEFAULT_URL
        set(value) = prefs.edit().putString(KEY_URL, value.trim()).apply()

    /**
     * Segundos sin movimiento ni toques antes de atenuar la pantalla. Con batería
     * solo cuentan los toques (la cámara va apagada).
     */
    var idleSeconds: Int
        get() = prefs.getInt(KEY_IDLE, DEFAULT_IDLE_SECONDS)
        set(value) = prefs.edit().putInt(KEY_IDLE, value.coerceIn(10, 3600)).apply()

    /**
     * Brillo en reposo, de 0 a 100, relativo al brillo normal de la pantalla.
     * 0 apaga la retroiluminación (la pantalla sigue encendida para que la
     * cámara pueda detectar presencia).
     */
    var dimPercent: Int
        get() = prefs.getInt(KEY_DIM, DEFAULT_DIM_PERCENT)
        set(value) = prefs.edit().putInt(KEY_DIM, value.coerceIn(0, 100)).apply()

    /**
     * Reloj en reposo: enchufada, en vez de atenuar el panel se queda un reloj
     * con la fecha sobre negro. Con batería se atenúa como siempre.
     */
    var idleClock: Boolean
        get() = prefs.getBoolean(KEY_IDLE_CLOCK, false)
        set(value) = prefs.edit().putBoolean(KEY_IDLE_CLOCK, value).apply()

    var clockStyle: ClockStyle
        get() = ClockStyle.fromKey(prefs.getString(KEY_CLOCK_STYLE, null))
        set(value) = prefs.edit().putString(KEY_CLOCK_STYLE, value.key).apply()

    /**
     * Brillo de la pantalla con el reloj en reposo, de 1 a 100 % del máximo
     * (absoluto, no relativo al brillo normal, para que siempre se lea).
     */
    var clockBrightness: Int
        get() = prefs.getInt(KEY_CLOCK_BRIGHTNESS, DEFAULT_CLOCK_BRIGHTNESS)
        set(value) = prefs.edit().putInt(KEY_CLOCK_BRIGHTNESS, value.coerceIn(1, 100)).apply()

    /** Sensibilidad del detector de movimiento, de 1 (poca) a 10 (mucha). */
    var sensitivity: Int
        get() = prefs.getInt(KEY_SENS, DEFAULT_SENSITIVITY)
        set(value) = prefs.edit().putInt(KEY_SENS, value.coerceIn(1, 10)).apply()

    /** Mosaicos del panel de apps, en orden. */
    var panelItems: List<PanelItem>
        get() {
            val json = prefs.getString(KEY_PANEL, null)
            if (json != null) {
                return try {
                    val array = JSONArray(json)
                    (0 until array.length()).mapNotNull { PanelItem.fromJson(array.getJSONObject(it)) }
                } catch (e: JSONException) {
                    emptyList()
                }
            }
            // Versión 0.1: lista de paquetes separada por comas.
            val legacy = prefs.getString(KEY_DOCK_LEGACY, null)
                ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
            return (legacy ?: DEFAULT_PANEL).map { PanelItem.App(it) }
        }
        set(value) {
            val array = JSONArray()
            value.distinctBy { it.key }.forEach { array.put(it.toJson()) }
            prefs.edit().putString(KEY_PANEL, array.toString()).remove(KEY_DOCK_LEGACY).apply()
        }

    /**
     * Apps lanzables que el kiosko ya conoce, para avisar de las recién
     * instaladas. Null hasta la primera comprobación.
     */
    var knownPackages: Set<String>?
        get() = prefs.getStringSet(KEY_KNOWN, null)?.toSet()
        set(value) = prefs.edit().putStringSet(KEY_KNOWN, value).apply()

    /** PIN para abrir los ajustes. Vacío = sin PIN. */
    var settingsPin: String
        get() = prefs.getString(KEY_PIN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PIN, value.trim()).apply()

    /**
     * Posición del botón flotante como fracción (0..1) del espacio libre en cada
     * eje, para que sobreviva a los giros de pantalla. -1 = esquina inferior derecha.
     */
    var fabPosition: Pair<Float, Float>
        get() = prefs.getFloat(KEY_FAB_X, -1f) to prefs.getFloat(KEY_FAB_Y, -1f)
        set(value) = prefs.edit()
            .putFloat(KEY_FAB_X, value.first.coerceIn(0f, 1f))
            .putFloat(KEY_FAB_Y, value.second.coerceIn(0f, 1f))
            .apply()

    /**
     * Posición del botón flotante de «volver al kiosko» sobre otras apps, como
     * fracción (0..1) del espacio libre. -1 = borde derecho, por debajo del centro.
     */
    var bubblePosition: Pair<Float, Float>
        get() = prefs.getFloat(KEY_BUBBLE_X, -1f) to prefs.getFloat(KEY_BUBBLE_Y, -1f)
        set(value) = prefs.edit()
            .putFloat(KEY_BUBBLE_X, value.first.coerceIn(0f, 1f))
            .putFloat(KEY_BUBBLE_Y, value.second.coerceIn(0f, 1f))
            .apply()

    /** Token de larga duración de Home Assistant para el widget. Vacío = sin configurar. */
    var haToken: String
        get() = prefs.getString(KEY_HA_TOKEN, "") ?: ""
        set(value) {
            val token = value.trim()
            if (token != haToken) prefs.edit().remove(KEY_WEATHER_CACHE_T).remove(KEY_WEATHER_CACHE_S).apply()
            prefs.edit().putString(KEY_HA_TOKEN, token).apply()
        }

    /** Entidad de temperatura elegida. Vacío = la primera `weather.*` que haya. */
    var weatherEntity: String
        get() = prefs.getString(KEY_WEATHER_ENTITY, "") ?: ""
        set(value) {
            val entity = value.trim()
            if (entity != weatherEntity) prefs.edit().remove(KEY_WEATHER_AUTO).apply()
            prefs.edit().putString(KEY_WEATHER_ENTITY, entity).apply()
        }

    /** Entidad `weather.*` encontrada sola, para no listar todos los estados cada vez. */
    var weatherAutoEntity: String?
        get() = prefs.getString(KEY_WEATHER_AUTO, null)
        set(value) = prefs.edit().putString(KEY_WEATHER_AUTO, value).apply()

    /** Última lectura del widget: temperatura y texto de debajo. */
    var weatherCache: Pair<String, String>?
        get() {
            val t = prefs.getString(KEY_WEATHER_CACHE_T, null) ?: return null
            return t to (prefs.getString(KEY_WEATHER_CACHE_S, "") ?: "")
        }
        set(value) = prefs.edit()
            .putString(KEY_WEATHER_CACHE_T, value?.first)
            .putString(KEY_WEATHER_CACHE_S, value?.second)
            .apply()

    companion object {
        private const val KEY_HA_TOKEN = "ha_token"
        private const val KEY_WEATHER_ENTITY = "weather_entity"
        private const val KEY_WEATHER_AUTO = "weather_entity_auto"
        private const val KEY_WEATHER_CACHE_T = "weather_cache_temp"
        private const val KEY_WEATHER_CACHE_S = "weather_cache_subtitle"
        private const val KEY_FAB_X = "fab_x"
        private const val KEY_FAB_Y = "fab_y"
        private const val KEY_BUBBLE_X = "bubble_x"
        private const val KEY_BUBBLE_Y = "bubble_y"
        private const val KEY_URL = "dashboard_url"
        private const val KEY_IDLE = "idle_seconds"
        private const val KEY_DIM = "dim_percent"
        private const val KEY_IDLE_CLOCK = "idle_clock"
        private const val KEY_CLOCK_STYLE = "clock_style"
        private const val KEY_CLOCK_BRIGHTNESS = "clock_brightness"
        private const val KEY_SENS = "sensitivity"
        private const val KEY_DOCK_LEGACY = "dock_packages"
        private const val KEY_PANEL = "panel_items"
        private const val KEY_KNOWN = "known_packages"
        private const val KEY_PIN = "settings_pin"

        /** Nombre que Home Assistant anuncia en la red local por defecto. */
        const val DEFAULT_URL = "http://homeassistant.local:8123"
        const val DEFAULT_IDLE_SECONDS = 60
        const val DEFAULT_DIM_PERCENT = 0
        const val DEFAULT_SENSITIVITY = 5
        const val DEFAULT_CLOCK_BRIGHTNESS = 15
        val DEFAULT_PANEL = listOf(
            "io.homeassistant.companion.android",
            "com.mcu.reolink",
        )
    }
}

/** Cómo se dibuja el reloj en reposo. */
enum class ClockStyle(val key: String) {
    DIGITAL("digital"),
    ANALOG("analog");

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: DIGITAL
    }
}
