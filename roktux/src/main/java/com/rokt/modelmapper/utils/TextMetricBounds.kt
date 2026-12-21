package com.rokt.modelmapper.utils

/**
 * Upper bounds for the text metrics and rendered text length a layout can set.
 *
 * Every limit sits far above any legible mobile text. A layout that sets a much larger metric or
 * supplies an oversized string can make Compose measure, parse or lay out extreme text on the
 * host app's main thread, so values are clamped to these limits.
 */
internal const val MAX_TEXT_FONT_SIZE_SP = 256f
internal const val MAX_TEXT_LINE_HEIGHT_SP = 512f
internal const val MAX_TEXT_LETTER_SPACING_SP = 128f
internal const val MAX_RENDERED_TEXT_LENGTH = 131_072

/**
 * Returns a bounded font size: `null` when the value is missing, not finite or
 * negative, otherwise the value capped at [MAX_TEXT_FONT_SIZE_SP].
 */
internal fun boundTextFontSize(value: Float?): Float? = value.boundNonNegative(MAX_TEXT_FONT_SIZE_SP)

/**
 * Returns a bounded line height: `null` when the value is missing, not finite or
 * negative, otherwise the value capped at [MAX_TEXT_LINE_HEIGHT_SP].
 */
internal fun boundTextLineHeight(value: Float?): Float? = value.boundNonNegative(MAX_TEXT_LINE_HEIGHT_SP)

/**
 * Returns a bounded letter spacing: `null` when the value is missing or not
 * finite, otherwise the value kept within [MAX_TEXT_LETTER_SPACING_SP] either side of zero.
 * Negative spacing is kept, since it tightens text on purpose.
 */
internal fun boundTextLetterSpacing(value: Float?): Float? =
    value?.takeIf { it.isFinite() }?.coerceIn(-MAX_TEXT_LETTER_SPACING_SP, MAX_TEXT_LETTER_SPACING_SP)

private fun Float?.boundNonNegative(max: Float): Float? = this?.takeIf { it.isFinite() && it >= 0f }?.coerceAtMost(max)

/**
 * Caps plain text passed to Compose `Text` at [maxLength] UTF-16 code units without splitting a
 * surrogate pair.
 */
internal fun boundRenderedText(text: String, maxLength: Int = MAX_RENDERED_TEXT_LENGTH): String {
    if (maxLength <= 0) return ""
    if (text.length <= maxLength) return text
    val end = if (text[maxLength - 1].isHighSurrogate()) maxLength - 1 else maxLength
    return text.substring(0, end)
}

/**
 * Caps rich text HTML passed to the HTML parser and Compose `Text` at [maxLength] UTF-16 code
 * units, trimming any incomplete trailing `<...` tag created by the cut.
 */
internal fun boundRenderedRichText(html: String, maxLength: Int = MAX_RENDERED_TEXT_LENGTH): String {
    if (maxLength <= 0) return ""
    if (html.length <= maxLength) return html
    val truncated = boundRenderedText(html, maxLength)
    return trimIncompleteTrailingHtmlTag(truncated)
}

internal fun trimIncompleteTrailingHtmlTag(html: String): String {
    val lastLt = html.lastIndexOf('<')
    val lastGt = html.lastIndexOf('>')
    return if (lastLt > lastGt) html.substring(0, lastLt) else html
}
