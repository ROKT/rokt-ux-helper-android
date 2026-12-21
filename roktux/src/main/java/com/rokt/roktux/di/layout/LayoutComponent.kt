package com.rokt.roktux.di.layout

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.text.font.FontFamily
import coil3.ImageLoader
import com.rokt.core.di.Component
import com.rokt.modelmapper.model.txn.SelectResponse
import com.rokt.roktux.RoktViewState
import com.rokt.roktux.component.BackgroundImageMemory
import com.rokt.roktux.component.BlurLayerBudget
import com.rokt.roktux.component.PreRenderMeasureImageBudget
import com.rokt.roktux.event.RoktPlatformEvent
import com.rokt.roktux.event.RoktUxEvent
import com.rokt.roktux.imagehandler.DecodedImageBudget
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.coroutines.CoroutineDispatcher

internal class LayoutComponent(
    experienceResponse: String?,
    parsedExperienceResponse: SelectResponse?,
    location: String,
    startTimeStamp: Long,
    onUxEvent: (event: RoktUxEvent) -> Unit,
    onPlatformEvent: (platformEvents: List<RoktPlatformEvent>) -> Unit,
    onViewStateChange: (state: RoktViewState) -> Unit,
    imageLoader: ImageLoader,
    handleUrlByApp: Boolean,
    currentOffer: Int,
    customStates: Map<String, Int>,
    offerCustomStates: Map<String, Map<String, Int>>,
    domainStates: Map<String, Int>,
    edgeToEdgeDisplay: Boolean,
    completedDevicePayCartItemIds: Set<String> = emptySet(),
    mainDispatcher: CoroutineDispatcher,
    ioDispatcher: CoroutineDispatcher,
    decodedImageBudget: DecodedImageBudget = DecodedImageBudget(DecodedImageBudget.DEFAULT_MAX_BYTES),
    val backgroundImageMemory: BackgroundImageMemory = BackgroundImageMemory(),
    val preRenderMeasureImageBudget: PreRenderMeasureImageBudget = PreRenderMeasureImageBudget(),
    val blurLayerBudget: BlurLayerBudget = BlurLayerBudget(),
) : Component(
    listOf(
        LayoutModule(
            experienceResponse,
            parsedExperienceResponse,
            location,
            startTimeStamp,
            onUxEvent,
            onPlatformEvent,
            onViewStateChange,
            imageLoader,
            handleUrlByApp,
            currentOffer,
            customStates,
            offerCustomStates,
            domainStates,
            edgeToEdgeDisplay,
            completedDevicePayCartItemIds,
            mainDispatcher,
            ioDispatcher,
            decodedImageBudget,
        ),
    ),
)

internal val LocalLayoutComponent = compositionLocalOf<LayoutComponent> { error("No app provider found!") }
internal val LocalFontFamilyProvider =
    compositionLocalOf<ImmutableMap<String, FontFamily>> { error("No FontFamily found!") }
