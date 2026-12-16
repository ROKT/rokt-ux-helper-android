package com.rokt.roktux.component

import android.graphics.Color
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ColorImage
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.test.FakeImageLoaderEngine
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel.CatalogImageGalleryUiModel
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel.ImageUiModel
import com.rokt.modelmapper.utils.ROKT_ICONS_FONT_FAMILY
import com.rokt.roktux.di.layout.LayoutComponent
import com.rokt.roktux.di.layout.LocalFontFamilyProvider
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.event.RoktUserInteractionAction
import com.rokt.roktux.viewmodel.layout.LayoutContract.LayoutEvent
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.Dispatchers
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoilApi::class)
class CatalogImageGallerySharedSelectionTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private var darkMode by mutableStateOf(false)
    private val events = mutableListOf<LayoutEvent>()

    @Test
    fun emptySiblingDoesNotOverwriteSelectionOnMount() {
        renderGalleries(
            initialSelection = 2,
            gallery("empty", pages = 0),
            gallery("full", pages = 3),
        )

        composeTestRule.onNodeWithTag("empty").assertDoesNotExist()
        assertPageDisplayed("full", 2)
        composeTestRule.runOnIdle { assertThat(selectionWrites()).isEmpty() }
    }

    @Test
    fun shorterSiblingFallsBackLocallyAndThemeHiddenSiblingDoesNotResetSelection() {
        renderGalleries(
            initialSelection = 2,
            gallery("short", pages = 1, darkPages = 0),
            gallery("full", pages = 3),
        )

        assertPageDisplayed("short", 1)
        assertPageDisplayed("full", 2)
        composeTestRule.runOnIdle { assertThat(selectionWrites()).isEmpty() }

        composeTestRule.onNode(
            hasContentDescription("Next image") and hasAnyAncestor(hasTestTag("full")),
            useUnmergedTree = true,
        ).performClick()
        assertPageDisplayed("full", 3)
        assertPageDisplayed("short", 1)
        composeTestRule.runOnIdle { darkMode = true }

        composeTestRule.onNodeWithTag("short").assertDoesNotExist()
        assertPageDisplayed("full", 3)
        composeTestRule.runOnIdle { assertThat(selectionWrites()).containsExactly(3) }

        composeTestRule.onNodeWithContentDescription("full 3", useUnmergedTree = true)
            .performTouchInput { swipeRight(durationMillis = 400) }
        assertPageDisplayed("full", 2)
        composeTestRule.runOnIdle {
            assertThat(selectionWrites()).containsExactly(3, 2)
            assertThat(events.filterIsInstance<LayoutEvent.UserInteractionSelected>().map { it.action })
                .containsExactly(
                    RoktUserInteractionAction.MainImageScrollIconRightClick,
                    RoktUserInteractionAction.MainImageSwipeRight,
                )
            darkMode = false
        }

        assertPageDisplayed("short", 1)
        assertPageDisplayed("full", 2)
        composeTestRule.runOnIdle { assertThat(selectionWrites()).containsExactly(3, 2) }
    }

    @Test
    fun standaloneGalleryStillReportsEmptyAndReinitializesWhenVisible() {
        renderGalleries(initialSelection = 2, gallery("standalone", pages = 2, darkPages = 0))

        assertPageDisplayed("standalone", 2)
        composeTestRule.runOnIdle { darkMode = true }
        composeTestRule.onNodeWithTag("standalone").assertDoesNotExist()
        composeTestRule.runOnIdle {
            assertThat(selectionWrites()).containsExactly(-1)
            darkMode = false
        }

        assertPageDisplayed("standalone", 1)
        composeTestRule.runOnIdle { assertThat(selectionWrites()).containsExactly(-1, 1) }
    }

    @Test
    fun standaloneGalleryClampsSelectionWhenThemeLeavesFewerPages() {
        renderGalleries(initialSelection = 3, gallery("standalone", pages = 3, darkPages = 1))

        assertPageDisplayed("standalone", 3)
        composeTestRule.runOnIdle { darkMode = true }
        assertPageDisplayed("standalone", 1)
        composeTestRule.runOnIdle {
            assertThat(selectionWrites()).containsExactly(1)
            darkMode = false
        }

        assertPageDisplayed("standalone", 1)
        composeTestRule.runOnIdle { assertThat(selectionWrites()).containsExactly(1) }
    }

    private fun assertPageDisplayed(gallery: String, page: Int) {
        composeTestRule.onNodeWithContentDescription("$gallery $page", useUnmergedTree = true).assertIsDisplayed()
    }

    private fun selectionWrites(): List<Int> = events.filterIsInstance<LayoutEvent.SetCustomState>()
        .filter { it.key == SelectionKey }
        .map { it.value }

    private fun renderGalleries(initialSelection: Int, vararg galleries: CatalogImageGalleryUiModel) {
        val fakeImages = FakeImageLoaderEngine.Builder()
            .default(ColorImage(Color.RED, width = 180, height = 100))
            .build()
        val loader = ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components { add(fakeImages) }
            .build()
        val layout = LayoutComponent(
            experienceResponse = "",
            parsedExperienceResponse = null,
            location = "",
            startTimeStamp = 0,
            onUxEvent = {},
            onPlatformEvent = {},
            onViewStateChange = {},
            imageLoader = loader,
            handleUrlByApp = true,
            currentOffer = 0,
            customStates = emptyMap(),
            offerCustomStates = emptyMap(),
            domainStates = emptyMap(),
            edgeToEdgeDisplay = false,
            mainDispatcher = Dispatchers.Main,
            ioDispatcher = Dispatchers.IO,
        )
        val factory = LayoutUiModelFactory()
        composeTestRule.setContent {
            var customState by remember { mutableStateOf(persistentMapOf(SelectionKey to initialSelection)) }
            val offerState = OfferUiState(
                currentOfferIndex = 0,
                lastOfferIndex = 0,
                viewableItems = 1,
                creativeCopy = persistentMapOf(),
                breakpoints = persistentMapOf(),
                customState = customState,
            )
            CompositionLocalProvider(
                LocalCatalogGallerySelectionScope provides remember { CatalogGallerySelectionScope() },
                LocalLayoutComponent provides layout,
                LocalFontFamilyProvider provides persistentMapOf(ROKT_ICONS_FONT_FAMILY to FontFamily.Default),
            ) {
                Column {
                    for (gallery in galleries) {
                        factory.CreateComposable(
                            model = gallery,
                            modifier = Modifier.size(180.dp, 100.dp).testTag(gallery.a11yLabel.orEmpty()),
                            isPressed = false,
                            offerState = offerState,
                            isDarkModeEnabled = darkMode,
                            breakpointIndex = 0,
                        ) { event ->
                            events.add(event)
                            if (event is LayoutEvent.SetCustomState) {
                                customState = customState.put(event.key, event.value)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun gallery(label: String, pages: Int, darkPages: Int = pages) = CatalogImageGalleryUiModel(
        ownModifiers = null,
        containerProperties = null,
        conditionalTransitionModifiers = null,
        images = (1..pages).associateWith { page ->
            ImageUiModel(
                ownModifiers = null,
                containerProperties = null,
                conditionalTransitionModifiers = null,
                lightUrl = "file:///android_asset/$label-$page.png",
                darkUrl = if (page <= darkPages) "file:///android_asset/$label-$page-dark.png" else "",
                title = null,
                scaleType = ContentScale.FillBounds,
                alt = "$label $page",
            )
        }.toImmutableMap(),
        showIndicators = false,
        indicatorStyle = null,
        activeIndicator = null,
        seenIndicator = null,
        progressIndicatorContainer = null,
        controlButton = null,
        customStateKey = SelectionKey,
        backwardIcon = "‹",
        forwardIcon = "›",
        a11yLabel = label,
    )

    private companion object {
        const val SelectionKey = "imageCarouselPosition"
    }
}
