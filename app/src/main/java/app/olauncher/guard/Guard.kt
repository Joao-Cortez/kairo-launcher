package app.olauncher.guard

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Telephony
import android.telecom.TelecomManager
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import androidx.annotation.RequiresApi
import java.util.Calendar
import kotlin.concurrent.thread

/**
 * Travas aplicadas como Device Owner. O modelo (DNS travado, restrições, código em papel,
 * espera de 48 horas e apps confiáveis) segue o do Déchaîner (Apache-2.0),
 * github.com/warleysr/dechainer, reescrito de forma reduzida.
 */
object Guard {
    private const val TAG = "Guard"

    /** Navegadores cuja barra de endereço é vigiada. Os demais são suspensos. */
    val WATCHED_BROWSERS = setOf(
        "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix",
        "org.mozilla.focus", "org.mozilla.klar", "com.android.chrome",
    )

    val supported get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    private fun dpm(c: Context) = c.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    fun admin(c: Context) = ComponentName(c, GuardAdminReceiver::class.java)
    fun isOwner(c: Context) = dpm(c).isDeviceOwnerApp(c.packageName)
    fun canWriteSettings(c: Context) =
        c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    private fun serviceName(c: Context) = ComponentName(c, BlockerService::class.java).flattenToString()

    private fun enabledServices(c: Context): List<String> =
        Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').filter { it.isNotBlank() }

    fun serviceEnabled(c: Context): Boolean {
        val mine = ComponentName(c, BlockerService::class.java)
        return enabledServices(c).any { ComponentName.unflattenFromString(it) == mine }
    }

    private fun setService(c: Context, on: Boolean) {
        if (!canWriteSettings(c)) return
        val mine = ComponentName(c, BlockerService::class.java)
        val others = enabledServices(c).filter { ComponentName.unflattenFromString(it) != mine }
        val all = if (on) others + serviceName(c) else others
        Settings.Secure.putString(
            c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, all.joinToString(":")
        )
        if (on) Settings.Secure.putInt(c.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
    }

    fun browsers(c: Context): Set<String> {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("http://www.example.com"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        return c.packageManager
            .queryIntentActivities(intent, PackageManager.MATCH_ALL or PackageManager.GET_RESOLVED_FILTER)
            // Um navegador aceita qualquer endereço; filtros presos a um domínio são apps comuns.
            .filter { info -> info.filter?.let { f: IntentFilter -> f.countDataAuthorities() == 0 } ?: false }
            .mapNotNull { it.activityInfo?.packageName }
            .filter { it != c.packageName }
            .toSet()
    }

    /** O bloqueio de sites está valendo agora (ligado e dentro do horário). */
    fun filtering(store: GuardStore): Boolean {
        if (!store.active) return false
        val now = Calendar.getInstance()
        return GuardRules.inPeriods(
            now.get(Calendar.DAY_OF_WEEK) - 1,
            now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE),
            store.periods,
        )
    }

    fun panicking(store: GuardStore) = store.panicUntil > System.currentTimeMillis()

    /** Horário de dormir (com a hora a mais da manhã, se pedida) valendo agora. */
    fun night(store: GuardStore): Boolean {
        if (store.nightStart < 0) return false
        val now = Calendar.getInstance()
        val end = (store.nightEnd + if (store.morningFree) 60 else 0) % 1440
        return GuardRules.inPeriods(
            now.get(Calendar.DAY_OF_WEEK) - 1,
            now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE),
            listOf(Period(127, store.nightStart, end)),
        )
    }

    private fun wantsService(store: GuardStore) =
        store.active || store.reelsMode != ReelsMode.OFF || store.pauseApps.isNotEmpty() || panicking(store) ||
            store.nightStart >= 0 || store.breakMin > 0

    /** Telefone, mensagens, relógio e o que a pessoa liberou para a noite. */
    private fun nightAllowed(c: Context, store: GuardStore): Set<String> {
        val clocks = c.packageManager
            .queryIntentActivities(Intent(AlarmClock.ACTION_SHOW_ALARMS), PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName }
        return store.nightApps + clocks + listOfNotNull(
            (c.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).defaultDialerPackage,
            Telephony.Sms.getDefaultSmsPackage(c),
            Settings.Secure.getString(c.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/'),
            "com.android.settings", c.packageName,
        )
    }

    private fun nightTarget(c: Context, store: GuardStore): Set<String> = c.packageManager
        .queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL
        )
        .map { it.activityInfo.packageName }
        .toSet() - nightAllowed(c, store)

    private fun applyGray(c: Context, on: Boolean) {
        val store = GuardStore(c)
        if (!canWriteSettings(c) || on == store.grayApplied) return
        val resolver = c.contentResolver
        if (on) Settings.Secure.putInt(resolver, "accessibility_display_daltonizer", 0)
        Settings.Secure.putInt(resolver, "accessibility_display_daltonizer_enabled", if (on) 1 else 0)
        store.grayApplied = on
    }

    /** Deixa suspensos exatamente os pacotes de [target]. */
    private fun suspendOnly(c: Context, target: Set<String>) {
        suspend(c, GuardStore(c).suspended - target, false)
        suspend(c, target, true)
    }

    /** Emergência: navegadores e apps escolhidos fechados até o fim, sem cancelar. */
    fun startPanic(c: Context, minutes: Int) {
        if (!isOwner(c)) return
        val store = GuardStore(c)
        store.panicUntil = System.currentTimeMillis() + minutes * 60_000L
        enforce(c)
    }

    /** Liga o DNS do filtro dentro do horário e devolve o automático fora dele. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun applyDns(c: Context, on: Boolean) {
        val mode = Settings.Global.getString(c.contentResolver, "private_dns_mode")
        val host = Settings.Global.getString(c.contentResolver, "private_dns_specifier")
        val wanted = GuardStore(c).dnsHost
        if (!on) {
            if (mode == "hostname") dpm(c).setGlobalPrivateDnsModeOpportunistic(admin(c))
        } else if (mode != "hostname" || host != wanted) {
            // Testa o servidor pela rede: nunca na thread principal.
            thread { setDns(c.applicationContext, wanted) }
        }
    }

    private fun suspend(c: Context, packages: Set<String>, suspended: Boolean) {
        if (packages.isEmpty()) return
        val installed = packages.filter { p ->
            runCatching { c.packageManager.getPackageInfo(p, 0) }.isSuccess
        }
        if (installed.isEmpty()) return
        val failed = dpm(c).setPackagesSuspended(admin(c), installed.toTypedArray(), suspended).toSet()
        val store = GuardStore(c)
        val done = installed.toSet() - failed
        store.suspended = if (suspended) store.suspended + done else store.suspended - done
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun restrictions(lockDebugging: Boolean) = listOfNotNull(
        UserManager.DISALLOW_CONFIG_PRIVATE_DNS,
        UserManager.DISALLOW_CONFIG_VPN,
        UserManager.DISALLOW_CONFIG_DATE_TIME,
        UserManager.DISALLOW_SAFE_BOOT,
        UserManager.DISALLOW_ADD_USER,
        UserManager.DISALLOW_DEBUGGING_FEATURES.takeIf { lockDebugging },
    )

    /** Bloqueia enquanto testa o servidor DNS: chamar fora da thread principal. */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun setDns(c: Context, host: String): Boolean = try {
        val ok = dpm(c).setGlobalPrivateDnsModeSpecifiedHost(admin(c), host) ==
            DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR
        if (ok) GuardStore(c).dnsHost = host
        ok
    } catch (e: Exception) {
        Log.w(TAG, "DNS", e)
        false
    }

    /** Liga tudo. Chamar fora da thread principal. */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun activate(c: Context, code: String): Boolean {
        if (!isOwner(c) || !canWriteSettings(c)) return false
        val store = GuardStore(c)
        if (!setDns(c, store.dnsHost)) return false
        store.setCode(code)
        store.removalRequestedAt = 0
        store.paused = false
        store.cleanSince = System.currentTimeMillis()
        store.active = true
        enforce(c)
        return true
    }

    /** Reaplica as travas. Seguro chamar várias vezes. */
    fun enforce(c: Context) {
        val store = GuardStore(c)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        try {
            val panic = panicking(store)
            if (!panic) store.panicUntil = 0
            val night = night(store)
            applyGray(c, night && store.nightGray)
            if (!store.active) {
                // Reels, pausa e lembretes só precisam da vigilância; não exigem administrador.
                if (wantsService(store) != serviceEnabled(c) && !store.paused) setService(c, wantsService(store))
                if (!isOwner(c)) return
                dpm(c).setShortSupportMessage(admin(c), store.motive.ifBlank { null })
                // Emergência e horário de dormir fecham apps mesmo sem o Bloqueio Geral.
                if (panic || night) {
                    store.hardLocked = true
                    dpm(c).addUserRestriction(admin(c), UserManager.DISALLOW_CONFIG_DATE_TIME)
                    dpm(c).setUninstallBlocked(admin(c), c.packageName, true)
                    @Suppress("DEPRECATION")
                    dpm(c).setAutoTimeRequired(admin(c), true)
                    val target = mutableSetOf<String>()
                    if (panic) target += browsers(c) + WATCHED_BROWSERS + store.blockedApps - c.packageName
                    if (night) target += nightTarget(c, store)
                    suspendOnly(c, target)
                } else if (store.hardLocked) {
                    store.hardLocked = false
                    dpm(c).clearUserRestriction(admin(c), UserManager.DISALLOW_CONFIG_DATE_TIME)
                    dpm(c).setUninstallBlocked(admin(c), c.packageName, false)
                    @Suppress("DEPRECATION")
                    dpm(c).setAutoTimeRequired(admin(c), false)
                    suspendOnly(c, emptySet())
                }
                return
            }
            if (!isOwner(c)) return
            val dpm = dpm(c)
            val admin = admin(c)
            val filtering = filtering(store)
            restrictions(store.lockDebugging).forEach { dpm.addUserRestriction(admin, it) }
            dpm.setShortSupportMessage(admin, store.motive.ifBlank { null })
            dpm.setUninstallBlocked(admin, c.packageName, true)
            @Suppress("DEPRECATION")
            dpm.setAutoTimeRequired(admin, true)
            applyDns(c, filtering)
            if (store.paused) setService(c, false) else if (!serviceEnabled(c)) setService(c, true)

            val target = mutableSetOf<String>()
            if (filtering || panic) {
                target += browsers(c) - WATCHED_BROWSERS
                target += store.blockedApps - c.packageName
            }
            if (night) target += nightTarget(c, store)
            // Sem a vigilância, os navegadores vigiados ficam suspensos.
            if (panic || (filtering && (store.paused || !serviceEnabled(c)))) target += WATCHED_BROWSERS
            suspendOnly(c, target)
        } catch (e: Exception) {
            Log.e(TAG, "enforce", e)
        }
    }

    /** Pausa a vigilância para um app de banco; os navegadores ficam suspensos nesse tempo. */
    fun pause(c: Context) {
        val store = GuardStore(c)
        if (!wantsService(store) || store.paused || !canWriteSettings(c)) return
        store.paused = true
        if (store.active) enforce(c) else setService(c, false)
    }

    fun onLauncherResume(c: Context) {
        GuardStore(c).paused = false
        enforce(c)
    }

    /** Desfaz todas as travas, mas mantém o app como administrador. */
    fun deactivate(c: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val store = GuardStore(c)
        if (store.active) store.relapse()
        store.active = false
        store.paused = false
        store.removalRequestedAt = 0
        if (!isOwner(c)) return
        val dpm = dpm(c)
        val admin = admin(c)
        restrictions(true).forEach { dpm.clearUserRestriction(admin, it) }
        dpm.setUninstallBlocked(admin, c.packageName, false)
        @Suppress("DEPRECATION")
        dpm.setAutoTimeRequired(admin, false)
        dpm.setGlobalPrivateDnsModeOpportunistic(admin)
        suspend(c, store.suspended, false)
        // Religa o que não depende do Bloqueio Geral (Reels, pausa, emergência).
        enforce(c)
    }

    /** Fecha a janela flutuante de um app: suspender e soltar em seguida encerra a janela. */
    fun closeApp(c: Context, pkg: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !isOwner(c)) return false
        if (pkg in GuardStore(c).suspended) return true
        return try {
            val dpm = dpm(c)
            dpm.setPackagesSuspended(admin(c), arrayOf(pkg), true)
            dpm.setPackagesSuspended(admin(c), arrayOf(pkg), false)
            true
        } catch (e: Exception) {
            Log.w(TAG, "janela", e)
            false
        }
    }

    fun removeOwner(c: Context) {
        deactivate(c)
        if (!isOwner(c)) return
        @Suppress("DEPRECATION")
        dpm(c).clearDeviceOwnerApp(c.packageName)
        runCatching { dpm(c).removeActiveAdmin(admin(c)) }
    }
}
