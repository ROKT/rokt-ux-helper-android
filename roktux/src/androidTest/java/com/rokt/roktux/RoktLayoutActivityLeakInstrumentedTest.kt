package com.rokt.roktux

import android.content.Context
import android.graphics.Color
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ColorImage
import coil3.ImageLoader
import coil3.test.FakeImageLoaderEngine
import com.rokt.roktux.event.RoktPlatformEvent
import com.rokt.roktux.imagehandler.ImageHandlingStrategy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class RoktLayoutActivityLeakInstrumentedTest {

    private lateinit var testImageLoader: ImageLoader
    private lateinit var experienceJson: String

    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        experienceJson = instrumentation.context.assets
            .open("EmbeddedStretchSiblingAboveOneByOne.json")
            .bufferedReader()
            .use { it.readText() }
        val engine = FakeImageLoaderEngine.Builder()
            .default(ColorImage(Color.RED))
            .build()
        testImageLoader = ImageLoader.Builder(instrumentation.targetContext.applicationContext)
            .components { add(engine) }
            .build()
    }

    @After
    fun tearDown() {
        RoktLayoutLeakTestActivity.clearTestConfig()
        testImageLoader.shutdown()
    }

    @Test
    fun rotatedOutActivityIsCollectedWhenRecreatedActivityRecomposesRoktLayout() {
        val strategy = object : ImageHandlingStrategy {
            override fun getImageLoader(context: Context): ImageLoader = testImageLoader
        }

        ActivityScenario.launch(RoktLayoutLeakTestActivity::class.java).use { scenario ->
            var firstActivityRef: WeakReference<RoktLayoutLeakTestActivity>? = null
            var firstStore: ViewModelStore? = null

            scenario.onActivity { activity ->
                firstStore = activity.viewModelStore
                attachRoktLayout(activity, strategy)
                firstActivityRef = WeakReference(activity)
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()

            scenario.recreate()

            scenario.onActivity { secondActivity ->
                assertNotSame(firstActivityRef!!.get(), secondActivity)
                assertSame(
                    "ViewModelStore must survive configuration change",
                    firstStore,
                    secondActivity.viewModelStore,
                )
                attachRoktLayout(secondActivity, strategy)
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()

            awaitGc(firstActivityRef!!)
            assertNull(
                "Rotated-out Activity must be garbage collected after recomposition",
                firstActivityRef!!.get(),
            )
        }
    }

    @Test
    fun rotatedOutActivityIsCollectedWhenRecreatedActivityDoesNotRecomposeRoktLayout() {
        val strategy = object : ImageHandlingStrategy {
            override fun getImageLoader(context: Context): ImageLoader = testImageLoader
        }

        ActivityScenario.launch(RoktLayoutLeakTestActivity::class.java).use { scenario ->
            var firstActivityRef: WeakReference<RoktLayoutLeakTestActivity>? = null
            var firstStore: ViewModelStore? = null

            scenario.onActivity { activity ->
                firstStore = activity.viewModelStore
                attachRoktLayout(activity, strategy)
                firstActivityRef = WeakReference(activity)
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()

            scenario.recreate()

            scenario.onActivity { secondActivity ->
                assertNotSame(firstActivityRef!!.get(), secondActivity)
                assertSame(
                    "ViewModelStore must survive configuration change",
                    firstStore,
                    secondActivity.viewModelStore,
                )
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()

            awaitGc(firstActivityRef!!)
            assertNull(
                "Rotated-out Activity must be garbage collected even without recomposition",
                firstActivityRef!!.get(),
            )
        }
    }

    @Test
    fun rotatedOutActivityIsCollectedAfterNavigatingAwayFromRoktLayoutThenRotating() {
        val strategy = object : ImageHandlingStrategy {
            override fun getImageLoader(context: Context): ImageLoader = testImageLoader
        }
        RoktLayoutLeakTestActivity.testExperienceJson = experienceJson
        RoktLayoutLeakTestActivity.testImageStrategy = strategy
        RoktLayoutLeakTestActivity.captureActivityInPlatformEvent = true

        ActivityScenario.launch(RoktLayoutLeakTestActivity::class.java).use { scenario ->
            var firstActivityRef: WeakReference<RoktLayoutLeakTestActivity>? = null
            var firstStore: ViewModelStore? = null

            scenario.onActivity { activity ->
                firstStore = activity.viewModelStore
                activity.showLayoutFragment()
                firstActivityRef = WeakReference(activity)
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()

            scenario.onActivity { activity ->
                activity.navigateToSecondFragment()
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()

            scenario.recreate()

            scenario.onActivity { secondActivity ->
                assertNotSame(firstActivityRef!!.get(), secondActivity)
                assertSame(
                    "ViewModelStore must survive configuration change",
                    firstStore,
                    secondActivity.viewModelStore,
                )
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()

            awaitGc(firstActivityRef!!)
            assertNull(
                "Rotated-out Activity must be garbage collected when rotated after navigating away from RoktLayout",
                firstActivityRef!!.get(),
            )
        }
    }

    @Test
    fun finalPlatformEventFlushIsDeliveredWhenBackStackLayoutIsRemovedAfterRotation() {
        val strategy = object : ImageHandlingStrategy {
            override fun getImageLoader(context: Context): ImageLoader = testImageLoader
        }
        val failNextDelivery = AtomicBoolean(true)
        val firstAttemptLatch = CountDownLatch(1)
        val finalFlushLatch = CountDownLatch(1)
        val deliveredAfterRemoval = CopyOnWriteArrayList<RoktPlatformEvent>()

        RoktLayoutLeakTestActivity.testExperienceJson = experienceJson
        RoktLayoutLeakTestActivity.testImageStrategy = strategy
        RoktLayoutLeakTestActivity.testPlatformEventHandler = { wrapper ->
            if (failNextDelivery.get()) {
                firstAttemptLatch.countDown()
                throw IllegalStateException("Simulated transient delivery failure")
            } else {
                deliveredAfterRemoval.addAll(wrapper.events)
                finalFlushLatch.countDown()
            }
        }

        ActivityScenario.launch(RoktLayoutLeakTestActivity::class.java).use { scenario ->
            var firstActivityRef: WeakReference<RoktLayoutLeakTestActivity>? = null
            var firstStore: ViewModelStore? = null

            scenario.onActivity { activity ->
                firstStore = activity.viewModelStore
                activity.showLayoutFragmentOnBackStack()
                firstActivityRef = WeakReference(activity)
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            assertTrue(
                "Initial platform event batch must be attempted before navigating away",
                firstAttemptLatch.await(5, TimeUnit.SECONDS),
            )

            scenario.onActivity { activity ->
                activity.navigateToSecondFragment()
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()

            scenario.recreate()

            scenario.onActivity { secondActivity ->
                assertNotSame(firstActivityRef!!.get(), secondActivity)
                assertSame(
                    "ViewModelStore must survive configuration change",
                    firstStore,
                    secondActivity.viewModelStore,
                )
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()

            awaitGc(firstActivityRef!!)
            assertNull(
                "Rotated-out Activity must be garbage collected when rotated after navigating away from RoktLayout",
                firstActivityRef!!.get(),
            )

            failNextDelivery.set(false)
            scenario.onActivity { secondActivity ->
                secondActivity.removeLayoutFragmentWithoutReturning()
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()

            assertTrue(
                "Final platform event flush must be delivered when back-stack layout is removed after rotation",
                finalFlushLatch.await(5, TimeUnit.SECONDS),
            )
            assertTrue(
                "Final flush must deliver at least one platform event",
                deliveredAfterRemoval.isNotEmpty(),
            )
            assertEquals(
                "Back-stack layout must not be recomposed when removed without returning",
                1,
                RoktLayoutLeakTestActivity.layoutCreateViewCount.get(),
            )
        }
    }

    private fun attachRoktLayout(activity: RoktLayoutLeakTestActivity, strategy: ImageHandlingStrategy) {
        val capturedActivity = activity
        val config = RoktUxConfig.builder()
            .imageHandlingStrategy(strategy)
            .viewStateConfig(
                ViewStateConfig(
                    viewState = RoktViewState(
                        pluginId = "plugin-1",
                        customStates = emptyMap(),
                        offerCustomStates = emptyMap(),
                        offerIndex = 0,
                        pluginDismissed = false,
                    ),
                    viewStateChange = {
                        capturedActivity.hashCode()
                    },
                ),
            )
            .build()
        activity.setContent {
            RoktLayout(
                experienceResponse = experienceJson,
                location = "Location1",
                roktUxConfig = config,
                onUxEvent = {
                    capturedActivity.hashCode()
                },
                onPlatformEvent = {
                    capturedActivity.hashCode()
                },
            )
        }
    }

    private fun awaitGc(ref: WeakReference<*>) {
        repeat(60) {
            if (ref.get() == null) return
            Runtime.getRuntime().gc()
            System.runFinalization()
            Thread.sleep(50)
        }
    }
}
