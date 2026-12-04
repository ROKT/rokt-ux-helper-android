package com.rokt.roktux.component

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.roktux.component.button.LocalIsButtonContent
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.OfferUiState

internal class BoxComponent(private val factory: LayoutUiModelFactory, private val modifierFactory: ModifierFactory) :
    ComposableComponent<LayoutSchemaUiModel.BoxUiModel> {

    @Composable
    override fun Render(
        model: LayoutSchemaUiModel.BoxUiModel,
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
        val groupContent = remember(model.accessibilityGrouped) {
            if (model.accessibilityGrouped) AccessibilityGroupContent() else null
        }
        Box(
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
                ),
            contentAlignment = BiasAlignment(container.arrangementBias, container.alignmentBias),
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
                        ).also { container ->
                            container.selfAlignmentBias?.let {
                                childModifier = childModifier.then(Modifier.align(BiasAlignment(it, it)))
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
