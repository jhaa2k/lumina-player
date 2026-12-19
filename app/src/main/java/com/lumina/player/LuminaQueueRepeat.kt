package com.lumina.player

internal fun nextLuminaQueueIndex(index: Int, size: Int, autoNext: Boolean, repeatQueue: Boolean): Int? {
    if (size < 2 || index !in 0 until size || (!autoNext && !repeatQueue)) return null
    if (index < size - 1) return index + 1
    return if (repeatQueue) 0 else null
}
