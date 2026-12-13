package com.rokt.roktux.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.core.testutils.TestJsonLoader
import com.rokt.core.testutils.annotations.DCUI_COMPONENT_TAG
import com.rokt.core.testutils.annotations.DcuiNodeComponentState
import com.rokt.core.testutils.annotations.DcuiNodeJson
import com.rokt.modelmapper.uimodel.PeekThroughSizeUiModel
import com.rokt.roktux.RoktLayout
import com.rokt.roktux.RoktUxConfig
import com.rokt.roktux.testutil.BaseDcuiEspressoTest
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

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
        assertEquals(0, carouselPageWidth(0, 2))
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
        val sizes = persistentListOf(PeekThroughSizeUiModel.Fixed(33.4f))

        with(Density(1.5f)) {
            val padding = getPeekThroughDimension(0, sizes, 101, 1, 0.dp)
            assertEquals(50, padding.calculateStartPadding(LayoutDirection.Ltr).roundToPx())
            assertEquals(50, padding.calculateEndPadding(LayoutDirection.Ltr).roundToPx())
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
}
