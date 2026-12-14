package com.rokt.roktux.component

import android.graphics.Color
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ColorImage
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.test.FakeImageLoaderEngine
import com.rokt.core.testutils.annotations.DCUI_COMPONENT_TAG
import com.rokt.core.testutils.annotations.DcuiNodeJson
import com.rokt.roktux.testutil.BaseDcuiEspressoTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoilApi::class)
class ImageStretchLoadingTest :
    BaseDcuiEspressoTest(
        imageLoaderFactory = {
            ImageLoader.Builder(RuntimeEnvironment.getApplication())
                .components {
                    add(
                        FakeImageLoaderEngine.Builder()
                            .default(ColorImage(color = Color.RED, width = 480, height = 240))
                            .build(),
                    )
                }
                .build()
        },
    ) {

    @Test
    @DcuiNodeJson(
        jsonString = """
        {
          "type": "Row",
          "node": {
            "styles": {
              "elements": {
                "own": [
                  {
                    "default": {
                      "dimension": {
                        "width": {
                          "type": "fixed",
                          "value": 240
                        },
                        "height": {
                          "type": "fit",
                          "value": "wrap-content"
                        }
                      },
                      "container": {
                        "alignItems": "stretch"
                      }
                    }
                  }
                ]
              }
            },
            "children": [
              {
                "type": "StaticImage",
                "node": {
                  "url": {
                    "light": "https://example.com/stretch-row-fit.png"
                  },
                  "alt": "Stretch row image",
                  "styles": {
                    "elements": {
                      "own": [
                        {
                          "default": {
                            "dimension": {
                              "width": {
                                "type": "fit",
                                "value": "wrap-content"
                              },
                              "height": {
                                "type": "fit",
                                "value": "wrap-content"
                              }
                            },
                            "image": {
                              "scale": "fit"
                            }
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
        """,
    )
    fun uncachedFitImageInWidthBoundedStretchRowLoadsAndGrowsRow() {
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG).getUnclippedBoundsInRoot().height > 0.dp
        }

        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertWidthIsEqualTo(240.dp)
            .assertHeightIsEqualTo(120.dp)
        composeTestRule.onNodeWithContentDescription("Stretch row image")
            .assertIsDisplayed()
            .assertHeightIsEqualTo(120.dp)
    }

    @Test
    @DcuiNodeJson(
        jsonString = """
        {
          "type": "Column",
          "node": {
            "styles": {
              "elements": {
                "own": [
                  {
                    "default": {
                      "dimension": {
                        "width": {
                          "type": "fit",
                          "value": "wrap-content"
                        },
                        "height": {
                          "type": "fixed",
                          "value": 100
                        }
                      },
                      "container": {
                        "alignItems": "stretch"
                      }
                    }
                  }
                ]
              }
            },
            "children": [
              {
                "type": "StaticImage",
                "node": {
                  "url": {
                    "light": "https://example.com/stretch-column-fit.png"
                  },
                  "alt": "Stretch column image",
                  "styles": {
                    "elements": {
                      "own": [
                        {
                          "default": {
                            "dimension": {
                              "width": {
                                "type": "fit",
                                "value": "wrap-content"
                              },
                              "height": {
                                "type": "fit",
                                "value": "wrap-content"
                              }
                            },
                            "image": {
                              "scale": "fit"
                            }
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
        """,
    )
    fun uncachedFitImageInHeightBoundedStretchColumnLoadsAndGrowsColumn() {
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG).getUnclippedBoundsInRoot().width > 0.dp
        }

        composeTestRule.onNodeWithTag(DCUI_COMPONENT_TAG)
            .assertIsDisplayed()
            .assertWidthIsEqualTo(200.dp)
            .assertHeightIsEqualTo(100.dp)
        composeTestRule.onNodeWithContentDescription("Stretch column image")
            .assertIsDisplayed()
            .assertWidthIsEqualTo(200.dp)
    }
}
