package ru.local.scud.match

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MatcherTest {

    private fun unit(vararg v: Double) = FloatArray(v.size) { v[it].toFloat() }

    @Test
    fun cosineOfIdenticalVectorsIsOne() {
        val a = unit(1.0, 2.0, 3.0)
        assertEquals(1.0f, Matcher.cosine(a, a), 1e-5f)
    }

    @Test
    fun cosineOfOrthogonalVectorsIsZero() {
        assertEquals(0.0f, Matcher.cosine(unit(1.0, 0.0), unit(0.0, 1.0)), 1e-5f)
    }

    @Test
    fun cosineIsScaleInvariant() {
        val a = unit(1.0, 2.0)
        val b = unit(3.0, 6.0)
        assertEquals(1.0f, Matcher.cosine(a, b), 1e-5f)
    }

    @Test
    fun cosineRejectsDimensionMismatch() {
        try {
            Matcher.cosine(unit(1.0, 2.0), unit(1.0))
            org.junit.Assert.fail("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
        }
    }

    @Test
    fun bestPerNameKeepsMaxSim() {
        val best = Matcher.bestPerName(
            listOf(Candidate("Ann", 0.5f), Candidate("Bob", 0.7f), Candidate("Ann", 0.9f))
        )
        assertEquals(2, best.size)
        assertEquals("Ann", best[0].name)
        assertEquals(0.9f, best[0].sim, 1e-6f)
        assertEquals("Bob", best[1].name)
    }

    @Test
    fun decideReturnsNullBelowThreshold() {
        val c = listOf(Candidate("Ann", 0.4f))
        assertNull(Matcher.decide(null, c, threshold = 0.65f, hysteresisMargin = 0.08f))
    }

    @Test
    fun decidePicksBestAboveThreshold() {
        val c = listOf(Candidate("Ann", 0.5f), Candidate("Bob", 0.8f))
        val shown = Matcher.decide(null, c, threshold = 0.65f, hysteresisMargin = 0.08f)
        assertEquals("Bob", shown?.name)
    }

    @Test
    fun decideKeepsPreviousNameWithinHysteresisMargin() {
        // Ann currently shown; Bob is only 0.05 better -> stay on Ann.
        val c = listOf(Candidate("Ann", 0.72f), Candidate("Bob", 0.77f))
        val shown = Matcher.decide("Ann", c, threshold = 0.65f, hysteresisMargin = 0.08f)
        assertEquals("Ann", shown?.name)
    }

    @Test
    fun decideSwitchesWhenPreviousDropsFarBehind() {
        val c = listOf(Candidate("Ann", 0.60f), Candidate("Bob", 0.85f))
        val shown = Matcher.decide("Ann", c, threshold = 0.65f, hysteresisMargin = 0.08f)
        assertEquals("Bob", shown?.name)
    }

    @Test
    fun decideSwitchesWhenPreviousFallsBelowThreshold() {
        val c = listOf(Candidate("Ann", 0.50f), Candidate("Bob", 0.68f))
        val shown = Matcher.decide("Ann", c, threshold = 0.65f, hysteresisMargin = 0.08f)
        assertEquals("Bob", shown?.name)
    }

    @Test
    fun percentCalibration() {
        assertEquals(72, Matcher.confidencePercent(0.72f, 1.0f))
        assertEquals(90, Matcher.confidencePercent(0.72f, 0.8f)) // stretch low sims up
        assertEquals(48, Matcher.confidencePercent(0.72f, 1.5f)) // compress
        assertEquals(100, Matcher.confidencePercent(1.2f, 1.0f)) // clamp
        assertEquals(0, Matcher.confidencePercent(-0.3f, 1.0f)) // clamp low
    }
}
