package com.rokt.modelmapper.mappers

import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.network.model.EqualityWhenCondition
import com.rokt.network.model.LayoutSchemaModel
import com.rokt.network.model.OrderableWhenCondition
import com.rokt.network.model.OutTransition
import com.rokt.network.model.WhenPredicate
import com.rokt.roktux.logging.RoktUXLogger

internal const val MAX_IMAGE_NODES_PER_LAYOUT = 32
internal const val MAX_CLOSE_BUTTON_IMAGE_NODES_PER_LAYOUT = 2
internal const val MAX_CLOSE_BUTTON_IMAGE_NODES_PER_PLUGIN = 8
internal const val MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT = 16
internal const val MAX_CLOSE_BUTTON_BACKGROUND_IMAGE_NODES_PER_LAYOUT = 2
internal const val MAX_CLOSE_BUTTON_BACKGROUND_IMAGE_NODES_PER_PLUGIN = 8

internal class ImageNodeBudget private constructor(
    limit: Int,
    private val rootLimit: Int,
    private val logState: WarningLogState,
    private var closeButtonReserveLimit: Int = MAX_CLOSE_BUTTON_IMAGE_NODES_PER_LAYOUT,
    internal val allowCloseButtonReserve: Boolean = false,
    backgroundLimit: Int = MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT,
    private val rootBackgroundLimit: Int = backgroundLimit,
    private var closeButtonBackgroundReserveLimit: Int = MAX_CLOSE_BUTTON_BACKGROUND_IMAGE_NODES_PER_LAYOUT,
) {
    constructor(
        limit: Int = MAX_IMAGE_NODES_PER_LAYOUT,
        backgroundLimit: Int = MAX_BACKGROUND_IMAGE_NODES_PER_LAYOUT,
    ) : this(
        limit = limit,
        rootLimit = limit,
        logState = WarningLogState(),
        backgroundLimit = backgroundLimit,
        rootBackgroundLimit = backgroundLimit,
    )

    private class WarningLogState(var warningLogged: Boolean = false, var backgroundWarningLogged: Boolean = false)

    var limit: Int = limit
        private set

    var used: Int = 0
        private set

    var closeButtonReserveUsed: Int = 0
        private set

    var backgroundLimit: Int = backgroundLimit
        private set

    var backgroundUsed: Int = 0
        private set

    var closeButtonBackgroundReserveUsed: Int = 0
        private set

    var omittedAnyImage: Boolean = false
        private set

    val remaining: Int
        get() = (limit - used).coerceAtLeast(0)

    val closeButtonReserveRemaining: Int
        get() = (closeButtonReserveLimit - closeButtonReserveUsed).coerceAtLeast(0)

    val backgroundRemaining: Int
        get() = (backgroundLimit - backgroundUsed).coerceAtLeast(0)

    val closeButtonBackgroundReserveRemaining: Int
        get() = (closeButtonBackgroundReserveLimit - closeButtonBackgroundReserveUsed).coerceAtLeast(0)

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

    fun tryAcquireBackground(count: Int = 1): Boolean {
        val slots = count.coerceAtLeast(1)
        val mainAvailable = backgroundRemaining
        val reserveAvailable = if (allowCloseButtonReserve) closeButtonBackgroundReserveRemaining else 0
        if (mainAvailable + reserveAvailable >= slots) {
            val fromMain = minOf(mainAvailable, slots)
            backgroundUsed += fromMain
            closeButtonBackgroundReserveUsed += slots - fromMain
            return true
        }
        omittedAnyImage = true
        if (!logState.backgroundWarningLogged) {
            logState.backgroundWarningLogged = true
            RoktUXLogger.warning {
                "Background image budget of $rootBackgroundLimit reached for layout; omitting additional backgrounds"
            }
        }
        return false
    }

    fun fork(
        childLimit: Int = remaining,
        childCloseButtonReserveLimit: Int = closeButtonReserveRemaining,
        childBackgroundLimit: Int = backgroundRemaining,
        childCloseButtonBackgroundReserveLimit: Int = closeButtonBackgroundReserveRemaining,
    ): ImageNodeBudget = ImageNodeBudget(
        limit = childLimit,
        rootLimit = rootLimit,
        logState = logState,
        closeButtonReserveLimit = childCloseButtonReserveLimit,
        allowCloseButtonReserve = allowCloseButtonReserve,
        backgroundLimit = childBackgroundLimit,
        rootBackgroundLimit = rootBackgroundLimit,
        closeButtonBackgroundReserveLimit = childCloseButtonBackgroundReserveLimit,
    )

    fun forkForCloseButton(): ImageNodeBudget = ImageNodeBudget(
        limit = remaining,
        rootLimit = rootLimit,
        logState = logState,
        closeButtonReserveLimit = closeButtonReserveRemaining,
        allowCloseButtonReserve = true,
        backgroundLimit = backgroundRemaining,
        rootBackgroundLimit = rootBackgroundLimit,
        closeButtonBackgroundReserveLimit = closeButtonBackgroundReserveRemaining,
    )

    fun capLimit(maxLimit: Int) {
        limit = minOf(limit, maxLimit.coerceAtLeast(used))
    }

    fun capCloseButtonReserveLimit(maxLimit: Int) {
        closeButtonReserveLimit = minOf(closeButtonReserveLimit, maxLimit.coerceAtLeast(closeButtonReserveUsed))
    }

    fun capBackgroundLimit(maxLimit: Int) {
        backgroundLimit = minOf(backgroundLimit, maxLimit.coerceAtLeast(backgroundUsed))
    }

    fun capCloseButtonBackgroundReserveLimit(maxLimit: Int) {
        closeButtonBackgroundReserveLimit = minOf(
            closeButtonBackgroundReserveLimit,
            maxLimit.coerceAtLeast(closeButtonBackgroundReserveUsed),
        )
    }

    fun consume(count: Int) {
        used = (used + count.coerceAtLeast(0)).coerceAtMost(limit)
    }

    fun consumeCloseButtonReserve(count: Int) {
        closeButtonReserveUsed = (closeButtonReserveUsed + count.coerceAtLeast(0)).coerceAtMost(closeButtonReserveLimit)
    }

    fun consumeBackground(count: Int) {
        backgroundUsed = (backgroundUsed + count.coerceAtLeast(0)).coerceAtMost(backgroundLimit)
    }

    fun consumeCloseButtonBackgroundReserve(count: Int) {
        closeButtonBackgroundReserveUsed = (closeButtonBackgroundReserveUsed + count.coerceAtLeast(0))
            .coerceAtMost(closeButtonBackgroundReserveLimit)
    }

    fun recordOmission() {
        omittedAnyImage = true
    }
}

internal data class ExclusiveWhenKey(val axis: String, val branch: String, val complementaryBranch: String? = null)

internal fun LayoutSchemaModel.When.exclusiveBudgetKey(): ExclusiveWhenKey? {
    if (hasActiveExitTransition()) {
        return null
    }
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

private fun LayoutSchemaModel.When.hasActiveExitTransition(): Boolean =
    node.transition?.outTransition.orEmpty().any { transition ->
        when (transition) {
            is OutTransition.FadeOut -> transition.settings.duration > 0
        }
    }

internal class SiblingWhenBudgetScope(private val parentBudget: ImageNodeBudget) {
    private val axisBranchBudgets = mutableMapOf<String, MutableMap<String, ImageNodeBudget>>()
    private val axisCharged = mutableMapOf<String, Int>()
    private val axisReserveCharged = mutableMapOf<String, Int>()
    private val axisBackgroundCharged = mutableMapOf<String, Int>()
    private val axisBackgroundReserveCharged = mutableMapOf<String, Int>()
    private var breakpointCharged: Int = 0
    private var breakpointReserveCharged: Int = 0
    private var breakpointBackgroundCharged: Int = 0
    private var breakpointBackgroundReserveCharged: Int = 0
    private val breakpointIsUsed = mutableMapOf<String, Int>()
    private val breakpointIsNotUsed = mutableMapOf<String, Int>()
    private val breakpointIsReserveUsed = mutableMapOf<String, Int>()
    private val breakpointIsNotReserveUsed = mutableMapOf<String, Int>()
    private val breakpointIsBackgroundUsed = mutableMapOf<String, Int>()
    private val breakpointIsNotBackgroundUsed = mutableMapOf<String, Int>()
    private val breakpointIsBackgroundReserveUsed = mutableMapOf<String, Int>()
    private val breakpointIsNotBackgroundReserveUsed = mutableMapOf<String, Int>()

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
        val priorBackgroundReusable = axisBackgroundCharged[key.axis] ?: 0
        val priorBackgroundReserveReusable = axisBackgroundReserveCharged[key.axis] ?: 0
        val currentCap = parentBudget.remaining + priorReusable
        val currentReserveCap = parentBudget.closeButtonReserveRemaining + priorReserveReusable
        val currentBackgroundCap = parentBudget.backgroundRemaining + priorBackgroundReusable
        val currentBackgroundReserveCap =
            parentBudget.closeButtonBackgroundReserveRemaining + priorBackgroundReserveReusable
        val branchBudget = branches.getOrPut(key.branch) {
            parentBudget.fork(
                childLimit = currentCap,
                childCloseButtonReserveLimit = currentReserveCap,
                childBackgroundLimit = currentBackgroundCap,
                childCloseButtonBackgroundReserveLimit = currentBackgroundReserveCap,
            )
        }
        branchBudget.capLimit(currentCap)
        branchBudget.capCloseButtonReserveLimit(currentReserveCap)
        branchBudget.capBackgroundLimit(currentBackgroundCap)
        branchBudget.capCloseButtonBackgroundReserveLimit(currentBackgroundReserveCap)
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
            val afterBackgroundUsed = branchBudget.backgroundUsed
            if (afterBackgroundUsed > priorBackgroundReusable) {
                parentBudget.consumeBackground(afterBackgroundUsed - priorBackgroundReusable)
                axisBackgroundCharged[key.axis] = afterBackgroundUsed
            }
            val afterBackgroundReserveUsed = branchBudget.closeButtonBackgroundReserveUsed
            if (afterBackgroundReserveUsed > priorBackgroundReserveReusable) {
                parentBudget.consumeCloseButtonBackgroundReserve(
                    afterBackgroundReserveUsed - priorBackgroundReserveReusable,
                )
                axisBackgroundReserveCharged[key.axis] = afterBackgroundReserveUsed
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
        val affectedBackgroundCurrent = currentAffectedBreakpointUsage(
            value,
            isNegated,
            breakpointIsBackgroundUsed,
            breakpointIsNotBackgroundUsed,
        )
        val allowedBackgroundDelta =
            (parentBudget.backgroundRemaining + breakpointBackgroundCharged - affectedBackgroundCurrent)
                .coerceAtLeast(0)
        val affectedBackgroundReserveCurrent = currentAffectedBreakpointUsage(
            value,
            isNegated,
            breakpointIsBackgroundReserveUsed,
            breakpointIsNotBackgroundReserveUsed,
        )
        val backgroundReserveBudget =
            parentBudget.closeButtonBackgroundReserveRemaining + breakpointBackgroundReserveCharged
        val allowedBackgroundReserveDelta = (backgroundReserveBudget - affectedBackgroundReserveCurrent)
            .coerceAtLeast(0)
        val childBudget = parentBudget.fork(
            childLimit = allowedDelta,
            childCloseButtonReserveLimit = allowedReserveDelta,
            childBackgroundLimit = allowedBackgroundDelta,
            childCloseButtonBackgroundReserveLimit = allowedBackgroundReserveDelta,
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
            val backgroundDelta = childBudget.backgroundUsed
            if (backgroundDelta > 0) {
                if (isNegated) {
                    breakpointIsNotBackgroundUsed[value] = (breakpointIsNotBackgroundUsed[value] ?: 0) + backgroundDelta
                } else {
                    breakpointIsBackgroundUsed[value] = (breakpointIsBackgroundUsed[value] ?: 0) + backgroundDelta
                }
                val newMaxVisibleBackground = maxVisibleBreakpointUsage(
                    breakpointIsBackgroundUsed,
                    breakpointIsNotBackgroundUsed,
                )
                if (newMaxVisibleBackground > breakpointBackgroundCharged) {
                    parentBudget.consumeBackground(newMaxVisibleBackground - breakpointBackgroundCharged)
                    breakpointBackgroundCharged = newMaxVisibleBackground
                }
            }
            val backgroundReserveDelta = childBudget.closeButtonBackgroundReserveUsed
            if (backgroundReserveDelta > 0) {
                if (isNegated) {
                    breakpointIsNotBackgroundReserveUsed[value] =
                        (breakpointIsNotBackgroundReserveUsed[value] ?: 0) + backgroundReserveDelta
                } else {
                    breakpointIsBackgroundReserveUsed[value] =
                        (breakpointIsBackgroundReserveUsed[value] ?: 0) + backgroundReserveDelta
                }
                val newMaxVisibleBackgroundReserve = maxVisibleBreakpointUsage(
                    breakpointIsBackgroundReserveUsed,
                    breakpointIsNotBackgroundReserveUsed,
                )
                if (newMaxVisibleBackgroundReserve > breakpointBackgroundReserveCharged) {
                    parentBudget.consumeCloseButtonBackgroundReserve(
                        newMaxVisibleBackgroundReserve - breakpointBackgroundReserveCharged,
                    )
                    breakpointBackgroundReserveCharged = newMaxVisibleBackgroundReserve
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
