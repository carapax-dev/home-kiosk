package dev.homekiosk

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.widget.ArrayAdapter
import android.widget.TextView
import androidx.core.content.ContextCompat
import java.io.File

/** Apps instaladas, iconos y nombres de los mosaicos. */
object AppCatalog {

    data class LaunchableApp(val pkg: String, val label: String)

    /** Apps con icono en el launcher, ordenadas por nombre, sin el propio kiosko. */
    fun launchableApps(context: Context): List<LaunchableApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { LaunchableApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.pkg != context.packageName }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
    }

    fun isInstalled(context: Context, pkg: String): Boolean = try {
        context.packageManager.getApplicationInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun appLabel(context: Context, pkg: String): String = try {
        val pm = context.packageManager
        pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        pkg
    }

    private fun appIcon(context: Context, pkg: String): Drawable? = try {
        context.packageManager.getApplicationIcon(pkg)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    fun label(context: Context, item: PanelItem): String = when (item) {
        is PanelItem.App -> appLabel(context, item.pkg)
        is PanelItem.Shortcut -> item.label
        is PanelItem.Web -> item.label
    }

    fun icon(context: Context, item: PanelItem): Drawable? = when (item) {
        is PanelItem.App -> appIcon(context, item.pkg)
        is PanelItem.Shortcut -> item.iconFile
            ?.let { File(context.filesDir, it) }
            ?.takeIf { it.exists() }
            ?.let { BitmapDrawable.createFromPath(it.path) }
            ?: appIcon(context, item.pkg)
        is PanelItem.Web -> WebIcons.cached(context, item.url)
            ?.let { BitmapDrawable(context.resources, it) }
            ?: ContextCompat.getDrawable(context, R.drawable.ic_web)
    }

    /** Adaptador para diálogos de lista con el icono de cada app a la izquierda. */
    fun appListAdapter(context: Context, apps: List<LaunchableApp>): ArrayAdapter<LaunchableApp> {
        val size = (40 * context.resources.displayMetrics.density).toInt()
        val pad = (16 * context.resources.displayMetrics.density).toInt()
        return object : ArrayAdapter<LaunchableApp>(
            context, android.R.layout.select_dialog_item, android.R.id.text1, apps,
        ) {
            override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup) =
                super.getView(position, convertView, parent).also { view ->
                    val app = getItem(position)!!
                    (view as TextView).apply {
                        text = app.label
                        compoundDrawablePadding = pad
                        val icon = appIcon(context, app.pkg)?.mutate()?.apply { setBounds(0, 0, size, size) }
                        setCompoundDrawablesRelative(icon, null, null, null)
                    }
                }
        }
    }
}
