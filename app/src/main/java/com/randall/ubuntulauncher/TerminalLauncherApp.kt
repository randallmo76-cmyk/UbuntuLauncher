package com.randall.ubuntulauncher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

// Interruptores: ponga false para apagar cada función sin borrar nada
private const val ICON_ENABLED = true
private const val GESTURE_ENABLED = true

// Se ejecuta una sola vez al iniciar la app y vigila cuándo se abre el launcher
class TerminalLauncherApp : Application() {
    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                if (activity is MainActivity) {
                    if (ICON_ENABLED) {
                        try {
                            TerminalIcon.attach(activity)
                        } catch (e: Exception) {
                            // un fallo del ícono no afecta al launcher
                        }
                    }
                    if (GESTURE_ENABLED) {
                        try {
                            TerminalGesture.install(activity)
                        } catch (e: Exception) {
                            // un fallo del gesto no afecta al launcher
                        }
                    }
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }
}

// Ícono "Terminal" flotante en la esquina inferior derecha de la pantalla principal
object TerminalIcon {

    private const val TAG = "terminal_icon"

    fun attach(activity: Activity) {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        if (content.findViewWithTag<View>(TAG) != null) return

        val d = activity.resources.displayMetrics.density
        val orange = Color.parseColor("#E95420")
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

        val tile = TextView(activity)
        tile.text = ">_"
        tile.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        tile.textSize = 16f
        tile.setTextColor(orange)
        tile.gravity = Gravity.CENTER
        val bg = GradientDrawable()
        bg.cornerRadius = 14 * d
        bg.setColor(Color.parseColor("#E6000000"))
        bg.setStroke((1.5f * d).toInt(), orange)
        tile.background = bg
        val size = (48 * d).toInt()
        tile.layoutParams = LinearLayout.LayoutParams(size, size)

        val label = TextView(activity)
        label.text = "Terminal"
        label.textSize = 10f
        label.setTextColor(Color.WHITE)
        label.setShadowLayer(4f, 0f, 1f, Color.BLACK)
        label.gravity = Gravity.CENTER
        val labelLp = LinearLayout.LayoutParams(wrap, wrap)
        labelLp.topMargin = (2 * d).toInt()
        label.layoutParams = labelLp

        val box = LinearLayout(activity)
        box.tag = TAG
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.contentDescription = "Terminal"
        box.addView(tile)
        box.addView(label)
        box.setOnClickListener {
            activity.startActivity(Intent(activity, TerminalScreen::class.java))
        }

        val lp = FrameLayout.LayoutParams(wrap, wrap, Gravity.BOTTOM or Gravity.END)
        lp.bottomMargin = (24 * d).toInt()
        lp.marginEnd = (16 * d).toInt()

        // Se separa de la barra de navegación del celular
        ViewCompat.setOnApplyWindowInsetsListener(box) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val p = v.layoutParams as FrameLayout.LayoutParams
            p.bottomMargin = (24 * d).toInt() + bars.bottom
            p.marginEnd = (16 * d).toInt() + bars.right
            v.layoutParams = p
            insets
        }

        // Aparece con una animación suave
        box.alpha = 0f
        content.addView(box, lp)
        box.animate().alpha(1f).setDuration(250).start()
        ViewCompat.requestApplyInsets(box)
    }
}