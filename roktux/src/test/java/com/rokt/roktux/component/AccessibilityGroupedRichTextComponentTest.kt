package com.rokt.roktux.component

import android.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ColorImage
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.test.FakeImageLoaderEngine
import com.rokt.core.testutils.annotations.DCUI_COMPONENT_TAG
import com.rokt.modelmapper.data.BindData
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.uimodel.OpenLinks
import com.rokt.roktux.di.layout.LayoutComponent
import com.rokt.roktux.di.layout.LocalFontFamilyProvider
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment

/**
 * Checks AccessibilityGrouped containers holding RichText UI models directly, since the current
 * NonInteractableChildren network schema does not deserialize RichText inside AccessibilityGrouped JSON.
 */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoilApi::class)
class AccessibilityGroupedRichTextComponentTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun groupedRowWithPlainRichTextReadsAsOneNode() {
        renderGroupedRow(
            logo(accessibilityHidden = false),
            richText("<b>Title</b>"),
        )

        composeTestRule
            .onNode(hasTestTag(DCUI_COMPONENT_TAG) and hasText("Title") and hasContentDescription(LOGO_ALT))
            .assertExists()
        composeTestRule.onAllNodesWithText("Title").assertCountEquals(1)
        composeTestRule.onAllNodesWithContentDescription(LOGO_ALT).assertCountEquals(1)
    }

    @Test
    fun groupedRowWithHiddenImageAndPlainRichTextMergesRichTextIntoGroup() {
        renderGroupedRow(
            logo(accessibilityHidden = true),
            richText("<b>Title</b>"),
        )

        composeTestRule
            .onNode(hasTestTag(DCUI_COMPONENT_TAG) and hasText("Title"))
            .assertExists()
        composeTestRule.onAllNodes(mergesWithNothingToRead).assertCountEquals(0)
        composeTestRule.onAllNodesWithContentDescription(LOGO_ALT).assertCountEquals(0)
    }

    @Test
    fun groupedRowWithHiddenImageAndLinkedRichTextIsNotAnEmptyScreenReaderStop() {
        renderGroupedRow(
            logo(accessibilityHidden = true),
            richText("Read <a href='https://rokt.com'>terms</a>"),
        )

        // The link itself is a separate focusable child node with no text of its own, so check the group's node.
        composeTestRule.onNode(hasTestTag(DCUI_COMPONENT_TAG)).assert(!mergesWithNothingToRead)
        composeTestRule.onAllNodesWithText("Read terms").assertCountEquals(1)
        composeTestRule.onAllNodesWithContentDescription(LOGO_ALT).assertCountEquals(0)
    }

    private fun renderGroupedRow(vararg children: LayoutSchemaUiModel) {
        val rowModel = LayoutSchemaUiModel.RowUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            isScrollable = false,
            children = persistentListOf(*children),
            accessibilityGrouped = true,
        )
        val offerState = OfferUiState(
            currentOfferIndex = 0,
            lastOfferIndex = 0,
            viewableItems = 1,
            targetOfferIndex = 0,
            creativeCopy = persistentMapOf(),
            breakpoints = persistentMapOf("default" to 0),
            customState = persistentMapOf(),
        )
        val factory = LayoutUiModelFactory()
        val component = layoutComponent()
        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalFontFamilyProvider provides persistentMapOf(),
                LocalLayoutComponent provides component,
            ) {
                factory.CreateComposable(
                    model = rowModel,
                    modifier = Modifier.testTag(DCUI_COMPONENT_TAG),
                    isPressed = false,
                    offerState = offerState,
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    private fun logo(accessibilityHidden: Boolean) = LayoutSchemaUiModel.ImageUiModel(
        ownModifiers = null,
        containerProperties = null,
        conditionalTransitionModifiers = null,
        lightUrl = "https://example.com/logo.png",
        darkUrl = null,
        title = null,
        scaleType = null,
        alt = LOGO_ALT,
        accessibilityHidden = accessibilityHidden,
    )

    private fun richText(html: String) = LayoutSchemaUiModel.RichTextUiModel(
        ownModifiers = null,
        containerProperties = null,
        conditionalTransitionModifiers = null,
        conditionalTransitionTextStyling = null,
        textStyles = null,
        linkStyles = null,
        openLinks = OpenLinks.Passthrough,
        value = BindData.Value(html),
    )

    private fun layoutComponent() = LayoutComponent(
        experienceResponse = "",
        parsedExperienceResponse = null,
        location = "",
        startTimeStamp = System.currentTimeMillis(),
        onUxEvent = {},
        onPlatformEvent = {},
        onViewStateChange = {},
        imageLoader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components { add(FakeImageLoaderEngine.Builder().default(ColorImage(Color.RED)).build()) }
            .build(),
        handleUrlByApp = true,
        currentOffer = 0,
        customStates = mapOf(),
        offerCustomStates = mapOf(),
        domainStates = mapOf(),
        edgeToEdgeDisplay = false,
        mainDispatcher = Dispatchers.Main,
        ioDispatcher = Dispatchers.IO,
    )

    private val mergesWithNothingToRead = SemanticsMatcher("merges its children but has nothing to read") { node ->
        node.config.isMergingSemanticsOfDescendants &&
            node.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty() &&
            node.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty()
    }

    private companion object {
        const val LOGO_ALT = "Logo"
    }
}
