package app.olauncher.guard

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/** Tela cheia por cima do app atual: aviso de bloqueio ou pausa antes de abrir. */
class GuardScreen(private val service: AccessibilityService) {

    private val handler = Handler(Looper.getMainLooper())
    private var view: LinearLayout? = null

    /** O app por baixo da tela; ao sair dele a tela fecha. */
    var owner: String? = null
        private set

    /**
     * [close] sai do app; [proceed] só aparece depois de [wait] segundos. Sem [proceed] há um
     * único botão que fecha o aviso.
     */
    fun show(
        pkg: String,
        title: String,
        text: String,
        closeLabel: String,
        close: () -> Unit = {},
        wait: Int = 0,
        proceed: (() -> Unit)? = null,
        extras: List<Pair<String, () -> Unit>> = emptyList(),
    ) {
        hide()
        val density = service.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        // Como as telas do launcher: fundo escuro, cartão em contraste e só texto.
        val layout = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val card = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xFF1C1C1E.toInt())
                cornerRadius = dp(16).toFloat()
            }
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        layout.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, -2))
        fun label(value: String, size: Float, color: Int = Color.WHITE) = TextView(service).apply {
            this.text = value
            textSize = size
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setTextColor(color)
            setPadding(0, dp(10), 0, dp(10))
            card.addView(this)
        }
        fun button(value: String, action: () -> Unit) = label(value, 24f).apply {
            setOnClickListener {
                hide()
                action()
            }
        }
        label(title, 28f)
        if (text.isNotBlank()) label(text, 18f, 0xFFB8B8B8.toInt())
        button(closeLabel, close)
        extras.forEach { (name, action) -> button(name, action) }
        if (proceed != null) {
            val go = button("", proceed)
            fun tick(left: Int) {
                go.isEnabled = left <= 0
                go.alpha = if (left <= 0) 1f else 0.4f
                go.text = if (left <= 0) "Abrir mesmo assim" else "Respire… $left"
                if (left > 0) handler.postDelayed({ tick(left - 1) }, 1000)
            }
            tick(wait)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        )
        try {
            manager().addView(layout, params)
            view = layout
            owner = pkg
        } catch (e: Exception) {
            Log.w("Guard", "tela", e)
        }
    }

    fun hide() {
        handler.removeCallbacksAndMessages(null)
        view?.let { runCatching { manager().removeView(it) } }
        view = null
        owner = null
    }

    private fun manager() = service.getSystemService(AccessibilityService.WINDOW_SERVICE) as WindowManager
}
