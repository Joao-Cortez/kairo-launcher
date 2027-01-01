package app.olauncher.guard

import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Um período do horário. [days]: bit 0 = domingo. Minutos desde a meia-noite. */
data class Period(val days: Int, val start: Int, val end: Int)

/** Decisões do bloqueio sem dependência do Android, para poder testar no computador. */
object GuardRules {
    const val REMOVAL_DELAY_MS = 48L * 60 * 60 * 1000

    // Sem 0/O e 1/I para não confundir na hora de copiar do papel.
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val hostWords = listOf("porn", "xvideos", "xnxx", "xhamster", "redtube", "hentai", "brazzers")
    private val searchWords = setOf(
        "porn", "porno", "pornô", "pornografia", "xvideos", "xnxx", "xhamster", "redtube", "hentai", "xxx"
    )

    fun host(text: String): String? {
        var t = text.trim().lowercase()
        if (t.isEmpty() || t.any { it.isWhitespace() }) return null
        t = t.substringAfter("://")
        t = t.takeWhile { it != '/' && it != '?' && it != '#' }
        t = t.substringAfterLast('@').substringBefore(':').trimEnd('.')
        t = t.removePrefix("www.")
        if ('.' !in t || t.startsWith('.')) return null
        return t
    }

    private fun domainListed(host: String, domains: Set<String>): Boolean {
        var h = host
        while ('.' in h) {
            if (h in domains) return true
            h = h.substringAfter('.')
        }
        return false
    }

    private fun hasSearchWord(text: String): Boolean =
        text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).any { it in searchWords }

    /** Sites cujo feed pode ser bloqueado inteiro no navegador. */
    val FEEDS = linkedMapOf(
        "Reddit" to listOf("reddit.com"),
        "X (Twitter)" to listOf("x.com", "twitter.com"),
        "TikTok" to listOf("tiktok.com"),
        "Instagram" to listOf("instagram.com"),
        "Facebook" to listOf("facebook.com"),
    )

    private fun letters(text: String): String =
        " " + text.lowercase().replace("%20", " ").split(Regex("[^\\p{L}\\p{N}]+")).joinToString(" ") + " "

    /** Palavra ou expressão inteira escolhida pela pessoa. */
    fun hasOwnWord(text: String, words: Set<String>): Boolean {
        if (words.isEmpty()) return false
        val all = letters(text)
        return words.any { letters(it).isNotBlank() && letters(it) in all }
    }

    /** [text] é um endereço de um domínio da lista (sem olhar palavras de busca). */
    fun isBlockedHost(text: String, domains: Set<String>, extra: Set<String>): Boolean {
        val host = host(text) ?: return false
        return domainListed(host, domains) || domainListed(host, extra)
    }

    /** [text] é o que a barra de endereço mostra: um endereço ou os termos de uma busca. */
    fun isBlocked(text: String, domains: Set<String>, extra: Set<String>): Boolean {
        val host = host(text)
        if (host == null) return hasSearchWord(text)
        if (domainListed(host, domains) || domainListed(host, extra)) return true
        if (host.endsWith(".xxx") || host.endsWith(".porn") || host.endsWith(".sex")) return true
        if (host.split('.').any { label -> hostWords.any { it in label } }) return true
        val query = Regex("[?&](?:q|query|search_query)=([^&#]*)").find(text)?.groupValues?.get(1)
        return query != null && hasSearchWord(query.replace('+', ' ').replace("%20", " "))
    }

    /**
     * Texto que só existe na tela "DNS sobre HTTPS" do Firefox (a explicação dela), em vários idiomas.
     * Lá um servidor digitado por IP passa por cima do DNS privado do Android.
     */
    fun isSecureDnsText(text: String): Boolean =
        text.contains("Domain Name System", ignoreCase = true) && text.contains("HTTPS", ignoreCase = true)

    fun newCode(random: SecureRandom = SecureRandom()): String =
        (1..16).map { ALPHABET[random.nextInt(ALPHABET.length)] }
            .joinToString("").chunked(4).joinToString("-")

    fun normalizeCode(code: String): String = code.uppercase().filter { it in ALPHABET }

    fun newSalt(random: SecureRandom = SecureRandom()): String =
        ByteArray(16).also(random::nextBytes).toHex()

    fun hashCode(code: String, salt: String): String {
        val spec = PBEKeySpec(normalizeCode(code).toCharArray(), salt.toByteArray(), 20_000, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded.toHex()
    }

    /** Tempo que falta para liberar a remoção; -1 quando não há pedido. */
    fun remainingMs(requestedAt: Long, now: Long): Long =
        if (requestedAt <= 0) -1 else (requestedAt + REMOVAL_DELAY_MS - now).coerceIn(0, REMOVAL_DELAY_MS)

    /**
     * Sem período nenhum vale sempre. Um período que vira a noite pertence ao dia em que começa;
     * [start] igual a [end] vale o dia inteiro. [day]: 0 = domingo.
     */
    fun inPeriods(day: Int, now: Int, periods: List<Period>): Boolean {
        if (periods.isEmpty()) return true
        fun Period.on(d: Int) = days and (1 shl d) != 0
        return periods.any { p ->
            when {
                p.start == p.end -> p.on(day)
                p.start < p.end -> p.on(day) && now >= p.start && now < p.end
                else -> (p.on(day) && now >= p.start) || (p.on((day + 6) % 7) && now < p.end)
            }
        }
    }

    fun encodePeriods(periods: List<Period>): String =
        periods.joinToString(";") { "${it.days},${it.start},${it.end}" }

    fun decodePeriods(text: String): List<Period> = text.split(';').mapNotNull { item ->
        val n = item.split(',').mapNotNull { it.toIntOrNull() }
        if (n.size == 3) Period(n[0], n[1], n[2]) else null
    }

    private val dayNames = listOf("dom", "seg", "ter", "qua", "qui", "sex", "sáb")

    fun daysText(days: Int): String = when (days) {
        127 -> "todos os dias"
        62 -> "seg a sex"
        65 -> "fim de semana"
        else -> (0..6).filter { days and (1 shl it) != 0 }.joinToString(", ") { dayNames[it] }
    }

    fun clock(minutes: Int): String = "%02d:%02d".format(minutes / 60, minutes % 60)

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}
