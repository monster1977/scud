package ru.local.scud.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisitPolicyTest {

    private val t0 = 1_000_000L

    @Test
    fun firstSightingIsReportedAtOnce() {
        val policy = VisitPolicy()
        assertTrue(policy.shouldReport("Жуков Андрей", t0))
        policy.reported("Жуков Андрей", t0)
        assertFalse(policy.shouldReport("Жуков Андрей", t0 + 1_000))
    }

    @Test
    fun repeatIsAllowedOnlyAfterTheCooldown() {
        val policy = VisitPolicy()
        policy.reported("Жуков Андрей", t0)
        assertFalse(policy.shouldReport("Жуков Андрей", t0 + VisitPolicy.REPEAT_COOLDOWN_MS - 1))
        assertTrue(policy.shouldReport("Жуков Андрей", t0 + VisitPolicy.REPEAT_COOLDOWN_MS))
    }

    @Test
    fun personLostArmsTheNextVisitImmediately() {
        val policy = VisitPolicy()
        policy.reported("Жуков Андрей", t0)
        policy.personLost()
        assertTrue(policy.shouldReport("Жуков Андрей", t0 + 2_000))
    }

    @Test
    fun anotherPersonIsReportedWithoutWaiting() {
        val policy = VisitPolicy()
        policy.reported("Жуков Андрей", t0)
        assertTrue(policy.shouldReport("Иванова Мария", t0 + 100))
        policy.reported("Иванова Мария", t0 + 100)
        assertFalse(policy.shouldReport("Иванова Мария", t0 + 200))
    }

    @Test
    fun blankOrMissingNameIsNeverReported() {
        val policy = VisitPolicy()
        assertFalse(policy.shouldReport(null, t0))
        assertFalse(policy.shouldReport("", t0))
        assertFalse(policy.shouldReport("   ", t0))
    }

    @Test
    fun currentPersonTracksWhoIsInTheRoom() {
        val policy = VisitPolicy()
        assertNull(policy.currentPerson())
        policy.reported("Жуков Андрей", t0)
        assertEquals("Жуков Андрей", policy.currentPerson())
        policy.personLost()
        assertNull(policy.currentPerson())
    }
}
