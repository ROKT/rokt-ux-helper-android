package com.rokt.roktux.component

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import com.rokt.modelmapper.uimodel.AlignmentUiModel
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.roktux.component.button.LocalIsButtonContent
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.OfferUiState

internal class RowComponent(private val factory: LayoutUiModelFactory, private val modifierFactory: ModifierFactory) :
    ComposableComponent<LayoutSchemaUiModel.RowUiModel> {

    @Composable
    override fun Render(
        model: LayoutSchemaUiModel.RowUiModel,
        modifier: Modifier,
        isPressed: Boolean,
        offerState: OfferUiState,
        isDarkModeEnabled: Boolean,
        breakpointIndex: Int,
        onEventSent: (LayoutContract.LayoutEvent) -> Unit,
    ) {
        val container = modifierFactory.createContainerUiProperties(
            containerProperties = model.containerProperties,
            index = breakpointIndex,
            isPressed = isPressed,
        )
        var anyStretchChild by remember { mutableStateOf(false) }
        // A carousel or gallery below cannot report an intrinsic size, so stretch skips intrinsic sizing.
        val offerLayoutsHostSubcomposition = LocalOfferLayoutsHostSubcomposition.current
        val canUseIntrinsicSize = remember(model, offerLayoutsHostSubcomposition) {
            !model.hostsSubcomposition(offerLayoutsHostSubcomposition)
        }
        val groupContent = remember(model.accessibilityGrouped) {
            if (model.accessibilityGrouped) AccessibilityGroupContent() else null
        }
        Row(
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
                .then(
                    // A group with nothing to read is left unmerged, so it never becomes an empty screen-reader stop.
                    if (groupContent?.hasReadableContent == true &&
                        !LocalIsButtonContent.current
                    ) {
                        Modifier.semantics(mergeDescendants = true) {}
                    } else {
                        Modifier
                    },
                )
                .then(
                    if ((container.alignmentBias == AlignmentUiModel.Stretch.bias || anyStretchChild) &&
                        canUseIntrinsicSize
                    ) {
                        Modifier.boundedMinIntrinsicHeight()
                    } else {
                        Modifier
                    },
                )
                .then(
                    if (model.isScrollable) {
                        Modifier.boundedWidthWhenUnbounded().horizontalScroll(rememberScrollState())
                    } else {
                        Modifier
                    },
                ),
            verticalAlignment = BiasAlignment.Vertical(
                if (container.alignmentBias ==
                    AlignmentUiModel.Stretch.bias
                ) {
                    AlignmentUiModel.Start.bias
                } else {
                    container.alignmentBias
                },
            ),
            horizontalArrangement = container.horizontalArrangement,
        ) {
            // Inside a group, children's semantics merge into one node, so icons must clear their glyph text.
            CompositionLocalProvider(
                LocalInAccessibilityGroup provides (model.accessibilityGrouped || LocalInAccessibilityGroup.current),
                LocalAccessibilityGroupContent provides (groupContent ?: LocalAccessibilityGroupContent.current),
            ) {
                model.children.forEach { child ->
                    child?.let {
                        val nonWhenChild = findWrappedChild(child)
                        var childModifier: Modifier = Modifier
                        modifierFactory.createContainerUiProperties(
                            containerProperties = nonWhenChild.containerProperties,
                            index = breakpointIndex,
                            isPressed = isPressed,
                        ).also { childContainer ->
                            childContainer.weight?.let {
                                childModifier = childModifier.then(Modifier.weight(it))
                            }
                            childContainer.selfAlignmentBias?.let {
                                if (it == AlignmentUiModel.Stretch.bias) {
                                    anyStretchChild = true
                                    if (canUseIntrinsicSize) {
                                        childModifier = childModifier.then(Modifier.fillMaxHeight())
                                    }
                                } else {
                                    childModifier = childModifier.then(Modifier.align(BiasAlignment.Vertical(it)))
                                }
                            }
                            if (container.alignmentBias == AlignmentUiModel.Stretch.bias && canUseIntrinsicSize) {
                                childModifier = childModifier.then(Modifier.fillMaxHeight())
                            }
                        }
                        factory.CreateComposable(
                            model = child,
                            modifier = childModifier,
                            isPressed = isPressed,
                            offerState = offerState,
                            isDarkModeEnabled = isDarkModeEnabled,
                            breakpointIndex = breakpointIndex,
                            onEventSent = onEventSent,
                        )
                    }
                }
            }
        }
    }
}
