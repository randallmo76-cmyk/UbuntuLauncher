package com.randall.ubuntulauncher

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class TerminalScreen : AppCompatActivity(), TerminalOutput {

    private val orange = Color.parseColor("#E95420")
    private val white = Color.WHITE
    private val errorColor = Color.parseColor("#FF5555")
    private val dimColor = Color.parseColor("#8A8A8A")

    private lateinit var session: TerminalSession
    private lateinit var scroll: ScrollView
    private lateinit var output: TextView
    private lateinit var input: EditText
    private lateinit var titleView: TextView
    private lateinit var promptView: TextView

    private val buffer = SpannableStringBuilder()
    private var histIndex = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        session = TerminalSession(this)
        AppCommands.register(session.registry, InstalledApps(this))
        setContentView(buildUi())
        printWelcome()
        updatePrompt()
        input.post { focusInput() }
        onBackPressedDispatcher.addCallback(this) { finish() }
    }

    // ---------- Lo que la sesión necesita de la pantalla ----------

    override fun write(text: String, color: TermColor) {
        val c = when (color) {
            TermColor.TEXT -> white
            TermColor.ACCENT -> orange
            TermColor.ERROR -> errorColor
            TermColor.DIM -> dimColor
        }
        append(text, c)
    }

    override fun clearScreen() {
        buffer.clear()
    }

    override fun closeTerminal() {
        finish()
    }

    // ---------- Pantalla (todo en código, sin archivo de diseño) ----------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun mono(bold: Boolean = false): Typeface =
        if (bold) Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) else Typeface.MONOSPACE

    private fun buildUi(): View {
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.BLACK)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            if (::scroll.isInitialized) scrollToBottom()
            insets
        }

        // Barra de título
        val titleBar = LinearLayout(this)
        titleBar.orientation = LinearLayout.HORIZONTAL
        titleBar.gravity = Gravity.CENTER_VERTICAL
        titleBar.setBackgroundColor(Color.parseColor("#2C2C2C"))
        titleBar.setPadding(dp(14), 0, dp(6), 0)

        titleView = TextView(this)
        titleView.text = "user@android: ~"
        titleView.typeface = mono(true)
        titleView.textSize = 13f
        titleView.setTextColor(white)
        titleBar.addView(titleView, LinearLayout.LayoutParams(0, wrap, 1f))

        val close = TextView(this)
        close.text = "✕"
        close.textSize = 16f
        close.setTextColor(orange)
        close.setPadding(dp(12), dp(10), dp(12), dp(10))
        close.setOnClickListener { finish() }
        titleBar.addView(close)

        root.addView(titleBar, LinearLayout.LayoutParams(match, dp(44)))

        // Zona de texto: la salida y, justo debajo, la línea de comandos
        scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.overScrollMode = View.OVER_SCROLL_NEVER

        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(12), dp(12), dp(12), dp(12))

        output = TextView(this)
        output.typeface = mono()
        output.textSize = 13f
        output.setTextColor(white)
        content.addView(output, LinearLayout.LayoutParams(match, wrap))

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL

        promptView = TextView(this)
        promptView.text = "user@android:~$ "
        promptView.typeface = mono(true)
        promptView.textSize = 14f
        promptView.setTextColor(orange)
        row.addView(promptView)

        input = EditText(this)
        input.background = null
        input.typeface = mono()
        input.textSize = 14f
        input.setTextColor(white)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        input.imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        input.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        input.setPadding(0, dp(8), 0, dp(8))
        if (Build.VERSION.SDK_INT >= 29) {
            // Cursor naranja (parpadea solo mientras el campo tiene el foco)
            val cursor = GradientDrawable()
            cursor.setColor(orange)
            cursor.setSize(dp(2), -1)
            input.textCursorDrawable = cursor
        }
        input.setOnEditorActionListener { _, actionId, event ->
            val enter = event != null &&
                    event.keyCode == KeyEvent.KEYCODE_ENTER &&
                    event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_GO ||
                actionId == EditorInfo.IME_ACTION_DONE ||
                enter
            ) {
                submit()
                true
            } else {
                false
            }
        }
        input.setOnKeyListener { _, keyCode, e ->
            if (e.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                historyUp()
                true
            } else if (e.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                historyDown()
                true
            } else {
                false
            }
        }
        row.addView(input, LinearLayout.LayoutParams(0, wrap, 1f))
        content.addView(row, LinearLayout.LayoutParams(match, wrap))

        scroll.addView(content, ViewGroup.LayoutParams(match, wrap))
        root.addView(scroll, LinearLayout.LayoutParams(match, 0, 1f))

        // Barra de historial: flechas arriba y abajo
        val keys = LinearLayout(this)
        keys.orientation = LinearLayout.HORIZONTAL
        keys.gravity = Gravity.CENTER_VERTICAL
        keys.setBackgroundColor(Color.parseColor("#2C2C2C"))
        keys.setPadding(dp(8), dp(6), dp(8), dp(6))
        keys.addView(keyButton("↑") { historyUp() })
        keys.addView(keyButton("↓") { historyDown() })
        root.addView(keys, LinearLayout.LayoutParams(match, wrap))

        // Animación suave al abrir
        root.alpha = 0f
        root.animate().alpha(1f).setDuration(220).start()

        return root
    }

    private fun keyButton(label: String, onClick: () -> Unit): TextView {
        val tv = TextView(this)
        tv.text = label
        tv.typeface = mono(true)
        tv.textSize = 14f
        tv.setTextColor(orange)
        tv.setPadding(dp(18), dp(8), dp(18), dp(8))
        val bg = GradientDrawable()
        bg.cornerRadius = dp(8).toFloat()
        bg.setColor(Color.BLACK)
        bg.setStroke(dp(1), Color.parseColor("#555555"))
        tv.background = bg
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.marginEnd = dp(8)
        tv.layoutParams = lp
        tv.setOnClickListener { onClick() }
        return tv
    }

    private fun focusInput() {
        input.requestFocus()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
    }

    // ---------- Salida ----------

    private fun append(text: String, color: Int) {
        val start = buffer.length
        buffer.append(text)
        if (buffer.length > start) {
            buffer.setSpan(
                ForegroundColorSpan(color),
                start, buffer.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }

    private fun render() {
        if (buffer.length > 20000) buffer.delete(0, 5000)
        output.text = buffer
        scrollToBottom()
    }

    private fun scrollToBottom() {
        scroll.postDelayed({ scroll.fullScroll(View.FOCUS_DOWN) }, 60)
    }

    private fun printWelcome() {
        session.out("Ubuntu Launcher Terminal", TermColor.ACCENT)
        session.out("Type \"commands\" to view available commands.")
        render()
    }

    private fun updatePrompt() {
        promptView.text = session.prompt()
        titleView.text = "user@android: " + session.promptPath()
    }

    // ---------- Entrada e historial ----------

    private fun submit() {
        val text = input.text.toString()
        input.setText("")
        append(session.prompt(), orange)
        append(text + "\n", white)
        session.execute(text)
        histIndex = session.history.size
        updatePrompt()
        render()
    }

    private fun setInput(text: String) {
        input.setText(text)
        input.setSelection(text.length)
    }

    private fun historyUp() {
        val history = session.history
        if (history.isEmpty()) return
        if (histIndex > history.size) histIndex = history.size
        if (histIndex > 0) histIndex--
        setInput(history[histIndex])
    }

    private fun historyDown() {
        val history = session.history
        if (history.isEmpty()) return
        if (histIndex < history.size - 1) {
            histIndex++
            setInput(history[histIndex])
        } else {
            histIndex = history.size
            setInput("")
        }
    }
}