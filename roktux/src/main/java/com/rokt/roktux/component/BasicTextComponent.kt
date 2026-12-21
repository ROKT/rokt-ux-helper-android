package com.rokt.roktux.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.utils.boundRenderedText
import com.rokt.roktux.utils.getValue
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.OfferUiState

internal class BasicTextComponent(private val modifierFactory: ModifierFactory) :
    ComposableComponent<LayoutSchemaUiModel.BasicTextUiModel> {

    @Composable
    override fun Render(
        model: LayoutSchemaUiModel.BasicTextUiModel,
        modifier: Modifier,
        isPressed: Boolean,
        offerState: OfferUiState,
        isDarkModeEnabled: Boolean,
        breakpointIndex: Int,
        onEventSent: (LayoutContract.LayoutEvent) -> Unit,
    ) {
        val value = model.value.getValue(offerState, offerState.viewableItems)?.let(::boundRenderedText) ?: return
        val textStyleUiState = modifierFactory.createTextStyle(
            text = value,
            textStyles = model.textStyles,
            breakpointIndex = breakpointIndex,
            isPressed = isPressed,
            isDarkModeEnabled = isDarkModeEnabled,
            conditionalTransitionTextStyling = model.conditionalTransitionTextStyling,
            offerState = offerState,
            onEventSent = onEventSent,
        )
        val renderedText = boundRenderedText(textStyleUiState.value)
        if (renderedText.isNotEmpty()) {
            val hasReadableContent = renderedText.isNotBlank()
            if (hasReadableContent) ReportReadableContentToGroup()
            Text(
                text = renderedText,
                style = textStyleUiState.textStyle,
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
                    .then(if (hasReadableContent) offerEntryFocusModifier() else Modifier)
                    .boundedIntrinsicSize(),
                maxLines = boundedTextMaxLines(
                    requestedLineLimit = textStyleUiState.lineLimit,
                    textStyle = textStyleUiState.textStyle,
                ),
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
