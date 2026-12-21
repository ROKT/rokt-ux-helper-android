package com.rokt.roktux.component

import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ColorImage
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import coil3.test.FakeImageLoaderEngine
import com.rokt.core.testutils.TestJsonLoader
import com.rokt.core.testutils.annotations.DCUI_COMPONENT_TAG
import com.rokt.core.testutils.annotations.DcuiNodeComponentState
import com.rokt.core.testutils.annotations.DcuiNodeJson
import com.rokt.modelmapper.mappers.MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT
import com.rokt.modelmapper.mappers.MAX_IMAGE_NODES_PER_LAYOUT
import com.rokt.modelmapper.mappers.ModelMapper
import com.rokt.modelmapper.model.txn.SelectResponse
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.uimodel.PeekThroughSizeUiModel
import com.rokt.modelmapper.utils.MAX_SLOTS_PER_PLUGIN
import com.rokt.network.model.LayoutSchemaModel
import com.rokt.roktux.RoktLayout
import com.rokt.roktux.RoktUxConfig
import com.rokt.roktux.di.layout.LayoutComponent
import com.rokt.roktux.di.layout.LocalFontFamilyProvider
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.event.EventType
import com.rokt.roktux.event.RoktPlatformEvent
import com.rokt.roktux.event.RoktUxEvent
import com.rokt.roktux.imagehandler.ImageLoaderStrategy
import com.rokt.roktux.testutil.BaseDcuiEspressoTest
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import java.util.concurrent.CopyOnWriteArrayList

private const val PROBE_TEST_IMAGE_BYTES = 12L * 1024L * 1024L

@RunWith(AndroidJUnit4::class)
class CarouselDistributionComponentTest : BaseDcuiEspressoTest() {

    @Test
    @DcuiNodeJson(jsonFile = "CarouselDistributionComponent/ScrollableRow_with_CarouselDistribution.json")
    fun `carousel renders inside a scrollable row`() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG).assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "CarouselDistributionComponent/ScrollableRow_with_CarouselDistribution.json")
    @DcuiNodeComponentState(totalOffer = 4)
    fun `the page position announcement does not wrap the carousel pages`() {
        composeTestRule.onNode(hasContentDescription("Page 1 of 4")).onChildren().assertCountEquals(0)
    }

    @Test
    @DcuiNodeJson(jsonFile = "CarouselDistributionComponent/ScrollableRow_with_CarouselDistribution.json")
    @DcuiNodeComponentState(totalOffer = 4)
    fun `the page position announcement sits above the pages, so it is read first`() {
        val announcement = composeTestRule.onNode(hasContentDescription("Page 1 of 4")).getUnclippedBoundsInRoot()
        val pager = composeTestRule.onNode(hasScrollToIndexAction()).getUnclippedBoundsInRoot()
        assertTrue("announcement must end above the pages", announcement.bottom <= pager.top)
    }

    @Test
    fun `peek through uses the nearest breakpoint and preserves padding that fits`() {
        val density = Density(1.5f)
        val sizes = persistentListOf(PeekThroughSizeUiModel.Fixed(10f), PeekThroughSizeUiModel.Percentage(20f))

        val first = density.getPeekThroughDimension(-1, sizes, 100, 1, 0.dp)
        val last = density.getPeekThroughDimension(10, sizes, 100, 1, 0.dp)

        assertEquals(10.dp, first.calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(20.dp, last.calculateStartPadding(LayoutDirection.Ltr))
    }

    @Test
    fun `negative peek through values produce zero padding`() {
        val density = Density(1f)
        val sizes = persistentListOf(PeekThroughSizeUiModel.Fixed(-24f), PeekThroughSizeUiModel.Percentage(-50f))

        for (breakpoint in sizes.indices) {
            val padding = density.getPeekThroughDimension(breakpoint, sizes, 100, 1, 0.dp)
            assertEquals(0.dp, padding.calculateStartPadding(LayoutDirection.Ltr))
            assertEquals(0.dp, padding.calculateEndPadding(LayoutDirection.Ltr))
        }
    }

    @Test
    fun `page width divides the padded viewport and rounds down`() {
        assertEquals(240, carouselPageWidth(800 - 320, 2))
        assertEquals(26, carouselPageWidth(80, 3))
        assertEquals(1, carouselPageWidth(2, 3))
        assertEquals(1, carouselPageWidth(1, 3))
        assertEquals(0, carouselPageWidth(0, 2))
        assertEquals(0, carouselPageWidth(-10, 2))
    }

    @OptIn(ExperimentalCoilApi::class)
    @Test
    fun `zero-width carousel skips subcomposition and narrow carousel stays within image budget`() {
        val zeroWidthUrls = CopyOnWriteArrayList<String>()
        val zeroWidthLoader = countingImageLoader(zeroWidthUrls)
        val zeroWidthImpressions = CopyOnWriteArrayList<RoktPlatformEvent>()
        val zeroWidthBoxWidth = mutableStateOf(0.dp)
        val narrowUrls = CopyOnWriteArrayList<String>()
        val narrowLoader = countingImageLoader(narrowUrls)
        val narrowImpressions = CopyOnWriteArrayList<RoktPlatformEvent>()
        val zeroWidthResponse = buildCarouselSelectResponse(slotCount = 4, viewableItems = listOf(3)) { index ->
            val images = List(4) { imageIndex ->
                """{"type":"StaticImage","node":{"url":{"light":"https://example.com/zero-slot-$index-img-$imageIndex.png"},"styles":{"elements":{"own":[{"default":{"image":{"scale":"crop"}}}]}}}}"""
            }
            """{"type":"Column","node":{"styles":{"elements":{"own":[{"default":{}}]}},"children":[${images.joinToString(",")}]}}"""
        }
        val zeroWidthPluginGuid = requireNotNull(
            zeroWidthResponse.plugins?.firstOrNull()?.plugin?.config?.instanceGuid,
        )
        val narrowResponse = buildCarouselSelectResponse(slotCount = 12, viewableItems = listOf(3)) { index ->
            val images = List(4) { imageIndex ->
                """{"type":"StaticImage","node":{"url":{"light":"https://example.com/narrow-slot-$index-img-$imageIndex.png"},"styles":{"elements":{"own":[{"default":{"image":{"scale":"crop"},"dimension":{"width":{"type":"fixed","value":64},"height":{"type":"fixed","value":64}}}}]}}}}"""
            }
            """{"type":"Column","node":{"styles":{"elements":{"own":[{"default":{}}]}},"children":[${images.joinToString(",")}]}}"""
        }

        val dispatcher = UnconfinedTestDispatcher()
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Box(Modifier.width(zeroWidthBoxWidth.value)) {
                    RoktLayout(
                        experienceResponse = null,
                        parsedExperienceResponse = zeroWidthResponse,
                        location = "Location1",
                        roktUxConfig = RoktUxConfig.builder()
                            .imageHandlingStrategy(ImageLoaderStrategy(zeroWidthLoader))
                            .build(),
                        mainDispatcher = dispatcher,
                        ioDispatcher = dispatcher,
                        onPlatformEvent = { wrapper ->
                            zeroWidthImpressions.addAll(
                                wrapper.events.filter { it.eventType == EventType.SignalImpression },
                            )
                        },
                    )
                }
                Box(Modifier.width(2.dp)) {
                    RoktLayout(
                        experienceResponse = null,
                        parsedExperienceResponse = narrowResponse,
                        location = "Location1",
                        roktUxConfig = RoktUxConfig.builder()
                            .imageHandlingStrategy(ImageLoaderStrategy(narrowLoader))
                            .build(),
                        mainDispatcher = dispatcher,
                        ioDispatcher = dispatcher,
                        onPlatformEvent = { wrapper ->
                            narrowImpressions.addAll(
                                wrapper.events.filter { it.eventType == EventType.SignalImpression },
                            )
                        },
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        assertEquals(0, zeroWidthUrls.size)
        assertTrue(
            "zero-width carousel must not emit impressions before composing a page",
            zeroWidthImpressions.isEmpty(),
        )
        composeTestRule.onAllNodes(hasScrollToIndexAction()).assertCountEquals(1)
        assertTrue(
            "narrow carousel should still compose and load its first page",
            narrowUrls.any { it == "https://example.com/narrow-slot-0-img-0.png" },
        )
        assertTrue(
            "narrow carousel composed ${narrowUrls.toSet().size} distinct images, exceeding budget $MAX_IMAGE_NODES_PER_LAYOUT",
            narrowUrls.toSet().size <= MAX_IMAGE_NODES_PER_LAYOUT,
        )
        assertTrue(
            "narrow carousel pager should not load images from tail slots outside the viewport window",
            narrowUrls.none { it.startsWith("https://example.com/narrow-slot-11-") },
        )

        composeTestRule.onNode(hasScrollToIndexAction()).performScrollToIndex(10)
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodes(hasScrollToIndexAction()).assertCountEquals(1)
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            narrowImpressions.any { it.parentGuid == "carousel-slot-10" } &&
                narrowImpressions.any { it.parentGuid == "carousel-slot-11" }
        }

        composeTestRule.runOnIdle {
            zeroWidthBoxWidth.value = 100.dp
        }
        composeTestRule.waitForIdle()

        composeTestRule.onAllNodes(hasScrollToIndexAction()).assertCountEquals(2)
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            zeroWidthImpressions.any { it.parentGuid == zeroWidthPluginGuid }
        }
    }

    @Test
    fun `page probe uses the exact page width without the container minimum height`() {
        val constraints = Constraints(minWidth = 800, maxWidth = 800, minHeight = 120, maxHeight = 640)

        assertEquals(
            Constraints(minWidth = 240, maxWidth = 240, maxHeight = 640),
            constraints.carouselPageProbeConstraints(240),
        )
        assertEquals(
            Constraints(minWidth = 240, maxWidth = 240),
            constraints.copy(maxHeight = Constraints.Infinity).carouselPageProbeConstraints(240),
        )
    }

    @Test
    fun `both rounded padding sides fit an odd pixel width`() {
        val sizes = persistentListOf(PeekThroughSizeUiModel.Fixed(16.6f))

        with(Density(1.5f)) {
            val padding = getPeekThroughDimension(0, sizes, 101, 1, 0.dp)
            assertEquals(25, padding.calculateStartPadding(LayoutDirection.Ltr).roundToPx())
            assertEquals(25, padding.calculateEndPadding(LayoutDirection.Ltr).roundToPx())
        }
    }

    @Test
    fun `peek through wider than page budget produces zero padding`() {
        val fixedWideOdd = persistentListOf(PeekThroughSizeUiModel.Fixed(33.4f))
        with(Density(1.5f)) {
            val padding = getPeekThroughDimension(0, fixedWideOdd, 101, 1, 0.dp)
            assertEquals(0.dp, padding.calculateStartPadding(LayoutDirection.Ltr))
            assertEquals(0.dp, padding.calculateEndPadding(LayoutDirection.Ltr))
        }

        val fixedMultiPage = persistentListOf(PeekThroughSizeUiModel.Fixed(200f), PeekThroughSizeUiModel.Fixed(150f))
        with(Density(1f)) {
            val tooWide = getPeekThroughDimension(0, fixedMultiPage, 1000, 2, 0.dp)
            assertEquals(0.dp, tooWide.calculateStartPadding(LayoutDirection.Ltr))
            assertEquals(0.dp, tooWide.calculateEndPadding(LayoutDirection.Ltr))

            val fits = getPeekThroughDimension(1, fixedMultiPage, 1000, 2, 0.dp)
            assertEquals(150.dp, fits.calculateStartPadding(LayoutDirection.Ltr))
            assertEquals(150.dp, fits.calculateEndPadding(LayoutDirection.Ltr))
        }

        val highDensityPercent = persistentListOf(PeekThroughSizeUiModel.Percentage(16f))
        with(Density(3f)) {
            val tooWide = getPeekThroughDimension(0, highDensityPercent, 1000, 1, 0.dp)
            assertEquals(0.dp, tooWide.calculateStartPadding(LayoutDirection.Ltr))
            assertEquals(0.dp, tooWide.calculateEndPadding(LayoutDirection.Ltr))
        }
    }

    @Test
    fun `unequal offers share the taller height in a vertical scroll`() {
        val response = TestJsonLoader.loadJsonFromAssetsDirectory(
            "CarouselDistributionComponent",
            "EmbeddedCarouselUnequalOffers.json",
        )
        val dispatcher = UnconfinedTestDispatcher()
        composeTestRule.setContent {
            Box(Modifier.verticalScroll(rememberScrollState())) {
                RoktLayout(
                    experienceResponse = response,
                    location = "Location1",
                    roktUxConfig = RoktUxConfig.builder().build(),
                    mainDispatcher = dispatcher,
                    ioDispatcher = dispatcher,
                )
            }
        }

        val pager = composeTestRule.onNode(hasScrollToIndexAction())
        val shortOffer = composeTestRule.onNode(hasText("Short offer") and hasAnyAncestor(hasScrollToIndexAction()))
        shortOffer.assertExists()
        shortOffer.assertHeightIsEqualTo(360.dp)
        pager.assertHeightIsEqualTo(720.dp)
        pager.performScrollToIndex(1)
        composeTestRule.onNode(hasText("Tall offer") and hasAnyAncestor(hasScrollToIndexAction())).assertExists()
        pager.assertHeightIsEqualTo(720.dp)
    }

    @Test
    fun `unequal offers clamp equalized height to the width-dependent constraint limit`() {
        val baseResponse = TestJsonLoader.loadJsonFromAssetsDirectory(
            "CarouselDistributionComponent",
            "EmbeddedCarouselUnequalOffers.json",
        )
        val tallChild =
            """{\"type\":\"BasicText\",\"node\":{\"value\":\"Tall offer\",\"styles\":{\"elements\":{\"own\":[{\"default\":{\"dimension\":{\"height\":{\"type\":\"fixed\",\"value\":720}}}}]}}}}"""
        val tallSegment = tallChild.replace("""\"value\":720""", """\"value\":1000""")
        val stackedChildren = (1..9).joinToString(",") { index ->
            if (index == 1) tallSegment else tallSegment.replace("Tall offer", "Tall offer $index")
        }
        val response = baseResponse.replace(tallChild, stackedChildren)
        assertTrue("fixture should contain the tall offer child", response != baseResponse)

        val dispatcher = UnconfinedTestDispatcher()
        var density: Density? = null
        composeTestRule.setContent {
            density = LocalDensity.current
            Box(
                Modifier.layout { measurable, constraints ->
                    val placeable = measurable.measure(Constraints(minWidth = 70_000, maxWidth = 70_000))
                    layout(
                        placeable.width.coerceIn(constraints.minWidth, constraints.maxWidth),
                        placeable.height.coerceIn(constraints.minHeight, constraints.maxHeight),
                    ) {
                        placeable.placeRelative(0, 0)
                    }
                },
            ) {
                RoktLayout(
                    experienceResponse = response,
                    location = "Location1",
                    roktUxConfig = RoktUxConfig.builder().build(),
                    mainDispatcher = dispatcher,
                    ioDispatcher = dispatcher,
                )
            }
        }

        val testDensity = requireNotNull(density)
        val pager = composeTestRule.onNode(hasScrollToIndexAction())
        val shortOffer = composeTestRule.onNode(hasText("Short offer") and hasAnyAncestor(hasScrollToIndexAction()))
        shortOffer.assertExists()
        shortOffer.assertHeightIsEqualTo(with(testDensity) { 4_095.toDp() })
        pager.assertHeightIsEqualTo(with(testDensity) { 8_190.toDp() })
    }

    @Test
    fun `padding gives way to page content and spacing`() {
        val sizes = persistentListOf(PeekThroughSizeUiModel.Fixed(45f), PeekThroughSizeUiModel.Percentage(50f))
        val density = Density(1f)

        val withSpacing = density.getPeekThroughDimension(0, sizes, 100, 2, 10.dp)
        val fullWidth = density.getPeekThroughDimension(1, sizes, 100, 1, 0.dp)

        assertEquals(0.dp, withSpacing.calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(0.dp, fullWidth.calculateEndPadding(LayoutDirection.Ltr))
    }

    @Test
    fun `zero width leaves no room for peek through padding`() {
        val sizes = persistentListOf(PeekThroughSizeUiModel.Fixed(10f))
        val padding = Density(1f).getPeekThroughDimension(0, sizes, 0, 1, 0.dp)

        assertEquals(0.dp, padding.calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(0.dp, padding.calculateEndPadding(LayoutDirection.Ltr))
    }

    @Test
    fun `non-finite and overflowing peek through values produce zero padding`() {
        val sizes = persistentListOf(
            PeekThroughSizeUiModel.Fixed(Float.NaN),
            PeekThroughSizeUiModel.Fixed(Float.POSITIVE_INFINITY),
            PeekThroughSizeUiModel.Fixed(Float.NEGATIVE_INFINITY),
            PeekThroughSizeUiModel.Fixed(Float.MAX_VALUE),
            PeekThroughSizeUiModel.Fixed(Float.MAX_VALUE * 0.75f),
            PeekThroughSizeUiModel.Percentage(Float.NaN),
            PeekThroughSizeUiModel.Percentage(Float.POSITIVE_INFINITY),
            PeekThroughSizeUiModel.Percentage(Float.NEGATIVE_INFINITY),
            PeekThroughSizeUiModel.Percentage(Float.MAX_VALUE),
        )

        for (density in listOf(Density(1f), Density(2f))) {
            for (breakpoint in sizes.indices) {
                val padding = density.getPeekThroughDimension(breakpoint, sizes, 100, 1, 0.dp)
                assertEquals(0.dp, padding.calculateStartPadding(LayoutDirection.Ltr))
                assertEquals(0.dp, padding.calculateEndPadding(LayoutDirection.Ltr))
            }
        }
    }

    @Test
    fun `page height preserves the measured size within the parent bounds`() {
        val constraints = Constraints(maxWidth = 800, minHeight = 120, maxHeight = 640)

        assertEquals(constraints.copy(minHeight = 320, maxHeight = 320), constraints.fixedCarouselPageHeight(320))
        assertEquals(constraints.copy(maxHeight = 120), constraints.fixedCarouselPageHeight(80))
        assertEquals(constraints.copy(minHeight = 640), constraints.fixedCarouselPageHeight(720))
    }

    @Test
    fun `an unbounded parent keeps a tall page that Compose can represent`() {
        val constraints = Constraints(maxWidth = 800)
        val measuredHeight = 10_200

        assertEquals(
            constraints.copy(minHeight = measuredHeight, maxHeight = measuredHeight),
            constraints.fixedCarouselPageHeight(measuredHeight),
        )
    }

    @Test
    fun `a wide page leaves less room for a representable height`() {
        val constraints = Constraints(maxWidth = 70_000)

        assertEquals(
            constraints.copy(minHeight = 8_190, maxHeight = 8_190),
            constraints.fixedCarouselPageHeight(9_000),
        )
    }

    @Test
    fun `min page height preserves the measured size within the parent bounds`() {
        val constraints = Constraints(maxWidth = 800, minHeight = 120, maxHeight = 640)

        assertEquals(constraints.copy(minHeight = 320), constraints.minCarouselPageHeight(320))
        assertEquals(constraints, constraints.minCarouselPageHeight(80))
        assertEquals(constraints.copy(minHeight = 640), constraints.minCarouselPageHeight(720))
    }

    @Test
    fun `min page height clamps an oversized height under an unbounded parent`() {
        val constraints = Constraints(maxWidth = 800)

        assertEquals(constraints.copy(minHeight = 10_200), constraints.minCarouselPageHeight(10_200))
        assertEquals(
            constraints.copy(minHeight = COMPOSE_CONSTRAINTS_XLARGE_MAX),
            constraints.minCarouselPageHeight(COMPOSE_CONSTRAINTS_XLARGE_MAX + 1),
        )
        assertEquals(
            constraints.copy(minHeight = COMPOSE_CONSTRAINTS_XLARGE_MAX),
            constraints.minCarouselPageHeight(Constraints.Infinity),
        )
    }

    @Test
    fun `min page height on a wide page leaves less room for a representable height`() {
        val constraints = Constraints(maxWidth = 70_000)

        assertEquals(
            constraints.copy(minHeight = 8_190),
            constraints.minCarouselPageHeight(9_000),
        )
    }

    @OptIn(ExperimentalCoilApi::class)
    @Test
    fun `carousel measurement subcompositions do not load foreground or background images`() {
        val requestedUrls = CopyOnWriteArrayList<String>()
        val loader = countingImageLoader(requestedUrls)
        val response = buildCarouselSelectResponse(slotCount = 3) { index ->
            val fgStyles =
                """{"elements":{"own":[{"default":{"image":{"scale":"crop"},"dimension":{"width":{"type":"fixed","value":64},"height":{"type":"fixed","value":64}}}}]}}"""
            val bg =
                """{"backgroundImage":{"url":{"light":"https://example.com/carousel-bg-$index.png"},"scaleType":"fit","position":"center"}}"""
            val bgStyles = """{"elements":{"own":[{"default":{"background":$bg}}]}}"""
            """{"type":"ScrollableColumn","node":{"styles":$bgStyles,"children":[""" +
                """{"type":"BasicText","node":{"value":"Slide ${index + 1}"}},""" +
                """{"type":"StaticImage","node":{"url":{"light":"https://example.com/carousel-fg-$index.png"},"styles":$fgStyles}}""" +
                """]}}"""
        }

        val dispatcher = UnconfinedTestDispatcher()
        composeTestRule.setContent {
            RoktLayout(
                experienceResponse = null,
                parsedExperienceResponse = response,
                location = "Location1",
                roktUxConfig = RoktUxConfig.builder()
                    .imageHandlingStrategy(ImageLoaderStrategy(loader))
                    .build(),
                mainDispatcher = dispatcher,
                ioDispatcher = dispatcher,
            )
        }
        composeTestRule.waitForIdle()

        assertEquals(1, requestedUrls.count { it == "https://example.com/carousel-fg-0.png" })
        assertEquals(1, requestedUrls.count { it == "https://example.com/carousel-bg-0.png" })
        assertEquals(0, requestedUrls.count { it == "https://example.com/carousel-fg-2.png" })
        assertEquals(0, requestedUrls.count { it == "https://example.com/carousel-bg-2.png" })
    }

    @OptIn(ExperimentalCoilApi::class)
    @Test
    fun `carousel height probes bound wrap-content image loads while preserving later visible pages`() {
        val requestedUrls = CopyOnWriteArrayList<String>()
        val loader = countingImageLoader(requestedUrls)
        val response = buildCarouselSelectResponse(slotCount = 6) { index ->
            val images = List(MAX_IMAGE_NODES_PER_LAYOUT) { imageIndex ->
                """{"type":"StaticImage","node":{"url":{"light":"https://example.com/probe-slot-$index-img-$imageIndex.png"},"alt":"Probe Offer ${index + 1} image $imageIndex","styles":{"elements":{"own":[{"default":{"image":{"scale":"crop"}}}]}}}}"""
            }
            val label = """{"type":"BasicText","node":{"value":"Probe Offer ${index + 1}"}}"""
            """{"type":"ScrollableColumn","node":{"styles":{"elements":{"own":[{"default":{}}]}},"children":[${(listOf(label) + images).joinToString(",")}]}}"""
        }

        val dispatcher = UnconfinedTestDispatcher()
        composeTestRule.setContent {
            RoktLayout(
                experienceResponse = null,
                parsedExperienceResponse = response,
                location = "Location1",
                roktUxConfig = RoktUxConfig.builder()
                    .imageHandlingStrategy(ImageLoaderStrategy(loader))
                    .build(),
                mainDispatcher = dispatcher,
                ioDispatcher = dispatcher,
            )
        }
        composeTestRule.waitForIdle()

        assertTrue(
            "height probes should bound wrap-content image loads to at most $MAX_IMAGE_NODES_PER_LAYOUT",
            requestedUrls.toSet().size <= MAX_IMAGE_NODES_PER_LAYOUT,
        )
        assertTrue(
            "later slot wrap-content images past the probe bound should not load during height probes",
            requestedUrls.none { it.startsWith("https://example.com/probe-slot-4-img-") },
        )

        val pager = composeTestRule.onNode(hasScrollToIndexAction())
        pager.performScrollToIndex(4)
        composeTestRule.waitForIdle()

        composeTestRule.onNode(
            hasContentDescription("Probe Offer 5 image 0") and hasAnyAncestor(hasScrollToIndexAction()),
        ).assertIsDisplayed()
        assertTrue(
            "later carousel page should still load its wrap-content images in the visible pager",
            requestedUrls.any { it == "https://example.com/probe-slot-4-img-0.png" },
        )
    }

    @OptIn(ExperimentalCoilApi::class)
    @Test
    fun `four-slot embedded carousel fixture renders and loads the image on the fourth page`() {
        val requestedUrls = CopyOnWriteArrayList<String>()
        val loader = countingImageLoader(requestedUrls)
        val response = TestJsonLoader.loadJsonFromAssetsDirectory("Snapshot", "EmbeddedCarousel.json")
        val dispatcher = UnconfinedTestDispatcher()
        composeTestRule.setContent {
            RoktLayout(
                experienceResponse = response,
                location = "Location1",
                roktUxConfig = RoktUxConfig.builder()
                    .imageHandlingStrategy(ImageLoaderStrategy(loader))
                    .build(),
                mainDispatcher = dispatcher,
                ioDispatcher = dispatcher,
            )
        }
        composeTestRule.waitForIdle()

        val pager = composeTestRule.onNode(hasScrollToIndexAction())
        pager.performScrollToIndex(3)
        composeTestRule.waitForIdle()

        composeTestRule.onNode(
            hasContentDescription("Sample embedded carousel offer 4 image") and
                hasAnyAncestor(hasScrollToIndexAction()),
        ).assertIsDisplayed()
        assertTrue(
            "fourth carousel page should request its creative image",
            requestedUrls.any { it == "https://example.com/images/embedded-carousel-offer-4.png" },
        )
    }

    @OptIn(ExperimentalCoilApi::class)
    @Test
    fun `carousel slots past close-image reserve render visible clickable fallback close buttons`() {
        val requestedUrls = CopyOnWriteArrayList<String>()
        val loader = countingImageLoader(requestedUrls)
        val response = buildCarouselSelectResponse(slotCount = 10, viewableItems = listOf(1, 9)) { index ->
            val images = List(MAX_IMAGE_NODES_PER_LAYOUT) { imageIndex ->
                """{"type":"StaticImage","node":{"url":{"light":"https://example.com/slot-$index-img-$imageIndex.png"},"styles":{"elements":{"own":[{"default":{"image":{"scale":"crop"}}}]}}}}"""
            }
            val closeImage =
                """{"type":"StaticImage","node":{"url":{"light":"https://example.com/slot-$index-close.png"},"styles":{"elements":{"own":[{"default":{"image":{"scale":"crop"}}}]}}}}"""
            val closeButton =
                """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":{"elements":{"own":[{"default":{}}]}},"children":[$closeImage]}}"""
            val label = """{"type":"BasicText","node":{"value":"Offer ${index + 1}"}}"""
            """{"type":"ScrollableColumn","node":{"styles":{"elements":{"own":[{"default":{}}]}},"children":[${(listOf(label) + images + listOf(closeButton)).joinToString(",")}]}}"""
        }

        val uxEvents = mutableListOf<RoktUxEvent>()
        val dispatcher = UnconfinedTestDispatcher()
        composeTestRule.setContent {
            RoktLayout(
                experienceResponse = null,
                parsedExperienceResponse = response,
                location = "Location1",
                roktUxConfig = RoktUxConfig.builder()
                    .imageHandlingStrategy(ImageLoaderStrategy(loader))
                    .build(),
                mainDispatcher = dispatcher,
                ioDispatcher = dispatcher,
                onUxEvent = { uxEvents.add(it) },
            )
        }
        composeTestRule.waitForIdle()

        val pager = composeTestRule.onNode(hasScrollToIndexAction())
        for (slotIndex in listOf(8, 9)) {
            pager.performScrollToIndex(slotIndex)
            composeTestRule.waitForIdle()
            val closeButton = composeTestRule.onNode(
                hasContentDescription("Close") and
                    hasAnySibling(hasText("Offer ${slotIndex + 1}")) and
                    hasAnyAncestor(hasScrollToIndexAction()),
            )
            closeButton.assertIsDisplayed().assertHasClickAction()
            val bounds = closeButton.getUnclippedBoundsInRoot()
            assertTrue("fallback close button width should be positive", bounds.width > 0.dp)
            assertTrue("fallback close button height should be positive", bounds.height > 0.dp)
            if (slotIndex == 9) {
                closeButton.performClick()
                composeTestRule.waitForIdle()
            }
        }

        assertEquals(0, requestedUrls.count { it == "https://example.com/slot-8-close.png" })
        assertEquals(0, requestedUrls.count { it == "https://example.com/slot-9-close.png" })
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            uxEvents.any { it is RoktUxEvent.LayoutClosed }
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    @Test
    fun `carousel slots past close-background reserve render visible clickable fallback close buttons`() {
        val requestedUrls = CopyOnWriteArrayList<String>()
        val loader = countingImageLoader(requestedUrls)
        val response = buildCarouselSelectResponse(slotCount = 10, viewableItems = listOf(1, 9)) { index ->
            val backgrounds = List(MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT) { bgIndex ->
                val bg =
                    """{"backgroundImage":{"url":{"light":"https://example.com/slot-$index-bg-$bgIndex.png"},"scaleType":"fit","position":"center"}}"""
                """{"type":"Column","node":{"styles":{"elements":{"own":[{"default":{"background":$bg}}]}},"children":[]}}"""
            }
            val closeBg =
                """{"backgroundImage":{"url":{"light":"https://example.com/slot-$index-close-bg.png"},"scaleType":"fit","position":"center"}}"""
            val closeButton =
                """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":{"elements":{"own":[{"default":{"background":$closeBg}}]}},"children":[]}}"""
            val label = """{"type":"BasicText","node":{"value":"BgOffer ${index + 1}"}}"""
            """{"type":"ScrollableColumn","node":{"styles":{"elements":{"own":[{"default":{}}]}},"children":[${(listOf(label) + backgrounds + listOf(closeButton)).joinToString(",")}]}}"""
        }

        val uxEvents = mutableListOf<RoktUxEvent>()
        val dispatcher = UnconfinedTestDispatcher()
        composeTestRule.setContent {
            RoktLayout(
                experienceResponse = null,
                parsedExperienceResponse = response,
                location = "Location1",
                roktUxConfig = RoktUxConfig.builder()
                    .imageHandlingStrategy(ImageLoaderStrategy(loader))
                    .build(),
                mainDispatcher = dispatcher,
                ioDispatcher = dispatcher,
                onUxEvent = { uxEvents.add(it) },
            )
        }
        composeTestRule.waitForIdle()

        val pager = composeTestRule.onNode(hasScrollToIndexAction())
        pager.performScrollToIndex(9)
        composeTestRule.waitForIdle()

        val closeButton = composeTestRule.onNode(
            hasContentDescription("Close") and
                hasAnySibling(hasText("BgOffer 10")) and
                hasAnyAncestor(hasScrollToIndexAction()),
        )
        closeButton.assertIsDisplayed().assertHasClickAction()
        val bounds = closeButton.getUnclippedBoundsInRoot()
        assertTrue("fallback close button width should be positive", bounds.width > 0.dp)
        assertTrue("fallback close button height should be positive", bounds.height > 0.dp)
        closeButton.performClick()
        composeTestRule.waitForIdle()

        assertEquals(0, requestedUrls.count { it == "https://example.com/slot-9-close-bg.png" })
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            uxEvents.any { it is RoktUxEvent.LayoutClosed }
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    @Test
    fun `data image carousel measurement copy suppresses auto-advance timers and custom state events`() {
        val requestedUrls = CopyOnWriteArrayList<String>()
        val loader = countingImageLoader(requestedUrls)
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
            lightUrl = "https://example.com/auto-carousel-1.png",
            darkUrl = null,
            title = null,
            scaleType = null,
            alt = null,
        )
        val image2 = image1.copy(lightUrl = "https://example.com/auto-carousel-2.png")
        val autoCarousel = LayoutSchemaUiModel.DataImageCarouselUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            images = mapOf(1 to image1, 2 to image2),
            duration = 100L,
            indicatorStyle = null,
            indicator = null,
            transition = null,
            activeIndicator = null,
            seenIndicator = null,
            progressIndicatorContainer = null,
            customStateKey = "DataImageCarousel.auto",
        )
        val emptyCarousel = autoCarousel.copy(
            images = emptyMap(),
            customStateKey = "DataImageCarousel.empty",
        )
        val offerState = OfferUiState(
            currentOfferIndex = 0,
            lastOfferIndex = 0,
            viewableItems = 1,
            creativeCopy = persistentMapOf(),
            breakpoints = persistentMapOf(),
            customState = persistentMapOf(),
        )
        val component = DataImageCarouselComponent(LayoutUiModelFactory(), ModifierFactory())
        val preMeasureEvents = CopyOnWriteArrayList<LayoutContract.LayoutEvent>()
        val displayedEvents = CopyOnWriteArrayList<LayoutContract.LayoutEvent>()
        val isMeasureMode = mutableStateOf(true)

        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layoutComponent,
                LocalFontFamilyProvider provides persistentMapOf(),
                LocalPreRenderMeasure provides isMeasureMode.value,
            ) {
                if (isMeasureMode.value) {
                    component.Render(
                        model = autoCarousel,
                        modifier = Modifier,
                        isPressed = false,
                        offerState = offerState,
                        isDarkModeEnabled = false,
                        breakpointIndex = 0,
                        onEventSent = { preMeasureEvents.add(it) },
                    )
                    component.Render(
                        model = emptyCarousel,
                        modifier = Modifier,
                        isPressed = false,
                        offerState = offerState,
                        isDarkModeEnabled = false,
                        breakpointIndex = 0,
                        onEventSent = { preMeasureEvents.add(it) },
                    )
                } else {
                    component.Render(
                        model = autoCarousel,
                        modifier = Modifier,
                        isPressed = false,
                        offerState = offerState,
                        isDarkModeEnabled = false,
                        breakpointIndex = 0,
                        onEventSent = { displayedEvents.add(it) },
                    )
                }
            }
        }
        composeTestRule.mainClock.advanceTimeByFrame()
        composeTestRule.mainClock.advanceTimeBy(300L)
        composeTestRule.mainClock.advanceTimeByFrame()

        assertTrue("measurement copy must not emit carousel custom-state events", preMeasureEvents.isEmpty())
        assertEquals(
            "measurement copy must not prefetch offscreen carousel images",
            0,
            requestedUrls.count { it == "https://example.com/auto-carousel-2.png" },
        )

        composeTestRule.runOnIdle {
            Snapshot.withMutableSnapshot {
                isMeasureMode.value = false
            }
        }
        composeTestRule.mainClock.advanceTimeByFrame()
        composeTestRule.mainClock.advanceTimeByFrame()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            displayedEvents
                .filterIsInstance<LayoutContract.LayoutEvent.SetCustomState>()
                .any { it.value == 1 }
        }

        composeTestRule.mainClock.advanceTimeBy(200L)
        composeTestRule.mainClock.advanceTimeByFrame()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            displayedEvents
                .filterIsInstance<LayoutContract.LayoutEvent.SetCustomState>()
                .any { it.value == 2 }
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    @Test
    fun `pre-render measure marketing component suppresses child event forwarding to shared viewmodel`() {
        val loader = countingImageLoader(CopyOnWriteArrayList())
        val response = buildCarouselSelectResponse(slotCount = 1) {
            val closeButton =
                """{"type":"CloseButton","node":{"dismissalMethod":"close","styles":{"elements":{"own":[{"default":{}}]}},"children":[{"type":"BasicText","node":{"value":"Dismiss"}}]}}"""
            """{"type":"ScrollableColumn","node":{"styles":{"elements":{"own":[{"default":{}}]}},"children":[$closeButton]}}"""
        }
        val dispatcher = UnconfinedTestDispatcher()
        val layoutComponent = LayoutComponent(
            experienceResponse = null,
            parsedExperienceResponse = response,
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
        layoutComponent[ModelMapper::class.java].transformResponse().getOrThrow()
        val offerState = OfferUiState(
            currentOfferIndex = 0,
            lastOfferIndex = 0,
            viewableItems = 1,
            creativeCopy = persistentMapOf(),
            breakpoints = persistentMapOf(),
            customState = persistentMapOf(),
        )
        val component = LayoutVariantMarketingComponent(LayoutUiModelFactory())
        val forwardedEvents = CopyOnWriteArrayList<LayoutContract.LayoutEvent>()
        val isMeasureMode = mutableStateOf(true)

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layoutComponent,
                LocalFontFamilyProvider provides persistentMapOf(),
            ) {
                component.Render(
                    model = LayoutSchemaUiModel.MarketingUiModel(preRenderMeasure = isMeasureMode.value),
                    modifier = Modifier,
                    isPressed = false,
                    offerState = offerState,
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = { forwardedEvents.add(it) },
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNode(hasText("Dismiss")).performClick()
        composeTestRule.waitForIdle()
        assertTrue("measurement copy must not forward events", forwardedEvents.isEmpty())

        isMeasureMode.value = false
        composeTestRule.waitForIdle()
        assertTrue(
            "switching to displayed copy must not drain queued measurement events",
            forwardedEvents.none { it is LayoutContract.LayoutEvent.CloseSelected },
        )

        composeTestRule.onNode(hasText("Dismiss")).performClick()
        composeTestRule.waitForIdle()
        assertTrue(
            "displayed copy must propagate CloseSelected",
            forwardedEvents.any { it is LayoutContract.LayoutEvent.CloseSelected },
        )
    }

    @Test
    fun `carousel height probes do not consume the visible decoded image budget`() {
        val loader = sizedImageLoader { PROBE_TEST_IMAGE_BYTES to (16 to 16) }
        val response = buildCarouselSelectResponse(slotCount = 3) { index -> singleImageSlot(index) }

        renderCarousel(response, loader)

        composeTestRule.onNode(
            hasContentDescription("Budget Offer 1 image") and hasAnyAncestor(hasScrollToIndexAction()),
        ).assertIsDisplayed()
    }

    @Test
    fun `a height probe rejected by its decoded byte budget lets the page grow to its content`() {
        val tallImageHeightPx = 300
        val loader = sizedImageLoader { url ->
            val height = if (url.contains("budget-slot-2")) tallImageHeightPx else 50
            PROBE_TEST_IMAGE_BYTES to (50 to height)
        }
        val response = buildCarouselSelectResponse(slotCount = 3) { index -> singleImageSlot(index) }

        renderCarousel(response, loader)
        composeTestRule.onNode(hasScrollToIndexAction()).performScrollToIndex(2)
        composeTestRule.waitForIdle()

        val tallImage = composeTestRule.onNode(
            hasContentDescription("Budget Offer 3 image") and hasAnyAncestor(hasScrollToIndexAction()),
        )
        tallImage.assertIsDisplayed()
        tallImage.assertHeightIsEqualTo(with(composeTestRule.density) { tallImageHeightPx.toDp() })
    }

    @OptIn(ExperimentalCoilApi::class)
    @Test
    fun `oversized slots array is capped at MAX_SLOTS_PER_PLUGIN in carousel probe and pager`() {
        val requestedUrls = CopyOnWriteArrayList<String>()
        val loader = countingImageLoader(requestedUrls)
        val response = buildCarouselSelectResponse(slotCount = MAX_SLOTS_PER_PLUGIN + 10) { index ->
            singleImageSlot(index)
        }

        renderCarousel(response, loader)

        composeTestRule.onNode(hasContentDescription("Page 1 of $MAX_SLOTS_PER_PLUGIN")).assertIsDisplayed()
        assertTrue("expected at least one slot image request", requestedUrls.isNotEmpty())
        val overflowSlotRequests = requestedUrls.filter { url ->
            val index = url.substringAfter("budget-slot-").substringBefore(".png").toIntOrNull()
            index != null && index >= MAX_SLOTS_PER_PLUGIN
        }
        assertTrue(
            "expected no probe or pager requests for slots at or above $MAX_SLOTS_PER_PLUGIN, got $overflowSlotRequests",
            overflowSlotRequests.isEmpty(),
        )
    }

    @Test
    @DcuiNodeJson(jsonFile = "CarouselDistributionComponent/ScrollableRow_with_CarouselDistribution.json")
    @DcuiNodeComponentState(totalOffer = 100)
    fun `carousel caps page count defensively when offerState lastOfferIndex exceeds MAX_SLOTS_PER_PLUGIN`() {
        composeTestRule.onNode(hasContentDescription("Page 1 of $MAX_SLOTS_PER_PLUGIN")).assertIsDisplayed()
        val pager = composeTestRule.onNode(hasScrollToIndexAction())
        pager.assertExists()
        pager.performScrollToIndex(MAX_SLOTS_PER_PLUGIN - 1)
        pager.assertExists()
        val failure = runCatching {
            pager.performScrollToIndex(MAX_SLOTS_PER_PLUGIN)
        }.exceptionOrNull()
        assertTrue(
            "expected IllegalArgumentException for out-of-range index $MAX_SLOTS_PER_PLUGIN, got $failure",
            failure is IllegalArgumentException &&
                failure.message?.contains("$MAX_SLOTS_PER_PLUGIN") == true,
        )
        pager.assertExists()
    }

    private fun singleImageSlot(index: Int): String {
        val label = """{"type":"BasicText","node":{"value":"Budget Offer ${index + 1}"}}"""
        val image =
            """{"type":"StaticImage","node":{"url":{"light":"https://example.com/budget-slot-$index.png"},""" +
                """"alt":"Budget Offer ${index + 1} image"}}"""
        return """{"type":"Column","node":{"styles":{"elements":{"own":[{"default":{}}]}},"children":[$label,$image]}}"""
    }

    private fun renderCarousel(response: SelectResponse, loader: ImageLoader) {
        val dispatcher = UnconfinedTestDispatcher()
        composeTestRule.setContent {
            RoktLayout(
                experienceResponse = null,
                parsedExperienceResponse = response,
                location = "Location1",
                roktUxConfig = RoktUxConfig.builder()
                    .imageHandlingStrategy(ImageLoaderStrategy(loader))
                    .build(),
                mainDispatcher = dispatcher,
                ioDispatcher = dispatcher,
            )
        }
        composeTestRule.waitForIdle()
    }

    private fun sizedImageLoader(imageFor: (String) -> Pair<Long, Pair<Int, Int>>): ImageLoader {
        val engine = Interceptor { chain ->
            val (bytes, dimensions) = imageFor(chain.request.data.toString())
            SuccessResult(
                image = ColorImage(
                    color = Color.RED,
                    width = dimensions.first,
                    height = dimensions.second,
                    size = bytes,
                ),
                request = chain.request,
            )
        }
        return ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components { add(engine) }
            .build()
    }

    @OptIn(ExperimentalCoilApi::class)
    private fun countingImageLoader(requestedUrls: MutableList<String>): ImageLoader {
        val observer = Interceptor { chain ->
            requestedUrls.add(chain.request.data.toString())
            chain.proceed()
        }
        val engine = FakeImageLoaderEngine.Builder()
            .default(ColorImage(color = Color.RED, width = 16, height = 16))
            .build()
        return ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components {
                add(observer)
                add(engine)
            }
            .build()
    }

    private fun buildCarouselSelectResponse(
        slotCount: Int,
        viewableItems: List<Int> = listOf(1),
        slotSchemaJson: (Int) -> String,
    ): SelectResponse {
        val json = Json { ignoreUnknownKeys = true }
        val baseJson = TestJsonLoader.loadJsonFromAssetsDirectory(
            "CarouselDistributionComponent",
            "EmbeddedCarouselUnequalOffers.json",
        )
        val baseResponse = json.decodeFromString<SelectResponse>(baseJson)
        val outerLayoutOverride = if (viewableItems != listOf(1)) {
            json.decodeFromString<LayoutSchemaModel>(
                """{"type":"CarouselDistribution","node":{"viewableItems":[${viewableItems.joinToString(",")}],"peekThroughSize":[]}}""",
            )
        } else {
            null
        }
        val updatedPlugins = baseResponse.plugins?.map { selectPlugin ->
            val plugin = selectPlugin.plugin ?: return@map selectPlugin
            val config = plugin.config ?: return@map selectPlugin
            val templateSlot = config.slots.first()
            val slots = List(slotCount) { index ->
                val schema = json.decodeFromString<LayoutSchemaModel>(slotSchemaJson(index))
                templateSlot.copy(
                    instanceGuid = "carousel-slot-$index",
                    layoutVariant = templateSlot.layoutVariant?.copy(layoutVariantSchema = schema),
                )
            }
            val updatedOuterLayout = outerLayoutOverride?.let { config.outerLayoutSchema?.copy(layout = it) }
                ?: config.outerLayoutSchema
            selectPlugin.copy(
                plugin = plugin.copy(
                    config = config.copy(
                        outerLayoutSchema = updatedOuterLayout,
                        slots = slots,
                    ),
                ),
            )
        }
        return baseResponse.copy(plugins = updatedPlugins)
    }
}
