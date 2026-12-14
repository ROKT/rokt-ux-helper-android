package com.rokt.modelmapper.mappers

import com.rokt.network.model.LayoutSchemaModel
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class DataImageCarouselDurationMapperTest {

    @Test
    fun `short positive intervals use the minimum interval`() {
        assertEquals(1_000L, mappedDuration(999))
    }

    @Test
    fun `intervals at or above the minimum are unchanged`() {
        assertEquals(1_000L, mappedDuration(1_000))
        assertEquals(4_000L, mappedDuration(4_000))
        assertEquals(Int.MAX_VALUE.toLong(), mappedDuration(Int.MAX_VALUE))
    }

    @Test
    fun `non-positive intervals retain their distinct disabled values`() {
        assertEquals(0L, mappedDuration(0))
        assertEquals(-100L, mappedDuration(-100))
    }

    private fun mappedDuration(duration: Int): Long {
        val model = Json.decodeFromString<LayoutSchemaModel>(
            """{"type":"DataImageCarousel","node":{"imageKey":"carouselImage","duration":$duration}}""",
        )
        check(model is LayoutSchemaModel.DataImageCarousel)
        return transformDataImageCarousel(model, offerModel = null).duration
    }
}
