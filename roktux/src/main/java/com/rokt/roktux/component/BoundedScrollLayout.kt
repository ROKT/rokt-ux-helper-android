package com.rokt.roktux.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

// Compose layout results use 24 bits per dimension (16,777,215 px). Cap well below that ceiling
// so surrounding padding, margins, or wrapper layouts cannot push a capped container over the limit.
internal const val MAX_SCROLL_CONTENT_PX = (1 shl 22) - 1

// Cap distinct available-space evaluations per (policy, query kind) in one intrinsic pass so
// adversarial nesting stays linear in tree size while normal and wide linear traversals stay exact.
internal const val MAX_DISTINCT_QUERIES_PER_POLICY_KIND = 16

private enum class IntrinsicQueryKind {
    MIN_WIDTH,
    MAX_WIDTH,
    MIN_HEIGHT,
    MAX_HEIGHT,
}

private data class IntrinsicPolicyKindKey(val policy: ScrollMeasurePolicy, val kind: IntrinsicQueryKind)

private data class IntrinsicCacheKey(val policy: ScrollMeasurePolicy, val kind: IntrinsicQueryKind, val available: Int)

private data class CachedIntrinsicEntry(val available: Int, val result: Int)

private class IntrinsicQuerySession {
    val cache = HashMap<IntrinsicCacheKey, Int>()
    val entries = HashMap<IntrinsicPolicyKindKey, ArrayList<CachedIntrinsicEntry>>()
}

private val intrinsicSessionLocal = ThreadLocal<IntrinsicQuerySession?>()

internal data class ScrollContentExtent(val size: Int, val childSizes: IntArray, val trailingGap: Int = 0)

internal fun boundScrollContent(sizes: IntArray, spacing: Int, limit: Int): ScrollContentExtent {
    val safeSpacing = spacing.coerceAtLeast(0)
    val safeLimit = limit.coerceAtLeast(0)
    var remaining = safeLimit
    sizes.forEachIndexed { index, size ->
        val safeSize = size.coerceAtLeast(0)
        if (safeSize > remaining) {
            val visibleSizes = sizes.copyOf(index + 1)
            visibleSizes[index] = remaining
            return ScrollContentExtent(safeLimit, visibleSizes)
        }
        remaining -= safeSize
        if (index != sizes.lastIndex) {
            if (safeSpacing > remaining) {
                return ScrollContentExtent(safeLimit, sizes.copyOf(index + 1), trailingGap = remaining)
            }
            remaining -= safeSpacing
        }
    }
    return ScrollContentExtent(safeLimit - remaining, sizes)
}

private data class ScrollChildData(val weight: Float?, val alignmentBias: Float?) : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = this@ScrollChildData
}

private object ClearScrollChildData : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any? =
        if (parentData is ScrollChildData) null else parentData
}

internal fun scrollChildModifier(weight: Float?, alignmentBias: Float?): Modifier =
    if (weight == null && alignmentBias == null) Modifier else ScrollChildData(weight, alignmentBias)

internal fun clearScrollChildModifier(): Modifier = ClearScrollChildData

@Composable
internal fun BoundedScrollRow(
    arrangement: Arrangement.Horizontal,
    alignment: Alignment.Vertical,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val policy = remember(arrangement, alignment) {
        ScrollMeasurePolicy(
            horizontal = true,
            spacing = arrangement.spacing,
            arrange = { size, children, positions ->
                with(arrangement) { arrange(size, children, layoutDirection, positions) }
            },
            align = { child, space, bias ->
                (bias?.let { BiasAlignment.Vertical(it) } ?: alignment).align(child, space)
            },
        )
    }
    Layout(content = content, modifier = modifier, measurePolicy = policy)
}

@Composable
internal fun BoundedScrollColumn(
    arrangement: Arrangement.Vertical,
    alignment: Alignment.Horizontal,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val policy = remember(arrangement, alignment) {
        ScrollMeasurePolicy(
            horizontal = false,
            spacing = arrangement.spacing,
            arrange = { size, children, positions -> with(arrangement) { arrange(size, children, positions) } },
            align = { child, space, bias ->
                (bias?.let { BiasAlignment.Horizontal(it) } ?: alignment).align(child, space, layoutDirection)
            },
        )
    }
    Layout(content = content, modifier = modifier, measurePolicy = policy)
}

private fun Int.coerceIntrinsicConstraint(): Int = if (this == Constraints.Infinity) {
    Constraints.Infinity
} else {
    coerceIn(0, COMPOSE_CONSTRAINTS_XLARGE_MAX)
}

private class ScrollMeasurePolicy(
    private val horizontal: Boolean,
    private val spacing: Dp,
    private val arrange: MeasureScope.(Int, IntArray, IntArray) -> Unit,
    private val align: MeasureScope.(Int, Int, Float?) -> Int,
) : MeasurePolicy {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val mainMin = if (horizontal) constraints.minWidth else constraints.minHeight
        val mainMax = if (horizontal) constraints.maxWidth else constraints.maxHeight
        val crossMin = if (horizontal) constraints.minHeight else constraints.minWidth
        val crossMax = if (horizontal) constraints.maxHeight else constraints.maxWidth
        val mainAxisUnbounded = mainMax == Constraints.Infinity
        val gap = spacing.roundToPx()
        val gapLong = gap.toLong()
        val data = measurables.map { it.parentData as? ScrollChildData }
        val sizes = IntArray(measurables.size)
        var crossSize = crossMin
        var fixedSpace = 0L
        var spaceAfterLastNoWeight = 0L
        var weightChildrenCount = 0
        var totalWeight = 0.0
        var composeTotalWeight = 0f

        // When the main axis is unbounded, keep child measurement unbounded so fill modifiers and nested
        // scrollers or carousels do not use the content limit as their viewport. When bounded, pass the
        // remaining space to match Compose's Row and Column behavior.
        val placeables = Array(measurables.size) { index ->
            val weight = data[index]?.weight
            if (weight == null) {
                val childMaxMain = if (mainAxisUnbounded) {
                    Constraints.Infinity
                } else {
                    (mainMax - fixedSpace).coerceAtLeast(0L).toInt()
                }
                val childConstraints = if (horizontal) {
                    Constraints(minWidth = 0, maxWidth = childMaxMain, minHeight = 0, maxHeight = crossMax)
                } else {
                    Constraints(minWidth = 0, maxWidth = crossMax, minHeight = 0, maxHeight = childMaxMain)
                }
                measurables[index].measure(childConstraints).also { child ->
                    val childMain = if (horizontal) child.width else child.height
                    sizes[index] = childMain
                    spaceAfterLastNoWeight = if (mainAxisUnbounded) {
                        gapLong
                    } else {
                        minOf(gapLong, (mainMax - fixedSpace - childMain).coerceAtLeast(0L))
                    }
                    fixedSpace += childMain + spaceAfterLastNoWeight
                    crossSize = maxOf(crossSize, if (horizontal) child.height else child.width)
                }
            } else {
                weightChildrenCount++
                totalWeight += weight
                composeTotalWeight += weight
                null
            }
        }

        if (weightChildrenCount == 0) {
            fixedSpace -= spaceAfterLastNoWeight
        }

        var weightedTotal = 0L
        // Match Row/Column: distribute remaining parent max when bounded, or remaining minimum when unbounded.
        if (weightChildrenCount > 0) {
            val targetSpace = if (mainAxisUnbounded) mainMin else mainMax
            val arrangementSpacingTotal = gapLong * (weightChildrenCount - 1)
            val weightedSpace = (targetSpace - fixedSpace - arrangementSpacingTotal).coerceAtLeast(0L)
            val unit = weightedSpace / composeTotalWeight
            val shares = IntArray(data.size) { index ->
                val weight = data[index]?.weight ?: 0f
                if (composeTotalWeight.isFinite() && unit.isFinite()) {
                    (unit * weight).roundToInt()
                } else {
                    (weight / totalWeight * weightedSpace).roundToInt()
                }
            }
            var remainder = weightedSpace - shares.sumOf { it.toLong() }
            for (index in placeables.indices) {
                if (placeables[index] != null) continue
                val adjustment = remainder.sign
                remainder -= adjustment
                val share = (shares[index].toLong() + adjustment).coerceIn(0L, MAX_SCROLL_CONTENT_PX.toLong()).toInt()
                val childConstraints = if (horizontal) {
                    Constraints.fitPrioritizingWidth(
                        minWidth = share,
                        maxWidth = share,
                        minHeight = 0,
                        maxHeight = crossMax,
                    )
                } else {
                    Constraints.fitPrioritizingHeight(
                        minWidth = 0,
                        maxWidth = crossMax,
                        minHeight = share,
                        maxHeight = share,
                    )
                }
                val child = measurables[index].measure(childConstraints)
                placeables[index] = child
                val childMain = if (horizontal) child.width else child.height
                sizes[index] = childMain
                weightedTotal += childMain
                crossSize = maxOf(crossSize, if (horizontal) child.height else child.width)
            }
            weightedTotal = (weightedTotal + arrangementSpacingTotal).coerceAtLeast(0L)
        }

        crossSize = crossSize.coerceAtMost(MAX_SCROLL_CONTENT_PX)
        if (!mainAxisUnbounded) {
            val contentSize = (fixedSpace + weightedTotal).coerceAtLeast(0L)
            val mainSize = maxOf(contentSize, mainMin.toLong())
                .coerceAtMost(minOf(mainMax, MAX_SCROLL_CONTENT_PX).toLong())
                .toInt()
            val positions = IntArray(sizes.size)
            arrange(mainSize, sizes, positions)
            return layout(if (horizontal) mainSize else crossSize, if (horizontal) crossSize else mainSize) {
                for (index in positions.indices) {
                    val child = checkNotNull(placeables[index])
                    val cross = align(
                        if (horizontal) child.height else child.width,
                        crossSize,
                        data[index]?.alignmentBias,
                    )
                    if (horizontal) {
                        child.place(positions[index], cross)
                    } else {
                        child.place(cross, positions[index])
                    }
                }
            }
        }

        val extent = boundScrollContent(sizes, gap, MAX_SCROLL_CONTENT_PX)
        val mainSize = maxOf(extent.size, mainMin).coerceAtMost(MAX_SCROLL_CONTENT_PX)
        val positions = IntArray(extent.childSizes.size)
        val arrangeSize = (mainSize - extent.trailingGap).coerceAtLeast(0)
        arrange(arrangeSize, extent.childSizes, positions)
        if (horizontal && layoutDirection == LayoutDirection.Rtl && extent.trailingGap > 0) {
            for (index in positions.indices) {
                positions[index] += extent.trailingGap
            }
        }
        return layout(if (horizontal) mainSize else crossSize, if (horizontal) crossSize else mainSize) {
            for (index in positions.indices) {
                val child = checkNotNull(placeables[index])
                val cross = align(if (horizontal) child.height else child.width, crossSize, data[index]?.alignmentBias)
                if (horizontal) {
                    // The viewport clips any partial final item. In RTL retain its right (logical leading) edge.
                    val inset =
                        if (layoutDirection == LayoutDirection.Rtl) extent.childSizes[index] - child.width else 0
                    child.place(positions[index] + inset, cross)
                } else {
                    child.place(cross, positions[index])
                }
            }
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
        memoisedIntrinsic(IntrinsicQueryKind.MIN_WIDTH, height) {
            if (horizontal) {
                val safeHeight = height.coerceIntrinsicConstraint()
                intrinsicMain(measurables) { it.minIntrinsicWidth(safeHeight) }
            } else {
                intrinsicCross(measurables, height, { it.maxIntrinsicHeight(Constraints.Infinity) }) { child, space ->
                    child.minIntrinsicWidth(space)
                }
            }
        }

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
        memoisedIntrinsic(IntrinsicQueryKind.MIN_HEIGHT, width) {
            if (horizontal) {
                intrinsicCross(measurables, width, { it.maxIntrinsicWidth(Constraints.Infinity) }) { child, space ->
                    child.minIntrinsicHeight(space)
                }
            } else {
                val safeWidth = width.coerceIntrinsicConstraint()
                intrinsicMain(measurables) { it.minIntrinsicHeight(safeWidth) }
            }
        }

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
        memoisedIntrinsic(IntrinsicQueryKind.MAX_WIDTH, height) {
            if (horizontal) {
                val safeHeight = height.coerceIntrinsicConstraint()
                intrinsicMain(measurables) { it.maxIntrinsicWidth(safeHeight) }
            } else {
                intrinsicCross(measurables, height, { it.maxIntrinsicHeight(Constraints.Infinity) }) { child, space ->
                    child.maxIntrinsicWidth(space)
                }
            }
        }

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
        memoisedIntrinsic(IntrinsicQueryKind.MAX_HEIGHT, width) {
            if (horizontal) {
                intrinsicCross(measurables, width, { it.maxIntrinsicWidth(Constraints.Infinity) }) { child, space ->
                    child.maxIntrinsicHeight(space)
                }
            } else {
                val safeWidth = width.coerceIntrinsicConstraint()
                intrinsicMain(measurables) { it.maxIntrinsicHeight(safeWidth) }
            }
        }

    private inline fun memoisedIntrinsic(kind: IntrinsicQueryKind, available: Int, compute: () -> Int): Int {
        val existing = intrinsicSessionLocal.get()
        val isRoot = existing == null
        val session = existing ?: IntrinsicQuerySession().also { intrinsicSessionLocal.set(it) }
        return try {
            val cacheKey = IntrinsicCacheKey(this, kind, available)
            session.cache[cacheKey]?.let { return it }

            val policyKindKey = IntrinsicPolicyKindKey(this, kind)
            val policyEntries = session.entries.getOrPut(policyKindKey) { ArrayList() }
            if (policyEntries.size >= MAX_DISTINCT_QUERIES_PER_POLICY_KIND) {
                return nearestCachedResult(policyEntries, available)
            }

            val result = compute()
            session.cache[cacheKey] = result
            policyEntries.add(CachedIntrinsicEntry(available, result))
            result
        } finally {
            if (isRoot) {
                intrinsicSessionLocal.remove()
            }
        }
    }

    private fun nearestCachedResult(entries: List<CachedIntrinsicEntry>, available: Int): Int {
        if (entries.isEmpty()) return 0
        var best = entries[0]
        var bestDistance = abs(best.available.toLong() - available.toLong())
        for (index in 1 until entries.size) {
            val candidate = entries[index]
            val distance = abs(candidate.available.toLong() - available.toLong())
            if (distance < bestDistance || (distance == bestDistance && candidate.available < best.available)) {
                best = candidate
                bestDistance = distance
            }
        }
        return best.result
    }

    private inline fun IntrinsicMeasureScope.intrinsicMain(
        children: List<IntrinsicMeasurable>,
        mainSize: (IntrinsicMeasurable) -> Int,
    ): Int {
        var fixedSize = spacing.roundToPx().toLong() * (children.size - 1).coerceAtLeast(0)
        var weightUnit = 0
        var totalWeight = 0f
        for (child in children) {
            val size = mainSize(child)
            val weight = (child.parentData as? ScrollChildData)?.weight
            if (weight == null) {
                fixedSize += size
            } else {
                // Preserve the Float rounding used by a regular Row or Column.
                weightUnit = maxOf(weightUnit, (size / weight).roundToInt())
                totalWeight += weight
            }
        }
        val weightedSize = if (weightUnit == 0) 0 else (weightUnit * totalWeight).roundToInt()
        return (fixedSize + weightedSize).coerceIn(0L, MAX_SCROLL_CONTENT_PX.toLong()).toInt()
    }

    private inline fun IntrinsicMeasureScope.intrinsicCross(
        children: List<IntrinsicMeasurable>,
        mainAxisAvailable: Int,
        mainSize: (IntrinsicMeasurable) -> Int,
        crossSize: (IntrinsicMeasurable, Int) -> Int,
    ): Int {
        if (children.isEmpty()) return 0
        val gap = spacing.roundToPx().toLong()
        var fixedSpace = if (mainAxisAvailable == Constraints.Infinity) {
            0L
        } else {
            minOf(gap * (children.size - 1), mainAxisAvailable.toLong())
        }
        var crossAxisMax = 0
        var totalWeight = 0f
        for (child in children) {
            val weight = (child.parentData as? ScrollChildData)?.weight
            if (weight == null) {
                val size = mainSize(child).coerceAtLeast(0)
                val occupied = if (mainAxisAvailable == Constraints.Infinity) {
                    size
                } else {
                    val remaining = (mainAxisAvailable - fixedSpace).coerceAtLeast(0L).toInt()
                    minOf(size, remaining)
                }
                fixedSpace += occupied
                crossAxisMax = maxOf(crossAxisMax, crossSize(child, occupied.coerceIntrinsicConstraint()))
            } else {
                totalWeight += weight
            }
        }
        if (totalWeight > 0f) {
            val weightUnit = if (mainAxisAvailable == Constraints.Infinity) {
                Float.POSITIVE_INFINITY
            } else {
                (mainAxisAvailable - fixedSpace).coerceAtLeast(0L) / totalWeight
            }
            for (child in children) {
                val weight = (child.parentData as? ScrollChildData)?.weight ?: continue
                val childMainSpace = if (weightUnit.isFinite()) {
                    (weightUnit * weight).roundToInt().coerceIn(0, COMPOSE_CONSTRAINTS_XLARGE_MAX)
                } else {
                    Constraints.Infinity
                }
                crossAxisMax = maxOf(crossAxisMax, crossSize(child, childMainSpace))
            }
        }
        return crossAxisMax.coerceIn(0, MAX_SCROLL_CONTENT_PX)
    }
}
