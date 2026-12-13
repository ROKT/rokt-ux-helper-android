package com.rokt.modelmapper.mappers

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.rokt.modelmapper.uimodel.ContainerProperties
import com.rokt.modelmapper.uimodel.HeightUiModel
import com.rokt.modelmapper.uimodel.ModifierProperties
import com.rokt.modelmapper.uimodel.StateBlock
import com.rokt.modelmapper.uimodel.WidthUiModel
import com.rokt.network.model.BackgroundStylingProperties
import com.rokt.network.model.BasicStateStylingBlock
import com.rokt.network.model.BorderStylingProperties
import com.rokt.network.model.ContainerStylingProperties
import com.rokt.network.model.DimensionHeightValue
import com.rokt.network.model.DimensionStylingProperties
import com.rokt.network.model.DimensionWidthValue
import com.rokt.network.model.FlexChildStylingProperties
import com.rokt.network.model.Shadow
import com.rokt.network.model.SpacingStylingProperties
import com.rokt.network.model.ThemeColor
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class ModifierMapperTest {
    private val json = Json {
        ignoreUnknownKeys = true
    }

    @Test
    fun `percentage width is bounded to zero to one`() {
        listOf(-100f to 0f, 200f to 1f, Float.MAX_VALUE to 1f).forEach { (value, expected) ->
            val result = percentageDimensionOf(value)
            assertThat(result.width).isEqualTo(WidthUiModel.Percentage(expected))
        }
    }

    @Test
    fun `percentage height is bounded to zero to one`() {
        listOf(-100f to 0f, 200f to 1f, Float.MAX_VALUE to 1f).forEach { (value, expected) ->
            val result = percentageDimensionOf(value)
            assertThat(result.height).isEqualTo(HeightUiModel.Percentage(expected))
        }
    }

    @Test
    fun `non-finite percentage sizes become null`() {
        listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY).forEach { value ->
            val result = percentageDimensionOf(value)
            assertThat(result.width).isNull()
            assertThat(result.height).isNull()
        }
    }

    @Test
    fun `in-range percentage sizes are preserved`() {
        listOf(0f to 0f, 50f to 0.5f, 100f to 1f).forEach { (value, expected) ->
            val result = percentageDimensionOf(value)
            assertThat(result.width).isEqualTo(WidthUiModel.Percentage(expected))
            assertThat(result.height).isEqualTo(HeightUiModel.Percentage(expected))
        }
    }

    private fun percentageDimensionOf(value: Float): ModifierProperties = transformModifier(
        spacingProperties = null,
        dimensionProperties = DimensionStylingProperties(
            width = DimensionWidthValue.Percentage(value),
            height = DimensionHeightValue.Percentage(value),
        ),
        backgroundProperties = null,
    )

    @Test
    fun `negative shadow blur radius becomes zero`() {
        val result = transformModifier(
            spacingProperties = null,
            dimensionProperties = null,
            backgroundProperties = null,
            borderProperties = null,
            containerProperties = ContainerStylingProperties(shadow = shadow(-1f)),
        )
        assertThat(result.shadowBlurRadius).isEqualTo(0.dp)
    }

    @Test
    fun `zero shadow blur radius remains zero`() {
        val result = transformModifier(
            spacingProperties = null,
            dimensionProperties = null,
            backgroundProperties = null,
            borderProperties = null,
            containerProperties = ContainerStylingProperties(shadow = shadow(0f)),
        )
        assertThat(result.shadowBlurRadius).isEqualTo(0.dp)
    }

    @Test
    fun `positive shadow blur radius is preserved`() {
        val result = transformModifier(
            spacingProperties = null,
            dimensionProperties = null,
            backgroundProperties = null,
            borderProperties = null,
            containerProperties = ContainerStylingProperties(shadow = shadow(12f)),
        )
        assertThat(result.shadowBlurRadius).isEqualTo(12.dp)
    }

    @Test
    fun `invalid flex child weights become null`() {
        listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY).forEach { weight ->
            val result = transformContainerForWeight(block(weight, weight))
            assertThat(result?.first()?.default?.weight).isNull()
            assertThat(result?.first()?.pressed?.weight).isNull()
        }
    }

    @Test
    fun `positive flex child weights are preserved`() {
        val result = transformContainerForWeight(block(1.5f, 2f))
        assertThat(result?.first()?.default?.weight).isEqualTo(1.5f)
        assertThat(result?.first()?.pressed?.weight).isEqualTo(2f)
    }

    @Test
    fun `oversized shadow blur radius is capped at 1000dp`() {
        listOf(Float.MAX_VALUE, 3.4e38f).forEach { blurRadius ->
            assertThat(shadowBlurOf(blurRadius)).isEqualTo(1000.dp)
        }
    }

    @Test
    fun `non-finite shadow blur radius becomes null`() {
        listOf(Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NaN).forEach { blurRadius ->
            assertThat(shadowBlurOf(blurRadius)).isNull()
        }
    }

    @Test
    fun `oversized container blur is capped at 100`() {
        listOf(3.4e38f, Float.MAX_VALUE).forEach { blur ->
            assertThat(blurOf(blur)).isEqualTo(100f)
        }
    }

    @Test
    fun `container blur keeps zero and in-range values`() {
        // An explicit 0 must stay 0 so a larger breakpoint can switch a smaller breakpoint's blur off.
        assertThat(blurOf(0f)).isEqualTo(0f)
        assertThat(blurOf(12f)).isEqualTo(12f)
        assertThat(blurOf(null)).isNull()
    }

    @Test
    fun `negative container blur becomes zero`() {
        assertThat(blurOf(-1f)).isEqualTo(0f)
    }

    @Test
    fun `non-finite container blur becomes null`() {
        listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY).forEach { blur ->
            assertThat(blurOf(blur)).isNull()
        }
    }

    @Test
    fun `oversized padding and margin are capped at 1000dp`() {
        listOf("131072", "2147483647").forEach { value ->
            assertThat(sides(paddingOf(value))).containsExactly(1000.dp, 1000.dp, 1000.dp, 1000.dp)
            assertThat(sides(marginOf(value))).containsExactly(1000.dp, 1000.dp, 1000.dp, 1000.dp)
        }
    }

    @Test
    fun `oversized two value padding and margin are capped per axis`() {
        // sides order: top, right, bottom, left
        assertThat(sides(paddingOf("8388608 0"))).containsExactly(1000.dp, 0.dp, 1000.dp, 0.dp)
        assertThat(sides(marginOf("8388608 0"))).containsExactly(1000.dp, 0.dp, 1000.dp, 0.dp)
    }

    @Test
    fun `negative padding and margin become zero`() {
        assertThat(sides(paddingOf("-5"))).containsExactly(0.dp, 0.dp, 0.dp, 0.dp)
        assertThat(sides(marginOf("-5"))).containsExactly(0.dp, 0.dp, 0.dp, 0.dp)
    }

    @Test
    fun `in-range padding and margin are preserved`() {
        assertThat(sides(paddingOf("10 20 15 25"))).containsExactly(10.dp, 20.dp, 15.dp, 25.dp)
        assertThat(sides(marginOf("1000"))).containsExactly(1000.dp, 1000.dp, 1000.dp, 1000.dp)
    }

    @Test
    fun `negative offset is preserved`() {
        val result = transformModifier(
            spacingProperties = SpacingStylingProperties(offset = "-5 -10"),
            dimensionProperties = null,
            backgroundProperties = null,
        )
        assertThat(result.offset?.x).isEqualTo((-5).dp)
        assertThat(result.offset?.y).isEqualTo((-10).dp)
    }

    @Test
    fun `negative and oversized gaps are bounded to 0 to 1000`() {
        assertThat(gapOf(-1f)).isEqualTo(0f)
        assertThat(gapOf(-1e6f)).isEqualTo(0f)
        assertThat(gapOf(1e8f)).isEqualTo(1000f)
        assertThat(gapOf(Float.MAX_VALUE)).isEqualTo(1000f)
    }

    @Test
    fun `non-finite gaps become null`() {
        assertThat(gapOf(Float.NaN)).isNull()
        assertThat(gapOf(Float.POSITIVE_INFINITY)).isNull()
        assertThat(gapOf(Float.NEGATIVE_INFINITY)).isNull()
    }

    @Test
    fun `in-range gaps are preserved`() {
        listOf(0f, 8f, 1000f).forEach { gap ->
            assertThat(gapOf(gap)).isEqualTo(gap)
        }
        assertThat(gapOf(null)).isNull()
    }

    @Test
    fun `oversized fixed width and height are capped at 5000`() {
        listOf(1e7f, Float.MAX_VALUE).forEach { value ->
            val result = dimensionOf(value)
            assertThat(result.width).isEqualTo(WidthUiModel.Fixed(5000f))
            assertThat(result.height).isEqualTo(HeightUiModel.Fixed(5000f))
        }
    }

    @Test
    fun `oversized min and max sizes are capped at 5000dp`() {
        assertThat(dimensionOf(1e7f).minMax()).containsExactly(5000.dp, 5000.dp, 5000.dp, 5000.dp)
    }

    @Test
    fun `negative sizes become zero`() {
        val result = dimensionOf(-5f)
        assertThat(result.width).isEqualTo(WidthUiModel.Fixed(0f))
        assertThat(result.height).isEqualTo(HeightUiModel.Fixed(0f))
        assertThat(result.minMax()).containsExactly(0.dp, 0.dp, 0.dp, 0.dp)
    }

    @Test
    fun `in-range sizes are preserved`() {
        listOf(0f, 240f, 5000f).forEach { value ->
            val result = dimensionOf(value)
            assertThat(result.width).isEqualTo(WidthUiModel.Fixed(value))
            assertThat(result.height).isEqualTo(HeightUiModel.Fixed(value))
            assertThat(result.minMax()).containsExactly(value.dp, value.dp, value.dp, value.dp)
        }
    }

    @Test
    fun `non-finite sizes become null`() {
        listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY).forEach { value ->
            val result = dimensionOf(value)
            assertThat(result.width).isNull()
            assertThat(result.height).isNull()
            assertThat(result.minMax()).containsExactly(null, null, null, null)
        }
    }

    @Test
    fun `non-finite border radius becomes null`() {
        listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY).forEach { radius ->
            assertThat(borderRadiusOf(radius)).isNull()
        }
    }

    @Test
    fun `oversized border radius is capped at 5000dp`() {
        listOf(1e7f, Float.MAX_VALUE).forEach { radius ->
            assertThat(borderRadiusOf(radius)).isEqualTo(5000.dp)
        }
    }

    @Test
    fun `negative border radius becomes zero`() {
        listOf(-1f, -1e7f).forEach { radius ->
            assertThat(borderRadiusOf(radius)).isEqualTo(0.dp)
        }
    }

    @Test
    fun `in-range border radius is preserved`() {
        listOf(0f, 12f, 5000f).forEach { radius ->
            assertThat(borderRadiusOf(radius)).isEqualTo(radius.dp)
        }
        assertThat(borderRadiusOf(null)).isNull()
    }

    @Test
    fun `percentage width is preserved`() {
        val result = transformModifier(
            spacingProperties = null,
            dimensionProperties = DimensionStylingProperties(width = DimensionWidthValue.Percentage(50f)),
            backgroundProperties = null,
        )
        assertThat(result.width).isEqualTo(WidthUiModel.Percentage(0.5f))
    }

    private fun transformContainerForWeight(
        block: BasicStateStylingBlock<FlexChildStylingProperties?>,
    ): ImmutableList<StateBlock<ContainerProperties>>? = persistentListOf(block).transformContainer(
        transformFlexChild = { it },
    )

    private fun block(
        defaultWeight: Float?,
        pressedWeight: Float?,
    ): BasicStateStylingBlock<FlexChildStylingProperties?> = BasicStateStylingBlock<FlexChildStylingProperties?>(
        default = FlexChildStylingProperties(defaultWeight, null, null),
        pressed = FlexChildStylingProperties(pressedWeight, null, null),
    )

    private fun shadowBlurOf(blur: Float): Dp? = transformModifier(
        spacingProperties = null,
        dimensionProperties = null,
        backgroundProperties = null,
        borderProperties = null,
        containerProperties = ContainerStylingProperties(shadow = shadow(blur)),
    ).shadowBlurRadius

    private fun borderRadiusOf(radius: Float?): Dp? = transformModifier(
        spacingProperties = null,
        dimensionProperties = null,
        backgroundProperties = null,
        borderProperties = BorderStylingProperties(borderRadius = radius),
    ).borderRadius

    private fun blurOf(blur: Float?): Float? = transformModifier(
        spacingProperties = null,
        dimensionProperties = null,
        backgroundProperties = null,
        borderProperties = null,
        containerProperties = ContainerStylingProperties(blur = blur),
    ).blurRadius

    private fun paddingOf(value: String): PaddingValues? = transformModifier(
        spacingProperties = SpacingStylingProperties(padding = value),
        dimensionProperties = null,
        backgroundProperties = null,
    ).padding

    private fun marginOf(value: String): PaddingValues? = transformModifier(
        spacingProperties = SpacingStylingProperties(margin = value),
        dimensionProperties = null,
        backgroundProperties = null,
    ).margin

    // Order: top, right, bottom, left.
    private fun sides(padding: PaddingValues?): List<Dp> = padding!!.let {
        listOf(
            it.calculateTopPadding(),
            it.calculateRightPadding(LayoutDirection.Ltr),
            it.calculateBottomPadding(),
            it.calculateLeftPadding(LayoutDirection.Ltr),
        )
    }

    // Checks the default and pressed blocks, which share the mapper.
    private fun gapOf(gap: Float?): Float? {
        val block = BasicStateStylingBlock<ContainerStylingProperties?>(
            default = ContainerStylingProperties(gap = gap),
            pressed = ContainerStylingProperties(gap = gap),
        )
        val result = persistentListOf(block).transformContainer(transformContainer = { it })
        assertThat(result?.first()?.pressed?.gap).isEqualTo(result?.first()?.default?.gap)
        return result?.first()?.default?.gap
    }

    // Sets every size field to the same value.
    private fun dimensionOf(value: Float): ModifierProperties = transformModifier(
        spacingProperties = null,
        dimensionProperties = DimensionStylingProperties(
            minWidth = value,
            maxWidth = value,
            width = DimensionWidthValue.Fixed(value),
            minHeight = value,
            maxHeight = value,
            height = DimensionHeightValue.Fixed(value),
        ),
        backgroundProperties = null,
    )

    private fun ModifierProperties.minMax(): List<Dp?> = listOf(minWidth, minHeight, maxWidth, maxHeight)

    private fun shadow(blurRadius: Float) = Shadow(0f, 0f, blurRadius, 0f, ThemeColor(light = "#000000"))

    @Test
    fun `background image consumes one budget slot across breakpoints and pressed states`() {
        val budget = ImageNodeBudget(limit = 1, backgroundLimit = 1)
        val firstBlock = BasicStateStylingBlock<BackgroundStylingProperties?>(
            default = backgroundWithImage("https://example.com/bg-mobile.png"),
            pressed = backgroundWithImage("https://example.com/bg-mobile-pressed.png"),
        )
        val secondBlock = BasicStateStylingBlock<BackgroundStylingProperties?>(
            default = backgroundWithImage("https://example.com/bg-tablet.png"),
            pressed = backgroundWithImage("https://example.com/bg-tablet-pressed.png"),
        )

        val firstResult = persistentListOf(firstBlock, secondBlock).transformModifier(
            transformBackground = { it },
            imageNodeBudget = budget,
        )

        assertThat(budget.backgroundUsed).isEqualTo(1)
        assertThat(budget.used).isEqualTo(0)
        assertThat(firstResult?.get(0)?.default?.backgroundImage?.url?.light).isEqualTo("https://example.com/bg-mobile.png")
        assertThat(firstResult?.get(0)?.pressed?.backgroundImage?.url?.light).isEqualTo("https://example.com/bg-mobile-pressed.png")
        assertThat(firstResult?.get(1)?.default?.backgroundImage?.url?.light).isEqualTo("https://example.com/bg-tablet.png")
        assertThat(firstResult?.get(1)?.pressed?.backgroundImage?.url?.light).isEqualTo("https://example.com/bg-tablet-pressed.png")

        val exhaustedResult = persistentListOf(firstBlock).transformModifier(
            transformBackground = { it },
            imageNodeBudget = budget,
        )

        assertThat(exhaustedResult?.single()?.default?.backgroundImage).isNull()
        assertThat(exhaustedResult?.single()?.pressed?.backgroundImage).isNull()
        assertThat(exhaustedResult?.single()?.default?.backgroundColor?.light).isEqualTo("#ffffff")
    }

    @Test
    fun `blank background image url does not consume image node budget`() {
        val budget = ImageNodeBudget(limit = 1, backgroundLimit = 1)
        val blankBlock = BasicStateStylingBlock<BackgroundStylingProperties?>(default = backgroundWithImage("   "))

        val result = persistentListOf(blankBlock).transformModifier(
            transformBackground = { it },
            imageNodeBudget = budget,
        )

        assertThat(budget.backgroundUsed).isEqualTo(0)
        assertThat(result?.single()?.default?.backgroundImage).isNotNull()
    }

    @Test
    fun `single block transformModifier omits background image when budget is exhausted`() {
        val budget = ImageNodeBudget(limit = 1, backgroundLimit = 0)
        val result = transformModifier(
            spacingProperties = null,
            dimensionProperties = null,
            backgroundProperties = backgroundWithImage("https://example.com/transition-bg.png"),
            imageNodeBudget = budget,
        )

        assertThat(result.backgroundImage).isNull()
        assertThat(result.backgroundColor?.light).isEqualTo("#ffffff")
        assertThat(budget.omittedAnyImage).isTrue()
    }

    private fun backgroundWithImage(url: String): BackgroundStylingProperties {
        val raw =
            """{"backgroundColor":{"light":"#ffffff"},"backgroundImage":{"url":{"light":"$url"},"scaleType":"fit","position":"center"}}"""
        return json.decodeFromString(raw)
    }
}
