package app.olauncher.guard

import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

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

    /** Minutos desde a meia-noite. [start] negativo ou igual a [end] vale o dia todo; aceita virar a noite. */
    fun inWindow(now: Int, start: Int, end: Int): Boolean = when {
        start < 0 || start == end -> true
        start < end -> now in start until end
        else -> now >= start || now < end
    }

    fun clock(minutes: Int): String = "%02d:%02d".format(minutes / 60, minutes % 60)

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}
