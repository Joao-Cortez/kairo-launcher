package app.olauncher.guard

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import android.net.Uri
import android.os.PowerManager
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
    private var screen: GuardScreen? = null
    private var filtering = false
    private var locked = false

    // Lembrete de pausa: minutos seguidos com a tela ligada.
    private var screenMinutes = 0
    private var screenOffAt = 0L

    // Pausa antes de abrir: app da frente e quando cada app liberado foi deixado.
    private var front = ""
    private val allowed = HashMap<String, Long>()

    // Relógio: entra e sai do horário. Instalação: suspende navegador novo na hora.
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOffAt = SystemClock.elapsedRealtime()
                    screen?.hide()
                    return
                }
                Intent.ACTION_SCREEN_ON -> {
                    // Apagar a tela por mais de 2 minutos conta como pausa.
                    if (SystemClock.elapsedRealtime() - screenOffAt > 120_000) screenMinutes = 0
                    return
                }
                Intent.ACTION_TIME_TICK -> breakTick()
            }
            val now = Guard.filtering(store)
            val dnsOff = now && Settings.Global.getString(contentResolver, "private_dns_mode") != "hostname"
            val hard = Guard.panicking(store) || Guard.night(store)
            if (intent.action == Intent.ACTION_PACKAGE_ADDED || now != filtering || hard != locked || dnsOff) {
                filtering = now
                locked = hard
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
        screen?.hide()
        screen = GuardScreen(this)
        reels = ReelsWatcher(this, store) { pkg -> showBlocked(pkg, "Vídeos curtos bloqueados") }
        locked = Guard.panicking(store) || Guard.night(store)
        filtering = Guard.filtering(store)
        registerReceiver(receiver, IntentFilter(Intent.ACTION_TIME_TICK).apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        })
        registerReceiver(receiver, IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") })
        Guard.enforce(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        val windowChanged = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        if (windowChanged && pkg in store.trusted) {
            screen?.hide()
            Guard.pause(this)
            return
        }
        if (windowChanged) onFront(event, pkg)
        reels?.onEvent(event, pkg)
        if (!Guard.filtering(store)) return
        val browser = pkg in Guard.WATCHED_BROWSERS
        if (!browser && pkg !in IN_APP) return
        try {
            val root = rootInActiveWindow ?: return
            if (root.packageName?.toString() != pkg) return
            val extra = store.extraDomains + store.feeds.flatMap { GuardRules.FEEDS[it].orEmpty() }
            if (browser) {
                val text = addressText(root)
                if (text == null) {
                    if (secureDnsScreen(root)) closeSecureDns(pkg)
                } else if (GuardRules.isBlocked(text, domains, extra) || GuardRules.hasOwnWord(text, store.ownWords)) block(pkg)
            } else if (pageInside(root, extra)) {
                leave(pkg)
            }
        } catch (e: Exception) {
            Log.w(TAG, "leitura", e)
        }
    }

    /** Acompanha qual app está na frente, para a pausa e para fechar o aviso. */
    private fun onFront(event: AccessibilityEvent, pkg: String) {
        if (pkg == front || pkg == "com.android.systemui") return
        // A própria tela de aviso também gera evento com o nosso pacote.
        if (pkg == packageName && event.className?.contains("Activity") != true) return
        // Avisos rápidos e teclado não trocam o app da frente.
        if (rootInActiveWindow?.packageName?.toString() != pkg) return
        val keyboard = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        if (keyboard?.startsWith("$pkg/") == true) return
        val now = SystemClock.elapsedRealtime()
        if (front in allowed) allowed[front] = now
        front = pkg
        if (screen?.owner != null && screen?.owner != pkg) screen?.hide()
        if (pkg !in store.pauseApps) return
        val left = allowed[pkg]
        if (left != null && now - left < AGAIN_MS) return
        allowed.remove(pkg)
        val day = System.currentTimeMillis()
        store.addCount("open.$pkg", day)
        val times = store.count("open.$pkg", ReelsRules.day(day))
        screen?.show(
            pkg, "Quer mesmo abrir?",
            listOf("Hoje você tentou abrir $times vez(es).", store.blockedText()).filter { it.isNotBlank() }
                .joinToString("\n\n"),
            "Não abrir", close = { performGlobalAction(GLOBAL_ACTION_HOME) },
            wait = PAUSE_SECONDS, proceed = { allowed[pkg] = SystemClock.elapsedRealtime() },
            extras = habitActions(),
        )
    }

    /** Página de site bloqueado aberta dentro de outro app: só olha o cabeçalho, no alto da tela. */
    private fun pageInside(root: AccessibilityNodeInfo, extra: Set<String>): Boolean {
        val limit = resources.displayMetrics.heightPixels / 8
        val bounds = android.graphics.Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 150) {
            val node = queue.removeFirst()
            if (node.className == "android.webkit.WebView" || node.isEditable) continue
            node.getBoundsInScreen(bounds)
            val text = node.text?.toString()
            if (text != null && bounds.top < limit && node.isVisibleToUser &&
                GuardRules.isBlockedHost(text, domains, extra)
            ) return true
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        return false
    }

    /** A tela de DNS seguro do Firefox, onde dá para escapar do filtro. Não olha o conteúdo de páginas. */
    private fun secureDnsScreen(root: AccessibilityNodeInfo): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 150) {
            val node = queue.removeFirst()
            if (node.className == "android.webkit.WebView") continue
            if (listOf(node.text, node.contentDescription).any { it != null && GuardRules.isSecureDnsText(it.toString()) }) {
                return true
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        return false
    }

    private fun closeSecureDns(pkg: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastBlock < 1500) return
        lastBlock = now
        performGlobalAction(GLOBAL_ACTION_BACK)
        showBlocked(pkg, "DNS seguro bloqueado")
    }

    private fun showBlocked(pkg: String, title: String) {
        screen?.show(pkg, title, store.blockedText(), "Ok", extras = habitActions())
    }

    /** "Abrir X" para os apps de hábito escolhidos. */
    private fun habitActions(): List<Pair<String, () -> Unit>> = store.habits.mapNotNull { pkg ->
        val open = packageManager.getLaunchIntentForPackage(pkg) ?: return@mapNotNull null
        val name = packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager)
        "Abrir $name" to { startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun breakTick() {
        if (store.breakMin <= 0 || !(getSystemService(POWER_SERVICE) as PowerManager).isInteractive) return
        if (++screenMinutes < store.breakMin) return
        screenMinutes = 0
        screen?.show(
            front, "Hora de uma pausa", "Você está há ${store.breakMin} minutos seguidos no celular.",
            "Ok", extras = habitActions(),
        )
    }

    private fun leave(pkg: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastBlock < 1500) return
        lastBlock = now
        store.addCount("sites", System.currentTimeMillis())
        store.relapse()
        performGlobalAction(GLOBAL_ACTION_BACK)
        showBlocked(pkg, getString(R.string.guard_blocked))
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
        if (since >= 6000) {
            store.addCount("sites", System.currentTimeMillis())
            store.relapse()
        }
        // Se a página segura não resolveu da primeira vez, volta para a tela inicial.
        if (since < 6000) {
            performGlobalAction(GLOBAL_ACTION_HOME)
            Toast.makeText(this, R.string.guard_blocked, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(SAFE_PAGE))
                    .setPackage(pkg)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            showBlocked(pkg, getString(R.string.guard_blocked))
        } catch (_: Exception) {
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        screen?.hide()
        reels?.stop()
        runCatching { unregisterReceiver(receiver) }
        // Desligado nos ajustes: religa, ou suspende os navegadores se não conseguir.
        android.os.Handler(mainLooper).postDelayed({ Guard.enforce(applicationContext) }, 1000)
        return super.onUnbind(intent)
    }

    private companion object {
        const val TAG = "Guard"
        const val PAUSE_SECONDS = 15
        const val AGAIN_MS = 60_000L

        /** Apps que abrem páginas por dentro. */
        val IN_APP = setOf(
            "org.telegram.messenger", "org.thunderdog.challegram", "com.reddit.frontpage",
            "com.instagram.android", "com.facebook.katana", "com.facebook.orca", "com.twitter.android",
            "com.google.android.googlequicksearchbox",
        )
        const val SAFE_PAGE = "https://www.google.com"
        val ADDRESS_IDS = setOf(
            "mozac_browser_toolbar_url_view", "ADDRESSBAR_URL_BOX", "ADDRESSBAR_URL", "url_bar",
        )
    }
}
