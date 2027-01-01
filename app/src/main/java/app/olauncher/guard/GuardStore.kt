package app.olauncher.guard

import android.content.Context
import androidx.core.content.edit
import java.util.Calendar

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

    /** Períodos do bloqueio; lista vazia = sempre. Lê também o horário único da versão anterior. */
    var periods: List<Period>
        get() = prefs.getString("periods", null)?.let(GuardRules::decodePeriods)
            ?: prefs.getInt("start", -1).let { start ->
                if (start < 0) emptyList() else listOf(Period(127, start, prefs.getInt("end", -1)))
            }
        set(v) = prefs.edit(commit = true) { putString("periods", GuardRules.encodePeriods(v)) }

    var blockedApps: Set<String>
        get() = prefs.getStringSet("apps", emptySet())!!.toSet()
        set(v) = prefs.edit(commit = true) { putStringSet("apps", v) }

    /** Afrouxar os Reels pede o código mesmo com o Bloqueio Geral desligado. */
    var reelsLocked: Boolean
        get() = prefs.getBoolean("reelsLocked", false)
        set(v) = prefs.edit(commit = true) { putBoolean("reelsLocked", v) }
    var reelsRemovalAt: Long
        get() = prefs.getLong("reelsRemovalAt", 0)
        set(v) = prefs.edit(commit = true) { putLong("reelsRemovalAt", v) }

    /** Contador de um dia ("sites" ou "videos" bloqueados). */
    fun count(kind: String, day: Long): Int = prefs.getInt("count_${kind}_$day", 0)

    fun addCount(kind: String, now: Long) {
        val day = ReelsRules.day(now)
        prefs.edit {
            putInt("count_${kind}_$day", count(kind, day) + 1)
            prefs.all.keys.filter { it.startsWith("count_") && it.substringAfterLast('_').toLong() <= day - 14 }
                .forEach { remove(it) }
        }
    }

    var ownWords: Set<String>
        get() = prefs.getStringSet("words", emptySet())!!.toSet()
        set(v) = prefs.edit(commit = true) { putStringSet("words", v) }
    var feeds: Set<String>
        get() = prefs.getStringSet("feeds", emptySet())!!.toSet()
        set(v) = prefs.edit(commit = true) { putStringSet("feeds", v) }
    var pauseApps: Set<String>
        get() = prefs.getStringSet("pauseApps", emptySet())!!.toSet()
        set(v) = prefs.edit(commit = true) { putStringSet("pauseApps", v) }
    var motive: String
        get() = prefs.getString("motive", "").orEmpty()
        set(v) = prefs.edit(commit = true) { putString("motive", v) }
    var alternatives: Set<String>
        get() = prefs.getStringSet("alternatives", emptySet())!!.toSet()
        set(v) = prefs.edit { putStringSet("alternatives", v) }

    /** Fim do botão de emergência; 0 = desligado. */
    var panicUntil: Long
        get() = prefs.getLong("panicUntil", 0)
        set(v) = prefs.edit(commit = true) { putLong("panicUntil", v) }

    /** Horário de dormir em minutos do dia; início -1 = desligado. */
    var nightStart: Int
        get() = prefs.getInt("nightStart", -1)
        set(v) = prefs.edit(commit = true) { putInt("nightStart", v) }
    var nightEnd: Int
        get() = prefs.getInt("nightEnd", -1)
        set(v) = prefs.edit(commit = true) { putInt("nightEnd", v) }
    var morningFree: Boolean
        get() = prefs.getBoolean("morningFree", false)
        set(v) = prefs.edit(commit = true) { putBoolean("morningFree", v) }
    var nightGray: Boolean
        get() = prefs.getBoolean("nightGray", true)
        set(v) = prefs.edit(commit = true) { putBoolean("nightGray", v) }
    var nightApps: Set<String>
        get() = prefs.getStringSet("nightApps", emptySet())!!.toSet()
        set(v) = prefs.edit(commit = true) { putStringSet("nightApps", v) }

    /** A tela cinza foi ligada por este app (para não desligar a que a pessoa ligou). */
    var grayApplied: Boolean
        get() = prefs.getBoolean("grayApplied", false)
        set(v) = prefs.edit(commit = true) { putBoolean("grayApplied", v) }

    /** Travas de emergência ou de dormir aplicadas com o Bloqueio Geral desligado. */
    var hardLocked: Boolean
        get() = prefs.getBoolean("hardLocked", false)
        set(v) = prefs.edit(commit = true) { putBoolean("hardLocked", v) }

    var breakMin: Int
        get() = prefs.getInt("breakMin", 0)
        set(v) = prefs.edit { putInt("breakMin", v) }
    var tasks: List<String>
        get() = prefs.getString("tasks", "").orEmpty().split('\n').filter { it.isNotBlank() }
        set(v) = prefs.edit(commit = true) { putString("tasks", v.joinToString("\n")) }
    var phrases: Set<String>
        get() = prefs.getStringSet("phrases", emptySet())!!.toSet()
        set(v) = prefs.edit { putStringSet("phrases", v) }
    var habits: Set<String>
        get() = prefs.getStringSet("habits", emptySet())!!.toSet()
        set(v) = prefs.edit { putStringSet("habits", v) }

    /** Uma frase por dia, em rodízio. */
    fun phraseOfDay(now: Long): String? =
        phrases.sorted().let { if (it.isEmpty()) null else it[(ReelsRules.day(now) % it.size).toInt()] }

    /** Desde quando não há recaída, e a maior sequência já feita. */
    var cleanSince: Long
        get() = prefs.getLong("cleanSince", 0).takeIf { it > 0 }
            ?: System.currentTimeMillis().also { cleanSince = it }
        set(v) = prefs.edit { putLong("cleanSince", v) }
    var bestStreak: Int
        get() = prefs.getInt("bestStreak", 0)
        set(v) = prefs.edit { putInt("bestStreak", v) }

    fun hourCount(hour: Int): Int = prefs.getInt("hour_$hour", 0)

    /** Uma tentativa bloqueada ou um desligamento: a sequência recomeça e a hora é anotada. */
    fun relapse(now: Long = System.currentTimeMillis()) {
        bestStreak = maxOf(bestStreak, Progress.days(cleanSince, now))
        cleanSince = now
        val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        prefs.edit { putInt("hour_$hour", hourCount(hour) + 1) }
    }

    /** Texto das telas de bloqueio: o motivo e uma das alternativas. */
    fun blockedText(): String = listOfNotNull(
        motive.takeIf { it.isNotBlank() },
        alternatives.randomOrNull()?.let { "Que tal: $it?" },
    ).joinToString("\n\n")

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
            prefs.all.keys.filter { it.startsWith("usage_") && it.substringAfter('_').toLong() <= day - 14 }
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
