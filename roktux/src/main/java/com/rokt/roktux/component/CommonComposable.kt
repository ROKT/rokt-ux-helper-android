package com.rokt.roktux.component

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.LayoutModifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.rokt.modelmapper.uimodel.ButtonUiModel
import com.rokt.modelmapper.uimodel.ConditionalStyleState
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.uimodel.WhenUiPredicate
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.ImmutableList
import java.util.Collections
import java.util.IdentityHashMap

// Carousels and galleries measure through SubcomposeLayout, which cannot answer intrinsic size queries.
// Distributions and layout variants count only when one of the experience's offer layouts holds one.
internal fun LayoutSchemaUiModel.hostsSubcomposition(offerLayoutsHostSubcomposition: Boolean): Boolean {
    val visited = Collections.newSetFromMap(IdentityHashMap<LayoutSchemaUiModel, Boolean>())
    val stack = ArrayDeque<LayoutSchemaUiModel>()
    stack.addLast(this)
    while (stack.isNotEmpty()) {
        val current = stack.removeLast()
        if (!visited.add(current)) continue
        when (current) {
            is LayoutSchemaUiModel.DataImageCarouselUiModel,
            is LayoutSchemaUiModel.CatalogImageGalleryUiModel,
            is LayoutSchemaUiModel.CarouselDistributionUiModel,
            -> return true

            is LayoutSchemaUiModel.OneByOneDistributionUiModel,
            is LayoutSchemaUiModel.GroupedDistributionUiModel,
            is LayoutSchemaUiModel.MarketingUiModel,
            -> if (offerLayoutsHostSubcomposition) return true

            is LayoutSchemaUiModel.RowUiModel -> stack.pushNonNull(current.children)

            is LayoutSchemaUiModel.ColumnUiModel -> stack.pushNonNull(current.children)

            is LayoutSchemaUiModel.BoxUiModel -> stack.pushNonNull(current.children)

            is LayoutSchemaUiModel.WhenUiModel -> stack.pushNonNull(current.children)

            is LayoutSchemaUiModel.CatalogStackedCollectionUiModel -> stack.pushNonNull(current.children)

            is ButtonUiModel -> stack.pushNonNull(current.children)

            is LayoutSchemaUiModel.CatalogCombinedCollectionUiModel -> {
                current.childrenByCatalogItem.values.forEach { children ->
                    stack.pushNonNull(children)
                }
            }

            is LayoutSchemaUiModel.OverlayUiModel -> stack.addLast(current.child)

            is LayoutSchemaUiModel.BottomSheetUiModel -> stack.addLast(current.child)

            else -> Unit
        }
    }
    return false
}

private fun ArrayDeque<LayoutSchemaUiModel>.pushNonNull(children: List<LayoutSchemaUiModel?>) {
    for (index in children.lastIndex downTo 0) {
        children[index]?.let { addLast(it) }
    }
}

// Whether any offer layout of the experience hosts subcomposition. Without a provider every distribution counts.
internal val LocalOfferLayoutsHostSubcomposition = compositionLocalOf { true }

private const val MAX_INTRINSIC_DIMENSION_DP = 5_000
private const val COMPOSE_CONSTRAINTS_SMALL_MAX = 8_190
private const val COMPOSE_CONSTRAINTS_MEDIUM_MAX = 32_766
private const val COMPOSE_CONSTRAINTS_LARGE_MAX = 65_534
internal const val COMPOSE_CONSTRAINTS_XLARGE_MAX = 262_142

internal fun maxRepresentableDimension(otherAxisMax: Int): Int = when {
    otherAxisMax == Constraints.Infinity || otherAxisMax <= COMPOSE_CONSTRAINTS_SMALL_MAX ->
        COMPOSE_CONSTRAINTS_XLARGE_MAX

    otherAxisMax <= COMPOSE_CONSTRAINTS_MEDIUM_MAX -> COMPOSE_CONSTRAINTS_LARGE_MAX

    otherAxisMax <= COMPOSE_CONSTRAINTS_LARGE_MAX -> COMPOSE_CONSTRAINTS_MEDIUM_MAX

    else -> COMPOSE_CONSTRAINTS_SMALL_MAX
}

// Stretch containers size to their content's minimum intrinsic width without feeding an unbounded
// intrinsic measurement into Compose Constraints. When the parent bounds width, clamp to that bound;
// otherwise cap at MAX_INTRINSIC_DIMENSION_DP within Compose's representable Constraints range.
internal fun Modifier.boundedMinIntrinsicWidth(): Modifier = this.then(BoundedMinIntrinsicWidthModifier)

// Stretch rows size to their content's minimum intrinsic height without feeding an unbounded
// intrinsic measurement into Compose Constraints. When the parent bounds height, clamp to that bound;
// otherwise cap at MAX_INTRINSIC_DIMENSION_DP within Compose's representable Constraints range.
internal fun Modifier.boundedMinIntrinsicHeight(): Modifier = this.then(BoundedMinIntrinsicHeightModifier)

// Clamps intrinsic dimensions reported by a child (such as Text) before outer pass-through
// modifiers (clip, fillMaxWidth, fillMaxHeight) feed them into MeasureScope.layout().
internal fun Modifier.boundedIntrinsicSize(): Modifier = this.then(BoundedIntrinsicSizeModifier)

private data object BoundedIntrinsicSizeModifier : LayoutModifier {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeRelative(0, 0)
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int): Int =
        measurable.minIntrinsicWidth(height).coerceIn(0, MAX_SCROLL_CONTENT_PX)

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int): Int =
        measurable.maxIntrinsicWidth(height).coerceIn(0, MAX_SCROLL_CONTENT_PX)

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int =
        measurable.minIntrinsicHeight(width).coerceIn(0, MAX_SCROLL_CONTENT_PX)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int =
        measurable.maxIntrinsicHeight(width).coerceIn(0, MAX_SCROLL_CONTENT_PX)
}

private data object BoundedMinIntrinsicWidthModifier : LayoutModifier {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val maxWidth = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            minOf(
                MAX_INTRINSIC_DIMENSION_DP.dp.roundToPx(),
                maxRepresentableDimension(constraints.maxHeight),
            ).coerceAtLeast(constraints.minWidth)
        }
        val width = measurable.minIntrinsicWidth(constraints.maxHeight)
            .coerceIn(constraints.minWidth, maxWidth)
        val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
        return layout(placeable.width, placeable.height) {
            placeable.placeRelative(0, 0)
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int): Int =
        measurable.minIntrinsicWidth(height)
            .coerceIn(0, MAX_INTRINSIC_DIMENSION_DP.dp.roundToPx())

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int): Int =
        measurable.minIntrinsicWidth(height)
            .coerceIn(0, MAX_INTRINSIC_DIMENSION_DP.dp.roundToPx())

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int =
        measurable.minIntrinsicHeight(width)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int =
        measurable.maxIntrinsicHeight(width)
}

private data object BoundedMinIntrinsicHeightModifier : LayoutModifier {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val maxHeight = if (constraints.hasBoundedHeight) {
            constraints.maxHeight
        } else {
            minOf(
                MAX_INTRINSIC_DIMENSION_DP.dp.roundToPx(),
                maxRepresentableDimension(constraints.maxWidth),
            ).coerceAtLeast(constraints.minHeight)
        }
        val height = measurable.minIntrinsicHeight(constraints.maxWidth)
            .coerceIn(constraints.minHeight, maxHeight)
        val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
        return layout(placeable.width, placeable.height) {
            placeable.placeRelative(0, 0)
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int =
        measurable.minIntrinsicHeight(width)
            .coerceIn(0, MAX_INTRINSIC_DIMENSION_DP.dp.roundToPx())

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int =
        measurable.minIntrinsicHeight(width)
            .coerceIn(0, MAX_INTRINSIC_DIMENSION_DP.dp.roundToPx())

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int): Int =
        measurable.minIntrinsicWidth(height)

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int): Int =
        measurable.maxIntrinsicWidth(height)
}

// A pager or scrolling row must be measured with a finite width. Under a horizontal scroll the width
// is unbounded, so cap it at the window width; a width the layout already bounds is left unchanged.
@Composable
internal fun Modifier.boundedWidthWhenUnbounded(): Modifier {
    val windowWidthPx = LocalWindowInfo.current.containerSize.width.takeIf { it > 0 }
        ?: with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
    return layout { measurable, constraints ->
        val placeable = measurable.measure(
            if (constraints.hasBoundedWidth) {
                constraints
            } else {
                constraints.copy(maxWidth = maxOf(windowWidthPx, constraints.minWidth))
            },
        )
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}

// A scrolling column must be measured with a finite height. Under a vertical scroll the height
// is unbounded, so cap it at the window height; a height the layout already bounds is left unchanged.
@Composable
internal fun Modifier.boundedHeightWhenUnbounded(): Modifier {
    val windowHeightPx = LocalWindowInfo.current.containerSize.height.takeIf { it > 0 }
        ?: with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.roundToPx() }
    return layout { measurable, constraints ->
        val placeable = measurable.measure(
            if (constraints.hasBoundedHeight) {
                constraints
            } else {
                constraints.copy(maxHeight = maxOf(windowHeightPx, constraints.minHeight))
            },
        )
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}

@Composable
internal fun evaluateState(
    predicates: ImmutableList<WhenUiPredicate>?,
    breakpointIndex: Int,
    isDarkModeEnabled: Boolean,
    offerState: OfferUiState,
): ConditionalStyleState? = predicates.takeIf { it?.isNotEmpty() == true }?.let {
    if (evaluateWhenPredicates(
            predicates = it,
            breakpointIndex = breakpointIndex,
            isDarkModeEnabled = isDarkModeEnabled,
            offerState = offerState,
        )
    ) {
        ConditionalStyleState.Transition
    } else {
        ConditionalStyleState.Normal
    }
}

/**
 * An empty focus target that announces the offer position. Distributions move focus here after an offer change, so
 * screen readers announce the position and continue into the new offer. It must not wrap the offer: a focusable node
 * with a content description hides the text and links inside it from screen readers. Compose it before the offer, as
 * screen readers follow drawing order, and outside the offer's bounds, as a node drawn under the offer is left out of
 * the accessibility tree. With [announceChanges], screen readers also announce a new position without focus moving here.
 */
@Composable
internal fun OfferPositionAnnouncement(
    text: String,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    announceChanges: Boolean = false,
) {
    Box(
        modifier
            // 1px rather than 0: accessibility services skip nodes with no layout size.
            .layout { measurable, _ ->
                val placeable = measurable.measure(Constraints.fixed(1, 1))
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }
            .semantics {
                contentDescription = text
                if (announceChanges) liveRegion = LiveRegionMode.Polite
            }
            .focusRequester(focusRequester)
            .focusable(),
    )
}
