package com.rokt.roktux.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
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
    fun `getPeekThroughDimension clamps negative breakpoint index`() {
        var result: PaddingValues? = null
        composeTestRule.setContent { result = getPeekThroughDimension(-1, 1000, persistentListOf(PeekThroughSizeUiModel.Fixed(10f), PeekThroughSizeUiModel.Fixed(20f)), 1) }
        composeTestRule.waitForIdle()
        assertEquals(10f, result!!.calculateStartPadding(LayoutDirection.Ltr).value)
    }

    @Test
    fun `getPeekThroughDimension clamps positive breakpoint index`() {
        var result: PaddingValues? = null
        composeTestRule.setContent { result = getPeekThroughDimension(10, 1000, persistentListOf(PeekThroughSizeUiModel.Fixed(10f), PeekThroughSizeUiModel.Fixed(20f)), 1) }
        composeTestRule.waitForIdle()
        assertEquals(20f, result!!.calculateStartPadding(LayoutDirection.Ltr).value)
    }

    @Test
    fun `negative peek through values produce non-negative padding`() {
        var fixed: PaddingValues? = null
        var percentage: PaddingValues? = null
        composeTestRule.setContent {
            fixed = getPeekThroughDimension(0, 1000, persistentListOf(PeekThroughSizeUiModel.Fixed(-24f)), 1)
            percentage = getPeekThroughDimension(1, 1000, persistentListOf(PeekThroughSizeUiModel.Fixed(10f), PeekThroughSizeUiModel.Percentage(-50f)), 1)
        }
        composeTestRule.waitForIdle()
        assertNonNegativePadding(requireNotNull(fixed))
        assertNonNegativePadding(requireNotNull(percentage))
    }

    @Test
    fun `available content width never becomes negative`() {
        assertTrue(calculateAvailableWidthForContent(800, 1600f, 0f, 1) >= 0f)
        assertTrue(calculateAvailableWidthForContent(800, 200_000f, 0f, 1) >= 0f)
        assertEquals(480f, calculateAvailableWidthForContent(800, 320f, 0f, 1), 0f)
    }

    @Test
    fun `100 percent peek through never yields negative width`() = assertFullPeekThroughWidthIsNonNegative(PeekThroughSizeUiModel.Percentage(100f))

    @Test
    fun `very large fixed peek through never yields negative width`() = assertFullPeekThroughWidthIsNonNegative(PeekThroughSizeUiModel.Fixed(100_000f))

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

    private fun assertFullPeekThroughWidthIsNonNegative(size: PeekThroughSizeUiModel) {
        var width = 0f
        composeTestRule.setContent {
            val density = LocalDensity.current
            val padding = getPeekThroughDimension(0, 800, persistentListOf(size), 1)
            val total = with(density) { (padding.calculateStartPadding(LayoutDirection.Ltr) + padding.calculateEndPadding(LayoutDirection.Ltr)).toPx() }
            width = calculateAvailableWidthForContent(800, total, 0f, 1)
        }
        composeTestRule.waitForIdle()
        assertTrue(width >= 0f)
    }

    private fun assertNonNegativePadding(padding: PaddingValues) {
        assertTrue(padding.calculateStartPadding(LayoutDirection.Ltr) >= 0.dp)
        assertTrue(padding.calculateEndPadding(LayoutDirection.Ltr) >= 0.dp)
    }
}
