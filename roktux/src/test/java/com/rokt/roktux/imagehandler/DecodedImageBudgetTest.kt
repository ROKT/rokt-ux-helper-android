package com.rokt.roktux.imagehandler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DecodedImageBudgetTest {
    @Test
    fun retainedAndInFlightBytesShareOneAllowance() {
        val budget = DecodedImageBudget(10)
        val visible = checkNotNull(budget.tryReserve(6))
        val loading = checkNotNull(budget.tryReserve(4))
        assertNull(budget.tryReserve(1))

        assertTrue(visible.tryRetain(Any(), 3))
        assertNull(budget.tryReserve(4))
        val sibling = checkNotNull(budget.tryReserve(3))
        assertNull(budget.tryReserve(1))

        loading.close()
        loading.close()
        assertNull(budget.tryReserve(5))
        sibling.close()
        visible.close()
        assertNotNull(budget.tryReserve(10))
    }

    @Test
    fun sharedAllocationRemainsChargedUntilLastOwnerCloses() {
        val budget = DecodedImageBudget(8)
        val allocation = Any()
        val first = checkNotNull(budget.tryReserve(4))
        val second = checkNotNull(budget.tryReserve(4))

        assertTrue(first.tryRetain(allocation, 4))
        assertTrue(second.tryRetain(allocation, 4))
        first.close()
        first.close()
        assertNull(budget.tryReserve(5))

        second.close()
        assertNotNull(budget.tryReserve(8))
    }

    @Test
    fun allocationsWithEqualValuesHaveIndependentCharges() {
        data class FakeAllocation(val bytes: Long)

        val budget = DecodedImageBudget(8)
        val first = checkNotNull(budget.tryReserve(4))
        val second = checkNotNull(budget.tryReserve(4))
        assertTrue(first.tryRetain(FakeAllocation(4), 4))
        assertTrue(second.tryRetain(FakeAllocation(4), 4))
        assertNull(budget.tryReserve(1))
        first.close()
        second.close()
    }

    @Test
    fun invalidResultDoesNotReleaseTheInFlightReservation() {
        val budget = DecodedImageBudget(8)
        val decode = checkNotNull(budget.tryReserve(8))
        assertFalse(decode.tryRetain(Any(), 0))
        assertFalse(decode.tryRetain(Any(), 9))
        assertNull(budget.tryReserve(1))
        decode.close()
        assertFalse(decode.tryRetain(Any(), 1))
        assertNotNull(budget.tryReserve(8))
    }

    @Test
    fun invalidOrExcessReservationsDoNotOverflow() {
        val budget = DecodedImageBudget(Long.MAX_VALUE)
        val decode = checkNotNull(budget.tryReserve(Long.MAX_VALUE - 1))
        assertNull(budget.tryReserve(0))
        assertNull(budget.tryReserve(-1))
        assertNull(budget.tryReserve(Long.MAX_VALUE))
        val lastByte = checkNotNull(budget.tryReserve(1))
        decode.close()
        assertNull(budget.tryReserve(Long.MAX_VALUE))
        lastByte.close()
        assertNotNull(budget.tryReserve(Long.MAX_VALUE))
    }

    @Test
    fun attachRetainedSharesExistingAllocationWithoutDoubleCharging() {
        val budget = DecodedImageBudget(8)
        val bitmap = Any()
        val first = checkNotNull(budget.tryAttachRetained(bitmap, 8))
        assertNull(budget.tryReserve(1))

        val second = checkNotNull(budget.tryAttachRetained(bitmap, 8))
        assertFalse(second.tryRetain(Any(), 1))
        first.close()
        assertNull(budget.tryReserve(1))

        second.close()
        assertNotNull(budget.tryReserve(8))
    }

    @Test
    fun attachRetainedRejectsWhenExceedingAvailableAllowance() {
        val budget = DecodedImageBudget(8)
        val first = checkNotNull(budget.tryAttachRetained(Any(), 6))
        assertNull(budget.tryAttachRetained(Any(), 3))
        assertNull(budget.tryAttachRetained(Any(), 0))
        first.close()
        assertNotNull(budget.tryAttachRetained(Any(), 8))
    }

    @Test
    fun rejectedResultsCaptureGenerationBeforeSubsequentRelease() {
        val budget = DecodedImageBudget(8)
        val held = checkNotNull(budget.tryReserve(6))
        val reserveRejected = budget.tryReserveResult(4) as DecodedImageBudget.LeaseResult.Rejected
        val attachRejected = budget.tryAttachRetainedResult(Any(), 4) as DecodedImageBudget.LeaseResult.Rejected

        assertFalse(reserveRejected.exceedsTotalAllowance)
        assertFalse(attachRejected.exceedsTotalAllowance)
        assertEquals(4L, reserveRejected.requiredBytes)
        assertEquals(4L, attachRejected.requiredBytes)
        assertFalse(budget.hasAvailableBytes(reserveRejected.requiredBytes))
        assertEquals(0L, reserveRejected.releaseGeneration)
        assertEquals(0L, attachRejected.releaseGeneration)

        held.close()
        assertTrue(budget.hasAvailableBytes(reserveRejected.requiredBytes))
        assertTrue(budget.releaseGeneration.value > reserveRejected.releaseGeneration)
        assertTrue(budget.releaseGeneration.value > attachRejected.releaseGeneration)
    }
}
