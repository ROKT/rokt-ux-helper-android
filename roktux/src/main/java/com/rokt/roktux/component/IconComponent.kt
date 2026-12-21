package com.rokt.roktux.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.utils.ROKT_ICONS_FONT_FAMILY
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.OfferUiState

/** True inside an accessibility group, whose container merges its children's semantics into one node. */
internal val LocalInAccessibilityGroup = compositionLocalOf { false }

internal class IconComponent(private val modifierFactory: ModifierFactory) :
    ComposableComponent<LayoutSchemaUiModel.IconUiModel> {

    @Composable
    override fun Render(
        model: LayoutSchemaUiModel.IconUiModel,
        modifier: Modifier,
        isPressed: Boolean,
        offerState: OfferUiState,
        isDarkModeEnabled: Boolean,
        breakpointIndex: Int,
        onEventSent: (LayoutContract.LayoutEvent) -> Unit,
    ) {
        val inGroup = LocalInAccessibilityGroup.current
        if (model.value.isNotEmpty()) {
            if (model.iconLabel() != null) ReportReadableContentToGroup()
            val textStyleUiState = modifierFactory.createTextStyle(
                text = model.value,
                textStyles = model.textStyles,
                breakpointIndex = breakpointIndex,
                isPressed = isPressed,
                isDarkModeEnabled = isDarkModeEnabled,
                defaultFontFamily = ROKT_ICONS_FONT_FAMILY,
                offerState = offerState,
                onEventSent = onEventSent,
            )
            Text(
                text = textStyleUiState.value,
                style = textStyleUiState.textStyle,
                maxLines = boundedTextMaxLines(
                    requestedLineLimit = Int.MAX_VALUE,
                    textStyle = textStyleUiState.textStyle,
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
                        // The rendered text is an icon-font glyph name, never a label a user should hear.
                        // Hiding the node skips it on its own, but a merging group would still pick up its
                        // text, so inside a group the text is cleared as well.
                        if (inGroup) {
                            Modifier.clearAndSetSemantics { applyIconSemantics(model) }
                        } else {
                            Modifier.semantics { applyIconSemantics(model) }
                        },
                    )
                    .boundedIntrinsicSize(),
            )
        }
    }
}

private fun LayoutSchemaUiModel.IconUiModel.iconLabel(): String? = alt?.takeUnless {
    accessibilityHidden || it.isBlank()
}

private fun SemanticsPropertyReceiver.applyIconSemantics(model: LayoutSchemaUiModel.IconUiModel) {
    val label = model.iconLabel()
    if (label == null) hideFromAccessibility() else contentDescription = label
}
