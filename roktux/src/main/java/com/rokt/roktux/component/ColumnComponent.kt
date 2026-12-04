package com.rokt.roktux.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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

internal class ColumnComponent(
    private val factory: LayoutUiModelFactory,
    private val modifierFactory: ModifierFactory,
) : ComposableComponent<LayoutSchemaUiModel.ColumnUiModel> {

    @Composable
    override fun Render(
        model: LayoutSchemaUiModel.ColumnUiModel,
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
        Column(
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
                        Modifier.boundedMinIntrinsicWidth()
                    } else {
                        Modifier
                    },
                )
                .then(
                    if (model.isScrollable) {
                        Modifier.boundedHeightWhenUnbounded().verticalScroll(rememberScrollState())
                    } else {
                        Modifier
                    },
                ),
            horizontalAlignment = BiasAlignment.Horizontal(
                if (container.alignmentBias ==
                    AlignmentUiModel.Stretch.bias
                ) {
                    AlignmentUiModel.Start.bias
                } else {
                    container.alignmentBias
                },
            ),
            verticalArrangement = container.verticalArrangement,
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
                                        childModifier = childModifier.then(Modifier.fillMaxWidth())
                                    }
                                } else {
                                    childModifier = childModifier.then(Modifier.align(BiasAlignment.Horizontal(it)))
                                }
                            }
                            if (container.alignmentBias == AlignmentUiModel.Stretch.bias && canUseIntrinsicSize) {
                                childModifier = childModifier.then(Modifier.fillMaxWidth())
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
