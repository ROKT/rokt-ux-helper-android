package com.rokt.roktux.component

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ScrollView
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import coil3.asImage
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.maxBitmapSize
import coil3.size.Dimension
import coil3.size.Size
import com.rokt.modelmapper.uimodel.BackgroundImageUiModel
import com.rokt.modelmapper.uimodel.BooleanWhenUiCondition
import com.rokt.modelmapper.uimodel.ConditionalTransitionModifier
import com.rokt.modelmapper.uimodel.HeightUiModel
import com.rokt.modelmapper.uimodel.ModifierProperties
import com.rokt.modelmapper.uimodel.StateBlock
import com.rokt.modelmapper.uimodel.ThemeColorUiModel
import com.rokt.modelmapper.uimodel.WhenUiPredicate
import com.rokt.modelmapper.uimodel.WidthUiModel
import com.rokt.roktux.di.layout.LayoutComponent
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.imagehandler.NetworkStrategy
import com.rokt.roktux.imagehandler.OkHttpInterceptorStrategy
import com.rokt.roktux.viewmodel.layout.OfferUiState
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import androidx.compose.ui.graphics.Color as ComposeColor

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "mdpi")
class ModifierFactoryTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `oversized fixed width and height are clamped during layout`() {
        val (oversized) = measure(
            ModifierProperties(width = WidthUiModel.Fixed(6_000f), height = HeightUiModel.Fixed(6_000f)),
        )

        assertEquals(IntSize(5_000, 5_000), oversized.size)
    }

    @Test
    fun `non-finite fixed dimensions leave content size unchanged`() {
        val (absent, nonFinite) = measure(
            ModifierProperties(),
            ModifierProperties(
                width = WidthUiModel.Fixed(Float.NaN),
                height = HeightUiModel.Fixed(Float.POSITIVE_INFINITY),
            ),
        )

        assertEquals(IntSize(40, 30), absent.size)
        assertEquals(absent.size, nonFinite.size)
        // Compose can treat a non-finite Dp as unspecified or unbounded on its own. Also verify the
        // factory omits the size modifiers, so handing these values to Compose cannot pass the test.
        assertEquals(absent.modifierCount, nonFinite.modifierCount)
    }

    @Test
    fun `backgrounds release when scrolled offscreen vertically`() = checkScrollBackground(vertical = true)

    @Test
    fun `backgrounds release when scrolled offscreen horizontally`() = checkScrollBackground(vertical = false)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a background can render again after scrolling while offline`() {
        val firstUrl = "https://example.com/first.png"
        val secondUrl = "https://example.com/second.png"
        val offline = AtomicBoolean()
        val requests = AtomicInteger()
        fun png(color: Int): ByteArray {
            val buffer = ByteArrayOutputStream()
            val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(color)
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer))
            return buffer.toByteArray()
        }
        val red = png(Color.RED)
        val blue = png(Color.BLUE)
        val strategy = OkHttpInterceptorStrategy { chain ->
            requests.incrementAndGet()
            if (offline.get()) throw IOException("Offline")
            val request = chain.request()
            val image = if (request.url.toString() == firstUrl) red else blue
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(image.toResponseBody("image/png".toMediaType()))
                .build()
        }
        val loader = strategy.getImageLoader(InstrumentationRegistry.getInstrumentation().targetContext)
        val layoutComponent = layoutComponent(loader)
        lateinit var hostView: View
        composeTestRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Column(Modifier.size(40.dp).verticalScroll(rememberScrollState())) {
                    Background(firstUrl, modifier = Modifier.testTag("first"))
                    Background(secondUrl, modifier = Modifier.testTag("second"))
                }
            }
        }

        val sample = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        fun awaitBackground(tag: String, color: Int) = composeTestRule.waitUntil(timeoutMillis = 5_000) {
            val center = composeTestRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.center
            composeTestRule.runOnIdle {
                sample.eraseColor(Color.TRANSPARENT)
                // Robolectric's window capture waits for a frame callback that is not delivered here.
                val canvas = Canvas(sample)
                canvas.translate(-center.x, -center.y)
                hostView.draw(canvas)
                sample.getPixel(0, 0) == color
            }
        }

        awaitBackground("first", Color.RED)
        composeTestRule.onNodeWithTag("second").performScrollTo()
        awaitBackground("second", Color.BLUE)
        offline.set(true)
        composeTestRule.onNodeWithTag("first").performScrollTo()
        awaitBackground("first", Color.RED)
        assertEquals(2, requests.get())
    }

    @Test
    fun `backgrounds release when a native scroll view clips or hides them`() {
        val firstUrl = "https://example.com/first.png"
        val secondUrl = "https://example.com/second.png"
        val loads = ConcurrentHashMap<String, Int>()
        val image = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).asImage()
        val loader = backgroundLoader(CachePolicy.READ_ONLY)
        coEvery { loader.execute(any()) } coAnswers {
            val request = firstArg<ImageRequest>()
            loads.merge(request.data.toString(), 1, Int::plus)
            SuccessResult(image, request)
        }
        val layoutComponent = layoutComponent(loader)
        lateinit var scrollView: ScrollView
        composeTestRule.setContent {
            AndroidView(
                factory = { context ->
                    ScrollView(context).also { viewport ->
                        scrollView = viewport
                        viewport.addView(
                            ComposeView(context).apply {
                                setContent {
                                    CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                                        Column {
                                            Background(firstUrl)
                                            Background(secondUrl)
                                        }
                                    }
                                }
                            },
                            MATCH_PARENT,
                            WRAP_CONTENT,
                        )
                    }
                },
                modifier = Modifier.size(40.dp),
            )
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) { loads[firstUrl] == 1 }

        composeTestRule.runOnIdle {
            assertNull(loads[secondUrl])
            val distance = scrollView.getChildAt(0).height - scrollView.height
            assertTrue("native content extends beyond the viewport", distance > 0)
            scrollView.scrollTo(0, distance)
            assertEquals(distance, scrollView.scrollY)
            // Drive the native frame; scrolling does not re-place the Compose children.
            scrollView.viewTreeObserver.dispatchOnPreDraw()
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) { loads[secondUrl] == 1 }

        composeTestRule.runOnIdle {
            scrollView.scrollTo(0, 0)
            scrollView.viewTreeObserver.dispatchOnPreDraw()
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) { loads[firstUrl] == 2 }

        composeTestRule.runOnIdle {
            scrollView.visibility = View.INVISIBLE
            scrollView.viewTreeObserver.dispatchOnPreDraw()
        }
        composeTestRule.runOnIdle {
            assertTrue(scrollView.isAttachedToWindow)
            assertEquals(2, loads[firstUrl])
            scrollView.visibility = View.VISIBLE
            scrollView.viewTreeObserver.dispatchOnPreDraw()
        }
        // Keeping the same layout and URL must not keep the old lease while the parent is invisible.
        composeTestRule.waitUntil(timeoutMillis = 5_000) { loads[firstUrl] == 3 }
    }

    @Test
    @Config(sdk = [33, 34])
    fun `a stopped lifecycle releases active and idle backgrounds before another frame`() {
        val url = "https://example.com/background.png"
        val idleKey = "2048:https://example.com/idle.png"
        val loads = AtomicInteger()
        val loader = backgroundLoader()
        val image = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).asImage()
        coEvery { loader.execute(any()) } coAnswers {
            loads.incrementAndGet()
            SuccessResult(image, firstArg<ImageRequest>())
        }
        val layoutComponent = layoutComponent(loader)
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        lateinit var hostView: View
        composeTestRule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        composeTestRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent, LocalLifecycleOwner provides owner) {
                Background(url)
            }
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            layoutComponent.backgroundImageMemory.peekReload("1024:$url") != null
        }
        composeTestRule.runOnIdle {
            val memory = layoutComponent.backgroundImageMemory
            fun readLease(key: String) = runBlocking {
                withTimeout(5_000) { memory.acquire(key) { null } }
            }
            checkNotNull(readLease("1024:$url")).release()
            val idleLease = runBlocking {
                memory.acquire(idleKey) {
                    BackgroundImageMemory.Rendition(
                        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888),
                        IntSize(2, 2),
                    )
                }
            }
            checkNotNull(idleLease).release(reuseOnScroll = true)
            checkNotNull(readLease(idleKey)).release(reuseOnScroll = true)

            owner.lifecycle.currentState = Lifecycle.State.CREATED

            assertTrue("lifecycle stop releases backgrounds without detaching the view", hostView.isAttachedToWindow)
            listOf("1024:$url", idleKey).forEach { key ->
                val remaining = readLease(key)
                remaining?.release()
                assertNull(remaining)
            }
        }
        composeTestRule.runOnIdle {
            assertEquals(1, loads.get())
            owner.lifecycle.currentState = Lifecycle.State.STARTED
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) { loads.get() == 2 }
        composeTestRule.runOnIdle { assertEquals(2, loads.get()) }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a background renders again after a stopped lifecycle resumes offline`() {
        val url = "https://example.com/background.png"
        val offline = AtomicBoolean()
        val requests = AtomicInteger()
        val red = ByteArrayOutputStream().also { buffer ->
            val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.RED)
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer))
        }.toByteArray()
        val strategy = OkHttpInterceptorStrategy { chain ->
            requests.incrementAndGet()
            if (offline.get()) throw IOException("Offline")
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(red.toResponseBody("image/png".toMediaType()))
                .build()
        }
        val loader = strategy.getImageLoader(InstrumentationRegistry.getInstrumentation().targetContext)
        val layoutComponent = layoutComponent(loader)
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        lateinit var hostView: View
        composeTestRule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        composeTestRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalLayoutComponent provides layoutComponent,
                LocalLifecycleOwner provides owner,
            ) {
                Background(url, modifier = Modifier.testTag("bg"))
            }
        }

        val sample = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        fun awaitRedPixel() = composeTestRule.waitUntil(timeoutMillis = 5_000) {
            val center = composeTestRule.onNodeWithTag("bg").fetchSemanticsNode().boundsInRoot.center
            composeTestRule.runOnIdle {
                sample.eraseColor(Color.TRANSPARENT)
                val canvas = Canvas(sample)
                canvas.translate(-center.x, -center.y)
                hostView.draw(canvas)
                sample.getPixel(0, 0) == Color.RED
            }
        }

        awaitRedPixel()
        assertEquals(1, requests.get())

        composeTestRule.runOnIdle {
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            val remaining = runBlocking {
                withTimeout(5_000) { layoutComponent.backgroundImageMemory.acquire("1024:$url") { null } }
            }
            remaining?.release()
            assertNull("stopping the host clears uncompressed bitmaps", remaining)
            offline.set(true)
            owner.lifecycle.currentState = Lifecycle.State.STARTED
        }

        awaitRedPixel()
        assertTrue("resume attempted reload before restoring from bounded cache", requests.get() >= 2)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `two visible backgrounds exceeding reload capacity both render after an offline resume`() {
        val redUrl = "https://example.com/background-red.png"
        val blueUrl = "https://example.com/background-blue.png"
        val offline = AtomicBoolean()
        val requests = AtomicInteger()
        val redPng = patternedPng(edge = 64, redDominant = true)
        val bluePng = patternedPng(edge = 64, redDominant = false)
        val maxReloadBytes = (minOf(redPng.size, bluePng.size) + 512).toLong()
        assertTrue(redPng.size + bluePng.size > maxReloadBytes)
        val strategy = OkHttpInterceptorStrategy { chain ->
            requests.incrementAndGet()
            if (offline.get()) throw IOException("Offline")
            val bodyBytes = if (chain.request().url.toString() == redUrl) redPng else bluePng
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(bodyBytes.toResponseBody("image/png".toMediaType()))
                .build()
        }
        val loader = strategy.getImageLoader(InstrumentationRegistry.getInstrumentation().targetContext)
        val layoutComponent = layoutComponent(loader, BackgroundImageMemory(maxReloadBytes = maxReloadBytes))
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        lateinit var hostView: View
        composeTestRule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        composeTestRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalLayoutComponent provides layoutComponent,
                LocalLifecycleOwner provides owner,
            ) {
                Column {
                    Background(redUrl, modifier = Modifier.testTag("bg-red"))
                    Background(blueUrl, modifier = Modifier.testTag("bg-blue"))
                }
            }
        }

        val sample = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        fun samplePixel(tag: String): Int {
            val center = composeTestRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.center
            return composeTestRule.runOnIdle {
                sample.eraseColor(Color.TRANSPARENT)
                val canvas = Canvas(sample)
                canvas.translate(-center.x, -center.y)
                hostView.draw(canvas)
                sample.getPixel(0, 0)
            }
        }

        fun awaitBothVisible() = composeTestRule.waitUntil(timeoutMillis = 5_000) {
            val redPixel = samplePixel("bg-red")
            val bluePixel = samplePixel("bg-blue")
            Color.alpha(redPixel) == 255 &&
                Color.red(redPixel) >= 240 &&
                Color.blue(redPixel) <= 80 &&
                Color.alpha(bluePixel) == 255 &&
                Color.blue(bluePixel) >= 240 &&
                Color.red(bluePixel) <= 80
        }

        awaitBothVisible()
        assertTrue(layoutComponent.backgroundImageMemory.currentReloadBytes <= maxReloadBytes)

        composeTestRule.runOnIdle {
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            val remainingRed = runBlocking {
                withTimeout(5_000) { layoutComponent.backgroundImageMemory.acquire("1024:$redUrl") { null } }
            }
            val remainingBlue = runBlocking {
                withTimeout(5_000) { layoutComponent.backgroundImageMemory.acquire("1024:$blueUrl") { null } }
            }
            remainingRed?.release()
            remainingBlue?.release()
            assertNull("stopping the host clears uncompressed bitmaps", remainingRed)
            assertNull("stopping the host clears uncompressed bitmaps", remainingBlue)
            offline.set(true)
            owner.lifecycle.currentState = Lifecycle.State.STARTED
        }

        awaitBothVisible()
        assertTrue(layoutComponent.backgroundImageMemory.currentReloadBytes <= maxReloadBytes)
        assertTrue("resume attempted reloads before restoring from bounded cache", requests.get() >= 4)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [33], qualifiers = "w1280dp-h1280dp-mdpi")
    fun `sampled crop background fills frame without margins before and after offline reload`() {
        val url = "https://example.com/oversized-crop.png"
        val offline = AtomicBoolean()
        val requests = AtomicInteger()
        val cropPng = ByteArrayOutputStream().also { buffer ->
            val bitmap = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.RED)
            val blueBand = IntArray(200 * 1200) { Color.BLUE }
            bitmap.setPixels(blueBand, 0, 200, 0, 0, 200, 1200)
            bitmap.setPixels(blueBand, 0, 200, 1400, 0, 200, 1200)
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer))
            bitmap.recycle()
        }.toByteArray()
        val strategy = OkHttpInterceptorStrategy { chain ->
            requests.incrementAndGet()
            if (offline.get()) throw IOException("Offline")
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(cropPng.toResponseBody("image/png".toMediaType()))
                .build()
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val loader = strategy.getImageLoader(context)
            .newBuilder()
            .maxBitmapSize(Size(1024, 1024))
            .build()
        val layoutComponent = layoutComponent(loader)
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        lateinit var hostView: View
        composeTestRule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        composeTestRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalLayoutComponent provides layoutComponent,
                LocalLifecycleOwner provides owner,
            ) {
                Background(url, ContentScale.None, modifier = Modifier.testTag("crop-bg"), size = 1200.dp)
            }
        }

        val sample = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        fun sampleAt(x: Float, y: Float): Int = composeTestRule.runOnIdle {
            sample.eraseColor(Color.TRANSPARENT)
            val canvas = Canvas(sample)
            canvas.translate(-x, -y)
            hostView.draw(canvas)
            sample.getPixel(0, 0)
        }

        fun isRed(pixel: Int): Boolean = Color.alpha(pixel) == 255 && Color.red(pixel) >= 240 && Color.blue(pixel) <= 40

        fun awaitCroppedFill() = composeTestRule.waitUntil(timeoutMillis = 5_000) {
            val bounds = composeTestRule.onNodeWithTag("crop-bg").fetchSemanticsNode().boundsInRoot
            val points = listOf(
                bounds.center.x to bounds.center.y,
                bounds.center.x to bounds.top + 10f,
                bounds.center.x to bounds.bottom - 10f,
                bounds.left + 10f to bounds.center.y,
                bounds.right - 10f to bounds.center.y,
            )
            points.all { (x, y) -> isRed(sampleAt(x, y)) }
        }

        fun assertBoundedLeaseWithSourceGeometry() {
            val lease = runBlocking {
                withTimeout(5_000) { layoutComponent.backgroundImageMemory.acquire("1024:$url") { null } }
            }
            val retained = checkNotNull(lease)
            try {
                assertTrue(retained.image.width <= 1024)
                assertTrue(retained.image.height <= 1024)
                assertEquals(IntSize(1600, 1200), retained.intrinsicSize)
            } finally {
                retained.release()
            }
        }

        awaitCroppedFill()
        assertEquals(1, requests.get())
        composeTestRule.runOnIdle {
            assertBoundedLeaseWithSourceGeometry()
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            val remaining = runBlocking {
                withTimeout(5_000) { layoutComponent.backgroundImageMemory.acquire("1024:$url") { null } }
            }
            remaining?.release()
            assertNull("stopping the host clears uncompressed bitmaps", remaining)
            offline.set(true)
            owner.lifecycle.currentState = Lifecycle.State.STARTED
        }

        awaitCroppedFill()
        composeTestRule.runOnIdle { assertBoundedLeaseWithSourceGeometry() }
        assertTrue("resume attempted reload before restoring from bounded cache", requests.get() >= 2)
    }

    @Test
    fun `a custom loader decode limit clamps asymmetric background bounds`() {
        val url = "https://example.com/background.png"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val configuredDefaults = ImageLoader.Builder(context)
            .maxBitmapSize(Size(512, 3_000))
            .build()
            .defaults
        val decodeSizes = ConcurrentHashMap.newKeySet<Size>()
        val image = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).asImage()
        val loader = mockk<ImageLoader> {
            every { defaults } returns configuredDefaults
        }
        coEvery { loader.execute(any()) } coAnswers {
            val request = firstArg<ImageRequest>()
            decodeSizes.add(request.maxBitmapSize)
            SuccessResult(image, request)
        }
        val layoutComponent = layoutComponent(loader)
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Column {
                    Background(url, ContentScale.Fit)
                    Background(url, ContentScale.None)
                }
            }
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) { decodeSizes.isNotEmpty() }
        composeTestRule.runOnIdle {
            assertEquals(setOf(Size(512, 1_024)), decodeSizes)
        }
        assertEquals(
            Size(640, 1_024),
            clampBackgroundDecodeSize(Size(Dimension.Pixels(640), Dimension.Undefined), 1_024),
        )
    }

    @Test
    fun `scaled and intrinsic backgrounds both decode within rendition bounds`() {
        val url = "https://example.com/background.png"
        val decodeSizes = ConcurrentHashMap.newKeySet<Size>()
        val loads = AtomicInteger()
        val image = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).asImage()
        val loader = backgroundLoader(CachePolicy.DISABLED)
        coEvery { loader.execute(any()) } coAnswers {
            val request = firstArg<ImageRequest>()
            assertEquals(CachePolicy.DISABLED, request.memoryCachePolicy)
            decodeSizes.add(request.maxBitmapSize)
            loads.incrementAndGet()
            SuccessResult(image, request)
        }
        val layoutComponent = layoutComponent(loader)
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Column {
                    Background(url, ContentScale.Fit)
                    Background(url, ContentScale.None)
                }
            }
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) { loads.get() == 2 }
        assertEquals(setOf(Size(1_024, 1_024)), decodeSizes)
    }

    @Test
    fun `budget-reduced background decode does not overwrite or populate reload cache`() {
        val existingUrl = "https://example.com/existing-reload.png"
        val freshUrl = "https://example.com/fresh-reload.png"
        val existingKey = "1024:$existingUrl"
        val freshKey = "1024:$freshUrl"
        val memory = BackgroundImageMemory(maxBytes = 1024L * 1024L)
        val originalReload = BackgroundImageMemory.EncodedRendition(
            bytes = byteArrayOf(1, 2, 3, 4),
            intrinsicSize = IntSize(1_024, 1_024),
        )
        runBlocking { memory.saveReload(existingKey, originalReload) }

        val loads = AtomicInteger()
        val requestedSizes = ConcurrentHashMap.newKeySet<Size>()
        val loader = backgroundLoader()
        val image = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).asImage()
        coEvery { loader.execute(any()) } coAnswers {
            val request = firstArg<ImageRequest>()
            requestedSizes.add(request.maxBitmapSize)
            loads.incrementAndGet()
            SuccessResult(image, request)
        }
        val layoutComponent = layoutComponent(loader, memory)
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Column {
                    Background(existingUrl)
                    Background(freshUrl)
                }
            }
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            loads.get() == 2 && memory.currentReservedBytes == 0L
        }
        composeTestRule.runOnIdle {
            val existingLease = runBlocking { withTimeout(5_000) { memory.acquire(existingKey) { null } } }
            val freshLease = runBlocking { withTimeout(5_000) { memory.acquire(freshKey) { null } } }
            existingLease?.release()
            freshLease?.release()
            assertTrue(existingLease != null && freshLease != null)
            assertEquals(2, loads.get())
            assertTrue(requestedSizes.isNotEmpty())
            assertTrue(requestedSizes.all { it != Size(BACKGROUND_RENDITION_EDGE, BACKGROUND_RENDITION_EDGE) })
            assertSame(originalReload, memory.peekReload(existingKey))
            assertNull(memory.peekReload(freshKey))
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `reload fallback under pool pressure decodes cached PNG within the reduced reservation`() {
        val url = "https://example.com/reload-pressure.png"
        val key = "1024:$url"
        val budgetBytes = 1024L * 1024L
        val memory = BackgroundImageMemory(maxBytes = budgetBytes)
        val cachedBitmap = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.GREEN)
        }
        val encoded = checkNotNull(encodeBackgroundReload(cachedBitmap, IntSize(1024, 1024)))
        runBlocking { memory.saveReload(key, encoded) }

        val loads = AtomicInteger()
        val loader = backgroundLoader()
        coEvery { loader.execute(any()) } coAnswers {
            loads.incrementAndGet()
            ErrorResult(image = null, request = firstArg(), throwable = IOException("offline"))
        }
        val layoutComponent = layoutComponent(loader, memory)
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Background(url)
            }
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            loads.get() >= 1 && memory.currentReservedBytes == 0L
        }
        composeTestRule.runOnIdle {
            val lease = checkNotNull(runBlocking { withTimeout(5_000) { memory.acquire(key) { null } } })
            try {
                assertEquals(IntSize(1024, 1024), lease.intrinsicSize)
                assertTrue(lease.image.width.toLong() * lease.image.height * 4L <= budgetBytes)
                assertEquals(512, lease.image.width)
                assertEquals(512, lease.image.height)
            } finally {
                lease.release()
            }
        }
    }

    @Test
    fun `drawable result under pool pressure rasterizes within the reduced reservation`() {
        val url = "https://example.com/drawable-pressure.png"
        val key = "1024:$url"
        val budgetBytes = 1024L * 1024L
        val memory = BackgroundImageMemory(maxBytes = budgetBytes)
        val drawable = object : ColorDrawable(Color.BLUE) {
            override fun getIntrinsicWidth(): Int = 1024
            override fun getIntrinsicHeight(): Int = 1024
        }

        val loads = AtomicInteger()
        val loader = backgroundLoader()
        coEvery { loader.execute(any()) } coAnswers {
            loads.incrementAndGet()
            SuccessResult(drawable.asImage(), firstArg())
        }
        val layoutComponent = layoutComponent(loader, memory)
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Background(url)
            }
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            loads.get() >= 1 && memory.currentReservedBytes == 0L
        }
        composeTestRule.runOnIdle {
            val lease = checkNotNull(runBlocking { withTimeout(5_000) { memory.acquire(key) { null } } })
            try {
                assertEquals(IntSize(1024, 1024), lease.intrinsicSize)
                assertTrue(lease.image.width.toLong() * lease.image.height * 4L <= budgetBytes)
                assertEquals(512, lease.image.width)
                assertEquals(512, lease.image.height)
            } finally {
                lease.release()
            }
        }
    }

    private fun backgroundLoader(memoryPolicy: CachePolicy = CachePolicy.ENABLED): ImageLoader = mockk {
        every { defaults } returns ImageRequest.Defaults(memoryCachePolicy = memoryPolicy)
    }

    private fun checkScrollBackground(vertical: Boolean) {
        val firstUrl = "https://example.com/first.png"
        val secondUrl = "https://example.com/second.png"
        val loads = ConcurrentHashMap<String, Int>()
        val image = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).asImage()
        val loader = backgroundLoader(CachePolicy.READ_ONLY)
        coEvery { loader.execute(any()) } coAnswers {
            val request = firstArg<ImageRequest>()
            assertEquals(CachePolicy.READ_ONLY, request.memoryCachePolicy)
            loads.merge(request.data.toString(), 1) { previous, increment -> previous + increment }
            SuccessResult(image, request)
        }
        val layoutComponent = layoutComponent(loader)
        var firstCoordinates: LayoutCoordinates? = null
        var secondCoordinates: LayoutCoordinates? = null
        val children: @Composable () -> Unit = {
            Background(firstUrl, modifier = Modifier.testTag("first").onGloballyPositioned { firstCoordinates = it })
            Background(secondUrl, modifier = Modifier.testTag("second").onGloballyPositioned { secondCoordinates = it })
        }
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                val scroll = rememberScrollState()
                val viewport = Modifier.size(40.dp)
                if (vertical) {
                    Column(viewport.verticalScroll(scroll)) { children() }
                } else {
                    Row(viewport.horizontalScroll(scroll)) { children() }
                }
            }
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) { loads[firstUrl] == 1 }
        composeTestRule.runOnIdle {
            assertTrue("first background starts visible", checkNotNull(firstCoordinates).hasClippedArea())
            assertFalse("second background starts clipped", checkNotNull(secondCoordinates).hasClippedArea())
            assertNull(loads[secondUrl])
        }

        composeTestRule.onNodeWithTag("second").performScrollTo()
        composeTestRule.runOnIdle {
            assertFalse("first background scrolls out of view", checkNotNull(firstCoordinates).hasClippedArea())
            assertTrue("second background scrolls into view", checkNotNull(secondCoordinates).hasClippedArea())
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) { loads[secondUrl] == 1 }
        composeTestRule.runOnIdle {
            val remaining = runBlocking {
                withTimeout(5_000) { layoutComponent.backgroundImageMemory.acquire("1024:$firstUrl") { null } }
            }
            remaining?.release()
            assertNull("the clipped background no longer owns a lease", remaining)
        }

        composeTestRule.onNodeWithTag("first").performScrollTo()
        composeTestRule.runOnIdle {
            assertTrue("first background returned to the viewport", checkNotNull(firstCoordinates).hasClippedArea())
            assertFalse("second background left the viewport", checkNotNull(secondCoordinates).hasClippedArea())
        }
        // The mock verifies a new request, not whether the configured loader can serve it offline.
        composeTestRule.waitUntil(timeoutMillis = 5_000) { loads[firstUrl] == 2 }
    }

    private fun LayoutCoordinates.hasClippedArea(): Boolean {
        check(isAttached)
        val bounds = boundsInRoot()
        return bounds.width > 0f && bounds.height > 0f
    }

    @Composable
    private fun Background(
        url: String,
        contentScale: ContentScale = ContentScale.Fit,
        modifier: Modifier = Modifier,
        size: Dp = 40.dp,
    ) {
        val state = StateBlock(
            default = ModifierProperties(
                backgroundImage = BackgroundImageUiModel(
                    url = ThemeColorUiModel(light = url),
                    position = Alignment.Center,
                    scaleType = contentScale,
                ),
            ),
        )
        val background = ModifierFactory().createModifier(
            modifierPropertiesList = persistentListOf(state),
            conditionalTransitionModifier = null,
            breakpointIndex = 0,
            isPressed = false,
            isDarkModeEnabled = false,
            offerState = offerState,
        )
        Box(modifier.then(background).size(size))
    }

    private fun measure(vararg properties: ModifierProperties): List<Measurement> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val layoutComponent = layoutComponent(NetworkStrategy().getImageLoader(context))
        val factory = ModifierFactory()
        var measurements = emptyList<Measurement>()
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                val modifiers = properties.map {
                    factory.createModifier(
                        modifierPropertiesList = persistentListOf(StateBlock(default = it)),
                        conditionalTransitionModifier = null,
                        breakpointIndex = 0,
                        isPressed = false,
                        isDarkModeEnabled = false,
                        offerState = offerState,
                    )
                }
                Layout(content = { modifiers.forEach { Box(it.size(40.dp, 30.dp)) } }) { measurables, constraints ->
                    measurements = measurables.zip(modifiers).map { (measurable, modifier) ->
                        // A screen-sized parent would hide the clamp. Measure without parent bounds;
                        // the children need not be drawn to check their measured sizes.
                        val placeable = measurable.measure(Constraints())
                        Measurement(
                            size = IntSize(placeable.width, placeable.height),
                            modifierCount = modifier.foldIn(0) { count, _ -> count + 1 },
                            hasBlurModifier = modifier.hasBlurModifier(),
                        )
                    }
                    layout(constraints.minWidth, constraints.minHeight) {}
                }
            }
        }
        return composeTestRule.runOnIdle { measurements }
    }

    private fun patternedPng(edge: Int, redDominant: Boolean): ByteArray = ByteArrayOutputStream().also { buffer ->
        val bitmap = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
        for (y in 0 until edge) {
            for (x in 0 until edge) {
                val lowA = (x * 37 + y * 73 + x * y * 17) and 0x3F
                val lowB = (x * 53 + y * 29 + x * y * 31) and 0x3F
                bitmap.setPixel(
                    x,
                    y,
                    if (redDominant) Color.rgb(255, lowA, lowB) else Color.rgb(lowA, lowB, 255),
                )
            }
        }
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer))
    }.toByteArray()

    @Test
    @Config(sdk = [33], qualifiers = "mdpi")
    fun `conditional style transition without blur does not attach blur layer`() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val blurBudget = BlurLayerBudget()
        val layoutComponent = layoutComponent(
            imageLoader = NetworkStrategy().getImageLoader(context),
            blurLayerBudget = blurBudget,
        )
        val factory = ModifierFactory()
        val transitionWithoutBlur = ConditionalTransitionModifier(
            modifier = ModifierProperties(width = WidthUiModel.Fixed(80f)),
            predicates = persistentListOf(
                WhenUiPredicate.StaticBoolean(BooleanWhenUiCondition.IsTrue, value = true),
            ),
            duration = 100,
        )
        lateinit var builtModifier: Modifier
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                builtModifier = factory.createModifier(
                    modifierPropertiesList = persistentListOf(StateBlock(default = ModifierProperties())),
                    conditionalTransitionModifier = transitionWithoutBlur,
                    breakpointIndex = 0,
                    isPressed = false,
                    isDarkModeEnabled = false,
                    offerState = offerState,
                )
                Box(builtModifier.size(100.dp))
            }
        }
        composeTestRule.runOnIdle {
            assertFalse(builtModifier.hasBlurModifier())
            assertEquals(0, blurBudget.activeLayerCount)
            assertEquals(0L, blurBudget.activeBytes)
        }
    }

    @Test
    @Config(sdk = [33], qualifiers = "mdpi")
    fun `non-positive and non-finite blur radii do not attach blur modifier`() {
        val (absent, zero, negative, nan, positiveInf) = measure(
            ModifierProperties(blurRadius = null),
            ModifierProperties(blurRadius = 0f),
            ModifierProperties(blurRadius = -4f),
            ModifierProperties(blurRadius = Float.NaN),
            ModifierProperties(blurRadius = Float.POSITIVE_INFINITY),
        )

        assertFalse(absent.hasBlurModifier)
        assertFalse(zero.hasBlurModifier)
        assertFalse(negative.hasBlurModifier)
        assertFalse(nan.hasBlurModifier)
        assertFalse(positiveInf.hasBlurModifier)
        assertEquals(absent.modifierCount, negative.modifierCount)
        assertEquals(absent.modifierCount, nan.modifierCount)
        assertEquals(absent.modifierCount, positiveInf.modifierCount)
    }

    @Test
    @Config(sdk = [33], qualifiers = "mdpi")
    fun `blur layer reserves budget while attached and releases on detach`() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val blurBudget = BlurLayerBudget()
        val layoutComponent = layoutComponent(
            imageLoader = NetworkStrategy().getImageLoader(context),
            blurLayerBudget = blurBudget,
        )
        val factory = ModifierFactory()
        var showBlurred by mutableStateOf(true)
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                if (showBlurred) {
                    val modifier = factory.createModifier(
                        modifierPropertiesList = persistentListOf(
                            StateBlock(
                                default = ModifierProperties(
                                    width = WidthUiModel.Fixed(100f),
                                    height = HeightUiModel.Fixed(50f),
                                    blurRadius = 8f,
                                ),
                            ),
                        ),
                        conditionalTransitionModifier = null,
                        breakpointIndex = 0,
                        isPressed = false,
                        isDarkModeEnabled = false,
                        offerState = offerState,
                    )
                    Box(modifier)
                }
            }
        }
        composeTestRule.runOnIdle {
            assertEquals(1, blurBudget.activeLayerCount)
            assertEquals(100L * 50L * BlurLayerBudget.BYTES_PER_PIXEL, blurBudget.activeBytes)
        }
        showBlurred = false
        composeTestRule.runOnIdle {
            assertEquals(0, blurBudget.activeLayerCount)
            assertEquals(0L, blurBudget.activeBytes)
        }
    }

    @Test
    @Config(sdk = [33], qualifiers = "mdpi")
    fun `oversized blurred node is rejected by area budget`() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val blurBudget = BlurLayerBudget()
        val layoutComponent = layoutComponent(
            imageLoader = NetworkStrategy().getImageLoader(context),
            blurLayerBudget = blurBudget,
        )
        val factory = ModifierFactory()
        lateinit var builtModifier: Modifier
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                builtModifier = factory.createModifier(
                    modifierPropertiesList = persistentListOf(
                        StateBlock(
                            default = ModifierProperties(
                                width = WidthUiModel.Fixed(5_000f),
                                height = HeightUiModel.Fixed(5_000f),
                                blurRadius = 12f,
                            ),
                        ),
                    ),
                    conditionalTransitionModifier = null,
                    breakpointIndex = 0,
                    isPressed = false,
                    isDarkModeEnabled = false,
                    offerState = offerState,
                )
                Layout(content = { Box(builtModifier) }) { measurables, constraints ->
                    val placeable = measurables.single().measure(Constraints())
                    layout(constraints.minWidth, constraints.minHeight) {
                        placeable.place(0, 0)
                    }
                }
            }
        }
        composeTestRule.runOnIdle {
            assertFalse(builtModifier.hasBlockGraphicsLayer())
            assertEquals(0, blurBudget.activeLayerCount)
            assertEquals(0L, blurBudget.activeBytes)
        }
    }

    @Test
    @Config(sdk = [33], qualifiers = "mdpi")
    fun `blur budget caps concurrent layer count`() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val blurBudget = BlurLayerBudget(
            maxLayers = 2,
            maxLayerBytes = 100_000L,
            maxTotalBytes = 1_000_000L,
        )
        val layoutComponent = layoutComponent(
            imageLoader = NetworkStrategy().getImageLoader(context),
            blurLayerBudget = blurBudget,
        )
        val factory = ModifierFactory()
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Column {
                    repeat(4) {
                        val modifier = factory.createModifier(
                            modifierPropertiesList = persistentListOf(
                                StateBlock(
                                    default = ModifierProperties(
                                        width = WidthUiModel.Fixed(50f),
                                        height = HeightUiModel.Fixed(50f),
                                        blurRadius = 10f,
                                    ),
                                ),
                            ),
                            conditionalTransitionModifier = null,
                            breakpointIndex = 0,
                            isPressed = false,
                            isDarkModeEnabled = false,
                            offerState = offerState,
                        )
                        Box(modifier)
                    }
                }
            }
        }
        composeTestRule.runOnIdle {
            assertEquals(2, blurBudget.activeLayerCount)
            assertEquals(2L * 50L * 50L * BlurLayerBudget.BYTES_PER_PIXEL, blurBudget.activeBytes)
        }
    }

    @Test
    @Config(sdk = [33], qualifiers = "mdpi")
    fun `blur budget caps total layer bytes`() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val blurBudget = BlurLayerBudget(
            maxLayers = 6,
            maxLayerBytes = 40_000L,
            maxTotalBytes = 80_000L,
        )
        val layoutComponent = layoutComponent(
            imageLoader = NetworkStrategy().getImageLoader(context),
            blurLayerBudget = blurBudget,
        )
        val factory = ModifierFactory()
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Column {
                    repeat(4) {
                        val modifier = factory.createModifier(
                            modifierPropertiesList = persistentListOf(
                                StateBlock(
                                    default = ModifierProperties(
                                        width = WidthUiModel.Fixed(100f),
                                        height = HeightUiModel.Fixed(100f),
                                        blurRadius = 10f,
                                    ),
                                ),
                            ),
                            conditionalTransitionModifier = null,
                            breakpointIndex = 0,
                            isPressed = false,
                            isDarkModeEnabled = false,
                            offerState = offerState,
                        )
                        Box(modifier)
                    }
                }
            }
        }
        composeTestRule.runOnIdle {
            assertEquals(2, blurBudget.activeLayerCount)
            assertEquals(80_000L, blurBudget.activeBytes)
        }
    }

    @Test
    @Config(sdk = [33], qualifiers = "mdpi")
    fun `measure-only pass without placement does not consume blur budget`() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val blurBudget = BlurLayerBudget()
        val layoutComponent = layoutComponent(
            imageLoader = NetworkStrategy().getImageLoader(context),
            blurLayerBudget = blurBudget,
        )
        val factory = ModifierFactory()
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                val modifier = factory.createModifier(
                    modifierPropertiesList = persistentListOf(
                        StateBlock(
                            default = ModifierProperties(
                                width = WidthUiModel.Fixed(100f),
                                height = HeightUiModel.Fixed(100f),
                                blurRadius = 10f,
                            ),
                        ),
                    ),
                    conditionalTransitionModifier = null,
                    breakpointIndex = 0,
                    isPressed = false,
                    isDarkModeEnabled = false,
                    offerState = offerState,
                )
                Layout(content = { Box(modifier) }) { measurables, constraints ->
                    measurables.single().measure(Constraints())
                    layout(constraints.minWidth, constraints.minHeight) {}
                }
            }
        }
        composeTestRule.runOnIdle {
            assertEquals(0, blurBudget.activeLayerCount)
            assertEquals(0L, blurBudget.activeBytes)
        }
    }

    @Test
    @Config(sdk = [33], qualifiers = "w360dp-h800dp-xxxhdpi")
    fun `full-screen blur layer fits default budget on QHD display`() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val blurBudget = BlurLayerBudget()
        val layoutComponent = layoutComponent(
            imageLoader = NetworkStrategy().getImageLoader(context),
            blurLayerBudget = blurBudget,
        )
        val factory = ModifierFactory()
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                val modifier = factory.createModifier(
                    modifierPropertiesList = persistentListOf(
                        StateBlock(
                            default = ModifierProperties(
                                width = WidthUiModel.Fixed(360f),
                                height = HeightUiModel.Fixed(800f),
                                blurRadius = 12f,
                            ),
                        ),
                    ),
                    conditionalTransitionModifier = null,
                    breakpointIndex = 0,
                    isPressed = false,
                    isDarkModeEnabled = false,
                    offerState = offerState,
                )
                Layout(content = { Box(modifier) }) { measurables, constraints ->
                    val placeable = measurables.single().measure(Constraints())
                    layout(constraints.minWidth, constraints.minHeight) {
                        placeable.place(0, 0)
                    }
                }
            }
        }
        composeTestRule.runOnIdle {
            assertEquals(1, blurBudget.activeLayerCount)
            assertEquals(1440L * 3200L * BlurLayerBudget.BYTES_PER_PIXEL, blurBudget.activeBytes)
        }
    }

    @Test
    @Config(sdk = [33], qualifiers = "mdpi")
    fun `pre-render measure skips blur layer allocation`() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val blurBudget = BlurLayerBudget()
        val layoutComponent = layoutComponent(
            imageLoader = NetworkStrategy().getImageLoader(context),
            blurLayerBudget = blurBudget,
        )
        val factory = ModifierFactory()
        lateinit var builtModifier: Modifier
        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutComponent provides layoutComponent,
                LocalPreRenderMeasure provides true,
            ) {
                builtModifier = factory.createModifier(
                    modifierPropertiesList = persistentListOf(
                        StateBlock(
                            default = ModifierProperties(
                                width = WidthUiModel.Fixed(100f),
                                height = HeightUiModel.Fixed(100f),
                                blurRadius = 10f,
                            ),
                        ),
                    ),
                    conditionalTransitionModifier = null,
                    breakpointIndex = 0,
                    isPressed = false,
                    isDarkModeEnabled = false,
                    offerState = offerState,
                )
                Box(builtModifier)
            }
        }
        composeTestRule.runOnIdle {
            assertFalse(builtModifier.hasBlurModifier())
            assertEquals(0, blurBudget.activeLayerCount)
            assertEquals(0L, blurBudget.activeBytes)
        }
    }

    @Test
    @Config(sdk = [33], qualifiers = "mdpi")
    fun `rejected blurred node in independent branch recovers when another branch removes its blur`() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val blurBudget = BlurLayerBudget(
            maxLayers = 1,
            maxLayerBytes = 100_000L,
            maxTotalBytes = 100_000L,
        )
        val layoutComponent = layoutComponent(
            imageLoader = NetworkStrategy().getImageLoader(context),
            blurLayerBudget = blurBudget,
        )
        val factory = ModifierFactory()
        var showFirst by mutableStateOf(true)
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Row {
                    Box(Modifier.size(100.dp)) {
                        if (showFirst) {
                            val firstModifier = factory.createModifier(
                                modifierPropertiesList = persistentListOf(
                                    StateBlock(
                                        default = ModifierProperties(
                                            width = WidthUiModel.Fixed(40f),
                                            height = HeightUiModel.Fixed(40f),
                                            blurRadius = 8f,
                                        ),
                                    ),
                                ),
                                conditionalTransitionModifier = null,
                                breakpointIndex = 0,
                                isPressed = false,
                                isDarkModeEnabled = false,
                                offerState = offerState,
                            )
                            Box(firstModifier)
                        }
                    }
                    Box(Modifier.size(100.dp)) {
                        val secondModifier = factory.createModifier(
                            modifierPropertiesList = persistentListOf(
                                StateBlock(
                                    default = ModifierProperties(
                                        width = WidthUiModel.Fixed(50f),
                                        height = HeightUiModel.Fixed(60f),
                                        blurRadius = 8f,
                                    ),
                                ),
                            ),
                            conditionalTransitionModifier = null,
                            breakpointIndex = 0,
                            isPressed = false,
                            isDarkModeEnabled = false,
                            offerState = offerState,
                        )
                        Box(secondModifier)
                    }
                }
            }
        }
        composeTestRule.runOnIdle {
            assertEquals(1, blurBudget.activeLayerCount)
            assertEquals(40L * 40L * BlurLayerBudget.BYTES_PER_PIXEL, blurBudget.activeBytes)
        }

        showFirst = false
        composeTestRule.runOnIdle {
            assertEquals(1, blurBudget.activeLayerCount)
            assertEquals(50L * 60L * BlurLayerBudget.BYTES_PER_PIXEL, blurBudget.activeBytes)
        }
    }

    @Test
    @Config(sdk = [33], qualifiers = "mdpi")
    fun `rejected blurred node in independent branch recovers when another branch shrinks`() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val blurBudget = BlurLayerBudget(
            maxLayers = 2,
            maxLayerBytes = 40_000L,
            maxTotalBytes = 45_000L,
        )
        val layoutComponent = layoutComponent(
            imageLoader = NetworkStrategy().getImageLoader(context),
            blurLayerBudget = blurBudget,
        )
        val factory = ModifierFactory()
        var firstWidth by mutableStateOf(100f)
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Row {
                    Box(Modifier.size(120.dp)) {
                        val firstModifier = factory.createModifier(
                            modifierPropertiesList = persistentListOf(
                                StateBlock(
                                    default = ModifierProperties(
                                        width = WidthUiModel.Fixed(firstWidth),
                                        height = HeightUiModel.Fixed(100f),
                                        blurRadius = 8f,
                                    ),
                                ),
                            ),
                            conditionalTransitionModifier = null,
                            breakpointIndex = 0,
                            isPressed = false,
                            isDarkModeEnabled = false,
                            offerState = offerState,
                        )
                        Box(firstModifier)
                    }
                    Box(Modifier.size(120.dp)) {
                        val secondModifier = factory.createModifier(
                            modifierPropertiesList = persistentListOf(
                                StateBlock(
                                    default = ModifierProperties(
                                        width = WidthUiModel.Fixed(50f),
                                        height = HeightUiModel.Fixed(100f),
                                        blurRadius = 8f,
                                    ),
                                ),
                            ),
                            conditionalTransitionModifier = null,
                            breakpointIndex = 0,
                            isPressed = false,
                            isDarkModeEnabled = false,
                            offerState = offerState,
                        )
                        Box(secondModifier)
                    }
                }
            }
        }
        composeTestRule.runOnIdle {
            assertEquals(1, blurBudget.activeLayerCount)
            assertEquals(40_000L, blurBudget.activeBytes)
        }

        firstWidth = 50f
        composeTestRule.runOnIdle {
            assertEquals(2, blurBudget.activeLayerCount)
            assertEquals(40_000L, blurBudget.activeBytes)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [33], qualifiers = "mdpi")
    fun `explicit zero blur preserves rectangular clipping without allocating a blur layer`() {
        assertClippedWithoutBlurLayer(
            blurRadius = 0f,
            blurBudget = BlurLayerBudget(),
            expectBlurElement = false,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [33], qualifiers = "mdpi")
    fun `budget-rejected blur preserves rectangular clipping without allocating a blur layer`() {
        assertClippedWithoutBlurLayer(
            blurRadius = 8f,
            blurBudget = BlurLayerBudget(maxLayers = 0, maxLayerBytes = 0L, maxTotalBytes = 0L),
            expectBlurElement = true,
        )
    }

    private fun assertClippedWithoutBlurLayer(
        blurRadius: Float,
        blurBudget: BlurLayerBudget,
        expectBlurElement: Boolean,
    ) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val layoutComponent = layoutComponent(
            imageLoader = NetworkStrategy().getImageLoader(context),
            blurLayerBudget = blurBudget,
        )
        val factory = ModifierFactory()
        lateinit var hostView: View
        lateinit var containerModifier: Modifier
        composeTestRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalLayoutComponent provides layoutComponent) {
                Box(Modifier.size(100.dp).background(ComposeColor.White)) {
                    containerModifier = factory.createModifier(
                        modifierPropertiesList = persistentListOf(
                            StateBlock(
                                default = ModifierProperties(
                                    width = WidthUiModel.Fixed(40f),
                                    height = HeightUiModel.Fixed(40f),
                                    blurRadius = blurRadius,
                                ),
                            ),
                        ),
                        conditionalTransitionModifier = null,
                        breakpointIndex = 0,
                        isPressed = false,
                        isDarkModeEnabled = false,
                        offerState = offerState,
                    )
                    Box(containerModifier) {
                        Box(Modifier.offset(x = 20.dp).size(40.dp).background(ComposeColor.Red))
                    }
                }
            }
        }
        composeTestRule.runOnIdle {
            if (expectBlurElement) {
                assertFalse(containerModifier.hasBlockGraphicsLayer())
            } else {
                assertFalse(containerModifier.hasBlurModifier())
            }
            assertEquals(0, blurBudget.activeLayerCount)
            assertEquals(0L, blurBudget.activeBytes)

            val bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            hostView.draw(canvas)
            assertEquals(Color.RED, bitmap.getPixel(30, 20))
            assertEquals(Color.WHITE, bitmap.getPixel(50, 20))
        }
    }

    private fun Modifier.hasBlockGraphicsLayer(): Boolean = foldIn(false) { found, element ->
        found || element.javaClass.simpleName == "BlockGraphicsLayerElement"
    }

    private fun Modifier.hasBlurModifier(): Boolean = foldIn(false) { found, element ->
        found ||
            element.javaClass.simpleName == "BlockGraphicsLayerElement" ||
            element.javaClass.simpleName == "BudgetedBlurElement"
    }

    private fun layoutComponent(
        imageLoader: ImageLoader,
        backgroundImageMemory: BackgroundImageMemory = BackgroundImageMemory(),
        blurLayerBudget: BlurLayerBudget = BlurLayerBudget(),
    ) = LayoutComponent(
        experienceResponse = "",
        parsedExperienceResponse = null,
        location = "",
        startTimeStamp = 0L,
        onUxEvent = {},
        onPlatformEvent = {},
        onViewStateChange = {},
        imageLoader = imageLoader,
        handleUrlByApp = true,
        currentOffer = 0,
        customStates = emptyMap(),
        offerCustomStates = emptyMap(),
        domainStates = emptyMap(),
        edgeToEdgeDisplay = false,
        mainDispatcher = Dispatchers.Main,
        ioDispatcher = Dispatchers.IO,
        backgroundImageMemory = backgroundImageMemory,
        blurLayerBudget = blurLayerBudget,
    )

    private val offerState = OfferUiState(
        currentOfferIndex = 0,
        lastOfferIndex = 0,
        viewableItems = 1,
        creativeCopy = persistentMapOf(),
        breakpoints = persistentMapOf("default" to 0),
        customState = persistentMapOf(),
    )

    private data class Measurement(
        val size: IntSize,
        val modifierCount: Int,
        val hasBlurModifier: Boolean = false,
    )
}
