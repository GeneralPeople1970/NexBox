package com.nexbox.app.data

internal class UnconfirmedRockerStops(private val maximumEntries: Int = 64) {
    private val expirations = linkedMapOf<String, Long>()
    private var overflowUnknownUntil = 0L

    init {
        require(maximumEntries > 0)
    }

    fun markUnknown(target: String, now: Long, durationMillis: Long) {
        require(target.isNotBlank() && now >= 0L && durationMillis > 0L)
        prune(now)
        val expiresAt = now + durationMillis
        val existing = expirations[target]
        if (existing != null) {
            expirations[target] = maxOf(existing, expiresAt)
        } else if (expirations.size < maximumEntries) {
            expirations[target] = expiresAt
        } else {
            val longestTracked = expirations.values.maxOrNull() ?: now
            overflowUnknownUntil = maxOf(overflowUnknownUntil, expiresAt, longestTracked)
        }
    }

    fun clear(target: String) {
        expirations.remove(target)
    }

    fun isUnknown(target: String, now: Long): Boolean {
        require(now >= 0L)
        prune(now)
        return overflowUnknownUntil > now || (expirations[target] ?: 0L) > now
    }

    private fun prune(now: Long) {
        expirations.entries.removeAll { it.value <= now }
        if (overflowUnknownUntil <= now) overflowUnknownUntil = 0L
    }
}
