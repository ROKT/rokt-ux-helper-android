package com.rokt.roktux.component

import androidx.compose.animation.core.AnimationVector4D
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnimatedStyleBoundsTest {

    @Test
    fun `animated spacing bounds each side independently`() {
        assertEquals(
            PaddingValues(start = 0.dp, top = 1000.dp, end = 0.dp, bottom = 12.5.dp),
            paddingToVector.convertFromVector(AnimationVector4D(-1f, 1001f, Float.NaN, 12.5f)),
        )
    }

    @Test
    fun `animated spacing round trips distinct sides in order`() {
        val spacing = PaddingValues(start = 2.dp, top = 4.dp, end = 6.dp, bottom = 8.dp)
        assertEquals(spacing, paddingToVector.convertFromVector(paddingToVector.convertToVector(spacing)))
    }

    @Test
    fun `animated spacing treats zero and non-finite sides as absent`() {
        assertNull(paddingToVector.convertFromVector(paddingToVector.convertToVector(null)))
        assertNull(
            paddingToVector.convertFromVector(AnimationVector4D(Float.POSITIVE_INFINITY, 0f, Float.NEGATIVE_INFINITY, 0f)),
        )
    }

    @Test
    fun `animated font weight stays within the Compose range`() {
        assertEquals(FontWeight(1), boundedFontWeight(0))
        assertEquals(FontWeight(1000), boundedFontWeight(1001))
        assertEquals(FontWeight(1), boundedFontWeight(1))
        assertEquals(FontWeight(1000), boundedFontWeight(1000))
        assertEquals(FontWeight(450), boundedFontWeight(450))
        assertNull(boundedFontWeight(null))
    }
}
