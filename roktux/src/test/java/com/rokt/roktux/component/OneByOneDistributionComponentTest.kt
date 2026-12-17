package com.rokt.roktux.component

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rokt.core.testutils.TestJsonLoader
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.uimodel.TransitionUiModel
import com.rokt.roktux.RoktLayout
import com.rokt.roktux.RoktUxConfig
import com.rokt.roktux.di.layout.LayoutComponent
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.imagehandler.NetworkStrategy
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the real [OneByOneDistributionComponent] (no NavHost) with a fake `onEventSent`,
 * asserting the event-firing/timing guarantees that used to depend on NavHost's back-stack
 * lifecycle. Renders with an empty experience response — there's no real creative content to
 * click, so response-option/shouldProgress behavior and per-offer visual state are covered instead
 * by [OfferScopedViewModelStoreOwnerTest] (ViewModelStore identity) and the Roborazzi snapshot
 * tests, which do use real creative fixtures.
 *
 * State changes are made via [composeTestRule]'s `runOnIdle`, not a bare assignment: with
 * `mainClock.autoAdvance = false`, a write from the raw test thread is not reliably observed by
 * the composition before the next manual clock advance.
 */
@RunWith(AndroidJUnit4::class)
class OneByOneDistributionComponentTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun offerState(current: Int, target: Int = current, last: Int = 3) = OfferUiState(
        currentOfferIndex = current,
        lastOfferIndex = last,
        viewableItems = 1,
        targetOfferIndex = target,
        creativeCopy = persistentMapOf(),
        breakpoints = persistentMapOf("default" to 0),
        customState = persistentMapOf(),
    )

    private fun layoutComponent() = LayoutComponent(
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

    private fun setContent(state: () -> OfferUiState, onEventSent: (LayoutContract.LayoutEvent) -> Unit) {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent()) {
                OneByOneDistributionComponent(LayoutUiModelFactory(), ModifierFactory()).Render(
                    model = LayoutSchemaUiModel.OneByOneDistributionUiModel(
                        ownModifiers = null,
                        containerProperties = null,
                        conditionalTransitionModifiers = null,
                        transition = TransitionUiModel.FadeInOutTransition(duration = 200),
                    ),
                    modifier = Modifier,
                    isPressed = false,
                    offerState = state(),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = onEventSent,
                )
            }
        }
    }

    @Test
    fun `FirstOfferLoaded fires exactly once regardless of subsequent offer changes`() {
        val events = mutableListOf<LayoutContract.LayoutEvent>()
        var state by mutableStateOf(offerState(current = 0))
        composeTestRule.mainClock.autoAdvance = false
        setContent({ state }, { events.add(it) })
        composeTestRule.mainClock.advanceTimeBy(1_000)

        composeTestRule.runOnIdle { state = state.copy(currentOfferIndex = 1, targetOfferIndex = 1) }
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(1_000)
        composeTestRule.runOnIdle { state = state.copy(currentOfferIndex = 2, targetOfferIndex = 2) }
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(1_000)

        assertEquals(1, events.count { it == LayoutContract.LayoutEvent.FirstOfferLoaded })
    }

    @Test
    fun `advancing the offer fires SetCurrentOffer exactly once, only after the fade completes`() {
        val events = mutableListOf<LayoutContract.LayoutEvent>()
        var state by mutableStateOf(offerState(current = 0))
        composeTestRule.mainClock.autoAdvance = false
        setContent({ state }, { events.add(it) })
        composeTestRule.mainClock.advanceTimeBy(1_000)

        composeTestRule.runOnIdle { state = state.copy(targetOfferIndex = 1) }
        composeTestRule.waitForIdle()

        assertTrue(
            "SetCurrentOffer must not fire before the fade-out animation completes",
            events.none { it is LayoutContract.LayoutEvent.SetCurrentOffer },
        )

        composeTestRule.mainClock.advanceTimeBy(1_000)

        assertEquals(1, events.count { it is LayoutContract.LayoutEvent.SetCurrentOffer })
        assertEquals(
            1,
            (events.first { it is LayoutContract.LayoutEvent.SetCurrentOffer } as LayoutContract.LayoutEvent.SetCurrentOffer)
                .currentOffer,
        )
    }

    @Test
    fun `a there-and-back-again offer sequence fires SetCurrentOffer once per transition, no duplicates or skips`() {
        val events = mutableListOf<LayoutContract.LayoutEvent>()
        var state by mutableStateOf(offerState(current = 0))
        composeTestRule.mainClock.autoAdvance = false
        setContent({ state }, { events.add(it) })
        composeTestRule.mainClock.advanceTimeBy(1_000)

        // 0 -> 1
        composeTestRule.runOnIdle { state = state.copy(targetOfferIndex = 1) }
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(1_000)
        composeTestRule.runOnIdle { state = state.copy(currentOfferIndex = 1) }
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(1_000)

        // 1 -> 0
        composeTestRule.runOnIdle { state = state.copy(targetOfferIndex = 0) }
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(1_000)
        composeTestRule.runOnIdle { state = state.copy(currentOfferIndex = 0) }
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(1_000)

        val setCurrentOffers = events.filterIsInstance<LayoutContract.LayoutEvent.SetCurrentOffer>()
        assertEquals(listOf(1, 0), setCurrentOffers.map { it.currentOffer })
    }

    @Test
    fun `the offer position announcement does not wrap the offer content`() {
        val dispatcher = UnconfinedTestDispatcher()
        composeTestRule.setContent {
            RoktLayout(
                experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory(
                    "Snapshot",
                    "EmbeddedStretchSiblingAboveOneByOne.json",
                ),
                location = "Location1",
                roktUxConfig = RoktUxConfig.builder().build(),
                mainDispatcher = dispatcher,
                ioDispatcher = dispatcher,
            )
        }

        composeTestRule.onNode(hasContentDescription("Offer 1 of 2")).assertExists()
        composeTestRule.onNodeWithText("Offer without a carousel")
            .assert(!hasAnyAncestor(hasContentDescription("Offer 1 of 2")))
    }

    @Test
    fun `the offer position announcement is a focus target that wraps no content`() {
        setContent({ offerState(current = 0) }, onEventSent = {})
        composeTestRule.waitForIdle()

        composeTestRule.onNode(hasContentDescription("Offer 1 of 4"))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus))
            .onChildren()
            .assertCountEquals(0)
    }

    @Test
    fun `the offer position announcement sits above the offer content, so it is read first`() {
        val dispatcher = UnconfinedTestDispatcher()
        composeTestRule.setContent {
            RoktLayout(
                experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory(
                    "Snapshot",
                    "EmbeddedStretchSiblingAboveOneByOne.json",
                ),
                location = "Location1",
                roktUxConfig = RoktUxConfig.builder().build(),
                mainDispatcher = dispatcher,
                ioDispatcher = dispatcher,
            )
        }

        val announcement = composeTestRule.onNode(hasContentDescription("Offer 1 of 2")).getUnclippedBoundsInRoot()
        val offerText = composeTestRule.onNodeWithText("Offer without a carousel").getUnclippedBoundsInRoot()
        assertTrue("announcement must end above the offer content", announcement.bottom <= offerText.top)
    }

    @Test
    fun `the offer position announcement announces replacing offers only, as a polite live region`() {
        var state by mutableStateOf(offerState(current = 0))
        composeTestRule.mainClock.autoAdvance = false
        setContent({ state }, onEventSent = {})
        composeTestRule.mainClock.advanceTimeBy(1_000)

        // Screen readers start on the first offer's label anyway, so announcing it too would read it twice.
        composeTestRule.onNode(hasContentDescription("Offer 1 of 4"))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))

        composeTestRule.runOnIdle { state = state.copy(targetOfferIndex = 1) }
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(1_000)
        composeTestRule.runOnIdle { state = state.copy(currentOfferIndex = 1) }
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(1_000)

        // Replacing an offer with no text announces via the live region and falls back to focusing the position label.
        composeTestRule.onNode(hasContentDescription("Offer 2 of 4"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assertIsFocused()
    }

    @Test
    fun `declining an offer moves focus to the next offer's title, which reads as usual`() {
        val dispatcher = UnconfinedTestDispatcher()
        composeTestRule.setContent {
            RoktLayout(
                experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory(
                    "OneByOneDistributionComponent",
                    "Decline_moves_focus_to_next_offer.json",
                ),
                location = "Location1",
                roktUxConfig = RoktUxConfig.builder().build(),
                mainDispatcher = dispatcher,
                ioDispatcher = dispatcher,
            )
        }
        composeTestRule.waitForIdle()
        val decline = hasClickAction() and hasText("No Thanks")
        val noState = SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription)

        // The next offer has a rich text title.
        composeTestRule.onNode(decline).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNode(hasContentDescription("Offer 2 of 3")).assertExists()
        composeTestRule.onNodeWithText("Second offer title").assertIsFocused().assert(noState)

        // The offer after it has a plain text title.
        composeTestRule.onNode(decline).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNode(hasContentDescription("Offer 3 of 3")).assertExists()
        composeTestRule.onNodeWithText("Third offer title").assertIsFocused().assert(noState)
    }

    @Test
    fun `after a decline focus goes to the topmost text, skipping an image above it but not a short text`() {
        val dispatcher = UnconfinedTestDispatcher()
        composeTestRule.setContent {
            RoktLayout(
                experienceResponse = TestJsonLoader.loadJsonFromAssetsDirectory(
                    "OneByOneDistributionComponent",
                    "Decline_focus_with_content_above_title.json",
                ),
                location = "Location1",
                roktUxConfig = RoktUxConfig.builder().build(),
                mainDispatcher = dispatcher,
                ioDispatcher = dispatcher,
            )
        }
        composeTestRule.waitForIdle()
        val decline = hasClickAction() and hasText("No Thanks")
        val notFocused = SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused)

        // Only text is a candidate, so an image with real alt text above the title is passed over. It stays one
        // swipe back from the title.
        composeTestRule.onNode(decline).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNode(hasContentDescription("Offer 2 of 3")).assertExists()
        composeTestRule.onNode(hasContentDescription("Acme Stream logo")).assert(notFocused)
        composeTestRule.onNodeWithText("Second offer title").assertIsFocused()

        // A short text above the title, such as a brand line, is the topmost text, so it takes focus instead.
        composeTestRule.onNode(decline).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNode(hasContentDescription("Offer 3 of 3")).assertExists()
        composeTestRule.onNodeWithText("Acme Stream").assertIsFocused()
        composeTestRule.onNodeWithText("Third offer title").assert(notFocused)
    }
}
