package com.rokt.roktux.testutil

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import com.rokt.core.testutils.BaseComponentRule
import com.rokt.core.testutils.annotations.DcuiBreakpoint
import com.rokt.core.testutils.annotations.DcuiNodeComponentState
import com.rokt.core.testutils.annotations.TestPseudoState
import com.rokt.core.testutils.annotations.WindowSize
import com.rokt.modelmapper.data.DataBindingImpl
import com.rokt.modelmapper.mappers.ExperienceModelMapperImpl
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.utils.ROKT_ICONS_FONT_FAMILY
import com.rokt.roktux.R
import com.rokt.roktux.component.LayoutUiModelFactory
import com.rokt.roktux.di.layout.LayoutComponent
import com.rokt.roktux.di.layout.LocalFontFamilyProvider
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.imagehandler.NetworkStrategy
import com.rokt.roktux.utils.getBreakpointIndex
import com.rokt.roktux.viewmodel.base.BaseContract
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.Dispatchers

class DcuiComponentRule(
    val composeTestRule: ComposeContentTestRule,
    private val extraFontMap: ImmutableMap<String, FontFamily> = persistentMapOf(),
    /** Overrides the network image loader, so image assertions don't depend on a real download. */
    private val imageLoaderFactory: (() -> ImageLoader)? = null,
    private val initialCustomState: ImmutableMap<String, Int> = persistentMapOf(),
) : BaseComponentRule(composeTestRule, true) {

    lateinit var uiModel: LayoutSchemaUiModel
    internal lateinit var layoutComponent: LayoutComponent

    internal val capturedEvents = mutableListOf<BaseContract.BaseEvent>()

    override fun initializeResponseToUiModel(response: String, testInInnerLayout: Boolean, isDarkModeEnabled: Boolean) {
        if (testInInnerLayout) {
            uiModel =
                ExperienceModelMapperImpl(response, DataBindingImpl()).transformResponse()
                    .getOrThrow().plugins[0].slots[0].layoutVariant?.layoutVariantSchema!!
        } else {
            uiModel =
                ExperienceModelMapperImpl(response, DataBindingImpl()).transformResponse()
                    .getOrThrow().plugins[0].outerLayoutSchema!!
        }
    }

    override fun loadComponent(
        testTag: String,
        dcuiNodeComponentState: DcuiNodeComponentState?,
        windowSize: WindowSize,
        breakpointIndex: Int,
        pseudoState: TestPseudoState,
        isDarkModeEnabled: Boolean,
    ) {
        val factory = LayoutUiModelFactory()
        val breakpoints = buildBreakpoints(dcuiNodeComponentState?.breakpoints)
        layoutComponent = LayoutComponent(
            experienceResponse = "",
            parsedExperienceResponse = null,
            location = "",
            startTimeStamp = System.currentTimeMillis(),
            onUxEvent = {},
            onPlatformEvent = {},
            onViewStateChange = {},
            imageLoader = imageLoaderFactory?.invoke()
                ?: NetworkStrategy().getImageLoader(InstrumentationRegistry.getInstrumentation().targetContext),
            handleUrlByApp = true,
            currentOffer = 0,
            customStates = mapOf(),
            offerCustomStates = mapOf(),
            domainStates = mapOf(),
            edgeToEdgeDisplay = false,
            mainDispatcher = Dispatchers.Main,
            ioDispatcher = Dispatchers.IO,
        )
        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layoutComponent,
                LocalFontFamilyProvider provides (
                    persistentMapOf(
                        "roboto" to FontFamily.Default,
                        // Mirror what `RoktLayout` provides in production so StaticIcon /
                        // DataIcon components render real glyphs from rokt_icons.otf rather
                        // than falling back to FontFamily.Default (which renders the icon
                        // name as plain text).
                        ROKT_ICONS_FONT_FAMILY to FontFamily(Font(resId = R.font.rokt_icons)),
                    ) + extraFontMap
                    ).toImmutableMap(),
            ) {
                factory.CreateComposable(
                    model = uiModel,
                    modifier = Modifier.testTag(testTag),
                    isPressed = pseudoState.isPressed,
                    offerState = OfferUiState(
                        currentOfferIndex = dcuiNodeComponentState?.currentOffer ?: 0,
                        lastOfferIndex = dcuiNodeComponentState?.totalOffer?.let { it - 1 } ?: 0,
                        viewableItems = dcuiNodeComponentState?.viewableItems?.getOrNull(
                            getBreakpointIndex(
                                windowSize.width,
                                breakpoints,
                            ),
                        ) ?: 1,
                        creativeCopy = dcuiNodeComponentState?.creativeCopy?.associateBy(
                            { it.key },
                            { it.value },
                        )?.toImmutableMap() ?: persistentMapOf(),
                        breakpoints = breakpoints,
                        customState = initialCustomState,
                    ),
                    isDarkModeEnabled = isDarkModeEnabled,
                    breakpointIndex = getBreakpointIndex(windowSize.width, breakpoints),
                ) {
                    capturedEvents.add(it)
                }
            }
        }
    }

    private fun buildBreakpoints(dcuiBreakpoints: Array<DcuiBreakpoint>?): ImmutableMap<String, Int> {
        val breakpoints = mutableMapOf<String, Int>()
        // Add the default breakpoint
        breakpoints["default"] = 0
        // Add the other breakpoints
        dcuiBreakpoints?.associateBy({ it.key }, { it.value })?.let {
            breakpoints.putAll(
                it,
            )
        }
        return breakpoints.toImmutableMap()
    }
}
