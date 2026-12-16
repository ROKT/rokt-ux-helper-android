package com.rokt.roktux.component

import android.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ColorImage
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.test.FakeImageLoaderEngine
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.roktux.di.layout.LayoutComponent
import com.rokt.roktux.di.layout.LocalFontFamilyProvider
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class CarouselPageBoundsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `keeps a page within the available range`() {
        assertEquals(1, boundedCarouselPage(page = 1, pageCount = 3))
    }

    @Test
    fun `uses the last available page when the selection is past the end`() {
        assertEquals(1, boundedCarouselPage(page = 2, pageCount = 2))
    }

    @Test
    fun `uses the first page when the selection precedes it`() {
        assertEquals(0, boundedCarouselPage(page = -1, pageCount = 3))
    }

    @Test
    fun `an empty carousel has no selected page`() {
        assertNull(boundedCarouselPage(page = 0, pageCount = 0))
    }

    @OptIn(ExperimentalCoilApi::class)
    @Test
    fun `autoplay reports the post-scroll selected page when the image count shrinks around a tick`() {
        val engine = FakeImageLoaderEngine.Builder()
            .default(ColorImage(color = Color.RED, width = 16, height = 16))
            .build()
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components { add(engine) }
            .build()
        val dispatcher = UnconfinedTestDispatcher()
        val layoutComponent = LayoutComponent(
            experienceResponse = null,
            parsedExperienceResponse = null,
            location = "Location1",
            startTimeStamp = 0L,
            onUxEvent = {},
            onPlatformEvent = {},
            onViewStateChange = {},
            imageLoader = loader,
            handleUrlByApp = false,
            currentOffer = 0,
            customStates = emptyMap(),
            offerCustomStates = emptyMap(),
            domainStates = emptyMap(),
            edgeToEdgeDisplay = false,
            mainDispatcher = dispatcher,
            ioDispatcher = dispatcher,
        )
        val image1 = LayoutSchemaUiModel.ImageUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            lightUrl = "https://example.com/carousel-bounds-1.png",
            darkUrl = null,
            title = null,
            scaleType = null,
            alt = null,
        )
        val image2 = image1.copy(lightUrl = "https://example.com/carousel-bounds-2.png")
        val image3 = image1.copy(lightUrl = "https://example.com/carousel-bounds-3.png")
        val threeImageModel = LayoutSchemaUiModel.DataImageCarouselUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            images = mapOf(1 to image1, 2 to image2, 3 to image3),
            duration = 100L,
            indicatorStyle = null,
            indicator = null,
            transition = null,
            activeIndicator = null,
            seenIndicator = null,
            progressIndicatorContainer = null,
            customStateKey = "DataImageCarousel.bounds",
        )
        val oneImageModel = threeImageModel.copy(images = mapOf(1 to image1))
        val offerState = OfferUiState(
            currentOfferIndex = 0,
            lastOfferIndex = 0,
            viewableItems = 1,
            creativeCopy = persistentMapOf(),
            breakpoints = persistentMapOf(),
            customState = persistentMapOf(),
        )
        val component = DataImageCarouselComponent(LayoutUiModelFactory(), ModifierFactory())
        val events = CopyOnWriteArrayList<LayoutContract.LayoutEvent>()
        val modelState = mutableStateOf(threeImageModel)
        val placeCarousel = mutableStateOf(false)

        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layoutComponent,
                LocalFontFamilyProvider provides persistentMapOf(),
                LocalPreRenderMeasure provides false,
            ) {
                Layout(
                    content = {
                        component.Render(
                            model = modelState.value,
                            modifier = Modifier,
                            isPressed = false,
                            offerState = offerState,
                            isDarkModeEnabled = false,
                            breakpointIndex = 0,
                            onEventSent = { events.add(it) },
                        )
                    },
                ) { measurables, constraints ->
                    if (!placeCarousel.value) {
                        layout(0, 0) {}
                    } else {
                        val placeables = measurables.map { it.measure(constraints) }
                        val width = placeables.maxOfOrNull { it.width } ?: 0
                        val height = placeables.maxOfOrNull { it.height } ?: 0
                        layout(width, height) {
                            placeables.forEach { it.placeRelative(0, 0) }
                        }
                    }
                }
            }
        }
        composeTestRule.mainClock.advanceTimeByFrame()
        composeTestRule.mainClock.advanceTimeByFrame()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            events
                .filterIsInstance<LayoutContract.LayoutEvent.SetCustomState>()
                .size == 1
        }

        // Advance past the initial load-wait timeout and autoplay tick while layout is deferred so
        // scrollToPage(1) suspends waiting for first layout with the pre-shrink destination
        // already computed.
        composeTestRule.mainClock.advanceTimeBy(5_150L)
        composeTestRule.mainClock.advanceTimeByFrame()
        assertEquals(
            listOf(1),
            events
                .filterIsInstance<LayoutContract.LayoutEvent.SetCustomState>()
                .map { it.value },
        )

        // Shrink the carousel to one image as layout runs so scrollToPage(1) settles on page 0.
        composeTestRule.runOnIdle {
            Snapshot.withMutableSnapshot {
                modelState.value = oneImageModel
                placeCarousel.value = true
            }
        }
        composeTestRule.mainClock.advanceTimeByFrame()
        composeTestRule.mainClock.advanceTimeByFrame()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            events
                .filterIsInstance<LayoutContract.LayoutEvent.SetCustomState>()
                .size >= 2
        }

        val reportedPages = events
            .filterIsInstance<LayoutContract.LayoutEvent.SetCustomState>()
            .map { it.value }
        assertEquals(1, reportedPages[1])
    }
}
