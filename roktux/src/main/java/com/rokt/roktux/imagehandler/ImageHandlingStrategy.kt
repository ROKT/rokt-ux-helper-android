package com.rokt.roktux.imagehandler

import android.content.Context
import androidx.compose.runtime.Immutable
import coil3.ImageLoader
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
import okhttp3.OkHttpClient
import java.io.IOException
import okhttp3.Interceptor as OkHttpInterceptor

internal fun ImageLoader.forLayoutImages(context: Context): LayoutImageLoader =
    LayoutImageLoader(this, context.applicationContext)

internal class LayoutImageLoader(private val original: ImageLoader, context: Context) : ImageLoader by original {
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
    }

    private fun isAllowed(request: ImageRequest): Boolean = (request.data as? String).isAllowedLayoutImageSource()

    private fun ImageRequest.withSafeSvgDecoder(): ImageRequest = when (val existing = decoderFactory) {
        is BudgetedForegroundDecoderFactory, is SafeDelegatingDecoderFactory -> this
        else -> newBuilder().decoderFactory(SafeDelegatingDecoderFactory(existing)).build()
    }
}

private class SafeDelegatingDecoderFactory(private val delegateFactory: Decoder.Factory?) : Decoder.Factory {
    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        val guarded = BudgetedForegroundDecoder.wrapWithStreamingSvgPrologGuard(result)
        val delegate = delegateFactory?.create(guarded.fetchResult, options, imageLoader)
            ?: imageLoader.components.newDecoder(guarded.fetchResult, options, imageLoader)?.first
            ?: return null
        return Decoder {
            val source = guarded.fetchResult.source.source()
            if (BudgetedForegroundDecoder.isSvgSource(guarded.fetchResult.mimeType, source)) {
                val verdict = BudgetedForegroundDecoder.inspectSvgPrologPrefix(guarded.fetchResult.mimeType, source)
                if (verdict == BudgetedForegroundDecoder.SvgPrologVerdict.DISALLOWED) {
                    throw IOException("SVG DOCTYPE and ENTITY declarations are not supported")
                }
            }
            val decoded = try {
                delegate.decode()
            } catch (t: Throwable) {
                if (guarded.guard?.rejected == true && t !is IOException) {
                    throw IOException("SVG DOCTYPE and ENTITY declarations are not supported", t)
                }
                throw t
            }
            if (guarded.guard?.rejected == true) {
                throw IOException("SVG DOCTYPE and ENTITY declarations are not supported")
            }
            decoded
        }
    }
}

internal class SafeSvgDecoderFactory(private val delegate: Decoder.Factory = SvgDecoder.Factory()) : Decoder.Factory {
    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        val guarded = BudgetedForegroundDecoder.wrapWithStreamingSvgPrologGuard(result)
        val delegateDecoder = delegate.create(guarded.fetchResult, options, imageLoader) ?: return null
        return Decoder {
            val verdict = BudgetedForegroundDecoder.inspectSvgPrologPrefix(
                guarded.fetchResult.mimeType,
                guarded.fetchResult.source.source(),
            )
            if (verdict == BudgetedForegroundDecoder.SvgPrologVerdict.DISALLOWED) {
                throw IOException("SVG DOCTYPE and ENTITY declarations are not supported")
            }
            val decoded = try {
                delegateDecoder.decode()
            } catch (t: Throwable) {
                if (guarded.guard?.rejected == true && t !is IOException) {
                    throw IOException("SVG DOCTYPE and ENTITY declarations are not supported", t)
                }
                throw t
            }
            if (guarded.guard?.rejected == true) {
                throw IOException("SVG DOCTYPE and ENTITY declarations are not supported")
            }
            decoded
        }
    }
}

private object RejectLayoutImage : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult =
        ErrorResult(null, chain.request, IllegalArgumentException("Unsupported layout image source"))
}

private fun boundedSdkMemoryCache(): MemoryCache = MemoryCache.Builder()
    .maxSizeBytes(DecodedImageBudget.DEFAULT_MAX_BYTES)
    .build()

@Immutable
interface ImageHandlingStrategy {
    fun getImageLoader(context: Context): ImageLoader
}

@Immutable
class NetworkStrategy : ImageHandlingStrategy {
    override fun getImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .diskCachePolicy(CachePolicy.DISABLED)
        .memoryCache(::boundedSdkMemoryCache)
        .components {
            add(OkHttpNetworkFetcherFactory())
            add(SafeSvgDecoderFactory())
        }.build()
}

@Immutable
class OkHttpClientStrategy(private val client: Call.Factory) : ImageHandlingStrategy {
    override fun getImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .diskCachePolicy(CachePolicy.DISABLED)
        .memoryCache(::boundedSdkMemoryCache)
        .components {
            add(OkHttpNetworkFetcherFactory(client))
            add(SafeSvgDecoderFactory())
        }.build()
}

@Immutable
class OkHttpInterceptorStrategy(private val interceptor: OkHttpInterceptor) : ImageHandlingStrategy {
    override fun getImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .diskCachePolicy(CachePolicy.DISABLED)
        .memoryCache(::boundedSdkMemoryCache)
        .components {
            add(OkHttpNetworkFetcherFactory(OkHttpClient.Builder().addInterceptor(interceptor).build()))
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
