package dev.homekiosk

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.content.res.Configuration
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.GridLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.homekiosk.databinding.ActivityKioskBinding
import dev.homekiosk.databinding.ItemAppTileBinding
import kotlin.math.abs

/**
 * Pantalla principal del kiosko: panel de Home Assistant a pantalla completa,
 * dock de accesos directos y atenuación por presencia mientras está enchufada.
 */
class KioskActivity : AppCompatActivity() {

    private lateinit var binding: ActivityKioskBinding
    private lateinit var config: KioskConfig

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var motionCamera: MotionCamera

    private var plugged = false
    private var dimmed = false
    private var loadedUrl: String? = null
    private var pageFailed = false
    private var askedCameraPermission = false
    private var panelOpen = false
    /** Webs cuyo icono ya se ha pedido en esta sesión, para no repetir. */
    private val iconRequests = mutableSetOf<String>()

    /** Reloj en reposo a la vista, y si está con el brillo subido por presencia. */
    private var clockShown = false
    private var clockBright = false

    private val dimRunnable = Runnable { dim() }
    private val clockDimRunnable = Runnable {
        if (!clockShown) return@Runnable
        clockBright = false
        motionCamera.analyzer.pause(TRANSITION_GRACE_MS)
        setBrightness(clockDimLevel())
    }
    private val retryRunnable = Runnable { binding.webView.reload() }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onBatteryChanged(intent)
    }

    private val cameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else showToast(R.string.camera_denied)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityKioskBinding.inflate(layoutInflater)
        setContentView(binding.root)
        config = KioskConfig(this)

        setupWebView()
        setupFab()
        binding.errorView.setOnClickListener { binding.webView.reload() }
        binding.scrim.setOnClickListener { closePanel() }
        binding.addButton.setOnClickListener { withPin { showAddMenu() } }
        binding.settingsButton.setOnClickListener { openSettings() }
        motionCamera = MotionCamera(
            this, this,
            MotionAnalyzer(sensitivity = { config.sensitivity }, onMotion = ::onMotionDetected),
        )

        // Es un launcher: el botón atrás cierra el panel de apps o navega
        // dentro del dashboard, pero nunca sale.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    panelOpen -> closePanel()
                    binding.webView.canGoBack() -> binding.webView.goBack()
                }
            }
        })
        handleOpenSettings(intent)
        handleOpenUrl(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpenSettings(intent)
        handleOpenUrl(intent)
    }

    /**
     * Acceso directo del escritorio a una web. Solo se atiende si llega por el
     * alias no exportado, para que otras apps no abran webs en el kiosko.
     */
    private fun handleOpenUrl(intent: Intent?) {
        if (intent?.action != ACTION_OPEN_URL) return
        if (intent.component?.className != "$packageName.OpenWebLink") return
        val url = intent.data?.toString() ?: return
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        intent.action = null
        if (dimmed) wake()
        openWeb(url)
    }

    /** El widget sin configurar pide abrir los ajustes; pasan por el PIN como siempre. */
    private fun handleOpenSettings(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_SETTINGS, false) != true) return
        intent.removeExtra(EXTRA_OPEN_SETTINGS)
        binding.root.post { withPin { startActivity(Intent(this, SettingsActivity::class.java)) } }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Al girar cambian las columnas que caben y el sitio del botón.
        buildAppGrid()
        binding.root.post {
            placeFab()
            if (clockShown) layoutClock()
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        // Gestos de inicio y recientes fuera (solo si es propietaria del dispositivo).
        KioskLock.enter(this, config.panelItems)
        // Botón flotante para volver desde otras apps; se arranca ahora, en primer plano.
        ReturnBubbleService.start(this)
        buildAppGrid()
        binding.root.post { placeFab() }
        if (!showingWebLink()) loadDashboard()
        checkNewApps()
        // El intent del registro es "sticky": trae el estado de carga actual.
        ContextCompat.registerReceiver(
            this, batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )?.let { onBatteryChanged(it, force = true) }
    }

    override fun onPause() {
        unregisterReceiver(batteryReceiver)
        closePanel(animate = false)
        handler.removeCallbacks(dimRunnable)
        stopCamera()
        wake(reschedule = false)
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        motionCamera.shutdown()
        binding.webView.destroy()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (dimmed) {
            // El primer toque solo despierta la pantalla; no pulsa nada del panel.
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) wake()
            return true
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) scheduleDim()
        return super.dispatchTouchEvent(ev)
    }

    // ---------------------------------------------------------------- Panel

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        CookieManager.getInstance().setAcceptCookie(true)
        with(binding.webView) {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = false

                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                    pageFailed = false
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    if (!pageFailed) binding.errorView.visibility = View.GONE
                }

                override fun onReceivedError(
                    view: WebView, request: WebResourceRequest, error: WebResourceError,
                ) {
                    if (!request.isForMainFrame) return
                    pageFailed = true
                    binding.errorView.text = getString(
                        R.string.dashboard_error, loadedUrl ?: config.dashboardUrl, error.description,
                    )
                    binding.errorView.visibility = View.VISIBLE
                    // Home Assistant puede estar reiniciándose: reintentar solo.
                    handler.removeCallbacks(retryRunnable)
                    handler.postDelayed(retryRunnable, RETRY_DELAY_MS)
                }
            }
        }
    }

    private fun loadDashboard() {
        val url = config.dashboardUrl
        if (url != loadedUrl) {
            loadedUrl = url
            binding.webView.loadUrl(url)
        }
    }

    // ---------------------------------------------------------------- Panel de apps

    /**
     * Rellena la rejilla: «Inicio» si hay un enlace web abierto y los mosaicos
     * del usuario. El panel crece en altura con cada fila nueva.
     */
    private fun buildAppGrid() {
        val grid = binding.appGrid
        grid.removeAllViews()

        val tile = resources.getDimensionPixelSize(R.dimen.tile_size)
        val gap = resources.getDimensionPixelSize(R.dimen.tile_gap)
        val available = resources.displayMetrics.widthPixels - 2 * resources.getDimensionPixelSize(R.dimen.fab_margin)
        grid.columnCount = (available / (tile + 2 * gap)).coerceIn(1, 8)

        val inflater = LayoutInflater.from(this)
        fun addTile(setup: (ItemAppTileBinding) -> Unit) {
            val item = ItemAppTileBinding.inflate(inflater, grid, false)
            setup(item)
            item.root.layoutParams = GridLayout.LayoutParams().apply {
                width = tile
                height = tile
                setMargins(gap, gap, gap, gap)
            }
            grid.addView(item.root)
        }

        if (showingWebLink()) {
            addTile { item ->
                item.icon.setImageResource(R.drawable.ic_home)
                item.label.setText(R.string.tile_home)
                item.root.setOnClickListener { closePanel(); goHome() }
            }
        }

        val items = config.panelItems
        items.forEachIndexed { index, panelItem ->
            // Una app desinstalada no se muestra, pero se conserva por si vuelve.
            if (panelItem !is PanelItem.Web && !AppCatalog.isInstalled(this, panelItem.pkgOrNull()!!)) {
                return@forEachIndexed
            }
            // Webs sin icono guardado (añadidas sin red, o de versiones anteriores).
            if (panelItem is PanelItem.Web && WebIcons.cached(this, panelItem.url) == null &&
                iconRequests.add(panelItem.url)
            ) {
                fetchWebIcon(panelItem.url)
            }
            addTile { item ->
                item.icon.setImageDrawable(AppCatalog.icon(this, panelItem))
                item.label.text = AppCatalog.label(this, panelItem)
                item.root.setOnClickListener { openItem(panelItem) }
                item.root.setOnLongClickListener { withPin { editItem(index) }; true }
            }
        }

        // «Añadir» y «Ajustes» van en la barra inferior fija del panel.
    }

    private fun openSettings() {
        closePanel(animate = false)
        withPin { startActivity(Intent(this, SettingsActivity::class.java)) }
    }

    private fun PanelItem.pkgOrNull(): String? = when (this) {
        is PanelItem.App -> pkg
        is PanelItem.Shortcut -> pkg
        is PanelItem.Web -> null
    }

    private fun openItem(item: PanelItem) {
        when (item) {
            is PanelItem.App -> {
                val launch = packageManager.getLaunchIntentForPackage(item.pkg) ?: return
                closePanel(animate = false)
                startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            is PanelItem.Shortcut -> {
                closePanel(animate = false)
                try {
                    val launcherApps = getSystemService(LauncherApps::class.java)
                    launcherApps.startShortcut(item.pkg, item.id, null, null, Process.myUserHandle())
                } catch (e: Exception) {
                    // Solo la pantalla de inicio por defecto puede abrir atajos.
                    Log.w(TAG, "No se pudo abrir el atajo ${item.key}", e)
                    showToast(R.string.shortcut_needs_home)
                }
            }
            is PanelItem.Web -> openWeb(item.url)
        }
    }

    /** Abre una web dentro del kiosko; «Inicio» y la atenuación vuelven al dashboard. */
    private fun openWeb(url: String) {
        closePanel()
        loadedUrl = url
        binding.webView.loadUrl(url)
    }

    private fun showingWebLink() = loadedUrl != null && loadedUrl != config.dashboardUrl

    /** Vuelve al dashboard de Home Assistant desde un enlace web. */
    private fun goHome() {
        loadedUrl = null
        loadDashboard()
        binding.webView.clearHistory()
    }

    // ---------------------------------------------------------------- Edición del panel

    private fun showAddMenu() {
        val options = arrayOf(getString(R.string.add_app), getString(R.string.add_web))
        AlertDialog.Builder(this)
            .setTitle(R.string.tile_add)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showAppPicker()
                    1 -> showWebDialog()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showAppPicker() {
        val inPanel = config.panelItems.filterIsInstance<PanelItem.App>().map { it.pkg }.toSet()
        val apps = AppCatalog.launchableApps(this).filter { it.pkg !in inPanel }
        if (apps.isEmpty()) {
            showToast(R.string.no_more_apps)
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.add_app)
            .setAdapter(AppCatalog.appListAdapter(this, apps)) { _, which ->
                addPanelItem(PanelItem.App(apps[which].pkg))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showWebDialog() {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val name = EditText(this).apply { setHint(R.string.web_name_hint); setSingleLine() }
        val url = EditText(this).apply {
            setHint(R.string.web_url_hint)
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val form = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(name)
            addView(url)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.add_web)
            .setView(form)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                var address = url.text.toString().trim()
                if (address.isEmpty()) return@setPositiveButton
                if (!address.startsWith("http://") && !address.startsWith("https://")) {
                    address = "http://$address"
                }
                val label = name.text.toString().trim()
                    .ifEmpty { Uri.parse(address).host ?: address }
                addPanelItem(PanelItem.Web(address, label))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun addPanelItem(item: PanelItem) {
        val items = config.panelItems
        if (items.any { it.key == item.key }) {
            showToast(R.string.already_in_panel)
            return
        }
        config.panelItems = items + item
        KioskLock.enter(this, config.panelItems)
        buildAppGrid()
        if (item is PanelItem.Web) fetchWebIcon(item.url)
    }

    /** Busca el icono de la web en segundo plano y repinta el panel al tenerlo. */
    private fun fetchWebIcon(url: String) {
        Thread {
            if (WebIcons.fetch(applicationContext, url) != null) {
                runOnUiThread { if (!isDestroyed) buildAppGrid() }
            }
        }.start()
    }

    /** Pide al launcher un acceso directo que abre la web dentro del kiosko. */
    private fun pinToHomeScreen(item: PanelItem.Web) {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(this)) {
            showToast(R.string.pin_not_supported)
            return
        }
        val icon = WebIcons.cached(this, item.url)?.let { IconCompat.createWithBitmap(it) }
            ?: IconCompat.createWithResource(this, R.drawable.ic_web)
        // El alias no es exportado: solo los accesos directos de esta app llegan por él.
        val intent = Intent(ACTION_OPEN_URL, Uri.parse(item.url))
            .setClassName(this, "$packageName.OpenWebLink")
        val shortcut = ShortcutInfoCompat.Builder(this, "web_${abs(item.url.hashCode())}")
            .setShortLabel(item.label)
            .setIcon(icon)
            .setIntent(intent)
            .build()
        ShortcutManagerCompat.requestPinShortcut(this, shortcut, null)
    }

    /** Menú de un mosaico: moverlo, quitarlo y, si es una web, llevarla al escritorio. */
    private fun editItem(index: Int) {
        val items = config.panelItems.toMutableList()
        val item = items.getOrNull(index) ?: return
        val options = listOfNotNull(
            getString(R.string.move_left),
            getString(R.string.move_right),
            getString(R.string.remove),
            if (item is PanelItem.Web) getString(R.string.add_to_home) else null,
        ).toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(AppCatalog.label(this, item))
            .setItems(options) { _, which ->
                when (which) {
                    0 -> if (index > 0) items.add(index - 1, items.removeAt(index))
                    1 -> if (index < items.lastIndex) items.add(index + 1, items.removeAt(index))
                    2 -> {
                        items.removeAt(index)
                        if (item is PanelItem.Shortcut) forgetShortcut(item, items)
                    }
                    3 -> if (item is PanelItem.Web) pinToHomeScreen(item)
                }
                config.panelItems = items
                KioskLock.enter(this, items)
                buildAppGrid()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Desfija el atajo en Android y borra su icono guardado. */
    private fun forgetShortcut(removed: PanelItem.Shortcut, remaining: List<PanelItem>) {
        removed.iconFile?.let { java.io.File(filesDir, it).delete() }
        try {
            val stillPinned = remaining.filterIsInstance<PanelItem.Shortcut>()
                .filter { it.pkg == removed.pkg }.map { it.id }
            getSystemService(LauncherApps::class.java)
                .pinShortcuts(removed.pkg, stillPinned, Process.myUserHandle())
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo desfijar ${removed.key}", e)
        }
    }

    /** Ejecuta [action] tras pedir el PIN de ajustes, si hay uno. */
    private fun withPin(action: () -> Unit) {
        val pin = config.settingsPin
        if (pin.isEmpty()) {
            action()
            return
        }
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.pin_title)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (input.text.toString() == pin) action() else showToast(R.string.pin_wrong)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Pregunta si añadir al panel las apps instaladas desde la última vez. La
     * primera vez solo apunta las que hay.
     */
    private fun checkNewApps() {
        val launchable = AppCatalog.launchableApps(this)
        val now = launchable.map { it.pkg }.toSet()
        val known = config.knownPackages
        config.knownPackages = now
        if (known == null) return

        val inPanel = config.panelItems.filterIsInstance<PanelItem.App>().map { it.pkg }.toSet()
        val fresh = launchable.filter { it.pkg !in known && it.pkg !in inPanel }
        askToAdd(fresh)
    }

    private fun askToAdd(apps: List<AppCatalog.LaunchableApp>) {
        val app = apps.firstOrNull() ?: return
        AlertDialog.Builder(this)
            .setTitle(R.string.new_app_title)
            .setMessage(getString(R.string.new_app_message, app.label))
            .setPositiveButton(R.string.new_app_add) { _, _ ->
                addPanelItem(PanelItem.App(app.pkg))
                askToAdd(apps.drop(1))
            }
            .setNegativeButton(R.string.new_app_skip) { _, _ -> askToAdd(apps.drop(1)) }
            .setCancelable(false)
            .show()
    }

    private fun openPanel() {
        if (panelOpen) return
        panelOpen = true
        buildAppGrid()
        val panel = binding.appPanel
        binding.scrim.alpha = 0f
        binding.scrim.visibility = View.VISIBLE
        binding.scrim.animate().alpha(1f).setDuration(PANEL_ANIM_MS).start()
        binding.fab.animate().alpha(0f).setDuration(PANEL_ANIM_MS).start()
        panel.visibility = View.INVISIBLE
        // Esperar a que el panel se mida para saber cuánto tiene que subir.
        panel.post {
            panel.translationY = panel.height.toFloat()
            panel.visibility = View.VISIBLE
            panel.animate().translationY(0f).setDuration(PANEL_ANIM_MS).start()
        }
    }

    private fun closePanel(animate: Boolean = true) {
        if (!panelOpen) return
        panelOpen = false
        val panel = binding.appPanel
        val hide = {
            panel.visibility = View.GONE
            binding.scrim.visibility = View.GONE
        }
        binding.fab.animate().alpha(FAB_IDLE_ALPHA).setDuration(if (animate) PANEL_ANIM_MS else 0).start()
        if (!animate) {
            panel.animate().cancel()
            binding.scrim.animate().cancel()
            hide()
            return
        }
        binding.scrim.animate().alpha(0f).setDuration(PANEL_ANIM_MS).start()
        panel.animate().translationY(panel.height.toFloat()).setDuration(PANEL_ANIM_MS)
            .withEndAction(hide).start()
    }

    /**
     * Un toque en el botón flotante abre el panel; arrastrarlo lo mueve y guarda
     * la posición.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun setupFab() {
        val fab = binding.fab
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0f
        var startY = 0f
        var dragging = false

        fab.setOnClickListener { openPanel() }
        fab.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX; downY = ev.rawY
                    startX = v.x; startY = v.y
                    dragging = false
                    v.alpha = 1f
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        v.x = (startX + dx).coerceIn(0f, maxFabX())
                        v.y = (startY + dy).coerceIn(0f, maxFabY())
                    }
                }
                MotionEvent.ACTION_UP -> {
                    v.alpha = FAB_IDLE_ALPHA
                    if (dragging) {
                        config.fabPosition = (v.x / maxFabX()) to (v.y / maxFabY())
                    } else {
                        v.performClick()
                    }
                }
                MotionEvent.ACTION_CANCEL -> v.alpha = FAB_IDLE_ALPHA
            }
            true
        }
    }

    /** Coloca el botón donde se dejó, o abajo a la derecha la primera vez. */
    private fun placeFab() {
        val (fx, fy) = config.fabPosition
        val margin = resources.getDimensionPixelSize(R.dimen.fab_margin).toFloat()
        binding.fab.x = if (fx < 0) maxFabX() - margin else fx * maxFabX()
        binding.fab.y = if (fy < 0) maxFabY() - margin else fy * maxFabY()
    }

    private fun maxFabX() = (binding.root.width - binding.fab.width).toFloat().coerceAtLeast(1f)
    private fun maxFabY() = (binding.root.height - binding.fab.height).toFloat().coerceAtLeast(1f)

    // ---------------------------------------------------------------- Carga y atenuación

    private fun onBatteryChanged(intent: Intent, force: Boolean = false) {
        val nowPlugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        if (nowPlugged == plugged && !force) return
        plugged = nowPlugged

        if (plugged) {
            // Enchufada: la pantalla no se apaga sola; la atenuamos nosotros.
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            startCamera()
        } else {
            // Con batería: sin cámara; se atenúa por tiempo sin toques y después
            // Android apaga la pantalla como siempre.
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            stopCamera()
            // El reloj en reposo es solo enchufada: vuelve el panel y luego se atenúa normal.
            if (clockShown) wake(reschedule = false)
        }
        scheduleDim()
    }

    private fun scheduleDim() {
        handler.removeCallbacks(dimRunnable)
        handler.postDelayed(dimRunnable, config.idleSeconds * 1000L)
    }

    private fun dim() {
        if (dimmed) return
        dimmed = true
        closePanel(animate = false)
        // En reposo, el kiosko vuelve siempre al dashboard.
        if (showingWebLink()) goHome()
        // La luz de la pantalla cambia lo que ve la cámara: no es presencia.
        motionCamera.analyzer.pause(TRANSITION_GRACE_MS)
        if (plugged && config.idleClock) {
            showClock()
            return
        }
        val percent = config.dimPercent
        // Capa negra encima de todo: oscurece en proporción al brillo que haya,
        // sea cual sea el del sistema. 0 % = además retroiluminación al mínimo;
        // la ventana sigue activa para que la cámara pueda detectar presencia.
        binding.dimOverlay.alpha = 1f - percent / 100f
        binding.dimOverlay.visibility = View.VISIBLE
        if (percent == 0) setBrightness(0f)
    }

    private fun wake(reschedule: Boolean = true) {
        if (dimmed) {
            dimmed = false
            motionCamera.analyzer.pause(TRANSITION_GRACE_MS)
            binding.dimOverlay.visibility = View.GONE
            hideClock()
            setBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        }
        if (reschedule) scheduleDim()
    }

    private fun setBrightness(value: Float) {
        window.attributes = window.attributes.apply { screenBrightness = value }
    }

    private fun onMotionDetected() {
        runOnUiThread {
            if (!plugged) return@runOnUiThread
            when {
                !dimmed -> scheduleDim()
                // Con el reloj en reposo, la presencia solo sube el brillo; un toque vuelve al panel.
                clockShown -> brightenClock()
                else -> wake()
            }
        }
    }

    // ---------------------------------------------------------------- Reloj en reposo

    private fun showClock() {
        clockShown = true
        clockBright = false
        layoutClock()
        binding.idleClock.visibility = View.VISIBLE
        setBrightness(clockDimLevel())
    }

    private fun hideClock() {
        if (!clockShown) return
        clockShown = false
        clockBright = false
        handler.removeCallbacks(clockDimRunnable)
        binding.idleClock.visibility = View.GONE
    }

    /** Presencia delante: el reloj sube de brillo un rato y luego vuelve a bajar solo. */
    private fun brightenClock() {
        handler.removeCallbacks(clockDimRunnable)
        handler.postDelayed(clockDimRunnable, CLOCK_BRIGHT_MS)
        if (clockBright) return
        clockBright = true
        motionCamera.analyzer.pause(TRANSITION_GRACE_MS)
        setBrightness((clockDimLevel() + CLOCK_BRIGHT_BOOST).coerceAtMost(1f))
    }

    private fun clockDimLevel() = config.clockBrightness / 100f

    /** Tamaños proporcionales al lado corto de la pantalla, para que valga en vertical y en horizontal. */
    private fun layoutClock() {
        val metrics = resources.displayMetrics
        val side = minOf(binding.root.width, binding.root.height).takeIf { it > 0 }
            ?: minOf(metrics.widthPixels, metrics.heightPixels)
        val analog = config.clockStyle == ClockStyle.ANALOG
        binding.analogClock.visibility = if (analog) View.VISIBLE else View.GONE
        binding.digitalClock.visibility = if (analog) View.GONE else View.VISIBLE
        binding.analogClock.layoutParams = binding.analogClock.layoutParams.apply {
            width = (side * 0.62f).toInt()
            height = width
        }
        binding.digitalClock.setTextSize(TypedValue.COMPLEX_UNIT_PX, side * 0.30f)
        binding.clockDate.setTextSize(TypedValue.COMPLEX_UNIT_PX, side * 0.045f)
        (binding.clockDate.layoutParams as ViewGroup.MarginLayoutParams).topMargin =
            (side * if (analog) 0.06f else 0.02f).toInt()
        binding.clockDate.requestLayout()
    }

    // ---------------------------------------------------------------- Cámara

    private fun startCamera() {
        if (!plugged) return
        if (!motionCamera.hasPermission()) {
            if (!askedCameraPermission) {
                askedCameraPermission = true
                cameraPermission.launch(Manifest.permission.CAMERA)
            }
            return
        }
        motionCamera.start(stillWanted = { plugged }, onError = { showToast(R.string.camera_error) })
    }

    private fun stopCamera() = motionCamera.stop()

    // ---------------------------------------------------------------- Utilidades

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun showToast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_SHORT).show()

    companion object {
        /** Extra del widget: abrir los ajustes al entrar. */
        const val EXTRA_OPEN_SETTINGS = "dev.homekiosk.extra.OPEN_SETTINGS"
        /** Acción de los accesos directos de escritorio a una web. */
        const val ACTION_OPEN_URL = "dev.homekiosk.action.OPEN_URL"
        private const val TAG = "HomeKiosk"
        private const val RETRY_DELAY_MS = 15_000L
        private const val PANEL_ANIM_MS = 220L
        private const val FAB_IDLE_ALPHA = 0.55f
        /** Tras atenuar o encender, tiempo en que la cámara no cuenta movimiento. */
        private const val TRANSITION_GRACE_MS = 2_000L
        /** Cuánto se queda el reloj con el brillo subido tras la última presencia. */
        private const val CLOCK_BRIGHT_MS = 10_000L
        /** Cuánto sube el brillo del reloj con presencia (fracción del máximo). */
        private const val CLOCK_BRIGHT_BOOST = 0.4f
    }
}
