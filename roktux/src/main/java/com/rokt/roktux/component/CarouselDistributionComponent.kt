package com.rokt.roktux.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.uimodel.PeekThroughSizeUiModel
import com.rokt.modelmapper.utils.DEFAULT_VIEWABLE_ITEMS
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil

private const val ACCESSIBILITY_READOUT_TEXT = "Page %d of %d"

internal class CarouselDistributionComponent(
    private val factory: LayoutUiModelFactory,
    private val modifierFactory: ModifierFactory,
) : ComposableComponent<LayoutSchemaUiModel.CarouselDistributionUiModel> {

    @Composable
    override fun Render(
        model: LayoutSchemaUiModel.CarouselDistributionUiModel,
        modifier: Modifier,
        isPressed: Boolean,
        offerState: OfferUiState,
        isDarkModeEnabled: Boolean,
        breakpointIndex: Int,
        onEventSent: (LayoutContract.LayoutEvent) -> Unit,
    ) {
        val pagerState = rememberPagerState { offerState.lastOfferIndex + 1 }
        var canScroll by remember { mutableStateOf(true) }
        val focusManager = LocalFocusManager.current
        val focusRequester = remember { FocusRequester() }
        val coroutineScope = rememberCoroutineScope()
        var viewWidth by remember { mutableIntStateOf(0) }

        val viewableItems = getViewableItems(
            breakpointIndex = breakpointIndex,
            viewableItemsList = model.viewableItems,
            lastOfferIndex = offerState.lastOfferIndex,
        )
        onEventSent(LayoutContract.LayoutEvent.ViewableItemsChanged(viewableItems))
        val container = modifierFactory.createContainerUiProperties(
            containerProperties = model.containerProperties,
            index = breakpointIndex,
            isPressed = isPressed,
        )
        LaunchedEffect(pagerState) {
            snapshotFlow { pagerState.currentPage }.collect { page ->
                onEventSent(
                    LayoutContract.LayoutEvent.LayoutVariantSwiped(
                        page,
                    ),
                )
            }
        }
        LaunchedEffect(key1 = offerState.targetOfferIndex) {
            coroutineScope.launch {
                if (offerState.targetOfferIndex != (pagerState.currentPage)) {
                    canScroll = false
                    pagerState.animateScrollToPage(offerState.targetOfferIndex)
                    onEventSent(LayoutContract.LayoutEvent.SetCurrentOffer(offerState.targetOfferIndex))
                    canScroll = true
                    // requestFocus only works a single time so we need to clear focus and request it again after delay
                    // this is because the focus Active state is maintained and not automatically set to Inactive
                    // see: androidx.compose.ui.focus.FocusTransactions.kt#64
                    focusManager.clearFocus(true)
                    delay(10)
                    focusRequester.requestFocus()
                }
            }
        }

        // Calculate the content padding and page spacing that will be applied
        val contentPadding = getPeekThroughDimension(
            breakpointIndex = breakpointIndex,
            viewWidth = viewWidth,
            peekThroughSizeItems = model.peekThroughSizeUiModel,
            viewableItems = viewableItems,
        )
        val pageSpacing = container.gap ?: 0.dp

        // Get the layout direction for calculations
        val layoutDirection = LocalLayoutDirection.current

        Box(
            modifier = Modifier
                // A one-pixel row above the offer for the position announcement: composed first so screen readers read
                // it first, and outside the offer, which would otherwise cover it and drop it from the accessibility tree.
                .padding(top = with(LocalDensity.current) { 1.toDp() }),
        ) {
            OfferPositionAnnouncement(
                text = getAccessibilityDescription(offerState),
                focusRequester = focusRequester,
                modifier = Modifier.offset { IntOffset(0, -1) },
            )
            SubcomposeLayout(
                modifier = Modifier.fillMaxWidth().boundedWidthWhenUnbounded(),
            ) { constraints ->
                // Calculate the actual available width for each page content
                val totalHorizontalPadding = (
                    contentPadding.calculateStartPadding(layoutDirection) +
                        contentPadding.calculateEndPadding(layoutDirection)
                    ).toPx()
                val totalPageSpacing = (pageSpacing * (viewableItems - 1)).toPx()
                val availableWidthForContent = calculateAvailableWidthForContent(
                    maxWidth = constraints.maxWidth,
                    totalHorizontalPaddingPx = totalHorizontalPadding,
                    totalPageSpacingPx = totalPageSpacing,
                    viewableItems = viewableItems,
                )

                val pageWidth = availableWidthForContent.toInt()
                // Preserve the parent's height mode so percentage heights still wrap when it is unbounded.
                val preMeasureConstraints = constraints.copy(minWidth = pageWidth, maxWidth = pageWidth)

                var tallestPageHeight = 0
                for (pageIndex in 0 until pagerState.pageCount) {
                    val subcomposables = subcompose(pageIndex) {
                        factory.CreateComposable(
                            model = LayoutSchemaUiModel.MarketingUiModel(true),
                            modifier = Modifier,
                            isPressed = isPressed,
                            offerState = offerState.copy(currentOfferIndex = pageIndex, viewableItems = viewableItems),
                            isDarkModeEnabled = isDarkModeEnabled,
                            breakpointIndex = breakpointIndex,
                        ) { event -> }
                    }

                    val placeable = subcomposables.firstOrNull()?.measure(preMeasureConstraints)
                    tallestPageHeight = maxOf(tallestPageHeight, placeable?.height ?: 0)
                }

                val equalizedHeight = tallestPageHeight
                val pagerPlaceable = subcompose(pagerState) {
                    HorizontalPager(
                        modifier = modifierFactory
                            .createModifier(
                                modifierPropertiesList = model.ownModifiers,
                                conditionalTransitionModifier = model.conditionalTransitionModifiers,
                                breakpointIndex = breakpointIndex,
                                isPressed = isPressed,
                                isDarkModeEnabled = isDarkModeEnabled,
                                offerState = offerState,
                            )
                            .then(Modifier)
                            .onSizeChanged {
                                viewWidth = it.width
                            },
                        verticalAlignment = BiasAlignment.Vertical(
                            container.alignmentBias,
                        ),
                        state = pagerState,
                        pageSize = carouselPageSize(viewableItems),
                        contentPadding = getPeekThroughDimension(
                            breakpointIndex = breakpointIndex,
                            viewWidth = viewWidth,
                            peekThroughSizeItems = model.peekThroughSizeUiModel,
                            viewableItems = viewableItems,
                        ),
                        pageSpacing = container.gap ?: 0.dp,
                        flingBehavior = PagerDefaults.flingBehavior(
                            state = pagerState,
                            pagerSnapDistance = PagerSnapDistance.atMost(viewableItems),
                        ),
                        userScrollEnabled = canScroll,
                    ) { page ->
                        factory.CreateComposable(
                            model = LayoutSchemaUiModel.MarketingUiModel(),
                            modifier = Modifier.layout { measurable, incomingConstraints ->
                                val placeable = measurable.measure(
                                    incomingConstraints.fixedCarouselPageHeight(equalizedHeight),
                                )
                                layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
                            },
                            isPressed = isPressed,
                            offerState = offerState.copy(currentOfferIndex = page, viewableItems = viewableItems),
                            isDarkModeEnabled = isDarkModeEnabled,
                            breakpointIndex = breakpointIndex,
                        ) { event ->
                            coroutineScope.launch {
                                if (event is LayoutContract.LayoutEvent.ResponseOptionSelected) {
                                    // Only progress to next offer if viewableItems is 1
                                    if (viewableItems == DEFAULT_VIEWABLE_ITEMS) {
                                        onEventSent(event.copy(shouldProgress = true))
                                    } else {
                                        onEventSent(event)
                                    }
                                } else {
                                    onEventSent(event)
                                }
                            }
                        }
                    }
                }.first().measure(constraints)

                layout(pagerPlaceable.width, pagerPlaceable.height) {
                    pagerPlaceable.placeRelative(0, 0)
                }
            }
            LaunchedEffect(key1 = Unit) {
                onEventSent(
                    LayoutContract.LayoutEvent.FirstOfferLoaded,
                )
            }
        }
    }
}

// Use the pager's actual page width: width and height share space in Compose Constraints.
internal fun Constraints.fixedCarouselPageHeight(measuredHeight: Int): Constraints {
    val height = measuredHeight.coerceIn(minHeight, maxHeight).coerceAtMost(Constraints.Infinity - 1)
    return Constraints.fitPrioritizingWidth(minWidth, maxWidth, height, height)
}

@Composable
internal fun getPeekThroughDimension(
    breakpointIndex: Int,
    viewWidth: Int,
    peekThroughSizeItems: ImmutableList<PeekThroughSizeUiModel>,
    viewableItems: Int,
): PaddingValues = remember(breakpointIndex, viewWidth, viewableItems) {
    if (peekThroughSizeItems.isEmpty()) {
        PaddingValues(0.dp)
    } else {
        // Coerce into range rather than only clamping the upper bound, so an unexpected
        // negative breakpoint index (e.g. from a malformed breakpoints payload) can never
        // index out of bounds.
        val peekThroughBreakpointIndex = breakpointIndex.coerceIn(0, peekThroughSizeItems.size - 1)
        val transformedPeekThroughSize = when (val peekThroughSize = peekThroughSizeItems[peekThroughBreakpointIndex]) {
            is PeekThroughSizeUiModel.Fixed -> peekThroughSize.value.dp

            is PeekThroughSizeUiModel.Percentage ->
                (viewWidth.toFloat() * (peekThroughSize.value / 100)).dp
        }
            // Defensive clamp: PaddingValues/HorizontalPager require non-negative padding.
            .coerceAtLeast(0.dp)
        PaddingValues(
            start = transformedPeekThroughSize,
            end = transformedPeekThroughSize,
        )
    }
}

/**
 * Computes the width available to a single page's content once peek-through padding and
 * inter-page spacing are accounted for.
 *
 * A peek-through size at the edge of its valid range (e.g. a 100% peek-through, or a very
 * large fixed value) can make the combined padding meet or exceed [maxWidth]. Coercing the
 * result to a minimum of zero keeps it a valid width that can be fed into [androidx.compose.ui.unit.Constraints],
 * which throws if given a negative value, instead of crashing composition.
 */
internal fun calculateAvailableWidthForContent(
    maxWidth: Int,
    totalHorizontalPaddingPx: Float,
    totalPageSpacingPx: Float,
    viewableItems: Int,
): Float = ((maxWidth - totalHorizontalPaddingPx - totalPageSpacingPx) / viewableItems).coerceAtLeast(0f)

private fun carouselPageSize(viewableItems: Int) = object : PageSize {
    override fun Density.calculateMainAxisPageSize(availableSpace: Int, pageSpacing: Int): Int =
        availableSpace / viewableItems
}

private fun getAccessibilityDescription(offerState: OfferUiState): String = ACCESSIBILITY_READOUT_TEXT.format(
    ceil((offerState.currentOfferIndex + 1).toDouble() / offerState.viewableItems).toInt(),
    ceil((offerState.lastOfferIndex + 1).toDouble() / offerState.viewableItems).toInt(),
)
