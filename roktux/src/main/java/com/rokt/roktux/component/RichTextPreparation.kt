package com.rokt.roktux.component

import android.text.Spanned
import com.rokt.modelmapper.data.BindData
import com.rokt.modelmapper.uimodel.ButtonUiModel
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.roktux.utils.getRichTextValue
import com.rokt.roktux.utils.replaceStates
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.toImmutableMap

internal const val MAX_ADJACENT_RICH_TEXT_NODES = 128

// Prepare the initial layout and offer together so their disclosures are available on the first frame.
// Use the same binding as rendering; a later resolved value can only reuse an exact HTML match.
internal fun prepareInitialRichText(
    layout: LayoutSchemaUiModel,
    offer: LayoutSchemaUiModel?,
    offerState: OfferUiState,
    parseHtml: (String) -> Spanned = ::parseRichTextHtml,
    nextOffer: LayoutSchemaUiModel? = null,
): ImmutableMap<String, ParsedRichText> {
    val prepared = mutableMapOf<String, ParsedRichText>()
    val activeCatalogIndex = offerState.activeCatalogItemIndexForCurrentOffer()
    val nextCatalogIndex = activeCatalogIndex + 1
    val adjacent = ArrayDeque<LayoutSchemaUiModel>()
    val pending = ArrayDeque<LayoutSchemaUiModel>()
    pending.addLast(layout)
    offer?.let(pending::addLast)
    prepareRichText(pending, offerState, prepared, parseHtml) { node ->
        val visible = node.visibleChildren(activeCatalogIndex)
        val next = node.childrenByCatalogItem[nextCatalogIndex]
        if (next != null && next !== visible) {
            next.take(MAX_ADJACENT_RICH_TEXT_NODES - adjacent.size).forEach { it?.let(adjacent::addLast) }
        }
        visible
    }
    // Current disclosures take priority over optional work within the shared retention budget.
    val remainingNodes = prepareRichText(adjacent, offerState, prepared, parseHtml, warmOnly = true) { node ->
        node.visibleChildren(nextCatalogIndex)
    }
    if (nextOffer != null && remainingNodes > 0 && prepared.size < MAX_CACHED_RICH_TEXT_ENTRIES) {
        val nextOfferState = offerState.copy(currentOfferIndex = offerState.currentOfferIndex + 1)
        pending.addLast(layout)
        pending.addLast(nextOffer)
        prepareRichText(
            pending,
            nextOfferState,
            prepared,
            parseHtml,
            warmOnly = true,
            nodeBudget = remainingNodes,
        ) { node ->
            node.visibleChildren(nextOfferState.activeCatalogItemIndexForCurrentOffer())
        }
    }
    return prepared.toImmutableMap()
}

private fun prepareRichText(
    pending: ArrayDeque<LayoutSchemaUiModel>,
    offerState: OfferUiState,
    prepared: MutableMap<String, ParsedRichText>,
    parseHtml: (String) -> Spanned,
    warmOnly: Boolean = false,
    nodeBudget: Int = MAX_ADJACENT_RICH_TEXT_NODES,
    catalogChildren: (LayoutSchemaUiModel.CatalogCombinedCollectionUiModel) -> List<LayoutSchemaUiModel?>,
): Int {
    var remainingNodes = nodeBudget
    while (pending.isNotEmpty() && prepared.size < MAX_CACHED_RICH_TEXT_ENTRIES) {
        if (warmOnly) {
            if (remainingNodes == 0) break
            remainingNodes--
        }
        val children = when (val node = pending.removeLast()) {
            is LayoutSchemaUiModel.RichTextUiModel -> {
                val html = if (warmOnly) {
                    node.value.warmableHtml(offerState)
                } else {
                    // Short plain labels render cheaply; oversized values stay out of the retention budget.
                    node.value.getRichTextValue(offerState, offerState.viewableItems)?.takeIf {
                        it.length <= MAX_CACHED_RICH_TEXT_LENGTH && !it.isLiteralRichText()
                    }
                }
                if (!html.isNullOrEmpty()) {
                    prepared.getOrPut(html) { ParsedRichText(parseHtml(html)) }
                }
                null
            }

            is LayoutSchemaUiModel.RowUiModel -> node.children

            is LayoutSchemaUiModel.ColumnUiModel -> node.children

            is LayoutSchemaUiModel.BoxUiModel -> node.children

            is LayoutSchemaUiModel.WhenUiModel -> node.children

            is LayoutSchemaUiModel.CatalogStackedCollectionUiModel -> node.children

            is LayoutSchemaUiModel.CatalogCombinedCollectionUiModel -> catalogChildren(node)

            is ButtonUiModel -> node.children

            is LayoutSchemaUiModel.OverlayUiModel -> {
                pending.addLast(node.child)
                null
            }

            is LayoutSchemaUiModel.BottomSheetUiModel -> {
                pending.addLast(node.child)
                null
            }

            else -> null
        }
        val pendingChildren = if (warmOnly) {
            children?.take((remainingNodes - pending.size).coerceAtLeast(0))
        } else {
            children
        }
        pendingChildren?.forEach { it?.let(pending::addLast) }
    }
    return remainingNodes
}

private fun BindData.warmableHtml(offerState: OfferUiState): String? {
    val value = this as? BindData.Value ?: return null
    if (value.text.length > MAX_CACHED_RICH_TEXT_LENGTH || value.hasCatalogRuntime()) return null
    // Progress substitutions are bounded; do not expand catalog values speculatively.
    val html = value.render(richText = true) { template ->
        template.replaceStates(offerState.currentOfferIndex, offerState.lastOfferIndex, offerState.viewableItems)
    }
    return html.takeIf {
        it.length <= MAX_CACHED_RICH_TEXT_LENGTH && !it.isLiteralRichText()
    }
}
