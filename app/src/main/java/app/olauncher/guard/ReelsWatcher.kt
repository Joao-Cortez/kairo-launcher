package app.olauncher.guard

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import android.widget.Toast

/** Acompanha o tempo em vídeos curtos e sai deles conforme o modo escolhido. */
class ReelsWatcher(
    private val service: AccessibilityService,
    private val store: GuardStore,
    private val onBlocked: (String) -> Unit,
) {

    private val handler = Handler(Looper.getMainLooper())
    private var pkg = ""
    private var activity = ""
    private var watching = false
    private var gone = 0
    private var seconds = 0
    private var lastRead = 0L
    private var label: TextView? = null
    private val tick = Runnable { step() }

    fun onEvent(event: AccessibilityEvent, source: String) {
        if (source !in Reels.PACKAGES) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            activity = event.className?.toString().orEmpty()
        }
        if (store.reelsMode == ReelsMode.OFF || watching) return
        // Os apps mandam muitos eventos; uma leitura a cada 300 ms basta.
        val now = SystemClock.elapsedRealtime()
        if (now - lastRead < 300) return
        lastRead = now
        pkg = source
        if (visible()) {
            watching = true
            seconds = 0
            gone = 0
            step()
        }
    }

    private fun visible(): Boolean = try {
        val root = service.rootInActiveWindow
        root != null && root.packageName?.toString() == pkg &&
            Reels.onScreen(root, pkg, activity, store.reelsStories, store.reelsDm)
    } catch (e: Exception) {
        Log.w("Guard", "reels", e)
        false
    }

    /** Uma vez por segundo enquanto o vídeo está na tela. */
    private fun step() {
        handler.removeCallbacks(tick)
        val awake = (service.getSystemService(AccessibilityService.POWER_SERVICE) as PowerManager).isInteractive
        if (store.reelsMode == ReelsMode.OFF || !awake) return stop()
        if (!visible()) {
            // Saiu do vídeo: a janela flutuante demora um pouco para aparecer.
            if (closeFloating() || ++gone > 3) return stop()
            handler.postDelayed(tick, 500)
            return
        }
        gone = 0
        val now = System.currentTimeMillis()
        val block = now >= store.reelsPauseUntil && ReelsRules.shouldBlock(
            store.reelsMode, store.usedOn(ReelsRules.day(now)), store.reelsLimitMin,
            store.usedInWindow(now), store.reelsAllowMin,
        )
        if (block) {
            stop()
            store.addCount("videos", now)
            service.performGlobalAction(
                if (Reels.needsHome(pkg)) AccessibilityService.GLOBAL_ACTION_HOME
                else AccessibilityService.GLOBAL_ACTION_BACK
            )
            // Dá tempo de a tela mudar antes do aviso.
            val left = pkg
            handler.postDelayed({ onBlocked(service.rootInActiveWindow?.packageName?.toString() ?: left) }, 600)
            // Voltar pode deixar o vídeo em miniatura.
            handler.postDelayed({ closeFloating() }, 900)
            // Espera a tela mudar antes de olhar de novo.
            lastRead = SystemClock.elapsedRealtime() + 700
            return
        }
        store.addUsage(1, now)
        seconds++
        showTimer()
        handler.postDelayed(tick, 1000)
    }

    /** O vídeo curto continuou em miniatura: fecha, para não assistir fora da contagem. */
    private fun closeFloating(): Boolean {
        if (System.currentTimeMillis() < store.reelsPauseUntil) return false
        val floating = try {
            service.windows.any { it.isInPictureInPictureMode && it.root?.packageName?.toString() == pkg }
        } catch (e: Exception) {
            Log.w("Guard", "janela", e)
            false
        }
        if (!floating || !Guard.closeApp(service, pkg)) return false
        Toast.makeText(service, "Janela flutuante fechada", Toast.LENGTH_SHORT).show()
        return true
    }

    private fun showTimer() {
        if (!store.reelsTimer) return
        val view = label ?: TextView(service).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(0xB0000000.toInt())
            setPadding(24, 8, 24, 8)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 80 }
            (service.getSystemService(AccessibilityService.WINDOW_SERVICE) as WindowManager).addView(this, params)
            label = this
        }
        view.text = "%d:%02d".format(seconds / 60, seconds % 60)
    }

    fun stop() {
        handler.removeCallbacks(tick)
        watching = false
        label?.let { (service.getSystemService(AccessibilityService.WINDOW_SERVICE) as WindowManager).removeView(it) }
        label = null
    }
}
