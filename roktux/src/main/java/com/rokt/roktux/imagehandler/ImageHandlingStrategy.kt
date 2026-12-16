package com.rokt.roktux.imagehandler

import android.content.Context
import androidx.compose.runtime.Immutable
import coil3.ImageLoader
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.Disposable
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.svg.SvgDecoder
import okhttp3.Call
import okhttp3.OkHttpClient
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

    override fun enqueue(request: ImageRequest): Disposable = loaderFor(request).enqueue(request)

    override suspend fun execute(request: ImageRequest): ImageResult = loaderFor(request).execute(request)

    override fun shutdown() {
        rejectionLoader.shutdown()
    }

    private fun loaderFor(request: ImageRequest): ImageLoader =
        if ((request.data as? String).isAllowedLayoutImageSource()) original else rejectionLoader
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
            add(SvgDecoder.Factory())
        }.build()
}

@Immutable
class OkHttpClientStrategy(private val client: Call.Factory) : ImageHandlingStrategy {
    override fun getImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .diskCachePolicy(CachePolicy.DISABLED)
        .memoryCache(::boundedSdkMemoryCache)
        .components {
            add(OkHttpNetworkFetcherFactory(client))
            add(SvgDecoder.Factory())
        }.build()
}

@Immutable
class OkHttpInterceptorStrategy(private val interceptor: OkHttpInterceptor) : ImageHandlingStrategy {
    override fun getImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .diskCachePolicy(CachePolicy.DISABLED)
        .memoryCache(::boundedSdkMemoryCache)
        .components {
            add(OkHttpNetworkFetcherFactory(OkHttpClient.Builder().addInterceptor(interceptor).build()))
            add(SvgDecoder.Factory())
        }.build()
}

@Immutable
class ImageLoaderStrategy(private val imageLoader: ImageLoader) : ImageHandlingStrategy {
    override fun getImageLoader(context: Context): ImageLoader = imageLoader.newBuilder()
        .components(
            imageLoader.components.newBuilder()
                .add(SvgDecoder.Factory())
                .build(),
        ).build()
}
