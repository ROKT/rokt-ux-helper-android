package com.rokt.roktux.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
            val context = LocalContext.current
            val imageLoader = LocalLayoutComponent.current[ImageLoader::class.java]
            val contentScale = model.scaleType ?: ContentScale.None
            val maxEdgePx = resolveMaxImageDecodeDimensionPx(context)
            var sampledDecodeScale by remember(url, maxEdgePx) { mutableFloatStateOf(1f) }
            val effectiveContentScale = resolveEffectiveImageContentScale(
                contentScale = contentScale,
                isSampled = sampledDecodeScale > 1f,
                decodeScaleFactor = sampledDecodeScale,
            )
            val request = remember(context, imageLoader, url, maxEdgePx, contentScale) {
                buildBoundedImageRequest(
                    context = context,
                    imageLoader = imageLoader,
                    url = url,
                    maxEdgePx = maxEdgePx,
                    useOriginalSize = contentScale == ContentScale.None,
                )
            }
            AsyncImage(
                model = request,
                contentDescription = label,
                imageLoader = imageLoader,
                contentScale = effectiveContentScale,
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
                onSuccess = { state ->
                    sampledDecodeScale = lookupSampledDecodeScale(state.result)
                },
                onError = { onImageError = true },
            )
        }
    }
}
