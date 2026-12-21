package com.rokt.roktux.component

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackgroundImageMemoryTest {
    @Test
    fun `a matching rendition is shared at capacity and released after the last user`() = runBlocking {
        val shared = rendition()
        val memory = BackgroundImageMemory(maxBytes = shared.bitmap.allocationByteCount.toLong())
        val first = checkNotNull(memory.acquire("shared") { shared })
        val second = checkNotNull(memory.acquire("shared") { error("The rendition is already loaded") })
        assertSame(first.image, second.image)
        assertEquals(shared.intrinsicSize, second.intrinsicSize)

        var nextDecodes = 0
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("next") {
                nextDecodes++
                rendition()
            }
        }
        try {
            first.release()
            first.release()
            yield()
            assertFalse(pending.isCompleted)
            assertEquals(0, nextDecodes)
            second.release()
            withTimeout(5_000) { checkNotNull(pending.await()).release() }
            assertEquals(1, nextDecodes)
        } finally {
            pending.cancel()
        }
    }

    @Test
    fun `a waiting decode rechecks capacity after admission is handed over`() = runBlocking {
        val image = rendition()
        val memory = BackgroundImageMemory(maxBytes = image.bitmap.allocationByteCount.toLong())
        val finishDecode = CompletableDeferred<Unit>()
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("first") {
                finishDecode.await()
                image
            }
        }
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("second") { awaitCancellation() }
        }
        var nextDecodes = 0
        val next = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("next") {
                nextDecodes++
                rendition()
            }
        }
        try {
            assertEquals(0, nextDecodes)
            finishDecode.complete(Unit)
            val retained = withTimeout(5_000) { checkNotNull(first.await()) }
            assertFalse(next.isCompleted)
            assertEquals(0, nextDecodes)
            retained.release()
            withTimeout(5_000) { checkNotNull(next.await()).release() }
            assertEquals(1, nextDecodes)
        } finally {
            first.cancel()
            second.cancel()
            next.cancel()
        }
    }

    @Test
    fun `a rendition that does not fit waits without blocking smaller backgrounds`() = runBlocking {
        val small = rendition()
        val large = rendition(edge = 4)
        val memory = BackgroundImageMemory(maxBytes = large.bitmap.allocationByteCount.toLong())
        val first = checkNotNull(memory.acquire("first") { small })
        var largeDecodes = 0
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("large") {
                largeDecodes++
                rendition(edge = 4)
            }
        }
        try {
            assertFalse(waiting.isCompleted)
            assertEquals(1, largeDecodes)
            val second = withTimeout(5_000) { checkNotNull(memory.acquire("second") { rendition() }) }
            try {
                assertFalse(waiting.isCompleted)
                assertEquals(1, largeDecodes)
            } finally {
                second.release()
            }
            first.release()
            withTimeout(5_000) { checkNotNull(waiting.await()).release() }
            assertEquals(2, largeDecodes)
        } finally {
            first.release()
            waiting.cancel()
        }
    }

    @Test
    fun `a slow image does not block another image or start a duplicate load`() = runBlocking {
        val image = rendition()
        val memory = BackgroundImageMemory(maxBytes = 2L * image.bitmap.allocationByteCount)
        val finishDecode = CompletableDeferred<Unit>()
        val slow = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("slow") {
                finishDecode.await()
                image
            }
        }
        val same = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("slow") { error("The existing load is still active") }
        }
        try {
            withTimeout(5_000) { checkNotNull(memory.acquire("other") { rendition() }).release() }
            assertFalse(slow.isCompleted)
            assertFalse(same.isCompleted)

            finishDecode.complete(Unit)
            val first = withTimeout(5_000) { checkNotNull(slow.await()) }
            val second = withTimeout(5_000) { checkNotNull(same.await()) }
            assertSame(first.image, second.image)
            first.release()
            second.release()
        } finally {
            slow.cancel()
            same.cancel()
        }
    }

    @Test
    fun `cancelling a load gives its slot to a waiting background`() = runBlocking {
        val image = rendition()
        val memory = BackgroundImageMemory(maxBytes = image.bitmap.allocationByteCount.toLong())
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("first") { awaitCancellation() }
        }
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("second") { awaitCancellation() }
        }
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("waiting") { image }
        }
        try {
            assertFalse(waiting.isCompleted)
            withTimeout(5_000) {
                first.cancelAndJoin()
                checkNotNull(waiting.await()).release()
            }
        } finally {
            first.cancel()
            second.cancel()
            waiting.cancel()
        }
    }

    @Test
    fun `a scrolled out rendition can be reused and never displaces a visible one`() = runBlocking {
        val image = rendition()
        val memory = BackgroundImageMemory(maxBytes = image.bitmap.allocationByteCount.toLong())
        val original = checkNotNull(memory.acquire("first") { image })
        original.release(reuseOnScroll = true)
        val returned = checkNotNull(memory.acquire("first") { error("The rendition should still be cached") })
        assertSame(original.image, returned.image)
        returned.release(reuseOnScroll = true)

        val visible = checkNotNull(memory.acquire("second") { rendition() })
        visible.release()
        assertNull(memory.acquire("first") { null })
    }

    @Test
    fun `a smaller rendition keeps the original geometry when capacity is tight`() = runBlocking {
        val large = rendition(edge = 4)
        val small = rendition()
        val memory = BackgroundImageMemory(maxBytes = large.bitmap.allocationByteCount.toLong())
        val first = checkNotNull(memory.acquire("visible") { small })
        val next = withTimeout(5_000) {
            checkNotNull(memory.acquire("next", allowSubsampling = true) { large })
        }
        assertEquals(IntSize(3, 3), IntSize(next.image.width, next.image.height))
        assertEquals(large.intrinsicSize, next.intrinsicSize)
        next.release()
        first.release()
    }

    @Test
    fun `a fifth visible background reclaims space when active renditions fill the pool`() = runBlocking {
        val full = rendition(edge = 4)
        val memory = BackgroundImageMemory(maxBytes = 4L * full.bitmap.allocationByteCount)
        var invalidations = 0
        val active = (1..4).map { index ->
            checkNotNull(
                memory.acquire("bg-$index", allowSubsampling = true, onUpdate = { invalidations++ }) {
                    rendition(edge = 4)
                },
            )
        }
        val fifth = withTimeout(5_000) {
            checkNotNull(memory.acquire("bg-5", allowSubsampling = true) { rendition(edge = 4) })
        }
        assertEquals(full.intrinsicSize, fifth.intrinsicSize)
        assertFalse(invalidations == 0)
        val totalBytes = (active + fifth).sumOf { it.image.width.toLong() * it.image.height * 4L }
        assertFalse(totalBytes > 4L * full.bitmap.allocationByteCount)
        fifth.release(reuseOnScroll = true)
        active.forEach { it.release(reuseOnScroll = true) }
        // Subsampled renditions should not remain in the idle cache once released.
        assertNull(memory.acquire("bg-1") { null })
    }

    @Test
    fun `a queued fifth background wakes and compacts once a parallel slot frees at zero capacity`() = runBlocking {
        val full = rendition(edge = 4)
        val memory = BackgroundImageMemory(maxBytes = 4L * full.bitmap.allocationByteCount)
        val firstTwo = (1..2).map { index ->
            checkNotNull(memory.acquire("bg-$index", allowSubsampling = true) { rendition(edge = 4) })
        }
        val finishThird = CompletableDeferred<Unit>()
        val finishFourth = CompletableDeferred<Unit>()
        val third = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("bg-3", allowSubsampling = true) {
                finishThird.await()
                rendition(edge = 4)
            }
        }
        val fourth = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("bg-4", allowSubsampling = true) {
                finishFourth.await()
                rendition(edge = 4)
            }
        }
        val queued = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("bg-5", allowSubsampling = true) { rendition(edge = 4) }
        }
        try {
            assertFalse(queued.isCompleted)
            finishThird.complete(Unit)
            finishFourth.complete(Unit)
            val thirdLease = withTimeout(5_000) { checkNotNull(third.await()) }
            val fourthLease = withTimeout(5_000) { checkNotNull(fourth.await()) }
            val fifthLease = withTimeout(5_000) { checkNotNull(queued.await()) }
            assertEquals(full.intrinsicSize, fifthLease.intrinsicSize)
            val all = firstTwo + listOf(thirdLease, fourthLease, fifthLease)
            val totalBytes = all.sumOf { it.image.width.toLong() * it.image.height * 4L }
            assertFalse(totalBytes > 4L * full.bitmap.allocationByteCount)
            all.forEach { it.release() }
        } finally {
            third.cancel()
            fourth.cancel()
            queued.cancel()
            firstTwo.forEach { it.release() }
        }
    }

    @Test
    fun `a fallback does not mask a later success or release its entry`() = runBlocking {
        val fallback = rendition().copy(shareable = false)
        val original = rendition()
        val memory = BackgroundImageMemory(maxBytes = 2L * original.bitmap.allocationByteCount)
        val failedLease = checkNotNull(memory.acquire("image") { fallback })
        val successfulLease = checkNotNull(memory.acquire("image") { original })
        assertNotSame(failedLease.image, successfulLease.image)
        failedLease.release()
        val sharedLease = checkNotNull(memory.acquire("image") { error("The successful rendition is still loaded") })
        assertSame(successfulLease.image, sharedLease.image)
        successfulLease.release()
        sharedLease.release()
    }

    @Test
    fun `an oversized or failed result leaves capacity and does not poison subsequent loads`() = runBlocking {
        val small = rendition()
        val memory = BackgroundImageMemory(maxBytes = small.bitmap.allocationByteCount.toLong())
        assertNull(memory.acquire("larger") { rendition(edge = 4) })
        assertNull(memory.acquire("retry") { null })
        checkNotNull(memory.acquire("retry") { small }).release()
    }

    @Test
    fun `reload cache survives idle clear, enforces its LRU budget, and clears on last detach`() {
        runBlocking {
            val memory = BackgroundImageMemory(maxReloadBytes = 10L)
            memory.attachNode()
            val first = BackgroundImageMemory.EncodedRendition(ByteArray(4), IntSize(2, 2))
            val second = BackgroundImageMemory.EncodedRendition(ByteArray(4), IntSize(3, 3))
            val third = BackgroundImageMemory.EncodedRendition(ByteArray(4), IntSize(4, 4))
            val oversized = BackgroundImageMemory.EncodedRendition(ByteArray(11), IntSize(5, 5))

            memory.saveReload("first", first)
            memory.saveReload("second", second)
            memory.clearIdle()
            // Touching first makes second the least recently used entry.
            assertSame(first, memory.peekReload("first"))
            memory.saveReload("third", third)
            assertSame(first, memory.peekReload("first"))
            assertNull(memory.peekReload("second"))
            assertSame(third, memory.peekReload("third"))

            memory.saveReload("oversized", oversized)
            assertNull(memory.peekReload("oversized"))

            memory.detachNode()
            assertNull(memory.peekReload("first"))
            assertNull(memory.peekReload("third"))
        }
    }

    @Test
    fun `a single oversized reload image is compacted to fit the reload budget`() {
        runBlocking {
            val bitmap = patternedBitmap(edge = 64, redDominant = true)
            val full = checkNotNull(encodeBackgroundReload(bitmap, IntSize(64, 64), Long.MAX_VALUE))
            val budget = (full.bytes.size / 3).toLong().coerceAtLeast(256L)
            assertTrue(full.bytes.size > budget)

            val memory = BackgroundImageMemory(maxReloadBytes = budget)
            memory.attachNode()
            memory.saveReload("large", full)

            val saved = checkNotNull(memory.peekReload("large"))
            assertTrue(saved.bytes.size <= budget)
            assertTrue(memory.currentReloadBytes <= budget)
            assertEquals(IntSize(64, 64), saved.intrinsicSize)
            val decoded = checkNotNull(decodeBackgroundReload(saved))
            assertTrue(decoded.width > 0 && decoded.height > 0)
            memory.detachNode()
        }
    }

    @Test
    fun `two active backgrounds compact their reload copies instead of evicting each other at capacity`() {
        runBlocking {
            val firstBitmap = patternedBitmap(edge = 64, redDominant = true)
            val secondBitmap = patternedBitmap(edge = 64, redDominant = false)
            val firstFull = checkNotNull(encodeBackgroundReload(firstBitmap, IntSize(64, 64), Long.MAX_VALUE))
            val secondFull = checkNotNull(encodeBackgroundReload(secondBitmap, IntSize(64, 64), Long.MAX_VALUE))
            val budget = (minOf(firstFull.bytes.size, secondFull.bytes.size) + 512).toLong()
            assertTrue(firstFull.bytes.size + secondFull.bytes.size > budget)

            val memory = BackgroundImageMemory(maxReloadBytes = budget)
            memory.attachNode()
            val firstRendition = BackgroundImageMemory.Rendition(firstBitmap, IntSize(64, 64))
            val secondRendition = BackgroundImageMemory.Rendition(secondBitmap, IntSize(64, 64))
            val firstLease = checkNotNull(memory.acquire("first") { firstRendition })
            val secondLease = checkNotNull(memory.acquire("second") { secondRendition })
            try {
                memory.saveReload("inactive", BackgroundImageMemory.EncodedRendition(ByteArray(256), IntSize(4, 4)))
                memory.saveReload("first", firstFull)
                memory.saveReload("second", secondFull)

                assertNull(memory.peekReload("inactive"))
                val savedFirst = checkNotNull(memory.peekReload("first"))
                val savedSecond = checkNotNull(memory.peekReload("second"))
                assertTrue(memory.currentReloadBytes <= budget)
                assertEquals(IntSize(64, 64), savedFirst.intrinsicSize)
                assertEquals(IntSize(64, 64), savedSecond.intrinsicSize)
                assertNotNull(decodeBackgroundReload(savedFirst))
                assertNotNull(decodeBackgroundReload(savedSecond))
            } finally {
                firstLease.release()
                secondLease.release()
            }

            memory.clearIdle()
            assertNotNull(memory.peekReload("first"))
            assertNotNull(memory.peekReload("second"))
            memory.detachNode()
        }
    }

    @Test
    fun `reload compaction runs on the background dispatcher and skips committing after clearReload`() {
        runBlocking {
            val firstBitmap = patternedBitmap(edge = 64, redDominant = true)
            val secondBitmap = patternedBitmap(edge = 64, redDominant = false)
            val firstFull = checkNotNull(encodeBackgroundReload(firstBitmap, IntSize(64, 64), Long.MAX_VALUE))
            val secondFull = checkNotNull(encodeBackgroundReload(secondBitmap, IntSize(64, 64), Long.MAX_VALUE))
            val budget = (minOf(firstFull.bytes.size, secondFull.bytes.size) + 512).toLong()
            val queued = mutableListOf<Runnable>()
            val backgroundDispatcher = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) {
                    queued.add(block)
                }
            }

            val memory = BackgroundImageMemory(maxReloadBytes = budget, reloadDispatcher = backgroundDispatcher)
            memory.attachNode()
            val firstRendition = BackgroundImageMemory.Rendition(firstBitmap, IntSize(64, 64))
            val secondRendition = BackgroundImageMemory.Rendition(secondBitmap, IntSize(64, 64))
            val firstLease = checkNotNull(memory.acquire("first") { firstRendition })
            val secondLease = checkNotNull(memory.acquire("second") { secondRendition })
            try {
                memory.saveReload("first", firstFull)
                assertTrue(queued.isEmpty())

                val saveJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    memory.saveReload("second", secondFull)
                }
                assertTrue(queued.isNotEmpty())

                memory.clearReload()
                withTimeout(5_000) {
                    while (queued.isNotEmpty() || !saveJob.isCompleted) {
                        if (queued.isNotEmpty()) queued.removeAt(0).run()
                        yield()
                    }
                    saveJob.join()
                }

                assertNull(memory.peekReload("first"))
                assertNull(memory.peekReload("second"))
                assertEquals(0L, memory.currentReloadBytes)
            } finally {
                firstLease.release()
                secondLease.release()
                memory.detachNode()
            }
        }
    }

    @Test
    fun `reload compaction rechecks cache state so a concurrent replacement is not overwritten`() {
        runBlocking {
            val firstBitmap = patternedBitmap(edge = 64, redDominant = true)
            val secondBitmap = patternedBitmap(edge = 64, redDominant = false)
            val firstFull = checkNotNull(encodeBackgroundReload(firstBitmap, IntSize(64, 64), Long.MAX_VALUE))
            val secondFull = checkNotNull(encodeBackgroundReload(secondBitmap, IntSize(64, 64), Long.MAX_VALUE))
            val budget = (minOf(firstFull.bytes.size, secondFull.bytes.size) + 512).toLong()
            val queued = mutableListOf<Runnable>()
            val backgroundDispatcher = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) {
                    queued.add(block)
                }
            }

            val memory = BackgroundImageMemory(maxReloadBytes = budget, reloadDispatcher = backgroundDispatcher)
            memory.attachNode()
            val firstRendition = BackgroundImageMemory.Rendition(firstBitmap, IntSize(64, 64))
            val secondRendition = BackgroundImageMemory.Rendition(secondBitmap, IntSize(64, 64))
            val firstLease = checkNotNull(memory.acquire("first") { firstRendition })
            val secondLease = checkNotNull(memory.acquire("second") { secondRendition })
            try {
                memory.saveReload("first", firstFull)
                val saveJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    memory.saveReload("second", secondFull)
                }
                assertTrue(queued.isNotEmpty())

                val replacement = BackgroundImageMemory.EncodedRendition(ByteArray(16), IntSize(64, 64))
                memory.saveReload("first", replacement)

                withTimeout(5_000) {
                    while (queued.isNotEmpty() || !saveJob.isCompleted) {
                        if (queued.isNotEmpty()) queued.removeAt(0).run()
                        yield()
                    }
                    saveJob.join()
                }

                assertSame(replacement, memory.peekReload("first"))
                assertNotNull(memory.peekReload("second"))
                assertTrue(memory.currentReloadBytes <= budget)
            } finally {
                firstLease.release()
                secondLease.release()
                memory.detachNode()
            }
        }
    }

    @Test
    fun `in-flight decode reservations keep parallel loads within the pool budget`() = runBlocking {
        val memory = BackgroundImageMemory(maxBytes = 256L)
        val finishFirst = CompletableDeferred<Unit>()
        val finishThird = CompletableDeferred<Unit>()
        var secondStarted = false
        var thirdStarted = false
        var firstBudget = 0L

        val first = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("first", allowSubsampling = false, estimatedDecodeBytes = 160L) { budget ->
                firstBudget = budget
                finishFirst.await()
                rendition(edge = 4)
            }
        }
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("second", allowSubsampling = false, estimatedDecodeBytes = 160L) {
                secondStarted = true
                rendition(edge = 4)
            }
        }
        try {
            assertEquals(160L, firstBudget)
            assertEquals(160L, memory.currentReservedBytes)
            assertFalse(secondStarted)

            val third = async(start = CoroutineStart.UNDISPATCHED) {
                memory.acquire("third", allowSubsampling = false, estimatedDecodeBytes = 96L) {
                    thirdStarted = true
                    finishThird.await()
                    rendition(edge = 2)
                }
            }
            try {
                assertTrue(thirdStarted)
                assertEquals(256L, memory.currentReservedBytes)
                assertFalse(secondStarted)

                finishFirst.complete(Unit)
                finishThird.complete(Unit)
                val firstLease = withTimeout(5_000) { checkNotNull(first.await()) }
                val thirdLease = withTimeout(5_000) { checkNotNull(third.await()) }
                try {
                    assertTrue(secondStarted)
                    val secondLease = withTimeout(5_000) { checkNotNull(second.await()) }
                    secondLease.release()
                } finally {
                    firstLease.release()
                    thirdLease.release()
                }
                assertEquals(0L, memory.currentReservedBytes)
            } finally {
                third.cancel()
            }
        } finally {
            first.cancel()
            second.cancel()
        }
    }

    @Test
    fun `cancelling a reserved load releases its in-flight bytes for waiting loads`() = runBlocking {
        val image = rendition(edge = 4)
        val memory = BackgroundImageMemory(maxBytes = 128L)
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("first", allowSubsampling = false, estimatedDecodeBytes = 128L) {
                awaitCancellation()
            }
        }
        var secondStarted = false
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("second", allowSubsampling = false, estimatedDecodeBytes = 128L) {
                secondStarted = true
                image
            }
        }
        try {
            assertEquals(128L, memory.currentReservedBytes)
            assertFalse(secondStarted)
            withTimeout(5_000) {
                first.cancelAndJoin()
                checkNotNull(second.await()).release()
            }
            assertTrue(secondStarted)
            assertEquals(0L, memory.currentReservedBytes)
        } finally {
            first.cancel()
            second.cancel()
        }
    }

    @Test
    fun `subsampled load reclaims active space before reserving in-flight decode bytes`() = runBlocking {
        val full = rendition(edge = 4)
        val fullBytes = full.bitmap.allocationByteCount.toLong()
        val maxBytes = 4L * fullBytes
        val memory = BackgroundImageMemory(maxBytes = maxBytes)
        val active = (1..4).map { index ->
            checkNotNull(memory.acquire("bg-$index", allowSubsampling = true) { rendition(edge = 4) })
        }
        var observedBudget = 0L
        var observedTotalDuringDecode = 0L
        val fifth = withTimeout(5_000) {
            checkNotNull(
                memory.acquire("bg-5", allowSubsampling = true, estimatedDecodeBytes = fullBytes) { budget ->
                    observedBudget = budget
                    val activeBytes = active.sumOf { it.image.width.toLong() * it.image.height * 4L }
                    observedTotalDuringDecode = activeBytes + memory.currentReservedBytes
                    rendition(edge = 4)
                },
            )
        }
        try {
            assertTrue(observedBudget in 4L..fullBytes)
            assertTrue(observedTotalDuringDecode <= maxBytes)
            assertEquals(0L, memory.currentReservedBytes)
            val finalTotal = (active + fifth).sumOf { it.image.width.toLong() * it.image.height * 4L }
            assertTrue(finalTotal <= maxBytes)
        } finally {
            fifth.release()
            active.forEach { it.release() }
        }
    }

    @Test
    fun `decodeBackgroundReload samples cached PNG to stay within a reduced byte allowance`() {
        val source = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.RED)
        }
        val encoded = checkNotNull(encodeBackgroundReload(source, IntSize(1024, 1024)))
        assertEquals(2, calculateReloadSampleSize(1024, 1024, 1024L * 1024L))
        assertEquals(4, calculateReloadSampleSize(1024, 1024, 512L * 1024L))

        val restored = checkNotNull(decodeBackgroundReload(encoded, maxBytes = 1024L * 1024L))
        assertTrue(restored.allocationByteCount.toLong() <= 1024L * 1024L)
        assertEquals(512, restored.width)
        assertEquals(512, restored.height)
    }

    @Test
    fun `subsampled load waits for in-flight reservations instead of shrinking when pool has room`() = runBlocking {
        // Mirrors a 32 MiB pool with 16 MiB peak reservations and 4 MiB finished bitmaps.
        val bitmapBytes = rendition(edge = 4).bitmap.allocationByteCount.toLong()
        val reservationBytes = bitmapBytes * 4L
        val memory = BackgroundImageMemory(maxBytes = bitmapBytes * 8L)
        val finishFirst = CompletableDeferred<Unit>()
        val finishSecond = CompletableDeferred<Unit>()
        var thirdStarted = false
        var thirdBudget = 0L

        val first = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("bg-1", allowSubsampling = true, estimatedDecodeBytes = reservationBytes) {
                finishFirst.await()
                rendition(edge = 4)
            }
        }
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("bg-2", allowSubsampling = true, estimatedDecodeBytes = reservationBytes) {
                finishSecond.await()
                rendition(edge = 4)
            }
        }
        val third = async(start = CoroutineStart.UNDISPATCHED) {
            memory.acquire("bg-3", allowSubsampling = true, estimatedDecodeBytes = reservationBytes) { budget ->
                thirdStarted = true
                thirdBudget = budget
                rendition(edge = 4)
            }
        }
        try {
            assertEquals(reservationBytes * 2L, memory.currentReservedBytes)
            assertFalse(thirdStarted)

            finishFirst.complete(Unit)
            val firstLease = withTimeout(5_000) { checkNotNull(first.await()) }
            try {
                // First finished (bitmapBytes active), second still holds reservationBytes in flight;
                // third must wait rather than start with a reduced partial reservation.
                yield()
                assertFalse(thirdStarted)

                finishSecond.complete(Unit)
                val secondLease = withTimeout(5_000) { checkNotNull(second.await()) }
                val thirdLease = withTimeout(5_000) { checkNotNull(third.await()) }
                try {
                    assertTrue(thirdStarted)
                    assertEquals(reservationBytes, thirdBudget)
                    assertEquals(0L, memory.currentReservedBytes)
                } finally {
                    thirdLease.release(reuseOnScroll = true)
                    secondLease.release()
                }
                val reused = checkNotNull(memory.acquire("bg-3") { null })
                reused.release()
            } finally {
                firstLease.release()
            }
        } finally {
            first.cancel()
            second.cancel()
            third.cancel()
        }
    }

    private fun patternedBitmap(edge: Int, redDominant: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
        for (y in 0 until edge) {
            for (x in 0 until edge) {
                val lowA = (x * 37 + y * 73 + x * y * 17) and 0x3F
                val lowB = (x * 53 + y * 29 + x * y * 31) and 0x3F
                val pixel = if (redDominant) Color.rgb(255, lowA, lowB) else Color.rgb(lowA, lowB, 255)
                bitmap.setPixel(x, y, pixel)
            }
        }
        return bitmap
    }

    private fun rendition(edge: Int = 2) = BackgroundImageMemory.Rendition(
        Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888),
        IntSize(edge, edge * 2),
    )
}
