package com.rokt.roktux.component

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.times
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import coil3.ImageLoader
import coil3.compose.ConstraintsSizeResolver
import coil3.compose.rememberAsyncImagePainter
import coil3.compose.rememberConstraintsSizeResolver
import coil3.size.SizeResolver
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlin.math.roundToInt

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
        val isPreRenderMeasure = LocalPreRenderMeasure.current
        if (isPreRenderMeasure &&
            model.conditionalTransitionModifiers == null &&
            modifierFactory.hasFixedDimensions(model.ownModifiers, breakpointIndex, isPressed)
        ) {
            Box(
                modifier = modifier.then(
                    modifierFactory.createModifier(
                        modifierPropertiesList = model.ownModifiers,
                        conditionalTransitionModifier = model.conditionalTransitionModifiers,
                        breakpointIndex = breakpointIndex,
                        isPressed = isPressed,
                        isDarkModeEnabled = isDarkModeEnabled,
                        offerState = offerState,
                    ),
                ),
            )
            return
        }
        if (onImageError) return
        if (isPreRenderMeasure) {
            val probeBudget = LocalLayoutComponent.current.preRenderMeasureImageBudget
            val allowed = remember(probeBudget) {
                PreRenderMeasureImagePermit(probeBudget)
            }.allowed
            if (!allowed) {
                Box(
                    modifier = modifier.then(
                        modifierFactory.createModifier(
                            modifierPropertiesList = model.ownModifiers,
                            conditionalTransitionModifier = model.conditionalTransitionModifiers,
                            breakpointIndex = breakpointIndex,
                            isPressed = isPressed,
                            isDarkModeEnabled = isDarkModeEnabled,
                            offerState = offerState,
                        ),
                    ),
                )
                return
            }
        }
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
        val sizeResolver = if (contentScale == ContentScale.None) null else rememberConstraintsSizeResolver()
        val request = remember(context, imageLoader, url, maxEdgePx, contentScale, sizeResolver) {
            val boundedRequest = buildBoundedImageRequest(
                context = context,
                imageLoader = imageLoader,
                url = url,
                maxEdgePx = maxEdgePx,
                useOriginalSize = contentScale == ContentScale.None,
            )
            if (sizeResolver != null) {
                boundedRequest.newBuilder()
                    .size(imageRequestSizeResolver(sizeResolver))
                    .build()
            } else {
                boundedRequest
            }
        }
        val painter = rememberAsyncImagePainter(
            model = request,
            imageLoader = imageLoader,
            contentScale = effectiveContentScale,
            onSuccess = { state ->
                sampledDecodeScale = lookupSampledDecodeScale(state.result)
            },
            onError = { onImageError = true },
        )
        Layout(
            modifier = modifier
                .then(
                    modifierFactory.createModifier(
                        modifierPropertiesList = model.ownModifiers,
                        conditionalTransitionModifier = model.conditionalTransitionModifiers,
                        breakpointIndex = breakpointIndex,
                        isPressed = isPressed,
                        isDarkModeEnabled = isDarkModeEnabled,
                        offerState = offerState,
                    ),
                )
                .semantics {
                    if (label == null) {
                        hideFromAccessibility()
                    } else {
                        contentDescription = label
                        role = Role.Image
                    }
                }
                .clipToBounds()
                .drawBehind {
                    val drawnSize = scaledImageSize(painter.intrinsicSize, size, effectiveContentScale)
                    val offset = Alignment.Center.align(
                        IntSize(drawnSize.width.roundToInt(), drawnSize.height.roundToInt()),
                        IntSize(size.width.roundToInt(), size.height.roundToInt()),
                        layoutDirection,
                    )
                    translate(offset.x.toFloat(), offset.y.toFloat()) {
                        with(painter) { draw(drawnSize) }
                    }
                },
            measurePolicy = remember(painter, effectiveContentScale, sizeResolver) {
                ImageMeasurePolicy(
                    intrinsicSize = { painter.intrinsicSize },
                    hasPainter = { painter.state.value.painter != null },
                    contentScale = effectiveContentScale,
                    sizeResolver = sizeResolver,
                )
            },
        )
    }
}

internal class ImageMeasurePolicy(
    private val intrinsicSize: () -> Size,
    private val hasPainter: () -> Boolean,
    private val contentScale: ContentScale,
    private val sizeResolver: ConstraintsSizeResolver?,
) : MeasurePolicy {
    private var pendingIntrinsicConstraints: Constraints? = null

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val loaded = hasPainter()
        val requestConstraints = imageRequestConstraints(
            constraints = constraints,
            hasPainter = loaded,
            pendingIntrinsicConstraints = pendingIntrinsicConstraints,
        )
        if (!constraints.isZero || loaded) {
            pendingIntrinsicConstraints = null
        }
        // Resolve a download size only from the real slot, not an intrinsic size query, while
        // preserving a bounded request size when an intrinsic probe causes a zero-area measure.
        sizeResolver?.setConstraints(requestConstraints)
        val size = measuredSize(constraints, loaded)
        return layout(size.width, size.height) {}
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
        intrinsicMeasuredSize(Constraints(maxHeight = height)).width

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
        intrinsicMeasuredSize(Constraints(maxHeight = height)).width

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
        intrinsicMeasuredSize(Constraints(maxWidth = width)).height

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
        intrinsicMeasuredSize(Constraints(maxWidth = width)).height

    private fun intrinsicMeasuredSize(probeConstraints: Constraints): IntSize {
        val loaded = hasPainter()
        if (!loaded && !probeConstraints.isZero) {
            pendingIntrinsicConstraints = probeConstraints
        } else if (loaded) {
            pendingIntrinsicConstraints = null
        }
        return measuredSize(probeConstraints, loaded)
    }

    private fun measuredSize(constraints: Constraints, loaded: Boolean): IntSize = imageLayoutSize(
        constraints,
        intrinsicSize(),
        contentScale,
        hasPainter = loaded,
    )
}

internal fun imageRequestConstraints(
    constraints: Constraints,
    hasPainter: Boolean,
    pendingIntrinsicConstraints: Constraints?,
): Constraints {
    if (!constraints.isZero || hasPainter || pendingIntrinsicConstraints == null) {
        return constraints
    }
    return when {
        constraints.maxWidth > 0 && constraints.hasBoundedWidth -> Constraints(maxWidth = constraints.maxWidth)
        constraints.maxHeight > 0 && constraints.hasBoundedHeight -> Constraints(maxHeight = constraints.maxHeight)
        !pendingIntrinsicConstraints.isZero -> pendingIntrinsicConstraints
        constraints.maxWidth > 0 -> Constraints(maxWidth = constraints.maxWidth)
        constraints.maxHeight > 0 -> Constraints(maxHeight = constraints.maxHeight)
        else -> constraints
    }
}

// When ContentScale.None is used, request the image at its original size rather than leaving the
// request unsized (which would wait for a non-zero draw size and stall in wrap-content slots).
internal fun imageRequestSizeResolver(sizeResolver: ConstraintsSizeResolver?): SizeResolver =
    sizeResolver ?: SizeResolver.ORIGINAL

// Keep the normal image measurement, but own the layout so unchecked painter sizes are never
// passed to Constraints.copy.
internal fun imageLayoutSize(
    constraints: Constraints,
    intrinsicSize: Size,
    contentScale: ContentScale,
    hasPainter: Boolean,
): IntSize = with(constraints) {
    val hasBoundedSize = hasBoundedWidth && hasBoundedHeight
    if (hasFixedWidth && hasFixedHeight) return@with IntSize(minWidth, minHeight)
    if (intrinsicSize.isUnspecified) {
        return@with if (hasBoundedSize && hasPainter) IntSize(maxWidth, maxHeight) else IntSize(minWidth, minHeight)
    }

    // Match Coil's painter sizing for existing bounded slots with one fixed dimension.
    val destination = if (hasBoundedSize && (hasFixedWidth || hasFixedHeight)) {
        Size(maxWidth.toFloat(), maxHeight.toFloat())
    } else {
        Size(
            intrinsicSize.width.takeIf { it.isFinite() }?.coerceIn(minWidth.toFloat(), maxWidth.toFloat())
                ?: minWidth.toFloat(),
            intrinsicSize.height.takeIf { it.isFinite() }?.coerceIn(minHeight.toFloat(), maxHeight.toFloat())
                ?: minHeight.toFloat(),
        )
    }
    constrainImageLayoutSize(scaledImageSize(intrinsicSize, destination, contentScale))
}

private fun Constraints.constrainImageLayoutSize(desired: Size): IntSize {
    // Width and height share the same packed bit budget. For an unbounded axis, reserve enough
    // room for the other axis's finite maximum (or for its minimum if it too is unbounded).
    val heightForWidth = if (hasBoundedHeight) maxHeight else minHeight
    val widthLimit = minOf(maxWidth, maxRepresentableDimension(heightForWidth))
    val width = desired.width.coerceIn(minWidth.toFloat(), widthLimit.toFloat()).roundToInt()
    val heightLimit = minOf(maxHeight, maxRepresentableDimension(if (hasBoundedWidth) maxWidth else width))
    val height = desired.height.coerceIn(minHeight.toFloat(), heightLimit.toFloat()).roundToInt()
    return IntSize(width, height)
}

internal fun scaledImageSize(intrinsic: Size, destination: Size, contentScale: ContentScale): Size {
    if (destination.isEmpty()) return Size.Zero
    if (intrinsic.isUnspecified) return destination

    val source = Size(
        intrinsic.width.takeIf { it.isFinite() } ?: destination.width,
        intrinsic.height.takeIf { it.isFinite() } ?: destination.height,
    )
    val scaleFactor = contentScale.computeScaleFactor(source, destination)
    if (!scaleFactor.scaleX.isFinite() || !scaleFactor.scaleY.isFinite()) return destination
    val scaled = scaleFactor * source
    return if (scaled.width.isFinite() && scaled.height.isFinite()) scaled else destination
}
