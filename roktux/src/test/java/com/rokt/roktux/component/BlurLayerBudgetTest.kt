package com.rokt.roktux.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlurLayerBudgetTest {

    @Test
    fun `acquires within count and byte budgets and releases cleanly`() {
        val budget = BlurLayerBudget(
            maxLayers = 2,
            maxLayerBytes = 10_000L,
            maxTotalBytes = 16_000L,
        )
        val first = Any()
        val second = Any()

        assertTrue(budget.tryAcquireOrUpdate(first, widthPx = 50, heightPx = 40))
        assertEquals(1, budget.activeLayerCount)
        assertEquals(8_000L, budget.activeBytes)

        assertTrue(budget.tryAcquireOrUpdate(second, widthPx = 50, heightPx = 40))
        assertEquals(2, budget.activeLayerCount)
        assertEquals(16_000L, budget.activeBytes)

        budget.release(first)
        assertEquals(1, budget.activeLayerCount)
        assertEquals(8_000L, budget.activeBytes)

        budget.release(second)
        assertEquals(0, budget.activeLayerCount)
        assertEquals(0L, budget.activeBytes)
    }

    @Test
    fun `rejects additional layers once maxLayers is reached until one releases`() {
        val budget = BlurLayerBudget(
            maxLayers = 2,
            maxLayerBytes = 100_000L,
            maxTotalBytes = 100_000L,
        )
        val first = Any()
        val second = Any()
        val third = Any()

        assertTrue(budget.tryAcquireOrUpdate(first, widthPx = 10, heightPx = 10))
        assertTrue(budget.tryAcquireOrUpdate(second, widthPx = 10, heightPx = 10))
        assertFalse(budget.tryAcquireOrUpdate(third, widthPx = 10, heightPx = 10))
        assertEquals(2, budget.activeLayerCount)

        budget.release(first)
        assertTrue(budget.tryAcquireOrUpdate(third, widthPx = 10, heightPx = 10))
        assertEquals(2, budget.activeLayerCount)
    }

    @Test
    fun `rejects single layer exceeding maxLayerBytes and releases prior reservation on growth`() {
        val budget = BlurLayerBudget(
            maxLayers = 4,
            maxLayerBytes = 40_000L,
            maxTotalBytes = 100_000L,
        )
        val owner = Any()

        assertTrue(budget.tryAcquireOrUpdate(owner, widthPx = 100, heightPx = 100))
        assertEquals(1, budget.activeLayerCount)
        assertEquals(40_000L, budget.activeBytes)

        assertFalse(budget.tryAcquireOrUpdate(owner, widthPx = 101, heightPx = 100))
        assertEquals(0, budget.activeLayerCount)
        assertEquals(0L, budget.activeBytes)
    }

    @Test
    fun `updates reservation in place when resized within budget and rejects total overflow`() {
        val budget = BlurLayerBudget(
            maxLayers = 4,
            maxLayerBytes = 16_000L,
            maxTotalBytes = 20_000L,
        )
        val first = Any()
        val second = Any()

        assertTrue(budget.tryAcquireOrUpdate(first, widthPx = 50, heightPx = 50))
        assertTrue(budget.tryAcquireOrUpdate(second, widthPx = 50, heightPx = 50))
        assertEquals(20_000L, budget.activeBytes)

        assertTrue(budget.tryAcquireOrUpdate(first, widthPx = 25, heightPx = 50))
        assertEquals(2, budget.activeLayerCount)
        assertEquals(15_000L, budget.activeBytes)

        assertFalse(budget.tryAcquireOrUpdate(second, widthPx = 100, heightPx = 40))
        assertEquals(1, budget.activeLayerCount)
        assertEquals(5_000L, budget.activeBytes)
    }

    @Test
    fun `rejects non-positive dimensions and guards multiplication overflow`() {
        val budget = BlurLayerBudget()
        val owner = Any()

        assertFalse(budget.tryAcquireOrUpdate(owner, widthPx = 0, heightPx = 100))
        assertFalse(budget.tryAcquireOrUpdate(owner, widthPx = 100, heightPx = -10))
        assertEquals(0, budget.activeLayerCount)
        assertEquals(0L, budget.activeBytes)

        assertNull(BlurLayerBudget.estimateLayerBytes(Int.MAX_VALUE, Int.MAX_VALUE))
        val unboundedCaps = BlurLayerBudget(
            maxLayers = 4,
            maxLayerBytes = Long.MAX_VALUE,
            maxTotalBytes = Long.MAX_VALUE,
        )
        assertFalse(unboundedCaps.tryAcquireOrUpdate(owner, widthPx = Int.MAX_VALUE, heightPx = Int.MAX_VALUE))
        assertEquals(0, unboundedCaps.activeLayerCount)
    }

    @Test
    fun `scales default byte caps to high-resolution displays while bounding oversized layers`() {
        val budget = BlurLayerBudget()
        val first = Any()
        val second = Any()
        val third = Any()
        val oversized = Any()

        assertTrue(
            budget.tryAcquireOrUpdate(
                owner = first,
                widthPx = 1440,
                heightPx = 3200,
                displayWidthPx = 1440,
                displayHeightPx = 3200,
            ),
        )
        assertTrue(
            budget.tryAcquireOrUpdate(
                owner = second,
                widthPx = 1440,
                heightPx = 3200,
                displayWidthPx = 1440,
                displayHeightPx = 3200,
            ),
        )
        assertEquals(2, budget.activeLayerCount)
        assertEquals(2L * 1440L * 3200L * BlurLayerBudget.BYTES_PER_PIXEL, budget.activeBytes)

        assertFalse(
            budget.tryAcquireOrUpdate(
                owner = third,
                widthPx = 1440,
                heightPx = 3200,
                displayWidthPx = 1440,
                displayHeightPx = 3200,
            ),
        )
        assertFalse(
            budget.tryAcquireOrUpdate(
                owner = oversized,
                widthPx = 5000,
                heightPx = 5000,
                displayWidthPx = 1440,
                displayHeightPx = 3200,
            ),
        )
    }

    @Test
    fun `clamps display-derived byte caps between defaults and ceilings`() {
        assertEquals(
            BlurLayerBudget.DEFAULT_MAX_LAYER_BYTES to BlurLayerBudget.DEFAULT_MAX_TOTAL_BYTES,
            BlurLayerBudget.resolveByteCaps(0, 0),
        )
        assertEquals(
            BlurLayerBudget.DEFAULT_MAX_LAYER_BYTES to BlurLayerBudget.DEFAULT_MAX_TOTAL_BYTES,
            BlurLayerBudget.resolveByteCaps(320, 470),
        )
        assertEquals(
            BlurLayerBudget.MAX_LAYER_BYTES_CEILING to BlurLayerBudget.MAX_TOTAL_BYTES_CEILING,
            BlurLayerBudget.resolveByteCaps(Int.MAX_VALUE, Int.MAX_VALUE),
        )

        val fhdBudget = BlurLayerBudget()
        assertTrue(fhdBudget.tryAcquireOrUpdate(Any(), 1080, 2400, displayWidthPx = 1080, displayHeightPx = 2400))
        assertTrue(fhdBudget.tryAcquireOrUpdate(Any(), 1080, 2400, displayWidthPx = 1080, displayHeightPx = 2400))
        assertFalse(fhdBudget.tryAcquireOrUpdate(Any(), 1080, 2400, displayWidthPx = 1080, displayHeightPx = 2400))
    }

    @Test
    fun `notifies waiting owners when an active owner releases`() {
        val budget = BlurLayerBudget(
            maxLayers = 1,
            maxLayerBytes = 100_000L,
            maxTotalBytes = 100_000L,
        )
        val first = Any()
        val second = Any()
        var notifications = 0

        assertTrue(budget.tryAcquireOrUpdate(first, widthPx = 40, heightPx = 40))
        assertFalse(
            budget.tryAcquireOrUpdate(
                owner = second,
                widthPx = 40,
                heightPx = 40,
                onCapacityAvailable = { notifications++ },
            ),
        )
        assertEquals(0, notifications)

        budget.release(first)
        assertEquals(1, notifications)
        assertTrue(budget.tryAcquireOrUpdate(second, widthPx = 40, heightPx = 40))
        assertEquals(1, budget.activeLayerCount)
    }

    @Test
    fun `notifies waiting owners when an active owner shrinks to free byte capacity`() {
        val budget = BlurLayerBudget(
            maxLayers = 2,
            maxLayerBytes = 10_000L,
            maxTotalBytes = 10_000L,
        )
        val first = Any()
        val second = Any()
        var notifications = 0

        assertTrue(budget.tryAcquireOrUpdate(first, widthPx = 50, heightPx = 40))
        assertFalse(
            budget.tryAcquireOrUpdate(
                owner = second,
                widthPx = 50,
                heightPx = 25,
                onCapacityAvailable = { notifications++ },
            ),
        )
        assertEquals(0, notifications)

        assertTrue(budget.tryAcquireOrUpdate(first, widthPx = 25, heightPx = 40))
        assertEquals(1, notifications)
        assertTrue(budget.tryAcquireOrUpdate(second, widthPx = 50, heightPx = 25))
        assertEquals(2, budget.activeLayerCount)
        assertEquals(9_000L, budget.activeBytes)
    }

    @Test
    fun `removes waiting owner on release so detached owners are not notified`() {
        val budget = BlurLayerBudget(
            maxLayers = 1,
            maxLayerBytes = 100_000L,
            maxTotalBytes = 100_000L,
        )
        val first = Any()
        val second = Any()
        var notifications = 0

        assertTrue(budget.tryAcquireOrUpdate(first, widthPx = 40, heightPx = 40))
        assertFalse(
            budget.tryAcquireOrUpdate(
                owner = second,
                widthPx = 40,
                heightPx = 40,
                onCapacityAvailable = { notifications++ },
            ),
        )

        budget.release(second)
        budget.release(first)
        assertEquals(0, notifications)
    }

    @Test
    fun `notifies other waiting owners when an active owner grows over budget and releases`() {
        val budget = BlurLayerBudget(
            maxLayers = 2,
            maxLayerBytes = 16_000L,
            maxTotalBytes = 16_000L,
        )
        val first = Any()
        val second = Any()
        val third = Any()
        var thirdNotifications = 0

        assertTrue(budget.tryAcquireOrUpdate(first, widthPx = 50, heightPx = 50))
        assertTrue(budget.tryAcquireOrUpdate(second, widthPx = 50, heightPx = 20))
        assertFalse(
            budget.tryAcquireOrUpdate(
                owner = third,
                widthPx = 50,
                heightPx = 20,
                onCapacityAvailable = { thirdNotifications++ },
            ),
        )

        assertFalse(budget.tryAcquireOrUpdate(first, widthPx = 50, heightPx = 70))
        assertEquals(1, thirdNotifications)
        assertTrue(budget.tryAcquireOrUpdate(third, widthPx = 50, heightPx = 20))
        assertEquals(2, budget.activeLayerCount)
        assertEquals(8_000L, budget.activeBytes)
    }
}
