package com.rokt.modelmapper.mappers

import com.rokt.modelmapper.data.BindData
import com.rokt.modelmapper.data.DataBinding
import com.rokt.modelmapper.hmap.HMap
import com.rokt.modelmapper.hmap.TypedKey
import com.rokt.modelmapper.hmap.get
import com.rokt.modelmapper.hmap.set
import com.rokt.modelmapper.model.txn.SelectAddress
import com.rokt.modelmapper.model.txn.SelectCatalogItem
import com.rokt.modelmapper.model.txn.SelectCatalogItemGroup
import com.rokt.modelmapper.model.txn.SelectCatalogItemGroupAttribute
import com.rokt.modelmapper.model.txn.SelectCatalogItemGroupOption
import com.rokt.modelmapper.model.txn.SelectCreative
import com.rokt.modelmapper.model.txn.SelectImage
import com.rokt.modelmapper.model.txn.SelectLayoutVariant
import com.rokt.modelmapper.model.txn.SelectOffer
import com.rokt.modelmapper.model.txn.SelectPaymentMethod
import com.rokt.modelmapper.model.txn.SelectPluginLayout
import com.rokt.modelmapper.model.txn.SelectResponse
import com.rokt.modelmapper.model.txn.SelectResponseOption
import com.rokt.modelmapper.model.txn.SelectSlot
import com.rokt.modelmapper.model.txn.SelectTransactionData
import com.rokt.modelmapper.uimodel.Action
import com.rokt.modelmapper.uimodel.Address
import com.rokt.modelmapper.uimodel.CatalogImageWrapperModel
import com.rokt.modelmapper.uimodel.CatalogItemGroupAttributeModel
import com.rokt.modelmapper.uimodel.CatalogItemGroupModel
import com.rokt.modelmapper.uimodel.CatalogItemGroupOptionModel
import com.rokt.modelmapper.uimodel.CatalogItemModel
import com.rokt.modelmapper.uimodel.CreativeIcon
import com.rokt.modelmapper.uimodel.CreativeLink
import com.rokt.modelmapper.uimodel.CreativeModel
import com.rokt.modelmapper.uimodel.ExperienceModel
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.uimodel.LayoutSettings
import com.rokt.modelmapper.uimodel.LayoutVariantModel
import com.rokt.modelmapper.uimodel.Module
import com.rokt.modelmapper.uimodel.OfferImageModel
import com.rokt.modelmapper.uimodel.OfferModel
import com.rokt.modelmapper.uimodel.OptionsModel
import com.rokt.modelmapper.uimodel.PaymentMethod
import com.rokt.modelmapper.uimodel.PeekThroughSizeUiModel
import com.rokt.modelmapper.uimodel.PlacementContextModel
import com.rokt.modelmapper.uimodel.PluginModel
import com.rokt.modelmapper.uimodel.ResponseOptionModel
import com.rokt.modelmapper.uimodel.SignalType
import com.rokt.modelmapper.uimodel.SlotModel
import com.rokt.modelmapper.uimodel.TransactionData
import com.rokt.modelmapper.utils.MAX_COMBINED_CATALOG_ITEMS
import com.rokt.modelmapper.utils.MAX_SLOTS_PER_PLUGIN
import com.rokt.modelmapper.utils.MAX_STACKED_CATALOG_ITEMS
import com.rokt.network.model.LayoutSchemaModel
import com.rokt.roktux.logging.RoktUXLogger
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

interface ModelMapper {
    fun transformResponse(): Result<ExperienceModel>
    fun getSavedExperience(): ExperienceModel?
}

class ExperienceModelMapperImpl(
    private val experienceResponse: String?,
    private val parsedExperienceResponse: SelectResponse?,
    private val dataBinding: DataBinding,
) : ModelMapper {

    constructor(experienceResponse: String, dataBinding: DataBinding) : this(experienceResponse, null, dataBinding)

    var savedExperienceModel: Result<ExperienceModel>? = null

    private val json by lazy {
        Json {
            ignoreUnknownKeys = true
        }
    }

    override fun transformResponse(): Result<ExperienceModel> {
        RoktUXLogger.verbose { "Transforming experience response" }
        savedExperienceModel = try {
            val response = parsedExperienceResponse ?: json.decodeFromString<SelectResponse>(
                requireNotNull(experienceResponse) { "Experience response is required" },
            )
            Result.success(response.toExperienceModel())
        } catch (e: Throwable) {
            Result.failure(e)
        }
        return savedExperienceModel ?: Result.failure(Exception())
    }

    override fun getSavedExperience(): ExperienceModel? = savedExperienceModel?.getOrNull()

    private fun SelectResponse.toExperienceModel(): ExperienceModel {
        val token = pageContext?.token ?: sessionToken.token
        val nonNullPlugins = (plugins ?: emptyList()).mapNotNull { it.plugin }
        val mappedPlugins = nonNullPlugins.mapIndexedNotNull { index, plugin ->
            try {
                plugin.toPluginModel()
            } catch (e: PluginLayoutBudgetExceededException) {
                if (index == 0) {
                    throw e
                }
                RoktUXLogger.warning(error = e) { "Skipping plugin ${plugin.id.orEmpty()}: ${e.message}" }
                null
            }
        }
        return ExperienceModel(
            sessionId = sessionId,
            token = token,
            pageId = pageContext?.pageId,
            placementContext = PlacementContextModel(
                pageInstanceGuid = pageContext?.pageInstanceGuid ?: pageInstanceGuid,
                token = token,
            ),
            plugins = mappedPlugins.toImmutableList(),
            // The v2 response carries no `options`; diagnostic events default on (matches
            // the previous SDK experience-response behaviour).
            options = OptionsModel(useDiagnosticEvents = true),
        )
    }

    private fun SelectPluginLayout.toPluginModel(): PluginModel {
        val outer = config?.outerLayoutSchema
        val pluginImageBudget = ImageNodeBudget()
        val pluginDisplayWindowBudget = DisplayWindowBudget()
        val outerResult = outer?.layout?.let {
            transformOuterLayoutSchemaModel(
                layoutSchemaModel = it,
                imageNodeBudget = pluginImageBudget,
                displayWindowBudget = pluginDisplayWindowBudget,
            )
        }
        val outerLayoutSchema = outerResult?.uiModel
        val demand = outerResult?.distributionDemand ?: DistributionDemand.NONE
        val allRawSlots = config?.slots ?: emptyList()
        if (allRawSlots.size > MAX_SLOTS_PER_PLUGIN) {
            RoktUXLogger.warning {
                "Truncating plugin ${id.orEmpty()} slots from ${allRawSlots.size} to $MAX_SLOTS_PER_PLUGIN"
            }
        }
        val rawSlots = allRawSlots.take(MAX_SLOTS_PER_PLUGIN)
        val effectiveWindow = demand.simultaneousSlotWindow
            .coerceAtLeast(1)
            .coerceAtMost(rawSlots.size.coerceAtLeast(1))
        val effectiveMultiplicity = demand.multiplicity.coerceAtLeast(1)
        val windowImageCap = pluginImageBudget.remaining / effectiveMultiplicity
        val windowBackgroundCap = pluginImageBudget.backgroundRemaining / effectiveMultiplicity
        val windowCloseReserveCap =
            (effectiveWindow.toLong() * MAX_CLOSE_BUTTON_IMAGE_NODES_PER_LAYOUT)
                .coerceAtMost(MAX_CLOSE_BUTTON_IMAGE_NODES_PER_PLUGIN.toLong())
                .toInt()
        val windowCloseBackgroundReserveCap =
            (effectiveWindow.toLong() * MAX_CLOSE_BUTTON_BACKGROUND_IMAGE_NODES_PER_LAYOUT)
                .coerceAtMost(MAX_CLOSE_BUTTON_BACKGROUND_IMAGE_NODES_PER_PLUGIN.toLong())
                .toInt()
        val outerCloseReserveUsed = pluginImageBudget.closeButtonReserveUsed
        val outerCloseBackgroundReserveUsed = pluginImageBudget.closeButtonBackgroundReserveUsed
        val windowCloseReserveAvailable =
            (windowCloseReserveCap - outerCloseReserveUsed).coerceAtLeast(0) / effectiveMultiplicity
        val windowCloseBackgroundReserveAvailable =
            (windowCloseBackgroundReserveCap - outerCloseBackgroundReserveUsed)
                .coerceAtLeast(0) / effectiveMultiplicity
        val perSlotCloseReserveCap =
            (windowCloseReserveAvailable / effectiveWindow)
                .coerceIn(1, MAX_CLOSE_BUTTON_IMAGE_NODES_PER_LAYOUT)
        val perSlotCloseBackgroundReserveCap =
            (windowCloseBackgroundReserveAvailable / effectiveWindow)
                .coerceIn(1, MAX_CLOSE_BUTTON_BACKGROUND_IMAGE_NODES_PER_LAYOUT)
        val slotImagesUsed = IntArray(rawSlots.size)
        val slotCloseReserveUsed = IntArray(rawSlots.size)
        val slotBackgroundImagesUsed = IntArray(rawSlots.size)
        val slotCloseBackgroundReserveUsed = IntArray(rawSlots.size)
        var windowImagesUsed = 0
        var windowCloseReserveUsed = 0
        var windowBackgroundImagesUsed = 0
        var windowCloseBackgroundReserveUsed = 0
        val slots = rawSlots.mapIndexed { index, slot ->
            if (index >= effectiveWindow) {
                val dropped = index - effectiveWindow
                windowImagesUsed -= slotImagesUsed[dropped]
                windowCloseReserveUsed -= slotCloseReserveUsed[dropped]
                windowBackgroundImagesUsed -= slotBackgroundImagesUsed[dropped]
                windowCloseBackgroundReserveUsed -= slotCloseBackgroundReserveUsed[dropped]
            }
            val slotImageLimit = (windowImageCap - windowImagesUsed).coerceAtLeast(0)
            val windowCloseReserveRemaining =
                (windowCloseReserveAvailable - windowCloseReserveUsed).coerceAtLeast(0)
            val slotCloseReserveLimit = minOf(
                perSlotCloseReserveCap,
                windowCloseReserveRemaining,
            )
            val slotBackgroundLimit = (windowBackgroundCap - windowBackgroundImagesUsed).coerceAtLeast(0)
            val windowCloseBackgroundReserveRemaining =
                (windowCloseBackgroundReserveAvailable - windowCloseBackgroundReserveUsed).coerceAtLeast(0)
            val slotCloseBackgroundReserveLimit = minOf(
                perSlotCloseBackgroundReserveCap,
                windowCloseBackgroundReserveRemaining,
            )
            val slotBudget = pluginImageBudget.fork(
                childLimit = slotImageLimit,
                childCloseButtonReserveLimit = slotCloseReserveLimit,
                childBackgroundLimit = slotBackgroundLimit,
                childCloseButtonBackgroundReserveLimit = slotCloseBackgroundReserveLimit,
            )
            slot.toSlotModel(slotBudget).also {
                slotImagesUsed[index] = slotBudget.used
                slotCloseReserveUsed[index] = slotBudget.closeButtonReserveUsed
                slotBackgroundImagesUsed[index] = slotBudget.backgroundUsed
                slotCloseBackgroundReserveUsed[index] = slotBudget.closeButtonBackgroundReserveUsed
                windowImagesUsed += slotBudget.used
                windowCloseReserveUsed += slotBudget.closeButtonReserveUsed
                windowBackgroundImagesUsed += slotBudget.backgroundUsed
                windowCloseBackgroundReserveUsed += slotBudget.closeButtonBackgroundReserveUsed
            }
        }.toImmutableList()
        return PluginModel(
            id = id.orEmpty(),
            name = name.orEmpty(),
            targetElementSelector = targetElementSelector.orEmpty(),
            instanceGuid = config?.instanceGuid.orEmpty(),
            token = config?.token.orEmpty(),
            outerLayoutSchema = outerLayoutSchema,
            slots = slots,
            breakpoint = outer?.breakpoints.buildBreakpoints(),
            settings = buildSettings(outer?.settings),
        )
    }

    private fun buildSettings(settings: com.rokt.network.model.LayoutSettings?): LayoutSettings = LayoutSettings(
        closeOnComplete = settings?.closeOnComplete ?: true,
    )

    private fun HashMap<String, Float>?.buildBreakpoints(): ImmutableMap<String, Int> {
        val breakpoints = mutableMapOf<String, Int>()
        // Add the other breakpoints first
        this?.let {
            breakpoints.putAll(it.mapValues { pair -> pair.value.toInt() })
        }
        // Add the default breakpoint last so a response-supplied "default" entry can never
        // override the 0 sentinel that the smallest layout relies on.
        breakpoints["default"] = 0
        return breakpoints.toImmutableMap()
    }

    private fun SelectSlot.toSlotModel(imageNodeBudget: ImageNodeBudget): SlotModel {
        val offerModel = offer?.toOfferModel()
        return SlotModel(
            instanceGuid = instanceGuid.orEmpty(),
            token = token.orEmpty(),
            offer = offerModel,
            layoutVariant = layoutVariant?.toLayoutVariantModel(offerModel, imageNodeBudget),
        )
    }

    // An offer is only renderable with a creative; without one there is nothing to map.
    private fun SelectOffer.toOfferModel(): OfferModel? {
        val creativeModel = creative?.toCreativeModel() ?: return null
        return OfferModel(
            campaignId = campaignId.orEmpty(),
            creative = creativeModel,
            catalogItems = (catalogItems ?: emptyList()).map { it.toCatalogItemModel() }.toImmutableList(),
            transactionData = transactionData?.toTransactionDataModel(),
            catalogItemGroup = catalogItemGroup?.toCatalogItemGroupModel(),
        )
    }

    private fun SelectTransactionData.toTransactionDataModel(): TransactionData = TransactionData(
        shippingAddress = shippingAddress?.toAddressModel(),
        billingAddress = billingAddress?.toAddressModel(),
        paymentType = paymentType,
        supportedPaymentMethods = supportedPaymentMethods?.map { it.toPaymentMethodModel() },
        isPartnerManagedPurchase = isPartnerManagedPurchase ?: true,
        partnerPaymentReference = partnerPaymentReference,
        confirmationRef = confirmationRef,
        metadata = metadata ?: emptyMap(),
    )

    private fun SelectPaymentMethod.toPaymentMethodModel(): PaymentMethod = PaymentMethod(type = type.orEmpty())

    private fun SelectAddress.toAddressModel(): Address = Address(
        name = name.orEmpty(),
        address1 = address1.orEmpty(),
        address2 = address2,
        city = city.orEmpty(),
        state = state.orEmpty(),
        stateCode = stateCode.orEmpty(),
        country = country.orEmpty(),
        countryCode = countryCode.orEmpty(),
        zip = zip,
    )

    private fun SelectCreative.toCreativeModel(): CreativeModel = CreativeModel(
        referralCreativeId = referralCreativeId.orEmpty(),
        instanceGuid = instanceGuid.orEmpty(),
        token = token.orEmpty(),
        responseOptions = (responseOptionsMap ?: emptyMap())
            .mapValues { it.value.toResponseOptionModel() }.toImmutableMap(),
        copy = (copy ?: emptyMap()).toImmutableMap(),
        icons = (icons ?: emptyMap()).mapValues { CreativeIcon(it.value.name.orEmpty()) }.toImmutableMap(),
        images = (images ?: emptyMap()).mapValues { it.value.toCreateImageModel() }.toImmutableMap(),
        links = (links ?: emptyMap()).mapValues { CreativeLink(it.value.url.orEmpty(), it.value.title.orEmpty()) }
            .toImmutableMap(),
    )

    private fun SelectImage.toCreateImageModel(): OfferImageModel = OfferImageModel(
        HMap().apply {
            set(TypedKey<String>(KEY_LIGHT), light)
            set(TypedKey<String>(KEY_DARK), dark)
            set(TypedKey<String>(KEY_ALT), alt)
            set(TypedKey<String>(KEY_TITLE), title)
        },
    )

    private fun SelectResponseOption.toResponseOptionModel(): ResponseOptionModel = ResponseOptionModel(
        HMap().apply {
            set(TypedKey<String>(KEY_ID), id)
            set(TypedKey<Action>(KEY_ACTION), action?.toActionModel())
            set(TypedKey<String>(KEY_INSTANCE_GUID), instanceGuid)
            set(TypedKey<String>(KEY_TOKEN), token)
            set(TypedKey<SignalType>(KEY_SIGNAL_TYPE), signalType.toSignalTypeModel())
            set(TypedKey<String>(KEY_SHORT_LABEL), shortLabel)
            set(TypedKey<String>(KEY_LONG_LABEL), longLabel)
            set(TypedKey<String>(KEY_SHORT_SUCCESS_LABEL), shortSuccessLabel)
            set(TypedKey<Boolean>(KEY_IS_POSITIVE), isPositive)
            set(TypedKey<String>(KEY_URL), url)
            set(TypedKey<Boolean>(KEY_IGNORE_BRANCH), ignoreBranch)
        },
    )

    private fun SelectCatalogItem.toCatalogItemModel(): CatalogItemModel = CatalogItemModel(
        HMap().apply {
            set(TypedKey<String>(KEY_CATALOG_ITEM_ID), catalogItemId)
            set(TypedKey<String>(KEY_CART_ITEM_ID), cartItemId)
            set(TypedKey<String>(KEY_INSTANCE_GUID), instanceGuid)
            set(TypedKey<String>(KEY_TITLE), title)
            set(TypedKey<String>(KEY_DESCRIPTION), description)
            set(TypedKey<Double>(KEY_PRICE), price)
            set(TypedKey<Double>(KEY_ORIGINAL_PRICE), originalPrice)
            set(TypedKey<String>(KEY_ORIGINAL_PRICE_FORMATTED), originalPriceFormatted)
            set(TypedKey<String>(KEY_CURRENCY), currency)
            set(TypedKey<SignalType>(KEY_SIGNAL_TYPE), signalType.toSignalTypeModel())
            set(TypedKey<String>(KEY_URL), url)
            set(TypedKey<Int>(KEY_MIN_ITEM_COUNT), minItemCount)
            set(TypedKey<Int>(KEY_MAX_ITEM_COUNT), maxItemCount)
            set(TypedKey<Int>(KEY_PRE_SELECTED_QUANTITY), preSelectedQuantity)
            set(TypedKey<String>(KEY_PROVIDER_DATA), providerData)
            set(TypedKey<String>(KEY_URL_BEHAVIOUR), urlBehavior)
            set(TypedKey<String>(KEY_LINKED_PRODUCT_ID), linkedProductId)
            set(TypedKey<Boolean>(KEY_QUANTITY_MUST_BE_SYNCHRONIZED), quantityMustBeSynchronized)
            set(TypedKey<String>(KEY_POSITIVE_RESPONSE_TEXT), positiveResponseText)
            set(TypedKey<String>(KEY_NEGATIVE_RESPONSE_TEXT), negativeResponseText)
            set(TypedKey<String>(KEY_PRICE_FORMATTED), priceFormatted)
            set(TypedKey<String>(KEY_TOKEN), token)
            set(TypedKey<String>(KEY_INVENTORY_STATUS), inventoryStatus)
        },
        imageWrapper = transformImage(images ?: emptyMap()),
        copy = copy ?: emptyMap(),
    )

    private fun SelectCatalogItemGroup.toCatalogItemGroupModel(): CatalogItemGroupModel = CatalogItemGroupModel(
        groupId = groupId.orEmpty(),
        catalogItemIds = (catalogItemIds ?: emptyList()).toImmutableList(),
        attributes = (attributes ?: emptyList()).map { it.toCatalogItemGroupAttributeModel() }.toImmutableList(),
        metadata = (metadata ?: emptyMap()).toImmutableMap(),
    )

    private fun SelectCatalogItemGroupAttribute.toCatalogItemGroupAttributeModel(): CatalogItemGroupAttributeModel =
        CatalogItemGroupAttributeModel(
            attributeId = attributeId.orEmpty(),
            label = label,
            options = (options ?: emptyList()).map { it.toCatalogItemGroupOptionModel() }.toImmutableList(),
            metadata = (metadata ?: emptyMap()).toImmutableMap(),
        )

    private fun SelectCatalogItemGroupOption.toCatalogItemGroupOptionModel(): CatalogItemGroupOptionModel =
        CatalogItemGroupOptionModel(
            label = label,
            catalogItemIds = (catalogItemIds ?: emptyList()).toImmutableList(),
            metadata = (metadata ?: emptyMap()).toImmutableMap(),
        )

    // v2 sends `action` / `signal_type` as strings; map to the renderer enums with a
    // safe default for anything unrecognised.
    private fun String.toActionModel(): Action = when (this) {
        "CaptureOnly" -> Action.CaptureOnly
        "ExternalPaymentTrigger" -> Action.ExternalPaymentTrigger
        else -> Action.Url
    }

    private fun String?.toSignalTypeModel(): SignalType = when (this) {
        "SignalGatedResponse" -> SignalType.SignalGatedResponse
        else -> SignalType.SignalResponse
    }

    private fun SelectImage.toCatalogItemImage(): OfferImageModel = OfferImageModel(
        HMap().apply {
            set(TypedKey<String>(KEY_LIGHT), light)
            set(TypedKey<String>(KEY_DARK), dark)
            set(TypedKey<String>(KEY_ALT), alt)
            set(TypedKey<String>(KEY_TITLE), title)
        },
    )

    private fun transformImage(imageMap: Map<String, SelectImage>): CatalogImageWrapperModel = CatalogImageWrapperModel(
        HMap().apply {
            imageMap.forEach { (key, value) ->
                set(TypedKey<OfferImageModel>(key), value.toCatalogItemImage())
            }
        },
    )

    private fun SelectLayoutVariant.toLayoutVariantModel(
        offerModel: OfferModel?,
        imageNodeBudget: ImageNodeBudget,
    ): LayoutVariantModel {
        nextCatalogDropdownAttributeIndex = 0
        return LayoutVariantModel(
            layoutVariantId = layoutVariantId.orEmpty(),
            moduleName = moduleName.orEmpty(),
            layoutVariantSchema = layoutVariantSchema?.let {
                transformLayoutSchemaModel(
                    layoutSchemaModel = it,
                    offerModel = offerModel,
                    module = Module.fromString(moduleName.orEmpty()),
                    allowDistribution = false,
                    imageNodeBudget = imageNodeBudget,
                ).uiModel
            },
        )
    }

    private fun transformOuterLayoutSchemaModel(
        layoutSchemaModel: LayoutSchemaModel,
        imageNodeBudget: ImageNodeBudget,
        displayWindowBudget: DisplayWindowBudget,
    ): MappedNode {
        nextCatalogDropdownAttributeIndex = 0
        return transformLayoutSchemaModel(
            layoutSchemaModel = layoutSchemaModel,
            allowDistribution = true,
            imageNodeBudget = imageNodeBudget,
            displayWindowBudget = displayWindowBudget,
        )
    }

    private fun transformLayoutSchemaModel(
        layoutSchemaModel: LayoutSchemaModel,
        offerModel: OfferModel? = null,
        responseContextKey: String? = null,
        itemIndex: Int = 0,
        module: Module = Module.StandardMarketing,
        allowDistribution: Boolean = false,
        imageNodeBudget: ImageNodeBudget = ImageNodeBudget(),
        displayWindowBudget: DisplayWindowBudget = DisplayWindowBudget(),
    ): MappedNode {
        val collectionCache = HashMap<CatalogCollectionCacheKey, CachedCatalogCollection>()
        val compositionBudget = CompositionInstanceBudget()
        val dropdownOfferModel = if (
            offerModel != null &&
            offerModel.catalogItems.size > MAX_COMBINED_CATALOG_ITEMS &&
            containsCatalogCombinedCollection(layoutSchemaModel)
        ) {
            offerModel.withBoundedCatalogItems(MAX_COMBINED_CATALOG_ITEMS)
        } else {
            offerModel
        }
        val workStack = ArrayDeque<TransformFrame>()
        val valueStack = ArrayDeque<MappedNode>()

        workStack.addLast(
            TransformFrame.Enter(
                node = layoutSchemaModel,
                responseContextKey = responseContextKey,
                itemIndex = itemIndex,
                module = module,
                depth = 0,
                imageNodeBudget = imageNodeBudget,
            ),
        )

        while (workStack.isNotEmpty()) {
            when (val frame = workStack.removeLast()) {
                is TransformFrame.BeforeCollectionItem -> {
                    nextCatalogDropdownAttributeIndex = frame.scope.dropdownIndexBefore
                }

                is TransformFrame.AfterCollectionItem -> {
                    if (frame.scope.dropdownIndexAfterTemplate == null) {
                        frame.scope.dropdownIndexAfterTemplate = nextCatalogDropdownAttributeIndex
                    }
                    if (frame.itemBudget.used > frame.scope.maxItemImagesUsed) {
                        frame.scope.maxItemImagesUsed = frame.itemBudget.used
                    }
                    if (frame.itemBudget.closeButtonReserveUsed > frame.scope.maxItemCloseButtonReserveUsed) {
                        frame.scope.maxItemCloseButtonReserveUsed = frame.itemBudget.closeButtonReserveUsed
                    }
                    if (frame.itemBudget.backgroundUsed > frame.scope.maxItemBackgroundImagesUsed) {
                        frame.scope.maxItemBackgroundImagesUsed = frame.itemBudget.backgroundUsed
                    }
                    val itemBackgroundReserveUsed = frame.itemBudget.closeButtonBackgroundReserveUsed
                    if (itemBackgroundReserveUsed > frame.scope.maxItemCloseButtonBackgroundReserveUsed) {
                        frame.scope.maxItemCloseButtonBackgroundReserveUsed = itemBackgroundReserveUsed
                    }
                    if (frame.itemBudget.omittedAnyImage) {
                        frame.scope.omittedAnyImage = true
                    }
                }

                is TransformFrame.EnterScopedChild -> {
                    val pendingChild = frame.whenBudgetScope.beginChild(frame.node)
                    workStack.addLast(TransformFrame.FinishScopedChild(pendingChild))
                    workStack.addLast(
                        TransformFrame.Enter(
                            node = frame.node,
                            responseContextKey = frame.responseContextKey,
                            itemIndex = frame.itemIndex,
                            module = frame.module,
                            depth = frame.depth,
                            imageNodeBudget = pendingChild.budget,
                            inCatalogCollectionTemplate = frame.inCatalogCollectionTemplate,
                        ),
                    )
                }

                is TransformFrame.FinishScopedChild -> {
                    frame.pendingChild.finish()
                }

                is TransformFrame.CommitChildBudget -> {
                    frame.parentBudget.consume(frame.childBudget.used)
                    frame.parentBudget.consumeCloseButtonReserve(frame.childBudget.closeButtonReserveUsed)
                    frame.parentBudget.consumeBackground(frame.childBudget.backgroundUsed)
                    frame.parentBudget.consumeCloseButtonBackgroundReserve(
                        frame.childBudget.closeButtonBackgroundReserveUsed,
                    )
                    if (frame.childBudget.omittedAnyImage) {
                        frame.parentBudget.recordOmission()
                    }
                }

                is TransformFrame.BuildCollection -> {
                    val mappedChildren = popChildren(valueStack, frame.itemCount)
                    val maxRelativeDepth = mappedChildren.maxOfOrNull { it.maxRelativeDepth + 1 } ?: 0
                    val uiModel: LayoutSchemaUiModel
                    val stackedCost: Int
                    val imagesUsed: Int
                    val closeButtonReserveUsed: Int
                    val backgroundImagesUsed: Int
                    val closeButtonBackgroundReserveUsed: Int
                    val omittedAnyImage: Boolean
                    val scope = frame.scope
                    when (val node = frame.node) {
                        is LayoutSchemaModel.CatalogStackedCollection -> {
                            var totalCost = addStackedCost(0, frame.itemCount)
                            mappedChildren.forEach { child ->
                                totalCost = addStackedCost(totalCost, child.stackedCost)
                            }
                            stackedCost = totalCost
                            val stackedBudget = requireNotNull(scope.stackedBudget)
                            uiModel =
                                transformCatalogStackedCollection(node, offerModel, stackedBudget) { index, _, _ ->
                                    mappedChildren[index].uiModel
                                }
                            imagesUsed = stackedBudget.used
                            closeButtonReserveUsed = stackedBudget.closeButtonReserveUsed
                            backgroundImagesUsed = stackedBudget.backgroundUsed
                            closeButtonBackgroundReserveUsed = stackedBudget.closeButtonBackgroundReserveUsed
                            omittedAnyImage = stackedBudget.omittedAnyImage
                        }

                        is LayoutSchemaModel.CatalogCombinedCollection -> {
                            var totalCost = addStackedCost(0, frame.itemCount)
                            mappedChildren.forEach { child ->
                                totalCost = addStackedCost(totalCost, child.stackedCost)
                            }
                            stackedCost = totalCost
                            val collectionBudget = scope.parentBudget.fork()
                            collectionBudget.consume(scope.maxItemImagesUsed)
                            collectionBudget.consumeCloseButtonReserve(scope.maxItemCloseButtonReserveUsed)
                            collectionBudget.consumeBackground(scope.maxItemBackgroundImagesUsed)
                            collectionBudget.consumeCloseButtonBackgroundReserve(
                                scope.maxItemCloseButtonBackgroundReserveUsed,
                            )
                            if (scope.omittedAnyImage) {
                                collectionBudget.recordOmission()
                            }
                            uiModel =
                                transformCatalogCombinedCollection(node, offerModel, collectionBudget) { index, _, _ ->
                                    mappedChildren[index].uiModel
                                }
                            imagesUsed = collectionBudget.used
                            closeButtonReserveUsed = collectionBudget.closeButtonReserveUsed
                            backgroundImagesUsed = collectionBudget.backgroundUsed
                            closeButtonBackgroundReserveUsed = collectionBudget.closeButtonBackgroundReserveUsed
                            omittedAnyImage = collectionBudget.omittedAnyImage
                        }

                        else -> error("Unexpected collection frame node: $node")
                    }
                    scope.parentBudget.consume(imagesUsed)
                    scope.parentBudget.consumeCloseButtonReserve(closeButtonReserveUsed)
                    scope.parentBudget.consumeBackground(backgroundImagesUsed)
                    scope.parentBudget.consumeCloseButtonBackgroundReserve(closeButtonBackgroundReserveUsed)
                    if (omittedAnyImage) {
                        scope.parentBudget.recordOmission()
                    }
                    if (frame.scopeDropdowns) {
                        val nextIndex = scope.dropdownIndexAfterTemplate ?: scope.dropdownIndexBefore
                        nextCatalogDropdownAttributeIndex = nextIndex
                    }
                    val existing = collectionCache[frame.cacheKey]
                    if (existing == null ||
                        existing.omittedAnyImage ||
                        existing.closeButtonReserveUsed > 0 ||
                        existing.closeButtonBackgroundReserveUsed > 0
                    ) {
                        val backgroundReserveRemainingBefore = scope.closeButtonBackgroundReserveRemainingBefore
                        collectionCache[frame.cacheKey] = CachedCatalogCollection(
                            uiModel = uiModel,
                            nextDropdownIndexAfter = nextCatalogDropdownAttributeIndex,
                            stackedCost = stackedCost,
                            maxRelativeDepth = maxRelativeDepth,
                            imagesUsed = imagesUsed,
                            closeButtonReserveUsed = closeButtonReserveUsed,
                            backgroundImagesUsed = backgroundImagesUsed,
                            closeButtonBackgroundReserveUsed = closeButtonBackgroundReserveUsed,
                            omittedAnyImage = omittedAnyImage,
                            remainingBefore = scope.remainingBefore,
                            closeButtonReserveRemainingBefore = scope.closeButtonReserveRemainingBefore,
                            backgroundRemainingBefore = scope.backgroundRemainingBefore,
                            closeButtonBackgroundReserveRemainingBefore = backgroundReserveRemainingBefore,
                            allowCloseButtonReserve = scope.allowCloseButtonReserve,
                        )
                    }
                    val collectionDemand = when (frame.node) {
                        is LayoutSchemaModel.CatalogStackedCollection -> combineDistributionDemands(mappedChildren)

                        is LayoutSchemaModel.CatalogCombinedCollection -> DistributionDemand(
                            simultaneousSlotWindow = mappedChildren.maxOfOrNull {
                                it.distributionDemand.simultaneousSlotWindow
                            } ?: 0,
                            multiplicity = mappedChildren.maxOfOrNull { it.distributionDemand.multiplicity } ?: 0,
                        )

                        else -> DistributionDemand.NONE
                    }
                    valueStack.addLast(
                        MappedNode(
                            uiModel = uiModel,
                            stackedCost = stackedCost,
                            maxRelativeDepth = maxRelativeDepth,
                            distributionDemand = collectionDemand,
                        ),
                    )
                }

                is TransformFrame.BuildWhen -> {
                    val mappedChildren = popChildren(valueStack, frame.childCount)
                    var totalCost = 0
                    var maxRelativeDepth = 0
                    mappedChildren.forEach { child ->
                        totalCost = addStackedCost(totalCost, child.stackedCost)
                        maxRelativeDepth = maxOf(maxRelativeDepth, child.maxRelativeDepth + 1)
                    }
                    var childCursor = 0
                    val uiModel = transformWhen(
                        whenModel = frame.node,
                        transformLayoutSchemaChildren = { mappedChildren[childCursor++].uiModel },
                        bindPlaceholderValue = { value ->
                            bindValue(value, frame.responseContextKey, offerModel, frame.itemIndex)
                        },
                    )
                    valueStack.addLast(
                        MappedNode(
                            uiModel = uiModel,
                            stackedCost = totalCost,
                            maxRelativeDepth = maxRelativeDepth,
                            distributionDemand = combineDistributionDemands(mappedChildren),
                            exclusiveKey = frame.node.exclusiveBudgetKey().takeIf {
                                frame.node.node.transition?.outTransition.isNullOrEmpty()
                            },
                        ),
                    )
                }

                is TransformFrame.BuildContainer -> {
                    val mappedChildren = popChildren(valueStack, frame.childCount)
                    var totalCost = 0
                    var maxRelativeDepth = 0
                    mappedChildren.forEach { child ->
                        totalCost = addStackedCost(totalCost, child.stackedCost)
                        maxRelativeDepth = maxOf(maxRelativeDepth, child.maxRelativeDepth + 1)
                    }
                    val uiModel = buildContainerUiModel(
                        node = frame.node,
                        offerModel = offerModel,
                        mappedChildren = mappedChildren,
                        itemIndex = frame.itemIndex,
                        imageNodeBudget = frame.imageNodeBudget,
                        allowDisplayWindow = frame.allowDisplayWindow,
                    )
                    valueStack.addLast(
                        MappedNode(
                            uiModel = uiModel,
                            stackedCost = totalCost,
                            maxRelativeDepth = maxRelativeDepth,
                            distributionDemand = combineDistributionDemands(mappedChildren),
                        ),
                    )
                }

                is TransformFrame.Enter -> {
                    handleEnterFrame(
                        frame = frame,
                        offerModel = offerModel,
                        dropdownOfferModel = dropdownOfferModel,
                        allowDistribution = allowDistribution,
                        displayWindowBudget = displayWindowBudget,
                        collectionCache = collectionCache,
                        compositionBudget = compositionBudget,
                        workStack = workStack,
                        valueStack = valueStack,
                    )
                }
            }
        }

        return valueStack.removeLast()
    }

    private fun handleEnterFrame(
        frame: TransformFrame.Enter,
        offerModel: OfferModel?,
        dropdownOfferModel: OfferModel?,
        allowDistribution: Boolean,
        displayWindowBudget: DisplayWindowBudget,
        collectionCache: MutableMap<CatalogCollectionCacheKey, CachedCatalogCollection>,
        compositionBudget: CompositionInstanceBudget,
        workStack: ArrayDeque<TransformFrame>,
        valueStack: ArrayDeque<MappedNode>,
    ) {
        if (frame.depth > MAX_LAYOUT_NESTING_DEPTH) {
            throw PluginLayoutBudgetExceededException("Layout nesting depth exceeds maximum supported depth")
        }
        val node = frame.node
        val responseContextKey = frame.responseContextKey
        val itemIndex = frame.itemIndex
        val module = frame.module
        val imageNodeBudget = frame.imageNodeBudget

        when (node) {
            is LayoutSchemaModel.BasicText -> {
                val mapped = transformBasicText(node, imageNodeBudget) { value ->
                    bindValue(value, responseContextKey, offerModel, itemIndex)
                }
                valueStack.addLast(MappedNode(uiModel = mapped, stackedCost = 0))
            }

            is LayoutSchemaModel.RichText -> {
                val mapped = transformRichText(node, imageNodeBudget) { value ->
                    bindValue(value, responseContextKey, offerModel, itemIndex)
                }
                valueStack.addLast(MappedNode(uiModel = mapped, stackedCost = 0))
            }

            is LayoutSchemaModel.ProgressIndicator -> {
                val mapped = transformProgressIndicator(node, imageNodeBudget) { indicatorText ->
                    bindValue(indicatorText, responseContextKey, offerModel, itemIndex)
                }
                valueStack.addLast(MappedNode(uiModel = mapped, stackedCost = 0))
            }

            is LayoutSchemaModel.OneByOneDistribution -> {
                require(allowDistribution) { "OneByOneDistribution is only allowed in outer layout" }
                valueStack.addLast(
                    MappedNode(
                        uiModel = transformOneByOneDistribution(node, imageNodeBudget),
                        stackedCost = 0,
                        distributionDemand = DistributionDemand(simultaneousSlotWindow = 1, multiplicity = 1),
                    ),
                )
            }

            is LayoutSchemaModel.GroupedDistribution -> {
                require(allowDistribution) { "GroupedDistribution is only allowed in outer layout" }
                val mapped = transformGroupedDistribution(node, imageNodeBudget)
                val maxViewable = mapped.viewableItems.maxOrNull()?.coerceAtLeast(1) ?: 1
                valueStack.addLast(
                    MappedNode(
                        uiModel = mapped,
                        stackedCost = 0,
                        distributionDemand = DistributionDemand(simultaneousSlotWindow = maxViewable, multiplicity = 1),
                    ),
                )
            }

            is LayoutSchemaModel.CarouselDistribution -> {
                require(allowDistribution) { "CarouselDistribution is only allowed in outer layout" }
                val mapped = transformCarouselDistribution(node, imageNodeBudget)
                val simultaneousPages = carouselSimultaneousPageWindow(mapped)
                valueStack.addLast(
                    MappedNode(
                        uiModel = mapped,
                        stackedCost = 0,
                        distributionDemand = DistributionDemand(
                            simultaneousSlotWindow = simultaneousPages,
                            multiplicity = 1,
                        ),
                    ),
                )
            }

            is LayoutSchemaModel.StaticImage -> {
                val hasForegroundUrl = node.node.url.light.isNotBlank() || !node.node.url.dark.isNullOrBlank()
                val mapped = if (!hasForegroundUrl || imageNodeBudget.tryAcquire()) {
                    transformStaticImage(node, imageNodeBudget)
                } else {
                    null
                }
                valueStack.addLast(MappedNode(uiModel = mapped, stackedCost = 0))
            }

            is LayoutSchemaModel.DataImage -> {
                val mapped = transformDataImageOrNull(node, offerModel, module, itemIndex, imageNodeBudget)
                valueStack.addLast(MappedNode(uiModel = mapped, stackedCost = 0))
            }

            is LayoutSchemaModel.DataIcon -> {
                val mapped = transformDataIcon(node, offerModel, module, itemIndex, imageNodeBudget)
                valueStack.addLast(MappedNode(uiModel = mapped, stackedCost = 0))
            }

            is LayoutSchemaModel.StaticIcon -> {
                valueStack.addLast(MappedNode(uiModel = transformStaticIcon(node, imageNodeBudget), stackedCost = 0))
            }

            is LayoutSchemaModel.DataImageCarousel -> {
                val mapped = transformDataImageCarousel(node, offerModel, imageNodeBudget)
                valueStack.addLast(MappedNode(uiModel = mapped, stackedCost = 0))
            }

            is LayoutSchemaModel.CatalogDropdown -> {
                val mapped = transformCatalogDropdown(
                    node,
                    dropdownOfferModel,
                    nextCatalogDropdownAttributeIndex++,
                    imageNodeBudget,
                )
                valueStack.addLast(MappedNode(uiModel = mapped, stackedCost = 0))
            }

            is LayoutSchemaModel.CatalogImageGallery -> {
                val mapped = transformCatalogImageGallery(node, offerModel, itemIndex, module, imageNodeBudget)
                valueStack.addLast(MappedNode(uiModel = mapped, stackedCost = 0))
            }

            is LayoutSchemaModel.SlideStateTrigger -> TODO("SlideStateTrigger mapping is not implemented")

            is LayoutSchemaModel.CatalogStackedCollection -> {
                scheduleCatalogCollection(
                    node = node,
                    template = node.node.template.toLayoutSchemaModel(),
                    itemCount = minOf(offerModel?.catalogItems?.size ?: 0, MAX_STACKED_CATALOG_ITEMS),
                    responseContextKey = responseContextKey,
                    depth = frame.depth,
                    imageNodeBudget = imageNodeBudget,
                    inCatalogCollectionTemplate = frame.inCatalogCollectionTemplate,
                    scopeDropdowns = false,
                    collectionCache = collectionCache,
                    compositionBudget = compositionBudget,
                    workStack = workStack,
                    valueStack = valueStack,
                )
            }

            is LayoutSchemaModel.CatalogCombinedCollection -> {
                scheduleCatalogCollection(
                    node = node,
                    template = node.node.template.toLayoutSchemaModel(),
                    itemCount = minOf(offerModel?.catalogItems?.size ?: 0, MAX_COMBINED_CATALOG_ITEMS),
                    responseContextKey = responseContextKey,
                    depth = frame.depth,
                    imageNodeBudget = imageNodeBudget,
                    inCatalogCollectionTemplate = frame.inCatalogCollectionTemplate,
                    scopeDropdowns = true,
                    collectionCache = collectionCache,
                    compositionBudget = compositionBudget,
                    workStack = workStack,
                    valueStack = valueStack,
                )
            }

            is LayoutSchemaModel.When -> {
                val children = node.node.children
                val whenBudgetScope = SiblingWhenBudgetScope(imageNodeBudget)
                workStack.addLast(
                    TransformFrame.BuildWhen(
                        node = node,
                        responseContextKey = responseContextKey,
                        itemIndex = itemIndex,
                        childCount = children.size,
                    ),
                )
                for (index in children.lastIndex downTo 0) {
                    workStack.addLast(
                        TransformFrame.EnterScopedChild(
                            node = children[index],
                            responseContextKey = responseContextKey,
                            itemIndex = itemIndex,
                            module = module,
                            depth = frame.depth + 1,
                            inCatalogCollectionTemplate = frame.inCatalogCollectionTemplate,
                            whenBudgetScope = whenBudgetScope,
                        ),
                    )
                }
            }

            is LayoutSchemaModel.Column -> {
                pushContainerFrames(
                    node = node,
                    children = node.node.children,
                    childResponseContextKey = responseContextKey,
                    frame = frame,
                    workStack = workStack,
                    useWhenBudgetScope = true,
                )
            }

            is LayoutSchemaModel.ScrollableColumn -> {
                pushContainerFrames(
                    node = node,
                    children = node.node.children,
                    childResponseContextKey = responseContextKey,
                    frame = frame,
                    workStack = workStack,
                    useWhenBudgetScope = true,
                )
            }

            is LayoutSchemaModel.Row -> {
                pushContainerFrames(
                    node = node,
                    children = node.node.children,
                    childResponseContextKey = responseContextKey,
                    frame = frame,
                    workStack = workStack,
                    useWhenBudgetScope = true,
                )
            }

            is LayoutSchemaModel.ScrollableRow -> {
                pushContainerFrames(
                    node = node,
                    children = node.node.children,
                    childResponseContextKey = responseContextKey,
                    frame = frame,
                    workStack = workStack,
                    useWhenBudgetScope = true,
                )
            }

            is LayoutSchemaModel.ZStack -> {
                pushContainerFrames(
                    node = node,
                    children = node.node.children,
                    childResponseContextKey = responseContextKey,
                    frame = frame,
                    workStack = workStack,
                    useWhenBudgetScope = true,
                )
            }

            is LayoutSchemaModel.CreativeResponse -> {
                pushContainerFrames(node, node.node.children, node.node.responseKey, frame, workStack)
            }

            is LayoutSchemaModel.CloseButton -> {
                val closeButtonBudget = imageNodeBudget.forkForCloseButton()
                workStack.addLast(TransformFrame.CommitChildBudget(imageNodeBudget, closeButtonBudget))
                pushContainerFrames(
                    node = node,
                    children = node.node.children,
                    childResponseContextKey = responseContextKey,
                    frame = frame.copy(imageNodeBudget = closeButtonBudget),
                    workStack = workStack,
                )
            }

            is LayoutSchemaModel.StaticLink -> {
                pushContainerFrames(node, node.node.children, responseContextKey, frame, workStack)
            }

            is LayoutSchemaModel.ToggleButtonStateTrigger -> {
                pushContainerFrames(node, node.node.children, responseContextKey, frame, workStack)
            }

            is LayoutSchemaModel.ProgressControl -> {
                pushContainerFrames(node, node.node.children, responseContextKey, frame, workStack)
            }

            is LayoutSchemaModel.Overlay -> {
                val allowWindow = tryAcquireDisplayWindow(
                    allowDistribution,
                    frame.depth,
                    displayWindowBudget,
                    "Overlay",
                )
                pushContainerFrames(
                    node = node,
                    children = node.node.children,
                    childResponseContextKey = responseContextKey,
                    frame = frame,
                    workStack = workStack,
                    allowDisplayWindow = allowWindow,
                )
            }

            is LayoutSchemaModel.BottomSheet -> {
                val allowWindow = tryAcquireDisplayWindow(
                    allowDistribution,
                    frame.depth,
                    displayWindowBudget,
                    "BottomSheet",
                )
                pushContainerFrames(
                    node = node,
                    children = node.node.children,
                    childResponseContextKey = responseContextKey,
                    frame = frame,
                    workStack = workStack,
                    allowDisplayWindow = allowWindow,
                )
            }

            is LayoutSchemaModel.CatalogResponseButton -> {
                pushContainerFrames(node, node.node.children, responseContextKey, frame, workStack)
            }

            is LayoutSchemaModel.CatalogDevicePayButton -> {
                pushContainerFrames(node, node.node.children, responseContextKey, frame, workStack)
            }

            is LayoutSchemaModel.AccessibilityGrouped -> {
                val children = listOf(node.node.child.toLayoutSchemaModel())
                pushContainerFrames(node, children, responseContextKey, frame, workStack)
            }
        }
    }

    private fun scheduleCatalogCollection(
        node: LayoutSchemaModel,
        template: LayoutSchemaModel,
        itemCount: Int,
        responseContextKey: String?,
        depth: Int,
        imageNodeBudget: ImageNodeBudget,
        inCatalogCollectionTemplate: Boolean,
        scopeDropdowns: Boolean,
        collectionCache: Map<CatalogCollectionCacheKey, CachedCatalogCollection>,
        compositionBudget: CompositionInstanceBudget,
        workStack: ArrayDeque<TransformFrame>,
        valueStack: ArrayDeque<MappedNode>,
    ) {
        if (inCatalogCollectionTemplate) {
            throw PluginLayoutBudgetExceededException(
                "Nested catalog collections inside a collection template are not supported",
            )
        }
        val dropdownIndexBefore = nextCatalogDropdownAttributeIndex
        val cacheKey = CatalogCollectionCacheKey(
            nodeKey = IdentityNodeKey(node),
            responseContextKey = responseContextKey,
            dropdownIndexBefore = dropdownIndexBefore,
        )
        val cached = collectionCache[cacheKey]
        if (cached != null && canReuseCachedCollection(cached, imageNodeBudget)) {
            if (depth + cached.maxRelativeDepth > MAX_LAYOUT_NESTING_DEPTH) {
                throw PluginLayoutBudgetExceededException("Layout nesting depth exceeds maximum supported depth")
            }
            compositionBudget.reserve(cached.stackedCost)
            imageNodeBudget.consume(cached.imagesUsed)
            imageNodeBudget.consumeCloseButtonReserve(cached.closeButtonReserveUsed)
            imageNodeBudget.consumeBackground(cached.backgroundImagesUsed)
            imageNodeBudget.consumeCloseButtonBackgroundReserve(cached.closeButtonBackgroundReserveUsed)
            if (cached.omittedAnyImage) {
                imageNodeBudget.recordOmission()
            }
            nextCatalogDropdownAttributeIndex = cached.nextDropdownIndexAfter
            valueStack.addLast(
                MappedNode(
                    uiModel = cached.uiModel,
                    stackedCost = cached.stackedCost,
                    maxRelativeDepth = cached.maxRelativeDepth,
                ),
            )
            return
        }

        compositionBudget.reserve(itemCount)
        val stackedBudget = if (scopeDropdowns) null else imageNodeBudget.fork()
        val collectionScope = CollectionScope(
            parentBudget = imageNodeBudget,
            remainingBefore = imageNodeBudget.remaining,
            closeButtonReserveRemainingBefore = imageNodeBudget.closeButtonReserveRemaining,
            backgroundRemainingBefore = imageNodeBudget.backgroundRemaining,
            closeButtonBackgroundReserveRemainingBefore = imageNodeBudget.closeButtonBackgroundReserveRemaining,
            allowCloseButtonReserve = imageNodeBudget.allowCloseButtonReserve,
            dropdownIndexBefore = dropdownIndexBefore,
            stackedBudget = stackedBudget,
        )
        workStack.addLast(
            TransformFrame.BuildCollection(
                node = node,
                cacheKey = cacheKey,
                scope = collectionScope,
                scopeDropdowns = scopeDropdowns,
                itemCount = itemCount,
            ),
        )
        for (index in itemCount - 1 downTo 0) {
            if (scopeDropdowns) {
                val itemBudget = imageNodeBudget.fork()
                workStack.addLast(TransformFrame.AfterCollectionItem(collectionScope, itemBudget))
                workStack.addLast(
                    TransformFrame.Enter(
                        node = template,
                        responseContextKey = responseContextKey,
                        itemIndex = index,
                        module = Module.AddToCart,
                        depth = depth + 1,
                        imageNodeBudget = itemBudget,
                        inCatalogCollectionTemplate = true,
                    ),
                )
                workStack.addLast(TransformFrame.BeforeCollectionItem(collectionScope))
            } else {
                workStack.addLast(
                    TransformFrame.Enter(
                        node = template,
                        responseContextKey = responseContextKey,
                        itemIndex = index,
                        module = Module.AddToCart,
                        depth = depth + 1,
                        imageNodeBudget = requireNotNull(stackedBudget),
                        inCatalogCollectionTemplate = true,
                    ),
                )
            }
        }
    }

    private fun canReuseCachedCollection(cached: CachedCatalogCollection, imageNodeBudget: ImageNodeBudget): Boolean {
        val backgroundReserveMatch =
            cached.closeButtonBackgroundReserveRemainingBefore == imageNodeBudget.closeButtonBackgroundReserveRemaining
        val exactBudgetMatch = cached.remainingBefore == imageNodeBudget.remaining &&
            cached.closeButtonReserveRemainingBefore == imageNodeBudget.closeButtonReserveRemaining &&
            cached.backgroundRemainingBefore == imageNodeBudget.backgroundRemaining &&
            backgroundReserveMatch &&
            cached.allowCloseButtonReserve == imageNodeBudget.allowCloseButtonReserve
        val fitsWithoutTruncation = !cached.omittedAnyImage &&
            cached.closeButtonReserveUsed == 0 &&
            cached.closeButtonBackgroundReserveUsed == 0 &&
            imageNodeBudget.remaining >= cached.imagesUsed &&
            imageNodeBudget.backgroundRemaining >= cached.backgroundImagesUsed
        return exactBudgetMatch || fitsWithoutTruncation
    }

    private fun pushContainerFrames(
        node: LayoutSchemaModel,
        children: List<LayoutSchemaModel>,
        childResponseContextKey: String?,
        frame: TransformFrame.Enter,
        workStack: ArrayDeque<TransformFrame>,
        useWhenBudgetScope: Boolean = false,
        allowDisplayWindow: Boolean = false,
    ) {
        workStack.addLast(
            TransformFrame.BuildContainer(
                node = node,
                itemIndex = frame.itemIndex,
                childCount = children.size,
                imageNodeBudget = frame.imageNodeBudget,
                allowDisplayWindow = allowDisplayWindow,
            ),
        )
        if (useWhenBudgetScope) {
            val whenBudgetScope = SiblingWhenBudgetScope(frame.imageNodeBudget)
            for (index in children.lastIndex downTo 0) {
                workStack.addLast(
                    TransformFrame.EnterScopedChild(
                        node = children[index],
                        responseContextKey = childResponseContextKey,
                        itemIndex = frame.itemIndex,
                        module = frame.module,
                        depth = frame.depth + 1,
                        inCatalogCollectionTemplate = frame.inCatalogCollectionTemplate,
                        whenBudgetScope = whenBudgetScope,
                    ),
                )
            }
        } else {
            for (index in children.lastIndex downTo 0) {
                workStack.addLast(
                    TransformFrame.Enter(
                        node = children[index],
                        responseContextKey = childResponseContextKey,
                        itemIndex = frame.itemIndex,
                        module = frame.module,
                        depth = frame.depth + 1,
                        imageNodeBudget = frame.imageNodeBudget,
                        inCatalogCollectionTemplate = frame.inCatalogCollectionTemplate,
                    ),
                )
            }
        }
    }

    private fun popChildren(valueStack: ArrayDeque<MappedNode>, count: Int): List<MappedNode> {
        val children = ArrayList<MappedNode>(count)
        repeat(count) {
            children.add(valueStack.removeLast())
        }
        children.reverse()
        return children
    }

    private fun tryAcquireDisplayWindow(
        allowDistribution: Boolean,
        depth: Int,
        displayWindowBudget: DisplayWindowBudget,
        nodeType: String,
    ): Boolean {
        if (!allowDistribution || depth != 0 || !displayWindowBudget.tryAcquire()) {
            RoktUXLogger.warning {
                "Flattening disallowed $nodeType node (allowDistribution=$allowDistribution, depth=$depth)"
            }
            return false
        }
        return true
    }

    private fun addStackedCost(base: Int, delta: Int): Int {
        if (delta > MAX_STACKED_CATALOG_COMPOSITION_INSTANCES - base) {
            throw PluginLayoutBudgetExceededException("Catalog collection exceeds composition budget")
        }
        return base + delta
    }

    private inner class CompositionInstanceBudget {
        private var scheduled: Int = 0

        fun reserve(delta: Int) {
            scheduled = addStackedCost(scheduled, delta)
        }
    }

    private fun containsCatalogCombinedCollection(root: LayoutSchemaModel): Boolean {
        val stack = ArrayDeque<DiscoveryFrame>()
        stack.addLast(DiscoveryFrame(node = root, depth = 0, inCatalogCollectionTemplate = false))
        while (stack.isNotEmpty()) {
            val frame = stack.removeLast()
            if (frame.depth > MAX_LAYOUT_NESTING_DEPTH) {
                throw PluginLayoutBudgetExceededException("Layout nesting depth exceeds maximum supported depth")
            }
            val nextDepth = frame.depth + 1
            fun pushChildren(children: List<LayoutSchemaModel>) {
                for (index in children.lastIndex downTo 0) {
                    stack.addLast(
                        DiscoveryFrame(
                            node = children[index],
                            depth = nextDepth,
                            inCatalogCollectionTemplate = frame.inCatalogCollectionTemplate,
                        ),
                    )
                }
            }
            when (val node = frame.node) {
                is LayoutSchemaModel.CatalogCombinedCollection -> {
                    if (frame.inCatalogCollectionTemplate) {
                        throw PluginLayoutBudgetExceededException(
                            "Nested catalog collections inside a collection template are not supported",
                        )
                    }
                    return true
                }

                is LayoutSchemaModel.CatalogStackedCollection -> {
                    if (frame.inCatalogCollectionTemplate) {
                        throw PluginLayoutBudgetExceededException(
                            "Nested catalog collections inside a collection template are not supported",
                        )
                    }
                    stack.addLast(
                        DiscoveryFrame(
                            node = node.node.template.toLayoutSchemaModel(),
                            depth = nextDepth,
                            inCatalogCollectionTemplate = true,
                        ),
                    )
                }

                is LayoutSchemaModel.When -> pushChildren(node.node.children)

                is LayoutSchemaModel.Column -> pushChildren(node.node.children)

                is LayoutSchemaModel.ScrollableColumn -> pushChildren(node.node.children)

                is LayoutSchemaModel.Row -> pushChildren(node.node.children)

                is LayoutSchemaModel.ScrollableRow -> pushChildren(node.node.children)

                is LayoutSchemaModel.ZStack -> pushChildren(node.node.children)

                is LayoutSchemaModel.CreativeResponse -> pushChildren(node.node.children)

                is LayoutSchemaModel.CloseButton -> pushChildren(node.node.children)

                is LayoutSchemaModel.StaticLink -> pushChildren(node.node.children)

                is LayoutSchemaModel.ToggleButtonStateTrigger -> pushChildren(node.node.children)

                is LayoutSchemaModel.ProgressControl -> pushChildren(node.node.children)

                is LayoutSchemaModel.Overlay -> pushChildren(node.node.children)

                is LayoutSchemaModel.BottomSheet -> pushChildren(node.node.children)

                is LayoutSchemaModel.CatalogResponseButton -> pushChildren(node.node.children)

                is LayoutSchemaModel.CatalogDevicePayButton -> pushChildren(node.node.children)

                is LayoutSchemaModel.AccessibilityGrouped -> {
                    stack.addLast(
                        DiscoveryFrame(
                            node = node.node.child.toLayoutSchemaModel(),
                            depth = nextDepth,
                            inCatalogCollectionTemplate = frame.inCatalogCollectionTemplate,
                        ),
                    )
                }

                is LayoutSchemaModel.BasicText,
                is LayoutSchemaModel.RichText,
                is LayoutSchemaModel.ProgressIndicator,
                is LayoutSchemaModel.OneByOneDistribution,
                is LayoutSchemaModel.GroupedDistribution,
                is LayoutSchemaModel.CarouselDistribution,
                is LayoutSchemaModel.StaticImage,
                is LayoutSchemaModel.DataImage,
                is LayoutSchemaModel.DataIcon,
                is LayoutSchemaModel.StaticIcon,
                is LayoutSchemaModel.DataImageCarousel,
                is LayoutSchemaModel.CatalogDropdown,
                is LayoutSchemaModel.CatalogImageGallery,
                is LayoutSchemaModel.SlideStateTrigger,
                -> Unit
            }
        }
        return false
    }

    private fun OfferModel.withBoundedCatalogItems(maxItems: Int): OfferModel {
        val boundedItems = catalogItems.take(maxItems).toImmutableList()
        val boundedGroup = catalogItemGroup?.let { group ->
            val allowedCatalogItemIds = boundedItems
                .mapNotNull { it.properties.get<String>(KEY_CATALOG_ITEM_ID) }
                .toSet()
            group.copy(
                catalogItemIds = group.catalogItemIds
                    .filter { it in allowedCatalogItemIds }
                    .toImmutableList(),
            )
        }
        return copy(
            catalogItems = boundedItems,
            catalogItemGroup = boundedGroup,
        )
    }

    private fun buildContainerUiModel(
        node: LayoutSchemaModel,
        offerModel: OfferModel?,
        mappedChildren: List<MappedNode>,
        itemIndex: Int,
        imageNodeBudget: ImageNodeBudget,
        allowDisplayWindow: Boolean,
    ): LayoutSchemaUiModel? {
        var childCursor = 0
        val nextChild: (LayoutSchemaModel) -> LayoutSchemaUiModel? = { mappedChildren[childCursor++].uiModel }

        return when (node) {
            is LayoutSchemaModel.Column -> transformColumn(node, false, imageNodeBudget, nextChild)

            is LayoutSchemaModel.ScrollableColumn -> transformColumn(node.toColumn(), true, imageNodeBudget, nextChild)

            is LayoutSchemaModel.Row -> transformRow(node, false, imageNodeBudget, nextChild)

            is LayoutSchemaModel.ScrollableRow -> transformRow(node.toRow(), true, imageNodeBudget, nextChild)

            is LayoutSchemaModel.ZStack -> transformZStack(node, imageNodeBudget, nextChild)

            is LayoutSchemaModel.CreativeResponse -> transformCreativeResponse(
                node,
                offerModel,
                imageNodeBudget,
            ) { _, _ ->
                mappedChildren[childCursor++].uiModel
            }

            is LayoutSchemaModel.CloseButton -> transformCloseButton(node, imageNodeBudget, nextChild)

            is LayoutSchemaModel.StaticLink -> transformStaticLink(node, imageNodeBudget, nextChild)

            is LayoutSchemaModel.ToggleButtonStateTrigger -> transformToggleButtonStateTrigger(
                node,
                imageNodeBudget,
                nextChild,
            )

            is LayoutSchemaModel.ProgressControl -> transformProgressControl(node, imageNodeBudget, nextChild)

            is LayoutSchemaModel.Overlay -> {
                val mapped = transformOverlay(node, imageNodeBudget, nextChild)
                if (allowDisplayWindow) mapped else mapped.child
            }

            is LayoutSchemaModel.BottomSheet -> {
                val mapped = transformBottomSheet(node, imageNodeBudget, nextChild)
                if (allowDisplayWindow) mapped else mapped.child
            }

            is LayoutSchemaModel.CatalogResponseButton -> transformCatalogResponseButton(
                node,
                offerModel,
                itemIndex,
                imageNodeBudget,
                nextChild,
            )

            is LayoutSchemaModel.CatalogDevicePayButton -> transformCatalogDevicePayButton(
                node,
                offerModel,
                itemIndex,
                imageNodeBudget,
                nextChild,
            )

            is LayoutSchemaModel.AccessibilityGrouped -> mappedChildren.firstOrNull()?.uiModel?.asAccessibilityGrouped()

            else -> error("Unexpected container frame node: $node")
        }
    }

    private fun bindValue(
        value: String,
        contextKey: String? = null,
        offerModel: OfferModel?,
        itemIndex: Int,
    ): BindData = dataBinding.bindValue(value, contextKey, offerModel, itemIndex)

    private var nextCatalogDropdownAttributeIndex = 0

    private class PluginLayoutBudgetExceededException(message: String) : IllegalArgumentException(message)

    private class DisplayWindowBudget(private val limit: Int = MAX_DISPLAY_WINDOWS_PER_PLUGIN) {
        private var used: Int = 0

        fun tryAcquire(): Boolean {
            if (used >= limit) return false
            used += 1
            return true
        }
    }

    private data class DistributionDemand(val simultaneousSlotWindow: Int = 0, val multiplicity: Int = 0) {
        companion object {
            val NONE = DistributionDemand()
        }
    }

    private fun combineDistributionDemands(children: List<MappedNode>): DistributionDemand {
        var maxWindow = 0
        var unscopedMultiplicity = 0
        val axisBranchMultiplicity = mutableMapOf<String, MutableMap<String, Int>>()
        val breakpointIsMultiplicity = mutableMapOf<String, Int>()
        val breakpointIsNotMultiplicity = mutableMapOf<String, Int>()

        for (child in children) {
            val demand = child.distributionDemand
            if (demand.multiplicity <= 0) continue
            maxWindow = maxOf(maxWindow, demand.simultaneousSlotWindow)
            val key = child.exclusiveKey
            when {
                key == null -> {
                    unscopedMultiplicity = saturatingAddMultiplicity(unscopedMultiplicity, demand.multiplicity)
                }

                key.axis == "breakpoint" -> {
                    val isNegated = key.branch.startsWith("isNot:")
                    val value = key.branch.substringAfter(':', missingDelimiterValue = key.branch)
                    val target = if (isNegated) breakpointIsNotMultiplicity else breakpointIsMultiplicity
                    target[value] = saturatingAddMultiplicity(target[value] ?: 0, demand.multiplicity)
                }

                else -> {
                    val branches = axisBranchMultiplicity.getOrPut(key.axis) { mutableMapOf() }
                    branches[key.branch] = saturatingAddMultiplicity(branches[key.branch] ?: 0, demand.multiplicity)
                }
            }
        }

        var totalMultiplicity = unscopedMultiplicity
        if (breakpointIsMultiplicity.isNotEmpty() || breakpointIsNotMultiplicity.isNotEmpty()) {
            val totalIsNot = breakpointIsNotMultiplicity.values.sumOf { it.toLong() }
            val knownValues = breakpointIsMultiplicity.keys + breakpointIsNotMultiplicity.keys
            val breakpointMax = maxOf(
                totalIsNot.coerceAtMost((MAX_IMAGE_NODES_PER_LAYOUT + 1).toLong()).toInt(),
                knownValues.maxOfOrNull { breakpoint ->
                    val isCount = (breakpointIsMultiplicity[breakpoint] ?: 0).toLong()
                    val otherIsNotCount = totalIsNot - (breakpointIsNotMultiplicity[breakpoint] ?: 0).toLong()
                    (isCount + otherIsNotCount).coerceAtMost((MAX_IMAGE_NODES_PER_LAYOUT + 1).toLong()).toInt()
                } ?: 0,
            )
            totalMultiplicity = saturatingAddMultiplicity(totalMultiplicity, breakpointMax)
        }
        for (branches in axisBranchMultiplicity.values) {
            val axisMax = branches.values.maxOrNull() ?: 0
            totalMultiplicity = saturatingAddMultiplicity(totalMultiplicity, axisMax)
        }
        return DistributionDemand(simultaneousSlotWindow = maxWindow, multiplicity = totalMultiplicity)
    }

    private fun saturatingAddMultiplicity(a: Int, b: Int): Int =
        (a.toLong() + b.toLong()).coerceAtMost((MAX_IMAGE_NODES_PER_LAYOUT + 1).toLong()).toInt()

    private fun carouselSimultaneousPageWindow(carousel: LayoutSchemaUiModel.CarouselDistributionUiModel): Int {
        val breakpointCount = maxOf(carousel.viewableItems.size, carousel.peekThroughSizeUiModel.size).coerceAtLeast(1)
        var maxPages = 2
        for (index in 0 until breakpointCount) {
            val viewable = (carousel.viewableItems.getOrNull(index) ?: carousel.viewableItems.lastOrNull() ?: 1)
                .coerceAtLeast(1)
            val peek = carousel.peekThroughSizeUiModel.getOrNull(index)
                ?: carousel.peekThroughSizeUiModel.lastOrNull()
            val extraPages = when (peek) {
                null -> 1
                is PeekThroughSizeUiModel.Fixed -> if (peek.value > 0f) 2 else 1
                is PeekThroughSizeUiModel.Percentage -> if (peek.value > 0f) 3 else 1
            }
            val pages = (viewable.toLong() + extraPages).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            maxPages = maxOf(maxPages, pages)
        }
        return maxPages
    }

    private data class MappedNode(
        val uiModel: LayoutSchemaUiModel?,
        val stackedCost: Int,
        val maxRelativeDepth: Int = 0,
        val distributionDemand: DistributionDemand = DistributionDemand.NONE,
        val exclusiveKey: ExclusiveWhenKey? = null,
    )

    private class IdentityNodeKey(private val node: LayoutSchemaModel) {
        override fun equals(other: Any?): Boolean = other is IdentityNodeKey && node === other.node

        override fun hashCode(): Int = System.identityHashCode(node)
    }

    private data class CatalogCollectionCacheKey(
        val nodeKey: IdentityNodeKey,
        val responseContextKey: String?,
        val dropdownIndexBefore: Int,
    )

    private data class CachedCatalogCollection(
        val uiModel: LayoutSchemaUiModel,
        val nextDropdownIndexAfter: Int,
        val stackedCost: Int,
        val maxRelativeDepth: Int,
        val imagesUsed: Int,
        val closeButtonReserveUsed: Int,
        val backgroundImagesUsed: Int,
        val closeButtonBackgroundReserveUsed: Int,
        val omittedAnyImage: Boolean,
        val remainingBefore: Int,
        val closeButtonReserveRemainingBefore: Int,
        val backgroundRemainingBefore: Int,
        val closeButtonBackgroundReserveRemainingBefore: Int,
        val allowCloseButtonReserve: Boolean,
    )

    private class CollectionScope(
        val parentBudget: ImageNodeBudget,
        val remainingBefore: Int,
        val closeButtonReserveRemainingBefore: Int,
        val backgroundRemainingBefore: Int,
        val closeButtonBackgroundReserveRemainingBefore: Int,
        val allowCloseButtonReserve: Boolean,
        val dropdownIndexBefore: Int,
        var dropdownIndexAfterTemplate: Int? = null,
        val stackedBudget: ImageNodeBudget? = null,
        var maxItemImagesUsed: Int = 0,
        var maxItemCloseButtonReserveUsed: Int = 0,
        var maxItemBackgroundImagesUsed: Int = 0,
        var maxItemCloseButtonBackgroundReserveUsed: Int = 0,
        var omittedAnyImage: Boolean = false,
    )

    private sealed interface TransformFrame {
        data class Enter(
            val node: LayoutSchemaModel,
            val responseContextKey: String?,
            val itemIndex: Int,
            val module: Module,
            val depth: Int,
            val imageNodeBudget: ImageNodeBudget,
            val inCatalogCollectionTemplate: Boolean = false,
        ) : TransformFrame

        data class EnterScopedChild(
            val node: LayoutSchemaModel,
            val responseContextKey: String?,
            val itemIndex: Int,
            val module: Module,
            val depth: Int,
            val inCatalogCollectionTemplate: Boolean,
            val whenBudgetScope: SiblingWhenBudgetScope,
        ) : TransformFrame

        data class FinishScopedChild(val pendingChild: SiblingWhenBudgetScope.PendingChild) : TransformFrame

        data class CommitChildBudget(val parentBudget: ImageNodeBudget, val childBudget: ImageNodeBudget) :
            TransformFrame

        data class BuildContainer(
            val node: LayoutSchemaModel,
            val itemIndex: Int,
            val childCount: Int,
            val imageNodeBudget: ImageNodeBudget,
            val allowDisplayWindow: Boolean = false,
        ) : TransformFrame

        data class BuildWhen(
            val node: LayoutSchemaModel.When,
            val responseContextKey: String?,
            val itemIndex: Int,
            val childCount: Int,
        ) : TransformFrame

        data class BeforeCollectionItem(val scope: CollectionScope) : TransformFrame

        data class AfterCollectionItem(val scope: CollectionScope, val itemBudget: ImageNodeBudget) : TransformFrame

        data class BuildCollection(
            val node: LayoutSchemaModel,
            val cacheKey: CatalogCollectionCacheKey,
            val scope: CollectionScope,
            val scopeDropdowns: Boolean,
            val itemCount: Int,
        ) : TransformFrame
    }

    private data class DiscoveryFrame(
        val node: LayoutSchemaModel,
        val depth: Int,
        val inCatalogCollectionTemplate: Boolean,
    )

    companion object {
        private const val MAX_STACKED_CATALOG_COMPOSITION_INSTANCES = 5_000
        private const val MAX_LAYOUT_NESTING_DEPTH = 256
        private const val MAX_DISPLAY_WINDOWS_PER_PLUGIN = 1
        private const val KEY_ID = "id"
        const val KEY_TOKEN = "token"
        private const val KEY_SHORT_LABEL = "shortLabel"
        private const val KEY_LONG_LABEL = "longLabel"
        private const val KEY_SHORT_SUCCESS_LABEL = "shortSuccessLabel"
        const val KEY_URL = "url"
        private const val KEY_IGNORE_BRANCH = "ignoreBranch"
        const val KEY_ACTION = "action"
        const val KEY_INSTANCE_GUID = "instanceGuid"
        const val KEY_SIGNAL_TYPE = "signalType"
        const val KEY_IS_POSITIVE = "isPositive"
        const val KEY_LIGHT = "light"
        const val KEY_DARK = "dark"
        const val KEY_ALT = "alt"
        const val KEY_TITLE = "title"

        private const val KEY_IMAGES = "images"
        private const val KEY_CATALOG_ITEM_ID = "catalogItemId"
        private const val KEY_CART_ITEM_ID = "cartItemId"
        private const val KEY_DESCRIPTION = "description"
        private const val KEY_PRICE = "price"
        private const val KEY_ORIGINAL_PRICE = "originalPrice"
        private const val KEY_ORIGINAL_PRICE_FORMATTED = "originalPriceFormatted"
        private const val KEY_CURRENCY = "currency"
        private const val KEY_MIN_ITEM_COUNT = "minItemCount"
        private const val KEY_MAX_ITEM_COUNT = "maxItemCount"
        private const val KEY_PRE_SELECTED_QUANTITY = "preSelectedQuantity"
        private const val KEY_PROVIDER_DATA = "providerData"
        private const val KEY_URL_BEHAVIOUR = "urlBehavior"
        private const val KEY_LINKED_PRODUCT_ID = "linkedProductId"
        private const val KEY_QUANTITY_MUST_BE_SYNCHRONIZED = "quantityMustBeSynchronized"
        private const val KEY_POSITIVE_RESPONSE_TEXT = "positiveResponseText"
        private const val KEY_NEGATIVE_RESPONSE_TEXT = "negativeResponseText"
        private const val KEY_PRICE_FORMATTED = "priceFormatted"
        const val KEY_INVENTORY_STATUS = "inventoryStatus"
    }
}
