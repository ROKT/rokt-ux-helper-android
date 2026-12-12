package com.rokt.roktux.imagehandler

import okhttp3.MediaType.Companion.toMediaTypeOrNull

private const val HTTP_PREFIX = "http://"
private const val HTTPS_PREFIX = "https://"
private const val DATA_SCHEME = "data:"
private const val INLINE_IMAGE_PREFIX = "data:image/"
private const val BASE64_SUFFIX = ";base64"

internal fun String?.isAllowedLayoutImageSource(): Boolean {
    val source = this ?: return false
    return source.isWebImage() || source.isInlineImage()
}

private fun String.isWebImage(): Boolean {
    val authorityStart = when {
        startsWith(HTTPS_PREFIX, ignoreCase = true) -> HTTPS_PREFIX.length
        startsWith(HTTP_PREFIX, ignoreCase = true) -> HTTP_PREFIX.length
        else -> return false
    }
    val first = getOrNull(authorityStart) ?: return false
    // Leave full URL parsing to the configured web fetcher, off the enqueue path.
    return !first.isWhitespace() && first !in "/\\?#"
}

private fun String.isInlineImage(): Boolean {
    if (!startsWith(DATA_SCHEME) || !startsWith(INLINE_IMAGE_PREFIX, ignoreCase = true)) return false
    val comma = indexOf(',', startIndex = INLINE_IMAGE_PREFIX.length)
    if (comma <= INLINE_IMAGE_PREFIX.length || comma == lastIndex) return false

    val header = substring(DATA_SCHEME.length, comma)
    val mediaType = if (header.endsWith(BASE64_SUFFIX, ignoreCase = true)) {
        header.dropLast(BASE64_SUFFIX.length)
    } else {
        header
    }
    return !mediaType.endsWith(';') && mediaType.toMediaTypeOrNull()?.type == "image"
}
