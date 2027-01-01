package app.olauncher.guard

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import app.olauncher.R
import kotlin.concurrent.thread

/** Lê apenas a barra de endereço dos navegadores vigiados. Nada é gravado ou enviado. */
class BlockerService : AccessibilityService() {

    @Volatile
    private var domains: Set<String> = emptySet()
    private lateinit var store: GuardStore
    private var lastBlock = 0L
    private var reels: ReelsWatcher? = null
    private var filtering = false

    // Relógio: entra e sai do horário. Instalação: suspende navegador novo na hora.
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val now = Guard.filtering(store)
            val dnsOff = now && Settings.Global.getString(contentResolver, "private_dns_mode") != "hostname"
            if (intent.action == Intent.ACTION_PACKAGE_ADDED || now != filtering || dnsOff) {
                filtering = now
                Guard.enforce(applicationContext)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        store = GuardStore(this)
        thread {
            domains = assets.open("blocked_domains.txt").bufferedReader().useLines { it.toHashSet() }
            Log.i(TAG, "lista carregada: ${domains.size}")
        }
        // Pode conectar de novo sem ter desconectado: não duplica cronômetro nem receptor.
        reels?.stop()
        runCatching { unregisterReceiver(receiver) }
        reels = ReelsWatcher(this, store)
        filtering = Guard.filtering(store)
        registerReceiver(receiver, IntentFilter(Intent.ACTION_TIME_TICK))
        registerReceiver(receiver, IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") })
        Guard.enforce(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg in store.trusted) {
            Guard.pause(this)
            return
        }
        reels?.onEvent(event, pkg)
        if (pkg !in Guard.WATCHED_BROWSERS || !Guard.filtering(store)) return
        try {
            val root = rootInActiveWindow ?: return
            if (root.packageName?.toString() != pkg) return
            val text = addressText(root) ?: return
            if (GuardRules.isBlocked(text, domains, store.extraDomains)) block(pkg)
        } catch (e: Exception) {
            Log.w(TAG, "leitura", e)
        }
    }

    /** Texto da barra de endereço, ou null se ela não aparece ou está sendo editada. */
    private fun addressText(root: AccessibilityNodeInfo): String? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 150) {
            val node = queue.removeFirst()
            // O conteúdo das páginas não é lido.
            if (node.className == "android.webkit.WebView") continue
            val id = node.viewIdResourceName?.substringAfter(":id/")
            if (id in ADDRESS_IDS) {
                if (node.isFocused && node.isEditable) return null
                return firstText(node, 0)
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        return null
    }

    private fun firstText(node: AccessibilityNodeInfo, depth: Int): String? {
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let { return it.trim() }
        if (depth < 3) {
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                firstText(child, depth + 1)?.let { return it }
            }
        }
        // Barra nova do Firefox: o endereço pode vir só na descrição, seguido de um rótulo.
        return node.contentDescription?.toString()?.trim()?.substringBefore(' ')?.takeIf { '.' in it }
    }

    private fun block(pkg: String) {
        val now = SystemClock.elapsedRealtime()
        val since = now - lastBlock
        if (since < 1500) return
        lastBlock = now
        if (since >= 6000) store.addCount("sites", System.currentTimeMillis())
        Toast.makeText(this, R.string.guard_blocked, Toast.LENGTH_SHORT).show()
        // Se a página segura não resolveu da primeira vez, volta para a tela inicial.
        if (since < 6000) {
            performGlobalAction(GLOBAL_ACTION_HOME)
            return
        }
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(SAFE_PAGE))
                    .setPackage(pkg)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        reels?.stop()
        runCatching { unregisterReceiver(receiver) }
        // Desligado nos ajustes: religa, ou suspende os navegadores se não conseguir.
        android.os.Handler(mainLooper).postDelayed({ Guard.enforce(applicationContext) }, 1000)
        return super.onUnbind(intent)
    }

    private companion object {
        const val TAG = "Guard"
        const val SAFE_PAGE = "https://www.google.com"
        val ADDRESS_IDS = setOf(
            "mozac_browser_toolbar_url_view", "ADDRESSBAR_URL_BOX", "ADDRESSBAR_URL", "url_bar",
        )
    }
}
