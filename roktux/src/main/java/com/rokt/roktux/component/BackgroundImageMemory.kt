package com.rokt.roktux.component

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

private const val LAYOUT_BACKGROUND_BYTES = 32L * 1024 * 1024
private const val LAYOUT_RELOAD_BYTES = 4L * 1024 * 1024
private const val PARALLEL_BACKGROUND_LOADS = 2

/** Shares bounded background renditions in one layout. Call from the UI thread. */
internal class BackgroundImageMemory(
    private val maxBytes: Long = LAYOUT_BACKGROUND_BYTES,
    private val maxReloadBytes: Long = LAYOUT_RELOAD_BYTES,
    private val reloadDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    internal data class Rendition(
        val bitmap: Bitmap,
        val intrinsicSize: IntSize,
        val shareable: Boolean = true,
        val subsampled: Boolean = false,
    )

    internal class EncodedRendition(val bytes: ByteArray, val intrinsicSize: IntSize)

    private class Entry(
        var image: ImageBitmap,
        val intrinsicSize: IntSize,
        var bytes: Long,
        var users: Int = 0,
        var subsampled: Boolean = false,
        val listeners: MutableList<() -> Unit> = mutableListOf(),
    )

    private class CompactionTarget(val key: String, val existing: EncodedRendition, val sourceBitmap: Bitmap?)

    private val entries = mutableMapOf<String, Entry>()
    private val active = linkedSetOf<Entry>()
    private val idle = linkedMapOf<String, Entry>()
    private var idleBytes = 0L
    private val reloadCache = LinkedHashMap<String, EncodedRendition>(16, 0.75f, true)
    private var reloadBytes = 0L
    private var reloadEpoch = 0L
    private var nextReloadWriteId = 0L
    private val activeReloadWrites = mutableMapOf<String, Long>()
    private var available = maxBytes
    private var inFlightReservedBytes = 0L
    private val changes = MutableStateFlow(0L)
    private val loading = mutableSetOf<String>()
    private var attachedNodes = 0

    internal val currentReservedBytes: Long
        get() = inFlightReservedBytes

    fun attachNode() {
        attachedNodes++
    }

    fun detachNode() {
        if (--attachedNodes == 0) {
            clearIdle()
            clearReload()
        }
    }

    suspend fun acquire(
        url: String,
        allowSubsampling: Boolean = false,
        onUpdate: (() -> Unit)? = null,
        decode: suspend () -> Rendition?,
    ): RetainedBitmap? = acquire(
        url = url,
        allowSubsampling = allowSubsampling,
        estimatedDecodeBytes = 0L,
        onUpdate = onUpdate,
    ) { _ -> decode() }

    suspend fun acquire(
        url: String,
        allowSubsampling: Boolean = false,
        estimatedDecodeBytes: Long,
        onUpdate: (() -> Unit)? = null,
        decode: suspend (decodeBudgetBytes: Long) -> Rendition?,
    ): RetainedBitmap? {
        val requestedReservation = estimatedDecodeBytes.coerceAtLeast(0L)
        if (!allowSubsampling && requestedReservation > maxBytes) return null
        val boundedReservation = requestedReservation.coerceAtMost(maxBytes)
        var required = if (allowSubsampling) 4L else maxOf(1L, boundedReservation)
        while (true) {
            currentCoroutineContext().ensureActive()
            entries[url]?.let { return retain(url, it, onUpdate) }
            idle.remove(url)?.let {
                idleBytes -= it.bytes
                available -= it.bytes
                entries[url] = it
                active.add(it)
                return retain(url, it, onUpdate)
            }
            if (canLoad(url, required, allowSubsampling, boundedReservation)) {
                loading.add(url)
                var reserved = 0L
                try {
                    if (boundedReservation > 0L) {
                        if (allowSubsampling && boundedReservation > available) {
                            reclaimForSubsampling()
                        }
                        reserved = when {
                            available >= boundedReservation -> boundedReservation
                            allowSubsampling && available >= 4L -> available
                            else -> return null
                        }
                        available -= reserved
                        inFlightReservedBytes += reserved
                        trimIdle()
                    }
                    val decodeBudget = if (reserved > 0L) reserved else maxBytes
                    val decoded = decode(decodeBudget) ?: return null
                    currentCoroutineContext().ensureActive()
                    if (reserved > 0L) {
                        available += reserved
                        inFlightReservedBytes -= reserved
                        reserved = 0L
                    }
                    val originalBytes = decoded.bitmap.allocationByteCount.toLong()
                    if (originalBytes !in 1..maxBytes) return null
                    required = if (allowSubsampling) 4L else maxOf(originalBytes, boundedReservation)
                    if (allowSubsampling && originalBytes > available && !reclaimForSubsampling()) return null
                    val bitmap = when {
                        originalBytes <= available -> decoded.bitmap
                        allowSubsampling && available >= 4L -> decoded.bitmap.fitInto(available) ?: return null
                        else -> null
                    }
                    if (bitmap != null) {
                        val bytes = bitmap.allocationByteCount.toLong()
                        if (bytes > available) return null
                        available -= bytes
                        trimIdle()
                        val subsampled = decoded.subsampled || bitmap !== decoded.bitmap
                        val entry = Entry(bitmap.asImageBitmap(), decoded.intrinsicSize, bytes, subsampled = subsampled)
                        active.add(entry)
                        if (decoded.shareable) entries[url] = entry
                        return retain(url, entry, onUpdate)
                    }
                } finally {
                    if (reserved > 0L) {
                        available += reserved
                        inFlightReservedBytes -= reserved
                        reserved = 0L
                    }
                    loading.remove(url)
                    changes.value++
                }
                // A rendition that didn't fit must leave scope before waiting for capacity.
            }
            changes.first {
                url in entries || url in idle || canLoad(url, required, allowSubsampling, boundedReservation)
            }
        }
    }

    private fun fairShare(additionalSlots: Int): Long {
        val totalSlots = (active.size + loading.size + additionalSlots).toLong().coerceAtLeast(1L)
        return (maxBytes / totalSlots).coerceAtLeast(4L)
    }

    private fun canReclaimForSubsampling(): Boolean {
        if (active.isEmpty()) return false
        val fairShare = fairShare(additionalSlots = 1)
        return active.any { it.bytes > fairShare }
    }

    private fun reclaimForSubsampling(): Boolean {
        if (active.isEmpty()) return true
        val fairShare = fairShare(additionalSlots = 0)
        if (available >= fairShare) return true
        var freed = 0L
        var oom = false
        for (entry in active) {
            if (entry.bytes <= fairShare) continue
            val shrunk = entry.image.asAndroidBitmap().fitInto(fairShare)
            if (shrunk == null) {
                oom = true
                continue
            }
            val newBytes = shrunk.allocationByteCount.toLong()
            if (newBytes < entry.bytes) {
                freed += entry.bytes - newBytes
                available += entry.bytes - newBytes
                entry.image = shrunk.asImageBitmap()
                entry.bytes = newBytes
                entry.subsampled = true
                entry.listeners.toList().forEach { it() }
            }
        }
        if (freed > 0L) changes.value++
        return !oom || freed > 0L
    }

    private fun canLoad(
        url: String,
        required: Long,
        allowSubsampling: Boolean,
        boundedReservation: Long = 0L,
    ): Boolean {
        if (url in loading || loading.size >= PARALLEL_BACKGROUND_LOADS) return false
        if (boundedReservation > 0L && available < boundedReservation && inFlightReservedBytes > 0L) return false
        return available >= required || (allowSubsampling && canReclaimForSubsampling())
    }

    internal val currentReloadBytes: Long
        get() = reloadBytes

    fun reloadBudgetFor(url: String): Long {
        if (maxReloadBytes <= 0L) return 0L
        val protectedKeys = buildSet {
            addAll(entries.keys)
            addAll(loading)
            add(url)
        }
        return (maxReloadBytes / protectedKeys.size.toLong()).coerceAtLeast(1L)
    }

    suspend fun saveReload(url: String, encoded: EncodedRendition) {
        if (encoded.bytes.isEmpty() || maxReloadBytes <= 0L) {
            reloadCache.remove(url)?.let { reloadBytes -= it.bytes.size.toLong() }
            return
        }
        val epoch = reloadEpoch
        val writeId = ++nextReloadWriteId
        activeReloadWrites[url] = writeId
        try {
            var candidate = if (encoded.bytes.size.toLong() > maxReloadBytes) {
                val sourceBitmap = entries[url]?.image?.asAndroidBitmap()
                val compacted = withContext(reloadDispatcher) {
                    compactReloadOffThread(sourceBitmap, encoded, maxReloadBytes)
                }
                currentCoroutineContext().ensureActive()
                if (reloadEpoch != epoch || activeReloadWrites[url] != writeId) return
                compacted ?: return
            } else {
                encoded
            }
            if (candidate.bytes.isEmpty() || candidate.bytes.size.toLong() > maxReloadBytes) return

            evictInactiveReloads(url, candidate.bytes.size.toLong())
            var pass = 0
            while (pass < 2 && otherReloadBytes(url) + candidate.bytes.size.toLong() > maxReloadBytes) {
                pass++
                val activeSlotCount = reloadCache.keys.count { it != url } + 1
                val fairShare = (maxReloadBytes / activeSlotCount.toLong()).coerceAtLeast(1L)
                val targets = reloadCache.entries
                    .filter { (key, value) -> key != url && value.bytes.size.toLong() > fairShare }
                    .map { (key, value) ->
                        CompactionTarget(
                            key = key,
                            existing = value,
                            sourceBitmap = entries[key]?.image?.asAndroidBitmap(),
                        )
                    }
                if (targets.isEmpty()) break
                val compactedEntries = withContext(reloadDispatcher) {
                    targets.mapNotNull { target ->
                        currentCoroutineContext().ensureActive()
                        val compacted = compactReloadOffThread(target.sourceBitmap, target.existing, fairShare)
                        if (compacted != null && compacted.bytes.size < target.existing.bytes.size) {
                            Triple(target.key, target.existing, compacted)
                        } else {
                            null
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                if (reloadEpoch != epoch || activeReloadWrites[url] != writeId) return
                var freedAny = false
                for ((key, original, compacted) in compactedEntries) {
                    val current = reloadCache[key] ?: continue
                    if (current === original && compacted.bytes.size < current.bytes.size) {
                        reloadBytes -= current.bytes.size.toLong()
                        reloadCache[key] = compacted
                        reloadBytes += compacted.bytes.size.toLong()
                        freedAny = true
                    }
                }
                evictInactiveReloads(url, candidate.bytes.size.toLong())
                if (!freedAny) break
            }

            val remaining = maxReloadBytes - otherReloadBytes(url)
            if (candidate.bytes.size.toLong() > remaining) {
                if (remaining <= 0L) return
                val sourceBitmap = entries[url]?.image?.asAndroidBitmap()
                val compacted = withContext(reloadDispatcher) {
                    compactReloadOffThread(sourceBitmap, candidate, remaining)
                }
                currentCoroutineContext().ensureActive()
                if (reloadEpoch != epoch || activeReloadWrites[url] != writeId) return
                candidate = compacted ?: return
                evictInactiveReloads(url, candidate.bytes.size.toLong())
            }
            if (candidate.bytes.isEmpty()) return
            if (otherReloadBytes(url) + candidate.bytes.size.toLong() > maxReloadBytes) return
            reloadCache.remove(url)?.let { reloadBytes -= it.bytes.size.toLong() }
            reloadCache[url] = candidate
            reloadBytes += candidate.bytes.size.toLong()
        } finally {
            if (activeReloadWrites[url] == writeId) {
                activeReloadWrites.remove(url)
            }
        }
    }

    private fun evictInactiveReloads(url: String, candidateBytes: Long) {
        val existingUrlBytes = reloadCache[url]?.bytes?.size?.toLong() ?: 0L
        val inactive = reloadCache.entries.iterator()
        while (reloadBytes - existingUrlBytes + candidateBytes > maxReloadBytes && inactive.hasNext()) {
            val (key, value) = inactive.next()
            if (key != url && !isProtectedReload(key)) {
                reloadBytes -= value.bytes.size.toLong()
                inactive.remove()
            }
        }
    }

    private fun otherReloadBytes(url: String): Long = reloadBytes - (reloadCache[url]?.bytes?.size?.toLong() ?: 0L)

    private fun isProtectedReload(url: String): Boolean = url in entries || url in loading

    private fun compactReloadOffThread(
        sourceBitmap: Bitmap?,
        encoded: EncodedRendition,
        maxBytes: Long,
    ): EncodedRendition? {
        if (maxBytes <= 0L) return null
        val source = sourceBitmap ?: decodeBackgroundReload(encoded) ?: return null
        return encodeBackgroundReload(source, encoded.intrinsicSize, maxBytes)
    }

    fun peekReload(url: String): EncodedRendition? = reloadCache[url]

    fun clearIdle() {
        idle.clear()
        idleBytes = 0L
    }

    fun clearReload() {
        reloadEpoch++
        reloadCache.clear()
        reloadBytes = 0L
        activeReloadWrites.clear()
    }

    private fun trimIdle() {
        val oldest = idle.values.iterator()
        while (idleBytes > available) {
            idleBytes -= oldest.next().bytes
            oldest.remove()
        }
    }

    private fun Bitmap.fitInto(bytes: Long): Bitmap? {
        val pixels = bytes / 4
        val scale = sqrt(pixels.toDouble() / (width.toLong() * height)).coerceAtMost(1.0)
        val scaledWidth = (width * scale).toInt().coerceAtLeast(1).coerceAtMost(pixels.toInt())
        val scaledHeight = (height * scale).toInt().coerceAtLeast(1).coerceAtMost((pixels / scaledWidth).toInt())
        val target = Rect(0, 0, scaledWidth, scaledHeight)
        return try {
            Bitmap.createBitmap(scaledWidth, scaledHeight, Bitmap.Config.ARGB_8888).also {
                Canvas(it).drawBitmap(this, null, target, Paint(Paint.FILTER_BITMAP_FLAG))
            }
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    private fun retain(url: String, entry: Entry, onUpdate: (() -> Unit)?): RetainedBitmap {
        entry.users++
        if (onUpdate != null) entry.listeners.add(onUpdate)
        return RetainedBitmap({ entry.image }, entry.intrinsicSize) { reuseOnScroll ->
            if (onUpdate != null) entry.listeners.remove(onUpdate)
            if (--entry.users == 0) {
                active.remove(entry)
                available += entry.bytes
                if (entries[url] === entry) {
                    entries.remove(url)
                    if (reuseOnScroll && !entry.subsampled) {
                        idle[url] = entry
                        idleBytes += entry.bytes
                    }
                }
                changes.value++
            }
        }
    }

    internal class RetainedBitmap(
        private val imageProvider: () -> ImageBitmap,
        val intrinsicSize: IntSize,
        private var onRelease: ((Boolean) -> Unit)?,
    ) {
        val image: ImageBitmap
            get() = imageProvider()

        fun release(reuseOnScroll: Boolean = false) {
            val release = onRelease
            onRelease = null
            release?.invoke(reuseOnScroll)
        }
    }
}

internal fun encodeBackgroundReload(
    bitmap: Bitmap,
    intrinsicSize: IntSize,
    maxBytes: Long = LAYOUT_RELOAD_BYTES,
): BackgroundImageMemory.EncodedRendition? {
    if (maxBytes <= 0L || bitmap.width <= 0 || bitmap.height <= 0) return null
    var candidate = bitmap
    while (true) {
        val bytes = try {
            ByteArrayOutputStream().use { output ->
                if (!candidate.compress(Bitmap.CompressFormat.PNG, 100, output)) return null
                output.toByteArray()
            }
        } catch (_: OutOfMemoryError) {
            return null
        }
        if (bytes.size.toLong() <= maxBytes) {
            return BackgroundImageMemory.EncodedRendition(bytes, intrinsicSize)
        }
        if (candidate.width <= 1 && candidate.height <= 1) return null
        val scale = (sqrt(maxBytes.toDouble() / bytes.size.toDouble()) * 0.85).coerceAtMost(0.75)
        var nextWidth = (candidate.width * scale).toInt().coerceAtLeast(1)
        var nextHeight = (candidate.height * scale).toInt().coerceAtLeast(1)
        if (nextWidth == candidate.width && nextHeight == candidate.height) {
            if (candidate.width >= candidate.height && candidate.width > 1) {
                nextWidth = candidate.width - 1
            } else {
                nextHeight = (candidate.height - 1).coerceAtLeast(1)
            }
        }
        candidate = scaleReloadBitmap(bitmap, nextWidth, nextHeight) ?: return null
    }
}

internal fun decodeBackgroundReload(
    encoded: BackgroundImageMemory.EncodedRendition,
    maxBytes: Long = Long.MAX_VALUE,
): Bitmap? = try {
    if (maxBytes < 4L) {
        null
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(encoded.bytes, 0, encoded.bytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) {
            null
        } else {
            val options = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inSampleSize = calculateReloadSampleSize(width, height, maxBytes)
            }
            BitmapFactory.decodeByteArray(encoded.bytes, 0, encoded.bytes.size, options)
        }
    }
} catch (_: OutOfMemoryError) {
    null
}

internal fun calculateReloadSampleSize(width: Int, height: Int, maxBytes: Long): Int {
    if (width <= 0 || height <= 0 || maxBytes <= 0L) return 1
    var sampleSize = 1
    while (sampleSize <= Int.MAX_VALUE / 2) {
        val sampledWidth = (width.toLong() + sampleSize - 1L) / sampleSize
        val sampledHeight = (height.toLong() + sampleSize - 1L) / sampleSize
        val maxPixels = maxBytes / 4L
        if (sampledWidth <= maxPixels / sampledHeight.coerceAtLeast(1L)) {
            return sampleSize
        }
        if (sampledWidth <= 1L && sampledHeight <= 1L) {
            return sampleSize
        }
        sampleSize *= 2
    }
    return sampleSize
}

private fun scaleReloadBitmap(source: Bitmap, width: Int, height: Int): Bitmap? = try {
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
        Canvas(it).drawBitmap(source, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
    }
} catch (_: OutOfMemoryError) {
    null
}
