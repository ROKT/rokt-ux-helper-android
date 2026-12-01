package com.rokt.modelmapper.mappers

import com.rokt.modelmapper.utils.MAX_TEXT_FONT_SIZE_SP
import com.rokt.modelmapper.utils.MAX_TEXT_LETTER_SPACING_SP
import com.rokt.modelmapper.utils.MAX_TEXT_LINE_HEIGHT_SP
import com.rokt.modelmapper.utils.boundTextFontSize
import com.rokt.modelmapper.utils.boundTextLetterSpacing
import com.rokt.modelmapper.utils.boundTextLineHeight
import com.rokt.network.model.TextStylingProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

/**
 * A layout can carry any float for a text's font size, line height and letter spacing. Values far
 * beyond legible text make Compose text layout fail on the host app's main thread, so these tests
 * confirm the mapper keeps every text metric finite and within its limit.
 */
class TextStyleMapperBoundsTest {

    @Test
    fun `transformTextStylingProperties caps very large text metrics`() {
        val result = transformTextStylingProperties(
            TextStylingProperties(
                fontSize = 1_000_000f,
                lineHeight = Float.MAX_VALUE,
                letterSpacing = 1.0e30f,
            ),
        )

        assertThat(result.fontSize).isEqualTo(MAX_TEXT_FONT_SIZE_SP)
        assertThat(result.lineHeight).isEqualTo(MAX_TEXT_LINE_HEIGHT_SP)
        assertThat(result.letterSpacing).isEqualTo(MAX_TEXT_LETTER_SPACING_SP)
    }

    @Test
    fun `transformTextStylingProperties drops non-finite text metrics`() {
        val result = transformTextStylingProperties(
            TextStylingProperties(
                fontSize = Float.NaN,
                lineHeight = Float.POSITIVE_INFINITY,
                letterSpacing = Float.NEGATIVE_INFINITY,
            ),
        )

        assertThat(result.fontSize).isNull()
        assertThat(result.lineHeight).isNull()
        assertThat(result.letterSpacing).isNull()
    }

    @Test
    fun `transformTextStylingProperties drops negative font size and line height`() {
        val result = transformTextStylingProperties(
            TextStylingProperties(
                fontSize = -12f,
                lineHeight = -20f,
            ),
        )

        assertThat(result.fontSize).isNull()
        assertThat(result.lineHeight).isNull()
    }

    @Test
    fun `transformTextStylingProperties keeps ordinary text metrics unchanged`() {
        val result = transformTextStylingProperties(
            TextStylingProperties(
                fontSize = 16f,
                lineHeight = 24f,
                letterSpacing = -0.5f,
            ),
        )

        assertThat(result.fontSize).isEqualTo(16f)
        assertThat(result.lineHeight).isEqualTo(24f)
        assertThat(result.letterSpacing).isEqualTo(-0.5f)
    }

    @Test
    fun `transformTextStylingProperties keeps missing text metrics missing`() {
        val result = transformTextStylingProperties(TextStylingProperties())

        assertThat(result.fontSize).isNull()
        assertThat(result.lineHeight).isNull()
        assertThat(result.letterSpacing).isNull()
    }

    @Test
    fun `letter spacing keeps negative values within the lower limit`() {
        assertThat(boundTextLetterSpacing(-1.0e30f)).isEqualTo(-MAX_TEXT_LETTER_SPACING_SP)
        assertThat(boundTextLetterSpacing(-2f)).isEqualTo(-2f)
    }

    @Test
    fun `bounds keep values at their limits and zero`() {
        assertThat(boundTextFontSize(MAX_TEXT_FONT_SIZE_SP)).isEqualTo(MAX_TEXT_FONT_SIZE_SP)
        assertThat(boundTextLineHeight(MAX_TEXT_LINE_HEIGHT_SP)).isEqualTo(MAX_TEXT_LINE_HEIGHT_SP)
        assertThat(boundTextFontSize(0f)).isEqualTo(0f)
        assertThat(boundTextLineHeight(0f)).isEqualTo(0f)
        assertThat(boundTextLetterSpacing(0f)).isEqualTo(0f)
    }
}
