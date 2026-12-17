package com.rokt.roktux.component

import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import com.rokt.roktux.component.button.LocalIsButtonContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Where screen-reader focus goes when a distribution swaps in a new offer.
 *
 * The topmost text of the new offer, outside any button, becomes its entry point: screen readers move there and read
 * the offer straight away. The offer's position (for example "Offer 2 of 4") is announced separately by the
 * distribution's position label, so the text itself reads the same as always, including when the user comes back to
 * it.
 *
 * Aiming for the topmost text, rather than the offer's title, is intentional. The layout data marks no text as a
 * heading or title, so there is nothing more specific to aim for: web can use the offer's first heading because its
 * rich text may contain heading tags, which this SDK does not expose to screen readers as headings. So an image above
 * the title, even one with alt text, is passed over and stays one swipe back, and a short text above the title, such
 * as a brand line, takes focus instead of the title. Either way the reader starts at or near the top of the new offer.
 *
 * Texts register as candidates while they compose, and [select], run by the distribution, chooses by on-screen
 * position a moment later, so a text that composes late (for example inside a transitioned condition) still wins
 * when it is at the top. Selection runs for as long as the distribution does, not inside any one text, so a text that
 * leaves during the wait just drops out of the choice. When no text is there to choose, [onNoText] runs once and the
 * entry closes, so text that appears later never takes focus.
 */
@Stable
internal class OfferEntryFocus(private val onNoText: () -> Unit = {}, private val isRtl: Boolean = false) {
    internal class Candidate {
        val focusRequester = FocusRequester()
        var top: Float = Float.NaN
        var left: Float = Float.NaN
        var right: Float = Float.NaN
    }

    private val candidates = mutableListOf<Candidate>()
    private val firstText = CompletableDeferred<Unit>()
    private var isClosed = false

    var target: Candidate? by mutableStateOf(null)
        private set

    fun register(candidate: Candidate) {
        candidates += candidate
        firstText.complete(Unit)
    }

    fun unregister(candidate: Candidate) {
        candidates -= candidate
    }

    /**
     * Waits up to [waitForTextMs] for the offer's first text, then at least [ENTRY_SELECTION_FRAMES] frames and
     * [ENTRY_FOCUS_MIN_DELAY_MS] for the rest to compose and be placed, and moves focus to the chosen one if it is still
     * there. With no text by then, falls back once.
     */
    suspend fun select(waitForTextMs: Long) {
        val hasText = withTimeoutOrNull(waitForTextMs) { firstText.await() } != null
        if (hasText) waitForTextsToSettle()
        var chosen = choose() ?: return
        while (true) {
            // Wait for the chosen node to attach its focus modifiers before moving focus to it.
            withFrameNanos { }
            if (chosen in candidates) {
                chosen.focusRequester.requestFocus()
                return
            }
            chosen = rechoose() ?: return
        }
    }

    private suspend fun waitForTextsToSettle() {
        val start = withFrameMillis { it }
        var frames = 1
        var elapsedMs = 0L
        while (frames < ENTRY_SELECTION_FRAMES || elapsedMs < ENTRY_FOCUS_MIN_DELAY_MS) {
            elapsedMs = withFrameMillis { it } - start
            frames++
        }
    }

    /** Picks the placed candidate nearest the top, then the start, of the offer. With none, falls back and closes. */
    fun choose(): Candidate? {
        if (target == null && !isClosed) {
            target = pickCandidate()
            if (target == null) close()
        }
        return target
    }

    private fun rechoose(): Candidate? {
        if (isClosed) return null
        target = pickCandidate()
        if (target == null) close()
        return target
    }

    private fun pickCandidate(): Candidate? {
        val comparator = if (isRtl) {
            compareBy<Candidate>({ it.top }, { -(if (!it.right.isNaN()) it.right else it.left) })
        } else {
            compareBy<Candidate>({ it.top }, { it.left })
        }
        return candidates
            .filter { !it.top.isNaN() }
            .minWithOrNull(comparator)
    }

    private fun close() {
        isClosed = true
        onNoText()
    }
}

/**
 * Runs one offer's entry selection at a time. A new offer change cancels the previous offer's selection, so an offer
 * that was replaced during its wait never moves focus or falls back on top of the offer that replaced it.
 */
internal class OfferEntrySelector {
    private var running: Job? = null

    fun start(scope: CoroutineScope, entry: OfferEntryFocus, waitForTextMs: Long) {
        running?.cancel()
        running = scope.launch { entry.select(waitForTextMs) }
    }
}

/** Set by a distribution only while it shows an offer that replaced another one. */
internal val LocalOfferEntryFocus = compositionLocalOf<OfferEntryFocus?> { null }

/** Frames to wait before choosing, so texts composed a frame or two late can register and be placed. */
private const val ENTRY_SELECTION_FRAMES = 4

/**
 * Time to wait after the offer's first text appears before moving focus, longer than the interval between Compose's
 * accessibility updates (100 ms). Compose tells screen readers that a node took focus only by comparing it with the copy
 * kept from the previous update, so a text that appears and takes focus between two updates is never announced as
 * focused: input focus moves, but the screen reader stays where it was and reads only the position label.
 */
private const val ENTRY_FOCUS_MIN_DELAY_MS = 200L

/**
 * Lets this text become the entry point of a newly shown offer when it is the offer's topmost text outside a button.
 * Focus is requested once. The text gets no extra semantics, so a screen reader reads it as usual, then and later.
 */
@Composable
internal fun offerEntryFocusModifier(): Modifier {
    val entry = LocalOfferEntryFocus.current ?: return Modifier
    if (LocalIsButtonContent.current) return Modifier
    val candidate = remember(entry) { OfferEntryFocus.Candidate() }
    DisposableEffect(entry, candidate) {
        entry.register(candidate)
        onDispose { entry.unregister(candidate) }
    }
    var isActive by remember(entry) { mutableStateOf(true) }
    var hasHadFocus by remember(entry) { mutableStateOf(false) }
    val positioned = Modifier.onGloballyPositioned {
        val offset = it.positionInRoot()
        candidate.top = offset.y
        candidate.left = offset.x
        candidate.right = offset.x + it.size.width
    }
    if (entry.target !== candidate || !isActive) return positioned
    return positioned
        .onFocusChanged {
            if (it.isFocused) {
                hasHadFocus = true
            } else if (hasHadFocus) {
                isActive = false
            }
        }
        .focusRequester(candidate.focusRequester)
        .focusable()
}
