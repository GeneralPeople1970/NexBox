package com.nexbox.app.data

internal object LocationRockerSettingsChangePolicy {
    fun canRefreshSession(previous: RockerPreferences, next: RockerPreferences): Boolean {
        if (!next.enabled) return false
        val speedOnly = previous.copy(speedKmh = next.speedKmh) == next
        val positionOnly = previous.copy(
            baseX = next.baseX,
            baseY = next.baseY,
            positionRevision = next.positionRevision
        ) == next
        return speedOnly || positionOnly
    }
}
