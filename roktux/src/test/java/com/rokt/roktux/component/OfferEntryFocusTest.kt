package com.rokt.roktux.component

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rokt.modelmapper.data.BindData
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.uimodel.OpenLinks
import com.rokt.roktux.component.button.LocalIsButtonContent
import com.rokt.roktux.di.layout.LayoutComponent
import com.rokt.roktux.di.layout.LocalFontFamilyProvider
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.imagehandler.NetworkStrategy
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class OfferEntryFocusTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    // The text reads as it always does: the position is announced by the distribution's position label.
    private val hasNoState = SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription)
    private val notFocused = SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused)

    /** Provides [entry] and runs its selection, as the one-by-one distribution does after an offer change. */
    @Composable
    private fun OfferWithEntry(entry: OfferEntryFocus?, content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalOfferEntryFocus provides entry) {
            LaunchedEffect(entry) { entry?.select(waitForTextMs = 100L) }
            content()
        }
    }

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

    private fun setOffer(entry: OfferEntryFocus?) {
        composeTestRule.setContent {
            OfferWithEntry(entry) {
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
    fun `the first text outside a button takes focus and reads as usual`() {
        setOffer(OfferEntryFocus())
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Offer title").assertIsFocused().assert(hasNoState)
        composeTestRule.onNodeWithText("Offer body").assert(notFocused).assert(hasNoState)
        composeTestRule.onNodeWithText("Button label").assert(hasNoState)
    }

    @Test
    fun `focus waits until screen readers can have seen the new text`() {
        val accessibilityManager =
            RuntimeEnvironment.getApplication().getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val shadowAccessibilityManager = Shadows.shadowOf(accessibilityManager)
        shadowAccessibilityManager.setEnabled(true)
        shadowAccessibilityManager.setTouchExplorationEnabled(true)
        shadowAccessibilityManager.setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
        val dispatchedEventTypes = mutableListOf<Int>()

        try {
            composeTestRule.mainClock.autoAdvance = false
            composeTestRule.setContent {
                val view = LocalView.current
                DisposableEffect(view) {
                    val parent = view.parent as? View
                    parent?.accessibilityDelegate = object : View.AccessibilityDelegate() {
                        override fun onRequestSendAccessibilityEvent(
                            host: ViewGroup,
                            child: View,
                            event: AccessibilityEvent,
                        ): Boolean {
                            if (child === view) {
                                dispatchedEventTypes += event.eventType
                            }
                            return super.onRequestSendAccessibilityEvent(host, child, event)
                        }
                    }
                    onDispose { parent?.accessibilityDelegate = null }
                }
                OfferWithEntry(OfferEntryFocus()) {
                    Column {
                        CompositionLocalProvider(LocalIsButtonContent provides true) {
                            Text("Button label", Modifier.then(offerEntryFocusModifier()))
                        }
                        Text("Offer title", Modifier.then(offerEntryFocusModifier()))
                        Text("Offer body", Modifier.then(offerEntryFocusModifier()))
                    }
                }
            }

            // Compose refreshes what screen readers know about the layout every 100 ms, and only announces a focus
            // change on a node that was there at the previous refresh. Taking focus sooner would move focus silently.
            composeTestRule.mainClock.advanceTimeBy(150)
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(150, TimeUnit.MILLISECONDS)
            composeTestRule.onNodeWithText("Offer title").assert(notFocused)
            dispatchedEventTypes.clear()

            composeTestRule.mainClock.advanceTimeBy(150)
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(150, TimeUnit.MILLISECONDS)
            composeTestRule.onNodeWithText("Offer title").assertIsFocused()
            assertTrue(
                "Expected Android to dispatch TYPE_VIEW_FOCUSED for screen readers, saw $dispatchedEventTypes",
                AccessibilityEvent.TYPE_VIEW_FOCUSED in dispatchedEventTypes,
            )
        } finally {
            shadowAccessibilityManager.setEnabledAccessibilityServiceList(emptyList())
            shadowAccessibilityManager.setTouchExplorationEnabled(false)
            shadowAccessibilityManager.setEnabled(false)
        }
    }

    @Test
    fun `a title inside a merged group focuses the whole group, which stays one node`() {
        composeTestRule.setContent {
            OfferWithEntry(OfferEntryFocus()) {
                Column {
                    // An accessibility group, as AccessibilityGrouped renders it: one node for its children.
                    Column(Modifier.semantics(mergeDescendants = true) {}) {
                        Text("Brand logo")
                        Text("Offer title", Modifier.then(offerEntryFocusModifier()))
                        Text("Terms apply")
                    }
                    Text("Offer body", Modifier.then(offerEntryFocusModifier()))
                }
            }
        }
        composeTestRule.waitForIdle()

        val group = hasText("Brand logo") and hasText("Offer title") and hasText("Terms apply")
        composeTestRule.onNode(group).assertIsFocused()
        // The focus request on the title does not split it out of the group.
        composeTestRule.onAllNodesWithText("Offer title").assertCountEquals(1)
        composeTestRule.onNodeWithText("Offer body").assert(notFocused)
    }

    @Test
    fun `without an offer change no text takes focus`() {
        setOffer(entry = null)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Offer title").assert(notFocused).assert(hasNoState)
    }

    @Test
    fun `a title that composes late still takes focus over a text below it`() {
        composeTestRule.setContent {
            OfferWithEntry(OfferEntryFocus()) {
                Column {
                    // Like a condition with a transition: the title joins the composition a frame after the body.
                    var showTitle by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { showTitle = true }
                    if (showTitle) Text("Offer title", Modifier.then(offerEntryFocusModifier()))
                    Text("Offer body", Modifier.then(offerEntryFocusModifier()))
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Offer title").assertIsFocused().assert(hasNoState)
        composeTestRule.onNodeWithText("Offer body").assert(notFocused).assert(hasNoState)
    }

    @Test
    fun `a text that leaves during the wait does not stall the selection`() {
        var fallbacks = 0
        composeTestRule.setContent {
            OfferWithEntry(OfferEntryFocus(onNoText = { fallbacks++ })) {
                Column {
                    // The first text to register leaves a frame later, before the choice is made.
                    var showFirst by remember { mutableStateOf(true) }
                    LaunchedEffect(Unit) {
                        withFrameNanos { }
                        showFirst = false
                    }
                    if (showFirst) Text("Leaving text", Modifier.then(offerEntryFocusModifier()))
                    Text("Offer body", Modifier.then(offerEntryFocusModifier()))
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Leaving text").assertDoesNotExist()
        composeTestRule.onNodeWithText("Offer body").assertIsFocused()
        assertEquals(0, fallbacks)
    }

    @Test
    fun `the topmost placed candidate is chosen once`() {
        val entry = OfferEntryFocus()
        val lower = OfferEntryFocus.Candidate().apply {
            top = 40f
            left = 0f
        }
        val upper = OfferEntryFocus.Candidate().apply {
            top = 10f
            left = 0f
        }
        val unplaced = OfferEntryFocus.Candidate()
        listOf(lower, unplaced, upper).forEach(entry::register)
        assertNull(entry.target)

        assertSame(upper, entry.choose())
        entry.register(
            OfferEntryFocus.Candidate().apply {
                top = 0f
                left = 0f
            },
        )
        assertSame(upper, entry.choose())
        assertSame(upper, entry.target)
    }

    @Test
    fun `with no text to choose the entry falls back once and closes`() {
        var fallbacks = 0
        val entry = OfferEntryFocus(onNoText = { fallbacks++ })

        assertNull(entry.choose())
        assertEquals(1, fallbacks)

        // Text that turns up after the fallback is never chosen.
        entry.register(
            OfferEntryFocus.Candidate().apply {
                top = 0f
                left = 0f
            },
        )
        assertNull(entry.choose())
        assertEquals(1, fallbacks)
    }

    @Test
    fun `an offer with no text falls back, and text that appears later takes no focus`() {
        var fallbacks = 0
        var showText by mutableStateOf(false)
        composeTestRule.setContent {
            OfferWithEntry(OfferEntryFocus(onNoText = { fallbacks++ })) {
                Column {
                    Text("Offer body")
                    if (showText) Text("Offer title", Modifier.then(offerEntryFocusModifier()))
                }
            }
        }
        composeTestRule.mainClock.advanceTimeBy(1_000)
        composeTestRule.waitForIdle()
        assertEquals(1, fallbacks)

        showText = true
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Offer title").assert(notFocused)
        assertEquals(1, fallbacks)
    }

    @Test
    fun `a second offer change during the wait cancels the first offer's selection`() {
        var fallbacks = 0
        val selector = OfferEntrySelector()
        var offer by mutableStateOf(1)
        var entry by mutableStateOf<OfferEntryFocus?>(null)
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            val scope = rememberCoroutineScope()
            // As the distribution does: each offer change makes a new entry and starts its selection.
            LaunchedEffect(offer) {
                val next = OfferEntryFocus(onNoText = { fallbacks++ })
                entry = next
                selector.start(scope, next, waitForTextMs = 100L)
            }
            key(offer) {
                CompositionLocalProvider(LocalOfferEntryFocus provides entry) {
                    Text("Offer $offer title", Modifier.then(offerEntryFocusModifier()))
                }
            }
        }
        // The first offer's title registers, and its selection is still waiting out its frames.
        repeat(2) { composeTestRule.mainClock.advanceTimeByFrame() }

        // The user responds again before that selection finishes, so the first offer and its title leave.
        offer = 2
        composeTestRule.mainClock.autoAdvance = true
        composeTestRule.waitForIdle()

        assertEquals(0, fallbacks)
        composeTestRule.onNodeWithText("Offer 2 title").assertIsFocused()
    }

    @Test
    fun `when the chosen title leaves right after selection, the next candidate takes focus`() {
        var fallbacks = 0
        val entry = OfferEntryFocus(onNoText = { fallbacks++ })
        var showTitle by mutableStateOf(true)
        composeTestRule.setContent {
            OfferWithEntry(entry) {
                if (entry.target != null && showTitle) {
                    // Simulate a conditional title disappearing during the frame between choose() and requestFocus().
                    showTitle = false
                }
                Column {
                    if (showTitle) Text("Conditional title", Modifier.then(offerEntryFocusModifier()))
                    Text("Fallback body", Modifier.then(offerEntryFocusModifier()))
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Conditional title").assertDoesNotExist()
        composeTestRule.onNodeWithText("Fallback body").assertIsFocused()
        assertEquals(0, fallbacks)
    }

    @Test
    fun `when the only chosen title leaves right after selection, onNoText fallback runs`() {
        var fallbacks = 0
        val entry = OfferEntryFocus(onNoText = { fallbacks++ })
        var showTitle by mutableStateOf(true)
        composeTestRule.setContent {
            OfferWithEntry(entry) {
                if (entry.target != null && showTitle) {
                    showTitle = false
                }
                Column {
                    if (showTitle) Text("Only title", Modifier.then(offerEntryFocusModifier()))
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Only title").assertDoesNotExist()
        assertEquals(1, fallbacks)
    }

    @Test
    fun `in an RTL row with equal top, the rightmost reading-start text takes focus`() {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                OfferWithEntry(OfferEntryFocus(isRtl = true)) {
                    Row {
                        Text("Start text", Modifier.then(offerEntryFocusModifier()))
                        Text("End text", Modifier.then(offerEntryFocusModifier()))
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Start text").assertIsFocused()
        composeTestRule.onNodeWithText("End text").assert(notFocused)
    }

    @Test
    fun `blank HTML rich text does not report readable content or steal entry focus`() {
        val groupContent = AccessibilityGroupContent()
        val offerState = OfferUiState(
            currentOfferIndex = 0,
            lastOfferIndex = 0,
            viewableItems = 1,
            targetOfferIndex = 0,
            creativeCopy = persistentMapOf(),
            breakpoints = persistentMapOf("default" to 0),
            customState = persistentMapOf(),
        )
        val modifierFactory = ModifierFactory()
        val blankHtmlModel = LayoutSchemaUiModel.RichTextUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            conditionalTransitionTextStyling = null,
            textStyles = null,
            linkStyles = null,
            openLinks = OpenLinks.Passthrough,
            value = BindData.Value("<b></b>"),
        )
        composeTestRule.setContent {
            OfferWithEntry(OfferEntryFocus()) {
                Column {
                    CompositionLocalProvider(
                        LocalAccessibilityGroupContent provides groupContent,
                        LocalFontFamilyProvider provides persistentMapOf(),
                        LocalLayoutComponent provides layoutComponent(),
                    ) {
                        RichTextComponent(modifierFactory).Render(
                            model = blankHtmlModel,
                            modifier = Modifier,
                            isPressed = false,
                            offerState = offerState,
                            isDarkModeEnabled = false,
                            breakpointIndex = 0,
                            onEventSent = {},
                        )
                    }
                    Text("Real title", Modifier.then(offerEntryFocusModifier()))
                }
            }
        }
        composeTestRule.waitForIdle()

        assertFalse(groupContent.hasReadableContent)
        composeTestRule.onNodeWithText("Real title").assertIsFocused()
    }

    @Test
    fun `whitespace-only basic text does not report readable content or steal entry focus`() {
        val groupContent = AccessibilityGroupContent()
        val offerState = OfferUiState(
            currentOfferIndex = 0,
            lastOfferIndex = 0,
            viewableItems = 1,
            targetOfferIndex = 0,
            creativeCopy = persistentMapOf(),
            breakpoints = persistentMapOf("default" to 0),
            customState = persistentMapOf(),
        )
        val modifierFactory = ModifierFactory()
        val blankTextModel = LayoutSchemaUiModel.BasicTextUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            conditionalTransitionTextStyling = null,
            textStyles = null,
            value = BindData.Value("   "),
        )
        composeTestRule.setContent {
            OfferWithEntry(OfferEntryFocus()) {
                Column {
                    CompositionLocalProvider(
                        LocalAccessibilityGroupContent provides groupContent,
                        LocalFontFamilyProvider provides persistentMapOf(),
                        LocalLayoutComponent provides layoutComponent(),
                    ) {
                        BasicTextComponent(modifierFactory).Render(
                            model = blankTextModel,
                            modifier = Modifier,
                            isPressed = false,
                            offerState = offerState,
                            isDarkModeEnabled = false,
                            breakpointIndex = 0,
                            onEventSent = {},
                        )
                    }
                    Text("Real title", Modifier.then(offerEntryFocusModifier()))
                }
            }
        }
        composeTestRule.waitForIdle()

        assertFalse(groupContent.hasReadableContent)
        composeTestRule.onNodeWithText("Real title").assertIsFocused()
    }
}
