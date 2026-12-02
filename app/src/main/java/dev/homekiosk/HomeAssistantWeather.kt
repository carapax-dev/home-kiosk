package dev.homekiosk

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Lee la temperatura de Home Assistant por su API REST, con un token de larga
 * duración. Vale una entidad `weather.*` (temperatura y estado del cielo) o un
 * `sensor.*` de temperatura.
 */
object HomeAssistantWeather {

    data class Reading(val temperature: String, val subtitle: String)

    class AuthException : IOException("Token no válido")

    /** Origen de la URL del panel (`http://host:puerto`), que es donde vive la API. */
    fun baseUrl(dashboardUrl: String): String? {
        val uri = Uri.parse(dashboardUrl)
        val scheme = uri.scheme ?: return null
        val authority = uri.encodedAuthority ?: return null
        return "$scheme://$authority"
    }

    /** Busca la primera entidad `weather.*` de la instalación. */
    @Throws(IOException::class)
    fun findWeatherEntity(base: String, token: String): String? {
        val states = JSONArray(get("$base/api/states", token))
        for (i in 0 until states.length()) {
            val id = states.getJSONObject(i).optString("entity_id")
            if (id.startsWith("weather.")) return id
        }
        return null
    }

    @Throws(IOException::class)
    fun read(base: String, token: String, entityId: String): Reading {
        val state = JSONObject(get("$base/api/states/$entityId", token))
        val attrs = state.optJSONObject("attributes") ?: JSONObject()
        val name = attrs.optString("friendly_name", entityId)
        return if (entityId.startsWith("weather.")) {
            val unit = attrs.optString("temperature_unit", "°C")
            Reading(
                temperature = formatTemp(attrs.optString("temperature"), unit),
                subtitle = conditionName(state.optString("state")),
            )
        } else {
            val unit = attrs.optString("unit_of_measurement", "°C")
            Reading(formatTemp(state.optString("state"), unit), name)
        }
    }

    /** `21.46` + `°C` → `21,5°`. Si no es un número, lo deja tal cual. */
    private fun formatTemp(raw: String, unit: String): String {
        val value = raw.toDoubleOrNull() ?: return "--°"
        val text = if (value % 1.0 == 0.0) {
            String.format(Locale("es", "ES"), "%.0f", value)
        } else {
            String.format(Locale("es", "ES"), "%.1f", value)
        }
        return if (unit.endsWith("C") || unit.endsWith("F")) "$text°" else "$text $unit"
    }

    private fun conditionName(state: String): String = when (state) {
        "sunny" -> "Soleado"
        "clear-night" -> "Despejado"
        "partlycloudy" -> "Parcialmente nublado"
        "cloudy" -> "Nublado"
        "fog" -> "Niebla"
        "rainy" -> "Lluvia"
        "pouring" -> "Lluvia intensa"
        "lightning" -> "Tormenta"
        "lightning-rainy" -> "Tormenta con lluvia"
        "snowy" -> "Nieve"
        "snowy-rainy" -> "Aguanieve"
        "hail" -> "Granizo"
        "windy", "windy-variant" -> "Viento"
        "exceptional" -> "Aviso"
        "unavailable", "unknown" -> "Sin datos"
        else -> state
    }

    @Throws(IOException::class)
    private fun get(url: String, token: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8_000
            conn.readTimeout = 8_000
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Accept", "application/json")
            when (val code = conn.responseCode) {
                200 -> return conn.inputStream.bufferedReader().use { it.readText() }
                401, 403 -> throw AuthException()
                else -> throw IOException("HTTP $code")
            }
        } finally {
            conn.disconnect()
        }
    }
}
