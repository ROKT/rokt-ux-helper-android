package com.rokt.roktux.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * Counts the children of an accessibility group that give a screen reader something to read: a text, or an image or
 * icon with a label. A group merges its children into one screen-reader node only while there is at least one, so a
 * group whose children are all hidden, or whose conditions show nothing, never becomes an empty stop.
 */
@Stable
internal class AccessibilityGroupContent {
    private var readableChildren by mutableIntStateOf(0)

    val hasReadableContent: Boolean get() = readableChildren > 0

    fun add() {
        readableChildren++
    }

    fun remove() {
        readableChildren--
    }
}

/** Set by a grouped container for its children, so they can report readable content to it. */
internal val LocalAccessibilityGroupContent = compositionLocalOf<AccessibilityGroupContent?> { null }

/** Tells the enclosing accessibility group, if any, that this child is readable for as long as it is composed. */
@Composable
internal fun ReportReadableContentToGroup() {
    val group = LocalAccessibilityGroupContent.current ?: return
    DisposableEffect(group) {
        group.add()
        onDispose { group.remove() }
    }
}
