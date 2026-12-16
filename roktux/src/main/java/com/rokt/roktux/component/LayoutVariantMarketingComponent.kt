package com.rokt.roktux.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rokt.modelmapper.mappers.MAX_IMAGE_NODES_PER_LAYOUT
import com.rokt.modelmapper.uimodel.HeightUiModel
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.di.variants.marketing.MarketingComponent
import com.rokt.roktux.extensions.transformHeightForAllMatching
import com.rokt.roktux.imagehandler.DecodedImageBudget
import com.rokt.roktux.logging.RoktUXLogger
import com.rokt.roktux.utils.componentVisibilityChange
import com.rokt.roktux.utils.onUserInteractionDetected
import com.rokt.roktux.viewmodel.base.BaseContract
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.OfferUiState
import com.rokt.roktux.viewmodel.variants.MarketingVariantContract
import com.rokt.roktux.viewmodel.variants.MarketingViewModel
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.onEach
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private const val MAX_MARKETING_NESTING_DEPTH = 1
internal val LocalMarketingRenderDepth = compositionLocalOf { 0 }
internal val LocalActiveMarketingOffers = compositionLocalOf { emptySet<Int>() }

@Suppress("ComposeCompositionLocalUsage")
internal val LocalPreRenderMeasure = compositionLocalOf { false }

internal class PreRenderMeasureImageBudget(
    private val limit: Int = MAX_IMAGE_NODES_PER_LAYOUT,
    val decodedImageBudget: DecodedImageBudget = DecodedImageBudget(DecodedImageBudget.DEFAULT_MAX_BYTES),
) {
    private val activeCount = AtomicInteger(0)
    private val omitted = AtomicBoolean(false)

    val hasOmittedImages: Boolean
        get() = omitted.get()

    fun tryAcquire(): Boolean {
        while (true) {
            val current = activeCount.get()
            if (current >= limit) {
                omitted.set(true)
                return false
            }
            if (activeCount.compareAndSet(current, current + 1)) return true
        }
    }

    fun markOmitted() {
        omitted.set(true)
    }

    fun release() {
        while (true) {
            val current = activeCount.get()
            if (current <= 0) return
            if (activeCount.compareAndSet(current, current - 1)) return
        }
    }
}

internal class PreRenderMeasureImagePermit(private val budget: PreRenderMeasureImageBudget) : RememberObserver {
    val allowed: Boolean = budget.tryAcquire()
    private val released = AtomicBoolean(false)

    override fun onRemembered() = Unit

    override fun onForgotten() {
        releaseOnce()
    }

    override fun onAbandoned() {
        releaseOnce()
    }

    private fun releaseOnce() {
        if (allowed && released.compareAndSet(false, true)) {
            budget.release()
        }
    }
}

internal class LayoutVariantMarketingComponent(private val factory: LayoutUiModelFactory) :
    ComposableComponent<LayoutSchemaUiModel.MarketingUiModel> {

    @Composable
    override fun Render(
        model: LayoutSchemaUiModel.MarketingUiModel,
        modifier: Modifier,
        isPressed: Boolean,
        offerState: OfferUiState,
        isDarkModeEnabled: Boolean,
        breakpointIndex: Int,
        onEventSent: (LayoutContract.LayoutEvent) -> Unit,
    ) {
        val renderDepth = LocalMarketingRenderDepth.current
        val activeOffers = LocalActiveMarketingOffers.current
        if (renderDepth >= MAX_MARKETING_NESTING_DEPTH || offerState.currentOfferIndex in activeOffers) {
            RoktUXLogger.warning {
                "Blocked nested LayoutVariantMarketingComponent render at depth=$renderDepth, " +
                    "offerIndex=${offerState.currentOfferIndex}"
            }
            return
        }
        val layoutComponent = LocalLayoutComponent.current
        val component: MarketingComponent = remember {
            MarketingComponent(
                component = layoutComponent,
                currentOffer = offerState.currentOfferIndex,
                customStates = offerState.offerCustomStates[offerState.currentOfferIndex.toString()] ?: emptyMap(),
            )
        }
        val viewModel = viewModel<MarketingViewModel>(
            factory = component[MarketingViewModel.MarketingViewModelFactory::class.java],
            key = offerState.currentOfferIndex.toString(),
        )
        val isPreRenderMeasure = LocalPreRenderMeasure.current || model.preRenderMeasure
        val viewState by viewModel.viewState.collectAsStateWithLifecycle()
        when (val state = viewState) {
            BaseContract.BaseViewState.Empty -> {
            }

            is BaseContract.BaseViewState.Error -> {
            }

            is BaseContract.BaseViewState.Success -> {
                BoundedScrollColumn(
                    arrangement = Arrangement.Top,
                    alignment = Alignment.Start,
                    modifier = modifier.semantics {
                        isTraversalGroup = true
                    },
                ) {
                    // At this point we will know the distribution type and if it is a pre-render measure
                    // If so remove fit height from all children that have MatchParent height
                    val updatedState = if (model.preRenderMeasure &&
                        state.value.uiModel.ownModifiers?.any {
                            it.default.height == HeightUiModel.MatchParent
                        } == true
                    ) {
                        state.value.copy(
                            uiModel = state.value.uiModel.transformHeightForAllMatching(
                                condition = { stateBlock -> stateBlock.default.height == HeightUiModel.MatchParent },
                                newHeight = HeightUiModel.WrapContent,
                            ),
                        )
                    } else {
                        state.value
                    }

                    val selectionScope = remember(viewModel) { CatalogGallerySelectionScope() }
                    val contentModifier = if (isPreRenderMeasure) {
                        Modifier
                    } else {
                        Modifier.componentVisibilityChange(
                            { viewId, visibilityInfo ->
                                viewModel.setEvent(
                                    LayoutContract.LayoutEvent.OfferVisibilityChanged(
                                        viewId,
                                        visibilityInfo.visible &&
                                            !visibilityInfo.obscured &&
                                            !visibilityInfo.incorrectlySized,
                                    ),
                                )
                            },
                            viewModel.currentOffer,
                        ).onUserInteractionDetected {
                            viewModel.setEvent(LayoutContract.LayoutEvent.UserInteracted)
                        }
                    }

                    CompositionLocalProvider(
                        LocalMarketingRenderDepth provides renderDepth + 1,
                        LocalActiveMarketingOffers provides activeOffers + offerState.currentOfferIndex,
                        LocalPreRenderMeasure provides isPreRenderMeasure,
                        LocalCatalogGallerySelectionScope provides selectionScope,
                    ) {
                        factory.CreateComposable(
                            model = updatedState.uiModel,
                            modifier = contentModifier,
                            isPressed = isPressed,
                            offerState = offerState.copy(
                                creativeCopy = state.value.creativeCopy,
                                customState = (offerState.customState + state.value.customState).toImmutableMap(),
                            ),
                            isDarkModeEnabled = isDarkModeEnabled,
                            breakpointIndex = breakpointIndex,
                        ) { event ->
                            if (!isPreRenderMeasure) {
                                viewModel.setEvent(event)
                            }
                        }
                    }
                }
            }
        }

        if (!isPreRenderMeasure) {
            LaunchedEffect(viewModel.effect) {
                viewModel.effect.onEach { effect ->
                    when (effect) {
                        is MarketingVariantContract.LayoutVariantEffect.SetSignalViewed -> {
                            onEventSent.invoke(
                                LayoutContract.LayoutEvent.SignalViewed(
                                    effect.offerId,
                                ),
                            )
                        }

                        is MarketingVariantContract.LayoutVariantEffect.PropagateEvent -> {
                            onEventSent.invoke(effect.event)
                        }
                    }
                }.collect()
            }
        }
    }
}
