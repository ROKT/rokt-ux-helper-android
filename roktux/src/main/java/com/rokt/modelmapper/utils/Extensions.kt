package com.rokt.modelmapper.utils

import com.rokt.modelmapper.uimodel.CreativeLink
import java.util.Locale

fun CreativeLink.transformToAnchorTag(): String = "<a href=\"%s\">%s</a>".format(this.url, this.title)

@JvmSynthetic
internal fun CreativeLink.toRichTextAnchorTag(): String {
    // Keep existing entity decoding in the HTML parser; escape markup delimiters here.
    val href = url.escapeAngles().replace("\"", "&quot;")
    return "<a href=\"$href\">${title.escapeLinkTitle()}</a>"
}

// Link titles may use inline formatting, but cannot introduce links or arbitrary attributes.
// Unknown tags and unmatched closing tags are dropped while keeping inner text.
private fun String.escapeLinkTitle(): String {
    val openTags = mutableListOf<LinkTitleOpenTag>()
    val openTagCounts = mutableMapOf<String, Int>()
    var hasVisibleText = false
    val sanitized = buildString(length) {
        var start = 0
        var tagMatch = findNextHtmlTag(this@escapeLinkTitle, start)
        while (tagMatch != null) {
            val text = this@escapeLinkTitle.substring(start, tagMatch.start)
            if (!hasVisibleText && text.any { !it.isWhitespace() }) hasVisibleText = true
            append(text.escapeAngles())
            start = tagMatch.endExclusive
            val allowed = parseLinkTitleFormattingTag(
                tag = this@escapeLinkTitle,
                start = tagMatch.start,
                endExclusive = tagMatch.endExclusive,
            )
            if (allowed == null) {
                val isSelfClosing = isSelfClosingTag(this@escapeLinkTitle, tagMatch.start, tagMatch.endExclusive)
                if (!tagMatch.isClosing && !isSelfClosing) {
                    val rawName = this@escapeLinkTitle.substring(tagMatch.nameStart, tagMatch.nameEnd)
                    val droppedTag = rawName.lowercase(Locale.ROOT)
                    if (droppedTag in linkTitleTrackedTagNames) {
                        openTags.add(LinkTitleOpenTag(droppedTag, emitted = false))
                        openTagCounts[droppedTag] = (openTagCounts[droppedTag] ?: 0) + 1
                    }
                }
                tagMatch = findNextHtmlTag(this@escapeLinkTitle, start)
                continue
            }
            when (allowed) {
                LinkTitleFormattingTag.Break -> append("<br>")

                is LinkTitleFormattingTag.Close -> {
                    val tag = allowed.name
                    if ((openTagCounts[tag] ?: 0) != 0) {
                        while (openTags.isNotEmpty()) {
                            val popped = openTags.removeAt(openTags.lastIndex)
                            val remaining = (openTagCounts[popped.name] ?: 0) - 1
                            if (remaining <= 0) {
                                openTagCounts.remove(popped.name)
                            } else {
                                openTagCounts[popped.name] = remaining
                            }
                            if (popped.emitted) append("</").append(popped.name).append('>')
                            if (popped.name == tag) break
                        }
                    }
                }

                is LinkTitleFormattingTag.Open -> {
                    val tag = allowed.name
                    openTags.add(LinkTitleOpenTag(tag, emitted = true))
                    openTagCounts[tag] = (openTagCounts[tag] ?: 0) + 1
                    append('<').append(tag)
                    if (allowed.color != null) append(" color=\"").append(allowed.color).append('"')
                    if (allowed.style != null) append(" style=\"").append(allowed.style).append('"')
                    append('>')
                }
            }
            tagMatch = findNextHtmlTag(this@escapeLinkTitle, start)
        }
        val trailing = this@escapeLinkTitle.substring(start)
        if (!hasVisibleText && trailing.any { !it.isWhitespace() }) hasVisibleText = true
        append(trailing.escapeAngles())
        while (openTags.isNotEmpty()) {
            val popped = openTags.removeAt(openTags.lastIndex)
            if (popped.emitted) append("</").append(popped.name).append('>')
        }
    }
    if (!hasVisibleText && any { !it.isWhitespace() }) return escapeAngles()
    return sanitized
}

private class LinkTitleOpenTag(val name: String, val emitted: Boolean)

internal class HtmlTagMatch(
    val start: Int,
    val endExclusive: Int,
    val isClosing: Boolean,
    val nameStart: Int,
    val nameEnd: Int,
)

internal sealed interface LinkTitleFormattingTag {
    data object Break : LinkTitleFormattingTag
    data class Open(val name: String, val color: String? = null, val style: String? = null) : LinkTitleFormattingTag
    data class Close(val name: String) : LinkTitleFormattingTag
}

private val linkTitleSimpleFormattingTags = setOf(
    "b",
    "strong",
    "i",
    "em",
    "u",
    "s",
    "strike",
    "del",
    "sup",
    "sub",
    "big",
    "small",
    "tt",
)

private val linkTitleTrackedTagNames = linkTitleSimpleFormattingTags + setOf("font", "span")

private val linkTitleNamedColors = setOf(
    "aqua",
    "black",
    "blue",
    "cyan",
    "darkgray",
    "darkgrey",
    "fuchsia",
    "gray",
    "grey",
    "green",
    "lightgray",
    "lightgrey",
    "lime",
    "magenta",
    "maroon",
    "navy",
    "olive",
    "purple",
    "red",
    "silver",
    "teal",
    "white",
    "yellow",
)

@JvmSynthetic
internal fun findNextHtmlTag(input: CharSequence, fromIndex: Int = 0): HtmlTagMatch? {
    val length = input.length
    var scan = fromIndex
    while (scan < length) {
        val openIndex = input.indexOf('<', scan)
        if (openIndex < 0) return null
        var i = openIndex + 1
        val isClosing = i < length && input[i] == '/'
        if (isClosing) i++
        if (i >= length || !input[i].isAsciiLetter()) {
            scan = openIndex + 1
            continue
        }
        val nameStart = i
        i++
        while (i < length && input[i].isHtmlTagNameChar()) i++
        val nameEnd = i
        if (i >= length) return null
        val matchedEnd = when {
            input[i] == '>' -> i + 1

            input[i] == '/' -> {
                i++
                while (i < length && input[i].isHtmlWhitespace()) i++
                if (i < length && input[i] == '>') i + 1 else -1
            }

            input[i].isHtmlWhitespace() -> {
                i++
                while (i < length && input[i].isHtmlWhitespace()) i++
                scanTagAttributeBodyEnd(input, i)
            }

            else -> -1
        }
        if (matchedEnd > 0) {
            return HtmlTagMatch(
                start = openIndex,
                endExclusive = matchedEnd,
                isClosing = isClosing,
                nameStart = nameStart,
                nameEnd = nameEnd,
            )
        }
        scan = openIndex + 1
    }
    return null
}

private fun scanTagAttributeBodyEnd(input: CharSequence, startIndex: Int): Int {
    val length = input.length
    var i = startIndex
    while (i < length) {
        when (val c = input[i]) {
            '>' -> return i + 1

            '<' -> return -1

            '"', '\'' -> {
                val closeQuote = input.indexOf(c, i + 1)
                if (closeQuote < 0) return -1
                i = closeQuote + 1
            }

            else -> i++
        }
    }
    return -1
}

private fun isSelfClosingTag(input: String, start: Int, endExclusive: Int): Boolean {
    var i = endExclusive - 2
    while (i >= start && input[i].isHtmlWhitespace()) i--
    return i >= start && input[i] == '/'
}

@JvmSynthetic
internal fun parseLinkTitleFormattingTag(
    tag: CharSequence,
    start: Int = 0,
    endExclusive: Int = tag.length,
): LinkTitleFormattingTag? {
    if (endExclusive - start < 3 || tag[start] != '<' || tag[endExclusive - 1] != '>') return null
    val end = endExclusive - 1
    var i = start + 1
    val isClosing = i < end && tag[i] == '/'
    if (isClosing) i++
    val nameStart = i
    while (i < end && tag[i].isAsciiLetter()) i++
    val nameLength = i - nameStart
    if (nameLength == 0 || nameLength > 6) return null
    val name = tag.subSequence(nameStart, i).toString().lowercase(Locale.ROOT)
    return when {
        name == "br" -> parseBreakTag(tag, i, end, isClosing)
        name in linkTitleSimpleFormattingTags -> parseSimpleFormattingTag(tag, i, end, name, isClosing)
        name == "font" -> parseFontTag(tag, i, end, isClosing)
        name == "span" -> parseSpanTag(tag, i, end, isClosing)
        else -> null
    }
}

private fun parseBreakTag(tag: CharSequence, start: Int, end: Int, isClosing: Boolean): LinkTitleFormattingTag? {
    if (isClosing) return null
    var i = skipHtmlWhitespace(tag, start, end)
    if (i < end && tag[i] == '/') {
        i = skipHtmlWhitespace(tag, i + 1, end)
    }
    return if (i == end) LinkTitleFormattingTag.Break else null
}

private fun parseSimpleFormattingTag(
    tag: CharSequence,
    start: Int,
    end: Int,
    name: String,
    isClosing: Boolean,
): LinkTitleFormattingTag? {
    if (skipHtmlWhitespace(tag, start, end) != end) return null
    return if (isClosing) LinkTitleFormattingTag.Close(name) else LinkTitleFormattingTag.Open(name)
}

private fun parseFontTag(tag: CharSequence, start: Int, end: Int, isClosing: Boolean): LinkTitleFormattingTag? {
    if (isClosing) {
        return if (skipHtmlWhitespace(tag, start, end) == end) LinkTitleFormattingTag.Close("font") else null
    }
    var i = skipHtmlWhitespace(tag, start, end)
    if (i == start || !matchesAsciiIgnoreCase(tag, i, end, "color")) return null
    i = skipHtmlWhitespace(tag, i + 5, end)
    if (i >= end || tag[i] != '=') return null
    i = skipHtmlWhitespace(tag, i + 1, end)
    if (i >= end) return null
    val colorStart: Int
    val colorEnd: Int
    if (tag[i] == '"' || tag[i] == '\'') {
        val quote = tag[i++]
        colorStart = i
        while (i < end && tag[i] != quote) i++
        if (i >= end) return null
        colorEnd = i++
    } else {
        colorStart = i
        while (i < end && !tag[i].isHtmlWhitespace()) i++
        colorEnd = i
    }
    if (!isValidLinkTitleColor(tag, colorStart, colorEnd)) return null
    if (skipHtmlWhitespace(tag, i, end) != end) return null
    return LinkTitleFormattingTag.Open("font", color = tag.subSequence(colorStart, colorEnd).toString())
}

private fun parseSpanTag(tag: CharSequence, start: Int, end: Int, isClosing: Boolean): LinkTitleFormattingTag? {
    if (isClosing) {
        return if (skipHtmlWhitespace(tag, start, end) == end) LinkTitleFormattingTag.Close("span") else null
    }
    var i = skipHtmlWhitespace(tag, start, end)
    if (i == start || !matchesAsciiIgnoreCase(tag, i, end, "style")) return null
    i = skipHtmlWhitespace(tag, i + 5, end)
    if (i >= end || tag[i] != '=') return null
    i = skipHtmlWhitespace(tag, i + 1, end)
    if (i >= end || (tag[i] != '"' && tag[i] != '\'')) return null
    val quote = tag[i++]
    i = skipHtmlWhitespace(tag, i, end)
    val normalizedStyle = StringBuilder()
    var declarationCount = 0
    while (i < end) {
        val property = when {
            matchesAsciiIgnoreCase(tag, i, end, "background-color") -> {
                i += 16
                "background-color"
            }

            matchesAsciiIgnoreCase(tag, i, end, "color") -> {
                i += 5
                "color"
            }

            else -> return null
        }
        i = skipHtmlWhitespace(tag, i, end)
        if (i >= end || tag[i] != ':') return null
        i = skipHtmlWhitespace(tag, i + 1, end)
        val colorStart = i
        while (i < end && tag[i] != quote && tag[i] != ';' && !tag[i].isHtmlWhitespace()) i++
        val colorEnd = i
        if (!isValidLinkTitleColor(tag, colorStart, colorEnd)) return null
        if (declarationCount > 0) normalizedStyle.append("; ")
        normalizedStyle.append(property).append(": ")
        for (cIndex in colorStart until colorEnd) {
            normalizedStyle.append(tag[cIndex].foldCaseForLinkTitle())
        }
        declarationCount++
        i = skipHtmlWhitespace(tag, i, end)
        if (i < end && tag[i] == ';') {
            i = skipHtmlWhitespace(tag, i + 1, end)
            if (i < end && tag[i] == quote) break
            if (i >= end) return null
        } else if (i < end && tag[i] == quote) {
            break
        } else {
            return null
        }
    }
    if (declarationCount == 0 || i >= end || tag[i] != quote) return null
    if (skipHtmlWhitespace(tag, i + 1, end) != end) return null
    return LinkTitleFormattingTag.Open("span", style = normalizedStyle.toString())
}

private fun skipHtmlWhitespace(seq: CharSequence, start: Int, end: Int): Int {
    var i = start
    while (i < end && seq[i].isHtmlWhitespace()) i++
    return i
}

private fun matchesAsciiIgnoreCase(seq: CharSequence, start: Int, end: Int, expectedLower: String): Boolean {
    val len = expectedLower.length
    if (end - start < len) return false
    for (offset in 0 until len) {
        if (seq[start + offset].foldCaseForLinkTitle() != expectedLower[offset]) return false
    }
    return true
}

private fun isValidLinkTitleColor(seq: CharSequence, start: Int, end: Int): Boolean {
    val len = end - start
    if (len == 0 || len > 9) return false
    if (seq[start] == '#') {
        if (len != 7) return false
        for (offset in 1 until 7) {
            if (!seq[start + offset].isAsciiHexDigit()) return false
        }
        return true
    }
    val normalized = buildString(len) {
        for (offset in 0 until len) {
            append(seq[start + offset].foldCaseForLinkTitle())
        }
    }
    return normalized in linkTitleNamedColors
}

private fun Char.foldCaseForLinkTitle(): Char = if (this == '\u017F') 's' else lowercaseChar()

private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'

private fun Char.isAsciiHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

private fun Char.isHtmlTagNameChar(): Boolean = isAsciiLetter() || this in '0'..'9' || this == ':' || this == '-'

private fun Char.isHtmlWhitespace(): Boolean {
    if (this in '\u001C'..'\u001F') return false
    return isWhitespace() || this == '\u00A0' || this == '\u2007' || this == '\u202F' || this == '\u0085'
}

@JvmSynthetic
internal fun String.asRenderedText(richText: Boolean): String = if (richText) escapeHtmlText() else this

@JvmSynthetic
internal fun String.escapeHtmlText(): String {
    if (isEmpty()) return this
    return buildString(length) {
        for (character in this@escapeHtmlText) {
            when (character) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(character)
            }
        }
    }
}

private fun String.escapeAngles(): String = replace("<", "&lt;").replace(">", "&gt;")
