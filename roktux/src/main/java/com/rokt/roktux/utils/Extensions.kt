package com.rokt.roktux.utils

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.view.View
import android.view.ViewGroup
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toComposeRect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.window.layout.WindowMetricsCalculator
import com.rokt.modelmapper.data.BindData
import com.rokt.modelmapper.data.DATA_CATALOG_RUNTIME_PREFIX
import com.rokt.modelmapper.data.catalogRuntimePlaceholderRegex
import com.rokt.modelmapper.uimodel.LayoutSchemaUiModel
import com.rokt.modelmapper.utils.CURRENT_POSITION_PLACEHOLDER
import com.rokt.modelmapper.utils.TOTAL_OFFERS_PLACEHOLDER
import com.rokt.modelmapper.utils.escapeHtmlText
import com.rokt.roktux.viewmodel.layout.OfferUiState
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.getOrElse
import kotlinx.coroutines.channels.produce
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.whileSelect
import java.net.IDN
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.min

internal inline fun <reified T> Any?.tryCast(block: T.() -> Unit) {
    if (this is T) {
        block()
    }
}

internal fun String.replaceStates(currentOfferIndex: Int, lastOfferIndex: Int, viewableItems: Int): String {
    val currentProgression = ceil((currentOfferIndex + 1).toDouble() / viewableItems).toInt()
    val totalOffers = ceil((lastOfferIndex + 1).toDouble() / viewableItems).toInt()
    val supportedStates = mapOf(
        CURRENT_POSITION_PLACEHOLDER to
            min(currentProgression, totalOffers).toString(),
        TOTAL_OFFERS_PLACEHOLDER to totalOffers.toString(),
    )
    var replacedData = this
    supportedStates.forEach { (placeholder, value) ->
        replacedData = replacedData.replace(placeholder, value)
    }
    return replacedData
}

internal fun String.stripNonAscii(): String = filter { it.code in 0..127 }

internal fun String.safeCapitalize(): String = replaceFirstChar {
    if (it.isLowerCase()) it.titlecase(Locale.ENGLISH) else it.toString()
}

internal fun BindData.getValue(offerState: OfferUiState, viewableItems: Int): String? =
    resolveValue(offerState, viewableItems, richText = false)

@JvmSynthetic
internal fun BindData.getRichTextValue(offerState: OfferUiState, viewableItems: Int): String? =
    resolveValue(offerState, viewableItems, richText = true)

private fun BindData.resolveValue(offerState: OfferUiState, viewableItems: Int, richText: Boolean): String? {
    if (this is BindData.State) return (offerState.currentOfferIndex + 1).toString()
    if (this !is BindData.Value) return null

    val catalogRuntimeData = offerState.catalogRuntimeData
    fun resolveStates(text: String): String =
        text.replaceStates(offerState.currentOfferIndex, offerState.lastOfferIndex, viewableItems)

    return render(
        richText = richText,
        catalogValue = { key ->
            val resolvedKey = if ('%' in key) resolveStates(key) else key
            catalogRuntimeData[resolvedKey]?.takeIf(String::isNotEmpty)
        },
    ) { template ->
        resolveStates(template).replaceCatalogRuntimePlaceholders(catalogRuntimeData, richText)
    }
}

internal fun String.replaceCatalogRuntimePlaceholders(
    catalogRuntimeData: Map<String, String>,
    richText: Boolean,
): String {
    if (!contains(DATA_CATALOG_RUNTIME_PREFIX)) return this
    return catalogRuntimePlaceholderRegex.replace(this) { match ->
        resolveCatalogRuntimePlaceholder(match.value, catalogRuntimeData, richText)
    }
}

private fun resolveCatalogRuntimePlaceholder(
    token: String,
    catalogRuntimeData: Map<String, String>,
    richText: Boolean,
): String {
    val chain = token.removePrefix("%^").removeSuffix("^%")
    if (!chain.contains(DATA_CATALOG_RUNTIME_PREFIX)) return token
    val parts = chain.split('|').map { it.trim() }
    var fallback: String? = null
    for (part in parts) {
        when {
            part.startsWith(DATA_CATALOG_RUNTIME_PREFIX) -> {
                val label = catalogRuntimeData[part.removePrefix(DATA_CATALOG_RUNTIME_PREFIX)]
                if (!label.isNullOrEmpty()) return if (richText) label.escapeHtmlText() else label
            }

            part.isNotEmpty() || fallback == null -> fallback = part
        }
    }
    return fallback ?: token
}

internal fun Context.getDeviceLocale(): String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
    resources.configuration.locales[0].toString()
} else {
    @Suppress("DEPRECATION")
    resources.configuration.locale.toString()
}

internal fun Context.getPackageVersion(): String = try {
    packageManager.getPackageInfo(packageName, 0).versionName?.stripNonAscii() ?: ""
} catch (e: Exception) {
    ""
}

/*
   "breakpoints": {
     "tablet": 512,
     "desktop": 640
    }
    width 0 to 511 Active breakpoint is default, so index to select is 0
    width 512 to 639 Active breakpoint is tablet, so index to select is 1
    width 640 and above Active breakpoint is desktop, so index to select is 2
 */

@Composable
internal fun Activity.calculateBreakpoint(
    breakpoints: ImmutableMap<String, Int>,
    density: Density = LocalDensity.current,
): Int = remember(breakpoints, LocalConfiguration.current) {
    val metrics = WindowMetricsCalculator.getOrCreate().computeCurrentWindowMetrics(this)
    val width = with(density) { metrics.bounds.toComposeRect().size.width.toDp().value.toInt() }
    getBreakpointIndex(width, breakpoints)
}

@Composable
internal fun Activity.getScreenHeightInPixels(): Int = remember(LocalConfiguration.current) {
    val metrics = WindowMetricsCalculator.getOrCreate().computeCurrentWindowMetrics(this)
    metrics.bounds.toComposeRect().size.height.toInt()
}

internal fun getBreakpointIndex(width: Int, breakpoints: ImmutableMap<String, Int>): Int {
    if (breakpoints.size == 1) return 0
    val sortedBreakpoints = breakpoints.toList().sortedBy { it.second }
    val index = (sortedBreakpoints.indexOfFirst { width < it.second }.takeIf { it != -1 } ?: sortedBreakpoints.size) - 1
    // A malformed breakpoints map (e.g. every value larger than the current width) can otherwise
    // resolve to -1; clamp to the smallest breakpoint so callers never index out of bounds.
    return index.coerceAtLeast(0)
}

internal fun Context.findActivity(): Activity =
    checkNotNull(findActivityOrNull()) { "Should be called in the context of an Activity" }

internal fun Context.findActivityOrNull(): Activity? {
    var context: Context? = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}

@Composable
internal fun Modifier.fadeInOutAnimationModifier(
    animationState: AnimationState,
    duration: Int,
    onExit: () -> Unit,
): Modifier {
    val hideAlpha: Float by animateFloatAsState(
        targetValue = when (animationState) {
            AnimationState.Hide -> 0F
            AnimationState.Show -> 1F
        },
        animationSpec = tween(
            durationMillis = duration,
            easing = LinearEasing,
        ),
        finishedListener = {
            if (animationState == AnimationState.Hide) {
                onExit()
            }
        },
        label = "fadeInOut",
    )
    return this then Modifier.graphicsLayer(alpha = hideAlpha)
}

@Composable
internal fun Modifier.layoutExitAnimationModifier(
    model: LayoutSchemaUiModel,
    animationState: AnimationState,
    targetYOffset: Int,
    onExit: () -> Unit,
): Modifier {
    if (model.isEmbedded()) {
        if (animationState == AnimationState.Hide) {
            onExit()
        }
        return this
    }
    val offset by animateIntOffsetAsState(
        targetValue = when (animationState) {
            AnimationState.Hide -> IntOffset(0, targetYOffset)
            AnimationState.Show -> IntOffset.Zero
        },
        animationSpec = tween(
            durationMillis = 200,
            easing = LinearEasing,
        ),
        finishedListener = {
            if (animationState == AnimationState.Hide) {
                onExit()
            }
        },
        label = "slideOutDownwards",
    )
    return this then Modifier.offset { offset }
}

internal fun Modifier.userInteractionDetector(model: LayoutSchemaUiModel, onTap: (() -> Unit)?): Modifier {
    // We apply this logic directly in BottomSheet as the pointerInput modifier is incompatible with ModalBottomSheet
    return if (model.isBottomSheet()) {
        this
    } else {
        this then Modifier.pointerInput(Unit) {
            interceptTap {
                onTap?.invoke()
            }
        }
    }
}

internal suspend fun PointerInputScope.interceptTap(
    pass: PointerEventPass = PointerEventPass.Initial,
    shouldConsume: Boolean = false,
    onTap: (() -> Unit)? = null,
) = coroutineScope {
    if (onTap == null) return@coroutineScope

    awaitEachGesture {
        val down = awaitFirstDown(pass = pass)

        do {
            val event = awaitPointerEvent(pass)
            val change = event.changes[0]

            if (change.id == down.id && !change.pressed) {
                if (shouldConsume) {
                    change.consume()
                }
                onTap()
            }
        } while (event.changes.any { it.id == down.id && it.pressed })
    }
}

internal fun Modifier.onUserInteractionDetected(onInteraction: () -> Unit): Modifier =
    this then Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial)
            do {
                val event = awaitPointerEvent(pass = PointerEventPass.Final)
                val change = event.changes[0]
                if (change.id == down.id && !change.pressed) {
                    onInteraction()
                }
            } while (event.changes.any { it.id == down.id && it.pressed })
        }
    }

internal fun Modifier.componentVisibilityChange(
    callback: (identifier: Int, visibilityInfo: ComponentVisibilityInfo) -> Unit,
    identifier: Int,
): Modifier = composed {
    val view = LocalView.current
    var previousVisibilityInfo = ComponentVisibilityInfo(visible = false, obscured = false, incorrectlySized = false)
    onGloballyPositioned { coordinates ->
        // Check if we are inside Compose. It is correct when the view is an instance of ComposeView
        val isComposeView = view is ComposeView
        val currentVisibilityInfo = getComponentVisibilityInfo(coordinates, view, isComposeView)
        if (currentVisibilityInfo != previousVisibilityInfo) {
            previousVisibilityInfo = currentVisibilityInfo
            callback(identifier, currentVisibilityInfo)
        }
    }
}

private fun getComponentVisibilityInfo(
    coordinates: LayoutCoordinates,
    view: View,
    isComposeView: Boolean,
): ComponentVisibilityInfo {
    // Check if view or component is not attached to the window
    if (!view.isAttachedToWindow || !coordinates.isAttached) {
        return ComponentVisibilityInfo(visible = false, obscured = false, incorrectlySized = false)
    }
    // Get the total area required to show the component
    val totalArea = (coordinates.size.height * coordinates.size.width).toFloat()
    // Return if the total area is 0
    if (totalArea == 0f) {
        return ComponentVisibilityInfo(visible = false, obscured = false, incorrectlySized = false)
    }

    // Get the window Rect
    val windowRect = android.graphics.Rect()
    view.getWindowVisibleDisplayFrame(windowRect)

    // Get the component's bounds in the window and intersect it with the window rect to find the visible area
    val componentRect = coordinates.boundsInWindow()
    val intersectRect = windowRect.toComposeRect().intersect(componentRect)

    // If the visible area is 0, then it is not visible.
    if (intersectRect.height <= 0 || intersectRect.width <= 0) {
        return ComponentVisibilityInfo(visible = false, obscured = false, incorrectlySized = false)
    }

    // Calculate the area of visible rect and find the ratio of it with the total area
    val visibleArea = intersectRect.height * intersectRect.width
    val visibilityRatio = visibleArea / totalArea
    val visible = visibilityRatio >= COMPONENT_VISIBILITY_THRESHOLD_RATIO

    // Check if component is obscured by others.
    val obscured = coordinates.isObscured(view)

    // Check if the component is incorrectly sized
    val incorrectlySized = if (!isComposeView) {
        // If the Android View's measured dimensions are smaller than the space
        // the Composable layout wants to occupy, it's considered incorrectly sized
        // as the View itself would be clipping the Composable content.
        view.width < coordinates.size.width || view.height < coordinates.size.height
    } else {
        // For a pure ComposeView, the coordinates.size is the authoritative size.
        // Any clipping would typically be handled by Compose modifiers or parent Composables.
        false
    }

    return ComponentVisibilityInfo(visible, obscured, incorrectlySized)
}

/**
 * Returns true if the [LayoutCoordinates] is obscured by another view.
 */
private fun LayoutCoordinates.isObscured(view: View): Boolean {
    val componentBounds = this.boundsInWindow()
    val componentRect = Rect(
        componentBounds.left.toInt(),
        componentBounds.top.toInt(),
        componentBounds.right.toInt(),
        componentBounds.bottom.toInt(),
    )
    val parent = view.parent
    return if (parent is ViewGroup) {
        (0 until parent.childCount).any { index ->
            val child = parent.getChildAt(index)
            if (child != view) {
                val location = IntArray(2)
                child.getLocationInWindow(location)
                val rect = Rect(
                    location[0],
                    location[1],
                    location[0] + child.measuredWidth,
                    location[1] + child.measuredHeight,
                )
                // Check for intersect.
                rect.intersect(componentRect)
            } else {
                false
            }
        }
    } else {
        false
    }
}

data class ComponentVisibilityInfo(val visible: Boolean, val obscured: Boolean, val incorrectlySized: Boolean)

private fun LayoutSchemaUiModel.isBottomSheet(): Boolean = this is LayoutSchemaUiModel.BottomSheetUiModel

internal fun LayoutSchemaUiModel.isEmbedded(): Boolean =
    (this !is LayoutSchemaUiModel.OverlayUiModel) && (this !is LayoutSchemaUiModel.BottomSheetUiModel)

internal enum class AnimationState {
    Hide,
    Show,
}

private val allowedWebSchemes = setOf("http", "https")
private val disallowedExternalSchemes = setOf("javascript", "data", "file", "intent", "content")
private val validSchemeRegex = Regex("^[a-z][a-z0-9+.-]*$")
private val validHostCharRegex = Regex("^[A-Za-z0-9._-]+$")

internal class InvalidUrlException(message: String) : IllegalArgumentException(message)

private fun requireValidUrl(condition: Boolean, lazyMessage: () -> String) {
    if (!condition) throw InvalidUrlException(lazyMessage())
}

private fun String.isValidIpv4Address(): Boolean {
    val octets = split('.')
    if (octets.size != 4) return false
    return octets.all { octet ->
        octet.length in 1..3 &&
            (octet.length == 1 || !octet.startsWith('0')) &&
            octet.all { it in '0'..'9' } &&
            octet.toInt() in 0..255
    }
}

private fun String.isValidIpv6Hextet(): Boolean =
    length in 1..4 && all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

private fun parseIpv6GroupCount(part: String, allowTrailingIpv4: Boolean): Int {
    if (part.isEmpty()) return 0
    val tokens = part.split(':')
    var groups = 0
    tokens.forEachIndexed { index, token ->
        val isLast = index == tokens.lastIndex
        groups += if (allowTrailingIpv4 && isLast && '.' in token) {
            if (!token.isValidIpv4Address()) return -1
            2
        } else {
            if (!token.isValidIpv6Hextet()) return -1
            1
        }
    }
    return groups
}

private fun String.isValidIpv6Host(): Boolean {
    if (length !in 4..47 || !startsWith("[") || !endsWith("]")) return false
    val inner = substring(1, length - 1)
    val parts = inner.split("::")
    if (parts.size > 2) return false
    val hasCompression = parts.size == 2
    val totalGroups = if (hasCompression) {
        val leftGroups = parseIpv6GroupCount(parts[0], allowTrailingIpv4 = false)
        val rightGroups = parseIpv6GroupCount(parts[1], allowTrailingIpv4 = true)
        if (leftGroups < 0 || rightGroups < 0) return false
        leftGroups + rightGroups
    } else {
        val groups = parseIpv6GroupCount(parts[0], allowTrailingIpv4 = true)
        if (groups < 0) return false
        groups
    }
    return if (hasCompression) totalGroups < 8 else totalGroups == 8
}

private fun String.parseAndValidateScheme(): Pair<Uri, String> {
    val trimmed = trim()
    requireValidUrl(trimmed.isNotEmpty()) { "URL must not be blank" }
    requireValidUrl(trimmed.none { it.isISOControl() || (it.isWhitespace() && it != ' ') }) {
        "URL must not contain control characters"
    }
    val uri = trimmed.toUri()
    val rawScheme = uri.scheme?.takeIf { it.isNotEmpty() }
        ?: throw InvalidUrlException("URL must include a valid scheme")
    requireValidUrl(rawScheme.all { it.code < 128 }) {
        "URL must include a valid scheme"
    }
    val normalizedScheme = rawScheme.lowercase(Locale.ROOT)
    requireValidUrl(validSchemeRegex.matches(normalizedScheme)) {
        "URL must include a valid scheme"
    }
    requireValidUrl(!uri.schemeSpecificPart.isNullOrBlank()) {
        "URL must include a scheme-specific part"
    }
    return uri to normalizedScheme
}

private fun Uri.validateWebAuthority() {
    requireValidUrl(isHierarchical) { "URL must be hierarchical" }
    requireValidUrl(encodedUserInfo == null) { "URL must not include user info" }
    val authority = encodedAuthority?.takeIf { it.isNotBlank() }
        ?: throw InvalidUrlException("URL must include an authority")
    requireValidUrl(authority.none { it.isWhitespace() } && '@' !in authority && '\\' !in authority) {
        "URL authority contains disallowed characters"
    }
    val hostValue = host?.takeIf { it.isNotBlank() }
        ?: throw InvalidUrlException("URL must include a host")
    val isValidHost = if (hostValue.startsWith("[")) {
        hostValue.isValidIpv6Host()
    } else {
        val asciiHost = runCatching { IDN.toASCII(hostValue) }.getOrNull()
        !asciiHost.isNullOrBlank() &&
            validHostCharRegex.matches(asciiHost) &&
            asciiHost.split('.').filter { it.isNotEmpty() }.all { !it.startsWith('-') && !it.endsWith('-') }
    }
    requireValidUrl(isValidHost) { "URL host contains invalid characters" }
    val portText = if (authority.startsWith("[")) {
        val closingBracket = authority.indexOf(']')
        requireValidUrl(closingBracket > 1) { "URL IPv6 host is malformed" }
        val afterBracket = authority.substring(closingBracket + 1)
        when {
            afterBracket.isEmpty() -> null
            afterBracket.startsWith(":") -> afterBracket.substring(1)
            else -> throw InvalidUrlException("URL authority after IPv6 host is invalid")
        }
    } else {
        val colonIndex = authority.indexOf(':')
        if (colonIndex >= 0) {
            requireValidUrl(authority.indexOf(':', colonIndex + 1) < 0) {
                "URL authority contains multiple colons"
            }
            authority.substring(colonIndex + 1)
        } else {
            null
        }
    }
    if (portText != null) {
        requireValidUrl(portText.isNotEmpty() && portText.all { it in '0'..'9' }) { "URL port is invalid" }
        val port = portText.toIntOrNull()
        requireValidUrl(port != null && port in 1..65535) { "URL port must be between 1 and 65535" }
    }
}

internal fun String.toAllowedWebUri(): Uri {
    val (uri, normalizedScheme) = parseAndValidateScheme()
    requireValidUrl(normalizedScheme in allowedWebSchemes) { "URL scheme must be http or https" }
    uri.validateWebAuthority()
    return uri.normalizeScheme()
}

internal fun String.toAllowedExternalUri(): Uri {
    val (uri, normalizedScheme) = parseAndValidateScheme()
    requireValidUrl(normalizedScheme !in disallowedExternalSchemes) { "URL scheme is not allowed" }
    if (normalizedScheme in allowedWebSchemes) {
        uri.validateWebAuthority()
    }
    return uri.normalizeScheme()
}

@SuppressLint("QueryPermissionsNeeded")
internal fun Context.openUrl(
    url: String,
    id: String,
    successCallback: (id: String) -> Unit,
    errorCallback: (e: Throwable) -> Unit,
) {
    try {
        val uri = url.toAllowedExternalUri()
        val browserIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            if (findActivityOrNull() == null) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        ContextCompat.startActivity(this, browserIntent, null)
        successCallback.invoke(id)
    } catch (e: Exception) {
        errorCallback(e)
    }
}

internal fun <T> Flow<T>.chunk(intervalMs: Long, maxSize: Int): Flow<List<T>> = channelFlow {
    coroutineScope {
        val upstreamCollection = Job()
        val upstream = produce<T>(capacity = maxSize) {
            collect { element -> channel.send(element) }
            upstreamCollection.complete()
        }

        whileSelect {
            upstreamCollection.onJoin {
                val chunk = upstream.drainAll(maxSize = maxSize)
                if (chunk.isNotEmpty()) send(chunk)
                false
            }

            onTimeout(intervalMs) {
                val chunk = upstream.drainAll(maxSize = maxSize)
                if (chunk.isNotEmpty()) send(chunk)
                true
            }
        }
    }
}

private tailrec fun <T> ReceiveChannel<T>.drainAll(
    accumulator: MutableList<T> = mutableListOf(),
    maxSize: Int,
): List<T> = if (accumulator.size == maxSize) {
    accumulator
} else {
    val nextValue = tryReceive().getOrElse { error: Throwable? -> error?.let { throw (it) } ?: return accumulator }
    accumulator.add(nextValue)
    drainAll(accumulator, maxSize)
}

private const val COMPONENT_VISIBILITY_THRESHOLD_RATIO = 0.5f
