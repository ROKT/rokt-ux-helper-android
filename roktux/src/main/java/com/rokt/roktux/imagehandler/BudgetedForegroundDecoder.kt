package com.rokt.roktux.imagehandler

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import coil3.BitmapImage
import coil3.Image
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.decode.DecodeResult
import coil3.decode.DecodeUtils
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.request.bitmapConfig
import coil3.request.maxBitmapSize
import coil3.size.Dimension
import coil3.size.Precision
import coil3.size.Scale
import coil3.svg.SvgDecoder
import coil3.util.component1
import coil3.util.component2
import okio.Buffer
import okio.BufferedSource
import okio.ByteString
import okio.ByteString.Companion.toByteString
import okio.ForwardingSource
import okio.Source
import okio.buffer
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.lang.ref.WeakReference
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CharsetDecoder
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.WeakHashMap
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.ceil
import java.nio.Buffer as NioBuffer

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
        var prologGuarded = BudgetedForegroundDecoder.wrapWithStreamingSvgPrologGuard(result)
        val rootGuarded = BudgetedForegroundDecoder.wrapWithStreamingSingleRootSvgGuard(prologGuarded.fetchResult)
        var jpegGuarded = BudgetedForegroundDecoder.wrapWithStreamingJpegPrimaryOnlySource(rootGuarded.fetchResult)
        var delegate = delegateFactory?.create(jpegGuarded, effectiveOptions, imageLoader)
            ?: imageLoader.components.newDecoder(jpegGuarded, effectiveOptions, imageLoader)?.first
            ?: return null
        if (prologGuarded.guard == null && delegate is SvgDecoder) {
            prologGuarded = BudgetedForegroundDecoder.wrapWithStreamingSvgPrologGuard(result, forceGuard = true)
            jpegGuarded = prologGuarded.fetchResult
            delegate = delegateFactory?.create(jpegGuarded, effectiveOptions, imageLoader)
                ?: imageLoader.components.newDecoder(jpegGuarded, effectiveOptions, imageLoader)?.first
                ?: return null
        }
        return BudgetedForegroundDecoder(
            result = jpegGuarded,
            options = effectiveOptions,
            delegate = delegate,
            budget = budget,
            leaseOwner = leaseOwner,
            svgPrologGuard = prologGuarded.guard,
            svgRootGuard = rootGuarded.guard,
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
    private val svgPrologGuard: SvgPrologGuard? = null,
    private val svgRootGuard: SvgPrologGuard? = null,
) : Decoder {
    override suspend fun decode(): DecodeResult? {
        if (svgPrologGuard?.rejected == true) {
            throw IOException(svgPrologGuard.rejectionMessage)
        }
        svgPrologGuard?.arm()
        val source = result.source.source()
        if (svgPrologGuard != null || isSvgSource(result.mimeType, source)) {
            if (svgPrologGuard != null) {
                source.peek().request(SVG_HEADER_PEEK_BYTES)
                if (svgPrologGuard.rejected) {
                    throw IOException(svgPrologGuard.rejectionMessage)
                }
            } else {
                when (inspectSvgGuardPrefix(result.mimeType, source)) {
                    SvgGuardVerdict.DISALLOWED_PROLOG -> throw IOException(SVG_DOCTYPE_ERROR_MESSAGE)
                    SvgGuardVerdict.DISALLOWED_EMBEDDED_IMAGE -> throw IOException(SVG_EMBEDDED_IMAGE_ERROR_MESSAGE)
                    SvgGuardVerdict.DISALLOWED_MARKUP -> throw IOException(SVG_INVALID_MARKUP_ERROR_MESSAGE)
                    SvgGuardVerdict.CLEAN, SvgGuardVerdict.INCOMPLETE -> Unit
                }
            }
        }

        val preflight = preflightEstimator(result, options)
        if (preflight is PreflightEstimate.Unbounded) {
            throw DecodedImageBudgetExceededException(
                message = "Unable to bound decoded foreground image size before allocation",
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
            if (svgPrologGuard?.rejected == true && t !is IOException) {
                throw IOException(svgPrologGuard.rejectionMessage, t)
            }
            if (svgRootGuard?.rejected == true && t !is IOException) {
                throw IOException("Multiple root SVG elements are not supported", t)
            }
            throw t
        }
        if (svgPrologGuard?.rejected == true) {
            lease?.close()
            throw IOException(svgPrologGuard.rejectionMessage)
        }
        if (svgRootGuard?.rejected == true) {
            lease?.close()
            throw IOException("Multiple root SVG elements are not supported")
        }
        if (decoded == null) {
            lease?.close()
            return null
        }

        val image = decoded.image
        val identity: Any = (image as? BitmapImage)?.bitmap ?: image
        val measuredBytes = decodedImageRetainedBytes(image)
        if (measuredBytes == null) {
            lease?.close()
            throw DecodedImageBudgetExceededException(
                message = "Unable to weigh decoded foreground image allocation",
                exceedsTotalAllowance = true,
            )
        }
        val actualBytes = measuredBytes.coerceAtLeast(1L)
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

        /** Recognized image whose decoded allocation cannot be bounded safely before decoding. */
        data object Unbounded : PreflightEstimate
    }

    internal enum class SvgPrologVerdict {
        CLEAN,
        DISALLOWED,
        INCOMPLETE,
    }

    internal enum class SvgGuardVerdict {
        CLEAN,
        INCOMPLETE,
        DISALLOWED_PROLOG,
        DISALLOWED_EMBEDDED_IMAGE,
        DISALLOWED_MARKUP,
    }

    internal interface SvgPrologGuard {
        val rejected: Boolean
        val rejectionMessage: String
            get() = SVG_DOCTYPE_ERROR_MESSAGE

        fun arm() {}
    }

    internal data class GuardedSvgResult(val fetchResult: SourceFetchResult, val guard: SvgPrologGuard? = null)

    private enum class SingleRootScanResult {
        SINGLE_ROOT,
        MULTI_OR_INVALID,
        INCOMPLETE,
    }

    private data class RootSvgTag(
        val content: String,
        val isComplete: Boolean,
        val doctypeEntities: Map<String, String?> = emptyMap(),
        val isSvgCandidate: Boolean = content.isNotEmpty(),
        val bodyStartOffset: Long = -1L,
        val isSelfClosing: Boolean = false,
    )

    private data class SvgStartTagResult(val tag: RootSvgTag, val scanned: Long, val isSelfClosing: Boolean)

    private data class XmlElementStartTagResult(val scanned: Long, val name: ByteString, val isSelfClosing: Boolean)

    private data class DoctypeSkipResult(val scanned: Long, val doctypeEntities: Map<String, String?> = emptyMap())

    private data class XmlDeclParseResult(val scanned: Long, val isSafe: Boolean)

    private data class ParsedSvgAttributes(val attributes: Map<String, String>, val isWellFormed: Boolean)

    private data class SvgParsedDimensions(
        val width: Double?,
        val height: Double?,
        val altWidth: Double? = null,
        val altHeight: Double? = null,
        val hasUnparsed: Boolean,
        val hasAmbiguousSizing: Boolean = false,
    )

    internal companion object {
        private const val SVG_MIME_TYPE = "image/svg+xml"
        private const val SVG_NAMESPACE_URI = "http://www.w3.org/2000/svg"
        private const val XML_RESERVED_PREFIX = "xml"
        private const val XML_NAMESPACE_URI = "http://www.w3.org/XML/1998/namespace"
        private val SAFE_SINGLE_BYTE_SVG_CHARSETS = setOf(
            "iso-8859-1",
            "iso-8859-2",
            "iso-8859-3",
            "iso-8859-4",
            "iso-8859-5",
            "iso-8859-6",
            "iso-8859-7",
            "iso-8859-8",
            "iso-8859-8-i",
            "iso-8859-9",
            "iso-8859-10",
            "iso-8859-11",
            "iso-8859-13",
            "iso-8859-14",
            "iso-8859-15",
            "iso-8859-16",
            "tis-620",
            "windows-1250",
            "windows-1251",
            "windows-1252",
            "windows-1253",
            "windows-1254",
            "windows-1255",
            "windows-1256",
            "windows-1257",
            "windows-1258",
        )
        private val SAFE_STATELESS_PROLOG_SVG_CHARSETS = setOf(
            "koi8-r",
            "koi8-u",
            "ibm866",
            "macintosh",
            "x-macroman",
            "x-mac-cyrillic",
            "shift_jis",
            "windows-31j",
            "euc-jp",
            "euc-kr",
            "gb2312",
            "gbk",
            "gb18030",
            "big5",
            "big5-hkscs",
        )
        private val XML_PREDEFINED_ENTITIES = setOf("amp", "lt", "gt", "quot", "apos")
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
        internal const val SVG_DOCTYPE_ERROR_MESSAGE = "SVG DOCTYPE and ENTITY declarations are not supported"
        internal const val SVG_EMBEDDED_IMAGE_ERROR_MESSAGE = "SVG embedded image elements are not supported"
        internal const val SVG_INVALID_MARKUP_ERROR_MESSAGE = "Invalid SVG markup"
        private const val SVG_INVALID_GZIP_ERROR_MESSAGE = "Invalid compressed SVG stream"
        internal const val SVG_HEADER_PEEK_BYTES = 8192L
        private const val SVG_ROOT_TAG_MAX_SCAN_BYTES = 262_144L
        internal const val SVG_GZIP_MAX_INFLATED_BYTES = 4L * 1024L * 1024L
        internal const val SVG_GZIP_INFLATED_SIZE_EXCEEDED_MESSAGE =
            "Gzip-compressed SVG exceeds maximum inflated size"
        private const val SVG_DOCTYPE_KEYWORD = "DOCTYPE"
        private const val SVG_IMAGE_TAG_NAME = "image"
        private const val SVG_CDATA_PREFIX = "[CDATA["
        private const val SVG_XMLNS_ATTR = "xmlns"
        private const val SVG_XMLNS_PREFIX = "xmlns:"
        private const val SVG_MAX_ELEMENT_DEPTH = 8192
        private const val SVG_MAX_QNAME_CHARS = 1024
        private const val SVG_MAX_NS_ATTR_CHARS = 1024
        private const val SVG_MAX_PENDING_NS_BINDINGS = 256
        internal const val SVG_MAX_RETAINED_NS_CHARS = 65_536
        private const val SVG_MAX_XML_DECL_CHARS = 1024
        private const val SVG_BYTES_PER_PIXEL = 4L
        private const val SVG_DEFAULT_SIZE_PX = 512L
        private const val SVG_CONSERVATIVE_FALLBACK_PX = 4096L
        private const val SVG_NUMBER_PATTERN = """[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]+)?"""
        private const val SVG_VIEWBOX_SEP = """(?:\s*,\s*|\s+)"""
        private const val SVG_VIEWBOX_PAIR = "($SVG_NUMBER_PATTERN)$SVG_VIEWBOX_SEP($SVG_NUMBER_PATTERN)"
        private val SVG_VIEWBOX_VALUE_REGEX = Regex("^$SVG_VIEWBOX_PAIR$SVG_VIEWBOX_SEP$SVG_VIEWBOX_PAIR$")
        private val SVG_LENGTH_VALUE_REGEX = Regex(
            "^($SVG_NUMBER_PATTERN)\\s*(px|in|cm|mm|pt|pc)?$",
            RegexOption.IGNORE_CASE,
        )
        private val SVG_PERCENT_VALUE_REGEX = Regex("^($SVG_NUMBER_PATTERN)%$")
        private val guardedSvgPrologSources = WeakHashMap<BufferedSource, SvgPrologGuard>()

        internal fun isSvgSource(mimeType: String?, source: BufferedSource): Boolean {
            if (hasRasterBounds(source)) return false
            if (isSvgMimeType(mimeType)) return true
            if (isSvg(mimeType, source)) return true
            val peek = source.peek()
            val normalized = normalizeSvgPrefixForSniff(peek) ?: return false
            return normalized !== peek && isSvg(null, normalized)
        }

        internal fun peekSvgIntrinsicSizePx(
            mimeType: String?,
            source: BufferedSource,
            preferViewBox: Boolean = false,
        ): Pair<Int, Int>? {
            if (!isSvg(mimeType, source) || !hasSafeSvgMimeCharset(mimeType)) return null
            val rootTag = readRootSvgTag(source, verifySingleRoot = false)
            val dims = parseSvgDimensions(rootTag)
            if (!rootTag.isComplete || dims.hasUnparsed) return null
            if (!preferViewBox && dims.hasAmbiguousSizing) return null
            val width = dims.width ?: return null
            val height = dims.height ?: return null
            if (!width.isFinite() || width <= 0.0 || width > Int.MAX_VALUE.toDouble()) return null
            if (!height.isFinite() || height <= 0.0 || height > Int.MAX_VALUE.toDouble()) return null
            return ceil(width).toInt().coerceAtLeast(1) to ceil(height).toInt().coerceAtLeast(1)
        }

        internal fun peekSvgIntrinsicMaxEdgePx(mimeType: String?, source: BufferedSource): Int {
            val (width, height) = peekSvgIntrinsicSizePx(mimeType, source) ?: return 0
            return maxOf(width, height)
        }

        internal fun wrapWithStreamingSvgPrologGuard(
            result: SourceFetchResult,
            maxRetainedNamespaceChars: Int = SVG_MAX_RETAINED_NS_CHARS,
            forceGuard: Boolean = false,
        ): GuardedSvgResult {
            val source = result.source.source()
            val existingGuard = if (source is Buffer) {
                null
            } else {
                synchronized(guardedSvgPrologSources) { guardedSvgPrologSources[source] }
            }
            if (existingGuard != null) {
                return GuardedSvgResult(fetchResult = result, guard = existingGuard)
            }
            if (!forceGuard && !isSvgSource(result.mimeType, source)) return GuardedSvgResult(result)
            val guardSource = SvgPrologGuardSource(source, maxRetainedNamespaceChars)
            val guarded = guardSource.buffer()
            val guardedRef = WeakReference(guarded)
            guardSource.onClose = {
                guardedRef.get()?.let { key ->
                    synchronized(guardedSvgPrologSources) {
                        guardedSvgPrologSources.remove(key)
                    }
                }
            }
            synchronized(guardedSvgPrologSources) {
                guardedSvgPrologSources[guarded] = guardSource
            }
            return GuardedSvgResult(
                fetchResult = SourceFetchResult(
                    source = ImageSource(source = guarded, fileSystem = result.source.fileSystem),
                    mimeType = result.mimeType,
                    dataSource = result.dataSource,
                ),
                guard = guardSource,
            )
        }

        internal fun wrapWithStreamingSingleRootSvgGuard(result: SourceFetchResult): GuardedSvgResult {
            val source = result.source.source()
            if (!isSvgSource(result.mimeType, source)) return GuardedSvgResult(result)
            if (!hasSafeSvgMimeCharset(result.mimeType)) return GuardedSvgResult(result)
            val rootTag = readRootSvgTag(source)
            if (rootTag.bodyStartOffset < 0L) return GuardedSvgResult(result)
            val guardSource = SingleRootSvgGuardSource(source, rootTag.bodyStartOffset, rootTag.isSelfClosing)
            val guarded = guardSource.buffer()
            return GuardedSvgResult(
                fetchResult = SourceFetchResult(
                    source = ImageSource(source = guarded, fileSystem = result.source.fileSystem),
                    mimeType = result.mimeType,
                    dataSource = result.dataSource,
                ),
                guard = guardSource,
            )
        }

        internal fun wrapWithStreamingJpegPrimaryOnlySource(result: SourceFetchResult): SourceFetchResult {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return result
            val source = result.source.source()
            val peek = source.peek()
            if (!peek.request(2L)) return result
            val b0 = peek.buffer[0L].toInt() and 0xFF
            val b1 = peek.buffer[1L].toInt() and 0xFF
            if (b0 != 0xFF || b1 != 0xD8) return result
            val guarded = JpegPrimaryOnlySource(source).buffer()
            return SourceFetchResult(
                source = ImageSource(source = guarded, fileSystem = result.source.fileSystem),
                mimeType = result.mimeType,
                dataSource = result.dataSource,
            )
        }

        private class JpegPrimaryOnlySource(delegate: Source) : ForwardingSource(delegate) {
            private enum class State {
                START_0,
                START_1,
                HEADER_SEEK_FF,
                HEADER_MARKER,
                SEG_LEN_HI,
                SEG_LEN_LO,
                SEG_PAYLOAD,
                SCAN_DATA,
                SCAN_MARKER,
            }

            private var state = State.START_0
            private var segLenHi = 0
            private var skipRemaining = 0
            private var afterSegmentInScan = false
            private var eofReached = false

            override fun read(sink: Buffer, byteCount: Long): Long {
                if (eofReached) return -1L
                if (byteCount <= 0L) return 0L
                val temp = Buffer()
                val read = super.read(temp, minOf(byteCount, 8192L))
                if (read == -1L) {
                    eofReached = true
                    return -1L
                }
                if (read == 0L) return 0L
                val bytes = temp.readByteArray(read)
                var emitCount = bytes.size
                for (i in bytes.indices) {
                    advance(bytes[i].toInt() and 0xFF)
                    if (eofReached) {
                        emitCount = i + 1
                        break
                    }
                }
                sink.write(bytes, 0, emitCount)
                return emitCount.toLong()
            }

            private fun advance(b: Int) {
                when (state) {
                    State.START_0 -> {
                        if (b == 0xFF) state = State.START_1 else eofReached = true
                    }

                    State.START_1 -> {
                        if (b == 0xD8) state = State.HEADER_SEEK_FF else eofReached = true
                    }

                    State.HEADER_SEEK_FF -> {
                        if (b == 0xFF) state = State.HEADER_MARKER
                    }

                    State.HEADER_MARKER -> when {
                        b == 0xFF -> Unit

                        b == 0x00 || b == 0x01 || b in 0xD0..0xD8 -> state = State.HEADER_SEEK_FF

                        b == 0xD9 -> eofReached = true

                        b == 0xDA -> {
                            afterSegmentInScan = true
                            state = State.SEG_LEN_HI
                        }

                        else -> {
                            afterSegmentInScan = false
                            state = State.SEG_LEN_HI
                        }
                    }

                    State.SEG_LEN_HI -> {
                        segLenHi = b
                        state = State.SEG_LEN_LO
                    }

                    State.SEG_LEN_LO -> {
                        val segLen = (segLenHi shl 8) or b
                        if (segLen < 2) {
                            eofReached = true
                        } else {
                            skipRemaining = segLen - 2
                            state = if (skipRemaining == 0) {
                                if (afterSegmentInScan) State.SCAN_DATA else State.HEADER_SEEK_FF
                            } else {
                                State.SEG_PAYLOAD
                            }
                        }
                    }

                    State.SEG_PAYLOAD -> {
                        skipRemaining--
                        if (skipRemaining <= 0) {
                            state = if (afterSegmentInScan) State.SCAN_DATA else State.HEADER_SEEK_FF
                        }
                    }

                    State.SCAN_DATA -> {
                        if (b == 0xFF) state = State.SCAN_MARKER
                    }

                    State.SCAN_MARKER -> when {
                        b == 0xFF -> Unit

                        b == 0x00 || b == 0x01 || b in 0xD0..0xD8 -> state = State.SCAN_DATA

                        b == 0xD9 -> eofReached = true

                        b == 0xDA -> {
                            afterSegmentInScan = true
                            state = State.SEG_LEN_HI
                        }

                        else -> {
                            afterSegmentInScan = false
                            state = State.SEG_LEN_HI
                        }
                    }
                }
            }
        }

        @Suppress("UNUSED_PARAMETER")
        internal fun inspectSvgPrologPrefix(mimeType: String?, source: BufferedSource): SvgPrologVerdict {
            val scanner = SvgPrologScanner()
            return when (
                scanSvgPrefix(
                    source = source,
                    feed = { ch ->
                        when (scanner.feed(ch)) {
                            SvgPrologVerdict.CLEAN -> SvgGuardVerdict.CLEAN
                            SvgPrologVerdict.DISALLOWED -> SvgGuardVerdict.DISALLOWED_PROLOG
                            SvgPrologVerdict.INCOMPLETE -> SvgGuardVerdict.INCOMPLETE
                        }
                    },
                    onEof = {
                        when (scanner.finishOnEof()) {
                            SvgPrologVerdict.CLEAN -> SvgGuardVerdict.CLEAN
                            SvgPrologVerdict.DISALLOWED -> SvgGuardVerdict.DISALLOWED_PROLOG
                            SvgPrologVerdict.INCOMPLETE -> SvgGuardVerdict.INCOMPLETE
                        }
                    },
                    onUtf16Detected = { scanner.isUtf16 = it },
                    onUtf8BomDetected = { scanner.hasUtf8Bom = it },
                    declaredCharset = { scanner.declaredCharset },
                    isPrologDone = { false },
                )
            ) {
                SvgGuardVerdict.CLEAN -> SvgPrologVerdict.CLEAN

                SvgGuardVerdict.INCOMPLETE -> SvgPrologVerdict.INCOMPLETE

                SvgGuardVerdict.DISALLOWED_PROLOG,
                SvgGuardVerdict.DISALLOWED_EMBEDDED_IMAGE,
                SvgGuardVerdict.DISALLOWED_MARKUP,
                -> SvgPrologVerdict.DISALLOWED
            }
        }

        @Suppress("UNUSED_PARAMETER")
        internal fun inspectSvgGuardPrefix(
            mimeType: String?,
            source: BufferedSource,
            maxRetainedNamespaceChars: Int = SVG_MAX_RETAINED_NS_CHARS,
        ): SvgGuardVerdict {
            val scanner = SvgStreamGuardScanner(maxRetainedNamespaceChars)
            return scanSvgPrefix(
                source = source,
                feed = scanner::feed,
                onEof = scanner::finishOnEof,
                onUtf16Detected = scanner::setUtf16,
                onUtf8BomDetected = scanner::setUtf8Bom,
                declaredCharset = { scanner.declaredCharset },
                isPrologDone = { scanner.prologDone },
            )
        }

        private fun scanSvgPrefix(
            source: BufferedSource,
            feed: (Char) -> SvgGuardVerdict,
            onEof: () -> SvgGuardVerdict,
            onUtf16Detected: (Boolean) -> Unit,
            onUtf8BomDetected: (Boolean) -> Unit,
            declaredCharset: () -> Charset?,
            isPrologDone: () -> Boolean,
        ): SvgGuardVerdict {
            val peek = source.peek()
            val byteDecoder = SvgNonUtf16ByteDecoder(feed, declaredCharset, isPrologDone)
            if (isGzipPrefix(peek)) {
                return inspectGzipSvgPrefix(peek, feed, onEof, onUtf16Detected, onUtf8BomDetected, byteDecoder)
            }
            if (hasUnsupportedXmlEncodingPrefix(peek)) return SvgGuardVerdict.DISALLOWED_PROLOG
            val utf16Charset = detectUtf16Charset(peek)
            onUtf16Detected(utf16Charset != null)
            return if (utf16Charset != null) {
                inspectUtf16SvgPrefix(peek, utf16Charset, feed, onEof)
            } else {
                inspectUtf8SvgPrefix(peek, onEof, onUtf8BomDetected, byteDecoder)
            }
        }

        private fun normalizeSvgPrefixForSniff(peek: BufferedSource): BufferedSource? {
            val decompressed = if (isGzipPrefix(peek)) {
                readSmallGzipPrefixForSniff(peek) ?: return null
            } else {
                peek
            }
            if (hasUnsupportedXmlEncodingPrefix(decompressed)) return null
            val utf16Charset = detectUtf16Charset(decompressed) ?: return decompressed
            val bytes = readPrefixBytes(decompressed, SVG_HEADER_PEEK_BYTES.toInt())
            val offset = utf16BomLength(bytes)
            return Buffer().writeUtf8(String(bytes, offset, bytes.size - offset, utf16Charset))
        }

        private fun readSmallGzipPrefixForSniff(peek: BufferedSource): Buffer? {
            val out = Buffer()
            var remaining = SVG_HEADER_PEEK_BYTES.toInt()
            var totalCompressed = 0L
            val input = peek.inputStream()
            val chunk = ByteArray(2048)
            IncrementalGzipDecoder(maxHeaderBytes = SVG_HEADER_PEEK_BYTES).use { decoder ->
                while (remaining > 0 && totalCompressed < SVG_HEADER_PEEK_BYTES) {
                    val toRead = minOf(chunk.size.toLong(), SVG_HEADER_PEEK_BYTES - totalCompressed).toInt()
                    val read = input.read(chunk, 0, toRead)
                    if (read <= 0) {
                        return if (decoder.isAtCleanMemberBoundary() || out.size > 0L) out else null
                    }
                    totalCompressed += read.toLong()
                    val status = decoder.feed(chunk, 0, read) { inflated, length ->
                        val toWrite = minOf(length, remaining)
                        out.write(inflated, 0, toWrite)
                        remaining -= toWrite
                        remaining > 0
                    }
                    when (status) {
                        IncrementalGzipDecoder.FeedStatus.CONTINUE -> Unit

                        IncrementalGzipDecoder.FeedStatus.STOPPED,
                        IncrementalGzipDecoder.FeedStatus.ENDED,
                        -> return out

                        IncrementalGzipDecoder.FeedStatus.INVALID -> return if (out.size > 0L) out else null
                    }
                }
            }
            return out
        }

        private fun inspectGzipSvgPrefix(
            peek: BufferedSource,
            feed: (Char) -> SvgGuardVerdict,
            onEof: () -> SvgGuardVerdict,
            onUtf16Detected: (Boolean) -> Unit,
            onUtf8BomDetected: (Boolean) -> Unit,
            byteDecoder: SvgNonUtf16ByteDecoder,
        ): SvgGuardVerdict {
            val input = peek.inputStream()
            val chunk = ByteArray(4096)
            var totalCompressed = 0L
            var totalOut = 0L
            val initBuf = ByteArray(4)
            var initLen = 0
            var headerChecked = false
            var utf16Charset: Charset? = null
            var utf16PendingByte = -1
            var decidedVerdict = SvgGuardVerdict.INCOMPLETE

            fun checkHeaderAndFeedInit(): SvgGuardVerdict {
                headerChecked = true
                val probe = Buffer().write(initBuf, 0, initLen)
                if (hasUnsupportedXmlEncodingPrefix(probe)) return SvgGuardVerdict.DISALLOWED_PROLOG
                utf16Charset = detectUtf16Charset(probe)
                onUtf16Detected(utf16Charset != null)
                val start = if (utf16Charset != null) {
                    utf16BomLength(initBuf, initLen)
                } else if (hasUtf8BomBytes(initBuf, initLen)) {
                    onUtf8BomDetected(true)
                    3
                } else {
                    0
                }
                val charset = utf16Charset
                return if (charset != null) {
                    val (v, pending) = feedUtf16Bytes(feed, initBuf, start, initLen, charset, utf16PendingByte)
                    utf16PendingByte = pending
                    v
                } else {
                    byteDecoder.feed(initBuf, start, initLen)
                }
            }

            fun finishCleanGzipEof(): SvgGuardVerdict {
                if (!headerChecked && initLen > 0) {
                    val initVerdict = checkHeaderAndFeedInit()
                    if (initVerdict != SvgGuardVerdict.INCOMPLETE) return initVerdict
                }
                val flushVerdict = byteDecoder.finishOnEof()
                if (flushVerdict != SvgGuardVerdict.INCOMPLETE) return flushVerdict
                return onEof()
            }

            IncrementalGzipDecoder(maxHeaderBytes = SVG_ROOT_TAG_MAX_SCAN_BYTES).use { decoder ->
                while (totalCompressed < SVG_ROOT_TAG_MAX_SCAN_BYTES && totalOut < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                    val toRead = minOf(chunk.size.toLong(), SVG_ROOT_TAG_MAX_SCAN_BYTES - totalCompressed).toInt()
                    val read = input.read(chunk, 0, toRead)
                    if (read <= 0) {
                        return when {
                            decoder.isAtCleanMemberBoundary() -> finishCleanGzipEof()
                            decoder.isInHeader() -> SvgGuardVerdict.DISALLOWED_PROLOG
                            else -> SvgGuardVerdict.INCOMPLETE
                        }
                    }
                    totalCompressed += read.toLong()
                    val status = decoder.feed(chunk, 0, read) { inflated, length ->
                        val usable = minOf(length.toLong(), SVG_ROOT_TAG_MAX_SCAN_BYTES - totalOut).toInt()
                        if (usable <= 0) return@feed false
                        totalOut += usable.toLong()
                        val feedStart: Int
                        if (!headerChecked) {
                            val take = minOf(usable, initBuf.size - initLen)
                            System.arraycopy(inflated, 0, initBuf, initLen, take)
                            initLen += take
                            if (initLen < initBuf.size) return@feed totalOut < SVG_ROOT_TAG_MAX_SCAN_BYTES
                            val initVerdict = checkHeaderAndFeedInit()
                            if (initVerdict != SvgGuardVerdict.INCOMPLETE) {
                                decidedVerdict = initVerdict
                                return@feed false
                            }
                            feedStart = take
                        } else {
                            feedStart = 0
                        }
                        if (feedStart < usable) {
                            val charset = utf16Charset
                            val verdict = if (charset != null) {
                                val (v, pending) = feedUtf16Bytes(
                                    feed,
                                    inflated,
                                    feedStart,
                                    usable,
                                    charset,
                                    utf16PendingByte,
                                )
                                utf16PendingByte = pending
                                v
                            } else {
                                byteDecoder.feed(inflated, feedStart, usable)
                            }
                            if (verdict != SvgGuardVerdict.INCOMPLETE) {
                                decidedVerdict = verdict
                                return@feed false
                            }
                        }
                        totalOut < SVG_ROOT_TAG_MAX_SCAN_BYTES
                    }
                    when (status) {
                        IncrementalGzipDecoder.FeedStatus.CONTINUE -> Unit
                        IncrementalGzipDecoder.FeedStatus.STOPPED -> return decidedVerdict
                        IncrementalGzipDecoder.FeedStatus.INVALID -> return SvgGuardVerdict.DISALLOWED_PROLOG
                        IncrementalGzipDecoder.FeedStatus.ENDED -> return finishCleanGzipEof()
                    }
                }
            }
            return SvgGuardVerdict.INCOMPLETE
        }

        private fun inspectUtf16SvgPrefix(
            peek: BufferedSource,
            charset: Charset,
            feed: (Char) -> SvgGuardVerdict,
            onEof: () -> SvgGuardVerdict,
        ): SvgGuardVerdict {
            val input = peek.inputStream()
            val chunk = ByteArray(4096)
            var total = 0L
            var firstChunk = true
            var pendingByte = -1
            while (total < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                val toRead = minOf(chunk.size.toLong(), SVG_ROOT_TAG_MAX_SCAN_BYTES - total).toInt()
                val read = input.read(chunk, 0, toRead)
                if (read <= 0) return onEof()
                total += read.toLong()
                val start = if (firstChunk) {
                    firstChunk = false
                    utf16BomLength(chunk, read)
                } else {
                    0
                }
                val (verdict, pending) = feedUtf16Bytes(feed, chunk, start, read, charset, pendingByte)
                pendingByte = pending
                if (verdict != SvgGuardVerdict.INCOMPLETE) return verdict
            }
            return SvgGuardVerdict.INCOMPLETE
        }

        private fun inspectUtf8SvgPrefix(
            peek: BufferedSource,
            onEof: () -> SvgGuardVerdict,
            onUtf8BomDetected: (Boolean) -> Unit,
            byteDecoder: SvgNonUtf16ByteDecoder,
        ): SvgGuardVerdict {
            var scanned = 0L
            if (hasUtf8Bom(peek)) {
                onUtf8BomDetected(true)
                peek.skip(3L)
                scanned += 3L
            }
            val chunk = ByteArray(4096)
            val input = peek.inputStream()
            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                val toRead = minOf(chunk.size.toLong(), SVG_ROOT_TAG_MAX_SCAN_BYTES - scanned).toInt()
                val read = input.read(chunk, 0, toRead)
                if (read <= 0) {
                    val flushVerdict = byteDecoder.finishOnEof()
                    if (flushVerdict != SvgGuardVerdict.INCOMPLETE) return flushVerdict
                    return onEof()
                }
                scanned += read.toLong()
                val verdict = byteDecoder.feed(chunk, 0, read)
                if (verdict != SvgGuardVerdict.INCOMPLETE) return verdict
            }
            return SvgGuardVerdict.INCOMPLETE
        }

        private class SvgNonUtf16ByteDecoder(
            private val feedChar: (Char) -> SvgGuardVerdict,
            private val declaredCharset: () -> Charset?,
            private val isPrologDone: () -> Boolean,
        ) {
            private var decoder: CharsetDecoder? = null
            private var inBuf: ByteBuffer? = null
            private var outBuf: CharBuffer? = null
            private var ended = false

            fun feed(bytes: ByteArray, start: Int, end: Int): SvgGuardVerdict {
                var pos = start
                if (decoder == null) {
                    initDecoderIfReady()
                }
                while (pos < end && decoder == null) {
                    val verdict = feedChar((bytes[pos].toInt() and 0xFF).toChar())
                    pos++
                    if (verdict != SvgGuardVerdict.INCOMPLETE) return verdict
                    initDecoderIfReady()
                }
                val activeDecoder = decoder ?: return SvgGuardVerdict.INCOMPLETE
                val input = inBuf ?: return SvgGuardVerdict.INCOMPLETE
                val output = outBuf ?: return SvgGuardVerdict.INCOMPLETE
                while (pos < end) {
                    val toCopy = minOf(input.remaining(), end - pos)
                    input.put(bytes, pos, toCopy)
                    pos += toCopy
                    (input as NioBuffer).flip()
                    val verdict = drain(activeDecoder, input, output, endOfInput = false)
                    input.compact()
                    if (verdict != SvgGuardVerdict.INCOMPLETE) return verdict
                }
                return SvgGuardVerdict.INCOMPLETE
            }

            fun finishOnEof(): SvgGuardVerdict {
                if (ended) return SvgGuardVerdict.INCOMPLETE
                ended = true
                val activeDecoder = decoder ?: return SvgGuardVerdict.INCOMPLETE
                val input = inBuf ?: return SvgGuardVerdict.INCOMPLETE
                val output = outBuf ?: return SvgGuardVerdict.INCOMPLETE
                (input as NioBuffer).flip()
                val decodeVerdict = drain(activeDecoder, input, output, endOfInput = true)
                if (decodeVerdict != SvgGuardVerdict.INCOMPLETE) return decodeVerdict
                while (true) {
                    (output as NioBuffer).clear()
                    val flushResult = activeDecoder.flush(output)
                    (output as NioBuffer).flip()
                    while (output.hasRemaining()) {
                        val verdict = feedChar(output.get())
                        if (verdict != SvgGuardVerdict.INCOMPLETE) return verdict
                    }
                    if (flushResult.isOverflow) continue
                    break
                }
                return SvgGuardVerdict.INCOMPLETE
            }

            private fun initDecoderIfReady() {
                val targetCharset = declaredCharset() ?: if (isPrologDone()) Charsets.UTF_8 else null
                if (targetCharset != null) {
                    decoder = targetCharset.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPLACE)
                        .onUnmappableCharacter(CodingErrorAction.REPLACE)
                    inBuf = ByteBuffer.allocate(1024)
                    outBuf = CharBuffer.allocate(1024)
                }
            }

            private fun drain(
                activeDecoder: CharsetDecoder,
                input: ByteBuffer,
                output: CharBuffer,
                endOfInput: Boolean,
            ): SvgGuardVerdict {
                while (true) {
                    (output as NioBuffer).clear()
                    val result = activeDecoder.decode(input, output, endOfInput)
                    (output as NioBuffer).flip()
                    while (output.hasRemaining()) {
                        val verdict = feedChar(output.get())
                        if (verdict != SvgGuardVerdict.INCOMPLETE) return verdict
                    }
                    if (result.isOverflow) continue
                    return SvgGuardVerdict.INCOMPLETE
                }
            }
        }

        private fun feedUtf16Bytes(
            feed: (Char) -> SvgGuardVerdict,
            bytes: ByteArray,
            start: Int,
            end: Int,
            charset: Charset,
            initialPending: Int,
        ): Pair<SvgGuardVerdict, Int> {
            val littleEndian = charset == Charsets.UTF_16LE
            var pending = initialPending
            for (i in start until end) {
                val b = bytes[i].toInt() and 0xFF
                if (pending < 0) {
                    pending = b
                } else {
                    val codeUnit = if (littleEndian) (pending or (b shl 8)) else ((pending shl 8) or b)
                    pending = -1
                    val verdict = feed(codeUnit.toChar())
                    if (verdict != SvgGuardVerdict.INCOMPLETE) return verdict to -1
                }
            }
            return SvgGuardVerdict.INCOMPLETE to pending
        }

        private fun readPrefixBytes(peek: BufferedSource, maxBytes: Int): ByteArray {
            val raw = ByteArrayOutputStream()
            val input = peek.inputStream()
            val chunk = ByteArray(2048)
            var remaining = maxBytes
            while (remaining > 0) {
                val read = input.read(chunk, 0, minOf(chunk.size, remaining))
                if (read <= 0) break
                raw.write(chunk, 0, read)
                remaining -= read
            }
            return raw.toByteArray()
        }

        private fun utf16BomLength(bytes: ByteArray, length: Int = bytes.size): Int {
            if (length < 2) return 0
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            return if ((b0 == 0xFF && b1 == 0xFE) || (b0 == 0xFE && b1 == 0xFF)) 2 else 0
        }

        private fun hasUtf8BomBytes(bytes: ByteArray, length: Int = bytes.size): Boolean = length >= 3 &&
            (bytes[0].toInt() and 0xFF) == 0xEF &&
            (bytes[1].toInt() and 0xFF) == 0xBB &&
            (bytes[2].toInt() and 0xFF) == 0xBF

        private fun isGzipPrefix(peek: BufferedSource): Boolean {
            if (!peek.request(2L)) return false
            return (peek.buffer[0L].toInt() and 0xFF) == 0x1F &&
                (peek.buffer[1L].toInt() and 0xFF) == 0x8B
        }

        private class IncrementalGzipDecoder(
            private val maxHeaderBytes: Long,
            private val enforceHeaderCap: () -> Boolean = { true },
        ) : Closeable {
            enum class FeedStatus {
                CONTINUE,
                STOPPED,
                ENDED,
                INVALID,
            }

            private enum class State {
                HEADER_FIXED,
                HEADER_EXTRA_LEN,
                HEADER_EXTRA_DATA,
                HEADER_FNAME,
                HEADER_FCOMMENT,
                HEADER_FHCRC,
                PAYLOAD,
                TRAILER,
                NEXT_MEMBER_MAGIC,
                ENDED,
            }

            private val inflater = Inflater(true)
            private val inflateOut = ByteArray(4096)
            private val headerCrc = CRC32()
            private val payloadCrc = CRC32()
            private val trailerBuf = ByteArray(8)
            private var closed = false
            private var state = State.HEADER_FIXED
            private var headerBytesRead = 0L
            private var payloadSize = 0L
            private var stepBytes = 0
            private var flags = 0
            private var extraLen = 0
            private var expectedHeaderCrc = 0
            private var hasCompletedMember = false
            var completedMemberEndOffset: Int = -1
                private set

            fun isAtCleanMemberBoundary(): Boolean = state == State.ENDED || state == State.NEXT_MEMBER_MAGIC

            fun isInHeader(): Boolean = when (state) {
                State.HEADER_FIXED,
                State.HEADER_EXTRA_LEN,
                State.HEADER_EXTRA_DATA,
                State.HEADER_FNAME,
                State.HEADER_FCOMMENT,
                State.HEADER_FHCRC,
                -> true

                State.PAYLOAD,
                State.TRAILER,
                State.NEXT_MEMBER_MAGIC,
                State.ENDED,
                -> false
            }

            fun feed(chunk: ByteArray, offset: Int, length: Int, onOutput: (ByteArray, Int) -> Boolean): FeedStatus {
                completedMemberEndOffset = if (hasCompletedMember) offset else -1
                var pos = offset
                val endOffset = offset + length
                while (pos < endOffset) {
                    when (state) {
                        State.HEADER_FIXED,
                        State.HEADER_EXTRA_LEN,
                        State.HEADER_EXTRA_DATA,
                        State.HEADER_FNAME,
                        State.HEADER_FCOMMENT,
                        State.HEADER_FHCRC,
                        -> {
                            val nextPos = advanceHeader(chunk, pos, endOffset)
                            if (nextPos < 0) {
                                if (!enforceHeaderCap() && hasCompletedMember) {
                                    state = State.ENDED
                                    return FeedStatus.ENDED
                                }
                                return FeedStatus.INVALID
                            }
                            pos = nextPos
                        }

                        State.PAYLOAD -> {
                            inflater.setInput(chunk, pos, endOffset - pos)
                            while (true) {
                                val n = try {
                                    inflater.inflate(inflateOut)
                                } catch (_: DataFormatException) {
                                    return FeedStatus.INVALID
                                }
                                if (n <= 0) {
                                    if (inflater.needsDictionary()) return FeedStatus.INVALID
                                    break
                                }
                                payloadCrc.update(inflateOut, 0, n)
                                payloadSize += n.toLong()
                                if (!onOutput(inflateOut, n)) {
                                    return FeedStatus.STOPPED
                                }
                            }
                            pos = endOffset - inflater.remaining
                            if (inflater.finished()) {
                                inflater.reset()
                                state = State.TRAILER
                                stepBytes = 0
                            } else {
                                break
                            }
                        }

                        State.TRAILER -> {
                            val take = minOf(8 - stepBytes, endOffset - pos)
                            System.arraycopy(chunk, pos, trailerBuf, stepBytes, take)
                            stepBytes += take
                            pos += take
                            if (stepBytes == 8) {
                                val expectedCrc = readUInt32LittleEndian(trailerBuf, 0)
                                val expectedSize = readUInt32LittleEndian(trailerBuf, 4)
                                val actualCrc = payloadCrc.value and 0xFFFFFFFFL
                                val actualSize = payloadSize and 0xFFFFFFFFL
                                if (expectedCrc != actualCrc || expectedSize != actualSize) {
                                    return FeedStatus.INVALID
                                }
                                hasCompletedMember = true
                                completedMemberEndOffset = pos
                                stepBytes = 0
                                state = State.NEXT_MEMBER_MAGIC
                            }
                        }

                        State.NEXT_MEMBER_MAGIC -> {
                            val b = chunk[pos].toInt() and 0xFF
                            pos++
                            if (stepBytes == 0) {
                                if (b == 0x1F) {
                                    stepBytes = 1
                                } else {
                                    state = State.ENDED
                                    return FeedStatus.ENDED
                                }
                            } else if (b == 0x8B) {
                                headerBytesRead = 2L
                                if (enforceHeaderCap() && headerBytesRead > maxHeaderBytes) {
                                    return FeedStatus.INVALID
                                }
                                headerCrc.reset()
                                headerCrc.update(0x1F)
                                headerCrc.update(0x8B)
                                payloadCrc.reset()
                                payloadSize = 0L
                                state = State.HEADER_FIXED
                                stepBytes = 2
                                flags = 0
                                extraLen = 0
                                expectedHeaderCrc = 0
                            } else {
                                state = State.ENDED
                                return FeedStatus.ENDED
                            }
                        }

                        State.ENDED -> return FeedStatus.ENDED
                    }
                }
                return FeedStatus.CONTINUE
            }

            override fun close() {
                if (!closed) {
                    closed = true
                    inflater.end()
                }
            }

            private fun advanceHeader(chunk: ByteArray, startOffset: Int, endOffset: Int): Int {
                var i = startOffset
                while (i < endOffset && state != State.PAYLOAD) {
                    if (enforceHeaderCap()) {
                        headerBytesRead++
                        if (headerBytesRead > maxHeaderBytes) return -1
                    }
                    val b = chunk[i].toInt() and 0xFF
                    i++
                    when (state) {
                        State.HEADER_FIXED -> {
                            headerCrc.update(b)
                            when (stepBytes) {
                                0 -> if (b != 0x1F) return -1

                                1 -> if (b != 0x8B) return -1

                                2 -> if (b != 0x08) return -1

                                3 -> {
                                    if (enforceHeaderCap() && (b and 0xE0) != 0) return -1
                                    flags = b
                                }
                            }
                            stepBytes++
                            if (stepBytes == 10) {
                                if ((flags and 0x04) != 0) {
                                    state = State.HEADER_EXTRA_LEN
                                    stepBytes = 0
                                    extraLen = 0
                                } else {
                                    transitionAfterExtra()
                                }
                            }
                        }

                        State.HEADER_EXTRA_LEN -> {
                            headerCrc.update(b)
                            if (stepBytes == 0) {
                                extraLen = b
                                stepBytes = 1
                            } else {
                                extraLen = extraLen or (b shl 8)
                                stepBytes = 0
                                if (extraLen > 0) {
                                    state = State.HEADER_EXTRA_DATA
                                } else {
                                    transitionAfterExtra()
                                }
                            }
                        }

                        State.HEADER_EXTRA_DATA -> {
                            headerCrc.update(b)
                            extraLen--
                            if (extraLen == 0) transitionAfterExtra()
                        }

                        State.HEADER_FNAME -> {
                            headerCrc.update(b)
                            if (b == 0) transitionAfterFname()
                        }

                        State.HEADER_FCOMMENT -> {
                            headerCrc.update(b)
                            if (b == 0) transitionAfterFcomment()
                        }

                        State.HEADER_FHCRC -> if (stepBytes == 0) {
                            expectedHeaderCrc = b
                            stepBytes = 1
                        } else {
                            expectedHeaderCrc = expectedHeaderCrc or (b shl 8)
                            stepBytes = 0
                            if ((headerCrc.value.toInt() and 0xFFFF) != expectedHeaderCrc) return -1
                            state = State.PAYLOAD
                        }

                        State.PAYLOAD,
                        State.TRAILER,
                        State.NEXT_MEMBER_MAGIC,
                        State.ENDED,
                        -> Unit
                    }
                    if (enforceHeaderCap() && state != State.PAYLOAD && headerBytesRead >= maxHeaderBytes) return -1
                }
                return i
            }

            private fun transitionAfterExtra() {
                stepBytes = 0
                state = when {
                    (flags and 0x08) != 0 -> State.HEADER_FNAME
                    (flags and 0x10) != 0 -> State.HEADER_FCOMMENT
                    (flags and 0x02) != 0 -> State.HEADER_FHCRC
                    else -> State.PAYLOAD
                }
            }

            private fun transitionAfterFname() {
                stepBytes = 0
                state = when {
                    (flags and 0x10) != 0 -> State.HEADER_FCOMMENT
                    (flags and 0x02) != 0 -> State.HEADER_FHCRC
                    else -> State.PAYLOAD
                }
            }

            private fun transitionAfterFcomment() {
                stepBytes = 0
                state = if ((flags and 0x02) != 0) {
                    State.HEADER_FHCRC
                } else {
                    State.PAYLOAD
                }
            }
        }

        private class SvgPrologScanner {
            private enum class State {
                START,
                AFTER_LT,
                AFTER_LT_BANG,
                AFTER_LT_BANG_DASH,
                IN_COMMENT,
                IN_PI,
                IN_DOCTYPE_KEYWORD,
                IN_DOCTYPE,
                IN_DOCTYPE_QUOTE,
            }

            private var state = State.START
            private var commentDashes = 0
            private var prevQuestion = false
            private var sawAnyChar = false
            private var atDocumentStart = true
            private var ltAtDocumentStart = false
            private var piAtDocumentStart = false
            private var sawDoctype = false
            private var doctypeKeywordIndex = 0
            private var doctypeQuoteChar = '\u0000'
            private val piBuf = StringBuilder()
            private var piOverflow = false
            var isUtf16: Boolean = false
            var hasUtf8Bom: Boolean = false
                set(value) {
                    field = value
                    if (value && !isUtf16) {
                        declaredCharset = Charsets.UTF_8
                    }
                }
            var declaredCharset: Charset? = null
                private set

            fun feed(ch: Char): SvgPrologVerdict {
                if (!sawAnyChar) {
                    sawAnyChar = true
                    if (ch == '\uFEFF') return SvgPrologVerdict.INCOMPLETE
                }
                when (state) {
                    State.START -> when {
                        ch == '\u0000' -> return SvgPrologVerdict.DISALLOWED

                        isXmlWhitespaceChar(ch) -> {
                            atDocumentStart = false
                            return SvgPrologVerdict.INCOMPLETE
                        }

                        ch == '<' -> {
                            ltAtDocumentStart = atDocumentStart
                            atDocumentStart = false
                            state = State.AFTER_LT
                        }

                        else -> {
                            atDocumentStart = false
                            return SvgPrologVerdict.CLEAN
                        }
                    }

                    State.AFTER_LT -> when (ch) {
                        '?' -> {
                            piAtDocumentStart = ltAtDocumentStart
                            ltAtDocumentStart = false
                            prevQuestion = false
                            piBuf.setLength(0)
                            piOverflow = false
                            state = State.IN_PI
                        }

                        '!' -> {
                            ltAtDocumentStart = false
                            state = State.AFTER_LT_BANG
                        }

                        '\u0000' -> {
                            ltAtDocumentStart = false
                            return SvgPrologVerdict.DISALLOWED
                        }

                        else -> {
                            ltAtDocumentStart = false
                            return SvgPrologVerdict.CLEAN
                        }
                    }

                    State.AFTER_LT_BANG -> when (ch) {
                        '-' -> state = State.AFTER_LT_BANG_DASH

                        'D' -> {
                            if (sawDoctype) return SvgPrologVerdict.DISALLOWED
                            doctypeKeywordIndex = 1
                            state = State.IN_DOCTYPE_KEYWORD
                        }

                        else -> return SvgPrologVerdict.DISALLOWED
                    }

                    State.AFTER_LT_BANG_DASH -> if (ch == '-') {
                        commentDashes = 0
                        state = State.IN_COMMENT
                    } else {
                        return SvgPrologVerdict.DISALLOWED
                    }

                    State.IN_COMMENT -> when {
                        ch == '-' -> commentDashes++

                        ch == '>' && commentDashes >= 2 -> {
                            commentDashes = 0
                            state = State.START
                        }

                        else -> commentDashes = 0
                    }

                    State.IN_PI -> if (ch == '\u0000') {
                        return SvgPrologVerdict.DISALLOWED
                    } else if (prevQuestion && ch == '>') {
                        prevQuestion = false
                        val piVerdict = validatePrologPi()
                        piBuf.setLength(0)
                        piOverflow = false
                        if (piVerdict != SvgPrologVerdict.INCOMPLETE) return piVerdict
                        state = State.START
                    } else {
                        if (prevQuestion) {
                            appendPiChar('?')
                        }
                        if (ch == '?') {
                            prevQuestion = true
                        } else {
                            prevQuestion = false
                            appendPiChar(ch)
                        }
                    }

                    State.IN_DOCTYPE_KEYWORD -> if (doctypeKeywordIndex < SVG_DOCTYPE_KEYWORD.length) {
                        if (ch == SVG_DOCTYPE_KEYWORD[doctypeKeywordIndex]) {
                            doctypeKeywordIndex++
                        } else {
                            return SvgPrologVerdict.DISALLOWED
                        }
                    } else if (isXmlWhitespaceChar(ch)) {
                        sawDoctype = true
                        state = State.IN_DOCTYPE
                    } else {
                        return SvgPrologVerdict.DISALLOWED
                    }

                    State.IN_DOCTYPE -> when (ch) {
                        '[', '<', '\u0000' -> return SvgPrologVerdict.DISALLOWED

                        '"', '\'' -> {
                            doctypeQuoteChar = ch
                            state = State.IN_DOCTYPE_QUOTE
                        }

                        '>' -> state = State.START
                    }

                    State.IN_DOCTYPE_QUOTE -> when (ch) {
                        '\u0000' -> return SvgPrologVerdict.DISALLOWED
                        doctypeQuoteChar -> state = State.IN_DOCTYPE
                    }
                }
                return SvgPrologVerdict.INCOMPLETE
            }

            val isAfterLt: Boolean
                get() = state == State.AFTER_LT

            fun finishOnEof(): SvgPrologVerdict = if (state == State.START) {
                SvgPrologVerdict.CLEAN
            } else {
                SvgPrologVerdict.DISALLOWED
            }

            private fun appendPiChar(ch: Char) {
                if (piBuf.length < SVG_MAX_XML_DECL_CHARS) {
                    piBuf.append(ch)
                } else {
                    piOverflow = true
                }
            }

            private fun validatePrologPi(): SvgPrologVerdict {
                // KXmlParser sniffs an encoding declaration only when the stream begins at offset 0 with "<?xm".
                if (!piAtDocumentStart) return SvgPrologVerdict.INCOMPLETE
                val startsWithXm = piBuf.length >= 2 && piBuf[0] == 'x' && piBuf[1] == 'm'
                if (!startsWithXm) return SvgPrologVerdict.INCOMPLETE
                // Android's KXmlParser lets a UTF-8 BOM override the XML declaration's encoding label.
                if (hasUtf8Bom && !isUtf16) {
                    declaredCharset = Charsets.UTF_8
                    return SvgPrologVerdict.INCOMPLETE
                }
                val firstGt = piBuf.indexOf('>')
                if (piOverflow && firstGt < 0) return SvgPrologVerdict.DISALLOWED
                val sniffSlice = if (firstGt >= 0) piBuf.substring(2, firstGt) else piBuf.substring(2)
                val declaredEncoding = extractPiEncodingAttribute(sniffSlice)
                    ?: return SvgPrologVerdict.INCOMPLETE
                val resolved = resolveSafePrologCharset(declaredEncoding, isUtf16)
                    ?: return SvgPrologVerdict.DISALLOWED
                if (!isUtf16 && declaredCharset == null) {
                    declaredCharset = resolved
                }
                return SvgPrologVerdict.INCOMPLETE
            }
        }

        private class SvgEmbeddedImageScanner(private val maxRetainedNsChars: Int = SVG_MAX_RETAINED_NS_CHARS) {
            private enum class State {
                IN_TEXT,
                AFTER_LT,
                AFTER_LT_BANG,
                AFTER_LT_BANG_DASH,
                IN_CDATA_PREFIX,
                IN_COMMENT,
                IN_PI,
                IN_CDATA,
                IN_START_TAG_NAME,
                IN_START_TAG_WS,
                IN_ATTR_NAME,
                IN_ATTR_AFTER_NAME,
                IN_ATTR_AFTER_EQ,
                IN_ATTR_VALUE,
                IN_END_TAG,
            }

            private data class NamespaceScope(
                val depth: Int,
                val defaultNs: String?,
                val hasDefaultNs: Boolean,
                val prefixes: Map<String, String>,
                val retainedChars: Int,
            )

            private var state = State.IN_TEXT
            private var commentDashes = 0
            private var cdataBrackets = 0
            private var cdataIndex = 0
            private var prevQuestion = false
            private var quoteChar = '\u0000'
            private var prevWasSlash = false
            private var elementDepth = 0
            private val namespaceStack = ArrayDeque<NamespaceScope>()
            private var retainedNamespaceChars = 0

            private val tagNameBuf = StringBuilder()
            private var tagNameOverflow = false
            private val attrNameBuf = StringBuilder()
            private var attrNameOverflow = false
            private val attrValueBuf = StringBuilder()
            private var attrValueOverflow = false
            private var pendingHasDefaultNs = false
            private var pendingDefaultNs: String? = null
            private var pendingPrefixes: MutableMap<String, String>? = null
            private var pendingNamespaceChars = 0

            fun feed(ch: Char): SvgGuardVerdict {
                if (ch == '\u0000') return SvgGuardVerdict.DISALLOWED_MARKUP
                when (state) {
                    State.IN_TEXT -> if (ch == '<') state = State.AFTER_LT

                    State.AFTER_LT -> when {
                        ch == '!' -> state = State.AFTER_LT_BANG

                        ch == '?' -> {
                            prevQuestion = false
                            state = State.IN_PI
                        }

                        ch == '/' -> state = State.IN_END_TAG

                        isParserWhitespaceChar(ch) ||
                            ch == '>' ||
                            ch == '<' ||
                            ch == '"' ||
                            ch == '\'' ||
                            ch == '=' -> {
                            return SvgGuardVerdict.DISALLOWED_MARKUP
                        }

                        else -> {
                            resetPendingStartTag()
                            appendTagNameChar(ch)
                            state = State.IN_START_TAG_NAME
                        }
                    }

                    State.AFTER_LT_BANG -> when (ch) {
                        '-' -> state = State.AFTER_LT_BANG_DASH

                        '[' -> {
                            cdataIndex = 1
                            state = State.IN_CDATA_PREFIX
                        }

                        else -> return SvgGuardVerdict.DISALLOWED_MARKUP
                    }

                    State.AFTER_LT_BANG_DASH -> if (ch == '-') {
                        commentDashes = 0
                        state = State.IN_COMMENT
                    } else {
                        return SvgGuardVerdict.DISALLOWED_MARKUP
                    }

                    State.IN_CDATA_PREFIX -> if (ch == SVG_CDATA_PREFIX[cdataIndex]) {
                        cdataIndex++
                        if (cdataIndex == SVG_CDATA_PREFIX.length) {
                            cdataBrackets = 0
                            state = State.IN_CDATA
                        }
                    } else {
                        return SvgGuardVerdict.DISALLOWED_MARKUP
                    }

                    State.IN_COMMENT -> when {
                        ch == '-' -> commentDashes++

                        ch == '>' && commentDashes >= 2 -> {
                            commentDashes = 0
                            state = State.IN_TEXT
                        }

                        else -> commentDashes = 0
                    }

                    State.IN_PI -> if (prevQuestion && ch == '>') {
                        prevQuestion = false
                        state = State.IN_TEXT
                    } else {
                        prevQuestion = ch == '?'
                    }

                    State.IN_CDATA -> when {
                        ch == ']' -> cdataBrackets++

                        ch == '>' && cdataBrackets >= 2 -> {
                            cdataBrackets = 0
                            state = State.IN_TEXT
                        }

                        else -> cdataBrackets = 0
                    }

                    State.IN_START_TAG_NAME -> when {
                        isParserWhitespaceChar(ch) -> {
                            prevWasSlash = false
                            state = State.IN_START_TAG_WS
                        }

                        ch == '/' -> {
                            prevWasSlash = true
                            state = State.IN_START_TAG_WS
                        }

                        ch == '>' -> {
                            prevWasSlash = false
                            val verdict = completeStartTag()
                            if (verdict != SvgGuardVerdict.INCOMPLETE) return verdict
                            state = State.IN_TEXT
                        }

                        ch == '<' || ch == '"' || ch == '\'' || ch == '=' -> {
                            return SvgGuardVerdict.DISALLOWED_MARKUP
                        }

                        else -> appendTagNameChar(ch)
                    }

                    State.IN_START_TAG_WS -> when {
                        isParserWhitespaceChar(ch) -> Unit

                        ch == '/' -> {
                            if (prevWasSlash) return SvgGuardVerdict.DISALLOWED_MARKUP
                            prevWasSlash = true
                        }

                        ch == '>' -> {
                            val verdict = completeStartTag()
                            if (verdict != SvgGuardVerdict.INCOMPLETE) return verdict
                            state = State.IN_TEXT
                        }

                        ch == '<' || ch == '"' || ch == '\'' || ch == '=' -> {
                            return SvgGuardVerdict.DISALLOWED_MARKUP
                        }

                        else -> {
                            if (prevWasSlash) return SvgGuardVerdict.DISALLOWED_MARKUP
                            attrNameBuf.setLength(0)
                            attrNameOverflow = false
                            appendAttrNameChar(ch)
                            state = State.IN_ATTR_NAME
                        }
                    }

                    State.IN_ATTR_NAME -> when {
                        ch == '=' -> state = State.IN_ATTR_AFTER_EQ

                        isParserWhitespaceChar(ch) -> state = State.IN_ATTR_AFTER_NAME

                        ch == '<' || ch == '>' || ch == '/' || ch == '"' || ch == '\'' -> {
                            return SvgGuardVerdict.DISALLOWED_MARKUP
                        }

                        else -> appendAttrNameChar(ch)
                    }

                    State.IN_ATTR_AFTER_NAME -> when {
                        isParserWhitespaceChar(ch) -> Unit
                        ch == '=' -> state = State.IN_ATTR_AFTER_EQ
                        else -> return SvgGuardVerdict.DISALLOWED_MARKUP
                    }

                    State.IN_ATTR_AFTER_EQ -> when {
                        isParserWhitespaceChar(ch) -> Unit

                        ch == '"' || ch == '\'' -> {
                            quoteChar = ch
                            attrValueBuf.setLength(0)
                            attrValueOverflow = false
                            state = State.IN_ATTR_VALUE
                        }

                        else -> return SvgGuardVerdict.DISALLOWED_MARKUP
                    }

                    State.IN_ATTR_VALUE -> if (ch == quoteChar) {
                        quoteChar = '\u0000'
                        val verdict = recordAttributeIfXmlns()
                        if (verdict != SvgGuardVerdict.INCOMPLETE) return verdict
                        prevWasSlash = false
                        state = State.IN_START_TAG_WS
                    } else if (ch == '<') {
                        return SvgGuardVerdict.DISALLOWED_MARKUP
                    } else if (isCurrentAttrXmlns()) {
                        appendAttrValueChar(ch)
                    }

                    State.IN_END_TAG -> when (ch) {
                        '<' -> return SvgGuardVerdict.DISALLOWED_MARKUP

                        '>' -> {
                            while (namespaceStack.isNotEmpty() && namespaceStack.last().depth == elementDepth) {
                                val removed = namespaceStack.removeLast()
                                retainedNamespaceChars =
                                    (retainedNamespaceChars - removed.retainedChars).coerceAtLeast(0)
                            }
                            if (elementDepth > 0) elementDepth--
                            state = State.IN_TEXT
                        }
                    }
                }
                return SvgGuardVerdict.INCOMPLETE
            }

            fun finishOnEof(): SvgGuardVerdict {
                if (state == State.IN_START_TAG_NAME && !tagNameOverflow) {
                    val raw = tagNameBuf.toString()
                    val colon = raw.indexOf(':')
                    val localName = if (colon >= 0) raw.substring(colon + 1) else raw
                    if (localName == SVG_IMAGE_TAG_NAME) return SvgGuardVerdict.DISALLOWED_EMBEDDED_IMAGE
                }
                return SvgGuardVerdict.CLEAN
            }

            private fun resetPendingStartTag() {
                tagNameBuf.setLength(0)
                tagNameOverflow = false
                attrNameBuf.setLength(0)
                attrNameOverflow = false
                attrValueBuf.setLength(0)
                attrValueOverflow = false
                pendingHasDefaultNs = false
                pendingDefaultNs = null
                pendingPrefixes = null
                pendingNamespaceChars = 0
                prevWasSlash = false
            }

            private fun appendTagNameChar(ch: Char) {
                if (tagNameBuf.length < SVG_MAX_QNAME_CHARS) {
                    tagNameBuf.append(ch)
                } else {
                    tagNameOverflow = true
                }
            }

            private fun appendAttrNameChar(ch: Char) {
                if (attrNameBuf.length < SVG_MAX_NS_ATTR_CHARS) {
                    attrNameBuf.append(ch)
                } else {
                    attrNameOverflow = true
                }
            }

            private fun appendAttrValueChar(ch: Char) {
                if (attrValueBuf.length < SVG_MAX_NS_ATTR_CHARS) {
                    attrValueBuf.append(ch)
                } else {
                    attrValueOverflow = true
                }
            }

            private fun isCurrentAttrXmlns(): Boolean {
                if (attrNameOverflow) return false
                val len = attrNameBuf.length
                if (len == SVG_XMLNS_ATTR.length) {
                    return attrNameBuf.contentEquals(SVG_XMLNS_ATTR)
                }
                if (len > SVG_XMLNS_PREFIX.length) {
                    for (i in 0 until SVG_XMLNS_PREFIX.length) {
                        if (attrNameBuf[i] != SVG_XMLNS_PREFIX[i]) return false
                    }
                    return true
                }
                return false
            }

            private fun recordAttributeIfXmlns(): SvgGuardVerdict {
                if (!isCurrentAttrXmlns()) return SvgGuardVerdict.INCOMPLETE
                if (attrValueOverflow) return SvgGuardVerdict.DISALLOWED_MARKUP
                val name = attrNameBuf.toString()
                val decoded = decodeXmlAttributeReferences(attrValueBuf.toString())
                    ?: return SvgGuardVerdict.DISALLOWED_MARKUP
                val value = decoded.trim()
                if (name == SVG_XMLNS_ATTR) {
                    val oldCost = if (pendingHasDefaultNs) (pendingDefaultNs?.length ?: 0) + 1 else 0
                    val newCost = value.length + 1
                    val delta = newCost - oldCost
                    if (retainedNamespaceChars + pendingNamespaceChars + delta > maxRetainedNsChars) {
                        return SvgGuardVerdict.DISALLOWED_MARKUP
                    }
                    pendingHasDefaultNs = true
                    pendingDefaultNs = value
                    pendingNamespaceChars += delta
                } else if (name.startsWith(SVG_XMLNS_PREFIX)) {
                    val prefix = name.substring(SVG_XMLNS_PREFIX.length)
                    if (prefix.isEmpty()) return SvgGuardVerdict.DISALLOWED_MARKUP
                    val map = pendingPrefixes ?: LinkedHashMap<String, String>().also { pendingPrefixes = it }
                    val existing = map[prefix]
                    if (map.size >= SVG_MAX_PENDING_NS_BINDINGS && existing == null) {
                        return SvgGuardVerdict.DISALLOWED_MARKUP
                    }
                    val oldCost = existing?.let { prefix.length + it.length + 1 } ?: 0
                    val newCost = prefix.length + value.length + 1
                    val delta = newCost - oldCost
                    if (retainedNamespaceChars + pendingNamespaceChars + delta > maxRetainedNsChars) {
                        return SvgGuardVerdict.DISALLOWED_MARKUP
                    }
                    map[prefix] = value
                    pendingNamespaceChars += delta
                }
                return SvgGuardVerdict.INCOMPLETE
            }

            private fun completeStartTag(): SvgGuardVerdict {
                if (tagNameOverflow) return SvgGuardVerdict.DISALLOWED_MARKUP
                val raw = tagNameBuf.toString()
                val firstColon = raw.indexOf(':')
                val prefix: String?
                val localName: String
                if (firstColon >= 0) {
                    if (raw.indexOf(':', firstColon + 1) >= 0) return SvgGuardVerdict.DISALLOWED_MARKUP
                    prefix = raw.substring(0, firstColon)
                    localName = raw.substring(firstColon + 1)
                    if (prefix.isEmpty() || localName.isEmpty()) return SvgGuardVerdict.DISALLOWED_MARKUP
                } else {
                    prefix = null
                    localName = raw
                }

                if (localName == SVG_IMAGE_TAG_NAME && isSvgNamespace(prefix)) {
                    return SvgGuardVerdict.DISALLOWED_EMBEDDED_IMAGE
                }

                if (!prevWasSlash) {
                    if (elementDepth >= SVG_MAX_ELEMENT_DEPTH) return SvgGuardVerdict.DISALLOWED_MARKUP
                    elementDepth++
                    val prefixes = pendingPrefixes
                    if (pendingHasDefaultNs || !prefixes.isNullOrEmpty()) {
                        if (retainedNamespaceChars + pendingNamespaceChars > maxRetainedNsChars) {
                            return SvgGuardVerdict.DISALLOWED_MARKUP
                        }
                        namespaceStack.addLast(
                            NamespaceScope(
                                depth = elementDepth,
                                defaultNs = pendingDefaultNs,
                                hasDefaultNs = pendingHasDefaultNs,
                                prefixes = prefixes?.toMap().orEmpty(),
                                retainedChars = pendingNamespaceChars,
                            ),
                        )
                        retainedNamespaceChars += pendingNamespaceChars
                    }
                }
                resetPendingStartTag()
                return SvgGuardVerdict.INCOMPLETE
            }

            private fun isSvgNamespace(prefix: String?): Boolean = if (prefix == null) {
                val resolved = if (pendingHasDefaultNs) {
                    pendingDefaultNs
                } else {
                    var found: String? = null
                    for (i in namespaceStack.lastIndex downTo 0) {
                        val scope = namespaceStack[i]
                        if (scope.hasDefaultNs) {
                            found = scope.defaultNs
                            break
                        }
                    }
                    found
                }
                resolved.isNullOrEmpty() || resolved == SVG_NAMESPACE_URI
            } else {
                val resolved = pendingPrefixes?.get(prefix) ?: run {
                    var found: String? = null
                    for (i in namespaceStack.lastIndex downTo 0) {
                        val uri = namespaceStack[i].prefixes[prefix]
                        if (uri != null) {
                            found = uri
                            break
                        }
                    }
                    found
                } ?: if (prefix == XML_RESERVED_PREFIX) XML_NAMESPACE_URI else null
                resolved == null || resolved == SVG_NAMESPACE_URI
            }
        }

        private class SvgStreamGuardScanner(maxRetainedNamespaceChars: Int = SVG_MAX_RETAINED_NS_CHARS) {
            private val prologScanner = SvgPrologScanner()
            private val embeddedImageScanner = SvgEmbeddedImageScanner(maxRetainedNamespaceChars)
            var prologDone: Boolean = false
                private set

            val declaredCharset: Charset?
                get() = prologScanner.declaredCharset

            fun setUtf16(utf16: Boolean) {
                prologScanner.isUtf16 = utf16
            }

            fun setUtf8Bom(utf8Bom: Boolean) {
                prologScanner.hasUtf8Bom = utf8Bom
            }

            fun feed(ch: Char): SvgGuardVerdict {
                if (!prologDone) {
                    when (prologScanner.feed(ch)) {
                        SvgPrologVerdict.INCOMPLETE -> return SvgGuardVerdict.INCOMPLETE

                        SvgPrologVerdict.DISALLOWED -> return SvgGuardVerdict.DISALLOWED_PROLOG

                        SvgPrologVerdict.CLEAN -> {
                            prologDone = true
                            if (prologScanner.isAfterLt) {
                                val ltVerdict = embeddedImageScanner.feed('<')
                                if (ltVerdict != SvgGuardVerdict.INCOMPLETE) return ltVerdict
                            }
                            return embeddedImageScanner.feed(ch)
                        }
                    }
                }
                return embeddedImageScanner.feed(ch)
            }

            fun finishOnEof(): SvgGuardVerdict = if (!prologDone) {
                if (prologScanner.finishOnEof() == SvgPrologVerdict.DISALLOWED) {
                    SvgGuardVerdict.DISALLOWED_PROLOG
                } else {
                    SvgGuardVerdict.CLEAN
                }
            } else {
                embeddedImageScanner.finishOnEof()
            }
        }

        private class SvgPrologGuardSource(
            delegate: Source,
            maxRetainedNamespaceChars: Int = SVG_MAX_RETAINED_NS_CHARS,
            private val maxGzipInflatedBytes: Long = SVG_GZIP_MAX_INFLATED_BYTES,
        ) : ForwardingSource(delegate),
            SvgPrologGuard {
            @Volatile
            override var rejected: Boolean = false
                private set

            @Volatile
            override var rejectionMessage: String = SVG_DOCTYPE_ERROR_MESSAGE
                private set

            @Volatile
            private var armed: Boolean = false

            @Volatile
            var onClose: (() -> Unit)? = null

            private val scanner = SvgStreamGuardScanner(maxRetainedNamespaceChars)
            private val byteDecoder = SvgNonUtf16ByteDecoder(
                feedChar = scanner::feed,
                declaredCharset = { scanner.declaredCharset },
                isPrologDone = { scanner.prologDone },
            )
            private var gzipEnded = false
            private var initialized = false
            private val rawInitBuf = ByteArray(4)
            private var rawInitLen = 0
            private var isGzip = false
            private var gzipPayloadHeaderChecked = false
            private val gzipPayloadInitBuf = ByteArray(4)
            private var gzipPayloadInitLen = 0
            private var gzipDecoder: IncrementalGzipDecoder? = null
            private var totalGzipInflatedBytes = 0L
            private var utf16Charset: Charset? = null
            private var utf16PendingByte = -1

            override fun arm() {
                armed = true
            }

            override fun read(sink: Buffer, byteCount: Long): Long {
                if (rejected && armed) throw IOException(rejectionMessage)
                if (gzipEnded) return -1L
                val staging = Buffer()
                val read = super.read(staging, byteCount)
                if (read == -1L) {
                    if (!rejected) {
                        if (!initialized && rawInitLen > 0) {
                            flushRawInit()
                        }
                        if (!rejected && isGzip) {
                            val inHeaderAtEof = !scanner.prologDone && gzipDecoder?.isInHeader() == true
                            if (!gzipPayloadHeaderChecked && gzipPayloadInitLen > 0) {
                                flushGzipPayloadInit()
                            }
                            if (!rejected && inHeaderAtEof) {
                                reject(SVG_DOCTYPE_ERROR_MESSAGE)
                            }
                        }
                        closeDecoder()
                        if (!rejected) {
                            finishStreamOnEof()
                        }
                    }
                    return -1L
                }
                if (!rejected) {
                    val chunk = staging.readByteArray(read)
                    val forwardBytes = processChunk(chunk)
                    if (forwardBytes == 0 && gzipEnded) return -1L
                    sink.write(chunk, 0, forwardBytes)
                    return forwardBytes.toLong()
                }
                sink.write(staging, read)
                return read
            }

            override fun close() {
                closeDecoder()
                val cleanup = onClose
                onClose = null
                cleanup?.invoke()
                super.close()
            }

            private fun handleVerdict(verdict: SvgGuardVerdict) {
                when (verdict) {
                    SvgGuardVerdict.DISALLOWED_PROLOG -> reject(SVG_DOCTYPE_ERROR_MESSAGE)
                    SvgGuardVerdict.DISALLOWED_EMBEDDED_IMAGE -> reject(SVG_EMBEDDED_IMAGE_ERROR_MESSAGE)
                    SvgGuardVerdict.DISALLOWED_MARKUP -> reject(SVG_INVALID_MARKUP_ERROR_MESSAGE)
                    SvgGuardVerdict.CLEAN, SvgGuardVerdict.INCOMPLETE -> Unit
                }
            }

            private fun reject(message: String) {
                if (!rejected) {
                    rejectionMessage = message
                    rejected = true
                }
                closeDecoder()
                if (armed) {
                    throw IOException(rejectionMessage)
                }
            }

            private fun closeDecoder() {
                gzipDecoder?.close()
                gzipDecoder = null
            }

            private fun finishGzipStream() {
                if (!rejected && !gzipPayloadHeaderChecked && gzipPayloadInitLen > 0) {
                    flushGzipPayloadInit()
                }
                closeDecoder()
                gzipEnded = true
                if (!rejected) {
                    finishStreamOnEof()
                }
            }

            private fun finishStreamOnEof() {
                handleVerdict(byteDecoder.finishOnEof())
                if (!rejected) {
                    handleVerdict(scanner.finishOnEof())
                }
            }

            private fun processChunk(chunk: ByteArray): Int {
                var offset = 0
                if (!initialized) {
                    val take = minOf(chunk.size, rawInitBuf.size - rawInitLen)
                    System.arraycopy(chunk, 0, rawInitBuf, rawInitLen, take)
                    rawInitLen += take
                    if (rawInitLen < rawInitBuf.size) return chunk.size
                    flushRawInit()
                    offset = take
                    if (rejected || gzipEnded || offset >= chunk.size) return chunk.size
                }
                return if (isGzip) {
                    feedGzipChunk(chunk, offset, chunk.size)
                } else {
                    feedPlain(chunk, offset, chunk.size)
                    chunk.size
                }
            }

            private fun flushRawInit() {
                initialized = true
                if (rawInitLen >= 2 &&
                    (rawInitBuf[0].toInt() and 0xFF) == 0x1F &&
                    (rawInitBuf[1].toInt() and 0xFF) == 0x8B
                ) {
                    isGzip = true
                    gzipDecoder = IncrementalGzipDecoder(
                        maxHeaderBytes = SVG_ROOT_TAG_MAX_SCAN_BYTES,
                        enforceHeaderCap = { !scanner.prologDone },
                    )
                    feedGzipChunk(rawInitBuf, 0, rawInitLen)
                } else {
                    val probe = Buffer().write(rawInitBuf, 0, rawInitLen)
                    if (hasUnsupportedXmlEncodingPrefix(probe)) {
                        reject(SVG_DOCTYPE_ERROR_MESSAGE)
                        return
                    }
                    utf16Charset = detectUtf16Charset(probe)
                    scanner.setUtf16(utf16Charset != null)
                    val start = if (utf16Charset != null) {
                        utf16BomLength(rawInitBuf, rawInitLen)
                    } else if (hasUtf8BomBytes(rawInitBuf, rawInitLen)) {
                        scanner.setUtf8Bom(true)
                        3
                    } else {
                        0
                    }
                    feedPlain(rawInitBuf, start, rawInitLen)
                }
            }

            private fun flushGzipPayloadInit() {
                gzipPayloadHeaderChecked = true
                val probe = Buffer().write(gzipPayloadInitBuf, 0, gzipPayloadInitLen)
                if (hasUnsupportedXmlEncodingPrefix(probe)) {
                    reject(SVG_DOCTYPE_ERROR_MESSAGE)
                    return
                }
                utf16Charset = detectUtf16Charset(probe)
                scanner.setUtf16(utf16Charset != null)
                val start = if (utf16Charset != null) {
                    utf16BomLength(gzipPayloadInitBuf, gzipPayloadInitLen)
                } else if (hasUtf8BomBytes(gzipPayloadInitBuf, gzipPayloadInitLen)) {
                    scanner.setUtf8Bom(true)
                    3
                } else {
                    0
                }
                feedPlain(gzipPayloadInitBuf, start, gzipPayloadInitLen)
            }

            private fun feedPlain(bytes: ByteArray, start: Int, end: Int) {
                val charset = utf16Charset
                val verdict = if (charset != null) {
                    val (v, pending) = feedUtf16Bytes(scanner::feed, bytes, start, end, charset, utf16PendingByte)
                    utf16PendingByte = pending
                    v
                } else {
                    byteDecoder.feed(bytes, start, end)
                }
                handleVerdict(verdict)
            }

            private fun feedGzipChunk(chunk: ByteArray, startOffset: Int, endOffset: Int): Int {
                val decoder = gzipDecoder ?: return endOffset
                val status = decoder.feed(chunk, startOffset, endOffset - startOffset) { inflated, length ->
                    totalGzipInflatedBytes += length.toLong()
                    if (totalGzipInflatedBytes > maxGzipInflatedBytes) {
                        reject(SVG_GZIP_INFLATED_SIZE_EXCEEDED_MESSAGE)
                        return@feed false
                    }
                    val feedStart: Int
                    if (!gzipPayloadHeaderChecked) {
                        val take = minOf(length, gzipPayloadInitBuf.size - gzipPayloadInitLen)
                        System.arraycopy(inflated, 0, gzipPayloadInitBuf, gzipPayloadInitLen, take)
                        gzipPayloadInitLen += take
                        if (gzipPayloadInitLen < gzipPayloadInitBuf.size) return@feed true
                        flushGzipPayloadInit()
                        feedStart = take
                    } else {
                        feedStart = 0
                    }
                    if (!rejected && feedStart < length) {
                        feedPlain(inflated, feedStart, length)
                    }
                    !rejected
                }
                when (status) {
                    IncrementalGzipDecoder.FeedStatus.CONTINUE,
                    IncrementalGzipDecoder.FeedStatus.STOPPED,
                    -> Unit

                    IncrementalGzipDecoder.FeedStatus.INVALID -> reject(
                        if (scanner.prologDone) SVG_INVALID_GZIP_ERROR_MESSAGE else SVG_DOCTYPE_ERROR_MESSAGE,
                    )

                    IncrementalGzipDecoder.FeedStatus.ENDED -> {
                        val endPos = decoder.completedMemberEndOffset.coerceIn(0, endOffset)
                        finishGzipStream()
                        return endPos
                    }
                }
                return endOffset
            }
        }

        private fun hasUnsupportedXmlEncodingPrefix(peek: BufferedSource): Boolean {
            if (!peek.request(4L)) return false
            val b0 = peek.buffer[0L].toInt() and 0xFF
            val b1 = peek.buffer[1L].toInt() and 0xFF
            val b2 = peek.buffer[2L].toInt() and 0xFF
            val b3 = peek.buffer[3L].toInt() and 0xFF
            return (b0 == 0x00 && b1 == 0x00 && b2 == 0xFE && b3 == 0xFF) ||
                (b0 == 0xFF && b1 == 0xFE && b2 == 0x00 && b3 == 0x00) ||
                (b0 == 0x4C && b1 == 0x6F && b2 == 0xA7 && b3 == 0x94)
        }

        private fun detectUtf16Charset(peek: BufferedSource): Charset? {
            if (hasUtf8Bom(peek)) return null
            if (peek.request(2L)) {
                val b0 = peek.buffer[0L].toInt() and 0xFF
                val b1 = peek.buffer[1L].toInt() and 0xFF
                if (b0 == 0xFF && b1 == 0xFE) return Charsets.UTF_16LE
                if (b0 == 0xFE && b1 == 0xFF) return Charsets.UTF_16BE
                if (b0 == 0x00 && b1 == '<'.code) return Charsets.UTF_16BE
                if (b0 == '<'.code && b1 == 0x00) return Charsets.UTF_16LE
            }
            return null
        }

        private fun decodeXmlAttributeReferences(raw: String): String? {
            if ('&' !in raw) return raw
            val sb = StringBuilder(raw.length)
            var i = 0
            val len = raw.length
            while (i < len) {
                val ch = raw[i]
                if (ch != '&') {
                    sb.append(ch)
                    i++
                    continue
                }
                val semi = raw.indexOf(';', i + 1)
                if (semi < 0 || semi == i + 1) return null
                val ref = raw.substring(i + 1, semi)
                if (ref[0] == '#') {
                    val codePoint = parseXmlCharRefCodePoint(ref) ?: return null
                    if (!isValidXmlCodePoint(codePoint)) return null
                    sb.append(Character.toChars(codePoint))
                } else {
                    val entityChar = when (ref) {
                        "amp" -> '&'
                        "lt" -> '<'
                        "gt" -> '>'
                        "quot" -> '"'
                        "apos" -> '\''
                        else -> return null
                    }
                    sb.append(entityChar)
                }
                i = semi + 1
            }
            return sb.toString()
        }

        private fun parseXmlCharRefCodePoint(ref: String): Int? {
            if (ref.length < 2) return null
            val isHex = ref[1] == 'x' || ref[1] == 'X'
            val start = if (isHex) 2 else 1
            if (start >= ref.length) return null
            val base = if (isHex) 16 else 10
            var codePoint = 0
            for (i in start until ref.length) {
                val ch = ref[i]
                val digit = when {
                    ch in '0'..'9' -> ch - '0'
                    isHex && ch in 'a'..'f' -> ch - 'a' + 10
                    isHex && ch in 'A'..'F' -> ch - 'A' + 10
                    else -> return null
                }
                codePoint = codePoint * base + digit
                if (codePoint > 0x10FFFF) return null
            }
            return codePoint
        }

        private fun isValidXmlCodePoint(cp: Int): Boolean = cp == 0x9 ||
            cp == 0xA ||
            cp == 0xD ||
            cp in 0x20..0xD7FF ||
            cp in 0xE000..0xFFFD ||
            cp in 0x10000..0x10FFFF

        @OptIn(ExperimentalCoilApi::class)
        internal fun isUnboundedFillSvg(result: SourceFetchResult, options: Options): Boolean {
            if (options.scale != Scale.FILL) return false
            val source = result.source.source()
            if (!isSvg(result.mimeType, source)) return false
            if (!isSvgMimeType(result.mimeType) && hasRasterBounds(source)) return false
            return estimateSvgBytes(source, options, result.mimeType) == null
        }

        @OptIn(ExperimentalCoilApi::class)
        internal fun estimatePeakBytes(result: SourceFetchResult, options: Options): PreflightEstimate {
            val source = result.source.source()
            val svgCandidate = isSvg(result.mimeType, source)
            val rasterEstimate = estimateRasterFromSource(
                result = result,
                source = source,
                options = options,
                requireMimeType = svgCandidate,
            )
            if (rasterEstimate !is PreflightEstimate.UnknownFormat) {
                if (!isSvgMimeType(result.mimeType)) return rasterEstimate
                val svgEstimate = estimateSvgBytes(source, options, result.mimeType) ?: PreflightEstimate.Unbounded
                return maxPreflightEstimate(rasterEstimate, svgEstimate)
            }
            if (svgCandidate) {
                return estimateSvgBytes(source, options, result.mimeType) ?: PreflightEstimate.Unbounded
            }
            return PreflightEstimate.UnknownFormat
        }

        private fun hasRasterBounds(source: BufferedSource): Boolean {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeStream(source.peek().inputStream(), null, bounds)
            return bounds.outWidth > 0 && bounds.outHeight > 0 && !bounds.outMimeType.isNullOrEmpty()
        }

        private fun maxPreflightEstimate(a: PreflightEstimate, b: PreflightEstimate): PreflightEstimate {
            if (a is PreflightEstimate.Unbounded || b is PreflightEstimate.Unbounded) {
                return PreflightEstimate.Unbounded
            }
            val knownA = a as? PreflightEstimate.Known ?: return b
            val knownB = b as? PreflightEstimate.Known ?: return a
            return if (knownB.peakBytes > knownA.peakBytes) knownB else knownA
        }

        @OptIn(ExperimentalCoilApi::class)
        private fun estimateRasterFromSource(
            result: SourceFetchResult,
            source: BufferedSource,
            options: Options,
            requireMimeType: Boolean = false,
        ): PreflightEstimate {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeStream(source.peek().inputStream(), null, bounds)
            val rawWidth = bounds.outWidth
            val rawHeight = bounds.outHeight
            if (rawWidth <= 0 || rawHeight <= 0) return PreflightEstimate.UnknownFormat
            if (requireMimeType && bounds.outMimeType.isNullOrEmpty()) return PreflightEstimate.UnknownFormat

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
        internal fun estimateRasterBytes(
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
            val scaledWidth = sampledWidth * multiplier
            val scaledHeight = sampledHeight * multiplier
            if (!scaledWidth.isFinite() || !scaledHeight.isFinite()) return null
            val ceilWidth = ceil(scaledWidth)
            val ceilHeight = ceil(scaledHeight)
            if (ceilWidth >= Long.MAX_VALUE.toDouble() || ceilHeight >= Long.MAX_VALUE.toDouble()) return null
            val outputWidth = ceilWidth.toLong().coerceAtLeast(1L)
            val outputHeight = ceilHeight.toLong().coerceAtLeast(1L)
            val sampledPixels = safeMultiply(sampledWidth, sampledHeight) ?: return null
            val sampledBytes = safeMultiply(sampledPixels, bytesPerPixel) ?: return null
            val outputPixels = safeMultiply(outputWidth, outputHeight) ?: return null
            val outputBytes = safeMultiply(outputPixels, bytesPerPixel) ?: return null
            val requiresScalingCopy = outputWidth != sampledWidth || outputHeight != sampledHeight
            val decodePeakBytes = if (requiresScalingCopy) {
                safeAdd(sampledBytes, outputBytes) ?: return null
            } else {
                outputBytes
            }
            val peakBytes = if (hasExifTransform) {
                val exifPeakBytes = safeMultiply(outputBytes, 2L) ?: return null
                maxOf(decodePeakBytes, exifPeakBytes)
            } else {
                decodePeakBytes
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

        private fun isSvgMimeType(mimeType: String?): Boolean =
            mimeType?.substringBefore(';')?.trim()?.equals(SVG_MIME_TYPE, ignoreCase = true) == true

        private fun isSvg(mimeType: String?, source: BufferedSource): Boolean {
            if (isSvgMimeType(mimeType)) return true
            val peek = source.peek()
            val prefix = peek.indexOf('<'.code.toByte(), 0L, SVG_HEADER_PEEK_BYTES)
            if (prefix < 0L) return false
            val header = readSvgHeader(source)
            if (header.contains("<svg", ignoreCase = true)) return true
            val startsWithTag = header.removePrefix("\uFEFF").trimStart().startsWith("<")
            if (!startsWithTag) return false
            val rootTag = readRootSvgTag(source, verifySingleRoot = false)
            return rootTag.content.isNotEmpty() || rootTag.isSvgCandidate
        }

        @OptIn(ExperimentalCoilApi::class)
        private fun estimateSvgBytes(
            source: BufferedSource,
            options: Options,
            mimeType: String? = null,
        ): PreflightEstimate.Known? {
            val widthPx = (options.size.width as? Dimension.Pixels)?.px?.toLong()
            val heightPx = (options.size.height as? Dimension.Pixels)?.px?.toLong()
            val maxW = (options.maxBitmapSize.width as? Dimension.Pixels)?.px?.toLong() ?: Long.MAX_VALUE
            val maxH = (options.maxBitmapSize.height as? Dimension.Pixels)?.px?.toLong() ?: Long.MAX_VALUE
            val conservativeW = if (maxW < Long.MAX_VALUE) maxW else SVG_CONSERVATIVE_FALLBACK_PX
            val conservativeH = if (maxH < Long.MAX_VALUE) maxH else SVG_CONSERVATIVE_FALLBACK_PX
            val rootTag = if (hasSafeSvgMimeCharset(mimeType)) {
                readRootSvgTag(source)
            } else {
                RootSvgTag("", isComplete = false)
            }
            val dims = parseSvgDimensions(rootTag)
            val intrinsicW = dims.width
            val intrinsicH = dims.height
            var knownDimsOverflow = false

            if (rootTag.isComplete && !dims.hasUnparsed && intrinsicW != null && intrinsicH != null) {
                val primary = estimateKnownSvgDims(intrinsicW, intrinsicH, options)
                val altW = dims.altWidth
                val altH = dims.altHeight
                val alt = if (altW != null && altH != null) estimateKnownSvgDims(altW, altH, options) else null
                if (primary != null && (altW == null || altH == null || alt != null)) {
                    return if (alt != null && alt.peakBytes > primary.peakBytes) alt else primary
                }
                knownDimsOverflow = true
            }

            val hasUnparsedOrIncomplete = !rootTag.isComplete || dims.hasUnparsed || knownDimsOverflow
            val hasSingleIntrinsicDim = (intrinsicW != null) != (intrinsicH != null)
            val hasUnknownIntrinsicAspect = hasUnparsedOrIncomplete || hasSingleIntrinsicDim
            if (options.scale == Scale.FILL && hasUnknownIntrinsicAspect) {
                return null
            }

            val intrinsicWL = if (!knownDimsOverflow) intrinsicW?.let { ceil(it).toLong() } else null
            val intrinsicHL = if (!knownDimsOverflow) intrinsicH?.let { ceil(it).toLong() } else null
            val singleDimFallback = maxOf(SVG_DEFAULT_SIZE_PX, intrinsicWL ?: 0L, intrinsicHL ?: 0L)
            val freeHeight = if (hasUnparsedOrIncomplete) {
                conservativeH
            } else {
                maxOf(SVG_DEFAULT_SIZE_PX, intrinsicHL ?: 0L, widthPx ?: 0L)
            }
            val freeWidth = if (hasUnparsedOrIncomplete) {
                conservativeW
            } else {
                maxOf(SVG_DEFAULT_SIZE_PX, intrinsicWL ?: 0L, heightPx ?: 0L)
            }
            val unparsedW = if (hasSingleIntrinsicDim && intrinsicWL != null) singleDimFallback else conservativeW
            val unparsedH = if (hasSingleIntrinsicDim && intrinsicHL != null) singleDimFallback else conservativeH
            val (rawW, rawH) = when {
                widthPx != null && heightPx != null -> widthPx to heightPx
                widthPx != null -> widthPx to freeHeight
                heightPx != null -> freeWidth to heightPx
                hasUnparsedOrIncomplete -> unparsedW to unparsedH
                hasSingleIntrinsicDim -> singleDimFallback to singleDimFallback
                else -> SVG_DEFAULT_SIZE_PX to SVG_DEFAULT_SIZE_PX
            }

            val w = rawW.coerceAtLeast(1L).coerceAtMost(maxW)
            val h = rawH.coerceAtLeast(1L).coerceAtMost(maxH)
            return knownSvgEstimate(w, h, options.scale)
        }

        @OptIn(ExperimentalCoilApi::class)
        private fun estimateKnownSvgDims(
            intrinsicW: Double,
            intrinsicH: Double,
            options: Options,
        ): PreflightEstimate.Known? {
            if (intrinsicW > Int.MAX_VALUE.toDouble() || intrinsicH > Int.MAX_VALUE.toDouble()) return null
            val srcW = ceil(intrinsicW).toInt().coerceAtLeast(1)
            val srcH = ceil(intrinsicH).toInt().coerceAtLeast(1)
            val (dstW, dstH) = DecodeUtils.computeDstSize(
                srcWidth = srcW,
                srcHeight = srcH,
                targetSize = options.size,
                scale = options.scale,
                maxSize = options.maxBitmapSize,
            )
            val multiplier = DecodeUtils.computeSizeMultiplier(
                srcWidth = intrinsicW,
                srcHeight = intrinsicH,
                dstWidth = dstW.toDouble(),
                dstHeight = dstH.toDouble(),
                scale = options.scale,
            )
            if (!multiplier.isFinite() || multiplier <= 0.0) return null
            val outW = ceil(intrinsicW * multiplier)
            val outH = ceil(intrinsicH * multiplier)
            if (!outW.isFinite() || !outH.isFinite()) return null
            if (outW > Long.MAX_VALUE.toDouble() || outH > Long.MAX_VALUE.toDouble()) return null
            return knownSvgEstimate(
                width = outW.toLong().coerceAtLeast(1L),
                height = outH.toLong().coerceAtLeast(1L),
                scale = options.scale,
            )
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

        private fun readRootSvgTag(source: BufferedSource, verifySingleRoot: Boolean = true): RootSvgTag {
            val peek = source.peek()
            var scanned = 0L
            if (hasUtf8Bom(peek)) {
                peek.skip(3L)
                scanned += 3L
            }

            val prologStart = scanned
            var seenXmlDecl = false
            var seenPrologConstruct = false
            var hasUnsafeXmlDecl = false
            var seenDoctype = false
            var doctypeEntities: Map<String, String?> = emptyMap()
            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                if (!peek.request(1L)) return RootSvgTag("", isComplete = false)
                val first = peek.buffer[0L].toInt() and 0xFF
                if (isXmlWhitespaceByte(first)) {
                    peek.skip(1L)
                    scanned++
                    continue
                }
                if (first != '<'.code) return RootSvgTag("", isComplete = false)

                val lookahead = minOf(10L, SVG_ROOT_TAG_MAX_SCAN_BYTES - scanned)
                peek.request(lookahead)
                val available = minOf(peek.buffer.size, lookahead).toInt()
                when {
                    available >= 4 && isXmlCommentStart(peek.buffer) -> {
                        seenPrologConstruct = true
                        peek.skip(4L)
                        scanned += 4L
                        scanned = skipXmlComment(peek, scanned)
                        if (scanned < 0L) return RootSvgTag("", isComplete = false)
                    }

                    available >= 6 && isXmlDeclarationCandidate(peek.buffer) -> {
                        val atPrologStart = !seenXmlDecl && !seenPrologConstruct && scanned == prologStart
                        val isExactStart = atPrologStart && isLowercaseXmlDeclStart(peek.buffer)
                        seenXmlDecl = true
                        peek.skip(5L)
                        scanned += 5L
                        val declResult = parseXmlDeclaration(peek, scanned)
                        if (declResult.scanned < 0L) return RootSvgTag("", isComplete = false)
                        scanned = declResult.scanned
                        if (!isExactStart || !declResult.isSafe) {
                            hasUnsafeXmlDecl = true
                        }
                    }

                    available >= 2 && peek.buffer[1L] == '?'.code.toByte() -> {
                        val atPrologStart = !seenXmlDecl && !seenPrologConstruct && scanned == prologStart
                        if (atPrologStart && available >= 4 && isXmlPrefixPiStart(peek.buffer)) {
                            hasUnsafeXmlDecl = true
                        }
                        seenPrologConstruct = true
                        peek.skip(2L)
                        scanned += 2L
                        scanned = skipXmlProcessingInstruction(peek, scanned)
                        if (scanned < 0L) return RootSvgTag("", isComplete = false)
                    }

                    available >= 10 && !seenDoctype && isXmlDoctypeStart(peek.buffer) -> {
                        seenPrologConstruct = true
                        seenDoctype = true
                        peek.skip(9L)
                        scanned += 9L
                        val doctypeResult = skipXmlDoctype(peek, scanned)
                        if (doctypeResult.scanned < 0L) {
                            val hasLateSvgTag = containsSvgTagStart(source.peek(), SVG_ROOT_TAG_MAX_SCAN_BYTES)
                            return RootSvgTag("", isComplete = false, isSvgCandidate = hasLateSvgTag)
                        }
                        scanned = doctypeResult.scanned
                        doctypeEntities = doctypeResult.doctypeEntities
                    }

                    available >= 5 && isSvgTagStart(peek.buffer) -> {
                        val startTag = readSvgStartTag(peek, scanned)
                        val withEntities = if (doctypeEntities.isEmpty()) {
                            startTag.tag
                        } else {
                            startTag.tag.copy(doctypeEntities = doctypeEntities)
                        }
                        if (hasUnsafeXmlDecl || !withEntities.isComplete) {
                            return withEntities.copy(isComplete = false)
                        }
                        if (!verifySingleRoot) {
                            return withEntities
                        }
                        return when (
                            hasOnlySingleRootSvg(
                                peek = peek,
                                startScanned = startTag.scanned,
                                isSelfClosing = startTag.isSelfClosing,
                            )
                        ) {
                            SingleRootScanResult.SINGLE_ROOT -> withEntities

                            SingleRootScanResult.INCOMPLETE -> withEntities.copy(
                                bodyStartOffset = startTag.scanned,
                                isSelfClosing = startTag.isSelfClosing,
                            )

                            SingleRootScanResult.MULTI_OR_INVALID -> withEntities.copy(isComplete = false)
                        }
                    }

                    else -> return RootSvgTag("", isComplete = false)
                }
            }
            return RootSvgTag("", isComplete = false)
        }

        private fun hasUtf8Bom(peek: BufferedSource): Boolean {
            if (!peek.request(3L)) return false
            if ((peek.buffer[0L].toInt() and 0xFF) != 0xEF) return false
            if ((peek.buffer[1L].toInt() and 0xFF) != 0xBB) return false
            return (peek.buffer[2L].toInt() and 0xFF) == 0xBF
        }

        private fun skipXmlComment(peek: BufferedSource, startScanned: Long): Long {
            var scanned = startScanned
            var dashes = 0
            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                if (!peek.request(1L)) return -1L
                val b = peek.readByte().toInt() and 0xFF
                scanned++
                if (b == '-'.code) {
                    dashes++
                } else if (b == '>'.code && dashes >= 2) {
                    return scanned
                } else {
                    dashes = 0
                }
            }
            return -1L
        }

        private fun skipXmlProcessingInstruction(peek: BufferedSource, startScanned: Long): Long {
            var scanned = startScanned
            var prevQuestion = false
            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                if (!peek.request(1L)) return -1L
                val b = peek.readByte().toInt() and 0xFF
                scanned++
                if (prevQuestion && b == '>'.code) return scanned
                prevQuestion = b == '?'.code
            }
            return -1L
        }

        private fun isSafeSvgEncoding(encoding: String): Boolean {
            if (encoding.isEmpty()) return false
            val resolved = try {
                Charset.forName(encoding)
            } catch (_: IllegalArgumentException) {
                return false
            }
            if (resolved == Charsets.UTF_8 || resolved == Charsets.US_ASCII) return true
            return resolved.name().lowercase(Locale.ROOT) in SAFE_SINGLE_BYTE_SVG_CHARSETS
        }

        private fun isHttpWhitespace(c: Char): Boolean = c == ' ' || c == '\t'

        private fun hasSafeSvgMimeCharset(mimeType: String?): Boolean {
            if (mimeType == null) return true
            val firstSemicolon = mimeType.indexOf(';')
            if (firstSemicolon < 0) return true
            var i = firstSemicolon + 1
            val len = mimeType.length
            var seenCharset = false
            while (i < len) {
                while (i < len && (isHttpWhitespace(mimeType[i]) || mimeType[i] == ';')) {
                    i++
                }
                if (i >= len) break
                val nameStart = i
                while (i < len && mimeType[i] != '=' && mimeType[i] != ';') {
                    i++
                }
                val rawKey = mimeType.substring(nameStart, i)
                if ('(' in rawKey || ')' in rawKey) return false
                val key = rawKey.trim { isHttpWhitespace(it) }
                val isCharset = key.equals("charset", ignoreCase = true)
                if (i >= len || mimeType[i] == ';') {
                    if (isCharset) return false
                    i++
                    continue
                }
                i++
                while (i < len && isHttpWhitespace(mimeType[i])) {
                    i++
                }
                val value: String
                if (i < len && mimeType[i] == '"') {
                    i++
                    val sb = StringBuilder()
                    var closed = false
                    while (i < len) {
                        val ch = mimeType[i++]
                        if (ch == '\\') {
                            if (i >= len) return false
                            sb.append(mimeType[i++])
                        } else if (ch == '"') {
                            closed = true
                            break
                        } else {
                            sb.append(ch)
                        }
                    }
                    if (!closed) return false
                    while (i < len && isHttpWhitespace(mimeType[i])) {
                        i++
                    }
                    if (i < len && mimeType[i] != ';') return false
                    value = sb.toString()
                } else {
                    val valueStart = i
                    while (i < len && mimeType[i] != ';') {
                        i++
                    }
                    value = mimeType.substring(valueStart, i).trim { isHttpWhitespace(it) }
                }
                if (isCharset) {
                    if (seenCharset || !isSafeSvgEncoding(value)) return false
                    seenCharset = true
                }
                if (i < len && mimeType[i] == ';') i++
            }
            return true
        }

        private fun isXmlPrefixPiStart(buffer: Buffer): Boolean {
            if (buffer[1L] != '?'.code.toByte()) return false
            val b2 = buffer[2L].toInt() and 0xFF
            val b3 = buffer[3L].toInt() and 0xFF
            return (b2 == 'x'.code || b2 == 'X'.code) && (b3 == 'm'.code || b3 == 'M'.code)
        }

        private fun isXmlDeclarationCandidate(buffer: Buffer): Boolean {
            if (buffer[1L] != '?'.code.toByte()) return false
            val b2 = buffer[2L].toInt() and 0xFF
            val b3 = buffer[3L].toInt() and 0xFF
            val b4 = buffer[4L].toInt() and 0xFF
            val b5 = buffer[5L].toInt() and 0xFF
            if (b2 != 'x'.code && b2 != 'X'.code) return false
            if (b3 != 'm'.code && b3 != 'M'.code) return false
            if (b4 != 'l'.code && b4 != 'L'.code) return false
            return b5 < 0x80 && (isXmlWhitespaceByte(b5) || b5 == '?'.code || !isAttrNameChar(b5.toChar()))
        }

        private fun isLowercaseXmlDeclStart(buffer: Buffer): Boolean {
            if (buffer[2L] != 'x'.code.toByte()) return false
            if (buffer[3L] != 'm'.code.toByte()) return false
            if (buffer[4L] != 'l'.code.toByte()) return false
            return isXmlWhitespaceByte(buffer[5L].toInt() and 0xFF)
        }

        private fun parseXmlDeclaration(peek: BufferedSource, startScanned: Long): XmlDeclParseResult {
            var scanned = startScanned
            var prevQuestion = false
            val bodyBytes = ByteArrayOutputStream()
            var closed = false
            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                if (!peek.request(1L)) return XmlDeclParseResult(-1L, isSafe = false)
                val b = peek.readByte().toInt() and 0xFF
                scanned++
                if (prevQuestion && b == '>'.code) {
                    closed = true
                    break
                }
                if (prevQuestion) {
                    bodyBytes.write('?'.code)
                }
                if (b == '?'.code) {
                    prevQuestion = true
                } else {
                    prevQuestion = false
                    bodyBytes.write(b)
                }
            }
            if (!closed) return XmlDeclParseResult(-1L, isSafe = false)
            val body = String(bodyBytes.toByteArray(), Charsets.UTF_8)
            return XmlDeclParseResult(scanned, isSafe = isSafeXmlDeclaration(body))
        }

        private fun isSafeXmlDeclaration(body: String): Boolean {
            var i = 0
            val end = body.length
            var stage = 0
            var encoding: String? = null
            while (i < end) {
                val wsStart = i
                while (i < end && isXmlWhitespaceChar(body[i])) {
                    i++
                }
                if (i >= end) break
                if (i == wsStart) return false

                val nameStart = i
                while (i < end && body[i] in 'a'..'z') {
                    i++
                }
                if (i == nameStart) return false
                val name = body.substring(nameStart, i)
                val nextStage = when (name) {
                    "version" -> if (stage == 0) 1 else return false
                    "encoding" -> if (stage == 1) 2 else return false
                    "standalone" -> if (stage in 1..2) 3 else return false
                    else -> return false
                }

                while (i < end && isXmlWhitespaceChar(body[i])) {
                    i++
                }
                if (i >= end || body[i] != '=') return false
                i++
                while (i < end && isXmlWhitespaceChar(body[i])) {
                    i++
                }
                if (i >= end) return false

                val quote = body[i]
                if (quote != '"' && quote != '\'') return false
                i++
                val valueStart = i
                while (i < end && body[i] != quote) {
                    i++
                }
                if (i >= end) return false
                val value = body.substring(valueStart, i)
                i++

                when (name) {
                    "version" -> {
                        if (!value.startsWith("1.") || value.length <= 2) return false
                        if (!value.substring(2).all { it in '0'..'9' }) return false
                    }

                    "encoding" -> encoding = value

                    "standalone" -> {
                        if (value != "yes" && value != "no") return false
                    }
                }
                stage = nextStage
            }
            if (stage < 1) return false
            val declaredEncoding = encoding ?: return true
            return isSafeSvgEncoding(declaredEncoding)
        }

        // Matches KXmlParser's encoding sniff: find the first "encoding" and read the next quoted string.
        private fun extractPiEncodingAttribute(piText: String): String? {
            val idx = piText.indexOf("encoding")
            if (idx < 0) return null
            val len = piText.length
            var i = idx + "encoding".length
            while (i < len && piText[i] != '"' && piText[i] != '\'') {
                i++
            }
            if (i >= len) return ""
            val quote = piText[i++]
            val start = i
            while (i < len && piText[i] != quote) {
                i++
            }
            if (i >= len) return ""
            return piText.substring(start, i).trim()
        }

        private fun resolveSafePrologCharset(encoding: String, isUtf16: Boolean): Charset? {
            if (encoding.isEmpty()) return null
            if (isUtf16) {
                if (isUtf16EncodingName(encoding)) return Charsets.UTF_16
                val charset = try {
                    Charset.forName(encoding)
                } catch (_: IllegalArgumentException) {
                    return null
                }
                return if (charset == Charsets.UTF_16 || charset == Charsets.UTF_16LE || charset == Charsets.UTF_16BE) {
                    charset
                } else {
                    null
                }
            }
            val charset = try {
                Charset.forName(encoding)
            } catch (_: IllegalArgumentException) {
                return null
            }
            if (charset == Charsets.UTF_8 || charset == Charsets.US_ASCII) return charset
            val canonical = charset.name().lowercase(Locale.ROOT)
            return if (
                canonical in SAFE_SINGLE_BYTE_SVG_CHARSETS ||
                canonical in SAFE_STATELESS_PROLOG_SVG_CHARSETS
            ) {
                charset
            } else {
                null
            }
        }

        private fun isUtf16EncodingName(encoding: String): Boolean = when (encoding.lowercase(Locale.ROOT)) {
            "utf-16", "utf16", "utf-16le", "utf16le", "utf-16be", "utf16be" -> true
            else -> false
        }

        private fun skipXmlWhitespace(peek: BufferedSource, startScanned: Long): Long {
            var scanned = startScanned
            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                if (!peek.request(1L)) return -1L
                val b = peek.buffer[0L].toInt() and 0xFF
                if (!isXmlWhitespaceByte(b)) return scanned
                peek.skip(1L)
                scanned++
            }
            return -1L
        }

        private fun isXmlPubidChar(b: Int): Boolean = when {
            b == 0x20 || b == 0x0D || b == 0x0A -> true
            b in 'a'.code..'z'.code || b in 'A'.code..'Z'.code || b in '0'.code..'9'.code -> true
            else -> b.toChar() in "-'()+,./:=?;!*#@\$_%"
        }

        private fun skipXmlQuotedLiteral(
            peek: BufferedSource,
            startScanned: Long,
            requirePubidChars: Boolean = false,
        ): Long {
            if (startScanned >= SVG_ROOT_TAG_MAX_SCAN_BYTES || !peek.request(1L)) return -1L
            val quote = peek.buffer[0L].toInt() and 0xFF
            if (quote != '"'.code && quote != '\''.code) return -1L
            peek.skip(1L)
            var scanned = startScanned + 1L
            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                if (!peek.request(1L)) return -1L
                val b = peek.readByte().toInt() and 0xFF
                scanned++
                if (b == quote) return scanned
                if (requirePubidChars && !isXmlPubidChar(b)) return -1L
            }
            return -1L
        }

        private fun containsSvgTagStart(peek: BufferedSource, maxScanBytes: Long): Boolean {
            var scanned = 0L
            while (scanned + 5L <= maxScanBytes) {
                val lookahead = minOf(5L, maxScanBytes - scanned)
                if (!peek.request(lookahead)) return false
                if (peek.buffer[0L] == '<'.code.toByte() && isSvgTagStart(peek.buffer)) {
                    return true
                }
                peek.skip(1L)
                scanned++
            }
            return false
        }

        private fun skipXmlDoctype(peek: BufferedSource, startScanned: Long): DoctypeSkipResult {
            var scanned = skipXmlWhitespace(peek, startScanned)
            if (scanned <= startScanned) return DoctypeSkipResult(-1L)

            val nameBytes = ByteArrayOutputStream()
            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                if (!peek.request(1L)) return DoctypeSkipResult(-1L)
                val b = peek.buffer[0L].toInt() and 0xFF
                if (isXmlWhitespaceByte(b) || b == '>'.code || b == '['.code) break
                peek.skip(1L)
                scanned++
                nameBytes.write(b)
            }
            if (scanned >= SVG_ROOT_TAG_MAX_SCAN_BYTES) return DoctypeSkipResult(-1L)
            val rootName = String(nameBytes.toByteArray(), Charsets.UTF_8)
            if (!isXmlName(rootName)) return DoctypeSkipResult(-1L)

            val afterName = scanned
            scanned = skipXmlWhitespace(peek, scanned)
            if (scanned < 0L || !peek.request(1L)) return DoctypeSkipResult(-1L)
            val sawWsAfterName = scanned > afterName

            var next = peek.buffer[0L].toInt() and 0xFF
            if (next != '>'.code && next != '['.code) {
                if (!sawWsAfterName) return DoctypeSkipResult(-1L)
                val keywordBytes = ByteArrayOutputStream()
                while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES && keywordBytes.size() < 7) {
                    if (!peek.request(1L)) return DoctypeSkipResult(-1L)
                    val b = peek.buffer[0L].toInt() and 0xFF
                    if (isXmlWhitespaceByte(b)) break
                    peek.skip(1L)
                    scanned++
                    keywordBytes.write(b)
                }
                val keyword = String(keywordBytes.toByteArray(), Charsets.UTF_8)
                val afterKeyword = scanned
                scanned = skipXmlWhitespace(peek, scanned)
                if (scanned <= afterKeyword) return DoctypeSkipResult(-1L)
                when (keyword) {
                    "SYSTEM" -> {
                        scanned = skipXmlQuotedLiteral(peek, scanned)
                        if (scanned < 0L) return DoctypeSkipResult(-1L)
                    }

                    "PUBLIC" -> {
                        scanned = skipXmlQuotedLiteral(peek, scanned, requirePubidChars = true)
                        if (scanned < 0L) return DoctypeSkipResult(-1L)
                        val afterPubId = scanned
                        scanned = skipXmlWhitespace(peek, scanned)
                        if (scanned <= afterPubId) return DoctypeSkipResult(-1L)
                        scanned = skipXmlQuotedLiteral(peek, scanned)
                        if (scanned < 0L) return DoctypeSkipResult(-1L)
                    }

                    else -> return DoctypeSkipResult(-1L)
                }
                scanned = skipXmlWhitespace(peek, scanned)
                if (scanned < 0L || !peek.request(1L)) return DoctypeSkipResult(-1L)
                next = peek.buffer[0L].toInt() and 0xFF
            }

            if (next == '>'.code) {
                peek.skip(1L)
                return DoctypeSkipResult(scanned = scanned + 1L)
            }
            if (next != '['.code) return DoctypeSkipResult(-1L)
            peek.skip(1L)
            scanned++

            val entities = HashMap<String, String?>()
            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                scanned = skipXmlWhitespace(peek, scanned)
                if (scanned < 0L || !peek.request(1L)) return DoctypeSkipResult(-1L)
                val b = peek.buffer[0L].toInt() and 0xFF
                if (b == ']'.code) {
                    peek.skip(1L)
                    scanned++
                    scanned = skipXmlWhitespace(peek, scanned)
                    if (scanned < 0L || !peek.request(1L)) return DoctypeSkipResult(-1L)
                    if ((peek.buffer[0L].toInt() and 0xFF) != '>'.code) return DoctypeSkipResult(-1L)
                    peek.skip(1L)
                    return DoctypeSkipResult(scanned = scanned + 1L, doctypeEntities = entities)
                }
                if (b != '<'.code) return DoctypeSkipResult(-1L)

                val lookahead = minOf(9L, SVG_ROOT_TAG_MAX_SCAN_BYTES - scanned)
                peek.request(lookahead)
                val available = minOf(peek.buffer.size, lookahead)
                when {
                    available >= 4L && isXmlCommentStart(peek.buffer) -> {
                        peek.skip(4L)
                        scanned += 4L
                        scanned = skipXmlComment(peek, scanned)
                        if (scanned < 0L) return DoctypeSkipResult(-1L)
                    }

                    available >= 2L && peek.buffer[1L] == '?'.code.toByte() -> {
                        if (available >= 6L && isXmlDeclarationCandidate(peek.buffer)) {
                            return DoctypeSkipResult(-1L)
                        }
                        peek.skip(2L)
                        scanned += 2L
                        scanned = skipXmlProcessingInstruction(peek, scanned)
                        if (scanned < 0L) return DoctypeSkipResult(-1L)
                    }

                    available >= 9L && isXmlEntityStart(peek.buffer) -> {
                        peek.skip(8L)
                        scanned += 8L
                        scanned = parseXmlEntityDecl(peek, scanned, entities)
                        if (scanned < 0L) return DoctypeSkipResult(-1L)
                    }

                    else -> return DoctypeSkipResult(-1L)
                }
            }
            return DoctypeSkipResult(-1L)
        }

        private fun parseXmlEntityDecl(
            peek: BufferedSource,
            startScanned: Long,
            entities: MutableMap<String, String?>,
        ): Long {
            var scanned = skipXmlWhitespace(peek, startScanned)
            if (scanned <= startScanned || !peek.request(1L)) return -1L
            val first = peek.buffer[0L].toInt() and 0xFF
            if (first == '%'.code) return -1L

            val nameBytes = ByteArrayOutputStream()
            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                if (!peek.request(1L)) return -1L
                val b = peek.buffer[0L].toInt() and 0xFF
                if (isXmlEntityNameDelimiter(b)) break
                peek.skip(1L)
                scanned++
                nameBytes.write(b)
            }
            if (scanned >= SVG_ROOT_TAG_MAX_SCAN_BYTES) return -1L
            val name = String(nameBytes.toByteArray(), Charsets.UTF_8)
            if (!isXmlName(name)) return -1L

            val afterName = scanned
            scanned = skipXmlWhitespace(peek, scanned)
            if (scanned <= afterName || !peek.request(1L)) return -1L
            val quote = peek.buffer[0L].toInt() and 0xFF
            if (quote != '"'.code && quote != '\''.code) return -1L
            peek.skip(1L)
            scanned++

            val valueBytes = ByteArrayOutputStream()
            var valueTooLong = false
            var closed = false
            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                if (!peek.request(1L)) return -1L
                val b = peek.readByte().toInt() and 0xFF
                scanned++
                if (b == quote) {
                    closed = true
                    break
                }
                if (b == '%'.code) return -1L
                if (valueBytes.size() <= SVG_NAMESPACE_URI.length) {
                    valueBytes.write(b)
                } else {
                    valueTooLong = true
                }
            }
            if (!closed) return -1L

            scanned = skipXmlWhitespace(peek, scanned)
            if (scanned < 0L || !peek.request(1L)) return -1L
            if ((peek.buffer[0L].toInt() and 0xFF) != '>'.code) return -1L
            peek.skip(1L)
            scanned++
            if (name !in entities) {
                entities[name] = if (valueTooLong) null else String(valueBytes.toByteArray(), Charsets.UTF_8)
            }
            return scanned
        }

        private fun readSvgStartTag(peek: BufferedSource, startScanned: Long): SvgStartTagResult {
            var scanned = startScanned
            var quote = 0
            var prevByte = 0
            val tagBytes = ByteArrayOutputStream()
            val prefix = peek.readByteArray(4L)
            scanned += 4L
            tagBytes.write(prefix)
            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                if (!peek.request(1L)) break
                val b = peek.readByte().toInt() and 0xFF
                scanned++
                tagBytes.write(b)
                if (quote != 0) {
                    if (b == quote) quote = 0
                } else if (b == '"'.code || b == '\''.code) {
                    quote = b
                } else if (b == '>'.code) {
                    return SvgStartTagResult(
                        tag = RootSvgTag(
                            content = String(tagBytes.toByteArray(), Charsets.UTF_8),
                            isComplete = true,
                        ),
                        scanned = scanned,
                        isSelfClosing = prevByte == '/'.code,
                    )
                }
                prevByte = b
            }
            return SvgStartTagResult(
                tag = RootSvgTag(
                    content = String(tagBytes.toByteArray(), Charsets.UTF_8),
                    isComplete = false,
                ),
                scanned = scanned,
                isSelfClosing = false,
            )
        }

        private fun hasOnlySingleRootSvg(
            peek: BufferedSource,
            startScanned: Long,
            isSelfClosing: Boolean,
        ): SingleRootScanResult {
            var scanned = startScanned
            val openTags = ArrayDeque<ByteString>()
            if (!isSelfClosing) {
                openTags.addLast(SVG_ROOT_TAG_NAME)
            }

            while (true) {
                if (!peek.request(1L)) {
                    return if (openTags.isEmpty()) {
                        SingleRootScanResult.SINGLE_ROOT
                    } else {
                        SingleRootScanResult.MULTI_OR_INVALID
                    }
                }
                if (scanned >= SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                    return SingleRootScanResult.INCOMPLETE
                }
                val first = peek.buffer[0L].toInt() and 0xFF
                if (openTags.isEmpty()) {
                    if (isXmlWhitespaceByte(first)) {
                        peek.skip(1L)
                        scanned++
                        continue
                    }
                    if (first != '<'.code) return SingleRootScanResult.MULTI_OR_INVALID
                    val lookahead = minOf(6L, SVG_ROOT_TAG_MAX_SCAN_BYTES - scanned)
                    peek.request(lookahead)
                    val available = minOf(peek.buffer.size, lookahead).toInt()
                    when {
                        available >= 4 && isXmlCommentStart(peek.buffer) -> {
                            peek.skip(4L)
                            scanned += 4L
                            scanned = skipXmlComment(peek, scanned)
                            if (scanned < 0L) {
                                return if (peek.request(1L)) {
                                    SingleRootScanResult.INCOMPLETE
                                } else {
                                    SingleRootScanResult.MULTI_OR_INVALID
                                }
                            }
                        }

                        available >= 2 && peek.buffer[1L] == '?'.code.toByte() -> {
                            if (available >= 6 && isXmlDeclarationCandidate(peek.buffer)) {
                                return SingleRootScanResult.MULTI_OR_INVALID
                            }
                            peek.skip(2L)
                            scanned += 2L
                            scanned = skipXmlProcessingInstruction(peek, scanned)
                            if (scanned < 0L) {
                                return if (peek.request(1L)) {
                                    SingleRootScanResult.INCOMPLETE
                                } else {
                                    SingleRootScanResult.MULTI_OR_INVALID
                                }
                            }
                        }

                        available < 4 && scanned + available >= SVG_ROOT_TAG_MAX_SCAN_BYTES -> {
                            return SingleRootScanResult.INCOMPLETE
                        }

                        else -> return SingleRootScanResult.MULTI_OR_INVALID
                    }
                } else {
                    if (first != '<'.code) {
                        peek.skip(1L)
                        scanned++
                        continue
                    }
                    val lookahead = minOf(9L, SVG_ROOT_TAG_MAX_SCAN_BYTES - scanned)
                    peek.request(lookahead)
                    val available = minOf(peek.buffer.size, lookahead).toInt()
                    when {
                        available >= 4 && isXmlCommentStart(peek.buffer) -> {
                            peek.skip(4L)
                            scanned += 4L
                            scanned = skipXmlComment(peek, scanned)
                            if (scanned < 0L) {
                                return if (peek.request(1L)) {
                                    SingleRootScanResult.INCOMPLETE
                                } else {
                                    SingleRootScanResult.MULTI_OR_INVALID
                                }
                            }
                        }

                        available >= 9 && isXmlCdataStart(peek.buffer) -> {
                            peek.skip(9L)
                            scanned += 9L
                            scanned = skipXmlCdata(peek, scanned)
                            if (scanned < 0L) {
                                return if (peek.request(1L)) {
                                    SingleRootScanResult.INCOMPLETE
                                } else {
                                    SingleRootScanResult.MULTI_OR_INVALID
                                }
                            }
                        }

                        available >= 2 && peek.buffer[1L] == '?'.code.toByte() -> {
                            if (available >= 6 && isXmlDeclarationCandidate(peek.buffer)) {
                                return SingleRootScanResult.MULTI_OR_INVALID
                            }
                            peek.skip(2L)
                            scanned += 2L
                            scanned = skipXmlProcessingInstruction(peek, scanned)
                            if (scanned < 0L) {
                                return if (peek.request(1L)) {
                                    SingleRootScanResult.INCOMPLETE
                                } else {
                                    SingleRootScanResult.MULTI_OR_INVALID
                                }
                            }
                        }

                        available >= 2 && peek.buffer[1L] == '/'.code.toByte() -> {
                            peek.skip(2L)
                            scanned += 2L
                            val (nextScanned, endName) = readXmlEndTagName(peek, scanned)
                            if (nextScanned < 0L) {
                                return if (endName === SCAN_LIMIT_MARKER) {
                                    SingleRootScanResult.INCOMPLETE
                                } else {
                                    SingleRootScanResult.MULTI_OR_INVALID
                                }
                            }
                            scanned = nextScanned
                            if (openTags.removeLastOrNull() != endName) {
                                return SingleRootScanResult.MULTI_OR_INVALID
                            }
                        }

                        available >= 2 && peek.buffer[1L] == '!'.code.toByte() -> {
                            return if (available < 9 && scanned + available >= SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                                SingleRootScanResult.INCOMPLETE
                            } else {
                                SingleRootScanResult.MULTI_OR_INVALID
                            }
                        }

                        else -> {
                            peek.skip(1L)
                            scanned++
                            val (nextScanned, startName, selfClosing) = readXmlElementStartTag(peek, scanned)
                            if (nextScanned < 0L) {
                                return if (startName === SCAN_LIMIT_MARKER) {
                                    SingleRootScanResult.INCOMPLETE
                                } else {
                                    SingleRootScanResult.MULTI_OR_INVALID
                                }
                            }
                            scanned = nextScanned
                            if (!selfClosing) {
                                openTags.addLast(startName)
                            }
                        }
                    }
                }
            }
        }

        private val SVG_ROOT_TAG_NAME = "svg".encodeToByteArray().toByteString()
        private val SCAN_LIMIT_MARKER = ByteString.of(0)

        private fun isXmlCdataStart(buffer: Buffer): Boolean {
            val expected = "<![CDATA["
            for (i in expected.indices) {
                if (buffer[i.toLong()] != expected[i].code.toByte()) return false
            }
            return true
        }

        private fun skipXmlCdata(peek: BufferedSource, startScanned: Long): Long {
            var scanned = startScanned
            var brackets = 0
            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                if (!peek.request(1L)) return -1L
                val b = peek.readByte().toInt() and 0xFF
                scanned++
                if (b == ']'.code) {
                    brackets++
                } else if (b == '>'.code && brackets >= 2) {
                    return scanned
                } else {
                    brackets = 0
                }
            }
            return -1L
        }

        private fun readXmlEndTagName(peek: BufferedSource, startScanned: Long): Pair<Long, ByteString> {
            var scanned = startScanned
            val nameBytes = ByteArrayOutputStream()
            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                if (!peek.request(1L)) return -1L to ByteString.EMPTY
                val b = peek.buffer[0L].toInt() and 0xFF
                if (isXmlWhitespaceByte(b) || b == '>'.code) break
                if (b == '<'.code || b == '/'.code || b == 0) return -1L to ByteString.EMPTY
                peek.skip(1L)
                scanned++
                nameBytes.write(b)
            }
            if (scanned >= SVG_ROOT_TAG_MAX_SCAN_BYTES) return -1L to SCAN_LIMIT_MARKER
            if (nameBytes.size() == 0) return -1L to ByteString.EMPTY
            scanned = skipXmlWhitespace(peek, scanned)
            if (scanned < 0L) {
                return -1L to if (peek.request(1L)) SCAN_LIMIT_MARKER else ByteString.EMPTY
            }
            if (!peek.request(1L)) return -1L to ByteString.EMPTY
            if ((peek.buffer[0L].toInt() and 0xFF) != '>'.code) return -1L to ByteString.EMPTY
            peek.skip(1L)
            scanned++
            return scanned to nameBytes.toByteArray().toByteString()
        }

        private fun readXmlElementStartTag(peek: BufferedSource, startScanned: Long): XmlElementStartTagResult {
            var scanned = startScanned
            val nameBytes = ByteArrayOutputStream()
            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                if (!peek.request(1L)) return XmlElementStartTagResult(-1L, ByteString.EMPTY, false)
                val b = peek.buffer[0L].toInt() and 0xFF
                if (isXmlWhitespaceByte(b) || b == '/'.code || b == '>'.code) break
                if (b == '<'.code || b == '"'.code || b == '\''.code || b == '='.code || b == 0) {
                    return XmlElementStartTagResult(-1L, ByteString.EMPTY, false)
                }
                peek.skip(1L)
                scanned++
                nameBytes.write(b)
            }
            if (scanned >= SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                return XmlElementStartTagResult(-1L, SCAN_LIMIT_MARKER, false)
            }
            if (nameBytes.size() == 0) return XmlElementStartTagResult(-1L, ByteString.EMPTY, false)
            val name = nameBytes.toByteArray().toByteString()

            var quote = 0
            var prevByte = 0
            while (scanned < SVG_ROOT_TAG_MAX_SCAN_BYTES) {
                if (!peek.request(1L)) return XmlElementStartTagResult(-1L, ByteString.EMPTY, false)
                val b = peek.readByte().toInt() and 0xFF
                scanned++
                if (quote != 0) {
                    if (b == '<'.code) return XmlElementStartTagResult(-1L, ByteString.EMPTY, false)
                    if (b == quote) quote = 0
                } else {
                    if (prevByte == '/'.code && b != '>'.code) {
                        return XmlElementStartTagResult(-1L, ByteString.EMPTY, false)
                    }
                    when (b) {
                        '<'.code -> return XmlElementStartTagResult(-1L, ByteString.EMPTY, false)

                        '"'.code, '\''.code -> quote = b

                        '>'.code -> return XmlElementStartTagResult(
                            scanned = scanned,
                            name = name,
                            isSelfClosing = prevByte == '/'.code,
                        )
                    }
                }
                prevByte = b
            }
            return XmlElementStartTagResult(-1L, SCAN_LIMIT_MARKER, false)
        }

        private class SingleRootSvgGuardSource(
            delegate: Source,
            private val bodyStartOffset: Long,
            isSelfClosing: Boolean = false,
        ) : ForwardingSource(delegate),
            SvgPrologGuard {
            private enum class State {
                IN_TEXT,
                AFTER_LT,
                AFTER_LT_BANG,
                AFTER_LT_BANG_DASH,
                IN_CDATA_PREFIX,
                IN_COMMENT,
                IN_PI,
                IN_CDATA,
                IN_START_TAG_NAME,
                IN_START_TAG,
                IN_END_TAG_NAME,
                IN_END_TAG_WS,
                EPILOG,
                EPILOG_AFTER_LT,
                EPILOG_AFTER_LT_BANG,
                EPILOG_AFTER_LT_BANG_DASH,
            }

            @Volatile
            override var rejected: Boolean = false
                private set

            private val openTags = ArrayDeque<ByteString>().apply {
                if (!isSelfClosing) addLast(SVG_ROOT_TAG_NAME)
            }
            private var openTagBytes = if (isSelfClosing) 0 else SVG_ROOT_TAG_NAME.size
            private val tagNameBuf = ByteArrayOutputStream()
            private var currentStartTagName: ByteString? = null
            private var bytesSeen = 0L
            private var state = if (isSelfClosing) State.EPILOG else State.IN_TEXT
            private var dashes = 0
            private var brackets = 0
            private var prevQuestion = false
            private var piPrefixLen = -1
            private var quote = 0
            private var prevByte = 0
            private var cdataIndex = 0

            override fun read(sink: Buffer, byteCount: Long): Long {
                if (rejected) throw IOException("Multiple root SVG elements are not supported")
                val staging = Buffer()
                val read = super.read(staging, byteCount)
                if (read == -1L) {
                    if (bytesSeen < bodyStartOffset || openTags.isNotEmpty() || state != State.EPILOG) {
                        reject()
                    }
                    return -1L
                }
                val chunkStart = bytesSeen
                bytesSeen += read
                if (bytesSeen > bodyStartOffset) {
                    val offset = if (chunkStart < bodyStartOffset) (bodyStartOffset - chunkStart).toInt() else 0
                    val len = (read - offset).toInt()
                    val chunk = ByteArray(len)
                    val copy = Buffer()
                    staging.copyTo(copy, offset.toLong(), len.toLong())
                    copy.readFully(chunk)
                    for (i in 0 until len) {
                        feedByte(chunk[i].toInt() and 0xFF)
                    }
                }
                sink.write(staging, read)
                return read
            }

            private fun reject(): Nothing {
                rejected = true
                throw IOException("Multiple root SVG elements are not supported")
            }

            private fun pushOpenTag(name: ByteString) {
                if (openTags.size >= MAX_STREAMING_NESTING_DEPTH ||
                    openTagBytes + name.size > MAX_STREAMING_OPEN_TAG_BYTES
                ) {
                    reject()
                }
                openTags.addLast(name)
                openTagBytes += name.size
            }

            private fun popAndVerifyEndTag() {
                val endName = tagNameBuf.toByteArray().toByteString()
                tagNameBuf.reset()
                val popped = openTags.removeLastOrNull()
                if (popped != endName) reject()
                openTagBytes -= popped.size
                state = if (openTags.isEmpty()) State.EPILOG else State.IN_TEXT
            }

            private fun appendTagNameByte(b: Int) {
                if (tagNameBuf.size() >= MAX_STREAMING_TAG_NAME_BYTES) reject()
                tagNameBuf.write(b)
            }

            private fun feedByte(b: Int) {
                when (state) {
                    State.IN_TEXT -> if (b == '<'.code) state = State.AFTER_LT

                    State.EPILOG -> when {
                        isXmlWhitespaceByte(b) -> Unit
                        b == '<'.code -> state = State.EPILOG_AFTER_LT
                        else -> reject()
                    }

                    State.EPILOG_AFTER_LT -> when (b) {
                        '!'.code -> state = State.EPILOG_AFTER_LT_BANG

                        '?'.code -> {
                            prevQuestion = false
                            piPrefixLen = 0
                            state = State.IN_PI
                        }

                        else -> reject()
                    }

                    State.EPILOG_AFTER_LT_BANG -> if (b == '-'.code) {
                        state = State.EPILOG_AFTER_LT_BANG_DASH
                    } else {
                        reject()
                    }

                    State.EPILOG_AFTER_LT_BANG_DASH -> if (b == '-'.code) {
                        dashes = 0
                        state = State.IN_COMMENT
                    } else {
                        reject()
                    }

                    State.AFTER_LT -> when {
                        b == '!'.code -> state = State.AFTER_LT_BANG

                        b == '?'.code -> {
                            prevQuestion = false
                            piPrefixLen = 0
                            state = State.IN_PI
                        }

                        b == '/'.code -> {
                            tagNameBuf.reset()
                            state = State.IN_END_TAG_NAME
                        }

                        isXmlWhitespaceByte(b) ||
                            b == '>'.code ||
                            b == '<'.code ||
                            b == '"'.code ||
                            b == '\''.code ||
                            b == '='.code ||
                            b == 0 -> reject()

                        else -> {
                            tagNameBuf.reset()
                            appendTagNameByte(b)
                            state = State.IN_START_TAG_NAME
                        }
                    }

                    State.AFTER_LT_BANG -> when (b) {
                        '-'.code -> state = State.AFTER_LT_BANG_DASH

                        '['.code -> {
                            cdataIndex = 1
                            state = State.IN_CDATA_PREFIX
                        }

                        else -> reject()
                    }

                    State.AFTER_LT_BANG_DASH -> if (b == '-'.code) {
                        dashes = 0
                        state = State.IN_COMMENT
                    } else {
                        reject()
                    }

                    State.IN_CDATA_PREFIX -> if (b == CDATA_PREFIX[cdataIndex].code) {
                        cdataIndex++
                        if (cdataIndex == CDATA_PREFIX.length) {
                            brackets = 0
                            state = State.IN_CDATA
                        }
                    } else {
                        reject()
                    }

                    State.IN_COMMENT -> when {
                        b == '-'.code -> dashes++

                        b == '>'.code && dashes >= 2 -> {
                            dashes = 0
                            state = if (openTags.isEmpty()) State.EPILOG else State.IN_TEXT
                        }

                        else -> dashes = 0
                    }

                    State.IN_PI -> {
                        when (piPrefixLen) {
                            0 -> piPrefixLen = if (b == 'x'.code || b == 'X'.code) 1 else -1

                            1 -> piPrefixLen = if (b == 'm'.code || b == 'M'.code) 2 else -1

                            2 -> piPrefixLen = if (b == 'l'.code || b == 'L'.code) 3 else -1

                            3 -> {
                                val isXmlDeclDelimiter = b < 0x80 &&
                                    (isXmlWhitespaceByte(b) || b == '?'.code || !isAttrNameChar(b.toChar()))
                                if (isXmlDeclDelimiter) reject()
                                piPrefixLen = -1
                            }
                        }
                        if (prevQuestion && b == '>'.code) {
                            prevQuestion = false
                            piPrefixLen = -1
                            state = if (openTags.isEmpty()) State.EPILOG else State.IN_TEXT
                        } else {
                            prevQuestion = b == '?'.code
                        }
                    }

                    State.IN_CDATA -> when {
                        b == ']'.code -> brackets++

                        b == '>'.code && brackets >= 2 -> {
                            brackets = 0
                            state = State.IN_TEXT
                        }

                        else -> brackets = 0
                    }

                    State.IN_START_TAG_NAME -> when {
                        isXmlWhitespaceByte(b) || b == '/'.code -> {
                            currentStartTagName = tagNameBuf.toByteArray().toByteString()
                            tagNameBuf.reset()
                            quote = 0
                            prevByte = b
                            state = State.IN_START_TAG
                        }

                        b == '>'.code -> {
                            val name = tagNameBuf.toByteArray().toByteString()
                            tagNameBuf.reset()
                            pushOpenTag(name)
                            state = State.IN_TEXT
                        }

                        b == '<'.code || b == '"'.code || b == '\''.code || b == '='.code || b == 0 -> reject()

                        else -> appendTagNameByte(b)
                    }

                    State.IN_START_TAG -> {
                        if (quote != 0) {
                            if (b == '<'.code) reject()
                            if (b == quote) quote = 0
                            prevByte = b
                        } else {
                            if (prevByte == '/'.code && b != '>'.code) reject()
                            when (b) {
                                '<'.code -> reject()

                                '"'.code, '\''.code -> {
                                    quote = b
                                    prevByte = b
                                }

                                '>'.code -> {
                                    val name = currentStartTagName ?: reject()
                                    currentStartTagName = null
                                    if (prevByte != '/'.code) pushOpenTag(name)
                                    prevByte = 0
                                    state = State.IN_TEXT
                                }

                                else -> prevByte = b
                            }
                        }
                    }

                    State.IN_END_TAG_NAME -> when {
                        isXmlWhitespaceByte(b) -> {
                            if (tagNameBuf.size() == 0) reject()
                            state = State.IN_END_TAG_WS
                        }

                        b == '>'.code -> {
                            if (tagNameBuf.size() == 0) reject()
                            popAndVerifyEndTag()
                        }

                        b == '<'.code || b == '/'.code || b == 0 -> reject()

                        else -> appendTagNameByte(b)
                    }

                    State.IN_END_TAG_WS -> when {
                        isXmlWhitespaceByte(b) -> Unit
                        b == '>'.code -> popAndVerifyEndTag()
                        else -> reject()
                    }
                }
            }

            companion object {
                private const val CDATA_PREFIX = "[CDATA["
                private const val MAX_STREAMING_NESTING_DEPTH = 8192
                private const val MAX_STREAMING_TAG_NAME_BYTES = 4096
                private const val MAX_STREAMING_OPEN_TAG_BYTES = 256 * 1024
            }
        }

        private fun isXmlWhitespaceByte(b: Int): Boolean =
            b == ' '.code || b == '\t'.code || b == '\r'.code || b == '\n'.code

        private fun isXmlCommentStart(buffer: Buffer): Boolean {
            if (buffer[1L] != '!'.code.toByte()) return false
            if (buffer[2L] != '-'.code.toByte()) return false
            return buffer[3L] == '-'.code.toByte()
        }

        private fun isXmlDoctypeStart(buffer: Buffer): Boolean {
            val expected = "<!DOCTYPE"
            for (i in expected.indices) {
                if (buffer[i.toLong()] != expected[i].code.toByte()) return false
            }
            return isXmlWhitespaceByte(buffer[9L].toInt() and 0xFF)
        }

        private fun isXmlEntityStart(buffer: Buffer): Boolean {
            val expected = "<!ENTITY"
            for (i in expected.indices) {
                if (buffer[i.toLong()] != expected[i].code.toByte()) return false
            }
            return isXmlWhitespaceByte(buffer[8L].toInt() and 0xFF)
        }

        private fun isXmlEntityNameDelimiter(b: Int): Boolean = when {
            isXmlWhitespaceByte(b) -> true
            b == '>'.code || b == '<'.code || b == '"'.code || b == '\''.code -> true
            b == '['.code || b == ']'.code || b == '%'.code -> true
            else -> false
        }

        private fun isXmlName(name: String): Boolean {
            if (name.isEmpty() || !isAttrNameStartChar(name[0])) return false
            for (i in 1 until name.length) {
                if (!isAttrNameChar(name[i])) return false
            }
            return true
        }

        private fun isSvgTagStart(buffer: Buffer): Boolean {
            val b1 = buffer[1L].toInt() and 0xFF
            val b2 = buffer[2L].toInt() and 0xFF
            val b3 = buffer[3L].toInt() and 0xFF
            val b4 = buffer[4L].toInt() and 0xFF
            if (b1 != 's'.code || b2 != 'v'.code || b3 != 'g'.code) return false
            val c4 = b4.toChar()
            return c4 == '>' || c4 == '/' || c4 == ' ' || c4 == '\t' || c4 == '\n' || c4 == '\r'
        }

        private fun parseRootSvgAttributes(rootSvgTag: String): ParsedSvgAttributes {
            if (rootSvgTag.length < 5 || !rootSvgTag.endsWith(">")) {
                return ParsedSvgAttributes(emptyMap(), isWellFormed = false)
            }
            var i = 4
            var end = rootSvgTag.length - 1
            if (end > i && rootSvgTag[end - 1] == '/') {
                end--
            }
            val attrs = HashMap<String, String>()
            while (i < end) {
                val wsStart = i
                while (i < end && isXmlWhitespaceChar(rootSvgTag[i])) {
                    i++
                }
                if (i >= end) break
                if (i == wsStart) return ParsedSvgAttributes(attrs, isWellFormed = false)

                val nameStart = i
                if (!isAttrNameStartChar(rootSvgTag[i])) {
                    return ParsedSvgAttributes(attrs, isWellFormed = false)
                }
                i++
                while (i < end && isAttrNameChar(rootSvgTag[i])) {
                    i++
                }
                val name = rootSvgTag.substring(nameStart, i)

                while (i < end && isXmlWhitespaceChar(rootSvgTag[i])) {
                    i++
                }
                if (i >= end || rootSvgTag[i] != '=') {
                    return ParsedSvgAttributes(attrs, isWellFormed = false)
                }
                i++
                while (i < end && isXmlWhitespaceChar(rootSvgTag[i])) {
                    i++
                }
                if (i >= end) return ParsedSvgAttributes(attrs, isWellFormed = false)

                val quote = rootSvgTag[i]
                if (quote != '"' && quote != '\'') {
                    return ParsedSvgAttributes(attrs, isWellFormed = false)
                }
                i++
                val valueStart = i
                while (i < end && rootSvgTag[i] != quote) {
                    if (rootSvgTag[i] == '<') {
                        return ParsedSvgAttributes(attrs, isWellFormed = false)
                    }
                    i++
                }
                if (i >= end) return ParsedSvgAttributes(attrs, isWellFormed = false)
                val value = rootSvgTag.substring(valueStart, i)
                i++

                if (attrs.containsKey(name)) {
                    return ParsedSvgAttributes(attrs, isWellFormed = false)
                }
                attrs[name] = value
            }
            return ParsedSvgAttributes(attrs, isWellFormed = true)
        }

        private fun isXmlWhitespaceChar(c: Char): Boolean = c == ' ' || c == '\t' || c == '\r' || c == '\n'

        // KXmlParser skips any code unit <= 0x20 when lexing start-tag names, attributes, and empty-tag closers.
        private fun isParserWhitespaceChar(c: Char): Boolean = c <= ' '

        private fun isAttrNameStartChar(c: Char): Boolean = c.isLetter() || c == '_' || c == ':'

        private fun isAttrNameChar(c: Char): Boolean {
            if (isAttrNameStartChar(c) || c.isDigit()) return true
            if (c == '-' || c == '.' || c == '\u00B7') return true
            return c.category == CharCategory.NON_SPACING_MARK || c.category == CharCategory.COMBINING_SPACING_MARK
        }

        private fun parseSvgDimensions(rootTag: RootSvgTag): SvgParsedDimensions {
            if (!rootTag.isComplete || rootTag.content.isEmpty()) {
                return SvgParsedDimensions(null, null, hasUnparsed = true)
            }
            val parsed = parseRootSvgAttributes(rootTag.content)
            if (!parsed.isWellFormed) {
                return SvgParsedDimensions(null, null, hasUnparsed = true)
            }
            if (hasPrefixedSizingAttribute(parsed.attributes.keys)) {
                return SvgParsedDimensions(null, null, hasUnparsed = true)
            }
            val rawXmlns = parsed.attributes["xmlns"]
            if (!isValidSvgXmlns(rawXmlns, rootTag.doctypeEntities)) {
                return SvgParsedDimensions(null, null, hasUnparsed = true)
            }
            val rawViewBox = parsed.attributes["viewBox"]
            val rawWidth = parsed.attributes["width"]
            val rawHeight = parsed.attributes["height"]

            val (width, unparsedW) = parseSvgLengthAttribute(rawWidth)
            val (height, unparsedH) = parseSvgLengthAttribute(rawHeight)

            if (rawViewBox != null) {
                val viewBoxDims = parseViewBoxAttribute(rawViewBox)
                    ?: return SvgParsedDimensions(null, null, hasUnparsed = true)
                val usableAlt = !unparsedW && !unparsedH && width != null && height != null
                val widthDisagrees = width != null && !svgDimensionMatchesViewBox(width, viewBoxDims.first)
                val heightDisagrees = height != null && !svgDimensionMatchesViewBox(height, viewBoxDims.second)
                val hasAmbiguousSizing = unparsedW || unparsedH || widthDisagrees || heightDisagrees
                return SvgParsedDimensions(
                    width = viewBoxDims.first,
                    height = viewBoxDims.second,
                    altWidth = if (usableAlt) width else null,
                    altHeight = if (usableAlt) height else null,
                    hasUnparsed = false,
                    hasAmbiguousSizing = hasAmbiguousSizing,
                )
            }
            return SvgParsedDimensions(
                width = width,
                height = height,
                hasUnparsed = unparsedW || unparsedH,
            )
        }

        private fun isValidSvgXmlns(rawXmlns: String?, doctypeEntities: Map<String, String?>): Boolean {
            if (rawXmlns == null || rawXmlns.isEmpty() || rawXmlns == SVG_NAMESPACE_URI) {
                return true
            }
            if (!rawXmlns.startsWith("&") || !rawXmlns.endsWith(";") || rawXmlns.length <= 2) {
                return false
            }
            val entityName = rawXmlns.substring(1, rawXmlns.length - 1)
            if (entityName in XML_PREDEFINED_ENTITIES) {
                return false
            }
            if (entityName.any { it == '&' || it == ';' || isXmlWhitespaceChar(it) }) {
                return false
            }
            val resolved = doctypeEntities[entityName] ?: return false
            return resolved.isEmpty() || resolved == SVG_NAMESPACE_URI
        }

        private fun hasPrefixedSizingAttribute(names: Set<String>): Boolean = names.any { name ->
            val colon = name.indexOf(':')
            if (colon < 0) {
                false
            } else {
                val local = name.substring(colon + 1)
                local == "viewBox" || local == "width" || local == "height"
            }
        }

        private fun svgDimensionMatchesViewBox(attrPx: Double, viewBoxPx: Double): Boolean {
            if (attrPx.toFloat() == viewBoxPx.toFloat()) return true
            val tolerance = maxOf(1e-4, maxOf(attrPx, viewBoxPx) * 1e-6)
            return abs(attrPx - viewBoxPx) <= tolerance
        }

        private fun parseViewBoxAttribute(raw: String): Pair<Double, Double>? {
            if ('&' in raw) return null
            val match = SVG_VIEWBOX_VALUE_REGEX.matchEntire(raw.trim()) ?: return null
            val minX = match.groupValues[1].toFloatOrNull() ?: return null
            val minY = match.groupValues[2].toFloatOrNull() ?: return null
            val vbWidth = match.groupValues[3].toFloatOrNull() ?: return null
            val vbHeight = match.groupValues[4].toFloatOrNull() ?: return null
            if (!minX.isFinite() || !minY.isFinite()) return null
            if (!vbWidth.isFinite() || !vbHeight.isFinite() || vbWidth <= 0f || vbHeight <= 0f) return null
            val rectW = (minX + vbWidth) - minX
            val rectH = (minY + vbHeight) - minY
            if (!rectW.isFinite() || !rectH.isFinite() || rectW <= 0f || rectH <= 0f) return null
            return rectW.toDouble() to rectH.toDouble()
        }

        private fun parseSvgLengthAttribute(raw: String?): Pair<Double?, Boolean> {
            if (raw == null) return null to false
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null to false
            if ('&' in trimmed) return null to true
            val percentMatch = SVG_PERCENT_VALUE_REGEX.matchEntire(trimmed)
            if (percentMatch != null) {
                val pct = percentMatch.groupValues[1].toDoubleOrNull()
                return if (pct != null && pct.isFinite() && pct > 0.0) null to false else null to true
            }
            val match = SVG_LENGTH_VALUE_REGEX.matchEntire(trimmed) ?: return null to true
            val px = parseSvgLengthPx(match.groupValues[1], match.groupValues[2]) ?: return null to true
            return px to false
        }

        private fun parseSvgLengthPx(raw: String?, unit: String?): Double? {
            val parsed = parsePositiveDouble(raw) ?: return null
            val parsedFloat = parsed.toFloat()
            if (!parsedFloat.isFinite() || parsedFloat <= 0f) return null
            val px = when (unit?.lowercase()) {
                null, "", "px" -> parsed
                "in" -> parsed * 96.0
                "cm" -> parsed * 96.0 / 2.54
                "mm" -> parsed * 96.0 / 25.4
                "pt" -> parsed * 96.0 / 72.0
                "pc" -> parsed * 16.0
                else -> return null
            }
            val pxFloat = px.toFloat()
            return px.takeIf { it.isFinite() && it > 0.0 && pxFloat.isFinite() && pxFloat > 0f }
        }

        private fun parsePositiveDouble(raw: String?): Double? {
            val parsed = raw?.toDoubleOrNull() ?: return null
            return parsed.takeIf { it.isFinite() && it > 0.0 }
        }

        @Suppress("DEPRECATION")
        private fun Bitmap.Config.bytesPerPixel(): Long = when {
            this == Bitmap.Config.ALPHA_8 -> 1L
            this == Bitmap.Config.RGB_565 -> 2L
            this == Bitmap.Config.ARGB_4444 -> 2L
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && this == Bitmap.Config.RGBA_F16 -> 8L
            else -> 4L
        }

        internal fun safeMultiply(a: Long, b: Long): Long? {
            if (a <= 0L || b <= 0L) return null
            if (a > Long.MAX_VALUE / b) return null
            return a * b
        }

        internal fun safeAdd(a: Long, b: Long): Long? {
            if (a < 0L || b < 0L) return null
            if (a > Long.MAX_VALUE - b) return null
            return a + b
        }
    }
}

internal fun decodedImageRetainedBytes(image: Image): Long? {
    if (image !is BitmapImage) {
        return image.size
    }
    val bitmap = image.bitmap
    if (bitmap.isRecycled) return null
    val rowBytes = BudgetedForegroundDecoder.safeMultiply(bitmap.rowBytes.toLong(), bitmap.height.toLong())
        ?: return null
    val allocBytes = bitmap.allocationByteCount.toLong()
    if (allocBytes < 0L) return null
    val primaryBytes = maxOf(image.size.coerceAtLeast(0L), allocBytes, rowBytes)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && bitmap.hasGainmap()) {
        val gainmapBitmap = bitmap.gainmap?.gainmapContents ?: return null
        if (gainmapBitmap.isRecycled) return null
        val gmRowBytes = BudgetedForegroundDecoder.safeMultiply(
            gainmapBitmap.rowBytes.toLong(),
            gainmapBitmap.height.toLong(),
        ) ?: return null
        val gmAlloc = gainmapBitmap.allocationByteCount.toLong()
        if (gmAlloc < 0L) return null
        val gainmapBytes = maxOf(gmAlloc, gmRowBytes)
        return BudgetedForegroundDecoder.safeAdd(primaryBytes, gainmapBytes)
    }
    return primaryBytes
}

internal fun hasUnweighedGainmap(image: Image): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
    val bitmap = (image as? BitmapImage)?.bitmap ?: return false
    return bitmap.isRecycled || bitmap.hasGainmap()
}
