package com.rokt.roktux.component

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import coil3.compose.ConstraintsSizeResolver
import coil3.size.Dimension
import coil3.size.SizeResolver
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import coil3.size.Size as CoilSize

class ImageLayoutSizeTest {

    @Test
    fun `fit preserves the height of an ordinary image in a width constrained slot`() {
        val constraints = Constraints(minWidth = 240, maxWidth = 240)

        val measured = imageLayoutSize(constraints, Size(640f, 360f), ContentScale.Fit, hasPainter = true)

        assertEquals(IntSize(240, 135), measured)
    }

    @Test
    fun `crop retains existing sizing when the width is fixed and height is bounded`() {
        val constraints = Constraints(minWidth = 240, maxWidth = 240, maxHeight = 600)

        val measured = imageLayoutSize(constraints, Size(240f, 135f), ContentScale.Crop, hasPainter = true)

        assertEquals(IntSize(240, 600), measured)
    }

    @Test
    fun `an image with no painter yet only occupies the parent minimum`() {
        val constraints = Constraints(minWidth = 40, maxWidth = 240, minHeight = 20, maxHeight = 180)

        val measured = imageLayoutSize(constraints, Size.Unspecified, ContentScale.Fit, hasPainter = false)

        assertEquals(IntSize(40, 20), measured)
    }

    @Test
    fun `scaled height fits the remaining constraint bits after width is reserved`() {
        val constraints = Constraints(minWidth = 3_200, maxWidth = 90_000, minHeight = 20)

        val measured = imageLayoutSize(constraints, Size(1_600f, 4_500f), ContentScale.Crop, hasPainter = true)
        val packed = constraints.copy(minWidth = measured.width, minHeight = measured.height)

        assertEquals(3_200, packed.minWidth)
        assertEquals(8_190, packed.minHeight)
        assertEquals(90_000, packed.maxWidth)
    }

    @Test
    fun `unbounded width leaves room for the required height`() {
        val constraints = Constraints(minHeight = 70_000)

        val measured = imageLayoutSize(constraints, Size(9_000f, 1_600f), ContentScale.None, hasPainter = true)
        val packed = constraints.copy(minWidth = measured.width, minHeight = measured.height)

        assertEquals(8_190, packed.minWidth)
        assertEquals(70_000, packed.minHeight)
    }

    @Test
    fun `extreme aspect ratio image in unbounded height slot is bounded to representable height`() {
        val constraints = Constraints(minWidth = 1_080, maxWidth = 1_080)

        for (scale in listOf(ContentScale.FillWidth, ContentScale.Crop)) {
            val measured = imageLayoutSize(constraints, Size(1f, 10_000f), scale, hasPainter = true)
            val packed = constraints.copy(minWidth = measured.width, minHeight = measured.height)

            assertEquals(1_080, packed.minWidth)
            assertEquals(262_142, packed.minHeight)
        }
    }

    @Test
    fun `none scale falls back to original size resolver so wrap content images still load`() {
        assertEquals(SizeResolver.ORIGINAL, imageRequestSizeResolver(null))
    }

    @Test
    fun `non-none scale keeps the supplied constraints size resolver`() {
        val resolver = ConstraintsSizeResolver()

        assertSame(resolver, imageRequestSizeResolver(resolver))
    }

    @Test
    fun `intrinsic queries do not update the request size resolver before measurement`() = runTest {
        val resolver = ConstraintsSizeResolver()
        val policy = ImageMeasurePolicy(
            intrinsicSize = { Size(640f, 360f) },
            hasPainter = { true },
            contentScale = ContentScale.Fit,
            sizeResolver = resolver,
        )
        val measureScope = object : MeasureScope {
            override val density: Float = 1f
            override val fontScale: Float = 1f
            override val layoutDirection: LayoutDirection = LayoutDirection.Ltr
        }

        val resolvedSize = async { resolver.size() }
        runCurrent()
        assertFalse(resolvedSize.isCompleted)

        with(policy) {
            with(measureScope) {
                minIntrinsicWidth(emptyList(), height = 180)
                maxIntrinsicWidth(emptyList(), height = 180)
                minIntrinsicHeight(emptyList(), width = 320)
                maxIntrinsicHeight(emptyList(), width = 320)
            }
        }
        runCurrent()
        assertFalse(resolvedSize.isCompleted)

        with(policy) {
            with(measureScope) {
                measure(emptyList(), Constraints.fixed(240, 135))
            }
        }
        runCurrent()
        assertTrue(resolvedSize.isCompleted)
        assertEquals(CoilSize(Dimension(240), Dimension(135)), resolvedSize.await())
    }

    @Test
    fun `zero-height measurement after intrinsic height probe preserves bounded width for loading`() = runTest {
        val resolver = ConstraintsSizeResolver()
        val policy = ImageMeasurePolicy(
            intrinsicSize = { Size.Unspecified },
            hasPainter = { false },
            contentScale = ContentScale.Fit,
            sizeResolver = resolver,
        )
        val measureScope = testMeasureScope()

        val resolvedSize = async { resolver.size() }
        runCurrent()
        assertFalse(resolvedSize.isCompleted)

        with(policy) {
            with(measureScope) {
                assertEquals(0, minIntrinsicHeight(emptyList(), width = 320))
            }
        }
        runCurrent()
        assertFalse(resolvedSize.isCompleted)

        with(policy) {
            with(measureScope) {
                measure(emptyList(), Constraints(minWidth = 0, maxWidth = 240, minHeight = 0, maxHeight = 0))
            }
        }
        runCurrent()
        assertTrue(resolvedSize.isCompleted)
        assertEquals(CoilSize(Dimension(240), Dimension.Undefined), resolvedSize.await())
    }

    @Test
    fun `zero-width measurement after intrinsic width probe preserves bounded height for loading`() = runTest {
        val resolver = ConstraintsSizeResolver()
        val policy = ImageMeasurePolicy(
            intrinsicSize = { Size.Unspecified },
            hasPainter = { false },
            contentScale = ContentScale.Fit,
            sizeResolver = resolver,
        )
        val measureScope = testMeasureScope()

        val resolvedSize = async { resolver.size() }
        runCurrent()

        with(policy) {
            with(measureScope) {
                assertEquals(0, minIntrinsicWidth(emptyList(), height = 180))
            }
        }
        runCurrent()
        assertFalse(resolvedSize.isCompleted)

        with(policy) {
            with(measureScope) {
                measure(emptyList(), Constraints(minWidth = 0, maxWidth = 0, minHeight = 0, maxHeight = 160))
            }
        }
        runCurrent()
        assertTrue(resolvedSize.isCompleted)
        assertEquals(CoilSize(Dimension.Undefined, Dimension(160)), resolvedSize.await())
    }

    @Test
    fun `unbounded intrinsic probe after finite probe keeps bounded fallback on zero-area measure`() = runTest {
        val resolver = ConstraintsSizeResolver()
        val policy = ImageMeasurePolicy(
            intrinsicSize = { Size.Unspecified },
            hasPainter = { false },
            contentScale = ContentScale.Fit,
            sizeResolver = resolver,
        )
        val measureScope = testMeasureScope()

        val resolvedSize = async { resolver.size() }
        runCurrent()

        with(policy) {
            with(measureScope) {
                assertEquals(0, maxIntrinsicHeight(emptyList(), width = 240))
                assertEquals(0, maxIntrinsicHeight(emptyList(), width = Constraints.Infinity))
            }
        }
        runCurrent()
        assertFalse(resolvedSize.isCompleted)

        with(policy) {
            with(measureScope) {
                measure(emptyList(), Constraints.fixed(0, 0))
            }
        }
        runCurrent()
        assertTrue(resolvedSize.isCompleted)
        assertEquals(CoilSize(Dimension(240), Dimension.Undefined), resolvedSize.await())
    }

    @Test
    fun `zero-area measurement without prior intrinsic probe does not resolve a request size`() = runTest {
        val resolver = ConstraintsSizeResolver()
        val policy = ImageMeasurePolicy(
            intrinsicSize = { Size.Unspecified },
            hasPainter = { false },
            contentScale = ContentScale.Fit,
            sizeResolver = resolver,
        )
        val measureScope = testMeasureScope()

        val resolvedSize = async { resolver.size() }
        runCurrent()

        with(policy) {
            with(measureScope) {
                measure(emptyList(), Constraints.fixed(240, 0))
            }
        }
        runCurrent()
        assertFalse(resolvedSize.isCompleted)
        resolvedSize.cancel()
    }

    @Test
    fun `sampled none scale retains full drawing width inside a fixed crop frame`() {
        val contentScale = resolveEffectiveImageContentScale(
            contentScale = ContentScale.None,
            isSampled = true,
            decodeScaleFactor = 64f,
        )
        val decodedSize = Size(8f, 1_024f)
        val constraints = Constraints.fixed(width = 512, height = 256)

        val measured = imageLayoutSize(constraints, decodedSize, contentScale, hasPainter = true)
        val drawn = scaledImageSize(
            intrinsic = decodedSize,
            destination = Size(measured.width.toFloat(), measured.height.toFloat()),
            contentScale = contentScale,
        )

        assertEquals(IntSize(512, 256), measured)
        assertEquals(Size(512f, 65_536f), drawn)
    }

    @Test
    fun `sampled none scale with extreme header dimensions stays within compose constraints`() {
        val contentScale = resolveEffectiveImageContentScale(
            contentScale = ContentScale.None,
            isSampled = true,
            decodeScaleFactor = 1_000f,
        )
        val verticalScrollConstraints = Constraints(maxWidth = 200)
        val verticalMeasured = imageLayoutSize(
            verticalScrollConstraints,
            Size(1_024f, 512f),
            contentScale,
            hasPainter = true,
        )
        val verticalPacked = verticalScrollConstraints.copy(
            minWidth = verticalMeasured.width,
            minHeight = verticalMeasured.height,
        )
        assertEquals(200, verticalPacked.minWidth)
        assertEquals(COMPOSE_CONSTRAINTS_XLARGE_MAX, verticalPacked.minHeight)

        val dualScrollConstraints = Constraints()
        val dualMeasured = imageLayoutSize(
            dualScrollConstraints,
            Size(1_024f, 1_024f),
            contentScale,
            hasPainter = true,
        )
        val dualPacked = dualScrollConstraints.copy(
            minWidth = dualMeasured.width,
            minHeight = dualMeasured.height,
        )
        assertEquals(COMPOSE_CONSTRAINTS_XLARGE_MAX, dualPacked.minWidth)
        assertEquals(8_190, dualPacked.minHeight)

        val largeCrossAxisConstraints = Constraints(maxWidth = 100_000)
        val largeCrossAxisMeasured = imageLayoutSize(
            largeCrossAxisConstraints,
            Size(1_024f, 512f),
            contentScale,
            hasPainter = true,
        )
        val largeCrossAxisPacked = largeCrossAxisConstraints.copy(
            minWidth = largeCrossAxisMeasured.width,
            minHeight = largeCrossAxisMeasured.height,
        )
        assertEquals(100_000, largeCrossAxisPacked.minWidth)
        assertEquals(8_190, largeCrossAxisPacked.minHeight)
    }

    private fun testMeasureScope(): MeasureScope = object : MeasureScope {
        override val density: Float = 1f
        override val fontScale: Float = 1f
        override val layoutDirection: LayoutDirection = LayoutDirection.Ltr
    }
}
