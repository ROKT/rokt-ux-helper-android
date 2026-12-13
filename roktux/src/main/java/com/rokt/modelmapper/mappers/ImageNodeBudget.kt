package com.rokt.modelmapper.mappers

import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.network.model.EqualityWhenCondition
import com.rokt.network.model.LayoutSchemaModel
import com.rokt.network.model.OrderableWhenCondition
import com.rokt.network.model.WhenPredicate
import com.rokt.roktux.logging.RoktUXLogger

internal const val MAX_IMAGE_NODES_PER_LAYOUT = 32
internal const val MAX_CLOSE_BUTTON_IMAGE_NODES_PER_LAYOUT = 2

internal class ImageNodeBudget private constructor(
    limit: Int,
    private val rootLimit: Int,
    private val logState: WarningLogState,
    private var closeButtonReserveLimit: Int = MAX_CLOSE_BUTTON_IMAGE_NODES_PER_LAYOUT,
    internal val allowCloseButtonReserve: Boolean = false,
) {
    constructor(limit: Int = MAX_IMAGE_NODES_PER_LAYOUT) : this(
        limit = limit,
        rootLimit = limit,
        logState = WarningLogState(),
    )

    private class WarningLogState(var warningLogged: Boolean = false)

    var limit: Int = limit
        private set

    var used: Int = 0
        private set

    var closeButtonReserveUsed: Int = 0
        private set

    var omittedAnyImage: Boolean = false
        private set

    val remaining: Int
        get() = (limit - used).coerceAtLeast(0)

    val closeButtonReserveRemaining: Int
        get() = (closeButtonReserveLimit - closeButtonReserveUsed).coerceAtLeast(0)

    fun tryAcquire(): Boolean {
        if (used < limit) {
            used++
            return true
        }
        if (allowCloseButtonReserve && closeButtonReserveUsed < closeButtonReserveLimit) {
            closeButtonReserveUsed++
            return true
        }
        omittedAnyImage = true
        if (!logState.warningLogged) {
            logState.warningLogged = true
            RoktUXLogger.warning {
                "Image node budget of $rootLimit reached for layout; omitting additional image nodes"
            }
        }
        return false
    }

    fun fork(
        childLimit: Int = remaining,
        childCloseButtonReserveLimit: Int = closeButtonReserveRemaining,
    ): ImageNodeBudget = ImageNodeBudget(
        limit = childLimit,
        rootLimit = rootLimit,
        logState = logState,
        closeButtonReserveLimit = childCloseButtonReserveLimit,
        allowCloseButtonReserve = allowCloseButtonReserve,
    )

    fun forkForCloseButton(): ImageNodeBudget = ImageNodeBudget(
        limit = remaining,
        rootLimit = rootLimit,
        logState = logState,
        closeButtonReserveLimit = closeButtonReserveRemaining,
        allowCloseButtonReserve = true,
    )

    fun capLimit(maxLimit: Int) {
        limit = minOf(limit, maxLimit.coerceAtLeast(used))
    }

    fun capCloseButtonReserveLimit(maxLimit: Int) {
        closeButtonReserveLimit = minOf(closeButtonReserveLimit, maxLimit.coerceAtLeast(closeButtonReserveUsed))
    }

    fun consume(count: Int) {
        used = (used + count.coerceAtLeast(0)).coerceAtMost(limit)
    }

    fun consumeCloseButtonReserve(count: Int) {
        closeButtonReserveUsed = (closeButtonReserveUsed + count.coerceAtLeast(0)).coerceAtMost(closeButtonReserveLimit)
    }

    fun recordOmission() {
        omittedAnyImage = true
    }
}

internal data class ExclusiveWhenKey(val axis: String, val branch: String, val complementaryBranch: String? = null)

internal fun LayoutSchemaModel.When.exclusiveBudgetKey(): ExclusiveWhenKey? {
    for (entry in node.predicates) {
        when (entry) {
            is WhenPredicate.DarkMode -> {
                val effective = when (entry.predicate.condition) {
                    EqualityWhenCondition.Is -> entry.predicate.value
                    EqualityWhenCondition.IsNot -> !entry.predicate.value
                }
                return ExclusiveWhenKey("darkMode", effective.toString())
            }

            is WhenPredicate.Breakpoint -> {
                when (entry.predicate.condition) {
                    OrderableWhenCondition.Is -> return ExclusiveWhenKey(
                        axis = "breakpoint",
                        branch = "is:${entry.predicate.value}",
                        complementaryBranch = "isNot:${entry.predicate.value}",
                    )

                    OrderableWhenCondition.IsNot -> return ExclusiveWhenKey(
                        axis = "breakpoint",
                        branch = "isNot:${entry.predicate.value}",
                        complementaryBranch = "is:${entry.predicate.value}",
                    )

                    else -> Unit
                }
            }

            is WhenPredicate.CustomState -> {
                if (entry.predicate.condition == OrderableWhenCondition.Is) {
                    return ExclusiveWhenKey("customState:${entry.predicate.key}", entry.predicate.value.toString())
                }
            }

            else -> Unit
        }
    }
    return null
}

internal class SiblingWhenBudgetScope(private val parentBudget: ImageNodeBudget) {
    private val axisBranchBudgets = mutableMapOf<String, MutableMap<String, ImageNodeBudget>>()
    private val axisCharged = mutableMapOf<String, Int>()
    private val axisReserveCharged = mutableMapOf<String, Int>()
    private var breakpointCharged: Int = 0
    private var breakpointReserveCharged: Int = 0
    private val breakpointIsUsed = mutableMapOf<String, Int>()
    private val breakpointIsNotUsed = mutableMapOf<String, Int>()
    private val breakpointIsReserveUsed = mutableMapOf<String, Int>()
    private val breakpointIsNotReserveUsed = mutableMapOf<String, Int>()

    internal class PendingChild(val budget: ImageNodeBudget, private val onFinish: (() -> Unit)? = null) {
        fun finish() {
            onFinish?.invoke()
        }
    }

    fun <T> mapChild(child: LayoutSchemaModel, transform: (ImageNodeBudget) -> T): T {
        val pending = beginChild(child)
        return transform(pending.budget).also { pending.finish() }
    }

    fun beginChild(child: LayoutSchemaModel): PendingChild {
        val key = (child as? LayoutSchemaModel.When)?.exclusiveBudgetKey()
            ?: return PendingChild(budget = parentBudget)
        if (key.axis == "breakpoint") {
            val isNegated = key.branch.startsWith("isNot:")
            val branchValue = key.branch.substringAfter(':', missingDelimiterValue = key.branch)
            return beginBreakpointChild(branchValue, isNegated)
        }
        val branches = axisBranchBudgets.getOrPut(key.axis) { mutableMapOf() }
        val priorReusable = axisCharged[key.axis] ?: 0
        val priorReserveReusable = axisReserveCharged[key.axis] ?: 0
        val currentCap = parentBudget.remaining + priorReusable
        val currentReserveCap = parentBudget.closeButtonReserveRemaining + priorReserveReusable
        val branchBudget = branches.getOrPut(key.branch) {
            parentBudget.fork(childLimit = currentCap, childCloseButtonReserveLimit = currentReserveCap)
        }
        branchBudget.capLimit(currentCap)
        branchBudget.capCloseButtonReserveLimit(currentReserveCap)
        return PendingChild(budget = branchBudget) {
            val afterUsed = branchBudget.used
            if (afterUsed > priorReusable) {
                parentBudget.consume(afterUsed - priorReusable)
                axisCharged[key.axis] = afterUsed
            }
            val afterReserveUsed = branchBudget.closeButtonReserveUsed
            if (afterReserveUsed > priorReserveReusable) {
                parentBudget.consumeCloseButtonReserve(afterReserveUsed - priorReserveReusable)
                axisReserveCharged[key.axis] = afterReserveUsed
            }
            if (branchBudget.omittedAnyImage) {
                parentBudget.recordOmission()
            }
        }
    }

    private fun beginBreakpointChild(value: String, isNegated: Boolean): PendingChild {
        val affectedCurrent = currentAffectedBreakpointUsage(value, isNegated, breakpointIsUsed, breakpointIsNotUsed)
        val allowedDelta = (parentBudget.remaining + breakpointCharged - affectedCurrent).coerceAtLeast(0)
        val affectedReserveCurrent = currentAffectedBreakpointUsage(
            value,
            isNegated,
            breakpointIsReserveUsed,
            breakpointIsNotReserveUsed,
        )
        val allowedReserveDelta =
            (parentBudget.closeButtonReserveRemaining + breakpointReserveCharged - affectedReserveCurrent)
                .coerceAtLeast(0)
        val childBudget = parentBudget.fork(
            childLimit = allowedDelta,
            childCloseButtonReserveLimit = allowedReserveDelta,
        )
        return PendingChild(budget = childBudget) {
            val delta = childBudget.used
            if (delta > 0) {
                if (isNegated) {
                    breakpointIsNotUsed[value] = (breakpointIsNotUsed[value] ?: 0) + delta
                } else {
                    breakpointIsUsed[value] = (breakpointIsUsed[value] ?: 0) + delta
                }
                val newMaxVisible = maxVisibleBreakpointUsage(breakpointIsUsed, breakpointIsNotUsed)
                if (newMaxVisible > breakpointCharged) {
                    parentBudget.consume(newMaxVisible - breakpointCharged)
                    breakpointCharged = newMaxVisible
                }
            }
            val reserveDelta = childBudget.closeButtonReserveUsed
            if (reserveDelta > 0) {
                if (isNegated) {
                    breakpointIsNotReserveUsed[value] = (breakpointIsNotReserveUsed[value] ?: 0) + reserveDelta
                } else {
                    breakpointIsReserveUsed[value] = (breakpointIsReserveUsed[value] ?: 0) + reserveDelta
                }
                val newMaxVisibleReserve = maxVisibleBreakpointUsage(
                    breakpointIsReserveUsed,
                    breakpointIsNotReserveUsed,
                )
                if (newMaxVisibleReserve > breakpointReserveCharged) {
                    parentBudget.consumeCloseButtonReserve(newMaxVisibleReserve - breakpointReserveCharged)
                    breakpointReserveCharged = newMaxVisibleReserve
                }
            }
            if (childBudget.omittedAnyImage) {
                parentBudget.recordOmission()
            }
        }
    }

    private fun currentAffectedBreakpointUsage(
        value: String,
        isNegated: Boolean,
        isUsed: Map<String, Int>,
        isNotUsed: Map<String, Int>,
    ): Int {
        val totalIsNot = isNotUsed.values.sum()
        val knownValues = isUsed.keys + isNotUsed.keys
        return if (isNegated) {
            val maxOther = knownValues
                .asSequence()
                .filter { it != value }
                .maxOfOrNull { breakpoint ->
                    (isUsed[breakpoint] ?: 0) + totalIsNot - (isNotUsed[breakpoint] ?: 0)
                }
                ?: 0
            maxOf(totalIsNot, maxOther)
        } else {
            (isUsed[value] ?: 0) + totalIsNot - (isNotUsed[value] ?: 0)
        }
    }

    private fun maxVisibleBreakpointUsage(isUsed: Map<String, Int>, isNotUsed: Map<String, Int>): Int {
        val totalIsNot = isNotUsed.values.sum()
        val knownValues = isUsed.keys + isNotUsed.keys
        return maxOf(
            totalIsNot,
            knownValues.maxOfOrNull { breakpoint ->
                (isUsed[breakpoint] ?: 0) + totalIsNot - (isNotUsed[breakpoint] ?: 0)
            } ?: 0,
        )
    }
}

internal fun LayoutSchemaUiModel.ImageUiModel.hasRenderableUrl(): Boolean =
    lightUrl.isNotBlank() || !darkUrl.isNullOrBlank()
