package com.rokt.roktux.imagehandler

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Gainmap
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.BitmapImage
import coil3.Extras
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.memory.MemoryCache
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.SuccessResult
import coil3.request.maxBitmapSize
import coil3.size.Dimension
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size
import coil3.svg.SvgDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.FileSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.Charset
import java.util.zip.CRC32
import java.util.zip.GZIPOutputStream
import java.util.zip.Inflater

@RunWith(AndroidJUnit4::class)
class BudgetedForegroundDecoderTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun rejectsRasterDecodeBeforeCallingDelegateWhenExceedingBudget() = runTest {
        val pngBytes = encodePng(width = 100, height = 100) // 40,000 bytes in ARGB_8888
        val budget = DecodedImageBudget(maximumBytes = 20_000L)
        val owner = ForegroundImageLeaseOwner()
        var delegateCalls = 0
        val decoder = BudgetedForegroundDecoder(
            result = sourceResult(pngBytes, mimeType = "image/png"),
            options = Options(context = context, size = Size(100, 100)),
            delegate = Decoder {
                delegateCalls++
                DecodeResult(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
            },
            budget = budget,
            leaseOwner = owner,
        )

        try {
            decoder.decode()
            fail("Expected DecodedImageBudgetExceededException")
        } catch (_: DecodedImageBudgetExceededException) {
            // Expected
        }
        assertEquals(0, delegateCalls)
        assertNotNull(budget.tryReserve(20_000L))
    }

    @Test
    fun releasesReservationImmediatelyWhenDecodeIsCancelled() = runTest {
        val pngBytes = encodePng(width = 50, height = 50) // 10,000 bytes in ARGB_8888
        val budget = DecodedImageBudget(maximumBytes = 10_000L)
        val owner = ForegroundImageLeaseOwner()
        val decoder = BudgetedForegroundDecoder(
            result = sourceResult(pngBytes, mimeType = "image/png"),
            options = Options(context = context, size = Size(50, 50)),
            delegate = Decoder {
                assertNull(budget.tryReserve(1L))
                throw CancellationException("composition left screen")
            },
            budget = budget,
            leaseOwner = owner,
        )

        try {
            decoder.decode()
            fail("Expected CancellationException")
        } catch (_: CancellationException) {
            // Expected
        }
        assertNotNull(budget.tryReserve(10_000L))
    }

    @Test
    fun keepsRetainedBitmapChargedUntilOwnerDisposes() = runTest {
        val pngBytes = encodePng(width = 50, height = 50) // 10,000 bytes in ARGB_8888
        val budget = DecodedImageBudget(maximumBytes = 10_000L)
        val owner = ForegroundImageLeaseOwner()
        val bitmap = Bitmap.createBitmap(50, 50, Bitmap.Config.ARGB_8888)
        val decoder = BudgetedForegroundDecoder(
            result = sourceResult(pngBytes, mimeType = "image/png"),
            options = Options(context = context, size = Size(50, 50)),
            delegate = Decoder { DecodeResult(bitmap.asImage(), isSampled = false) },
            budget = budget,
            leaseOwner = owner,
        )

        val result = decoder.decode()
        assertNotNull(result)
        assertTrue(owner.hasLease())
        assertNull(budget.tryReserve(1L))

        owner.dispose()
        assertNotNull(budget.tryReserve(10_000L))
    }

    @Test
    fun rejectsSvgDecodeBeforeCallingDelegateWhenExceedingBudget() = runTest {
        val svgBytes = """<svg xmlns="http://www.w3.org/2000/svg" width="200" height="200"></svg>""".toByteArray()
        val budget = DecodedImageBudget(maximumBytes = 10_000L)
        val owner = ForegroundImageLeaseOwner()
        var delegateCalls = 0
        val decoder = BudgetedForegroundDecoder(
            result = sourceResult(svgBytes, mimeType = "image/svg+xml"),
            options = Options(context = context, size = Size.ORIGINAL),
            delegate = Decoder {
                delegateCalls++
                DecodeResult(Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
            },
            budget = budget,
            leaseOwner = owner,
        )

        try {
            decoder.decode()
            fail("Expected DecodedImageBudgetExceededException")
        } catch (_: DecodedImageBudgetExceededException) {
            // Expected
        }
        assertEquals(0, delegateCalls)
        assertNotNull(budget.tryReserve(10_000L))
    }

    @Test
    fun releasesLeaseImmediatelyIfOwnerWasDisposedDuringDecode() = runTest {
        val pngBytes = encodePng(width = 50, height = 50)
        val budget = DecodedImageBudget(maximumBytes = 10_000L)
        val owner = ForegroundImageLeaseOwner()
        val bitmap = Bitmap.createBitmap(50, 50, Bitmap.Config.ARGB_8888)
        val decoder = BudgetedForegroundDecoder(
            result = sourceResult(pngBytes, mimeType = "image/png"),
            options = Options(context = context, size = Size(50, 50)),
            delegate = Decoder {
                owner.dispose()
                DecodeResult(bitmap.asImage(), isSampled = false)
            },
            budget = budget,
            leaseOwner = owner,
        )

        assertNotNull(decoder.decode())
        assertNotNull(budget.tryReserve(10_000L))
    }

    @Test
    fun usesRootSvgViewBoxInsteadOfChildElementDimensions() = runTest {
        val svgBytes =
            """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 200 200"><rect width="10" height="10"/></svg>"""
                .toByteArray()
        val budget = DecodedImageBudget(maximumBytes = 10_000L)
        val owner = ForegroundImageLeaseOwner()
        var delegateCalls = 0
        val decoder = BudgetedForegroundDecoder(
            result = sourceResult(svgBytes, mimeType = "image/svg+xml"),
            options = Options(context = context, size = Size.ORIGINAL),
            delegate = Decoder {
                delegateCalls++
                DecodeResult(Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
            },
            budget = budget,
            leaseOwner = owner,
        )

        try {
            decoder.decode()
            fail("Expected DecodedImageBudgetExceededException")
        } catch (_: DecodedImageBudgetExceededException) {
            // Expected
        }
        assertEquals(0, delegateCalls)
    }

    @Test
    fun allowsCallerSuppliedDecoderForUnknownFormatAndEnforcesDecodedBytes() = runTest {
        val customBytes = byteArrayOf()
        val budget = DecodedImageBudget(maximumBytes = 10_000L)
        val owner = ForegroundImageLeaseOwner()
        val smallBitmap = Bitmap.createBitmap(25, 25, Bitmap.Config.ARGB_8888) // 2,500 bytes
        val allowedDecoder = BudgetedForegroundDecoder(
            result = sourceResult(customBytes, mimeType = "application/octet-stream"),
            options = Options(context = context, size = Size.ORIGINAL),
            delegate = Decoder { DecodeResult(smallBitmap.asImage(), isSampled = false) },
            budget = budget,
            leaseOwner = owner,
            preflightEstimator = { _, _ -> BudgetedForegroundDecoder.PreflightEstimate.UnknownFormat },
        )

        assertNotNull(allowedDecoder.decode())
        assertTrue(owner.hasLeaseFor(smallBitmap))
        assertEquals(0L, budget.releaseGeneration.value)

        owner.dispose()
        assertEquals(1L, budget.releaseGeneration.value)
        assertNotNull(budget.tryReserve(10_000L))
    }

    @Test
    fun estimatesRasterBytesAtMaxBitmapSizeWhenRequestedAtOriginalSize() {
        val pngBytes = encodePng(width = 400, height = 200)
        val options = Options(
            context = context,
            size = Size.ORIGINAL,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(100, 100)).build(),
        )

        val estimate = BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(pngBytes, "image/png"), options)

        assertEquals(BudgetedForegroundDecoder.PreflightEstimate.Known(100L * 50L * 4L, maxEdgePx = 100), estimate)
    }

    @Test
    fun estimatesRasterBytesAtTheScaledOutputSizeWhenSamplingCannotReachTheBound() {
        val pngBytes = encodePng(width = 400, height = 300)
        val options = Options(
            context = context,
            size = Size.ORIGINAL,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(240, 240)).build(),
        )

        val estimate = BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(pngBytes, "image/png"), options)

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(
                400L * 300L * 4L + 240L * 180L * 4L,
                maxEdgePx = 240,
            ),
            estimate,
        )
    }

    @Test
    fun estimatesRasterFillWithUndefinedAxisUsingOnlyDefinedAxis() {
        val pngBytes = encodePng(width = 600, height = 400)
        val undefinedHeightOptions = Options(
            context = context,
            size = Size(Dimension.Pixels(108), Dimension.Undefined),
            scale = Scale.FILL,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(240, 240)).build(),
        )
        val undefinedWidthOptions = Options(
            context = context,
            size = Size(Dimension.Undefined, Dimension.Pixels(108)),
            scale = Scale.FILL,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(240, 240)).build(),
        )

        val heightUndefinedEstimate = BudgetedForegroundDecoder.estimatePeakBytes(
            sourceResult(pngBytes, "image/png"),
            undefinedHeightOptions,
        )
        val widthUndefinedEstimate = BudgetedForegroundDecoder.estimatePeakBytes(
            sourceResult(pngBytes, "image/png"),
            undefinedWidthOptions,
        )

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(
                600L * 400L * 4L + 108L * 72L * 4L,
                maxEdgePx = 72,
            ),
            heightUndefinedEstimate,
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(
                600L * 400L * 4L + 162L * 108L * 4L,
                maxEdgePx = 108,
            ),
            widthUndefinedEstimate,
        )
    }

    @Test
    fun rejectsScaledRasterDecodeWhenSampledPlusOutputExceedsBudget() = runTest {
        val pngBytes = encodePng(width = 400, height = 300)
        val budget = DecodedImageBudget(maximumBytes = 500_000L)
        val owner = ForegroundImageLeaseOwner()
        var delegateCalls = 0
        val decoder = BudgetedForegroundDecoder(
            result = sourceResult(pngBytes, mimeType = "image/png"),
            options = Options(
                context = context,
                size = Size(240, 240),
                scale = Scale.FIT,
                extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(240, 240)).build(),
            ),
            delegate = Decoder {
                delegateCalls++
                DecodeResult(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImage(), isSampled = true)
            },
            budget = budget,
            leaseOwner = owner,
        )

        try {
            decoder.decode()
            fail("Expected DecodedImageBudgetExceededException")
        } catch (e: DecodedImageBudgetExceededException) {
            assertEquals(400L * 300L * 4L + 240L * 180L * 4L, e.requiredBytes)
            assertTrue(e.exceedsTotalAllowance)
        }
        assertEquals(0, delegateCalls)
        assertNotNull(budget.tryReserve(500_000L))
    }

    @Test
    fun reservesSubsampledPlusOutputBytesForFitScaledRasterDecode() = runTest {
        val pngBytes = encodePng(width = 800, height = 600)
        val expectedPeakBytes = 400L * 300L * 4L + 300L * 225L * 4L
        val options = Options(
            context = context,
            size = Size(300, 225),
            scale = Scale.FIT,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build(),
        )

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(expectedPeakBytes, maxEdgePx = 300),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(pngBytes, "image/png"), options),
        )

        val exactBudget = DecodedImageBudget(maximumBytes = expectedPeakBytes)
        val exactOwner = ForegroundImageLeaseOwner()
        var availableDuringDecode = -1L
        val exactDecoder = BudgetedForegroundDecoder(
            result = sourceResult(pngBytes, mimeType = "image/png"),
            options = options,
            delegate = Decoder {
                availableDuringDecode = exactBudget.availableBytes()
                DecodeResult(Bitmap.createBitmap(300, 225, Bitmap.Config.ARGB_8888).asImage(), isSampled = true)
            },
            budget = exactBudget,
            leaseOwner = exactOwner,
        )

        assertNotNull(exactDecoder.decode())
        assertEquals(0L, availableDuringDecode)
        assertEquals(400L * 300L * 4L, exactBudget.availableBytes())
        assertTrue(exactOwner.hasLease())

        val underBudget = DecodedImageBudget(maximumBytes = expectedPeakBytes - 1L)
        val underOwner = ForegroundImageLeaseOwner()
        var rejectedDelegateCalls = 0
        val rejectedDecoder = BudgetedForegroundDecoder(
            result = sourceResult(pngBytes, mimeType = "image/png"),
            options = options,
            delegate = Decoder {
                rejectedDelegateCalls++
                DecodeResult(Bitmap.createBitmap(300, 225, Bitmap.Config.ARGB_8888).asImage(), isSampled = true)
            },
            budget = underBudget,
            leaseOwner = underOwner,
        )

        try {
            rejectedDecoder.decode()
            fail("Expected DecodedImageBudgetExceededException")
        } catch (e: DecodedImageBudgetExceededException) {
            assertEquals(expectedPeakBytes, e.requiredBytes)
            assertTrue(e.exceedsTotalAllowance)
        }
        assertEquals(0, rejectedDelegateCalls)
        assertEquals(expectedPeakBytes - 1L, underBudget.availableBytes())
    }

    @Test
    fun rejectsScaledRasterEstimateAgainst32MiBBudgetWhenOnlySampledPlusOutputExceedsIt() {
        val budget32MiB = 32L * 1024L * 1024L
        val options = Options(
            context = context,
            size = Size(1600, 1600),
            scale = Scale.FIT,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build(),
        )
        val estimate = checkNotNull(
            BudgetedForegroundDecoder.estimateRasterBytes(
                srcWidth = 2800,
                srcHeight = 2800,
                options = options,
                bytesPerPixel = 4L,
                hasExifTransform = false,
            ),
        )
        val sampledBytes = 2800L * 2800L * 4L
        val outputBytes = 1600L * 1600L * 4L

        assertTrue(sampledBytes < budget32MiB)
        assertTrue(outputBytes < budget32MiB)
        assertEquals(sampledBytes + outputBytes, estimate.peakBytes)
        assertNull(DecodedImageBudget(maximumBytes = budget32MiB).tryReserve(estimate.peakBytes))
    }

    @Test
    fun estimatesExifTransformPeakAsMaxOfDecodePeakAndExifCopyPeak() {
        val max240 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(240, 240)).build()
        val downscaledJpeg = encodeJpegWithExifOrientation(width = 400, height = 300, orientation = 3)
        val downscaleOptions = Options(context = context, size = Size(240, 240), extras = max240)
        val upscaledJpeg = encodeJpegWithExifOrientation(width = 100, height = 100, orientation = 3)
        val upscaleOptions = Options(
            context = context,
            size = Size(200, 200),
            precision = Precision.EXACT,
            extras = max240,
        )

        val downscaleEstimate = BudgetedForegroundDecoder.estimatePeakBytes(
            sourceResult(downscaledJpeg, "image/jpeg"),
            downscaleOptions,
        )
        val upscaleEstimate = BudgetedForegroundDecoder.estimatePeakBytes(
            sourceResult(upscaledJpeg, "image/jpeg"),
            upscaleOptions,
        )

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(
                400L * 300L * 4L + 240L * 180L * 4L,
                maxEdgePx = 240,
            ),
            downscaleEstimate,
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(
                200L * 200L * 4L * 2L,
                maxEdgePx = 200,
            ),
            upscaleEstimate,
        )
    }

    @Test
    fun estimateRasterBytesReturnsNullOnArithmeticOverflow() {
        val unboundedMax = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(Int.MAX_VALUE, Int.MAX_VALUE)).build()
        val sumOverflowOptions = Options(
            context = context,
            size = Size(1_000_000_000, 1_000_000_000),
            scale = Scale.FIT,
            extras = unboundedMax,
        )
        val multiplyOverflowOptions = Options(
            context = context,
            size = Size(2_000_000_000, 2_000_000_000),
            scale = Scale.FIT,
            extras = unboundedMax,
        )

        assertNull(
            BudgetedForegroundDecoder.estimateRasterBytes(
                srcWidth = 1_400_000_000,
                srcHeight = 1_400_000_000,
                options = sumOverflowOptions,
                bytesPerPixel = 4L,
                hasExifTransform = false,
            ),
        )
        assertNull(
            BudgetedForegroundDecoder.estimateRasterBytes(
                srcWidth = 2_000_000_000,
                srcHeight = 2_000_000_000,
                options = multiplyOverflowOptions,
                bytesPerPixel = 4L,
                hasExifTransform = false,
            ),
        )
    }

    @Test
    fun estimatesRasterFillWithUndefinedHeightAtTheFullUnclampedHeightCoilAllocates() {
        val pngBytes = encodePng(width = 100, height = 400)
        val options = Options(
            context = context,
            size = Size(Dimension.Pixels(100), Dimension.Undefined),
            scale = Scale.FILL,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(240, 240)).build(),
        )

        val estimate = BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(pngBytes, "image/png"), options)

        assertEquals(BudgetedForegroundDecoder.PreflightEstimate.Known(100L * 400L * 4L, maxEdgePx = 100), estimate)
    }

    @Test
    fun estimatesSvgFillAtTheScaledSizeCoilAllocatesAndPrefersViewBox() {
        val max2400 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build()
        val tallSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="100" height="400"></svg>""".toByteArray()
        val viewBoxSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="100" height="100" viewBox="0 0 3000 3000"></svg>"""
                .toByteArray()
        val fillOptions = Options(context = context, size = Size(1000, 1000), scale = Scale.FILL, extras = max2400)
        val originalOptions = Options(context = context, size = Size.ORIGINAL, extras = max2400)

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(1000L * 4000L * 4L, maxEdgePx = 1000),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(tallSvg, "image/svg+xml"), fillOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(viewBoxSvg, "image/svg+xml"), originalOptions),
        )
    }

    @Test
    fun estimatesSvgWithoutParsableDimensionsAtTheDefaultSvgSize() {
        val svgBytes = """<svg xmlns="http://www.w3.org/2000/svg" width="100%" height="100%"></svg>""".toByteArray()
        val options = Options(
            context = context,
            size = Size.ORIGINAL,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build(),
        )

        val estimate = BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(svgBytes, "image/svg+xml"), options)

        assertEquals(BudgetedForegroundDecoder.PreflightEstimate.Known(512L * 512L * 4L, maxEdgePx = 512), estimate)
    }

    @Test
    fun clampsSvgIntrinsicViewBoxOneDimensionAndExplicitSizesToMaxBitmapSize() {
        val max2400 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build()
        val originalOptions = Options(context = context, size = Size.ORIGINAL, extras = max2400)

        val intrinsicSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="3000" height="3000"></svg>""".toByteArray()
        val viewBoxSvg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 3000 1500"></svg>""".toByteArray()
        val oneDimSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="3000"></svg>""".toByteArray()
        val smallSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="200" height="200"></svg>""".toByteArray()
        val explicitOptions = Options(context = context, size = Size(3000, 3000), extras = max2400)

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(intrinsicSvg, "image/svg+xml"), originalOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 1200L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(viewBoxSvg, "image/svg+xml"), originalOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(oneDimSvg, "image/svg+xml"), originalOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(smallSvg, "image/svg+xml"), explicitOptions),
        )
    }

    @Test
    fun reservesActualOrConservativeBoundsWhenSvgDimensionsLieBeyondOneKiBPreview() {
        val options = Options(
            context = context,
            size = Size.ORIGINAL,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build(),
        )
        val commentPast1KiB = "<!-- ${"a".repeat(1500)} -->"
        val svgPast1KiB =
            """$commentPast1KiB<svg xmlns="http://www.w3.org/2000/svg" width="2400" height="2400"></svg>""".toByteArray()
        val commentPastPeekCap = "<!-- ${"b".repeat(10_000)} -->"
        val svgPastPeekCap =
            """$commentPastPeekCap<svg xmlns="http://www.w3.org/2000/svg" width="2400" height="2400"></svg>"""
                .toByteArray()

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(svgPast1KiB, "image/svg+xml"), options),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(svgPastPeekCap, "image/svg+xml"), options),
        )
    }

    @Test
    fun estimatesNonSquareFillSvgBeyondEightKiBPreviewAtFullScaledSize() {
        val options = Options(
            context = context,
            size = Size(1000, 1000),
            scale = Scale.FILL,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build(),
        )
        val commentWithDecoy = """<!-- <svg width="10" height="10"> ${"a".repeat(10_000)} -->"""
        val tallSvg =
            """$commentWithDecoy<svg xmlns="http://www.w3.org/2000/svg" width="100" height="400"></svg>""".toByteArray()
        val physicalUnitSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="75pt" height="300pt"></svg>""".toByteArray()

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(1000L * 4000L * 4L, maxEdgePx = 1000),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(tallSvg, "image/svg+xml"), options),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(1000L * 4000L * 4L, maxEdgePx = 1000),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(physicalUnitSvg, "image/svg+xml"), options),
        )
    }

    @Test
    fun rejectsFillSvgWhoseRootTagLiesBeyondScanCapBeforeCallingDelegate() = runTest {
        val max2400 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build()
        val fillOptions = Options(context = context, size = Size(1000, 1000), scale = Scale.FILL, extras = max2400)
        val fitOptions = Options(context = context, size = Size.ORIGINAL, scale = Scale.FIT, extras = max2400)
        val hugeComment = "<!-- ${"b".repeat(270_000)} -->"
        val tallSvg =
            """$hugeComment<svg xmlns="http://www.w3.org/2000/svg" width="100" height="400"></svg>""".toByteArray()

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(tallSvg, "image/svg+xml"), fillOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(tallSvg, "image/svg+xml"), fitOptions),
        )

        val budget = DecodedImageBudget(maximumBytes = 8_000_000L)
        val owner = ForegroundImageLeaseOwner()
        var delegateCalls = 0
        val decoder = BudgetedForegroundDecoder(
            result = sourceResult(tallSvg, mimeType = "image/svg+xml"),
            options = fillOptions,
            delegate = Decoder {
                delegateCalls++
                DecodeResult(Bitmap.createBitmap(1000, 4000, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
            },
            budget = budget,
            leaseOwner = owner,
        )

        try {
            decoder.decode()
            fail("Expected DecodedImageBudgetExceededException")
        } catch (e: DecodedImageBudgetExceededException) {
            assertTrue(e.exceedsTotalAllowance)
        }
        assertEquals(0, delegateCalls)
    }

    @Test
    fun factoryDecodesThroughSuppliedDelegateFactory() = runTest {
        val pngBytes = encodePng(width = 10, height = 10)
        val budget = DecodedImageBudget(maximumBytes = 10_000L)
        val owner = ForegroundImageLeaseOwner()
        val bitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        var delegateCalls = 0
        val factory = BudgetedForegroundDecoderFactory(
            budget = budget,
            leaseOwner = owner,
            delegateFactory = { _, _, _ ->
                Decoder {
                    delegateCalls++
                    DecodeResult(bitmap.asImage(), isSampled = false)
                }
            },
        )

        val decoder = checkNotNull(
            factory.create(
                result = sourceResult(pngBytes, "image/png"),
                options = Options(context = context, size = Size(10, 10)),
                imageLoader = ImageLoader(context),
            ),
        )

        assertNotNull(decoder.decode())
        assertEquals(1, delegateCalls)
        assertTrue(owner.hasLeaseFor(bitmap))
    }

    @Test
    fun estimatesRotatedJpegInCropSlotWithSwappedDimensionsAndTransformPeak() {
        val rotatedJpeg = encodeJpegWithExifOrientation(width = 400, height = 100, orientation = 6)
        val options = Options(
            context = context,
            size = Size(Dimension.Pixels(100), Dimension.Undefined),
            scale = Scale.FILL,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(240, 240)).build(),
        )

        val estimate = BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(rotatedJpeg, "image/jpeg"), options)

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(100L * 400L * 4L * 2L, maxEdgePx = 100),
            estimate,
        )
    }

    @Test
    fun estimates180RotatedLittleEndianJpegWithTransformPeakWithoutSwappingDimensions() {
        val rotatedJpeg = encodeJpegWithExifOrientation(
            width = 400,
            height = 200,
            orientation = 3,
            littleEndian = true,
        )
        val options = Options(
            context = context,
            size = Size(100, 100),
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(240, 240)).build(),
        )

        val estimate = BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(rotatedJpeg, "image/jpeg"), options)

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(100L * 50L * 4L * 2L, maxEdgePx = 100),
            estimate,
        )
    }

    @Test
    fun rejectsRotatedJpegBeforeCallingDelegateWhenTransformPeakExceedsBudget() = runTest {
        val rotatedJpeg = encodeJpegWithExifOrientation(width = 400, height = 100, orientation = 6)
        val budget = DecodedImageBudget(maximumBytes = 200_000L)
        val owner = ForegroundImageLeaseOwner()
        var delegateCalls = 0
        val decoder = BudgetedForegroundDecoder(
            result = sourceResult(rotatedJpeg, mimeType = "image/jpeg"),
            options = Options(
                context = context,
                size = Size(Dimension.Pixels(100), Dimension.Undefined),
                scale = Scale.FILL,
                extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(240, 240)).build(),
            ),
            delegate = Decoder {
                delegateCalls++
                DecodeResult(Bitmap.createBitmap(100, 400, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
            },
            budget = budget,
            leaseOwner = owner,
        )

        try {
            decoder.decode()
            fail("Expected DecodedImageBudgetExceededException")
        } catch (e: DecodedImageBudgetExceededException) {
            assertEquals(320_000L, e.requiredBytes)
            assertTrue(e.exceedsTotalAllowance)
        }
        assertEquals(0, delegateCalls)
    }

    @Test
    fun reservesLargerOrientationAndTransformPeakWhenExifScanCannotEstablishOrientation() {
        val jpegWithLateExif = encodeJpegWithExifOrientation(
            width = 400,
            height = 100,
            orientation = 6,
            leadingPaddingBytes = 150_000,
        )
        val options = Options(
            context = context,
            size = Size(Dimension.Pixels(100), Dimension.Undefined),
            scale = Scale.FILL,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(240, 240)).build(),
        )

        assertEquals(
            BudgetedForegroundDecoder.EXIF_ORIENTATION_UNKNOWN,
            BudgetedForegroundDecoder.readExifOrientation(Buffer().write(jpegWithLateExif)),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(100L * 400L * 4L * 2L, maxEdgePx = 100),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(jpegWithLateExif, "image/jpeg"), options),
        )
    }

    @Test
    fun reportsUnknownWebpOrientationWhenExifChunkLiesPastScanCap() {
        val tiffExif = buildTiffExif(orientation = 6, littleEndian = false)
        val webpWithinCap = buildWebpContainer(
            vp8xFlags = 0x08,
            imageChunkPayloadSize = 64,
            exifPayload = tiffExif,
        )
        val webpPastCap = buildWebpContainer(
            vp8xFlags = 0x08,
            imageChunkPayloadSize = 4 * 1024 * 1024 + 64,
            exifPayload = tiffExif,
        )
        val webpWithoutExifFlag = buildWebpContainer(
            vp8xFlags = 0x00,
            imageChunkPayloadSize = 4 * 1024 * 1024 + 64,
            exifPayload = null,
        )

        assertEquals(6, BudgetedForegroundDecoder.readExifOrientation(Buffer().write(webpWithinCap)))
        assertEquals(
            BudgetedForegroundDecoder.EXIF_ORIENTATION_UNKNOWN,
            BudgetedForegroundDecoder.readExifOrientation(Buffer().write(webpPastCap)),
        )
        assertEquals(1, BudgetedForegroundDecoder.readExifOrientation(Buffer().write(webpWithoutExifFlag)))
    }

    @Test
    fun treatsSingleDimensionFillSvgAsUnboundedAndDowngradesToFit() = runTest {
        val max2400 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build()
        val cases = listOf(
            """<svg xmlns="http://www.w3.org/2000/svg" width="100"></svg>""".toByteArray() to Size(10, 2000),
            """<svg xmlns="http://www.w3.org/2000/svg" width="100%" height="60"></svg>""".toByteArray() to Size(1000, 1000),
        )

        for ((svg, targetSize) in cases) {
            val fillOptions = Options(
                context = context,
                size = targetSize,
                scale = Scale.FILL,
                extras = max2400,
            )
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(svg, "image/svg+xml"), fillOptions),
            )
            assertTrue(BudgetedForegroundDecoder.isUnboundedFillSvg(sourceResult(svg, "image/svg+xml"), fillOptions))

            val fitOptions = fillOptions.copy(scale = Scale.FIT)
            val widthPx = (targetSize.width as Dimension.Pixels).px.toLong()
            val heightPx = (targetSize.height as Dimension.Pixels).px.toLong()
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Known(
                    widthPx * heightPx * 4L,
                    maxEdgePx = maxOf(widthPx, heightPx).toInt(),
                ),
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(svg, "image/svg+xml"), fitOptions),
            )

            var seenScale: Scale? = null
            val bitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
            val factory = BudgetedForegroundDecoderFactory(
                budget = DecodedImageBudget(maximumBytes = widthPx * heightPx * 4L),
                leaseOwner = ForegroundImageLeaseOwner(),
                delegateFactory = { _, delegateOptions, _ ->
                    seenScale = delegateOptions.scale
                    Decoder { DecodeResult(bitmap.asImage(), isSampled = false) }
                },
            )
            val decoder = checkNotNull(
                factory.create(
                    result = sourceResult(svg, "image/svg+xml"),
                    options = fillOptions,
                    imageLoader = ImageLoader(context),
                ),
            )
            assertNotNull(decoder.decode())
            assertEquals(Scale.FIT, seenScale)
        }
    }

    @Test
    fun reservesAtLeastRealSvgDecoderAllocationForSingleDimensionSvgs() = runTest {
        val max2400 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build()
        val imageLoader = ImageLoader(context)

        val originalCases = listOf(
            """<svg xmlns="http://www.w3.org/2000/svg" height="10"></svg>""".toByteArray(),
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="100%"></svg>""".toByteArray(),
        )
        val originalOptions = Options(context = context, size = Size.ORIGINAL, scale = Scale.FIT, extras = max2400)
        for (svg in originalCases) {
            val estimate = BudgetedForegroundDecoder.estimatePeakBytes(
                sourceResult(svg, "image/svg+xml"),
                originalOptions,
            )
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Known(512L * 512L * 4L, maxEdgePx = 512),
                estimate,
            )
            val realDecoder = checkNotNull(
                SvgDecoder.Factory().create(
                    result = sourceResult(svg, "image/svg+xml"),
                    options = originalOptions,
                    imageLoader = imageLoader,
                ),
            )
            val actualBytes = checkNotNull(realDecoder.decode()).image.size
            assertEquals(512L * 512L * 4L, actualBytes)
            assertTrue((estimate as BudgetedForegroundDecoder.PreflightEstimate.Known).peakBytes >= actualBytes)
        }

        val widthOnlySvg = """<svg xmlns="http://www.w3.org/2000/svg" width="100"></svg>""".toByteArray()
        val fillOptions = Options(context = context, size = Size(10, 2000), scale = Scale.FILL, extras = max2400)
        var directDelegateCalls = 0
        val directDecoder = BudgetedForegroundDecoder(
            result = sourceResult(widthOnlySvg, "image/svg+xml"),
            options = fillOptions,
            delegate = Decoder {
                directDelegateCalls++
                error("delegate should not run for unbounded FILL SVG")
            },
            budget = DecodedImageBudget(maximumBytes = 10L * 2000L * 4L),
            leaseOwner = ForegroundImageLeaseOwner(),
        )
        try {
            directDecoder.decode()
            fail("Expected DecodedImageBudgetExceededException")
        } catch (e: DecodedImageBudgetExceededException) {
            assertTrue(e.exceedsTotalAllowance)
        }
        assertEquals(0, directDelegateCalls)

        val factory = BudgetedForegroundDecoderFactory(
            budget = DecodedImageBudget(maximumBytes = 10L * 2000L * 4L),
            leaseOwner = ForegroundImageLeaseOwner(),
            delegateFactory = SvgDecoder.Factory(),
        )
        val downgradedDecoder = checkNotNull(
            factory.create(
                result = sourceResult(widthOnlySvg, "image/svg+xml"),
                options = fillOptions,
                imageLoader = imageLoader,
            ),
        )
        val fitEstimate = BudgetedForegroundDecoder.estimatePeakBytes(
            sourceResult(widthOnlySvg, "image/svg+xml"),
            fillOptions.copy(scale = Scale.FIT),
        ) as BudgetedForegroundDecoder.PreflightEstimate.Known
        val decoded = checkNotNull(downgradedDecoder.decode())
        assertTrue(fitEstimate.peakBytes >= decoded.image.size)

        val percentBothSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="100%" height="100%"></svg>""".toByteArray()
        val partialWidthOptions = Options(
            context = context,
            size = Size(Dimension(10), Dimension.Undefined),
            scale = Scale.FIT,
            extras = max2400,
        )
        val partialEstimate = BudgetedForegroundDecoder.estimatePeakBytes(
            sourceResult(percentBothSvg, "image/svg+xml"),
            partialWidthOptions,
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(10L * 512L * 4L, maxEdgePx = 512),
            partialEstimate,
        )

        val fixedWidthFitOptions = Options(
            context = context,
            size = Size(Dimension(1080), Dimension.Undefined),
            scale = Scale.FIT,
            extras = max2400,
        )
        val fixedHeightFitOptions = Options(
            context = context,
            size = Size(Dimension.Undefined, Dimension(1080)),
            scale = Scale.FIT,
            extras = max2400,
        )
        val heightOnlySvg = """<svg xmlns="http://www.w3.org/2000/svg" height="100"></svg>""".toByteArray()
        val fixedWidthEstimate = BudgetedForegroundDecoder.estimatePeakBytes(
            sourceResult(widthOnlySvg, "image/svg+xml"),
            fixedWidthFitOptions,
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(1080L * 1080L * 4L, maxEdgePx = 1080),
            fixedWidthEstimate,
        )
        val realFixedWidthDecoder = checkNotNull(
            SvgDecoder.Factory().create(
                result = sourceResult(widthOnlySvg, "image/svg+xml"),
                options = fixedWidthFitOptions,
                imageLoader = imageLoader,
            ),
        )
        val actualFixedWidthBytes = checkNotNull(realFixedWidthDecoder.decode()).image.size
        assertTrue((fixedWidthEstimate as BudgetedForegroundDecoder.PreflightEstimate.Known).peakBytes >= actualFixedWidthBytes)
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(1080L * 1080L * 4L, maxEdgePx = 1080),
            BudgetedForegroundDecoder.estimatePeakBytes(
                sourceResult(widthOnlySvg, "image/svg+xml"),
                fixedHeightFitOptions,
            ),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(1080L * 1080L * 4L, maxEdgePx = 1080),
            BudgetedForegroundDecoder.estimatePeakBytes(
                sourceResult(heightOnlySvg, "image/svg+xml"),
                fixedWidthFitOptions,
            ),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(1080L * 1080L * 4L, maxEdgePx = 1080),
            BudgetedForegroundDecoder.estimatePeakBytes(
                sourceResult(heightOnlySvg, "image/svg+xml"),
                fixedHeightFitOptions,
            ),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(10L * 512L * 4L, maxEdgePx = 512),
            BudgetedForegroundDecoder.estimatePeakBytes(
                sourceResult(widthOnlySvg, "image/svg+xml"),
                partialWidthOptions,
            ),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(1080L * 1080L * 4L, maxEdgePx = 1080),
            BudgetedForegroundDecoder.estimatePeakBytes(
                sourceResult(percentBothSvg, "image/svg+xml"),
                fixedWidthFitOptions,
            ),
        )
        val tallHeightOnlySvg = """<svg xmlns="http://www.w3.org/2000/svg" height="1800"></svg>""".toByteArray()
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(1080L * 1800L * 4L, maxEdgePx = 1800),
            BudgetedForegroundDecoder.estimatePeakBytes(
                sourceResult(tallHeightOnlySvg, "image/svg+xml"),
                fixedWidthFitOptions,
            ),
        )
        val unparsedSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="10em" height="20em"></svg>""".toByteArray()
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(1080L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(
                sourceResult(unparsedSvg, "image/svg+xml"),
                fixedWidthFitOptions,
            ),
        )
        val parsedWidthUnparsedHeightSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10em"></svg>""".toByteArray()
        val unparsedWidthParsedHeightSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="10em" height="10"></svg>""".toByteArray()
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(512L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(
                sourceResult(parsedWidthUnparsedHeightSvg, "image/svg+xml"),
                originalOptions,
            ),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 512L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(
                sourceResult(unparsedWidthParsedHeightSvg, "image/svg+xml"),
                originalOptions,
            ),
        )
    }

    @Test
    fun factoryFallsBackToFitScaleForFillSvgWithUnknownIntrinsicAspect() = runTest {
        val fillOptions = Options(
            context = context,
            size = Size(1000, 1000),
            scale = Scale.FILL,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build(),
        )
        val emSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="10em" height="20em"></svg>""".toByteArray()
        val hugeCommentSvg =
            """<!-- ${"c".repeat(270_000)} --><svg xmlns="http://www.w3.org/2000/svg" width="100" height="400"></svg>"""
                .toByteArray()

        for (svgBytes in listOf(emSvg, hugeCommentSvg)) {
            val budget = DecodedImageBudget(maximumBytes = 8_000_000L)
            val owner = ForegroundImageLeaseOwner()
            val bitmap = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888)
            var seenScale: Scale? = null
            val factory = BudgetedForegroundDecoderFactory(
                budget = budget,
                leaseOwner = owner,
                delegateFactory = { _, delegateOptions, _ ->
                    seenScale = delegateOptions.scale
                    Decoder { DecodeResult(bitmap.asImage(), isSampled = false) }
                },
            )

            val decoder = checkNotNull(
                factory.create(
                    result = sourceResult(svgBytes, "image/svg+xml"),
                    options = fillOptions,
                    imageLoader = ImageLoader(context),
                ),
            )

            assertNotNull(decoder.decode())
            assertEquals(Scale.FIT, seenScale)
            assertTrue(owner.hasLeaseFor(bitmap))
        }
    }

    @Test
    fun readExifOrientationTreatsHeicAndHeifContainersAndMimeTypesAsUnknown() {
        val heicMajor = buildFtypHeader(majorBrand = "heic")
        val mif1Major = buildFtypHeader(majorBrand = "mif1")
        val heicCompatible = buildFtypHeader(majorBrand = "iso8", compatibleBrands = listOf("mp41", "heic"))
        val pngBytes = encodePng(width = 10, height = 10)

        assertEquals(
            BudgetedForegroundDecoder.EXIF_ORIENTATION_UNKNOWN,
            BudgetedForegroundDecoder.readExifOrientation(Buffer().write(heicMajor)),
        )
        assertEquals(
            BudgetedForegroundDecoder.EXIF_ORIENTATION_UNKNOWN,
            BudgetedForegroundDecoder.readExifOrientation(Buffer().write(mif1Major)),
        )
        assertEquals(
            BudgetedForegroundDecoder.EXIF_ORIENTATION_UNKNOWN,
            BudgetedForegroundDecoder.readExifOrientation(Buffer().write(heicCompatible)),
        )
        assertEquals(
            BudgetedForegroundDecoder.EXIF_ORIENTATION_UNKNOWN,
            BudgetedForegroundDecoder.readExifOrientation(Buffer().write(pngBytes), mimeType = "image/heic"),
        )
        assertEquals(
            BudgetedForegroundDecoder.EXIF_ORIENTATION_UNKNOWN,
            BudgetedForegroundDecoder.readExifOrientation(Buffer().write(pngBytes), mimeType = "image/heif"),
        )
    }

    @Test
    fun estimatePeakBytesReservesLargerOrientationAndTransformCopyForHeic() {
        val landscapeBytes = encodePng(width = 200, height = 100)
        val fillOptions = Options(
            context = context,
            size = Size(Dimension(100), Dimension.Undefined),
            scale = Scale.FILL,
        )

        val estimate = BudgetedForegroundDecoder.estimatePeakBytes(
            result = sourceResult(landscapeBytes, mimeType = "image/heic"),
            options = fillOptions,
        )

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(peakBytes = 160_000L, maxEdgePx = 100),
            estimate,
        )
    }

    @Test
    fun reservesIndependentlyCappedDestinationRectangleForFitSvgWithUnknownIntrinsicDimensions() = runTest {
        val max500 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(500, 500)).build()
        val fitOptions = Options(context = context, size = Size(3000, 1000), scale = Scale.FIT, extras = max500)
        val fillOptions = Options(context = context, size = Size(3000, 1000), scale = Scale.FILL, extras = max500)
        val hugeComment = "<!-- ${"d".repeat(270_000)} -->"
        val squareSvgBeyondCap =
            """$hugeComment<svg xmlns="http://www.w3.org/2000/svg" width="1000" height="1000"></svg>""".toByteArray()

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(500L * 500L * 4L, maxEdgePx = 500),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(squareSvgBeyondCap, "image/svg+xml"), fitOptions),
        )

        val budget = DecodedImageBudget(maximumBytes = 500_000L)
        val owner = ForegroundImageLeaseOwner()
        var delegateCalls = 0
        val factory = BudgetedForegroundDecoderFactory(
            budget = budget,
            leaseOwner = owner,
            delegateFactory = { _, _, _ ->
                Decoder {
                    delegateCalls++
                    DecodeResult(Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
                }
            },
        )

        for (requestOptions in listOf(fitOptions, fillOptions)) {
            val decoder = checkNotNull(
                factory.create(
                    result = sourceResult(squareSvgBeyondCap, "image/svg+xml"),
                    options = requestOptions,
                    imageLoader = ImageLoader(context),
                ),
            )
            try {
                decoder.decode()
                fail("Expected DecodedImageBudgetExceededException")
            } catch (e: DecodedImageBudgetExceededException) {
                assertEquals(1_000_000L, e.requiredBytes)
                assertTrue(e.exceedsTotalAllowance)
            }
        }
        assertEquals(0, delegateCalls)
    }

    @Test
    fun estimatesRasterImageContainingDecoySvgMetadataAtTrueRasterSize() = runTest {
        val jpegWithSvgComment = encodeJpegWithComment(
            width = 200,
            height = 200,
            comment = """<svg width="1" height="1"></svg>""",
        )
        val options = Options(
            context = context,
            size = Size.ORIGINAL,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build(),
        )

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(200L * 200L * 4L, maxEdgePx = 200),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(jpegWithSvgComment, "image/jpeg"), options),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(jpegWithSvgComment, "image/svg+xml"), options),
        )
        val rotatedJpeg = encodeJpegWithExifOrientation(width = 200, height = 200, orientation = 6)
        val cappedOptions = Options(
            context = context,
            size = Size.ORIGINAL,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(200, 200)).build(),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(200L * 200L * 4L * 2L, maxEdgePx = 200),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(rotatedJpeg, "image/svg+xml"), cappedOptions),
        )

        val budget = DecodedImageBudget(maximumBytes = 10_000L)
        val owner = ForegroundImageLeaseOwner()
        var delegateCalls = 0
        val decoder = BudgetedForegroundDecoder(
            result = sourceResult(jpegWithSvgComment, mimeType = "image/jpeg"),
            options = options,
            delegate = Decoder {
                delegateCalls++
                DecodeResult(Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
            },
            budget = budget,
            leaseOwner = owner,
        )

        try {
            decoder.decode()
            fail("Expected DecodedImageBudgetExceededException")
        } catch (_: DecodedImageBudgetExceededException) {
            // Expected
        }
        assertEquals(0, delegateCalls)
    }

    @Test
    fun ignoresDecoySvgTagsInProcessingInstructionsAndDoctype() {
        val options = Options(
            context = context,
            size = Size.ORIGINAL,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build(),
        )
        val piDecoySvg =
            """<?xml version="1.0"?><?xml-stylesheet title="<svg width='1' height='1'>"?><svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1000"></svg>"""
                .toByteArray()
        val externalDoctypeSvg =
            """<!DOCTYPE svg PUBLIC "-//W3C//DTD SVG 1.1//EN" "http://www.w3.org/Graphics/SVG/1.1/DTD/svg11.dtd"><svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1000"></svg>"""
                .toByteArray()
        val doctypeDecoySvg =
            """<!DOCTYPE svg [ <!ENTITY decoy "<svg width='1' height='1'>"> ]><svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1000"></svg>"""
                .toByteArray()
        val doctypePiSvg =
            """<!DOCTYPE svg [ <?pi ' ]> <svg width="1" height="1"> ?> ]><svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1000"></svg>"""
                .toByteArray()
        val doctypeAttlistSvg =
            """<!DOCTYPE svg [<!ENTITY e "x"><!ATTLIST svg viewBox CDATA "0 0 40000 40000">]><svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"></svg>"""
                .toByteArray()
        val doctypeParamEntitySvg =
            """<!DOCTYPE svg [<!ENTITY % p "<!ATTLIST svg viewBox CDATA '0 0 40000 40000'>">%p;]><svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"></svg>"""
                .toByteArray()

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2000L * 1000L * 4L, maxEdgePx = 2000),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(piDecoySvg, "image/svg+xml"), options),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2000L * 1000L * 4L, maxEdgePx = 2000),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(externalDoctypeSvg, "image/svg+xml"), options),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2000L * 1000L * 4L, maxEdgePx = 2000),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(doctypeDecoySvg, "image/svg+xml"), options),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2000L * 1000L * 4L, maxEdgePx = 2000),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(doctypePiSvg, "image/svg+xml"), options),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(doctypeAttlistSvg, "image/svg+xml"), options),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(doctypeParamEntitySvg, "image/svg+xml"), options),
        )
    }

    @Test
    fun ignoresDecoySizingAttributesInsideOtherAttributeValues() {
        val options = Options(
            context = context,
            size = Size.ORIGINAL,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build(),
        )
        val spoofedAttrSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" data-decoy=" viewBox='0 0 1 1' width='1' height='1' " viewBox="0 0 2000 1000"></svg>"""
                .toByteArray()

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2000L * 1000L * 4L, maxEdgePx = 2000),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(spoofedAttrSvg, "image/svg+xml"), options),
        )
    }

    @Test
    fun parsesScientificAndSignedViewBoxAndRejectsUnparseableViewBoxFallback() {
        val max2400 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build()
        val fitOptions = Options(context = context, size = Size.ORIGINAL, scale = Scale.FIT, extras = max2400)
        val fillOptions = Options(context = context, size = Size(1000, 1000), scale = Scale.FILL, extras = max2400)

        val sciViewBoxSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="1" height="1" viewBox="0 0 4e3 4e3"></svg>"""
                .toByteArray()
        val signedViewBoxSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="1" height="1" viewBox="0 0 +2000. +1000."></svg>"""
                .toByteArray()
        val entityViewBoxSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="1" height="1" viewBox="0 0 &#x34;000 &#x34;000"></svg>"""
                .toByteArray()
        val largerWidthHeightSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1000" viewBox="0 0 1 1"></svg>"""
                .toByteArray()
        val nonXmlWithDecoy = """not-xml <svg width="1" height="1"></svg>""".toByteArray()
        val subpixelSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="0.5" height="0.5"></svg>""".toByteArray()
        val malformedPercentSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="abc%" height="60"></svg>""".toByteArray()

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(sciViewBoxSvg, "image/svg+xml"), fitOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2000L * 1000L * 4L, maxEdgePx = 2000),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(signedViewBoxSvg, "image/svg+xml"), fitOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(entityViewBoxSvg, "image/svg+xml"), fitOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(entityViewBoxSvg, "image/svg+xml"), fillOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2000L * 1000L * 4L, maxEdgePx = 2000),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(largerWidthHeightSvg, "image/svg+xml"), fitOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(nonXmlWithDecoy, "application/octet-stream"), fitOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(nonXmlWithDecoy, "application/octet-stream"), fillOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(4L, maxEdgePx = 1),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(subpixelSvg, "image/svg+xml"), fitOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(malformedPercentSvg, "image/svg+xml"), fillOptions),
        )
    }

    @Test
    fun matchesAndroidSvgFloatViewBoxAndLengthEdgeCases() {
        val max2400 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build()
        val fitOptions = Options(context = context, size = Size.ORIGINAL, scale = Scale.FIT, extras = max2400)
        val fillOptions = Options(context = context, size = Size(100, 100), scale = Scale.FILL, extras = max2400)

        val collapsedPositiveOriginSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" viewBox="100000000 100000000 1e0 1e0"></svg>""".toByteArray()
        val collapsedNegativeOriginSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" viewBox="-100000000 -100000000 1e0 1e0"></svg>""".toByteArray()
        val floatRoundUpViewBoxSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" viewBox="100000000 100000000 4.1 4.1"></svg>""".toByteArray()
        val floatOverflowSumViewBoxSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" viewBox="3.4e38 0 1e38 10"></svg>""".toByteArray()
        val floatUnderflowViewBoxSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1e-50 1e-50"></svg>""".toByteArray()
        val floatUnderflowLengthSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="1e-50" height="1e-50"></svg>""".toByteArray()
        val emWithViewBoxSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="1em" height="1em"></svg>""".toByteArray()
        val prefixedViewBoxSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" xmlns:a="urn:x" width="1" height="1" a:viewBox="0 0 40000 40000"></svg>"""
                .toByteArray()
        val foreignDefaultNamespaceSvg =
            """<svg xmlns="urn:x" width="1" height="1"><svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 40000 40000"/></svg>"""
                .toByteArray()
        val oversizedAltDimsSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100" width="3000000000" height="3000000000"></svg>"""
                .toByteArray()

        for (fallbackSvg in listOf(
            collapsedPositiveOriginSvg,
            collapsedNegativeOriginSvg,
            floatOverflowSumViewBoxSvg,
            floatUnderflowViewBoxSvg,
            floatUnderflowLengthSvg,
            prefixedViewBoxSvg,
            foreignDefaultNamespaceSvg,
            oversizedAltDimsSvg,
        )) {
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(fallbackSvg, "image/svg+xml"), fitOptions),
            )
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(fallbackSvg, "image/svg+xml"), fillOptions),
            )
        }

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(8L * 8L * 4L, maxEdgePx = 8),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(floatRoundUpViewBoxSvg, "image/svg+xml"), fitOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(24L * 24L * 4L, maxEdgePx = 24),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(emWithViewBoxSvg, "image/svg+xml"), fitOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(100L * 100L * 4L, maxEdgePx = 100),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(emWithViewBoxSvg, "image/svg+xml"), fillOptions),
        )
    }

    @Test
    fun reservesAtLeastRealSvgDecoderAllocationForFloatCollapsedViewBox() = runTest {
        val collapsedViewBoxSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" viewBox="100000000 100000000 1e0 1e0"></svg>"""
                .toByteArray()
        val max2400 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build()
        val options = Options(context = context, size = Size.ORIGINAL, scale = Scale.FIT, extras = max2400)
        val imageLoader = ImageLoader(context)

        val estimate = BudgetedForegroundDecoder.estimatePeakBytes(
            sourceResult(collapsedViewBoxSvg, "image/svg+xml"),
            options,
        )
        assertTrue(estimate is BudgetedForegroundDecoder.PreflightEstimate.Known)
        val preflightBytes = (estimate as BudgetedForegroundDecoder.PreflightEstimate.Known).peakBytes
        assertTrue(preflightBytes >= 512L * 512L * 4L)

        val realDecoder = checkNotNull(
            SvgDecoder.Factory().create(
                result = sourceResult(collapsedViewBoxSvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        val decoded = checkNotNull(realDecoder.decode())
        val actualBytes = decoded.image.size
        assertEquals(512L * 512L * 4L, actualBytes)
        assertTrue(preflightBytes >= actualBytes)

        val tightBudget = DecodedImageBudget(maximumBytes = 512L * 512L * 4L - 1L)
        val tightOwner = ForegroundImageLeaseOwner()
        val factory = BudgetedForegroundDecoderFactory(
            budget = tightBudget,
            leaseOwner = tightOwner,
            delegateFactory = SvgDecoder.Factory(),
        )
        val budgetedDecoder = checkNotNull(
            factory.create(
                result = sourceResult(collapsedViewBoxSvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        try {
            budgetedDecoder.decode()
            fail("Expected DecodedImageBudgetExceededException")
        } catch (e: DecodedImageBudgetExceededException) {
            assertEquals(preflightBytes, e.requiredBytes)
            assertTrue(e.exceedsTotalAllowance)
        }
        assertNotNull(tightBudget.tryReserve(512L * 512L * 4L - 1L))
    }

    @Test
    fun resolvesLiteralDoctypeEntityForSvgXmlnsAndKeepsNonSvgEntitiesConservative() = runTest {
        val max2400 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build()
        val fitOptions = Options(context = context, size = Size.ORIGINAL, scale = Scale.FIT, extras = max2400)
        val fillOptions = Options(context = context, size = Size(200, 200), scale = Scale.FILL, extras = max2400)

        val illustratorSvg =
            """<!DOCTYPE svg PUBLIC "-//W3C//DTD SVG 1.1//EN" "http://www.w3.org/Graphics/SVG/1.1/DTD/svg11.dtd" [<!ENTITY ns_svg "http://www.w3.org/2000/svg">]><svg xmlns="&ns_svg;" viewBox="0 0 300 200"></svg>"""
                .toByteArray()
        val nonSvgEntitySvg =
            """<!DOCTYPE svg [<!ENTITY ns_x "urn:x">]><svg xmlns="&ns_x;" viewBox="0 0 300 200"></svg>"""
                .toByteArray()
        val undeclaredEntitySvg =
            """<!DOCTYPE svg [<!ENTITY ns_other "http://www.w3.org/2000/svg">]><svg xmlns="&ns_missing;" viewBox="0 0 300 200"></svg>"""
                .toByteArray()
        val commentedEntitySvg =
            """<!DOCTYPE svg [<!-- <!ENTITY ns_svg "http://www.w3.org/2000/svg"> -->]><svg xmlns="&ns_svg;" viewBox="0 0 300 200"></svg>"""
                .toByteArray()
        val duplicateEntityFirstWinsSvg =
            """<!DOCTYPE svg [<!ENTITY ns_svg "urn:x"><!ENTITY ns_svg "http://www.w3.org/2000/svg">]><svg xmlns="&ns_svg;" viewBox="0 0 300 200"></svg>"""
                .toByteArray()
        val externalEntityFirstWinsSvg =
            """<!DOCTYPE svg [<!ENTITY ns_svg SYSTEM "http://example.com/svg.ent"><!ENTITY ns_svg "http://www.w3.org/2000/svg">]><svg xmlns="&ns_svg;" viewBox="0 0 300 200"></svg>"""
                .toByteArray()
        val predefinedEntityRedeclaredSvg =
            """<!DOCTYPE svg [<!ENTITY amp "http://www.w3.org/2000/svg">]><svg xmlns="&amp;" viewBox="0 0 300 200"></svg>"""
                .toByteArray()

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(300L * 200L * 4L, maxEdgePx = 300),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(illustratorSvg, "image/svg+xml"), fitOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(300L * 200L * 4L, maxEdgePx = 200),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(illustratorSvg, "image/svg+xml"), fillOptions),
        )

        val budget = DecodedImageBudget(maximumBytes = 8_000_000L)
        val owner = ForegroundImageLeaseOwner()
        val bitmap = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888)
        var seenScale: Scale? = null
        var delegateCalls = 0
        val factory = BudgetedForegroundDecoderFactory(
            budget = budget,
            leaseOwner = owner,
            delegateFactory = { _, delegateOptions, _ ->
                seenScale = delegateOptions.scale
                Decoder {
                    delegateCalls++
                    DecodeResult(bitmap.asImage(), isSampled = false)
                }
            },
        )
        val decoder = checkNotNull(
            factory.create(
                result = sourceResult(illustratorSvg, "image/svg+xml"),
                options = fillOptions,
                imageLoader = ImageLoader(context),
            ),
        )
        try {
            decoder.decode()
            fail("Expected IOException for SVG with DOCTYPE/ENTITY declaration")
        } catch (_: IOException) {
            assertEquals(0, delegateCalls)
        }
        assertEquals(Scale.FILL, seenScale)

        for (conservativeSvg in listOf(
            nonSvgEntitySvg,
            undeclaredEntitySvg,
            commentedEntitySvg,
            duplicateEntityFirstWinsSvg,
            externalEntityFirstWinsSvg,
            predefinedEntityRedeclaredSvg,
        )) {
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(conservativeSvg, "image/svg+xml"), fitOptions),
            )
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(conservativeSvg, "image/svg+xml"), fillOptions),
            )
        }
    }

    @Test
    fun treatsNonUtf8XmlDeclaredEncodingAndMimeCharsetAsConservative() = runTest {
        val max2400 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build()
        val fitOptions = Options(context = context, size = Size.ORIGINAL, scale = Scale.FIT, extras = max2400)
        val fillOptions = Options(context = context, size = Size(1000, 1000), scale = Scale.FILL, extras = max2400)

        val iso2022Svg =
            "<?xml version=\"1.0\" encoding=\"ISO-2022-JP\"?><svg xmlns=\"http://www.w3.org/2000/svg\" data-x=\"\u001B\$B\">\u001B(B\" viewBox=\"0 0 10000 10000\"></svg>"
                .toByteArray(Charsets.ISO_8859_1)
        val singleQuoteIso2022Svg =
            """<?xml version='1.0' encoding='ISO-2022-JP'?><svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>"""
                .toByteArray()
        val uppercaseXmlUtf8Svg =
            """<?XML version="1.0" encoding="UTF-8"?><svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>"""
                .toByteArray()
        val malformedXmlSlashSvg =
            """<?xml/ version="1.0" encoding="UTF-8"?><svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>"""
                .toByteArray()
        val utf16DeclaredSvg =
            """<?xml version="1.0" encoding="UTF-16"?><svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>"""
                .toByteArray()
        val shiftJisDeclaredSvg =
            """<?xml version="1.0" encoding="Shift_JIS"?><svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>"""
                .toByteArray()
        val bomThenIso2022Svg = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + iso2022Svg
        val duplicateEncodingSvg =
            """<?xml version="1.0" encoding="UTF-8" encoding="US-ASCII"?><svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>"""
                .toByteArray()
        val missingVersionDeclSvg =
            """<?xml encoding="UTF-8"?><svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>"""
                .toByteArray()
        val outOfOrderDeclSvg =
            """<?xml encoding="UTF-8" version="1.0"?><svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>"""
                .toByteArray()
        val leadingSpaceDeclSvg =
            """ <?xml version="1.0" encoding="UTF-8"?><svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>"""
                .toByteArray()
        val lateXmlDeclSvg =
            """<!-- c --><?xml version="1.0" encoding="UTF-8"?><svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>"""
                .toByteArray()
        val xmlStylesheetIso2022Svg =
            """<?xml-stylesheet encoding="ISO-2022-JP"?><svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>"""
                .toByteArray()
        val xmPrefixIso2022Svg =
            """<?xm encoding="ISO-2022-JP"?><svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>"""
                .toByteArray()
        val xmlFooIso2022Svg =
            """<?xmlfoo encoding="ISO-2022-JP"?><svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>"""
                .toByteArray()
        val xmlMultiByteStartIso2022Svg =
            """<?xmlא encoding="ISO-2022-JP"?><svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>"""
                .toByteArray()

        for (unsafeSvg in listOf(
            iso2022Svg,
            singleQuoteIso2022Svg,
            uppercaseXmlUtf8Svg,
            malformedXmlSlashSvg,
            utf16DeclaredSvg,
            shiftJisDeclaredSvg,
            bomThenIso2022Svg,
            duplicateEncodingSvg,
            missingVersionDeclSvg,
            outOfOrderDeclSvg,
            leadingSpaceDeclSvg,
            lateXmlDeclSvg,
            xmlStylesheetIso2022Svg,
            xmPrefixIso2022Svg,
            xmlFooIso2022Svg,
            xmlMultiByteStartIso2022Svg,
        )) {
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(unsafeSvg, "image/svg+xml"), fitOptions),
            )
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(unsafeSvg, "image/svg+xml"), fillOptions),
            )
            assertTrue(BudgetedForegroundDecoder.isUnboundedFillSvg(sourceResult(unsafeSvg, "image/svg+xml"), fillOptions))
        }

        val paddedNonUtf8Svg =
            buildString {
                append("""<?xml version="1.0" encoding="ISO-2022-JP"?>""")
                append("<!-- ")
                append("a".repeat(9000))
                append(" -->")
                append("""<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>""")
            }.toByteArray()
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(paddedNonUtf8Svg, ""), fitOptions),
        )

        val plainSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1000"></svg>""".toByteArray()
        for (unsafeMime in listOf(
            "image/svg+xml; charset=ISO-2022-JP",
            "image/svg+xml; charset=\"UTF-16\"",
            "image/svg+xml; charset=Shift_JIS",
            "image/svg+xml; charset=utf-8; charset=us-ascii",
            "image/svg+xml; charset",
            "image/svg+xml; charset=",
            "image/svg+xml; charset=\u00A0utf-8",
            "image/svg+xml; charset(c)=ISO-2022-JP",
        )) {
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(plainSvg, unsafeMime), fitOptions),
            )
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(plainSvg, unsafeMime), fillOptions),
            )
            assertTrue(BudgetedForegroundDecoder.isUnboundedFillSvg(sourceResult(plainSvg, unsafeMime), fillOptions))
        }

        var seenScale: Scale? = null
        val factory = BudgetedForegroundDecoderFactory(
            budget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L),
            leaseOwner = ForegroundImageLeaseOwner(),
            delegateFactory = Decoder.Factory { _, opts, _ ->
                seenScale = opts.scale
                Decoder {
                    DecodeResult(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
                }
            },
        )
        val downgradedDecoder = checkNotNull(
            factory.create(
                result = sourceResult(leadingSpaceDeclSvg, "image/svg+xml"),
                options = fillOptions,
                imageLoader = ImageLoader(context),
            ),
        )
        assertNotNull(downgradedDecoder.decode())
        assertEquals(Scale.FIT, seenScale)

        var delegateCalls = 0
        val directFillDecoder = BudgetedForegroundDecoder(
            result = sourceResult(leadingSpaceDeclSvg, "image/svg+xml"),
            options = fillOptions,
            delegate = Decoder {
                delegateCalls++
                DecodeResult(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
            },
            budget = DecodedImageBudget(maximumBytes = 32L * 1024L * 1024L),
            leaseOwner = ForegroundImageLeaseOwner(),
        )
        try {
            directFillDecoder.decode()
            fail("Expected DecodedImageBudgetExceededException")
        } catch (_: DecodedImageBudgetExceededException) {
            assertEquals(0, delegateCalls)
        }

        val safeSvgs = listOf(
            """<?xml version="1.0"?><svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1000"></svg>"""
                .toByteArray(),
            """<?xml version="1.0" encoding="UTF-8"?><svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1000"></svg>"""
                .toByteArray(),
            """<?xml version="1.0" encoding="utf-8" standalone="yes"?><svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1000"></svg>"""
                .toByteArray(),
            """<?xml version='1.0' encoding='US-ASCII'?><svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1000"></svg>"""
                .toByteArray(),
            """<?xml version="1.0" encoding="iso-8859-1"?><svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1000"></svg>"""
                .toByteArray(),
            """<?xml version="1.0" encoding="windows-1252"?><svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1000"></svg>"""
                .toByteArray(),
            byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
                """<?xml version="1.0" encoding="UTF-8"?><svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1000"></svg>"""
                    .toByteArray(),
            """<?xml version="1.0"?><?xml-stylesheet type="text/css" href="a.css"?><svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1000"></svg>"""
                .toByteArray(),
            """<?xml version="1.0"?><?xmlא data="x"?><svg xmlns="http://www.w3.org/2000/svg" width="2000" height="1000"></svg>"""
                .toByteArray(),
        )
        for (safeSvg in safeSvgs) {
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Known(2000L * 1000L * 4L, maxEdgePx = 2000),
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(safeSvg, "image/svg+xml"), fitOptions),
            )
            assertFalse(BudgetedForegroundDecoder.isUnboundedFillSvg(sourceResult(safeSvg, "image/svg+xml"), fillOptions))
        }
        for (safeMime in listOf(
            "image/svg+xml; charset=utf-8",
            "image/svg+xml; charset=\"UTF-8\"",
            "image/svg+xml; charset=ISO646-US",
            "image/svg+xml; charset=iso-8859-1",
            "image/svg+xml; charset=windows-1252",
            "image/svg+xml; charset=latin1",
            "image/svg+xml; note=\"; charset=latin1;\"; charset=\"UTF\\-8\"",
        )) {
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Known(2000L * 1000L * 4L, maxEdgePx = 2000),
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(plainSvg, safeMime), fitOptions),
            )
            assertFalse(BudgetedForegroundDecoder.isUnboundedFillSvg(sourceResult(plainSvg, safeMime), fillOptions))
        }
    }

    @Test(timeout = 5_000L)
    fun estimatesMalformedSvgWithLargeUnterminatedWhitespaceWidthInLinearTime() {
        val max500 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(500, 500)).build()
        val fillOptions = Options(context = context, size = Size(300, 300), scale = Scale.FILL, extras = max500)
        val fitOptions = Options(context = context, size = Size(300, 300), scale = Scale.FIT, extras = max500)
        val unterminatedWidthSvg = """<svg width="${" ".repeat(262_144)}""".toByteArray()
        val unterminatedHeightSvg = """<svg height="100${" ".repeat(262_144)}""".toByteArray()
        val largeCompleteSvg = """<svg data-pad="${"a".repeat(20_000)}" width="100" height="200"></svg>""".toByteArray()

        val startNanos = System.nanoTime()
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(unterminatedWidthSvg, "image/svg+xml"), fillOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(300L * 300L * 4L, maxEdgePx = 300),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(unterminatedWidthSvg, "image/svg+xml"), fitOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(unterminatedHeightSvg, "image/svg+xml"), fillOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(150L * 300L * 4L, maxEdgePx = 300),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(largeCompleteSvg, "image/svg+xml"), fitOptions),
        )
        val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L
        assertTrue("Expected linear-time SVG pre-flight estimation, took ${elapsedMs}ms", elapsedMs < 2_000L)
    }

    @Test
    fun fallsBackConservativelyOnUnrecognisedOrMalformedSvgDoctypeConstructs() {
        val max2400 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build()
        val fitOptions = Options(context = context, size = Size.ORIGINAL, scale = Scale.FIT, extras = max2400)
        val fillOptions = Options(context = context, size = Size(200, 200), scale = Scale.FILL, extras = max2400)

        val elementWithBracketDesyncSvg =
            """<!DOCTYPE svg [<!ELEMENT foo ([)>]><svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 4000 4000"><g>]><svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"></svg></g></svg>"""
                .toByteArray()
        val elementWithQuoteDesyncSvg =
            """<!DOCTYPE svg [<!ELEMENT foo (')>]><svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 4000 4000" data-close="']><svg width='1' height='1'></svg>"><svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"></svg></svg>"""
                .toByteArray()
        val elementQuoteHidingAttlistSvg =
            """<!DOCTYPE svg [<!ELEMENT foo (')><!ATTLIST svg viewBox CDATA "0 0 40000 40000"><!ELEMENT bar (')>]><svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"></svg>"""
                .toByteArray()
        val notationInDoctypeSvg =
            """<!DOCTYPE svg [<!NOTATION png SYSTEM "image/png">]><svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"></svg>"""
                .toByteArray()
        val strayBracketInDoctypeSvg =
            """<!DOCTYPE svg [ [ ] ]><svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"></svg>"""
                .toByteArray()
        val paramEntityRefInEntityLiteralSvg =
            """<!DOCTYPE svg [<!ENTITY ns_svg "%pe;">]><svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"></svg>"""
                .toByteArray()
        val extraTokenInDoctypeHeaderSvg =
            """<!DOCTYPE svg SYSTEM "http://example.com/svg.dtd" "extra"><svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"></svg>"""
                .toByteArray()
        val incompletePublicDoctypeHeaderSvg =
            """<!DOCTYPE svg PUBLIC "-//W3C//DTD SVG 1.1//EN"><svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"></svg>"""
                .toByteArray()
        val trailingTokenAfterInternalSubsetSvg =
            """<!DOCTYPE svg [<!ENTITY e "x">] extra><svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"></svg>"""
                .toByteArray()
        val tabInPublicIdSvg =
            "<!DOCTYPE svg PUBLIC \"-//W3C//DTD\tSVG 1.1//EN\" \"http://www.w3.org/Graphics/SVG/1.1/DTD/svg11.dtd\"><svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1\" height=\"1\"></svg>"
                .toByteArray()

        for (conservativeSvg in listOf(
            elementWithBracketDesyncSvg,
            elementWithQuoteDesyncSvg,
            elementQuoteHidingAttlistSvg,
            notationInDoctypeSvg,
            strayBracketInDoctypeSvg,
            paramEntityRefInEntityLiteralSvg,
            extraTokenInDoctypeHeaderSvg,
            incompletePublicDoctypeHeaderSvg,
            trailingTokenAfterInternalSubsetSvg,
            tabInPublicIdSvg,
        )) {
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(conservativeSvg, "image/svg+xml"), fitOptions),
            )
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(conservativeSvg, "image/svg+xml"), fillOptions),
            )
            assertTrue(BudgetedForegroundDecoder.isUnboundedFillSvg(sourceResult(conservativeSvg, "image/svg+xml"), fillOptions))
        }

        val longSubsetNoMimeSvg =
            ("<!DOCTYPE svg [<!-- " + "a".repeat(9000) + " --><!ELEMENT foo EMPTY>]><svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1\" height=\"1\"></svg>")
                .toByteArray()
        val longSubsetOtherDoctypeNoMimeSvg =
            ("<!DOCTYPE doc [<!-- " + "a".repeat(9000) + " --><!ATTLIST svg viewBox CDATA \"0 0 40000 40000\">]><svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1\" height=\"1\"></svg>")
                .toByteArray()
        for (lateRootSvg in listOf(longSubsetNoMimeSvg, longSubsetOtherDoctypeNoMimeSvg)) {
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(lateRootSvg, "application/octet-stream"), fitOptions),
            )
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(lateRootSvg, "application/octet-stream"), fillOptions),
            )
            assertTrue(BudgetedForegroundDecoder.isUnboundedFillSvg(sourceResult(lateRootSvg, "application/octet-stream"), fillOptions))
        }
        val nonSvgDoctypeHtml =
            ("<!DOCTYPE html [<!-- " + "a".repeat(9000) + " --><!ELEMENT div EMPTY>]><html></html>")
                .toByteArray()
        assertFalse(
            BudgetedForegroundDecoder.isUnboundedFillSvg(
                sourceResult(nonSvgDoctypeHtml, "application/octet-stream"),
                fillOptions,
            ),
        )

        val minimalDoctypeSvg =
            """<!DOCTYPE svg><svg xmlns="http://www.w3.org/2000/svg" width="300" height="200"></svg>"""
                .toByteArray()
        val systemDoctypeSvg =
            """<!DOCTYPE svg SYSTEM "http://www.w3.org/Graphics/SVG/1.1/DTD/svg11.dtd"><svg xmlns="http://www.w3.org/2000/svg" width="300" height="200"></svg>"""
                .toByteArray()
        for (validSvg in listOf(minimalDoctypeSvg, systemDoctypeSvg)) {
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Known(300L * 200L * 4L, maxEdgePx = 300),
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(validSvg, "image/svg+xml"), fitOptions),
            )
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Known(300L * 200L * 4L, maxEdgePx = 200),
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(validSvg, "image/svg+xml"), fillOptions),
            )
        }
    }

    @Test
    fun failsClosedOnCaseVariantSvgRootTagDecoys() = runTest {
        val max2400 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build()
        val fitOptions = Options(context = context, size = Size.ORIGINAL, scale = Scale.FIT, extras = max2400)
        val fillOptions = Options(context = context, size = Size(1000, 1000), scale = Scale.FILL, extras = max2400)
        val realLargeSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="100" height="4000"></svg>"""

        val caseVariantDecoys = listOf(
            """<SVG width="10" height="10"/>$realLargeSvg""".toByteArray(),
            """<Svg width="10" height="10"/>$realLargeSvg""".toByteArray(),
            """<sVg width="10" height="10"/>$realLargeSvg""".toByteArray(),
            """<svG width="10" height="10"/>$realLargeSvg""".toByteArray(),
            """<?xml version="1.0"?><SVG viewBox="0 0 10 10"/>$realLargeSvg""".toByteArray(),
        )
        for (decoySvg in caseVariantDecoys) {
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(decoySvg, "image/svg+xml"), fitOptions),
            )
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(decoySvg, "image/svg+xml"), fillOptions),
            )
            assertTrue(
                BudgetedForegroundDecoder.isUnboundedFillSvg(sourceResult(decoySvg, "image/svg+xml"), fillOptions),
            )
        }

        val uppercaseDecoy = caseVariantDecoys.first()
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(uppercaseDecoy, ""), fitOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(uppercaseDecoy, ""), fillOptions),
        )
        assertTrue(BudgetedForegroundDecoder.isUnboundedFillSvg(sourceResult(uppercaseDecoy, ""), fillOptions))

        var seenScale: Scale? = null
        val factory = BudgetedForegroundDecoderFactory(
            budget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L),
            leaseOwner = ForegroundImageLeaseOwner(),
            delegateFactory = Decoder.Factory { _, opts, _ ->
                seenScale = opts.scale
                Decoder {
                    DecodeResult(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
                }
            },
        )
        val downgradedDecoder = checkNotNull(
            factory.create(
                result = sourceResult(uppercaseDecoy, "image/svg+xml"),
                options = fillOptions,
                imageLoader = ImageLoader(context),
            ),
        )
        assertNotNull(downgradedDecoder.decode())
        assertEquals(Scale.FIT, seenScale)

        var delegateCalls = 0
        val directFillDecoder = BudgetedForegroundDecoder(
            result = sourceResult(uppercaseDecoy, "image/svg+xml"),
            options = fillOptions,
            delegate = Decoder {
                delegateCalls++
                DecodeResult(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
            },
            budget = DecodedImageBudget(maximumBytes = 32L * 1024L * 1024L),
            leaseOwner = ForegroundImageLeaseOwner(),
        )
        try {
            directFillDecoder.decode()
            fail("Expected DecodedImageBudgetExceededException")
        } catch (_: DecodedImageBudgetExceededException) {
            assertEquals(0, delegateCalls)
        }

        val lowercaseSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>""".toByteArray()
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(10L * 10L * 4L, maxEdgePx = 10),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(lowercaseSvg, "image/svg+xml"), fitOptions),
        )
        assertFalse(BudgetedForegroundDecoder.isUnboundedFillSvg(sourceResult(lowercaseSvg, "image/svg+xml"), fillOptions))
    }

    @Test
    fun failsClosedOnSiblingSecondRootSvgDecoys() = runTest {
        val max2400 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build()
        val fitOptions = Options(context = context, size = Size.ORIGINAL, scale = Scale.FIT, extras = max2400)
        val fillOptions = Options(context = context, size = Size(1000, 1000), scale = Scale.FILL, extras = max2400)
        val realLargeSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="100" height="4000"></svg>"""

        val siblingRootDecoys = listOf(
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"/>$realLargeSvg""".toByteArray(),
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>$realLargeSvg""".toByteArray(),
            """<svg width="10" height="10"/><!-- gap --><?pi ok?> $realLargeSvg""".toByteArray(),
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><g><svg width="5" height="5"/></g></svg>$realLargeSvg""".toByteArray(),
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg><other/>$realLargeSvg""".toByteArray(),
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><g></svg>$realLargeSvg</g>""".toByteArray(),
        )
        for (decoySvg in siblingRootDecoys) {
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(decoySvg, "image/svg+xml"), fitOptions),
            )
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(decoySvg, "image/svg+xml"), fillOptions),
            )
            assertTrue(
                BudgetedForegroundDecoder.isUnboundedFillSvg(sourceResult(decoySvg, "image/svg+xml"), fillOptions),
            )
        }

        val selfClosingSibling = siblingRootDecoys.first()
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(2400L * 2400L * 4L, maxEdgePx = 2400),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(selfClosingSibling, ""), fitOptions),
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Unbounded,
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(selfClosingSibling, ""), fillOptions),
        )
        assertTrue(BudgetedForegroundDecoder.isUnboundedFillSvg(sourceResult(selfClosingSibling, ""), fillOptions))

        var seenScale: Scale? = null
        var seenPayload: ByteArray? = null
        val factory = BudgetedForegroundDecoderFactory(
            budget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L),
            leaseOwner = ForegroundImageLeaseOwner(),
            delegateFactory = Decoder.Factory { fetchResult, opts, _ ->
                seenScale = opts.scale
                Decoder {
                    seenPayload = fetchResult.source.source().readByteArray()
                    DecodeResult(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
                }
            },
        )
        val downgradedDecoder = checkNotNull(
            factory.create(
                result = sourceResult(selfClosingSibling, "image/svg+xml"),
                options = fillOptions,
                imageLoader = ImageLoader(context),
            ),
        )
        assertNotNull(downgradedDecoder.decode())
        assertEquals(Scale.FIT, seenScale)
        assertEquals(selfClosingSibling.toList(), seenPayload?.toList())

        val largeValidSingleRootSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><!-- ${"a".repeat(265_000)} --></svg>"""
                .toByteArray()
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(10L * 10L * 4L, maxEdgePx = 10),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(largeValidSingleRootSvg, "image/svg+xml"), fitOptions),
        )
        assertFalse(
            BudgetedForegroundDecoder.isUnboundedFillSvg(sourceResult(largeValidSingleRootSvg, "image/svg+xml"), fillOptions),
        )
        val largeValidDecoder = checkNotNull(
            factory.create(
                result = sourceResult(largeValidSingleRootSvg, "image/svg+xml"),
                options = fillOptions,
                imageLoader = ImageLoader(context),
            ),
        )
        assertNotNull(largeValidDecoder.decode())

        val paddedSiblingRootDecoy =
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><!-- ${"a".repeat(265_000)} --></svg>$realLargeSvg"""
                .toByteArray()
        val paddedSiblingDecoder = checkNotNull(
            factory.create(
                result = sourceResult(paddedSiblingRootDecoy, "image/svg+xml"),
                options = fillOptions,
                imageLoader = ImageLoader(context),
            ),
        )
        try {
            paddedSiblingDecoder.decode()
            fail("Expected IOException for padded sibling second-root SVG")
        } catch (e: IOException) {
            assertFalse(e is DecodedImageBudgetExceededException)
        }

        val largeTrailingCommentSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"/><!-- ${"a".repeat(265_000)} -->"""
                .toByteArray()
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(10L * 10L * 4L, maxEdgePx = 10),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(largeTrailingCommentSvg, "image/svg+xml"), fitOptions),
        )
        val trailingCommentDecoder = checkNotNull(
            factory.create(
                result = sourceResult(largeTrailingCommentSvg, "image/svg+xml"),
                options = fillOptions,
                imageLoader = ImageLoader(context),
            ),
        )
        assertNotNull(trailingCommentDecoder.decode())

        var delegateCalls = 0
        val directFillDecoder = BudgetedForegroundDecoder(
            result = sourceResult(selfClosingSibling, "image/svg+xml"),
            options = fillOptions,
            delegate = Decoder {
                delegateCalls++
                DecodeResult(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
            },
            budget = DecodedImageBudget(maximumBytes = 32L * 1024L * 1024L),
            leaseOwner = ForegroundImageLeaseOwner(),
        )
        try {
            directFillDecoder.decode()
            fail("Expected DecodedImageBudgetExceededException")
        } catch (_: DecodedImageBudgetExceededException) {
            assertEquals(0, delegateCalls)
        }

        val win1252AccentedSvg =
            """<?xml version="1.0" encoding="windows-1252"?><svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><café></café></svg>"""
                .toByteArray(Charset.forName("windows-1252"))
        val deeplyNestedOpen = "<g>".repeat(1100)
        val deeplyNestedClose = "</g>".repeat(1100)
        val deeplyNestedSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10">$deeplyNestedOpen$deeplyNestedClose</svg>"""
                .toByteArray()
        val validSingleRootSvgs = listOf(
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><g><svg width="5" height="5"/><rect data-x="/>"/></g><!-- </svg><svg width="999" height="999"/> --><style><![CDATA[/* </svg> */]]></style></svg><!-- trailing --><?pi end?>""".toByteArray(),
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"/><!-- trailing -->""".toByteArray(),
            win1252AccentedSvg,
            deeplyNestedSvg,
        )
        for (validSvg in validSingleRootSvgs) {
            assertEquals(
                BudgetedForegroundDecoder.PreflightEstimate.Known(10L * 10L * 4L, maxEdgePx = 10),
                BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(validSvg, "image/svg+xml"), fitOptions),
            )
            assertFalse(BudgetedForegroundDecoder.isUnboundedFillSvg(sourceResult(validSvg, "image/svg+xml"), fillOptions))
        }
    }

    @Test
    fun streamingSingleRootSvgGuardEnforcesSlashStackAndEofBalance() = runTest {
        val max2400 = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build()
        val fillOptions = Options(context = context, size = Size(1000, 1000), scale = Scale.FILL, extras = max2400)
        val padding = "a".repeat(280_000)
        val realLargeSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="100" height="4000"></svg>"""

        val rejectedPayloads = listOf(
            // Whitespace between '/' and '>' in empty element before second root.
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><!-- $padding --><rect / ></svg>$realLargeSvg""",
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><!-- $padding --><rect/ ></svg>$realLargeSvg""",
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><!-- $padding --><rect / x="1"></svg>$realLargeSvg""",
            // Mismatched end-tag name letting a second root masquerade as a nested element.
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><!-- $padding --><g></svg>$realLargeSvg</g>""",
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><!-- $padding --><g></rect></g></svg>""",
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><!-- $padding --></></svg>""",
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><!-- $padding --></ svg>""",
            // Unclosed root or truncated epilog construct at EOF.
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><!-- $padding --><g></g>""",
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><!-- $padding --></svg><!-- unterminated""",
            // Raw '<' in attribute value and late XML declaration.
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><!-- $padding --><rect data-x="<"/></svg>""",
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><!-- $padding --></svg><?xml version="1.0"?>""",
        )

        for (payload in rejectedPayloads) {
            var delegateReadStarted = false
            val factory = BudgetedForegroundDecoderFactory(
                budget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L),
                leaseOwner = ForegroundImageLeaseOwner(),
                delegateFactory = Decoder.Factory { fetchResult, _, _ ->
                    Decoder {
                        delegateReadStarted = true
                        fetchResult.source.source().readByteArray()
                        DecodeResult(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
                    }
                },
            )
            val decoder = checkNotNull(
                factory.create(
                    result = sourceResult(payload.toByteArray(), "image/svg+xml"),
                    options = fillOptions,
                    imageLoader = ImageLoader(context),
                ),
            )
            try {
                decoder.decode()
                fail("Expected IOException from streaming guard for payload ending in: ${payload.takeLast(60)}")
            } catch (e: IOException) {
                assertFalse(e is DecodedImageBudgetExceededException)
                assertTrue(delegateReadStarted)
            }
        }

        val validLargeSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><!-- $padding --><g><rect data-x="/>"/><svg width="5" height="5"/></g ><?xml-stylesheet type="text/css" href="a.css"?></svg><!-- trailing -->"""
                .toByteArray()
        var validDelegateRead = false
        val validFactory = BudgetedForegroundDecoderFactory(
            budget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L),
            leaseOwner = ForegroundImageLeaseOwner(),
            delegateFactory = Decoder.Factory { fetchResult, _, _ ->
                Decoder {
                    validDelegateRead = true
                    fetchResult.source.source().readByteArray()
                    DecodeResult(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
                }
            },
        )
        val validDecoder = checkNotNull(
            validFactory.create(
                result = sourceResult(validLargeSvg, "image/svg+xml"),
                options = fillOptions,
                imageLoader = ImageLoader(context),
            ),
        )
        assertNotNull(validDecoder.decode())
        assertTrue(validDelegateRead)
    }

    private fun encodeJpegWithComment(width: Int, height: Int, comment: String): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val jpegOut = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, jpegOut)
        val jpeg = jpegOut.toByteArray()
        val commentBytes = comment.toByteArray(Charsets.UTF_8)
        val segLen = commentBytes.size + 2
        val out = ByteArrayOutputStream()
        out.write(jpeg, 0, 2)
        out.write(0xFF)
        out.write(0xFE)
        out.write((segLen ushr 8) and 0xFF)
        out.write(segLen and 0xFF)
        out.write(commentBytes)
        out.write(jpeg, 2, jpeg.size - 2)
        return out.toByteArray()
    }

    private fun buildFtypHeader(majorBrand: String, compatibleBrands: List<String> = emptyList()): ByteArray {
        val boxSize = 16 + compatibleBrands.size * 4
        val out = ByteArrayOutputStream()
        out.write((boxSize ushr 24) and 0xFF)
        out.write((boxSize ushr 16) and 0xFF)
        out.write((boxSize ushr 8) and 0xFF)
        out.write(boxSize and 0xFF)
        out.write("ftyp".toByteArray(Charsets.US_ASCII))
        out.write(majorBrand.toByteArray(Charsets.US_ASCII))
        out.write(ByteArray(4))
        for (brand in compatibleBrands) {
            out.write(brand.toByteArray(Charsets.US_ASCII))
        }
        return out.toByteArray()
    }

    private fun encodePng(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    private fun encodeJpegWithExifOrientation(
        width: Int,
        height: Int,
        orientation: Int,
        littleEndian: Boolean = false,
        leadingPaddingBytes: Int = 0,
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val jpegOut = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, jpegOut)
        val jpeg = jpegOut.toByteArray()
        val padding = ByteArrayOutputStream()
        var remaining = leadingPaddingBytes
        while (remaining > 0) {
            val payloadSize = minOf(remaining, 60_000)
            padding.write(0xFF)
            padding.write(0xE2)
            val segLen = payloadSize + 2
            padding.write((segLen ushr 8) and 0xFF)
            padding.write(segLen and 0xFF)
            padding.write(ByteArray(payloadSize))
            remaining -= payloadSize
        }
        val tiffBytes = buildTiffExif(orientation = orientation, littleEndian = littleEndian)
        val app1 = ByteArrayOutputStream()
        app1.write(0xFF)
        app1.write(0xE1)
        val segmentLength = 2 + 6 + tiffBytes.size
        app1.write((segmentLength ushr 8) and 0xFF)
        app1.write(segmentLength and 0xFF)
        app1.write("Exif".toByteArray(Charsets.US_ASCII))
        app1.write(0)
        app1.write(0)
        app1.write(tiffBytes)
        return jpeg.copyOfRange(0, 2) + padding.toByteArray() + app1.toByteArray() + jpeg.copyOfRange(2, jpeg.size)
    }

    private fun buildTiffExif(orientation: Int, littleEndian: Boolean): ByteArray {
        val tiff = ByteArrayOutputStream()
        fun writeU16(v: Int) {
            if (littleEndian) {
                tiff.write(v and 0xFF)
                tiff.write((v ushr 8) and 0xFF)
            } else {
                tiff.write((v ushr 8) and 0xFF)
                tiff.write(v and 0xFF)
            }
        }
        fun writeU32(v: Int) {
            if (littleEndian) {
                tiff.write(v and 0xFF)
                tiff.write((v ushr 8) and 0xFF)
                tiff.write((v ushr 16) and 0xFF)
                tiff.write((v ushr 24) and 0xFF)
            } else {
                tiff.write((v ushr 24) and 0xFF)
                tiff.write((v ushr 16) and 0xFF)
                tiff.write((v ushr 8) and 0xFF)
                tiff.write(v and 0xFF)
            }
        }
        val orderByte = if (littleEndian) 'I'.code else 'M'.code
        tiff.write(orderByte)
        tiff.write(orderByte)
        writeU16(42)
        writeU32(8)
        writeU16(1)
        writeU16(0x0112)
        writeU16(3)
        writeU32(1)
        writeU16(orientation)
        writeU16(0)
        writeU32(0)
        return tiff.toByteArray()
    }

    private fun buildWebpContainer(
        vp8xFlags: Int,
        imageChunkPayloadSize: Int,
        exifPayload: ByteArray?,
    ): ByteArray {
        val chunks = ByteArrayOutputStream()
        fun writeU32Le(out: ByteArrayOutputStream, value: Int) {
            out.write(value and 0xFF)
            out.write((value ushr 8) and 0xFF)
            out.write((value ushr 16) and 0xFF)
            out.write((value ushr 24) and 0xFF)
        }
        fun writeChunk(fourCc: String, payload: ByteArray) {
            chunks.write(fourCc.toByteArray(Charsets.US_ASCII))
            writeU32Le(chunks, payload.size)
            chunks.write(payload)
            if ((payload.size and 1) == 1) chunks.write(0)
        }
        val vp8x = ByteArray(10)
        vp8x[0] = vp8xFlags.toByte()
        writeChunk("VP8X", vp8x)
        writeChunk("VP8 ", ByteArray(imageChunkPayloadSize))
        if (exifPayload != null) {
            writeChunk("EXIF", exifPayload)
        }
        val chunkBytes = chunks.toByteArray()
        val riff = ByteArrayOutputStream()
        riff.write("RIFF".toByteArray(Charsets.US_ASCII))
        writeU32Le(riff, 4 + chunkBytes.size)
        riff.write("WEBP".toByteArray(Charsets.US_ASCII))
        riff.write(chunkBytes)
        return riff.toByteArray()
    }

    @Test
    fun rejectsNestedEntitySvgBeforeDelegateDecodeRuns() = runTest {
        val billionLaughsSvg = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE svg [
              <!ENTITY lol "lol">
              <!ENTITY lol2 "&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;">
              <!ENTITY lol3 "&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;">
            ]>
            <svg xmlns="http://www.w3.org/2000/svg" width="100" height="100"><text>&lol3;</text></svg>
        """.trimIndent().toByteArray()

        for (mimeType in listOf("image/svg+xml", "application/octet-stream")) {
            val budget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L)
            val owner = ForegroundImageLeaseOwner()
            var delegateCalls = 0
            val decoder = BudgetedForegroundDecoder(
                result = sourceResult(billionLaughsSvg, mimeType = mimeType),
                options = Options(context = context, size = Size(100, 100)),
                delegate = Decoder {
                    delegateCalls++
                    DecodeResult(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
                },
                budget = budget,
                leaseOwner = owner,
            )

            try {
                decoder.decode()
                fail("Expected IOException for nested entity SVG with mimeType=$mimeType")
            } catch (_: IOException) {
                assertEquals(0, delegateCalls)
            }
            assertFalse(owner.hasLease())
            assertNotNull(budget.tryReserve(16L * 1024L * 1024L))
        }
    }

    @Test
    fun rejectsDoctypeAndEntitySvgsInSafeSvgDecoderFactoryAndAllowsPlainSvg() = runTest {
        val options = Options(context = context, size = Size(64, 64))
        val imageLoader = ImageLoader(context)
        val realSvgFactory = SvgDecoder.Factory()
        var delegateCalls = 0
        val factory = SafeSvgDecoderFactory(
            delegate = Decoder.Factory { result, opts, loader ->
                val realDecoder = realSvgFactory.create(result, opts, loader) ?: return@Factory null
                Decoder {
                    delegateCalls++
                    realDecoder.decode()
                }
            },
        )

        val nestedEntityXml =
            """<!DOCTYPE svg [<!ENTITY a "aaaaaaaaaa"><!ENTITY b "&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;">]><svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><text>&b;</text></svg>"""
        val standaloneEntityXml =
            """<!ENTITY a "x"><svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"></svg>"""
        val simpleDoctypeXml =
            """<!DOCTYPE svg PUBLIC "-//W3C//DTD SVG 1.1//EN" "http://www.w3.org/Graphics/SVG/1.1/DTD/svg11.dtd"><svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"></svg>"""
        val utf16LeBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + nestedEntityXml.toByteArray(Charsets.UTF_16LE)
        val utf16BeBom = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + nestedEntityXml.toByteArray(Charsets.UTF_16BE)
        val gzippedEntitySvg = ByteArrayOutputStream().use { out ->
            GZIPOutputStream(out).use { gzip -> gzip.write(nestedEntityXml.toByteArray(Charsets.UTF_8)) }
            out.toByteArray()
        }
        val overlongCommentEntitySvg =
            ("<!-- " + "a".repeat(270_000) + " -->" + nestedEntityXml).toByteArray(Charsets.UTF_8)

        for (payload in listOf(
            nestedEntityXml.toByteArray(Charsets.UTF_8),
            standaloneEntityXml.toByteArray(Charsets.UTF_8),
            utf16LeBom,
            utf16BeBom,
            gzippedEntitySvg,
        )) {
            val decoder = checkNotNull(
                factory.create(
                    result = sourceResult(payload, "image/svg+xml"),
                    options = options,
                    imageLoader = imageLoader,
                ),
            )
            try {
                decoder.decode()
                fail("Expected IOException for disallowed SVG payload")
            } catch (_: IOException) {
                assertEquals(0, delegateCalls)
            }
        }

        val longEntityDecoder = checkNotNull(
            factory.create(
                result = sourceResult(overlongCommentEntitySvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        try {
            longEntityDecoder.decode()
            fail("Expected IOException for overlong comment followed by DOCTYPE/ENTITY")
        } catch (_: IOException) {
            // Expected: rejected mid-stream by SvgPrologGuardSource before DOCTYPE reaches AndroidSVG.
        }
        val callsAfterLongEntity = delegateCalls

        val simpleDoctypeDecoder = checkNotNull(
            factory.create(
                result = sourceResult(simpleDoctypeXml.toByteArray(Charsets.UTF_8), "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        assertNotNull(simpleDoctypeDecoder.decode())
        assertEquals(callsAfterLongEntity + 1, delegateCalls)

        val cleanSvg =
            """<?xml version="1.0" encoding="utf-8"?><!-- safe --><svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><rect width="24" height="24" fill="#000000"/></svg>"""
                .toByteArray(Charsets.UTF_8)
        val cleanDecoder = checkNotNull(
            factory.create(
                result = sourceResult(cleanSvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        assertNotNull(cleanDecoder.decode())
        assertEquals(callsAfterLongEntity + 2, delegateCalls)

        val overlongCleanCommentSvg =
            ("<!-- " + "a".repeat(270_000) + " --><svg xmlns=\"http://www.w3.org/2000/svg\" width=\"24\" height=\"24\"><rect width=\"24\" height=\"24\"/></svg>")
                .toByteArray(Charsets.UTF_8)
        val longCleanDecoder = checkNotNull(
            factory.create(
                result = sourceResult(overlongCleanCommentSvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        assertNotNull(longCleanDecoder.decode())
        assertEquals(callsAfterLongEntity + 3, delegateCalls)
    }

    @Test
    fun rejectsOversizedGzipHeaderAndSplitBomEntitySvg() = runTest {
        val options = Options(context = context, size = Size(64, 64))
        val imageLoader = ImageLoader(context)
        val factory = SafeSvgDecoderFactory()

        val oversizedFnameGzip = ByteArrayOutputStream().apply {
            write(byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x08, 0, 0, 0, 0, 0, 0xFF.toByte()))
            write(ByteArray(300_000) { 'a'.code.toByte() })
            write(0)
        }.toByteArray()
        val oversizedDecoder = checkNotNull(
            factory.create(
                result = sourceResult(oversizedFnameGzip, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        try {
            oversizedDecoder.decode()
            fail("Expected IOException for oversized gzip FNAME header")
        } catch (_: IOException) {
            // Expected: bounded incremental gzip header parser rejects >256 KiB header.
        }

        val entityBytes =
            """<!DOCTYPE svg [<!ENTITY a "x">]><svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"/>"""
                .toByteArray(Charsets.UTF_8)
        val bomAndEntity = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + entityBytes
        val crc = CRC32().apply { update(bomAndEntity) }.value
        val restLen = bomAndEntity.size - 1
        val splitBomGzip = ByteArrayOutputStream().apply {
            write(byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x00, 0, 0, 0, 0, 0, 0xFF.toByte()))
            repeat(101) { write(byteArrayOf(0x00, 0x00, 0x00, 0xFF.toByte(), 0xFF.toByte())) }
            write(byteArrayOf(0x00, 0x01, 0x00, 0xFE.toByte(), 0xFF.toByte(), 0xEF.toByte()))
            write(
                byteArrayOf(
                    0x01,
                    (restLen and 0xFF).toByte(),
                    ((restLen ushr 8) and 0xFF).toByte(),
                    ((restLen.inv()) and 0xFF).toByte(),
                    (((restLen.inv()) ushr 8) and 0xFF).toByte(),
                ),
            )
            write(bomAndEntity, 1, restLen)
            write(
                byteArrayOf(
                    (crc and 0xFFL).toByte(),
                    ((crc ushr 8) and 0xFFL).toByte(),
                    ((crc ushr 16) and 0xFFL).toByte(),
                    ((crc ushr 24) and 0xFFL).toByte(),
                    (bomAndEntity.size and 0xFF).toByte(),
                    ((bomAndEntity.size ushr 8) and 0xFF).toByte(),
                    ((bomAndEntity.size ushr 16) and 0xFF).toByte(),
                    ((bomAndEntity.size ushr 24) and 0xFF).toByte(),
                ),
            )
        }.toByteArray()
        assertEquals(
            BudgetedForegroundDecoder.SvgPrologVerdict.DISALLOWED,
            BudgetedForegroundDecoder.inspectSvgPrologPrefix("image/svg+xml", Buffer().write(splitBomGzip)),
        )
    }

    @Test
    fun rejectsNestedEntitySvgThroughLayoutImageLoaderEvenWithPreRegisteredSvgDecoder() = runTest {
        val realSvgFactory = SvgDecoder.Factory()
        var hostSvgDecodeCalls = 0
        val hostLoader = ImageLoader.Builder(context)
            .components {
                add(
                    Decoder.Factory { result, opts, loader ->
                        val real = realSvgFactory.create(result, opts, loader) ?: return@Factory null
                        Decoder {
                            hostSvgDecodeCalls++
                            real.decode()
                        }
                    },
                )
            }
            .build()
        val layoutLoader = ImageLoaderStrategy(hostLoader).getImageLoader(context).forLayoutImages(context)

        val entitySvg =
            """<!DOCTYPE svg [<!ENTITY a "x"><!ENTITY b "&a;&a;&a;&a;">]><svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><text>&b;</text></svg>"""
        val entityDataUri = "data:image/svg+xml;base64," +
            Base64.encodeToString(entitySvg.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val entityResult = layoutLoader.execute(
            ImageRequest.Builder(context)
                .data(entityDataUri)
                .size(24, 24)
                .build(),
        )
        assertTrue(entityResult is ErrorResult)
        assertTrue((entityResult as ErrorResult).throwable is IOException)
        assertEquals(0, hostSvgDecodeCalls)

        val cleanSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><rect width="24" height="24"/></svg>"""
        val cleanDataUri = "data:image/svg+xml;base64," +
            Base64.encodeToString(cleanSvg.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val cleanResult = layoutLoader.execute(
            ImageRequest.Builder(context)
                .data(cleanDataUri)
                .size(24, 24)
                .build(),
        )
        assertTrue(cleanResult is SuccessResult)
        assertEquals(1, hostSvgDecodeCalls)
    }

    @Test
    fun rejectsConcatenatedGzipDoctypeEntitySvgsAndAllowsValidGzipSvgs() = runTest {
        val options = Options(context = context, size = Size(64, 64))
        val imageLoader = ImageLoader(context)
        val realSvgFactory = SvgDecoder.Factory()
        var delegateCalls = 0
        val factory = SafeSvgDecoderFactory(
            delegate = Decoder.Factory { result, opts, loader ->
                val realDecoder = realSvgFactory.create(result, opts, loader) ?: return@Factory null
                Decoder {
                    delegateCalls++
                    realDecoder.decode()
                }
            },
        )

        val entitySvg =
            """<!DOCTYPE svg [<!ENTITY a "aaaaaaaaaa"><!ENTITY b "&a;&a;&a;&a;">]><svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><text>&b;</text></svg>"""
        val cleanSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><rect width="24" height="24" fill="#000000"/></svg>"""

        // 1. Preflight path: member 1 ends cleanly (including near GZIPInputStream's 512-byte buffer
        //    boundary via FNAME header) and member 2 carries DOCTYPE/ENTITY. Also verify non-SVG MIME sniffing.
        val commentMember = gzipBytes("<!-- safe -->".toByteArray(Charsets.UTF_8))
        val fnamePaddedMember = ByteArrayOutputStream().apply {
            val base = gzipBytes(" ".toByteArray(Charsets.UTF_8))
            write(base, 0, 3)
            write(base[3].toInt() or 0x08) // FNAME flag
            write(base, 4, 6)
            write(ByteArray(480) { 'a'.code.toByte() })
            write(0)
            write(base, 10, base.size - 10)
        }.toByteArray()
        val entityMember = gzipBytes(entitySvg.toByteArray(Charsets.UTF_8))
        for (payload in listOf(commentMember + entityMember, fnamePaddedMember + entityMember)) {
            val decoder = checkNotNull(
                factory.create(
                    result = sourceResult(payload, "image/svg+xml"),
                    options = options,
                    imageLoader = imageLoader,
                ),
            )
            try {
                decoder.decode()
                fail("Expected IOException for concatenated gzip entity SVG with mimeType=image/svg+xml")
            } catch (e: IOException) {
                assertEquals("SVG DOCTYPE and ENTITY declarations are not supported", e.message)
                assertEquals(0, delegateCalls)
            }

            assertTrue(BudgetedForegroundDecoder.isSvgSource("application/octet-stream", Buffer().write(payload)))
            var octetStreamDelegateCalls = 0
            val budgetedDecoder = BudgetedForegroundDecoder(
                result = sourceResult(payload, "application/octet-stream"),
                options = options,
                delegate = Decoder {
                    octetStreamDelegateCalls++
                    DecodeResult(Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
                },
                budget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L),
                leaseOwner = ForegroundImageLeaseOwner(),
            )
            try {
                budgetedDecoder.decode()
                fail("Expected IOException for concatenated gzip entity SVG with mimeType=application/octet-stream")
            } catch (e: IOException) {
                assertEquals("SVG DOCTYPE and ENTITY declarations are not supported", e.message)
                assertEquals(0, octetStreamDelegateCalls)
            }
        }

        // 2. Streaming guard path: member 1 exceeds the 256 KiB preflight scan cap so
        //    SvgPrologGuardSource must advance into member 2 and reject DOCTYPE/ENTITY.
        val overlongCommentMember = gzipBytes(("<!-- " + "a".repeat(270_000) + " -->").toByteArray(Charsets.UTF_8))
        val streamingConcatEntitySvg = overlongCommentMember + entityMember
        val streamingDecoder = checkNotNull(
            factory.create(
                result = sourceResult(streamingConcatEntitySvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        try {
            streamingDecoder.decode()
            fail("Expected IOException for streaming concatenated gzip entity SVG")
        } catch (e: IOException) {
            assertEquals("SVG DOCTYPE and ENTITY declarations are not supported", e.message)
        }
        val callsAfterStreamingReject = delegateCalls

        // 2b. Valid streaming concatenated two-member gzipped SVG (> 256 KiB member 1 + clean member 2) still decodes.
        val streamingConcatCleanSvg = overlongCommentMember + gzipBytes(cleanSvg.toByteArray(Charsets.UTF_8))
        val streamingCleanDecoder = checkNotNull(
            factory.create(
                result = sourceResult(streamingConcatCleanSvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        assertNotNull(streamingCleanDecoder.decode())
        assertEquals(callsAfterStreamingReject + 1, delegateCalls)

        // 3. UTF-8 BOM split across member 1 and member 2 before DOCTYPE/ENTITY.
        val splitBomConcatEntitySvg =
            gzipBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte())) +
                gzipBytes(byteArrayOf(0xBF.toByte()) + entitySvg.toByteArray(Charsets.UTF_8))
        assertEquals(
            BudgetedForegroundDecoder.SvgPrologVerdict.DISALLOWED,
            BudgetedForegroundDecoder.inspectSvgPrologPrefix("image/svg+xml", Buffer().write(splitBomConcatEntitySvg)),
        )

        // 4. Valid single-member and valid concatenated two-member gzipped SVGs still decode.
        val singleMemberCleanSvg = gzipBytes(cleanSvg.toByteArray(Charsets.UTF_8))
        val singleCleanDecoder = checkNotNull(
            factory.create(
                result = sourceResult(singleMemberCleanSvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        assertNotNull(singleCleanDecoder.decode())
        assertEquals(callsAfterStreamingReject + 2, delegateCalls)

        val twoMemberCleanSvg =
            gzipBytes("""<?xml version="1.0" encoding="utf-8"?>""".toByteArray(Charsets.UTF_8)) +
                gzipBytes(cleanSvg.toByteArray(Charsets.UTF_8))
        val twoMemberCleanDecoder = checkNotNull(
            factory.create(
                result = sourceResult(twoMemberCleanSvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        assertNotNull(twoMemberCleanDecoder.decode())
        assertEquals(callsAfterStreamingReject + 3, delegateCalls)

        // 5. Truncated gzip whose final back-reference match fills the 4096-byte inflate buffer and
        //    exhausts input (needsInput() == true) while DOCTYPE/ENTITY remains buffered in zlib.
        val truncatedMarker = """<!DOCTYPE svg [<!ENTITY a "x">]><svg xmlns="http://www.w3.org/2000/svg"/>"""
        val truncatedPrefix = "<!-- " + " ".repeat(10) + truncatedMarker
        val truncatedPlain =
            truncatedPrefix + "x".repeat(4086 - truncatedPrefix.length) + " -->" + " ".repeat(10) + truncatedMarker
        val fullGzip = gzipBytes(truncatedPlain.toByteArray(Charsets.UTF_8))
        val truncatedGzip = (8..12).firstNotNullOf { cut ->
            val candidate = fullGzip.copyOf(fullGzip.size - cut)
            val probe = Inflater(true)
            try {
                probe.setInput(candidate, 10, candidate.size - 10)
                val first = probe.inflate(ByteArray(4096))
                val drainedAfterNeedsInput = first == 4096 &&
                    probe.needsInput() &&
                    !probe.finished() &&
                    probe.inflate(ByteArray(4096)) > 0
                if (drainedAfterNeedsInput) candidate else null
            } finally {
                probe.end()
            }
        }
        assertEquals(
            BudgetedForegroundDecoder.SvgPrologVerdict.DISALLOWED,
            BudgetedForegroundDecoder.inspectSvgPrologPrefix("image/svg+xml", Buffer().write(truncatedGzip)),
        )
    }

    @Test
    fun rejectsGzipSvgExceedingInflatedSizeBound() = runTest {
        fun gzipBytesWithComment(bytes: ByteArray, commentBytes: Int): ByteArray = ByteArrayOutputStream().apply {
            val base = gzipBytes(bytes)
            write(base, 0, 3)
            write(base[3].toInt() or 0x10) // FCOMMENT flag
            write(base, 4, 6)
            write(ByteArray(commentBytes) { 'c'.code.toByte() })
            write(0)
            write(base, 10, base.size - 10)
        }.toByteArray()

        fun buildSvgWithExactSize(totalBytes: Int, prefixCommentBytes: Int = 0): ByteArray {
            val prologPrefix = if (prefixCommentBytes > 0) {
                "<!-- " + "p".repeat(prefixCommentBytes) + " -->"
            } else {
                ""
            }
            val openTag = """$prologPrefix<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><!-- """
            val closeTag = """ --><rect width="24" height="24"/></svg>"""
            val padLength = totalBytes - openTag.length - closeTag.length
            assertTrue("Expected non-negative pad length", padLength >= 0)
            val result = ByteArray(totalBytes)
            val openBytes = openTag.toByteArray(Charsets.UTF_8)
            val closeBytes = closeTag.toByteArray(Charsets.UTF_8)
            System.arraycopy(openBytes, 0, result, 0, openBytes.size)
            result.fill(' '.code.toByte(), openBytes.size, openBytes.size + padLength)
            System.arraycopy(closeBytes, 0, result, openBytes.size + padLength, closeBytes.size)
            return result
        }

        val options = Options(context = context, size = Size(64, 64))
        val imageLoader = ImageLoader(context)
        val maxInflated = BudgetedForegroundDecoder.SVG_GZIP_MAX_INFLATED_BYTES.toInt()
        val expectedMessage = BudgetedForegroundDecoder.SVG_GZIP_INFLATED_SIZE_EXCEEDED_MESSAGE

        fun drainingDelegateFactory(
            onReadError: ((IOException) -> DecodeResult?)? = null,
        ): Decoder.Factory = Decoder.Factory { result, _, _ ->
            Decoder {
                try {
                    val src = result.source.source()
                    val sink = Buffer()
                    while (src.read(sink, 8192L) != -1L) {
                        sink.clear()
                    }
                    DecodeResult(Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
                } catch (e: IOException) {
                    if (onReadError != null) {
                        onReadError(e)
                    } else {
                        throw e
                    }
                }
            }
        }

        // 1. Exact inflated limit succeeds on both SafeSvgDecoderFactory and BudgetedForegroundDecoderFactory.
        val atLimitGzip = gzipBytes(buildSvgWithExactSize(maxInflated))
        val safeFactory = SafeSvgDecoderFactory(delegate = drainingDelegateFactory())
        assertNotNull(
            checkNotNull(safeFactory.create(sourceResult(atLimitGzip, "image/svg+xml"), options, imageLoader))
                .decode(),
        )
        val budgetedFactory = BudgetedForegroundDecoderFactory(
            budget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L),
            leaseOwner = ForegroundImageLeaseOwner(),
            delegateFactory = drainingDelegateFactory(),
        )
        assertNotNull(
            checkNotNull(budgetedFactory.create(sourceResult(atLimitGzip, "image/svg+xml"), options, imageLoader))
                .decode(),
        )

        // 2. One byte over the inflated limit with a short CLEAN prolog is rejected on both factories.
        val oneOverLimitGzip = gzipBytes(buildSvgWithExactSize(maxInflated + 1))
        for (factory in listOf(safeFactory, budgetedFactory)) {
            val decoder = checkNotNull(
                factory.create(sourceResult(oneOverLimitGzip, "image/svg+xml"), options, imageLoader),
            )
            try {
                decoder.decode()
                fail("Expected IOException for gzip SVG 1 byte over inflated size bound")
            } catch (e: IOException) {
                assertEquals(expectedMessage, e.message)
            }
        }

        // 3. Mid-stream inflation bomb (> 8 KiB compressed before exceeding cap) is rejected while streaming,
        //    and rejection holds even if the delegate wraps or swallows the IOException.
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val rng = java.util.Random(42L)
        val midStreamPrefix = ByteArray(24_576) { alphabet[rng.nextInt(alphabet.length)].code.toByte() }
        val midStreamSvg = buildString {
            append("""<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><!-- """)
            append(String(midStreamPrefix, Charsets.UTF_8))
        }.toByteArray(Charsets.UTF_8) +
            ByteArray(maxInflated + 65_536) { 'x'.code.toByte() } +
            """ --><rect width="24" height="24"/></svg>""".toByteArray(Charsets.UTF_8)
        val midStreamBomb = gzipBytes(midStreamSvg)
        assertTrue("Expected compressed bomb larger than 8 KiB peek", midStreamBomb.size > 8192)

        var wrapCallbackRan = false
        val wrappingFactory = SafeSvgDecoderFactory(
            delegate = drainingDelegateFactory(
                onReadError = {
                    wrapCallbackRan = true
                    throw IllegalStateException("wrapped", it)
                },
            ),
        )
        try {
            checkNotNull(wrappingFactory.create(sourceResult(midStreamBomb, "image/svg+xml"), options, imageLoader))
                .decode()
            fail("Expected IOException when delegate wraps guard IOException")
        } catch (e: IOException) {
            assertEquals(expectedMessage, e.message)
            assertTrue("Expected delegate error callback to run during mid-stream decode", wrapCallbackRan)
        }

        var swallowCallbackRan = false
        val swallowingFactory = BudgetedForegroundDecoderFactory(
            budget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L),
            leaseOwner = ForegroundImageLeaseOwner(),
            delegateFactory = drainingDelegateFactory(
                onReadError = {
                    swallowCallbackRan = true
                    DecodeResult(Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
                },
            ),
        )
        try {
            checkNotNull(swallowingFactory.create(sourceResult(midStreamBomb, "image/svg+xml"), options, imageLoader))
                .decode()
            fail("Expected IOException when delegate swallows guard IOException")
        } catch (e: IOException) {
            assertEquals(expectedMessage, e.message)
            assertTrue("Expected delegate error callback to run during mid-stream decode", swallowCallbackRan)
        }

        // 4. Long-prolog (> 256 KiB) gzip SVG that transitions to CLEAN and then exceeds inflated bound is rejected.
        val longPrologBomb = gzipBytes(buildSvgWithExactSize(maxInflated + 1024, prefixCommentBytes = 270_000))
        try {
            checkNotNull(safeFactory.create(sourceResult(longPrologBomb, "image/svg+xml"), options, imageLoader))
                .decode()
            fail("Expected IOException for long-prolog gzip SVG inflation bomb")
        } catch (e: IOException) {
            assertEquals(expectedMessage, e.message)
        }

        // 5. Concatenated multi-member gzip SVG whose combined inflated bytes exceed the bound is rejected.
        val halfPlusMember = gzipBytes(
            ("""<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><!-- """ + "a".repeat(2_500_000))
                .toByteArray(Charsets.UTF_8),
        )
        val secondMember = gzipBytes(("b".repeat(2_500_000) + " --></svg>").toByteArray(Charsets.UTF_8))
        val concatBomb = halfPlusMember + secondMember
        try {
            checkNotNull(budgetedFactory.create(sourceResult(concatBomb, "image/svg+xml"), options, imageLoader))
                .decode()
            fail("Expected IOException for concatenated gzip SVG inflation bomb")
        } catch (e: IOException) {
            assertEquals(expectedMessage, e.message)
        }

        // 6. Sniffed gzip SVG with application/octet-stream MIME type is also bounded.
        try {
            checkNotNull(
                budgetedFactory.create(sourceResult(oneOverLimitGzip, "application/octet-stream"), options, imageLoader),
            ).decode()
            fail("Expected IOException for sniffed application/octet-stream gzip SVG inflation bomb")
        } catch (e: IOException) {
            assertEquals(expectedMessage, e.message)
        }

        // 7. Re-wrapping an already guarded source reuses the existing guard without double-wrapping.
        val firstWrap = BudgetedForegroundDecoder.wrapWithStreamingSvgPrologGuard(
            sourceResult(atLimitGzip, "image/svg+xml"),
        )
        assertNotNull(firstWrap.guard)
        val secondWrap = BudgetedForegroundDecoder.wrapWithStreamingSvgPrologGuard(firstWrap.fetchResult)
        assertSame(firstWrap.fetchResult, secondWrap.fetchResult)
        assertSame(firstWrap.guard, secondWrap.guard)
        firstWrap.fetchResult.source.close()

        // 8. Exact inflated limit decodes through the real AndroidSVG decoder.
        val realSafeFactory = SafeSvgDecoderFactory()
        val realBudgetedFactory = BudgetedForegroundDecoderFactory(
            budget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L),
            leaseOwner = ForegroundImageLeaseOwner(),
            delegateFactory = SvgDecoder.Factory(),
        )
        assertNotNull(
            checkNotNull(realSafeFactory.create(sourceResult(atLimitGzip, "image/svg+xml"), options, imageLoader))
                .decode(),
        )
        assertNotNull(
            checkNotNull(realBudgetedFactory.create(sourceResult(atLimitGzip, "image/svg+xml"), options, imageLoader))
                .decode(),
        )

        // 9. Valid two-member gzip SVG whose second member carries a >256 KiB FCOMMENT header decodes
        //    through the real AndroidSVG decoder, while an oversized payload in that member is still rejected.
        val openMember = gzipBytes(
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24">""".toByteArray(Charsets.UTF_8),
        )
        val largeCommentCloseMember = gzipBytesWithComment(
            """<rect width="24" height="24"/></svg>""".toByteArray(Charsets.UTF_8),
            commentBytes = 270_000,
        )
        val twoMemberLargeCommentSvg = openMember + largeCommentCloseMember
        assertNotNull(
            checkNotNull(
                realSafeFactory.create(sourceResult(twoMemberLargeCommentSvg, "image/svg+xml"), options, imageLoader),
            ).decode(),
        )
        assertNotNull(
            checkNotNull(
                realBudgetedFactory.create(
                    sourceResult(twoMemberLargeCommentSvg, "image/svg+xml"),
                    options,
                    imageLoader,
                ),
            ).decode(),
        )

        val largeCommentBombMember = gzipBytesWithComment(
            ("<!-- " + "a".repeat(maxInflated) + " --><rect width=\"24\" height=\"24\"/></svg>")
                .toByteArray(Charsets.UTF_8),
            commentBytes = 270_000,
        )
        val twoMemberLargeCommentBomb = openMember + largeCommentBombMember
        try {
            checkNotNull(
                realSafeFactory.create(sourceResult(twoMemberLargeCommentBomb, "image/svg+xml"), options, imageLoader),
            ).decode()
            fail("Expected IOException for two-member gzip SVG exceeding inflated limit after >256 KiB comment header")
        } catch (e: IOException) {
            assertEquals(expectedMessage, e.message)
        }

        // 10. Trailing bytes after a complete clean SVG member that look like a malformed gzip header
        //     stop at end-of-stream without forwarding uncounted trailing bytes, matching GZIPInputStream.
        val completeCleanGzip = gzipBytes(
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><rect width="24" height="24"/></svg>"""
                .toByteArray(Charsets.UTF_8),
        )
        val malformedTrailingHeader = byteArrayOf(
            0x1F,
            0x8B.toByte(),
            0x00,
            0xE0.toByte(),
            0,
            0,
            0,
            0,
            0,
            0,
        )
        val trailingStream = completeCleanGzip + malformedTrailingHeader + ByteArray(64) { 'z'.code.toByte() }
        assertNotNull(
            checkNotNull(
                realSafeFactory.create(
                    sourceResult(trailingStream, "image/svg+xml"),
                    options,
                    imageLoader,
                ),
            ).decode(),
        )
        val guardedTrailing = BudgetedForegroundDecoder.wrapWithStreamingSvgPrologGuard(
            sourceResult(trailingStream, "image/svg+xml"),
        )
        val forwardedBytes = guardedTrailing.fetchResult.source.source().use { it.readByteArray() }
        assertEquals(completeCleanGzip.size, forwardedBytes.size)

        // 11. A post-prolog second member with reserved FLG bits (which GZIPInputStream accepts) is
        //     still parsed and counted: small payloads decode and oversized payloads fail with IOException.
        val reservedFlgCloseMember = gzipBytes(
            """<rect width="24" height="24"/></svg>""".toByteArray(Charsets.UTF_8),
        ).apply {
            this[3] = (this[3].toInt() or 0x20).toByte()
        }
        assertNotNull(
            checkNotNull(
                realSafeFactory.create(
                    sourceResult(openMember + reservedFlgCloseMember, "image/svg+xml"),
                    options,
                    imageLoader,
                ),
            ).decode(),
        )
        val reservedFlgBombMember = gzipBytes(
            ("<!-- " + "a".repeat(maxInflated) + " --><rect width=\"24\" height=\"24\"/></svg>")
                .toByteArray(Charsets.UTF_8),
        ).apply {
            this[3] = (this[3].toInt() or 0x20).toByte()
        }
        try {
            checkNotNull(
                realSafeFactory.create(
                    sourceResult(openMember + reservedFlgBombMember, "image/svg+xml"),
                    options,
                    imageLoader,
                ),
            ).decode()
            fail("Expected IOException for post-prolog gzip member with reserved FLG bits exceeding inflated limit")
        } catch (e: IOException) {
            assertEquals(expectedMessage, e.message)
        }
    }

    @Test
    fun rejectsEmbeddedImageElementsInForegroundBudgetedDecoderAndAllowsVectorSvg() = runTest {
        val options = Options(context = context, size = Size(64, 64))
        val imageLoader = ImageLoader(context)
        val realSvgFactory = SvgDecoder.Factory()
        val tinyPngBase64 = Base64.encodeToString(encodePng(width = 4, height = 4), Base64.NO_WRAP)

        val embeddedImageSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><image width="24" height="24" href="data:image/png;base64,$tinyPngBase64"/></svg>"""
        val namespacedImageSvg =
            """<svg:svg xmlns:svg="http://www.w3.org/2000/svg" width="24" height="24"><svg:image width="24" height="24" href="data:image/png;base64,$tinyPngBase64"/></svg:svg>"""
        val streamingEmbeddedImageSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><!-- ${"a".repeat(270_000)} --><image width="24" height="24" href="data:image/png;base64,$tinyPngBase64"/></svg>"""

        for (payload in listOf(embeddedImageSvg, namespacedImageSvg)) {
            val budget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L)
            val owner = ForegroundImageLeaseOwner()
            var delegateCalls = 0
            val factory = BudgetedForegroundDecoderFactory(
                budget = budget,
                leaseOwner = owner,
                delegateFactory = Decoder.Factory { result, opts, loader ->
                    val real = realSvgFactory.create(result, opts, loader) ?: return@Factory null
                    Decoder {
                        delegateCalls++
                        real.decode()
                    }
                },
            )
            val decoder = checkNotNull(
                factory.create(
                    result = sourceResult(payload.toByteArray(Charsets.UTF_8), "image/svg+xml"),
                    options = options,
                    imageLoader = imageLoader,
                ),
            )
            try {
                decoder.decode()
                fail("Expected IOException for foreground SVG with embedded image element")
            } catch (e: IOException) {
                assertEquals(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE, e.message)
                assertEquals(0, delegateCalls)
                assertFalse(owner.hasLease())
                assertEquals(budget.maximumBytes, budget.availableBytes())
            }
        }

        val streamingBudget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L)
        val streamingOwner = ForegroundImageLeaseOwner()
        var streamingBytesDelivered = ""
        var streamingDelegateCompleted = false
        val streamingFactory = BudgetedForegroundDecoderFactory(
            budget = streamingBudget,
            leaseOwner = streamingOwner,
            delegateFactory = Decoder.Factory { result, _, _ ->
                Decoder {
                    val out = Buffer()
                    try {
                        val src = result.source.source()
                        while (src.read(out, 8192L) != -1L) {
                            // Drain until the streaming guard rejects mid-stream.
                        }
                        streamingDelegateCompleted = true
                        DecodeResult(Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
                    } finally {
                        streamingBytesDelivered = out.readUtf8()
                    }
                }
            },
        )
        val streamingDecoder = checkNotNull(
            streamingFactory.create(
                result = sourceResult(streamingEmbeddedImageSvg.toByteArray(Charsets.UTF_8), "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        try {
            streamingDecoder.decode()
            fail("Expected IOException for streaming foreground SVG with embedded image element")
        } catch (e: IOException) {
            assertEquals(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE, e.message)
            assertFalse(streamingDelegateCompleted)
            assertFalse(streamingBytesDelivered.contains("<image"))
            assertFalse(streamingOwner.hasLease())
            assertEquals(streamingBudget.maximumBytes, streamingBudget.availableBytes())
        }

        val safeVectorSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><!-- <image href="data:image/png;base64,$tinyPngBase64"/> --><style><![CDATA[/* <image/> */]]></style><metadata><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#" xmlns:xmp="http://ns.adobe.com/xap/1.0/"><xmp:image>thumb</xmp:image><image xmlns="http://example.com/custom">meta</image></rdf:RDF><imageInfo/></metadata><rect title="a > b" width="24" height="24" fill="#000000"/></svg>"""
        val cleanBudget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L)
        val cleanOwner = ForegroundImageLeaseOwner()
        val cleanFactory = BudgetedForegroundDecoderFactory(
            budget = cleanBudget,
            leaseOwner = cleanOwner,
            delegateFactory = realSvgFactory,
        )
        val cleanDecoder = checkNotNull(
            cleanFactory.create(
                result = sourceResult(safeVectorSvg.toByteArray(Charsets.UTF_8), "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        assertNotNull(cleanDecoder.decode())
        assertTrue(cleanOwner.hasLease())
        cleanOwner.dispose()
    }

    @Test
    fun rejectsEmbeddedImageElementsInSafeSvgDecoderFactoryAndBackgroundLayoutImageLoader() = runTest {
        val options = Options(context = context, size = Size(64, 64))
        val imageLoader = ImageLoader(context)
        val realSvgFactory = SvgDecoder.Factory()
        var delegateCalls = 0
        val factory = SafeSvgDecoderFactory(
            delegate = Decoder.Factory { result, opts, loader ->
                val real = realSvgFactory.create(result, opts, loader) ?: return@Factory null
                Decoder {
                    delegateCalls++
                    real.decode()
                }
            },
        )

        fun gzipBytes(bytes: ByteArray): ByteArray = ByteArrayOutputStream().use { out ->
            GZIPOutputStream(out).use { gzip -> gzip.write(bytes) }
            out.toByteArray()
        }

        val tinyPngBase64 = Base64.encodeToString(encodePng(width = 4, height = 4), Base64.NO_WRAP)
        val embeddedImageSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><image width="24" height="24" href="data:image/png;base64,$tinyPngBase64"/></svg>"""
        val utf16LeBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + embeddedImageSvg.toByteArray(Charsets.UTF_16LE)
        val utf16BeBom = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + embeddedImageSvg.toByteArray(Charsets.UTF_16BE)
        val gzippedImageSvg = gzipBytes(embeddedImageSvg.toByteArray(Charsets.UTF_8))
        val overlongGzipImageSvg =
            gzipBytes(("""<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><!-- """ + "a".repeat(270_000) + " -->").toByteArray(Charsets.UTF_8)) +
                gzipBytes("""<image width="24" height="24" href="data:image/png;base64,$tinyPngBase64"/></svg>""".toByteArray(Charsets.UTF_8))

        for (payload in listOf(
            embeddedImageSvg.toByteArray(Charsets.UTF_8),
            utf16LeBom,
            utf16BeBom,
            gzippedImageSvg,
        )) {
            val decoder = checkNotNull(
                factory.create(
                    result = sourceResult(payload, "image/svg+xml"),
                    options = options,
                    imageLoader = imageLoader,
                ),
            )
            try {
                decoder.decode()
                fail("Expected IOException for SafeSvgDecoderFactory embedded image SVG")
            } catch (e: IOException) {
                assertEquals(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE, e.message)
                assertEquals(0, delegateCalls)
            }
        }

        var streamingGzipDelegateCompleted = false
        val streamingGzipFactory = SafeSvgDecoderFactory(
            delegate = Decoder.Factory { result, _, _ ->
                Decoder {
                    val out = Buffer()
                    val src = result.source.source()
                    while (src.read(out, 8192L) != -1L) {
                        // Drain until the streaming guard rejects member 2 mid-stream.
                    }
                    streamingGzipDelegateCompleted = true
                    DecodeResult(Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
                }
            },
        )
        val streamingGzipDecoder = checkNotNull(
            streamingGzipFactory.create(
                result = sourceResult(overlongGzipImageSvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        try {
            streamingGzipDecoder.decode()
            fail("Expected IOException for streaming concatenated gzip SVG with embedded image")
        } catch (e: IOException) {
            assertEquals(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE, e.message)
            assertFalse(streamingGzipDelegateCompleted)
        }

        var hostSvgDecodeCalls = 0
        val hostLoader = ImageLoader.Builder(context)
            .components {
                add(
                    Decoder.Factory { result, opts, loader ->
                        val real = realSvgFactory.create(result, opts, loader) ?: return@Factory null
                        Decoder {
                            hostSvgDecodeCalls++
                            real.decode()
                        }
                    },
                )
            }
            .build()
        val layoutLoader = ImageLoaderStrategy(hostLoader).getImageLoader(context).forLayoutImages(context)

        val embeddedDataUri = "data:image/svg+xml;base64," +
            Base64.encodeToString(embeddedImageSvg.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val embeddedResult = layoutLoader.execute(
            ImageRequest.Builder(context)
                .data(embeddedDataUri)
                .size(24, 24)
                .build(),
        )
        assertTrue(embeddedResult is ErrorResult)
        val error = (embeddedResult as ErrorResult).throwable
        assertTrue(error is IOException)
        assertEquals(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE, error.message)
        assertEquals(0, hostSvgDecodeCalls)

        val cleanVectorSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><rect width="24" height="24" fill="#000000"/></svg>"""
        val cleanDataUri = "data:image/svg+xml;base64," +
            Base64.encodeToString(cleanVectorSvg.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val cleanResult = layoutLoader.execute(
            ImageRequest.Builder(context)
                .data(cleanDataUri)
                .size(24, 24)
                .build(),
        )
        assertTrue(cleanResult is SuccessResult)
        assertEquals(1, hostSvgDecodeCalls)
    }

    @Test
    fun enforcesCharsetMatchingXmlnsReferencesNamespaceStateAllowanceXmlPrefixAndLaterGzipHeaders() = runTest {
        val options = Options(context = context, size = Size(64, 64))
        val imageLoader = ImageLoader(context)
        val realSvgFactory = SvgDecoder.Factory()
        val tinyPngBase64 = Base64.encodeToString(encodePng(width = 4, height = 4), Base64.NO_WRAP)

        fun gzipBytes(bytes: ByteArray): ByteArray = ByteArrayOutputStream().use { out ->
            GZIPOutputStream(out).use { gzip -> gzip.write(bytes) }
            out.toByteArray()
        }

        fun gzipBytesWithComment(bytes: ByteArray, commentLength: Int): ByteArray {
            val base = gzipBytes(bytes)
            return ByteArrayOutputStream().apply {
                write(base, 0, 3)
                write(0x10) // FCOMMENT
                write(base, 4, 6)
                write(ByteArray(commentLength) { 'c'.code.toByte() })
                write(0)
                write(base, 10, base.size - 10)
            }.toByteArray()
        }

        // 1. Conflicting UTF-16BE MIME hint on whitespace-prefixed UTF-8 SVG (plain and gzipped)
        //    must still be rejected before delegation in both factories.
        val whitespacePrefixedImageSvg =
            "\n<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"24\" height=\"24\">" +
                "<image width=\"24\" height=\"24\" href=\"data:image/png;base64,$tinyPngBase64\"/></svg>"
        val conflictingMime = "image/svg+xml; charset=utf-16be"
        for (payload in listOf(
            whitespacePrefixedImageSvg.toByteArray(Charsets.UTF_8),
            gzipBytes(whitespacePrefixedImageSvg.toByteArray(Charsets.UTF_8)),
        )) {
            val budget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L)
            val owner = ForegroundImageLeaseOwner()
            var fgDelegateCalls = 0
            val fgFactory = BudgetedForegroundDecoderFactory(
                budget = budget,
                leaseOwner = owner,
                delegateFactory = Decoder.Factory { result, opts, loader ->
                    val real = realSvgFactory.create(result, opts, loader)
                    Decoder {
                        fgDelegateCalls++
                        real?.decode()
                            ?: DecodeResult(
                                Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).asImage(),
                                isSampled = false,
                            )
                    }
                },
            )
            val fgDecoder = checkNotNull(
                fgFactory.create(
                    result = sourceResult(payload, conflictingMime),
                    options = options,
                    imageLoader = imageLoader,
                ),
            )
            try {
                fgDecoder.decode()
                fail("Expected IOException for conflicting UTF-16BE MIME hint in BudgetedForegroundDecoderFactory")
            } catch (e: IOException) {
                assertEquals(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE, e.message)
                assertEquals(0, fgDelegateCalls)
                assertFalse(owner.hasLease())
                assertEquals(budget.maximumBytes, budget.availableBytes())
            }

            var safeDelegateCalls = 0
            val safeFactory = SafeSvgDecoderFactory(
                delegate = Decoder.Factory { result, opts, loader ->
                    val real = realSvgFactory.create(result, opts, loader)
                    Decoder {
                        safeDelegateCalls++
                        real?.decode()
                            ?: DecodeResult(
                                Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).asImage(),
                                isSampled = false,
                            )
                    }
                },
            )
            val safeDecoder = checkNotNull(
                safeFactory.create(
                    result = sourceResult(payload, conflictingMime),
                    options = options,
                    imageLoader = imageLoader,
                ),
            )
            try {
                safeDecoder.decode()
                fail("Expected IOException for conflicting UTF-16BE MIME hint in SafeSvgDecoderFactory")
            } catch (e: IOException) {
                assertEquals(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE, e.message)
                assertEquals(0, safeDelegateCalls)
            }
        }

        // Unsafe XML declaration encodings (e.g. UTF-7, stateful ISO-2022-JP with an ASCII-reset escape
        // inside the SVG namespace) must fail closed before delegation in both factories.
        val utf7DeclaredImageSvg =
            """<?xml version="1.0" encoding="UTF-7"?><svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><image width="24" height="24" href="data:image/png;base64,$tinyPngBase64"/></svg>"""
        val iso2022EscapeNsImageSvg =
            "<?xml version=\"1.0\" encoding=\"ISO-2022-JP\"?>" +
                "<svg xmlns=\"http://www.w3.org/2000/\u001B(Bsvg\" width=\"24\" height=\"24\">" +
                "<image width=\"24\" height=\"24\" href=\"data:image/png;base64,$tinyPngBase64\"/></svg>"
        for (unsafeEncodingSvg in listOf(
            utf7DeclaredImageSvg.toByteArray(Charsets.UTF_8),
            iso2022EscapeNsImageSvg.toByteArray(Charsets.ISO_8859_1),
        )) {
            var safeEncodingDelegateCalls = 0
            val safeEncodingFactory = SafeSvgDecoderFactory(
                delegate = Decoder.Factory { result, opts, loader ->
                    val real = realSvgFactory.create(result, opts, loader) ?: return@Factory null
                    Decoder {
                        safeEncodingDelegateCalls++
                        real.decode()
                    }
                },
            )
            val safeEncodingDecoder = checkNotNull(
                safeEncodingFactory.create(
                    result = sourceResult(unsafeEncodingSvg, "image/svg+xml"),
                    options = options,
                    imageLoader = imageLoader,
                ),
            )
            try {
                safeEncodingDecoder.decode()
                fail("Expected IOException for unsafe XML declaration encoding in SafeSvgDecoderFactory")
            } catch (e: IOException) {
                assertEquals(BudgetedForegroundDecoder.SVG_DOCTYPE_ERROR_MESSAGE, e.message)
                assertEquals(0, safeEncodingDelegateCalls)
            }

            var fgEncodingDelegateCalls = 0
            val fgEncodingFactory = BudgetedForegroundDecoderFactory(
                budget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L),
                leaseOwner = ForegroundImageLeaseOwner(),
                delegateFactory = Decoder.Factory { result, opts, loader ->
                    val real = realSvgFactory.create(result, opts, loader) ?: return@Factory null
                    Decoder {
                        fgEncodingDelegateCalls++
                        real.decode()
                    }
                },
            )
            val fgEncodingDecoder = checkNotNull(
                fgEncodingFactory.create(
                    result = sourceResult(unsafeEncodingSvg, "image/svg+xml"),
                    options = options,
                    imageLoader = imageLoader,
                ),
            )
            try {
                fgEncodingDecoder.decode()
                fail("Expected IOException for unsafe XML declaration encoding in BudgetedForegroundDecoderFactory")
            } catch (e: IOException) {
                assertEquals(BudgetedForegroundDecoder.SVG_DOCTYPE_ERROR_MESSAGE, e.message)
                assertEquals(0, fgEncodingDelegateCalls)
            }
        }

        // Stateless ASCII-compatible legacy and multi-byte XML declarations must still decode clean
        // vector SVGs in both factories, while embedded <image> elements inside them remain rejected.
        for ((encoding, sampleText) in listOf(
            "Shift_JIS" to "日",
            "EUC-JP" to "日",
            "EUC-KR" to "日",
            "GBK" to "日",
            "GB18030" to "日",
            "Big5" to "日",
            "KOI8-R" to "А",
        )) {
            val cleanStatelessSvg =
                """<?xml version="1.0" encoding="$encoding"?><svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><title>$sampleText</title><rect width="24" height="24" fill="#000000"/></svg>"""
                    .toByteArray(Charset.forName(encoding))

            var safeCleanDelegateCalls = 0
            val safeCleanFactory = SafeSvgDecoderFactory(
                delegate = Decoder.Factory { result, opts, loader ->
                    val real = realSvgFactory.create(result, opts, loader) ?: return@Factory null
                    Decoder {
                        safeCleanDelegateCalls++
                        real.decode()
                    }
                },
            )
            val safeCleanDecoder = checkNotNull(
                safeCleanFactory.create(
                    result = sourceResult(cleanStatelessSvg, "image/svg+xml"),
                    options = options,
                    imageLoader = imageLoader,
                ),
            )
            assertNotNull(safeCleanDecoder.decode())
            assertEquals(1, safeCleanDelegateCalls)

            var fgCleanDelegateCalls = 0
            val fgCleanFactory = BudgetedForegroundDecoderFactory(
                budget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L),
                leaseOwner = ForegroundImageLeaseOwner(),
                delegateFactory = Decoder.Factory { result, opts, loader ->
                    val real = realSvgFactory.create(result, opts, loader) ?: return@Factory null
                    Decoder {
                        fgCleanDelegateCalls++
                        real.decode()
                    }
                },
            )
            val fgCleanDecoder = checkNotNull(
                fgCleanFactory.create(
                    result = sourceResult(cleanStatelessSvg, "image/svg+xml"),
                    options = options,
                    imageLoader = imageLoader,
                ),
            )
            assertNotNull(fgCleanDecoder.decode())
            assertEquals(1, fgCleanDelegateCalls)
        }

        val shiftJisImageSvg =
            """<?xml version="1.0" encoding="Shift_JIS"?><svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><image width="24" height="24" href="data:image/png;base64,$tinyPngBase64"/></svg>"""
                .toByteArray(Charsets.UTF_8)
        var shiftJisImageDelegateCalls = 0
        val shiftJisImageFactory = SafeSvgDecoderFactory(
            delegate = Decoder.Factory { result, opts, loader ->
                val real = realSvgFactory.create(result, opts, loader) ?: return@Factory null
                Decoder {
                    shiftJisImageDelegateCalls++
                    real.decode()
                }
            },
        )
        val shiftJisImageDecoder = checkNotNull(
            shiftJisImageFactory.create(
                result = sourceResult(shiftJisImageSvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        try {
            shiftJisImageDecoder.decode()
            fail("Expected IOException for embedded image in Shift_JIS SVG")
        } catch (e: IOException) {
            assertEquals(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE, e.message)
            assertEquals(0, shiftJisImageDelegateCalls)
        }

        // Shift_JIS character ending in trail byte 0x5D (ゾ = 0x83 0x5D) followed by "]>" inside CDATA
        // must not terminate CDATA early in the guard and hide a subsequent SVG <image>, for plain,
        // gzipped, and split-chunk streaming inputs.
        val shiftJisCharset = Charset.forName("Shift_JIS")
        val shiftJisCdataBypassSvg = (
            """<?xml version="1.0" encoding="Shift_JIS"?>""" +
                """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24">""" +
                """<desc><![CDATA[ゾ]><g xmlns="http://example.com/foreign">]]></desc>""" +
                """<image width="24" height="24" href="data:image/png;base64,$tinyPngBase64"/>""" +
                """</svg>"""
            ).toByteArray(shiftJisCharset)
        for (payload in listOf(shiftJisCdataBypassSvg, gzipBytes(shiftJisCdataBypassSvg))) {
            var cdataDelegateCalls = 0
            val cdataFactory = SafeSvgDecoderFactory(
                delegate = Decoder.Factory { result, opts, loader ->
                    val real = realSvgFactory.create(result, opts, loader) ?: return@Factory null
                    Decoder {
                        cdataDelegateCalls++
                        real.decode()
                    }
                },
            )
            val cdataDecoder = checkNotNull(
                cdataFactory.create(
                    result = sourceResult(payload, "image/svg+xml"),
                    options = options,
                    imageLoader = imageLoader,
                ),
            )
            try {
                cdataDecoder.decode()
                fail("Expected IOException for Shift_JIS 0x5D CDATA bypass with embedded image")
            } catch (e: IOException) {
                assertEquals(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE, e.message)
                assertEquals(0, cdataDelegateCalls)
            }
        }
        val streamingShiftJisGuarded = BudgetedForegroundDecoder.wrapWithStreamingSvgPrologGuard(
            result = sourceResult(shiftJisCdataBypassSvg, "image/svg+xml"),
        )
        val streamingShiftJisGuard = checkNotNull(streamingShiftJisGuarded.guard)
        streamingShiftJisGuard.arm()
        try {
            val streamSource = streamingShiftJisGuarded.fetchResult.source.source()
            val sink = Buffer()
            while (streamSource.read(sink, 1L) != -1L) {
                sink.clear()
            }
            fail("Expected IOException for 1-byte streaming Shift_JIS 0x5D CDATA bypass")
        } catch (e: IOException) {
            assertEquals(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE, e.message)
            assertTrue(streamingShiftJisGuard.rejected)
        }
        val shiftJisCdataCleanSvg = (
            """<?xml version="1.0" encoding="Shift_JIS"?>""" +
                """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24">""" +
                """<desc><![CDATA[ゾ]>vector]]></desc>""" +
                """<rect width="24" height="24" fill="#000000"/></svg>"""
            ).toByteArray(shiftJisCharset)
        val shiftJisCleanCdataDecoder = checkNotNull(
            SafeSvgDecoderFactory(delegate = realSvgFactory).create(
                result = sourceResult(shiftJisCdataCleanSvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        assertNotNull(shiftJisCleanCdataDecoder.decode())

        // UTF-8 BOM overrides declared XML encoding in Android's KXmlParser: clean vector SVGs declaring
        // ISO-8859-1, US-ASCII, or windows-1252 decode cleanly, while embedded images are still rejected.
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        for (declaredEncoding in listOf("ISO-8859-1", "US-ASCII", "windows-1252")) {
            val bomCleanSvg = utf8Bom + (
                """<?xml version="1.0" encoding="$declaredEncoding"?>""" +
                    """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24">""" +
                    """<rect width="24" height="24" fill="#000000"/></svg>"""
                ).toByteArray(Charsets.UTF_8)
            for (payload in listOf(bomCleanSvg, gzipBytes(bomCleanSvg))) {
                val bomCleanDecoder = checkNotNull(
                    SafeSvgDecoderFactory(delegate = realSvgFactory).create(
                        result = sourceResult(payload, "image/svg+xml"),
                        options = options,
                        imageLoader = imageLoader,
                    ),
                )
                assertNotNull(bomCleanDecoder.decode())
            }
        }
        val bomEmbeddedImageSvg = utf8Bom + (
            """<?xml version="1.0" encoding="ISO-8859-1"?>""" +
                """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24">""" +
                """<image width="24" height="24" href="data:image/png;base64,$tinyPngBase64"/></svg>"""
            ).toByteArray(Charsets.UTF_8)
        for (payload in listOf(bomEmbeddedImageSvg, gzipBytes(bomEmbeddedImageSvg))) {
            var bomDelegateCalls = 0
            val bomRejectFactory = SafeSvgDecoderFactory(
                delegate = Decoder.Factory { result, opts, loader ->
                    val real = realSvgFactory.create(result, opts, loader) ?: return@Factory null
                    Decoder {
                        bomDelegateCalls++
                        real.decode()
                    }
                },
            )
            val bomRejectDecoder = checkNotNull(
                bomRejectFactory.create(
                    result = sourceResult(payload, "image/svg+xml"),
                    options = options,
                    imageLoader = imageLoader,
                ),
            )
            try {
                bomRejectDecoder.decode()
                fail("Expected IOException for UTF-8 BOM SVG with embedded image")
            } catch (e: IOException) {
                assertEquals(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE, e.message)
                assertEquals(0, bomDelegateCalls)
            }
        }

        // 2. Character references in default and prefixed xmlns declarations must resolve to SVG namespace.
        val encodedDefaultNsSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><g xmlns="http://www.w3.org/2000/sv&#103;"><image width="24" height="24" href="data:image/png;base64,$tinyPngBase64"/></g></svg>"""
        val encodedPrefixedNsSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><x:image xmlns:x="http://www.w3.org/2000/sv&#x67;" width="24" height="24" href="data:image/png;base64,$tinyPngBase64"/></svg>"""
        val unknownEntityNsSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><g xmlns="http://example.com/&unknown;"><image width="24" height="24" href="data:image/png;base64,$tinyPngBase64"/></g></svg>"""

        for ((payload, expectedMessage) in listOf(
            encodedDefaultNsSvg to BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE,
            encodedPrefixedNsSvg to BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE,
            unknownEntityNsSvg to BudgetedForegroundDecoder.SVG_INVALID_MARKUP_ERROR_MESSAGE,
        )) {
            var nsDelegateCalls = 0
            val nsFactory = SafeSvgDecoderFactory(
                delegate = Decoder.Factory { result, opts, loader ->
                    val real = realSvgFactory.create(result, opts, loader) ?: return@Factory null
                    Decoder {
                        nsDelegateCalls++
                        real.decode()
                    }
                },
            )
            val nsDecoder = checkNotNull(
                nsFactory.create(
                    result = sourceResult(payload.toByteArray(Charsets.UTF_8), "image/svg+xml"),
                    options = options,
                    imageLoader = imageLoader,
                ),
            )
            try {
                nsDecoder.decode()
                fail("Expected IOException for SVG with character/entity reference in xmlns")
            } catch (e: IOException) {
                assertEquals(expectedMessage, e.message)
                assertEquals(0, nsDelegateCalls)
            }
        }

        // 3. Aggregate retained-state allowance rejects deeply nested namespace declarations,
        //    while reclaiming allowance when sibling scopes close.
        val nestedNsSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><g xmlns:a="http://example.com/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"><g xmlns:b="http://example.com/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"><g xmlns:c="http://example.com/cccccccccccccccccccccccccccccccc"/></g></g></svg>"""
        assertEquals(
            BudgetedForegroundDecoder.SvgGuardVerdict.DISALLOWED_MARKUP,
            BudgetedForegroundDecoder.inspectSvgGuardPrefix(
                mimeType = "image/svg+xml",
                source = Buffer().writeUtf8(nestedNsSvg),
                maxRetainedNamespaceChars = 128,
            ),
        )
        val streamingNestedGuarded = BudgetedForegroundDecoder.wrapWithStreamingSvgPrologGuard(
            result = sourceResult(nestedNsSvg.toByteArray(Charsets.UTF_8), "image/svg+xml"),
            maxRetainedNamespaceChars = 128,
        )
        val streamingGuard = checkNotNull(streamingNestedGuarded.guard)
        streamingGuard.arm()
        try {
            streamingNestedGuarded.fetchResult.source.source().readUtf8()
            fail("Expected IOException when nested namespace bindings exceed retained-state allowance")
        } catch (e: IOException) {
            assertEquals(BudgetedForegroundDecoder.SVG_INVALID_MARKUP_ERROR_MESSAGE, e.message)
            assertTrue(streamingGuard.rejected)
        }

        val siblingNsSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><g xmlns:a="http://example.com/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"></g><g xmlns:b="http://example.com/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"></g><g xmlns:c="http://example.com/cccccccccccccccccccccccccccccccc"></g></svg>"""
        assertEquals(
            BudgetedForegroundDecoder.SvgGuardVerdict.CLEAN,
            BudgetedForegroundDecoder.inspectSvgGuardPrefix(
                mimeType = "image/svg+xml",
                source = Buffer().writeUtf8(siblingNsSvg),
                maxRetainedNamespaceChars = 128,
            ),
        )

        // 4. Reserved xml prefix binding allows valid metadata containing xml:image through real decoders.
        val xmlMetadataSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><metadata><xml:image>meta</xml:image></metadata><rect width="24" height="24" fill="#000000"/></svg>"""
        val xmlBudget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L)
        val xmlOwner = ForegroundImageLeaseOwner()
        val xmlFgDecoder = checkNotNull(
            BudgetedForegroundDecoderFactory(
                budget = xmlBudget,
                leaseOwner = xmlOwner,
                delegateFactory = realSvgFactory,
            ).create(
                result = sourceResult(xmlMetadataSvg.toByteArray(Charsets.UTF_8), "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        assertNotNull(xmlFgDecoder.decode())
        xmlOwner.dispose()

        val xmlSafeDecoder = checkNotNull(
            SafeSvgDecoderFactory(delegate = realSvgFactory).create(
                result = sourceResult(xmlMetadataSvg.toByteArray(Charsets.UTF_8), "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        assertNotNull(xmlSafeDecoder.decode())

        // 5. Two-member gzipped valid vector SVG whose second member has a >256 KiB FCOMMENT decodes cleanly,
        //    while an embedded <image> in that second member is still rejected.
        val member1 = gzipBytes("""<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24">""".toByteArray(Charsets.UTF_8))
        val cleanMember2LargeComment = gzipBytesWithComment(
            bytes = """<rect width="24" height="24" fill="#000000"/></svg>""".toByteArray(Charsets.UTF_8),
            commentLength = 300_000,
        )
        val twoMemberLargeCommentCleanSvg = member1 + cleanMember2LargeComment

        val gzipBudget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L)
        val gzipOwner = ForegroundImageLeaseOwner()
        val gzipFgDecoder = checkNotNull(
            BudgetedForegroundDecoderFactory(
                budget = gzipBudget,
                leaseOwner = gzipOwner,
                delegateFactory = realSvgFactory,
            ).create(
                result = sourceResult(twoMemberLargeCommentCleanSvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        assertNotNull(gzipFgDecoder.decode())
        gzipOwner.dispose()

        val gzipSafeDecoder = checkNotNull(
            SafeSvgDecoderFactory(delegate = realSvgFactory).create(
                result = sourceResult(twoMemberLargeCommentCleanSvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        assertNotNull(gzipSafeDecoder.decode())

        val imageMember2LargeComment = gzipBytesWithComment(
            bytes = """<image width="24" height="24" href="data:image/png;base64,$tinyPngBase64"/></svg>""".toByteArray(Charsets.UTF_8),
            commentLength = 300_000,
        )
        val twoMemberLargeCommentImageSvg = member1 + imageMember2LargeComment
        val gzipRejectDecoder = checkNotNull(
            SafeSvgDecoderFactory(delegate = realSvgFactory).create(
                result = sourceResult(twoMemberLargeCommentImageSvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        try {
            gzipRejectDecoder.decode()
            fail("Expected IOException for embedded image after oversized later gzip member comment")
        } catch (e: IOException) {
            assertEquals(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE, e.message)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun rejectsEmbeddedImagesAcrossParserWhitespacePrologSniffAndRasterPrefixedSvg() = runTest {
        val options = Options(context = context, size = Size(64, 64))
        val imageLoader = ImageLoader(context)
        val realSvgFactory = SvgDecoder.Factory()
        val tinyPngBase64 = Base64.encodeToString(encodePng(width = 4, height = 4), Base64.NO_WRAP)

        // 1. KXmlParser treats control chars <= 0x20 as tag whitespace and "/ >" as self-closing.
        val verticalTabImageSvg =
            "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"24\" height=\"24\">" +
                "<image\u000B width=\"24\" height=\"24\" href=\"data:image/png;base64,$tinyPngBase64\"/></svg>"
        val spacedSelfCloseNamespaceSvg =
            "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"24\" height=\"24\">" +
                "<g xmlns=\"urn:x\" / >" +
                "<image width=\"24\" height=\"24\" href=\"data:image/png;base64,$tinyPngBase64\"/></svg>"

        for (payload in listOf(verticalTabImageSvg, spacedSelfCloseNamespaceSvg)) {
            val budget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L)
            val owner = ForegroundImageLeaseOwner()
            var delegateCalls = 0
            val factory = BudgetedForegroundDecoderFactory(
                budget = budget,
                leaseOwner = owner,
                delegateFactory = Decoder.Factory { result, opts, loader ->
                    val real = realSvgFactory.create(result, opts, loader) ?: return@Factory null
                    Decoder {
                        delegateCalls++
                        real.decode()
                    }
                },
            )
            val decoder = checkNotNull(
                factory.create(
                    result = sourceResult(payload.toByteArray(Charsets.UTF_8), "image/svg+xml"),
                    options = options,
                    imageLoader = imageLoader,
                ),
            )
            try {
                decoder.decode()
                fail("Expected IOException for parser-whitespace or spaced self-close embedded image")
            } catch (e: IOException) {
                assertEquals(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE, e.message)
                assertEquals(0, delegateCalls)
                assertFalse(owner.hasLease())
            }
        }

        // 2. Prolog charset sniffing matches KXmlParser's exact offset-0 "<?xm" rule:
        //    uppercase "<?XML" is decoded as UTF-8, "<?xml-stylesheet ... encoding=ISO-2022-JP?>" and
        //    embedded encoding-without-'=' tricks are rejected.
        val uppercaseXmlShiftJisTrickBytes =
            "<?XML version=\"1.0\" encoding=\"Shift_JIS\"?>"
                .toByteArray(Charsets.ISO_8859_1) +
                "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"24\" height=\"24\"><desc><![CDATA["
                    .toByteArray(Charsets.ISO_8859_1) +
                byteArrayOf(0x83.toByte()) +
                "]]></desc><image width=\"24\" height=\"24\" href=\"data:image/png;base64,$tinyPngBase64\"/><desc><![CDATA[]]></desc></svg>"
                    .toByteArray(Charsets.ISO_8859_1)
        val uppercaseXmlDecoder = checkNotNull(
            SafeSvgDecoderFactory(delegate = realSvgFactory).create(
                result = sourceResult(uppercaseXmlShiftJisTrickBytes, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        try {
            uppercaseXmlDecoder.decode()
            fail("Expected IOException for uppercase <?XML Shift_JIS CDATA bypass")
        } catch (e: IOException) {
            assertEquals(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE, e.message)
        }

        val xmlStylesheetIso2022Svg =
            """<?xml-stylesheet href="a" encoding="ISO-2022-JP"?><svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><rect width="24" height="24" fill="#000000"/></svg>"""
        val spoofedEncodingAttrSvg =
            """<?xml version='encoding"ISO-2022-JP"' encoding="UTF-8"?><svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><rect width="24" height="24" fill="#000000"/></svg>"""
        for (unsafeDeclSvg in listOf(xmlStylesheetIso2022Svg, spoofedEncodingAttrSvg)) {
            val unsafeDeclDecoder = checkNotNull(
                SafeSvgDecoderFactory(delegate = realSvgFactory).create(
                    result = sourceResult(unsafeDeclSvg.toByteArray(Charsets.UTF_8), "image/svg+xml"),
                    options = options,
                    imageLoader = imageLoader,
                ),
            )
            try {
                unsafeDeclDecoder.decode()
                fail("Expected IOException for disallowed KXmlParser-sniffed encoding")
            } catch (e: IOException) {
                assertEquals(BudgetedForegroundDecoder.SVG_DOCTYPE_ERROR_MESSAGE, e.message)
            }
        }

        val cleanStylesheetSvg =
            """<?xml-stylesheet type="text/css" href="style.css"?><svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><rect width="24" height="24" fill="#000000"/></svg>"""
        val cleanStylesheetDecoder = checkNotNull(
            SafeSvgDecoderFactory(delegate = realSvgFactory).create(
                result = sourceResult(cleanStylesheetSvg.toByteArray(Charsets.UTF_8), "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        assertNotNull(cleanStylesheetDecoder.decode())

        // 3. Genuine raster payloads are not drained by SafeSvgDecoderFactory and decode via raster delegates,
        //    while an image/svg+xml payload starting with a NUL-free GIF header and >256 KiB of text
        //    before <svg> is guarded whenever an SVG decoder runs and rejected for its embedded <image>.
        val mislabelledPng = encodePng(width = 8, height = 8)
        val pngResult = sourceResult(mislabelledPng, "image/png")
        assertEquals(null, SafeSvgDecoderFactory(delegate = realSvgFactory).create(pngResult, options, imageLoader))
        val decodedPng = BitmapFactory.decodeStream(pngResult.source.source().inputStream())
        assertNotNull(decodedPng)
        assertEquals(8, decodedPng.width)
        assertFalse(BudgetedForegroundDecoder.isSvgSource("image/svg+xml", Buffer().write(mislabelledPng)))
        val pngBudget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L)
        val pngOwner = ForegroundImageLeaseOwner()
        val pngDecoder = checkNotNull(
            BudgetedForegroundDecoderFactory(
                budget = pngBudget,
                leaseOwner = pngOwner,
                delegateFactory = Decoder.Factory { _, _, _ ->
                    Decoder {
                        DecodeResult(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
                    }
                },
            ).create(
                result = sourceResult(mislabelledPng, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        assertNotNull(pngDecoder.decode())
        pngOwner.dispose()

        val gifHeaderPrefix = byteArrayOf(
            'G'.code.toByte(),
            'I'.code.toByte(),
            'F'.code.toByte(),
            '8'.code.toByte(),
            '9'.code.toByte(),
            'a'.code.toByte(),
            0x01,
            0x01,
            0x01,
            0x01,
            0x01,
            0x01,
            0x01,
            0x2C,
            0x01,
            0x01,
            0x01,
            0x01,
            0x01,
            0x01,
            0x01,
            0x01,
            0x01,
        )
        val gifPrefixedSvg = gifHeaderPrefix +
            "a".repeat(270_000).toByteArray(Charsets.UTF_8) +
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><image width="24" height="24" href="data:image/png;base64,$tinyPngBase64"/></svg>"""
                .toByteArray(Charsets.UTF_8)
        val gifPrefixedSafeDecoder = checkNotNull(
            SafeSvgDecoderFactory(
                delegate = Decoder.Factory { result, _, _ ->
                    Decoder {
                        val out = Buffer()
                        val src = result.source.source()
                        while (src.read(out, 8192L) != -1L) {
                            // Drain until the streaming guard rejects.
                        }
                        DecodeResult(Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).asImage(), isSampled = false)
                    }
                },
            ).create(
                result = sourceResult(gifPrefixedSvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        try {
            gifPrefixedSafeDecoder.decode()
            fail("Expected IOException for GIF-prefixed image/svg+xml payload with embedded image")
        } catch (e: IOException) {
            assertEquals(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE, e.message)
        }

        val gifFgBudget = DecodedImageBudget(maximumBytes = 16L * 1024L * 1024L)
        val gifFgOwner = ForegroundImageLeaseOwner()
        val gifFgDecoder = checkNotNull(
            BudgetedForegroundDecoderFactory(
                budget = gifFgBudget,
                leaseOwner = gifFgOwner,
                delegateFactory = realSvgFactory,
            ).create(
                result = sourceResult(gifPrefixedSvg, "image/svg+xml"),
                options = options,
                imageLoader = imageLoader,
            ),
        )
        try {
            gifFgDecoder.decode()
            fail("Expected IOException for GIF-prefixed image/svg+xml payload via BudgetedForegroundDecoderFactory")
        } catch (e: IOException) {
            assertEquals(BudgetedForegroundDecoder.SVG_EMBEDDED_IMAGE_ERROR_MESSAGE, e.message)
            assertFalse(gifFgOwner.hasLease())
        }
    }

    @Test
    fun `preflight rejects oversized and truncated gzip headers as disallowed`() {
        val entitySvg = """<!DOCTYPE svg [<!ENTITY a "x">]><svg xmlns="http://www.w3.org/2000/svg"/>"""
        val oversizedHeaderGzip = ByteArrayOutputStream().apply {
            val base = gzipBytes(entitySvg.toByteArray(Charsets.UTF_8))
            write(base, 0, 3)
            write(base[3].toInt() or 0x08) // FNAME flag
            write(base, 4, 6)
            write(ByteArray(262_144) { 'a'.code.toByte() })
            write(0)
            write(base, 10, base.size - 10)
        }.toByteArray()

        assertEquals(
            BudgetedForegroundDecoder.SvgPrologVerdict.DISALLOWED,
            BudgetedForegroundDecoder.inspectSvgPrologPrefix("image/svg+xml", Buffer().write(oversizedHeaderGzip)),
        )

        val truncatedHeaderGzip = byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00) +
            ByteArray(32) { 'a'.code.toByte() }
        assertEquals(
            BudgetedForegroundDecoder.SvgPrologVerdict.DISALLOWED,
            BudgetedForegroundDecoder.inspectSvgPrologPrefix("image/svg+xml", Buffer().write(truncatedHeaderGzip)),
        )
    }

    @Test
    fun `streaming svg prolog guard leaves no rejected gzip chunk readable after IOException`() {
        val overlongCommentMember = gzipBytes(("<!-- " + "a".repeat(270_000) + " -->").toByteArray(Charsets.UTF_8))
        val entitySvg = """<!DOCTYPE svg [<!ENTITY a "x">]><svg xmlns="http://www.w3.org/2000/svg"/>"""
        val oversizedSecondMember = ByteArrayOutputStream().apply {
            val base = gzipBytes(entitySvg.toByteArray(Charsets.UTF_8))
            write(base, 0, 3)
            write(base[3].toInt() or 0x08) // FNAME flag
            write(base, 4, 6)
            write(ByteArray(262_144) { 'b'.code.toByte() })
            write(0)
            write(base, 10, base.size - 10)
        }.toByteArray()

        val payload = overlongCommentMember + oversizedSecondMember
        val guarded = BudgetedForegroundDecoder.wrapWithStreamingSvgPrologGuard(
            sourceResult(payload, "image/svg+xml"),
        )
        val guard = checkNotNull(guarded.guard)
        guard.arm()
        val source = guarded.fetchResult.source.source()
        val sink = Buffer()
        var threw = false
        try {
            while (true) {
                sink.clear()
                if (source.read(sink, 8192L) == -1L) break
            }
        } catch (e: IOException) {
            threw = true
            assertEquals("SVG DOCTYPE and ENTITY declarations are not supported", e.message)
        }
        assertTrue(threw)
        assertTrue(guard.rejected)
        assertEquals(0L, sink.size)
        assertEquals(0L, source.buffer.size)

        try {
            source.read(sink, 8192L)
            fail("Expected IOException on subsequent read after rejection")
        } catch (e: IOException) {
            assertEquals("SVG DOCTYPE and ENTITY declarations are not supported", e.message)
        }
        assertEquals(0L, sink.size)
        assertEquals(0L, source.buffer.size)
    }

    @Test
    fun `streaming svg prolog guard rejects truncated second member gzip header at eof`() {
        val overlongCommentMember = gzipBytes(("<!-- " + "a".repeat(270_000) + " -->").toByteArray(Charsets.UTF_8))
        val truncatedSecondHeader = byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00) +
            ByteArray(16) { 'c'.code.toByte() }
        val guarded = BudgetedForegroundDecoder.wrapWithStreamingSvgPrologGuard(
            sourceResult(overlongCommentMember + truncatedSecondHeader, "image/svg+xml"),
        )
        val guard = checkNotNull(guarded.guard)
        guard.arm()
        val source = guarded.fetchResult.source.source()
        val sink = Buffer()
        var threw = false
        try {
            while (true) {
                sink.clear()
                if (source.read(sink, 8192L) == -1L) break
            }
        } catch (e: IOException) {
            threw = true
            assertEquals("SVG DOCTYPE and ENTITY declarations are not supported", e.message)
        }
        assertTrue(threw)
        assertTrue(guard.rejected)
        assertEquals(0L, sink.size)
        assertEquals(0L, source.buffer.size)
    }

    @Test
    fun `preflight and streaming guard allow valid gzip headers at and across scan boundaries`() {
        val cleanSvg =
            """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><rect width="24" height="24" fill="#000000"/></svg>"""
        val maxHeaderBytes = 262_144
        val fixedHeaderAndTerminatorBytes = 10 + 1

        val firstMember = gzipBytesWithFname(
            """<?xml version="1.0" encoding="utf-8"?>""".toByteArray(Charsets.UTF_8),
            fnameLength = 200_000,
            fill = 'a'.code.toByte(),
        )
        val secondMemberFnameLength = 100_000
        val secondMember = gzipBytesWithFname(
            cleanSvg.toByteArray(Charsets.UTF_8),
            fnameLength = secondMemberFnameLength,
            fill = 'b'.code.toByte(),
        )
        val straddlingPayload = firstMember + secondMember
        assertTrue(firstMember.size < maxHeaderBytes)
        assertTrue(firstMember.size + fixedHeaderAndTerminatorBytes + secondMemberFnameLength > maxHeaderBytes)
        assertEquals(
            BudgetedForegroundDecoder.SvgPrologVerdict.INCOMPLETE,
            BudgetedForegroundDecoder.inspectSvgPrologPrefix("image/svg+xml", Buffer().write(straddlingPayload)),
        )
        assertStreamingGuardAllowsPayload(straddlingPayload)

        val exactLimitFnameLength = maxHeaderBytes - fixedHeaderAndTerminatorBytes
        val exactLimitPayload = gzipBytesWithFname(
            cleanSvg.toByteArray(Charsets.UTF_8),
            fnameLength = exactLimitFnameLength,
            fill = 'c'.code.toByte(),
        )
        assertEquals(
            BudgetedForegroundDecoder.SvgPrologVerdict.INCOMPLETE,
            BudgetedForegroundDecoder.inspectSvgPrologPrefix("image/svg+xml", Buffer().write(exactLimitPayload)),
        )
        assertStreamingGuardAllowsPayload(exactLimitPayload)

        val oneByteOverLimitPayload = gzipBytesWithFname(
            cleanSvg.toByteArray(Charsets.UTF_8),
            fnameLength = exactLimitFnameLength + 1,
            fill = 'd'.code.toByte(),
        )
        assertEquals(
            BudgetedForegroundDecoder.SvgPrologVerdict.DISALLOWED,
            BudgetedForegroundDecoder.inspectSvgPrologPrefix("image/svg+xml", Buffer().write(oneByteOverLimitPayload)),
        )
    }

    private fun assertStreamingGuardAllowsPayload(payload: ByteArray) {
        val guarded = BudgetedForegroundDecoder.wrapWithStreamingSvgPrologGuard(
            sourceResult(payload, "image/svg+xml"),
        )
        val guard = checkNotNull(guarded.guard)
        guard.arm()
        val source = guarded.fetchResult.source.source()
        val sink = Buffer()
        val forwarded = Buffer()
        while (true) {
            sink.clear()
            val n = source.read(sink, 8192L)
            if (n == -1L) break
            forwarded.write(sink, n)
        }
        assertFalse(guard.rejected)
        assertTrue(payload.contentEquals(forwarded.readByteArray()))
    }

    private fun gzipBytesWithFname(
        bytes: ByteArray,
        fnameLength: Int,
        fill: Byte = 'a'.code.toByte(),
    ): ByteArray = ByteArrayOutputStream().apply {
        val base = gzipBytes(bytes)
        write(base, 0, 3)
        write(base[3].toInt() or 0x08) // FNAME flag
        write(base, 4, 6)
        write(ByteArray(fnameLength) { fill })
        write(0)
        write(base, 10, base.size - 10)
    }.toByteArray()

    private fun gzipBytes(bytes: ByteArray): ByteArray = ByteArrayOutputStream().use { out ->
        GZIPOutputStream(out).use { gzip -> gzip.write(bytes) }
        out.toByteArray()
    }

    @Test
    @Config(sdk = [34])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun stripsTrailingSecondaryGainmapJpegBeforeDelegateDecodes() = runTest {
        val primaryBitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val primaryOut = ByteArrayOutputStream()
        assertTrue(primaryBitmap.compress(Bitmap.CompressFormat.JPEG, 85, primaryOut))
        val rawPrimaryJpeg = primaryOut.toByteArray()

        val gainmapBitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val gainmapOut = ByteArrayOutputStream()
        assertTrue(gainmapBitmap.compress(Bitmap.CompressFormat.JPEG, 85, gainmapOut))
        val rawGainmapJpeg = gainmapOut.toByteArray()

        val (primaryWithHeaders, ultraHdrJpeg) = buildUltraHdrJpeg(rawPrimaryJpeg, rawGainmapJpeg)

        val unwrapped = checkNotNull(BitmapFactory.decodeByteArray(ultraHdrJpeg, 0, ultraHdrJpeg.size))
        assertEquals(16, unwrapped.width)
        assertEquals(16, unwrapped.height)
        assertTrue(ultraHdrJpeg.size > primaryWithHeaders.size)

        val budget = DecodedImageBudget(maximumBytes = 10_000L)
        val owner = ForegroundImageLeaseOwner()
        var bytesSeenByDelegate: ByteArray? = null
        val factory = BudgetedForegroundDecoderFactory(
            budget = budget,
            leaseOwner = owner,
            delegateFactory = Decoder.Factory { res, _, _ ->
                Decoder {
                    val delegateBytes = res.source.source().readByteArray()
                    bytesSeenByDelegate = delegateBytes
                    val decoded = checkNotNull(
                        BitmapFactory.decodeByteArray(
                            delegateBytes,
                            0,
                            delegateBytes.size,
                        ),
                    )
                    DecodeResult(image = decoded.asImage(), isSampled = false)
                }
            },
        )
        val decoder = checkNotNull(
            factory.create(
                result = sourceResult(ultraHdrJpeg, "image/jpeg"),
                options = Options(context = context, size = Size.ORIGINAL),
                imageLoader = ImageLoader(context),
            ),
        )

        val result = checkNotNull(decoder.decode())
        val wrappedBytes = checkNotNull(bytesSeenByDelegate)
        assertTrue(primaryWithHeaders.contentEquals(wrappedBytes))
        val decodedBitmap = (result.image as BitmapImage).bitmap
        assertFalse(decodedBitmap.hasGainmap())
        assertEquals(16, decodedBitmap.width)
        assertEquals(16, decodedBitmap.height)
    }

    private fun buildUltraHdrJpeg(
        rawPrimaryJpeg: ByteArray,
        rawGainmapJpeg: ByteArray,
    ): Pair<ByteArray, ByteArray> {
        fun buildXmpApp1(xml: String): ByteArray {
            val header = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII)
            val body = xml.toByteArray(Charsets.UTF_8)
            val segLen = 2 + header.size + body.size
            require(segLen <= 0xFFFF)
            val out = ByteArrayOutputStream()
            out.write(0xFF)
            out.write(0xE1)
            out.write((segLen ushr 8) and 0xFF)
            out.write(segLen and 0xFF)
            out.write(header)
            out.write(body)
            return out.toByteArray()
        }

        val gainmapXmp = """
            <x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="Adobe XMP Core 5.1.2">
              <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description rdf:about=""
                  xmlns:hdrgm="http://ns.adobe.com/hdr-gain-map/1.0/"
                  hdrgm:Version="1.0"
                  hdrgm:GainMapMin="0.0"
                  hdrgm:GainMapMax="1.0"
                  hdrgm:Gamma="1.0"
                  hdrgm:OffsetSDR="0.015625"
                  hdrgm:OffsetHDR="0.015625"
                  hdrgm:HDRCapacityMin="0.0"
                  hdrgm:HDRCapacityMax="1.0"
                  hdrgm:BaseRenditionIsHDR="False"/>
              </rdf:RDF>
            </x:xmpmeta>
        """.trimIndent()
        val gainmapApp1 = buildXmpApp1(gainmapXmp)
        val secondaryJpeg = rawGainmapJpeg.copyOfRange(0, 2) +
            gainmapApp1 +
            rawGainmapJpeg.copyOfRange(2, rawGainmapJpeg.size)

        val primaryXmp = """
            <x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="Adobe XMP Core 5.1.2">
              <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description rdf:about=""
                  xmlns:hdrgm="http://ns.adobe.com/hdr-gain-map/1.0/"
                  xmlns:Container="http://ns.google.com/photos/1.0/container/"
                  xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
                  hdrgm:Version="1.0">
                  <Container:Directory>
                    <rdf:Seq>
                      <rdf:li rdf:parseType="Resource">
                        <Container:Item
                          Item:Semantic="Primary"
                          Item:Mime="image/jpeg"/>
                      </rdf:li>
                      <rdf:li rdf:parseType="Resource">
                        <Container:Item
                          Item:Semantic="GainMap"
                          Item:Mime="image/jpeg"
                          Item:Length="${secondaryJpeg.size}"/>
                      </rdf:li>
                    </rdf:Seq>
                  </Container:Directory>
                </rdf:Description>
              </rdf:RDF>
            </x:xmpmeta>
        """.trimIndent()
        val primaryApp1 = buildXmpApp1(primaryXmp)

        val mpfTiffSize = 82
        val mpfSegmentSize = 2 + 2 + 4 + mpfTiffSize
        val primaryWithHeadersSize = rawPrimaryJpeg.size + primaryApp1.size + mpfSegmentSize
        val secondaryOffsetFromMpfTiff = rawPrimaryJpeg.size + (mpfTiffSize - 2)

        val mpf = ByteArrayOutputStream()
        fun writeU16Be(v: Int) {
            mpf.write((v ushr 8) and 0xFF)
            mpf.write(v and 0xFF)
        }
        fun writeU32Be(v: Int) {
            mpf.write((v ushr 24) and 0xFF)
            mpf.write((v ushr 16) and 0xFF)
            mpf.write((v ushr 8) and 0xFF)
            mpf.write(v and 0xFF)
        }
        mpf.write(0xFF)
        mpf.write(0xE2)
        writeU16Be(2 + 4 + mpfTiffSize)
        mpf.write("MPF\u0000".toByteArray(Charsets.US_ASCII))
        mpf.write('M'.code)
        mpf.write('M'.code)
        writeU16Be(42)
        writeU32Be(8)
        writeU16Be(3)
        writeU16Be(0xB000)
        writeU16Be(7)
        writeU32Be(4)
        mpf.write("0100".toByteArray(Charsets.US_ASCII))
        writeU16Be(0xB001)
        writeU16Be(4)
        writeU32Be(1)
        writeU32Be(2)
        writeU16Be(0xB002)
        writeU16Be(7)
        writeU32Be(32)
        writeU32Be(50)
        writeU32Be(0)
        writeU32Be(0x20030000)
        writeU32Be(primaryWithHeadersSize)
        writeU32Be(0)
        writeU32Be(0)
        writeU32Be(0x00000000)
        writeU32Be(secondaryJpeg.size)
        writeU32Be(secondaryOffsetFromMpfTiff)
        writeU32Be(0)
        val mpfSegment = mpf.toByteArray()
        require(mpfSegment.size == mpfSegmentSize)

        val primaryWithHeaders = rawPrimaryJpeg.copyOfRange(0, 2) +
            primaryApp1 +
            mpfSegment +
            rawPrimaryJpeg.copyOfRange(2, rawPrimaryJpeg.size)
        return primaryWithHeaders to (primaryWithHeaders + secondaryJpeg)
    }

    @Test
    @Config(sdk = [34])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun preservesEmbeddedExifThumbnailInsideApp1WhileStrippingTrailingBytes() = runTest {
        val primaryBitmap = Bitmap.createBitmap(16, 8, Bitmap.Config.ARGB_8888)
        val primaryOut = ByteArrayOutputStream()
        assertTrue(primaryBitmap.compress(Bitmap.CompressFormat.JPEG, 90, primaryOut))
        val primaryJpeg = primaryOut.toByteArray()

        val thumbnailBitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val thumbnailOut = ByteArrayOutputStream()
        assertTrue(thumbnailBitmap.compress(Bitmap.CompressFormat.JPEG, 75, thumbnailOut))
        val thumbnailJpeg = thumbnailOut.toByteArray()
        assertEquals(0xFF, thumbnailJpeg[0].toInt() and 0xFF)
        assertEquals(0xD8, thumbnailJpeg[1].toInt() and 0xFF)
        assertEquals(0xFF, thumbnailJpeg[thumbnailJpeg.size - 2].toInt() and 0xFF)
        assertEquals(0xD9, thumbnailJpeg[thumbnailJpeg.size - 1].toInt() and 0xFF)

        val primaryWithThumbnail = embedExifThumbnailInApp1(primaryJpeg, thumbnailJpeg)
        val trailingPayload = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        val wrapped = BudgetedForegroundDecoder.wrapWithStreamingJpegPrimaryOnlySource(
            sourceResult(primaryWithThumbnail + trailingPayload, "image/jpeg"),
        )
        val read = wrapped.source.source().readByteArray()
        assertTrue(primaryWithThumbnail.contentEquals(read))
        val decoded = checkNotNull(BitmapFactory.decodeByteArray(read, 0, read.size))
        assertEquals(16, decoded.width)
        assertEquals(8, decoded.height)
    }

    private fun embedExifThumbnailInApp1(primaryJpeg: ByteArray, thumbnailJpeg: ByteArray): ByteArray {
        val tiff = ByteArrayOutputStream()
        fun writeU16Be(v: Int) {
            tiff.write((v ushr 8) and 0xFF)
            tiff.write(v and 0xFF)
        }
        fun writeU32Be(v: Int) {
            tiff.write((v ushr 24) and 0xFF)
            tiff.write((v ushr 16) and 0xFF)
            tiff.write((v ushr 8) and 0xFF)
            tiff.write(v and 0xFF)
        }
        tiff.write('M'.code)
        tiff.write('M'.code)
        writeU16Be(42)
        writeU32Be(8)
        writeU16Be(1)
        writeU16Be(0x0112)
        writeU16Be(3)
        writeU32Be(1)
        writeU16Be(6)
        writeU16Be(0)
        writeU32Be(26)
        writeU16Be(2)
        writeU16Be(0x0201)
        writeU16Be(4)
        writeU32Be(1)
        writeU32Be(56)
        writeU16Be(0x0202)
        writeU16Be(4)
        writeU32Be(1)
        writeU32Be(thumbnailJpeg.size)
        writeU32Be(0)
        tiff.write(thumbnailJpeg)
        val tiffBytes = tiff.toByteArray()

        val app1 = ByteArrayOutputStream()
        app1.write(0xFF)
        app1.write(0xE1)
        val segmentLength = 2 + 6 + tiffBytes.size
        require(segmentLength <= 0xFFFF)
        app1.write((segmentLength ushr 8) and 0xFF)
        app1.write(segmentLength and 0xFF)
        app1.write("Exif".toByteArray(Charsets.US_ASCII))
        app1.write(0)
        app1.write(0)
        app1.write(tiffBytes)
        return primaryJpeg.copyOfRange(0, 2) + app1.toByteArray() + primaryJpeg.copyOfRange(2, primaryJpeg.size)
    }

    @Test
    @Config(sdk = [34])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun chargesGainmapBitmapBytesInDecodedForegroundBudgetAndRejectsOversizedGainmap() = runTest {
        val primaryBytes = encodePng(width = 10, height = 10)
        val smallGainmapBitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).apply {
            setGainmap(Gainmap(Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)))
        }
        val expectedSmallTotal = (10L * 10L * 4L) + (20L * 20L * 4L)
        val exactBudget = DecodedImageBudget(maximumBytes = expectedSmallTotal)
        val exactOwner = ForegroundImageLeaseOwner()
        val exactDecoder = BudgetedForegroundDecoder(
            result = sourceResult(primaryBytes, mimeType = "image/png"),
            options = Options(context = context, size = Size(10, 10)),
            delegate = Decoder { DecodeResult(image = smallGainmapBitmap.asImage(), isSampled = false) },
            budget = exactBudget,
            leaseOwner = exactOwner,
        )

        assertNotNull(exactDecoder.decode())
        assertEquals(0L, exactBudget.availableBytes())
        exactOwner.dispose()
        assertEquals(expectedSmallTotal, exactBudget.availableBytes())

        val hugeGainmapBitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).apply {
            setGainmap(Gainmap(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)))
        }
        val expectedHugeTotal = (10L * 10L * 4L) + (100L * 100L * 4L)
        val tightBudget = DecodedImageBudget(maximumBytes = 10_000L)
        val tightOwner = ForegroundImageLeaseOwner()
        val tightDecoder = BudgetedForegroundDecoder(
            result = sourceResult(primaryBytes, mimeType = "image/png"),
            options = Options(context = context, size = Size(10, 10)),
            delegate = Decoder { DecodeResult(image = hugeGainmapBitmap.asImage(), isSampled = false) },
            budget = tightBudget,
            leaseOwner = tightOwner,
        )

        try {
            tightDecoder.decode()
            fail("Expected DecodedImageBudgetExceededException")
        } catch (e: DecodedImageBudgetExceededException) {
            assertEquals(expectedHugeTotal, e.requiredBytes)
            assertTrue(e.exceedsTotalAllowance)
        }
        assertFalse(tightOwner.hasLease())
        assertEquals(10_000L, tightBudget.availableBytes())
    }

    @Test
    @Config(sdk = [34])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun boundedSdkMemoryCacheSkipsCachingGainmapBitmapsAndEvictsStaleKey() {
        val cache = checkNotNull(NetworkStrategy().getImageLoader(context).memoryCache)
        val key = MemoryCache.Key("https://example.com/ultrahdr.jpg")
        val sdrBitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        cache[key] = MemoryCache.Value(sdrBitmap.asImage())
        assertNotNull(cache[key])

        val gainmapBitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).apply {
            setGainmap(Gainmap(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)))
        }
        cache[key] = MemoryCache.Value(gainmapBitmap.asImage())
        assertNull(cache[key])
    }

    private fun sourceResult(bytes: ByteArray, mimeType: String): SourceFetchResult = SourceFetchResult(
        source = ImageSource(source = Buffer().write(bytes), fileSystem = FileSystem.SYSTEM),
        mimeType = mimeType,
        dataSource = DataSource.MEMORY,
    )
}
