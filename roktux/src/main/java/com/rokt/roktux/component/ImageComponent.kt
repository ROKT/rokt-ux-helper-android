package com.rokt.roktux.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.OfferUiState

internal class ImageComponent(private val modifierFactory: ModifierFactory) :
    ComposableComponent<LayoutSchemaUiModel.ImageUiModel> {

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    override fun Render(
        model: LayoutSchemaUiModel.ImageUiModel,
        modifier: Modifier,
        isPressed: Boolean,
        offerState: OfferUiState,
        isDarkModeEnabled: Boolean,
        breakpointIndex: Int,
        onEventSent: (LayoutContract.LayoutEvent) -> Unit,
    ) {
        var onImageError by remember(isDarkModeEnabled) { mutableStateOf(false) }
        val url = if (isDarkModeEnabled) model.darkUrl ?: model.lightUrl else model.lightUrl
        if (url.isBlank()) return
        if (!onImageError) {
            // A decorative image (accessibilityHidden) or one without alt text is skipped by screen readers.
            val label = model.alt?.takeUnless { model.accessibilityHidden || it.isBlank() }
            if (label != null) ReportReadableContentToGroup()
            val contentScale = model.scaleType ?: ContentScale.None
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(url).build(),
                contentDescription = label,
                imageLoader = LocalLayoutComponent.current[ImageLoader::class.java],
                contentScale = contentScale,
                modifier = modifier
                    .then(
                        modifierFactory
                            .createModifier(
                                modifierPropertiesList = model.ownModifiers,
                                conditionalTransitionModifier = model.conditionalTransitionModifiers,
                                breakpointIndex = breakpointIndex,
                                isPressed = isPressed,
                                isDarkModeEnabled = isDarkModeEnabled,
                                offerState = offerState,
                            )
                            .semantics {
                                if (label == null) {
                                    hideFromAccessibility()
                                }
                            },
                    ),
                onError = { onImageError = true },
            )
        }
    }
}
