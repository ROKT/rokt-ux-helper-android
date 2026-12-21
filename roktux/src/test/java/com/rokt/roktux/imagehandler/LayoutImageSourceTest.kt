package com.rokt.roktux.imagehandler

import android.content.Context
import android.graphics.Color
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ColorImage
import coil3.ImageLoader
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.test.FakeImageLoaderEngine
import com.rokt.roktux.RoktUx
import com.rokt.roktux.viewmodel.component.DIComponentViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment

@RunWith(AndroidJUnit4::class)
class LayoutImageSourceTest {
    @Test
    fun `accepts HTTP and HTTPS image sources`() {
        assertTrue("HTTPS://example.com/image.png".isAllowedLayoutImageSource())
        assertTrue("http://example.com/image.png".isAllowedLayoutImageSource())
    }

    @Test
    fun `accepts quoted MIME parameter values with semicolons`() {
        assertTrue("data:image/png;name=\"one;two\";base64,AA==".isAllowedLayoutImageSource())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `only supported image requests reach the configured loader`() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val dispatchedData = mutableListOf<Any>()
        val observer = Interceptor { chain ->
            dispatchedData.add(chain.request.data)
            chain.proceed()
        }
        val image = ColorImage(Color.RED)
        val engine = FakeImageLoaderEngine.Builder().default(image).build()
        val original = ImageLoader.Builder(context)
            .components {
                add(observer)
                add(engine)
            }.build()
        val loader = original.forLayoutImages(context)
        val direct = ImageRequest.Builder(context).data("data:image/png;base64,AA==").build()
        val queued = ImageRequest.Builder(context).data("data:image/png;base64,AA").build()
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val directResult = loader.execute(direct)
            assertTrue("Accepted execute should succeed", directResult is SuccessResult)
            assertSame(image, (directResult as SuccessResult).image)

            val queuedResult = loader.enqueue(queued).job.await()
            assertTrue("Accepted enqueue should succeed", queuedResult is SuccessResult)
            assertSame(image, (queuedResult as SuccessResult).image)

            for (source in listOf("unsupported:", "content:", "file:", "android.resource:")) {
                val unsupported = ImageRequest.Builder(context).data(source).build()
                val directError = loader.execute(unsupported)
                val queuedError = loader.enqueue(unsupported).job.await()
                assertTrue("Unsupported execute should fail", directError is ErrorResult)
                assertTrue("Unsupported enqueue should fail", queuedError is ErrorResult)
                assertEquals("Unsupported layout image source", (directError as ErrorResult).throwable.message)
                assertEquals("Unsupported layout image source", (queuedError as ErrorResult).throwable.message)
            }
            assertEquals(listOf(direct.data, queued.data), dispatchedData)
        } finally {
            loader.shutdown()
            original.shutdown()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `clearing ViewModelStore shuts down rejection loader without shutting down original loader`() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val image = ColorImage(Color.RED)
        val engine = FakeImageLoaderEngine.Builder().default(image).build()
        val backingLoader = ImageLoader.Builder(context)
            .components { add(engine) }
            .build()
        var originalShutdownCalled = false
        val original = object : ImageLoader by backingLoader {
            override fun shutdown() {
                originalShutdownCalled = true
                backingLoader.shutdown()
            }
        }
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val createdLoaders = mutableListOf<LayoutImageLoader>()
        val factory = DIComponentViewModel.DIComponentViewModelFactory(
            experienceResponse = null,
            parsedExperienceResponse = null,
            location = "test-location",
            startTimeStamp = 0L,
            uxEvent = {},
            platformEvent = {},
            integrationConfig = RoktUx.getIntegrationConfig(context),
            viewStateChange = {},
            createImageLoader = { original.forLayoutImages(context).also(createdLoaders::add) },
            currentOffer = 0,
            customStates = emptyMap(),
            offerCustomStates = emptyMap(),
            domainStates = emptyMap(),
            handleUrlByApp = false,
            edgeToEdgeDisplay = false,
            completedDevicePayCartItemIds = emptySet(),
            mainDispatcher = testDispatcher,
            ioDispatcher = testDispatcher,
        )
        val viewModelStore = ViewModelStore()
        val supported = ImageRequest.Builder(context).data("data:image/png;base64,AA==").build()
        val unsupported = ImageRequest.Builder(context).data("file:///etc/hosts").build()

        Dispatchers.setMain(testDispatcher)
        try {
            ViewModelProvider(viewModelStore, factory)[DIComponentViewModel::class.java]
            assertEquals(1, createdLoaders.size)
            val loader = createdLoaders.single()

            val beforeClearUnsupported = loader.enqueue(unsupported).job.await()
            assertTrue(
                "Unsupported enqueue should return ErrorResult before clear",
                beforeClearUnsupported is ErrorResult,
            )

            viewModelStore.clear()

            assertFalse("Clearing ViewModelStore must not shut down the original loader", originalShutdownCalled)
            val afterClearUnsupported = loader.enqueue(unsupported)
            assertTrue(
                "Clearing ViewModelStore should shut down the rejection loader",
                afterClearUnsupported.job.isCancelled,
            )

            val afterClearDirect = original.execute(supported)
            assertTrue("Original execute should remain usable after clear", afterClearDirect is SuccessResult)
            assertSame(image, (afterClearDirect as SuccessResult).image)

            val afterClearQueued = original.enqueue(supported).job.await()
            assertTrue("Original enqueue should remain usable after clear", afterClearQueued is SuccessResult)
            assertSame(image, (afterClearQueued as SuccessResult).image)
        } finally {
            viewModelStore.clear()
            backingLoader.shutdown()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `clearing ViewModelStore shuts down original loader when strategy owns it`() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val image = ColorImage(Color.RED)
        val engine = FakeImageLoaderEngine.Builder().default(image).build()
        val backingLoader = ImageLoader.Builder(context)
            .components { add(engine) }
            .build()
        var originalShutdownCalled = false
        val original = object : ImageLoader by backingLoader {
            override fun shutdown() {
                originalShutdownCalled = true
                backingLoader.shutdown()
            }
        }
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val createdLoaders = mutableListOf<LayoutImageLoader>()
        val factory = DIComponentViewModel.DIComponentViewModelFactory(
            experienceResponse = null,
            parsedExperienceResponse = null,
            location = "test-location",
            startTimeStamp = 0L,
            uxEvent = {},
            platformEvent = {},
            integrationConfig = RoktUx.getIntegrationConfig(context),
            viewStateChange = {},
            createImageLoader = {
                original.forLayoutImages(context, ownsOriginal = true).also(createdLoaders::add)
            },
            currentOffer = 0,
            customStates = emptyMap(),
            offerCustomStates = emptyMap(),
            domainStates = emptyMap(),
            handleUrlByApp = false,
            edgeToEdgeDisplay = false,
            completedDevicePayCartItemIds = emptySet(),
            mainDispatcher = testDispatcher,
            ioDispatcher = testDispatcher,
        )
        val viewModelStore = ViewModelStore()
        val supported = ImageRequest.Builder(context).data("data:image/png;base64,AA==").build()
        val unsupported = ImageRequest.Builder(context).data("file:///etc/hosts").build()

        Dispatchers.setMain(testDispatcher)
        try {
            ViewModelProvider(viewModelStore, factory)[DIComponentViewModel::class.java]
            assertEquals(1, createdLoaders.size)
            val loader = createdLoaders.single()

            viewModelStore.clear()

            assertTrue("Clearing ViewModelStore must shut down an SDK-owned original loader", originalShutdownCalled)
            assertTrue(
                "Clearing ViewModelStore should shut down the rejection loader",
                loader.enqueue(unsupported).job.isCancelled,
            )
            assertTrue(
                "Clearing ViewModelStore should shut down the owned original loader",
                backingLoader.enqueue(supported).job.isCancelled,
            )

            assertTrue(NetworkStrategy().ownsCreatedImageLoader())
            assertTrue(OkHttpClientStrategy(OkHttpClient()).ownsCreatedImageLoader())
            assertTrue(OkHttpInterceptorStrategy { chain -> chain.proceed(chain.request()) }.ownsCreatedImageLoader())
            assertFalse(ImageLoaderStrategy(backingLoader).ownsCreatedImageLoader())
            assertFalse(
                object : ImageHandlingStrategy {
                    override fun getImageLoader(context: Context): ImageLoader = backingLoader
                }.ownsCreatedImageLoader(),
            )
        } finally {
            viewModelStore.clear()
            backingLoader.shutdown()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `rejects missing malformed and unsupported sources`() {
        listOf(
            null,
            "",
            "image.png",
            "https://",
            "https:///",
            "https:// example.com/image.png",
            "custom:unused",
            "data:text/plain,unused",
            "data:image/png",
            "data:image/;base64,AA==",
            "data:image/png;;base64,AA==",
            "data:image/png;base64,",
        ).forEach { assertFalse(it.isAllowedLayoutImageSource()) }
    }
}
