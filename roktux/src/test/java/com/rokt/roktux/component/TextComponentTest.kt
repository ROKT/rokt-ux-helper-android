package com.rokt.roktux.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.resolveDefaults
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.core.testutils.annotations.DCUI_COMPONENT_TAG
import com.rokt.core.testutils.annotations.DcuiBreakpoint
import com.rokt.core.testutils.annotations.DcuiConfig
import com.rokt.core.testutils.annotations.DcuiNodeComponentState
import com.rokt.core.testutils.annotations.DcuiNodeJson
import com.rokt.core.testutils.annotations.TestPseudoState
import com.rokt.core.testutils.annotations.WindowSize
import com.rokt.core.testutils.assertion.assertBackgroundColor
import com.rokt.core.testutils.assertion.assertBaselineTextAlign
import com.rokt.core.testutils.assertion.assertFontSize
import com.rokt.core.testutils.assertion.assertFontSizeIsUnspecified
import com.rokt.core.testutils.assertion.assertFontStyle
import com.rokt.core.testutils.assertion.assertFontWeight
import com.rokt.core.testutils.assertion.assertHorizontalTextAlign
import com.rokt.core.testutils.assertion.assertLetterSpacing
import com.rokt.core.testutils.assertion.assertLineHeight
import com.rokt.core.testutils.assertion.assertLineHeightIsUnspecified
import com.rokt.core.testutils.assertion.assertLinkBaselineTextAlign
import com.rokt.core.testutils.assertion.assertLinkFontSize
import com.rokt.core.testutils.assertion.assertLinkFontStyle
import com.rokt.core.testutils.assertion.assertLinkFontWeight
import com.rokt.core.testutils.assertion.assertLinkLetterSpacing
import com.rokt.core.testutils.assertion.assertLinkTextColor
import com.rokt.core.testutils.assertion.assertLinkTextDecoration
import com.rokt.core.testutils.assertion.assertPaddingValues
import com.rokt.core.testutils.assertion.assertTextColor
import com.rokt.core.testutils.assertion.assertTextDecoration
import com.rokt.modelmapper.uimodel.OpenLinks
import com.rokt.modelmapper.utils.MAX_TEXT_FONT_SIZE_SP
import com.rokt.roktux.testutil.BaseDcuiEspressoTest
import com.rokt.roktux.viewmodel.layout.LayoutContract
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.ln

@RunWith(AndroidJUnit4::class)
class TextComponentTest : BaseDcuiEspressoTest() {

    @Test
    @DcuiNodeJson(
        jsonString = """
            {
              "type": "BasicText",
              "node": {
                "value": "Your <u>purchase</u> has unlocked a free trial with Apple TV+."
              }
            }
    """,
    )
    @DcuiConfig(componentTag = "TestTag")
    fun testBasicTextComponentRendering() {
        composeTestRule.onNodeWithTag("TestTag")
            .assertIsDisplayed()
            .assertTextEquals("Your <u>purchase</u> has unlocked a free trial with Apple TV+.")
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/BasicText_with_Padding.json")
    fun testBasicTextWithPadding() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .assertPaddingValues(top = 10, end = 20, bottom = 15, start = 25)
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/BasicText_with_BackgroundColor.json")
    fun testBasicTextComponentWithBackgroundColor() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertBackgroundColor("#d51a1a")
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/BasicText_with_FixedDimension.json")
    fun testBasicTextComponentWithFixedDimensions() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertTextEquals("ORDER NUMBER: UK171359906")
            .assertHeightIsEqualTo(100.dp)
            .assertWidthIsEqualTo(200.dp)
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/BasicText_with_FixedDimension.json")
    @DcuiConfig(windowSize = WindowSize(500, 500), isDarkModeEnabled = true)
    @DcuiNodeComponentState(breakpoints = [DcuiBreakpoint("Landscape", 500)])
    fun testBasicTextComponentBreakpointWithFixedDimensions() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertTextEquals("ORDER NUMBER: UK171359906")
            .assertHeightIsEqualTo(300.dp)
            .assertWidthIsEqualTo(200.dp)
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/BasicText_with_States_Breakpoint.json")
    @DcuiConfig(
        windowSize = WindowSize(500, 500),
        isDarkModeEnabled = true,
        pseudoState = TestPseudoState(isPressed = true),
    )
    @DcuiNodeComponentState(breakpoints = [DcuiBreakpoint("Landscape", 500)])
    fun testBasicTextComponentWithStatesAndBreakpoint() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG, useUnmergedTree = true)
            .assertTextEquals("ORDER NUMBER: UK171359906")
            .assertHeightIsEqualTo(190.dp)
            .assertWidthIsEqualTo(270.dp)
            .assertPaddingValues(top = 10, end = 20, bottom = 15, start = 25)
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/BasicText_with_Margin.json")
    fun testBasicTextWithMargin() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertPaddingValues(top = 10, end = 20, bottom = 15, start = 25)
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/BasicText_with_Margin.json")
    @DcuiConfig(windowSize = WindowSize(800, 500), isDarkModeEnabled = true)
    @DcuiNodeComponentState(breakpoints = [DcuiBreakpoint("Landscape", 500), DcuiBreakpoint("Desktop", 800)])
    fun testBasicTextBreakpointWithMargin() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertPaddingValues(top = 2, end = 4, bottom = 8, start = 16)
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/BasicText_with_BackgroundColor.json")
    @DcuiConfig(windowSize = WindowSize(500, 500))
    @DcuiNodeComponentState(breakpoints = [DcuiBreakpoint("Landscape", 500)])
    fun testBasicTextComponentBreakpointWithBackgroundColor() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertBackgroundColor("#ababab")
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/RichText_with_FontStyles.json")
    @DcuiConfig(componentTag = "TestTag")
    fun testRichTextComponentRenderingWithFontProperties() {
        composeTestRule.onNodeWithTag("TestTag")
            .assertIsDisplayed()
            .assertFontSize(16)
            .assertFontWeight(400)
            .assertLineHeight(19)
            .assertLetterSpacing(4)
            .assertHorizontalTextAlign(TextAlign.Right)
            .assertBaselineTextAlign(BaselineShift.Superscript)
            .assertTextDecoration(TextDecoration.Underline)
            .assertFontStyle(FontStyle.Italic)
            .assertTextColor("#FF3700B3")
            .assertTextEquals("ORDER NUMBER: UK171359906")
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/RichText_with_FontStyles.json")
    @DcuiConfig(componentTag = "TestTag", windowSize = WindowSize(500, 500))
    @DcuiNodeComponentState(breakpoints = [DcuiBreakpoint("Landscape", 500)])
    fun testRichTextComponentBreakpointRenderingWithFontProperties() {
        composeTestRule.onNodeWithTag("TestTag")
            .assertIsDisplayed()
            .assertFontSize(20)
            .assertFontWeight(400)
            .assertLineHeight(20)
            .assertLetterSpacing(5)
            .assertHorizontalTextAlign(TextAlign.Right)
            .assertBaselineTextAlign(BaselineShift.Superscript)
            .assertTextDecoration(TextDecoration.Underline)
            .assertFontStyle(FontStyle.Italic)
            .assertTextColor("#FFABABAB")
            .assertTextEquals("ORDER NUMBER: UK171359906")
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/RichText_with_FontStyles.json")
    @DcuiConfig(componentTag = "TestTag", pseudoState = TestPseudoState(isPressed = true))
    fun testRichTextComponentRenderingInPressedStateWithFontProperties() {
        composeTestRule.onNodeWithTag("TestTag")
            .assertIsDisplayed()
            .assertFontSize(18)
            .assertFontWeight(500)
            .assertLineHeight(20)
            .assertLetterSpacing(5)
            .assertHorizontalTextAlign(TextAlign.Left)
            .assertBaselineTextAlign(BaselineShift.Subscript)
            .assertTextDecoration(TextDecoration.LineThrough)
            .assertFontStyle(FontStyle.Italic)
            .assertTextColor("#FF4400B3")
            .assertTextEquals("ORDER NUMBER: UK171359906")
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/BasicText_with_NegativeLineHeight.json")
    fun testBasicTextComponentWithNegativeLineHeightFallsBackToDefault() {
        // A negative lineHeight is not a valid text style value. Rendering it directly used to
        // fail during text layout, so it should be treated the same as an absent/unspecified
        // lineHeight instead of being passed through.
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertTextEquals("Test")
            .assertLineHeightIsUnspecified()
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/BasicText_with_NegativeFontSize.json")
    fun testBasicTextComponentWithNegativeFontSizeFallsBackToDefault() {
        // A negative fontSize is not a valid text style value, the same malformed-value class
        // that used to fail during text layout for lineHeight. It should fall back to
        // unspecified instead of being passed through to text layout.
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertTextEquals("Test")
            .assertFontSizeIsUnspecified()
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/BasicText_with_NegativeLetterSpacing.json")
    fun testBasicTextComponentWithNegativeLetterSpacingIsPreserved() {
        // Unlike fontSize/lineHeight, a negative letterSpacing is a legitimate value (condensed
        // text) and must not be treated as malformed or coerced to unspecified.
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertTextEquals("Test")
            .assertLetterSpacing(-2)
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/BasicText_with_ZeroLineLimit.json")
    fun testBasicTextComponentWithZeroLineLimitRenders() {
        // A lineLimit of zero is not a valid line count. It should mean "no limit" instead of
        // being passed through to text layout, which requires a positive maximum line count.
        composeTestRule.onNodeWithText("Hello").assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/RichText_with_NegativeLineLimit.json")
    fun testRichTextComponentWithNegativeLineLimitRenders() {
        // A negative lineLimit is treated the same as zero: no line limit.
        composeTestRule.onNodeWithText("Hello").assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/BasicText_with_ZeroLineLimit_Transition.json")
    fun testBasicTextComponentWithZeroLineLimitInConditionalTransitionRenders() {
        // The same value set through a conditional transition is clamped the same way.
        composeTestRule.onNodeWithText("Hello").assertIsDisplayed()
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/BasicText_with_TextColor.json")
    @DcuiConfig(isDarkModeEnabled = true)
    fun testBasicTextComponentWithDarkModeTextColor() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertTextColor("#0000ff")
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/BasicText_with_TextColor.json")
    @DcuiConfig(isDarkModeEnabled = false)
    fun testBasicTextComponentWithLightModeTextColor() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertTextColor("#ff0000")
    }

    @Test
    @DcuiNodeJson(
        jsonString = """
            {
              "type": "BasicText",
              "node": {
                "value": "Offers %^STATE.IndicatorPosition^% of %^STATE.TotalOffers^%"
              }
            }
        """,
    )
    @DcuiNodeComponentState(currentOffer = 1, totalOffer = 6)
    fun testBasicTextStateValueWithEvenOffersAndTwoViewableItems() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertTextEquals("Offers 2 of 6")
    }

    @Test
    @DcuiNodeJson(
        jsonString = """
            {
              "type": "BasicText",
              "node": {
                "value": "%^STATE.TotalOffers^%"
              }
            }
        """,
    )
    @DcuiNodeComponentState(totalOffer = 6)
    fun testBasicTextStateValueOnlyTotalOffers() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertTextEquals("6")
    }

    @Test
    @DcuiNodeJson(
        jsonString = """
        {
          "type": "RichText",
          "node": {
            "value": "<a href='https://rokt.com'>Click here</a>"
          }
        }
    """,
    )
    fun testRichTextComponentWithHyperLink() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertTextEquals("Click here")
            .assertIsDisplayed()
            .performTouchInput { click(position = centerLeft) }

        Assert.assertTrue(
            getCapturedEvents().any { e ->
                e.equals(
                    LayoutContract.LayoutEvent.UrlSelected(
                        "https://rokt.com",
                        OpenLinks.Externally,
                    ),
                )
            },
        )
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/RichText_with_link_styles.json")
    fun testRichTextComponentLinkStyleWithHyperLink() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertTextEquals("CLICK HERE")
            .assertLinkFontSize(16)
            .assertLinkTextColor("#FF3700B3")
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/RichText_with_text_transformation.json")
    fun testRichTextComponentTextTransformation() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertTextEquals("Powered By ROKT - PRIVACY POLICY")
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/RichText_with_text_transformation.json")
    fun testRichTextComponentLinkClickEvent() {
        // Click on 'ROKT' link
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertExists()
            .performTouchInput { click(position = Offset(10f, 10f)) }

        Assert.assertTrue(
            getCapturedEvents().any { e ->
                e.equals(
                    LayoutContract.LayoutEvent.UrlSelected(
                        "https://rokt.com",
                        OpenLinks.Externally,
                    ),
                )
            },
        )

        // Click on 'PRIVACY POLICY' link
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertExists()
            .performTouchInput { click(position = centerRight) }

        Assert.assertTrue(
            getCapturedEvents().any { e ->
                e.equals(
                    LayoutContract.LayoutEvent.UrlSelected(
                        "https://rokt.com/privacy-policy/",
                        OpenLinks.Externally,
                    ),
                )
            },
        )
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/RichText_with_link_styles_with_states.json")
    @DcuiConfig(componentTag = "TestTag", pseudoState = TestPseudoState(isPressed = true))
    fun testRichTextComponentRenderingLinkStyleInPressedState() {
        composeTestRule.onNodeWithTag("TestTag")
            .assertIsDisplayed()
            .assertLinkFontSize(12)
            .assertLinkFontWeight(100)
            .assertLinkLetterSpacing(11)
            .assertLinkBaselineTextAlign(BaselineShift.None)
            .assertLinkTextDecoration(TextDecoration.LineThrough)
            .assertLinkFontStyle(FontStyle.Italic)
            .assertLinkTextColor("#FF4900B1")
            .assertTextEquals("Click here")
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/RichText_with_link_capitalize_transform.json")
    fun testRichTextComponentLinkTransformCapitalize() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertTextEquals("Click Here")
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/RichText_with_link_lowercase_transform.json")
    fun testRichTextComponentLinkTransformLowerCase() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertTextEquals("click here")
    }

    @Test
    @DcuiNodeJson(
        jsonString = """
            {
              "type": "BasicText",
              "node": {
                "value": "Current offer position is %^STATE.IndicatorPosition^%"
              }
            }
        """,
    )
    @DcuiNodeComponentState(currentOffer = 2, totalOffer = 6)
    fun testBasicTextStateValueCurrentOffer() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertTextEquals("Current offer position is 3")
    }

    @Test
    @DcuiNodeJson(
        jsonString = """
            {
              "type": "BasicText",
              "node": {
                "value": "%^STATE.IndicatorPosition^%"
              }
            }
        """,
    )
    @DcuiNodeComponentState(currentOffer = 2, totalOffer = 6)
    fun testBasicTextStateValueOnlyCurrentOffer() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertTextEquals("3")
    }

    @Test
    @DcuiNodeJson(
        jsonString = """
            {
              "type": "BasicText",
              "node": {
                "value": "Offers %^STATE.IndicatorPosition^% of %^STATE.TotalOffers^%"
              }
            }
        """,
    )
    @DcuiNodeComponentState(currentOffer = 0, totalOffer = 5)
    fun testBasicTextStateValueWithTotalAndCurrentOffer() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertTextEquals("Offers 1 of 5")
    }

    @Test
    @DcuiNodeJson(
        jsonString = """
            {
              "type": "BasicText",
              "node": {
                "value": "Offers %^STATE.IndicatorPosition^% of %^STATE.TotalOffers^%"
              }
            }
        """,
    )
    @DcuiNodeComponentState(currentOffer = 0, totalOffer = 6, viewableItems = [2])
    fun testBasicTextStateValueWithOddOffersAndTwoViewableItems() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertTextEquals("Offers 1 of 3")
    }

    @Test
    @DcuiNodeJson(
        jsonString = """
            {
              "type": "RichText",
              "node": {
                "value": "Try <big>big</big>, <small>small</small> and <h1>heading</h1> sizing"
              }
            }
        """,
    )
    fun testRichTextRelativeSizeTagsScaleFromDefaultFontSize() {
        val defaultFontSizeSp = resolveDefaults(TextStyle.Default, LayoutDirection.Ltr).fontSize.value
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertRelativeFontSizesScaleAroundBase(baseFontSizeSp = defaultFontSizeSp)
    }

    @Test
    @DcuiNodeJson(
        jsonString = """{"type": "RichText", "node": {"value": "A <small>small <small>smaller</small> small</small> B"}}""",
    )
    fun testRichTextNestedSmallTagsScaleAndRestoreDefaultFontSize() {
        val defaultFontSizeSp = resolveDefaults(TextStyle.Default, LayoutDirection.Ltr).fontSize.value
        val smallSizeSp = defaultFontSizeSp * 0.8f
        val spans = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .getAbsoluteFontSizeSpans()
        Assert.assertEquals(listOf(2 to 8, 8 to 15, 15 to 21), spans.map { it.start to it.end })
        Assert.assertEquals(smallSizeSp, spans[0].item.fontSize.value, 0.01f)
        Assert.assertEquals(smallSizeSp * 0.8f, spans[1].item.fontSize.value, 0.01f)
        Assert.assertEquals(smallSizeSp, spans[2].item.fontSize.value, 0.01f)
    }

    @Test
    @DcuiNodeJson(
        jsonString = """{"type": "RichText", "node": {"value": "A <big>outer <big><big><big><big><big><big><big><big><big><big><big><big><big><big>capped</big></big></big></big></big></big></big></big></big></big></big></big></big></big> outer</big> B"}}""",
    )
    fun testRichTextNestedBigTagsCapAtMaxAndRestoreDefaultFontSize() {
        val defaultFontSizeSp = resolveDefaults(TextStyle.Default, LayoutDirection.Ltr).fontSize.value
        val bigSizeSp = defaultFontSizeSp * 1.25f
        val spans = composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .getAbsoluteFontSizeSpans()
        Assert.assertEquals(listOf(2 to 8, 8 to 14, 14 to 20), spans.map { it.start to it.end })
        Assert.assertEquals(bigSizeSp, spans[0].item.fontSize.value, 0.01f)
        Assert.assertEquals(MAX_TEXT_FONT_SIZE_SP, spans[1].item.fontSize.value, 0.01f)
        Assert.assertEquals(bigSizeSp, spans[2].item.fontSize.value, 0.01f)
    }

    @Test
    fun testDefaultRelativeFontSizeCapsAtMaxFontSize() {
        val defaultFontSizeSp = resolveDefaults(TextStyle.Default, LayoutDirection.Ltr).fontSize.value
        val beyondCeiling = 2.0 * MAX_TEXT_FONT_SIZE_SP / defaultFontSizeSp
        Assert.assertEquals(MAX_TEXT_FONT_SIZE_SP.sp, resolveDefaultRelativeFontSize(ln(beyondCeiling)))
    }

    @Test
    @DcuiNodeJson(jsonFile = "TextComponent/RichText_with_relative_size_tags.json")
    fun testRichTextRelativeSizeTagsScaleFromExplicitBaseFontSize() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertRelativeFontSizesScaleAroundBase(baseFontSizeSp = 16f)
    }

    @Test
    @DcuiNodeJson(
        jsonString = """
            {
              "type": "RichText",
              "node": {
                "value": "Try <small>small</small> and <h1>heading</h1> sizing",
                "styles": {
                  "elements": {
                    "own": [
                      {
                        "default": {
                          "text": {
                            "fontSize": 256
                          }
                        }
                      }
                    ]
                  }
                }
              }
            }
        """,
    )
    fun testRichTextRelativeSizeTagsCapAtMaxFontSize() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertRelativeFontSizesRespectCeiling(baseFontSizeSp = MAX_TEXT_FONT_SIZE_SP)
    }

    @Test
    fun testBoundTextMaxLinesCapsLineCountWithinScrollContentCeiling() {
        val ceilingAt4x = boundTextMaxLines(
            requestedLineLimit = Int.MAX_VALUE,
            lineHeightSp = 512f,
            fontSizeSp = 16f,
            density = 4f,
            fontScale = 1f,
        )
        Assert.assertEquals(MAX_SCROLL_CONTENT_PX / 2048, ceilingAt4x)
        Assert.assertTrue(ceilingAt4x.toLong() * 2048L <= MAX_SCROLL_CONTENT_PX.toLong())

        Assert.assertEquals(
            ceilingAt4x,
            boundTextMaxLines(
                requestedLineLimit = 0,
                lineHeightSp = 512f,
                fontSizeSp = 16f,
                density = 4f,
                fontScale = 1f,
            ),
        )
        Assert.assertEquals(
            ceilingAt4x,
            boundTextMaxLines(
                requestedLineLimit = -5,
                lineHeightSp = 512f,
                fontSizeSp = 16f,
                density = 4f,
                fontScale = 1f,
            ),
        )
        Assert.assertEquals(
            ceilingAt4x,
            boundTextMaxLines(
                requestedLineLimit = 10_000,
                lineHeightSp = 512f,
                fontSizeSp = 16f,
                density = 4f,
                fontScale = 1f,
            ),
        )
        Assert.assertEquals(
            3,
            boundTextMaxLines(
                requestedLineLimit = 3,
                lineHeightSp = 512f,
                fontSizeSp = 16f,
                density = 4f,
                fontScale = 1f,
            ),
        )

        val ceilingWithFontScale = boundTextMaxLines(
            requestedLineLimit = Int.MAX_VALUE,
            lineHeightSp = 512f,
            fontSizeSp = 16f,
            density = 4f,
            fontScale = 2f,
        )
        Assert.assertEquals(MAX_SCROLL_CONTENT_PX / 4096, ceilingWithFontScale)
        Assert.assertTrue(ceilingWithFontScale < ceilingAt4x)

        val ceilingFromFontSizeOnly = boundTextMaxLines(
            requestedLineLimit = Int.MAX_VALUE,
            lineHeightSp = null,
            fontSizeSp = 256f,
            density = 4f,
            fontScale = 1f,
        )
        Assert.assertEquals(MAX_SCROLL_CONTENT_PX / 2048, ceilingFromFontSizeOnly)

        val floorAtExtremeScale = boundTextMaxLines(
            requestedLineLimit = Int.MAX_VALUE,
            lineHeightSp = 512f,
            fontSizeSp = 256f,
            density = 10_000f,
            fontScale = 10_000f,
        )
        Assert.assertEquals(1, floorAtExtremeScale)

        val fallbackOnInvalidScale = boundTextMaxLines(
            requestedLineLimit = Int.MAX_VALUE,
            lineHeightSp = 512f,
            fontSizeSp = 16f,
            density = Float.NaN,
            fontScale = -1f,
        )
        Assert.assertEquals(MAX_SCROLL_CONTENT_PX / 512, fallbackOnInvalidScale)

        val roundedFractionalLineHeight = boundTextMaxLines(
            requestedLineLimit = Int.MAX_VALUE,
            lineHeightSp = 23f,
            fontSizeSp = 10f,
            density = 2.75f,
            fontScale = 1f,
        )
        Assert.assertEquals(MAX_SCROLL_CONTENT_PX / 64, roundedFractionalLineHeight)

        val nestedBaselineShiftCeiling = boundTextMaxLines(
            requestedLineLimit = Int.MAX_VALUE,
            lineHeightSp = null,
            fontSizeSp = 256f,
            density = 4f,
            fontScale = 1f,
            baselineShiftDepth = 15,
        )
        Assert.assertEquals(MAX_SCROLL_CONTENT_PX / 9216, nestedBaselineShiftCeiling)
        Assert.assertEquals(
            ceilingFromFontSizeOnly,
            boundTextMaxLines(
                requestedLineLimit = Int.MAX_VALUE,
                lineHeightSp = null,
                fontSizeSp = 256f,
                density = 4f,
                fontScale = 1f,
                baselineShiftDepth = 1,
            ),
        )
    }

    @Test
    fun testMaxBaselineShiftDepthCountsOverlappingShifts() {
        val nested = AnnotatedString(
            text = "ab",
            spanStyles = listOf(
                AnnotatedString.Range(SpanStyle(baselineShift = BaselineShift.Superscript), 0, 2),
                AnnotatedString.Range(SpanStyle(baselineShift = BaselineShift.Superscript), 0, 1),
                AnnotatedString.Range(SpanStyle(baselineShift = BaselineShift.Superscript), 1, 2),
            ),
        )
        val bothDirections = AnnotatedString(
            text = "ab",
            spanStyles = listOf(
                AnnotatedString.Range(SpanStyle(baselineShift = BaselineShift.Superscript), 0, 1),
                AnnotatedString.Range(SpanStyle(baselineShift = BaselineShift.Superscript), 0, 1),
                AnnotatedString.Range(SpanStyle(baselineShift = BaselineShift.Subscript), 1, 2),
                AnnotatedString.Range(SpanStyle(baselineShift = BaselineShift.Subscript), 1, 2),
            ),
        )
        Assert.assertEquals(2, maxBaselineShiftDepth(nested))
        Assert.assertEquals(4, maxBaselineShiftDepth(bothDirections))
        Assert.assertEquals(0, maxBaselineShiftDepth(AnnotatedString("plain")))
    }

    @Test
    @DcuiNodeJson(
        jsonString = """
            {
              "type": "BasicText",
              "node": {
                "value": "Line 1\nLine 2\nLine 3\nLine 4",
                "styles": {
                  "elements": {
                    "own": [
                      {
                        "default": {
                          "text": {
                            "fontSize": 16,
                            "lineHeight": 24,
                            "lineLimit": 2
                          }
                        }
                      }
                    ]
                  }
                }
              }
            }
        """,
    )
    fun testBasicTextPreservesExplicitSmallLineLimit() {
        val textLayoutResults = mutableListOf<TextLayoutResult>()
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.GetTextLayoutResult)
            ?.action
            ?.invoke(textLayoutResults)
        Assert.assertTrue("Expected text layout result", textLayoutResults.isNotEmpty())
        Assert.assertEquals(2, textLayoutResults[0].lineCount)
    }

    @Test
    @DcuiNodeJson(
        jsonString = """{"type": "RichText", "node": {"value": "Offer copy. <a href='https://example.com/terms'>Terms</a>"}}""",
    )
    fun `rich text with links is one screen reader stop, so it keeps its place in the reading order`() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assert(SemanticsMatcher("merges its descendants") { it.config.isMergingSemanticsOfDescendants })
    }
}

private fun SemanticsNodeInteraction.getAbsoluteFontSizeSpans(): List<AnnotatedString.Range<SpanStyle>> {
    val textLayoutResults = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(textLayoutResults)
    val annotatedString = textLayoutResults.getOrNull(0)?.layoutInput?.text ?: return emptyList()
    return annotatedString.spanStyles
        .sortedBy { it.start }
        .filter { it.item.fontSize.isSpecified }
        .onEach { range ->
            val fontSize = range.item.fontSize
            Assert.assertTrue("Expected an absolute span font size, got $fontSize", fontSize.isSp)
            Assert.assertTrue("Expected a bounded span font size, got $fontSize", fontSize.value in 0f..MAX_TEXT_FONT_SIZE_SP)
        }
}

private fun SemanticsNodeInteraction.getRelativeSizeSpanFontSizesSp(): List<Float> = getAbsoluteFontSizeSpans().map { it.item.fontSize.value }

private fun SemanticsNodeInteraction.assertRelativeFontSizesScaleAroundBase(
    baseFontSizeSp: Float,
): SemanticsNodeInteraction {
    val spanFontSizes = getRelativeSizeSpanFontSizesSp()
    Assert.assertTrue("Expected 3 relative-size spans, got $spanFontSizes", spanFontSizes.size == 3)
    val (big, small, heading) = spanFontSizes
    Assert.assertEquals("<big> should use Android's scale factor", baseFontSizeSp * 1.25f, big, 0.01f)
    Assert.assertEquals("<small> should use Android's scale factor", baseFontSizeSp * 0.8f, small, 0.01f)
    Assert.assertEquals("<h1> should use Android's scale factor", baseFontSizeSp * 1.5f, heading, 0.01f)
    return this
}

private fun SemanticsNodeInteraction.assertRelativeFontSizesRespectCeiling(
    baseFontSizeSp: Float,
): SemanticsNodeInteraction {
    val spanFontSizes = getRelativeSizeSpanFontSizesSp()
    Assert.assertTrue("Expected 2 relative-size spans, got $spanFontSizes", spanFontSizes.size == 2)
    val (small, heading) = spanFontSizes
    Assert.assertTrue("<small> ($small) should render smaller than the base font size ($baseFontSizeSp)", small < baseFontSizeSp)
    Assert.assertEquals("<h1> ($heading) should be capped at $baseFontSizeSp", baseFontSizeSp, heading, 0f)
    return this
}
