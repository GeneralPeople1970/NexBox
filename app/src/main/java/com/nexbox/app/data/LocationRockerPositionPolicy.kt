package com.nexbox.app.data

internal object LocationRockerPositionPolicy {
    fun nextRevision(
        currentX: Float,
        currentY: Float,
        nextX: Float,
        nextY: Float,
        currentRevision: Long
    ): Long = if (currentX != nextX || currentY != nextY) currentRevision + 1 else currentRevision
}
