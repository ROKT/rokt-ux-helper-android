package com.rokt.roktux.component

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rokt.modelmapper.data.DataBindingImpl
import com.rokt.modelmapper.mappers.ExperienceModelMapperImpl
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.utils.MAX_TEXT_FONT_SIZE_SP
import com.rokt.roktux.RoktLayout
import com.rokt.roktux.RoktUxConfig
import com.rokt.roktux.di.layout.LayoutComponent
import com.rokt.roktux.di.layout.LocalFontFamilyProvider
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.imagehandler.NetworkStrategy
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class BoundedScrollLayoutTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun contentFittingTheLimitKeepsAllChildSizesAndGaps() {
        val extent = boundScrollContent(intArrayOf(3, 4), spacing = 2, limit = 9)

        assertEquals(9, extent.size)
        assertArrayEquals(intArrayOf(3, 4), extent.childSizes)
    }

    @Test
    fun contentPastTheLimitKeepsOnlyTheFittingPortion() {
        val extent = boundScrollContent(intArrayOf(3, 4, 2), spacing = 2, limit = 8)

        assertEquals(8, extent.size)
        assertArrayEquals(intArrayOf(3, 3), extent.childSizes)
    }

    @Test
    fun gapAtTheLimitLeavesLaterChildrenUnplaced() {
        val extent = boundScrollContent(intArrayOf(3, 4), spacing = 2, limit = 4)

        assertEquals(4, extent.size)
        assertArrayEquals(intArrayOf(3), extent.childSizes)
        assertEquals(1, extent.trailingGap)
    }

    @Test
    fun ordinaryContentExtendsPastTheViewportOnBothAxes() {
        lateinit var rowScroll: ScrollState
        lateinit var columnScroll: ScrollState
        var expectedScroll = 0
        composeTestRule.setContent {
            rowScroll = rememberScrollState()
            columnScroll = rememberScrollState()
            expectedScroll = with(LocalDensity.current) { 2 * 60.dp.roundToPx() + 8.dp.roundToPx() - 90.dp.roundToPx() }
            Column {
                BoundedScrollRow(
                    modifier = Modifier.width(90.dp).horizontalScroll(rowScroll),
                    arrangement = Arrangement.spacedBy(8.dp),
                    alignment = Alignment.Top,
                ) {
                    repeat(2) { Box(Modifier.size(60.dp)) }
                }
                BoundedScrollColumn(
                    modifier = Modifier.height(90.dp).verticalScroll(columnScroll),
                    arrangement = Arrangement.spacedBy(8.dp),
                    alignment = Alignment.Start,
                ) {
                    repeat(2) { Box(Modifier.size(60.dp)) }
                }
            }
        }

        composeTestRule.runOnIdle {
            assertEquals(expectedScroll, rowScroll.maxValue)
            assertEquals(expectedScroll, columnScroll.maxValue)
        }
    }

    @Test
    fun weightsFillOnlyTheRemainingViewportMinimumOnBothAxes() {
        composeTestRule.setContent {
            Column {
                BoundedScrollRow(
                    modifier = Modifier.width(80.dp).horizontalScroll(rememberScrollState()),
                    arrangement = Arrangement.Start,
                    alignment = Alignment.Top,
                ) {
                    Box(Modifier.size(40.dp))
                    Box(Modifier.height(20.dp).then(scrollChildModifier(1f, null)).testTag("weighted-row-child"))
                }
                BoundedScrollColumn(
                    modifier = Modifier.height(80.dp).verticalScroll(rememberScrollState()),
                    arrangement = Arrangement.Top,
                    alignment = Alignment.Start,
                ) {
                    Box(Modifier.size(40.dp))
                    Box(Modifier.width(20.dp).then(scrollChildModifier(1f, null)).testTag("weighted-column-child"))
                }
            }
        }

        composeTestRule.onNodeWithTag("weighted-row-child").assertWidthIsEqualTo(40.dp)
        composeTestRule.onNodeWithTag("weighted-column-child").assertHeightIsEqualTo(40.dp)
    }

    @Test
    fun summedChildSizesPastComposeLimitAreCappedOnBothAxes() {
        lateinit var rowScroll: ScrollState
        lateinit var columnScroll: ScrollState
        var viewportPx = 0
        val oversizedChildPx = 6_000_000

        composeTestRule.setContent {
            rowScroll = rememberScrollState()
            columnScroll = rememberScrollState()
            viewportPx = with(LocalDensity.current) { 100.dp.roundToPx() }
            Column {
                BoundedScrollRow(
                    modifier = Modifier.width(100.dp).horizontalScroll(rowScroll),
                    arrangement = Arrangement.Start,
                    alignment = Alignment.Top,
                ) {
                    repeat(3) {
                        Layout(content = {}) { _, _ ->
                            layout(oversizedChildPx, 10) {}
                        }
                    }
                }
                BoundedScrollColumn(
                    modifier = Modifier.height(100.dp).verticalScroll(columnScroll),
                    arrangement = Arrangement.Top,
                    alignment = Alignment.Start,
                ) {
                    repeat(3) {
                        Layout(content = {}) { _, _ ->
                            layout(10, oversizedChildPx) {}
                        }
                    }
                }
            }
        }

        composeTestRule.runOnIdle {
            assertEquals(MAX_SCROLL_CONTENT_PX - viewportPx, rowScroll.maxValue)
            assertEquals(MAX_SCROLL_CONTENT_PX - viewportPx, columnScroll.maxValue)
        }
    }

    @Test
    fun gapTruncationPreservesTrailingSpacingAcrossAlignmentsAndDirections() {
        val trailingGapPx = 5
        val retainedChildPx = MAX_SCROLL_CONTENT_PX - trailingGapPx
        var ltrEndX = -1
        var ltrCenterX = -1
        var rtlStartX = -1
        var columnBottomY = -1

        composeTestRule.setContent {
            val gapDp = with(LocalDensity.current) { 10.toDp() }
            Column {
                BoundedScrollRow(
                    modifier = Modifier.width(100.dp).horizontalScroll(rememberScrollState()),
                    arrangement = Arrangement.spacedBy(gapDp, Alignment.End),
                    alignment = Alignment.Top,
                ) {
                    Layout(
                        content = {},
                        modifier = Modifier.onGloballyPositioned { ltrEndX = it.positionInParent().x.roundToInt() },
                    ) { _, _ ->
                        layout(retainedChildPx, 10) {}
                    }
                    Layout(content = {}) { _, _ -> layout(100, 10) {} }
                }
                BoundedScrollRow(
                    modifier = Modifier.width(100.dp).horizontalScroll(rememberScrollState()),
                    arrangement = Arrangement.spacedBy(gapDp, Alignment.CenterHorizontally),
                    alignment = Alignment.Top,
                ) {
                    Layout(
                        content = {},
                        modifier = Modifier.onGloballyPositioned { ltrCenterX = it.positionInParent().x.roundToInt() },
                    ) { _, _ ->
                        layout(retainedChildPx, 10) {}
                    }
                    Layout(content = {}) { _, _ -> layout(100, 10) {} }
                }
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    BoundedScrollRow(
                        modifier = Modifier.width(100.dp).horizontalScroll(rememberScrollState()),
                        arrangement = Arrangement.spacedBy(gapDp, Alignment.Start),
                        alignment = Alignment.Top,
                    ) {
                        Layout(
                            content = {},
                            modifier = Modifier.onGloballyPositioned { rtlStartX = it.positionInParent().x.roundToInt() },
                        ) { _, _ ->
                            layout(retainedChildPx, 10) {}
                        }
                        Layout(content = {}) { _, _ -> layout(100, 10) {} }
                    }
                }
                BoundedScrollColumn(
                    modifier = Modifier.height(100.dp).verticalScroll(rememberScrollState()),
                    arrangement = Arrangement.spacedBy(gapDp, Alignment.Bottom),
                    alignment = Alignment.Start,
                ) {
                    Layout(
                        content = {},
                        modifier = Modifier.onGloballyPositioned { columnBottomY = it.positionInParent().y.roundToInt() },
                    ) { _, _ ->
                        layout(10, retainedChildPx) {}
                    }
                    Layout(content = {}) { _, _ -> layout(10, 100) {} }
                }
            }
        }

        composeTestRule.runOnIdle {
            assertEquals(0, ltrEndX)
            assertEquals(0, ltrCenterX)
            assertEquals(trailingGapPx, rtlStartX)
            assertEquals(0, columnBottomY)
        }
    }

    @Test
    fun intrinsicsCapOverflowingTotalsAndAccountForWeightsOnBothAxes() {
        val oversizedPx = 10_000_000
        var overflowRow = MeasuredIntrinsics()
        var overflowColumn = MeasuredIntrinsics()
        var weightedRow = MeasuredIntrinsics()
        var weightedColumn = MeasuredIntrinsics()
        var weightedOverflowRow = MeasuredIntrinsics()
        var weightedOverflowColumn = MeasuredIntrinsics()

        composeTestRule.setContent {
            val spacingDp = with(LocalDensity.current) { 4.toDp() }
            Column {
                MeasureIntrinsics(onMeasured = { overflowRow = it }) {
                    BoundedScrollRow(
                        arrangement = Arrangement.spacedBy(spacingDp),
                        alignment = Alignment.Top,
                    ) {
                        repeat(2) {
                            Layout(
                                content = {},
                                measurePolicy = intrinsicChildPolicy(
                                    minWidth = oversizedPx,
                                    maxWidth = oversizedPx,
                                    minHeight = 12,
                                    maxHeight = 24,
                                ),
                            )
                        }
                    }
                }
                MeasureIntrinsics(onMeasured = { overflowColumn = it }) {
                    BoundedScrollColumn(
                        arrangement = Arrangement.spacedBy(spacingDp),
                        alignment = Alignment.Start,
                    ) {
                        repeat(2) {
                            Layout(
                                content = {},
                                measurePolicy = intrinsicChildPolicy(
                                    minWidth = 12,
                                    maxWidth = 24,
                                    minHeight = oversizedPx,
                                    maxHeight = oversizedPx,
                                ),
                            )
                        }
                    }
                }
                MeasureIntrinsics(onMeasured = { weightedRow = it }) {
                    BoundedScrollRow(
                        arrangement = Arrangement.spacedBy(spacingDp),
                        alignment = Alignment.Top,
                    ) {
                        Layout(
                            content = {},
                            measurePolicy = intrinsicChildPolicy(20, 30, 10, 15),
                        )
                        Layout(
                            content = {},
                            modifier = scrollChildModifier(1f, null),
                            measurePolicy = intrinsicChildPolicy(40, 50, 20, 25),
                        )
                        Layout(
                            content = {},
                            modifier = scrollChildModifier(2f, null),
                            measurePolicy = intrinsicChildPolicy(30, 60, 12, 18),
                        )
                    }
                }
                MeasureIntrinsics(onMeasured = { weightedColumn = it }) {
                    BoundedScrollColumn(
                        arrangement = Arrangement.spacedBy(spacingDp),
                        alignment = Alignment.Start,
                    ) {
                        Layout(
                            content = {},
                            measurePolicy = intrinsicChildPolicy(10, 15, 20, 30),
                        )
                        Layout(
                            content = {},
                            modifier = scrollChildModifier(1f, null),
                            measurePolicy = intrinsicChildPolicy(20, 25, 40, 50),
                        )
                        Layout(
                            content = {},
                            modifier = scrollChildModifier(2f, null),
                            measurePolicy = intrinsicChildPolicy(12, 18, 30, 60),
                        )
                    }
                }
                MeasureIntrinsics(onMeasured = { weightedOverflowRow = it }) {
                    BoundedScrollRow(
                        arrangement = Arrangement.spacedBy(spacingDp),
                        alignment = Alignment.Top,
                    ) {
                        repeat(2) {
                            Layout(
                                content = {},
                                modifier = scrollChildModifier(1f, null),
                                measurePolicy = intrinsicChildPolicy(oversizedPx, oversizedPx, 14, 28),
                            )
                        }
                    }
                }
                MeasureIntrinsics(onMeasured = { weightedOverflowColumn = it }) {
                    BoundedScrollColumn(
                        arrangement = Arrangement.spacedBy(spacingDp),
                        alignment = Alignment.Start,
                    ) {
                        repeat(2) {
                            Layout(
                                content = {},
                                modifier = scrollChildModifier(1f, null),
                                measurePolicy = intrinsicChildPolicy(14, 28, oversizedPx, oversizedPx),
                            )
                        }
                    }
                }
            }
        }

        composeTestRule.runOnIdle {
            assertEquals(MeasuredIntrinsics(MAX_SCROLL_CONTENT_PX, MAX_SCROLL_CONTENT_PX, 12, 24), overflowRow)
            assertEquals(MeasuredIntrinsics(12, 24, MAX_SCROLL_CONTENT_PX, MAX_SCROLL_CONTENT_PX), overflowColumn)
            assertEquals(MeasuredIntrinsics(148, 188, 20, 25), weightedRow)
            assertEquals(MeasuredIntrinsics(20, 25, 148, 188), weightedColumn)
            assertEquals(MeasuredIntrinsics(MAX_SCROLL_CONTENT_PX, MAX_SCROLL_CONTENT_PX, 14, 28), weightedOverflowRow)
            assertEquals(MeasuredIntrinsics(14, 28, MAX_SCROLL_CONTENT_PX, MAX_SCROLL_CONTENT_PX), weightedOverflowColumn)
        }
    }

    @Test
    fun nestedAndHostScrolledContainersCapOversizedChildrenOnBothAxes() {
        lateinit var nestedRowScroll: ScrollState
        lateinit var nestedColumnScroll: ScrollState
        lateinit var hostRowScroll: ScrollState
        lateinit var hostColumnScroll: ScrollState
        var viewportPx = 0
        val oversizedChildPx = 6_000_000

        composeTestRule.setContent {
            nestedRowScroll = rememberScrollState()
            nestedColumnScroll = rememberScrollState()
            hostRowScroll = rememberScrollState()
            hostColumnScroll = rememberScrollState()
            viewportPx = with(LocalDensity.current) { 100.dp.roundToPx() }
            Column {
                BoundedScrollRow(
                    modifier = Modifier.width(100.dp).horizontalScroll(nestedRowScroll),
                    arrangement = Arrangement.Start,
                    alignment = Alignment.Top,
                ) {
                    BoundedScrollRow(
                        arrangement = Arrangement.Start,
                        alignment = Alignment.Top,
                    ) {
                        repeat(3) {
                            Layout(content = {}) { _, _ -> layout(oversizedChildPx, 10) {} }
                        }
                    }
                }
                BoundedScrollColumn(
                    modifier = Modifier.height(100.dp).verticalScroll(nestedColumnScroll),
                    arrangement = Arrangement.Top,
                    alignment = Alignment.Start,
                ) {
                    BoundedScrollColumn(
                        arrangement = Arrangement.Top,
                        alignment = Alignment.Start,
                    ) {
                        repeat(3) {
                            Layout(content = {}) { _, _ -> layout(10, oversizedChildPx) {} }
                        }
                    }
                }
                Row(modifier = Modifier.width(100.dp).horizontalScroll(hostRowScroll)) {
                    BoundedScrollRow(
                        arrangement = Arrangement.Start,
                        alignment = Alignment.Top,
                    ) {
                        repeat(3) {
                            Layout(content = {}) { _, _ -> layout(oversizedChildPx, 10) {} }
                        }
                    }
                }
                Column(modifier = Modifier.height(100.dp).verticalScroll(hostColumnScroll)) {
                    BoundedScrollColumn(
                        arrangement = Arrangement.Top,
                        alignment = Alignment.Start,
                    ) {
                        repeat(3) {
                            Layout(content = {}) { _, _ -> layout(10, oversizedChildPx) {} }
                        }
                    }
                }
            }
        }

        composeTestRule.runOnIdle {
            assertEquals(MAX_SCROLL_CONTENT_PX - viewportPx, nestedRowScroll.maxValue)
            assertEquals(MAX_SCROLL_CONTENT_PX - viewportPx, nestedColumnScroll.maxValue)
            assertEquals(MAX_SCROLL_CONTENT_PX - viewportPx, hostRowScroll.maxValue)
            assertEquals(MAX_SCROLL_CONTENT_PX - viewportPx, hostColumnScroll.maxValue)
        }
    }

    @Test
    fun boundedContainersPreserveFillAndWeightedSizingOnBothAxes() {
        composeTestRule.setContent {
            Column {
                BoundedScrollRow(
                    modifier = Modifier.width(100.dp),
                    arrangement = Arrangement.Start,
                    alignment = Alignment.Top,
                ) {
                    Box(Modifier.size(30.dp))
                    Box(Modifier.height(20.dp).fillMaxWidth().testTag("bounded-row-fill"))
                }
                BoundedScrollRow(
                    modifier = Modifier.widthIn(max = 100.dp),
                    arrangement = Arrangement.spacedBy(10.dp),
                    alignment = Alignment.Top,
                ) {
                    Box(Modifier.size(30.dp))
                    Box(Modifier.height(20.dp).then(scrollChildModifier(1f, null)).testTag("bounded-row-weight"))
                }
                BoundedScrollColumn(
                    modifier = Modifier.height(100.dp),
                    arrangement = Arrangement.Top,
                    alignment = Alignment.Start,
                ) {
                    Box(Modifier.size(30.dp))
                    Box(Modifier.width(20.dp).fillMaxHeight().testTag("bounded-column-fill"))
                }
                BoundedScrollColumn(
                    modifier = Modifier.heightIn(max = 100.dp),
                    arrangement = Arrangement.spacedBy(10.dp),
                    alignment = Alignment.Start,
                ) {
                    Box(Modifier.size(30.dp))
                    Box(Modifier.width(20.dp).then(scrollChildModifier(1f, null)).testTag("bounded-column-weight"))
                }
            }
        }

        composeTestRule.onNodeWithTag("bounded-row-fill").assertWidthIsEqualTo(70.dp)
        composeTestRule.onNodeWithTag("bounded-row-weight").assertWidthIsEqualTo(60.dp)
        composeTestRule.onNodeWithTag("bounded-column-fill").assertHeightIsEqualTo(70.dp)
        composeTestRule.onNodeWithTag("bounded-column-weight").assertHeightIsEqualTo(60.dp)
    }

    @Test
    fun boundedContainersPlaceTrailingChildrenAndPreserveNegativeSpacing() {
        var trailingChildPlaced = false
        composeTestRule.setContent {
            Column {
                BoundedScrollColumn(
                    modifier = Modifier.height(48.dp),
                    arrangement = Arrangement.spacedBy(32.dp),
                    alignment = Alignment.Start,
                ) {
                    Box(Modifier.width(20.dp).then(scrollChildModifier(1f, null)))
                    Box(Modifier.width(20.dp).then(scrollChildModifier(1f, null)))
                    Box(
                        Modifier
                            .size(48.dp)
                            .onGloballyPositioned { trailingChildPlaced = true },
                    )
                }
                BoundedScrollRow(
                    modifier = Modifier.testTag("negative-gap-row"),
                    arrangement = Arrangement.spacedBy((-10).dp),
                    alignment = Alignment.Top,
                ) {
                    Box(Modifier.size(40.dp))
                    Box(Modifier.size(40.dp))
                }
            }
        }

        composeTestRule.runOnIdle {
            assertEquals(true, trailingChildPlaced)
        }
        composeTestRule.onNodeWithTag("negative-gap-row").assertWidthIsEqualTo(70.dp)
    }

    @Test
    @Config(qualifiers = "xxxhdpi")
    fun dcuiScrollableAndHostScrolledContainersCapOversizedChildren() {
        val verticalChildren = List(900) { fixedBoxJson(widthDp = 10, heightDp = 5_000) }.joinToString(",")
        val horizontalChildren = List(900) { fixedBoxJson(widthDp = 5_000, heightDp = 10) }.joinToString(",")
        val nestedColumn = parseDcuiNode(
            """
            {
              "type": "ScrollableColumn",
              "node": {
                "styles": {
                  "elements": {
                    "own": [{ "default": { "dimension": { "height": { "type": "fixed", "value": 100 } } } }]
                  }
                },
                "children": [
                  { "type": "Column", "node": { "children": [$verticalChildren] } }
                ]
              }
            }
            """.trimIndent(),
        )
        val nestedRow = parseDcuiNode(
            """
            {
              "type": "ScrollableRow",
              "node": {
                "styles": {
                  "elements": {
                    "own": [{ "default": { "dimension": { "width": { "type": "fixed", "value": 100 } } } }]
                  }
                },
                "children": [
                  { "type": "Row", "node": { "children": [$horizontalChildren] } }
                ]
              }
            }
            """.trimIndent(),
        )
        val plainColumn = parseDcuiNode("""{ "type": "Column", "node": { "children": [$verticalChildren] } }""")
        val plainRow = parseDcuiNode("""{ "type": "Row", "node": { "children": [$horizontalChildren] } }""")

        lateinit var hostColumnScroll: ScrollState
        lateinit var hostRowScroll: ScrollState
        var viewportPx = 0
        val factory = LayoutUiModelFactory()
        val offerState = emptyOfferState()
        val layoutComponent = testLayoutComponent()

        composeTestRule.setContent {
            hostColumnScroll = rememberScrollState()
            hostRowScroll = rememberScrollState()
            viewportPx = with(LocalDensity.current) { 100.dp.roundToPx() }
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Column {
                    factory.CreateComposable(nestedColumn, Modifier, false, offerState, false, 0) {}
                    factory.CreateComposable(nestedRow, Modifier, false, offerState, false, 0) {}
                    Column(modifier = Modifier.height(100.dp).verticalScroll(hostColumnScroll)) {
                        factory.CreateComposable(plainColumn, Modifier, false, offerState, false, 0) {}
                    }
                    Row(modifier = Modifier.width(100.dp).horizontalScroll(hostRowScroll)) {
                        factory.CreateComposable(plainRow, Modifier, false, offerState, false, 0) {}
                    }
                }
            }
        }

        composeTestRule.runOnIdle {
            assertEquals(MAX_SCROLL_CONTENT_PX - viewportPx, hostColumnScroll.maxValue)
            assertEquals(MAX_SCROLL_CONTENT_PX - viewportPx, hostRowScroll.maxValue)
        }
    }

    @Test
    @Config(qualifiers = "xxxhdpi")
    fun dcuiButtonAndCatalogCollectionsCapOversizedChildren() {
        val horizontalChildren = List(900) { fixedBoxJson(widthDp = 5_000, heightDp = 10) }.joinToString(",")
        val closeButtonJson = """{ "type": "CloseButton", "node": { "children": [$horizontalChildren] } }"""
        val closeButtonInScrollableRow = parseDcuiNode(
            """
            {
              "type": "ScrollableRow",
              "node": {
                "styles": {
                  "elements": {
                    "own": [{ "default": { "dimension": { "width": { "type": "fixed", "value": 100 } } } }]
                  }
                },
                "children": [$closeButtonJson]
              }
            }
            """.trimIndent(),
        )
        val closeButton = parseDcuiNode(closeButtonJson)
        val tallBox = parseDcuiNode(fixedBoxJson(widthDp = 10, heightDp = 5_000))
        val tallBoxes = List(900) { tallBox }.toImmutableList()
        val stackedCollection = LayoutSchemaUiModel.CatalogStackedCollectionUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            children = tallBoxes,
        )
        val combinedCollection = LayoutSchemaUiModel.CatalogCombinedCollectionUiModel(
            ownModifiers = null,
            containerProperties = null,
            conditionalTransitionModifiers = null,
            childrenByCatalogItem = persistentMapOf(0 to tallBoxes),
        )

        lateinit var buttonHostScroll: ScrollState
        lateinit var stackedHostScroll: ScrollState
        lateinit var combinedHostScroll: ScrollState
        var viewportPx = 0
        val factory = LayoutUiModelFactory()
        val offerState = emptyOfferState()
        val layoutComponent = testLayoutComponent()

        composeTestRule.setContent {
            buttonHostScroll = rememberScrollState()
            stackedHostScroll = rememberScrollState()
            combinedHostScroll = rememberScrollState()
            viewportPx = with(LocalDensity.current) { 100.dp.roundToPx() }
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Column {
                    factory.CreateComposable(closeButtonInScrollableRow, Modifier, false, offerState, false, 0) {}
                    Row(modifier = Modifier.width(100.dp).horizontalScroll(buttonHostScroll)) {
                        factory.CreateComposable(closeButton, Modifier, false, offerState, false, 0) {}
                    }
                    Column(modifier = Modifier.height(100.dp).verticalScroll(stackedHostScroll)) {
                        factory.CreateComposable(stackedCollection, Modifier, false, offerState, false, 0) {}
                    }
                    Column(modifier = Modifier.height(100.dp).verticalScroll(combinedHostScroll)) {
                        factory.CreateComposable(combinedCollection, Modifier, false, offerState, false, 0) {}
                    }
                }
            }
        }

        composeTestRule.runOnIdle {
            assertEquals(MAX_SCROLL_CONTENT_PX - viewportPx, buttonHostScroll.maxValue)
            assertEquals(MAX_SCROLL_CONTENT_PX - viewportPx, stackedHostScroll.maxValue)
            assertEquals(MAX_SCROLL_CONTENT_PX - viewportPx, combinedHostScroll.maxValue)
        }
    }

    @Test
    @Config(qualifiers = "xxxhdpi")
    fun dcuiPaddedContainersZStackAndGroupedDistributionStayWithinComposeLimit() {
        val verticalChildren = List(900) { fixedBoxJson(widthDp = 10, heightDp = 5_000) }.joinToString(",")
        val horizontalChildren = List(900) { fixedBoxJson(widthDp = 5_000, heightDp = 10) }.joinToString(",")
        val paddedColumnJson = """
            {
              "type": "Column",
              "node": {
                "styles": {
                  "elements": {
                    "own": [{ "default": { "spacing": { "padding": "1 1 1 1" } } }]
                  }
                },
                "children": [$verticalChildren]
              }
            }
        """.trimIndent()
        val paddedColumn = parseDcuiNode(paddedColumnJson)
        val paddedColumnInScrollableColumn = parseDcuiNode(
            """
            {
              "type": "ScrollableColumn",
              "node": {
                "styles": {
                  "elements": {
                    "own": [{ "default": { "dimension": { "height": { "type": "fixed", "value": 100 } } } }]
                  }
                },
                "children": [$paddedColumnJson]
              }
            }
            """.trimIndent(),
        )
        val paddedCloseButton = parseDcuiNode(
            """
            {
              "type": "CloseButton",
              "node": {
                "styles": {
                  "elements": {
                    "own": [{ "default": { "spacing": { "padding": "1 1 1 1" } } }]
                  }
                },
                "children": [$horizontalChildren]
              }
            }
            """.trimIndent(),
        )
        val paddedZStack = parseDcuiNode(
            """
            {
              "type": "ZStack",
              "node": {
                "styles": {
                  "elements": {
                    "own": [{ "default": { "spacing": { "padding": "4 4 4 4" } } }]
                  }
                },
                "children": [
                  { "type": "Column", "node": { "children": [$verticalChildren] } }
                ]
              }
            }
            """.trimIndent(),
        )
        val groupedExperienceJson = groupedDistributionExperienceJson(
            offerLayoutJson = """{ "type": "Column", "node": { "children": [$verticalChildren] } }""",
        )

        lateinit var paddedColumnScroll: ScrollState
        lateinit var paddedButtonScroll: ScrollState
        lateinit var paddedZStackScroll: ScrollState
        lateinit var groupedScroll: ScrollState
        var viewportPx = 0
        var pad1Px = 0
        var pad4Px = 0
        val factory = LayoutUiModelFactory()
        val offerState = emptyOfferState()
        val layoutComponent = testLayoutComponent()
        val dispatcher = UnconfinedTestDispatcher()

        composeTestRule.setContent {
            paddedColumnScroll = rememberScrollState()
            paddedButtonScroll = rememberScrollState()
            paddedZStackScroll = rememberScrollState()
            groupedScroll = rememberScrollState()
            with(LocalDensity.current) {
                viewportPx = 100.dp.roundToPx()
                pad1Px = 1.dp.roundToPx()
                pad4Px = 4.dp.roundToPx()
            }
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Column {
                    factory.CreateComposable(paddedColumnInScrollableColumn, Modifier, false, offerState, false, 0) {}
                    Column(modifier = Modifier.height(100.dp).verticalScroll(paddedColumnScroll)) {
                        factory.CreateComposable(paddedColumn, Modifier, false, offerState, false, 0) {}
                    }
                    Row(modifier = Modifier.width(100.dp).horizontalScroll(paddedButtonScroll)) {
                        factory.CreateComposable(paddedCloseButton, Modifier, false, offerState, false, 0) {}
                    }
                    Column(modifier = Modifier.height(100.dp).verticalScroll(paddedZStackScroll)) {
                        factory.CreateComposable(paddedZStack, Modifier, false, offerState, false, 0) {}
                    }
                    Column(modifier = Modifier.height(100.dp).verticalScroll(groupedScroll)) {
                        RoktLayout(
                            experienceResponse = groupedExperienceJson,
                            location = "Location1",
                            roktUxConfig = RoktUxConfig.builder().build(),
                            mainDispatcher = dispatcher,
                            ioDispatcher = dispatcher,
                        )
                    }
                }
            }
        }

        composeTestRule.runOnIdle {
            assertEquals(MAX_SCROLL_CONTENT_PX + 2 * pad1Px - viewportPx, paddedColumnScroll.maxValue)
            assertEquals(MAX_SCROLL_CONTENT_PX + 2 * pad1Px - viewportPx, paddedButtonScroll.maxValue)
            assertEquals(MAX_SCROLL_CONTENT_PX + 2 * pad4Px - viewportPx, paddedZStackScroll.maxValue)
            assertEquals(MAX_SCROLL_CONTENT_PX - viewportPx, groupedScroll.maxValue)
        }
    }

    @Test
    fun clearScrollChildModifierPreventsForwardedWeightFromCollapsingChild() {
        val forwardedModifier = scrollChildModifier(weight = 1f, alignmentBias = null)

        composeTestRule.setContent {
            BoundedScrollRow(
                modifier = Modifier.width(100.dp),
                arrangement = Arrangement.Start,
                alignment = Alignment.Top,
            ) {
                BoundedScrollColumn(
                    modifier = forwardedModifier.height(80.dp).verticalScroll(rememberScrollState()),
                    arrangement = Arrangement.Top,
                    alignment = Alignment.Start,
                ) {
                    Box(
                        modifier = clearScrollChildModifier()
                            .then(forwardedModifier)
                            .size(width = 40.dp, height = 40.dp)
                            .testTag("cleared-child"),
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("cleared-child").assertHeightIsEqualTo(40.dp)
    }

    @Test
    fun intrinsicsClampUnrepresentableMainAxisSpaceForFillChildrenOnBothAxes() {
        val expectedMaxConstraintPx = 262_142
        val unrepresentablePx = expectedMaxConstraintPx + 1
        var columnUnbounded = MeasuredIntrinsics()
        var rowUnbounded = MeasuredIntrinsics()
        var columnBounded = MeasuredIntrinsics()
        var rowBounded = MeasuredIntrinsics()
        val columnChildHeights = mutableListOf<Int>()
        val rowChildWidths = mutableListOf<Int>()
        val weightedColumnHeights = mutableListOf<Int>()
        val weightedRowWidths = mutableListOf<Int>()

        composeTestRule.setContent {
            Column {
                MeasureIntrinsics(onMeasured = { columnUnbounded = it }) {
                    BoundedScrollColumn(
                        arrangement = Arrangement.Top,
                        alignment = Alignment.Start,
                    ) {
                        Layout(
                            content = {},
                            modifier = Modifier.fillMaxWidth(),
                            measurePolicy = recordingIntrinsicChildPolicy(
                                minWidth = 24,
                                maxWidth = 36,
                                minHeight = unrepresentablePx,
                                maxHeight = unrepresentablePx,
                                onWidthQueryHeight = { columnChildHeights.add(it) },
                            ),
                        )
                    }
                }
                MeasureIntrinsics(onMeasured = { rowUnbounded = it }) {
                    BoundedScrollRow(
                        arrangement = Arrangement.Start,
                        alignment = Alignment.Top,
                    ) {
                        Layout(
                            content = {},
                            modifier = Modifier.fillMaxHeight(),
                            measurePolicy = recordingIntrinsicChildPolicy(
                                minWidth = unrepresentablePx,
                                maxWidth = unrepresentablePx,
                                minHeight = 24,
                                maxHeight = 36,
                                onHeightQueryWidth = { rowChildWidths.add(it) },
                            ),
                        )
                    }
                }
                MeasureIntrinsics(available = MAX_SCROLL_CONTENT_PX, onMeasured = { columnBounded = it }) {
                    BoundedScrollColumn(
                        arrangement = Arrangement.Top,
                        alignment = Alignment.Start,
                    ) {
                        Layout(
                            content = {},
                            modifier = Modifier.fillMaxWidth(),
                            measurePolicy = intrinsicChildPolicy(
                                minWidth = 18,
                                maxWidth = 28,
                                minHeight = 10,
                                maxHeight = 10,
                            ),
                        )
                        Layout(
                            content = {},
                            modifier = scrollChildModifier(1f, null).fillMaxWidth(),
                            measurePolicy = recordingIntrinsicChildPolicy(
                                minWidth = 22,
                                maxWidth = 32,
                                minHeight = 10,
                                maxHeight = 20,
                                onWidthQueryHeight = { weightedColumnHeights.add(it) },
                            ),
                        )
                    }
                }
                MeasureIntrinsics(available = MAX_SCROLL_CONTENT_PX, onMeasured = { rowBounded = it }) {
                    BoundedScrollRow(
                        arrangement = Arrangement.Start,
                        alignment = Alignment.Top,
                    ) {
                        Layout(
                            content = {},
                            modifier = Modifier.fillMaxHeight(),
                            measurePolicy = intrinsicChildPolicy(
                                minWidth = 10,
                                maxWidth = 10,
                                minHeight = 18,
                                maxHeight = 28,
                            ),
                        )
                        Layout(
                            content = {},
                            modifier = scrollChildModifier(1f, null).fillMaxHeight(),
                            measurePolicy = recordingIntrinsicChildPolicy(
                                minWidth = 10,
                                maxWidth = 20,
                                minHeight = 22,
                                maxHeight = 32,
                                onHeightQueryWidth = { weightedRowWidths.add(it) },
                            ),
                        )
                    }
                }
            }
        }

        composeTestRule.runOnIdle {
            assertEquals(24, columnUnbounded.minWidth)
            assertEquals(36, columnUnbounded.maxWidth)
            assertEquals(24, rowUnbounded.minHeight)
            assertEquals(36, rowUnbounded.maxHeight)
            assertEquals(listOf(expectedMaxConstraintPx, expectedMaxConstraintPx), columnChildHeights)
            assertEquals(listOf(expectedMaxConstraintPx, expectedMaxConstraintPx), rowChildWidths)
            assertEquals(listOf(expectedMaxConstraintPx, expectedMaxConstraintPx), weightedColumnHeights)
            assertEquals(listOf(expectedMaxConstraintPx, expectedMaxConstraintPx), weightedRowWidths)
            assertEquals(22, columnBounded.minWidth)
            assertEquals(32, columnBounded.maxWidth)
            assertEquals(22, rowBounded.minHeight)
            assertEquals(32, rowBounded.maxHeight)
        }
    }

    @Test
    @Config(qualifiers = "xxxhdpi")
    fun dcuiStretchScrollableContainersWithOversizedChildDoNotCrash() {
        val tallBoxes = List(20) { fixedBoxJson(widthDp = 40, heightDp = 5_000) }.joinToString(",")
        val wideBoxes = List(20) { fixedBoxJson(widthDp = 5_000, heightDp = 40) }.joinToString(",")
        val stretchColumn = parseDcuiNode(
            """
            {
              "type": "ScrollableColumn",
              "node": {
                "styles": {
                  "elements": {
                    "own": [
                      {
                        "default": {
                          "dimension": { "height": { "type": "fixed", "value": 100 } },
                          "container": { "alignItems": "stretch" }
                        }
                      }
                    ]
                  }
                },
                "children": [
                  { "type": "Column", "node": { "children": [$tallBoxes] } }
                ]
              }
            }
            """.trimIndent(),
        )
        val stretchRow = parseDcuiNode(
            """
            {
              "type": "ScrollableRow",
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
                  { "type": "Row", "node": { "children": [$wideBoxes] } }
                ]
              }
            }
            """.trimIndent(),
        )

        val factory = LayoutUiModelFactory()
        val offerState = emptyOfferState()
        val layoutComponent = testLayoutComponent()

        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Column {
                    factory.CreateComposable(
                        model = stretchColumn,
                        modifier = Modifier.testTag("stretch-column"),
                        isPressed = false,
                        offerState = offerState,
                        isDarkModeEnabled = false,
                        breakpointIndex = 0,
                    ) {}
                    factory.CreateComposable(
                        model = stretchRow,
                        modifier = Modifier.testTag("stretch-row"),
                        isPressed = false,
                        offerState = offerState,
                        isDarkModeEnabled = false,
                        breakpointIndex = 0,
                    ) {}
                }
            }
        }

        composeTestRule.onNodeWithTag("stretch-column").assertWidthIsEqualTo(40.dp)
        composeTestRule.onNodeWithTag("stretch-row").assertHeightIsEqualTo(40.dp)
    }

    @Test
    @Config(qualifiers = "xxxhdpi")
    fun dcuiScrollableColumnWithTallTextAtMaxLineHeightDoesNotCrash() {
        val tenThousandLines = JSONObject.quote("a\n".repeat(10_000))
        val tenThousandRichTextLines = JSONObject.quote("a<br>".repeat(10_000))
        val basicTextColumn = parseDcuiNode(
            """
            {
              "type": "ScrollableColumn",
              "node": {
                "styles": {
                  "elements": {
                    "own": [
                      {
                        "default": {
                          "dimension": { "height": { "type": "fixed", "value": 100 } }
                        }
                      }
                    ]
                  }
                },
                "children": [
                  {
                    "type": "BasicText",
                    "node": {
                      "value": $tenThousandLines,
                      "styles": {
                        "elements": {
                          "own": [
                            {
                              "default": {
                                "text": { "lineHeight": 512 }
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
            """.trimIndent(),
        )
        val richTextColumn = parseDcuiNode(
            """
            {
              "type": "ScrollableColumn",
              "node": {
                "styles": {
                  "elements": {
                    "own": [
                      {
                        "default": {
                          "dimension": { "height": { "type": "fixed", "value": 100 } }
                        }
                      }
                    ]
                  }
                },
                "children": [
                  {
                    "type": "RichText",
                    "node": {
                      "value": $tenThousandRichTextLines,
                      "styles": {
                        "elements": {
                          "own": [
                            {
                              "default": {
                                "text": { "lineHeight": 512 }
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
            """.trimIndent(),
        )

        val factory = LayoutUiModelFactory()
        val offerState = emptyOfferState()
        val layoutComponent = testLayoutComponent()

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layoutComponent,
                LocalFontFamilyProvider provides persistentMapOf(),
            ) {
                Column {
                    factory.CreateComposable(
                        model = basicTextColumn,
                        modifier = Modifier.testTag("tall-basic-text-column"),
                        isPressed = false,
                        offerState = offerState,
                        isDarkModeEnabled = false,
                        breakpointIndex = 0,
                    ) {}
                    factory.CreateComposable(
                        model = richTextColumn,
                        modifier = Modifier.testTag("tall-rich-text-column"),
                        isPressed = false,
                        offerState = offerState,
                        isDarkModeEnabled = false,
                        breakpointIndex = 0,
                    ) {}
                }
            }
        }

        val expectedCeiling = boundTextMaxLines(
            requestedLineLimit = Int.MAX_VALUE,
            lineHeightSp = 512f,
            fontSizeSp = null,
            density = 4f,
            fontScale = 1f,
        )
        composeTestRule.onNodeWithTag("tall-basic-text-column").assertHeightIsEqualTo(100.dp)
        composeTestRule.onNodeWithTag("tall-rich-text-column").assertHeightIsEqualTo(100.dp)
        val basicLayout = textLayoutResultIn("tall-basic-text-column")
        val richLayout = textLayoutResultIn("tall-rich-text-column")
        assertEquals(expectedCeiling, basicLayout.lineCount)
        assertTrue(basicLayout.size.height in 1..MAX_SCROLL_CONTENT_PX)
        assertEquals(expectedCeiling, richLayout.lineCount)
        assertTrue(richLayout.size.height in 1..MAX_SCROLL_CONTENT_PX)
    }

    @Test
    @Config(qualifiers = "xxxhdpi")
    fun dcuiScrollableColumnWithEnlargedRichTextSpanBoundsLineCountAndHeight() {
        val enlargedSpanLines = JSONObject.quote(
            "<big>".repeat(15) + "a<br>".repeat(2_500) + "a" + "</big>".repeat(15),
        )
        val spanColumn = parseDcuiNode(
            """
            {
              "type": "ScrollableColumn",
              "node": {
                "styles": {
                  "elements": {
                    "own": [
                      {
                        "default": {
                          "dimension": { "height": { "type": "fixed", "value": 100 } }
                        }
                      }
                    ]
                  }
                },
                "children": [
                  {
                    "type": "RichText",
                    "node": {
                      "value": $enlargedSpanLines
                    }
                  }
                ]
              }
            }
            """.trimIndent(),
        )

        val factory = LayoutUiModelFactory()
        val offerState = emptyOfferState()
        val layoutComponent = testLayoutComponent()

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layoutComponent,
                LocalFontFamilyProvider provides persistentMapOf(),
            ) {
                factory.CreateComposable(
                    model = spanColumn,
                    modifier = Modifier.testTag("enlarged-span-column"),
                    isPressed = false,
                    offerState = offerState,
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                ) {}
            }
        }

        val expectedCeiling = boundTextMaxLines(
            requestedLineLimit = Int.MAX_VALUE,
            lineHeightSp = null,
            fontSizeSp = MAX_TEXT_FONT_SIZE_SP,
            density = 4f,
            fontScale = 1f,
        )
        composeTestRule.onNodeWithTag("enlarged-span-column").assertHeightIsEqualTo(100.dp)
        val layout = textLayoutResultIn("enlarged-span-column")
        assertEquals(expectedCeiling, layout.lineCount)
        assertTrue(layout.size.height in 1..MAX_SCROLL_CONTENT_PX)
    }

    @Test
    @Config(qualifiers = "xxxhdpi")
    fun dcuiScrollableColumnWithEnlargedRichTextLinkBoundsLineCountAndHeight() {
        val enlargedLinkLines = JSONObject.quote(
            "<a href='https://example.com'>" + "a<br>".repeat(2_500) + "a</a>",
        )
        val linkColumn = parseDcuiNode(
            """
            {
              "type": "ScrollableColumn",
              "node": {
                "styles": {
                  "elements": {
                    "own": [
                      {
                        "default": {
                          "dimension": { "height": { "type": "fixed", "value": 100 } }
                        }
                      }
                    ]
                  }
                },
                "children": [
                  {
                    "type": "RichText",
                    "node": {
                      "value": $enlargedLinkLines,
                      "styles": {
                        "elements": {
                          "own": [
                            {
                              "default": {
                                "text": { "fontSize": 16 }
                              }
                            }
                          ],
                          "link": [
                            {
                              "default": {
                                "text": { "fontSize": 256 }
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
            """.trimIndent(),
        )

        val factory = LayoutUiModelFactory()
        val offerState = emptyOfferState()
        val layoutComponent = testLayoutComponent()

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layoutComponent,
                LocalFontFamilyProvider provides persistentMapOf(),
            ) {
                factory.CreateComposable(
                    model = linkColumn,
                    modifier = Modifier.testTag("enlarged-link-column"),
                    isPressed = false,
                    offerState = offerState,
                    isDarkModeEnabled = false,
                    breakpointIndex = 0,
                ) {}
            }
        }

        val expectedCeiling = boundTextMaxLines(
            requestedLineLimit = Int.MAX_VALUE,
            lineHeightSp = null,
            fontSizeSp = MAX_TEXT_FONT_SIZE_SP,
            density = 4f,
            fontScale = 1f,
        )
        composeTestRule.onNodeWithTag("enlarged-link-column").assertHeightIsEqualTo(100.dp)
        val layout = textLayoutResultIn("enlarged-link-column")
        assertEquals(expectedCeiling, layout.lineCount)
        assertTrue(layout.size.height in 1..MAX_SCROLL_CONTENT_PX)
    }

    @Test
    @Config(qualifiers = "xxxhdpi")
    fun dcuiScrollableColumnWithNestedBaselineShiftRichTextBoundsLineCountAndHeight() {
        val supOpen = "<sup>".repeat(15)
        val supClose = "</sup>".repeat(15)
        val subOpen = "<sub>".repeat(15)
        val subClose = "</sub>".repeat(15)
        val nestedSuperscriptLines = JSONObject.quote(
            supOpen + "a<br>".repeat(500) + "a" + supClose,
        )
        val nestedSubscriptLines = JSONObject.quote(
            subOpen + "a<br>".repeat(500) + "a" + subClose,
        )
        val mixedLine = supOpen + "a" + supClose + subOpen + "b" + subClose
        val nestedBothOnOneLine = JSONObject.quote(
            (mixedLine + "<br>").repeat(300) + mixedLine,
        )

        fun richTextScrollColumn(quotedHtml: String): LayoutSchemaUiModel = parseDcuiNode(
            """
            {
              "type": "ScrollableColumn",
              "node": {
                "styles": {
                  "elements": {
                    "own": [
                      {
                        "default": {
                          "dimension": { "height": { "type": "fixed", "value": 100 } }
                        }
                      }
                    ]
                  }
                },
                "children": [
                  {
                    "type": "RichText",
                    "node": {
                      "value": $quotedHtml,
                      "styles": {
                        "elements": {
                          "own": [
                            {
                              "default": {
                                "text": { "fontSize": 256 }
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
            """.trimIndent(),
        )

        val superscriptColumn = richTextScrollColumn(nestedSuperscriptLines)
        val subscriptColumn = richTextScrollColumn(nestedSubscriptLines)
        val mixedColumn = richTextScrollColumn(nestedBothOnOneLine)

        val factory = LayoutUiModelFactory()
        val offerState = emptyOfferState()
        val layoutComponent = testLayoutComponent()

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layoutComponent,
                LocalFontFamilyProvider provides persistentMapOf(),
            ) {
                Column {
                    factory.CreateComposable(
                        model = superscriptColumn,
                        modifier = Modifier.testTag("nested-superscript-column"),
                        isPressed = false,
                        offerState = offerState,
                        isDarkModeEnabled = false,
                        breakpointIndex = 0,
                    ) {}
                    factory.CreateComposable(
                        model = subscriptColumn,
                        modifier = Modifier.testTag("nested-subscript-column"),
                        isPressed = false,
                        offerState = offerState,
                        isDarkModeEnabled = false,
                        breakpointIndex = 0,
                    ) {}
                    factory.CreateComposable(
                        model = mixedColumn,
                        modifier = Modifier.testTag("nested-mixed-shift-column"),
                        isPressed = false,
                        offerState = offerState,
                        isDarkModeEnabled = false,
                        breakpointIndex = 0,
                    ) {}
                }
            }
        }

        val expectedSingleDirectionCeiling = boundTextMaxLines(
            requestedLineLimit = Int.MAX_VALUE,
            lineHeightSp = null,
            fontSizeSp = MAX_TEXT_FONT_SIZE_SP,
            density = 4f,
            fontScale = 1f,
            baselineShiftDepth = 15,
        )
        val expectedMixedCeiling = boundTextMaxLines(
            requestedLineLimit = Int.MAX_VALUE,
            lineHeightSp = null,
            fontSizeSp = MAX_TEXT_FONT_SIZE_SP,
            density = 4f,
            fontScale = 1f,
            baselineShiftDepth = 30,
        )

        composeTestRule.onNodeWithTag("nested-superscript-column").assertHeightIsEqualTo(100.dp)
        composeTestRule.onNodeWithTag("nested-subscript-column").assertHeightIsEqualTo(100.dp)
        composeTestRule.onNodeWithTag("nested-mixed-shift-column").assertHeightIsEqualTo(100.dp)

        val superscriptLayout = textLayoutResultIn("nested-superscript-column")
        val subscriptLayout = textLayoutResultIn("nested-subscript-column")
        val mixedLayout = textLayoutResultIn("nested-mixed-shift-column")

        assertEquals(expectedSingleDirectionCeiling, superscriptLayout.lineCount)
        assertTrue(superscriptLayout.size.height in 1..MAX_SCROLL_CONTENT_PX)
        assertEquals(expectedSingleDirectionCeiling, subscriptLayout.lineCount)
        assertTrue(subscriptLayout.size.height in 1..MAX_SCROLL_CONTENT_PX)
        assertEquals(expectedMixedCeiling, mixedLayout.lineCount)
        assertTrue(mixedLayout.size.height in 1..MAX_SCROLL_CONTENT_PX)
    }

    @Test
    fun boundedTextMaxLinesIgnoresTallAmbientLocalTextStyle() {
        var computedMaxLines = 0
        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 4f, fontScale = 1f),
                LocalTextStyle provides TextStyle(fontSize = 256.sp, lineHeight = 512.sp),
            ) {
                computedMaxLines = boundedTextMaxLines(
                    requestedLineLimit = Int.MAX_VALUE,
                    textStyle = TextStyle(fontSize = 16.sp),
                )
            }
        }

        assertEquals(MAX_SCROLL_CONTENT_PX / 128, computedMaxLines)
    }

    private fun textLayoutResultIn(containerTag: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        composeTestRule.onNode(
            hasAnyAncestor(hasTestTag(containerTag)) and
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
        )
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.GetTextLayoutResult)
            ?.action
            ?.invoke(results)
        assertTrue("Expected text layout result inside $containerTag", results.isNotEmpty())
        return results[0]
    }

    private fun groupedDistributionExperienceJson(offerLayoutJson: String): String {
        val outerLayoutJson = """
            {
              "breakpoints": { "default": 0 },
              "display": "EMBEDDED",
              "settings": { "closeOnComplete": true },
              "layout": {
                "type": "GroupedDistribution",
                "node": {
                  "viewableItems": [1],
                  "transition": { "type": "FadeInOut", "settings": { "duration": 0 } }
                }
              }
            }
        """.trimIndent()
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
                    "id": "grouped-test",
                    "name": "Grouped Test",
                    "target_element_selector": "Location1",
                    "config": {
                      "instance_guid": "grouped-test-instance",
                      "token": "token",
                      "outer_layout_schema": ${JSONObject.quote(outerLayoutJson)},
                      "slots": [
                        {
                          "instance_guid": "grouped-slot-1",
                          "token": "token",
                          "layout_variant": {
                            "layout_variant_id": "grouped-layout-1",
                            "module_name": "standard-marketing",
                            "layout_variant_schema": ${JSONObject.quote(offerLayoutJson)}
                          },
                          "offer": {
                            "campaign_id": "grouped-campaign-1",
                            "creative": {
                              "referral_creative_id": "grouped-creative-1",
                              "instance_guid": "grouped-creative-guid-1",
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
    }

    private fun testLayoutComponent(): LayoutComponent = LayoutComponent(
        experienceResponse = "",
        parsedExperienceResponse = null,
        location = "",
        startTimeStamp = System.currentTimeMillis(),
        onUxEvent = {},
        onPlatformEvent = {},
        onViewStateChange = {},
        imageLoader = NetworkStrategy().getImageLoader(InstrumentationRegistry.getInstrumentation().targetContext),
        handleUrlByApp = true,
        currentOffer = 0,
        customStates = mapOf(),
        offerCustomStates = mapOf(),
        domainStates = mapOf(),
        edgeToEdgeDisplay = false,
        mainDispatcher = Dispatchers.Main,
        ioDispatcher = Dispatchers.IO,
    )

    private fun emptyOfferState(): OfferUiState = OfferUiState(
        currentOfferIndex = 0,
        lastOfferIndex = 0,
        viewableItems = 1,
        creativeCopy = persistentMapOf(),
        breakpoints = persistentMapOf("default" to 0),
        customState = persistentMapOf(),
    )

    private fun fixedBoxJson(widthDp: Int, heightDp: Int): String = """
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
                        "width": { "type": "fixed", "value": $widthDp },
                        "height": { "type": "fixed", "value": $heightDp }
                      }
                    }
                  }
                ]
              }
            }
          }
        }
    """.trimIndent()

    private fun parseDcuiNode(nodeJson: String): LayoutSchemaUiModel {
        val outerLayoutJson = """
            {
              "breakpoints": { "default": 0 },
              "layout": $nodeJson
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
                    "id": "",
                    "name": "",
                    "target_element_selector": "",
                    "config": {
                      "instance_guid": "",
                      "token": "",
                      "outer_layout_schema": ${JSONObject.quote(outerLayoutJson)},
                      "slots": []
                    }
                  }
                }
              ]
            }
        """.trimIndent()
        return ExperienceModelMapperImpl(experienceJson, DataBindingImpl())
            .transformResponse()
            .getOrThrow()
            .plugins[0]
            .outerLayoutSchema!!
    }

    private data class MeasuredIntrinsics(val minWidth: Int = -1, val maxWidth: Int = -1, val minHeight: Int = -1, val maxHeight: Int = -1)

    @Composable
    private fun MeasureIntrinsics(
        available: Int = Constraints.Infinity,
        onMeasured: (MeasuredIntrinsics) -> Unit,
        content: @Composable () -> Unit,
    ) {
        Layout(content = content) { measurables, _ ->
            val child = measurables.single()
            onMeasured(
                MeasuredIntrinsics(
                    minWidth = child.minIntrinsicWidth(available),
                    maxWidth = child.maxIntrinsicWidth(available),
                    minHeight = child.minIntrinsicHeight(available),
                    maxHeight = child.maxIntrinsicHeight(available),
                ),
            )
            layout(0, 0) {}
        }
    }

    private fun recordingIntrinsicChildPolicy(
        minWidth: Int,
        maxWidth: Int,
        minHeight: Int,
        maxHeight: Int,
        onWidthQueryHeight: (Int) -> Unit = {},
        onHeightQueryWidth: (Int) -> Unit = {},
    ): MeasurePolicy = object : MeasurePolicy {
        override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult = layout(minWidth, minHeight) {}

        override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int {
            onWidthQueryHeight(height)
            return minWidth
        }

        override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int {
            onWidthQueryHeight(height)
            return maxWidth
        }

        override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int {
            onHeightQueryWidth(width)
            return minHeight
        }

        override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int {
            onHeightQueryWidth(width)
            return maxHeight
        }
    }

    private fun intrinsicChildPolicy(minWidth: Int, maxWidth: Int, minHeight: Int, maxHeight: Int): MeasurePolicy = object : MeasurePolicy {
        override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult = layout(0, 0) {}

        override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int = minWidth

        override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int = maxWidth

        override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int = minHeight

        override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int = maxHeight
    }
}
