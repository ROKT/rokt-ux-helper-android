package com.rokt.roktux.component

import android.graphics.Color
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ColorImage
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.test.FakeImageLoaderEngine
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel.DataImageCarouselUiModel
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel.ImageUiModel
import com.rokt.roktux.di.layout.LayoutComponent
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoilApi::class)
class DataImageCarouselLoadingTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun displaysTheFirstPageWithoutEnqueueingSeparateRequests() {
        val enqueuedRequests = AtomicInteger()
        val displayedImages = ConcurrentLinkedQueue<Any>()
        val fakeImages = FakeImageLoaderEngine.Builder()
            .default(ColorImage(Color.RED, width = 150, height = 100))
            .build()
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components { add(fakeImages) }
            .build()
        val recordingLoader = object : ImageLoader by loader {
            override fun enqueue(request: ImageRequest): Disposable {
                enqueuedRequests.incrementAndGet()
                return loader.enqueue(request)
            }

            override suspend fun execute(request: ImageRequest): ImageResult = loader.execute(request).also { result ->
                if (result is SuccessResult) displayedImages.add(request.data)
            }
        }
        val layout = LayoutComponent(
            experienceResponse = "",
            parsedExperienceResponse = null,
            location = "",
            startTimeStamp = 0,
            onUxEvent = {},
            onPlatformEvent = {},
            onViewStateChange = {},
            imageLoader = recordingLoader,
            handleUrlByApp = true,
            currentOffer = 0,
            customStates = emptyMap(),
            offerCustomStates = emptyMap(),
            domainStates = emptyMap(),
            edgeToEdgeDisplay = false,
            mainDispatcher = Dispatchers.Main,
            ioDispatcher = Dispatchers.IO,
        )
        val factory = LayoutUiModelFactory()
        val carousel = DataImageCarouselUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            images = listOf(2, 1, 3).associateWith { index ->
                ImageUiModel(
                    ownModifiers = null,
                    containerProperties = null,
                    conditionalTransitionModifiers = null,
                    lightUrl = "file:///android_asset/page-$index.png",
                    darkUrl = "",
                    title = null,
                    scaleType = ContentScale.FillBounds,
                    alt = "Page $index",
                )
            },
            duration = 0,
            indicatorStyle = null,
            indicator = null,
            transition = null,
            activeIndicator = null,
            seenIndicator = null,
            progressIndicatorContainer = null,
            customStateKey = "carouselPosition",
        )
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layout) {
                factory.CreateComposable(
                    model = carousel,
                    modifier = Modifier.size(150.dp, 100.dp),
                    isPressed = false,
                    offerState = OfferUiState(
                        currentOfferIndex = 0,
                        lastOfferIndex = 0,
                        viewableItems = 1,
                        creativeCopy = persistentMapOf(),
                        breakpoints = persistentMapOf(),
                        customState = persistentMapOf(),
                    ),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("Page 1", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Page 2", useUnmergedTree = true).assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("Page 3", useUnmergedTree = true).assertDoesNotExist()
        val firstPage = "file:///android_asset/page-1.png"
        composeTestRule.waitUntil { displayedImages.contains(firstPage) }
        composeTestRule.runOnIdle {
            assertEquals(0, enqueuedRequests.get())
            assertTrue(displayedImages.all { it == firstPage })
        }
    }

    @Test
    fun autoScrollWaitsForSlowCurrentPageBeforeAdvancing() {
        val firstPageRelease = CompletableDeferred<Unit>()
        val displayedImages = ConcurrentLinkedQueue<Any>()
        val fakeImages = FakeImageLoaderEngine.Builder()
            .default(ColorImage(Color.RED, width = 150, height = 100))
            .build()
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components { add(fakeImages) }
            .build()
        val gatedLoader = object : ImageLoader by loader {
            override suspend fun execute(request: ImageRequest): ImageResult {
                if (request.data == "file:///android_asset/page-1.png") {
                    firstPageRelease.await()
                }
                return loader.execute(request).also { result ->
                    if (result is SuccessResult) displayedImages.add(request.data)
                }
            }
        }
        val layout = LayoutComponent(
            experienceResponse = "",
            parsedExperienceResponse = null,
            location = "",
            startTimeStamp = 0,
            onUxEvent = {},
            onPlatformEvent = {},
            onViewStateChange = {},
            imageLoader = gatedLoader,
            handleUrlByApp = true,
            currentOffer = 0,
            customStates = emptyMap(),
            offerCustomStates = emptyMap(),
            domainStates = emptyMap(),
            edgeToEdgeDisplay = false,
            mainDispatcher = Dispatchers.Main,
            ioDispatcher = Dispatchers.IO,
        )
        val factory = LayoutUiModelFactory()
        val carousel = DataImageCarouselUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            images = listOf(1, 2).associateWith { index ->
                ImageUiModel(
                    ownModifiers = null,
                    containerProperties = null,
                    conditionalTransitionModifiers = null,
                    lightUrl = "file:///android_asset/page-$index.png",
                    darkUrl = "",
                    title = null,
                    scaleType = ContentScale.FillBounds,
                    alt = "Page $index",
                )
            },
            duration = 100,
            indicatorStyle = null,
            indicator = null,
            transition = null,
            activeIndicator = null,
            seenIndicator = null,
            progressIndicatorContainer = null,
            customStateKey = "carouselPosition",
        )
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layout) {
                factory.CreateComposable(
                    model = carousel,
                    modifier = Modifier.size(150.dp, 100.dp),
                    isPressed = false,
                    offerState = OfferUiState(
                        currentOfferIndex = 0,
                        lastOfferIndex = 0,
                        viewableItems = 1,
                        creativeCopy = persistentMapOf(),
                        breakpoints = persistentMapOf(),
                        customState = persistentMapOf(),
                    ),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
        }

        composeTestRule.mainClock.advanceTimeBy(500L)
        composeTestRule.onNodeWithContentDescription("Page 1", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithContentDescription("Page 2", useUnmergedTree = true).assertDoesNotExist()
        assertTrue(displayedImages.isEmpty())

        firstPageRelease.complete(Unit)
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            composeTestRule.mainClock.advanceTimeBy(50L)
            displayedImages.contains("file:///android_asset/page-1.png")
        }
        composeTestRule.mainClock.advanceTimeBy(200L)
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            composeTestRule.mainClock.advanceTimeBy(50L)
            displayedImages.contains("file:///android_asset/page-2.png")
        }
        composeTestRule.mainClock.advanceTimeBy(350L)
        composeTestRule.onNodeWithContentDescription("Page 2", useUnmergedTree = true).assertIsDisplayed()
    }
}
