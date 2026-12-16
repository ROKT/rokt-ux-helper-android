package com.rokt.roktux.imagehandler

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.decode.DecodeResult
import coil3.decode.DecodeUtils
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.request.bitmapConfig
import coil3.request.maxBitmapSize
import coil3.size.Dimension
import coil3.size.Precision
import coil3.size.Scale
import coil3.util.component1
import coil3.util.component2
import okio.Buffer
import okio.BufferedSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.ceil

/** Thrown when a foreground image exceeds the experience decoded-byte allowance. */
internal class DecodedImageBudgetExceededException(
    message: String,
    val exceedsTotalAllowance: Boolean = false,
    val releaseGenerationAtFailure: Long = 0L,
    val requiredBytes: Long = 0L,
    val estimatedMaxEdgePx: Int = 0,
) : IOException(message)

/** Thread-safe displayed-ownership holder linking one foreground image composition to its budget lease. */
internal class ForegroundImageLeaseOwner {
    private val lock = Any()
    private var currentLease: DecodedImageBudget.Lease? = null
    private var currentIdentity: Any? = null
    private var disposed = false

    fun hasLease(): Boolean = synchronized(lock) { currentLease != null && !disposed }

    fun hasLeaseFor(identity: Any): Boolean = synchronized(lock) {
        currentLease != null && currentIdentity === identity && !disposed
    }

    fun attach(lease: DecodedImageBudget.Lease, identity: Any): Boolean {
        val previous: DecodedImageBudget.Lease?
        val accepted: Boolean
        synchronized(lock) {
            if (disposed) {
                previous = null
                accepted = false
            } else {
                previous = currentLease
                currentLease = lease
                currentIdentity = identity
                accepted = true
            }
        }
        previous?.close()
        return accepted
    }

    fun release() {
        val previous = synchronized(lock) {
            val existing = currentLease
            currentLease = null
            currentIdentity = null
            existing
        }
        previous?.close()
    }

    fun dispose() {
        val previous = synchronized(lock) {
            disposed = true
            val existing = currentLease
            currentLease = null
            currentIdentity = null
            existing
        }
        previous?.close()
    }
}

/**
 * Reserves peak decoded bytes from [budget] before delegating to the loader's decoder,
 * releases reservations on cancellation or error, and transfers retained allocations to [leaseOwner].
 */
internal class BudgetedForegroundDecoderFactory(
    private val budget: DecodedImageBudget,
    private val leaseOwner: ForegroundImageLeaseOwner,
    private val delegateFactory: Decoder.Factory? = null,
) : Decoder.Factory {
    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        val effectiveOptions = if (BudgetedForegroundDecoder.isUnboundedFillSvg(result, options)) {
            options.copy(scale = Scale.FIT)
        } else {
            options
        }
        val delegate = delegateFactory?.create(result, effectiveOptions, imageLoader)
            ?: imageLoader.components.newDecoder(result, effectiveOptions, imageLoader)?.first
            ?: return null
        return BudgetedForegroundDecoder(
            result = result,
            options = effectiveOptions,
            delegate = delegate,
            budget = budget,
            leaseOwner = leaseOwner,
        )
    }
}

internal class BudgetedForegroundDecoder(
    private val result: SourceFetchResult,
    private val options: Options,
    private val delegate: Decoder,
    private val budget: DecodedImageBudget,
    private val leaseOwner: ForegroundImageLeaseOwner,
    private val preflightEstimator: (SourceFetchResult, Options) -> PreflightEstimate = ::estimatePeakBytes,
) : Decoder {
    override suspend fun decode(): DecodeResult? {
        val preflight = preflightEstimator(result, options)
        if (preflight is PreflightEstimate.Unbounded) {
            throw DecodedImageBudgetExceededException(
                message = "Unable to bound decoded foreground SVG size before allocation",
                exceedsTotalAllowance = true,
            )
        }

        val lease = if (preflight is PreflightEstimate.Known) {
            when (val reserveResult = budget.tryReserveResult(preflight.peakBytes)) {
                is DecodedImageBudget.LeaseResult.Acquired -> reserveResult.lease

                is DecodedImageBudget.LeaseResult.Rejected -> throw DecodedImageBudgetExceededException(
                    message = "Foreground decode of ${preflight.peakBytes} bytes exceeds budget",
                    exceedsTotalAllowance = reserveResult.exceedsTotalAllowance,
                    releaseGenerationAtFailure = reserveResult.releaseGeneration,
                    requiredBytes = reserveResult.requiredBytes,
                    estimatedMaxEdgePx = preflight.maxEdgePx,
                )
            }
        } else {
            null
        }

        val decoded = try {
            delegate.decode()
        } catch (t: Throwable) {
            lease?.close()
            throw t
        }
        if (decoded == null) {
            lease?.close()
            return null
        }

        val image = decoded.image
        val identity: Any = (image as? BitmapImage)?.bitmap ?: image
        val actualBytes = image.size.coerceAtLeast(1L)
        if (lease != null && lease.tryRetain(identity, actualBytes)) {
            if (!leaseOwner.attach(lease, identity)) {
                lease.close()
            }
            return decoded
        }

        lease?.close()
        val fallbackLease = when (val attachResult = budget.tryAttachRetainedResult(identity, actualBytes)) {
            is DecodedImageBudget.LeaseResult.Acquired -> attachResult.lease

            is DecodedImageBudget.LeaseResult.Rejected -> throw DecodedImageBudgetExceededException(
                message = "Decoded image of $actualBytes bytes exceeds budget",
                exceedsTotalAllowance = attachResult.exceedsTotalAllowance,
                releaseGenerationAtFailure = attachResult.releaseGeneration,
                requiredBytes = attachResult.requiredBytes,
                estimatedMaxEdgePx = controllingEdgePx(
                    width = image.width.toLong(),
                    height = image.height.toLong(),
                    scale = options.scale,
                ),
            )
        }
        if (!leaseOwner.attach(fallbackLease, identity)) {
            fallbackLease.close()
        }
        return decoded
    }

    internal sealed interface PreflightEstimate {
        data class Known(val peakBytes: Long, val maxEdgePx: Int = 0) : PreflightEstimate

        /** Format is not recognized by BitmapFactory or SVG; enforce budget on the decoded result. */
        data object UnknownFormat : PreflightEstimate

        /** Recognized SVG whose dimensions cannot be bounded safely before decoding. */
        data object Unbounded : PreflightEstimate
    }

    private data class RootSvgTag(val content: String, val isComplete: Boolean)

    internal companion object {
        private const val SVG_MIME_TYPE = "image/svg+xml"
        private const val EXIF_HEADER_PEEK_BYTES = 131_072L
        private const val WEBP_EXIF_MAX_SCAN_BYTES = 4L * 1024L * 1024L
        private const val WEBP_VP8X_EXIF_FLAG = 0x08
        private const val HEIF_FTYP_MAX_SCAN_BYTES = 128L
        private val HEIF_FTYP_BRANDS = setOf(
            "heic",
            "heix",
            "hevc",
            "hevx",
            "heim",
            "heis",
            "hevm",
            "hevs",
            "mif1",
            "msf1",
        )
        internal const val EXIF_ORIENTATION_UNKNOWN = -1
        private const val EXIF_ORIENTATION_NORMAL = 1
        private const val EXIF_TAG_ORIENTATION = 0x0112
        private const val EXIF_TYPE_SHORT = 3
        private const val SVG_HEADER_PEEK_BYTES = 8192L
        private const val SVG_ROOT_TAG_MAX_SCAN_BYTES = 262_144L
        private const val SVG_BYTES_PER_PIXEL = 4L
        private const val SVG_DEFAULT_SIZE_PX = 512L
        private const val SVG_CONSERVATIVE_FALLBACK_PX = 4096L
        private const val SVG_VIEWBOX_PREFIX =
            """(?:^|\s)viewBox\s*=\s*["']\s*[-+]?[0-9.eE+-]+[\s,]+[-+]?[0-9.eE+-]+[\s,]+"""
        private const val SVG_VIEWBOX_SIZE = """([0-9]+(?:\.[0-9]+)?)[\s,]+([0-9]+(?:\.[0-9]+)?)\s*["']"""
        private val SVG_WIDTH_REGEX = Regex(
            """(?:^|\s)width\s*=\s*["']\s*([0-9]+(?:\.[0-9]+)?)\s*(px|in|cm|mm|pt|pc)?\s*["']""",
            RegexOption.IGNORE_CASE,
        )
        private val SVG_HEIGHT_REGEX = Regex(
            """(?:^|\s)height\s*=\s*["']\s*([0-9]+(?:\.[0-9]+)?)\s*(px|in|cm|mm|pt|pc)?\s*["']""",
            RegexOption.IGNORE_CASE,
        )
        private val SVG_WIDTH_ATTR_REGEX = Regex("""(?:^|\s)width\s*=\s*["']\s*([^"']*?)\s*["']""")
        private val SVG_HEIGHT_ATTR_REGEX = Regex("""(?:^|\s)height\s*=\s*["']\s*([^"']*?)\s*["']""")
        private val SVG_VIEWBOX_REGEX = Regex(SVG_VIEWBOX_PREFIX + SVG_VIEWBOX_SIZE)

        @OptIn(ExperimentalCoilApi::class)
        internal fun isUnboundedFillSvg(result: SourceFetchResult, options: Options): Boolean {
            if (options.scale != Scale.FILL) return false
            val source = result.source.source()
            return isSvg(result.mimeType, source) && estimateSvgBytes(source, options) == null
        }

        @OptIn(ExperimentalCoilApi::class)
        internal fun estimatePeakBytes(result: SourceFetchResult, options: Options): PreflightEstimate {
            val source = result.source.source()
            if (isSvg(result.mimeType, source)) {
                return estimateSvgBytes(source, options) ?: PreflightEstimate.Unbounded
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeStream(source.peek().inputStream(), null, bounds)
            val rawWidth = bounds.outWidth
            val rawHeight = bounds.outHeight
            if (rawWidth <= 0 || rawHeight <= 0) return PreflightEstimate.UnknownFormat

            val requestedBpp = options.bitmapConfig.bytesPerPixel()
            val sourceBpp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                bounds.outConfig?.bytesPerPixel() ?: requestedBpp
            } else {
                requestedBpp
            }
            val bytesPerPixel = maxOf(requestedBpp, sourceBpp)
            val exifOrientation = if (isHeifMimeType(bounds.outMimeType) || isHeifMimeType(result.mimeType)) {
                EXIF_ORIENTATION_UNKNOWN
            } else {
                readExifOrientation(source)
            }
            if (exifOrientation == EXIF_ORIENTATION_UNKNOWN) {
                val unswapped = estimateRasterBytes(rawWidth, rawHeight, options, bytesPerPixel, true)
                if (unswapped == null) return PreflightEstimate.Unbounded
                val swapped = estimateRasterBytes(rawHeight, rawWidth, options, bytesPerPixel, true)
                if (swapped == null) return PreflightEstimate.Unbounded
                return if (swapped.peakBytes > unswapped.peakBytes) swapped else unswapped
            }
            val isSwapped = exifOrientation in 5..8
            val hasExifTransform = exifOrientation in 2..8
            val srcWidth = if (isSwapped) rawHeight else rawWidth
            val srcHeight = if (isSwapped) rawWidth else rawHeight
            val estimate = estimateRasterBytes(srcWidth, srcHeight, options, bytesPerPixel, hasExifTransform)
            return estimate ?: PreflightEstimate.Unbounded
        }

        @OptIn(ExperimentalCoilApi::class)
        private fun estimateRasterBytes(
            srcWidth: Int,
            srcHeight: Int,
            options: Options,
            bytesPerPixel: Long,
            hasExifTransform: Boolean,
        ): PreflightEstimate.Known? {
            val (dstWidth, dstHeight) = DecodeUtils.computeDstSize(
                srcWidth = srcWidth,
                srcHeight = srcHeight,
                targetSize = options.size,
                scale = options.scale,
                maxSize = options.maxBitmapSize,
            )
            val inSampleSize = DecodeUtils.calculateInSampleSize(
                srcWidth = srcWidth,
                srcHeight = srcHeight,
                dstWidth = dstWidth,
                dstHeight = dstHeight,
                scale = options.scale,
            )
            val sampledWidth = (srcWidth.toLong() + inSampleSize - 1L) / inSampleSize
            val sampledHeight = (srcHeight.toLong() + inSampleSize - 1L) / inSampleSize
            val multiplier = DecodeUtils.computeSizeMultiplier(
                srcWidth = sampledWidth.toDouble(),
                srcHeight = sampledHeight.toDouble(),
                dstWidth = dstWidth.toDouble(),
                dstHeight = dstHeight.toDouble(),
                scale = options.scale,
            ).let { if (options.precision == Precision.EXACT) it else it.coerceAtMost(1.0) }
            val outputWidth = ceil(sampledWidth * multiplier).toLong().coerceAtLeast(1L)
            val outputHeight = ceil(sampledHeight * multiplier).toLong().coerceAtLeast(1L)
            val pixels = safeMultiply(outputWidth, outputHeight) ?: return null
            val outputBytes = safeMultiply(pixels, bytesPerPixel) ?: return null
            val peakBytes = if (hasExifTransform) {
                safeMultiply(outputBytes, 2L) ?: return null
            } else {
                outputBytes
            }
            val maxEdge = controllingEdgePx(outputWidth, outputHeight, options.scale)
            return PreflightEstimate.Known(peakBytes = peakBytes, maxEdgePx = maxEdge)
        }

        internal fun readExifOrientation(source: BufferedSource, mimeType: String? = null): Int {
            if (isHeifMimeType(mimeType)) return EXIF_ORIENTATION_UNKNOWN
            val peek = source.peek()
            peek.request(12L)
            if (peek.buffer.size < 12L) return EXIF_ORIENTATION_NORMAL
            val magic = peek.buffer.clone().readByteArray(12L)
            if (isWebp(magic)) return parseWebpExifOrientation(source.peek())
            if (isHeif(source.peek(), magic)) return EXIF_ORIENTATION_UNKNOWN
            if (!isJpeg(magic)) return EXIF_ORIENTATION_NORMAL
            val truncated = peek.request(EXIF_HEADER_PEEK_BYTES + 1L)
            val count = minOf(peek.buffer.size, EXIF_HEADER_PEEK_BYTES)
            val bytes = peek.buffer.clone().readByteArray(count)
            return parseJpegExifOrientation(bytes, truncated = truncated)
        }

        private fun isHeifMimeType(mimeType: String?): Boolean {
            val normalized = mimeType?.substringBefore(';')?.trim()?.lowercase()
            return normalized == "image/heic" || normalized == "image/heif"
        }

        private fun isHeif(peek: BufferedSource, magic: ByteArray): Boolean {
            if (magic.size < 12) return false
            if (!matchesFourCcAt(magic, 4, 'f', 't', 'y', 'p')) return false
            if (String(magic, 8, 4, Charsets.US_ASCII) in HEIF_FTYP_BRANDS) return true
            val boxSize = readUInt32BigEndian(magic, 0)
            if (boxSize < 20L) return false
            val scanLimit = minOf(boxSize, HEIF_FTYP_MAX_SCAN_BYTES)
            peek.request(scanLimit)
            val header = peek.buffer.clone().readByteArray(minOf(peek.buffer.size, scanLimit))
            var offset = 16
            while (offset + 4 <= header.size) {
                if (String(header, offset, 4, Charsets.US_ASCII) in HEIF_FTYP_BRANDS) return true
                offset += 4
            }
            return false
        }

        private fun readUInt32BigEndian(bytes: ByteArray, offset: Int): Long {
            val b0 = (bytes[offset].toLong() and 0xFFL) shl 24
            val b1 = (bytes[offset + 1].toLong() and 0xFFL) shl 16
            val b2 = (bytes[offset + 2].toLong() and 0xFFL) shl 8
            val b3 = bytes[offset + 3].toLong() and 0xFFL
            return b0 or b1 or b2 or b3
        }

        private fun isJpeg(bytes: ByteArray): Boolean {
            if (bytes.size < 2) return false
            return (bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xD8
        }

        private fun parseJpegExifOrientation(bytes: ByteArray, truncated: Boolean): Int {
            var offset = 2
            val incomplete = if (truncated) EXIF_ORIENTATION_UNKNOWN else EXIF_ORIENTATION_NORMAL
            while (offset + 1 < bytes.size) {
                while (offset < bytes.size && (bytes[offset].toInt() and 0xFF) != 0xFF) {
                    offset++
                }
                while (offset < bytes.size && (bytes[offset].toInt() and 0xFF) == 0xFF) {
                    offset++
                }
                if (offset >= bytes.size) return incomplete
                val marker = bytes[offset++].toInt() and 0xFF
                if (marker == 0xD9 || marker == 0xDA) return EXIF_ORIENTATION_NORMAL
                if (marker == 0x01 || marker in 0xD0..0xD8) continue
                if (offset + 2 > bytes.size) return incomplete
                val segmentLength = readUInt16BigEndian(bytes, offset)
                if (segmentLength < 2) return EXIF_ORIENTATION_NORMAL
                if (offset + segmentLength > bytes.size) return incomplete
                val payloadStart = offset + 2
                val payloadEnd = offset + segmentLength
                if (marker == 0xE1 && hasExifPrefix(bytes, payloadStart, payloadEnd)) {
                    val orientation = parseTiffOrientation(bytes, payloadStart + 6, payloadEnd)
                    if (orientation in 1..8) return orientation
                }
                offset = payloadEnd
            }
            return incomplete
        }

        private fun isWebp(bytes: ByteArray): Boolean {
            if (bytes.size < 12) return false
            return matchesFourCcAt(bytes, 0, 'R', 'I', 'F', 'F') && matchesFourCcAt(bytes, 8, 'W', 'E', 'B', 'P')
        }

        private fun parseWebpExifOrientation(peek: BufferedSource): Int {
            if (!peek.request(12L)) return EXIF_ORIENTATION_NORMAL
            peek.skip(12L)
            var scanned = 12L
            var isFirstChunk = true
            while (scanned + 8L <= WEBP_EXIF_MAX_SCAN_BYTES) {
                if (!peek.request(8L)) return EXIF_ORIENTATION_NORMAL
                val header = peek.readByteArray(8L)
                scanned += 8L
                val chunkSize = readUInt32LittleEndian(header, 4)
                val paddedSize = chunkSize + (chunkSize and 1L)
                if (isFirstChunk) {
                    isFirstChunk = false
                    if (matchesFourCc(header, 'V', 'P', '8', ' ') || matchesFourCc(header, 'V', 'P', '8', 'L')) {
                        return EXIF_ORIENTATION_NORMAL
                    }
                    if (matchesFourCc(header, 'V', 'P', '8', 'X') && chunkSize >= 1L) {
                        if (paddedSize <= WEBP_EXIF_MAX_SCAN_BYTES - scanned) {
                            if (!peek.request(1L)) return EXIF_ORIENTATION_NORMAL
                            val flags = peek.readByte().toInt() and 0xFF
                            if ((flags and WEBP_VP8X_EXIF_FLAG) == 0) return EXIF_ORIENTATION_NORMAL
                            val remaining = paddedSize - 1L
                            if (!peek.request(remaining)) return EXIF_ORIENTATION_NORMAL
                            peek.skip(remaining)
                            scanned += paddedSize
                            continue
                        }
                    }
                }
                if (paddedSize > WEBP_EXIF_MAX_SCAN_BYTES - scanned) return EXIF_ORIENTATION_UNKNOWN
                if (matchesFourCc(header, 'E', 'X', 'I', 'F')) {
                    if (chunkSize > EXIF_HEADER_PEEK_BYTES) return EXIF_ORIENTATION_UNKNOWN
                    if (chunkSize >= 8L) {
                        if (!peek.request(chunkSize)) return EXIF_ORIENTATION_NORMAL
                        val payload = peek.readByteArray(chunkSize)
                        val tiffStart = if (hasExifPrefix(payload, 0, payload.size)) 6 else 0
                        val orientation = parseTiffOrientation(payload, tiffStart, payload.size)
                        if (orientation in 1..8) return orientation
                        if ((chunkSize and 1L) == 1L && peek.request(1L)) peek.skip(1L)
                    } else {
                        if (!peek.request(paddedSize)) return EXIF_ORIENTATION_NORMAL
                        peek.skip(paddedSize)
                    }
                } else {
                    if (!peek.request(paddedSize)) return EXIF_ORIENTATION_NORMAL
                    peek.skip(paddedSize)
                }
                scanned += paddedSize
            }
            return if (peek.request(1L)) EXIF_ORIENTATION_UNKNOWN else EXIF_ORIENTATION_NORMAL
        }

        private fun matchesFourCc(header: ByteArray, c0: Char, c1: Char, c2: Char, c3: Char): Boolean =
            matchesFourCcAt(header, 0, c0, c1, c2, c3)

        private fun matchesFourCcAt(bytes: ByteArray, offset: Int, c0: Char, c1: Char, c2: Char, c3: Char): Boolean {
            if (bytes[offset] != c0.code.toByte()) return false
            if (bytes[offset + 1] != c1.code.toByte()) return false
            if (bytes[offset + 2] != c2.code.toByte()) return false
            return bytes[offset + 3] == c3.code.toByte()
        }

        private fun hasExifPrefix(bytes: ByteArray, start: Int, end: Int): Boolean {
            if (end - start < 6) return false
            if (!matchesFourCcAt(bytes, start, 'E', 'x', 'i', 'f')) return false
            return bytes[start + 4] == 0.toByte() && bytes[start + 5] == 0.toByte()
        }

        private fun parseTiffOrientation(bytes: ByteArray, tiffStart: Int, end: Int): Int {
            if (end - tiffStart < 8) return EXIF_ORIENTATION_NORMAL
            val littleEndian = when {
                bytes[tiffStart] == 'I'.code.toByte() && bytes[tiffStart + 1] == 'I'.code.toByte() -> true
                bytes[tiffStart] == 'M'.code.toByte() && bytes[tiffStart + 1] == 'M'.code.toByte() -> false
                else -> return EXIF_ORIENTATION_NORMAL
            }
            if (readUInt16(bytes, tiffStart + 2, littleEndian) != 42) return EXIF_ORIENTATION_NORMAL
            val ifdOffset = readUInt32(bytes, tiffStart + 4, littleEndian)
            if (ifdOffset < 8L || ifdOffset > (end - tiffStart - 2).toLong()) return EXIF_ORIENTATION_NORMAL
            val ifdStart = tiffStart + ifdOffset.toInt()
            val entryCount = readUInt16(bytes, ifdStart, littleEndian)
            for (i in 0 until entryCount) {
                val entryOffset = ifdStart + 2 + i * 12
                if (entryOffset + 12 > end) break
                val tag = readUInt16(bytes, entryOffset, littleEndian)
                if (tag == EXIF_TAG_ORIENTATION) {
                    val type = readUInt16(bytes, entryOffset + 2, littleEndian)
                    val count = readUInt32(bytes, entryOffset + 4, littleEndian)
                    if (type == EXIF_TYPE_SHORT && count == 1L) {
                        val orientation = readUInt16(bytes, entryOffset + 8, littleEndian)
                        if (orientation in 1..8) return orientation
                    }
                    return EXIF_ORIENTATION_NORMAL
                }
            }
            return EXIF_ORIENTATION_NORMAL
        }

        private fun readUInt16BigEndian(bytes: ByteArray, offset: Int): Int =
            ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

        private fun readUInt16(bytes: ByteArray, offset: Int, littleEndian: Boolean): Int {
            if (littleEndian) {
                return (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)
            }
            return readUInt16BigEndian(bytes, offset)
        }

        private fun readUInt32LittleEndian(bytes: ByteArray, offset: Int): Long {
            val b0 = bytes[offset].toLong() and 0xFFL
            val b1 = (bytes[offset + 1].toLong() and 0xFFL) shl 8
            val b2 = (bytes[offset + 2].toLong() and 0xFFL) shl 16
            val b3 = (bytes[offset + 3].toLong() and 0xFFL) shl 24
            return b0 or b1 or b2 or b3
        }

        private fun readUInt32(bytes: ByteArray, offset: Int, littleEndian: Boolean): Long {
            if (littleEndian) return readUInt32LittleEndian(bytes, offset)
            val b0 = (bytes[offset].toLong() and 0xFFL) shl 24
            val b1 = (bytes[offset + 1].toLong() and 0xFFL) shl 16
            val b2 = (bytes[offset + 2].toLong() and 0xFFL) shl 8
            val b3 = bytes[offset + 3].toLong() and 0xFFL
            return b0 or b1 or b2 or b3
        }

        private fun isSvg(mimeType: String?, source: BufferedSource): Boolean {
            if (mimeType == SVG_MIME_TYPE) return true
            val peek = source.peek()
            val prefix = peek.indexOf('<'.code.toByte(), 0L, SVG_HEADER_PEEK_BYTES)
            if (prefix < 0L) return false
            val header = readSvgHeader(source)
            if (header.contains("<svg", ignoreCase = true)) return true
            return header.trimStart().startsWith("<") && readRootSvgTag(source).content.isNotEmpty()
        }

        @OptIn(ExperimentalCoilApi::class)
        private fun estimateSvgBytes(source: BufferedSource, options: Options): PreflightEstimate.Known? {
            val widthPx = (options.size.width as? Dimension.Pixels)?.px?.toLong()
            val heightPx = (options.size.height as? Dimension.Pixels)?.px?.toLong()
            val maxW = (options.maxBitmapSize.width as? Dimension.Pixels)?.px?.toLong() ?: Long.MAX_VALUE
            val maxH = (options.maxBitmapSize.height as? Dimension.Pixels)?.px?.toLong() ?: Long.MAX_VALUE
            val conservativeW = if (maxW < Long.MAX_VALUE) maxW else SVG_CONSERVATIVE_FALLBACK_PX
            val conservativeH = if (maxH < Long.MAX_VALUE) maxH else SVG_CONSERVATIVE_FALLBACK_PX
            val rootTag = readRootSvgTag(source)
            val (intrinsicW, intrinsicH) = parseSvgDimensions(rootTag.content)

            if (rootTag.isComplete && intrinsicW != null && intrinsicH != null) {
                val srcW = intrinsicW.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                val srcH = intrinsicH.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                val (dstW, dstH) = DecodeUtils.computeDstSize(
                    srcWidth = srcW,
                    srcHeight = srcH,
                    targetSize = options.size,
                    scale = options.scale,
                    maxSize = options.maxBitmapSize,
                )
                val multiplier = DecodeUtils.computeSizeMultiplier(
                    srcWidth = srcW.toDouble(),
                    srcHeight = srcH.toDouble(),
                    dstWidth = dstW.toDouble(),
                    dstHeight = dstH.toDouble(),
                    scale = options.scale,
                )
                return knownSvgEstimate(
                    width = ceil(srcW * multiplier).toLong(),
                    height = ceil(srcH * multiplier).toLong(),
                    scale = options.scale,
                )
            }

            val hasUnparsed = hasUnparsedNonPercentDim(rootTag.content, intrinsicW, intrinsicH)
            val hasUnknownIntrinsicAspect = !rootTag.isComplete || hasUnparsed
            if (options.scale == Scale.FILL && hasUnknownIntrinsicAspect) {
                return null
            }

            val hasKnownDims = !hasUnknownIntrinsicAspect
            val (rawW, rawH) = when {
                widthPx != null && heightPx != null -> widthPx to heightPx
                widthPx != null -> widthPx to if (hasKnownDims) intrinsicH ?: widthPx else conservativeH
                heightPx != null -> (if (hasKnownDims) intrinsicW ?: heightPx else conservativeW) to heightPx
                intrinsicW != null -> intrinsicW to if (hasKnownDims) intrinsicW else conservativeH
                intrinsicH != null -> (if (hasKnownDims) intrinsicH else conservativeW) to intrinsicH
                hasUnknownIntrinsicAspect -> conservativeW to conservativeH
                else -> SVG_DEFAULT_SIZE_PX to SVG_DEFAULT_SIZE_PX
            }

            val w = rawW.coerceAtLeast(1L).coerceAtMost(maxW)
            val h = rawH.coerceAtLeast(1L).coerceAtMost(maxH)
            return knownSvgEstimate(w, h, options.scale)
        }

        private fun knownSvgEstimate(width: Long, height: Long, scale: Scale): PreflightEstimate.Known? {
            if (width <= 0L || height <= 0L) return null
            val pixels = safeMultiply(width, height) ?: return null
            val peakBytes = safeMultiply(pixels, SVG_BYTES_PER_PIXEL) ?: return null
            val maxEdge = controllingEdgePx(width, height, scale)
            return PreflightEstimate.Known(peakBytes = peakBytes, maxEdgePx = maxEdge)
        }

        private fun controllingEdgePx(width: Long, height: Long, scale: Scale): Int {
            val edge = if (scale == Scale.FILL) minOf(width, height) else maxOf(width, height)
            return edge.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        }

        private fun readSvgHeader(source: BufferedSource): String {
            val peek = source.peek()
            peek.request(SVG_HEADER_PEEK_BYTES)
            val count = minOf(peek.buffer.size, SVG_HEADER_PEEK_BYTES)
            return peek.buffer.clone().readUtf8(count)
        }

        private fun readRootSvgTag(source: BufferedSource): RootSvgTag {
            val peek = source.peek()
            var scanned = 0L
            var inComment = false
            var commentDashes = 0
            var inSvgTag = false
            var quote = 0
            val tagBytes = ByteArrayOutputStream()

            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                if (!peek.request(1L)) break
                val remaining = SVG_ROOT_TAG_MAX_SCAN_BYTES - scanned
                if (inComment) {
                    val b = peek.readByte().toInt() and 0xFF
                    scanned++
                    if (b == '-'.code) {
                        commentDashes++
                    } else if (b == '>'.code && commentDashes >= 2) {
                        inComment = false
                        commentDashes = 0
                    } else {
                        commentDashes = 0
                    }
                    continue
                }
                if (inSvgTag) {
                    val b = peek.readByte().toInt() and 0xFF
                    scanned++
                    tagBytes.write(b)
                    if (quote != 0) {
                        if (b == quote) quote = 0
                    } else if (b == '"'.code || b == '\''.code) {
                        quote = b
                    } else if (b == '>'.code) {
                        return RootSvgTag(
                            content = String(tagBytes.toByteArray(), Charsets.UTF_8),
                            isComplete = true,
                        )
                    }
                    continue
                }
                val available = minOf(peek.buffer.size, remaining)
                val ltIndex = peek.indexOf('<'.code.toByte(), 0L, available)
                if (ltIndex < 0L) {
                    peek.skip(available)
                    scanned += available
                    continue
                }
                if (ltIndex > 0L) {
                    peek.skip(ltIndex)
                    scanned += ltIndex
                }
                val lookaheadLen = minOf(5L, SVG_ROOT_TAG_MAX_SCAN_BYTES - scanned)
                peek.request(lookaheadLen)
                val bufLen = minOf(peek.buffer.size, lookaheadLen).toInt()
                if (bufLen >= 4 && isXmlCommentStart(peek.buffer)) {
                    peek.skip(4L)
                    scanned += 4L
                    inComment = true
                    commentDashes = 0
                    continue
                }
                if (bufLen >= 5 && isSvgTagStart(peek.buffer)) {
                    inSvgTag = true
                    val prefix = peek.readByteArray(4L)
                    scanned += 4L
                    tagBytes.write(prefix)
                    continue
                }
                peek.skip(1L)
                scanned++
            }
            return RootSvgTag(
                content = if (inSvgTag) String(tagBytes.toByteArray(), Charsets.UTF_8) else "",
                isComplete = false,
            )
        }

        private fun isXmlCommentStart(buffer: Buffer): Boolean {
            if (buffer[1L] != '!'.code.toByte()) return false
            if (buffer[2L] != '-'.code.toByte()) return false
            return buffer[3L] == '-'.code.toByte()
        }

        private fun isSvgTagStart(buffer: Buffer): Boolean {
            val b1 = buffer[1L].toInt() and 0xFF
            val b2 = buffer[2L].toInt() and 0xFF
            val b3 = buffer[3L].toInt() and 0xFF
            val b4 = buffer[4L].toInt() and 0xFF
            if (b1 != 's'.code && b1 != 'S'.code) return false
            if (b2 != 'v'.code && b2 != 'V'.code) return false
            if (b3 != 'g'.code && b3 != 'G'.code) return false
            val c4 = b4.toChar()
            return c4 == '>' || c4 == '/' || c4 == ' ' || c4 == '\t' || c4 == '\n' || c4 == '\r'
        }

        private fun hasUnparsedNonPercentDim(rootSvgTag: String, intrinsicW: Long?, intrinsicH: Long?): Boolean {
            val rawW = SVG_WIDTH_ATTR_REGEX.find(rootSvgTag)?.groupValues?.get(1)
            val rawH = SVG_HEIGHT_ATTR_REGEX.find(rootSvgTag)?.groupValues?.get(1)
            val unparsedW = intrinsicW == null && rawW != null && rawW.isNotEmpty() && !rawW.endsWith("%")
            val unparsedH = intrinsicH == null && rawH != null && rawH.isNotEmpty() && !rawH.endsWith("%")
            return unparsedW || unparsedH
        }

        private fun parseSvgDimensions(rootSvgTag: String): Pair<Long?, Long?> {
            val viewBox = SVG_VIEWBOX_REGEX.find(rootSvgTag)
            val vbWidth = parsePositiveCeil(viewBox?.groupValues?.get(1))
            val vbHeight = parsePositiveCeil(viewBox?.groupValues?.get(2))
            if (vbWidth != null && vbHeight != null) return vbWidth to vbHeight
            val widthMatch = SVG_WIDTH_REGEX.find(rootSvgTag)
            val heightMatch = SVG_HEIGHT_REGEX.find(rootSvgTag)
            val width = parseSvgLengthPx(widthMatch?.groupValues?.get(1), widthMatch?.groupValues?.get(2))
            val height = parseSvgLengthPx(heightMatch?.groupValues?.get(1), heightMatch?.groupValues?.get(2))
            return width to height
        }

        private fun parseSvgLengthPx(raw: String?, unit: String?): Long? {
            val parsed = raw?.toDoubleOrNull() ?: return null
            val px = when (unit?.lowercase()) {
                null, "", "px" -> parsed
                "in" -> parsed * 96.0
                "cm" -> parsed * 96.0 / 2.54
                "mm" -> parsed * 96.0 / 25.4
                "pt" -> parsed * 96.0 / 72.0
                "pc" -> parsed * 16.0
                else -> return null
            }
            val rounded = ceil(px).toLong()
            return rounded.takeIf { it > 0L }
        }

        private fun parsePositiveCeil(raw: String?): Long? {
            val parsed = raw?.toDoubleOrNull() ?: return null
            val rounded = ceil(parsed).toLong()
            return rounded.takeIf { it > 0L }
        }

        @Suppress("DEPRECATION")
        private fun Bitmap.Config.bytesPerPixel(): Long = when {
            this == Bitmap.Config.ALPHA_8 -> 1L
            this == Bitmap.Config.RGB_565 -> 2L
            this == Bitmap.Config.ARGB_4444 -> 2L
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && this == Bitmap.Config.RGBA_F16 -> 8L
            else -> 4L
        }

        private fun safeMultiply(a: Long, b: Long): Long? {
            if (a <= 0L || b <= 0L) return null
            if (a > Long.MAX_VALUE / b) return null
            return a * b
        }
    }
}
