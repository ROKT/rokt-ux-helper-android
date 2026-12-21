package com.rokt.roktux.component

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.ScaleFactor
import androidx.compose.ui.unit.IntSize
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.Options
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.maxBitmapSize
import coil3.size.Dimension
import coil3.size.Scale
import coil3.size.Size
import coil3.toBitmap
import com.rokt.roktux.imagehandler.BudgetedForegroundDecoder
import com.rokt.roktux.imagehandler.ViewBoxSizedSvgDecoder
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.abs
import androidx.compose.ui.geometry.Size as ComposeSize

internal const val MIN_IMAGE_DECODE_DIMENSION_PX = 1024
internal const val MAX_IMAGE_DECODE_DIMENSION_PX = 4096

private val sampledDecodeScales = Collections.synchronizedMap(WeakHashMap<Bitmap, Float>())
private val sampledIntrinsicSizes = Collections.synchronizedMap(WeakHashMap<Bitmap, IntSize>())

internal data class DecodedBackgroundImage(
    val bitmap: Bitmap,
    val isSampled: Boolean = false,
    val decodeScaleFactor: Float = 1f,
)

internal fun resolveMaxImageDecodeDimensionPx(widthPixels: Int, heightPixels: Int): Int =
    maxOf(widthPixels, heightPixels).coerceIn(MIN_IMAGE_DECODE_DIMENSION_PX, MAX_IMAGE_DECODE_DIMENSION_PX)

internal fun resolveMaxImageDecodeDimensionPx(context: Context): Int {
    val metrics = context.resources.displayMetrics
    return resolveMaxImageDecodeDimensionPx(metrics.widthPixels, metrics.heightPixels)
}

internal fun clampImageDecodeSize(configured: Size, maxEdgePx: Int = MAX_IMAGE_DECODE_DIMENSION_PX): Size {
    val bound = maxEdgePx.coerceAtLeast(1)
    return Size(
        width = clampImageDecodeDimension(configured.width, bound),
        height = clampImageDecodeDimension(configured.height, bound),
    )
}

private fun clampImageDecodeDimension(configured: Dimension, maxEdgePx: Int): Int = when (configured) {
    is Dimension.Pixels -> minOf(configured.px, maxEdgePx).coerceAtLeast(1)
    Dimension.Undefined -> maxEdgePx
}

internal fun buildBoundedImageRequest(
    context: Context,
    imageLoader: ImageLoader,
    url: String,
    maxEdgePx: Int = resolveMaxImageDecodeDimensionPx(context),
    allowHardware: Boolean? = null,
    useOriginalSize: Boolean = false,
): ImageRequest {
    val configuredMaxBitmapSize = ImageRequest.Builder(context)
        .defaults(imageLoader.defaults)
        .build()
        .maxBitmapSize
    val decodeSize = clampImageDecodeSize(configuredMaxBitmapSize, maxEdgePx)
    return ImageRequest.Builder(context)
        .data(url)
        .maxBitmapSize(decodeSize)
        .decoderFactory(SampledScaleRecordingDecoderFactory)
        .apply {
            if (useOriginalSize) {
                size(Size.ORIGINAL)
                scale(Scale.FIT)
            }
            if (allowHardware != null) {
                allowHardware(allowHardware)
            }
        }
        .build()
}

internal fun lookupSampledDecodeScale(result: SuccessResult): Float {
    if (!result.isSampled) return 1f
    val bitmapImage = result.image as? BitmapImage ?: return 1f
    val scale = sampledDecodeScales[bitmapImage.bitmap] ?: return 1f
    return scale.takeIf { it.isFinite() && it > 1f } ?: 1f
}

internal fun lookupSampledIntrinsicSize(result: SuccessResult): IntSize? {
    if (!result.isSampled) return null
    val bitmapImage = result.image as? BitmapImage ?: return null
    return sampledIntrinsicSizes[bitmapImage.bitmap]?.takeIf { it.width > 0 && it.height > 0 }
}

internal fun ImageResult.toDecodedBackgroundImage(): DecodedBackgroundImage? = when (this) {
    is SuccessResult -> DecodedBackgroundImage(
        bitmap = image.toBitmap(),
        isSampled = isSampled,
        decodeScaleFactor = lookupSampledDecodeScale(this),
    )

    is ErrorResult -> image?.let { errorImage ->
        DecodedBackgroundImage(
            bitmap = errorImage.toBitmap(),
            isSampled = false,
            decodeScaleFactor = 1f,
        )
    }
}

internal fun resolveEffectiveImageContentScale(
    contentScale: ContentScale,
    isSampled: Boolean,
    decodeScaleFactor: Float = 1f,
): ContentScale {
    val shouldRestoreIntrinsicScale =
        isSampled && contentScale == ContentScale.None && decodeScaleFactor.isFinite() && decodeScaleFactor > 1f
    return if (shouldRestoreIntrinsicScale) {
        SampledIntrinsicContentScale(decodeScaleFactor)
    } else {
        contentScale
    }
}

private data class PeekedIntrinsicBounds(val rawSize: IntSize, val exifOrientation: Int)

private object SampledScaleRecordingDecoderFactory : Decoder.Factory {
    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        val delegate = imageLoader.components.newDecoder(result, options, imageLoader)?.first ?: return null
        val preferSvgViewBox = delegate is ViewBoxSizedSvgDecoder
        return Decoder {
            val peeked = peekIntrinsicBounds(result, preferSvgViewBox = preferSvgViewBox)
            val decoded = delegate.decode() ?: return@Decoder null
            if (peeked == null) return@Decoder decoded
            val bitmapImage = decoded.image as? BitmapImage
            val decodedSize = bitmapImage?.let { IntSize(it.width, it.height) } ?: IntSize.Zero
            val intrinsicSize = resolveIntrinsicSize(peeked.rawSize, peeked.exifOrientation, decodedSize)
            if (intrinsicSize != null) {
                attachSampledIntrinsicSize(intrinsicSize, decoded)
            }
            attachSampledDecodeScale(maxOf(peeked.rawSize.width, peeked.rawSize.height), decoded)
        }
    }
}

private fun peekIntrinsicBounds(result: SourceFetchResult, preferSvgViewBox: Boolean = false): PeekedIntrinsicBounds? {
    val source = result.source.source()
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching {
        source.peek().inputStream().use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
    }
    if (bounds.outWidth > 0 && bounds.outHeight > 0) {
        val orientation = runCatching {
            val mimeType = bounds.outMimeType ?: result.mimeType
            BudgetedForegroundDecoder.readExifOrientation(source, mimeType)
        }.getOrDefault(BudgetedForegroundDecoder.EXIF_ORIENTATION_UNKNOWN)
        return PeekedIntrinsicBounds(
            rawSize = IntSize(bounds.outWidth, bounds.outHeight),
            exifOrientation = orientation,
        )
    }
    val svgSize = runCatching {
        BudgetedForegroundDecoder.peekSvgIntrinsicSizePx(result.mimeType, source, preferViewBox = preferSvgViewBox)
    }.getOrNull() ?: return null
    return PeekedIntrinsicBounds(
        rawSize = IntSize(svgSize.first, svgSize.second),
        exifOrientation = 1,
    )
}

internal fun resolveIntrinsicSize(rawSize: IntSize, exifOrientation: Int, decodedSize: IntSize): IntSize? {
    if (rawSize.width <= 0 || rawSize.height <= 0) return null
    if (exifOrientation in 5..8) {
        return IntSize(rawSize.height, rawSize.width)
    }
    if (exifOrientation == BudgetedForegroundDecoder.EXIF_ORIENTATION_UNKNOWN) {
        if (rawSize.width == rawSize.height) return rawSize
        if (decodedSize.width <= 0 || decodedSize.height <= 0 || decodedSize.width == decodedSize.height) {
            return null
        }
        val rawWide = rawSize.width > rawSize.height
        val decodedWide = decodedSize.width > decodedSize.height
        return if (rawWide != decodedWide) {
            IntSize(rawSize.height, rawSize.width)
        } else {
            rawSize
        }
    }
    return rawSize
}

internal fun attachSampledIntrinsicSize(intrinsicSize: IntSize, decoded: DecodeResult): DecodeResult {
    if (!decoded.isSampled || intrinsicSize.width <= 0 || intrinsicSize.height <= 0) return decoded
    val bitmapImage = decoded.image as? BitmapImage ?: return decoded
    val decodedSize = IntSize(bitmapImage.width, bitmapImage.height)
    if (!matchesDecodedAspectRatio(intrinsicSize, decodedSize)) return decoded
    sampledIntrinsicSizes[bitmapImage.bitmap] = intrinsicSize
    return decoded
}

internal fun matchesDecodedAspectRatio(intrinsicSize: IntSize, decodedSize: IntSize): Boolean {
    if (intrinsicSize.width <= 0 || intrinsicSize.height <= 0) return false
    if (decodedSize.width <= 0 || decodedSize.height <= 0) return false
    if (intrinsicSize.width < decodedSize.width || intrinsicSize.height < decodedSize.height) return false
    if (intrinsicSize == decodedSize) return false
    val scale = maxOf(decodedSize.width, decodedSize.height).toDouble() /
        maxOf(intrinsicSize.width, intrinsicSize.height).toDouble()
    val expectedWidth = intrinsicSize.width * scale
    val expectedHeight = intrinsicSize.height * scale
    return abs(expectedWidth - decodedSize.width) <= 1.0 && abs(expectedHeight - decodedSize.height) <= 1.0
}

internal fun attachSampledDecodeScale(intrinsicMaxEdge: Int, decoded: DecodeResult): DecodeResult {
    if (!decoded.isSampled || intrinsicMaxEdge <= 0) return decoded
    val bitmapImage = decoded.image as? BitmapImage ?: return decoded
    val decodedMaxEdge = maxOf(bitmapImage.width, bitmapImage.height)
    if (decodedMaxEdge <= 0) return decoded
    val scale = intrinsicMaxEdge.toFloat() / decodedMaxEdge.toFloat()
    if (scale.isFinite() && scale > 1f) {
        sampledDecodeScales[bitmapImage.bitmap] = scale
    }
    return decoded
}

private data class SampledIntrinsicContentScale(private val scale: Float) : ContentScale {
    override fun computeScaleFactor(srcSize: ComposeSize, dstSize: ComposeSize): ScaleFactor = ScaleFactor(scale, scale)
}
