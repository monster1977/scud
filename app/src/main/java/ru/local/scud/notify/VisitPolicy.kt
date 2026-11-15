package ru.local.scud.notify

/**
 * "One report per sighting" rule shared by the voice announcer and the HTTP push.
 *
 * A name is reported once; the same name is reported again only after [repeatCooldownMs],
 * while [personLost] (nobody recognized in frame) re-arms the policy so that the next
 * visit is reported immediately. Keeping this in one place makes the spoken name and the
 * server message describe the very same visit.
 */
class VisitPolicy(private val repeatCooldownMs: Long = REPEAT_COOLDOWN_MS) {

    private var lastReported: String? = null
    private var lastReportedAt = 0L

    /** True when [name] is not reported recently: a new person, or the cooldown has expired. */
    fun shouldReport(name: String?, now: Long = System.currentTimeMillis()): Boolean {
        if (name.isNullOrBlank()) return false
        if (name == lastReported && now - lastReportedAt < repeatCooldownMs) return false
        return true
    }

    /** Remembers that [name] was reported at [now]. */
    fun reported(name: String, now: Long = System.currentTimeMillis()) {
        lastReported = name
        lastReportedAt = now
    }

    /** Nobody is recognized now: the next recognized person is reported at once. */
    fun personLost() {
        lastReported = null
        lastReportedAt = 0L
    }

    /** The person currently reported, or null when nobody is "in the room". */
    fun currentPerson(): String? = lastReported

    companion object {
        /** Same cooldown the voice announcement uses. */
        const val REPEAT_COOLDOWN_MS = 45_000L
    }
}
