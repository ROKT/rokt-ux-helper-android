package com.rokt.roktux.imagehandler

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.Extras
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.request.maxBitmapSize
import coil3.size.Dimension
import coil3.size.Scale
import coil3.size.Size
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.FileSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayOutputStream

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

        assertEquals(BudgetedForegroundDecoder.PreflightEstimate.Known(240L * 180L * 4L, maxEdgePx = 240), estimate)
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
            BudgetedForegroundDecoder.PreflightEstimate.Known(108L * 72L * 4L, maxEdgePx = 72),
            heightUndefinedEstimate,
        )
        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(162L * 108L * 4L, maxEdgePx = 108),
            widthUndefinedEstimate,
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
    fun estimatesOnePercentDimensionFillSvgWithoutRejecting() {
        val options = Options(
            context = context,
            size = Size(1000, 1000),
            scale = Scale.FILL,
            extras = Extras.Builder().set(Extras.Key.maxBitmapSize, Size(2400, 2400)).build(),
        )
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="100%" height="60"></svg>""".toByteArray()

        assertEquals(
            BudgetedForegroundDecoder.PreflightEstimate.Known(1000L * 1000L * 4L, maxEdgePx = 1000),
            BudgetedForegroundDecoder.estimatePeakBytes(sourceResult(svg, "image/svg+xml"), options),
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

    private fun sourceResult(bytes: ByteArray, mimeType: String): SourceFetchResult = SourceFetchResult(
        source = ImageSource(source = Buffer().write(bytes), fileSystem = FileSystem.SYSTEM),
        mimeType = mimeType,
        dataSource = DataSource.MEMORY,
    )
}
