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
import androidx.recyclerview.widget.RecyclerView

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

        appGrid = findViewById(R.id.appGrid)
        appGrid.layoutManager = GridLayoutManager(this, 5)
        appGrid.adapter = AppAdapter(apps) { openApp(it) }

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