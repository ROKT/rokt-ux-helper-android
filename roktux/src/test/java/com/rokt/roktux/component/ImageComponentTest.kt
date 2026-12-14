package com.rokt.roktux.component

import android.graphics.Bitmap
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.rokt.core.testutils.annotations.DCUI_COMPONENT_TAG
import com.rokt.core.testutils.annotations.DcuiConfig
import com.rokt.core.testutils.annotations.DcuiNodeJson
import com.rokt.core.testutils.assertion.assertBackgroundColor
import com.rokt.core.testutils.assertion.assertHeightFit
import com.rokt.core.testutils.assertion.assertHeightWithPercentage
import com.rokt.core.testutils.assertion.assertOffsetValues
import com.rokt.core.testutils.assertion.assertPaddingValues
import com.rokt.core.testutils.assertion.assertWidthFit
import com.rokt.core.testutils.assertion.assertWidthWithPercentage
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.roktux.di.layout.LayoutComponent
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.testutil.BaseDcuiEspressoTest
import com.rokt.roktux.viewmodel.layout.OfferUiState
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageComponentTest : BaseDcuiEspressoTest() {

    @Test
    @DcuiNodeJson(jsonFile = "ImageComponent/Image_with_FixedDimension.json")
    fun testImageComponentWithFixedDimensions() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertHeightIsEqualTo(100.dp)
            .assertWidthIsEqualTo(200.dp)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ImageComponent/Image_with_FitDimension.json")
    fun testImageComponentWithFitDimensions() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertWidthFit()
            .assertHeightFit()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ImageComponent/Image_with_PercentageDimension.json")
    fun testImageComponentWithPercentageDimensions() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertWidthWithPercentage(80)
            .assertHeightWithPercentage(30)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ImageComponent/Image_with_Padding.json")
    fun testImageComponentWithPadding() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertPaddingValues(top = 5, end = 10, bottom = 15, start = 20)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ImageComponent/Image_with_Margin.json")
    fun testImageComponentWithMargin() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertPaddingValues(top = 5, end = 10, bottom = 15, start = 20)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ImageComponent/Image_with_Offset.json")
    fun testImageComponentWithOffset() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertOffsetValues(x = 10, y = 20)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ImageComponent/Image_with_BackgroundColor.json")
    fun testImageComponentWithBackgroundColor() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertBackgroundColor("#1a2b3c")
    }

    @Test
    @DcuiNodeJson(jsonFile = "ImageComponent/Image_with_AltText.json")
    fun testImageComponentAltText() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertContentDescriptionEquals("alternative text")
    }

    @Test
    @DcuiNodeJson(jsonFile = "ImageComponent/Image_with_AltText_empty.json")
    fun testImageComponentAltTextEmpty() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assert(
                SemanticsMatcher(
                    "contentDescription is empty",
                ) {
                    it.layoutInfo.getModifierInfo().any { modifierInfo ->
                        modifierInfo.modifier.javaClass.name.contains("AppendedSemantics")
                    }
                },
            )
    }

    @Ignore("Until dark mode")
    @Test
    @DcuiNodeJson(jsonFile = "ImageComponent/Image_with_BackgroundColor.json")
    @DcuiConfig(isDarkModeEnabled = true)
    fun testImageComponentWithBackgroundColorInDarkMode() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertBackgroundColor("#FF3700B4")
    }

    @Test
    @DcuiNodeJson(jsonFile = "ImageComponent/Image_with_validPNG_DataUri.json")
    fun testImageComponentWithValidPNGDataUri() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertHeightIsEqualTo(100.dp)
            .assertWidthIsEqualTo(100.dp)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ImageComponent/Image_with_validJPEG_DataUri.json")
    fun testImageComponentWithValidJPEGDataUri() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertHeightIsEqualTo(100.dp)
            .assertWidthIsEqualTo(100.dp)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ImageComponent/Image_with_validSVG_DataUri.json")
    fun testImageComponentWithValidSVGDataUri() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertHeightIsEqualTo(100.dp)
            .assertWidthIsEqualTo(100.dp)
    }

    @Test
    @DcuiNodeJson(jsonFile = "ImageComponent/Image_with_invalid_DataUri.json")
    @Ignore("Temporarily ignoring")
    fun testImageComponentWithInvalidDataUri() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertDoesNotExist()
    }

    @Test
    @DcuiNodeJson(jsonFile = "ImageComponent/Image_with_validSVG_DataUri.json")
    @DcuiConfig(isDarkModeEnabled = true)
    @Ignore("Temporarily ignoring")
    fun testImageComponentWithInvalidDataUriInDarkMode() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertDoesNotExist()
    }

    @Test
    fun testImageComponentWithExtremeSampledScaleInScrollableColumnDoesNotCrash() {
        val bitmap = Bitmap.createBitmap(1024, 512, Bitmap.Config.ARGB_8888)
        val layoutComponent = sampledImageLayoutComponent(bitmap = bitmap, intrinsicMaxEdge = 600_000)
        var measuredSize = IntSize.Zero
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Column(
                    modifier = Modifier
                        .size(200.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    ImageComponent(ModifierFactory()).Render(
                        model = cropImageModel("https://example.com/extreme-vertical.png"),
                        modifier = Modifier.onGloballyPositioned { measuredSize = it.size },
                        isPressed = false,
                        offerState = emptyOfferState(),
                        isDarkModeEnabled = false,
                        breakpointIndex = 0,
                        onEventSent = {},
                    )
                }
            }
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            measuredSize.height > 512
        }
        composeTestRule.runOnIdle {
            assertTrue(measuredSize.width in 1..COMPOSE_CONSTRAINTS_XLARGE_MAX)
            assertTrue(measuredSize.height in 513..COMPOSE_CONSTRAINTS_XLARGE_MAX)
            Constraints.fixed(measuredSize.width, measuredSize.height)
        }
    }

    @Test
    fun testImageComponentWithExtremeSampledScaleInNestedScrollableRowAndColumnDoesNotCrash() {
        val bitmap = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888)
        val layoutComponent = sampledImageLayoutComponent(bitmap = bitmap, intrinsicMaxEdge = 300_000)
        var measuredSize = IntSize.Zero
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Column(
                    modifier = Modifier
                        .size(200.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    ) {
                        ImageComponent(ModifierFactory()).Render(
                            model = cropImageModel("https://example.com/extreme-dual-axis.png"),
                            modifier = Modifier.onGloballyPositioned { measuredSize = it.size },
                            isPressed = false,
                            offerState = emptyOfferState(),
                            isDarkModeEnabled = false,
                            breakpointIndex = 0,
                            onEventSent = {},
                        )
                    }
                }
            }
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            measuredSize.width > 1024 && measuredSize.height > 1024
        }
        composeTestRule.runOnIdle {
            assertTrue(measuredSize.width in 1025..COMPOSE_CONSTRAINTS_XLARGE_MAX)
            assertTrue(measuredSize.height in 1025..COMPOSE_CONSTRAINTS_XLARGE_MAX)
            Constraints.fixed(measuredSize.width, measuredSize.height)
        }
    }

    private fun sampledImageLayoutComponent(bitmap: Bitmap, intrinsicMaxEdge: Int): LayoutComponent {
        val loader = mockk<ImageLoader>(relaxed = true) {
            every { defaults } returns ImageRequest.Defaults()
            coEvery { execute(any()) } coAnswers {
                val request = firstArg<ImageRequest>()
                val decoded = attachSampledDecodeScale(
                    intrinsicMaxEdge = intrinsicMaxEdge,
                    decoded = DecodeResult(image = bitmap.asImage(), isSampled = true),
                )
                SuccessResult(image = decoded.image, request = request, isSampled = true)
            }
        }
        return LayoutComponent(
            experienceResponse = "",
            parsedExperienceResponse = null,
            location = "",
            startTimeStamp = 0L,
            onUxEvent = {},
            onPlatformEvent = {},
            onViewStateChange = {},
            imageLoader = loader,
            handleUrlByApp = true,
            currentOffer = 0,
            customStates = emptyMap(),
            offerCustomStates = emptyMap(),
            domainStates = emptyMap(),
            edgeToEdgeDisplay = false,
            mainDispatcher = Dispatchers.Main,
            ioDispatcher = Dispatchers.IO,
        )
    }

    private fun cropImageModel(url: String) = LayoutSchemaUiModel.ImageUiModel(
        ownModifiers = null,
        containerProperties = null,
        conditionalTransitionModifiers = null,
        lightUrl = url,
        darkUrl = null,
        title = null,
        scaleType = ContentScale.None,
        alt = null,
    )

    private fun emptyOfferState() = OfferUiState(
        currentOfferIndex = 0,
        lastOfferIndex = 0,
        viewableItems = 1,
        creativeCopy = persistentMapOf(),
        breakpoints = persistentMapOf("default" to 0),
        customState = persistentMapOf(),
    )
}
