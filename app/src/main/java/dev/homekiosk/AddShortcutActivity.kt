package dev.homekiosk

import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

/**
 * Recibe las peticiones de «Añadir a pantalla de inicio» de otras apps (un
 * panel de Home Assistant, una cámara de Reolink, una web desde el navegador)
 * y, si se aceptan, las añade como mosaico al panel.
 *
 * Android solo envía estas peticiones a la pantalla de inicio por defecto.
 */
class AddShortcutActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val launcherApps = getSystemService(LauncherApps::class.java)
        val request = launcherApps.getPinItemRequest(intent)
        val info = request?.shortcutInfo
        if (request == null || !request.isValid ||
            request.requestType != LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT || info == null
        ) {
            finish()
            return
        }

        val label = (info.shortLabel ?: info.longLabel ?: AppCatalog.appLabel(this, info.`package`)).toString()
        val source = AppCatalog.appLabel(this, info.`package`)

        AlertDialog.Builder(this)
            .setTitle(R.string.add_shortcut_title)
            .setMessage(getString(R.string.add_shortcut_message, label, source))
            .setPositiveButton(R.string.new_app_add) { _, _ ->
                if (request.accept()) {
                    val icon = saveIcon(launcherApps, info, "${info.`package`}/${info.id}")
                    val config = KioskConfig(this)
                    val item = PanelItem.Shortcut(info.`package`, info.id, label, icon)
                    if (config.panelItems.none { it.key == item.key }) {
                        config.panelItems = config.panelItems + item
                    }
                    Toast.makeText(this, R.string.shortcut_added, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { finish() }
            .show()
    }

    /** Guarda el icono del atajo como PNG en filesDir y devuelve el nombre del fichero. */
    private fun saveIcon(
        launcherApps: LauncherApps,
        info: android.content.pm.ShortcutInfo,
        key: String,
    ): String? = try {
        val drawable = launcherApps.getShortcutIconDrawable(info, resources.displayMetrics.densityDpi)
        drawable?.let {
            val name = "shortcut_${abs(key.hashCode())}.png"
            FileOutputStream(File(filesDir, name)).use { out ->
                toBitmap(it).compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            name
        }
    } catch (e: Exception) {
        Log.w("HomeKiosk", "No se pudo guardar el icono de $key", e)
        null
    }

    private fun toBitmap(drawable: Drawable): Bitmap {
        val size = (56 * resources.displayMetrics.density).toInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }
}
