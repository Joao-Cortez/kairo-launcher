package app.olauncher.guard

import android.content.Context
import androidx.core.content.edit

class GuardStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("app.olauncher.guard", Context.MODE_PRIVATE)

    var active: Boolean
        get() = prefs.getBoolean("active", false)
        set(v) = prefs.edit(commit = true) { putBoolean("active", v) }
    var paused: Boolean
        get() = prefs.getBoolean("paused", false)
        set(v) = prefs.edit(commit = true) { putBoolean("paused", v) }
    var dnsHost: String
        get() = prefs.getString("dns", DNS_HOSTS[0]) ?: DNS_HOSTS[0]
        set(v) = prefs.edit { putString("dns", v) }
    var lockDebugging: Boolean
        get() = prefs.getBoolean("lockDebugging", false)
        set(v) = prefs.edit { putBoolean("lockDebugging", v) }
    var removalRequestedAt: Long
        get() = prefs.getLong("removalAt", 0)
        set(v) = prefs.edit(commit = true) { putLong("removalAt", v) }
    var trusted: Set<String>
        get() = prefs.getStringSet("trusted", emptySet())!!.toSet()
        set(v) = prefs.edit { putStringSet("trusted", v) }
    var extraDomains: Set<String>
        get() = prefs.getStringSet("domains", emptySet())!!.toSet()
        set(v) = prefs.edit { putStringSet("domains", v) }
    var suspended: Set<String>
        get() = prefs.getStringSet("suspended", emptySet())!!.toSet()
        set(v) = prefs.edit(commit = true) { putStringSet("suspended", v) }

    /** Horário do bloqueio em minutos do dia; início -1 = sempre. */
    var scheduleStart: Int
        get() = prefs.getInt("start", -1)
        set(v) = prefs.edit(commit = true) { putInt("start", v) }
    var scheduleEnd: Int
        get() = prefs.getInt("end", -1)
        set(v) = prefs.edit(commit = true) { putInt("end", v) }

    var reelsMode: ReelsMode
        get() = ReelsMode.entries.getOrElse(prefs.getInt("reelsMode", 0)) { ReelsMode.OFF }
        set(v) = prefs.edit(commit = true) { putInt("reelsMode", v.ordinal) }
    var reelsLimitMin: Int
        get() = prefs.getInt("reelsLimit", 15)
        set(v) = prefs.edit { putInt("reelsLimit", v) }
    var reelsAllowMin: Int
        get() = prefs.getInt("reelsAllow", 5)
        set(v) = prefs.edit { putInt("reelsAllow", v) }
    var reelsEveryMin: Int
        get() = prefs.getInt("reelsEvery", 60)
        set(v) = prefs.edit { putInt("reelsEvery", v) }
    var reelsStories: Boolean
        get() = prefs.getBoolean("reelsStories", false)
        set(v) = prefs.edit { putBoolean("reelsStories", v) }
    var reelsDm: Boolean
        get() = prefs.getBoolean("reelsDm", true)
        set(v) = prefs.edit { putBoolean("reelsDm", v) }
    var reelsTimer: Boolean
        get() = prefs.getBoolean("reelsTimer", true)
        set(v) = prefs.edit { putBoolean("reelsTimer", v) }
    var reelsPauseUntil: Long
        get() = prefs.getLong("reelsPause", 0)
        set(v) = prefs.edit { putLong("reelsPause", v) }

    private var windowStart: Long
        get() = prefs.getLong("windowStart", 0)
        set(v) = prefs.edit { putLong("windowStart", v) }

    /** Segundos assistidos no intervalo atual. */
    fun usedInWindow(now: Long): Int {
        val start = ReelsRules.windowStart(now, windowStart, reelsEveryMin * 60_000L)
        if (start != windowStart) {
            windowStart = start
            prefs.edit { putInt("windowUsed", 0) }
        }
        return prefs.getInt("windowUsed", 0)
    }

    fun usedOn(day: Long): Int = prefs.getInt("usage_$day", 0)

    fun addUsage(seconds: Int, now: Long) {
        val inWindow = usedInWindow(now)
        val day = ReelsRules.day(now)
        prefs.edit {
            putInt("windowUsed", inWindow + seconds)
            putInt("usage_$day", usedOn(day) + seconds)
            // Guarda só os últimos 7 dias.
            prefs.all.keys.filter { it.startsWith("usage_") && it.substringAfter('_').toLong() <= day - 7 }
                .forEach { remove(it) }
        }
    }

    fun setCode(code: String) {
        val salt = GuardRules.newSalt()
        prefs.edit(commit = true) {
            putString("salt", salt)
            putString("hash", GuardRules.hashCode(code, salt))
        }
    }

    fun checkCode(code: String): Boolean {
        val salt = prefs.getString("salt", null) ?: return false
        return prefs.getString("hash", null) == GuardRules.hashCode(code, salt)
    }

    companion object {
        val DNS_HOSTS = listOf(
            "family-filter-dns.cleanbrowsing.org",
            "family.cloudflare-dns.com",
            "family.adguard-dns.com",
        )
    }
}
