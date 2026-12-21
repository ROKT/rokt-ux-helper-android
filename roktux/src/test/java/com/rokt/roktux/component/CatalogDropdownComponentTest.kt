package com.rokt.roktux.component

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rokt.core.testutils.annotations.DCUI_COMPONENT_TAG
import com.rokt.core.testutils.annotations.DcuiConfig
import com.rokt.core.testutils.annotations.DcuiNodeJson
import com.rokt.core.testutils.annotations.DcuiOfferJson
import com.rokt.roktux.RoktLayout
import com.rokt.roktux.RoktUxConfig
import com.rokt.roktux.event.RoktUserInteractionAction
import com.rokt.roktux.event.RoktUserInteractionContext
import com.rokt.roktux.testutil.BaseDcuiEspressoTest
import com.rokt.roktux.validation.ValidationCoordinator
import com.rokt.roktux.viewmodel.layout.LayoutContract
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.assertj.core.api.Assertions.assertThat
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
class CatalogDropdownComponentTest : BaseDcuiEspressoTest() {

    @Test
    @DcuiNodeJson(jsonFile = "CatalogDropdownComponent/CatalogDropdown_with_Group.json")
    @DcuiConfig(testInInnerLayout = true)
    @DcuiOfferJson(jsonFile = "offer/Offer_with_catalog_item_group.json")
    fun testCatalogDropdownComponentWithCatalogItemGroup() {
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertWidthIsEqualTo(220.dp)

        composeTestRule.onNodeWithText("Select size").assertIsDisplayed()
        composeTestRule.onNodeWithText("8oz").assertDoesNotExist()
    }

    @Test
    @DcuiNodeJson(jsonFile = "CatalogDropdownComponent/CatalogDropdown_with_Group.json")
    @DcuiConfig(testInInnerLayout = true)
    @DcuiOfferJson(jsonFile = "offer/Offer_with_catalog_item_group.json")
    fun testCatalogDropdownOptionsRenderAsOverlay() {
        composeTestRule.onNodeWithText("Select size").performClick()

        composeTestRule.onNodeWithText("8oz").assertIsDisplayed()
        composeTestRule.onAllNodes(
            matcher = isRoot().and(hasAnyDescendant(hasText("8oz"))),
            useUnmergedTree = true,
        ).apply {
            assertCountEquals(1)
            this[0].assertWidthIsEqualTo(220.dp)
        }
        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertHeightIsEqualTo(44.dp)
    }

    @Test
    fun testCatalogDropdownPopupOffsetUsesAvailableSpace() {
        val windowSize = IntSize(width = 400, height = 500)
        val popupSize = IntSize(width = 220, height = 120)

        assertEquals(
            IntOffset(50, 230),
            catalogDropdownPopupOffset(
                anchorBounds = IntRect(
                    offset = IntOffset(50, 350),
                    size = IntSize.Zero,
                ),
                anchorHeight = 44,
                windowSize = windowSize,
                popupContentSize = popupSize,
            ),
        )
        assertEquals(
            CatalogDropdownPopupPlacement.Above,
            catalogDropdownPopupPlacement(
                anchorBounds = IntRect(
                    offset = IntOffset(50, 350),
                    size = IntSize.Zero,
                ),
                anchorHeight = 44,
                windowSize = windowSize,
                popupContentSize = popupSize,
            ),
        )

        assertEquals(
            IntOffset(50, 144),
            catalogDropdownPopupOffset(
                anchorBounds = IntRect(
                    offset = IntOffset(50, 100),
                    size = IntSize.Zero,
                ),
                anchorHeight = 44,
                windowSize = windowSize,
                popupContentSize = popupSize,
            ),
        )
        assertEquals(
            CatalogDropdownPopupPlacement.Below,
            catalogDropdownPopupPlacement(
                anchorBounds = IntRect(
                    offset = IntOffset(50, 100),
                    size = IntSize.Zero,
                ),
                anchorHeight = 44,
                windowSize = windowSize,
                popupContentSize = popupSize,
            ),
        )

        assertEquals(
            IntOffset(50, 394),
            catalogDropdownPopupOffset(
                anchorBounds = IntRect(
                    offset = IntOffset(50, 350),
                    size = IntSize(width = 220, height = 44),
                ),
                anchorHeight = 44,
                windowSize = IntSize(width = 400, height = 800),
                popupContentSize = popupSize,
            ),
        )
    }

    @Test
    fun testCatalogDropdownPopupPositionProviderUsesWindowCoordinates() {
        var popupPlacement: CatalogDropdownPopupPlacement? = null
        val provider = CatalogDropdownPopupPositionProvider(
            anchorHeight = 44,
            measuredAnchorBoundsInParent = IntRect(
                offset = IntOffset(5, 12),
                size = IntSize(width = 220, height = 44),
            ),
            onPlacementCalculated = { popupPlacement = it },
        )

        val popupOffset = provider.calculatePosition(
            anchorBounds = IntRect(
                offset = IntOffset(20, 100),
                size = IntSize(width = 300, height = 44),
            ),
            windowSize = IntSize(width = 400, height = 500),
            layoutDirection = LayoutDirection.Ltr,
            popupContentSize = IntSize(width = 220, height = 120),
        )

        assertEquals(IntOffset(25, 156), popupOffset)
        assertEquals(CatalogDropdownPopupPlacement.Below, popupPlacement)
    }

    @Test
    @DcuiNodeJson(jsonFile = "CatalogDropdownComponent/CatalogDropdown_with_Group.json")
    @DcuiConfig(testInInnerLayout = true)
    @DcuiOfferJson(jsonFile = "offer/Offer_with_catalog_item_group.json")
    fun testCatalogDropdownSelectionUpdatesActiveCatalogItem() {
        composeTestRule.onNodeWithText("Select size").performClick()
        composeTestRule.onNodeWithText("16oz")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)

        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            getCapturedEvents().contains(
                LayoutContract.LayoutEvent.SetOfferCustomState(
                    offerId = 0,
                    customState = mapOf("CatalogDropdown.0.selectedIndex" to 1),
                ),
            ) && getCapturedEvents().contains(LayoutContract.LayoutEvent.SetActiveCatalogItem(index = 1))
        }
        assertThat(getCapturedEvents().filterIsInstance<LayoutContract.LayoutEvent.UserInteractionSelected>())
            .anySatisfy { event ->
                assertThat(event.action).isEqualTo(RoktUserInteractionAction.DropDownItemSelected)
                assertThat(event.context).isEqualTo(RoktUserInteractionContext.CatalogDropDown)
                assertThat(event.catalogItemIndex).isEqualTo(1)
            }
    }

    @Test
    @DcuiNodeJson(jsonFile = "CatalogDropdownComponent/CatalogDropdown_with_Group.json")
    @DcuiConfig(testInInnerLayout = true)
    @DcuiOfferJson(jsonFile = "offer/Offer_with_catalog_item_group.json")
    fun testCatalogDropdownDisablesOutOfStockOptions() {
        composeTestRule.onNodeWithText("Select size").performClick()

        composeTestRule.onNodeWithText("32oz")
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    @DcuiNodeJson(jsonFile = "CatalogDropdownComponent/CatalogDropdown_with_Group.json")
    @DcuiConfig(testInInnerLayout = true)
    @DcuiOfferJson(jsonFile = "offer/Offer_with_catalog_item_group.json")
    fun testCatalogDropdownRequiredValidationShowsAndClearsError() {
        val validationCoordinator = dcuiComponentRule.layoutComponent[ValidationCoordinator::class.java]

        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            validationCoordinator.isRegistered("dropDownSelection")
        }
        composeTestRule.runOnIdle {
            assertThat(validationCoordinator.validate("dropDownSelection")).isFalse()
        }
        composeTestRule.onNodeWithText("Select a size before paying").assertIsDisplayed()

        composeTestRule.onNodeWithText("Select size").performClick()
        composeTestRule.onNodeWithText("16oz")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Select a size before paying").assertDoesNotExist()
        composeTestRule.runOnIdle {
            assertThat(validationCoordinator.validate("dropDownSelection")).isTrue()
        }
    }

    @Test
    @Config(qualifiers = "xxxhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun testCatalogDropdownInStretchRowWithOversizedHeadDoesNotCrash() {
        val tallPlaceholder = (1..2_000).joinToString("\n") { "A" }
        val offerLayoutJson = """
            {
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
                    "type": "CatalogDropdown",
                    "node": {
                      "a11yLabel": "Select option",
                      "placeholderValue": ${JSONObject.quote(tallPlaceholder)},
                      "unavailableValue": "Unavailable",
                      "styles": {
                        "elements": {
                          "own": [
                            {
                              "default": {
                                "dimension": {
                                  "width": { "type": "fixed", "value": 100 },
                                  "height": { "type": "fit", "value": "wrap-content" }
                                }
                              }
                            }
                          ],
                          "head": [
                            {
                              "default": {
                                "border": {
                                  "borderColor": { "light": "#1a5fb4" },
                                  "borderStyle": "solid",
                                  "borderWidth": "1",
                                  "borderRadius": 6
                                },
                                "dimension": {
                                  "width": { "type": "fit", "value": "fit-width" },
                                  "height": { "type": "fit", "value": "wrap-content" }
                                },
                                "text": { "fontSize": 40 }
                              }
                            }
                          ],
                          "icon": [
                            {
                              "default": {
                                "text": { "fontSize": 16 }
                              }
                            }
                          ],
                          "optionList": [
                            {
                              "default": {
                                "dimension": {
                                  "width": { "type": "fit", "value": "fit-width" },
                                  "height": { "type": "fit", "value": "wrap-content" }
                                }
                              }
                            }
                          ],
                          "option": [
                            {
                              "default": {
                                "dimension": {
                                  "width": { "type": "fit", "value": "fit-width" },
                                  "height": { "type": "fixed", "value": 36 }
                                },
                                "text": { "fontSize": 14 }
                              }
                            }
                          ]
                        }
                      }
                    }
                  }
                ]
              }
            }
        """.trimIndent()
        val experienceJson = stretchCatalogDropdownExperienceJson(
            offerLayoutJson = offerLayoutJson,
            optionLabels = listOf("Option A", "Option B"),
        )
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

        composeTestRule.onNodeWithContentDescription("Select option").assertExists()
    }

    @Test
    @Config(qualifiers = "xxxhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun testCatalogDropdownOptionListWithOversizedOptionDoesNotCrash() {
        val tallOption = (1..2_000).joinToString("\n") { "A" }
        val offerLayoutJson = """
            {
              "type": "Row",
              "node": {
                "styles": {
                  "elements": {
                    "own": [
                      {
                        "default": {
                          "dimension": { "width": { "type": "fixed", "value": 220 } },
                          "container": { "alignItems": "stretch" }
                        }
                      }
                    ]
                  }
                },
                "children": [
                  {
                    "type": "CatalogDropdown",
                    "node": {
                      "a11yLabel": "Select option",
                      "placeholderValue": "Select option",
                      "unavailableValue": "Unavailable",
                      "styles": {
                        "elements": {
                          "own": [
                            {
                              "default": {
                                "dimension": {
                                  "width": { "type": "fixed", "value": 220 },
                                  "height": { "type": "fit", "value": "wrap-content" }
                                }
                              }
                            }
                          ],
                          "head": [
                            {
                              "default": {
                                "dimension": {
                                  "width": { "type": "fit", "value": "fit-width" },
                                  "height": { "type": "fixed", "value": 44 }
                                },
                                "text": { "fontSize": 14 }
                              }
                            }
                          ],
                          "icon": [
                            {
                              "default": {
                                "text": { "fontSize": 16 }
                              }
                            }
                          ],
                          "optionList": [
                            {
                              "default": {
                                "border": {
                                  "borderColor": { "light": "#d1d5db" },
                                  "borderStyle": "solid",
                                  "borderWidth": "1",
                                  "borderRadius": 6
                                },
                                "dimension": {
                                  "width": { "type": "fit", "value": "fit-width" },
                                  "height": { "type": "fit", "value": "wrap-content" }
                                }
                              }
                            }
                          ],
                          "option": [
                            {
                              "default": {
                                "border": {
                                  "borderColor": { "light": "#d1d5db" },
                                  "borderStyle": "solid",
                                  "borderWidth": "1",
                                  "borderRadius": 4
                                },
                                "dimension": {
                                  "width": { "type": "fit", "value": "fit-width" },
                                  "height": { "type": "fit", "value": "wrap-content" }
                                },
                                "text": { "fontSize": 40 }
                              }
                            }
                          ]
                        }
                      }
                    }
                  }
                ]
              }
            }
        """.trimIndent()
        val experienceJson = stretchCatalogDropdownExperienceJson(
            offerLayoutJson = offerLayoutJson,
            optionLabels = listOf(tallOption, "Short option"),
        )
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

        composeTestRule.onNodeWithText("Select option").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Short option").assertExists()
    }

    private fun stretchCatalogDropdownExperienceJson(
        offerLayoutJson: String,
        optionLabels: List<String>,
    ): String {
        val outerLayoutJson = """
            {
              "breakpoints": { "default": 0 },
              "display": "EMBEDDED",
              "settings": { "closeOnComplete": true },
              "layout": {
                "type": "OneByOneDistribution",
                "node": {
                  "transition": { "type": "FadeInOut", "settings": { "duration": 0 } }
                }
              }
            }
        """.trimIndent()
        val catalogItemsJson = optionLabels.indices.joinToString(",") { index ->
            val itemId = "catalog-item-${index + 1}"
            """
            {
              "images": {},
              "instance_guid": "catalog-instance-guid-${index + 1}",
              "cart_item_id": "cart-item-${index + 1}",
              "catalog_item_id": "$itemId",
              "title": "Item ${index + 1}",
              "description": "Option ${index + 1}",
              "price": 10.0,
              "original_price": 10.0,
              "original_price_formatted": "10.00 USD",
              "currency": "USD",
              "signal_type": "SignalResponse",
              "url": "https://example.com/products/${index + 1}",
              "min_item_count": 0,
              "max_item_count": 1,
              "pre_selected_quantity": 0,
              "provider_data": "{}",
              "url_behavior": "External",
              "linked_product_id": "linked-product-${index + 1}",
              "quantity_must_be_synchronized": false,
              "positive_response_text": "Buy Now",
              "negative_response_text": "Decline Offer",
              "price_formatted": "10.00 USD",
              "inventory_status": "InStock",
              "token": "test"
            }
            """.trimIndent()
        }
        val itemIdsJson = optionLabels.indices.joinToString(",") { index ->
            "\"catalog-item-${index + 1}\""
        }
        val optionsJson = optionLabels.mapIndexed { index, label ->
            """
            {
              "label": ${JSONObject.quote(label)},
              "catalog_item_ids": ["catalog-item-${index + 1}"],
              "metadata": {}
            }
            """.trimIndent()
        }.joinToString(",")
        return """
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
                    "id": "dropdown-stretch-test",
                    "name": "Dropdown Stretch Test",
                    "target_element_selector": "Location1",
                    "config": {
                      "instance_guid": "dropdown-stretch-instance",
                      "token": "token",
                      "outer_layout_schema": ${JSONObject.quote(outerLayoutJson)},
                      "slots": [
                        {
                          "instance_guid": "dropdown-slot-1",
                          "token": "token",
                          "layout_variant": {
                            "layout_variant_id": "dropdown-layout-1",
                            "module_name": "standard-marketing",
                            "layout_variant_schema": ${JSONObject.quote(offerLayoutJson)}
                          },
                          "offer": {
                            "campaign_id": "dropdown-campaign-1",
                            "creative": {
                              "referral_creative_id": "dropdown-creative-1",
                              "instance_guid": "dropdown-creative-guid-1",
                              "token": "token"
                            },
                            "catalog_items": [$catalogItemsJson],
                            "catalog_item_group": {
                              "group_id": "variation-group-1",
                              "catalog_item_ids": [$itemIdsJson],
                              "attributes": [
                                {
                                  "attribute_id": "title",
                                  "label": "Select option",
                                  "options": [$optionsJson],
                                  "metadata": {}
                                }
                              ],
                              "metadata": {}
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
    }
}
