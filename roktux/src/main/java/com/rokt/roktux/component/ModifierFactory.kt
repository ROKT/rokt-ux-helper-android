package com.rokt.roktux.component

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.os.Build
import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import androidx.compose.animation.animateColor
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.AnimationVector4D
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateInt
import androidx.compose.animation.core.animateValue
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.times
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.resolveDefaults
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toIntSize
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.BitmapImage
import coil3.DrawableImage
import coil3.Image
import coil3.ImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.bitmapConfig
import coil3.request.maxBitmapSize
import coil3.size.Dimension
import coil3.size.Precision
import com.rokt.modelmapper.mappers.MAX_BLUR_RADIUS_DP
import com.rokt.modelmapper.mappers.boundSpacingDp
import com.rokt.modelmapper.mappers.transformSize
import com.rokt.modelmapper.uimodel.ArrangementUiModel
import com.rokt.modelmapper.uimodel.BaseModifierProperties
import com.rokt.modelmapper.uimodel.BaseTextStylingUiProperties
import com.rokt.modelmapper.uimodel.BorderStyleUiModel
import com.rokt.modelmapper.uimodel.ConditionalStyleState
import com.rokt.modelmapper.uimodel.ConditionalTransitionModifier
import com.rokt.modelmapper.uimodel.ConditionalTransitionTextStyling
import com.rokt.modelmapper.uimodel.ContainerProperties
import com.rokt.modelmapper.uimodel.ContainerUiProperties
import com.rokt.modelmapper.uimodel.HeightUiModel
import com.rokt.modelmapper.uimodel.ModifierProperties
import com.rokt.modelmapper.uimodel.StateBlock
import com.rokt.modelmapper.uimodel.TextStyleUiState
import com.rokt.modelmapper.uimodel.TextStylingUiProperties
import com.rokt.modelmapper.uimodel.TextUiTransform
import com.rokt.modelmapper.uimodel.ThemeColorUiModel
import com.rokt.modelmapper.uimodel.TransitionModifierProperties
import com.rokt.modelmapper.uimodel.TransitionTextStylingUiProperties
import com.rokt.modelmapper.uimodel.WidthUiModel
import com.rokt.modelmapper.utils.boundTextFontSize
import com.rokt.modelmapper.utils.boundTextLetterSpacing
import com.rokt.modelmapper.utils.boundTextLineHeight
import com.rokt.roktux.di.layout.LocalFontFamilyProvider
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import android.graphics.Rect as AndroidRect
import coil3.size.Size as CoilSize

@Immutable
internal enum class BorderCornerRadiusMode {
    All,
    Top,
    Bottom,
}

@Immutable
internal class ModifierFactory {

    @SuppressLint("ComposeUnstableReceiver")
    @Composable
    fun createModifier(
        modifierPropertiesList: ImmutableList<StateBlock<ModifierProperties>>?,
        conditionalTransitionModifier: ConditionalTransitionModifier?,
        breakpointIndex: Int,
        isPressed: Boolean,
        isDarkModeEnabled: Boolean,
        offerState: OfferUiState,
        basePropertiesList: ImmutableList<StateBlock<ModifierProperties>>? = null,
        borderCornerRadiusMode: BorderCornerRadiusMode? = null,
    ): Modifier {
        val context = LocalContext.current
        val layoutComponent = LocalLayoutComponent.current
        val imageLoader = layoutComponent[ImageLoader::class.java]
        val backgroundImageMemory = layoutComponent.backgroundImageMemory
        val blurLayerBudget = layoutComponent.blurLayerBudget
        val isPreRenderMeasure = LocalPreRenderMeasure.current
        val transitionStyleState = evaluateState(
            predicates = conditionalTransitionModifier?.predicates,
            breakpointIndex = breakpointIndex,
            isDarkModeEnabled = isDarkModeEnabled,
            offerState = offerState,
        )
        return if (transitionStyleState != null && conditionalTransitionModifier != null) {
            val transitionData = updateTransitionData(
                modifierPropertiesList = modifierPropertiesList,
                breakpointIndex = breakpointIndex,
                isPressed = isPressed,
                isDarkModeEnabled = isDarkModeEnabled,
                transitionModifier = conditionalTransitionModifier.modifier,
                transitionDuration = conditionalTransitionModifier.duration,
                transitionStyleState = transitionStyleState,
            )
            Modifier.applyProperties(
                transitionData,
                isDarkModeEnabled,
                context,
                imageLoader,
                backgroundImageMemory,
                blurLayerBudget,
                borderCornerRadiusMode,
                allowBackgroundImage = !isPreRenderMeasure,
                allowBlur = !isPreRenderMeasure,
            )
        } else {
            remember(
                modifierPropertiesList,
                breakpointIndex,
                isPressed,
                isDarkModeEnabled,
                basePropertiesList,
                borderCornerRadiusMode,
                isPreRenderMeasure,
                context,
                imageLoader,
                backgroundImageMemory,
                blurLayerBudget,
            ) {
                val modifierProperty =
                    createModifierProperties(isPressed, breakpointIndex, modifierPropertiesList, basePropertiesList)
                Modifier.applyProperties(
                    modifierProperty,
                    isDarkModeEnabled,
                    context,
                    imageLoader,
                    backgroundImageMemory,
                    blurLayerBudget,
                    borderCornerRadiusMode,
                    allowBackgroundImage = !isPreRenderMeasure,
                    allowBlur = !isPreRenderMeasure,
                )
            }
        }
    }

    @Composable
    fun updateTransitionData(
        modifierPropertiesList: ImmutableList<StateBlock<ModifierProperties>>?,
        breakpointIndex: Int,
        isPressed: Boolean,
        isDarkModeEnabled: Boolean,
        transitionModifier: ModifierProperties,
        transitionDuration: Int,
        transitionStyleState: ConditionalStyleState,
    ): TransitionModifierProperties {
        val modifierProperty =
            createModifierProperties(isPressed, breakpointIndex, modifierPropertiesList)
        val transition = updateTransition(transitionStyleState, label = "transitionStyle state")

        val backgroundColor = transition.animateColor({ tween(transitionDuration) }, label = "color") { state ->
            when (state) {
                ConditionalStyleState.Normal -> modifierProperty.backgroundColor?.let {
                    getUiThemeColor(
                        it,
                        isDarkModeEnabled,
                    )
                }

                ConditionalStyleState.Transition ->
                    transitionModifier.backgroundColor?.let {
                        getUiThemeColor(
                            it,
                            isDarkModeEnabled,
                        )
                    } ?: modifierProperty.backgroundColor?.let {
                        getUiThemeColor(
                            it,
                            isDarkModeEnabled,
                        )
                    }
            } ?: Color.Unspecified
        }

        val padding: State<PaddingValues?> =
            transition.animateValue(paddingToVector, { tween(transitionDuration) }, label = "padding") { state ->
                when (state) {
                    ConditionalStyleState.Normal -> modifierProperty.padding
                    ConditionalStyleState.Transition -> transitionModifier.padding ?: modifierProperty.padding
                }
            }

        val margin: State<PaddingValues?> =
            transition.animateValue(paddingToVector, { tween(transitionDuration) }, label = "margin") { state ->
                when (state) {
                    ConditionalStyleState.Normal -> modifierProperty.margin
                    ConditionalStyleState.Transition -> transitionModifier.margin ?: modifierProperty.margin
                }
            }

        val offset = transition.animateValue(
            DpOffset.VectorConverter,
            {
                tween(transitionDuration)
            },
            label = "offset",
        ) { state ->
            when (state) {
                ConditionalStyleState.Normal -> modifierProperty.offset

                ConditionalStyleState.Transition ->
                    transitionModifier.offset ?: modifierProperty.offset
            } ?: DpOffset(Dp.Hairline, Dp.Hairline)
        }

        val minWidth = transition.animateDp({ tween(transitionDuration) }, label = "minWidth") { state ->
            when (state) {
                ConditionalStyleState.Normal -> modifierProperty.minWidth

                ConditionalStyleState.Transition ->
                    transitionModifier.minWidth
            } ?: Dp.Hairline
        }

        val minHeight = transition.animateDp({ tween(transitionDuration) }, label = "minHeight") { state ->
            when (state) {
                ConditionalStyleState.Normal -> modifierProperty.minHeight

                ConditionalStyleState.Transition ->
                    transitionModifier.minHeight ?: modifierProperty.minHeight
            } ?: Dp.Hairline
        }

        val maxWidth = transition.animateDp({ tween(transitionDuration) }, label = "maxWidth") { state ->
            when (state) {
                ConditionalStyleState.Normal -> modifierProperty.maxWidth

                ConditionalStyleState.Transition ->
                    transitionModifier.maxWidth ?: modifierProperty.maxWidth
            } ?: Dp.Hairline
        }

        val maxHeight = transition.animateDp({ tween(transitionDuration) }, label = "maxHeight") { state ->
            when (state) {
                ConditionalStyleState.Normal -> modifierProperty.maxHeight ?: Dp.Hairline

                ConditionalStyleState.Transition ->
                    transitionModifier.maxHeight ?: modifierProperty.maxHeight
            } ?: Dp.Hairline
        }

        val height: State<HeightUiModel?> =
            transition.animateValue(heightToVectorConverter, { tween(transitionDuration) }, label = "height") { state ->
                when (state) {
                    ConditionalStyleState.Normal -> modifierProperty.height
                    ConditionalStyleState.Transition -> transitionModifier.height ?: modifierProperty.height
                }
            }

        val width: State<WidthUiModel?> =
            transition.animateValue(widthToVectorConverter, { tween(transitionDuration) }, label = "width") { state ->
                when (state) {
                    ConditionalStyleState.Normal -> modifierProperty.width
                    ConditionalStyleState.Transition -> transitionModifier.width ?: modifierProperty.width
                }
            }
        val rotation = transition.animateFloat({ tween(transitionDuration) }, label = "rotation") { state ->
            when (state) {
                ConditionalStyleState.Normal -> modifierProperty.rotateZ

                ConditionalStyleState.Transition ->
                    transitionModifier.rotateZ ?: modifierProperty.rotateZ
            } ?: Float.MIN_VALUE
        }

        val hasBlur = rememberUpdatedState(
            modifierProperty.blurRadius != null || transitionModifier.blurRadius != null,
        )
        val animatedBlurRadius = transition.animateFloat(
            { tween(transitionDuration) },
            label = "blurRadius",
        ) { state ->
            val target = when (state) {
                ConditionalStyleState.Normal -> modifierProperty.blurRadius
                ConditionalStyleState.Transition -> transitionModifier.blurRadius ?: modifierProperty.blurRadius
            }
            target?.takeIf { it.isFinite() }?.coerceIn(0f, MAX_BLUR_RADIUS_DP) ?: 0f
        }
        val blurRadius = remember(transition) {
            derivedStateOf {
                if (hasBlur.value || animatedBlurRadius.value > 0f) {
                    animatedBlurRadius.value
                } else {
                    null
                }
            }
        }

        val shadowColor = when (transitionStyleState) {
            ConditionalStyleState.Normal -> modifierProperty.shadowColor
            ConditionalStyleState.Transition -> transitionModifier.shadowColor ?: modifierProperty.shadowColor
        }

        val shadowOffset = when (transitionStyleState) {
            ConditionalStyleState.Normal -> modifierProperty.shadowOffset
            ConditionalStyleState.Transition -> transitionModifier.shadowOffset ?: modifierProperty.shadowOffset
        }

        val shadowBlurRadius = when (transitionStyleState) {
            ConditionalStyleState.Normal -> modifierProperty.shadowBlurRadius
            ConditionalStyleState.Transition -> transitionModifier.shadowBlurRadius ?: modifierProperty.shadowBlurRadius
        }

        val shadowSpreadRadius = when (transitionStyleState) {
            ConditionalStyleState.Normal -> modifierProperty.shadowSpreadRadius

            ConditionalStyleState.Transition ->
                transitionModifier.shadowSpreadRadius
                    ?: modifierProperty.shadowSpreadRadius
        }

        val borderColor = when (transitionStyleState) {
            ConditionalStyleState.Normal -> modifierProperty.borderColor
            ConditionalStyleState.Transition -> transitionModifier.borderColor ?: modifierProperty.borderColor
        }

        val borderRadius = when (transitionStyleState) {
            ConditionalStyleState.Normal -> modifierProperty.borderRadius
            ConditionalStyleState.Transition -> transitionModifier.borderRadius ?: modifierProperty.borderRadius
        }

        val borderWidth = when (transitionStyleState) {
            ConditionalStyleState.Normal -> modifierProperty.borderWidth
            ConditionalStyleState.Transition -> transitionModifier.borderWidth ?: modifierProperty.borderWidth
        }

        val borderStyle = when (transitionStyleState) {
            ConditionalStyleState.Normal -> modifierProperty.borderStyle
            ConditionalStyleState.Transition -> transitionModifier.borderStyle ?: modifierProperty.borderStyle
        }

        return remember(transition) {
            TransitionModifierProperties(
                offset = offset,
                minHeight = minHeight,
                minWidth = minWidth,
                maxHeight = maxHeight,
                maxWidth = maxWidth,
                width = width,
                height = height,
                shadowColor = shadowColor,
                shadowOffset = shadowOffset,
                shadowBlurRadius = shadowBlurRadius,
                shadowSpreadRadius = shadowSpreadRadius,
                borderColor = borderColor,
                borderRadius = borderRadius,
                borderWidth = borderWidth,
                borderStyle = borderStyle,
                borderUseTopCornerRadius = modifierProperty.borderUseTopCornerRadius,
                blurRadius = blurRadius,
                backgroundColorState = backgroundColor,
                padding = padding,
                margin = margin,
                rotateZ = rotation,
            )
        }
    }

    internal fun hasFixedDimensions(
        modifierPropertiesList: ImmutableList<StateBlock<ModifierProperties>>?,
        breakpointIndex: Int,
        isPressed: Boolean,
    ): Boolean {
        val resolved = createModifierProperties(
            isPressed = isPressed,
            index = breakpointIndex,
            modifierPropertiesList = modifierPropertiesList,
        )
        return resolved.width is WidthUiModel.Fixed && resolved.height is HeightUiModel.Fixed
    }

    private fun createModifierProperties(
        isPressed: Boolean,
        index: Int,
        modifierPropertiesList: ImmutableList<StateBlock<ModifierProperties>>?,
        basePropertiesList: ImmutableList<StateBlock<ModifierProperties>>? = null,
    ): ModifierProperties {
        var modifierProperty = ModifierProperties()

        fun applyPropertiesFromModifierList(modifierProperties: ImmutableList<StateBlock<ModifierProperties>>?) {
            for (iteration in 0..1) {
                val usePressed = isPressed && iteration == 0
                for (i in index downTo 0) {
                    modifierProperties?.getOrNull(i)?.let { stateBlock ->
                        val properties = if (usePressed) stateBlock.pressed else stateBlock.default
                        properties?.let {
                            modifierProperty = modifierProperty.applyProperties(it)
                            if (usePressed && i == 0) {
                                modifierProperty = modifierProperty.applyProperties(stateBlock.default)
                            }
                        }
                    }
                }
                if (!usePressed) break
            }
        }

        applyPropertiesFromModifierList(modifierPropertiesList)
        applyPropertiesFromModifierList(basePropertiesList)
        return modifierProperty
    }

    private fun Modifier.applyProperties(
        properties: BaseModifierProperties,
        isDarkModeEnabled: Boolean,
        context: Context,
        imageLoader: ImageLoader,
        backgroundImageMemory: BackgroundImageMemory,
        blurLayerBudget: BlurLayerBudget,
        borderCornerRadiusMode: BorderCornerRadiusMode?,
        allowBackgroundImage: Boolean = true,
        allowBlur: Boolean = true,
    ): Modifier {
        val shape = createBackgroundShape(properties = properties, borderCornerRadiusMode = borderCornerRadiusMode)
        return this
            .then(properties.margin?.let { Modifier.padding(it) } ?: Modifier)
            .then(properties.offset?.let { Modifier.offset(it.x, it.y) } ?: Modifier)
            .then(properties.minHeight?.let { Modifier.heightIn(min = it) } ?: Modifier)
            .then(properties.minWidth?.let { Modifier.widthIn(min = it) } ?: Modifier)
            .then(
                properties.maxHeight
                    ?.takeIf { it > Dp.Hairline }
                    ?.let { Modifier.heightIn(max = it) } ?: Modifier,
            )
            .then(
                properties.maxWidth
                    ?.takeIf { it > Dp.Hairline }
                    ?.let { Modifier.widthIn(max = it) } ?: Modifier,
            )
            .then(
                properties.width?.let {
                    when (it) {
                        is WidthUiModel.Fixed ->
                            transformSize(it.value)?.let { size -> Modifier.width(size.dp) } ?: Modifier

                        WidthUiModel.MatchParent -> Modifier.fillMaxWidth()

                        is WidthUiModel.Percentage -> Modifier.fillMaxWidth(it.value)

                        WidthUiModel.WrapContent -> Modifier.wrapContentWidth()
                    }
                } ?: Modifier,
            )
            .then(
                properties.height?.let {
                    when (it) {
                        is HeightUiModel.Fixed ->
                            transformSize(it.value)?.let { size -> Modifier.height(size.dp) } ?: Modifier

                        HeightUiModel.MatchParent -> Modifier.fillMaxHeight()

                        is HeightUiModel.Percentage -> Modifier.fillMaxHeight(it.value)

                        HeightUiModel.WrapContent -> Modifier.wrapContentHeight()
                    }
                } ?: Modifier,
            )
            .then(properties.rotateZ?.let { Modifier.rotate(it) } ?: Modifier)
            .then(
                properties.shadowColor?.let {
                    Modifier.coloredShadow(
                        color = getUiThemeColor(it, isDarkModeEnabled),
                        blurRadius = properties.shadowBlurRadius ?: 0.dp,
                        spread = properties.shadowSpreadRadius ?: 0f,
                        offsetX = properties.shadowOffset?.x ?: 0.dp,
                        offsetY = properties.shadowOffset?.y ?: 0.dp,
                        cornerRadiusDp = properties.borderRadius ?: 0.dp,
                    )
                } ?: Modifier,
            )
            .then(
                properties.borderWidth?.let {
                    Modifier.multiDimensionalBorder(
                        it,
                        getUiThemeColor(properties.borderColor, isDarkModeEnabled),
                        properties.borderRadius ?: 0.dp,
                        properties.borderStyle ?: BorderStyleUiModel.Solid,
                        shape,
                    )
                } ?: Modifier.multiDimensionalBorder(
                    strokeWidths = listOf(1f),
                    Color.Transparent,
                    properties.borderRadius ?: 0.dp,
                    properties.borderStyle ?: BorderStyleUiModel.Solid,
                    shape,
                ),
            )
            .then(
                properties.backgroundColorState?.let {
                    Modifier
                        .clip(shape)
                        .background(color = it, shape = shape)
                } ?: properties.backgroundColor?.let {
                    Modifier
                        .clip(shape)
                        .background(color = getUiThemeColor(it, isDarkModeEnabled), shape = shape)
                } ?: Modifier,
            )
            .then(
                if (allowBackgroundImage) {
                    properties.backgroundImage?.let {
                        Modifier.backgroundImage(
                            source = BackgroundImageSource(
                                getUiThemeUrl(it.url, isDarkModeEnabled),
                                context,
                                imageLoader,
                                backgroundImageMemory,
                            ),
                            alignment = it.position,
                            scale = it.scaleType,
                        )
                    } ?: Modifier
                } else {
                    Modifier
                },
            )
            .then(
                if (allowBlur) {
                    val rawRadius = properties.blurRadius
                    val radius = rawRadius?.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(MAX_BLUR_RADIUS_DP)
                    if (radius == null) {
                        if (rawRadius == 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            RECTANGULAR_CLIP_MODIFIER
                        } else {
                            Modifier
                        }
                    } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                        Modifier.alpha(blurRadiusToAlpha(radius))
                    } else {
                        val displayMetrics = context.resources.displayMetrics
                        BudgetedBlurElement(
                            radius = radius.dp,
                            budget = blurLayerBudget,
                            displayWidthPx = displayMetrics.widthPixels,
                            displayHeightPx = displayMetrics.heightPixels,
                        )
                    }
                } else {
                    Modifier
                },
            )
            .then(properties.padding?.let { Modifier.padding(it) } ?: Modifier)
    }

    private fun ModifierProperties.applyProperties(properties: ModifierProperties): ModifierProperties = copy(
        margin = margin ?: properties.margin,
        offset = offset ?: properties.offset,
        minHeight = minHeight ?: properties.minHeight,
        minWidth = minWidth ?: properties.minWidth,
        maxHeight = maxHeight ?: properties.maxHeight,
        maxWidth = maxWidth ?: properties.maxWidth,
        width = width ?: properties.width,
        height = height ?: properties.height,
        rotateZ = rotateZ ?: properties.rotateZ,
        shadowColor = shadowColor ?: properties.shadowColor,
        shadowBlurRadius = shadowBlurRadius ?: properties.shadowBlurRadius,
        shadowOffset = shadowOffset ?: properties.shadowOffset,
        shadowSpreadRadius = shadowSpreadRadius ?: properties.shadowSpreadRadius,
        borderColor = borderColor ?: properties.borderColor,
        borderRadius = borderRadius ?: properties.borderRadius,
        borderWidth = borderWidth ?: properties.borderWidth,
        borderStyle = borderStyle ?: properties.borderStyle,
        borderUseTopCornerRadius = borderUseTopCornerRadius ?: properties.borderUseTopCornerRadius,
        backgroundColor = backgroundColor ?: properties.backgroundColor,
        backgroundImage = backgroundImage ?: properties.backgroundImage,
        blurRadius = blurRadius ?: properties.blurRadius,
        padding = padding ?: properties.padding,
    )

    private fun Modifier.coloredShadow(
        color: Color,
        blurRadius: Dp,
        offsetY: Dp,
        offsetX: Dp,
        spread: Float,
        cornerRadiusDp: Dp,
    ) = drawBehind {
        drawIntoCanvas {
            val paint = Paint()
            val spreadPixel = spread.dp.toPx()
            val leftPixel = (0f - spreadPixel) + offsetX.toPx()
            val topPixel = (0f - spreadPixel) + offsetY.toPx()
            val rightPixel = (this.size.width + spreadPixel + offsetX.toPx())
            val bottomPixel = (this.size.height + spreadPixel + offsetY.toPx())
            paint.asFrameworkPaint().apply {
                this.color = color.toArgb()
                if (blurRadius > 0.dp) {
                    this.maskFilter = (BlurMaskFilter(blurRadius.toPx(), BlurMaskFilter.Blur.NORMAL))
                }
            }

            clipPath(
                path = Path().apply {
                    addRoundRect(
                        RoundRect(
                            rect = Rect(0f, 0f, size.width, size.height),
                            cornerRadius = CornerRadius(cornerRadiusDp.toPx(), cornerRadiusDp.toPx()),
                        ),
                    )
                },
                clipOp = ClipOp.Difference,
            ) {
                it.drawPath(
                    path = Path().apply {
                        addRoundRect(
                            RoundRect(
                                rect = Rect(leftPixel, topPixel, rightPixel, bottomPixel),
                                cornerRadius = CornerRadius(cornerRadiusDp.toPx(), cornerRadiusDp.toPx()),
                            ),
                        )
                    },
                    paint = paint,
                )
            }
        }
    }

    private data class BudgetedBlurElement(
        val radius: Dp,
        val budget: BlurLayerBudget,
        val displayWidthPx: Int,
        val displayHeightPx: Int,
    ) : ModifierNodeElement<BudgetedBlurNode>() {
        override fun InspectorInfo.inspectableProperties() {
            name = "budgetedBlur"
            properties["radius"] = radius
        }

        override fun create(): BudgetedBlurNode = BudgetedBlurNode(radius, budget, displayWidthPx, displayHeightPx)

        override fun update(node: BudgetedBlurNode) {
            node.update(radius, budget, displayWidthPx, displayHeightPx)
        }
    }

    private class BudgetedBlurNode(
        private var radius: Dp,
        private var budget: BlurLayerBudget,
        private var displayWidthPx: Int,
        private var displayHeightPx: Int,
    ) : Modifier.Node(),
        LayoutModifierNode,
        DrawModifierNode {
        private var isBlurred: Boolean = false
        private val retryPlacement: () -> Unit = {
            if (isAttached) {
                invalidatePlacement()
            }
        }

        override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
            val placeable = measurable.measure(constraints)
            val layerWidth = maxOf(placeable.width, placeable.measuredWidth)
            val layerHeight = maxOf(placeable.height, placeable.measuredHeight)
            val radiusPx = radius.toPx()
            return layout(placeable.width, placeable.height) {
                val canBlur = radiusPx.isFinite() && radiusPx > 0f
                val shouldBlur = canBlur && budget.tryAcquireOrUpdate(
                    owner = this@BudgetedBlurNode,
                    widthPx = layerWidth,
                    heightPx = layerHeight,
                    displayWidthPx = displayWidthPx,
                    displayHeightPx = displayHeightPx,
                    onCapacityAvailable = retryPlacement,
                )
                val wasBlurred = isBlurred
                isBlurred = shouldBlur
                if (wasBlurred != shouldBlur && isAttached) {
                    invalidateDraw()
                }
                if (!shouldBlur) {
                    if (!canBlur) {
                        budget.release(this@BudgetedBlurNode)
                    }
                    placeable.place(0, 0)
                } else {
                    placeable.placeWithLayer(0, 0) {
                        renderEffect = BlurEffect(radiusPx, radiusPx, TileMode.Clamp)
                        shape = RectangleShape
                        clip = true
                    }
                }
            }
        }

        override fun ContentDrawScope.draw() {
            if (isBlurred) {
                drawContent()
            } else {
                clipRect {
                    this@draw.drawContent()
                }
            }
        }

        fun update(newRadius: Dp, newBudget: BlurLayerBudget, newDisplayWidthPx: Int, newDisplayHeightPx: Int) {
            val budgetChanged = budget !== newBudget
            val radiusChanged = radius != newRadius
            val displayChanged = displayWidthPx != newDisplayWidthPx || displayHeightPx != newDisplayHeightPx
            if (budgetChanged) {
                budget.release(this)
                budget = newBudget
            }
            if (radiusChanged) {
                radius = newRadius
                if (!newRadius.value.isFinite() || newRadius <= 0.dp) {
                    budget.release(this)
                }
            }
            if (displayChanged) {
                displayWidthPx = newDisplayWidthPx
                displayHeightPx = newDisplayHeightPx
            }
            if ((budgetChanged || radiusChanged || displayChanged) && isAttached) {
                invalidatePlacement()
            }
        }

        override fun onDetach() {
            isBlurred = false
            budget.release(this)
        }

        override fun onReset() {
            isBlurred = false
            budget.release(this)
        }
    }

    private fun Modifier.backgroundImage(
        source: BackgroundImageSource,
        alignment: Alignment,
        scale: ContentScale,
    ): Modifier = clipToBounds().then(BackgroundImageElement(source, alignment, scale))

    private data class BackgroundImageSource(
        val url: String,
        val context: Context,
        val imageLoader: ImageLoader,
        val memory: BackgroundImageMemory,
    ) {
        // Bound background decodes directly within the rendition budget while honoring tighter loader ceilings.
        val decodeSize = clampBackgroundDecodeSize(
            configured = ImageRequest.Builder(context).defaults(imageLoader.defaults).build().maxBitmapSize,
            fallbackEdge = BACKGROUND_RENDITION_EDGE,
        )
        val renditionKey = backgroundRenditionKey(decodeSize, url)
    }

    private class BackgroundImageNode(
        private var source: BackgroundImageSource,
        var alignment: Alignment,
        var scale: ContentScale,
    ) : Modifier.Node(),
        CompositionLocalConsumerModifierNode,
        DrawModifierNode,
        LayoutModifierNode {
        private var visible = false
        private var requestJob: Job? = null
        private var retained: BackgroundImageMemory.RetainedBitmap? = null
        private var placedCoordinates: LayoutCoordinates? = null
        private var view: View? = null
        private var observer: ViewTreeObserver? = null
        private var removeWindowVisibilityListener: ((ViewTreeObserver) -> Unit)? = null
        private var windowHidden = false
        private var lifecycle: Lifecycle? = null
        private val lifecycleObserver = object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = updateVisibility()
            override fun onStop(owner: LifecycleOwner) = releaseHostImages()
            override fun onDestroy(owner: LifecycleOwner) = releaseHostImages()
        }
        private val nativeViewport = AndroidRect()
        private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
            updateVisibility()
            true
        }

        override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
            val child = measurable.measure(constraints)
            return layout(child.width, child.height) {
                child.place(0, 0)
                // A coordinate read during placement makes Compose re-place this node when an
                // ancestor scrolls, even when the child's own position within its parent is unchanged.
                coordinates?.let(::updatePlacement)
            }
        }

        override fun onAttach() = source.memory.attachNode()

        override fun onDetach() {
            onReset()
            source.memory.detachNode()
        }

        private fun removeViewportListener() {
            val registeredObserver = observer?.takeIf { it.isAlive } ?: view?.viewTreeObserver
            registeredObserver?.takeIf { it.isAlive }?.let {
                it.removeOnPreDrawListener(preDrawListener)
                removeWindowVisibilityListener?.invoke(it)
            }
            removeWindowVisibilityListener = null
            windowHidden = false
            observer = null
            view = null
        }

        override fun onReset() {
            removeViewportListener()
            lifecycle?.removeObserver(lifecycleObserver)
            lifecycle = null
            placedCoordinates = null
            visible = false
            clear()
        }

        private fun updateLifecycle(hostLifecycle: Lifecycle) {
            if (lifecycle !== hostLifecycle) {
                lifecycle?.removeObserver(lifecycleObserver)
                lifecycle = hostLifecycle
                hostLifecycle.addObserver(lifecycleObserver)
            }
        }

        private fun updatePlacement(coordinates: LayoutCoordinates) {
            placedCoordinates = coordinates
            val hostView = currentValueOf(LocalView)
            if (view !== hostView) {
                removeViewportListener()
                view = hostView
                observer = hostView.viewTreeObserver.also {
                    it.addOnPreDrawListener(preDrawListener)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        removeWindowVisibilityListener = observeWindowVisibility(it) { visibility ->
                            windowHidden = visibility != View.VISIBLE
                            updateVisibility()
                        }
                    }
                }
            }
            updateLifecycle(currentValueOf(LocalLifecycleOwner).lifecycle)
            updateVisibility()
        }

        private fun updateVisibility() {
            // Pre-draw also covers scrolling in the native host, outside the Compose tree.
            if (isAttached) {
                updateLifecycle(currentValueOf(LocalLifecycleOwner).lifecycle)
            }
            val hostView = view
            val bounds = placedCoordinates?.takeIf { it.isAttached }?.boundsInRoot()
            if (windowHidden || lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != true) {
                releaseHostImages()
                return
            }
            // The visible rect describes clipping, not an INVISIBLE native ancestor.
            if (hostView == null || !hostView.isShown) {
                setVisible(false, reuseOnScroll = true)
                return
            }
            val nowVisible = bounds != null && bounds.width > 0f && bounds.height > 0f &&
                hostView.getLocalVisibleRect(nativeViewport) &&
                bounds.right > nativeViewport.left && bounds.left < nativeViewport.right &&
                bounds.bottom > nativeViewport.top && bounds.top < nativeViewport.bottom
            setVisible(nowVisible, reuseOnScroll = true)
        }

        private fun releaseHostImages() {
            setVisible(false)
            source.memory.clearIdle()
        }

        private fun setVisible(newVisibility: Boolean, reuseOnScroll: Boolean = false) {
            if (visible == newVisibility) return
            visible = newVisibility
            if (visible) load() else clear(reuseOnScroll)
        }

        fun updateSource(newSource: BackgroundImageSource) {
            if (source == newSource) return
            clear()
            if (isAttached && source.memory !== newSource.memory) {
                source.memory.detachNode()
                newSource.memory.attachNode()
            }
            source = newSource
            if (visible) load()
        }

        override fun ContentDrawScope.draw() {
            retained?.let { drawBackgroundImage(it.image, alignment, scale, it.intrinsicSize) }
            drawContent()
        }

        private fun load() {
            val currentSource = source
            requestJob = coroutineScope.launch {
                // Keep existing cache hits available without letting a background populate Coil's memory cache.
                val memoryPolicy = if (currentSource.imageLoader.defaults.memoryCachePolicy.readEnabled) {
                    CachePolicy.READ_ONLY
                } else {
                    CachePolicy.DISABLED
                }
                retained = acquireRendition(currentSource, memoryPolicy, allowFallback = false)
                if (retained == null) {
                    // Recover from a transient loader error without retrying on every draw.
                    delay(BACKGROUND_RETRY_DELAY_MS)
                    retained = acquireRendition(currentSource, memoryPolicy, allowFallback = true)
                }
                if (retained != null) invalidateDraw()
            }
        }

        private suspend fun acquireRendition(
            source: BackgroundImageSource,
            memoryPolicy: CachePolicy,
            allowFallback: Boolean,
        ): BackgroundImageMemory.RetainedBitmap? {
            val estimatedBytes = estimateBackgroundDecodeBytes(source.decodeSize)
            return source.memory.acquire(
                url = source.renditionKey,
                allowSubsampling = true,
                estimatedDecodeBytes = estimatedBytes,
                onUpdate = { if (isAttached) invalidateDraw() },
            ) { decodeBudgetBytes ->
                val effectiveDecodeSize = boundBackgroundDecodeSizeToBudget(source.decodeSize, decodeBudgetBytes)
                val request = buildBackgroundImageRequest(
                    context = source.context,
                    imageLoader = source.imageLoader,
                    url = source.url,
                    decodeSize = effectiveDecodeSize,
                ).newBuilder()
                    .memoryCachePolicy(memoryPolicy)
                    .build()
                val result = source.imageLoader.execute(request)
                currentCoroutineContext().ensureActive()
                val cachePolicy = source.imageLoader.defaults.memoryCachePolicy
                if (result !is SuccessResult) {
                    if (cachePolicy.readEnabled && cachePolicy.writeEnabled) {
                        val cached = source.memory.peekReload(source.renditionKey)
                        if (cached != null) {
                            val reloadMaxBytes = minOf(decodeBudgetBytes, BACKGROUND_RENDITION_BYTES.toLong())
                            val restored = withContext(Dispatchers.Default) {
                                decodeBackgroundReload(cached, maxBytes = reloadMaxBytes)
                            }
                            currentCoroutineContext().ensureActive()
                            if (restored != null && restored.allocationByteCount.toLong() in 1L..reloadMaxBytes) {
                                return@acquire BackgroundImageMemory.Rendition(
                                    restored,
                                    cached.intrinsicSize,
                                    shareable = true,
                                    subsampled = effectiveDecodeSize != source.decodeSize,
                                )
                            }
                        }
                    }
                    if (!allowFallback) return@acquire null
                }
                val image = result.image ?: return@acquire null
                val decodedSize = IntSize(image.width, image.height)
                if (decodedSize.width <= 0 || decodedSize.height <= 0) return@acquire null
                val intrinsicSize = if (result is SuccessResult) {
                    val sampledSize = lookupSampledIntrinsicSize(result)
                    sampledSize ?: restoredIntrinsicSize(decodedSize, lookupSampledDecodeScale(result))
                } else {
                    decodedSize
                }
                val rendition = try {
                    if (image is BitmapImage) {
                        val bitmap = image.bitmap
                        if (exceedsBackgroundRenditionEdge(decodedSize) ||
                            bitmap.allocationByteCount > BACKGROUND_RENDITION_BYTES
                        ) {
                            withContext(Dispatchers.Default) { compactBackgroundBitmap(bitmap) }
                        } else {
                            bitmap
                        }
                    } else {
                        rasterizeBackgroundImage(image, decodedSize, maxBytes = decodeBudgetBytes)
                    }
                } catch (_: OutOfMemoryError) {
                    return@acquire null
                }
                if (rendition.allocationByteCount !in 1..BACKGROUND_RENDITION_BYTES) return@acquire null
                val budgetSubsampled = effectiveDecodeSize != source.decodeSize
                if (
                    result is SuccessResult &&
                    !budgetSubsampled &&
                    cachePolicy.readEnabled &&
                    cachePolicy.writeEnabled
                ) {
                    val reloadBudget = source.memory.reloadBudgetFor(source.renditionKey)
                    val encoded = withContext(Dispatchers.Default) {
                        encodeBackgroundReload(rendition, intrinsicSize, reloadBudget)
                    }
                    currentCoroutineContext().ensureActive()
                    if (encoded != null) {
                        source.memory.saveReload(source.renditionKey, encoded)
                    }
                }
                BackgroundImageMemory.Rendition(
                    rendition,
                    intrinsicSize,
                    shareable = result is SuccessResult && cachePolicy.readEnabled,
                    subsampled = budgetSubsampled,
                )
            }
        }

        private fun clear(reuseOnScroll: Boolean = false) {
            requestJob?.cancel()
            requestJob = null
            val previous = retained
            retained = null
            val policy = source.imageLoader.defaults.memoryCachePolicy
            previous?.release(reuseOnScroll && policy.readEnabled && policy.writeEnabled)
            if (previous != null && isAttached) invalidateDraw()
        }
    }

    private data class BackgroundImageElement(
        val source: BackgroundImageSource,
        val alignment: Alignment,
        val scale: ContentScale,
    ) : ModifierNodeElement<BackgroundImageNode>() {
        override fun InspectorInfo.inspectableProperties() {
            properties["url"] = source.url
            properties["alignment"] = alignment
            properties["scale"] = scale
        }

        override fun create() = BackgroundImageNode(source, alignment, scale)

        override fun update(node: BackgroundImageNode) {
            node.alignment = alignment
            node.scale = scale
            node.updateSource(source)
        }
    }

    @SuppressLint("ComposeModifierComposed")
    private fun Modifier.multiDimensionalBorder(
        strokeWidths: List<Float>,
        color: Color,
        cornerRadiusDp: Dp,
        strokeStyle: BorderStyleUiModel,
        shape: Shape,
    ): Modifier {
        if (strokeWidths.size != 4) {
            return clip(shape).then(Modifier.border(0.dp, color, shape))
        }
        // If all widths are the same use default borders
        if (strokeWidths.all { it == strokeWidths[0] }) {
            val strokeWidth = if (strokeWidths[0] != 0f) strokeWidths[0].dp else Dp.Unspecified
            return when (strokeStyle) {
                BorderStyleUiModel.Dashed -> clip(shape).then(Modifier.dashedBorder(strokeWidth, color, cornerRadiusDp))
                else -> clip(shape).then(Modifier.border(strokeWidth, color, shape))
            }
        }
        return clip(shape).composed(
            factory = {
                val density = LocalDensity.current
                val strokeWidthsPx = strokeWidths.map { density.run { it.dp.toPx() } }
                val cornerRadiusPx = density.run { cornerRadiusDp.toPx() }
                val pathEffect = when (strokeStyle) {
                    BorderStyleUiModel.Dashed -> PathEffect.dashPathEffect(
                        floatArrayOf(
                            DASHED_WIDTH,
                            DASHED_SPACING,
                        ),
                        0f,
                    )

                    else -> null
                }

                this.then(
                    Modifier.drawWithCache {
                        onDrawWithContent {
                            drawContent()
                            val width = size.width
                            val height = size.height

                            drawLine(
                                color = if (strokeWidthsPx[0] > 0) color else Color.Transparent,
                                start = Offset(
                                    x = cornerRadiusPx + (strokeWidthsPx[3] / 2),
                                    y = (strokeWidthsPx[0] / 2),
                                ),
                                end = Offset(
                                    x = width - cornerRadiusPx - (strokeWidthsPx[1] / 2),
                                    y = (strokeWidthsPx[0] / 2),
                                ),
                                strokeWidth = strokeWidthsPx[0],
                                pathEffect = pathEffect,
                            )

                            drawArc(
                                color = color,
                                startAngle = 270f,
                                sweepAngle = 90f,
                                useCenter = false,
                                topLeft = Offset(
                                    x = width - (cornerRadiusPx * 2) - (strokeWidthsPx[1] / 2),
                                    y = (strokeWidthsPx[0] / 2),
                                ),
                                size = Size(cornerRadiusPx * 2, cornerRadiusPx * 2),
                                style = Stroke(
                                    width = min(strokeWidthsPx[0], strokeWidthsPx[1]),
                                    pathEffect = pathEffect,
                                ),
                            )

                            drawLine(
                                color = if (strokeWidthsPx[1] > 0) color else Color.Transparent,
                                start = Offset(x = width - (strokeWidthsPx[1] / 2), y = cornerRadiusPx),
                                end = Offset(x = width - (strokeWidthsPx[1] / 2), y = height - cornerRadiusPx),
                                strokeWidth = strokeWidthsPx[1],
                                pathEffect = pathEffect,
                            )

                            drawArc(
                                color = color,
                                startAngle = 0f,
                                sweepAngle = 90f,
                                useCenter = false,
                                topLeft = Offset(
                                    x = width - (cornerRadiusPx * 2) - (strokeWidthsPx[1] / 2),
                                    y = height - (cornerRadiusPx * 2) - (strokeWidthsPx[2] / 2),
                                ),
                                size = Size(cornerRadiusPx * 2, cornerRadiusPx * 2),
                                style = Stroke(
                                    width = min(strokeWidthsPx[1], strokeWidthsPx[2]),
                                    pathEffect = pathEffect,
                                ),
                            )

                            drawLine(
                                color = if (strokeWidthsPx[2] > 0) color else Color.Transparent,
                                start = Offset(
                                    x = width - cornerRadiusPx - (strokeWidthsPx[1] / 2),
                                    y = height - (strokeWidthsPx[2] / 2),
                                ),
                                end = Offset(
                                    x = cornerRadiusPx + (strokeWidthsPx[3] / 2),
                                    y = height - (strokeWidthsPx[2] / 2),
                                ),
                                strokeWidth = strokeWidthsPx[2],
                                pathEffect = pathEffect,
                            )

                            drawArc(
                                color = color,
                                startAngle = 90f,
                                sweepAngle = 90f,
                                useCenter = false,
                                topLeft = Offset(
                                    x = (strokeWidthsPx[3] / 2),
                                    y = height - (cornerRadiusPx * 2) - (strokeWidthsPx[2] / 2),
                                ),
                                size = Size(cornerRadiusPx * 2, cornerRadiusPx * 2),
                                style = Stroke(
                                    width = min(strokeWidthsPx[2], strokeWidthsPx[3]),
                                    pathEffect = pathEffect,
                                ),
                            )

                            drawLine(
                                color = if (strokeWidthsPx[3] > 0) color else Color.Transparent,
                                start = Offset(x = strokeWidthsPx[3] / 2, y = height - cornerRadiusPx),
                                end = Offset(x = strokeWidthsPx[3] / 2, y = cornerRadiusPx),
                                strokeWidth = strokeWidthsPx[3],
                                pathEffect = pathEffect,
                            )

                            drawArc(
                                color = color,
                                startAngle = 180F,
                                sweepAngle = 90F,
                                useCenter = false,
                                topLeft = Offset(x = (strokeWidthsPx[3] / 2), y = (strokeWidthsPx[0] / 2)),
                                size = Size(cornerRadiusPx * 2, cornerRadiusPx * 2),
                                style = Stroke(
                                    width = min(strokeWidthsPx[3], strokeWidthsPx[0]),
                                    pathEffect = pathEffect,
                                ),
                            )
                        }
                    },
                )
            },
        )
    }

    @SuppressLint("ComposeModifierComposed")
    private fun Modifier.dashedBorder(strokeWidth: Dp, color: Color, cornerRadiusDp: Dp) = composed(
        factory = {
            val density = LocalDensity.current
            val strokeWidthPx = density.run { strokeWidth.toPx() }
            val cornerRadiusPx = density.run { cornerRadiusDp.toPx() }

            this.then(
                Modifier.drawWithCache {
                    onDrawWithContent {
                        drawContent()
                        val stroke = Stroke(
                            width = strokeWidthPx,
                            pathEffect = PathEffect.dashPathEffect(
                                floatArrayOf(
                                    DASHED_WIDTH,
                                    DASHED_SPACING,
                                ),
                                0f,
                            ),
                        )

                        drawRoundRect(
                            color = color,
                            style = stroke,
                            cornerRadius = CornerRadius(cornerRadiusPx),
                        )
                    }
                },
            )
        },
    )

    private fun getUiThemeColor(themeColor: ThemeColorUiModel?, isDarkMode: Boolean): Color = themeColor?.run {
        if (isDarkMode && dark != null) {
            dark?.color ?: Color.Unspecified
        } else {
            light?.color ?: Color.Unspecified
        }
    } ?: Color.Unspecified

    private fun getUiThemeUrl(themeColor: ThemeColorUiModel?, isDarkMode: Boolean): String = themeColor?.run {
        if (isDarkMode && dark != null) {
            dark
        } else {
            light
        }
    } ?: ""

    private val String.color
        get() = try {
            Color(parseColor(this))
        } catch (e: RuntimeException) {
            Color.Unspecified
        }

    private fun parseColor(hexColor: String): Int {
        if (hexColor.isEmpty() || hexColor[0] != '#') {
            throw IllegalArgumentException("Invalid hex color format: $hexColor")
        }

        val hex = hexColor.substring(1)
        val normalizedHex = when (hex.length) {
            3 -> hex.map { "$it$it" }.joinToString(separator = "", prefix = "ff")

            // RGB -> AARRGGBB
            4 -> hex.map { "$it$it" }.joinToString(separator = "")

            // ARGB -> AARRGGBB
            6 -> "ff$hex"

            // RRGGBB -> AARRGGBB
            8 -> hex

            // AARRGGBB (already correct)
            else -> throw IllegalArgumentException("Invalid hex color length: ${hex.length}")
        }

        return normalizedHex.toLong(16).toInt()
    }

    private fun blurRadiusToAlpha(radius: Float): Float {
        // Arbitrary decay function
        return 1 * (1 - 0.25).pow(radius.toDouble()).toFloat()
    }

    @SuppressLint("ComposeUnstableReceiver")
    @Composable
    fun createContainerUiProperties(
        containerProperties: ImmutableList<StateBlock<ContainerProperties>>?,
        index: Int,
        isPressed: Boolean,
        baseProperties: ImmutableList<StateBlock<ContainerProperties>>? = null,
    ): ContainerUiProperties = remember(containerProperties, index, isPressed, baseProperties) {
        var arrangementBias: Float? = null
        var alignmentBias: Float? = null
        var gap: Float? = null
        var weight: Float? = null
        var selfAlignmentBias: Float? = null

        fun applyPropertiesFromPropertiesList(propertiesList: ImmutableList<StateBlock<ContainerProperties>>?) {
            if (propertiesList != null) {
                for (iteration in 0..1) {
                    val usePressed = isPressed && iteration == 0
                    for (i in index downTo 0) {
                        val stateBlock = propertiesList.getOrNull(i)
                        val properties = if (usePressed) stateBlock?.pressed else stateBlock?.default
                        properties?.arrangementUiModel?.bias?.let {
                            if (arrangementBias == null) arrangementBias = it
                        }
                        properties?.gap?.let {
                            if (gap == null) gap = it
                        }
                        properties?.alignmentUiModel?.let {
                            if (alignmentBias == null) alignmentBias = it.bias
                        }
                        properties?.weight?.let {
                            if (weight == null) weight = it
                        }
                        properties?.alignSelfVertical?.let {
                            if (selfAlignmentBias == null) selfAlignmentBias = it.bias
                        }
                        if (arrangementBias != null &&
                            gap != null &&
                            alignmentBias != null &&
                            weight != null &&
                            selfAlignmentBias != null
                        ) {
                            break
                        }
                    }
                    if (!usePressed ||
                        (
                            arrangementBias != null &&
                                gap != null &&
                                alignmentBias != null &&
                                weight != null &&
                                selfAlignmentBias != null
                            )
                    ) {
                        break
                    }
                }
            }
        }

        applyPropertiesFromPropertiesList(containerProperties)
        applyPropertiesFromPropertiesList(baseProperties)

        val verticalArrangement = when {
            gap != null -> Arrangement.spacedBy(
                gap?.toInt()?.dp ?: 0.dp,
                BiasAlignment.Vertical(arrangementBias ?: ArrangementUiModel.Start.bias),
            )

            arrangementBias == ArrangementUiModel.End.bias -> Arrangement.Bottom

            arrangementBias == ArrangementUiModel.Center.bias -> Arrangement.Center

            else -> Arrangement.Top
        }
        val horizontalArrangement = when {
            gap != null -> Arrangement.spacedBy(
                gap?.toInt()?.dp ?: 0.dp,
                BiasAlignment.Horizontal(arrangementBias ?: ArrangementUiModel.Start.bias),
            )

            arrangementBias == ArrangementUiModel.End.bias -> Arrangement.End

            arrangementBias == ArrangementUiModel.Center.bias -> Arrangement.Center

            else -> Arrangement.Start
        }
        ContainerUiProperties(
            alignmentBias = alignmentBias ?: -1F,
            arrangementBias = arrangementBias ?: -1F,
            verticalArrangement = verticalArrangement,
            horizontalArrangement = horizontalArrangement,
            selfAlignmentBias = selfAlignmentBias,
            weight = weight,
            gap = gap?.dp,
        )
    }

    @SuppressLint("ComposeUnstableReceiver")
    @Composable
    fun createBackground(
        modifierProperties: ImmutableList<StateBlock<ModifierProperties>>?,
        index: Int,
        isPressed: Boolean,
        isDarkModeEnabled: Boolean,
    ): Color? = remember(modifierProperties, index, isPressed) {
        var backgroundColor: ThemeColorUiModel? = null
        if (modifierProperties != null) {
            for (iteration in 0..1) {
                val usePressed = isPressed && iteration == 0
                for (i in index downTo 0) {
                    val stateBlock = modifierProperties.getOrNull(i)
                    val properties = if (usePressed) stateBlock?.pressed else stateBlock?.default
                    properties?.backgroundColor?.let {
                        backgroundColor = it
                    }
                    if (backgroundColor != null) break
                }
                if (!usePressed || (backgroundColor != null)) break
            }
        }
        backgroundColor?.let { getUiThemeColor(it, isDarkModeEnabled) }
    }

    @SuppressLint("ComposeUnstableReceiver")
    @Composable
    fun createTextStyle(
        text: String,
        textStyles: ImmutableList<StateBlock<TextStylingUiProperties>>?,
        breakpointIndex: Int,
        isPressed: Boolean,
        isDarkModeEnabled: Boolean,
        offerState: OfferUiState,
        fontFamilyMap: ImmutableMap<String, FontFamily> = LocalFontFamilyProvider.current,
        defaultFontFamily: String? = null,
        conditionalTransitionTextStyling: ConditionalTransitionTextStyling? = null,
        baseStyles: ImmutableList<StateBlock<TextStylingUiProperties>>? = null,
        isRichText: Boolean = false,
        onEventSent: (LayoutContract.LayoutEvent) -> Unit,
    ): TextStyleUiState {
        val transitionStyleState = evaluateState(
            predicates = conditionalTransitionTextStyling?.predicates,
            breakpointIndex = breakpointIndex,
            isDarkModeEnabled = isDarkModeEnabled,
            offerState = offerState,
        )
        val resolver = LocalFontFamilyResolver.current
        return if (transitionStyleState != null && conditionalTransitionTextStyling != null) {
            val transitionData = updateTextStyleTransitionData(
                textStyles = textStyles,
                breakpointIndex = breakpointIndex,
                isPressed = isPressed,
                isDarkModeEnabled = isDarkModeEnabled,
                transitionTextStyling = conditionalTransitionTextStyling.textStyles,
                transitionDuration = conditionalTransitionTextStyling.duration,
                transitionStyleState = transitionStyleState,
            )
            applyTextProperties(
                transitionData,
                text,
                isDarkModeEnabled,
                fontFamilyMap,
                defaultFontFamily,
                resolver,
                isRichText,
                onEventSent,
            )
        } else {
            remember(text, textStyles, breakpointIndex, isPressed, isDarkModeEnabled, baseStyles) {
                val stylingUiProperties = createTextProperties(
                    isPressed,
                    breakpointIndex,
                    textStyles,
                    baseStyles,
                )
                applyTextProperties(
                    stylingUiProperties,
                    text,
                    isDarkModeEnabled,
                    fontFamilyMap,
                    defaultFontFamily,
                    resolver,
                    isRichText,
                    onEventSent,
                )
            }
        }
    }

    fun createBackgroundShape(
        properties: BaseModifierProperties,
        borderCornerRadiusMode: BorderCornerRadiusMode? = null,
    ): Shape = properties.borderRadius?.let {
        if (it > 0.dp) {
            when (borderCornerRadiusMode ?: properties.defaultBorderCornerRadiusMode()) {
                BorderCornerRadiusMode.All -> RoundedCornerShape(it)
                BorderCornerRadiusMode.Top -> RoundedCornerShape(topStart = it, topEnd = it)
                BorderCornerRadiusMode.Bottom -> RoundedCornerShape(bottomStart = it, bottomEnd = it)
            }
        } else {
            RectangleShape
        }
    } ?: RectangleShape

    private fun BaseModifierProperties.defaultBorderCornerRadiusMode(): BorderCornerRadiusMode =
        if (borderUseTopCornerRadius == true) {
            BorderCornerRadiusMode.Top
        } else {
            BorderCornerRadiusMode.All
        }

    private fun createTextProperties(
        isPressed: Boolean,
        breakpointIndex: Int,
        textStyles: ImmutableList<StateBlock<TextStylingUiProperties>>?,
        baseStyles: ImmutableList<StateBlock<TextStylingUiProperties>>? = null,
    ): TextStylingUiProperties {
        var stylingUiProperties = TextStylingUiProperties()
        fun applyStylesFromStylesList(styles: ImmutableList<StateBlock<TextStylingUiProperties>>?) {
            for (iteration in 0..1) {
                val usePressed = isPressed && iteration == 0
                for (i in breakpointIndex downTo 0) {
                    val stateBlock = styles?.getOrNull(i)
                    val properties = if (usePressed) stateBlock?.pressed else stateBlock?.default
                    properties?.let {
                        stylingUiProperties = stylingUiProperties.applyProperties(it)
                    }
                }
                if (!usePressed) break
            }
        }

        applyStylesFromStylesList(textStyles)
        applyStylesFromStylesList(baseStyles)
        return stylingUiProperties
    }

    private fun applyTextProperties(
        stylingUiProperties: BaseTextStylingUiProperties,
        text: String,
        isDarkModeEnabled: Boolean,
        fontFamilyMap: ImmutableMap<String, FontFamily>,
        defaultFontFamily: String?,
        resolver: FontFamily.Resolver,
        isRichText: Boolean,
        onEventSent: (LayoutContract.LayoutEvent) -> Unit,
    ): TextStyleUiState {
        val transformedText = stylingUiProperties.textTransform?.takeIf { !isRichText }?.run {
            when (this) {
                TextUiTransform.Capitalize -> text.split(" ").joinToString(" ") { value ->
                    value.replaceFirstChar {
                        if (it.isLowerCase()) {
                            it.titlecase(
                                Locale.getDefault(),
                            )
                        } else {
                            it.toString()
                        }
                    }
                }

                TextUiTransform.Uppercase -> text.uppercase()

                TextUiTransform.Lowercase -> text.lowercase()

                TextUiTransform.None -> text
            }
        } ?: text
        val fontWeight = boundedFontWeight(stylingUiProperties.fontWeight)
        val fontFamily = try {
            val family = fontFamilyMap[stylingUiProperties.fontFamily ?: defaultFontFamily]
            if (family == null && stylingUiProperties.fontFamily != null) {
                throw IllegalStateException("Could not load font ${stylingUiProperties.fontFamily}")
            }
            resolver.resolve(
                family,
                fontWeight ?: FontWeight.Normal,
                stylingUiProperties.fontStyle ?: FontStyle.Normal,
            )
            fontFamilyMap[stylingUiProperties.fontFamily ?: defaultFontFamily] ?: FontFamily.Default
        } catch (e: Exception) {
            onEventSent(LayoutContract.LayoutEvent.UiException(e, false))
            FontFamily.Default
        }
        return TextStyleUiState(
            TextStyle(
                color = stylingUiProperties.textColorState ?: getUiThemeColor(
                    stylingUiProperties.textColor,
                    isDarkModeEnabled,
                ),
                fontSize = stylingUiProperties.fontSize
                    ?.takeIf { it != Float.MIN_VALUE }
                    .let(::boundTextFontSize)?.sp
                    ?: TextUnit.Unspecified,
                fontFamily = fontFamily,
                fontWeight = fontWeight,
                fontStyle = stylingUiProperties.fontStyle,
                textAlign = stylingUiProperties.horizontalTextAlign ?: TextAlign.Start,
                baselineShift = stylingUiProperties.baselineTextAlign,
                letterSpacing = stylingUiProperties.letterSpacing
                    ?.takeIf { it != Float.MIN_VALUE }
                    .let(::boundTextLetterSpacing)?.sp
                    ?: TextUnit.Unspecified,
                textDecoration = stylingUiProperties.textDecoration,
                lineHeight = stylingUiProperties.lineHeight
                    ?.takeIf { it != Float.MIN_VALUE }
                    .let(::boundTextLineHeight)?.sp
                    ?: TextUnit.Unspecified,
            ),
            transformedText,
            stylingUiProperties.textTransform ?: TextUiTransform.None,
            // A line limit must be at least one, otherwise Text throws at composition time.
            // Treat zero or below as "no limit".
            stylingUiProperties.lineLimit?.takeIf { it > 0 } ?: Int.MAX_VALUE,
        )
    }

    private fun TextStylingUiProperties.applyProperties(properties: TextStylingUiProperties): TextStylingUiProperties =
        copy(
            textColor = textColor ?: properties.textColor,
            fontSize = fontSize ?: properties.fontSize,
            fontWeight = fontWeight ?: properties.fontWeight,
            fontStyle = fontStyle ?: properties.fontStyle,
            fontFamily = fontFamily ?: properties.fontFamily,
            letterSpacing = letterSpacing ?: properties.letterSpacing,
            lineHeight = lineHeight ?: properties.lineHeight,
            horizontalTextAlign = horizontalTextAlign ?: properties.horizontalTextAlign,
            baselineTextAlign = baselineTextAlign ?: properties.baselineTextAlign,
            textTransform = textTransform ?: properties.textTransform,
            textDecoration = textDecoration ?: properties.textDecoration,
            lineLimit = lineLimit ?: properties.lineLimit,
        )

    private val heightToVectorConverter: TwoWayConverter<HeightUiModel?, AnimationVector1D> =
        TwoWayConverter(
            convertToVector = {
                when (it) {
                    is HeightUiModel.Fixed -> AnimationVector(it.value)
                    is HeightUiModel.Percentage -> AnimationVector(it.value)
                    HeightUiModel.MatchParent -> AnimationVector(MATCH_PARENT)
                    HeightUiModel.WrapContent -> AnimationVector(WRAP_CONTENT)
                    null -> AnimationVector(0F)
                }
            },
            convertFromVector = {
                when (it.value) {
                    0F -> null
                    MATCH_PARENT -> HeightUiModel.MatchParent
                    WRAP_CONTENT -> HeightUiModel.WrapContent
                    else -> if (it.value > 1f) HeightUiModel.Fixed(it.value) else HeightUiModel.Percentage(it.value)
                }
            },
        )

    private val widthToVectorConverter: TwoWayConverter<WidthUiModel?, AnimationVector1D> =
        TwoWayConverter(
            convertToVector = {
                when (it) {
                    is WidthUiModel.Fixed -> AnimationVector(it.value)
                    is WidthUiModel.Percentage -> AnimationVector(it.value)
                    WidthUiModel.MatchParent -> AnimationVector(MATCH_PARENT)
                    WidthUiModel.WrapContent -> AnimationVector(WRAP_CONTENT)
                    null -> AnimationVector(0F)
                }
            },
            convertFromVector = {
                when (it.value) {
                    0F -> null
                    MATCH_PARENT -> WidthUiModel.MatchParent
                    WRAP_CONTENT -> WidthUiModel.WrapContent
                    else -> if (it.value > 1f) WidthUiModel.Fixed(it.value) else WidthUiModel.Percentage(it.value)
                }
            },
        )

    @Composable
    fun updateTextStyleTransitionData(
        textStyles: ImmutableList<StateBlock<TextStylingUiProperties>>?,
        breakpointIndex: Int,
        isPressed: Boolean,
        isDarkModeEnabled: Boolean,
        transitionTextStyling: TextStylingUiProperties,
        transitionDuration: Int,
        transitionStyleState: ConditionalStyleState,
    ): TransitionTextStylingUiProperties {
        val textStylesProperty =
            createTextProperties(isPressed, breakpointIndex, textStyles)
        val transition = updateTransition(transitionStyleState, label = "transitionStyle state")

        val textColorState = transition.animateColor({ tween(transitionDuration) }, label = "color") { state ->
            when (state) {
                ConditionalStyleState.Normal -> textStylesProperty.textColor?.let {
                    getUiThemeColor(
                        it,
                        isDarkModeEnabled,
                    )
                }

                ConditionalStyleState.Transition ->
                    transitionTextStyling.textColor?.let {
                        getUiThemeColor(
                            it,
                            isDarkModeEnabled,
                        )
                    } ?: textStylesProperty.textColor?.let {
                        getUiThemeColor(
                            it,
                            isDarkModeEnabled,
                        )
                    }
            } ?: Color.Unspecified
        }

        val fontWeight = transition.animateInt({ tween(transitionDuration) }, label = "fontWeight") { state ->
            when (state) {
                ConditionalStyleState.Normal -> textStylesProperty.fontWeight
                ConditionalStyleState.Transition -> transitionTextStyling.fontWeight ?: textStylesProperty.fontWeight
            } ?: FontWeight.Normal.weight
        }

        val fontSize = transition.animateFloat({ tween(transitionDuration) }, label = "fontSize") { state ->
            when (state) {
                ConditionalStyleState.Normal -> textStylesProperty.fontSize
                ConditionalStyleState.Transition -> transitionTextStyling.fontSize ?: textStylesProperty.fontSize
            } ?: Float.MIN_VALUE
        }

        val lineHeight = transition.animateFloat({ tween(transitionDuration) }, label = "lineHeight") { state ->
            when (state) {
                ConditionalStyleState.Normal -> textStylesProperty.lineHeight
                ConditionalStyleState.Transition -> transitionTextStyling.lineHeight ?: textStylesProperty.lineHeight
            } ?: Float.MIN_VALUE
        }

        val letterSpacing = transition.animateFloat({ tween(transitionDuration) }, label = "letterSpacing") { state ->
            when (state) {
                ConditionalStyleState.Normal -> textStylesProperty.letterSpacing

                ConditionalStyleState.Transition ->
                    transitionTextStyling.letterSpacing
                        ?: textStylesProperty.letterSpacing
            } ?: Float.MIN_VALUE
        }

        val lineLimit = transition.animateInt({ tween(transitionDuration) }, label = "lineLimit") { state ->
            when (state) {
                ConditionalStyleState.Normal -> textStylesProperty.lineLimit
                ConditionalStyleState.Transition -> transitionTextStyling.lineLimit ?: textStylesProperty.lineLimit
            } ?: Int.MAX_VALUE
        }

        val textColor = when (transitionStyleState) {
            ConditionalStyleState.Normal -> textStylesProperty.textColor
            ConditionalStyleState.Transition -> transitionTextStyling.textColor ?: textStylesProperty.textColor
        }
        val fontFamily = when (transitionStyleState) {
            ConditionalStyleState.Normal -> textStylesProperty.fontFamily
            ConditionalStyleState.Transition -> transitionTextStyling.fontFamily ?: textStylesProperty.fontFamily
        }

        val textTransform = when (transitionStyleState) {
            ConditionalStyleState.Normal -> textStylesProperty.textTransform
            ConditionalStyleState.Transition -> transitionTextStyling.textTransform ?: textStylesProperty.textTransform
        }

        val horizontalTextAlign =
            transition.animateValue(
                textAlignToVectorConverter,
                { tween(transitionDuration) },
                label = "textAlign",
            ) { state ->
                when (state) {
                    ConditionalStyleState.Normal -> textStylesProperty.horizontalTextAlign

                    ConditionalStyleState.Transition ->
                        transitionTextStyling.horizontalTextAlign
                            ?: textStylesProperty.horizontalTextAlign
                } ?: TextAlign.Start
            }

        val baselineTextAlign =
            transition.animateValue(
                baselineShiftToVectorConverter,
                { tween(transitionDuration) },
                label = "baselineTextAlign",
            ) { state ->
                when (state) {
                    ConditionalStyleState.Normal -> textStylesProperty.baselineTextAlign

                    ConditionalStyleState.Transition ->
                        transitionTextStyling.baselineTextAlign
                            ?: textStylesProperty.baselineTextAlign
                } ?: BaselineShift.None
            }

        val fontStyle =
            transition.animateValue(
                fontStyleToVectorConverter,
                { tween(transitionDuration) },
                label = "fontStyle",
            ) { state ->
                when (state) {
                    ConditionalStyleState.Normal -> textStylesProperty.fontStyle

                    ConditionalStyleState.Transition ->
                        transitionTextStyling.fontStyle
                            ?: textStylesProperty.fontStyle
                } ?: FontStyle.Normal
            }

        val textDecoration =
            transition.animateValue(
                textDecorationToVectorConverter,
                { tween(transitionDuration) },
                label = "textDecoration",
            ) { state ->
                when (state) {
                    ConditionalStyleState.Normal -> textStylesProperty.textDecoration

                    ConditionalStyleState.Transition ->
                        transitionTextStyling.textDecoration
                            ?: textStylesProperty.textDecoration
                } ?: TextDecoration.None
            }

        return remember(transition) {
            TransitionTextStylingUiProperties(
                textColor = textColor,
                fontFamily = fontFamily,
                textTransform = textTransform,
                textColorState = textColorState,
                fontWeight = fontWeight,
                fontSize = fontSize,
                lineHeight = lineHeight,
                horizontalTextAlign = horizontalTextAlign,
                baselineTextAlign = baselineTextAlign,
                fontStyle = fontStyle,
                letterSpacing = letterSpacing,
                textDecoration = textDecoration,
                lineLimit = lineLimit,
            )
        }
    }

    private val textAlignToVectorConverter: TwoWayConverter<TextAlign, AnimationVector1D> =
        TwoWayConverter(
            convertToVector = {
                when (it) {
                    TextAlign.Left, TextAlign.Start -> AnimationVector1D(1F)
                    TextAlign.Right, TextAlign.End -> AnimationVector1D(3F)
                    TextAlign.Center -> AnimationVector(2F)
                    else -> AnimationVector(1F)
                }
            },
            convertFromVector = {
                when (it.value) {
                    1F -> TextAlign.Start
                    2F -> TextAlign.Center
                    3F -> TextAlign.End
                    else -> TextAlign.Start
                }
            },
        )

    private val fontStyleToVectorConverter: TwoWayConverter<FontStyle, AnimationVector1D> =
        TwoWayConverter(
            convertToVector = {
                when (it) {
                    FontStyle.Normal -> AnimationVector1D(0F)
                    else -> AnimationVector(1F)
                }
            },
            convertFromVector = {
                when (it.value) {
                    0F -> FontStyle.Normal
                    else -> FontStyle.Italic
                }
            },
        )

    private val textDecorationToVectorConverter: TwoWayConverter<TextDecoration, AnimationVector1D> =
        TwoWayConverter(
            convertToVector = {
                when (it) {
                    TextDecoration.None -> AnimationVector1D(0F)
                    TextDecoration.Underline -> AnimationVector(1F)
                    else -> AnimationVector(-1F)
                }
            },
            convertFromVector = {
                when (it.value) {
                    0F -> TextDecoration.None
                    1F -> TextDecoration.Underline
                    else -> TextDecoration.LineThrough
                }
            },
        )

    private val baselineShiftToVectorConverter: TwoWayConverter<BaselineShift, AnimationVector1D> =
        TwoWayConverter(
            convertToVector = {
                when (it) {
                    BaselineShift.None -> AnimationVector1D(0F)
                    BaselineShift.Superscript -> AnimationVector(0.5F)
                    else -> AnimationVector(-0.5F)
                }
            },
            convertFromVector = {
                when (it.value) {
                    0F -> BaselineShift.None
                    0.5F -> BaselineShift.Superscript
                    else -> BaselineShift.Subscript
                }
            },
        )

    companion object {
        private const val DASHED_WIDTH = 10f
        private const val DASHED_SPACING = 10f
        private const val WRAP_CONTENT = -2f
        private const val MATCH_PARENT = -1f
    }
}

internal val paddingToVector: TwoWayConverter<PaddingValues?, AnimationVector4D> = TwoWayConverter(
    convertToVector = {
        // Read relative start/end as LTR; the decoded PaddingValues resolves them at layout time.
        AnimationVector4D(
            it?.calculateLeftPadding(LayoutDirection.Ltr)?.value ?: 0F,
            it?.calculateTopPadding()?.value ?: 0F,
            it?.calculateRightPadding(LayoutDirection.Ltr)?.value ?: 0F,
            it?.calculateBottomPadding()?.value ?: 0F,
        )
    },
    convertFromVector = ::paddingFromAnimationVector,
)

private fun paddingFromAnimationVector(vector: AnimationVector4D): PaddingValues? {
    val start = boundSpacingDp(vector.v1.dp)
    val top = boundSpacingDp(vector.v2.dp)
    val end = boundSpacingDp(vector.v3.dp)
    val bottom = boundSpacingDp(vector.v4.dp)
    return if (start == 0.dp && top == 0.dp && end == 0.dp && bottom == 0.dp) {
        null
    } else {
        PaddingValues(start, top, end, bottom)
    }
}

// Compose FontWeight accepts weights from 1 through 1000, including animated frames.
internal fun boundedFontWeight(weight: Int?): FontWeight? = weight?.let { FontWeight(it.coerceIn(1, 1000)) }

internal fun buildBackgroundImageRequest(
    context: Context,
    imageLoader: ImageLoader,
    url: String,
    maxEdgePx: Int = BACKGROUND_RENDITION_EDGE,
    decodeSize: CoilSize? = null,
): ImageRequest {
    val request = buildBoundedImageRequest(
        context = context,
        imageLoader = imageLoader,
        url = url,
        maxEdgePx = maxEdgePx,
        allowHardware = false,
        useOriginalSize = true,
    )
    val effectiveSize = decodeSize?.let { clampBackgroundDecodeSize(it, maxEdgePx) } ?: request.maxBitmapSize
    return request.newBuilder()
        .bitmapConfig(Bitmap.Config.ARGB_8888)
        .maxBitmapSize(effectiveSize)
        .precision(Precision.INEXACT)
        .build()
}

private fun copySoftwareArgb8888(source: Bitmap): Bitmap? = try {
    source.copy(Bitmap.Config.ARGB_8888, false)
} catch (_: OutOfMemoryError) {
    null
}

private fun renderBoundedArgb8888(source: Bitmap, targetSize: IntSize): Bitmap? {
    val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && source.config == Bitmap.Config.HARDWARE
    val drawSource = if (isHardware) {
        copySoftwareArgb8888(source) ?: return null
    } else {
        source
    }
    return try {
        val output = Bitmap.createBitmap(targetSize.width, targetSize.height, Bitmap.Config.ARGB_8888)
        output.density = source.density
        val canvas = Canvas(output)
        val dstRect = AndroidRect(0, 0, targetSize.width, targetSize.height)
        val paint = android.graphics.Paint()
        paint.isFilterBitmap = false
        canvas.drawBitmap(drawSource, null, dstRect, paint)
        output
    } catch (_: OutOfMemoryError) {
        null
    } finally {
        if (drawSource !== source) {
            drawSource.recycle()
        }
    }
}

private fun Bitmap.fitsDrawBudget(maxBytes: Long): Boolean {
    if (isRecycled || maxBytes < 1L) return false
    val baseBytes = rowBytes.toLong() * height
    val baseAlloc = allocationByteCount.toLong()
    if (baseBytes !in 1L..maxBytes || baseAlloc !in 1L..maxBytes) return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && hasGainmap()) {
        val gainmapBitmap = gainmap?.gainmapContents ?: return false
        if (gainmapBitmap.isRecycled) return false
        val gainmapBytes = gainmapBitmap.rowBytes.toLong() * gainmapBitmap.height
        val gainmapAlloc = gainmapBitmap.allocationByteCount.toLong()
        if (gainmapBytes < 0L || gainmapAlloc < 0L) return false
        if (gainmapBytes > maxBytes - baseBytes || gainmapAlloc > maxBytes - baseAlloc) return false
    }
    return true
}

private fun IntSize.fitPixelBudget(maxPixels: Long): IntSize {
    if (width.toLong() * height <= maxPixels) return this
    val wide = width >= height
    val longSide = maxOf(width, height)
    val shortSide = minOf(width, height)
    var low = 1
    var high = minOf(longSide.toLong(), maxPixels).toInt()
    while (low < high) {
        val mid = high - (high - low) / 2
        val midShort = (shortSide.toLong() * mid / longSide).toInt().coerceAtLeast(1)
        if (mid.toLong() * midShort <= maxPixels) {
            low = mid
        } else {
            high = mid - 1
        }
    }
    val short = (shortSide.toLong() * low / longSide).toInt().coerceAtLeast(1)
    return if (wide) IntSize(low, short) else IntSize(short, low)
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private fun observeWindowVisibility(observer: ViewTreeObserver, onChange: (Int) -> Unit): (ViewTreeObserver) -> Unit {
    val listener = ViewTreeObserver.OnWindowVisibilityChangeListener { onChange(it) }
    observer.addOnWindowVisibilityChangeListener(listener)
    return { it.removeOnWindowVisibilityChangeListener(listener) }
}

internal const val BACKGROUND_RENDITION_BYTES = 8 * 1024 * 1024
internal const val BACKGROUND_RENDITION_EDGE = 1024

// Peak software decode memory per pixel: 8 B/px (RGBA_F16 source) * 2 simultaneous buffers (EXIF transform).
internal const val BACKGROUND_PEAK_DECODE_BYTES_PER_PIXEL = 16L
private const val MAX_BACKGROUND_TEXTURE_EDGE = 2048
private const val BACKGROUND_RETRY_DELAY_MS = 1_000L

internal fun clampBackgroundDecodeSize(configured: CoilSize, fallbackEdge: Int): CoilSize = CoilSize(
    width = clampBackgroundDecodeDimension(configured.width, fallbackEdge),
    height = clampBackgroundDecodeDimension(configured.height, fallbackEdge),
)

internal fun estimateBackgroundDecodeBytes(decodeSize: CoilSize): Long {
    val width = (decodeSize.width as? Dimension.Pixels)?.px?.toLong() ?: BACKGROUND_RENDITION_EDGE.toLong()
    val height = (decodeSize.height as? Dimension.Pixels)?.px?.toLong() ?: BACKGROUND_RENDITION_EDGE.toLong()
    val pixels = width.coerceAtLeast(1L) * height.coerceAtLeast(1L)
    val maxPixels = Long.MAX_VALUE / BACKGROUND_PEAK_DECODE_BYTES_PER_PIXEL
    return pixels.coerceAtMost(maxPixels) * BACKGROUND_PEAK_DECODE_BYTES_PER_PIXEL
}

internal fun boundBackgroundDecodeSizeToBudget(decodeSize: CoilSize, budgetBytes: Long): CoilSize {
    val width = (decodeSize.width as? Dimension.Pixels)?.px ?: BACKGROUND_RENDITION_EDGE
    val height = (decodeSize.height as? Dimension.Pixels)?.px ?: BACKGROUND_RENDITION_EDGE
    val maxPixels = (budgetBytes / BACKGROUND_PEAK_DECODE_BYTES_PER_PIXEL).coerceAtLeast(1L)
    val bounded = IntSize(width.coerceAtLeast(1), height.coerceAtLeast(1)).fitPixelBudget(maxPixels)
    return CoilSize(bounded.width, bounded.height)
}

private fun clampBackgroundDecodeDimension(configured: Dimension, fallbackEdge: Int): Int = when (configured) {
    is Dimension.Pixels -> minOf(configured.px, fallbackEdge).coerceAtLeast(1)
    Dimension.Undefined -> fallbackEdge
}

private fun backgroundRenditionKey(decodeSize: CoilSize, url: String): String {
    val width = (decodeSize.width as? Dimension.Pixels)?.px
    val height = (decodeSize.height as? Dimension.Pixels)?.px
    return if (width != null && width == height) {
        "$width:$url"
    } else {
        "${width ?: 0}x${height ?: 0}:$url"
    }
}

// A thin bitmap can fit the byte budget while still exceeding a useful texture size.
private fun exceedsBackgroundRenditionEdge(size: IntSize): Boolean =
    maxOf(size.width, size.height) > MAX_BACKGROUND_TEXTURE_EDGE

private fun compactBackgroundSize(size: IntSize): IntSize {
    val longestEdge = maxOf(size.width, size.height)
    val targetEdge = minOf(BACKGROUND_RENDITION_EDGE, longestEdge)
    return IntSize(
        (size.width.toLong() * targetEdge / longestEdge).toInt().coerceAtLeast(1),
        (size.height.toLong() * targetEdge / longestEdge).toInt().coerceAtLeast(1),
    )
}

internal fun rasterizeBackgroundImage(
    image: Image,
    intrinsicSize: IntSize,
    maxBytes: Long = BACKGROUND_RENDITION_BYTES.toLong(),
): Bitmap {
    val byteBudget = maxBytes.coerceIn(ARGB_BYTES_PER_PIXEL, BACKGROUND_RENDITION_BYTES.toLong())
    val maxPixels = byteBudget / ARGB_BYTES_PER_PIXEL
    val argbPixels = intrinsicSize.width.toLong() * intrinsicSize.height
    val maxDefaultPixels = BACKGROUND_RENDITION_BYTES / ARGB_BYTES_PER_PIXEL
    val exceedsDefault = exceedsBackgroundRenditionEdge(intrinsicSize) || argbPixels > maxDefaultPixels
    val baseSize = if (exceedsDefault) compactBackgroundSize(intrinsicSize) else intrinsicSize
    val size = baseSize.fitPixelBudget(maxPixels)
    return Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888).also { bitmap ->
        val canvas = Canvas(bitmap)
        canvas.scale(size.width.toFloat() / intrinsicSize.width, size.height.toFloat() / intrinsicSize.height)
        if (image is DrawableImage) {
            val drawable = image.drawable
            val previousBounds = AndroidRect(drawable.bounds)
            try {
                drawable.setBounds(0, 0, intrinsicSize.width, intrinsicSize.height)
                drawable.draw(canvas)
            } finally {
                drawable.bounds = previousBounds
            }
        } else {
            image.draw(canvas)
        }
    }
}

private fun compactBackgroundBitmap(decoded: Bitmap): Bitmap {
    val (width, height) = compactBackgroundSize(IntSize(decoded.width, decoded.height))
    // A reused allocation can be larger than its current pixel dimensions.
    if (width == decoded.width && height == decoded.height) {
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { copy ->
            Canvas(copy).drawBitmap(decoded, null, AndroidRect(0, 0, width, height), null)
        }
    }
    return Bitmap.createScaledBitmap(decoded, width, height, true)
}

internal fun restoredIntrinsicSize(decodedSize: IntSize, decodeScaleFactor: Float): IntSize {
    if (!decodeScaleFactor.isFinite() || decodeScaleFactor <= 1f) return decodedSize
    return IntSize(
        width = (decodedSize.width * decodeScaleFactor).roundToInt().coerceAtLeast(1),
        height = (decodedSize.height * decodeScaleFactor).roundToInt().coerceAtLeast(1),
    )
}

internal fun DrawScope.drawBackgroundImage(
    image: ImageBitmap,
    alignment: Alignment,
    scale: ContentScale,
    intrinsicSize: IntSize = IntSize(image.width, image.height),
    byteBudget: Long = MAX_BACKGROUND_IMAGE_BYTES,
) {
    val source = image.asAndroidBitmap()
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return
    val geometry = computeBackgroundImageDrawGeometry(
        bitmapSize = intrinsicSize,
        containerSize = size,
        alignment = alignment,
        scale = scale,
        layoutDirection = layoutDirection,
    )
    val drawnImage = if (source.fitsDrawBudget(byteBudget)) {
        image
    } else {
        val maxArgbPixels = byteBudget / ARGB_BYTES_PER_PIXEL
        if (maxArgbPixels < 1L) return
        val fallbackSize = IntSize(source.width, source.height).fitPixelBudget(maxArgbPixels)
        val fallback = renderBoundedArgb8888(source, fallbackSize)?.takeIf {
            it.fitsDrawBudget(byteBudget)
        } ?: return
        fallback.asImageBitmap().also { it.prepareToDraw() }
    }
    // Scale on the canvas so redrawing never allocates a destination-sized bitmap.
    drawImage(
        image = drawnImage,
        dstOffset = geometry.dstOffset,
        dstSize = geometry.dstSize,
        filterQuality = FilterQuality.Low,
    )
}

/**
 * The canvas destination for a background image. This does not resize the decoded bitmap.
 *
 * [targetSize] is the mathematically "correct" scaled size for the source image (preserving its
 * aspect ratio), computed from [ContentScale.computeScaleFactor]. When the source image's aspect
 * ratio is very different from the destination's, that computation can drive one dimension down
 * to (or below) zero or drive it up to an excessive value. Keep the drawing footprint and
 * aspect ratio by scaling both dimensions down together, then floor each to at least one pixel.
 */
internal fun backgroundImageScaledBitmapSize(targetSize: Size): IntSize {
    val scaleDownFactor = minOf(
        1f,
        MAX_BACKGROUND_IMAGE_DIMENSION_PX / targetSize.width,
        MAX_BACKGROUND_IMAGE_DIMENSION_PX / targetSize.height,
    )
    return IntSize(
        width = (targetSize.width * scaleDownFactor).toInt().coerceAtLeast(1),
        height = (targetSize.height * scaleDownFactor).toInt().coerceAtLeast(1),
    )
}

/**
 * The offset at which to draw a background image, for the given [alignment].
 *
 * [scaledBitmapSize] must be the same clamped destination passed to the canvas, not the raw
 * target size, so alignment still applies when clamping engages.
 */
internal fun backgroundImageOffset(
    scaledBitmapSize: IntSize,
    containerSize: IntSize,
    alignment: Alignment,
    layoutDirection: LayoutDirection,
): IntOffset = alignment.align(
    size = scaledBitmapSize,
    space = containerSize,
    layoutDirection = layoutDirection,
)

internal data class BackgroundImageDrawGeometry(val dstOffset: IntOffset, val dstSize: IntSize)

internal fun computeBackgroundImageDrawGeometry(
    bitmapSize: IntSize,
    containerSize: Size,
    alignment: Alignment,
    scale: ContentScale,
    layoutDirection: LayoutDirection,
    isSampled: Boolean = false,
    decodeScaleFactor: Float = 1f,
): BackgroundImageDrawGeometry {
    val decodedSize = Size(bitmapSize.width.toFloat(), bitmapSize.height.toFloat())
    val effectiveScale = resolveEffectiveImageContentScale(
        contentScale = scale,
        isSampled = isSampled,
        decodeScaleFactor = decodeScaleFactor,
    )
    val targetSize = decodedSize.times(effectiveScale.computeScaleFactor(decodedSize, containerSize))
    val drawSize = backgroundImageScaledBitmapSize(targetSize)
    val offset = backgroundImageOffset(
        scaledBitmapSize = drawSize,
        containerSize = containerSize.toIntSize(),
        alignment = alignment,
        layoutDirection = layoutDirection,
    )
    return BackgroundImageDrawGeometry(dstOffset = offset, dstSize = drawSize)
}

private const val MAX_BACKGROUND_IMAGE_DIMENSION_PX = 4096f
private const val ARGB_BYTES_PER_PIXEL = 4L

private val RECTANGULAR_CLIP_MODIFIER: Modifier = Modifier.drawWithContent {
    clipRect {
        this@drawWithContent.drawContent()
    }
}

// 96 MiB keeps every drawn background strictly below Android's 100 MiB RecordingCanvas per-bitmap
// draw limit while preserving identity reuse for in-budget bitmaps up to 96 MiB.
private const val MAX_BACKGROUND_IMAGE_BYTES = 96L * 1024 * 1024

private const val DEFAULT_TEXT_FONT_SIZE_SP = 16f
private const val FONT_LINE_HEIGHT_MULTIPLIER = 2.0
private const val BASELINE_SHIFT_HEIGHT_MULTIPLIER = 0.5

internal fun boundTextMaxLines(
    requestedLineLimit: Int,
    lineHeightSp: Float?,
    fontSizeSp: Float?,
    density: Float,
    fontScale: Float,
    maxHeightPx: Int = MAX_SCROLL_CONTENT_PX,
    baselineShiftDepth: Int = 0,
): Int {
    val safeLimit = requestedLineLimit.takeIf { it > 0 } ?: Int.MAX_VALUE
    val safeMaxHeightPx = maxHeightPx.coerceAtLeast(1)
    val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeFontScale = fontScale.takeIf { it.isFinite() && it > 0f } ?: 1f
    val pxPerSp = safeDensity.toDouble() * safeFontScale.toDouble()
    val safeFontSizeSp = fontSizeSp?.takeIf { it.isFinite() && it > 0f } ?: DEFAULT_TEXT_FONT_SIZE_SP
    val safeLineHeightSp = lineHeightSp?.takeIf { it.isFinite() && it > 0f } ?: 0f
    val extraShiftMultiplier =
        (baselineShiftDepth - 1).coerceAtLeast(0).toDouble() * BASELINE_SHIFT_HEIGHT_MULTIPLIER
    val effectiveLineHeightSp = maxOf(
        safeLineHeightSp.toDouble(),
        safeFontSizeSp.toDouble() * (FONT_LINE_HEIGHT_MULTIPLIER + extraShiftMultiplier),
    )
    val effectiveLineHeightPx = ceil(effectiveLineHeightSp * pxPerSp)
    if (!effectiveLineHeightPx.isFinite() || effectiveLineHeightPx <= 0.0) {
        return 1
    }
    val ceiling = (safeMaxHeightPx.toDouble() / effectiveLineHeightPx)
        .toLong()
        .coerceIn(1L, Int.MAX_VALUE.toLong())
        .toInt()
    return minOf(safeLimit, ceiling)
}

@Composable
internal fun boundedTextMaxLines(
    requestedLineLimit: Int,
    textStyle: TextStyle,
    maxSpanFontSizeSp: Float = 0f,
    baselineShiftDepth: Int = 0,
): Int {
    val density = LocalDensity.current
    val resolvedStyle = resolveDefaults(textStyle, LocalLayoutDirection.current)
    val styleFontSizeSp = resolvedStyle.fontSize.takeIf { it.isSp }?.value
    val safeSpanFontSizeSp = maxSpanFontSizeSp.takeIf { it.isFinite() && it > 0f } ?: 0f
    val effectiveFontSizeSp = maxOf(
        styleFontSizeSp?.takeIf { it.isFinite() && it > 0f } ?: DEFAULT_TEXT_FONT_SIZE_SP,
        safeSpanFontSizeSp,
    )
    val lineHeightSp = when {
        resolvedStyle.lineHeight.isSp -> resolvedStyle.lineHeight.value
        resolvedStyle.lineHeight.isEm -> resolvedStyle.lineHeight.value * effectiveFontSizeSp
        else -> null
    }
    return boundTextMaxLines(
        requestedLineLimit = requestedLineLimit,
        lineHeightSp = lineHeightSp,
        fontSizeSp = effectiveFontSizeSp,
        density = density.density,
        fontScale = density.fontScale,
        baselineShiftDepth = baselineShiftDepth,
    )
}
