package com.rokt.roktux.component

import java.util.IdentityHashMap

internal class BlurLayerBudget private constructor(
    val maxLayers: Int,
    val maxLayerBytes: Long,
    val maxTotalBytes: Long,
    private val scaleToDisplay: Boolean,
) {
    constructor(maxLayers: Int = DEFAULT_MAX_LAYERS) : this(
        maxLayers = maxLayers,
        maxLayerBytes = DEFAULT_MAX_LAYER_BYTES,
        maxTotalBytes = DEFAULT_MAX_TOTAL_BYTES,
        scaleToDisplay = true,
    )

    constructor(
        maxLayers: Int = DEFAULT_MAX_LAYERS,
        maxLayerBytes: Long,
        maxTotalBytes: Long,
    ) : this(
        maxLayers = maxLayers,
        maxLayerBytes = maxLayerBytes,
        maxTotalBytes = maxTotalBytes,
        scaleToDisplay = false,
    )
    private val lock = Any()
    private val reservations = IdentityHashMap<Any, Long>()
    private val waiters = IdentityHashMap<Any, () -> Unit>()
    private var totalBytes: Long = 0L

    init {
        require(maxLayers >= 0) { "maxLayers must be non-negative" }
        require(maxLayerBytes >= 0L) { "maxLayerBytes must be non-negative" }
        require(maxTotalBytes >= 0L) { "maxTotalBytes must be non-negative" }
    }

    val activeLayerCount: Int
        get() = synchronized(lock) { reservations.size }

    val activeBytes: Long
        get() = synchronized(lock) { totalBytes }

    fun tryAcquireOrUpdate(
        owner: Any,
        widthPx: Int,
        heightPx: Int,
        displayWidthPx: Int = 0,
        displayHeightPx: Int = 0,
        onCapacityAvailable: (() -> Unit)? = null,
    ): Boolean {
        val bytes = estimateLayerBytes(widthPx, heightPx)
        if (bytes == null || bytes <= 0L) {
            release(owner)
            return false
        }
        val (effectiveMaxLayerBytes, effectiveMaxTotalBytes) = if (scaleToDisplay) {
            resolveByteCaps(displayWidthPx, displayHeightPx)
        } else {
            maxLayerBytes to maxTotalBytes
        }
        var toNotify: List<() -> Unit> = emptyList()
        val acquired = synchronized(lock) {
            val existing = reservations[owner]
            if (bytes > effectiveMaxLayerBytes) {
                waiters.remove(owner)
                if (existing != null) {
                    reservations.remove(owner)
                    totalBytes -= existing
                    toNotify = drainWaitersLocked()
                }
                return@synchronized false
            }
            if (existing != null) {
                val baseTotal = totalBytes - existing
                if (bytes > effectiveMaxTotalBytes - baseTotal) {
                    reservations.remove(owner)
                    totalBytes = baseTotal
                    toNotify = drainWaitersLocked(exclude = owner)
                    if (onCapacityAvailable != null && maxLayers > 0 && bytes <= effectiveMaxTotalBytes) {
                        waiters[owner] = onCapacityAvailable
                    } else {
                        waiters.remove(owner)
                    }
                    return@synchronized false
                }
                reservations[owner] = bytes
                totalBytes = baseTotal + bytes
                waiters.remove(owner)
                if (bytes < existing && reservations.size < maxLayers) {
                    toNotify = drainWaitersLocked()
                }
                true
            } else {
                if (reservations.size >= maxLayers || bytes > effectiveMaxTotalBytes - totalBytes) {
                    if (onCapacityAvailable != null && maxLayers > 0 && bytes <= effectiveMaxTotalBytes) {
                        waiters[owner] = onCapacityAvailable
                    } else {
                        waiters.remove(owner)
                    }
                    return@synchronized false
                }
                reservations[owner] = bytes
                totalBytes += bytes
                waiters.remove(owner)
                true
            }
        }
        toNotify.forEach { it() }
        return acquired
    }

    fun release(owner: Any) {
        val toNotify = synchronized(lock) {
            waiters.remove(owner)
            val existing = reservations.remove(owner) ?: return
            totalBytes -= existing
            drainWaitersLocked()
        }
        toNotify.forEach { it() }
    }

    private fun drainWaitersLocked(exclude: Any? = null): List<() -> Unit> {
        if (waiters.isEmpty()) return emptyList()
        val callbacks = ArrayList<() -> Unit>(waiters.size)
        val iterator = waiters.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !== exclude) {
                callbacks.add(entry.value)
                iterator.remove()
            }
        }
        return callbacks
    }

    companion object {
        const val BYTES_PER_PIXEL: Long = 4L
        const val DEFAULT_MAX_LAYERS: Int = 8
        const val DEFAULT_MAX_LAYER_BYTES: Long = 12L * 1024L * 1024L
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 24L * 1024L * 1024L
        const val MAX_LAYER_BYTES_CEILING: Long = 36L * 1024L * 1024L
        const val MAX_TOTAL_BYTES_CEILING: Long = 72L * 1024L * 1024L

        fun resolveByteCaps(displayWidthPx: Int, displayHeightPx: Int): Pair<Long, Long> {
            if (displayWidthPx <= 0 || displayHeightPx <= 0) {
                return DEFAULT_MAX_LAYER_BYTES to DEFAULT_MAX_TOTAL_BYTES
            }
            val screenBytes = estimateLayerBytes(displayWidthPx, displayHeightPx)
                ?: return MAX_LAYER_BYTES_CEILING to MAX_TOTAL_BYTES_CEILING
            val perLayerCap = if (screenBytes >= MAX_LAYER_BYTES_CEILING) {
                MAX_LAYER_BYTES_CEILING
            } else {
                (screenBytes + screenBytes / 4L).coerceIn(DEFAULT_MAX_LAYER_BYTES, MAX_LAYER_BYTES_CEILING)
            }
            val totalCap = (perLayerCap * 2L).coerceIn(DEFAULT_MAX_TOTAL_BYTES, MAX_TOTAL_BYTES_CEILING)
            return perLayerCap to totalCap
        }

        fun estimateLayerBytes(widthPx: Int, heightPx: Int): Long? {
            if (widthPx <= 0 || heightPx <= 0) return 0L
            val pixels = widthPx.toLong() * heightPx.toLong()
            return if (pixels > Long.MAX_VALUE / BYTES_PER_PIXEL) {
                null
            } else {
                pixels * BYTES_PER_PIXEL
            }
        }
    }
}
