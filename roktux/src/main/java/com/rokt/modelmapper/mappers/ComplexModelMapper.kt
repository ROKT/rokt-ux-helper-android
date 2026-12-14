package com.rokt.modelmapper.mappers

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.rokt.modelmapper.data.BindData
import com.rokt.modelmapper.data.CATALOG_ITEM_NAMESPACE
import com.rokt.modelmapper.data.CREATIVE_COPY_NAMESPACE
import com.rokt.modelmapper.data.CREATIVE_LINKS_NAMESPACE
import com.rokt.modelmapper.data.CREATIVE_RESPONSE_NAMESPACE
import com.rokt.modelmapper.data.TemplateDataPrefix
import com.rokt.modelmapper.data.bindModel
import com.rokt.modelmapper.data.getCatalogItemImages
import com.rokt.modelmapper.data.getOfferImages
import com.rokt.modelmapper.hmap.TypedKey
import com.rokt.modelmapper.hmap.get
import com.rokt.modelmapper.mappers.ExperienceModelMapperImpl.Companion.KEY_ACTION
import com.rokt.modelmapper.mappers.ExperienceModelMapperImpl.Companion.KEY_ALT
import com.rokt.modelmapper.mappers.ExperienceModelMapperImpl.Companion.KEY_DARK
import com.rokt.modelmapper.mappers.ExperienceModelMapperImpl.Companion.KEY_LIGHT
import com.rokt.modelmapper.mappers.ExperienceModelMapperImpl.Companion.KEY_TITLE
import com.rokt.modelmapper.uimodel.Action
import com.rokt.modelmapper.uimodel.BackgroundImageUiModel
import com.rokt.modelmapper.uimodel.BooleanWhenUiCondition
import com.rokt.modelmapper.uimodel.ButtonUiModel
import com.rokt.modelmapper.uimodel.CatalogItemModel
import com.rokt.modelmapper.uimodel.ConditionalTransitionModifier
import com.rokt.modelmapper.uimodel.DataImageIndicators
import com.rokt.modelmapper.uimodel.DataImageTransition
import com.rokt.modelmapper.uimodel.DataImageTransition.Type
import com.rokt.modelmapper.uimodel.EqualityWhenUiCondition
import com.rokt.modelmapper.uimodel.ExistenceWhenUiCondition
import com.rokt.modelmapper.uimodel.HeightUiModel
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.uimodel.ModifierProperties
import com.rokt.modelmapper.uimodel.Module
import com.rokt.modelmapper.uimodel.OfferModel
import com.rokt.modelmapper.uimodel.OrderableWhenUiCondition
import com.rokt.modelmapper.uimodel.ProgressUiDirection
import com.rokt.modelmapper.uimodel.ResponseOptionModel
import com.rokt.modelmapper.uimodel.StateBlock
import com.rokt.modelmapper.uimodel.StringWhenUiCondition
import com.rokt.modelmapper.uimodel.TextStylingUiProperties
import com.rokt.modelmapper.uimodel.ThemeColorUiModel
import com.rokt.modelmapper.uimodel.WhenUiHidden
import com.rokt.modelmapper.uimodel.WhenUiPredicate
import com.rokt.modelmapper.uimodel.WhenUiTransition
import com.rokt.modelmapper.uimodel.WidthUiModel
import com.rokt.network.model.BasicStateStylingBlock
import com.rokt.network.model.BooleanWhenCondition
import com.rokt.network.model.CarouselActiveIndicatorMode
import com.rokt.network.model.CarouselTransition
import com.rokt.network.model.CatalogDropdownStyles
import com.rokt.network.model.CatalogImageGalleryIndicatorStyles
import com.rokt.network.model.CatalogImageGalleryStyles
import com.rokt.network.model.DataImageCarouselIndicatorStyles
import com.rokt.network.model.DataImageCarouselIndicators
import com.rokt.network.model.DimensionHeightValue
import com.rokt.network.model.DimensionWidthValue
import com.rokt.network.model.EqualityWhenCondition
import com.rokt.network.model.ExistenceWhenCondition
import com.rokt.network.model.FormStateStylingBlock
import com.rokt.network.model.InTransition
import com.rokt.network.model.IndicatorStyles
import com.rokt.network.model.InputValidation
import com.rokt.network.model.LayoutSchemaModel
import com.rokt.network.model.OrderableWhenCondition
import com.rokt.network.model.OutTransition
import com.rokt.network.model.PlaceholderPredicate
import com.rokt.network.model.ProgressIndicatorStyles
import com.rokt.network.model.ProgressionDirection
import com.rokt.network.model.StringWhenCondition
import com.rokt.network.model.WhenHidden
import com.rokt.network.model.WhenPredicate
import com.rokt.network.model.WhenTransition
import com.rokt.roktux.utils.replaceCatalogRuntimePlaceholders
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap

private const val defaultStartPosition = 1
private const val defaultAccessibilityHidden = true
private const val dataImageCarouselCustomKeyPrefix = "DataImageCarousel."
private const val minDataImageCarouselIntervalMillis = 1_000L
private const val catalogImageGalleryCustomStateKey = "imageCarouselPosition"
private const val catalogDropdownCustomStateKeyPrefix = "CatalogDropdown."
private const val FALLBACK_CLOSE_ICON_NAME = "Close"
private const val FALLBACK_CLOSE_ICON_FONT_SIZE = 20f
private const val FALLBACK_CLOSE_ICON_LIGHT_COLOR = "#222222"
private const val FALLBACK_CLOSE_ICON_DARK_COLOR = "#FFFFFF"
internal const val MAX_WHEN_TRANSITION_DURATION_MS = 5_000

internal fun transformProgressIndicator(
    progressIndicatorModel: LayoutSchemaModel.ProgressIndicator,
    imageNodeBudget: ImageNodeBudget? = null,
    bindData: (value: String) -> BindData,
): LayoutSchemaUiModel.ProgressIndicatorUiModel {
    val ownStyles: ImmutableList<BasicStateStylingBlock<ProgressIndicatorStyles>>? =
        progressIndicatorModel.node.styles?.elements?.own?.toImmutableList()
    val ownModifiers = ownStyles.transformModifier(
        transformSpacing = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.spacing } },
        transformDimension = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.dimension } },
        transformBackground = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.background } },
        transformBorder = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.border } },
        transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
        imageNodeBudget = imageNodeBudget,
    )

    val conditionalStyleTransition = progressIndicatorModel.node.styles?.conditionalTransitions?.let {
        ConditionalTransitionModifier(
            modifier = transformModifier(
                it.value.own?.spacing,
                it.value.own?.dimension,
                it.value.own?.background,
                it.value.own?.border,
                it.value.own?.container,
                allowBackgroundImage = false,
            ),
            predicates = it.predicates.map { predicate -> predicate.transformWhenPredicate() }.toImmutableList(),
            duration = it.duration.coerceAtLeast(0),
        )
    }

    return LayoutSchemaUiModel.ProgressIndicatorUiModel(
        ownModifiers = ownModifiers,
        containerProperties = ownStyles.transformContainer(
            transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
            transformFlexChild = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.flexChild } },
        ),
        conditionalTransitionModifiers = conditionalStyleTransition,
        startPosition = progressIndicatorModel.node.startPosition ?: defaultStartPosition,
        accessibilityHidden = progressIndicatorModel.node.accessibilityHidden ?: defaultAccessibilityHidden,
        indicatorText = bindData(progressIndicatorModel.node.indicator),
        indicator = transformProgressIndicatorItem(
            indicator = progressIndicatorModel.node.styles?.elements?.indicator,
            allowBackgroundImage = false,
        ),
        activeIndicator = progressIndicatorModel.node.styles?.elements?.activeIndicator?.let {
            transformProgressIndicatorItem(
                indicator = it,
                allowBackgroundImage = false,
            )
        },
        seenIndicator = progressIndicatorModel.node.styles?.elements?.seenIndicator?.let {
            transformProgressIndicatorItem(
                indicator = it,
                allowBackgroundImage = false,
            )
        },
    )
}

internal fun transformProgressIndicatorItem(
    indicator: List<BasicStateStylingBlock<IndicatorStyles>>?,
    imageNodeBudget: ImageNodeBudget? = null,
    allowBackgroundImage: Boolean = true,
): LayoutSchemaUiModel.ProgressIndicatorItemUiModel {
    val ownModifiers = indicator?.toImmutableList().transformModifier(
        transformSpacing = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.spacing } },
        transformDimension = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.dimension } },
        transformBackground = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.background } },
        transformBorder = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.border } },
        transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
        imageNodeBudget = if (allowBackgroundImage) imageNodeBudget else null,
        allowBackgroundImage = allowBackgroundImage,
    )

    return LayoutSchemaUiModel.ProgressIndicatorItemUiModel(
        ownModifiers = ownModifiers,
        containerProperties = indicator?.toImmutableList().transformContainer(
            transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
            transformFlexChild = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.flexChild } },
        ),
        textStyles = indicator?.toImmutableList()
            ?.transformTextStyles { indicatorStyles ->
                indicatorStyles.toBasicStateStylingBlock { it.text }
            },
        conditionalTransitionModifiers = null,
    )
}

internal fun transformCreativeResponse(
    responseModel: LayoutSchemaModel.CreativeResponse,
    offerModel: OfferModel?,
    imageNodeBudget: ImageNodeBudget? = null,
    transformLayoutSchemaChildren: (model: LayoutSchemaModel, responseKey: String) -> LayoutSchemaUiModel?,
): LayoutSchemaUiModel.CreativeResponseUiModel {
    val ownStyles = responseModel.node.styles?.elements?.own?.toImmutableList()
    val ownModifiers = ownStyles.transformModifier(
        transformSpacing = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.spacing } },
        transformDimension = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.dimension } },
        transformBackground = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.background } },
        transformBorder = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.border } },
        transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
        imageNodeBudget = imageNodeBudget,
    )
    val responseKey = responseModel.node.responseKey

    val conditionalStyleTransition = responseModel.node.styles?.conditionalTransitions?.let {
        ConditionalTransitionModifier(
            modifier = transformModifier(
                it.value.own?.spacing,
                it.value.own?.dimension,
                it.value.own?.background,
                it.value.own?.border,
                it.value.own?.container,
                allowBackgroundImage = false,
            ),
            predicates = it.predicates.map { predicate -> predicate.transformWhenPredicate() }.toImmutableList(),
            duration = it.duration.coerceAtLeast(0),
        )
    }

    return LayoutSchemaUiModel.CreativeResponseUiModel(
        ownModifiers = ownModifiers,
        containerProperties = ownStyles.transformContainer(
            transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
            transformFlexChild = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.flexChild } },
        ),
        conditionalTransitionModifiers = conditionalStyleTransition,
        openLinks = transformOpenLinks(responseModel.node.openLinks),
        responseOption = bindModel<ResponseOptionModel>(responseKey, offerModel),
        children = responseModel.node.children.mapNotNull { child ->
            transformLayoutSchemaChildren(
                child,
                responseKey,
            )
        }.toImmutableList(),
    )
}

internal fun transformCatalogResponseButton(
    catalogResponseModel: LayoutSchemaModel.CatalogResponseButton,
    offerModel: OfferModel?,
    itemIndex: Int,
    imageNodeBudget: ImageNodeBudget? = null,
    transformLayoutSchemaChildren: (LayoutSchemaModel) -> LayoutSchemaUiModel?,
): LayoutSchemaUiModel.CatalogResponseButtonUiModel {
    val ownStyles = catalogResponseModel.node.styles?.elements?.own?.toImmutableList()
    val ownModifiers = ownStyles.transformModifier(
        transformSpacing = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.spacing } },
        transformDimension = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.dimension } },
        transformBackground = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.background } },
        transformBorder = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.border } },
        transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
        imageNodeBudget = imageNodeBudget,
    )
    val conditionalStyleTransition = catalogResponseModel.node.styles?.conditionalTransitions?.let {
        ConditionalTransitionModifier(
            modifier = transformModifier(
                it.value.own?.spacing,
                it.value.own?.dimension,
                it.value.own?.background,
                it.value.own?.border,
                it.value.own?.container,
                allowBackgroundImage = false,
            ),
            predicates = it.predicates.map { predicate -> predicate.transformWhenPredicate() }.toImmutableList(),
            duration = it.duration.coerceAtLeast(0),
        )
    }

    return LayoutSchemaUiModel.CatalogResponseButtonUiModel(
        ownModifiers = ownModifiers,
        containerProperties = ownStyles.transformContainer(
            transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
            transformFlexChild = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.flexChild } },
        ),
        conditionalTransitionModifiers = conditionalStyleTransition,
        children = catalogResponseModel.node.children.mapNotNull { child ->
            transformLayoutSchemaChildren(
                child,
            )
        }.toImmutableList(),
        catalogItemModel = bindModel<CatalogItemModel>(offerModel = offerModel, itemIndex = itemIndex)?.properties,
        transactionData = offerModel?.transactionData,
    )
}

internal fun transformCatalogDevicePayButton(
    catalogDevicePayButton: LayoutSchemaModel.CatalogDevicePayButton,
    offerModel: OfferModel?,
    itemIndex: Int,
    imageNodeBudget: ImageNodeBudget? = null,
    transformLayoutSchemaChildren: (LayoutSchemaModel) -> LayoutSchemaUiModel?,
): LayoutSchemaUiModel.CatalogDevicePayButtonUiModel {
    val ownStyles = catalogDevicePayButton.node.styles?.elements?.own?.toImmutableList()
    val ownModifiers = ownStyles.transformModifier(
        transformSpacing = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.spacing } },
        transformDimension = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.dimension } },
        transformBackground = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.background } },
        transformBorder = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.border } },
        transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
        imageNodeBudget = imageNodeBudget,
    )
    val conditionalStyleTransition = catalogDevicePayButton.node.styles?.conditionalTransitions?.let {
        ConditionalTransitionModifier(
            modifier = transformModifier(
                it.value.own?.spacing,
                it.value.own?.dimension,
                it.value.own?.background,
                it.value.own?.border,
                it.value.own?.container,
                allowBackgroundImage = false,
            ),
            predicates = it.predicates.map { predicate -> predicate.transformWhenPredicate() }.toImmutableList(),
            duration = it.duration.coerceAtLeast(0),
        )
    }

    return LayoutSchemaUiModel.CatalogDevicePayButtonUiModel(
        ownModifiers = ownModifiers,
        containerProperties = ownStyles.transformContainer(
            transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
            transformFlexChild = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.flexChild } },
        ),
        conditionalTransitionModifiers = conditionalStyleTransition,
        children = catalogDevicePayButton.node.children.mapNotNull { child ->
            transformLayoutSchemaChildren(child)
        }.toImmutableList(),
        catalogItemModel = bindModel<CatalogItemModel>(offerModel = offerModel, itemIndex = itemIndex)?.properties,
        paymentProvider = catalogDevicePayButton.node.provider,
        validatorFieldKeys = catalogDevicePayButton.node.validatorTriggerConfig
            ?.validatorFieldKeys
            .orEmpty()
            .toImmutableList(),
        transactionData = offerModel?.transactionData,
        a11yLabel = catalogDevicePayButton.node.a11yLabel,
    )
}

internal fun transformCloseButton(
    closeButtonModel: LayoutSchemaModel.CloseButton,
    imageNodeBudget: ImageNodeBudget? = null,
    transformLayoutSchemaChildren: (LayoutSchemaModel) -> LayoutSchemaUiModel?,
): LayoutSchemaUiModel.CloseButtonUiModel {
    val ownStyles = closeButtonModel.node.styles?.elements?.own?.toImmutableList()
    val ownModifiers = ownStyles.transformModifier(
        transformSpacing = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.spacing } },
        transformDimension = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.dimension } },
        transformBackground = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.background } },
        transformBorder = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.border } },
        transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
        imageNodeBudget = imageNodeBudget,
    )

    val conditionalStyleTransition = closeButtonModel.node.styles?.conditionalTransitions?.let {
        ConditionalTransitionModifier(
            modifier = transformModifier(
                it.value.own?.spacing,
                it.value.own?.dimension,
                it.value.own?.background,
                it.value.own?.border,
                it.value.own?.container,
                allowBackgroundImage = false,
            ),
            predicates = it.predicates.map { predicate -> predicate.transformWhenPredicate() }.toImmutableList(),
            duration = it.duration.coerceAtLeast(0),
        )
    }

    val mappedChildren = closeButtonModel.node.children.mapNotNull { child ->
        transformLayoutSchemaChildren(
            child,
        )
    }
    val effectiveChildren = if (imageNodeBudget?.omittedAnyImage == true &&
        !hasVisibleCloseButtonContent(
            ownModifiers = ownModifiers,
            allowOwnBackground = conditionalStyleTransition == null,
            children = mappedChildren,
        )
    ) {
        mappedChildren + createFallbackCloseIcon()
    } else {
        mappedChildren
    }

    return LayoutSchemaUiModel.CloseButtonUiModel(
        ownModifiers = ownModifiers,
        containerProperties = ownStyles.transformContainer(
            transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
            transformFlexChild = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.flexChild } },
        ),
        conditionalTransitionModifiers = conditionalStyleTransition,
        dismissalMethod = closeButtonModel.node.dismissalMethod,
        children = effectiveChildren.toImmutableList(),
    )
}

private fun PaddingValues.hasPositiveHorizontalPadding(): Boolean =
    calculateLeftPadding(LayoutDirection.Ltr) + calculateRightPadding(LayoutDirection.Ltr) > 0.dp

private fun PaddingValues.hasPositiveVerticalPadding(): Boolean =
    calculateTopPadding() + calculateBottomPadding() > 0.dp

private fun BackgroundImageUiModel.rendersInTheme(isDarkMode: Boolean): Boolean {
    val resolved = if (isDarkMode && url.dark != null) url.dark else url.light
    return !resolved.isNullOrBlank()
}

private fun LayoutSchemaUiModel.ImageUiModel.rendersInTheme(isDarkMode: Boolean): Boolean {
    val resolved = if (isDarkMode) darkUrl ?: lightUrl else lightUrl
    return resolved.isNotBlank()
}

private fun List<StateBlock<ModifierProperties>>?.hasSizedBackgroundImage(isDarkMode: Boolean): Boolean {
    if (isNullOrEmpty()) return false
    var backgroundImage: BackgroundImageUiModel? = null
    var width: WidthUiModel? = null
    var height: HeightUiModel? = null
    var minWidth: Dp? = null
    var minHeight: Dp? = null
    var padding: PaddingValues? = null
    for (block in this) {
        val default = block.default
        if (default != null) {
            default.backgroundImage?.let { backgroundImage = it }
            default.width?.let { width = it }
            default.height?.let { height = it }
            default.minWidth?.let { minWidth = it }
            default.minHeight?.let { minHeight = it }
            default.padding?.let { padding = it }
        }
        if (backgroundImage?.rendersInTheme(isDarkMode) != true) return false
        val hasPositiveWidth = when (val currentWidth = width) {
            is WidthUiModel.Fixed -> (transformSize(currentWidth.value) ?: 0f) > 0f
            is WidthUiModel.WrapContent -> padding?.hasPositiveHorizontalPadding() == true
            else -> (minWidth ?: 0.dp) > 0.dp || padding?.hasPositiveHorizontalPadding() == true
        }
        val hasPositiveHeight = when (val currentHeight = height) {
            is HeightUiModel.Fixed -> (transformSize(currentHeight.value) ?: 0f) > 0f
            is HeightUiModel.WrapContent -> padding?.hasPositiveVerticalPadding() == true
            else -> (minHeight ?: 0.dp) > 0.dp || padding?.hasPositiveVerticalPadding() == true
        }
        if (!hasPositiveWidth || !hasPositiveHeight) return false
    }
    return true
}

private fun LayoutSchemaUiModel.DataImageCarouselUiModel.rendersInTheme(isDarkMode: Boolean): Boolean =
    images.values.any { image ->
        val resolved = if (isDarkMode) image.darkUrl else image.lightUrl
        !resolved.isNullOrBlank()
    }

private fun LayoutSchemaUiModel.CatalogImageGalleryUiModel.rendersInTheme(isDarkMode: Boolean): Boolean =
    images.values.any { it.rendersInTheme(isDarkMode) }

private fun BindData.Value.renderWithoutCatalogRuntime(richText: Boolean): String = render(
    richText = richText,
    catalogValue = { null },
) { template ->
    template.replaceCatalogRuntimePlaceholders(emptyMap(), richText)
}

private fun BindData.hasVisibleText(richText: Boolean): Boolean = when (this) {
    is BindData.Value -> renderWithoutCatalogRuntime(richText).isNotBlank()
    is BindData.State -> true
    BindData.Undefined -> false
}

private fun hasVisibleCloseButtonContent(
    ownModifiers: ImmutableList<StateBlock<ModifierProperties>>?,
    allowOwnBackground: Boolean,
    children: List<LayoutSchemaUiModel>,
): Boolean {
    val hasLight = hasVisibleCloseButtonContentForTheme(
        ownModifiers = ownModifiers,
        allowOwnBackground = allowOwnBackground,
        children = children,
        isDarkMode = false,
    )
    if (!hasLight) return false
    return hasVisibleCloseButtonContentForTheme(
        ownModifiers = ownModifiers,
        allowOwnBackground = allowOwnBackground,
        children = children,
        isDarkMode = true,
    )
}

private fun BindData.rendersTextView(richText: Boolean): Boolean = when (this) {
    is BindData.Value -> renderWithoutCatalogRuntime(richText).isNotEmpty()
    is BindData.State -> true
    BindData.Undefined -> false
}

private fun ButtonUiModel.rendersButton(): Boolean = when (this) {
    is LayoutSchemaUiModel.CatalogImageGalleryControlButtonUiModel -> false

    is LayoutSchemaUiModel.CreativeResponseUiModel -> {
        val properties = responseOption?.properties
        properties != null && properties.get(TypedKey<Action>(KEY_ACTION)) != Action.ExternalPaymentTrigger
    }

    else -> true
}

private fun LayoutSchemaUiModel.rendersOwnBackground(): Boolean = when (this) {
    is LayoutSchemaUiModel.ColumnUiModel -> true
    is LayoutSchemaUiModel.RowUiModel -> true
    is LayoutSchemaUiModel.BoxUiModel -> true
    is LayoutSchemaUiModel.BasicTextUiModel -> value.rendersTextView(richText = false)
    is LayoutSchemaUiModel.RichTextUiModel -> value.rendersTextView(richText = true)
    is LayoutSchemaUiModel.IconUiModel -> value.isNotEmpty()
    is ButtonUiModel -> rendersButton()
    else -> false
}

private fun hasVisibleCloseButtonContentForTheme(
    ownModifiers: ImmutableList<StateBlock<ModifierProperties>>?,
    allowOwnBackground: Boolean,
    children: List<LayoutSchemaUiModel>,
    isDarkMode: Boolean,
): Boolean {
    if (allowOwnBackground && ownModifiers.hasSizedBackgroundImage(isDarkMode)) return true
    val stack = ArrayDeque<LayoutSchemaUiModel>()
    children.forEach { stack.addLast(it) }
    while (stack.isNotEmpty()) {
        val node = stack.removeLast()
        if (node is LayoutSchemaUiModel.WhenUiModel) {
            continue
        }
        if (node is ButtonUiModel && !node.rendersButton()) {
            continue
        }
        if (node.rendersOwnBackground() &&
            node.conditionalTransitionModifiers == null &&
            node.ownModifiers.hasSizedBackgroundImage(isDarkMode)
        ) {
            return true
        }
        when (node) {
            is LayoutSchemaUiModel.ImageUiModel -> if (node.rendersInTheme(isDarkMode)) return true
            is LayoutSchemaUiModel.IconUiModel -> if (node.value.isNotEmpty()) return true
            is LayoutSchemaUiModel.BasicTextUiModel -> if (node.value.hasVisibleText(richText = false)) return true
            is LayoutSchemaUiModel.RichTextUiModel -> if (node.value.hasVisibleText(richText = true)) return true
            is LayoutSchemaUiModel.DataImageCarouselUiModel -> if (node.rendersInTheme(isDarkMode)) return true
            is LayoutSchemaUiModel.CatalogImageGalleryUiModel -> if (node.rendersInTheme(isDarkMode)) return true
            is LayoutSchemaUiModel.ColumnUiModel -> node.children.filterNotNull().forEach { stack.addLast(it) }
            is LayoutSchemaUiModel.RowUiModel -> node.children.filterNotNull().forEach { stack.addLast(it) }
            is LayoutSchemaUiModel.BoxUiModel -> node.children.filterNotNull().forEach { stack.addLast(it) }
            is ButtonUiModel -> node.children.filterNotNull().forEach { stack.addLast(it) }
            else -> Unit
        }
    }
    return false
}

private fun createFallbackCloseIcon(): LayoutSchemaUiModel.IconUiModel = LayoutSchemaUiModel.IconUiModel(
    ownModifiers = null,
    containerProperties = null,
    conditionalTransitionModifiers = null,
    textStyles = persistentListOf(
        StateBlock(
            default = TextStylingUiProperties(
                fontSize = FALLBACK_CLOSE_ICON_FONT_SIZE,
                textColor = ThemeColorUiModel(
                    light = FALLBACK_CLOSE_ICON_LIGHT_COLOR,
                    dark = FALLBACK_CLOSE_ICON_DARK_COLOR,
                ),
            ),
        ),
    ),
    accessibilityHidden = true,
    value = FALLBACK_CLOSE_ICON_NAME,
)

internal fun transformStaticLink(
    staticLinkModel: LayoutSchemaModel.StaticLink,
    imageNodeBudget: ImageNodeBudget? = null,
    transformLayoutSchemaChildren: (LayoutSchemaModel) -> LayoutSchemaUiModel?,
): LayoutSchemaUiModel.StaticLinkUiModel {
    val ownStyles = staticLinkModel.node.styles?.elements?.own?.toImmutableList()
    val ownModifiers = ownStyles.transformModifier(
        transformSpacing = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.spacing } },
        transformDimension = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.dimension } },
        transformBackground = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.background } },
        transformBorder = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.border } },
        transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
        imageNodeBudget = imageNodeBudget,
    )
    val conditionalStyleTransition = staticLinkModel.node.styles?.conditionalTransitions?.let {
        ConditionalTransitionModifier(
            modifier = transformModifier(
                it.value.own?.spacing,
                it.value.own?.dimension,
                it.value.own?.background,
                it.value.own?.border,
                it.value.own?.container,
                allowBackgroundImage = false,
            ),
            predicates = it.predicates.map { predicate -> predicate.transformWhenPredicate() }.toImmutableList(),
            duration = it.duration.coerceAtLeast(0),
        )
    }

    return LayoutSchemaUiModel.StaticLinkUiModel(
        ownModifiers = ownModifiers,
        containerProperties = ownStyles.transformContainer(
            transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
            transformFlexChild = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.flexChild } },
        ),
        conditionalTransitionModifiers = conditionalStyleTransition,
        openLinks = transformOpenLinks(staticLinkModel.node.open),
        src = staticLinkModel.node.src,
        children = staticLinkModel.node.children.mapNotNull { child ->
            transformLayoutSchemaChildren(
                child,
            )
        }.toImmutableList(),
    )
}

internal fun transformToggleButtonStateTrigger(
    toggleButtonModel: LayoutSchemaModel.ToggleButtonStateTrigger,
    imageNodeBudget: ImageNodeBudget? = null,
    transformLayoutSchemaChildren: (LayoutSchemaModel) -> LayoutSchemaUiModel?,
): LayoutSchemaUiModel.ToggleButtonStateTriggerUiModel {
    val ownStyles = toggleButtonModel.node.styles?.elements?.own?.toImmutableList()
    val ownModifiers = ownStyles.transformModifier(
        transformSpacing = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.spacing } },
        transformDimension = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.dimension } },
        transformBackground = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.background } },
        transformBorder = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.border } },
        transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
        imageNodeBudget = imageNodeBudget,
    )

    val conditionalStyleTransition = toggleButtonModel.node.styles?.conditionalTransitions?.let {
        ConditionalTransitionModifier(
            modifier = transformModifier(
                it.value.own?.spacing,
                it.value.own?.dimension,
                it.value.own?.background,
                it.value.own?.border,
                it.value.own?.container,
                allowBackgroundImage = false,
            ),
            predicates = it.predicates.map { predicate -> predicate.transformWhenPredicate() }.toImmutableList(),
            duration = it.duration.coerceAtLeast(0),
        )
    }

    return LayoutSchemaUiModel.ToggleButtonStateTriggerUiModel(
        ownModifiers = ownModifiers,
        containerProperties = ownStyles.transformContainer(
            transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
            transformFlexChild = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.flexChild } },
        ),
        conditionalTransitionModifiers = conditionalStyleTransition,
        children = toggleButtonModel.node.children.mapNotNull { child ->
            transformLayoutSchemaChildren(
                child,
            )
        }.toImmutableList(),
        customStateKey = toggleButtonModel.node.customStateKey,
    )
}

internal fun transformProgressControl(
    progressControlModel: LayoutSchemaModel.ProgressControl,
    imageNodeBudget: ImageNodeBudget? = null,
    transformLayoutSchemaChildren: (LayoutSchemaModel) -> LayoutSchemaUiModel?,
): LayoutSchemaUiModel.ProgressControlUiModel {
    val ownStyles = progressControlModel.node.styles?.elements?.own?.toImmutableList()
    val ownModifiers = ownStyles.transformModifier(
        transformSpacing = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.spacing } },
        transformDimension = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.dimension } },
        transformBackground = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.background } },
        transformBorder = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.border } },
        transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
        imageNodeBudget = imageNodeBudget,
    )

    val conditionalStyleTransition = progressControlModel.node.styles?.conditionalTransitions?.let {
        ConditionalTransitionModifier(
            modifier = transformModifier(
                it.value.own?.spacing,
                it.value.own?.dimension,
                it.value.own?.background,
                it.value.own?.border,
                it.value.own?.container,
                allowBackgroundImage = false,
            ),
            predicates = it.predicates.map { predicate -> predicate.transformWhenPredicate() }.toImmutableList(),
            duration = it.duration.coerceAtLeast(0),
        )
    }

    return LayoutSchemaUiModel.ProgressControlUiModel(
        ownModifiers = ownModifiers,
        containerProperties = ownStyles.transformContainer(
            transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
            transformFlexChild = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.flexChild } },
        ),
        conditionalTransitionModifiers = conditionalStyleTransition,
        children = progressControlModel.node.children.mapNotNull { child ->
            transformLayoutSchemaChildren(
                child,
            )
        }.toImmutableList(),
        progressionDirection = progressControlModel.node.direction.toProgressionUiModel(),
    )
}

internal fun transformWhen(
    whenModel: LayoutSchemaModel.When,
    transformLayoutSchemaChildren: (LayoutSchemaModel) -> LayoutSchemaUiModel?,
    bindPlaceholderValue: (String) -> BindData = { BindData.Undefined },
): LayoutSchemaUiModel.WhenUiModel = LayoutSchemaUiModel.WhenUiModel(
    predicates = whenModel.node.predicates.map { it.transformWhenPredicate(bindPlaceholderValue) }.toImmutableList(),
    children = whenModel.node.children.mapNotNull { child ->
        transformLayoutSchemaChildren(child)
    }.toImmutableList(),
    transition = whenModel.node.transition?.toTransitionUiModel() ?: WhenUiTransition(
        EnterTransition.None,
        ExitTransition.None,
    ),
    hide = whenModel.node.hide?.toHideUiModel(),
)

internal fun WhenPredicate.transformWhenPredicate(
    bindPlaceholderValue: (String) -> BindData = { BindData.Undefined },
): WhenUiPredicate = when (this) {
    is WhenPredicate.Breakpoint -> WhenUiPredicate.Breakpoint(
        condition = predicate.condition.toUiModel(),
        value = predicate.value,
    )

    is WhenPredicate.Position -> WhenUiPredicate.Position(
        condition = predicate.condition.toUiModel(),
        value = predicate.value,
    )

    is WhenPredicate.Progression -> WhenUiPredicate.Progression(
        condition = predicate.condition.toUiModel(),
        value = predicate.value,
    )

    is WhenPredicate.DarkMode -> WhenUiPredicate.DarkMode(
        condition = predicate.condition.toUiModel(),
        value = predicate.value,
    )

    is WhenPredicate.CreativeCopy -> WhenUiPredicate.CreativeCopy(
        condition = predicate.condition.toUiModel(),
        value = predicate.value,
    )

    is WhenPredicate.StaticBoolean -> WhenUiPredicate.StaticBoolean(
        condition = predicate.condition.toUiModel(),
        value = predicate.value,
    )

    is WhenPredicate.CustomState -> WhenUiPredicate.CustomState(
        condition = predicate.condition.toUiModel(),
        value = predicate.value,
        key = predicate.key,
    )

    is WhenPredicate.StaticString -> WhenUiPredicate.StaticString(
        condition = predicate.condition.toUiModel(),
        input = predicate.input,
        value = predicate.value,
    )

    is WhenPredicate.DomainState -> WhenUiPredicate.DomainState(
        condition = predicate.condition.toUiModel(),
        key = predicate.key.string,
        value = predicate.value,
    )

    is WhenPredicate.Placeholder -> predicate.toUiModel(bindPlaceholderValue)
}

private fun PlaceholderPredicate.toUiModel(bindPlaceholderValue: (String) -> BindData): WhenUiPredicate = when (this) {
    is PlaceholderPredicate.TextValue -> WhenUiPredicate.PlaceholderTextValue(
        condition = content.condition.toUiModel(),
        input = content.input.toSupportedPredicatePlaceholder()?.let(bindPlaceholderValue) ?: BindData.Undefined,
        value = content.value,
    )

    is PlaceholderPredicate.TextLength -> WhenUiPredicate.PlaceholderTextLength(
        condition = content.condition.toUiModel(),
        input = content.input.toSupportedPredicatePlaceholder()?.let(bindPlaceholderValue) ?: BindData.Undefined,
        value = content.value,
    )

    is PlaceholderPredicate.Numeric -> WhenUiPredicate.PlaceholderNumeric(
        condition = content.condition.toUiModel(),
        input = content.input.toSupportedPredicatePlaceholder()?.let(bindPlaceholderValue) ?: BindData.Undefined,
        value = content.value,
    )
}

private fun String.toSupportedPredicatePlaceholder(): String? {
    val trimmed = trim()
    val content = trimmed.removeSurrounding("%^", "^%")
    val paths = content.split('|').map { it.trim() }
    if (paths.none { it.isSupportedPredicatePlaceholderPath() }) return null
    return "%^${paths.filterNot { it.isUnsupportedPredicatePlaceholderPath() }.joinToString("|") }^%"
}

private fun String.isSupportedPredicatePlaceholderPath(): Boolean =
    startsWithDataPlaceholderNamespace(CREATIVE_COPY_NAMESPACE) ||
        startsWithDataPlaceholderNamespace(CREATIVE_RESPONSE_NAMESPACE) ||
        startsWithDataPlaceholderNamespace(CREATIVE_LINKS_NAMESPACE) ||
        startsWithDataPlaceholderNamespace(CATALOG_ITEM_NAMESPACE) ||
        startsWithTemplateDataPrefix(TemplateDataPrefix.STATE)

private fun String.isUnsupportedPredicatePlaceholderPath(): Boolean = !isSupportedPredicatePlaceholderPath() && (
    startsWithTemplateDataPrefix(TemplateDataPrefix.DATA) ||
        startsWithTemplateDataPrefix(TemplateDataPrefix.STATE) ||
        unsupportedNamespacePattern.containsMatchIn(this)
    )

private fun String.startsWithDataPlaceholderNamespace(namespace: String): Boolean =
    startsWith("${TemplateDataPrefix.DATA.value}.$namespace.")

private fun String.startsWithTemplateDataPrefix(prefix: TemplateDataPrefix): Boolean = startsWith("${prefix.value}.")

private val unsupportedNamespacePattern = Regex("^[A-Z][A-Z0-9_]*\\.")

internal fun transformDataImageCarousel(
    dataImageCarousel: LayoutSchemaModel.DataImageCarousel,
    offerModel: OfferModel?,
    imageNodeBudget: ImageNodeBudget? = null,
): LayoutSchemaUiModel.DataImageCarouselUiModel {
    val ownStyles = dataImageCarousel.node.styles?.elements?.own?.toImmutableList()
    val width = ownStyles?.firstOrNull()?.default?.dimension?.width
    val height = ownStyles?.firstOrNull()?.default?.dimension?.height
    val contentScale: ContentScale = when {
        width is DimensionWidthValue.Fit && height is DimensionHeightValue.Fit -> ContentScale.Crop
        else -> ContentScale.FillWidth
    }
    val images = buildMap {
        val entries = getOfferImages(
            inputKey = dataImageCarousel.node.imageKey,
            offerModel = offerModel,
        ).entries.sortedBy { it.key }
        for (entry in entries) {
            val lightUrl = entry.value.properties.get<String>(TypedKey<String>(KEY_LIGHT)).orEmpty()
            val darkUrl = entry.value.properties.get<String>(TypedKey<String>(KEY_DARK))
            val hasUrl = lightUrl.isNotBlank() || !darkUrl.isNullOrBlank()
            if (hasUrl && imageNodeBudget != null && !imageNodeBudget.tryAcquire()) {
                continue
            }
            put(
                entry.key,
                LayoutSchemaUiModel.ImageUiModel(
                    ownModifiers = null, // it uses the modifiers from the DataImageCarousel
                    containerProperties = null,
                    conditionalTransitionModifiers = null,
                    alt = entry.value.properties.get<String>(TypedKey<String>(KEY_ALT)),
                    darkUrl = darkUrl,
                    lightUrl = lightUrl,
                    title = entry.value.properties.get<String>(TypedKey<String>(KEY_TITLE)),
                    scaleType = contentScale,
                ),
            )
        }
    }
    val lightPageCount = images.values.count { it.lightUrl.isNotBlank() }
    val darkPageCount = images.values.count { !it.darkUrl.isNullOrBlank() }
    val maxThemePageCount = maxOf(lightPageCount, darkPageCount)
    val ownModifiers = ownStyles.transformModifier(
        transformSpacing = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.spacing } },
        transformDimension = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.dimension } },
        transformBackground = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.background } },
        transformBorder = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.border } },
        transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
        imageNodeBudget = if (maxThemePageCount > 0) imageNodeBudget else null,
        allowBackgroundImage = maxThemePageCount > 0,
    )

    val conditionalStyleTransition = dataImageCarousel.node.styles?.conditionalTransitions?.let {
        ConditionalTransitionModifier(
            modifier = transformModifier(
                it.value.own?.spacing,
                it.value.own?.dimension,
                it.value.own?.background,
                it.value.own?.border,
                it.value.own?.container,
                allowBackgroundImage = false,
            ),
            predicates = it.predicates.map { predicate -> predicate.transformWhenPredicate() }.toImmutableList(),
            duration = it.duration.coerceAtLeast(0),
        )
    }

    val canShowIndicators = dataImageCarousel.node.indicators?.show == true && maxThemePageCount > 1
    val indicatorContainerBudget = if (canShowIndicators) imageNodeBudget else null
    return LayoutSchemaUiModel.DataImageCarouselUiModel(
        ownModifiers = ownModifiers,
        containerProperties = ownStyles.transformContainer(
            transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
            transformFlexChild = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.flexChild } },
        ),
        conditionalTransitionModifiers = conditionalStyleTransition,
        // Keep non-positive durations unchanged: zero and negative values have distinct indicator behavior.
        duration = dataImageCarousel.node.duration.toLong().let { duration ->
            if (duration > 0) duration.coerceAtLeast(minDataImageCarouselIntervalMillis) else duration
        },
        activeIndicator = dataImageCarousel.node.styles?.elements?.activeIndicator?.let {
            transformCarouselProgressIndicatorItem(it, allowBackgroundImage = false)
        },
        indicatorStyle = dataImageCarousel.node.styles?.elements?.indicator?.let {
            transformCarouselProgressIndicatorItem(it, allowBackgroundImage = false)
        },
        indicator = dataImageCarousel.node.indicators?.let {
            transformCarouselIndicators(it)
        },
        transition = dataImageCarousel.node.transition?.let {
            transformCarouselTransition(it)
        },
        seenIndicator = dataImageCarousel.node.styles?.elements?.seenIndicator?.let {
            transformCarouselProgressIndicatorItem(it, allowBackgroundImage = false)
        },
        progressIndicatorContainer = dataImageCarousel.node.styles?.elements?.progressIndicatorContainer?.let {
            transformCarouselProgressIndicatorItem(it, indicatorContainerBudget, canShowIndicators)
        },
        images = images,
        customStateKey = "$dataImageCarouselCustomKeyPrefix${dataImageCarousel.node.imageKey}",
    )
}

internal fun transformCatalogDropdown(
    catalogDropdown: LayoutSchemaModel.CatalogDropdown,
    offerModel: OfferModel?,
    attributeIndex: Int,
    imageNodeBudget: ImageNodeBudget? = null,
): LayoutSchemaUiModel.CatalogDropdownUiModel {
    val elements = catalogDropdown.node.styles?.elements
    val ownDefault = elements?.own?.takeIf { it.isNotEmpty() }?.let { ownStyles ->
        transformCatalogDropdownStyle(
            styles = ownStyles.map { style ->
                BasicStateStylingBlock(
                    default = style.default,
                    pressed = style.pressed,
                )
            }.toImmutableList(),
            imageNodeBudget = imageNodeBudget,
        )
    }

    val conditionalStyleTransition = catalogDropdown.node.styles?.conditionalTransitions?.let {
        ConditionalTransitionModifier(
            modifier = transformModifier(
                it.value.own?.spacing,
                it.value.own?.dimension,
                it.value.own?.background,
                it.value.own?.border,
                it.value.own?.container,
                allowBackgroundImage = false,
            ),
            predicates = it.predicates.map { predicate -> predicate.transformWhenPredicate() }.toImmutableList(),
            duration = it.duration.coerceAtLeast(0),
        )
    }

    return LayoutSchemaUiModel.CatalogDropdownUiModel(
        ownModifiers = ownDefault?.ownModifiers,
        containerProperties = ownDefault?.containerProperties,
        conditionalTransitionModifiers = conditionalStyleTransition,
        head = transformCatalogDropdownElement(elements?.head, imageNodeBudget),
        icon = transformCatalogDropdownElement(elements?.icon, imageNodeBudget),
        optionList = transformCatalogDropdownElement(elements?.optionList, imageNodeBudget),
        option = transformCatalogDropdownElement(elements?.option, allowBackgroundImage = false),
        error = transformCatalogDropdownElement(elements?.error, imageNodeBudget),
        placeholderValue = catalogDropdown.node.placeholderValue,
        unavailableValue = catalogDropdown.node.unavailableValue,
        validationFieldKey = catalogDropdown.node.validatorFieldConfig?.validationFieldKey,
        validationErrorMessage = catalogDropdown.node.validatorFieldConfig?.validators
            ?.firstNotNullOfOrNull { validation ->
                (validation as? InputValidation.Required)?.value?.message
            },
        validateOnChange = catalogDropdown.node.validatorFieldConfig?.validateOnChange ?: false,
        a11yLabel = catalogDropdown.node.a11yLabel,
        attributeIndex = attributeIndex,
        customStateKey = "$catalogDropdownCustomStateKeyPrefix$attributeIndex.selectedIndex",
        catalogItemGroup = offerModel?.catalogItemGroup,
        catalogItems = offerModel?.catalogItems ?: emptyList<CatalogItemModel>().toImmutableList(),
    )
}

private fun transformCatalogDropdownElement(
    styles: List<FormStateStylingBlock<CatalogDropdownStyles>>?,
    imageNodeBudget: ImageNodeBudget? = null,
    allowBackgroundImage: Boolean = true,
): LayoutSchemaUiModel.CatalogDropdownElementUiModel? {
    if (styles.isNullOrEmpty()) return null
    val hasRenderableBackgroundImage = styles.any { style ->
        style.default.background?.backgroundImage?.hasRenderableUrl() == true ||
            style.pressed?.background?.backgroundImage?.hasRenderableUrl() == true ||
            style.selected?.background?.backgroundImage?.hasRenderableUrl() == true ||
            style.disabled?.background?.backgroundImage?.hasRenderableUrl() == true ||
            style.errored?.background?.backgroundImage?.hasRenderableUrl() == true
    }
    val permitsBackgroundImage = allowBackgroundImage &&
        (!hasRenderableBackgroundImage || imageNodeBudget == null || imageNodeBudget.tryAcquireBackground())

    return LayoutSchemaUiModel.CatalogDropdownElementUiModel(
        default = transformCatalogDropdownStyle(
            styles.map { style ->
                BasicStateStylingBlock(
                    default = style.default,
                    pressed = style.pressed,
                )
            }.toImmutableList(),
            allowBackgroundImage = permitsBackgroundImage,
        ),
        selected = styles.toCatalogDropdownStateStyle(permitsBackgroundImage) { it.selected },
        disabled = styles.toCatalogDropdownStateStyle(permitsBackgroundImage) { it.disabled },
        errored = styles.toCatalogDropdownStateStyle(permitsBackgroundImage) { it.errored },
    )
}

private fun List<FormStateStylingBlock<CatalogDropdownStyles>>.toCatalogDropdownStateStyle(
    allowBackgroundImage: Boolean,
    stateStyle: (FormStateStylingBlock<CatalogDropdownStyles>) -> CatalogDropdownStyles?,
): LayoutSchemaUiModel.CatalogDropdownStyleUiModel? {
    if (none { stateStyle(it) != null }) return null
    return transformCatalogDropdownStyle(
        map { style ->
            BasicStateStylingBlock(
                default = stateStyle(style) ?: style.default,
            )
        }.toImmutableList(),
        allowBackgroundImage = allowBackgroundImage,
    )
}

private fun transformCatalogDropdownStyle(
    styles: ImmutableList<BasicStateStylingBlock<CatalogDropdownStyles>>?,
    imageNodeBudget: ImageNodeBudget? = null,
    allowBackgroundImage: Boolean = true,
): LayoutSchemaUiModel.CatalogDropdownStyleUiModel {
    val ownModifiers = styles.transformModifier(
        transformSpacing = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.spacing } },
        transformDimension = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.dimension } },
        transformBackground = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.background } },
        transformBorder = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.border } },
        transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
        imageNodeBudget = imageNodeBudget,
        allowBackgroundImage = allowBackgroundImage,
    )

    return LayoutSchemaUiModel.CatalogDropdownStyleUiModel(
        ownModifiers = ownModifiers,
        containerProperties = styles.transformContainer(
            transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
            transformFlexChild = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.flexChild } },
        ),
        textStyles = styles.transformTextStyles { ownStyle ->
            ownStyle.toBasicStateStylingBlock { style -> style.text }
        },
    )
}

internal fun transformCatalogImageGallery(
    catalogImageGallery: LayoutSchemaModel.CatalogImageGallery,
    offerModel: OfferModel?,
    itemIndex: Int,
    module: Module,
    imageNodeBudget: ImageNodeBudget? = null,
): LayoutSchemaUiModel.CatalogImageGalleryUiModel {
    val ownStyles = catalogImageGallery.node.styles?.elements?.own?.toImmutableList()
    val mainImageStyles = catalogImageGallery.node.styles?.elements?.mainImage?.toImmutableList()
    val width = mainImageStyles?.firstOrNull()?.default?.dimension?.width
    val height = mainImageStyles?.firstOrNull()?.default?.dimension?.height
    val contentScale: ContentScale = when {
        width is DimensionWidthValue.Fit && height is DimensionHeightValue.Fit -> ContentScale.Crop
        else -> ContentScale.FillWidth
    }
    val admittedEntries = buildList {
        val entries = getCatalogItemImages(
            offerModel = offerModel,
            itemIndex = itemIndex,
            module = module,
        ).entries.sortedBy { it.key }
        for (entry in entries) {
            val lightUrl = entry.value.properties.get<String>(TypedKey<String>(KEY_LIGHT)).orEmpty()
            // A catalog image without a dark variant is hidden in dark mode rather than
            // showing the light variant.
            val darkUrl = entry.value.properties.get<String>(TypedKey<String>(KEY_DARK)).orEmpty()
            val hasUrl = lightUrl.isNotBlank() || darkUrl.isNotBlank()
            if (hasUrl && imageNodeBudget != null && !imageNodeBudget.tryAcquire()) {
                continue
            }
            add(Triple(entry.key, entry.value, lightUrl to darkUrl))
        }
    }
    val lightPageCount = admittedEntries.count { (_, _, urls) -> urls.first.isNotBlank() }
    val darkPageCount = admittedEntries.count { (_, _, urls) -> urls.second.isNotBlank() }
    val maxThemePageCount = maxOf(lightPageCount, darkPageCount)
    val mainImageModifiers = mainImageStyles.transformModifier(
        transformSpacing = { mainImageStyle -> mainImageStyle.toBasicStateStylingBlock { style -> style.spacing } },
        transformDimension = { mainImageStyle -> mainImageStyle.toBasicStateStylingBlock { style -> style.dimension } },
        transformBackground = { mainImageStyle ->
            mainImageStyle.toBasicStateStylingBlock { style -> style.background }
        },
        transformBorder = { mainImageStyle -> mainImageStyle.toBasicStateStylingBlock { style -> style.border } },
        transformContainer = { mainImageStyle -> mainImageStyle.toBasicStateStylingBlock { style -> style.container } },
        allowBackgroundImage = false,
    )
    val ownModifiers = ownStyles.transformModifier(
        transformSpacing = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.spacing } },
        transformDimension = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.dimension } },
        transformBackground = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.background } },
        transformBorder = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.border } },
        transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
        imageNodeBudget = if (maxThemePageCount > 0) imageNodeBudget else null,
        allowBackgroundImage = maxThemePageCount > 0,
    )

    val conditionalStyleTransition = catalogImageGallery.node.styles?.conditionalTransitions?.let {
        ConditionalTransitionModifier(
            modifier = transformModifier(
                it.value.own?.spacing,
                it.value.own?.dimension,
                it.value.own?.background,
                it.value.own?.border,
                it.value.own?.container,
                allowBackgroundImage = false,
            ),
            predicates = it.predicates.map { predicate -> predicate.transformWhenPredicate() }.toImmutableList(),
            duration = it.duration.coerceAtLeast(0),
        )
    }

    val showIndicators = catalogImageGallery.node.showIndicators ?: true
    val canShowIndicators = showIndicators &&
        maxThemePageCount > 1 &&
        catalogImageGallery.node.styles?.elements?.indicator != null
    val indicatorContainerBudget = if (canShowIndicators) imageNodeBudget else null
    val hasBackwardIcon = !catalogImageGallery.node.backwardIcon.isNullOrBlank()
    val hasForwardIcon = !catalogImageGallery.node.forwardIcon.isNullOrBlank()
    val maxSimultaneousNavigationButtons = when {
        maxThemePageCount <= 1 -> 0
        hasBackwardIcon && hasForwardIcon && maxThemePageCount > 2 -> 2
        hasBackwardIcon || hasForwardIcon -> 1
        else -> 0
    }
    val canShowNavigationButtons = maxSimultaneousNavigationButtons > 0
    val controlButtonBudget = if (canShowNavigationButtons) imageNodeBudget else null
    return LayoutSchemaUiModel.CatalogImageGalleryUiModel(
        ownModifiers = ownModifiers,
        containerProperties = ownStyles.transformContainer(
            transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
            transformFlexChild = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.flexChild } },
        ),
        conditionalTransitionModifiers = conditionalStyleTransition,
        images = buildMap {
            for ((key, imageModel, urls) in admittedEntries) {
                put(
                    key,
                    LayoutSchemaUiModel.ImageUiModel(
                        ownModifiers = mainImageModifiers,
                        containerProperties = null,
                        conditionalTransitionModifiers = null,
                        alt = imageModel.properties.get<String>(TypedKey<String>(KEY_ALT)),
                        darkUrl = urls.second,
                        lightUrl = urls.first,
                        title = imageModel.properties.get<String>(TypedKey<String>(KEY_TITLE)),
                        scaleType = contentScale,
                    ),
                )
            }
        }.toImmutableMap(),
        showIndicators = showIndicators,
        indicatorStyle = catalogImageGallery.node.styles?.elements?.indicator?.let {
            transformCatalogImageGalleryProgressIndicatorItem(it, allowBackgroundImage = false)
        },
        activeIndicator = catalogImageGallery.node.styles?.elements?.activeIndicator?.let {
            transformCatalogImageGalleryProgressIndicatorItem(it, allowBackgroundImage = false)
        },
        seenIndicator = catalogImageGallery.node.styles?.elements?.seenIndicator?.let {
            transformCatalogImageGalleryProgressIndicatorItem(it, allowBackgroundImage = false)
        },
        progressIndicatorContainer = catalogImageGallery.node.styles?.elements?.progressIndicatorContainer?.let {
            transformCatalogImageGalleryProgressIndicatorItem(it, indicatorContainerBudget, canShowIndicators)
        },
        controlButton = catalogImageGallery.node.styles?.elements?.controlButton?.let {
            transformCatalogImageGalleryControlButton(
                controlButton = it,
                imageNodeBudget = controlButtonBudget,
                allowBackgroundImage = canShowNavigationButtons,
                backgroundSlotCount = maxSimultaneousNavigationButtons,
            )
        },
        customStateKey = catalogImageGalleryCustomStateKey,
        backwardIcon = catalogImageGallery.node.backwardIcon,
        forwardIcon = catalogImageGallery.node.forwardIcon,
        a11yLabel = catalogImageGallery.node.a11yLabel,
    )
}

internal fun transformCatalogImageGalleryControlButton(
    controlButton: List<BasicStateStylingBlock<CatalogImageGalleryStyles>>?,
    imageNodeBudget: ImageNodeBudget? = null,
    allowBackgroundImage: Boolean = true,
    backgroundSlotCount: Int = 1,
): LayoutSchemaUiModel.CatalogImageGalleryControlButtonUiModel {
    val styles = controlButton?.toImmutableList()
    val ownModifiers = styles.transformModifier(
        transformSpacing = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.spacing } },
        transformDimension = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.dimension } },
        transformBackground = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.background } },
        transformBorder = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.border } },
        transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
        imageNodeBudget = if (allowBackgroundImage) imageNodeBudget else null,
        allowBackgroundImage = allowBackgroundImage,
        backgroundSlotCount = backgroundSlotCount,
    )

    return LayoutSchemaUiModel.CatalogImageGalleryControlButtonUiModel(
        ownModifiers = ownModifiers,
        containerProperties = styles.transformContainer(
            transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
            transformFlexChild = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.flexChild } },
        ),
        conditionalTransitionModifiers = null,
        textStyles = styles.transformTextStyles { ownStyle ->
            ownStyle.toBasicStateStylingBlock { style -> style.text }
        },
    )
}

internal fun transformCarouselProgressIndicatorItem(
    indicator: List<BasicStateStylingBlock<DataImageCarouselIndicatorStyles>>?,
    imageNodeBudget: ImageNodeBudget? = null,
    allowBackgroundImage: Boolean = true,
): LayoutSchemaUiModel.ProgressIndicatorItemUiModel {
    val ownModifiers = indicator?.toImmutableList().transformModifier(
        transformSpacing = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.spacing } },
        transformDimension = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.dimension } },
        transformBackground = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.background } },
        transformBorder = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.border } },
        transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
        imageNodeBudget = if (allowBackgroundImage) imageNodeBudget else null,
        allowBackgroundImage = allowBackgroundImage,
    )

    return LayoutSchemaUiModel.ProgressIndicatorItemUiModel(
        ownModifiers = ownModifiers,
        containerProperties = indicator?.toImmutableList().transformContainer(
            transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
            transformFlexChild = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.flexChild } },
        ),
        conditionalTransitionModifiers = null,
        textStyles = null,
    )
}

internal fun transformCatalogImageGalleryProgressIndicatorItem(
    indicator: List<BasicStateStylingBlock<CatalogImageGalleryIndicatorStyles>>?,
    imageNodeBudget: ImageNodeBudget? = null,
    allowBackgroundImage: Boolean = true,
): LayoutSchemaUiModel.ProgressIndicatorItemUiModel {
    val ownModifiers = indicator?.toImmutableList().transformModifier(
        transformSpacing = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.spacing } },
        transformDimension = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.dimension } },
        transformBackground = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.background } },
        transformBorder = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.border } },
        transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
        imageNodeBudget = if (allowBackgroundImage) imageNodeBudget else null,
        allowBackgroundImage = allowBackgroundImage,
    )

    return LayoutSchemaUiModel.ProgressIndicatorItemUiModel(
        ownModifiers = ownModifiers,
        containerProperties = indicator?.toImmutableList().transformContainer(
            transformContainer = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.container } },
            transformFlexChild = { ownStyle -> ownStyle.toBasicStateStylingBlock { style -> style.flexChild } },
        ),
        conditionalTransitionModifiers = null,
        textStyles = null,
    )
}

internal fun transformCarouselTransition(transition: CarouselTransition): DataImageTransition = when (transition) {
    is com.rokt.network.model.CarouselTransition.FadeInOut -> {
        val speed = transition.settings?.speed
        DataImageTransition(
            type = DataImageTransition.Type.FadeInOut,
            settings = DataImageTransition.Settings(speed = speed),
        )
    }

    is com.rokt.network.model.CarouselTransition.SlideInOut -> {
        val speed = transition.settings?.speed
        DataImageTransition(
            type = DataImageTransition.Type.SlideInOut,
            settings = DataImageTransition.Settings(speed = speed),
        )
    }

    else -> DataImageTransition(Type.None)
}

internal fun transformCarouselIndicators(indicators: DataImageCarouselIndicators): DataImageIndicators {
    val show = indicators.show ?: false
    val mode = when (indicators.activeIndicatorMode) {
        CarouselActiveIndicatorMode.Timer -> DataImageIndicators.Mode.Timer
        CarouselActiveIndicatorMode.Normal -> DataImageIndicators.Mode.Manual
        else -> DataImageIndicators.Mode.None
    }
    return DataImageIndicators(show = show, activeIndicatorMode = mode)
}

private fun OrderableWhenCondition.toUiModel() = when (this) {
    OrderableWhenCondition.Is -> OrderableWhenUiCondition.Is
    OrderableWhenCondition.IsNot -> OrderableWhenUiCondition.IsNot
    OrderableWhenCondition.IsBelow -> OrderableWhenUiCondition.IsBelow
    OrderableWhenCondition.IsAbove -> OrderableWhenUiCondition.IsAbove
}

private fun EqualityWhenCondition.toUiModel() = when (this) {
    EqualityWhenCondition.Is -> EqualityWhenUiCondition.Is
    EqualityWhenCondition.IsNot -> EqualityWhenUiCondition.IsNot
}

private fun BooleanWhenCondition.toUiModel() = when (this) {
    BooleanWhenCondition.IsTrue -> BooleanWhenUiCondition.IsTrue
    BooleanWhenCondition.IsFalse -> BooleanWhenUiCondition.IsFalse
}

private fun ExistenceWhenCondition.toUiModel() = when (this) {
    ExistenceWhenCondition.Exists -> ExistenceWhenUiCondition.Exists
    ExistenceWhenCondition.NotExists -> ExistenceWhenUiCondition.NotExists
}

private fun StringWhenCondition.toUiModel() = when (this) {
    StringWhenCondition.Is -> StringWhenUiCondition.Is
    StringWhenCondition.IsNot -> StringWhenUiCondition.IsNot
    StringWhenCondition.Exists -> StringWhenUiCondition.Exists
    StringWhenCondition.NotExists -> StringWhenUiCondition.NotExists
}

private fun WhenTransition.toTransitionUiModel(): WhenUiTransition {
    var inUiTransition = EnterTransition.None
    inTransition?.forEach {
        when (it) {
            is InTransition.FadeIn -> inUiTransition += fadeIn(
                animationSpec = tween(
                    durationMillis = it.settings.duration.coerceIn(0, MAX_WHEN_TRANSITION_DURATION_MS),
                ),
            )
        }
    }
    var outUiTransition = ExitTransition.None
    outTransition?.forEach {
        when (it) {
            is OutTransition.FadeOut -> outUiTransition += fadeOut(
                animationSpec = tween(
                    durationMillis = it.settings.duration.coerceIn(0, MAX_WHEN_TRANSITION_DURATION_MS),
                ),
            )
        }
    }
    return WhenUiTransition(
        inTransition = inUiTransition,
        outTransition = outUiTransition,
    )
}

private fun WhenHidden.toHideUiModel() = when (this) {
    WhenHidden.Visually -> WhenUiHidden.Visually
    WhenHidden.Functionally -> WhenUiHidden.Functionally
}

private fun ProgressionDirection.toProgressionUiModel() = when (this) {
    ProgressionDirection.Forward -> ProgressUiDirection.Forward
    ProgressionDirection.Backward -> ProgressUiDirection.Backward
}
