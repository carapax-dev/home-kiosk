package dev.homekiosk

import android.app.Activity
import android.app.Application
import android.os.Bundle

/**
 * Lleva la cuenta de las pantallas del kiosko que se ven. Cuando no se ve
 * ninguna (se ha abierto otra app), aparece el botón flotante para volver.
 */
class KioskApp : Application() {

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                started++
                ReturnBubbleService.instance?.update()
            }

            override fun onActivityStopped(activity: Activity) {
                started = (started - 1).coerceAtLeast(0)
                ReturnBubbleService.instance?.update()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    companion object {
        private var started = 0

        /** Hay alguna pantalla del kiosko a la vista. */
        val kioskVisible get() = started > 0
    }
}
