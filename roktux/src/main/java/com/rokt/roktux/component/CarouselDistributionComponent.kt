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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.uimodel.PeekThroughSizeUiModel
import com.rokt.modelmapper.utils.DEFAULT_VIEWABLE_ITEMS
import com.rokt.modelmapper.utils.MAX_SLOTS_PER_PLUGIN
import com.rokt.roktux.di.layout.LocalLayoutComponent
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
        val pageCount = offerState.lastOfferIndex.coerceIn(-1, MAX_SLOTS_PER_PLUGIN - 1) + 1
        val pagerState = rememberPagerState { pageCount }
        var canScroll by remember { mutableStateOf(true) }
        var hasComposedPager by remember { mutableStateOf(false) }
        val focusManager = LocalFocusManager.current
        val focusRequester = remember { FocusRequester() }
        val coroutineScope = rememberCoroutineScope()
        val viewableItems = getViewableItems(
            breakpointIndex = breakpointIndex,
            viewableItemsList = model.viewableItems,
            lastOfferIndex = (pageCount - 1).coerceAtLeast(0),
        )
        onEventSent(LayoutContract.LayoutEvent.ViewableItemsChanged(viewableItems))
        val container = modifierFactory.createContainerUiProperties(
            containerProperties = model.containerProperties,
            index = breakpointIndex,
            isPressed = isPressed,
        )
        LaunchedEffect(pagerState, hasComposedPager) {
            if (hasComposedPager) {
                snapshotFlow { pagerState.currentPage }.collect { page ->
                    onEventSent(
                        LayoutContract.LayoutEvent.LayoutVariantSwiped(
                            page,
                        ),
                    )
                }
            }
        }
        LaunchedEffect(key1 = offerState.targetOfferIndex) {
            coroutineScope.launch {
                val targetPage = offerState.targetOfferIndex.coerceIn(0, (pagerState.pageCount - 1).coerceAtLeast(0))
                if (pagerState.pageCount > 0 && targetPage != pagerState.currentPage) {
                    canScroll = false
                    pagerState.animateScrollToPage(targetPage)
                    onEventSent(LayoutContract.LayoutEvent.SetCurrentOffer(targetPage))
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

        val pageSpacing = (container.gap ?: 0.dp).coerceAtLeast(0.dp)
        val probeImageBudget = LocalLayoutComponent.current.preRenderMeasureImageBudget
        val pagerModifier = modifierFactory.createModifier(
            modifierPropertiesList = model.ownModifiers,
            conditionalTransitionModifier = model.conditionalTransitionModifiers,
            breakpointIndex = breakpointIndex,
            isPressed = isPressed,
            isDarkModeEnabled = isDarkModeEnabled,
            offerState = offerState,
        )

        // Get the layout direction for calculations
        val layoutDirection = LocalLayoutDirection.current

        Box(
            modifier = Modifier
                // Reserve a pixel for the position announcement above the offer so screen readers find it first
                // and the offer cannot cover it.
                .padding(top = with(LocalDensity.current) { 1.toDp() }),
        ) {
            OfferPositionAnnouncement(
                text = getAccessibilityDescription(offerState),
                focusRequester = focusRequester,
                modifier = Modifier.offset { IntOffset(0, -1) },
            )
            SubcomposeLayout(
                modifier = Modifier.fillMaxWidth().boundedWidthWhenUnbounded().then(pagerModifier),
            ) { constraints ->
                val contentPadding = getPeekThroughDimension(
                    breakpointIndex = breakpointIndex,
                    peekThroughSizeItems = model.peekThroughSizeUiModel,
                    maxWidth = constraints.maxWidth,
                    viewableItems = viewableItems,
                    pageSpacing = pageSpacing,
                )
                val totalHorizontalPadding = contentPadding.calculateStartPadding(layoutDirection).roundToPx() +
                    contentPadding.calculateEndPadding(layoutDirection).roundToPx()
                val availableSpace = constraints.maxWidth - totalHorizontalPadding
                if (availableSpace <= 0) {
                    return@SubcomposeLayout layout(constraints.minWidth, constraints.minHeight) {}
                }
                val pageWidth = carouselPageWidth(availableSpace, viewableItems)
                val preMeasureConstraints = constraints.carouselPageProbeConstraints(pageWidth)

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
                        ) {}
                    }

                    val placeable = subcomposables.firstOrNull()?.measure(preMeasureConstraints)
                    tallestPageHeight = maxOf(tallestPageHeight, placeable?.height ?: 0)
                }

                val equalizedHeight = tallestPageHeight
                val probeBudgetExhausted = probeImageBudget.hasOmittedImages
                if (!hasComposedPager) {
                    hasComposedPager = true
                }
                val pagerPlaceable = subcompose(pagerState) {
                    HorizontalPager(
                        verticalAlignment = BiasAlignment.Vertical(
                            container.alignmentBias,
                        ),
                        state = pagerState,
                        pageSize = carouselPageSize(viewableItems),
                        contentPadding = contentPadding,
                        pageSpacing = pageSpacing,
                        flingBehavior = PagerDefaults.flingBehavior(
                            state = pagerState,
                            pagerSnapDistance = PagerSnapDistance.atMost(viewableItems),
                        ),
                        userScrollEnabled = canScroll,
                    ) { page ->
                        factory.CreateComposable(
                            model = LayoutSchemaUiModel.MarketingUiModel(),
                            modifier = Modifier.layout { measurable, incomingConstraints ->
                                val pageConstraints = if (probeBudgetExhausted) {
                                    incomingConstraints.minCarouselPageHeight(equalizedHeight)
                                } else {
                                    incomingConstraints.fixedCarouselPageHeight(equalizedHeight)
                                }
                                val placeable = measurable.measure(pageConstraints)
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
            LaunchedEffect(key1 = hasComposedPager) {
                if (hasComposedPager) {
                    onEventSent(
                        LayoutContract.LayoutEvent.FirstOfferLoaded,
                    )
                }
            }
        }
    }
}

// Use the pager's actual page width: width and height share space in Compose Constraints.
internal fun Constraints.fixedCarouselPageHeight(measuredHeight: Int): Constraints {
    val height = measuredHeight.coerceIn(minHeight, maxHeight).coerceAtMost(Constraints.Infinity - 1)
    return Constraints.fitPrioritizingWidth(minWidth, maxWidth, height, height)
}

internal fun Constraints.minCarouselPageHeight(measuredHeight: Int): Constraints {
    val minH = measuredHeight.coerceIn(minHeight, maxHeight).coerceAtMost(Constraints.Infinity - 1)
    return Constraints.fitPrioritizingWidth(minWidth, maxWidth, minH, maxHeight)
}

internal fun Density.getPeekThroughDimension(
    breakpointIndex: Int,
    peekThroughSizeItems: ImmutableList<PeekThroughSizeUiModel>,
    maxWidth: Int,
    viewableItems: Int,
    pageSpacing: Dp,
): PaddingValues {
    if (peekThroughSizeItems.isEmpty()) return PaddingValues(0.dp)

    val index = breakpointIndex.coerceIn(0, peekThroughSizeItems.lastIndex)
    val size = peekThroughSizeItems[index]
    // Keep the existing percentage inset for layouts where it fits.
    val requested = when (size) {
        is PeekThroughSizeUiModel.Fixed -> size.value.dp
        is PeekThroughSizeUiModel.Percentage -> (maxWidth * (size.value / 100)).dp
    }
    // Leave room for rounded spacing and at least one pixel per visible page, and bound
    // peek-through against the actual page width so HorizontalPager stays within the
    // mapper's simultaneous page window (viewableItems + 2 for fixed, + 3 for percentage).
    val spacingPx = pageSpacing.roundToPx().coerceAtLeast(0).toLong()
    val pageBudget = viewableItems + spacingPx * (viewableItems - 1)
    val maxPaddingPx = (maxWidth - pageBudget).coerceAtLeast(0L) / 2
    val requestedPx = requested.toPx()
    val fitsViewport = requestedPx.isFinite() && requestedPx >= 0f && requestedPx < maxPaddingPx + 0.5f
    if (!fitsViewport) return PaddingValues(0.dp)
    val paddingPx = requested.roundToPx().toLong()
    val pageWidth = carouselPageWidth((maxWidth.toLong() - 2L * paddingPx).toInt(), viewableItems).toLong()
    val stride = pageWidth + spacingPx
    val fitsPageWindow = when (size) {
        is PeekThroughSizeUiModel.Fixed ->
            pageWidth > 0L &&
                2L * paddingPx <= pageWidth &&
                maxWidth.toLong() <= (viewableItems.toLong() + 1L) * stride

        is PeekThroughSizeUiModel.Percentage ->
            pageWidth > 0L &&
                paddingPx <= pageWidth &&
                maxWidth.toLong() <= (viewableItems.toLong() + 2L) * stride
    }
    val padding = if (fitsPageWindow) requested else 0.dp
    return PaddingValues(start = padding, end = padding)
}

// Keep the height limit (including unbounded height) without imposing a container minimum on the offer.
internal fun Constraints.carouselPageProbeConstraints(pageWidth: Int): Constraints =
    copy(minWidth = pageWidth, maxWidth = pageWidth, minHeight = 0)

// Match the pager's sizing: padding reduces the viewport, and spacing separates pages after sizing.
// Keep positive viewports at least 1 px wide so HorizontalPager never enters a zero-stride fill loop.
internal fun carouselPageWidth(availableSpace: Int, viewableItems: Int): Int =
    if (availableSpace <= 0) 0 else (availableSpace / viewableItems).coerceAtLeast(1)

private fun carouselPageSize(viewableItems: Int) = object : PageSize {
    override fun Density.calculateMainAxisPageSize(availableSpace: Int, pageSpacing: Int): Int =
        carouselPageWidth(availableSpace, viewableItems).coerceAtLeast(1)
}

private fun getAccessibilityDescription(offerState: OfferUiState): String {
    val effectiveViewableItems = offerState.viewableItems.coerceAtLeast(DEFAULT_VIEWABLE_ITEMS)
    val boundedOfferCount = offerState.lastOfferIndex.coerceIn(-1, MAX_SLOTS_PER_PLUGIN - 1) + 1
    val boundedCurrentOfferIndex = offerState.currentOfferIndex.coerceIn(0, (boundedOfferCount - 1).coerceAtLeast(0))
    return ACCESSIBILITY_READOUT_TEXT.format(
        ceil((boundedCurrentOfferIndex + 1).toDouble() / effectiveViewableItems).toInt(),
        ceil(boundedOfferCount.toDouble() / effectiveViewableItems).toInt(),
    )
}
