package com.rokt.roktux.imagehandler

import android.content.Context
import androidx.compose.runtime.Immutable
import coil3.ImageLoader
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.Disposable
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.Options
import coil3.svg.SvgDecoder
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.Source
import okio.buffer
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Interceptor as OkHttpInterceptor

internal fun ImageLoader.forLayoutImages(context: Context, ownsOriginal: Boolean = false): LayoutImageLoader =
    LayoutImageLoader(this, context.applicationContext, ownsOriginal)

// ImageLoaderStrategy wraps a caller-supplied loader; shutting it down would clear its shared memory cache.
internal fun ImageHandlingStrategy.ownsCreatedImageLoader(): Boolean =
    this is NetworkStrategy || this is OkHttpClientStrategy || this is OkHttpInterceptorStrategy

internal class LayoutImageLoader(
    private val original: ImageLoader,
    context: Context,
    private val ownsOriginal: Boolean = false,
) : ImageLoader by original {
    // Coil's built component list ends with its engine. A fresh registry keeps rejection ahead of fetching.
    private val rejectionLoader = ImageLoader.Builder(context)
        .memoryCache(null)
        .diskCache(null)
        .components { add(RejectLayoutImage) }
        .build()

    override fun enqueue(request: ImageRequest): Disposable = if (isAllowed(request)) {
        original.enqueue(request.withSafeSvgDecoder())
    } else {
        rejectionLoader.enqueue(request)
    }

    override suspend fun execute(request: ImageRequest): ImageResult = if (isAllowed(request)) {
        original.execute(request.withSafeSvgDecoder())
    } else {
        rejectionLoader.execute(request)
    }

    override fun shutdown() {
        rejectionLoader.shutdown()
        if (ownsOriginal) {
            original.shutdown()
        }
    }

    private fun isAllowed(request: ImageRequest): Boolean = (request.data as? String).isAllowedLayoutImageSource()

    private fun ImageRequest.withSafeSvgDecoder(): ImageRequest = when (val existing = decoderFactory) {
        is BudgetedForegroundDecoderFactory, is SafeDelegatingDecoderFactory -> this
        else -> newBuilder().decoderFactory(SafeDelegatingDecoderFactory(existing)).build()
    }
}

private class SafeDelegatingDecoderFactory(private val delegateFactory: Decoder.Factory?) : Decoder.Factory {
    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        var guarded = BudgetedForegroundDecoder.wrapWithStreamingSvgPrologGuard(result)
        var delegate = delegateFactory?.create(guarded.fetchResult, options, imageLoader)
            ?: imageLoader.components.newDecoder(guarded.fetchResult, options, imageLoader)?.first
            ?: return null
        if (guarded.guard == null && delegate is SvgDecoder) {
            guarded = BudgetedForegroundDecoder.wrapWithStreamingSvgPrologGuard(result, forceGuard = true)
            delegate = delegateFactory?.create(guarded.fetchResult, options, imageLoader)
                ?: imageLoader.components.newDecoder(guarded.fetchResult, options, imageLoader)?.first
                ?: return null
        }
        return Decoder {
            if (guarded.guard?.rejected == true) {
                throw IOException(guarded.guard.rejectionMessage)
            }
            guarded.guard?.arm()
            val source = guarded.fetchResult.source.source()
            if (guarded.guard != null || BudgetedForegroundDecoder.isSvgSource(guarded.fetchResult.mimeType, source)) {
                if (guarded.guard != null) {
                    source.peek().request(BudgetedForegroundDecoder.SVG_HEADER_PEEK_BYTES)
                    if (guarded.guard.rejected) {
                        throw IOException(guarded.guard.rejectionMessage)
                    }
                } else {
                    when (BudgetedForegroundDecoder.inspectSvgGuardPrefix(guarded.fetchResult.mimeType, source)) {
                        BudgetedForegroundDecoder.SvgGuardVerdict.DISALLOWED_PROLOG -> {
                            throw IOException(BudgetedForegroundDecoder.SVG_DOCTYPE_ERROR_MESSAGE)
                        }

                        BudgetedForegroundDecoder.SvgGuardVerdict.DISALLOWED_EMBEDDED_IMAGE -> {
                            throw IOException(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE)
                        }

                        BudgetedForegroundDecoder.SvgGuardVerdict.DISALLOWED_MARKUP -> {
                            throw IOException(BudgetedForegroundDecoder.SVG_INVALID_MARKUP_ERROR_MESSAGE)
                        }

                        BudgetedForegroundDecoder.SvgGuardVerdict.CLEAN,
                        BudgetedForegroundDecoder.SvgGuardVerdict.INCOMPLETE,
                        -> Unit
                    }
                }
            }
            val decoded = try {
                delegate.decode()
            } catch (t: Throwable) {
                if (guarded.guard?.rejected == true && t !is IOException) {
                    throw IOException(guarded.guard.rejectionMessage, t)
                }
                throw t
            }
            if (guarded.guard?.rejected == true) {
                throw IOException(guarded.guard.rejectionMessage)
            }
            decoded
        }
    }
}

internal interface ViewBoxSizedSvgDecoder : Decoder

internal class SafeSvgDecoderFactory(
    private val delegate: Decoder.Factory,
    private val usesViewBoxIntrinsicSize: Boolean = false,
) : Decoder.Factory {
    constructor() : this(delegate = SvgDecoder.Factory(), usesViewBoxIntrinsicSize = true)

    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        delegate.create(result, options, imageLoader) ?: return null
        val guarded = BudgetedForegroundDecoder.wrapWithStreamingSvgPrologGuard(result, forceGuard = true)
        val delegateDecoder = delegate.create(guarded.fetchResult, options, imageLoader) ?: return null
        val decodeBlock: suspend () -> DecodeResult? = {
            if (guarded.guard?.rejected == true) {
                throw IOException(guarded.guard.rejectionMessage)
            }
            guarded.guard?.arm()
            val source = guarded.fetchResult.source.source()
            if (guarded.guard != null) {
                source.peek().request(BudgetedForegroundDecoder.SVG_HEADER_PEEK_BYTES)
                if (guarded.guard.rejected) {
                    throw IOException(guarded.guard.rejectionMessage)
                }
            } else {
                when (BudgetedForegroundDecoder.inspectSvgGuardPrefix(guarded.fetchResult.mimeType, source)) {
                    BudgetedForegroundDecoder.SvgGuardVerdict.DISALLOWED_PROLOG -> {
                        throw IOException(BudgetedForegroundDecoder.SVG_DOCTYPE_ERROR_MESSAGE)
                    }

                    BudgetedForegroundDecoder.SvgGuardVerdict.DISALLOWED_EMBEDDED_IMAGE -> {
                        throw IOException(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE)
                    }

                    BudgetedForegroundDecoder.SvgGuardVerdict.DISALLOWED_MARKUP -> {
                        throw IOException(BudgetedForegroundDecoder.SVG_INVALID_MARKUP_ERROR_MESSAGE)
                    }

                    BudgetedForegroundDecoder.SvgGuardVerdict.CLEAN,
                    BudgetedForegroundDecoder.SvgGuardVerdict.INCOMPLETE,
                    -> Unit
                }
            }
            val decoded = try {
                delegateDecoder.decode()
            } catch (t: Throwable) {
                if (guarded.guard?.rejected == true && t !is IOException) {
                    throw IOException(guarded.guard.rejectionMessage, t)
                }
                throw t
            }
            if (guarded.guard?.rejected == true) {
                throw IOException(guarded.guard.rejectionMessage)
            }
            decoded
        }
        return if (usesViewBoxIntrinsicSize) {
            object : ViewBoxSizedSvgDecoder {
                override suspend fun decode(): DecodeResult? = decodeBlock()
            }
        } else {
            Decoder { decodeBlock() }
        }
    }
}

private object RejectLayoutImage : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult =
        ErrorResult(null, chain.request, IllegalArgumentException("Unsupported layout image source"))
}

private fun boundedSdkMemoryCache(): MemoryCache = GainmapBoundedMemoryCache(
    MemoryCache.Builder()
        .maxSizeBytes(DecodedImageBudget.DEFAULT_MAX_BYTES)
        .build(),
)

private class GainmapBoundedMemoryCache(private val delegate: MemoryCache) : MemoryCache by delegate {
    override fun set(key: MemoryCache.Key, value: MemoryCache.Value) {
        if (hasUnweighedGainmap(value.image)) {
            delegate.remove(key)
            return
        }
        delegate[key] = value
    }
}

/**
 * Provides the Coil [ImageLoader] used to load images for a Rokt layout.
 *
 * Implementations receive the application [Context] rather than an Activity context so the
 * surviving layout ViewModel does not retain a rotated-out Activity.
 */
@Immutable
interface ImageHandlingStrategy {
    /**
     * Returns the [ImageLoader] for layout images.
     *
     * @param context The application [Context].
     */
    fun getImageLoader(context: Context): ImageLoader
}

internal const val DEFAULT_MAX_IMAGE_RESPONSE_BYTES: Long = 10L * 1024L * 1024L
internal const val DEFAULT_IMAGE_CALL_TIMEOUT_SECONDS: Long = 30L

internal fun buildSdkOkHttpClient(interceptor: OkHttpInterceptor? = null): OkHttpClient = OkHttpClient.Builder()
    .callTimeout(DEFAULT_IMAGE_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    .apply {
        if (interceptor != null) {
            addInterceptor(interceptor)
        }
    }
    .build()

internal class BoundedImageCallFactory(
    private val delegate: Call.Factory,
    private val maxResponseBytes: Long = DEFAULT_MAX_IMAGE_RESPONSE_BYTES,
) : Call.Factory {
    init {
        require(maxResponseBytes > 0L) { "maxResponseBytes must be positive" }
    }

    override fun newCall(request: Request): Call = BoundedResponseCall(delegate.newCall(request), maxResponseBytes)
}

private class BoundedResponseCall(private val delegate: Call, private val maxResponseBytes: Long) : Call by delegate {
    override fun execute(): Response = boundResponse(delegate.execute())

    override fun enqueue(responseCallback: Callback) {
        delegate.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    responseCallback.onFailure(this@BoundedResponseCall, e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val bounded = try {
                        boundResponse(response)
                    } catch (e: IOException) {
                        responseCallback.onFailure(this@BoundedResponseCall, e)
                        return
                    }
                    responseCallback.onResponse(this@BoundedResponseCall, bounded)
                }
            },
        )
    }

    override fun clone(): Call = BoundedResponseCall(delegate.clone(), maxResponseBytes)

    private fun boundResponse(response: Response): Response {
        val body = response.body ?: return response
        return try {
            val declaredTooLarge = body.contentLength() > maxResponseBytes ||
                response.headers("Content-Length").any { isDeclaredLengthTooLarge(it, maxResponseBytes) }
            if (declaredTooLarge) {
                throw IOException(
                    "Image response Content-Length exceeds maximum allowed size of $maxResponseBytes bytes",
                )
            }
            response.newBuilder()
                .body(BoundedResponseBody(body, maxResponseBytes))
                .build()
        } catch (t: Throwable) {
            response.close()
            throw t
        }
    }
}

private fun isDeclaredLengthTooLarge(header: String, maxBytes: Long): Boolean {
    val trimmed = header.trim()
    if (trimmed.isEmpty() || !trimmed.all { it in '0'..'9' }) return false
    val parsed = trimmed.toLongOrNull()
    return parsed == null || parsed > maxBytes
}

private class BoundedResponseBody(private val delegate: ResponseBody, private val maxBytes: Long) : ResponseBody() {
    private val boundedSource: BufferedSource = BoundedSource(delegate.source(), maxBytes).buffer()

    override fun contentType(): MediaType? = delegate.contentType()

    override fun contentLength(): Long = delegate.contentLength()

    override fun source(): BufferedSource = boundedSource

    override fun close() {
        try {
            boundedSource.close()
        } finally {
            delegate.close()
        }
    }
}

private class BoundedSource(delegate: Source, private val maxBytes: Long) : ForwardingSource(delegate) {
    private var totalBytesRead = 0L
    private var exceeded = false

    override fun read(sink: Buffer, byteCount: Long): Long {
        require(byteCount >= 0L) { "byteCount < 0: $byteCount" }
        if (exceeded) {
            throw IOException("Image response body exceeds maximum allowed size of $maxBytes bytes")
        }
        if (byteCount == 0L) return 0L

        val remaining = maxBytes - totalBytesRead
        if (remaining <= 0L) {
            val probeBuffer = Buffer()
            val probe = super.read(probeBuffer, 1L)
            if (probe > 0L) {
                exceeded = true
                throw IOException("Image response body exceeds maximum allowed size of $maxBytes bytes")
            }
            return probe
        }

        val bytesRead = super.read(sink, minOf(byteCount, remaining))
        if (bytesRead > 0L) {
            totalBytesRead += bytesRead
        }
        return bytesRead
    }
}

@Immutable
class NetworkStrategy : ImageHandlingStrategy {
    override fun getImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .diskCachePolicy(CachePolicy.DISABLED)
        .memoryCache(::boundedSdkMemoryCache)
        .components {
            add(OkHttpNetworkFetcherFactory(BoundedImageCallFactory(buildSdkOkHttpClient())))
            add(SafeSvgDecoderFactory())
        }.build()
}

@Immutable
class OkHttpClientStrategy(private val client: Call.Factory) : ImageHandlingStrategy {
    override fun getImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .diskCachePolicy(CachePolicy.DISABLED)
        .memoryCache(::boundedSdkMemoryCache)
        .components {
            add(OkHttpNetworkFetcherFactory(BoundedImageCallFactory(client)))
            add(SafeSvgDecoderFactory())
        }.build()
}

@Immutable
class OkHttpInterceptorStrategy(private val interceptor: OkHttpInterceptor) : ImageHandlingStrategy {
    override fun getImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .diskCachePolicy(CachePolicy.DISABLED)
        .memoryCache(::boundedSdkMemoryCache)
        .components {
            add(OkHttpNetworkFetcherFactory(BoundedImageCallFactory(buildSdkOkHttpClient(interceptor))))
            add(SafeSvgDecoderFactory())
        }.build()
}

@Immutable
class ImageLoaderStrategy(private val imageLoader: ImageLoader) : ImageHandlingStrategy {
    override fun getImageLoader(context: Context): ImageLoader = imageLoader.newBuilder()
        .components(
            imageLoader.components.newBuilder()
                .add(SafeSvgDecoderFactory())
                .build(),
        ).build()
}
