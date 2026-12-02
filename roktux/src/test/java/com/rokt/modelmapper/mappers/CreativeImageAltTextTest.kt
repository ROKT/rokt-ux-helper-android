package com.rokt.modelmapper.mappers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CreativeImageAltTextTest {

    @Test
    fun `a descriptive alt text is kept, trimmed`() {
        assertEquals("Acme Stream logo", "  Acme Stream logo ".toDescriptiveCreativeImageAlt())
    }

    @Test
    fun `placeholder alt texts are dropped whatever their case`() {
        listOf("Image", "IMG", " logo image ", "Transparent 1.91:1 Logo Image", "photo", "Picture").forEach {
            assertNull(it, it.toDescriptiveCreativeImageAlt())
        }
    }

    @Test
    fun `missing or blank alt texts are dropped`() {
        assertNull(null.toDescriptiveCreativeImageAlt())
        assertNull("   ".toDescriptiveCreativeImageAlt())
    }
}
