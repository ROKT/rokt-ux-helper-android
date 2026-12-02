package com.rokt.roktux.component

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.core.testutils.annotations.DCUI_COMPONENT_TAG
import com.rokt.core.testutils.annotations.DcuiConfig
import com.rokt.core.testutils.annotations.DcuiNodeJson
import com.rokt.core.testutils.annotations.DcuiOfferJson
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.roktux.testutil.BaseDcuiEspressoTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Renders AccessibilityGrouped layouts through the full response mapper and checks what a screen
 * reader gets: the logo's alt text and the title merged into one node.
 */
@RunWith(AndroidJUnit4::class)
class AccessibilityGroupedComponentTest : BaseDcuiEspressoTest() {

    @Test
    @DcuiNodeJson(jsonFile = "AccessibilityGroupedComponent/Grouped_Row_with_Logo_and_Title.json")
    @DcuiConfig(testInInnerLayout = true)
    @DcuiOfferJson(jsonFile = "offer/Offer_with_valid_key.json")
    fun groupedRowMapsToAGroupedRowAndReadsAsOneNode() {
        val row = dcuiComponentRule.uiModel as LayoutSchemaUiModel.RowUiModel
        assertThat(row.accessibilityGrouped).isTrue()

        assertLogoAndTitleReadAsOneNode()
    }

    @Test
    @DcuiNodeJson(jsonFile = "AccessibilityGroupedComponent/Grouped_Column_with_Logo_and_Title.json")
    @DcuiConfig(testInInnerLayout = true)
    @DcuiOfferJson(jsonFile = "offer/Offer_with_valid_key.json")
    fun groupedColumnMapsToAGroupedColumnAndReadsAsOneNode() {
        val column = dcuiComponentRule.uiModel as LayoutSchemaUiModel.ColumnUiModel
        assertThat(column.accessibilityGrouped).isTrue()

        assertLogoAndTitleReadAsOneNode()
    }

    @Test
    @DcuiNodeJson(jsonFile = "AccessibilityGroupedComponent/Grouped_ZStack_with_Logo_and_Title.json")
    @DcuiConfig(testInInnerLayout = true)
    @DcuiOfferJson(jsonFile = "offer/Offer_with_valid_key.json")
    fun groupedZStackMapsToAGroupedBoxAndReadsAsOneNode() {
        val box = dcuiComponentRule.uiModel as LayoutSchemaUiModel.BoxUiModel
        assertThat(box.accessibilityGrouped).isTrue()

        assertLogoAndTitleReadAsOneNode()
    }

    @Test
    @DcuiNodeJson(jsonFile = "AccessibilityGroupedComponent/Grouped_Row_with_Hidden_Logo_and_Title.json")
    @DcuiConfig(testInInnerLayout = true)
    @DcuiOfferJson(jsonFile = "offer/Offer_with_valid_key.json")
    fun hiddenDataImageIsLeftOutOfTheGroupedNode() {
        val row = dcuiComponentRule.uiModel as LayoutSchemaUiModel.RowUiModel
        val logo = row.children.first() as LayoutSchemaUiModel.ImageUiModel
        assertThat(logo.accessibilityHidden).isTrue()

        composeTestRule.onNode(hasTestTag(DCUI_COMPONENT_TAG) and hasText("Title")).assertExists()
        composeTestRule.onAllNodesWithContentDescription(OFFER_LOGO_ALT).assertCountEquals(0)
    }

    @Test
    @DcuiNodeJson(jsonFile = "AccessibilityGroupedComponent/Grouped_Row_with_Icon_and_Title.json")
    @DcuiConfig(testInInnerLayout = true)
    @DcuiOfferJson(jsonFile = "offer/Offer_with_valid_key.json")
    fun decorativeIconGlyphIsNotReadInTheGroupedNode() {
        composeTestRule.onNode(hasTestTag(DCUI_COMPONENT_TAG) and hasText("Title")).assertExists()
        // The icon renders its glyph name as text; a screen reader must never hear it.
        composeTestRule.onAllNodesWithText(OFFER_ICON_GLYPH, substring = true).assertCountEquals(0)
    }

    private fun assertLogoAndTitleReadAsOneNode() {
        composeTestRule
            .onNode(hasTestTag(DCUI_COMPONENT_TAG) and hasText("Title") and hasContentDescription(OFFER_LOGO_ALT))
            .assertExists()
        // In the merged tree the children are folded into the group, so each appears only once.
        composeTestRule.onAllNodesWithText("Title").assertCountEquals(1)
        composeTestRule.onAllNodesWithContentDescription(OFFER_LOGO_ALT).assertCountEquals(1)
    }

    private companion object {
        // The alt text of creativeImage in offer/Offer_with_valid_key.json.
        const val OFFER_LOGO_ALT = "alt text"

        // The glyph name of icon.1 in offer/Offer_with_valid_key.json.
        const val OFFER_ICON_GLYPH = "Dollar"
    }
}
