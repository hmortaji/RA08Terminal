package com.diba.gateway.terminal.data

/**
 * Remembers when each person last had a result, so the same person is not recognised, let in or logged again
 * until [seconds] have passed. Other people are not affected. 0 seconds turns it off.
 */
class RepeatGuard {
    private val last = HashMap<String, Long>()

    /** True if [personId] had a result less than [seconds] ago and should be ignored now. */
    @Synchronized
    fun shouldIgnore(personId: String, now: Long, seconds: Int): Boolean {
        if (seconds <= 0) return false
        val at = last[personId] ?: return false
        return now - at in 0 until seconds * 1000L
    }

    /** When the repeat time for [personId] ends, or 0 if it is not waiting. */
    @Synchronized
    fun until(personId: String, seconds: Int): Long = last[personId]?.let { it + seconds * 1000L } ?: 0L

    /** Records a result for [personId] and forgets people whose wait ran out long ago. */
    @Synchronized
    fun record(personId: String, now: Long) {
        last[personId] = now
        if (last.size > 200) last.entries.removeAll { now - it.value > 3_600_000L }
    }

    @Synchronized fun clear() = last.clear()
}
