package com.rokt.roktux.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import coil3.ImageLoader
import com.rokt.modelmapper.uimodel.DataImageTransition
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun boundedCarouselPage(page: Int, pageCount: Int): Int? =
    if (pageCount > 0) page.coerceIn(0, pageCount - 1) else null

@OptIn(ExperimentalComposeUiApi::class)
internal class DataImageCarouselComponent(
    private val factory: LayoutUiModelFactory,
    private val modifierFactory: ModifierFactory,
) : ComposableComponent<LayoutSchemaUiModel.DataImageCarouselUiModel> {
    @Composable
    override fun Render(
        model: LayoutSchemaUiModel.DataImageCarouselUiModel,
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
        // State is stored from 1 to n, but the pager starts from 0
        val carouselPosition = (offerState.customState[model.customStateKey] ?: 1) - 1
        val context = LocalContext.current
        val imageLoader = LocalLayoutComponent.current[ImageLoader::class.java]
        val carouselImages = remember(model.images, isDarkModeEnabled) {
            model.images
                .asSequence()
                .mapNotNull { (key, image) ->
                    val url = if (isDarkModeEnabled) image.darkUrl else image.lightUrl
                    if (!url.isNullOrBlank()) {
                        Triple(key, image, url)
                    } else {
                        null
                    }
                }
                .sortedBy { it.first }
                .map { (_, image, url) -> image to url }
                .toList()
        }

        val isPreRenderMeasure = LocalPreRenderMeasure.current
        val maxEdgePx = resolveMaxImageDecodeDimensionPx(context)
        if (!isPreRenderMeasure) {
            LaunchedEffect(context, imageLoader, carouselImages, maxEdgePx) {
                carouselImages.take(MAX_CAROUSEL_PREFETCH_IMAGES).forEach { (_, url) ->
                    launch {
                        val request = buildBoundedImageRequest(
                            context = context,
                            imageLoader = imageLoader,
                            url = url,
                            maxEdgePx = maxEdgePx,
                        )
                        imageLoader.execute(request)
                    }
                }
            }
        }

        if (carouselImages.isNotEmpty()) {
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
                    .then(modifier),
                contentAlignment = BiasAlignment(container.arrangementBias, container.alignmentBias),
            ) {
                val pagerState = rememberPagerState { carouselImages.size }
                if (!isPreRenderMeasure) {
                    LaunchedEffect(Unit) {
                        onEventSent(
                            LayoutContract.LayoutEvent.SetCustomState(
                                model.customStateKey,
                                carouselPosition.coerceAtLeast(0) + 1,
                            ),
                        )
                        // Skip auto-scroll if duration is 0 or negative (useful for tests)
                        if (model.duration > 0) {
                            while (true) {
                                delay(model.duration)
                                val count = pagerState.pageCount
                                val current = boundedCarouselPage(pagerState.currentPage, count) ?: break
                                val pagePosition = if (current == count - 1) 0 else current + 1
                                pagerState.scrollToPage(pagePosition)
                                val selectedPage = boundedCarouselPage(
                                    page = pagerState.currentPage,
                                    pageCount = pagerState.pageCount,
                                ) ?: break
                                onEventSent(
                                    LayoutContract.LayoutEvent.SetCustomState(
                                        model.customStateKey,
                                        selectedPage + 1,
                                    ),
                                )
                            }
                        }
                    }
                }
                var maxPageHeight by remember(carouselImages) { mutableStateOf(0) }
                val currentPage = pagerState.currentPage.coerceIn(0, carouselImages.lastIndex)
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.boundedWidthWhenUnbounded(),
                    flingBehavior = PagerDefaults.flingBehavior(
                        state = pagerState,
                        snapAnimationSpec = tween(),
                    ),
                    userScrollEnabled = false,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { coordinates ->
                                val height = coordinates.size.height
                                if (height > maxPageHeight) {
                                    maxPageHeight = height
                                }
                            }
                            .then(
                                if (maxPageHeight > 0) {
                                    Modifier.height(with(LocalDensity.current) { maxPageHeight.toDp() })
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        val duration =
                            model.transition?.settings?.durationMillis(model.transition?.type)?.toInt() ?: 300
                        AnimatedContent(
                            targetState = carouselImages[currentPage].first,
                            transitionSpec = {
                                if (model.transition?.type == DataImageTransition.Type.FadeInOut) {
                                    fadeIn(animationSpec = tween<Float>(durationMillis = duration)) togetherWith
                                        fadeOut(animationSpec = tween<Float>(durationMillis = duration))
                                } else {
                                    slideInHorizontally(
                                        animationSpec = tween(durationMillis = duration, easing = FastOutSlowInEasing),
                                        initialOffsetX = { fullWidth -> fullWidth },
                                    ) togetherWith slideOutHorizontally(
                                        animationSpec = tween(durationMillis = duration, easing = FastOutSlowInEasing),
                                        targetOffsetX = { fullWidth -> -fullWidth },
                                    )
                                }
                            },
                        ) { image ->
                            image?.let {
                                factory.CreateComposable(
                                    model = image,
                                    modifier = Modifier.fillMaxWidth(),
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
                if (pagerState.pageCount > 1) {
                    val wrapperContainer = modifierFactory.createContainerUiProperties(
                        containerProperties = model.progressIndicatorContainer?.containerProperties,
                        index = breakpointIndex,
                        isPressed = isPressed,
                    )
                    val selfAlignment =
                        wrapperContainer.selfAlignmentBias?.let { Modifier.align(BiasAlignment(0f, it)) }
                            ?: Modifier.align(Alignment.BottomCenter)
                    if (model.indicator?.show ?: false) {
                        Row(
                            modifier = modifierFactory
                                .createModifier(
                                    modifierPropertiesList = model.progressIndicatorContainer?.ownModifiers,
                                    conditionalTransitionModifier = model.progressIndicatorContainer?.conditionalTransitionModifiers,
                                    breakpointIndex = breakpointIndex,
                                    isPressed = isPressed,
                                    isDarkModeEnabled = isDarkModeEnabled,
                                    offerState = offerState,
                                )
                                .then(selfAlignment)
                                .semantics(mergeDescendants = true) {}
                                .clearAndSetSemantics {
                                    hideFromAccessibility()
                                },
                            horizontalArrangement = wrapperContainer.horizontalArrangement,
                            verticalAlignment = BiasAlignment.Vertical(
                                wrapperContainer.alignmentBias,
                            ),
                        ) {
                            for (index in 0 until pagerState.pageCount) {
                                var needsAnimation = false
                                val defaultIndicator = model.indicatorStyle
                                if (defaultIndicator != null) {
                                    val indicator: LayoutSchemaUiModel.ProgressIndicatorItemUiModel = when {
                                        index < carouselPosition -> {
                                            model.seenIndicator ?: defaultIndicator
                                        }

                                        index == carouselPosition -> {
                                            // A negative duration must not reach the progress animation below,
                                            // similar in spirit to auto-scroll's own guard above. Unlike that
                                            // guard (duration > 0), this uses duration >= 0: a duration of 0
                                            // still animates the active indicator (it just does so instantly),
                                            // matching existing behavior; only a negative value disables it.
                                            needsAnimation = model.duration >= 0
                                            model.activeIndicator ?: model.seenIndicator ?: defaultIndicator
                                        }

                                        else -> {
                                            defaultIndicator
                                        }
                                    }
                                    val indicatorContainerProperty = modifierFactory.createContainerUiProperties(
                                        containerProperties = indicator.containerProperties,
                                        index = breakpointIndex,
                                        isPressed = isPressed,
                                        baseProperties = defaultIndicator.containerProperties,
                                    )
                                    var childModifier: Modifier = Modifier
                                    indicatorContainerProperty.weight?.let {
                                        childModifier = childModifier.then(Modifier.weight(it))
                                    }
                                    CarouselIndicatorItemComponent(
                                        modifier = childModifier,
                                        model = indicator,
                                        baseModel = defaultIndicator,
                                        isPressed = isPressed,
                                        isDarkModeEnabled = isDarkModeEnabled,
                                        breakpointIndex = breakpointIndex,
                                        needsAnimation = needsAnimation,
                                        offerState = offerState,
                                        duration = model.duration.toInt(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else if (!isPreRenderMeasure) {
            LaunchedEffect(Unit) {
                onEventSent(
                    LayoutContract.LayoutEvent.SetCustomState(
                        model.customStateKey,
                        -1,
                    ),
                )
            }
        }
    }

    @Composable
    fun CarouselIndicatorItemComponent(
        model: LayoutSchemaUiModel.ProgressIndicatorItemUiModel?,
        baseModel: LayoutSchemaUiModel.ProgressIndicatorItemUiModel,
        offerState: OfferUiState,
        isPressed: Boolean,
        isDarkModeEnabled: Boolean,
        breakpointIndex: Int,
        needsAnimation: Boolean,
        duration: Int,
        modifier: Modifier = Modifier,
    ) {
        Box(
            modifier = modifierFactory
                .createModifier(
                    modifierPropertiesList = model?.ownModifiers,
                    conditionalTransitionModifier = model?.conditionalTransitionModifiers,
                    breakpointIndex = breakpointIndex,
                    isPressed = isPressed,
                    isDarkModeEnabled = isDarkModeEnabled,
                    offerState = offerState,
                    basePropertiesList = baseModel.ownModifiers,
                )
                .then(modifier).then(
                    if (needsAnimation) {
                        Modifier.background(Color.LightGray)
                    } else {
                        Modifier
                    },
                )
                .semantics(mergeDescendants = true) { },
        ) {
            if (needsAnimation) {
                var progress by remember { mutableFloatStateOf(0f) }
                val animatedWidth by animateFloatAsState(
                    targetValue = progress,
                    animationSpec = tween(duration, easing = LinearEasing),
                    label = "storyProgress",
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedWidth)
                        .then(
                            modifierFactory
                                .createModifier(
                                    modifierPropertiesList = model?.ownModifiers,
                                    conditionalTransitionModifier = model?.conditionalTransitionModifiers,
                                    breakpointIndex = breakpointIndex,
                                    isPressed = isPressed,
                                    isDarkModeEnabled = isDarkModeEnabled,
                                    offerState = offerState,
                                    basePropertiesList = baseModel.ownModifiers,
                                )
                                .animateContentSize()
                                .semantics(mergeDescendants = true) { },
                        ),
                ) {
                    if (!LocalPreRenderMeasure.current) {
                        LaunchedEffect(Unit) {
                            progress = 1f
                        }
                    }
                }
            }
        }
    }
}
