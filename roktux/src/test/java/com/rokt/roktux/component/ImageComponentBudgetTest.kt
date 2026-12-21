package com.rokt.roktux.component

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Gainmap
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ColorImage
import coil3.ImageLoader
import coil3.asImage
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import coil3.request.maxBitmapSize
import coil3.size.Dimension
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel.ImageUiModel
import com.rokt.roktux.di.layout.LayoutComponent
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.imagehandler.DecodedImageBudget
import com.rokt.roktux.imagehandler.DecodedImageBudgetExceededException
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class ImageComponentBudgetTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun reduceMaxEdgeForBudgetShrinks3000SquareArgbImageToFitDefaultAllowance() {
        val reduced = checkNotNull(
            reduceMaxEdgeForBudget(
                currentMaxEdgePx = 3120,
                requiredBytes = 3000L * 3000L * 4L,
                maximumBytes = DecodedImageBudget.DEFAULT_MAX_BYTES,
                estimatedMaxEdgePx = 3000,
            ),
        )

        assertEquals(2896, reduced)
        assertTrue(reduced.toLong() * reduced.toLong() * 4L <= DecodedImageBudget.DEFAULT_MAX_BYTES)
    }

    @Test
    fun reduceMaxEdgeForBudgetShrinksTallFillImageBelowItsShortEdgeInOneStep() {
        val reduced = checkNotNull(
            reduceMaxEdgeForBudget(
                currentMaxEdgePx = 2400,
                requiredBytes = 1080L * 8000L * 4L,
                maximumBytes = DecodedImageBudget.DEFAULT_MAX_BYTES,
                estimatedMaxEdgePx = 1080,
            ),
        )

        assertEquals(1064, reduced)
        val scaledHeight = kotlin.math.ceil(8000.0 * (reduced.toDouble() / 1080.0)).toLong()
        assertTrue(reduced.toLong() * scaledHeight * 4L <= DecodedImageBudget.DEFAULT_MAX_BYTES)
    }

    @Test
    fun reduceMaxEdgeForBudgetConvergesWithinAttemptsWhenOnlyOneAxisShrinks() {
        val availableBytes = 8_000_000L
        var maxEdge = 2400
        var requiredBytes = minOf(3000L, maxEdge.toLong()) * minOf(1000L, maxEdge.toLong()) * 4L
        var attempts = 0
        while (requiredBytes > availableBytes && attempts < MAX_BUDGET_DOWNSAMPLE_ATTEMPTS) {
            maxEdge = checkNotNull(
                reduceMaxEdgeForBudget(
                    currentMaxEdgePx = maxEdge,
                    requiredBytes = requiredBytes,
                    maximumBytes = availableBytes,
                    estimatedMaxEdgePx = maxEdge,
                    linearScaling = attempts > 0,
                ),
            )
            attempts++
            requiredBytes = minOf(3000L, maxEdge.toLong()) * minOf(1000L, maxEdge.toLong()) * 4L
        }

        assertTrue(requiredBytes <= availableBytes)
        assertTrue(attempts <= MAX_BUDGET_DOWNSAMPLE_ATTEMPTS)
    }

    @Test
    fun defersImageWhenBudgetTemporarilyExhaustedAndResumesWhenLeaseReleases() {
        val budget = DecodedImageBudget(maximumBytes = 20_000L)
        val blockingLease = checkNotNull(budget.tryReserve(16_000L))
        val imageUrl = "https://example.com/deferred-photo.png"
        val settled = CopyOnWriteArrayList<String>()
        val attempts = AtomicInteger(0)
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(
                    Interceptor { chain ->
                        attempts.incrementAndGet()
                        SuccessResult(
                            image = ColorImage(Color.RED, width = 50, height = 50, size = 10_000L),
                            request = chain.request,
                        )
                    },
                )
            }
            .build()
        val layout = createLayoutComponent(loader, budget)
        val component = ImageComponent(ModifierFactory())

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layout,
                LocalImageLoadSettled provides { settled.add(it) },
            ) {
                component.Render(
                    model = imageModel(url = imageUrl, alt = "Deferred photo", scaleType = ContentScale.FillBounds),
                    modifier = Modifier.size(50.dp, 50.dp),
                    isPressed = false,
                    offerState = emptyOfferState(),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { attempts.get() >= 1 }
        composeTestRule.waitForIdle()
        assertTrue("settlement must be withheld while deferred", settled.isEmpty())
        composeTestRule.onNodeWithContentDescription("Deferred photo", useUnmergedTree = true).assertDoesNotExist()

        blockingLease.close()

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(imageUrl) }
        composeTestRule.onNodeWithContentDescription("Deferred photo", useUnmergedTree = true).assertIsDisplayed()
        assertTrue(attempts.get() >= 2)
    }

    @Test
    fun reRequestsWithReducedMaxBitmapSizeWhenDecodeExceedsTotalAllowance() {
        val budget = DecodedImageBudget(maximumBytes = 2_000_000L)
        val imageUrl = "https://example.com/oversized-preflight.png"
        val settled = CopyOnWriteArrayList<String>()
        val requestedMaxEdges = CopyOnWriteArrayList<Int>()
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(
                    Interceptor { chain ->
                        val maxW = (chain.request.maxBitmapSize.width as? Dimension.Pixels)?.px ?: 1000
                        val maxH = (chain.request.maxBitmapSize.height as? Dimension.Pixels)?.px ?: 1000
                        requestedMaxEdges.add(maxOf(maxW, maxH))
                        val w = minOf(1000, maxW)
                        val h = minOf(1000, maxH)
                        val bytes = w.toLong() * h.toLong() * 4L
                        if (bytes > budget.maximumBytes) {
                            ErrorResult(
                                image = null,
                                request = chain.request,
                                throwable = DecodedImageBudgetExceededException(
                                    message = "Foreground decode of $bytes bytes exceeds budget",
                                    exceedsTotalAllowance = true,
                                    requiredBytes = bytes,
                                    estimatedMaxEdgePx = maxOf(w, h),
                                ),
                            )
                        } else {
                            SuccessResult(
                                image = ColorImage(Color.RED, width = w, height = h, size = bytes),
                                request = chain.request,
                            )
                        }
                    },
                )
            }
            .build()
        val layout = createLayoutComponent(loader, budget)
        val component = ImageComponent(ModifierFactory())

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layout,
                LocalImageLoadSettled provides { settled.add(it) },
            ) {
                component.Render(
                    model = imageModel(url = imageUrl, alt = "Oversized photo", scaleType = null),
                    modifier = Modifier.size(100.dp, 100.dp),
                    isPressed = false,
                    offerState = emptyOfferState(),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(imageUrl) }
        composeTestRule.onNodeWithContentDescription("Oversized photo", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(2, requestedMaxEdges.size)
        assertTrue(requestedMaxEdges[1] < requestedMaxEdges[0])
        assertEquals(500, requestedMaxEdges[1])
    }

    @Test
    fun reRequestsWithReducedMaxBitmapSizeWhenRetainedImageExceedsTotalAllowance() {
        val budget = DecodedImageBudget(maximumBytes = 2_000_000L)
        val imageUrl = "https://example.com/oversized-retained.png"
        val settled = CopyOnWriteArrayList<String>()
        val requestedMaxEdges = CopyOnWriteArrayList<Int>()
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(
                    Interceptor { chain ->
                        val maxW = (chain.request.maxBitmapSize.width as? Dimension.Pixels)?.px ?: 1000
                        val maxH = (chain.request.maxBitmapSize.height as? Dimension.Pixels)?.px ?: 1000
                        requestedMaxEdges.add(maxOf(maxW, maxH))
                        val w = minOf(1000, maxW)
                        val h = minOf(1000, maxH)
                        val bytes = w.toLong() * h.toLong() * 4L
                        SuccessResult(
                            image = ColorImage(Color.RED, width = w, height = h, size = bytes),
                            request = chain.request,
                        )
                    },
                )
            }
            .build()
        val layout = createLayoutComponent(loader, budget)
        val component = ImageComponent(ModifierFactory())

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layout,
                LocalImageLoadSettled provides { settled.add(it) },
            ) {
                component.Render(
                    model = imageModel(url = imageUrl, alt = "Oversized retained photo", scaleType = null),
                    modifier = Modifier.size(100.dp, 100.dp),
                    isPressed = false,
                    offerState = emptyOfferState(),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(imageUrl) }
        composeTestRule.onNodeWithContentDescription("Oversized retained photo", useUnmergedTree = true)
            .assertIsDisplayed()
        assertEquals(2, requestedMaxEdges.size)
        assertTrue(requestedMaxEdges[1] < requestedMaxEdges[0])
        assertEquals(500, requestedMaxEdges[1])
    }

    @Test
    fun downsampledRetryRendersWhileSiblingHoldsMostOfBudget() {
        val budget = DecodedImageBudget(maximumBytes = 2_000_000L)
        val siblingLease = checkNotNull(budget.tryReserve(1_500_000L))
        val imageUrl = "https://example.com/oversized-with-sibling.png"
        val settled = CopyOnWriteArrayList<String>()
        val requestedMaxEdges = CopyOnWriteArrayList<Int>()
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(
                    Interceptor { chain ->
                        val maxW = (chain.request.maxBitmapSize.width as? Dimension.Pixels)?.px ?: 1000
                        val maxH = (chain.request.maxBitmapSize.height as? Dimension.Pixels)?.px ?: 1000
                        requestedMaxEdges.add(maxOf(maxW, maxH))
                        val w = minOf(1000, maxW)
                        val h = minOf(1000, maxH)
                        val bytes = w.toLong() * h.toLong() * 4L
                        when (val reserve = budget.tryReserveResult(bytes)) {
                            is DecodedImageBudget.LeaseResult.Acquired -> {
                                reserve.lease.close()
                                SuccessResult(
                                    image = ColorImage(Color.RED, width = w, height = h, size = bytes),
                                    request = chain.request,
                                )
                            }

                            is DecodedImageBudget.LeaseResult.Rejected -> ErrorResult(
                                image = null,
                                request = chain.request,
                                throwable = DecodedImageBudgetExceededException(
                                    message = "Foreground decode of $bytes bytes exceeds budget",
                                    exceedsTotalAllowance = reserve.exceedsTotalAllowance,
                                    releaseGenerationAtFailure = reserve.releaseGeneration,
                                    requiredBytes = reserve.requiredBytes,
                                    estimatedMaxEdgePx = maxOf(w, h),
                                ),
                            )
                        }
                    },
                )
            }
            .build()
        val layout = createLayoutComponent(loader, budget)
        val component = ImageComponent(ModifierFactory())

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layout,
                LocalImageLoadSettled provides { settled.add(it) },
            ) {
                component.Render(
                    model = imageModel(url = imageUrl, alt = "Oversized sibling photo", scaleType = null),
                    modifier = Modifier.size(100.dp, 100.dp),
                    isPressed = false,
                    offerState = emptyOfferState(),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(imageUrl) }
        composeTestRule.onNodeWithContentDescription("Oversized sibling photo", useUnmergedTree = true)
            .assertIsDisplayed()
        assertEquals(2, requestedMaxEdges.size)
        assertEquals(353, requestedMaxEdges[1])
        siblingLease.close()
    }

    @Test
    fun transientRejectAfterDownsampleShrinksAgainInsteadOfWaiting() {
        val budget = DecodedImageBudget(maximumBytes = 2_000_000L)
        var siblingLease: DecodedImageBudget.Lease? = null
        val imageUrl = "https://example.com/transient-after-downsample.png"
        val settled = CopyOnWriteArrayList<String>()
        val requestedMaxEdges = CopyOnWriteArrayList<Int>()
        val attempts = AtomicInteger(0)
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(
                    Interceptor { chain ->
                        val attempt = attempts.incrementAndGet()
                        if (attempt == 2) {
                            siblingLease = checkNotNull(budget.tryReserve(1_500_000L))
                        }
                        val maxW = (chain.request.maxBitmapSize.width as? Dimension.Pixels)?.px ?: 1000
                        val maxH = (chain.request.maxBitmapSize.height as? Dimension.Pixels)?.px ?: 1000
                        requestedMaxEdges.add(maxOf(maxW, maxH))
                        val w = minOf(1000, maxW)
                        val h = minOf(1000, maxH)
                        val bytes = w.toLong() * h.toLong() * 4L
                        when (val reserve = budget.tryReserveResult(bytes)) {
                            is DecodedImageBudget.LeaseResult.Acquired -> {
                                reserve.lease.close()
                                SuccessResult(
                                    image = ColorImage(Color.RED, width = w, height = h, size = bytes),
                                    request = chain.request,
                                )
                            }

                            is DecodedImageBudget.LeaseResult.Rejected -> ErrorResult(
                                image = null,
                                request = chain.request,
                                throwable = DecodedImageBudgetExceededException(
                                    message = "Foreground decode of $bytes bytes exceeds budget",
                                    exceedsTotalAllowance = reserve.exceedsTotalAllowance,
                                    releaseGenerationAtFailure = reserve.releaseGeneration,
                                    requiredBytes = reserve.requiredBytes,
                                    estimatedMaxEdgePx = maxOf(w, h),
                                ),
                            )
                        }
                    },
                )
            }
            .build()
        val layout = createLayoutComponent(loader, budget)
        val component = ImageComponent(ModifierFactory())

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layout,
                LocalImageLoadSettled provides { settled.add(it) },
            ) {
                component.Render(
                    model = imageModel(url = imageUrl, alt = "Shrinking retry photo", scaleType = null),
                    modifier = Modifier.size(100.dp, 100.dp),
                    isPressed = false,
                    offerState = emptyOfferState(),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(imageUrl) }
        composeTestRule.onNodeWithContentDescription("Shrinking retry photo", useUnmergedTree = true)
            .assertIsDisplayed()
        assertEquals(3, requestedMaxEdges.size)
        assertEquals(500, requestedMaxEdges[1])
        assertEquals(250, requestedMaxEdges[2])
        siblingLease?.close()
    }

    @Test
    fun defersInsteadOfDownsamplingWhenHeadroomIsSmallFractionOfRequiredBytes() {
        val budget = DecodedImageBudget(maximumBytes = 2_000_000L)
        val siblingLease = checkNotNull(budget.tryReserve(1_900_000L))
        val imageUrl = "https://example.com/brief-shortage-photo.png"
        val settled = CopyOnWriteArrayList<String>()
        val requestedMaxEdges = CopyOnWriteArrayList<Int>()
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(
                    Interceptor { chain ->
                        val maxW = (chain.request.maxBitmapSize.width as? Dimension.Pixels)?.px ?: 1000
                        val maxH = (chain.request.maxBitmapSize.height as? Dimension.Pixels)?.px ?: 1000
                        requestedMaxEdges.add(maxOf(maxW, maxH))
                        val bytes = 1_000_000L
                        when (val reserve = budget.tryReserveResult(bytes)) {
                            is DecodedImageBudget.LeaseResult.Acquired -> {
                                reserve.lease.close()
                                SuccessResult(
                                    image = ColorImage(Color.RED, width = 500, height = 500, size = bytes),
                                    request = chain.request,
                                )
                            }

                            is DecodedImageBudget.LeaseResult.Rejected -> ErrorResult(
                                image = null,
                                request = chain.request,
                                throwable = DecodedImageBudgetExceededException(
                                    message = "Foreground decode of $bytes bytes exceeds budget",
                                    exceedsTotalAllowance = reserve.exceedsTotalAllowance,
                                    releaseGenerationAtFailure = reserve.releaseGeneration,
                                    requiredBytes = reserve.requiredBytes,
                                    estimatedMaxEdgePx = 500,
                                ),
                            )
                        }
                    },
                )
            }
            .build()
        val layout = createLayoutComponent(loader, budget)
        val component = ImageComponent(ModifierFactory())

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layout,
                LocalImageLoadSettled provides { settled.add(it) },
            ) {
                component.Render(
                    model = imageModel(url = imageUrl, alt = "Brief shortage photo", scaleType = null),
                    modifier = Modifier.size(100.dp, 100.dp),
                    isPressed = false,
                    offerState = emptyOfferState(),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { requestedMaxEdges.size >= 1 }
        composeTestRule.waitForIdle()
        assertTrue("must defer instead of downsampling on tiny headroom", settled.isEmpty())
        assertEquals(1, requestedMaxEdges.size)

        siblingLease.close()

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(imageUrl) }
        composeTestRule.onNodeWithContentDescription("Brief shortage photo", useUnmergedTree = true)
            .assertIsDisplayed()
        assertEquals(2, requestedMaxEdges.size)
        assertEquals(requestedMaxEdges[0], requestedMaxEdges[1])
    }

    @Test
    fun retriesAtSameSizeWhenHeadroomReturnsBeforeErrorCallbackRuns() {
        val budget = DecodedImageBudget(maximumBytes = 2_000_000L)
        val imageUrl = "https://example.com/recovered-headroom-photo.png"
        val settled = CopyOnWriteArrayList<String>()
        val requestedMaxEdges = CopyOnWriteArrayList<Int>()
        val attempts = AtomicInteger(0)
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(
                    Interceptor { chain ->
                        val maxW = (chain.request.maxBitmapSize.width as? Dimension.Pixels)?.px ?: 1000
                        val maxH = (chain.request.maxBitmapSize.height as? Dimension.Pixels)?.px ?: 1000
                        requestedMaxEdges.add(maxOf(maxW, maxH))
                        val bytes = 1_000_000L
                        if (attempts.incrementAndGet() == 1) {
                            val transientLease = checkNotNull(budget.tryReserve(1_500_000L))
                            val rejected = budget.tryReserveResult(bytes) as DecodedImageBudget.LeaseResult.Rejected
                            transientLease.close()
                            ErrorResult(
                                image = null,
                                request = chain.request,
                                throwable = DecodedImageBudgetExceededException(
                                    message = "Foreground decode of $bytes bytes exceeds budget",
                                    exceedsTotalAllowance = rejected.exceedsTotalAllowance,
                                    releaseGenerationAtFailure = rejected.releaseGeneration,
                                    requiredBytes = rejected.requiredBytes,
                                    estimatedMaxEdgePx = 500,
                                ),
                            )
                        } else {
                            SuccessResult(
                                image = ColorImage(Color.RED, width = 500, height = 500, size = bytes),
                                request = chain.request,
                            )
                        }
                    },
                )
            }
            .build()
        val layout = createLayoutComponent(loader, budget)
        val component = ImageComponent(ModifierFactory())

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layout,
                LocalImageLoadSettled provides { settled.add(it) },
            ) {
                component.Render(
                    model = imageModel(url = imageUrl, alt = "Recovered headroom photo", scaleType = null),
                    modifier = Modifier.size(100.dp, 100.dp),
                    isPressed = false,
                    offerState = emptyOfferState(),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(imageUrl) }
        composeTestRule.onNodeWithContentDescription("Recovered headroom photo", useUnmergedTree = true)
            .assertIsDisplayed()
        assertEquals(2, requestedMaxEdges.size)
        assertEquals(requestedMaxEdges[0], requestedMaxEdges[1])
    }

    @Test
    fun downsamplesImmediatelyWhenRetainedSiblingsLeaveLessThanHalfHeadroom() {
        val budget = DecodedImageBudget(maximumBytes = 2_000_000L)
        val retainedSibling = checkNotNull(budget.tryAttachRetained(Any(), 1_700_000L))
        val imageUrl = "https://example.com/static-layout-low-headroom.png"
        val settled = CopyOnWriteArrayList<String>()
        val requestedMaxEdges = CopyOnWriteArrayList<Int>()
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(
                    Interceptor { chain ->
                        val maxW = (chain.request.maxBitmapSize.width as? Dimension.Pixels)?.px ?: 500
                        val maxH = (chain.request.maxBitmapSize.height as? Dimension.Pixels)?.px ?: 500
                        requestedMaxEdges.add(maxOf(maxW, maxH))
                        val w = minOf(500, maxW)
                        val h = minOf(500, maxH)
                        val bytes = w.toLong() * h.toLong() * 4L
                        when (val reserve = budget.tryReserveResult(bytes)) {
                            is DecodedImageBudget.LeaseResult.Acquired -> {
                                reserve.lease.close()
                                SuccessResult(
                                    image = ColorImage(Color.RED, width = w, height = h, size = bytes),
                                    request = chain.request,
                                )
                            }

                            is DecodedImageBudget.LeaseResult.Rejected -> ErrorResult(
                                image = null,
                                request = chain.request,
                                throwable = DecodedImageBudgetExceededException(
                                    message = "Foreground decode of $bytes bytes exceeds budget",
                                    exceedsTotalAllowance = reserve.exceedsTotalAllowance,
                                    releaseGenerationAtFailure = reserve.releaseGeneration,
                                    requiredBytes = reserve.requiredBytes,
                                    estimatedMaxEdgePx = maxOf(w, h),
                                ),
                            )
                        }
                    },
                )
            }
            .build()
        val layout = createLayoutComponent(loader, budget)
        val component = ImageComponent(ModifierFactory())

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layout,
                LocalImageLoadSettled provides { settled.add(it) },
            ) {
                component.Render(
                    model = imageModel(url = imageUrl, alt = "Static low headroom photo", scaleType = null),
                    modifier = Modifier.size(100.dp, 100.dp),
                    isPressed = false,
                    offerState = emptyOfferState(),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(imageUrl) }
        composeTestRule.onNodeWithContentDescription("Static low headroom photo", useUnmergedTree = true)
            .assertIsDisplayed()
        assertEquals(2, requestedMaxEdges.size)
        assertEquals(273, requestedMaxEdges[1])
        retainedSibling.close()
    }

    @Test
    fun deferredImageDownsamplesOnceInFlightSiblingsRetainWithoutFreeingFullHeadroom() {
        val budget = DecodedImageBudget(maximumBytes = 2_000_000L)
        val inFlightSibling = checkNotNull(budget.tryReserve(1_700_000L))
        val imageUrl = "https://example.com/deferred-settled-low-headroom.png"
        val settled = CopyOnWriteArrayList<String>()
        val requestedMaxEdges = CopyOnWriteArrayList<Int>()
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(
                    Interceptor { chain ->
                        val maxW = (chain.request.maxBitmapSize.width as? Dimension.Pixels)?.px ?: 500
                        val maxH = (chain.request.maxBitmapSize.height as? Dimension.Pixels)?.px ?: 500
                        requestedMaxEdges.add(maxOf(maxW, maxH))
                        val w = minOf(500, maxW)
                        val h = minOf(500, maxH)
                        val bytes = w.toLong() * h.toLong() * 4L
                        when (val reserve = budget.tryReserveResult(bytes)) {
                            is DecodedImageBudget.LeaseResult.Acquired -> {
                                reserve.lease.close()
                                SuccessResult(
                                    image = ColorImage(Color.RED, width = w, height = h, size = bytes),
                                    request = chain.request,
                                )
                            }

                            is DecodedImageBudget.LeaseResult.Rejected -> ErrorResult(
                                image = null,
                                request = chain.request,
                                throwable = DecodedImageBudgetExceededException(
                                    message = "Foreground decode of $bytes bytes exceeds budget",
                                    exceedsTotalAllowance = reserve.exceedsTotalAllowance,
                                    releaseGenerationAtFailure = reserve.releaseGeneration,
                                    requiredBytes = reserve.requiredBytes,
                                    estimatedMaxEdgePx = maxOf(w, h),
                                ),
                            )
                        }
                    },
                )
            }
            .build()
        val layout = createLayoutComponent(loader, budget)
        val component = ImageComponent(ModifierFactory())

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layout,
                LocalImageLoadSettled provides { settled.add(it) },
            ) {
                component.Render(
                    model = imageModel(url = imageUrl, alt = "Deferred settled photo", scaleType = null),
                    modifier = Modifier.size(100.dp, 100.dp),
                    isPressed = false,
                    offerState = emptyOfferState(),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { requestedMaxEdges.size >= 1 }
        composeTestRule.waitForIdle()
        assertTrue("must defer while sibling decode is still in flight", settled.isEmpty())

        assertTrue(inFlightSibling.tryRetain(Any(), 1_700_000L))

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(imageUrl) }
        composeTestRule.onNodeWithContentDescription("Deferred settled photo", useUnmergedTree = true)
            .assertIsDisplayed()
        assertEquals(2, requestedMaxEdges.size)
        assertEquals(273, requestedMaxEdges[1])
        inFlightSibling.close()
    }

    @Test
    fun fallsBackToDownsampleWhenRetriesAreExhaustedWithHeadroomAvailable() {
        val budget = DecodedImageBudget(maximumBytes = 2_000_000L)
        val imageUrl = "https://example.com/retries-exhausted-photo.png"
        val settled = CopyOnWriteArrayList<String>()
        val requestedMaxEdges = CopyOnWriteArrayList<Int>()
        val attempts = AtomicInteger(0)
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(
                    Interceptor { chain ->
                        val maxW = (chain.request.maxBitmapSize.width as? Dimension.Pixels)?.px ?: 500
                        val maxH = (chain.request.maxBitmapSize.height as? Dimension.Pixels)?.px ?: 500
                        requestedMaxEdges.add(maxOf(maxW, maxH))
                        val w = minOf(500, maxW)
                        val h = minOf(500, maxH)
                        val bytes = w.toLong() * h.toLong() * 4L
                        if (attempts.incrementAndGet() <= 4) {
                            ErrorResult(
                                image = null,
                                request = chain.request,
                                throwable = DecodedImageBudgetExceededException(
                                    message = "Foreground decode of $bytes bytes exceeds budget",
                                    exceedsTotalAllowance = false,
                                    releaseGenerationAtFailure = budget.releaseGeneration.value,
                                    requiredBytes = bytes,
                                    estimatedMaxEdgePx = maxOf(w, h),
                                ),
                            )
                        } else {
                            SuccessResult(
                                image = ColorImage(Color.RED, width = w, height = h, size = bytes),
                                request = chain.request,
                            )
                        }
                    },
                )
            }
            .build()
        val layout = createLayoutComponent(loader, budget)
        val component = ImageComponent(ModifierFactory())

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layout,
                LocalImageLoadSettled provides { settled.add(it) },
            ) {
                component.Render(
                    model = imageModel(url = imageUrl, alt = "Retries exhausted photo", scaleType = null),
                    modifier = Modifier.size(100.dp, 100.dp),
                    isPressed = false,
                    offerState = emptyOfferState(),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(imageUrl) }
        composeTestRule.onNodeWithContentDescription("Retries exhausted photo", useUnmergedTree = true)
            .assertIsDisplayed()
        assertEquals(5, requestedMaxEdges.size)
        assertEquals(250, requestedMaxEdges[4])
    }

    @Test
    fun keepsLeaseChargedAcrossThemeFlipWhenResolvedUrlIsUnchanged() {
        val budget = DecodedImageBudget(maximumBytes = 20_000L)
        val imageUrl = "https://example.com/shared-theme-photo.png"
        val settled = CopyOnWriteArrayList<String>()
        val attempts = AtomicInteger(0)
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(
                    Interceptor { chain ->
                        attempts.incrementAndGet()
                        SuccessResult(
                            image = ColorImage(Color.RED, width = 50, height = 50, size = 10_000L),
                            request = chain.request,
                        )
                    },
                )
            }
            .build()
        val layout = createLayoutComponent(loader, budget)
        val component = ImageComponent(ModifierFactory())
        var isDarkModeEnabled by mutableStateOf(false)
        var showImage by mutableStateOf(true)

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layout,
                LocalImageLoadSettled provides { settled.add(it) },
            ) {
                if (showImage) {
                    component.Render(
                        model = imageModel(
                            url = imageUrl,
                            alt = "Shared theme photo",
                            scaleType = ContentScale.FillBounds,
                            darkUrl = null,
                        ),
                        modifier = Modifier.size(50.dp, 50.dp),
                        isPressed = false,
                        offerState = emptyOfferState(),
                        isDarkModeEnabled = isDarkModeEnabled,
                        breakpointIndex = 0,
                        onEventSent = {},
                    )
                }
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(imageUrl) }
        composeTestRule.onNodeWithContentDescription("Shared theme photo", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(10_000L, budget.availableBytes())
        val releaseGenBeforeFlip = budget.releaseGeneration.value
        assertEquals(1, attempts.get())

        composeTestRule.runOnIdle { isDarkModeEnabled = true }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithContentDescription("Shared theme photo", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(10_000L, budget.availableBytes())
        assertEquals(releaseGenBeforeFlip, budget.releaseGeneration.value)
        assertEquals(1, attempts.get())

        composeTestRule.runOnIdle { showImage = false }
        composeTestRule.waitForIdle()

        assertEquals(20_000L, budget.availableBytes())
    }

    @Test
    fun transitionsLeaseAcrossThemeFlipWhenDarkUrlDiffers() {
        val budget = DecodedImageBudget(maximumBytes = 20_000L)
        val lightUrl = "https://example.com/light-theme-photo.png"
        val darkUrl = "https://example.com/dark-theme-photo.png"
        val settled = CopyOnWriteArrayList<String>()
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(
                    Interceptor { chain ->
                        val isDark = chain.request.data == darkUrl
                        val image = if (isDark) {
                            ColorImage(Color.BLUE, width = 60, height = 50, size = 12_000L)
                        } else {
                            ColorImage(Color.RED, width = 40, height = 50, size = 8_000L)
                        }
                        SuccessResult(image = image, request = chain.request)
                    },
                )
            }
            .build()
        val layout = createLayoutComponent(loader, budget)
        val component = ImageComponent(ModifierFactory())
        var isDarkModeEnabled by mutableStateOf(false)
        var showImage by mutableStateOf(true)

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layout,
                LocalImageLoadSettled provides { settled.add(it) },
            ) {
                if (showImage) {
                    component.Render(
                        model = imageModel(
                            url = lightUrl,
                            alt = "Themed photo",
                            scaleType = ContentScale.FillBounds,
                            darkUrl = darkUrl,
                        ),
                        modifier = Modifier.size(50.dp, 50.dp),
                        isPressed = false,
                        offerState = emptyOfferState(),
                        isDarkModeEnabled = isDarkModeEnabled,
                        breakpointIndex = 0,
                        onEventSent = {},
                    )
                }
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(lightUrl) }
        composeTestRule.onNodeWithContentDescription("Themed photo", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(12_000L, budget.availableBytes())

        composeTestRule.runOnIdle { isDarkModeEnabled = true }
        composeTestRule.waitForIdle()
        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(darkUrl) }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithContentDescription("Themed photo", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(8_000L, budget.availableBytes())

        composeTestRule.runOnIdle { showImage = false }
        composeTestRule.waitForIdle()

        assertEquals(20_000L, budget.availableBytes())
    }

    @Test
    fun themeFlipOnSharedUrlDoesNotWakeDeferredSiblingIntoFreedAllowance() {
        val budget = DecodedImageBudget(maximumBytes = 10_000L)
        val displayedUrl = "https://example.com/displayed-theme-photo.png"
        val deferredUrl = "https://example.com/deferred-sibling-photo.png"
        val settled = CopyOnWriteArrayList<String>()
        val deferredAttempts = AtomicInteger(0)
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(
                    Interceptor { chain ->
                        if (chain.request.data == deferredUrl) {
                            deferredAttempts.incrementAndGet()
                        }
                        SuccessResult(
                            image = ColorImage(Color.RED, width = 50, height = 50, size = 10_000L),
                            request = chain.request,
                        )
                    },
                )
            }
            .build()
        val layout = createLayoutComponent(loader, budget)
        val displayedComponent = ImageComponent(ModifierFactory())
        val deferredComponent = ImageComponent(ModifierFactory())
        var isDarkModeEnabled by mutableStateOf(false)
        var showDisplayed by mutableStateOf(true)
        var showDeferred by mutableStateOf(false)

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layout,
                LocalImageLoadSettled provides { settled.add(it) },
            ) {
                if (showDisplayed) {
                    displayedComponent.Render(
                        model = imageModel(
                            url = displayedUrl,
                            alt = "Displayed theme photo",
                            scaleType = ContentScale.FillBounds,
                            darkUrl = null,
                        ),
                        modifier = Modifier.size(50.dp, 50.dp),
                        isPressed = false,
                        offerState = emptyOfferState(),
                        isDarkModeEnabled = isDarkModeEnabled,
                        breakpointIndex = 0,
                        onEventSent = {},
                    )
                }
                if (showDeferred) {
                    deferredComponent.Render(
                        model = imageModel(
                            url = deferredUrl,
                            alt = "Deferred sibling photo",
                            scaleType = ContentScale.FillBounds,
                            darkUrl = null,
                        ),
                        modifier = Modifier.size(50.dp, 50.dp),
                        isPressed = false,
                        offerState = emptyOfferState(),
                        isDarkModeEnabled = isDarkModeEnabled,
                        breakpointIndex = 0,
                        onEventSent = {},
                    )
                }
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(displayedUrl) }
        assertEquals(0L, budget.availableBytes())

        composeTestRule.runOnIdle { showDeferred = true }
        composeTestRule.waitForIdle()
        composeTestRule.waitUntil(timeoutMillis = 5_000L) { deferredAttempts.get() >= 1 }
        composeTestRule.waitForIdle()
        assertEquals(1, deferredAttempts.get())
        assertTrue(!settled.contains(deferredUrl))
        assertEquals(0L, budget.availableBytes())

        composeTestRule.runOnIdle { isDarkModeEnabled = true }
        composeTestRule.waitForIdle()

        assertEquals(0L, budget.availableBytes())
        assertEquals(1, deferredAttempts.get())
        assertTrue(!settled.contains(deferredUrl))

        composeTestRule.runOnIdle { showDisplayed = false }
        composeTestRule.waitForIdle()
        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(deferredUrl) }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("Deferred sibling photo", useUnmergedTree = true)
            .assertIsDisplayed()
        assertEquals(0L, budget.availableBytes())
    }

    @Test
    @Config(sdk = [34])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun rejectsCachedGainmapBitmapExceedingForegroundBudget() {
        val budget = DecodedImageBudget(maximumBytes = 20_000L)
        val imageUrl = "https://example.com/oversized-gainmap.jpg"
        val settled = CopyOnWriteArrayList<String>()
        val bitmapWithHugeGainmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).apply {
            setGainmap(Gainmap(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)))
        }
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(
                    Interceptor { chain ->
                        SuccessResult(
                            image = bitmapWithHugeGainmap.asImage(),
                            request = chain.request,
                        )
                    },
                )
            }
            .build()
        val layout = createLayoutComponent(loader, budget)
        val component = ImageComponent(ModifierFactory())

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layout,
                LocalImageLoadSettled provides { settled.add(it) },
            ) {
                component.Render(
                    model = imageModel(url = imageUrl, alt = "Oversized gainmap photo", scaleType = ContentScale.Fit),
                    modifier = Modifier.size(50.dp, 50.dp),
                    isPressed = false,
                    offerState = emptyOfferState(),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(imageUrl) }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("Oversized gainmap photo", useUnmergedTree = true)
            .assertDoesNotExist()
        assertEquals(20_000L, budget.availableBytes())
    }

    @Test
    @Config(sdk = [34])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun chargesCachedGainmapBitmapBytesAgainstForegroundBudget() {
        val budget = DecodedImageBudget(maximumBytes = 10_000L)
        val imageUrl = "https://example.com/in-budget-gainmap.jpg"
        val settled = CopyOnWriteArrayList<String>()
        val bitmapWithGainmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).apply {
            setGainmap(Gainmap(Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)))
        }
        val expectedChargedBytes = (10L * 10L * 4L) + (20L * 20L * 4L)
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(
                    Interceptor { chain ->
                        SuccessResult(
                            image = bitmapWithGainmap.asImage(),
                            request = chain.request,
                        )
                    },
                )
            }
            .build()
        val layout = createLayoutComponent(loader, budget)
        val component = ImageComponent(ModifierFactory())

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layout,
                LocalImageLoadSettled provides { settled.add(it) },
            ) {
                component.Render(
                    model = imageModel(url = imageUrl, alt = "In-budget gainmap photo", scaleType = ContentScale.Fit),
                    modifier = Modifier.size(50.dp, 50.dp),
                    isPressed = false,
                    offerState = emptyOfferState(),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) { settled.contains(imageUrl) }
        composeTestRule.onNodeWithContentDescription("In-budget gainmap photo", useUnmergedTree = true)
            .assertIsDisplayed()
        assertEquals(10_000L - expectedChargedBytes, budget.availableBytes())
    }

    private fun createLayoutComponent(imageLoader: ImageLoader, budget: DecodedImageBudget): LayoutComponent = LayoutComponent(
        experienceResponse = "",
        parsedExperienceResponse = null,
        location = "",
        startTimeStamp = 0,
        onUxEvent = {},
        onPlatformEvent = {},
        onViewStateChange = {},
        imageLoader = imageLoader,
        handleUrlByApp = true,
        currentOffer = 0,
        customStates = emptyMap(),
        offerCustomStates = emptyMap(),
        domainStates = emptyMap(),
        edgeToEdgeDisplay = false,
        mainDispatcher = Dispatchers.Main,
        ioDispatcher = Dispatchers.IO,
        decodedImageBudget = budget,
    )

    private fun imageModel(
        url: String,
        alt: String,
        scaleType: ContentScale?,
        darkUrl: String? = "",
    ): ImageUiModel = ImageUiModel(
        ownModifiers = null,
        containerProperties = null,
        conditionalTransitionModifiers = null,
        lightUrl = url,
        darkUrl = darkUrl,
        title = null,
        scaleType = scaleType,
        alt = alt,
    )

    private fun emptyOfferState(): OfferUiState = OfferUiState(
        currentOfferIndex = 0,
        lastOfferIndex = 0,
        viewableItems = 1,
        creativeCopy = persistentMapOf(),
        breakpoints = persistentMapOf(),
        customState = persistentMapOf(),
    )
}
