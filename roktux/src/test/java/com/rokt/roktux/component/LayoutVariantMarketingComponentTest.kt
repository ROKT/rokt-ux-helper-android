package com.rokt.roktux.component

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.roktux.RoktLayout
import com.rokt.roktux.RoktUxConfig
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class LayoutVariantMarketingComponentTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `nested LayoutVariantMarketingComponent stops at depth guard without rendering`() {
        val component = LayoutVariantMarketingComponent(LayoutUiModelFactory())

        composeTestRule.setContent {
            CompositionLocalProvider(LocalMarketingRenderDepth provides 1) {
                component.Render(
                    model = LayoutSchemaUiModel.MarketingUiModel(),
                    modifier = Modifier,
                    isPressed = false,
                    offerState = OfferUiState(
                        currentOfferIndex = 0,
                        lastOfferIndex = 0,
                        viewableItems = 1,
                        creativeCopy = persistentMapOf(),
                        breakpoints = persistentMapOf(),
                        customState = persistentMapOf(),
                    ),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
            BasicText("outer-sentinel")
        }

        composeTestRule.onNodeWithText("outer-sentinel").assertIsDisplayed()
    }

    @Test
    fun `active offer cycle guard blocks re-entrant LayoutVariantMarketingComponent render`() {
        val component = LayoutVariantMarketingComponent(LayoutUiModelFactory())

        composeTestRule.setContent {
            CompositionLocalProvider(LocalActiveMarketingOffers provides setOf(2)) {
                component.Render(
                    model = LayoutSchemaUiModel.MarketingUiModel(),
                    modifier = Modifier,
                    isPressed = false,
                    offerState = OfferUiState(
                        currentOfferIndex = 2,
                        lastOfferIndex = 3,
                        viewableItems = 1,
                        creativeCopy = persistentMapOf(),
                        breakpoints = persistentMapOf(),
                        customState = persistentMapOf(),
                    ),
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                    onEventSent = {},
                )
            }
            BasicText("cycle-sentinel")
        }

        composeTestRule.onNodeWithText("cycle-sentinel").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "xxxhdpi")
    fun `stretch-aligned row with oversized marketing offer content does not crash`() {
        val stackedTallBoxes = (1..16).joinToString(",") {
            """
            {
              "type": "ZStack",
              "node": {
                "children": [],
                "styles": {
                  "elements": {
                    "own": [
                      {
                        "default": {
                          "dimension": {
                            "width": { "type": "fixed", "value": 40 },
                            "height": { "type": "fixed", "value": 5000 }
                          }
                        }
                      }
                    ]
                  }
                }
              }
            }
            """.trimIndent()
        }
        val offerLayoutJson = """
            {
              "type": "Column",
              "node": {
                "styles": {
                  "elements": {
                    "own": [
                      {
                        "default": {
                          "border": {
                            "borderColor": { "light": "#1a5fb4" },
                            "borderStyle": "solid",
                            "borderWidth": "1",
                            "borderRadius": 6
                          }
                        }
                      }
                    ]
                  }
                },
                "children": [
                  {
                    "type": "BasicText",
                    "node": {
                      "value": "stretch-marketing-rendered"
                    }
                  },
                  $stackedTallBoxes
                ]
              }
            }
        """.trimIndent()
        val outerLayoutJson = """
            {
              "breakpoints": { "default": 0 },
              "display": "EMBEDDED",
              "settings": { "closeOnComplete": true },
              "layout": {
                "type": "Row",
                "node": {
                  "styles": {
                    "elements": {
                      "own": [
                        {
                          "default": {
                            "dimension": { "width": { "type": "fixed", "value": 100 } },
                            "container": { "alignItems": "stretch" }
                          }
                        }
                      ]
                    }
                  },
                  "children": [
                    {
                      "type": "OneByOneDistribution",
                      "node": {
                        "transition": { "type": "FadeInOut", "settings": { "duration": 0 } }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val experienceJson = """
            {
              "session_id": "",
              "session_token": { "token": "token", "expires_at": 0 },
              "page_instance_guid": "",
              "page_context": {
                "rokt_tag_id": "",
                "page_instance_guid": "",
                "token": "page_token"
              },
              "plugins": [
                {
                  "plugin": {
                    "id": "marketing-stretch-test",
                    "name": "Marketing Stretch Test",
                    "target_element_selector": "Location1",
                    "config": {
                      "instance_guid": "marketing-stretch-instance",
                      "token": "token",
                      "outer_layout_schema": ${JSONObject.quote(outerLayoutJson)},
                      "slots": [
                        {
                          "instance_guid": "marketing-slot-1",
                          "token": "token",
                          "layout_variant": {
                            "layout_variant_id": "marketing-layout-1",
                            "module_name": "standard-marketing",
                            "layout_variant_schema": ${JSONObject.quote(offerLayoutJson)}
                          },
                          "offer": {
                            "campaign_id": "marketing-campaign-1",
                            "creative": {
                              "referral_creative_id": "marketing-creative-1",
                              "instance_guid": "marketing-creative-guid-1",
                              "token": "token"
                            }
                          }
                        }
                      ]
                    }
                  }
                }
              ]
            }
        """.trimIndent()
        val dispatcher = UnconfinedTestDispatcher()

        composeTestRule.setContent {
            RoktLayout(
                experienceResponse = experienceJson,
                location = "Location1",
                roktUxConfig = RoktUxConfig.builder().build(),
                mainDispatcher = dispatcher,
                ioDispatcher = dispatcher,
            )
        }

        composeTestRule.onNodeWithText("stretch-marketing-rendered").assertExists()
    }
}
