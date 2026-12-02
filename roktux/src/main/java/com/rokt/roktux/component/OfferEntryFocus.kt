package com.rokt.roktux.component

import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.rokt.roktux.component.button.LocalIsButtonContent

/**
 * Where screen-reader focus goes when a distribution swaps in a new offer.
 *
 * The first text of the new offer, outside any button, claims it: screen readers move there and read the offer
 * straight away, with [position] (for example "Offer 2 of 4") spoken first. Without this, focus stays on a position
 * label and the offer itself is only read after the user swipes.
 */
@Stable
internal class OfferEntryFocus(val position: String) {
    val focusRequester = FocusRequester()

    var isClaimed: Boolean = false
        private set

    fun claim(): Boolean = !isClaimed.also { isClaimed = true }
}

/** Set by a distribution only while it shows an offer that replaced another one. */
internal val LocalOfferEntryFocus = compositionLocalOf<OfferEntryFocus?> { null }

/**
 * Makes this text the entry point of a newly shown offer when it is the offer's first text outside a button. Focus is
 * requested once; after the user moves on, the text stops being focusable and its position announcement is dropped, so
 * it reads like any other text again.
 */
@Composable
internal fun offerEntryFocusModifier(): Modifier {
    val entry = LocalOfferEntryFocus.current ?: return Modifier
    if (LocalIsButtonContent.current) return Modifier
    val isTarget = remember(entry) { entry.claim() }
    if (!isTarget) return Modifier

    var isActive by remember(entry) { mutableStateOf(true) }
    var hasHadFocus by remember(entry) { mutableStateOf(false) }
    LaunchedEffect(entry) {
        // Wait for the node to be attached before moving focus to it.
        withFrameNanos { }
        entry.focusRequester.requestFocus()
    }
    if (!isActive) return Modifier
    return Modifier
        .semantics { stateDescription = entry.position }
        .onFocusChanged {
            if (it.isFocused) {
                hasHadFocus = true
            } else if (hasHadFocus) {
                isActive = false
            }
        }
        .focusRequester(entry.focusRequester)
        .focusable()
}
