package com.rokt.roktux.component

import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.core.testutils.annotations.DCUI_COMPONENT_TAG
import com.rokt.core.testutils.annotations.DcuiNodeJson
import com.rokt.modelmapper.data.BindData
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.roktux.testutil.BaseDcuiEspressoTest
import com.rokt.roktux.testutil.renderParsedModelWithMutableOfferState
import com.rokt.roktux.viewmodel.layout.LayoutContract
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BottomSheetComponentTest : BaseDcuiEspressoTest() {

    @Test
    @DcuiNodeJson(jsonFile = "BottomSheetComponent/BottomSheet_with_height.json")
    fun testBottomSheetComponentWithHeight() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG).assertIsDisplayed()
        composeTestRule.onNodeWithText("Purchase successful").assertIsDisplayed()
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG).assertHeightIsEqualTo(20.dp)
    }

    @Test
    @DcuiNodeJson(
        jsonFile = "BottomSheetComponent/BottomSheet_with_expandable_percentage_height.json",
        loadComponent = false,
    )
    fun testBottomSheetPercentageHeightExpandsAndCollapsesWithCustomState() {
        val controller = renderParsedModelWithMutableOfferState()

        composeTestRule.onNodeWithText("Collapsed content", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Expanded content", useUnmergedTree = true).assertDoesNotExist()
        val collapsedHeight = sheetHeight()

        composeTestRule.runOnIdle {
            controller.setCustomState(BottomSheetExpandedStateKey, 1)
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Expanded content", useUnmergedTree = true).assertIsDisplayed()
        val expandedHeight = sheetHeight()
        assertTrue(
            "Expected expanded sheet height ($expandedHeight) to be greater than collapsed height ($collapsedHeight)",
            expandedHeight > collapsedHeight * ExpandedHeightGrowthThreshold,
        )

        composeTestRule.runOnIdle {
            controller.setCustomState(BottomSheetExpandedStateKey, 0)
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Expanded content", useUnmergedTree = true).assertDoesNotExist()
        val collapsedAgainHeight = sheetHeight()
        assertTrue(
            "Expected collapsed sheet height ($collapsedAgainHeight) to be less than expanded height ($expandedHeight)",
            collapsedAgainHeight < expandedHeight / ExpandedHeightGrowthThreshold,
        )
    }

    @Test
    @DcuiNodeJson(
        jsonFile = "BottomSheetComponent/BottomSheet_with_expandable_percentage_height.json",
        loadComponent = false,
    )
    fun testBottomSheetExpandedStateUsesOfferScopedStateBeforeGlobalState() {
        renderParsedModelWithMutableOfferState(
            initialCustomState = persistentMapOf(BottomSheetExpandedStateKey to 1),
            initialOfferCustomStates = persistentMapOf(
                "0" to persistentMapOf(BottomSheetExpandedStateKey to 0),
            ),
        )

        composeTestRule.onNodeWithText("Collapsed content", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Expanded content", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    @DcuiNodeJson(
        jsonFile = "BottomSheetComponent/BottomSheet_with_expandable_percentage_height.json",
        loadComponent = false,
    )
    fun testBottomSheetExpandedStateToggleEmitsCustomStateEvent() {
        renderParsedModelWithMutableOfferState()

        composeTestRule.onNode(
            hasClickAction() and hasAnyDescendant(hasText("Toggle details")),
            useUnmergedTree = true,
        ).performClick()

        assertTrue(
            getCapturedEvents().any {
                it == LayoutContract.LayoutEvent.SetCustomState(BottomSheetExpandedStateKey, 1)
            },
        )
    }

    @Test
    @DcuiNodeJson(jsonFile = "BottomSheetComponent/BottomSheet_with_height.json", loadComponent = false)
    fun testNestedOverlayAndBottomSheetAreSuppressedInsideBottomSheet() {
        val nestedOverlay = LayoutSchemaUiModel.OverlayUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            allowBackdropToClose = false,
            child = LayoutSchemaUiModel.ColumnUiModel(
                ownModifiers = null,
                containerProperties = null,
                conditionalTransitionModifiers = null,
                isScrollable = false,
                children = persistentListOf(
                    LayoutSchemaUiModel.BasicTextUiModel(null, null, null, null, null, BindData.Value("Nested overlay")),
                ),
            ),
        )
        val nestedSheet = LayoutSchemaUiModel.BottomSheetUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            allowBackdropToClose = false,
            child = LayoutSchemaUiModel.ColumnUiModel(
                ownModifiers = null,
                containerProperties = null,
                conditionalTransitionModifiers = null,
                isScrollable = false,
                children = persistentListOf(
                    LayoutSchemaUiModel.BasicTextUiModel(null, null, null, null, null, BindData.Value("Nested sheet")),
                ),
            ),
        )
        dcuiComponentRule.uiModel = LayoutSchemaUiModel.BottomSheetUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            allowBackdropToClose = false,
            child = LayoutSchemaUiModel.ColumnUiModel(
                ownModifiers = null,
                containerProperties = null,
                conditionalTransitionModifiers = null,
                isScrollable = false,
                children = persistentListOf(
                    LayoutSchemaUiModel.BasicTextUiModel(null, null, null, null, null, BindData.Value("Outer sheet")),
                    nestedOverlay,
                    nestedSheet,
                ),
            ),
        )

        renderParsedModelWithMutableOfferState()

        composeTestRule.onNodeWithText("Outer sheet", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Nested overlay", useUnmergedTree = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("Nested sheet", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(1, composeTestRule.onAllNodes(isDialog()).fetchSemanticsNodes().size)
    }

    @Test
    @DcuiNodeJson(jsonFile = "BottomSheetComponent/BottomSheet_with_height.json", loadComponent = false)
    fun testNestedOverlayAndBottomSheetAreSuppressedInsideOverlay() {
        val nestedOverlay = LayoutSchemaUiModel.OverlayUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            allowBackdropToClose = false,
            child = LayoutSchemaUiModel.ColumnUiModel(
                ownModifiers = null,
                containerProperties = null,
                conditionalTransitionModifiers = null,
                isScrollable = false,
                children = persistentListOf(
                    LayoutSchemaUiModel.BasicTextUiModel(null, null, null, null, null, BindData.Value("Nested overlay")),
                ),
            ),
        )
        val nestedSheet = LayoutSchemaUiModel.BottomSheetUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            allowBackdropToClose = false,
            child = LayoutSchemaUiModel.ColumnUiModel(
                ownModifiers = null,
                containerProperties = null,
                conditionalTransitionModifiers = null,
                isScrollable = false,
                children = persistentListOf(
                    LayoutSchemaUiModel.BasicTextUiModel(null, null, null, null, null, BindData.Value("Nested sheet")),
                ),
            ),
        )
        dcuiComponentRule.uiModel = LayoutSchemaUiModel.OverlayUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            allowBackdropToClose = false,
            child = LayoutSchemaUiModel.ColumnUiModel(
                ownModifiers = null,
                containerProperties = null,
                conditionalTransitionModifiers = null,
                isScrollable = false,
                children = persistentListOf(
                    LayoutSchemaUiModel.BasicTextUiModel(null, null, null, null, null, BindData.Value("Outer overlay")),
                    nestedOverlay,
                    nestedSheet,
                ),
            ),
        )

        renderParsedModelWithMutableOfferState()

        composeTestRule.onNodeWithText("Outer overlay", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Nested overlay", useUnmergedTree = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("Nested sheet", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(1, composeTestRule.onAllNodes(isPopup()).fetchSemanticsNodes().size)
        assertEquals(0, composeTestRule.onAllNodes(isDialog()).fetchSemanticsNodes().size)
    }

    @Test
    @DcuiNodeJson(jsonFile = "BottomSheetComponent/BottomSheet_with_height.json", loadComponent = false)
    fun testNonRootOverlayAndBottomSheetUnderColumnDoNotOpenWindows() {
        val nestedOverlay = LayoutSchemaUiModel.OverlayUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            allowBackdropToClose = false,
            child = LayoutSchemaUiModel.ColumnUiModel(
                ownModifiers = null,
                containerProperties = null,
                conditionalTransitionModifiers = null,
                isScrollable = false,
                children = persistentListOf(
                    LayoutSchemaUiModel.BasicTextUiModel(null, null, null, null, null, BindData.Value("Column overlay")),
                ),
            ),
        )
        val nestedSheet = LayoutSchemaUiModel.BottomSheetUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            allowBackdropToClose = false,
            child = LayoutSchemaUiModel.ColumnUiModel(
                ownModifiers = null,
                containerProperties = null,
                conditionalTransitionModifiers = null,
                isScrollable = false,
                children = persistentListOf(
                    LayoutSchemaUiModel.BasicTextUiModel(null, null, null, null, null, BindData.Value("Column sheet")),
                ),
            ),
        )
        dcuiComponentRule.uiModel = LayoutSchemaUiModel.ColumnUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            isScrollable = false,
            children = persistentListOf(
                LayoutSchemaUiModel.BasicTextUiModel(null, null, null, null, null, BindData.Value("Root column")),
                nestedOverlay,
                nestedSheet,
            ),
        )

        renderParsedModelWithMutableOfferState()

        composeTestRule.onNodeWithText("Root column", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Column overlay", useUnmergedTree = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("Column sheet", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(0, composeTestRule.onAllNodes(isPopup()).fetchSemanticsNodes().size)
        assertEquals(0, composeTestRule.onAllNodes(isDialog()).fetchSemanticsNodes().size)
    }

    private fun sheetHeight(): Float {
        composeTestRule.waitForIdle()
        return composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG).fetchSemanticsNode().boundsInRoot.height
    }

    private companion object {
        const val BottomSheetExpandedStateKey = "BottomSheetExpandedState"
        const val ExpandedHeightGrowthThreshold = 1.5f
    }
}
