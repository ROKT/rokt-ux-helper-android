package com.rokt.modelmapper.mappers

/**
 * Placeholder alt texts that say nothing about the picture. A screen reader would only read out "Image" or similar,
 * so images that carry one are treated as decorative and hidden from screen readers instead.
 */
private val nonDescriptiveCreativeImageAltTexts = setOf(
    "image",
    "img",
    "photo",
    "picture",
    "1.91:1 image",
    "transparent 1.91:1 image",
    "logo image",
    "1.91:1 logo image",
    "transparent 1.91:1 logo image",
    "transparent logo image",
    "transparent image",
)

/** The alt text of an image from offer data, or null when it is missing, blank or only a placeholder. */
internal fun String?.toDescriptiveCreativeImageAlt(): String? {
    val trimmed = this?.trim()
    return trimmed?.takeUnless { it.isEmpty() || it.lowercase() in nonDescriptiveCreativeImageAltTexts }
}
