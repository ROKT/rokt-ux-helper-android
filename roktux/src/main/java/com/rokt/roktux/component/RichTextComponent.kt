package com.rokt.roktux.component

import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.SpannedString
import android.text.style.BackgroundColorSpan
import android.text.style.BulletSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.SubscriptSpan
import android.text.style.SuperscriptSpan
import android.text.style.URLSpan
import android.text.style.UnderlineSpan
import android.util.LruCache
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.resolveDefaults
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.core.text.HtmlCompat
import androidx.core.text.getSpans
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.uimodel.TextUiTransform
import com.rokt.modelmapper.utils.MAX_TEXT_FONT_SIZE_SP
import com.rokt.modelmapper.utils.boundRenderedRichText
import com.rokt.modelmapper.utils.boundTextFontSize
import com.rokt.roktux.component.button.LocalIsButtonContent
import com.rokt.roktux.utils.getRichTextValue
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.OfferUiState
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln

internal const val MAX_CACHED_RICH_TEXT_ENTRIES = 32
internal const val MAX_CACHED_RICH_TEXT_LENGTH = 4096
internal const val MAX_RICH_TEXT_HTML_LENGTH = 16_384
internal const val MAX_RICH_TEXT_TAG_DEPTH = 32
internal const val MAX_RICH_TEXT_TAGS = 256
internal const val MAX_RICH_TEXT_LINK_TAGS = 32
internal const val MAX_RICH_TEXT_SPANS = 256

private val VOID_HTML_TAGS = setOf(
    "area",
    "base",
    "br",
    "col",
    "embed",
    "hr",
    "img",
    "input",
    "link",
    "meta",
    "param",
    "source",
    "track",
    "wbr",
)

private val ANDROID_HTML_BREAK_TAGS = setOf(
    "blockquote",
    "div",
    "h1",
    "h2",
    "h3",
    "h4",
    "h5",
    "h6",
    "li",
    "p",
    "ul",
)

private val BLOCK_SEPARATOR_HTML_TAGS = ANDROID_HTML_BREAK_TAGS + setOf(
    "dd",
    "dl",
    "dt",
    "ol",
    "pre",
    "table",
    "tbody",
    "tfoot",
    "thead",
    "tr",
)

private val BLOCK_CLOSING_P_TAGS = BLOCK_SEPARATOR_HTML_TAGS + setOf("hr", "td", "th")

internal val LocalRichTextParseCache = staticCompositionLocalOf<RichTextParseCache?> { null }

// Scoped to one rendered layout. Measurement and visible content can share parsed data, never callbacks.
internal class RichTextParseCache {
    private val entries = LruCache<String, ParsedRichText>(MAX_CACHED_RICH_TEXT_ENTRIES)

    fun getOrParse(html: String, parseHtml: (String) -> Spanned): ParsedRichText {
        // The cache limit is below MAX_RICH_TEXT_HTML_LENGTH; longer text up to the cap parses uncached.
        if (html.length > MAX_CACHED_RICH_TEXT_LENGTH) return ParsedRichText(parseHtml(html))
        return entries[html] ?: ParsedRichText(parseHtml(html)).also { entries.put(html, it) }
    }
}

internal class RichTextComponent(private val modifierFactory: ModifierFactory) :
    ComposableComponent<LayoutSchemaUiModel.RichTextUiModel> {

    @Composable
    override fun Render(
        model: LayoutSchemaUiModel.RichTextUiModel,
        modifier: Modifier,
        isPressed: Boolean,
        offerState: OfferUiState,
        isDarkModeEnabled: Boolean,
        breakpointIndex: Int,
        onEventSent: (LayoutContract.LayoutEvent) -> Unit,
    ) {
        val value = model.value.getRichTextValue(offerState, offerState.viewableItems)?.let(::boundRenderedRichText)
            ?: return
        val textStyleUiState = modifierFactory.createTextStyle(
            text = value,
            textStyles = model.textStyles,
            breakpointIndex = breakpointIndex,
            isPressed = isPressed,
            isDarkModeEnabled = isDarkModeEnabled,
            conditionalTransitionTextStyling = model.conditionalTransitionTextStyling,
            offerState = offerState,
            isRichText = true,
            onEventSent = onEventSent,
        )
        val linkStyleUiState = modifierFactory.createTextStyle(
            text = value,
            textStyles = model.linkStyles,
            breakpointIndex = breakpointIndex,
            isPressed = isPressed,
            isDarkModeEnabled = isDarkModeEnabled,
            baseStyles = model.textStyles,
            offerState = offerState,
            isRichText = true,
            onEventSent = onEventSent,
        )

        if (value.isNotEmpty()) {
            val content = rememberRichTextContent(
                html = textStyleUiState.value,
                fontSize = textStyleUiState.textStyle.fontSize,
                urlSpanStyle = SpanStyle(
                    color = linkStyleUiState.textStyle.color,
                    fontSize = linkStyleUiState.textStyle.fontSize,
                    fontFamily = linkStyleUiState.textStyle.fontFamily,
                    fontWeight = linkStyleUiState.textStyle.fontWeight,
                    baselineShift = linkStyleUiState.textStyle.baselineShift,
                    fontStyle = linkStyleUiState.textStyle.fontStyle,
                    letterSpacing = linkStyleUiState.textStyle.letterSpacing,
                    textDecoration = linkStyleUiState.textStyle.textDecoration,
                ),
                textTransform = textStyleUiState.textTransform,
                linkTextTransform = linkStyleUiState.textTransform,
                preparedContent = offerState.preparedRichText[textStyleUiState.value],
            ) { url ->
                onEventSent(LayoutContract.LayoutEvent.UrlSelected(url, model.openLinks))
            }
            val hasReadableContent = content.text.isNotBlank()
            // Keep linked paragraphs in reading order while letting button labels merge into their button.
            val hasLinks = content.hasLinkAnnotations(0, content.length)
            val mergeDescendants = hasLinks && !LocalIsButtonContent.current
            // Compose does not merge a self-merging child into an ancestor group, so reporting it could leave an empty stop.
            if (hasReadableContent && !mergeDescendants) ReportReadableContentToGroup()
            val maxSpanFontSizeSp = remember(content, hasLinks, linkStyleUiState.textStyle.fontSize) {
                val spanMax = content.spanStyles.maxOfOrNull { range ->
                    range.item.fontSize.takeIf { it.isSp }?.value ?: 0f
                } ?: 0f
                val linkFontSize = if (hasLinks) {
                    linkStyleUiState.textStyle.fontSize.takeIf { it.isSp }?.value ?: 0f
                } else {
                    0f
                }
                maxOf(spanMax, linkFontSize)
            }
            val baselineShiftDepth = remember(content, hasLinks, linkStyleUiState.textStyle.baselineShift) {
                val linkShift = if (hasLinks) {
                    linkStyleUiState.textStyle.baselineShift
                        ?.takeIf { it != BaselineShift.None }
                        ?.let { 1 }
                        ?: 0
                } else {
                    0
                }
                maxBaselineShiftDepth(content) + linkShift
            }
            Text(
                text = content,
                style = textStyleUiState.textStyle,
                modifier = modifierFactory
                    .createModifier(
                        modifierPropertiesList = model.ownModifiers,
                        conditionalTransitionModifier = model.conditionalTransitionModifiers,
                        breakpointIndex = breakpointIndex,
                        isPressed = isPressed,
                        isDarkModeEnabled = isDarkModeEnabled,
                        offerState = offerState,
                    )
                    .then(modifier)
                    .semantics(mergeDescendants = mergeDescendants) {}
                    .then(if (hasReadableContent) offerEntryFocusModifier() else Modifier)
                    .boundedIntrinsicSize(),
                maxLines = boundedTextMaxLines(
                    requestedLineLimit = textStyleUiState.lineLimit,
                    textStyle = textStyleUiState.textStyle,
                    maxSpanFontSizeSp = maxSpanFontSizeSp,
                    baselineShiftDepth = baselineShiftDepth,
                ),
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun rememberRichTextContent(
    html: String,
    fontSize: TextUnit,
    urlSpanStyle: SpanStyle,
    textTransform: TextUiTransform,
    linkTextTransform: TextUiTransform,
    parseHtml: (String) -> Spanned = ::parseRichTextHtml,
    preparedContent: ParsedRichText? = null,
    onClick: (url: String) -> Unit,
): AnnotatedString {
    val boundedHtml = boundRenderedRichText(html)
    val currentOnClick = rememberUpdatedState(onClick)
    val parseCache = LocalRichTextParseCache.current
    val parsed = remember(boundedHtml, parseHtml, preparedContent, parseCache) {
        preparedContent ?: parseCache?.getOrParse(boundedHtml, parseHtml) ?: ParsedRichText(parseHtml(boundedHtml))
    }
    val locale = if (textTransform == TextUiTransform.Capitalize || linkTextTransform == TextUiTransform.Capitalize) {
        currentCapitalizationLocale()
    } else {
        Locale.ROOT
    }
    // Color and font changes rebuild annotations without converting the text again.
    val text = remember(parsed, textTransform, linkTextTransform, locale) {
        parsed.transformText(textTransform, linkTextTransform, locale)
    }
    val annotationFontSize = if (parsed.hasRelativeSizes) fontSize else TextUnit.Unspecified
    val annotationLinkStyle = if (parsed.hasLinks) urlSpanStyle else null
    return remember(parsed, text, annotationFontSize, annotationLinkStyle) {
        parsed.toAnnotatedString(text, annotationFontSize, annotationLinkStyle) { url -> currentOnClick.value(url) }
    }
}

@Composable
private fun currentCapitalizationLocale(): Locale {
    // Observe configuration changes, but keep the same process locale as basic text.
    return LocalConfiguration.current.let { processLocale() }
}

private fun processLocale(): Locale = Locale.getDefault()

internal fun parseRichTextHtml(html: String): Spanned {
    val bounded = boundRichTextHtml(html)
    plainRichText(bounded)?.let { return it }
    simpleEmphasisRichText(bounded)?.let { return it }
    simpleLinkRichText(bounded)?.let { return it }
    return HtmlCompat.fromHtml(bounded, HtmlCompat.FROM_HTML_MODE_COMPACT)
}

internal fun boundRichTextHtml(html: String): String {
    var limit = minOf(html.length, MAX_RICH_TEXT_HTML_LENGTH)
    if (limit < html.length) {
        if (limit > 0 && html[limit - 1].isHighSurrogate()) {
            limit--
        }
        limit = trimTrailingIncompleteEntity(html, limit)
    }
    val input = if (limit < html.length) html.substring(0, limit) else html
    val firstTag = input.indexOf('<')
    if (firstTag < 0) return input

    val openTags = ArrayList<String>(MAX_RICH_TEXT_TAG_DEPTH)
    val droppedOpenTags = HashMap<String, Int>()
    var emittedTags = 0
    var emittedLinkTags = 0
    var buffer: StringBuilder? = null
    var copyStart = 0
    var index = firstTag
    var hasVisibleTextSinceBlockBreak = hasVisibleHtmlText(input, 0, firstTag)
    var pendingBlockSeparator = false
    var pendingLexicalBoundary = false
    var trailingEntityPrefix = false

    fun updateTrailingEntityPrefix(start: Int, end: Int) {
        for (pos in start until end) {
            val char = input[pos]
            if (char == '&') {
                trailingEntityPrefix = true
            } else if (!char.isAsciiLetterOrDigit() && char != '#') {
                trailingEntityPrefix = false
            }
        }
    }

    fun flushKeptRange(end: Int, hasVisibleText: Boolean) {
        val out = buffer ?: return
        if (copyStart >= end) return
        if (pendingBlockSeparator && hasVisibleText) {
            out.append("<br>")
            pendingBlockSeparator = false
            pendingLexicalBoundary = false
            trailingEntityPrefix = false
        } else if (pendingLexicalBoundary && canContinueHtmlToken(out, trailingEntityPrefix, input[copyStart])) {
            out.append("<!---->")
            pendingLexicalBoundary = false
            trailingEntityPrefix = false
        }
        out.append(input, copyStart, end)
        updateTrailingEntityPrefix(copyStart, end)
        copyStart = end
        pendingLexicalBoundary = false
    }

    fun dropRange(dropStart: Int, dropEnd: Int, isBlockSeparator: Boolean = false) {
        if (buffer == null) {
            buffer = StringBuilder(input.length)
        }
        flushKeptRange(dropStart, hasVisibleTextSinceBlockBreak)
        copyStart = dropEnd
        if (isBlockSeparator && hasVisibleTextSinceBlockBreak) {
            pendingBlockSeparator = true
            hasVisibleTextSinceBlockBreak = false
        }
        if (!pendingBlockSeparator) {
            pendingLexicalBoundary = true
        }
    }

    while (index < input.length) {
        val tagStart = input.indexOf('<', startIndex = index)
        if (tagStart < 0) break
        if (hasVisibleHtmlText(input, index, tagStart)) {
            hasVisibleTextSinceBlockBreak = true
            if (buffer != null) {
                flushKeptRange(tagStart, hasVisibleText = true)
            }
        }
        val nextIndex = tagStart + 1
        if (nextIndex >= input.length) {
            dropRange(tagStart, input.length)
            break
        }
        val nextChar = input[nextIndex]
        if (nextChar == '!') {
            if (input.startsWith("<!--", tagStart)) {
                val commentEnd = input.indexOf("-->", startIndex = tagStart + 4)
                if (commentEnd < 0) {
                    dropRange(tagStart, input.length)
                    break
                }
                index = commentEnd + 3
            } else {
                val declEnd = input.indexOf('>', startIndex = tagStart + 2)
                if (declEnd < 0) {
                    dropRange(tagStart, input.length)
                    break
                }
                dropRange(tagStart, declEnd + 1)
                index = declEnd + 1
            }
            continue
        }
        if (nextChar == '?') {
            val piEnd = input.indexOf('>', startIndex = tagStart + 2)
            if (piEnd < 0) {
                dropRange(tagStart, input.length)
                break
            }
            dropRange(tagStart, piEnd + 1)
            index = piEnd + 1
            continue
        }
        val isClosing = nextChar == '/'
        var nameStart = if (isClosing) nextIndex + 1 else nextIndex
        if (isClosing) {
            while (nameStart < input.length && input[nameStart].isWhitespace()) nameStart++
        }
        if (nameStart >= input.length || !input[nameStart].isAsciiLetter()) {
            index = nextIndex
            continue
        }
        var nameEnd = nameStart + 1
        while (nameEnd < input.length && input[nameEnd].isAsciiTagNameChar()) nameEnd++
        val scanned = scanHtmlTag(input, nameEnd)
        if (scanned == null) {
            dropRange(tagStart, input.length)
            break
        }
        val tagEnd = scanned.tagEnd
        val tagName = input.substring(nameStart, nameEnd).lowercase(Locale.ROOT)
        val isBlockTag = tagName in BLOCK_SEPARATOR_HTML_TAGS
        val emitsAndroidBreak = tagName in ANDROID_HTML_BREAK_TAGS
        if (isClosing) {
            val droppedCount = droppedOpenTags[tagName] ?: 0
            if (droppedCount > 0) {
                if (droppedCount == 1) {
                    droppedOpenTags.remove(tagName)
                } else {
                    droppedOpenTags[tagName] = droppedCount - 1
                }
                dropRange(tagStart, tagEnd + 1, isBlockSeparator = isBlockTag)
            } else {
                val matchIndex = openTags.lastIndexOf(tagName)
                if (matchIndex >= 0) {
                    openTags.subList(matchIndex, openTags.size).clear()
                    if (emitsAndroidBreak) {
                        pendingBlockSeparator = false
                        hasVisibleTextSinceBlockBreak = false
                    }
                }
            }
        } else if (tagName in VOID_HTML_TAGS) {
            if (tagName == "hr" && openTags.lastOrNull() == "p") {
                openTags.removeAt(openTags.lastIndex)
            }
            if (tagName == "br") {
                pendingBlockSeparator = false
                hasVisibleTextSinceBlockBreak = false
            }
        } else if (scanned.isSelfClosing) {
            val isLink = tagName == "a" && scanned.hasHref
            val withinBudget = if (isLink) {
                emittedLinkTags < MAX_RICH_TEXT_LINK_TAGS
            } else {
                emittedTags < MAX_RICH_TEXT_TAGS
            }
            if (withinBudget) {
                if (isLink) emittedLinkTags++ else emittedTags++
                if (emitsAndroidBreak) {
                    pendingBlockSeparator = false
                    hasVisibleTextSinceBlockBreak = false
                }
            } else {
                dropRange(tagStart, tagEnd + 1, isBlockSeparator = isBlockTag)
            }
        } else {
            val implicitCloseCount = countImplicitHtmlSiblingsToClose(openTags, tagName)
            val projectedDepth = openTags.size - implicitCloseCount
            val isLink = tagName == "a" && scanned.hasHref
            val withinBudget = if (isLink) {
                emittedLinkTags < MAX_RICH_TEXT_LINK_TAGS
            } else {
                emittedTags < MAX_RICH_TEXT_TAGS
            }
            if (projectedDepth < MAX_RICH_TEXT_TAG_DEPTH && withinBudget) {
                if (implicitCloseCount > 0) {
                    openTags.subList(projectedDepth, openTags.size).clear()
                }
                openTags.add(tagName)
                if (isLink) emittedLinkTags++ else emittedTags++
                if (emitsAndroidBreak) {
                    pendingBlockSeparator = false
                    hasVisibleTextSinceBlockBreak = false
                }
            } else {
                droppedOpenTags[tagName] = (droppedOpenTags[tagName] ?: 0) + 1
                dropRange(tagStart, tagEnd + 1, isBlockSeparator = isBlockTag)
            }
        }
        index = tagEnd + 1
    }

    val out = buffer ?: return input
    if (hasVisibleHtmlText(input, index, input.length)) {
        hasVisibleTextSinceBlockBreak = true
    }
    flushKeptRange(input.length, hasVisibleTextSinceBlockBreak)
    return out.toString()
}

private fun Char.isAsciiHtmlWhitespace(): Boolean =
    this == ' ' || this == '\t' || this == '\n' || this == '\r' || this == '\u000C'

private fun hasVisibleHtmlText(text: String, start: Int, end: Int): Boolean {
    for (index in start until end) {
        if (!text[index].isAsciiHtmlWhitespace()) return true
    }
    return false
}

private fun canContinueHtmlToken(prefix: StringBuilder, trailingEntityPrefix: Boolean, nextChar: Char): Boolean {
    if (prefix.isEmpty()) return false
    if (trailingEntityPrefix && (nextChar.isAsciiLetterOrDigit() || nextChar == '#' || nextChar == ';')) {
        return true
    }
    if (prefix[prefix.lastIndex] == '<') {
        return nextChar.isAsciiLetter() || nextChar == '/' || nextChar == '!' || nextChar == '?'
    }
    if (nextChar.isAsciiLetter() || nextChar.isWhitespace()) {
        var index = prefix.lastIndex
        while (index >= 0 && prefix[index].isWhitespace()) index--
        if (index >= 1 && prefix[index] == '/' && prefix[index - 1] == '<') return true
    }
    return false
}

private fun countImplicitHtmlSiblingsToClose(openTags: List<String>, tagName: String): Int {
    val isTableSection = tagName == "thead" || tagName == "tbody" || tagName == "tfoot"
    val isTableCell = tagName == "td" || tagName == "th"
    var count = 0
    for (index in openTags.lastIndex downTo 0) {
        val top = openTags[index]
        val isTopTableCell = top == "td" || top == "th"
        val isTopTableSection = top == "thead" || top == "tbody" || top == "tfoot"
        val shouldPop = when {
            top == "p" && tagName in BLOCK_CLOSING_P_TAGS -> true
            top == "li" && tagName == "li" -> true
            (top == "dt" || top == "dd") && (tagName == "dt" || tagName == "dd") -> true
            isTopTableCell && (isTableCell || tagName == "tr" || isTableSection) -> true
            top == "tr" && (tagName == "tr" || isTableSection) -> true
            isTopTableSection && isTableSection -> true
            else -> false
        }
        if (!shouldPop) break
        count++
    }
    return count
}

private data class ScannedHtmlTag(val tagEnd: Int, val isSelfClosing: Boolean, val hasHref: Boolean)

private fun scanHtmlTag(html: String, startIndex: Int): ScannedHtmlTag? {
    var index = startIndex
    var hasHref = false
    while (index < html.length) {
        while (index < html.length && html[index].isWhitespace()) index++
        if (index >= html.length) return null
        val char = html[index]
        if (char == '>') {
            return ScannedHtmlTag(tagEnd = index, isSelfClosing = false, hasHref = hasHref)
        }
        if (char == '/') {
            index++
            if (index < html.length && html[index] == '>') {
                return ScannedHtmlTag(tagEnd = index, isSelfClosing = true, hasHref = hasHref)
            }
            continue
        }
        val attrStart = index
        while (index < html.length && html[index].isHtmlAttributeNameChar()) index++
        val attrEnd = index
        while (index < html.length && html[index].isWhitespace()) index++
        if (index < html.length && html[index] == '=') {
            if (attrEnd - attrStart == 4 && html.regionMatches(attrStart, "href", 0, 4, ignoreCase = true)) {
                hasHref = true
            }
            index++
            while (index < html.length && html[index].isWhitespace()) index++
            if (index >= html.length) return null
            val valueStart = html[index]
            if (valueStart == '"' || valueStart == '\'') {
                index++
                val closeQuote = html.indexOf(valueStart, startIndex = index)
                if (closeQuote < 0) return null
                index = closeQuote + 1
            } else {
                while (index < html.length && !html[index].isWhitespace() && html[index] != '>') index++
            }
        } else if (index == attrStart) {
            index++
        }
    }
    return null
}

private fun trimTrailingIncompleteEntity(html: String, limit: Int): Int {
    val searchStart = (limit - MAX_HTML_ENTITY_LOOKBACK).coerceAtLeast(0)
    for (index in (limit - 1) downTo searchStart) {
        val char = html[index]
        if (char == ';') return limit
        if (char == '&') {
            return if (index + 1 < limit) index else limit
        }
        if (!char.isAsciiLetterOrDigit() && char != '#') return limit
    }
    return limit
}

private const val MAX_HTML_ENTITY_LOOKBACK = 12

internal fun plainRichText(html: String): Spanned? {
    if (!html.isLiteralRichText()) return null
    return SpannedString(html)
}

internal fun simpleEmphasisRichText(html: String): Spanned? {
    val tagStart = html.indexOf('<')
    if (tagStart < 0) return null
    val (closingTag, style) = when {
        html.startsWith("<b>", tagStart) -> "</b>" to Typeface.BOLD
        html.startsWith("<strong>", tagStart) -> "</strong>" to Typeface.BOLD
        html.startsWith("<i>", tagStart) -> "</i>" to Typeface.ITALIC
        html.startsWith("<em>", tagStart) -> "</em>" to Typeface.ITALIC
        else -> return null
    }
    if (!html.hasLiteralRichTextPrefix(tagStart)) return null
    val contentStart = html.indexOf('>', startIndex = tagStart) + 1
    val contentEnd = html.indexOf(closingTag, startIndex = contentStart)
    if (contentEnd <= contentStart || !html.isLiteralRichText(contentStart, contentEnd)) return null
    val suffixStart = contentEnd + closingTag.length
    if (!html.hasLiteralRichTextSuffix(suffixStart)) return null

    val contentLength = contentEnd - contentStart
    val text = buildString(tagStart + contentLength + (html.length - suffixStart)) {
        append(html, 0, tagStart)
        append(html, contentStart, contentEnd)
        append(html, suffixStart, html.length)
    }
    return SpannableString(text).apply {
        setSpan(StyleSpan(style), tagStart, tagStart + contentLength, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

internal fun simpleLinkRichText(html: String): Spanned? {
    val openingTag = "<a href="
    val closingTag = "</a>"
    val linkStart = html.indexOf(openingTag)
    if (linkStart < 0) return null
    if (!html.hasLiteralRichTextPrefix(linkStart)) return null

    val quoteIndex = linkStart + openingTag.length
    val quote = html.getOrNull(quoteIndex) ?: return null
    if (quote != '\'' && quote != '"') return null
    val urlStart = quoteIndex + 1
    val urlEnd = html.indexOf(quote, startIndex = urlStart)
    if (urlEnd == -1 || html.getOrNull(urlEnd + 1) != '>') return null
    val scheme = "https://"
    val authorityStart = urlStart + scheme.length
    if (authorityStart >= urlEnd || !html.startsWith(scheme, startIndex = urlStart)) return null
    if (!html[authorityStart].isAsciiLetterOrDigit()) return null
    for (index in authorityStart until urlEnd) {
        val char = html[index]
        if (!char.isAsciiLetterOrDigit() && char !in "-._~/") return null
    }
    val labelStart = urlEnd + 2
    val labelEnd = html.indexOf(closingTag, startIndex = labelStart)
    if (labelEnd <= labelStart || !html.isLiteralRichText(labelStart, labelEnd)) return null

    val suffixStart = labelEnd + closingTag.length
    if (!html.hasLiteralRichTextSuffix(suffixStart)) return null

    val text = html.removeRange(labelEnd, suffixStart).removeRange(linkStart, labelStart)
    val linkEnd = linkStart + (labelEnd - labelStart)
    return SpannableString(text).apply {
        setSpan(URLSpan(html.substring(urlStart, urlEnd)), linkStart, linkEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'

private fun Char.isAsciiLetterOrDigit(): Boolean = isAsciiLetter() || this in '0'..'9'

private fun Char.isAsciiTagNameChar(): Boolean = isAsciiLetterOrDigit() || this == '-' || this == ':'

private fun Char.isHtmlAttributeNameChar(): Boolean =
    !isWhitespace() && this != '=' && this != '/' && this != '>' && this != '"' && this != '\''

private fun String.hasLiteralRichTextPrefix(tagStart: Int): Boolean {
    if (tagStart == 0) return true
    // A single separating space next to a tag is preserved by the HTML converter.
    val end = if (this[tagStart - 1] == ' ') tagStart - 1 else tagStart
    return end > 0 && isLiteralRichText(0, end)
}

private fun String.hasLiteralRichTextSuffix(tagEnd: Int): Boolean {
    if (tagEnd == length) return true
    val start = if (this[tagEnd] == ' ') tagEnd + 1 else tagEnd
    return start < length && isLiteralRichText(start, length)
}

internal fun String.isLiteralRichText(start: Int = 0, end: Int = length): Boolean {
    // Use literal text only when the HTML converter would leave it unchanged.
    for (index in start until end) {
        val char = this[index]
        if (char == ' ') {
            if (index == start || index == end - 1 || this[index - 1] == ' ') return false
        } else if (char == '<' || char == '>' || char == '&' || (char !in '!'..'~' && !char.isLetterOrDigit())) {
            return false
        }
    }
    return true
}

internal class ParsedRichText(spanned: Spanned) {
    private val sourceText = spanned.toString()
    private val spans = selectBoundedSpans(spanned, sourceText.length)

    internal val spanCount: Int
        get() = spans.size

    val hasRelativeSizes = spans.any { it.value is RelativeSizeSpan }
    val hasLinks = spans.any { it.value is URLSpan }

    fun transformText(textTransform: TextUiTransform, linkTextTransform: TextUiTransform, locale: Locale): String {
        val transformedText = getTransformText(sourceText, textTransform, locale)
        if (linkTextTransform == TextUiTransform.None || spans.isEmpty()) return transformedText

        if (linkTextTransform == TextUiTransform.Capitalize) {
            capitalizeSpansWithStableOffsets(transformedText, locale)?.let { return it }
        }

        caseWithStableOffsets(transformedText, linkTextTransform)?.let { cased ->
            return applySpanCasing(transformedText, cased)
        }

        val ranges = coalesceSpanRanges(
            textLength = transformedText.length,
            splitAtSpanStarts = linkTextTransform == TextUiTransform.Capitalize,
        )
        if (ranges.isEmpty()) return transformedText

        var buffer: StringBuilder? = null
        var cursor = 0
        for (range in ranges) {
            val start = range.first
            val end = range.last + 1
            val original = transformedText.substring(start, end)
            val replacement = getTransformText(original, linkTextTransform, locale)
            if (replacement == original) continue

            val out = buffer ?: StringBuilder(transformedText.length).also { buffer = it }
            out.append(transformedText, cursor, start)
            out.append(replacement)
            cursor = end
        }
        val out = buffer ?: return transformedText
        out.append(transformedText, cursor, transformedText.length)
        return out.toString()
    }

    private fun coalesceSpanRanges(textLength: Int, splitAtSpanStarts: Boolean): List<IntRange> {
        val sorted = spans
            .mapNotNull { span ->
                val start = span.start.coerceIn(0, textLength)
                val end = span.end.coerceIn(0, textLength)
                if (start < end) start to end else null
            }
            .sortedWith(compareBy<Pair<Int, Int>>({ it.first }, { it.second }))
        if (sorted.isEmpty()) return emptyList()

        val ranges = ArrayList<IntRange>(sorted.size)
        var currentStart = sorted[0].first
        var currentEnd = sorted[0].second
        for (index in 1 until sorted.size) {
            val (start, end) = sorted[index]
            if (start < currentEnd) {
                if (splitAtSpanStarts && start > currentStart) {
                    ranges.add(currentStart until start)
                    currentStart = start
                }
                if (end > currentEnd) currentEnd = end
            } else {
                ranges.add(currentStart until currentEnd)
                currentStart = start
                currentEnd = end
            }
        }
        ranges.add(currentStart until currentEnd)
        return ranges
    }

    internal fun caseWithStableOffsets(text: String, transform: TextUiTransform): String? {
        val lowercase = transform == TextUiTransform.Lowercase
        if (!lowercase && transform != TextUiTransform.Uppercase) return null
        // Lowercase sigma depends on the text around it, which differs at a span boundary.
        if (lowercase && '\u03a3' in text) return null
        val cased = if (lowercase) text.lowercase() else text.uppercase()
        if (cased == text) return text
        if (cased.length != text.length) return null
        // Root casing does not remove code points. Equal counts rule out expanding mappings.
        val codePointCount = Character.codePointCount(text, 0, text.length)
        if (Character.codePointCount(cased, 0, cased.length) != codePointCount) return null
        // Keep unchanged emoji on the fast path, but do not case a surrogate pair that a span may split.
        val changesSurrogate = text.indices.any { index ->
            val original = text[index]
            val replacement = cased[index]
            original != replacement && (original.isSurrogate() || replacement.isSurrogate())
        }
        return cased.takeUnless { changesSurrogate }
    }

    private fun applySpanCasing(text: String, cased: String): String {
        if (cased == text) return text
        var spanText: StringBuilder? = null
        var coveredEnd = 0
        // Visit each covered character once, even when multiple spans overlap.
        for (span in spans.sortedBy { it.start }) {
            val start = span.start.coerceIn(0, text.length)
            val end = span.end.coerceIn(0, text.length)
            if (start >= end) continue
            for (index in maxOf(start, coveredEnd) until end) {
                val replacement = cased[index]
                if (replacement != text[index]) {
                    val buffer = spanText ?: StringBuilder(text).also { spanText = it }
                    buffer[index] = replacement
                }
            }
            coveredEnd = maxOf(coveredEnd, end)
        }
        return spanText?.toString() ?: text
    }

    private fun capitalizeSpansWithStableOffsets(text: String, locale: Locale): String? {
        var spanText: StringBuilder? = null

        fun capitalizeAt(index: Int): Boolean {
            val char = spanText?.get(index) ?: text[index]
            if (!char.isLowerCase()) return true
            val replacement = char.titlecase(locale).singleOrNull() ?: return false
            if (replacement == char) return true
            // Only changes that preserve word boundaries and are not capitalized again can be reordered.
            if (replacement == ' ' || replacement.isLowerCase()) return false
            val buffer = spanText ?: StringBuilder(text).also { spanText = it }
            buffer[index] = replacement
            return true
        }

        var coveredEnd = 0
        for (span in spans.sortedBy { it.start }) {
            val start = span.start.coerceIn(0, text.length)
            val end = span.end.coerceIn(0, text.length)
            if (start >= end) continue
            // Each span starts a word even if its start is inside another span's word.
            if (!capitalizeAt(start)) return null
            // Every other word start depends only on the preceding space, so visit covered text once.
            for (index in maxOf(start + 1, coveredEnd) until end) {
                if (text[index - 1] == ' ' && !capitalizeAt(index)) return null
            }
            coveredEnd = maxOf(coveredEnd, end)
        }
        return spanText?.toString() ?: text
    }

    fun toAnnotatedString(
        text: String,
        fontSize: TextUnit,
        urlSpanStyle: SpanStyle?,
        onClick: (url: String) -> Unit,
    ): AnnotatedString = buildAnnotatedString {
        val baseFontSizeSp = boundTextFontSize(fontSize.takeIf { it.isSp }?.value)
        spans.forEach { (span, rawStart, rawEnd) ->
            val start = rawStart.coerceIn(0, text.length)
            val end = rawEnd.coerceIn(0, text.length)
            if (start >= end) return@forEach
            val style = when (span) {
                is RelativeSizeSpan -> baseFontSizeSp?.let { size ->
                    SpanStyle(fontSize = boundTextFontSize(size * span.sizeChange)?.sp ?: TextUnit.Unspecified)
                }

                is StyleSpan -> span.spanStyle()

                is UnderlineSpan -> span.spanStyle()

                is BackgroundColorSpan -> span.spanStyle()

                is ForegroundColorSpan -> span.spanStyle()

                is StrikethroughSpan -> span.spanStyle()

                is SuperscriptSpan -> span.spanStyle()

                is SubscriptSpan -> span.spanStyle()

                is URLSpan -> {
                    addLink(
                        LinkAnnotation.Url(
                            url = span.url,
                            styles = TextLinkStyles(style = urlSpanStyle),
                            linkInteractionListener = {
                                onClick.invoke(span.url)
                            },
                        ),
                        start,
                        end,
                    )
                    null
                }

                else -> null
            }
            if (style != null) {
                addStyle(style, start, end)
            }
        }
        if (baseFontSizeSp == null && hasRelativeSizes) addDefaultRelativeFontSizes(text.length)
        append(text)
    }

    private fun AnnotatedString.Builder.addDefaultRelativeFontSizes(textLength: Int) {
        val events = mutableListOf<RelativeSizeEvent>()
        for ((span, rawStart, rawEnd) in spans) {
            if (span !is RelativeSizeSpan) continue
            val start = rawStart.coerceIn(0, textLength)
            val end = rawEnd.coerceIn(0, textLength)
            val scale = span.sizeChange
            if (start >= end || !scale.isFinite() || scale <= 0f) continue
            val logScale = ln(scale.toDouble())
            events.add(RelativeSizeEvent(start, logScale, 1))
            events.add(RelativeSizeEvent(end, -logScale, -1))
        }
        events.sortBy { it.offset }

        // Sum the active scales in log space so we can clip the result without losing the
        // contribution of spans that end later. Emit one absolute size per non-overlapping run.
        var activeCount = 0
        var logScale = 0.0
        var offset = 0
        for (event in events) {
            if (offset < event.offset && activeCount > 0) {
                addStyle(SpanStyle(fontSize = resolveDefaultRelativeFontSize(logScale)), offset, event.offset)
            }
            offset = event.offset
            activeCount += event.countDelta
            logScale = if (activeCount == 0) 0.0 else logScale + event.logScaleDelta
        }
    }

    private data class HtmlSpan(val value: Any, val start: Int, val end: Int)

    private companion object {
        fun selectBoundedSpans(spanned: Spanned, textLength: Int): List<HtmlSpan> {
            val rawSpans = spanned.getSpans<Any>(0, spanned.length)
            var urlCount = 0
            for (span in rawSpans) {
                if (span !is URLSpan) continue
                val start = spanned.getSpanStart(span)
                val end = spanned.getSpanEnd(span)
                if (start in 0..end && end <= textLength) {
                    urlCount++
                    if (urlCount == MAX_RICH_TEXT_SPANS) break
                }
            }
            var remainingDecorative = MAX_RICH_TEXT_SPANS - urlCount
            var remainingLinks = urlCount
            return buildList(minOf(rawSpans.size, MAX_RICH_TEXT_SPANS)) {
                for (span in rawSpans) {
                    if (span is BulletSpan) continue
                    val start = spanned.getSpanStart(span)
                    val end = spanned.getSpanEnd(span)
                    if (start < 0 || end < start || end > textLength) continue
                    if (span is URLSpan) {
                        if (remainingLinks > 0) {
                            add(HtmlSpan(span, start, end))
                            remainingLinks--
                        }
                    } else if (remainingDecorative > 0) {
                        add(HtmlSpan(span, start, end))
                        remainingDecorative--
                    }
                    if (size == MAX_RICH_TEXT_SPANS) break
                }
            }
        }
    }
}

private fun UnderlineSpan.spanStyle(): SpanStyle = SpanStyle(textDecoration = TextDecoration.Underline)

private fun ForegroundColorSpan.spanStyle(): SpanStyle = SpanStyle(color = Color(foregroundColor))

private fun BackgroundColorSpan.spanStyle(): SpanStyle = SpanStyle(background = Color(backgroundColor))

private fun StrikethroughSpan.spanStyle(): SpanStyle = SpanStyle(textDecoration = TextDecoration.LineThrough)

// The default font size is the same for both layout directions.
private val defaultFontSizeSp = resolveDefaults(TextStyle.Default, LayoutDirection.Ltr).fontSize.value
private val maxDefaultRelativeScaleLog = ln(MAX_TEXT_FONT_SIZE_SP.toDouble() / defaultFontSizeSp)

internal fun resolveDefaultRelativeFontSize(logScale: Double): TextUnit = if (logScale >= maxDefaultRelativeScaleLog) {
    MAX_TEXT_FONT_SIZE_SP.sp
} else {
    (defaultFontSizeSp * exp(logScale)).toFloat().sp
}

private data class RelativeSizeEvent(val offset: Int, val logScaleDelta: Double, val countDelta: Int)

private fun StyleSpan.spanStyle(): SpanStyle? = when (style) {
    Typeface.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)

    Typeface.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)

    Typeface.BOLD_ITALIC -> SpanStyle(
        fontWeight = FontWeight.Bold,
        fontStyle = FontStyle.Italic,
    )

    else -> null
}

private fun SubscriptSpan.spanStyle(): SpanStyle = SpanStyle(baselineShift = BaselineShift.Subscript)

private fun SuperscriptSpan.spanStyle(): SpanStyle = SpanStyle(baselineShift = BaselineShift.Superscript)

internal fun maxBaselineShiftDepth(content: AnnotatedString): Int {
    val upwardEvents = mutableListOf<Pair<Int, Int>>()
    val downwardEvents = mutableListOf<Pair<Int, Int>>()
    for (range in content.spanStyles) {
        val multiplier = range.item.baselineShift?.multiplier ?: continue
        if (range.start >= range.end) continue
        when {
            multiplier > 0f -> {
                upwardEvents.add(range.start to 1)
                upwardEvents.add(range.end to -1)
            }

            multiplier < 0f -> {
                downwardEvents.add(range.start to 1)
                downwardEvents.add(range.end to -1)
            }
        }
    }
    return maxOverlapDepth(upwardEvents) + maxOverlapDepth(downwardEvents)
}

private fun maxOverlapDepth(events: MutableList<Pair<Int, Int>>): Int {
    if (events.isEmpty()) return 0
    events.sortWith(compareBy<Pair<Int, Int>> { it.first }.thenBy { it.second })
    var depth = 0
    var maxDepth = 0
    for ((_, delta) in events) {
        depth += delta
        if (depth > maxDepth) maxDepth = depth
    }
    return maxDepth
}

private fun getTransformText(text: String, textTransform: TextUiTransform, locale: Locale): String =
    when (textTransform) {
        TextUiTransform.Capitalize -> capitalizeWords(text, locale)
        TextUiTransform.Lowercase -> text.lowercase()
        TextUiTransform.Uppercase -> text.uppercase()
        TextUiTransform.None -> text
    }

private fun capitalizeWords(text: String, locale: Locale): String = text.split(" ").joinToString(" ") { word ->
    word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
}
