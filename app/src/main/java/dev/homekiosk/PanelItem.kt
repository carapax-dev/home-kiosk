package dev.homekiosk

import org.json.JSONObject

/** Un mosaico del panel de apps. */
sealed class PanelItem {

    /** Identifica el elemento para evitar duplicados. */
    abstract val key: String

    /** App instalada; se abre con su actividad principal. */
    data class App(val pkg: String) : PanelItem() {
        override val key get() = "app:$pkg"
    }

    /**
     * Atajo que otra app pidió fijar («Añadir a pantalla de inicio»): un panel
     * de Home Assistant, una cámara, una web... Solo se puede abrir mientras el
     * kiosko es la pantalla de inicio.
     */
    data class Shortcut(
        val pkg: String,
        val id: String,
        val label: String,
        /** PNG del icono en filesDir, guardado al fijarlo. */
        val iconFile: String?,
    ) : PanelItem() {
        override val key get() = "shortcut:$pkg/$id"
    }

    /** Enlace web que se abre dentro del kiosko. */
    data class Web(val url: String, val label: String) : PanelItem() {
        override val key get() = "web:$url"
    }

    fun toJson(): JSONObject = when (this) {
        is App -> JSONObject().put("type", "app").put("pkg", pkg)
        is Shortcut -> JSONObject().put("type", "shortcut").put("pkg", pkg).put("id", id)
            .put("label", label).put("icon", iconFile ?: "")
        is Web -> JSONObject().put("type", "web").put("url", url).put("label", label)
    }

    companion object {
        fun fromJson(o: JSONObject): PanelItem? = when (o.optString("type")) {
            "app" -> App(o.getString("pkg"))
            "shortcut" -> Shortcut(
                pkg = o.getString("pkg"),
                id = o.getString("id"),
                label = o.optString("label"),
                iconFile = o.optString("icon").ifEmpty { null },
            )
            "web" -> Web(o.getString("url"), o.optString("label"))
            else -> null
        }
    }
}
