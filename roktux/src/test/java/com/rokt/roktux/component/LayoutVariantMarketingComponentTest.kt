package com.rokt.roktux.component

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentMapOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LayoutVariantMarketingComponentTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `nested LayoutVariantMarketingComponent stops at depth guard without rendering`() {
        val component = LayoutVariantMarketingComponent(LayoutUiModelFactory())

        composeTestRule.setContent {
            CompositionLocalProvider(LocalMarketingRenderDepth provides 1) {
                component.Render(
                    model = LayoutSchemaUiModel.MarketingUiModel(),
                    modifier = Modifier,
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
            BasicText("outer-sentinel")
        }

        composeTestRule.onNodeWithText("outer-sentinel").assertIsDisplayed()
    }

    @Test
    fun `active offer cycle guard blocks re-entrant LayoutVariantMarketingComponent render`() {
        val component = LayoutVariantMarketingComponent(LayoutUiModelFactory())

        composeTestRule.setContent {
            CompositionLocalProvider(LocalActiveMarketingOffers provides setOf(2)) {
                component.Render(
                    model = LayoutSchemaUiModel.MarketingUiModel(),
                    modifier = Modifier,
                    isPressed = false,
                    offerState = OfferUiState(
                        currentOfferIndex = 2,
                        lastOfferIndex = 3,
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
            BasicText("cycle-sentinel")
        }

        composeTestRule.onNodeWithText("cycle-sentinel").assertIsDisplayed()
    }
}
