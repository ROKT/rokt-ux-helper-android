package com.rokt.roktux.component

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.ScaleFactor
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.BitmapImage
import coil3.ColorImage
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.DecodeResult
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.maxBitmapSize
import coil3.size.Dimension
import coil3.size.Scale
import coil3.size.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import androidx.compose.ui.geometry.Size as ComposeSize

@RunWith(AndroidJUnit4::class)
class ImageDecodeBoundsTest {

    @Test
    fun `resolveMaxImageDecodeDimensionPx uses display longest edge within bounds`() {
        assertEquals(
            MIN_IMAGE_DECODE_DIMENSION_PX,
            resolveMaxImageDecodeDimensionPx(widthPixels = 320, heightPixels = 470),
        )
        assertEquals(
            MIN_IMAGE_DECODE_DIMENSION_PX,
            resolveMaxImageDecodeDimensionPx(widthPixels = 0, heightPixels = 0),
        )
        assertEquals(
            2400,
            resolveMaxImageDecodeDimensionPx(widthPixels = 1080, heightPixels = 2400),
        )
        assertEquals(
            3120,
            resolveMaxImageDecodeDimensionPx(widthPixels = 1440, heightPixels = 3120),
        )
        assertEquals(
            MAX_IMAGE_DECODE_DIMENSION_PX,
            resolveMaxImageDecodeDimensionPx(widthPixels = 7680, heightPixels = 4320),
        )
    }

    @Test
    fun `clampImageDecodeSize caps large and undefined dimensions`() {
        assertEquals(
            Size(2400, 2400),
            clampImageDecodeSize(Size(4096, 4096), maxEdgePx = 2400),
        )
        assertEquals(
            Size(2400, 2400),
            clampImageDecodeSize(Size(Dimension.Undefined, Dimension.Undefined), maxEdgePx = 2400),
        )
    }

    @Test
    fun `clampImageDecodeSize preserves tighter custom limits`() {
        assertEquals(
            Size(512, 256),
            clampImageDecodeSize(Size(512, 256), maxEdgePx = 2400),
        )
        assertEquals(
            Size(512, 2400),
            clampImageDecodeSize(Size(512, 4096), maxEdgePx = 2400),
        )
    }

    @Test
    fun `buildBoundedImageRequest bounds maxBitmapSize without forcing explicit size`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val imageLoader = ImageLoader.Builder(context).build()

        val request = buildBoundedImageRequest(
            context = context,
            imageLoader = imageLoader,
            url = "https://example.com/photo.svg",
            maxEdgePx = 3120,
        )

        assertEquals(Size(3120, 3120), request.maxBitmapSize)
        assertNull(request.defined.sizeResolver)
        assertNull(request.defined.scale)
        assertEquals(Size(Dimension.Undefined, Dimension.Undefined), request.sizeResolver.size())
    }

    @Test
    fun `buildBoundedImageRequest pins original size resolver and fit scale for ContentScale None`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val imageLoader = ImageLoader.Builder(context).build()

        val request = buildBoundedImageRequest(
            context = context,
            imageLoader = imageLoader,
            url = "https://example.com/crop-banner.png",
            maxEdgePx = 3120,
            useOriginalSize = true,
        )

        assertEquals(Size(3120, 3120), request.maxBitmapSize)
        assertNotNull(request.defined.sizeResolver)
        assertEquals(Size.ORIGINAL, request.sizeResolver.size())
        assertEquals(Scale.FIT, request.defined.scale)
        assertEquals(Scale.FIT, request.scale)
    }

    @Test
    fun `buildBoundedImageRequest honors tighter ImageLoader maxBitmapSize default`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val customLimit = Size(512, 256)
        val imageLoader = ImageLoader.Builder(context)
            .maxBitmapSize(customLimit)
            .build()

        val request = buildBoundedImageRequest(
            context = context,
            imageLoader = imageLoader,
            url = "https://example.com/photo.png",
            maxEdgePx = 3120,
        )

        assertEquals(customLimit, request.maxBitmapSize)
        assertNull(request.defined.sizeResolver)
    }

    @Test
    fun `buildBoundedImageRequest defaults maxBitmapSize from display metrics`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val imageLoader = ImageLoader.Builder(context).build()
        val expectedEdge = resolveMaxImageDecodeDimensionPx(context)

        val request = buildBoundedImageRequest(
            context = context,
            imageLoader = imageLoader,
            url = "https://example.com/photo.png",
        )

        assertEquals(Size(expectedEdge, expectedEdge), request.maxBitmapSize)
        assertNull(request.defined.sizeResolver)
    }

    @Test
    fun `buildBoundedImageRequest applies allowHardware when requested`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val imageLoader = ImageLoader.Builder(context).build()
        val expectedEdge = resolveMaxImageDecodeDimensionPx(context)

        val request = buildBoundedImageRequest(
            context = context,
            imageLoader = imageLoader,
            url = "https://example.com/background.png",
            allowHardware = false,
        )

        assertEquals(Size(expectedEdge, expectedEdge), request.maxBitmapSize)
        assertFalse(request.allowHardware)
    }

    @Test
    fun `resolveEffectiveImageContentScale preserves intrinsic scale without stretching short axis`() {
        val scale = resolveEffectiveImageContentScale(
            contentScale = ContentScale.None,
            isSampled = true,
            decodeScaleFactor = 2f,
        )

        // 2048x256 banner decoded to 1024x128 in a 512x512 tile must draw at 2048x256, not 4096x512.
        val bannerFactor = scale.computeScaleFactor(
            srcSize = ComposeSize(1024f, 128f),
            dstSize = ComposeSize(512f, 512f),
        )
        assertEquals(ScaleFactor(2f, 2f), bannerFactor)
        assertEquals(2048f, 1024f * bannerFactor.scaleX, 0.01f)
        assertEquals(256f, 128f * bannerFactor.scaleY, 0.01f)

        // 1600x1200 photo decoded to 800x600 in a 1200x1200 frame restores to 1600x1200 without gaps.
        val photoFactor = scale.computeScaleFactor(
            srcSize = ComposeSize(800f, 600f),
            dstSize = ComposeSize(1200f, 1200f),
        )
        assertEquals(ScaleFactor(2f, 2f), photoFactor)
        assertTrue(800f * photoFactor.scaleX >= 1200f)
        assertTrue(600f * photoFactor.scaleY >= 1200f)
    }

    @Test
    fun `resolveEffectiveImageContentScale keeps unsampled None and other scales unchanged`() {
        assertSame(
            ContentScale.None,
            resolveEffectiveImageContentScale(ContentScale.None, isSampled = false, decodeScaleFactor = 2f),
        )
        assertSame(
            ContentScale.None,
            resolveEffectiveImageContentScale(ContentScale.None, isSampled = true, decodeScaleFactor = 1f),
        )
        assertSame(
            ContentScale.Fit,
            resolveEffectiveImageContentScale(ContentScale.Fit, isSampled = true, decodeScaleFactor = 2f),
        )
        assertSame(
            ContentScale.Crop,
            resolveEffectiveImageContentScale(ContentScale.Crop, isSampled = true, decodeScaleFactor = 2f),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [33])
    fun `oversized crop image decodes within bound and preserves intrinsic drawing size`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val imageLoader = ImageLoader.Builder(context).build()
        val photoFile = File.createTempFile("oversized-crop", ".png", context.cacheDir)
        val bannerFile = File.createTempFile("oversized-banner", ".png", context.cacheDir)
        try {
            val photoBitmap = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
            photoFile.outputStream().use { out ->
                photoBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            photoBitmap.recycle()

            val photoRequest = buildBoundedImageRequest(
                context = context,
                imageLoader = imageLoader,
                url = photoFile.toURI().toString(),
                maxEdgePx = 1024,
                allowHardware = false,
            )
            val photoResult = imageLoader.execute(photoRequest) as SuccessResult

            assertTrue(photoResult.image.width <= 1024)
            assertTrue(photoResult.image.height <= 1024)
            assertTrue(photoResult.isSampled)

            val photoScaleFactor = lookupSampledDecodeScale(photoResult)
            assertTrue(photoScaleFactor > 1f)
            val photoEffectiveScale = resolveEffectiveImageContentScale(
                contentScale = ContentScale.None,
                isSampled = photoResult.isSampled,
                decodeScaleFactor = photoScaleFactor,
            )
            val decodedPhotoSize = ComposeSize(photoResult.image.width.toFloat(), photoResult.image.height.toFloat())
            val photoFrame = ComposeSize(1200f, 1200f)
            val photoFactor = photoEffectiveScale.computeScaleFactor(decodedPhotoSize, photoFrame)

            assertEquals(photoFactor.scaleX, photoFactor.scaleY, 0.0001f)
            assertEquals(1600f, decodedPhotoSize.width * photoFactor.scaleX, 2f)
            assertEquals(1200f, decodedPhotoSize.height * photoFactor.scaleY, 2f)

            val bannerBitmap = Bitmap.createBitmap(2048, 256, Bitmap.Config.ARGB_8888)
            bannerFile.outputStream().use { out ->
                bannerBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bannerBitmap.recycle()

            val bannerRequest = buildBoundedImageRequest(
                context = context,
                imageLoader = imageLoader,
                url = bannerFile.toURI().toString(),
                maxEdgePx = 1024,
                allowHardware = false,
            )
            val bannerResult = imageLoader.execute(bannerRequest) as SuccessResult

            assertTrue(bannerResult.image.width <= 1024)
            assertTrue(bannerResult.image.height <= 1024)
            assertTrue(bannerResult.isSampled)

            val bannerScaleFactor = lookupSampledDecodeScale(bannerResult)
            val bannerEffectiveScale = resolveEffectiveImageContentScale(
                contentScale = ContentScale.None,
                isSampled = bannerResult.isSampled,
                decodeScaleFactor = bannerScaleFactor,
            )
            val decodedBannerSize = ComposeSize(bannerResult.image.width.toFloat(), bannerResult.image.height.toFloat())
            val tileFrame = ComposeSize(512f, 512f)
            val bannerFactor = bannerEffectiveScale.computeScaleFactor(decodedBannerSize, tileFrame)

            assertEquals(2048f, decodedBannerSize.width * bannerFactor.scaleX, 2f)
            assertEquals(256f, decodedBannerSize.height * bannerFactor.scaleY, 2f)
        } finally {
            photoFile.delete()
            bannerFile.delete()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [33])
    fun `oversized background crop keeps bounded bitmap storage and restores draw geometry`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val imageLoader = ImageLoader.Builder(context).build()
        val backgroundFile = File.createTempFile("oversized-bg-crop", ".png", context.cacheDir)
        try {
            val sourceBitmap = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
            backgroundFile.outputStream().use { out ->
                sourceBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            sourceBitmap.recycle()

            val request = buildBoundedImageRequest(
                context = context,
                imageLoader = imageLoader,
                url = backgroundFile.toURI().toString(),
                maxEdgePx = 1024,
                allowHardware = false,
            )
            val background = requireNotNull(imageLoader.execute(request).toDecodedBackgroundImage())

            assertTrue(background.bitmap.width <= 1024)
            assertTrue(background.bitmap.height <= 1024)
            assertTrue(background.isSampled)
            assertTrue(background.decodeScaleFactor > 1f)

            val geometry = computeBackgroundImageDrawGeometry(
                bitmapSize = IntSize(background.bitmap.width, background.bitmap.height),
                containerSize = ComposeSize(1200f, 1200f),
                alignment = Alignment.Center,
                scale = ContentScale.None,
                layoutDirection = LayoutDirection.Ltr,
                isSampled = background.isSampled,
                decodeScaleFactor = background.decodeScaleFactor,
            )

            assertEquals(1600f, geometry.dstSize.width.toFloat(), 2f)
            assertEquals(1200f, geometry.dstSize.height.toFloat(), 2f)
            assertEquals(-200f, geometry.dstOffset.x.toFloat(), 2f)
            assertEquals(0f, geometry.dstOffset.y.toFloat(), 2f)
            assertTrue(background.bitmap.width <= 1024)
            assertTrue(background.bitmap.height <= 1024)
        } finally {
            backgroundFile.delete()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [33])
    fun `concurrent decodes of the same url at different requested sizes retain independent scale metadata`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val imageLoader = ImageLoader.Builder(context).build()
        val photoFile = File.createTempFile("concurrent-sizes", ".png", context.cacheDir)
        try {
            val sourceBitmap = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
            photoFile.outputStream().use { out ->
                sourceBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            sourceBitmap.recycle()

            val url = photoFile.toURI().toString()
            val largeRequest = buildBoundedImageRequest(
                context = context,
                imageLoader = imageLoader,
                url = url,
                maxEdgePx = 1024,
                allowHardware = false,
            )
            val smallRequest = buildBoundedImageRequest(
                context = context,
                imageLoader = imageLoader,
                url = url,
                maxEdgePx = 1024,
                allowHardware = false,
            ).newBuilder()
                .size(Size(400, 400))
                .build()

            val largeDeferred = async(Dispatchers.Default) { imageLoader.execute(largeRequest) as SuccessResult }
            val smallDeferred = async(Dispatchers.Default) { imageLoader.execute(smallRequest) as SuccessResult }
            val largeResult = largeDeferred.await()
            val smallResult = smallDeferred.await()

            val largeScale = lookupSampledDecodeScale(largeResult)
            val smallScale = lookupSampledDecodeScale(smallResult)

            assertTrue(largeScale > 1f)
            assertTrue(smallScale > largeScale)
            assertEquals(1600f, largeResult.image.width * largeScale, 2f)
            assertEquals(1200f, largeResult.image.height * largeScale, 2f)
            assertEquals(1600f, smallResult.image.width * smallScale, 2f)
            assertEquals(1200f, smallResult.image.height * smallScale, 2f)
        } finally {
            photoFile.delete()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [33])
    fun `failed background request preserves configured error image with neutral scale metadata`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val missingFile = File(context.cacheDir, "missing-background-error-test.png")
        missingFile.delete()
        val missingUrl = missingFile.toURI().toString()

        val errorImage = ColorImage(color = Color.RED, width = 64, height = 32)
        val loaderWithError = ImageLoader.Builder(context)
            .error(errorImage)
            .build()
        val requestWithError = buildBoundedImageRequest(
            context = context,
            imageLoader = loaderWithError,
            url = missingUrl,
            maxEdgePx = 1024,
            allowHardware = false,
        )

        val errorResult = loaderWithError.execute(requestWithError)
        assertTrue(errorResult is ErrorResult)
        val decodedFallback = requireNotNull(errorResult.toDecodedBackgroundImage())
        assertEquals(64, decodedFallback.bitmap.width)
        assertEquals(32, decodedFallback.bitmap.height)
        assertEquals(Color.RED, decodedFallback.bitmap.getPixel(0, 0))
        assertFalse(decodedFallback.isSampled)
        assertEquals(1f, decodedFallback.decodeScaleFactor, 0f)

        val loaderWithoutError = ImageLoader.Builder(context).build()
        val requestWithoutError = buildBoundedImageRequest(
            context = context,
            imageLoader = loaderWithoutError,
            url = missingUrl,
            maxEdgePx = 1024,
            allowHardware = false,
        )
        val missingResult = loaderWithoutError.execute(requestWithoutError)
        assertTrue(missingResult is ErrorResult)
        assertNull(missingResult.toDecodedBackgroundImage())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [33])
    fun `sampled original-size decode stays BitmapImage and serves repeat requests from memory cache`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val imageLoader = ImageLoader.Builder(context).build()
        val bannerFile = File.createTempFile("sampled-cache-banner", ".png", context.cacheDir)
        try {
            val sourceBitmap = Bitmap.createBitmap(2048, 256, Bitmap.Config.ARGB_8888)
            bannerFile.outputStream().use { out ->
                sourceBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            sourceBitmap.recycle()

            val request = buildBoundedImageRequest(
                context = context,
                imageLoader = imageLoader,
                url = bannerFile.toURI().toString(),
                maxEdgePx = 1024,
                allowHardware = false,
                useOriginalSize = true,
            )
            assertEquals(Scale.FIT, request.defined.scale)

            val firstResult = imageLoader.execute(request) as SuccessResult
            assertTrue(firstResult.image is BitmapImage)
            assertTrue(firstResult.isSampled)
            assertTrue(firstResult.image.width <= 1024)
            assertTrue(firstResult.image.height <= 1024)
            val firstScale = lookupSampledDecodeScale(firstResult)
            assertTrue(firstScale > 1f)

            val secondResult = imageLoader.execute(request) as SuccessResult
            assertEquals(DataSource.MEMORY_CACHE, secondResult.dataSource)
            assertTrue(secondResult.image is BitmapImage)
            assertTrue(secondResult.isSampled)
            assertEquals(firstScale, lookupSampledDecodeScale(secondResult), 0.0001f)
        } finally {
            bannerFile.delete()
        }
    }

    @Test
    fun `attachSampledDecodeScale preserves raw scale metadata for oversized images`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bannerBitmap = Bitmap.createBitmap(1024, 1, Bitmap.Config.ARGB_8888)
        val tallBitmap = Bitmap.createBitmap(8, 1024, Bitmap.Config.ARGB_8888)
        try {
            val bannerDecoded = attachSampledDecodeScale(
                intrinsicMaxEdge = 33_000,
                decoded = DecodeResult(image = bannerBitmap.asImage(), isSampled = true),
            )
            val bannerRequest = ImageRequest.Builder(context).data("https://example.com/banner.png").build()
            val bannerResult = SuccessResult(image = bannerDecoded.image, request = bannerRequest, isSampled = true)
            val expectedBannerScale = 33_000f / 1024f

            assertEquals(expectedBannerScale, lookupSampledDecodeScale(bannerResult), 0f)
            assertEquals(
                expectedBannerScale,
                requireNotNull(bannerResult.toDecodedBackgroundImage()).decodeScaleFactor,
                0f,
            )

            val tallDecoded = attachSampledDecodeScale(
                intrinsicMaxEdge = 300_000,
                decoded = DecodeResult(image = tallBitmap.asImage(), isSampled = true),
            )
            val tallRequest = ImageRequest.Builder(context).data("https://example.com/tall.png").build()
            val tallResult = SuccessResult(image = tallDecoded.image, request = tallRequest, isSampled = true)

            assertEquals(300_000f / 1024f, lookupSampledDecodeScale(tallResult), 0f)
        } finally {
            bannerBitmap.recycle()
            tallBitmap.recycle()
        }
    }
}
