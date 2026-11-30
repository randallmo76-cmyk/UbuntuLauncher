package com.randall.ubuntulauncher

import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.DragEvent
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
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
import kotlin.math.abs

data class AppItem(val label: String, val packageName: String, val icon: Drawable)

class MainActivity : AppCompatActivity() {

    private lateinit var appGrid: RecyclerView
    private lateinit var pageAdapter: PageAdapter
    private lateinit var backCallback: OnBackPressedCallback
    private lateinit var dockContainer: LinearLayout
    private lateinit var allApps: MutableList<AppItem>
    private lateinit var doubleTapDetector: GestureDetector
    private val dockPackages = mutableListOf<String>()
    private val uiHandler = Handler(Looper.getMainLooper())
    private var edgeDirection = 0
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

        findViewById<TextView>(R.id.btnShowApps).setOnClickListener {
            appGrid.visibility = if (appGrid.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            backCallback.isEnabled = appGrid.visibility == View.VISIBLE
        }

        findViewById<ImageView>(R.id.btnExit).setOnClickListener { showExitDialog() }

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
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        doubleTapDetector.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    // ---------- Apagar pantalla ----------

    private fun iconViews(): List<View> {
        val list = mutableListOf<View>()
        for (i in 0 until dockContainer.childCount) list.add(dockContainer.getChildAt(i))
        list.add(findViewById<View>(R.id.btnExit))
        list.add(findViewById<View>(R.id.btnShowApps))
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
        val byPkg = apps.associateBy { it.packageName }
        val ordered = saved.split(",").filter { it.isNotEmpty() }.mapNotNull { byPkg[it] }
        val orderedPkgs = ordered.map { it.packageName }.toSet()
        val rest = apps.filter { it.packageName !in orderedPkgs }
        return ordered + rest
    }

    private fun saveOrder() {
        getSharedPreferences("launcher", MODE_PRIVATE)
            .edit()
            .putString("order", allApps.joinToString(",") { it.packageName })
            .apply()
    }

    private fun swapApps(a: AppItem, b: AppItem) {
        if (a.packageName == b.packageName) return
        val i = allApps.indexOfFirst { it.packageName == a.packageName }
        val j = allApps.indexOfFirst { it.packageName == b.packageName }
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
            dockPackages.addAll(allApps.take(5).map { it.packageName })
        } else {
            dockPackages.addAll(saved.split(",").filter { it.isNotEmpty() })
        }
        val installed = allApps.map { it.packageName }.toSet()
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
        dockPackages.forEach { pkg ->
            val app = allApps.firstOrNull { it.packageName == pkg } ?: return@forEach
            val iv = ImageView(this)
            iv.setImageDrawable(app.icon)
            iv.layoutParams = LinearLayout.LayoutParams(size, size).apply { bottomMargin = size / 4 }
            iv.setOnClickListener { openApp(app) }
            iv.setOnLongClickListener {
                confirmRemove(app)
                true
            }
            dockContainer.addView(iv)
        }
    }

    private fun confirmRemove(app: AppItem) {
        AlertDialog.Builder(this)
            .setTitle(app.label)
            .setItems(arrayOf("Quitar del dock")) { _, _ ->
                dockPackages.remove(app.packageName)
                saveDock()
                renderDock()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun addToDock(app: AppItem) {
        if (dockPackages.contains(app.packageName)) {
            Toast.makeText(this, "${app.label} ya está en el dock", Toast.LENGTH_SHORT).show()
            return
        }
        dockPackages.add(app.packageName)
        saveDock()
        renderDock()
    }

    private fun startDrag(view: View, app: AppItem) {
        val up = findViewById<View>(R.id.edgeUp)
        val down = findViewById<View>(R.id.edgeDown)
        up.visibility = View.VISIBLE
        down.visibility = View.VISIBLE
        val data = ClipData.newPlainText("app", app.packageName)
        val started = view.startDragAndDrop(data, View.DragShadowBuilder(view), app, 0)
        if (!started) {
            up.visibility = View.GONE
            down.visibility = View.GONE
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
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                    v.setBackgroundColor(Color.parseColor("#CC1A1A1A"))
                    true
                }
                DragEvent.ACTION_DROP -> {
                    val app = event.localState as AppItem
                    addToDock(app)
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
        appGrid.visibility = View.GONE
        backCallback.isEnabled = false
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

    private fun loadApps(): List<AppItem> {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { AppItem(it.loadLabel(pm).toString(), it.activityInfo.packageName, it.loadIcon(pm)) }
            .filter { it.packageName != packageName }
            .sortedBy { it.label.lowercase() }
    }

    private fun openApp(app: AppItem) {
        packageManager.getLaunchIntentForPackage(app.packageName)?.let { startActivity(it) }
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