package app.olauncher.guard

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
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
    ) {
        hide()
        val density = service.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val layout = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xF2101014.toInt())
            setPadding(dp(32), dp(32), dp(32), dp(32))
        }
        fun label(value: String, size: Float) = TextView(service).apply {
            this.text = value
            textSize = size
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(12))
            layout.addView(this)
        }
        fun button(value: String, action: () -> Unit) = Button(service).apply {
            this.text = value
            setOnClickListener {
                hide()
                action()
            }
            layout.addView(this)
        }
        label(title, 24f)
        if (text.isNotBlank()) label(text, 18f)
        button(closeLabel, close)
        if (proceed != null) {
            val go = button("", proceed)
            fun tick(left: Int) {
                go.isEnabled = left <= 0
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
