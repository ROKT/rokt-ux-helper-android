package com.rokt.roktux.component

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import coil3.asImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import android.graphics.Canvas as AndroidCanvas

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackgroundImageDrawTest {

    @Test
    fun `fit fills the limiting axis and resolves end to the left in right to left layout`() {
        val destination = drawAtBottomEnd(ContentScale.Fit)

        assertEquals(Color.RED, destination.getPixel(0, 0))
        assertEquals(Color.RED, destination.getPixel(1, 1))
        val transition = destination.getPixel(1, 3)
        assertTrue(Color.red(transition) > Color.blue(transition) && Color.blue(transition) > 0)
        assertEquals(Color.BLUE, destination.getPixel(1, 6))
        assertEquals(Color.BLUE, destination.getPixel(3, 7))
        assertEquals(Color.TRANSPARENT, destination.getPixel(4, 7))
    }

    @Test
    fun `crop keeps the bottom of a tall background inside the container`() {
        val destination = drawAtBottomEnd(ContentScale.Crop)

        val topLeft = destination.getPixel(0, 0)
        assertTrue(Color.alpha(topLeft) == 255 && Color.blue(topLeft) > Color.red(topLeft))
        assertEquals(Color.BLUE, destination.getPixel(0, 4))
        assertEquals(Color.BLUE, destination.getPixel(7, 4))
        assertEquals(Color.BLUE, destination.getPixel(0, 7))
        assertEquals(Color.BLUE, destination.getPixel(7, 7))
    }

    @Test
    fun `intrinsic size keeps its bottom alignment without stretching to fill`() {
        val destination = drawAtBottomEnd(ContentScale.None)

        assertEquals(Color.TRANSPARENT, destination.getPixel(0, 5))
        assertEquals(Color.RED, destination.getPixel(0, 6))
        assertEquals(Color.BLUE, destination.getPixel(0, 7))
        assertEquals(Color.TRANSPARENT, destination.getPixel(1, 7))
    }

    @Test
    fun `a smaller rendition draws at the original intrinsic size`() {
        val destination = drawAtBottomEnd(ContentScale.None, IntSize(2, 4))

        assertEquals(Color.TRANSPARENT, destination.getPixel(0, 3))
        assertEquals(Color.RED, destination.getPixel(1, 4))
        assertEquals(Color.BLUE, destination.getPixel(1, 7))
        assertEquals(Color.TRANSPARENT, destination.getPixel(2, 7))
    }

    @Test
    fun `a vector background draws across the bounded raster`() {
        val intrinsicSize = IntSize(3_000, 1_500)
        val image = object : ColorDrawable(Color.RED) {
            private val blue = Paint().apply { color = Color.BLUE }

            override fun draw(canvas: AndroidCanvas) {
                super.draw(canvas)
                canvas.drawRect(
                    bounds.exactCenterX(),
                    bounds.top.toFloat(),
                    bounds.right.toFloat(),
                    bounds.bottom.toFloat(),
                    blue,
                )
            }
        }.apply {
            setBounds(0, 0, intrinsicSize.width, intrinsicSize.height)
        }.asImage()

        val raster = rasterizeBackgroundImage(image, intrinsicSize)

        assertEquals(IntSize(1_024, 512), IntSize(raster.width, raster.height))
        assertEquals(Color.RED, raster.getPixel(0, 0))
        assertEquals(Color.BLUE, raster.getPixel(raster.width - 1, raster.height - 1))
    }

    @Test
    fun `narrow vector backgrounds fit the texture edge even when the byte budget would allow them`() {
        val cases = listOf(
            IntSize(3_072, 6) to IntSize(1_024, 2),
            IntSize(6, 3_072) to IntSize(2, 1_024),
            IntSize(2_048, 6) to IntSize(2_048, 6),
        )
        for ((intrinsicSize, expectedSize) in cases) {
            val image = ColorDrawable(Color.BLUE).apply {
                setBounds(0, 0, intrinsicSize.width, intrinsicSize.height)
            }.asImage()

            val raster = rasterizeBackgroundImage(image, intrinsicSize)

            assertEquals(expectedSize, IntSize(raster.width, raster.height))
            assertEquals(Color.BLUE, raster.getPixel(raster.width - 1, raster.height - 1))
        }
    }

    @Test
    fun `a drawable background with empty bounds draws across the raster and restores its bounds`() {
        val intrinsicSize = IntSize(200, 100)
        val drawable = ColorDrawable(Color.GREEN)
        assertTrue(drawable.bounds.isEmpty)

        val raster = rasterizeBackgroundImage(drawable.asImage(), intrinsicSize)

        assertEquals(intrinsicSize, IntSize(raster.width, raster.height))
        assertEquals(Color.GREEN, raster.getPixel(0, 0))
        assertEquals(Color.GREEN, raster.getPixel(raster.width - 1, raster.height - 1))
        assertTrue(drawable.bounds.isEmpty)
    }

    private fun drawAtBottomEnd(scale: ContentScale, intrinsicSize: IntSize = IntSize(1, 2)): Bitmap {
        val source = Bitmap.createBitmap(1, 2, Bitmap.Config.ARGB_8888).apply {
            setPixel(0, 0, Color.RED)
            setPixel(0, 1, Color.BLUE)
        }
        val destination = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)

        CanvasDrawScope().draw(Density(1f), LayoutDirection.Rtl, Canvas(destination.asImageBitmap()), Size(8f, 8f)) {
            drawBackgroundImage(source.asImageBitmap(), Alignment.BottomEnd, scale, intrinsicSize)
        }
        return destination
    }
}
