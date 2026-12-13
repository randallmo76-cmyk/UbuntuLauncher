package com.randall.ubuntulauncher

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.DragEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

// Ancho de cada tarjeta y separación, en dp. Con 84 se ven unas 3 tarjetas y media.
private const val CARD_WIDTH_DP = 84
private const val CARD_GAP_DP = 4

// Mueve la barra sola cuando se arrastra un ícono cerca de su borde izquierdo o derecho
class QuickDragScroller {

    private val handler = Handler(Looper.getMainLooper())
    private var target: RecyclerView? = null
    private var direction = 0

    private val tick = object : Runnable {
        override fun run() {
            val rv = target ?: return
            if (direction == 0) return
            val step = (7 * rv.resources.displayMetrics.density).toInt()
            rv.scrollBy(direction * step, 0)
            handler.postDelayed(this, 16)
        }
    }

    fun update(rv: RecyclerView, xInRecycler: Float) {
        val edge = 56 * rv.resources.displayMetrics.density
        val newDirection = when {
            xInRecycler < edge -> -1
            xInRecycler > rv.width - edge -> 1
            else -> 0
        }
        if (newDirection == direction && target === rv) return
        handler.removeCallbacks(tick)
        target = rv
        direction = newDirection
        if (direction != 0) handler.post(tick)
    }

    fun stop() {
        direction = 0
        handler.removeCallbacks(tick)
    }
}

// Carrusel horizontal de accesos rápidos, con una tarjeta "+ Agregar" al final
@Suppress("DEPRECATION")
class QuickAdapter(
    private val onClick: (AppItem) -> Unit,
    private val onLongClick: (AppItem, Int) -> Unit,
    private val onAdd: () -> Unit,
    private val onDropOnCard: (Int, AppItem) -> Unit,
    private val onDropOnAdd: (AppItem) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    val scroller = QuickDragScroller()
    private val items = mutableListOf<AppItem>()

    class AppVH(v: View) : RecyclerView.ViewHolder(v) {
        val icon: ImageView = v.findViewById(R.id.quickIcon)
        val label: TextView = v.findViewById(R.id.quickLabel)
    }

    class AddVH(v: View) : RecyclerView.ViewHolder(v)

    fun submit(list: List<AppItem>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    fun add(app: AppItem) {
        items.add(app)
        notifyItemInserted(items.size - 1)
    }

    fun removeAt(pos: Int) {
        items.removeAt(pos)
        notifyItemRemoved(pos)
    }

    fun change(pos: Int, app: AppItem) {
        items[pos] = app
        notifyItemChanged(pos)
    }

    override fun getItemViewType(position: Int) = if (position < items.size) 0 else 1

    override fun getItemCount() = items.size + 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val density = parent.resources.displayMetrics.density
        val inflater = LayoutInflater.from(parent.context)
        val v = if (viewType == 0) {
            inflater.inflate(R.layout.item_quick, parent, false)
        } else {
            inflater.inflate(R.layout.item_quick_add, parent, false)
        }
        val gap = (CARD_GAP_DP * density).toInt()
        v.layoutParams = RecyclerView.LayoutParams(
            (CARD_WIDTH_DP * density).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(gap, 0, gap, 0) }
        return if (viewType == 0) AppVH(v) else AddVH(v)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is AppVH) {
            val app = items[position]
            holder.icon.setImageDrawable(app.icon)
            holder.label.text = app.label
            holder.itemView.setOnClickListener { onClick(app) }
            holder.itemView.setOnLongClickListener {
                val pos = holder.adapterPosition
                if (pos != RecyclerView.NO_POSITION && pos < items.size) {
                    onLongClick(items[pos], pos)
                }
                true
            }
            // Soltar una app encima de la tarjeta la reemplaza
            holder.itemView.setOnDragListener { v, event ->
                handleDrag(v, event) { dragged ->
                    val pos = holder.adapterPosition
                    if (pos != RecyclerView.NO_POSITION && pos < items.size) {
                        onDropOnCard(pos, dragged)
                    }
                }
            }
        } else {
            holder.itemView.setOnClickListener { onAdd() }
            // Soltar una app en "+ Agregar" la suma al final
            holder.itemView.setOnDragListener { v, event ->
                handleDrag(v, event) { dragged -> onDropOnAdd(dragged) }
            }
        }
        setupPress(holder.itemView)
    }

    private fun handleDrag(v: View, event: DragEvent, onDrop: (AppItem) -> Unit): Boolean {
        return when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> event.localState is AppItem
            DragEvent.ACTION_DRAG_ENTERED -> {
                highlight(v, true)
                true
            }
            DragEvent.ACTION_DRAG_LOCATION -> {
                val rv = v.parent as? RecyclerView
                if (rv != null) scroller.update(rv, v.left + event.x)
                true
            }
            DragEvent.ACTION_DRAG_EXITED -> {
                highlight(v, false)
                scroller.stop()
                true
            }
            DragEvent.ACTION_DROP -> {
                highlight(v, false)
                scroller.stop()
                val dragged = event.localState as? AppItem
                if (dragged != null) onDrop(dragged)
                true
            }
            DragEvent.ACTION_DRAG_ENDED -> {
                highlight(v, false)
                scroller.stop()
                true
            }
            else -> true
        }
    }

    // Borde naranja y un pequeño aumento mientras se arrastra encima
    private fun highlight(v: View, on: Boolean) {
        if (on) {
            val density = v.resources.displayMetrics.density
            val g = GradientDrawable()
            g.cornerRadius = 20 * density
            g.setColor(Color.parseColor("#33E95420"))
            g.setStroke((2 * density).toInt(), Color.parseColor("#E95420"))
            v.foreground = g
            v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(120).start()
        } else {
            v.foreground = null
            v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
        }
    }

    // Efecto suave al tocar: la tarjeta se achica un poco
    private fun setupPress(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN ->
                    view.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
    }
}