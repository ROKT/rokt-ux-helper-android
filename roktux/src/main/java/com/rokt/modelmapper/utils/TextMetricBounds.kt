package com.rokt.modelmapper.utils

/**
 * Upper bounds, in sp, for the text metrics a layout can set.
 *
 * Every limit sits far above any legible text. A layout that sets a much larger value can make
 * Compose measure and lay out text at extreme sizes on the host app's main thread, so values are
 * clamped to these limits. The bounds limit each metric; they do not bound the total cost of
 * laying out a long text.
 */
internal const val MAX_TEXT_FONT_SIZE_SP = 256f
internal const val MAX_TEXT_LINE_HEIGHT_SP = 512f
internal const val MAX_TEXT_LETTER_SPACING_SP = 128f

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
