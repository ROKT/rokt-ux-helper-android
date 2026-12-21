package com.rokt.modelmapper.data

import com.rokt.modelmapper.hmap.TypedKey
import com.rokt.modelmapper.hmap.get
import com.rokt.modelmapper.uimodel.Address
import com.rokt.modelmapper.uimodel.CatalogItemModel
import com.rokt.modelmapper.uimodel.CreativeIcon
import com.rokt.modelmapper.uimodel.CreativeLink
import com.rokt.modelmapper.uimodel.Module
import com.rokt.modelmapper.uimodel.OfferImageModel
import com.rokt.modelmapper.uimodel.OfferModel
import com.rokt.modelmapper.uimodel.ResponseOptionModel
import com.rokt.modelmapper.uimodel.TransactionData
import com.rokt.modelmapper.utils.CURRENT_POSITION_PLACEHOLDER
import com.rokt.modelmapper.utils.TOTAL_OFFERS_PLACEHOLDER
import com.rokt.modelmapper.utils.transformToAnchorTag
import java.util.TreeMap

interface DataBinding {
    fun bindValue(value: String, contextKey: String? = null, offerModel: OfferModel?, itemIndex: Int = 0): BindData
}

class DataBindingImpl : DataBinding {
    override fun bindValue(value: String, contextKey: String?, offerModel: OfferModel?, itemIndex: Int): BindData =
        PlaceholderReplacer(value, contextKey, offerModel, itemIndex).bindData()
}

internal inline fun <reified T : Any> bindModel(
    inputKey: String = "",
    offerModel: OfferModel?,
    module: Module = Module.StandardMarketing,
    itemIndex: Int = 0,
): T? = when (T::class) {
    ResponseOptionModel::class -> {
        offerModel?.creative?.responseOptions?.get(inputKey) as? T
    }

    OfferImageModel::class ->
        inputKey.split('|').firstNotNullOfOrNull { subKey ->
            val trimmedKey = subKey.trim()
            if (module == Module.AddToCart) {
                offerModel?.catalogItems?.getOrNull(itemIndex)
                    ?.imageWrapper?.properties?.get<OfferImageModel>(TypedKey<OfferImageModel>(trimmedKey))
            } else {
                offerModel?.creative?.images?.get(trimmedKey)
            }
        } as? T

    CreativeIcon::class -> {
        offerModel?.creative?.icons?.get(inputKey) as? T
    }

    CatalogItemModel::class -> {
        offerModel?.catalogItems?.getOrNull(itemIndex) as? T
    }

    else -> null
}

internal const val MAX_PLACEHOLDER_EXPANSIONS = 64
internal const val MAX_BOUND_TEXT_LENGTH = 131_072
internal const val MAX_EXPANSION_BUDGET_CHARS = 262_144

private class PlaceholderBudgetExceededException : IllegalStateException("Placeholder expansion budget exceeded")

private class PlaceholderReplacer(
    private val value: String,
    private val contextKey: String?,
    private val offer: OfferModel? = null,
    private val itemIndex: Int,
) {
    private var placeholderExpansions = 0
    private var expandedChars = 0

    private fun consumeExpansion() {
        if (placeholderExpansions >= MAX_PLACEHOLDER_EXPANSIONS) {
            throw PlaceholderBudgetExceededException()
        }
        placeholderExpansions++
    }

    private fun consumeExpandedChars(count: Int) {
        if (count < 0 || count > MAX_EXPANSION_BUDGET_CHARS - expandedChars) {
            throw PlaceholderBudgetExceededException()
        }
        expandedChars += count
    }

    private fun appendBounded(
        builder: StringBuilder,
        text: CharSequence,
        start: Int = 0,
        end: Int = text.length,
        maxLength: Int = MAX_BOUND_TEXT_LENGTH,
    ) {
        val count = end - start
        if (count <= 0) return
        if (count > maxLength - builder.length) {
            throw PlaceholderBudgetExceededException()
        }
        consumeExpandedChars(count)
        builder.append(text, start, end)
    }
    fun bindData(): BindData = try {
        if (isStateTemplate.matches(value)) {
            getStateData()
        } else {
            bindTemplate(value, templatePattern, ::bindMatch)
        }
    } catch (e: Exception) {
        BindData.Undefined
    }

    private fun getStateData(): BindData {
        var bindData: BindData = BindData.Undefined
        isStateTemplate.matchEntire(value)?.let { matchResult ->
            val keys = removeIdentifiersAndSplit(matchResult.value)
            for (key in keys) {
                if (startsWithNamespace.containsMatchIn(key)) {
                    when (removePrefix(TemplateDataPrefix.STATE, key)) {
                        in INDICATOR_POSITION -> {
                            bindData = BindData.State(BindState.OFFER_POSITION)
                            break
                        }

                        in TOTAL_OFFERS -> {
                            bindData = BindData.Value.fromBoundText(
                                TOTAL_OFFERS_PLACEHOLDER,
                                listOf(RenderSpan(TOTAL_OFFERS_PLACEHOLDER.indices)),
                            )
                            break
                        }
                    }
                }
            }
        }
        return bindData
    }

    private fun bindTemplate(source: String, pattern: Regex, bind: (MatchResult) -> Replacement): BindData.Value {
        val matches = pattern.findAll(source).iterator()
        if (!matches.hasNext()) {
            val spans = if (source.isEmpty()) emptyList() else listOf(RenderSpan(source.indices))
            return BindData.Value.fromBoundText(source, spans)
        }

        val text = StringBuilder(minOf(source.length, MAX_BOUND_TEXT_LENGTH))
        val spans = mutableListOf<RenderSpan>()
        var templateStart = 0

        fun finishTemplateRange() {
            if (templateStart < text.length) {
                spans.add(RenderSpan(templateStart until text.length))
            }
        }

        var start = 0
        while (matches.hasNext()) {
            val match = matches.next()
            consumeExpansion()
            appendBounded(text, source, start, match.range.first)
            val replacement = bind(match)
            if (replacement.renderer == RenderReplacement.Template) {
                appendBounded(text, replacement.text)
            } else {
                // Even an empty substitution separates the authored text on either side.
                finishTemplateRange()
                val replacementStart = text.length
                appendBounded(text, replacement.text)
                if (replacementStart < text.length) {
                    replacement.renderer?.let {
                        spans.add(RenderSpan(replacementStart until text.length, it))
                    }
                }
                templateStart = text.length
            }
            start = match.range.last + 1
        }
        appendBounded(text, source, start, source.length)
        finishTemplateRange()
        return BindData.Value.fromBoundText(text.toString(), spans)
    }

    private data class Replacement(val text: String, val renderer: RenderReplacement? = null)

    private fun bindMatch(match: MatchResult): Replacement {
        val options = match.groups[1]?.value ?: return reduce(match.value)
        val first = options.substringBefore('|').trimEnd()
        // Only a lookup immediately after the opening delimiter used to bind before catalog resolution.
        if (!options.contains("%^") && bareAuthoredKeyRegex.matches(first) && !catalogRuntimeKeyRegex.matches(first)) {
            for (option in options.split('|')) {
                if (catalogRuntimeKeyRegex.matches(option.trim())) break
                reduceOrNull("%^$option^%")?.let { return it }
            }
        }
        return bindCatalogOptions(options)
    }

    private fun bindCatalogOptions(options: String): Replacement {
        // Account for unresolvedText ("%^$options^%") before expanding any options.
        consumeExpandedChars(options.length + 4)
        val optionList = splitCatalogOptions(options)
        if (optionList.size > MAX_PLACEHOLDER_EXPANSIONS) {
            throw PlaceholderBudgetExceededException()
        }
        val keys = mutableListOf<String>()
        val fallbacks = mutableListOf<RenderContent>()
        val rawText = StringBuilder(minOf(options.length + 4, MAX_BOUND_TEXT_LENGTH))
        appendBounded(rawText, "%^")
        optionList.forEachIndexed { index, option ->
            if (index > 0) {
                appendBounded(rawText, "|")
            }
            val key = option.trim()
            if (catalogRuntimeKeyRegex.matches(key)) {
                val resolvedKey = resolveCatalogRuntimeKey(key)
                if (resolvedKey != null) keys.add(resolvedKey)
                appendBounded(rawText, option)
            } else {
                val (text, fallback) = bindCatalogFallback(option)
                if (fallback != null) fallbacks.add(fallback)
                appendBounded(rawText, text)
            }
        }
        appendBounded(rawText, "^%")
        return Replacement(rawText.toString(), RenderReplacement.CatalogDefault(keys, fallbacks, "%^$options^%"))
    }

    private fun resolveCatalogRuntimeKey(key: String): String? {
        if (!key.contains("%^")) return key.removePrefix(DATA_CATALOG_RUNTIME_PREFIX)
        var valid = true
        val resolved = bindTemplate(key, nestedTemplateRegex) { match ->
            val replacement = reduceOrNull(match.value)
            if (replacement == null) {
                valid = false
                Replacement(match.value)
            } else {
                val isAuthoredDisplayState = replacement.renderer is RenderReplacement.Template &&
                    displayStateRegex.matches(replacement.text)
                if (!isAuthoredDisplayState && !catalogKeySegmentRegex.matches(replacement.text)) {
                    valid = false
                }
                replacement
            }
        }.text
        if (!valid) return null
        return resolved.trim().removePrefix(DATA_CATALOG_RUNTIME_PREFIX).takeIf { it.isNotEmpty() }
    }

    private fun bindCatalogFallback(option: String): Pair<String, RenderContent?> {
        val key = option.trim()
        val isBareLookup = bareAuthoredKeyRegex.matches(key) && isSupportedLookup(key)
        val source = if (isBareLookup) "%^$key^%" else option
        var resolved = true
        val expandedBefore = expandedChars
        val fallback = bindTemplate(source, nestedTemplateRegex) {
            val replacement = reduceOrNull(it.value, nestedCatalogOption = true)
            if (replacement == null) resolved = false
            replacement ?: Replacement(it.value)
        }
        if (resolved && expandedChars == expandedBefore) {
            // Literal fallback with no nested matches still retains its text in RenderContent.
            consumeExpandedChars(fallback.text.length)
        }
        val text = if (isBareLookup) option else fallback.text
        return text to fallback.renderContent.takeIf { resolved }
    }

    private fun isSupportedLookup(key: String): Boolean = if (isDataTemplate.containsMatchIn(key)) {
        when (getNamespace(removePrefix(TemplateDataPrefix.DATA, key))) {
            CREATIVE_COPY_NAMESPACE, CREATIVE_RESPONSE_NAMESPACE, CREATIVE_IMAGE_NAMESPACE,
            CREATIVE_LINKS_NAMESPACE, CATALOG_ITEM_NAMESPACE, TRANSACTION_DATA_NAMESPACE,
            -> true

            else -> false
        }
    } else {
        val state = removePrefix(TemplateDataPrefix.STATE, key)
        state in INDICATOR_POSITION || state in TOTAL_OFFERS
    }

    // Pipes inside a nested authored slot belong to that slot, not to the outer catalog options.
    private fun splitCatalogOptions(source: String): List<String> = buildList {
        var optionStart = 0
        var scanStart = 0

        fun splitThrough(end: Int) {
            for (index in scanStart until end) {
                if (source[index] == '|') {
                    add(source.substring(optionStart, index))
                    optionStart = index + 1
                }
            }
        }

        for (nested in nestedTemplateRegex.findAll(source)) {
            splitThrough(nested.range.first)
            scanStart = nested.range.last + 1
        }
        splitThrough(source.length)
        add(source.substring(optionStart))
    }

    private fun reduce(rawToken: String): Replacement =
        reduceOrNull(rawToken) ?: throw IllegalArgumentException("Unable to parse $value")

    private fun reduceOrNull(rawToken: String, nestedCatalogOption: Boolean = false): Replacement? {
        if (rawToken == CURRENT_POSITION_PLACEHOLDER || rawToken == TOTAL_OFFERS_PLACEHOLDER) {
            return templateReplacement(rawToken)
        }
        for (key in removeIdentifiersAndSplit(rawToken)) {
            if (!startsWithNamespace.containsMatchIn(key)) return Replacement(key)
            if (!isDataTemplate.containsMatchIn(key)) {
                when (removePrefix(TemplateDataPrefix.STATE, key)) {
                    in INDICATOR_POSITION -> return templateReplacement(CURRENT_POSITION_PLACEHOLDER)
                    in TOTAL_OFFERS -> return templateReplacement(TOTAL_OFFERS_PLACEHOLDER)
                }
                continue
            }

            val namespace = getNamespace(removePrefix(TemplateDataPrefix.DATA, key))
            if (namespace == CATALOG_RUNTIME_NAMESPACE) {
                if (!nestedCatalogOption) return templateReplacement(rawToken)
                if (catalogRuntimeKeyRegex.matches(key)) {
                    return bindCatalogOptions(rawToken.substring(2, rawToken.length - 2))
                }
                continue
            }
            if (namespace == CREATIVE_LINKS_NAMESPACE) {
                getLinkData(key)?.let {
                    return Replacement(it.transformToAnchorTag(), RenderReplacement.Anchor(it))
                }
                continue
            }
            // Data values are opaque, including values that look like a template token.
            val literal = resolveLiteral(namespace, key)
            if (literal != null) {
                return Replacement(literal, if (nestedCatalogOption) RenderReplacement.Text else null)
            }
        }
        return null
    }

    private fun templateReplacement(text: String): Replacement = Replacement(text, RenderReplacement.Template)

    private fun resolveLiteral(namespace: String, key: String): String? = when (namespace) {
        CREATIVE_COPY_NAMESPACE -> getCreativeCopy(key)
        CREATIVE_RESPONSE_NAMESPACE -> getResponseOptionData(key)
        CREATIVE_IMAGE_NAMESPACE -> getCreativeImageField(key)
        CATALOG_ITEM_NAMESPACE -> getCatalogItemCopy(key, itemIndex)
        TRANSACTION_DATA_NAMESPACE -> getTransactionData(key)
        else -> null
    }

    private fun getCreativeImageField(key: String): String? {
        val path = getSanitisedDataKey(key)
        val image = offer?.creative?.images?.get(path.substringBeforeLast('.'))
        return image?.properties?.get<String>(TypedKey<String>(path.substringAfterLast('.')))
    }

    private fun removeIdentifiersAndSplit(matchResult: String): List<String> =
        matchResult.substring(2, matchResult.length - 2).split('|').map { it.trim() }

    private fun removePrefix(prefix: TemplateDataPrefix, key: String): String = key.removePrefix("${prefix.value}.")

    private fun getNamespace(key: String): String = key.substringBefore('.')

    private fun getSanitisedDataKey(key: String): String =
        key.removePrefix("${TemplateDataPrefix.DATA}.").substringAfter('.')

    private fun getCreativeCopy(key: String): String? = offer?.creative?.copy?.get(getSanitisedDataKey(key))

    private fun getCatalogItemCopy(key: String, itemIndex: Int): String? {
        val catalogItem = offer?.catalogItems?.getOrNull(itemIndex) ?: return null
        val path = getSanitisedDataKey(key)
        if (path.startsWith(CATALOG_ITEM_IMAGES_PREFIX)) {
            return resolveCatalogItemImageField(catalogItem, path.removePrefix(CATALOG_ITEM_IMAGES_PREFIX))
        }
        if (path.startsWith(CATALOG_ITEM_COPY_PREFIX)) {
            return catalogItem.copy[path.removePrefix(CATALOG_ITEM_COPY_PREFIX)]
        }
        return catalogItem.properties.get<String>(TypedKey<String>(path))
    }

    private fun getTransactionData(key: String): String? {
        val transactionData = offer?.transactionData ?: return null
        val segments = getSanitisedDataKey(key).split('.')
        return when (segments.firstOrNull()) {
            "shippingAddress" -> resolveAddressField(transactionData.shippingAddress, segments.drop(1))
            "billingAddress" -> resolveAddressField(transactionData.billingAddress, segments.drop(1))
            "confirmationRef" -> transactionData.confirmationRef
            "paymentType" -> transactionData.paymentType
            "partnerPaymentReference" -> transactionData.partnerPaymentReference
            else -> null
        }
    }

    private fun resolveAddressField(address: Address?, rest: List<String>): String? {
        if (address == null || rest.isEmpty()) return null
        return when (rest.first()) {
            "name" -> address.name
            "address1" -> address.address1
            "address2" -> address.address2
            "city" -> address.city
            "state" -> address.state
            "stateCode" -> address.stateCode
            "country" -> address.country
            "countryCode" -> address.countryCode
            "zip" -> address.zip
            else -> null
        }
    }

    /**
     * Resolves `images.<slot>.<leaf>` against [CatalogItemModel.imageWrapper], mirroring nested
     * struct navigation for placeholders such as `%^DATA.catalogItem.images.catalogItemImage2.light^%`.
     * When the path stops at the image slot (no leaf), returns `""` so downstream logic treats
     * the value as present-but-empty (parity with iOS catalog extractor).
     */
    private fun resolveCatalogItemImageField(catalogItem: CatalogItemModel, pathAfterImages: String): String? {
        if (pathAfterImages.isBlank()) return null
        val segments = pathAfterImages.split('.')
        val slotKey = segments.firstOrNull() ?: return null
        val imageModel = catalogItem.imageWrapper.properties.get<OfferImageModel>(TypedKey<OfferImageModel>(slotKey))
            ?: return null
        if (segments.size == 1) {
            return ""
        }
        val leafKey = segments.drop(1).joinToString(".")
        return imageModel.properties.get<String>(TypedKey<String>(leafKey))
    }

    private fun getResponseOptionData(key: String): String? {
        offer?.creative?.responseOptions?.get(contextKey.orEmpty())?.let {
            val sanitizedKey = getSanitisedDataKey(key)
            return it.properties[TypedKey<String>(sanitizedKey)]
        }
        return null
    }

    private fun getLinkData(key: String): CreativeLink? = offer?.creative?.links?.get(getSanitisedDataKey(key))
}

internal fun getOfferImages(inputKey: String = "", offerModel: OfferModel?): Map<Int, OfferImageModel> {
    val prefixes = inputKey.split('|').map { it.trim() }.filter(String::isNotEmpty)
    val images = offerModel?.creative?.images ?: return emptyMap()

    val numberedImages = images.mapNotNull { (imageKey, imageValue) ->
        val matchingPrefix = prefixes.find { prefix -> imageKey.startsWith(prefix) }
        if (matchingPrefix != null && imageKey.length > matchingPrefix.length) {
            val suffix = imageKey.substring(matchingPrefix.length + 1)
            suffix.toIntOrNull()?.let { imageNumber ->
                imageNumber to imageValue
            }
        } else {
            null
        }
    }.toMap(TreeMap())
    if (numberedImages.isNotEmpty()) return numberedImages

    // A creative with a single image may carry it only under the exact key, without a number.
    return prefixes.firstNotNullOfOrNull { images[it] }?.let { mapOf(1 to it) } ?: emptyMap()
}

internal fun getCatalogItemImages(offerModel: OfferModel?, itemIndex: Int, module: Module): Map<Int, OfferImageModel> {
    val catalogItemIndex = if (module == Module.AddToCart) itemIndex else 0
    val images = offerModel?.catalogItems?.getOrNull(catalogItemIndex)?.imageWrapper?.properties?.map
        ?: return emptyMap()

    return images.entries
        .mapNotNull { (key, value) ->
            (value as? OfferImageModel)?.let { image ->
                Triple(key.key.trailingNumber() ?: Int.MAX_VALUE, key.key, image)
            }
        }
        .sortedWith(
            compareBy<Triple<Int, String, OfferImageModel>> { it.first }
                .thenBy { it.second },
        )
        .mapIndexed { index, (_, _, image) -> index to image }
        .toMap()
}

private fun String.trailingNumber(): Int? {
    var index = length
    while (index > 0 && this[index - 1] in '0'..'9') {
        index--
    }
    return if (index < length) substring(index).toIntOrNull() else null
}

private val startsWithNamespace = Regex("^(${TemplateDataPrefix.DATA}|${TemplateDataPrefix.STATE})")
private val isDataTemplate = Regex("^${TemplateDataPrefix.DATA}")

// The key portion uses a single character class loop (rather than two adjacent, overlapping
// `[a-zA-Z0-9]+[a-zA-Z0-9.]*` loops) so an unterminated token can't force the regex engine to
// backtrack through every possible split between two quantifiers that accept overlapping
// character sets, which made matching take quadratic time on long, unterminated input.
// The fallback stops at the next caret, so each token's scan ends at its own terminator or the next token.
// Its class excludes the same line terminators that `.` excludes on Android, so keep that list as is.
private val isStateTemplate = Regex(
    "%\\^(${TemplateDataPrefix.STATE})\\.[a-zA-Z0-9][a-zA-Z0-9.]*" +
        "(?:\\|[^\\^\\r\\n\\u000B\\u000C\\u0085\\u2028\\u2029]*)?\\^%",
)
private val authoredKeyPattern = "(?:${TemplateDataPrefix.DATA}|${TemplateDataPrefix.STATE})\\.[a-zA-Z0-9][a-zA-Z0-9.]*"
private val bareAuthoredKeyRegex = Regex(authoredKeyPattern)
private val authoredSlotPattern =
    "%\\^$authoredKeyPattern(?:\\s*\\|[^\\^\\r\\n\\u000B\\u000C\\u0085\\u2028\\u2029]*)?\\^%"
private val displayStatePattern =
    "(?:${Regex.escape(CURRENT_POSITION_PLACEHOLDER)}|${Regex.escape(TOTAL_OFFERS_PLACEHOLDER)})"
private val nestedCatalogKeyToken = "(?:$displayStatePattern|$authoredSlotPattern)"
private val catalogRuntimeKeyPrefix = Regex.escape(DATA_CATALOG_RUNTIME_PREFIX) +
    "(?:[a-zA-Z0-9._$\\-]|$nestedCatalogKeyToken)"
private val catalogRuntimeKeyPattern = "$catalogRuntimeKeyPrefix(?:[a-zA-Z0-9 ._$\\-]++|$nestedCatalogKeyToken)*+"
private val catalogRuntimeKeyRegex = Regex(catalogRuntimeKeyPattern)
private val displayStateRegex = Regex(displayStatePattern)
private val catalogKeySegmentRegex = Regex("[a-zA-Z0-9 ._$\\-]*")
private val simpleTemplatePattern = buildString {
    append("%\\^(?:$catalogRuntimeKeyPattern|$authoredKeyPattern)")
    append("(?:\\s*\\|[^\\^\\r\\n\\u000B\\u000C\\u0085\\u2028\\u2029]*)?\\^%")
}
private val nestedTemplatePattern = "(?:$simpleTemplatePattern|$displayStatePattern)"
private val nestedTemplateRegex = Regex(nestedTemplatePattern)
private const val CATALOG_OPTION_TEXT = "[a-zA-Z0-9 .|_$\\-]"
private const val CATALOG_OPTION_WITHOUT_PIPE = "[a-zA-Z0-9 ._$\\-]"

// The same option grammar handles flat and nested defaults. A catalog key must start an option.
private fun catalogOptionsPattern(nested: String): String = buildString {
    append("%\\^((?:(?! *+$catalogRuntimeKeyPrefix)(?:$CATALOG_OPTION_WITHOUT_PIPE++|$nested)*+\\|)*+")
    append(" *+$catalogRuntimeKeyPattern(?:\\|(?:$CATALOG_OPTION_TEXT++|$nested)*+)?+)\\^%")
}

internal val catalogWithDisplayStatePattern = catalogOptionsPattern(displayStatePattern)
private val templatePattern = Regex("${catalogOptionsPattern(nestedTemplatePattern)}|$simpleTemplatePattern")

private const val CATALOG_ITEM_IMAGES_PREFIX = "images."
private const val CATALOG_ITEM_COPY_PREFIX = "copy."
private const val CATALOG_RUNTIME_NAMESPACE = "catalogRuntime"

private val INDICATOR_POSITION = listOf("IndicatorPosition", "indicatorPosition")
private val TOTAL_OFFERS = listOf("TotalOffers", "totalOffers")
