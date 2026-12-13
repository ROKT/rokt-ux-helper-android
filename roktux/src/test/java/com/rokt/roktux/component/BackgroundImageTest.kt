package com.rokt.roktux.component

import android.graphics.Bitmap
import android.graphics.Gainmap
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
import coil3.ImageLoader
import coil3.request.allowHardware
import coil3.request.bitmapConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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
