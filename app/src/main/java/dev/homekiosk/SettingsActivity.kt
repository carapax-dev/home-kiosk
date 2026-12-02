package dev.homekiosk

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import dev.homekiosk.databinding.ActivitySettingsBinding

/**
 * Ajustes del kiosko. Se abre con el botón «Ajustes» de la barra inferior del
 * panel de apps, o tocando el widget de escritorio si aún no está configurado.
 * Es el único sitio desde el que se sale del kiosko.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var config: KioskConfig
    private lateinit var motionCamera: MotionCamera
    private var panel = listOf<PanelItem>()

    /** Sensibilidad del control (aún sin guardar) para la prueba en directo. */
    @Volatile private var testSensitivity = KioskConfig.DEFAULT_SENSITIVITY
    @Volatile private var lastHit = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        config = KioskConfig(this)

        // Android 15+ dibuja bajo las barras del sistema: dejar hueco.
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        binding.url.setText(config.dashboardUrl)
        binding.idle.setText(config.idleSeconds.toString())
        binding.pin.setText(config.settingsPin)
        binding.haToken.setText(config.haToken)
        binding.weatherEntity.setText(config.weatherEntity)
        panel = config.panelItems
        renderDock()

        binding.dim.max = 100
        binding.dim.progress = config.dimPercent
        bindSeekLabel(binding.dim, binding.dimLabel) { getString(R.string.dim_value, it) }

        binding.idleClock.isChecked = config.idleClock
        binding.clockOptions.visibility = if (config.idleClock) View.VISIBLE else View.GONE
        binding.idleClock.setOnCheckedChangeListener { _, on ->
            binding.clockOptions.visibility = if (on) View.VISIBLE else View.GONE
        }
        binding.clockStyle.check(
            if (config.clockStyle == ClockStyle.ANALOG) R.id.clockAnalog else R.id.clockDigital,
        )
        binding.clockBrightness.max = 99  // 1..100
        binding.clockBrightness.progress = config.clockBrightness - 1
        bindSeekLabel(
            binding.clockBrightness, binding.clockBrightnessLabel,
            // Mientras se arrastra, esta pantalla toma ese brillo para verlo.
            onTracking = { tracking ->
                setBrightness(
                    if (tracking) (binding.clockBrightness.progress + 1) / 100f
                    else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE,
                )
            },
        ) {
            if (binding.clockBrightness.isPressed) setBrightness((it + 1) / 100f)
            getString(R.string.clock_brightness_value, it + 1)
        }

        binding.sensitivity.max = 9  // 1..10
        binding.sensitivity.progress = config.sensitivity - 1
        testSensitivity = config.sensitivity
        bindSeekLabel(binding.sensitivity, binding.sensitivityLabel) {
            testSensitivity = it + 1
            getString(R.string.sensitivity_value, it + 1)
        }

        binding.chooseApps.setOnClickListener { chooseApps() }
        binding.save.setOnClickListener { save() }
        binding.restart.setOnClickListener { restartApp() }
        binding.classicLauncher.setOnClickListener { openClassicLauncher() }
        binding.homeSettings.setOnClickListener { openOutside(Intent(Settings.ACTION_HOME_SETTINGS)) }
        binding.androidSettings.setOnClickListener { openOutside(Intent(Settings.ACTION_SETTINGS)) }
        binding.overlayPermission.setOnClickListener {
            openOutside(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        binding.lockRelease.setOnClickListener { releaseLock() }

        motionCamera = MotionCamera(
            this, this,
            MotionAnalyzer(
                sensitivity = { testSensitivity },
                onMotion = { lastHit = SystemClock.elapsedRealtime() },
                onLevel = { changed, needed -> runOnUiThread { showMotionLevel(changed, needed) } },
            ),
        )
    }

    override fun onResume() {
        super.onResume()
        renderOutsideStatus()
        if (motionCamera.hasPermission()) {
            binding.motionTest.text = getString(R.string.motion_test_idle, 0, 1)
            motionCamera.start()
        } else {
            binding.motionTest.setText(R.string.motion_test_off)
        }
    }

    override fun onPause() {
        motionCamera.stop()
        super.onPause()
    }

    override fun onDestroy() {
        motionCamera.shutdown()
        super.onDestroy()
    }

    /** Muestra lo que ve el detector con la sensibilidad del control, sin guardar. */
    private fun showMotionLevel(changed: Int, needed: Int) {
        val hit = SystemClock.elapsedRealtime() - lastHit < HIT_HOLD_MS
        binding.motionTest.text = if (hit) {
            getString(R.string.motion_test_hit, changed, needed)
        } else {
            getString(R.string.motion_test_idle, changed, needed)
        }
        binding.motionTest.setTextColor(if (hit) HIT_COLOR else IDLE_COLOR)
    }

    private fun renderOutsideStatus() {
        val owner = KioskLock.isAvailable(this)
        binding.lockStatus.setText(if (owner) R.string.lock_on else R.string.lock_off)
        binding.lockRelease.visibility = if (owner) View.VISIBLE else View.GONE
        val overlay = Settings.canDrawOverlays(this)
        binding.overlayStatus.visibility = if (overlay) View.VISIBLE else View.GONE
        binding.overlayStatus.setText(R.string.overlay_ok)
        binding.overlayPermission.visibility = if (overlay) View.GONE else View.VISIBLE
    }

    /**
     * Abre otro launcher instalado (el de Xiaomi). El kiosko sigue siendo la
     * pantalla de inicio: el gesto de inicio o el botón flotante vuelven a él.
     */
    private fun openClassicLauncher() {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val launchers = packageManager.queryIntentActivities(home, PackageManager.MATCH_ALL)
            .map { it.activityInfo }
            // Fuera el kiosko y la pantalla de arranque de Ajustes de Android.
            .filter { it.packageName != packageName && it.packageName != "com.android.settings" }
        val launch = { info: android.content.pm.ActivityInfo ->
            openOutside(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setClassName(info.packageName, info.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        when (launchers.size) {
            0 -> Toast.makeText(this, R.string.no_classic_launcher, Toast.LENGTH_SHORT).show()
            1 -> launch(launchers[0])
            else -> AlertDialog.Builder(this)
                .setTitle(R.string.choose_launcher)
                .setItems(launchers.map { it.loadLabel(packageManager) }.toTypedArray()) { _, which ->
                    launch(launchers[which])
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun releaseLock() {
        AlertDialog.Builder(this)
            .setTitle(R.string.lock_release)
            .setMessage(R.string.lock_release_message)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                KioskLock.release(this)
                renderOutsideStatus()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Sale del modo kiosko (si está puesto) para abrir algo de fuera. */
    private fun openOutside(intent: Intent) {
        KioskLock.leave(this)
        open(intent)
    }

    private fun bindSeekLabel(
        bar: SeekBar,
        labelView: TextView,
        onTracking: (Boolean) -> Unit = {},
        label: (Int) -> String,
    ) {
        labelView.text = label(bar.progress)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                labelView.text = label(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) = onTracking(true)
            override fun onStopTrackingTouch(seekBar: SeekBar) = onTracking(false)
        })
    }

    private fun setBrightness(value: Float) {
        window.attributes = window.attributes.apply { screenBrightness = value }
    }

    private fun renderDock() {
        val labels = panel.map { item ->
            if (item is PanelItem.App && !AppCatalog.isInstalled(this, item.pkg)) {
                getString(R.string.app_missing, item.pkg)
            } else {
                AppCatalog.label(this, item)
            }
        }
        binding.dockSummary.text =
            if (labels.isEmpty()) getString(R.string.dock_empty) else labels.joinToString(" · ")
    }

    /**
     * Marca o desmarca apps instaladas de golpe. Los accesos directos y los
     * enlaces web no se tocan aquí; se editan desde el propio panel.
     */
    private fun chooseApps() {
        val apps = AppCatalog.launchableApps(this)
        val current = panel.filterIsInstance<PanelItem.App>().map { it.pkg }.toSet()
        val names = apps.map { it.label }.toTypedArray()
        val checked = apps.map { it.pkg in current }.toBooleanArray()

        AlertDialog.Builder(this)
            .setTitle(R.string.choose_apps)
            .setMultiChoiceItems(names, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val selected = apps.filterIndexed { i, _ -> checked[i] }.map { it.pkg }.toSet()
                // Conservar el orden y los elementos que no son apps; añadir las nuevas al final.
                val kept = panel.filter { it !is PanelItem.App || it.pkg in selected }
                val added = selected.filter { it !in current }.map { PanelItem.App(it) }
                panel = kept + added
                renderDock()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun save() {
        val url = binding.url.text.toString().trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            binding.url.error = getString(R.string.url_invalid)
            return
        }
        val idle = binding.idle.text.toString().toIntOrNull()
        if (idle == null || idle < 10) {
            binding.idle.error = getString(R.string.idle_invalid)
            return
        }
        config.dashboardUrl = url
        config.idleSeconds = idle
        config.dimPercent = binding.dim.progress
        config.sensitivity = binding.sensitivity.progress + 1
        config.idleClock = binding.idleClock.isChecked
        config.clockStyle =
            if (binding.clockStyle.checkedRadioButtonId == R.id.clockAnalog) ClockStyle.ANALOG else ClockStyle.DIGITAL
        config.clockBrightness = binding.clockBrightness.progress + 1
        config.settingsPin = binding.pin.text.toString()
        config.panelItems = panel
        config.haToken = binding.haToken.text.toString()
        config.weatherEntity = binding.weatherEntity.text.toString()
        WeatherWidget.refresh(this)
        Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
        finish()
    }

    /**
     * Cierra el proceso y vuelve a abrir el kiosko desde cero: dashboard
     * recargado, cámara y panel nuevos. Lo que no se haya guardado se pierde.
     */
    private fun restartApp() {
        val restart = Intent.makeRestartActivityTask(ComponentName(this, KioskActivity::class.java))
        startActivity(restart)
        finishAffinity()
        Runtime.getRuntime().exit(0)
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        /** Cuánto se queda en verde el aviso de movimiento. */
        const val HIT_HOLD_MS = 1_000L
        val HIT_COLOR = Color.parseColor("#66BB6A")
        val IDLE_COLOR = Color.parseColor("#B3FFFFFF")
    }
}
