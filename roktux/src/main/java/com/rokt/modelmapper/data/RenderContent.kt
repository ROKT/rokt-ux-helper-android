package com.rokt.modelmapper.data

import com.rokt.modelmapper.utils.CURRENT_POSITION_PLACEHOLDER
import com.rokt.modelmapper.utils.TOTAL_OFFERS_PLACEHOLDER
import com.rokt.modelmapper.utils.asRenderedText
import com.rokt.modelmapper.utils.toRichTextAnchorTag

internal const val DATA_CATALOG_RUNTIME_PREFIX = "DATA.catalogRuntime."

internal data class RenderSpan(val range: IntRange, val replacement: RenderReplacement = RenderReplacement.Template)

internal val catalogRuntimePlaceholderRegex = Regex("%\\^([a-zA-Z0-9 .|_$\\-]*)\\^%")
private val authoredRenderPattern = "$catalogWithDisplayStatePattern|${catalogRuntimePlaceholderRegex.pattern}"
private val authoredRenderRegex = Regex(authoredRenderPattern)

private fun renderableSpans(text: String, spans: List<RenderSpan>): List<RenderSpan> = buildList {
    for (span in spans) {
        if (span.replacement != RenderReplacement.Template) {
            add(span)
            continue
        }
        val start = span.range.first
        val authored = text.substring(span.range)
        val hasPosition = authored.contains(CURRENT_POSITION_PLACEHOLDER)
        val hasTotal = authored.contains(TOTAL_OFFERS_PLACEHOLDER)
        val hasState = hasPosition || hasTotal
        val hasStateDefault = hasState && authored.contains(DATA_CATALOG_RUNTIME_PREFIX)
        val pattern = if (hasStateDefault) authoredRenderRegex else catalogRuntimePlaceholderRegex
        for (match in pattern.findAll(authored)) {
            val token = match.value
            val isPosition = token == CURRENT_POSITION_PLACEHOLDER || token == TOTAL_OFFERS_PLACEHOLDER
            if (isPosition || token.contains(DATA_CATALOG_RUNTIME_PREFIX)) {
                add(RenderSpan((start + match.range.first)..(start + match.range.last)))
            }
        }
    }
}

internal class RenderContent(private val text: String, spans: List<RenderSpan>) {
    private val spans = renderableSpans(text, spans)

    override fun equals(other: Any?): Boolean = other is RenderContent && text == other.text && spans == other.spans

    override fun hashCode(): Int = 31 * text.hashCode() + spans.hashCode()

    fun copyTo(newText: String): RenderContent {
        if (text == newText) return this
        if (spans.isEmpty()) return RenderContent(newText, emptyList())

        // Partial delimiter overlap is harmless; two complete placements are ambiguous.
        val prefixLength = text.commonPrefixWith(newText).length
        val suffixStart = text.length - text.commonSuffixWith(newText).length
        val shift = newText.length - text.length
        val newSuffixStart = suffixStart + shift
        val retained: List<RenderSpan> = buildList {
            for (span in spans) {
                val inPrefix = span.range.last < prefixLength
                val inSuffix = span.range.first >= suffixStart
                if (inPrefix == inSuffix) continue
                if (inPrefix && span.range.first < newSuffixStart) {
                    add(span)
                } else if (inSuffix && span.range.last + shift >= prefixLength) {
                    val shiftedRange = (span.range.first + shift)..(span.range.last + shift)
                    val previousEnd = lastOrNull()?.range?.last
                    if (previousEnd != null && previousEnd >= shiftedRange.first) {
                        removeAt(lastIndex)
                    } else {
                        add(span.copy(range = shiftedRange))
                    }
                }
            }
        }
        return RenderContent(newText, retained)
    }

    fun hasCatalogRuntime(): Boolean = spans.any { span ->
        when (span.replacement) {
            is RenderReplacement.CatalogDefault -> true

            RenderReplacement.Template -> {
                val index = text.indexOf(DATA_CATALOG_RUNTIME_PREFIX, span.range.first)
                index >= 0 && index + DATA_CATALOG_RUNTIME_PREFIX.length - 1 <= span.range.last
            }

            RenderReplacement.Text, is RenderReplacement.Anchor -> false
        }
    }

    fun render(richText: Boolean, catalogValue: (String) -> String?, resolve: (String) -> String): String =
        checkNotNull(renderOrNull(richText, catalogValue, resolve, requireCatalogValues = false))

    private fun renderOrNull(
        richText: Boolean,
        catalogValue: (String) -> String?,
        resolve: (String) -> String,
        requireCatalogValues: Boolean,
    ): String? {
        if (spans.isEmpty()) return text
        return buildString(text.length) {
            var start = 0
            for ((range, replacement) in spans) {
                append(text, start, range.first)
                when (replacement) {
                    RenderReplacement.Template -> append(resolve(text.substring(range)))

                    RenderReplacement.Text -> {
                        append(text.substring(range).asRenderedText(richText))
                    }

                    is RenderReplacement.Anchor -> if (richText) {
                        append(replacement.link.toRichTextAnchorTag())
                    } else {
                        append(text, range.first, range.last + 1)
                    }

                    is RenderReplacement.CatalogDefault -> {
                        val runtime = replacement.keys.firstNotNullOfOrNull(catalogValue)
                        if (runtime != null) {
                            append(runtime.asRenderedText(richText))
                        } else {
                            var hasBlankFallback = false
                            val fallback = replacement.fallbacks.asReversed().firstNotNullOfOrNull {
                                val rendered = it.renderOrNull(
                                    richText,
                                    catalogValue,
                                    resolve,
                                    requireCatalogValues = true,
                                )
                                val trimmed = rendered?.trim()
                                if (trimmed == "") {
                                    hasBlankFallback = true
                                }
                                trimmed?.takeIf(String::isNotEmpty)
                            }
                            if (fallback != null) {
                                append(fallback)
                            } else if (!hasBlankFallback) {
                                if (requireCatalogValues) return null
                                append(replacement.unresolvedText.asRenderedText(richText))
                            }
                        }
                    }
                }
                start = range.last + 1
            }
            append(text, start, text.length)
        }
    }
}
