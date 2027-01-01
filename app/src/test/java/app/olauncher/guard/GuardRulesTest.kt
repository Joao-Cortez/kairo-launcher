package app.olauncher.guard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardRulesTest {
    private val domains = setOf("bad.example", "sub.site.example")
    private fun blocked(t: String) = GuardRules.isBlocked(t, domains, setOf("mine.example"))

    @Test fun extractsHost() {
        assertEquals("bad.example", GuardRules.host("https://user@www.Bad.example:443/a?b"))
        assertNull(GuardRules.host("receita de bolo"))
    }

    @Test fun blocksListedDomainsAndSubdomains() {
        assertTrue(blocked("bad.example"))
        assertTrue(blocked("m.bad.example/x"))
        assertTrue(blocked("mine.example"))
        assertFalse(blocked("site.example"))
        assertFalse(blocked("notbad.example"))
    }

    @Test fun blocksByWord() {
        assertTrue(blocked("superporn.example"))
        assertTrue(blocked("video porno"))
        assertTrue(blocked("google.com/search?q=xxx+videos"))
        assertFalse(blocked("receita de bolo"))
        assertFalse(blocked("en.wikipedia.org/wiki/Essex"))
        assertFalse(blocked("sussex.ac.uk"))
    }

    @Test fun ownWords() {
        val words = setOf("apostas", "jogo do tigre")
        assertTrue(GuardRules.hasOwnWord("google.com/search?q=apostas+online", words))
        assertTrue(GuardRules.hasOwnWord("Jogo%20do%20Tigre", words))
        assertFalse(GuardRules.hasOwnWord("jogo do bicho", words))
        assertFalse(GuardRules.hasOwnWord("apostasia", words))
        assertFalse(GuardRules.hasOwnWord("qualquer", emptySet()))
    }

    @Test fun progress() {
        val day = 86_400_000L
        assertEquals(0, Progress.days(0, 5 * day))
        assertEquals(3, Progress.days(2 * day, 5 * day))
        assertEquals(7, Progress.nextGoal(3))
        assertEquals(730, Progress.nextGoal(400))
        assertEquals(listOf(23, 1), Progress.riskHours(List(24) { if (it == 23) 5 else if (it == 1) 2 else 0 }))
    }

    @Test fun recoveryCode() {
        val code = GuardRules.newCode()
        assertEquals(16, GuardRules.normalizeCode(code).length)
        assertEquals(GuardRules.hashCode(code, "s"), GuardRules.hashCode(code.lowercase().replace("-", " "), "s"))
    }

    @Test fun removalDelay() {
        assertEquals(-1, GuardRules.remainingMs(0, 5))
        assertEquals(GuardRules.REMOVAL_DELAY_MS, GuardRules.remainingMs(1000, 1000))
        assertEquals(0, GuardRules.remainingMs(1000, 1000 + GuardRules.REMOVAL_DELAY_MS + 1))
    }
}

class ScheduleAndReelsTest {
    @org.junit.Test
    fun periodos() {
        fun on(day: Int, minute: Int, vararg p: Period) = GuardRules.inPeriods(day, minute, p.toList())
        org.junit.Assert.assertTrue(on(0, 0))
        val work = Period(62, 540, 1080)
        org.junit.Assert.assertTrue(on(1, 600, work))
        org.junit.Assert.assertFalse(on(1, 1080, work))
        org.junit.Assert.assertFalse(on(0, 600, work))
        // Vira a noite: começa sexta (5) às 22:00 e vale até sábado 07:00.
        val night = Period(1 shl 5, 1320, 420)
        org.junit.Assert.assertTrue(on(5, 23 * 60, night))
        org.junit.Assert.assertTrue(on(6, 60, night))
        org.junit.Assert.assertFalse(on(5, 60, night))
        org.junit.Assert.assertFalse(on(6, 23 * 60, night))
        // Domingo de madrugada pertence ao sábado (6).
        org.junit.Assert.assertTrue(on(0, 60, Period(1 shl 6, 1320, 420)))
        // Dois períodos no mesmo dia; início igual ao fim vale o dia inteiro.
        org.junit.Assert.assertTrue(on(1, 1300, work, Period(127, 1260, 1380)))
        org.junit.Assert.assertTrue(on(0, 5, Period(1, 0, 0)))
        val list = listOf(work, night)
        org.junit.Assert.assertEquals(list, GuardRules.decodePeriods(GuardRules.encodePeriods(list)))
        org.junit.Assert.assertTrue(GuardRules.decodePeriods("").isEmpty())
        org.junit.Assert.assertEquals("seg a sex", GuardRules.daysText(62))
    }

    @org.junit.Test
    fun reels() {
        org.junit.Assert.assertFalse(ReelsRules.shouldBlock(ReelsMode.OFF, 999, 0, 999, 0))
        org.junit.Assert.assertTrue(ReelsRules.shouldBlock(ReelsMode.ALL, 0, 9, 0, 9))
        org.junit.Assert.assertFalse(ReelsRules.shouldBlock(ReelsMode.LIMIT, 899, 15, 0, 1))
        org.junit.Assert.assertTrue(ReelsRules.shouldBlock(ReelsMode.LIMIT, 900, 15, 0, 1))
        org.junit.Assert.assertTrue(ReelsRules.shouldBlock(ReelsMode.INTERVAL, 0, 1, 300, 5))
        org.junit.Assert.assertEquals(10L, ReelsRules.windowStart(50, 10, 100))
        org.junit.Assert.assertEquals(200L, ReelsRules.windowStart(200, 10, 100))
    }

    @Test
    fun secureDnsScreenText() {
        assertTrue(GuardRules.isSecureDnsText("O DNS (Domain Name System) sobre HTTPS envia suas requisições"))
        assertFalse(GuardRules.isSecureDnsText("DNS sobre HTTPS"))
    }
}
