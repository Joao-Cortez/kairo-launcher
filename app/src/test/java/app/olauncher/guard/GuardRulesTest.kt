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
    fun janela() {
        org.junit.Assert.assertTrue(GuardRules.inWindow(0, -1, -1))
        org.junit.Assert.assertTrue(GuardRules.inWindow(600, 540, 1080))
        org.junit.Assert.assertFalse(GuardRules.inWindow(1080, 540, 1080))
        // Vira a noite: 22:00 às 07:00.
        org.junit.Assert.assertTrue(GuardRules.inWindow(23 * 60, 1320, 420))
        org.junit.Assert.assertTrue(GuardRules.inWindow(0, 1320, 420))
        org.junit.Assert.assertFalse(GuardRules.inWindow(420, 1320, 420))
        org.junit.Assert.assertFalse(GuardRules.inWindow(12 * 60, 1320, 420))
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
}
