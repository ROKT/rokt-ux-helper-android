package com.rokt.roktux.component

import android.graphics.Bitmap
import android.graphics.Gainmap
import android.graphics.drawable.ColorDrawable
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.asImage
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.bitmapConfig
import coil3.request.maxBitmapSize
import coil3.size.Dimension
import coil3.size.Precision
import coil3.size.Scale
import com.rokt.roktux.imagehandler.BudgetedForegroundDecoder
import com.rokt.roktux.imagehandler.OkHttpInterceptorStrategy
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import coil3.size.Size as CoilSize

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackgroundImageTest {

    @Test
    fun `buildBackgroundImageRequest disables hardware bitmaps and requests ARGB_8888`() {
        val context = RuntimeEnvironment.getApplication()
        val imageLoader = ImageLoader.Builder(context).build()
        val request = buildBackgroundImageRequest(context, imageLoader, "https://example.com/bg.png")

        assertFalse(request.allowHardware)
        assertEquals(Bitmap.Config.ARGB_8888, request.bitmapConfig)
        assertEquals("https://example.com/bg.png", request.data)
        assertEquals(CoilSize(BACKGROUND_RENDITION_EDGE, BACKGROUND_RENDITION_EDGE), request.maxBitmapSize)
        assertEquals(CoilSize.ORIGINAL, runBlocking { request.sizeResolver.size() })
        assertEquals(Scale.FIT, request.scale)
        assertEquals(Precision.INEXACT, request.precision)
        val widthPx = (request.maxBitmapSize.width as Dimension.Pixels).px.toLong()
        val heightPx = (request.maxBitmapSize.height as Dimension.Pixels).px.toLong()
        assertTrue(widthPx * heightPx * 4L <= BACKGROUND_RENDITION_BYTES.toLong())
    }

    @Test
    fun `boundBackgroundDecodeSizeToBudget shrinks decode dimensions to fit tight reservation`() {
        val fullPeakBytes = 1024L * 1024L * BACKGROUND_PEAK_DECODE_BYTES_PER_PIXEL
        assertEquals(fullPeakBytes, estimateBackgroundDecodeBytes(CoilSize(1024, 1024)))
        assertEquals(
            CoilSize(1024, 1024),
            boundBackgroundDecodeSizeToBudget(CoilSize(1024, 1024), fullPeakBytes),
        )

        val square = boundBackgroundDecodeSizeToBudget(CoilSize(1024, 1024), 1024L * 1024L)
        assertEquals(CoilSize(256, 256), square)
        assertTrue(estimateBackgroundDecodeBytes(square) <= 1024L * 1024L)

        val asymmetric = boundBackgroundDecodeSizeToBudget(CoilSize(512, 1024), 512L * 1024L)
        assertEquals(CoilSize(128, 256), asymmetric)
        assertTrue(estimateBackgroundDecodeBytes(asymmetric) <= 512L * 1024L)
    }

    @Test
    fun `thin 3072x4 crop background preserves exact original intrinsic dimensions after downsampling`() = runBlocking {
        val url = "https://example.com/crop-thin-3072x4.png"
        val thinPng = solidGrayscalePng(width = 3072, height = 4)
        val context = RuntimeEnvironment.getApplication()
        val strategy = OkHttpInterceptorStrategy { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(thinPng.toResponseBody("image/png".toMediaType()))
                .build()
        }
        val imageLoader = strategy.getImageLoader(context)
        val request = buildBackgroundImageRequest(context, imageLoader, url)
        val result = imageLoader.execute(request) as SuccessResult
        val bitmap = (result.image as BitmapImage).bitmap

        assertTrue(bitmap.width <= BACKGROUND_RENDITION_EDGE)
        assertTrue(bitmap.height <= BACKGROUND_RENDITION_EDGE)
        assertEquals(IntSize(3072, 4), lookupSampledIntrinsicSize(result))

        val geometry = computeBackgroundImageDrawGeometry(
            bitmapSize = checkNotNull(lookupSampledIntrinsicSize(result)),
            containerSize = Size(300f, 200f),
            alignment = Alignment.Center,
            scale = ContentScale.None,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertEquals(IntSize(3072, 4), geometry.dstSize)
    }

    @Test
    fun `resolveIntrinsicSize accounts for EXIF orientation and unknown orientation swaps`() {
        assertEquals(
            IntSize(3072, 4),
            resolveIntrinsicSize(IntSize(3072, 4), exifOrientation = 1, decodedSize = IntSize(1024, 1)),
        )
        assertEquals(
            IntSize(4, 3072),
            resolveIntrinsicSize(IntSize(3072, 4), exifOrientation = 6, decodedSize = IntSize(1, 1024)),
        )
        assertEquals(
            IntSize(4, 3072),
            resolveIntrinsicSize(IntSize(3072, 4), exifOrientation = 8, decodedSize = IntSize(1, 1024)),
        )
        assertEquals(
            IntSize(4, 3072),
            resolveIntrinsicSize(
                IntSize(3072, 4),
                exifOrientation = BudgetedForegroundDecoder.EXIF_ORIENTATION_UNKNOWN,
                decodedSize = IntSize(1, 1024),
            ),
        )
        assertEquals(
            IntSize(3072, 4),
            resolveIntrinsicSize(
                IntSize(3072, 4),
                exifOrientation = BudgetedForegroundDecoder.EXIF_ORIENTATION_UNKNOWN,
                decodedSize = IntSize(1024, 1),
            ),
        )
    }

    @Test
    fun `rasterizeBackgroundImage bounds drawable allocation to the assigned byte budget`() {
        val drawable = object : ColorDrawable(android.graphics.Color.BLUE) {
            override fun getIntrinsicWidth(): Int = 1024
            override fun getIntrinsicHeight(): Int = 1024
        }
        val raster = rasterizeBackgroundImage(
            image = drawable.asImage(),
            intrinsicSize = IntSize(1024, 1024),
            maxBytes = 1024L * 1024L,
        )
        assertEquals(IntSize(512, 512), IntSize(raster.width, raster.height))
        assertTrue(raster.allocationByteCount.toLong() <= 1024L * 1024L)
    }

    @Test
    fun `large 4096x4096 crop background decodes within rendition budget while preserving intrinsic geometry`() = runBlocking {
        val url = "https://example.com/crop-4096.png"
        val largePng = solidGrayscalePng(width = 4096, height = 4096)
        val context = RuntimeEnvironment.getApplication()
        val strategy = OkHttpInterceptorStrategy { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(largePng.toResponseBody("image/png".toMediaType()))
                .build()
        }
        val imageLoader = strategy.getImageLoader(context)
        val request = buildBackgroundImageRequest(context, imageLoader, url)
        val result = imageLoader.execute(request) as SuccessResult
        val bitmap = (result.image as BitmapImage).bitmap

        assertTrue(bitmap.width <= BACKGROUND_RENDITION_EDGE)
        assertTrue(bitmap.height <= BACKGROUND_RENDITION_EDGE)
        assertTrue(bitmap.allocationByteCount <= BACKGROUND_RENDITION_BYTES)

        val scale = lookupSampledDecodeScale(result)
        val intrinsic = restoredIntrinsicSize(IntSize(bitmap.width, bitmap.height), scale)
        assertEquals(IntSize(4096, 4096), intrinsic)

        val geometry = computeBackgroundImageDrawGeometry(
            bitmapSize = intrinsic,
            containerSize = Size(300f, 200f),
            alignment = Alignment.Center,
            scale = ContentScale.None,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertEquals(IntSize(4096, 4096), geometry.dstSize)
    }

    @Test
    fun `small SVG background preserves declared intrinsic size while large SVG stays bounded`() = runBlocking {
        val smallUrl = "https://example.com/bg-small.svg"
        val largeUrl = "https://example.com/bg-large.svg"
        val smallSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="200" height="200" viewBox="0 0 200 200"><rect width="200" height="200" fill="#ff0000"/></svg>"""
        val largeSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="4096" height="4096" viewBox="0 0 4096 4096"><rect width="4096" height="4096" fill="#00ff00"/></svg>"""
        val context = RuntimeEnvironment.getApplication()
        val strategy = OkHttpInterceptorStrategy { chain ->
            val body = if (chain.request().url.toString() == smallUrl) smallSvg else largeSvg
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody("image/svg+xml".toMediaType()))
                .build()
        }
        val imageLoader = strategy.getImageLoader(context)

        val smallResult = imageLoader.execute(buildBackgroundImageRequest(context, imageLoader, smallUrl)) as SuccessResult
        val smallDecoded = IntSize(smallResult.image.width, smallResult.image.height)
        val smallIntrinsic = restoredIntrinsicSize(smallDecoded, lookupSampledDecodeScale(smallResult))
        assertEquals(IntSize(200, 200), smallDecoded)
        assertEquals(IntSize(200, 200), smallIntrinsic)
        for (contentScale in listOf(ContentScale.None, ContentScale.Inside)) {
            val geometry = computeBackgroundImageDrawGeometry(
                bitmapSize = smallIntrinsic,
                containerSize = Size(600f, 600f),
                alignment = Alignment.Center,
                scale = contentScale,
                layoutDirection = LayoutDirection.Ltr,
            )
            assertEquals(IntSize(200, 200), geometry.dstSize)
        }

        val largeResult = imageLoader.execute(buildBackgroundImageRequest(context, imageLoader, largeUrl)) as SuccessResult
        val largeDecoded = IntSize(largeResult.image.width, largeResult.image.height)
        assertTrue(largeDecoded.width <= BACKGROUND_RENDITION_EDGE)
        assertTrue(largeDecoded.height <= BACKGROUND_RENDITION_EDGE)
        val largeIntrinsic = restoredIntrinsicSize(largeDecoded, lookupSampledDecodeScale(largeResult))
        assertEquals(IntSize(4096, 4096), largeIntrinsic)
        val largeCropGeometry = computeBackgroundImageDrawGeometry(
            bitmapSize = largeIntrinsic,
            containerSize = Size(300f, 200f),
            alignment = Alignment.Center,
            scale = ContentScale.None,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertEquals(IntSize(4096, 4096), largeCropGeometry.dstSize)
    }

    @Test
    fun `SVG background with mismatched width height and viewBox draws undistorted at viewBox size`() = runBlocking {
        val url = "https://example.com/bg-mismatched-aspect.svg"
        val svg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="300" height="150" viewBox="0 0 100 100"><rect width="100" height="100" fill="#0000ff"/></svg>"""
        val context = RuntimeEnvironment.getApplication()
        val strategy = OkHttpInterceptorStrategy { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(svg.toResponseBody("image/svg+xml".toMediaType()))
                .build()
        }
        val imageLoader = strategy.getImageLoader(context)
        val result = imageLoader.execute(buildBackgroundImageRequest(context, imageLoader, url)) as SuccessResult
        val decoded = IntSize(result.image.width, result.image.height)

        assertEquals(IntSize(100, 100), decoded)
        assertNull(lookupSampledIntrinsicSize(result))
        assertEquals(1f, lookupSampledDecodeScale(result))

        val intrinsic = lookupSampledIntrinsicSize(result)
            ?: restoredIntrinsicSize(decoded, lookupSampledDecodeScale(result))
        assertEquals(IntSize(100, 100), intrinsic)
        val geometry = computeBackgroundImageDrawGeometry(
            bitmapSize = intrinsic,
            containerSize = Size(300f, 300f),
            alignment = Alignment.Center,
            scale = ContentScale.None,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertEquals(IntSize(100, 100), geometry.dstSize)
    }

    @Test
    fun `large crop SVG with differing width height and viewBox restores viewBox geometry on built-in loader`() = runBlocking {
        val url = "https://example.com/bg-large-viewbox.svg"
        val svg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="1600" height="1200" viewBox="0 0 2400 1800"><rect width="2400" height="1800" fill="#00ff00"/></svg>"""
        val context = RuntimeEnvironment.getApplication()
        val strategy = OkHttpInterceptorStrategy { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(svg.toResponseBody("image/svg+xml".toMediaType()))
                .build()
        }
        val imageLoader = strategy.getImageLoader(context)
        val result = imageLoader.execute(buildBackgroundImageRequest(context, imageLoader, url)) as SuccessResult
        val decoded = IntSize(result.image.width, result.image.height)

        assertTrue(decoded.width <= BACKGROUND_RENDITION_EDGE)
        assertTrue(decoded.height <= BACKGROUND_RENDITION_EDGE)
        assertEquals(IntSize(2400, 1800), lookupSampledIntrinsicSize(result))

        val geometry = computeBackgroundImageDrawGeometry(
            bitmapSize = checkNotNull(lookupSampledIntrinsicSize(result)),
            containerSize = Size(300f, 200f),
            alignment = Alignment.Center,
            scale = ContentScale.None,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertEquals(IntSize(2400, 1800), geometry.dstSize)
    }

    @Test
    fun `matchesDecodedAspectRatio rejects distorted intrinsic sizes and accepts downsampled thin crops`() {
        assertTrue(matchesDecodedAspectRatio(IntSize(4096, 4096), IntSize(1024, 1024)))
        assertTrue(matchesDecodedAspectRatio(IntSize(3072, 4), IntSize(1024, 1)))
        assertTrue(matchesDecodedAspectRatio(IntSize(4, 3072), IntSize(1, 1024)))
        assertFalse(matchesDecodedAspectRatio(IntSize(300, 150), IntSize(100, 100)))
        assertFalse(matchesDecodedAspectRatio(IntSize(24, 24), IntSize(960, 960)))
        assertFalse(matchesDecodedAspectRatio(IntSize(100, 100), IntSize(100, 100)))
    }

    @Test
    fun `peekSvgIntrinsicSizePx returns null when viewBox and explicit width or height disagree`() {
        val mismatched =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 -960 960 960"/>"""
        val scaledViewBox =
            """<svg xmlns="http://www.w3.org/2000/svg" width="1600" height="1200" viewBox="0 0 2400 1800"/>"""
        val distortedAspect =
            """<svg xmlns="http://www.w3.org/2000/svg" width="300" height="150" viewBox="0 0 100 100"/>"""
        val partialWidth =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" viewBox="0 0 960 960"/>"""
        val unparsedUnits =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24em" height="24em" viewBox="0 0 960 960"/>"""
        val viewBoxOnly =
            """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 4096 4096"/>"""
        val widthHeightOnly =
            """<svg xmlns="http://www.w3.org/2000/svg" width="4096" height="4096"/>"""
        val matchingBoth =
            """<svg xmlns="http://www.w3.org/2000/svg" width="4096" height="4096" viewBox="0 0 4096 4096"/>"""
        val percentWithViewBox =
            """<svg xmlns="http://www.w3.org/2000/svg" width="100%" height="100%" viewBox="0 0 4096 4096"/>"""
        val singleMatchingWidth =
            """<svg xmlns="http://www.w3.org/2000/svg" width="4096" viewBox="0 0 4096 4096"/>"""
        val matchingDecimals =
            """<svg xmlns="http://www.w3.org/2000/svg" width="1366.7" height="768.3" viewBox="0 0 1366.7 768.3"/>"""
        val matchingDecimalsNonZeroOrigin =
            """<svg xmlns="http://www.w3.org/2000/svg" width="1366.7" height="768.3" viewBox="10 20 1366.7 768.3"/>"""
        val mismatchedDecimals =
            """<svg xmlns="http://www.w3.org/2000/svg" width="1366.7" height="768.3" viewBox="0 0 1367.0 768.3"/>"""
        val invalidPercent =
            """<svg xmlns="http://www.w3.org/2000/svg" width="0%" height="100%" viewBox="0 0 4096 4096"/>"""

        assertNull(
            BudgetedForegroundDecoder.peekSvgIntrinsicSizePx(
                "image/svg+xml",
                Buffer().writeUtf8(mismatched),
            ),
        )
        assertNull(
            BudgetedForegroundDecoder.peekSvgIntrinsicSizePx(
                "image/svg+xml",
                Buffer().writeUtf8(scaledViewBox),
            ),
        )
        assertEquals(
            2400 to 1800,
            BudgetedForegroundDecoder.peekSvgIntrinsicSizePx(
                "image/svg+xml",
                Buffer().writeUtf8(scaledViewBox),
                preferViewBox = true,
            ),
        )
        assertNull(
            BudgetedForegroundDecoder.peekSvgIntrinsicSizePx(
                "image/svg+xml",
                Buffer().writeUtf8(distortedAspect),
            ),
        )
        assertEquals(
            0,
            BudgetedForegroundDecoder.peekSvgIntrinsicMaxEdgePx(
                "image/svg+xml",
                Buffer().writeUtf8(partialWidth),
            ),
        )
        assertEquals(
            0,
            BudgetedForegroundDecoder.peekSvgIntrinsicMaxEdgePx(
                "image/svg+xml",
                Buffer().writeUtf8(unparsedUnits),
            ),
        )
        assertEquals(
            4096,
            BudgetedForegroundDecoder.peekSvgIntrinsicMaxEdgePx(
                "image/svg+xml",
                Buffer().writeUtf8(viewBoxOnly),
            ),
        )
        assertEquals(
            4096,
            BudgetedForegroundDecoder.peekSvgIntrinsicMaxEdgePx(
                "image/svg+xml",
                Buffer().writeUtf8(widthHeightOnly),
            ),
        )
        assertEquals(
            4096,
            BudgetedForegroundDecoder.peekSvgIntrinsicMaxEdgePx(
                "image/svg+xml",
                Buffer().writeUtf8(matchingBoth),
            ),
        )
        assertEquals(
            4096,
            BudgetedForegroundDecoder.peekSvgIntrinsicMaxEdgePx(
                "image/svg+xml",
                Buffer().writeUtf8(percentWithViewBox),
            ),
        )
        assertEquals(
            4096,
            BudgetedForegroundDecoder.peekSvgIntrinsicMaxEdgePx(
                "image/svg+xml",
                Buffer().writeUtf8(singleMatchingWidth),
            ),
        )
        assertEquals(
            1367,
            BudgetedForegroundDecoder.peekSvgIntrinsicMaxEdgePx(
                "image/svg+xml",
                Buffer().writeUtf8(matchingDecimals),
            ),
        )
        assertEquals(
            1367,
            BudgetedForegroundDecoder.peekSvgIntrinsicMaxEdgePx(
                "image/svg+xml",
                Buffer().writeUtf8(matchingDecimalsNonZeroOrigin),
            ),
        )
        assertNull(
            BudgetedForegroundDecoder.peekSvgIntrinsicSizePx(
                "image/svg+xml",
                Buffer().writeUtf8(mismatchedDecimals),
            ),
        )
        assertEquals(
            0,
            BudgetedForegroundDecoder.peekSvgIntrinsicMaxEdgePx(
                "image/svg+xml",
                Buffer().writeUtf8(invalidPercent),
            ),
        )
    }

    @Test
    fun `over-budget F16 background falls back to bounded ARGB_8888`() {
        val source = redBitmap(8, 4, Bitmap.Config.RGBA_F16)
        val drawnBitmaps = mutableListOf<Bitmap>()
        // 8 x 4 in F16 is 256 bytes (over 128-byte budget), but 8 x 4 in ARGB_8888 is 128 bytes (fits).
        val output = render(onImageDrawn = drawnBitmaps::add) {
            drawBackgroundImage(
                image = source.asImageBitmap(),
                alignment = Alignment.BottomEnd,
                scale = ContentScale.None,
                byteBudget = 128L,
            )
            drawContent()
        }

        assertEquals(1, drawnBitmaps.size)
        val drawn = drawnBitmaps.single()
        assertNotSame(source, drawn)
        assertEquals(Bitmap.Config.ARGB_8888, drawn.config)
        assertEquals(8, drawn.width)
        assertEquals(4, drawn.height)
        assertTrue(drawn.allocationByteCount.toLong() <= 128L)
        assertTrue(drawn.rowBytes.toLong() * drawn.height <= 128L)
        assertEquals(android.graphics.Color.RED, output.getPixel(8, 12))
        assertEquals(android.graphics.Color.RED, output.getPixel(15, 15))
        assertEquals(android.graphics.Color.TRANSPARENT, output.getPixel(7, 12))
        assertEquals(android.graphics.Color.TRANSPARENT, output.getPixel(8, 11))
        assertEquals(android.graphics.Color.BLUE, output.getPixel(0, 0))
    }

    @Test
    fun `over-budget F16 background scales fallback proportionally while preserving draw geometry`() {
        val source = redBitmap(12, 6, Bitmap.Config.RGBA_F16)
        val drawnBitmaps = mutableListOf<Bitmap>()
        // Budget 128 bytes = 32 ARGB_8888 pixels -> 8 x 4 fallback (2:1 aspect preserved), drawn at 12 x 6 BottomEnd.
        val output = render(onImageDrawn = drawnBitmaps::add) {
            drawBackgroundImage(
                image = source.asImageBitmap(),
                alignment = Alignment.BottomEnd,
                scale = ContentScale.None,
                byteBudget = 128L,
            )
            drawContent()
        }

        assertEquals(1, drawnBitmaps.size)
        val drawn = drawnBitmaps.single()
        assertNotSame(source, drawn)
        assertEquals(Bitmap.Config.ARGB_8888, drawn.config)
        assertEquals(8, drawn.width)
        assertEquals(4, drawn.height)
        assertTrue(drawn.allocationByteCount.toLong() <= 128L)
        assertTrue(drawn.rowBytes.toLong() * drawn.height <= 128L)
        assertEquals(android.graphics.Color.RED, output.getPixel(4, 10))
        assertEquals(android.graphics.Color.RED, output.getPixel(15, 15))
        assertEquals(android.graphics.Color.TRANSPARENT, output.getPixel(3, 10))
        assertEquals(android.graphics.Color.TRANSPARENT, output.getPixel(4, 9))
        assertEquals(android.graphics.Color.BLUE, output.getPixel(0, 0))
    }

    @Test
    fun `gainmap bytes pushing an in-budget base over budget trigger bounded SDR fallback`() {
        val source = redBitmap(4, 4, Bitmap.Config.RGBA_F16).apply {
            setGainmap(Gainmap(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)))
        }
        val drawnBitmaps = mutableListOf<Bitmap>()
        // Base is 4 x 4 x 8 = 128 bytes (fits 140-byte budget alone), gainmap adds 64 bytes -> 192 > 140.
        val output = render(onImageDrawn = drawnBitmaps::add) {
            drawBackgroundImage(
                image = source.asImageBitmap(),
                alignment = Alignment.TopStart,
                scale = ContentScale.None,
                byteBudget = 140L,
            )
            drawContent()
        }

        assertEquals(1, drawnBitmaps.size)
        val drawn = drawnBitmaps.single()
        assertNotSame(source, drawn)
        assertEquals(Bitmap.Config.ARGB_8888, drawn.config)
        assertFalse(drawn.hasGainmap())
        assertTrue(drawn.allocationByteCount.toLong() <= 140L)
        assertTrue(drawn.rowBytes.toLong() * drawn.height <= 140L)
        assertEquals(android.graphics.Color.BLUE, output.getPixel(0, 0))
        assertEquals(android.graphics.Color.RED, output.getPixel(3, 3))
    }

    @Test
    fun `gainmapped F16 background with unadmitted backing still renders via bounded SDR fallback`() {
        val unadmittedBacking = redBitmap(8, 4, Bitmap.Config.RGBA_F16).apply {
            reconfigure(4, 4, Bitmap.Config.RGBA_F16)
            eraseColor(android.graphics.Color.RED)
            setGainmap(Gainmap(Bitmap.createBitmap(2, 2, Bitmap.Config.ALPHA_8)))
        }
        val backingBudget = unadmittedBacking.rowBytes.toLong() * unadmittedBacking.height
        assertTrue(unadmittedBacking.allocationByteCount > backingBudget)
        val drawnBitmaps = mutableListOf<Bitmap>()
        val output = render(onImageDrawn = drawnBitmaps::add) {
            drawBackgroundImage(
                image = unadmittedBacking.asImageBitmap(),
                alignment = Alignment.TopStart,
                scale = ContentScale.None,
                byteBudget = backingBudget,
            )
            drawContent()
        }

        assertEquals(1, drawnBitmaps.size)
        val drawn = drawnBitmaps.single()
        assertNotSame(unadmittedBacking, drawn)
        assertEquals(Bitmap.Config.ARGB_8888, drawn.config)
        assertFalse(drawn.hasGainmap())
        assertTrue(drawn.allocationByteCount.toLong() <= backingBudget)
        assertTrue(drawn.rowBytes.toLong() * drawn.height <= backingBudget)
        assertEquals(android.graphics.Color.BLUE, output.getPixel(0, 0))
        assertEquals(android.graphics.Color.RED, output.getPixel(3, 3))
    }

    @Test
    fun `in-budget gainmapped F16 background draws source directly without fallback`() {
        val source = redBitmap(4, 4, Bitmap.Config.RGBA_F16).apply {
            setGainmap(Gainmap(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)))
        }
        val drawnBitmaps = mutableListOf<Bitmap>()
        val output = render(layout = IntSize(4, 4), onImageDrawn = drawnBitmaps::add) {
            drawBackgroundImage(
                image = source.asImageBitmap(),
                alignment = Alignment.TopStart,
                scale = ContentScale.Fit,
                byteBudget = 256L,
            )
            drawContent()
        }

        assertEquals(1, drawnBitmaps.size)
        assertSame(source, drawnBitmaps.single())
        assertEquals(android.graphics.Color.BLUE, output.getPixel(0, 0))
        assertEquals(android.graphics.Color.RED, output.getPixel(3, 3))
    }

    @Test
    fun `excess retained allocation falls back to bounded ARGB_8888`() {
        val source = redBitmap(8, 4, Bitmap.Config.RGBA_F16).apply {
            reconfigure(4, 4, Bitmap.Config.RGBA_F16)
            eraseColor(android.graphics.Color.RED)
        }
        val budget = source.rowBytes.toLong() * source.height
        assertTrue(source.allocationByteCount > budget)
        val drawnBitmaps = mutableListOf<Bitmap>()
        val output = render(onImageDrawn = drawnBitmaps::add) {
            drawBackgroundImage(
                image = source.asImageBitmap(),
                alignment = Alignment.TopStart,
                scale = ContentScale.None,
                byteBudget = budget,
            )
            drawContent()
        }

        assertEquals(1, drawnBitmaps.size)
        val drawn = drawnBitmaps.single()
        assertNotSame(source, drawn)
        assertEquals(Bitmap.Config.ARGB_8888, drawn.config)
        assertTrue(drawn.allocationByteCount.toLong() <= budget)
        assertTrue(drawn.rowBytes.toLong() * drawn.height <= budget)
        assertEquals(android.graphics.Color.BLUE, output.getPixel(0, 0))
        assertEquals(android.graphics.Color.RED, output.getPixel(3, 3))
    }

    @Test
    fun `sampled background preserves intrinsic draw geometry when fallback engages`() {
        val source = redBitmap(4, 4, Bitmap.Config.RGBA_F16)
        val drawnBitmaps = mutableListOf<Bitmap>()
        val output = render(onImageDrawn = drawnBitmaps::add) {
            drawBackgroundImage(
                image = source.asImageBitmap(),
                alignment = Alignment.TopStart,
                scale = ContentScale.None,
                intrinsicSize = IntSize(8, 8),
                byteBudget = 64L,
            )
            drawContent()
        }

        assertEquals(1, drawnBitmaps.size)
        val drawn = drawnBitmaps.single()
        assertNotSame(source, drawn)
        assertEquals(Bitmap.Config.ARGB_8888, drawn.config)
        assertTrue(drawn.allocationByteCount.toLong() <= 64L)
        assertEquals(android.graphics.Color.BLUE, output.getPixel(0, 0))
        assertEquals(android.graphics.Color.RED, output.getPixel(7, 7))
        assertEquals(android.graphics.Color.TRANSPARENT, output.getPixel(8, 0))
        assertEquals(android.graphics.Color.TRANSPARENT, output.getPixel(0, 8))
    }

    @Test
    fun `recycled bitmap or sub-pixel budget omits background and still draws foreground content`() {
        val recycled = redBitmap(4, 4, Bitmap.Config.ARGB_8888)
        recycled.recycle()
        val recycledDrawn = mutableListOf<Bitmap>()
        val recycledOutput = render(onImageDrawn = recycledDrawn::add) {
            drawBackgroundImage(
                image = recycled.asImageBitmap(),
                alignment = Alignment.TopStart,
                scale = ContentScale.None,
                intrinsicSize = IntSize(4, 4),
            )
            drawContent()
        }
        assertTrue(recycledDrawn.isEmpty())
        assertEquals(android.graphics.Color.BLUE, recycledOutput.getPixel(0, 0))
        assertEquals(android.graphics.Color.TRANSPARENT, recycledOutput.getPixel(3, 3))

        val valid = redBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val tinyBudgetDrawn = mutableListOf<Bitmap>()
        val tinyBudgetOutput = render(onImageDrawn = tinyBudgetDrawn::add) {
            drawBackgroundImage(
                image = valid.asImageBitmap(),
                alignment = Alignment.TopStart,
                scale = ContentScale.None,
                byteBudget = 1L,
            )
            drawContent()
        }
        assertTrue(tinyBudgetDrawn.isEmpty())
        assertEquals(android.graphics.Color.BLUE, tinyBudgetOutput.getPixel(0, 0))
        assertEquals(android.graphics.Color.TRANSPARENT, tinyBudgetOutput.getPixel(3, 3))
    }

    private fun solidGrayscalePng(width: Int, height: Int): ByteArray {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { out ->
            out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
            val ihdr = ByteArrayOutputStream().apply {
                DataOutputStream(this).use { header ->
                    header.writeInt(width)
                    header.writeInt(height)
                    header.writeByte(8) // bit depth
                    header.writeByte(0) // grayscale
                    header.writeByte(0) // compression
                    header.writeByte(0) // filter
                    header.writeByte(0) // interlace
                }
            }.toByteArray()
            writePngChunk(out, "IHDR", ihdr)

            val idat = ByteArrayOutputStream().apply {
                DeflaterOutputStream(this).use { deflater ->
                    val row = ByteArray(1 + width) { index -> if (index == 0) 0 else 0x80.toByte() }
                    repeat(height) { deflater.write(row) }
                }
            }.toByteArray()
            writePngChunk(out, "IDAT", idat)
            writePngChunk(out, "IEND", ByteArray(0))
        }
        return output.toByteArray()
    }

    private fun writePngChunk(out: DataOutputStream, type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply {
            update(typeBytes)
            update(data)
        }
        out.writeInt(data.size)
        out.write(typeBytes)
        out.write(data)
        out.writeInt(crc.value.toInt())
    }

    private fun redBitmap(width: Int, height: Int, config: Bitmap.Config): Bitmap = Bitmap.createBitmap(width, height, config).apply {
        density = 160
        eraseColor(android.graphics.Color.RED)
    }

    private fun render(
        layout: IntSize = IntSize(16, 16),
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        onImageDrawn: (Bitmap) -> Unit = {},
        draw: ContentDrawScope.() -> Unit,
    ): Bitmap {
        val frame = Bitmap.createBitmap(layout.width, layout.height, Bitmap.Config.ARGB_8888)
        frame.density = 160
        val delegate = Canvas(frame.asImageBitmap())
        val capturingCanvas = object : Canvas by delegate {
            override fun drawImage(image: ImageBitmap, topLeftOffset: Offset, paint: Paint) {
                onImageDrawn(image.asAndroidBitmap())
                delegate.drawImage(image, topLeftOffset, paint)
            }

            override fun drawImageRect(
                image: ImageBitmap,
                srcOffset: IntOffset,
                srcSize: IntSize,
                dstOffset: IntOffset,
                dstSize: IntSize,
                paint: Paint,
            ) {
                onImageDrawn(image.asAndroidBitmap())
                delegate.drawImageRect(image, srcOffset, srcSize, dstOffset, dstSize, paint)
            }
        }
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = layoutDirection,
            canvas = capturingCanvas,
            size = Size(layout.width.toFloat(), layout.height.toFloat()),
        ) {
            clipRect {
                val scope = this
                val content = object : ContentDrawScope, DrawScope by scope {
                    override fun drawContent() = drawRect(Color.Blue, size = Size(1f, 1f))
                }
                content.draw()
            }
        }
        return frame
    }
}
