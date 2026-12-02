package dev.homekiosk

import android.app.Activity
import android.app.ActivityManager
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log

/** Receptor de administrador de dispositivo; solo hace falta para ser propietario. */
class KioskAdminReceiver : DeviceAdminReceiver()

/**
 * Modo kiosko de Android ("lock task"). Solo funciona si la app es propietaria
 * del dispositivo (`dpm set-device-owner`, ver README). Entonces:
 *
 * - Desaparecen los gestos y botones de inicio y recientes: deslizar desde abajo
 *   no saca del kiosko.
 * - Solo se pueden abrir el kiosko y las apps del panel.
 * - El kiosko queda fijado como pantalla de inicio.
 *
 * Sin propietario no hace nada y el kiosko funciona como un launcher normal.
 */
object KioskLock {

    private const val TAG = "HomeKiosk"

    private fun dpm(context: Context) = context.getSystemService(DevicePolicyManager::class.java)
    private fun admin(context: Context) = ComponentName(context, KioskAdminReceiver::class.java)

    fun isAvailable(context: Context) = dpm(context).isDeviceOwnerApp(context.packageName)

    fun isActive(context: Context) =
        context.getSystemService(ActivityManager::class.java).lockTaskModeState !=
            ActivityManager.LOCK_TASK_MODE_NONE

    /** Paquetes que se pueden abrir con el bloqueo puesto: el kiosko y los del panel. */
    private fun allowedPackages(context: Context, items: List<PanelItem>): Array<String> {
        val pkgs = linkedSetOf(context.packageName)
        items.forEach { item ->
            when (item) {
                is PanelItem.App -> pkgs += item.pkg
                is PanelItem.Shortcut -> pkgs += item.pkg
                is PanelItem.Web -> Unit
            }
        }
        return pkgs.toTypedArray()
    }

    /** Actualiza las apps permitidas y entra en modo kiosko si no lo está ya. */
    fun enter(activity: Activity, items: List<PanelItem>) {
        if (!isAvailable(activity)) return
        try {
            val dpm = dpm(activity)
            val admin = admin(activity)
            dpm.setLockTaskPackages(admin, allowedPackages(activity, items))
            // Sin inicio, recientes ni notificaciones; el menú de apagado sí.
            dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS)
            val home = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            dpm.addPersistentPreferredActivity(admin, home, ComponentName(activity, KioskActivity::class.java))
            if (!isActive(activity)) activity.startLockTask()
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo activar el modo kiosko", e)
        }
    }

    /** Sale del modo kiosko hasta la próxima vez que se abra el kiosko. */
    fun leave(activity: Activity) {
        if (!isActive(activity)) return
        try {
            activity.stopLockTask()
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo salir del modo kiosko", e)
        }
    }

    /** Deja de ser propietario del dispositivo: vuelve todo a como era. */
    fun release(activity: Activity) {
        if (!isAvailable(activity)) return
        leave(activity)
        val dpm = dpm(activity)
        val admin = admin(activity)
        dpm.clearPackagePersistentPreferredActivities(admin, activity.packageName)
        dpm.setLockTaskPackages(admin, emptyArray())
        @Suppress("DEPRECATION")
        dpm.clearDeviceOwnerApp(activity.packageName)
    }
}
