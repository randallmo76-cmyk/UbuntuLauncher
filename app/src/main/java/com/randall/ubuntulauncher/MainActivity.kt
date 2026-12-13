package com.randall.ubuntulauncher

import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.StatFs
import android.provider.Settings
import android.text.InputType
import android.view.DragEvent
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.roundToInt

data class AppItem(
    val label: String,
    val packageName: String,
    val icon: Drawable,
    val shortcutId: String? = null,
    val webUrl: String? = null
) {
    // Identificador único: app sola, app + acceso directo, o página web
    val key: String
        get() = when {
            webUrl != null -> "web:" + Uri.encode(webUrl)
            shortcutId != null -> "$packageName/$shortcutId"
            else -> packageName
        }
}

data class WebPage(val name: String, val url: String)

class MainActivity : AppCompatActivity() {

    // Clima: cambie estas 3 líneas si quiere otra ciudad
    private val weatherLat = 9.85
    private val weatherLon = -83.94
    private val weatherCity = "El Guarco"

    private lateinit var appGrid: RecyclerView
    private lateinit var pageAdapter: PageAdapter
    private lateinit var backCallback: OnBackPressedCallback
    private lateinit var dockContainer: LinearLayout
    private lateinit var homeScroll: View
    private lateinit var quickRow: RecyclerView
    private lateinit var quickDrop: RecyclerView
    private lateinit var quickDropBar: View
    private lateinit var quickAdapter: QuickAdapter
    private lateinit var quickStore: QuickStore
    private lateinit var allApps: MutableList<AppItem>
    private lateinit var doubleTapDetector: GestureDetector
    private val dockPackages = mutableListOf<String>()
    private val quickKeys = mutableListOf<String>()
    private val failedFavicons = mutableSetOf<String>()
    private val uiHandler = Handler(Looper.getMainLooper())
    private var dragFromDock: AppItem? = null
    private var edgeDirection = 0
    private var lastWeatherTime = 0L
    private val edgeRunnable = object : Runnable {
        override fun run() {
            if (edgeDirection != 0) {
                scrollPage(edgeDirection)
                uiHandler.postDelayed(this, 900)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        allApps = applySavedOrder(loadApps()).toMutableList()

        // Ventanas: cada página tiene 24 íconos y se pasa hacia abajo
        appGrid = findViewById(R.id.appGrid)
        appGrid.setPadding(0, 0, 0, 0)
        appGrid.layoutManager = LinearLayoutManager(this, RecyclerView.VERTICAL, false)
        pageAdapter = PageAdapter(
            allApps.chunked(24),
            { openApp(it) },
            { view, app -> startDrag(view, app) },
            { dragged, target -> swapApps(dragged, target) }
        )
        appGrid.adapter = pageAdapter
        PagerSnapHelper().attachToRecyclerView(appGrid)
        appGrid.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                applyFlyEffect(rv)
            }
        })

        // Franjas para cambiar de ventana mientras se arrastra
        setupEdge(findViewById(R.id.edgeUp), -1)
        setupEdge(findViewById(R.id.edgeDown), 1)

        // Dock editable
        dockContainer = findViewById(R.id.dockApps)
        loadDock()
        renderDock()
        setupDockDrop(findViewById(R.id.dockColumn))

        // Pantalla principal
        homeScroll = findViewById(R.id.homeScroll)
        quickRow = findViewById(R.id.quickRow)
        quickDrop = findViewById(R.id.quickDrop)
        quickDropBar = findViewById(R.id.quickDropBar)
        findViewById<TextView>(R.id.weatherCity).text = weatherCity
        initQuickBar()

        findViewById<TextView>(R.id.btnShowApps).setOnClickListener {
            setDrawerVisible(appGrid.visibility != View.VISIBLE)
        }

        findViewById<ImageView>(R.id.btnExit).setOnClickListener { showExitDialog() }
        findViewById<TextView>(R.id.btnWeb).setOnClickListener { showWebMenu() }

        backCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = hideGrid()
        }
        onBackPressedDispatcher.addCallback(this, backCallback)

        // Doble toque en una zona sin íconos: apagar pantalla
        doubleTapDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!isOverIcon(e.rawX, e.rawY)) lockScreen()
                return true
            }
        })

        fetchMissingFavicons(loadWebs())
    }

    override fun onResume() {
        super.onResume()
        refreshShortcutsIfChanged()
        refreshGreeting()
        refreshStatus()
        refreshWeather()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        doubleTapDetector.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    // ---------- Accesos rápidos (carrusel horizontal) ----------

    private fun initQuickBar() {
        quickStore = QuickStore(this)
        quickAdapter = QuickAdapter(
            { openApp(it) },
            { app, pos -> showQuickMenu(app, pos) },
            { showAppPicker("Agregar acceso rápido") { addQuick(it) } },
            { pos, dragged -> dropOnCard(pos, dragged) },
            { dragged -> addQuick(dragged) }
        )
        quickRow.layoutManager = LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
        quickRow.adapter = quickAdapter
        // La copia de la barra (visible al arrastrar desde el cajón) usa los mismos datos
        quickDrop.layoutManager = LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
        quickDrop.adapter = quickAdapter

        // Soltar en un hueco de la barra = agregar al final
        setupQuickDropZone(quickRow, quickRow, false)
        setupQuickDropZone(quickDrop, quickDrop, false)
        setupQuickDropZone(quickDropBar, null, true)

        refreshQuick()
    }

    private fun refreshQuick() {
        val saved = quickStore.load()
        quickKeys.clear()
        if (saved == null) {
            // Primera vez: WhatsApp, Gmail, Mensajes, Teléfono, Cámara y Chrome
            val defaults = QuickStore.defaults(allApps)
            quickKeys.addAll(defaults)
            quickStore.save(defaults)
        } else {
            quickKeys.addAll(saved)
        }
        quickKeys.retainAll(allApps.map { it.key }.toSet())
        quickAdapter.submit(quickKeys.mapNotNull { k -> allApps.firstOrNull { it.key == k } })
    }

    private fun saveQuick() {
        quickStore.save(quickKeys)
    }

    private fun setupQuickDropZone(zone: View, rv: RecyclerView?, hideOnEnd: Boolean) {
        zone.setOnDragListener { v, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> event.localState is AppItem
                DragEvent.ACTION_DRAG_LOCATION -> {
                    if (rv != null) quickAdapter.scroller.update(rv, event.x)
                    true
                }
                DragEvent.ACTION_DRAG_EXITED -> {
                    quickAdapter.scroller.stop()
                    true
                }
                DragEvent.ACTION_DROP -> {
                    quickAdapter.scroller.stop()
                    (event.localState as? AppItem)?.let { addQuick(it) }
                    true
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    quickAdapter.scroller.stop()
                    if (hideOnEnd) v.visibility = View.GONE
                    true
                }
                else -> true
            }
        }
    }

    private fun showQuickMenu(app: AppItem, pos: Int) {
        AlertDialog.Builder(this)
            .setTitle(app.label)
            .setItems(arrayOf("Cambiar aplicación", "Eliminar de la barra")) { _, which ->
                if (which == 0) {
                    showAppPicker("Cambiar por...") { replaceAt(pos, it) }
                } else {
                    removeAt(pos)
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showAppPicker(title: String, onPick: (AppItem) -> Unit) {
        val candidates = allApps
            .filter { it.key !in quickKeys }
            .sortedBy { it.label.lowercase() }
        if (candidates.isEmpty()) {
            Toast.makeText(this, "No hay más apps para agregar", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = candidates.map { it.label }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(labels) { _, which -> onPick(candidates[which]) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // Agrega al final de la barra
    private fun addQuick(app: AppItem) {
        if (quickKeys.contains(app.key)) {
            Toast.makeText(this, "${app.label} ya está en la barra", Toast.LENGTH_SHORT).show()
            return
        }
        quickKeys.add(app.key)
        saveQuick()
        quickAdapter.add(app)
        quickRow.smoothScrollToPosition(quickKeys.size)
    }

    // Soltar una app sobre una tarjeta: la reemplaza, sin mover las demás
    private fun dropOnCard(pos: Int, dragged: AppItem) {
        if (pos !in quickKeys.indices) return
        if (quickKeys[pos] == dragged.key) return
        replaceAt(pos, dragged)
    }

    private fun replaceAt(pos: Int, app: AppItem) {
        if (pos !in quickKeys.indices) return
        if (quickKeys.contains(app.key)) {
            Toast.makeText(this, "${app.label} ya está en la barra", Toast.LENGTH_SHORT).show()
            return
        }
        quickKeys[pos] = app.key
        saveQuick()
        quickAdapter.change(pos, app)
    }

    private fun removeAt(pos: Int) {
        if (pos !in quickKeys.indices) return
        quickKeys.removeAt(pos)
        saveQuick()
        quickAdapter.removeAt(pos)
    }

    // ---------- Pantalla principal ----------

    private fun setDrawerVisible(visible: Boolean) {
        appGrid.visibility = if (visible) View.VISIBLE else View.GONE
        homeScroll.visibility = if (visible) View.GONE else View.VISIBLE
        backCallback.isEnabled = visible
    }

    private fun refreshGreeting() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val text = when {
            hour < 12 -> "Buenos días"
            hour < 18 -> "Buenas tardes"
            else -> "Buenas noches"
        }
        findViewById<TextView>(R.id.greeting).text = text
    }

    private fun gb(bytes: Long): String = "%.1f".format(bytes / 1073741824.0)

    private fun refreshStatus() {
        // Batería
        val bi = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = bi?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = bi?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        val batPct = if (level >= 0 && scale > 0) level * 100 / scale else 0
        findViewById<TextView>(R.id.batText).text =
            "🔋 Batería  $batPct%" + (if (charging) "  ⚡ cargando" else "")
        findViewById<ProgressBar>(R.id.batBar).progress = batPct

        // Memoria
        val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val ramUsed = mi.totalMem - mi.availMem
        val ramPct = (ramUsed * 100 / mi.totalMem).toInt()
        findViewById<TextView>(R.id.ramText).text =
            "🧠 Memoria  ${gb(ramUsed)} / ${gb(mi.totalMem)} GB"
        findViewById<ProgressBar>(R.id.ramBar).progress = ramPct

        // Almacenamiento
        val st = StatFs(Environment.getDataDirectory().path)
        val total = st.totalBytes
        val used = total - st.availableBytes
        val stoPct = (used * 100 / total).toInt()
        findViewById<TextView>(R.id.stoText).text =
            "💾 Almacenamiento  ${gb(used)} / ${gb(total)} GB"
        findViewById<ProgressBar>(R.id.stoBar).progress = stoPct
    }

    private fun weatherInfo(code: Int): Pair<String, String> = when (code) {
        0 -> Pair("☀️", "Despejado")
        1, 2 -> Pair("⛅", "Parcialmente nublado")
        3 -> Pair("☁️", "Nublado")
        45, 48 -> Pair("🌫️", "Niebla")
        51, 53, 55, 56, 57 -> Pair("🌦️", "Llovizna")
        61, 63, 65, 66, 67 -> Pair("🌧️", "Lluvia")
        71, 73, 75, 77 -> Pair("❄️", "Nieve")
        80, 81, 82 -> Pair("🌧️", "Chubascos")
        85, 86 -> Pair("❄️", "Chubascos de nieve")
        95, 96, 99 -> Pair("⛈️", "Tormenta")
        else -> Pair("🌡️", "Clima")
    }

    private fun refreshWeather() {
        val now = System.currentTimeMillis()
        if (now - lastWeatherTime < 20 * 60 * 1000) return
        lastWeatherTime = now
        thread {
            try {
                val url = URL(
                    "https://api.open-meteo.com/v1/forecast?latitude=$weatherLat&longitude=$weatherLon" +
                            "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m" +
                            "&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1"
                )
                val conn = url.openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                val json = JSONObject(body)
                val cur = json.getJSONObject("current")
                val daily = json.getJSONObject("daily")
                val temp = cur.getDouble("temperature_2m").roundToInt()
                val hum = cur.getInt("relative_humidity_2m")
                val wind = cur.getDouble("wind_speed_10m").roundToInt()
                val code = cur.getInt("weather_code")
                val max = daily.getJSONArray("temperature_2m_max").getDouble(0).roundToInt()
                val min = daily.getJSONArray("temperature_2m_min").getDouble(0).roundToInt()
                val info = weatherInfo(code)

                runOnUiThread {
                    findViewById<TextView>(R.id.weatherIcon).text = info.first
                    findViewById<TextView>(R.id.weatherTemp).text = "$temp°"
                    findViewById<TextView>(R.id.weatherDesc).text = info.second
                    findViewById<TextView>(R.id.weatherExtra).text =
                        "Máx $max° · Mín $min° · 💧$hum% · 💨$wind km/h"
                }
            } catch (e: Exception) {
                lastWeatherTime = 0L
                runOnUiThread {
                    findViewById<TextView>(R.id.weatherDesc).text = "Sin conexión"
                }
            }
        }
    }

    // ---------- Páginas web ----------

    private fun loadWebs(): List<WebPage> {
        val raw = getSharedPreferences("launcher", MODE_PRIVATE).getString("webs", null)
            ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                WebPage(o.getString("n"), o.getString("u"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveWebs(list: List<WebPage>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("n", it.name).put("u", it.url)) }
        getSharedPreferences("launcher", MODE_PRIVATE)
            .edit()
            .putString("webs", arr.toString())
            .apply()
    }

    private fun showWebMenu() {
        AlertDialog.Builder(this)
            .setTitle("Páginas web")
            .setItems(arrayOf("Agregar página web", "Quitar página web")) { _, which ->
                if (which == 0) showAddWebDialog() else showRemoveWebDialog()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showAddWebDialog() {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(pad, pad / 2, pad, 0)
        val name = EditText(this)
        name.hint = "Nombre (ejemplo: Gmail)"
        val url = EditText(this)
        url.hint = "Dirección (ejemplo: mail.google.com)"
        url.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        box.addView(name)
        box.addView(url)
        AlertDialog.Builder(this)
            .setTitle("Agregar página web")
            .setView(box)
            .setPositiveButton("Agregar") { _, _ ->
                addWeb(name.text.toString(), url.text.toString())
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun addWeb(nameRaw: String, urlRaw: String) {
        var url = urlRaw.trim()
        if (url.isEmpty()) {
            Toast.makeText(this, "Escriba la dirección de la página", Toast.LENGTH_SHORT).show()
            return
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
        val name = nameRaw.trim().ifEmpty { Uri.parse(url).host ?: url }
        val list = loadWebs().toMutableList()
        if (list.any { it.url == url }) {
            Toast.makeText(this, "Esa página ya está agregada", Toast.LENGTH_SHORT).show()
            return
        }
        list.add(WebPage(name, url))
        saveWebs(list)
        rebuildApps()
        fetchMissingFavicons(list)
        Toast.makeText(this, "Agregada: $name", Toast.LENGTH_SHORT).show()
    }

    private fun showRemoveWebDialog() {
        val webs = loadWebs()
        if (webs.isEmpty()) {
            Toast.makeText(this, "Todavía no hay páginas agregadas", Toast.LENGTH_SHORT).show()
            return
        }
        val names = webs.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Quitar página web")
            .setItems(names) { _, which ->
                val list = webs.toMutableList()
                list.removeAt(which)
                saveWebs(list)
                rebuildApps()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun faviconFile(url: String): File {
        val host = Uri.parse(url).host ?: "sitio"
        return File(cacheDir, "fav_$host.png")
    }

    private fun letterIcon(label: String): Drawable {
        val size = 192
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.parseColor("#E95420")
        canvas.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), 48f, 48f, paint)
        paint.color = Color.WHITE
        paint.textSize = 110f
        paint.textAlign = Paint.Align.CENTER
        val letter = label.trim().take(1).uppercase().ifEmpty { "?" }
        val y = size / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(letter, size / 2f, y, paint)
        return BitmapDrawable(resources, bmp)
    }

    private fun faviconTile(fav: Bitmap): Drawable {
        val size = 192
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.WHITE
        canvas.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), 48f, 48f, paint)
        val scaled = Bitmap.createScaledBitmap(fav, 112, 112, true)
        canvas.drawBitmap(scaled, (size - 112) / 2f, (size - 112) / 2f, null)
        return BitmapDrawable(resources, bmp)
    }

    private fun webIcon(label: String, url: String): Drawable {
        val f = faviconFile(url)
        if (f.exists()) {
            val fav = BitmapFactory.decodeFile(f.path)
            if (fav != null) return faviconTile(fav)
        }
        return letterIcon(label)
    }

    private fun fetchMissingFavicons(webs: List<WebPage>) {
        val missing = webs.filter { !faviconFile(it.url).exists() && it.url !in failedFavicons }
        if (missing.isEmpty()) return
        thread {
            var changed = false
            for (w in missing) {
                try {
                    val host = Uri.parse(w.url).host ?: continue
                    val conn = URL("https://www.google.com/s2/favicons?domain=$host&sz=128")
                        .openConnection() as HttpURLConnection
                    conn.connectTimeout = 6000
                    conn.readTimeout = 6000
                    val bytes = conn.inputStream.use { it.readBytes() }
                    conn.disconnect()
                    if (bytes.isNotEmpty()) {
                        faviconFile(w.url).writeBytes(bytes)
                        changed = true
                    } else {
                        failedFavicons.add(w.url)
                    }
                } catch (e: Exception) {
                    failedFavicons.add(w.url)
                }
            }
            if (changed) runOnUiThread { rebuildApps() }
        }
    }

    // ---------- Apagar pantalla ----------

    private fun iconViews(): List<View> {
        val list = mutableListOf<View>()
        for (i in 0 until dockContainer.childCount) list.add(dockContainer.getChildAt(i))
        list.add(findViewById<View>(R.id.btnExit))
        list.add(findViewById<View>(R.id.btnShowApps))
        list.add(findViewById<View>(R.id.btnWeb))
        if (homeScroll.visibility == View.VISIBLE) {
            for (i in 0 until quickRow.childCount) list.add(quickRow.getChildAt(i))
        }
        if (appGrid.visibility == View.VISIBLE) {
            for (i in 0 until appGrid.childCount) {
                val pageGrid = appGrid.getChildAt(i).findViewById<RecyclerView>(R.id.pageGrid) ?: continue
                for (j in 0 until pageGrid.childCount) list.add(pageGrid.getChildAt(j))
            }
        }
        return list
    }

    private fun isOverIcon(x: Float, y: Float): Boolean {
        val loc = IntArray(2)
        return iconViews().any { v ->
            v.getLocationOnScreen(loc)
            x >= loc[0] && x <= loc[0] + v.width && y >= loc[1] && y <= loc[1] + v.height
        }
    }

    private fun lockScreen() {
        val dpm = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = ComponentName(this, ScreenOffAdminReceiver::class.java)
        if (dpm.isAdminActive(admin)) {
            dpm.lockNow()
        } else {
            val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
                .putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "Necesario para apagar la pantalla con doble toque."
                )
            startActivity(intent)
        }
    }

    // ---------- Orden de los íconos ----------

    private fun applySavedOrder(apps: List<AppItem>): List<AppItem> {
        val saved = getSharedPreferences("launcher", MODE_PRIVATE).getString("order", null)
            ?: return apps
        val byKey = apps.associateBy { it.key }
        val ordered = saved.split(",").filter { it.isNotEmpty() }.mapNotNull { byKey[it] }
        val orderedKeys = ordered.map { it.key }.toSet()
        val rest = apps.filter { it.key !in orderedKeys }
        return ordered + rest
    }

    private fun saveOrder() {
        getSharedPreferences("launcher", MODE_PRIVATE)
            .edit()
            .putString("order", allApps.joinToString(",") { it.key })
            .apply()
    }

    private fun swapApps(a: AppItem, b: AppItem) {
        if (a.key == b.key) return
        val i = allApps.indexOfFirst { it.key == a.key }
        val j = allApps.indexOfFirst { it.key == b.key }
        if (i < 0 || j < 0) return
        val tmp = allApps[i]
        allApps[i] = allApps[j]
        allApps[j] = tmp
        saveOrder()
        pageAdapter.update(allApps.chunked(24))
        appGrid.post { applyFlyEffect(appGrid) }
    }

    private fun scrollPage(direction: Int) {
        val lm = appGrid.layoutManager as LinearLayoutManager
        var current = lm.findFirstCompletelyVisibleItemPosition()
        if (current < 0) current = lm.findFirstVisibleItemPosition()
        val last = (appGrid.adapter?.itemCount ?: 1) - 1
        val target = (current + direction).coerceIn(0, last)
        appGrid.smoothScrollToPosition(target)
    }

    private fun setupEdge(edge: View, direction: Int) {
        edge.setOnDragListener { v, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> event.localState is AppItem
                DragEvent.ACTION_DRAG_ENTERED -> {
                    edgeDirection = direction
                    uiHandler.removeCallbacks(edgeRunnable)
                    uiHandler.postDelayed(edgeRunnable, 400)
                    true
                }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DROP -> {
                    edgeDirection = 0
                    uiHandler.removeCallbacks(edgeRunnable)
                    true
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    edgeDirection = 0
                    uiHandler.removeCallbacks(edgeRunnable)
                    v.visibility = View.GONE
                    true
                }
                else -> true
            }
        }
    }

    // ---------- Dock ----------

    private fun loadDock() {
        val saved = getSharedPreferences("launcher", MODE_PRIVATE).getString("dock", null)
        dockPackages.clear()
        if (saved == null) {
            dockPackages.addAll(allApps.take(5).map { it.key })
        } else {
            dockPackages.addAll(saved.split(",").filter { it.isNotEmpty() })
        }
        val installed = allApps.map { it.key }.toSet()
        dockPackages.retainAll(installed)
    }

    private fun saveDock() {
        getSharedPreferences("launcher", MODE_PRIVATE)
            .edit()
            .putString("dock", dockPackages.joinToString(","))
            .apply()
    }

    private fun renderDock() {
        dockContainer.removeAllViews()
        val size = (48 * resources.displayMetrics.density).toInt()
        dockPackages.forEach { k ->
            val app = allApps.firstOrNull { it.key == k } ?: return@forEach
            val iv = ImageView(this)
            iv.setImageDrawable(app.icon)
            iv.layoutParams = LinearLayout.LayoutParams(size, size).apply { bottomMargin = size / 4 }
            iv.setOnClickListener { openApp(app) }
            // Pulsación larga: arrastrar el ícono (por ejemplo, a los accesos rápidos)
            iv.setOnLongClickListener {
                startDrag(iv, app, true)
                true
            }
            dockContainer.addView(iv)
        }
    }

    private fun confirmRemove(app: AppItem) {
        AlertDialog.Builder(this)
            .setTitle(app.label)
            .setItems(arrayOf("Quitar del dock")) { _, _ ->
                dockPackages.remove(app.key)
                saveDock()
                renderDock()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun addToDock(app: AppItem) {
        if (dockPackages.contains(app.key)) {
            Toast.makeText(this, "${app.label} ya está en el dock", Toast.LENGTH_SHORT).show()
            return
        }
        dockPackages.add(app.key)
        saveDock()
        renderDock()
    }

    // Empieza a arrastrar un ícono (desde el cajón o desde el dock)
    private fun startDrag(view: View, app: AppItem, fromDock: Boolean = false) {
        val drawerOpen = appGrid.visibility == View.VISIBLE
        val up = findViewById<View>(R.id.edgeUp)
        val down = findViewById<View>(R.id.edgeDown)
        if (drawerOpen) {
            // Con el cajón abierto se oculta la pantalla principal:
            // se muestra una copia de la barra de accesos rápidos para soltar ahí
            up.visibility = View.VISIBLE
            down.visibility = View.VISIBLE
            quickDropBar.visibility = View.VISIBLE
        }
        dragFromDock = if (fromDock) app else null
        val data = ClipData.newPlainText("app", app.key)
        val started = view.startDragAndDrop(data, View.DragShadowBuilder(view), app, 0)
        if (!started) {
            up.visibility = View.GONE
            down.visibility = View.GONE
            quickDropBar.visibility = View.GONE
            dragFromDock = null
        }
    }

    private fun setupDockDrop(column: View) {
        column.setOnDragListener { v, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> event.localState is AppItem
                DragEvent.ACTION_DRAG_ENTERED -> {
                    v.setBackgroundColor(Color.parseColor("#CC4D2A1F"))
                    true
                }
                DragEvent.ACTION_DRAG_EXITED -> {
                    v.setBackgroundColor(Color.parseColor("#CC1A1A1A"))
                    true
                }
                DragEvent.ACTION_DROP -> {
                    v.setBackgroundColor(Color.parseColor("#CC1A1A1A"))
                    // Si el ícono venía del propio dock, soltarlo aquí no hace nada
                    if (dragFromDock == null) {
                        (event.localState as? AppItem)?.let { addToDock(it) }
                    }
                    true
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    v.setBackgroundColor(Color.parseColor("#CC1A1A1A"))
                    val source = dragFromDock
                    dragFromDock = null
                    // Un ícono del dock que no se soltó en ningún sitio: ofrecer quitarlo
                    if (source != null && !event.result) confirmRemove(source)
                    true
                }
                else -> true
            }
        }
    }

    // ---------- Efecto 3D ----------

    private fun applyFlyEffect(rv: RecyclerView) {
        val h = rv.height.toFloat()
        if (h == 0f) return
        val tilt = 55f // si se ve al revés, cámbielo a -55f
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i)
            val p = (child.top / h).coerceIn(-1f, 1f)
            val a = abs(p)
            child.pivotX = child.width / 2f
            child.pivotY = child.height / 2f
            child.cameraDistance = 12000f * resources.displayMetrics.density
            child.rotationX = p * tilt
            child.scaleX = 1f - 0.2f * a
            child.scaleY = 1f - 0.2f * a
            child.translationY = -p * h * 0.15f
            child.translationZ = (1f - a) * 20f
            child.alpha = 1f
        }
    }

    // ---------- Resto ----------

    private fun hideGrid() {
        setDrawerVisible(false)
    }

    private fun showExitDialog() {
        val options = arrayOf("Abrir Android normal (temporal)", "Cambiar launcher predeterminado")
        AlertDialog.Builder(this)
            .setTitle("Salir del launcher")
            .setItems(options) { _, which ->
                if (which == 0) openOtherHome() else startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun openOtherHome() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val other = packageManager.queryIntentActivities(intent, 0)
            .firstOrNull { it.activityInfo.packageName != packageName }
        if (other != null) {
            val launch = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .setClassName(other.activityInfo.packageName, other.activityInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launch)
        }
    }

    // Accesos directos (páginas web, notas, etc.) fijados en este launcher
    private fun loadShortcuts(): List<AppItem> {
        val out = mutableListOf<AppItem>()
        try {
            val la = getSystemService(LAUNCHER_APPS_SERVICE) as LauncherApps
            if (la.hasShortcutHostPermission()) {
                val query = LauncherApps.ShortcutQuery()
                    .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
                val list = la.getShortcuts(query, Process.myUserHandle()) ?: emptyList()
                for (s in list) {
                    if (!s.isEnabled) continue
                    val icon = la.getShortcutIconDrawable(s, resources.displayMetrics.densityDpi)
                        ?: continue
                    val label = s.shortLabel?.toString() ?: s.id
                    out.add(AppItem(label, s.`package`, icon, s.id))
                }
            }
        } catch (e: Exception) {
            // sin permiso o sin acceso a los accesos directos: se ignora
        }
        return out
    }

    private fun loadApps(): List<AppItem> {
        val pm = packageManager
        val result = LinkedHashMap<String, AppItem>()

        // Apps que aparecen en la lista de apps
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        for (ri in pm.queryIntentActivities(intent, 0)) {
            val pkg = ri.activityInfo.packageName
            if (pkg == packageName || result.containsKey(pkg)) continue
            result[pkg] = AppItem(ri.loadLabel(pm).toString(), pkg, ri.loadIcon(pm))
        }

        // Apps con configuración rara que el método anterior no encontró
        for (ai in pm.getInstalledApplications(0)) {
            val pkg = ai.packageName
            if (pkg == packageName || result.containsKey(pkg)) continue
            if (pm.getLaunchIntentForPackage(pkg) == null) continue
            result[pkg] = AppItem(ai.loadLabel(pm).toString(), pkg, ai.loadIcon(pm))
        }

        // Accesos directos
        for (s in loadShortcuts()) result[s.key] = s

        // Páginas web agregadas desde el botón 🌐 +
        for (w in loadWebs()) {
            val item = AppItem(w.name, "web", webIcon(w.name, w.url), null, w.url)
            result[item.key] = item
        }

        return result.values.sortedBy { it.label.lowercase() }
    }

    private fun refreshShortcutsIfChanged() {
        val current = allApps.filter { it.shortcutId != null }.map { it.key }.toSet()
        val fresh = loadShortcuts().map { it.key }.toSet()
        if (current != fresh) rebuildApps()
    }

    private fun rebuildApps() {
        val fresh = applySavedOrder(loadApps())
        allApps.clear()
        allApps.addAll(fresh)
        pageAdapter.update(allApps.chunked(24))
        loadDock()
        renderDock()
        refreshQuick()
        appGrid.post { applyFlyEffect(appGrid) }
    }

    private fun openApp(app: AppItem) {
        val sid = app.shortcutId
        val web = app.webUrl
        if (web != null) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(web)))
            } catch (e: Exception) {
                Toast.makeText(this, "No se pudo abrir ${app.label}", Toast.LENGTH_SHORT).show()
            }
        } else if (sid != null) {
            try {
                val la = getSystemService(LAUNCHER_APPS_SERVICE) as LauncherApps
                la.startShortcut(app.packageName, sid, null, null, Process.myUserHandle())
            } catch (e: Exception) {
                Toast.makeText(this, "No se pudo abrir ${app.label}", Toast.LENGTH_SHORT).show()
            }
        } else {
            packageManager.getLaunchIntentForPackage(app.packageName)?.let { startActivity(it) }
        }
        hideGrid()
    }
}

class PageAdapter(
    private var pages: List<List<AppItem>>,
    private val onClick: (AppItem) -> Unit,
    private val onLongClick: (View, AppItem) -> Unit,
    private val onSwap: (AppItem, AppItem) -> Unit
) : RecyclerView.Adapter<PageAdapter.PageVH>() {

    class PageVH(v: View) : RecyclerView.ViewHolder(v) {
        val grid: RecyclerView = v.findViewById(R.id.pageGrid)
    }

    fun update(newPages: List<List<AppItem>>) {
        pages = newPages
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageVH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_page, parent, false)
        val vh = PageVH(v)
        vh.grid.layoutManager = object : GridLayoutManager(parent.context, 4) {
            override fun canScrollVertically() = false
        }
        return vh
    }

    override fun onBindViewHolder(holder: PageVH, position: Int) {
        holder.grid.adapter = AppAdapter(pages[position], onClick, onLongClick, onSwap)
    }

    override fun getItemCount() = pages.size
}

class AppAdapter(
    private val apps: List<AppItem>,
    private val onClick: (AppItem) -> Unit,
    private val onLongClick: (View, AppItem) -> Unit,
    private val onSwap: (AppItem, AppItem) -> Unit
) : RecyclerView.Adapter<AppAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val icon: ImageView = v.findViewById(R.id.icon)
        val label: TextView = v.findViewById(R.id.label)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val app = apps[position]
        holder.icon.setImageDrawable(app.icon)
        holder.label.text = app.label
        holder.itemView.setOnClickListener { onClick(app) }
        holder.itemView.setOnLongClickListener {
            onLongClick(it, app)
            true
        }
        holder.itemView.setOnDragListener { v, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> event.localState is AppItem
                DragEvent.ACTION_DRAG_ENTERED -> {
                    v.setBackgroundColor(Color.parseColor("#55E95420"))
                    true
                }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                    v.setBackgroundColor(Color.TRANSPARENT)
                    true
                }
                DragEvent.ACTION_DROP -> {
                    v.setBackgroundColor(Color.TRANSPARENT)
                    val dragged = event.localState as AppItem
                    onSwap(dragged, app)
                    true
                }
                else -> true
            }
        }
    }

    override fun getItemCount() = apps.size
}