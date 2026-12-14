package com.rokt.modelmapper.utils

import com.rokt.modelmapper.uimodel.CreativeLink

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
        for (tagMatch in linkTitleHtmlTag.findAll(this@escapeLinkTitle)) {
            val text = this@escapeLinkTitle.substring(start, tagMatch.range.first)
            if (!hasVisibleText && text.any { !it.isWhitespace() }) hasVisibleText = true
            append(text.escapeAngles())
            start = tagMatch.range.last + 1
            val allowed = linkTitleFormattingTag.matchEntire(tagMatch.value)
            if (allowed == null) {
                if (tagMatch.groupValues[1].isEmpty() && !tagMatch.value.dropLast(1).trimEnd().endsWith('/')) {
                    val droppedTag = tagMatch.groupValues[2].lowercase()
                    if (droppedTag in linkTitleTrackedTagNames) {
                        openTags.add(LinkTitleOpenTag(droppedTag, emitted = false))
                        openTagCounts[droppedTag] = (openTagCounts[droppedTag] ?: 0) + 1
                    }
                }
                continue
            }
            if (allowed.groups[9] != null) {
                append("<br>")
                continue
            }
            val color = allowed.groups[3]?.value ?: allowed.groups[4]?.value ?: allowed.groups[5]?.value
            val style = allowed.groups[6]?.value ?: allowed.groups[7]?.value
            val closingStyleTag = allowed.groups[8]?.value
            val tag = when {
                closingStyleTag != null -> closingStyleTag.lowercase()
                style != null -> "span"
                color != null -> "font"
                else -> allowed.groupValues[2].lowercase()
            }
            val closesTag = allowed.groupValues[1].isNotEmpty() || closingStyleTag != null
            if (closesTag) {
                if ((openTagCounts[tag] ?: 0) == 0) continue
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
                continue
            }
            openTags.add(LinkTitleOpenTag(tag, emitted = true))
            openTagCounts[tag] = (openTagCounts[tag] ?: 0) + 1
            append('<').append(tag)
            if (color != null) append(" color=\"").append(color).append('"')
            if (style != null) {
                val normalizedStyle = style.lowercase().split(';').joinToString("; ") { it.trim() }
                append(" style=\"").append(normalizedStyle).append('"')
            }
            append('>')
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

private val linkTitleTrackedTagNames = setOf(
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
    "font",
    "span",
)

private val linkTitleHtmlTag = Regex(
    "<(/?)([a-zA-Z][a-zA-Z0-9:-]*+)(?:\\s++(?:[^<>\"']|\"[^\"]*+\"|'[^']*+')*+|/\\s*+)?>",
)

private const val LINK_TITLE_COLOR = "#[0-9a-f]{6}|aqua|black|blue|cyan|darkgr[ae]y|fuchsia|gr[ae]y|green|" +
    "lightgr[ae]y|lime|magenta|maroon|navy|olive|purple|red|silver|teal|white|yellow"

private const val LINK_TITLE_STYLE_DECLARATION = "(?:background-)?color\\s*+:\\s*+(?:$LINK_TITLE_COLOR)"

private const val LINK_TITLE_STYLE = "\\s*+($LINK_TITLE_STYLE_DECLARATION" +
    "(?:\\s*+;\\s*+$LINK_TITLE_STYLE_DECLARATION)*+)\\s*+(?:;\\s*+)?+"

@get:JvmSynthetic
internal val linkTitleFormattingTag = Regex(
    "<(/?)(b|strong|i|em|u|s|strike|del|sup|sub|big|small|tt)\\s*+>" +
        "|<font\\s++color\\s*+=\\s*+(?:\"($LINK_TITLE_COLOR)\"|'($LINK_TITLE_COLOR)'|($LINK_TITLE_COLOR))\\s*+>" +
        "|<span\\s++style\\s*+=\\s*+(?:\"$LINK_TITLE_STYLE\"|'$LINK_TITLE_STYLE')\\s*+>" +
        "|</(font|span)\\s*+>|<(br)\\s*+(?:/\\s*+)?+>",
    RegexOption.IGNORE_CASE,
)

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
