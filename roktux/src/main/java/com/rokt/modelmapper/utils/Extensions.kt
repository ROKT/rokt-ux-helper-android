package com.rokt.modelmapper.utils

import com.rokt.modelmapper.uimodel.CreativeLink

fun CreativeLink.transformToAnchorTag(): String = "<a href=\"%s\">%s</a>".format(this.url, this.title)

@JvmSynthetic
internal fun CreativeLink.toRichTextAnchorTag(): String {
    // Keep existing entity decoding in the HTML parser; escape markup delimiters here.
    val href = url.escapeAngles().replace("\"", "&quot;")
    return "<a href=\"$href\">${title.escapeLinkTitle()}</a>"
}

// Link titles may use balanced inline styles, but cannot introduce links or arbitrary attributes.
private fun String.escapeLinkTitle(): String {
    val openTags = mutableListOf<String>()
    val formatted = buildString(length) {
        var start = 0
        for (match in linkTitleFormattingTag.findAll(this@escapeLinkTitle)) {
            append(this@escapeLinkTitle.substring(start, match.range.first).escapeAngles())
            start = match.range.last + 1
            if (match.groups[9] != null) {
                append("<br>")
                continue
            }
            val color = match.groups[3]?.value ?: match.groups[4]?.value ?: match.groups[5]?.value
            val style = match.groups[6]?.value ?: match.groups[7]?.value
            val closingStyleTag = match.groups[8]?.value
            val tag = when {
                closingStyleTag != null -> closingStyleTag.lowercase()
                style != null -> "span"
                color != null -> "font"
                else -> match.groupValues[2].lowercase()
            }
            val closesTag = match.groupValues[1].isNotEmpty() || closingStyleTag != null
            if (closesTag) {
                if (openTags.removeLastOrNull() != tag) return escapeAngles()
            } else {
                openTags.add(tag)
            }
            append('<')
            if (closesTag) append('/')
            append(tag)
            if (color != null) append(" color=\"").append(color).append('"')
            if (style != null) {
                val normalizedStyle = style.lowercase().split(';').joinToString("; ") { it.trim() }
                append(" style=\"").append(normalizedStyle).append('"')
            }
            append('>')
        }
        append(this@escapeLinkTitle.substring(start).escapeAngles())
    }
    return if (openTags.isEmpty()) formatted else escapeAngles()
}

private const val LINK_TITLE_COLOR = "#[0-9a-f]{6}|aqua|black|blue|cyan|darkgr[ae]y|fuchsia|gr[ae]y|green|" +
    "lightgr[ae]y|lime|magenta|maroon|navy|olive|purple|red|silver|teal|white|yellow"

private const val LINK_TITLE_STYLE_DECLARATION = "(?:background-)?color\\s*+:\\s*+(?:$LINK_TITLE_COLOR)"

private const val LINK_TITLE_STYLE = "\\s*+($LINK_TITLE_STYLE_DECLARATION" +
    "(?:\\s*+;\\s*+$LINK_TITLE_STYLE_DECLARATION)*+)\\s*+(?:;\\s*+)?"

private val linkTitleFormattingTag = Regex(
    "<(/?)(b|strong|i|em|u|s|strike|del|sup|sub|big|small|tt)\\s*>" +
        "|<font\\s+color\\s*=\\s*(?:\"($LINK_TITLE_COLOR)\"|'($LINK_TITLE_COLOR)'|($LINK_TITLE_COLOR))\\s*>" +
        "|<span\\s+style\\s*=\\s*(?:\"$LINK_TITLE_STYLE\"|'$LINK_TITLE_STYLE')\\s*>" +
        "|</(font|span)\\s*>|<(br)\\s*/?\\s*>",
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
