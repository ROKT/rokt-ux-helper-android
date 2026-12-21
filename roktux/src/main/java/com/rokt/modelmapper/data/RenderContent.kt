package com.rokt.modelmapper.data

import com.rokt.modelmapper.utils.CURRENT_POSITION_PLACEHOLDER
import com.rokt.modelmapper.utils.MAX_RENDERED_TEXT_LENGTH
import com.rokt.modelmapper.utils.TOTAL_OFFERS_PLACEHOLDER
import com.rokt.modelmapper.utils.asRenderedText
import com.rokt.modelmapper.utils.toRichTextAnchorTag
import com.rokt.modelmapper.utils.trimIncompleteTrailingHtmlTag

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
        var truncated = false
        val rendered = buildString(minOf(text.length, MAX_RENDERED_TEXT_LENGTH)) {
            fun appendCapped(value: CharSequence, start: Int = 0, end: Int = value.length): Boolean {
                val count = end - start
                if (count <= 0) return true
                val remaining = MAX_RENDERED_TEXT_LENGTH - length
                if (remaining <= 0) {
                    truncated = true
                    return false
                }
                if (count <= remaining) {
                    append(value, start, end)
                    return true
                }
                val cut = start + remaining
                val safeCut = if (cut > start && value[cut - 1].isHighSurrogate()) cut - 1 else cut
                append(value, start, safeCut)
                truncated = true
                return false
            }

            var start = 0
            for ((range, replacement) in spans) {
                if (!appendCapped(text, start, range.first)) {
                    start = text.length
                    break
                }
                val fits = when (replacement) {
                    RenderReplacement.Template -> appendCapped(resolve(text.substring(range)))

                    RenderReplacement.Text -> {
                        appendCapped(text.substring(range).asRenderedText(richText))
                    }

                    is RenderReplacement.Anchor -> if (richText) {
                        appendCapped(replacement.link.toRichTextAnchorTag())
                    } else {
                        appendCapped(text, range.first, range.last + 1)
                    }

                    is RenderReplacement.CatalogDefault -> {
                        val runtime = replacement.keys.firstNotNullOfOrNull(catalogValue)
                        if (runtime != null) {
                            appendCapped(runtime.asRenderedText(richText))
                        } else {
                            var hasBlankFallback = false
                            val fallback = replacement.fallbacks.asReversed().firstNotNullOfOrNull {
                                val fallbackRendered = it.renderOrNull(
                                    richText,
                                    catalogValue,
                                    resolve,
                                    requireCatalogValues = true,
                                )
                                val trimmed = fallbackRendered?.trim()
                                if (trimmed == "") {
                                    hasBlankFallback = true
                                }
                                trimmed?.takeIf(String::isNotEmpty)
                            }
                            if (fallback != null) {
                                appendCapped(fallback)
                            } else if (!hasBlankFallback) {
                                if (requireCatalogValues) return null
                                appendCapped(replacement.unresolvedText.asRenderedText(richText))
                            } else {
                                true
                            }
                        }
                    }
                }
                start = range.last + 1
                if (!fits) {
                    start = text.length
                    break
                }
            }
            if (start < text.length) {
                appendCapped(text, start, text.length)
            }
        }
        return if (truncated && richText) trimIncompleteTrailingHtmlTag(rendered) else rendered
    }
}
