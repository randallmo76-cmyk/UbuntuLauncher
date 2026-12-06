package com.randall.ubuntulauncher

import android.app.Activity
import android.content.Intent
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import kotlin.math.abs

// Gesto: dos dedos hacia arriba sobre una zona vacía abre la terminal
object TerminalGesture {

    fun install(activity: Activity) {
        val window = activity.window
        val current = window.callback ?: return
        if (current is GestureWindowCallback) return
        window.callback = GestureWindowCallback(
            current,
            TwoFingerSwipeUpDetector(activity) { openTerminal(activity) }
        )
    }

    private fun openTerminal(activity: Activity) {
        try {
            activity.window.decorView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        } catch (e: Exception) {
            // la vibración es opcional
        }
        try {
            activity.startActivity(Intent(activity, TerminalScreen::class.java))
        } catch (e: Exception) {
            // si no abre, no pasa nada más
        }
    }
}

// Envuelve el receptor de toques original: solo observa y siempre se lo pasa al original
private class GestureWindowCallback(
    private val base: Window.Callback,
    private val detector: TwoFingerSwipeUpDetector
) : Window.Callback by base {

    override fun dispatchTouchEvent(event: MotionEvent?): Boolean {
        if (event != null) {
            try {
                detector.onTouch(event)
            } catch (e: Exception) {
                // un fallo del gesto nunca debe afectar los toques normales
            }
        }
        return base.dispatchTouchEvent(event)
    }
}

private class TwoFingerSwipeUpDetector(
    private val activity: Activity,
    private val onSwipe: () -> Unit
) {
    // Cuánto deben subir los dos dedos (aprox. 1.5 cm). Súbalo si se activa sin querer
    private val minRise = 100 * activity.resources.displayMetrics.density

    private var armed = false
    private var fired = false
    private var id0 = -1
    private var id1 = -1
    private var startX0 = 0f
    private var startY0 = 0f
    private var startX1 = 0f
    private var startY1 = 0f

    fun onTouch(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                armed = false
                fired = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (ev.pointerCount == 2) {
                    arm(ev)
                } else {
                    armed = false
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (armed && !fired && ev.pointerCount >= 2) checkSwipe(ev)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                armed = false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                armed = false
                fired = false
            }
        }
    }

    private fun arm(ev: MotionEvent) {
        id0 = ev.getPointerId(0)
        id1 = ev.getPointerId(1)
        startX0 = ev.getX(0)
        startY0 = ev.getY(0)
        startX1 = ev.getX(1)
        startY1 = ev.getY(1)
        fired = false
        armed = isEmptyArea(ev)
    }

    private fun checkSwipe(ev: MotionEvent) {
        val i0 = ev.findPointerIndex(id0)
        val i1 = ev.findPointerIndex(id1)
        if (i0 < 0 || i1 < 0) return
        val rise0 = startY0 - ev.getY(i0)
        val rise1 = startY1 - ev.getY(i1)
        val avgRise = (rise0 + rise1) / 2f
        val drift = abs((ev.getX(i0) - startX0) + (ev.getX(i1) - startX1)) / 2f
        // Los dos dedos suben y casi no se desvían hacia los lados
        if (rise0 > minRise && rise1 > minRise && drift < avgRise) {
            fired = true
            onSwipe()
        }
    }

    // Zona vacía = ningún elemento tocable debajo de los dedos
    private fun isEmptyArea(ev: MotionEvent): Boolean {
        val decor = activity.window.decorView
        val loc = IntArray(2)
        decor.getLocationOnScreen(loc)
        val xs = floatArrayOf(ev.getX(0), ev.getX(1), (ev.getX(0) + ev.getX(1)) / 2f)
        val ys = floatArrayOf(ev.getY(0), ev.getY(1), (ev.getY(0) + ev.getY(1)) / 2f)
        for (i in xs.indices) {
            val sx = (xs[i] + loc[0]).toInt()
            val sy = (ys[i] + loc[1]).toInt()
            if (isOverClickable(decor, sx, sy)) return false
        }
        return true
    }

    private fun isOverClickable(view: View, sx: Int, sy: Int): Boolean {
        if (view.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        if (sx < loc[0] || sx > loc[0] + view.width || sy < loc[1] || sy > loc[1] + view.height) {
            return false
        }
        if (view.isClickable || view.isLongClickable) return true
        if (view is ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                if (isOverClickable(view.getChildAt(i), sx, sy)) return true
            }
        }
        return false
    }
}