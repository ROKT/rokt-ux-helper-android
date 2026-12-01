package com.rokt.roktux.component

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BoundedMinIntrinsicModifierTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun boundedMinIntrinsicWidthClampsExcessiveIntrinsicWidthUnderBoundedConstraints() {
        composeTestRule.setContent {
            Box(modifier = Modifier.width(200.dp)) {
                Box(
                    modifier = Modifier
                        .testTag(TARGET_TAG)
                        .boundedMinIntrinsicWidth(),
                ) {
                    StubIntrinsicBox(minWidthPx = EXCESSIVE_INTRINSIC_PX, minHeightPx = 40)
                }
            }
        }

        composeTestRule.onNodeWithTag(TARGET_TAG).assertWidthIsEqualTo(200.dp)
    }

    @Test
    fun boundedMinIntrinsicWidthClampsExcessiveIntrinsicWidthUnderUnboundedConstraints() {
        composeTestRule.setContent {
            Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                Box(
                    modifier = Modifier
                        .testTag(TARGET_TAG)
                        .boundedMinIntrinsicWidth(),
                ) {
                    StubIntrinsicBox(minWidthPx = EXCESSIVE_INTRINSIC_PX, minHeightPx = 40)
                }
            }
        }

        val width = composeTestRule.onNodeWithTag(TARGET_TAG).getUnclippedBoundsInRoot().width
        assertTrue("Expected clamped width in (1000.dp, 5000.dp], got $width", width > 1_000.dp && width <= 5_000.dp)
    }

    @Test
    fun boundedMinIntrinsicWidthPreservesNormalIntrinsicWidth() {
        composeTestRule.setContent {
            val intrinsicWidthPx = with(LocalDensity.current) { 120.dp.roundToPx() }
            Box(modifier = Modifier.width(300.dp)) {
                Box(
                    modifier = Modifier
                        .testTag(TARGET_TAG)
                        .boundedMinIntrinsicWidth(),
                ) {
                    StubIntrinsicBox(minWidthPx = intrinsicWidthPx, minHeightPx = 40, measuredWidthPx = 0)
                }
            }
        }

        composeTestRule.onNodeWithTag(TARGET_TAG).assertWidthIsEqualTo(120.dp)
    }

    @Test
    fun boundedMinIntrinsicHeightClampsExcessiveIntrinsicHeightUnderBoundedConstraints() {
        composeTestRule.setContent {
            Box(modifier = Modifier.height(200.dp)) {
                Box(
                    modifier = Modifier
                        .testTag(TARGET_TAG)
                        .boundedMinIntrinsicHeight(),
                ) {
                    StubIntrinsicBox(minWidthPx = 40, minHeightPx = EXCESSIVE_INTRINSIC_PX)
                }
            }
        }

        composeTestRule.onNodeWithTag(TARGET_TAG).assertHeightIsEqualTo(200.dp)
    }

    @Test
    fun boundedMinIntrinsicHeightClampsExcessiveIntrinsicHeightUnderUnboundedConstraints() {
        composeTestRule.setContent {
            Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Box(
                    modifier = Modifier
                        .testTag(TARGET_TAG)
                        .boundedMinIntrinsicHeight(),
                ) {
                    StubIntrinsicBox(minWidthPx = 40, minHeightPx = EXCESSIVE_INTRINSIC_PX)
                }
            }
        }

        val height = composeTestRule.onNodeWithTag(TARGET_TAG).getUnclippedBoundsInRoot().height
        assertTrue("Expected clamped height in (1000.dp, 5000.dp], got $height", height > 1_000.dp && height <= 5_000.dp)
    }

    @Test
    fun boundedMinIntrinsicHeightPreservesNormalIntrinsicHeight() {
        composeTestRule.setContent {
            val intrinsicHeightPx = with(LocalDensity.current) { 120.dp.roundToPx() }
            Box(modifier = Modifier.height(300.dp)) {
                Box(
                    modifier = Modifier
                        .testTag(TARGET_TAG)
                        .boundedMinIntrinsicHeight(),
                ) {
                    StubIntrinsicBox(minWidthPx = 40, minHeightPx = intrinsicHeightPx, measuredHeightPx = 0)
                }
            }
        }

        composeTestRule.onNodeWithTag(TARGET_TAG).assertHeightIsEqualTo(120.dp)
    }

    @Composable
    private fun StubIntrinsicBox(
        minWidthPx: Int,
        minHeightPx: Int,
        measuredWidthPx: Int = minWidthPx,
        measuredHeightPx: Int = minHeightPx,
    ) {
        val measurePolicy = object : MeasurePolicy {
            override fun MeasureScope.measure(
                measurables: List<Measurable>,
                constraints: Constraints,
            ): MeasureResult {
                val width = measuredWidthPx.coerceIn(constraints.minWidth, constraints.maxWidth)
                val height = measuredHeightPx.coerceIn(constraints.minHeight, constraints.maxHeight)
                return layout(width, height) {}
            }

            override fun IntrinsicMeasureScope.minIntrinsicWidth(
                measurables: List<IntrinsicMeasurable>,
                height: Int,
            ): Int = minWidthPx

            override fun IntrinsicMeasureScope.maxIntrinsicWidth(
                measurables: List<IntrinsicMeasurable>,
                height: Int,
            ): Int = minWidthPx

            override fun IntrinsicMeasureScope.minIntrinsicHeight(
                measurables: List<IntrinsicMeasurable>,
                width: Int,
            ): Int = minHeightPx

            override fun IntrinsicMeasureScope.maxIntrinsicHeight(
                measurables: List<IntrinsicMeasurable>,
                width: Int,
            ): Int = minHeightPx
        }
        Layout(measurePolicy = measurePolicy)
    }

    private companion object {
        const val TARGET_TAG = "bounded-intrinsic-target"
        const val EXCESSIVE_INTRINSIC_PX = 500_000
    }
}
