package com.rokt.roktux.component

import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ColorImage
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.test.FakeImageLoaderEngine
import com.rokt.core.testutils.annotations.DCUI_COMPONENT_TAG
import com.rokt.core.testutils.annotations.DcuiConfig
import com.rokt.core.testutils.annotations.DcuiCreativeCopy
import com.rokt.core.testutils.annotations.DcuiNodeComponentState
import com.rokt.core.testutils.annotations.DcuiNodeJson
import com.rokt.core.testutils.annotations.DcuiOfferJson
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.roktux.testutil.BaseDcuiEspressoTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment

/**
 * Renders AccessibilityGrouped layouts through the full response mapper and checks what a screen
 * reader gets: the logo's alt text and the title merged into one node.
 */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoilApi::class)
class AccessibilityGroupedComponentTest :
    BaseDcuiEspressoTest(
        // Every image loads at once, so these checks never depend on a download.
        imageLoaderFactory = {
            ImageLoader.Builder(RuntimeEnvironment.getApplication())
                .components { add(FakeImageLoaderEngine.Builder().default(ColorImage(Color.RED)).build()) }
                .build()
        },
    ) {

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
        // The ad's alt text is still there; only the hidden flag keeps it from screen readers.
        assertThat(logo.alt).isEqualTo(OFFER_LOGO_ALT)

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

    @Test
    @DcuiNodeJson(jsonFile = "AccessibilityGroupedComponent/StaticLink_with_Grouped_Row.json")
    @DcuiConfig(testInInnerLayout = true)
    @DcuiOfferJson(jsonFile = "offer/Offer_with_valid_key.json")
    fun groupInsideAButtonKeepsTheTextOnTheButton() {
        // The button already merges its content; a nested merge would leave it with no label.
        composeTestRule.onNode(hasClickAction() and hasText("Title") and hasText("Subtitle")).assertExists()
        composeTestRule.onAllNodesWithText("Title").assertCountEquals(1)
    }

    @Test
    @DcuiNodeJson(jsonFile = "AccessibilityGroupedComponent/Grouped_Row_with_When.json")
    @DcuiConfig(testInInnerLayout = true)
    @DcuiOfferJson(jsonFile = "offer/Offer_with_valid_key.json")
    @DcuiNodeComponentState(creativeCopy = [DcuiCreativeCopy(key = "creative.title", value = "Title")])
    fun whenInsideAGroupJoinsTheGroupedNodeOnlyWhileItsConditionHolds() {
        val row = dcuiComponentRule.uiModel as LayoutSchemaUiModel.RowUiModel
        assertThat(row.accessibilityGrouped).isTrue()
        assertThat(row.children[1]).isInstanceOf(LayoutSchemaUiModel.WhenUiModel::class.java)

        assertLogoAndTitleReadAsOneNode()
        composeTestRule.onAllNodesWithText("Missing copy").assertCountEquals(0)
    }

    @Test
    @DcuiNodeJson(jsonFile = "AccessibilityGroupedComponent/Grouped_Row_with_only_Hidden_Content.json")
    @DcuiConfig(testInInnerLayout = true)
    @DcuiOfferJson(jsonFile = "offer/Offer_with_valid_key.json")
    fun groupWithNothingToReadIsNotAnEmptyScreenReaderStop() {
        val row = dcuiComponentRule.uiModel as LayoutSchemaUiModel.RowUiModel
        assertThat(row.accessibilityGrouped).isTrue()

        // Both images are hidden and the condition is false, so the group has nothing to read and must not merge.
        composeTestRule.onAllNodes(mergesWithNothingToRead).assertCountEquals(0)
        composeTestRule.onAllNodesWithContentDescription(OFFER_LOGO_ALT).assertCountEquals(0)
        composeTestRule.onAllNodesWithContentDescription(STATIC_LOGO_ALT).assertCountEquals(0)
    }

    @Test
    @DcuiNodeJson(jsonFile = "AccessibilityGroupedComponent/Row_with_Hidden_Images_outside_a_Group.json")
    @DcuiConfig(testInInnerLayout = true)
    @DcuiOfferJson(jsonFile = "offer/Offer_with_valid_key.json")
    fun hiddenImagesOutsideAGroupAreSkipped() {
        val row = dcuiComponentRule.uiModel as LayoutSchemaUiModel.RowUiModel
        assertThat(row.accessibilityGrouped).isFalse()
        val (dataImage, staticImage) = row.children.take(2).map { it as LayoutSchemaUiModel.ImageUiModel }
        assertThat(dataImage.accessibilityHidden).isTrue()
        assertThat(staticImage.accessibilityHidden).isTrue()
        // The alt texts are still there; only the hidden flag keeps them from screen readers.
        assertThat(dataImage.alt).isEqualTo(OFFER_LOGO_ALT)
        assertThat(staticImage.alt).isEqualTo(STATIC_LOGO_ALT)

        composeTestRule.onAllNodesWithText("Title").assertCountEquals(1)
        composeTestRule.onAllNodesWithContentDescription(OFFER_LOGO_ALT).assertCountEquals(0)
        composeTestRule.onAllNodesWithContentDescription(STATIC_LOGO_ALT).assertCountEquals(0)
    }

    private fun assertLogoAndTitleReadAsOneNode() {
        composeTestRule
            .onNode(hasTestTag(DCUI_COMPONENT_TAG) and hasText("Title") and hasContentDescription(OFFER_LOGO_ALT))
            .assertExists()
        // In the merged tree the children are folded into the group, so each appears only once.
        composeTestRule.onAllNodesWithText("Title").assertCountEquals(1)
        composeTestRule.onAllNodesWithContentDescription(OFFER_LOGO_ALT).assertCountEquals(1)
    }

    /** A node that merges its children for a screen reader yet has no text or description: an empty stop. */
    private val mergesWithNothingToRead = SemanticsMatcher("merges its children but has nothing to read") { node ->
        node.config.isMergingSemanticsOfDescendants &&
            node.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty() &&
            node.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty()
    }

    private companion object {
        // The alt text of creativeImage in offer/Offer_with_valid_key.json.
        const val OFFER_LOGO_ALT = "alt text"

        // The alt text of the static images in the fixtures.
        const val STATIC_LOGO_ALT = "Acme logo"

        // The glyph name of icon.1 in offer/Offer_with_valid_key.json.
        const val OFFER_ICON_GLYPH = "Dollar"
    }
}
