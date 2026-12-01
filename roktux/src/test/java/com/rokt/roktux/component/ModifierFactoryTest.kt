package com.rokt.roktux.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rokt.modelmapper.uimodel.HeightUiModel
import com.rokt.modelmapper.uimodel.ModifierProperties
import com.rokt.modelmapper.uimodel.StateBlock
import com.rokt.modelmapper.uimodel.WidthUiModel
import com.rokt.roktux.di.layout.LayoutComponent
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.imagehandler.NetworkStrategy
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "mdpi")
class ModifierFactoryTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `oversized fixed width and height are clamped during layout`() {
        val (oversized) = measure(
            ModifierProperties(width = WidthUiModel.Fixed(6_000f), height = HeightUiModel.Fixed(6_000f)),
        )

        assertEquals(IntSize(5_000, 5_000), oversized.size)
    }

    @Test
    fun `non-finite fixed dimensions leave content size unchanged`() {
        val (absent, nonFinite) = measure(
            ModifierProperties(),
            ModifierProperties(
                width = WidthUiModel.Fixed(Float.NaN),
                height = HeightUiModel.Fixed(Float.POSITIVE_INFINITY),
            ),
        )

        assertEquals(IntSize(40, 30), absent.size)
        assertEquals(absent.size, nonFinite.size)
        // Compose can treat a non-finite Dp as unspecified or unbounded on its own. Also verify the
        // factory omits the size modifiers, so handing these values to Compose cannot pass the test.
        assertEquals(absent.modifierCount, nonFinite.modifierCount)
    }

    private fun measure(vararg properties: ModifierProperties): List<Measurement> {
        val layoutComponent = LayoutComponent(
            experienceResponse = "",
            parsedExperienceResponse = null,
            location = "",
            startTimeStamp = 0L,
            onUxEvent = {},
            onPlatformEvent = {},
            onViewStateChange = {},
            imageLoader = NetworkStrategy().getImageLoader(InstrumentationRegistry.getInstrumentation().targetContext),
            handleUrlByApp = true,
            currentOffer = 0,
            customStates = emptyMap(),
            offerCustomStates = emptyMap(),
            domainStates = emptyMap(),
            edgeToEdgeDisplay = false,
            mainDispatcher = Dispatchers.Main,
            ioDispatcher = Dispatchers.IO,
        )
        val factory = ModifierFactory()
        val offerState = OfferUiState(
            currentOfferIndex = 0,
            lastOfferIndex = 0,
            viewableItems = 1,
            creativeCopy = persistentMapOf(),
            breakpoints = persistentMapOf("default" to 0),
            customState = persistentMapOf(),
        )
        var measurements = emptyList<Measurement>()
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                val modifiers = properties.map {
                    factory.createModifier(
                        modifierPropertiesList = persistentListOf(StateBlock(default = it)),
                        conditionalTransitionModifier = null,
                        breakpointIndex = 0,
                        isPressed = false,
                        isDarkModeEnabled = false,
                        offerState = offerState,
                    )
                }
                Layout(content = { modifiers.forEach { Box(it.size(40.dp, 30.dp)) } }) { measurables, constraints ->
                    measurements = measurables.zip(modifiers).map { (measurable, modifier) ->
                        // A screen-sized parent would hide the clamp. Measure without parent bounds;
                        // the children need not be drawn to check their measured sizes.
                        val placeable = measurable.measure(Constraints())
                        Measurement(
                            size = IntSize(placeable.width, placeable.height),
                            modifierCount = modifier.foldIn(0) { count, _ -> count + 1 },
                        )
                    }
                    layout(constraints.minWidth, constraints.minHeight) {}
                }
            }
        }
        return composeTestRule.runOnIdle { measurements }
    }

    private data class Measurement(val size: IntSize, val modifierCount: Int)
}
