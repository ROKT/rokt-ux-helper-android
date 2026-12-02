package com.rokt.roktux.component

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.roktux.component.button.LocalIsButtonContent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfferEntryFocusTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val hasPosition = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Offer 2 of 4")
    private val hasNoState = SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription)

    private fun setOffer(entry: OfferEntryFocus?) {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalOfferEntryFocus provides entry) {
                Column {
                    CompositionLocalProvider(LocalIsButtonContent provides true) {
                        Text("Button label", Modifier.then(offerEntryFocusModifier()))
                    }
                    Text("Offer title", Modifier.then(offerEntryFocusModifier()))
                    Text("Offer body", Modifier.then(offerEntryFocusModifier()))
                }
            }
        }
    }

    @Test
    fun `the first text outside a button takes focus and announces the offer position`() {
        setOffer(OfferEntryFocus("Offer 2 of 4"))
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Offer title").assertIsFocused().assert(hasPosition)
        composeTestRule.onNodeWithText("Offer body")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
            .assert(hasNoState)
        composeTestRule.onNodeWithText("Button label").assert(hasNoState)
    }

    @Test
    fun `without an offer change no text takes focus or announces a position`() {
        setOffer(entry = null)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Offer title")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
            .assert(hasNoState)
    }

    @Test
    fun `only one text can claim an offer change`() {
        val entry = OfferEntryFocus("Offer 2 of 4")
        assertFalse(entry.isClaimed)
        assertTrue(entry.claim())
        assertFalse(entry.claim())
        assertTrue(entry.isClaimed)
    }
}
