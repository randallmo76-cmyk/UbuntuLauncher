package com.randall.ubuntulauncher

import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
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
    private lateinit var backCallback: OnBackPressedCallback

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        val apps = loadApps()

        // Ventanas: cada página tiene 24 íconos y se pasa hacia abajo
        appGrid = findViewById(R.id.appGrid)
        appGrid.setPadding(0, 0, 0, 0)
        appGrid.layoutManager = LinearLayoutManager(this, RecyclerView.VERTICAL, false)
        appGrid.adapter = PageAdapter(apps.chunked(24)) { openApp(it) }
        PagerSnapHelper().attachToRecyclerView(appGrid)
        appGrid.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                applyFlyEffect(rv)
            }
        })

        // Dock: por ahora las primeras 5 apps
        val dock = findViewById<LinearLayout>(R.id.dockApps)
        val size = (48 * resources.displayMetrics.density).toInt()
        apps.take(5).forEach { app ->
            val iv = ImageView(this)
            iv.setImageDrawable(app.icon)
            iv.layoutParams = LinearLayout.LayoutParams(size, size).apply { bottomMargin = size / 4 }
            iv.setOnClickListener { openApp(app) }
            dock.addView(iv)
        }

        findViewById<TextView>(R.id.btnShowApps).setOnClickListener {
            appGrid.visibility = if (appGrid.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            backCallback.isEnabled = appGrid.visibility == View.VISIBLE
        }

        findViewById<ImageView>(R.id.btnExit).setOnClickListener { showExitDialog() }

        backCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = hideGrid()
        }
        onBackPressedDispatcher.addCallback(this, backCallback)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
    }

    // Efecto de volar: la página se inclina, se achica y se desvanece al alejarse
    private fun applyFlyEffect(rv: RecyclerView) {
        val h = rv.height.toFloat()
        if (h == 0f) return
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i)
            val p = (child.top / h).coerceIn(-1f, 1f)
            val a = abs(p)
            child.pivotX = child.width / 2f
            child.pivotY = child.height / 2f
            child.cameraDistance = 20000f
            child.rotationX = p * -35f
            child.scaleX = 1f - 0.25f * a
            child.scaleY = 1f - 0.25f * a
            child.alpha = 1f - 0.7f * a
            child.translationY = -p * h * 0.12f
        }
    }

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
    private val pages: List<List<AppItem>>,
    private val onClick: (AppItem) -> Unit
) : RecyclerView.Adapter<PageAdapter.PageVH>() {

    class PageVH(v: View) : RecyclerView.ViewHolder(v) {
        val grid: RecyclerView = v.findViewById(R.id.pageGrid)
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
        holder.grid.adapter = AppAdapter(pages[position], onClick)
    }

    override fun getItemCount() = pages.size
}

class AppAdapter(
    private val apps: List<AppItem>,
    private val onClick: (AppItem) -> Unit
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
    }

    override fun getItemCount() = apps.size
}