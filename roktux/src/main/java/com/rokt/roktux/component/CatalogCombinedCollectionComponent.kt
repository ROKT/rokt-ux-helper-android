package com.rokt.roktux.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import com.rokt.modelmapper.uimodel.AlignmentUiModel
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.OfferUiState

internal fun LayoutSchemaUiModel.CatalogCombinedCollectionUiModel.visibleChildren(
    index: Int,
): List<LayoutSchemaUiModel?> = childrenByCatalogItem[index]
    ?: if (index == 0) childrenByCatalogItem.values.firstOrNull().orEmpty() else emptyList()

internal class CatalogCombinedCollectionComponent(
    private val factory: LayoutUiModelFactory,
    private val modifierFactory: ModifierFactory,
) : ComposableComponent<LayoutSchemaUiModel.CatalogCombinedCollectionUiModel> {

    @Composable
    override fun Render(
        model: LayoutSchemaUiModel.CatalogCombinedCollectionUiModel,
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
        val activeChildren = model.visibleChildren(offerState.activeCatalogItemIndexForCurrentOffer())

        BoundedScrollColumn(
            arrangement = container.verticalArrangement,
            alignment = BiasAlignment.Horizontal(
                if (container.alignmentBias == AlignmentUiModel.Stretch.bias) {
                    AlignmentUiModel.Start.bias
                } else {
                    container.alignmentBias
                },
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
                .then(
                    if ((container.alignmentBias == AlignmentUiModel.Stretch.bias || anyStretchChild) &&
                        canUseIntrinsicSize
                    ) {
                        Modifier.boundedMinIntrinsicWidth()
                    } else {
                        Modifier
                    },
                ),
        ) {
            activeChildren.forEach { child ->
                child?.let {
                    val childContainer = modifierFactory.createContainerUiProperties(
                        containerProperties = findWrappedChild(child).containerProperties,
                        index = breakpointIndex,
                        isPressed = isPressed,
                    )
                    val bias = childContainer.selfAlignmentBias
                    val childStretches = bias == AlignmentUiModel.Stretch.bias
                    if (childStretches) anyStretchChild = true
                    val childModifier = scrollChildModifier(
                        childContainer.weight,
                        bias.takeUnless { childStretches },
                    )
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
