package com.rokt.roktux.component

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import com.rokt.modelmapper.data.BindData
import com.rokt.modelmapper.data.BindState
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.utils.DEFAULT_VIEWABLE_ITEMS
import com.rokt.modelmapper.utils.MAX_SLOTS_PER_PLUGIN
import com.rokt.modelmapper.utils.boundRenderedText
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlin.math.ceil

@OptIn(ExperimentalComposeUiApi::class)
internal class ProgressIndicatorComponent(
    private val factory: LayoutUiModelFactory,
    private val modifierFactory: ModifierFactory,
) : ComposableComponent<LayoutSchemaUiModel.ProgressIndicatorUiModel> {

    private val accessibilityReadOutText = "%d of %d"

    @Composable
    override fun Render(
        model: LayoutSchemaUiModel.ProgressIndicatorUiModel,
        modifier: Modifier,
        isPressed: Boolean,
        offerState: OfferUiState,
        isDarkModeEnabled: Boolean,
        breakpointIndex: Int,
        onEventSent: (LayoutContract.LayoutEvent) -> Unit,
    ) {
        val effectiveViewableItems = offerState.viewableItems.coerceAtLeast(DEFAULT_VIEWABLE_ITEMS)
        val boundedOfferCount = offerState.lastOfferIndex.coerceIn(-1, MAX_SLOTS_PER_PLUGIN - 1) + 1
        val boundedCurrentOfferIndex = offerState.currentOfferIndex.coerceIn(
            0,
            (boundedOfferCount - 1).coerceAtLeast(0),
        )
        val currentPageIndex = boundedCurrentOfferIndex / effectiveViewableItems
        val totalPages = remember(boundedOfferCount, effectiveViewableItems) {
            ceil(boundedOfferCount.toDouble() / effectiveViewableItems).toInt()
        }
        val startPosition = remember(model.startPosition, totalPages) {
            // startPosition is 1-based from the payload; coerce it into a valid page index so a
            // missing, zero, negative, or too-large value degrades to the nearest valid page
            // instead of producing an out-of-range index below.
            (model.startPosition - 1).coerceIn(0, (totalPages - 1).coerceAtLeast(0))
        }
        if (offerState.currentOfferIndex >= startPosition) {
            val container = modifierFactory.createContainerUiProperties(
                containerProperties = model.containerProperties,
                index = breakpointIndex,
                isPressed = isPressed,
            )
            val textList: List<String>? = remember(model, totalPages) {
                when (val indicatorText = model.indicatorText) {
                    is BindData.State -> when (indicatorText.state) {
                        BindState.OFFER_POSITION -> {
                            List(totalPages) { index -> (index + 1).toString() }
                        }
                    }

                    is BindData.Value -> {
                        val bounded = boundRenderedText(indicatorText.text)
                        List(totalPages) { bounded }
                    }

                    is BindData.Undefined -> null
                }
            }
            if (textList != null) {
                BoundedScrollRow(
                    arrangement = container.horizontalArrangement,
                    alignment = BiasAlignment.Vertical(
                        container.alignmentBias,
                    ),
                    modifier = modifierFactory
                        .createModifier(
                            modifierPropertiesList = model.ownModifiers,
                            conditionalTransitionModifier = model.conditionalTransitionModifiers,
                            breakpointIndex = breakpointIndex,
                            isPressed = isPressed,
                            isDarkModeEnabled = isDarkModeEnabled,
                            offerState = offerState,
                        )
                        .then(modifier)
                        .semantics(mergeDescendants = true) {}
                        .clearAndSetSemantics {
                            if (model.accessibilityHidden) {
                                hideFromAccessibility()
                            } else {
                                contentDescription = accessibilityReadOutText.format(
                                    currentPageIndex + 1,
                                    totalPages,
                                )
                            }
                        }
                        // Indicators that do not fit keep their size and are clipped; the row can be dragged
                        // within the bounded scroll extent.
                        .boundedWidthWhenUnbounded()
                        .horizontalScroll(rememberScrollState()),
                ) {
                    for (index in 0 until totalPages - startPosition) {
                        val indicatorIndex = index + startPosition
                        val indicator = when {
                            indicatorIndex < currentPageIndex -> {
                                model.seenIndicator ?: model.indicator
                            }

                            indicatorIndex == currentPageIndex -> {
                                model.activeIndicator ?: model.seenIndicator ?: model.indicator
                            }

                            else -> {
                                model.indicator
                            }
                        }
                        IndicatorItemComponent(
                            model = indicator,
                            baseModel = model.indicator,
                            text = textList[index + startPosition],
                            isPressed = isPressed,
                            isDarkModeEnabled = isDarkModeEnabled,
                            breakpointIndex = breakpointIndex,
                            offerState = offerState,
                            onEventSent = onEventSent,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun IndicatorItemComponent(
        model: LayoutSchemaUiModel.ProgressIndicatorItemUiModel,
        baseModel: LayoutSchemaUiModel.ProgressIndicatorItemUiModel,
        text: String,
        isPressed: Boolean,
        isDarkModeEnabled: Boolean,
        breakpointIndex: Int,
        offerState: OfferUiState,
        onEventSent: (LayoutContract.LayoutEvent) -> Unit,
    ) {
        val container = modifierFactory.createContainerUiProperties(
            containerProperties = model.containerProperties,
            index = breakpointIndex,
            isPressed = isPressed,
            baseProperties = baseModel.containerProperties,
        )
        Box(
            modifier = modifierFactory
                .createModifier(
                    modifierPropertiesList = model.ownModifiers,
                    conditionalTransitionModifier = model.conditionalTransitionModifiers,
                    breakpointIndex = breakpointIndex,
                    isPressed = isPressed,
                    isDarkModeEnabled = isDarkModeEnabled,
                    offerState = offerState,
                    basePropertiesList = baseModel.ownModifiers,
                )
                .semantics(mergeDescendants = true) { },
            contentAlignment = BiasAlignment(container.arrangementBias, container.alignmentBias),
        ) {
            if (text.isNotEmpty()) {
                val textStyleUiState = modifierFactory.createTextStyle(
                    text = text,
                    textStyles = model.textStyles,
                    breakpointIndex = breakpointIndex,
                    isPressed = isPressed,
                    isDarkModeEnabled = isDarkModeEnabled,
                    baseStyles = baseModel.textStyles,
                    offerState = offerState,
                    onEventSent = onEventSent,
                )
                val renderedText = boundRenderedText(textStyleUiState.value)
                Text(
                    modifier = Modifier.boundedIntrinsicSize(),
                    text = renderedText,
                    style = textStyleUiState.textStyle,
                    maxLines = boundedTextMaxLines(
                        requestedLineLimit = Int.MAX_VALUE,
                        textStyle = textStyleUiState.textStyle,
                    ),
                )
            }
        }
    }
}
