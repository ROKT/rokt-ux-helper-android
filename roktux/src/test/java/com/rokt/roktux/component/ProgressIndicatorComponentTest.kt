package com.rokt.roktux.component

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rokt.core.testutils.annotations.DCUI_COMPONENT_TAG
import com.rokt.core.testutils.annotations.DcuiBreakpoint
import com.rokt.core.testutils.annotations.DcuiConfig
import com.rokt.core.testutils.annotations.DcuiNodeComponentState
import com.rokt.core.testutils.annotations.DcuiNodeJson
import com.rokt.core.testutils.annotations.WindowSize
import com.rokt.core.testutils.assertion.assertBackgroundColor
import com.rokt.core.testutils.assertion.assertHeightWrapContent
import com.rokt.core.testutils.assertion.assertTextColor
import com.rokt.core.testutils.assertion.assertWidthWrapContent
import com.rokt.core.testutils.assertion.hasBackgroundColor
import com.rokt.modelmapper.data.DataBindingImpl
import com.rokt.modelmapper.mappers.ExperienceModelMapperImpl
import com.rokt.modelmapper.utils.MAX_SLOTS_PER_PLUGIN
import com.rokt.roktux.di.layout.LayoutComponent
import com.rokt.roktux.di.layout.LocalFontFamilyProvider
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.imagehandler.NetworkStrategy
import com.rokt.roktux.testutil.BaseDcuiEspressoTest
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
class ProgressIndicatorComponentTest : BaseDcuiEspressoTest() {
    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_accessible.json")
    @DcuiNodeComponentState(currentOffer = 0, totalOffer = 3)
    fun testProgressIndicatorAnnouncesFirstPage() {
        composeTestRule.onNodeWithContentDescription("1 of 3").assertIsDisplayed()
        composeTestRule.onNodeWithText("1", useUnmergedTree = true).onParent().assertBackgroundColor("#0066CC")
        composeTestRule.onNodeWithText("2", useUnmergedTree = true).onParent().assertBackgroundColor("#CCCCCC")
        composeTestRule.onNodeWithText("3", useUnmergedTree = true).onParent().assertBackgroundColor("#CCCCCC")
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_accessible.json")
    @DcuiNodeComponentState(currentOffer = 2, totalOffer = 3)
    fun testProgressIndicatorAnnouncesLastPage() {
        composeTestRule.onNodeWithContentDescription("3 of 3").assertIsDisplayed()
        composeTestRule.onNodeWithText("1", useUnmergedTree = true).onParent().assertBackgroundColor("#22AA66")
        composeTestRule.onNodeWithText("2", useUnmergedTree = true).onParent().assertBackgroundColor("#22AA66")
        composeTestRule.onNodeWithText("3", useUnmergedTree = true).onParent().assertBackgroundColor("#0066CC")
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_accessible.json")
    @DcuiNodeComponentState(currentOffer = 0, totalOffer = 1)
    fun testProgressIndicatorAnnouncesSinglePage() {
        composeTestRule.onNodeWithContentDescription("1 of 1").assertIsDisplayed()
        composeTestRule.onNodeWithText("1", useUnmergedTree = true).onParent().assertBackgroundColor("#0066CC")
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_accessible.json")
    @DcuiNodeComponentState(currentOffer = 0, totalOffer = 100)
    fun testProgressIndicatorCapsRenderedPagesWhenLastOfferIndexExceedsSlotCap() {
        composeTestRule.onNodeWithContentDescription("1 of $MAX_SLOTS_PER_PLUGIN").assertIsDisplayed()
        composeTestRule.onNodeWithText("$MAX_SLOTS_PER_PLUGIN", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithText("${MAX_SLOTS_PER_PLUGIN + 1}", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_accessible.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 6, viewableItems = [2])
    fun testProgressIndicatorAnnouncesFirstPageWithMultipleViewableOffers() {
        composeTestRule.onNodeWithContentDescription("1 of 3").assertIsDisplayed()
        composeTestRule.onNodeWithText("1", useUnmergedTree = true).onParent().assertBackgroundColor("#0066CC")
        composeTestRule.onNodeWithText("2", useUnmergedTree = true).onParent().assertBackgroundColor("#CCCCCC")
        composeTestRule.onNodeWithText("3", useUnmergedTree = true).onParent().assertBackgroundColor("#CCCCCC")
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_accessible.json")
    @DcuiNodeComponentState(currentOffer = 3, totalOffer = 6, viewableItems = [2])
    fun testProgressIndicatorAnnouncesCurrentPageWithMultipleViewableOffers() {
        composeTestRule.onNodeWithContentDescription("2 of 3").assertIsDisplayed()
        composeTestRule.onNodeWithText("1", useUnmergedTree = true).onParent().assertBackgroundColor("#22AA66")
        composeTestRule.onNodeWithText("2", useUnmergedTree = true).onParent().assertBackgroundColor("#0066CC")
        composeTestRule.onNodeWithText("3", useUnmergedTree = true).onParent().assertBackgroundColor("#CCCCCC")
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_accessible.json")
    @DcuiNodeComponentState(currentOffer = 4, totalOffer = 5, viewableItems = [2])
    fun testProgressIndicatorAnnouncesPartiallyFilledLastPage() {
        composeTestRule.onNodeWithContentDescription("3 of 3").assertIsDisplayed()
        composeTestRule.onNodeWithText("1", useUnmergedTree = true).onParent().assertBackgroundColor("#22AA66")
        composeTestRule.onNodeWithText("2", useUnmergedTree = true).onParent().assertBackgroundColor("#22AA66")
        composeTestRule.onNodeWithText("3", useUnmergedTree = true).onParent().assertBackgroundColor("#0066CC")
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_with_FixedDimension.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 2)
    fun testProgressIndicatorComponentWithFixedDimension() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertHeightIsEqualTo(180.dp)
            .assertWidthIsEqualTo(150.dp)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_with_FixedDimension.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 2, breakpoints = [DcuiBreakpoint("Landscape", 500)])
    @DcuiConfig(windowSize = WindowSize(500, 500), isDarkModeEnabled = true)
    fun testProgressIndicatorComponentBreakpointWithFixedDimension() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertHeightIsEqualTo(180.dp)
            .assertWidthIsEqualTo(200.dp)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_with_WrapContentDimension.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 2)
    fun testProgressIndicatorComponentWithFitDimensions() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertWidthWrapContent()
            .assertHeightWrapContent()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_with_WrapContentDimension.json")
    @DcuiConfig(breakpointIndex = 1)
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 2)
    fun testProgressIndicatorComponentBreakpointWithFitDimensions() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertWidthWrapContent()
            .assertHeightWrapContent()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_with_JustifyContentStart.json")
    @DcuiNodeComponentState(currentOffer = 0, totalOffer = 2)
    fun testProgressIndicatorComponentWithJustifyContentStart() {
        val parentRect = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG).fetchSemanticsNode().boundsInRoot
        val childRect = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#d51a1a", 10.dp))[0].fetchSemanticsNode().boundsInRoot

        assertEquals(childRect.topLeft, Offset.Zero)
        assertNotEquals(childRect.bottom, parentRect.bottom)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_with_JustifyContentCenter.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 2)
    fun testProgressIndicatorComponentWithJustifyContentCenter() {
        val parentRect = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG).fetchSemanticsNode().boundsInRoot
        val childRect = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#d51a1a", 10.dp))[0].fetchSemanticsNode().boundsInRoot

        assertEquals(childRect.top, parentRect.top)
        assertNotEquals(childRect.bottom, parentRect.bottom)
        assertNotEquals(childRect.left, parentRect.left)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_with_JustifyContentEnd.json")
    @DcuiNodeComponentState(currentOffer = 0, totalOffer = 2)
    fun testProgressIndicatorComponentWithJustifyContentEnd() {
        val parentRect = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG).fetchSemanticsNode().boundsInRoot
        val childRect = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#000000", 10.dp))[0].fetchSemanticsNode().boundsInRoot

        assertEquals(childRect.topRight, parentRect.topRight)
        assertNotEquals(childRect.bottom, parentRect.bottom)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_with_breakpoint_JustifyContent.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 2, breakpoints = [DcuiBreakpoint("Landscape", 500)])
    @DcuiConfig(windowSize = WindowSize(500, 500), isDarkModeEnabled = true)
    fun testProgressIndicatorComponentBreakpointWithJustifyContent() {
        val parentRect = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG).fetchSemanticsNode().boundsInRoot
        val childRect = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#d51a1a", 10.dp))[0].fetchSemanticsNode().boundsInRoot

        assertEquals(childRect.top, parentRect.top)
        assertNotEquals(childRect.bottom, parentRect.bottom)
        assertNotEquals(childRect.left, parentRect.left)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_active_inactive.json")
    @DcuiNodeComponentState(currentOffer = 2, totalOffer = 3)
    fun testProgressIndicatorActiveInActiveNodesState() {
        val zeroIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#000000", 10.dp))[0]
        val firstIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#d51a1a", 10.dp))[0]
        val secondIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#000000", 10.dp))[1]

        zeroIndexIndicator.assertIsDisplayed()
        firstIndexIndicator.assertIsDisplayed()
        secondIndexIndicator.assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_active_inactive.json")
    @DcuiNodeComponentState(currentOffer = 2, totalOffer = 3, breakpoints = [DcuiBreakpoint("Landscape", 500)])
    @DcuiConfig(windowSize = WindowSize(500, 500), isDarkModeEnabled = true)
    fun testProgressIndicatorActiveInActiveNodesStateWithBreakpoint() {
        val zeroIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#000000", 10.dp))[0]
        val firstIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#ababab", 10.dp))[0]
        val secondIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#000000", 10.dp))[1]

        zeroIndexIndicator.assertIsDisplayed()
        firstIndexIndicator.assertIsDisplayed()
        secondIndexIndicator.assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_startPosition2_active_inactive.json")
    @DcuiNodeComponentState(currentOffer = 2, totalOffer = 3)
    fun testProgressIndicatorWithStartPosition2ActiveInActiveNodesState() {
        val zeroIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#000000", 10.dp))[0]
        val firstIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#d51a1a", 10.dp))[0]
        val secondIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#000000", 10.dp))[1]

        zeroIndexIndicator.assertIsDisplayed()
        firstIndexIndicator.assertIsDisplayed()
        secondIndexIndicator.assertDoesNotExist()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_seen_unseen.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 3)
    fun testProgressIndicatorSeenUnseenNodesState() {
        val zeroIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#d51a1a", 10.dp))[0]
        val firstIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#d51a1a", 10.dp))[1]
        val secondIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#000000", 10.dp))[0]

        zeroIndexIndicator.assertIsDisplayed()
        firstIndexIndicator.assertIsDisplayed()
        secondIndexIndicator.assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_seen_unseen.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 3, breakpoints = [DcuiBreakpoint("Landscape", 500)])
    @DcuiConfig(windowSize = WindowSize(500, 500), isDarkModeEnabled = true)
    fun testProgressIndicatorSeenUnseenNodesStateWithBreakpoint() {
        val zeroIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#ababab", 10.dp))[0]
        val firstIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#ababab", 10.dp))[1]
        val secondIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#000000", 10.dp))[0]

        zeroIndexIndicator.assertIsDisplayed()
        firstIndexIndicator.assertIsDisplayed()
        secondIndexIndicator.assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_startPosition2_seen_unseen.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 3)
    fun testProgressIndicatorWithStartPosition2SeenUnseenNodesState() {
        val zeroIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#d51a1a", 10.dp))[0]
        val firstIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#d51a1a", 10.dp))[1]
        val secondIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#000000", 10.dp))[0]

        zeroIndexIndicator.assertIsDisplayed()
        firstIndexIndicator.assertDoesNotExist()
        secondIndexIndicator.assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_active_seen.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 3)
    fun testProgressIndicatorActiveAndSeenNodesState() {
        val zeroIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#d51a1a", 10.dp))[0]
        val firstIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#ababab", 10.dp))[0]
        val secondIndexIndicator = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#000000", 10.dp))[0]

        zeroIndexIndicator.assertIsDisplayed()
        firstIndexIndicator.assertIsDisplayed()
        secondIndexIndicator.assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_with_breakpoint_Indicator_Dimension.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 2, breakpoints = [DcuiBreakpoint("Landscape", 500)])
    @DcuiConfig(windowSize = WindowSize(500, 500), isDarkModeEnabled = true)
    fun testIndicatorComponentWithBreakpointDimension() {
        val activeIndicatorItem = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#d51a1a", 10.dp))[0]
        val indicatorItem = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#000000", 10.dp))[0]
        activeIndicatorItem.assertWidthIsEqualTo(15.dp).assertHeightIsEqualTo(10.dp)
        indicatorItem.assertWidthIsEqualTo(10.dp).assertHeightIsEqualTo(20.dp)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 3)
    fun testProgressIndicatorTextValues() {
        composeTestRule.onNodeWithText("1", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("2", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("3", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_randomText.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 3)
    fun testProgressIndicatorRandomTextValues() {
        composeTestRule.onAllNodesWithText("Random", useUnmergedTree = true)[0].assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Random", useUnmergedTree = true)[1].assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Random", useUnmergedTree = true)[2].assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/Indicator_Item_with_JustifyContentStart_AlignStart.json")
    @DcuiNodeComponentState(currentOffer = 0, totalOffer = 2)
    fun testIndicatorComponentWithJustifyContentStartAndAlignStart() {
        val indicatorItem = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#d51a1a", 10.dp))[0].fetchSemanticsNode().boundsInRoot
        val indicatorItemText = composeTestRule.onNodeWithText(
            "1",
            useUnmergedTree = true,
        ).fetchSemanticsNode().boundsInRoot
        assertEquals(indicatorItem.topLeft, indicatorItemText.topLeft)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/Indicator_Item_with_JustifyContentStart_AlignCenter.json")
    @DcuiNodeComponentState(currentOffer = 0, totalOffer = 2)
    fun testIndicatorComponentWithJustifyContentStartAndAlignCenter() {
        val indicatorItem = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#d51a1a", 10.dp))[0].fetchSemanticsNode().boundsInRoot
        val indicatorItemText =
            composeTestRule.onNodeWithText("1", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(indicatorItem.left, indicatorItemText.left)
        assertNotEquals(indicatorItem.top, indicatorItemText.top)
        assertNotEquals(indicatorItem.bottom, indicatorItemText.bottom)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/Indicator_Item_with_JustifyContentStart_AlignEnd.json")
    @DcuiNodeComponentState(currentOffer = 0, totalOffer = 2)
    fun testIndicatorComponentWithJustifyContentStartAndAlignEnd() {
        val indicatorItem = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#d51a1a", 10.dp))[0].fetchSemanticsNode().boundsInRoot
        val indicatorItemText =
            composeTestRule.onNodeWithText("1", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(indicatorItem.left, indicatorItemText.left)
        assertEquals(indicatorItem.bottom, indicatorItemText.bottom)
        assertNotEquals(indicatorItem.top, indicatorItemText.top)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/Indicator_Item_with_Breakpoint_Alignment.json")
    @DcuiNodeComponentState(currentOffer = 0, totalOffer = 2, breakpoints = [DcuiBreakpoint("Landscape", 500)])
    @DcuiConfig(windowSize = WindowSize(600, 500))
    fun testIndicatorComponentWithBreakpointJustifyContentStartAndAlignEnd() {
        val indicatorItem = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .onChildren()
            .filter(hasBackgroundColor("#d51a1a", 10.dp))[0].fetchSemanticsNode().boundsInRoot
        val indicatorItemText =
            composeTestRule.onNodeWithText("1", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(indicatorItem.left, indicatorItemText.left)
        assertNotEquals(indicatorItem.top, indicatorItemText.top)
        assertNotEquals(indicatorItem.bottom, indicatorItemText.bottom)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_startPosition2.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 3)
    fun testProgressIndicatorStartPosition2WithCurrentOffer0TextValues() {
        composeTestRule.onNodeWithText("1").assertDoesNotExist()
        composeTestRule.onNodeWithText("2").assertDoesNotExist()
        composeTestRule.onNodeWithText("3").assertDoesNotExist()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_startPosition2.json")
    @DcuiNodeComponentState(currentOffer = 2, totalOffer = 3)
    fun testProgressIndicatorStartPosition2TextValues() {
        composeTestRule.onNodeWithText("1", useUnmergedTree = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("2", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("3", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 5, viewableItems = [2])
    fun testProgressIndicatorTextValuesWithOddTotalOffersAndTwoViewableItems() {
        composeTestRule.onNodeWithText("1", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("2", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("3", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 6, viewableItems = [2])
    fun testProgressIndicatorTextValuesWithEvenTotalOffersAndTwoViewableItems() {
        composeTestRule.onNodeWithText("1", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("2", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("3", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator.json")
    @DcuiConfig(isDarkModeEnabled = true)
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 3)
    fun testProgressIndicatorRendersWithDarkModeTextColor() {
        composeTestRule.onNodeWithText("1", useUnmergedTree = true).assertTextColor("#ff0000")
        composeTestRule.onNodeWithText("2", useUnmergedTree = true).assertTextColor("#ffff00")
        composeTestRule.onNodeWithText("3", useUnmergedTree = true).assertTextColor("#ff0000")
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator.json")
    @DcuiConfig(isDarkModeEnabled = false)
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 3)
    fun testProgressIndicatorRendersWithLightModeTextColor() {
        composeTestRule.onNodeWithText("1", useUnmergedTree = true).assertTextColor("#000000")
        composeTestRule.onNodeWithText("2", useUnmergedTree = true).assertTextColor("#aa0000")
        composeTestRule.onNodeWithText("3", useUnmergedTree = true).assertTextColor("#000000")
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_startPositionZero.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 3)
    fun testProgressIndicatorWithStartPositionZeroFallsBackToFirstPage() {
        // A startPosition of 0 is out of the valid 1-based range and should behave like the
        // default (first page) instead of crashing.
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG).assertIsDisplayed()
        composeTestRule.onNodeWithText("1", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("2", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("3", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_startPositionNegative.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 3)
    fun testProgressIndicatorWithNegativeStartPositionFallsBackToFirstPage() {
        // A negative startPosition should also behave like the default (first page) instead of
        // crashing.
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG).assertIsDisplayed()
        composeTestRule.onNodeWithText("1", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("2", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("3", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_startPositionExceedsPages.json")
    @DcuiNodeComponentState(currentOffer = 5, totalOffer = 6, viewableItems = [3])
    fun testProgressIndicatorWithStartPositionExceedingPageCountFallsBackToLastPage() {
        // startPosition (5) is beyond the actual page count (2 pages for 6 offers with 3
        // viewable items), so it should be coerced to the last valid page instead of crashing.
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG).assertIsDisplayed()
        composeTestRule.onNodeWithText("1", useUnmergedTree = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("2", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_in_FixedWidthRow.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 20)
    fun testProgressIndicatorWithMoreIndicatorsThanFitStaysWithinItsContainer() {
        // 20 indicators of 16dp need more than the row's 100dp, so the indicator fills the row and stops there.
        composeTestRule.onNodeWithContentDescription("2 of 20").assertIsDisplayed().assertWidthIsEqualTo(100.dp)
        // Every indicator is composed, so one past the row's end exists but has no room to be displayed.
        composeTestRule.onNodeWithText("18", useUnmergedTree = true).assertExists().assertIsNotDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ProgressIndicatorComponent/ProgressIndicator_numbered_in_FixedWidthRow.json")
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 20)
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // Real text layout, so a number squeezed below its width wraps.
    fun testNumberedIndicatorsThatOverflowKeepTheirSizeAndTheRowHeight() {
        // 20 indicators of 24dp overflow the row's 100dp. Each keeps its width, so no number wraps onto a second line.
        val firstItem = composeTestRule.onNodeWithText("1", useUnmergedTree = true).onParent()
        firstItem.assertWidthIsEqualTo(24.dp)
        composeTestRule.onNodeWithContentDescription("2 of 20")
            .assertHeightIsEqualTo(firstItem.getUnclippedBoundsInRoot().height)
        composeTestRule.onNodeWithText("20", useUnmergedTree = true).assertExists().assertIsNotDisplayed()
    }

    @Test
    @Config(qualifiers = "xxxhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun testProgressIndicatorInStretchRowWithOversizedIndicatorDoesNotCrash() {
        val longIndicatorText = "W".repeat(3_000)
        val outerLayoutJson = """
            {
              "breakpoints": { "default": 0 },
              "layout": {
                "type": "Row",
                "node": {
                  "styles": {
                    "elements": {
                      "own": [
                        {
                          "default": {
                            "dimension": { "width": { "type": "fixed", "value": 100 } },
                            "container": { "alignItems": "stretch" }
                          }
                        }
                      ]
                    }
                  },
                  "children": [
                    {
                      "type": "ProgressIndicator",
                      "node": {
                        "indicator": ${JSONObject.quote(longIndicatorText)},
                        "accessibilityHidden": false,
                        "styles": {
                          "elements": {
                            "own": [],
                            "indicator": [
                              {
                                "default": {
                                  "spacing": { "padding": "4" },
                                  "text": { "fontSize": 40 }
                                }
                              }
                            ]
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val experienceJson = """
            {
              "session_id": "",
              "session_token": { "token": "token", "expires_at": 0 },
              "page_instance_guid": "",
              "page_context": {
                "rokt_tag_id": "",
                "page_instance_guid": "",
                "token": "page_token"
              },
              "plugins": [
                {
                  "plugin": {
                    "id": "",
                    "name": "",
                    "target_element_selector": "",
                    "config": {
                      "instance_guid": "",
                      "token": "",
                      "outer_layout_schema": ${JSONObject.quote(outerLayoutJson)},
                      "slots": []
                    }
                  }
                }
              ]
            }
        """.trimIndent()
        val model = ExperienceModelMapperImpl(experienceJson, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
            .plugins[0]
            .outerLayoutSchema!!
        val offerState = OfferUiState(
            currentOfferIndex = 0,
            lastOfferIndex = 2,
            viewableItems = 1,
            creativeCopy = persistentMapOf(),
            breakpoints = persistentMapOf("default" to 0),
            customState = persistentMapOf(),
        )
        val layoutComponent = LayoutComponent(
            experienceResponse = "",
            parsedExperienceResponse = null,
            location = "",
            startTimeStamp = System.currentTimeMillis(),
            onUxEvent = {},
            onPlatformEvent = {},
            onViewStateChange = {},
            imageLoader = NetworkStrategy().getImageLoader(InstrumentationRegistry.getInstrumentation().targetContext),
            handleUrlByApp = true,
            currentOffer = 0,
            customStates = mapOf(),
            offerCustomStates = mapOf(),
            domainStates = mapOf(),
            edgeToEdgeDisplay = false,
            mainDispatcher = Dispatchers.Main,
            ioDispatcher = Dispatchers.IO,
        )
        val factory = LayoutUiModelFactory()

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layoutComponent,
                LocalFontFamilyProvider provides persistentMapOf("roboto" to FontFamily.Default),
            ) {
                factory.CreateComposable(
                    model = model,
                    modifier = Modifier.testTag(DCUI_COMPONENT_TAG),
                    isPressed = false,
                    offerState = offerState,
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                ) {}
            }
        }

        composeTestRule.onNodeWithContentDescription("1 of 3")
            .assertIsDisplayed()
            .assertWidthIsEqualTo(100.dp)
    }
}
