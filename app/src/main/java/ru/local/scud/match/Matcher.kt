package ru.local.scud.match

import kotlin.math.sqrt

/** One candidate match: person name + raw cosine similarity [-1..1]. */
data class Candidate(val name: String, val sim: Float)

/**
 * Pure matching logic: cosine similarity, threshold with hysteresis,
 * percent calibration. Kept UI-free so it is unit-testable.
 */
object Matcher {

    /** Cosine similarity of two L2-normalized vectors (defensive re-normalize). */
    fun cosine(a: FloatArray, b: FloatArray): Float {
        require(a.size == b.size) { "embedding dimensions differ: ${a.size} vs ${b.size}" }
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        if (na == 0.0 || nb == 0.0) return 0f
        return (dot / (sqrt(na) * sqrt(nb))).toFloat()
    }

    /** Best (highest similarity) candidate for each person name. */
    fun bestPerName(candidates: List<Candidate>): List<Candidate> =
        candidates.groupBy { it.name }
            .map { (name, list) -> Candidate(name, list.maxOf { it.sim }) }
            .sortedByDescending { it.sim }

    /**
     * Hysteresis decision to prevent name flicker.
     *
     * @param previous currently displayed name (or null)
     * @param previousBestSim best similarity [previous] achieved on the current frame
     * @param candidates best-per-name candidates for the current frame
     * @param threshold raw cosine threshold to display any name
     * @param hysteresisMargin how much worse [previous] may be than the new best
     *        before switching to another name
     * @return candidate to display, or null when nothing should be shown
     */
    fun decide(
        previous: String?,
        candidates: List<Candidate>,
        threshold: Float,
        hysteresisMargin: Float,
    ): Candidate? {
        val best = candidates.maxByOrNull { it.sim } ?: return null
        if (best.sim < threshold) return null
        if (previous != null) {
            val prev = candidates.firstOrNull { it.name == previous }
            if (prev != null && prev.sim >= threshold && best.sim - prev.sim <= hysteresisMargin) {
                return prev // stick with the currently shown person
            }
        }
        return best
    }

    /**
     * Raw cosine similarity -> user-facing confidence percent.
     * calCoef < 1 stretches similarity to higher percents, > 1 compresses.
     */
    fun confidencePercent(sim: Float, calCoef: Float): Int {
        val pct = (sim / calCoef) * 100.0
        return pct.toInt().coerceIn(0, 100)
    }
}
