package com.rokt.roktux.imagehandler

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.IdentityHashMap

/** One experience's accounting for in-flight decode reservations and retained pixel allocations. */
internal class DecodedImageBudget(val maximumBytes: Long) {
    private val lock = Any()
    private val allocations = IdentityHashMap<Any, Allocation>()
    private var availableBytes = maximumBytes
    private var inFlightCount = 0
    private var releaseGen = 0L
    private val _releaseGeneration = MutableStateFlow(0L)
    val releaseGeneration: StateFlow<Long> = _releaseGeneration.asStateFlow()
    private val _inFlightReservations = MutableStateFlow(0)
    val inFlightReservations: StateFlow<Int> = _inFlightReservations.asStateFlow()

    init {
        require(maximumBytes > 0)
    }

    fun canEverFit(bytes: Long): Boolean = bytes in 1L..maximumBytes

    fun availableBytes(): Long = synchronized(lock) { availableBytes }

    fun hasAvailableBytes(bytes: Long): Boolean = synchronized(lock) { bytes > 0L && availableBytes >= bytes }

    fun hasInFlightReservations(): Boolean = synchronized(lock) { inFlightCount > 0 }

    fun tryReserve(peakBytes: Long): Lease? = (tryReserveResult(peakBytes) as? LeaseResult.Acquired)?.lease

    fun tryReserveResult(peakBytes: Long): LeaseResult = synchronized(lock) {
        if (peakBytes <= 0 || peakBytes > availableBytes) {
            return@synchronized LeaseResult.Rejected(
                releaseGeneration = releaseGen,
                exceedsTotalAllowance = !canEverFit(peakBytes),
                requiredBytes = peakBytes.coerceAtLeast(0L),
            )
        }
        availableBytes -= peakBytes
        inFlightCount++
        _inFlightReservations.value = inFlightCount
        LeaseResult.Acquired(Reservation(peakBytes))
    }

    /** Attach displayed ownership to an already-decoded allocation, charging once per distinct identity. */
    fun tryAttachRetained(identity: Any, allocationBytes: Long): Lease? =
        (tryAttachRetainedResult(identity, allocationBytes) as? LeaseResult.Acquired)?.lease

    fun tryAttachRetainedResult(identity: Any, allocationBytes: Long): LeaseResult = synchronized(lock) {
        if (allocationBytes <= 0) {
            return@synchronized LeaseResult.Rejected(
                releaseGeneration = releaseGen,
                exceedsTotalAllowance = true,
                requiredBytes = 0L,
            )
        }
        val existing = allocations[identity]
        if (existing == null) {
            if (allocationBytes > availableBytes) {
                return@synchronized LeaseResult.Rejected(
                    releaseGeneration = releaseGen,
                    exceedsTotalAllowance = !canEverFit(allocationBytes),
                    requiredBytes = allocationBytes,
                )
            }
            allocations[identity] = Allocation(allocationBytes)
            availableBytes -= allocationBytes
        } else {
            if (existing.bytes != allocationBytes || existing.owners == Int.MAX_VALUE) {
                return@synchronized LeaseResult.Rejected(
                    releaseGeneration = releaseGen,
                    exceedsTotalAllowance = true,
                    requiredBytes = allocationBytes,
                )
            }
            existing.owners++
        }
        LeaseResult.Acquired(Reservation(reservedBytes = 0L, initialIdentity = identity))
    }

    sealed interface LeaseResult {
        data class Acquired(val lease: Lease) : LeaseResult

        data class Rejected(
            val releaseGeneration: Long,
            val exceedsTotalAllowance: Boolean,
            val requiredBytes: Long = 0L,
        ) : LeaseResult
    }

    interface Lease : AutoCloseable {
        /** Call after decoding and temporary allocations have ended, before retaining the result. */
        fun tryRetain(identity: Any, allocationBytes: Long): Boolean

        /** Release after the decode stops or the retained result is no longer owned by this caller. */
        override fun close()
    }

    private class Allocation(val bytes: Long, var owners: Int = 1)

    private inner class Reservation(private var reservedBytes: Long, initialIdentity: Any? = null) : Lease {
        private var retainedIdentity: Any? = initialIdentity

        override fun tryRetain(identity: Any, allocationBytes: Long): Boolean = synchronized(lock) {
            if (retainedIdentity != null || allocationBytes <= 0 || allocationBytes > reservedBytes) {
                return@synchronized false
            }
            var releasedBytes = false
            val existing = allocations[identity]
            if (existing == null) {
                allocations[identity] = Allocation(allocationBytes)
                val refund = reservedBytes - allocationBytes
                availableBytes += refund
                releasedBytes = refund > 0L
            } else {
                if (existing.bytes != allocationBytes || existing.owners == Int.MAX_VALUE) {
                    return@synchronized false
                }
                existing.owners++
                availableBytes += reservedBytes
                releasedBytes = reservedBytes > 0L
            }
            reservedBytes = 0L
            retainedIdentity = identity
            inFlightCount--
            _inFlightReservations.value = inFlightCount
            if (releasedBytes) {
                releaseGen++
                _releaseGeneration.value = releaseGen
            }
            true
        }

        override fun close() {
            synchronized(lock) {
                var releasedBytes = false
                val identity = retainedIdentity
                if (identity == null) {
                    if (reservedBytes > 0L) {
                        availableBytes += reservedBytes
                        reservedBytes = 0L
                        inFlightCount--
                        _inFlightReservations.value = inFlightCount
                        releasedBytes = true
                    }
                } else {
                    val allocation = checkNotNull(allocations[identity])
                    allocation.owners--
                    if (allocation.owners == 0) {
                        allocations.remove(identity)
                        availableBytes += allocation.bytes
                        releasedBytes = true
                    }
                    retainedIdentity = null
                }
                if (releasedBytes) {
                    releaseGen++
                    _releaseGeneration.value = releaseGen
                }
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_BYTES: Long = 32L * 1024L * 1024L
    }
}
