package com.rokt.roktux

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ColorImage
import coil3.ImageLoader
import coil3.test.FakeImageLoaderEngine
import com.rokt.core.composablescoped.ComposableScopedViewModelStoreOwnerHolder
import com.rokt.core.testutils.TestJsonLoader
import com.rokt.roktux.event.EventType
import com.rokt.roktux.event.RoktPlatformEvent
import com.rokt.roktux.event.RoktPlatformEventsWrapper
import com.rokt.roktux.event.RoktUxEvent
import com.rokt.roktux.imagehandler.ImageHandlingStrategy
import com.rokt.roktux.imagehandler.forLayoutImages
import com.rokt.roktux.logging.LogHandler
import com.rokt.roktux.logging.RoktUXLogLevel
import com.rokt.roktux.logging.RoktUXLogger
import com.rokt.roktux.viewmodel.component.DIComponentViewModel
import com.rokt.roktux.viewmodel.layout.LayoutViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoroutinesApi::class)
class RoktLayoutActivityLeakTest {

    @Test
    fun `rotated out Activity is garbage collected when recreated Activity recomposes RoktLayout`() {
        val experienceJson = TestJsonLoader.loadJsonFromAssetsDirectory(
            "Snapshot",
            "EmbeddedStretchSiblingAboveOneByOne.json",
        )
        val dispatcher = UnconfinedTestDispatcher()
        val testImageLoader = createTestImageLoader()
        val receivedContexts = mutableListOf<Context>()
        val strategy = object : ImageHandlingStrategy {
            override fun getImageLoader(context: Context): ImageLoader {
                receivedContexts.add(context)
                return testImageLoader
            }
        }

        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val firstViewModelStore = controller.get().viewModelStore
            val firstActivityRef = attachAndTrackActivity(
                activity = controller.get(),
                experienceJson = experienceJson,
                strategy = strategy,
                dispatcher = dispatcher,
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertEquals(1, receivedContexts.size)
            assertTrue(
                "ImageHandlingStrategy must receive Application context, not Activity",
                receivedContexts.single() is Application,
            )

            controller.configurationChange(rotatedConfiguration(controller.get().resources.configuration))
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            val secondActivity = controller.get()
            assertNotSame(firstActivityRef.get(), secondActivity)
            assertSame(
                "ViewModelStore must survive configuration change",
                firstViewModelStore,
                secondActivity.viewModelStore,
            )

            attachRoktLayout(
                activity = secondActivity,
                experienceJson = experienceJson,
                strategy = strategy,
                dispatcher = dispatcher,
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertEquals(
                "DIComponentViewModel must survive rotation without recreating the ImageLoader",
                1,
                receivedContexts.size,
            )

            awaitGc(firstActivityRef)
            assertNull(
                "Rotated-out Activity must not be retained by DIComponentViewModel across configuration changes",
                firstActivityRef.get(),
            )
        } finally {
            controller.pause().stop().destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            testImageLoader.shutdown()
        }
    }

    @Test
    fun `rotated out Activity is garbage collected when recreated Activity does not recompose RoktLayout`() {
        val experienceJson = TestJsonLoader.loadJsonFromAssetsDirectory(
            "Snapshot",
            "EmbeddedStretchSiblingAboveOneByOne.json",
        )
        val dispatcher = UnconfinedTestDispatcher()
        val testImageLoader = createTestImageLoader()
        val strategy = object : ImageHandlingStrategy {
            override fun getImageLoader(context: Context): ImageLoader = testImageLoader
        }

        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val firstViewModelStore = controller.get().viewModelStore
            val firstActivityRef = attachAndTrackActivity(
                activity = controller.get(),
                experienceJson = experienceJson,
                strategy = strategy,
                dispatcher = dispatcher,
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            controller.configurationChange(rotatedConfiguration(controller.get().resources.configuration))
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertSame(
                "ViewModelStore must survive configuration change",
                firstViewModelStore,
                controller.get().viewModelStore,
            )

            awaitGc(firstActivityRef)
            assertNull(
                "Rotated-out Activity must be released on configuration change even without recomposition",
                firstActivityRef.get(),
            )
        } finally {
            controller.pause().stop().destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            testImageLoader.shutdown()
        }
    }

    @Test
    fun `rotated out Activity is garbage collected after navigating away from RoktLayout then rotating`() {
        val experienceJson = TestJsonLoader.loadJsonFromAssetsDirectory(
            "Snapshot",
            "EmbeddedStretchSiblingAboveOneByOne.json",
        )
        val dispatcher = UnconfinedTestDispatcher()
        val testImageLoader = createTestImageLoader()
        val strategy = object : ImageHandlingStrategy {
            override fun getImageLoader(context: Context): ImageLoader = testImageLoader
        }

        BackStackLeakHostActivity.testExperienceJson = experienceJson
        BackStackLeakHostActivity.testImageStrategy = strategy
        BackStackLeakHostActivity.testDispatcher = dispatcher
        val controller = Robolectric.buildActivity(BackStackLeakHostActivity::class.java).setup()
        try {
            val firstViewModelStore = controller.get().viewModelStore
            controller.get().showLayoutFragment()
            val firstActivityRef = WeakReference(controller.get())
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            controller.get().navigateToSecondFragment()
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            controller.configurationChange(rotatedConfiguration(controller.get().resources.configuration))
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertSame(
                "ViewModelStore must survive configuration change",
                firstViewModelStore,
                controller.get().viewModelStore,
            )

            awaitGc(firstActivityRef)
            assertNull(
                "Rotated-out Activity must be released when rotated after navigating away from RoktLayout",
                firstActivityRef.get(),
            )
        } finally {
            BackStackLeakHostActivity.clearTestConfig()
            controller.pause().stop().destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            testImageLoader.shutdown()
        }
    }

    @Test
    fun `final platform event flush is delivered when back stack layout is removed after rotation`() {
        val experienceJson = TestJsonLoader.loadJsonFromAssetsDirectory(
            "Snapshot",
            "EmbeddedStretchSiblingAboveOneByOne.json",
        )
        val dispatcher = UnconfinedTestDispatcher()
        val testImageLoader = createTestImageLoader()
        val strategy = object : ImageHandlingStrategy {
            override fun getImageLoader(context: Context): ImageLoader = testImageLoader
        }
        val failNextDelivery = AtomicBoolean(true)
        val firstAttemptLatch = CountDownLatch(1)
        val finalFlushCount = AtomicInteger(0)
        val failedBatchEvents = CopyOnWriteArrayList<RoktPlatformEvent>()
        val deliveredAfterRemoval = CopyOnWriteArrayList<RoktPlatformEvent>()

        BackStackLeakHostActivity.testExperienceJson = experienceJson
        BackStackLeakHostActivity.testImageStrategy = strategy
        BackStackLeakHostActivity.testDispatcher = dispatcher
        BackStackLeakHostActivity.captureActivityInPlatformEvent = false
        BackStackLeakHostActivity.testPlatformEventHandler = { wrapper ->
            if (failNextDelivery.get()) {
                failedBatchEvents.addAll(wrapper.events)
                firstAttemptLatch.countDown()
                throw IllegalStateException("Simulated transient delivery failure")
            } else {
                finalFlushCount.incrementAndGet()
                deliveredAfterRemoval.addAll(wrapper.events)
            }
        }

        try {
            val controller = Robolectric.buildActivity(BackStackLeakHostActivity::class.java).setup()
            try {
                val firstViewModelStore = controller.get().viewModelStore
                controller.get().showLayoutFragmentOnBackStack()
                val firstActivityRef = WeakReference(controller.get())
                for (attempt in 0 until 100) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    if (firstAttemptLatch.count == 0L) break
                    Thread.sleep(20)
                }
                assertTrue(
                    "Initial platform event batch must be attempted before navigating away",
                    firstAttemptLatch.count == 0L,
                )
                assertTrue(
                    "Initial failed batch must contain at least one platform event",
                    failedBatchEvents.isNotEmpty(),
                )

                controller.get().navigateToSecondFragment()
                Shadows.shadowOf(Looper.getMainLooper()).idle()

                controller.configurationChange(rotatedConfiguration(controller.get().resources.configuration))
                Shadows.shadowOf(Looper.getMainLooper()).idle()

                val secondActivity = controller.get()
                assertNotSame(firstActivityRef.get(), secondActivity)
                assertSame(
                    "ViewModelStore must survive configuration change",
                    firstViewModelStore,
                    secondActivity.viewModelStore,
                )

                awaitGc(firstActivityRef)
                assertNull(
                    "Rotated-out Activity must be released when rotated after navigating away from RoktLayout",
                    firstActivityRef.get(),
                )

                // Settle any main-looper work queued by rotation before enabling delivery and popping.
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                assertTrue(
                    "Layout back-stack entry must still exist after rotation",
                    secondActivity.hasLayoutBackStackEntry(),
                )
                val layoutFragment = secondActivity.findLayoutFragment()
                assertNotNull(
                    "Back-stack layout fragment must still exist after rotation",
                    layoutFragment,
                )
                val layoutViewModel = findExistingLayoutViewModel(requireNotNull(layoutFragment))
                val eventCollectorJob = layoutViewModel.eventCollectorJob
                assertTrue(
                    "Event collector must remain active after rotation while layout is on back stack",
                    eventCollectorJob.isActive,
                )
                assertEquals(
                    "No final flush may be delivered before back-stack removal",
                    0,
                    finalFlushCount.get(),
                )

                val collectorCompletedLatch = CountDownLatch(1)
                eventCollectorJob.invokeOnCompletion { collectorCompletedLatch.countDown() }

                failNextDelivery.set(false)
                assertTrue(
                    "Removing back-stack layout entry must succeed",
                    secondActivity.removeLayoutFragmentWithoutReturning(),
                )
                assertFalse(
                    "Layout back-stack entry must be gone after removal",
                    secondActivity.hasLayoutBackStackEntry(),
                )
                for (attempt in 0 until 250) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    if (collectorCompletedLatch.count == 0L) break
                    Thread.sleep(20)
                }
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                assertTrue(
                    "Event collector cancellation and final flush must finish after back-stack removal",
                    collectorCompletedLatch.count == 0L,
                )
                assertTrue(
                    "Event collector job must be cancelled after back-stack removal",
                    eventCollectorJob.isCancelled,
                )

                assertEquals(
                    "Final platform event flush must reach the platform callback exactly once",
                    1,
                    finalFlushCount.get(),
                )
                assertEquals(
                    "Final flush must deliver the exact events from the failed batch",
                    failedBatchEvents,
                    deliveredAfterRemoval,
                )
                assertEquals(
                    "Back-stack layout must not be recomposed when removed without returning",
                    1,
                    BackStackLeakHostActivity.layoutCreateViewCount.get(),
                )
            } finally {
                controller.pause().stop().destroy()
            }
        } finally {
            BackStackLeakHostActivity.clearTestConfig()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            testImageLoader.shutdown()
        }
    }

    @Test
    fun `updateCallbacks catches exceptions per replayed item and replays buffered platform events`() {
        val dispatcher = UnconfinedTestDispatcher()
        val testImageLoader = createTestImageLoader()
        val viewModelStore = ViewModelStore()
        try {
            val viewModel = createViewModel(viewModelStore, testImageLoader, dispatcher)
            val ownerToken = Any()
            val initialPlatformBatches = mutableListOf<String>()
            viewModel.updateCallbacks(
                ownerToken = ownerToken,
                onUxEvent = {},
                onPlatformEvent = { wrapper -> initialPlatformBatches.add(wrapper.events.single().sessionId) },
                onViewStateChange = {},
            )
            viewModel.clearCallbacksForOwner(ownerToken)

            viewModel.dispatchUxEvent(RoktUxEvent.OfferEngagement("ux-1"))
            viewModel.dispatchUxEvent(RoktUxEvent.OfferEngagement("ux-2"))
            val batch1 = listOf(RoktPlatformEvent(EventType.SignalImpression, "session-1"))
            val batch2 = listOf(RoktPlatformEvent(EventType.SignalImpression, "session-2"))
            viewModel.dispatchPlatformEvent(batch1)
            viewModel.dispatchPlatformEvent(batch2)
            val expectedState = RoktViewState(
                pluginId = "plugin-1",
                customStates = emptyMap(),
                offerCustomStates = emptyMap(),
                offerIndex = 1,
                pluginDismissed = false,
            )
            viewModel.dispatchViewStateChange(expectedState)

            assertTrue(
                "Platform events must buffer while detached so Activity-bound callbacks are not invoked after rotation",
                initialPlatformBatches.isEmpty(),
            )

            val deliveredUx = mutableListOf<String>()
            val deliveredReboundBatches = mutableListOf<String>()
            val deliveredStates = mutableListOf<RoktViewState>()

            viewModel.updateCallbacks(
                ownerToken = Any(),
                onUxEvent = { event ->
                    val id = (event as RoktUxEvent.OfferEngagement).layoutId
                    deliveredUx.add(id)
                    if (id == "ux-1") error("boom ux")
                },
                onPlatformEvent = { wrapper ->
                    val id = wrapper.events.single().sessionId
                    deliveredReboundBatches.add(id)
                    if (id == "session-1") error("boom platform")
                },
                onViewStateChange = { state ->
                    deliveredStates.add(state)
                    error("boom state")
                },
            )

            assertEquals(listOf("ux-1", "ux-2"), deliveredUx)
            assertEquals(listOf("session-1", "session-2"), deliveredReboundBatches)
            assertEquals(listOf(expectedState), deliveredStates)

            val batch3 = listOf(RoktPlatformEvent(EventType.SignalImpression, "session-3"))
            viewModel.dispatchPlatformEvent(batch3)
            assertEquals(listOf("session-1", "session-2", "session-3"), deliveredReboundBatches)
        } finally {
            viewModelStore.clear()
            testImageLoader.shutdown()
        }
    }

    @Test
    fun `pending buffers stay capped with warning logs and deliver final flush when callback stays reachable`() {
        val dispatcher = UnconfinedTestDispatcher()
        val testImageLoader = createTestImageLoader()
        val viewModelStore = ViewModelStore()
        val previousLogLevel = RoktUXLogger.logLevel
        val previousHandler = RoktUXLogger.handler
        val warnings = mutableListOf<String>()
        RoktUXLogger.logLevel = RoktUXLogLevel.WARNING
        RoktUXLogger.handler = LogHandler { level, _, message, _ ->
            if (level == RoktUXLogLevel.WARNING) {
                warnings.add(message)
            }
        }
        try {
            val viewModel = createViewModel(viewModelStore, testImageLoader, dispatcher)
            val ownerToken = Any()
            val deliveredPlatformBatches = mutableListOf<String>()
            val retainedHandler: (RoktPlatformEventsWrapper) -> Unit = { wrapper ->
                deliveredPlatformBatches.add(wrapper.events.single().sessionId)
            }
            viewModel.updateCallbacks(
                ownerToken = ownerToken,
                onUxEvent = {},
                onPlatformEvent = retainedHandler,
                onViewStateChange = {},
            )
            viewModel.clearCallbacksForOwner(ownerToken)

            val uxTotal = DIComponentViewModel.MAX_PENDING_UX_EVENTS + 10
            repeat(uxTotal) { index ->
                viewModel.dispatchUxEvent(RoktUxEvent.OfferEngagement("ux-$index"))
            }
            val batchTotal = DIComponentViewModel.MAX_PENDING_PLATFORM_EVENTS + 10
            repeat(batchTotal) { index ->
                viewModel.dispatchPlatformEvent(
                    listOf(RoktPlatformEvent(EventType.SignalImpression, "session-$index")),
                )
            }

            assertTrue(deliveredPlatformBatches.isEmpty())
            assertEquals(10, warnings.count { it.contains("Dropped 1 buffered UX event") })
            assertEquals(10, warnings.count { it.contains("Dropped 1 buffered platform event batch") })

            val replayedUx = mutableListOf<String>()
            viewModel.updateCallbacks(
                ownerToken = Any(),
                onUxEvent = { event -> replayedUx.add((event as RoktUxEvent.OfferEngagement).layoutId) },
                onPlatformEvent = retainedHandler,
                onViewStateChange = {},
            )

            assertEquals(DIComponentViewModel.MAX_PENDING_UX_EVENTS, replayedUx.size)
            assertEquals("ux-10", replayedUx.first())
            assertEquals("ux-${uxTotal - 1}", replayedUx.last())
            assertEquals(DIComponentViewModel.MAX_PENDING_PLATFORM_EVENTS, deliveredPlatformBatches.size)
            assertEquals("session-10", deliveredPlatformBatches.first())
            assertEquals("session-${batchTotal - 1}", deliveredPlatformBatches.last())

            // Buffer UX and platform events again and clear the ViewModel without rebinding;
            // verify warning count for UX and delivery of buffered + final flush for a strongly reachable callback.
            val secondOwner = Any()
            viewModel.updateCallbacks(
                ownerToken = secondOwner,
                onUxEvent = {},
                onPlatformEvent = retainedHandler,
                onViewStateChange = {},
            )
            viewModel.clearCallbacksForOwner(secondOwner)
            viewModel.dispatchUxEvent(RoktUxEvent.OfferEngagement("ux-orphan-1"))
            viewModel.dispatchUxEvent(RoktUxEvent.OfferEngagement("ux-orphan-2"))
            viewModel.dispatchPlatformEvent(
                listOf(RoktPlatformEvent(EventType.SignalImpression, "session-buffered-clear")),
            )

            viewModelStore.clear()
            assertTrue(
                "Clearing ViewModel with buffered UX events must log a warning with the dropped count",
                warnings.any { it.contains("Dropped 2 buffered UX event(s) on ViewModel clear") },
            )
            assertEquals("session-buffered-clear", deliveredPlatformBatches.last())

            val finalBatch = listOf(RoktPlatformEvent(EventType.SignalImpression, "session-final-flush"))
            viewModel.dispatchPlatformEvent(finalBatch)
            assertEquals("session-final-flush", deliveredPlatformBatches.last())
        } finally {
            viewModelStore.clear()
            RoktUXLogger.logLevel = previousLogLevel
            RoktUXLogger.handler = previousHandler
            testImageLoader.shutdown()
        }
    }

    @Test
    fun `replayed view state snapshot does not overwrite newer concurrent or reentrant view state`() {
        val dispatcher = UnconfinedTestDispatcher()
        val testImageLoader = createTestImageLoader()
        val viewModelStore = ViewModelStore()
        try {
            val viewModel = createViewModel(viewModelStore, testImageLoader, dispatcher)
            val ownerToken = Any()
            viewModel.updateCallbacks(
                ownerToken = ownerToken,
                onUxEvent = {},
                onPlatformEvent = {},
                onViewStateChange = {},
            )
            viewModel.clearCallbacksForOwner(ownerToken)

            val staleState = RoktViewState(
                pluginId = "plugin-1",
                customStates = emptyMap(),
                offerCustomStates = emptyMap(),
                offerIndex = 0,
                pluginDismissed = false,
            )
            val concurrentNewerState = RoktViewState(
                pluginId = "plugin-1",
                customStates = emptyMap(),
                offerCustomStates = emptyMap(),
                offerIndex = 1,
                pluginDismissed = false,
            )
            val reentrantNewestState = RoktViewState(
                pluginId = "plugin-1",
                customStates = emptyMap(),
                offerCustomStates = emptyMap(),
                offerIndex = 2,
                pluginDismissed = true,
            )

            viewModel.dispatchUxEvent(RoktUxEvent.OfferEngagement("ux-pause-concurrent"))
            viewModel.dispatchUxEvent(RoktUxEvent.OfferEngagement("ux-reentrant"))
            viewModel.dispatchViewStateChange(staleState)

            val uxReplayPaused = CountDownLatch(1)
            val concurrentDispatched = CountDownLatch(1)
            val deliveredStates = CopyOnWriteArrayList<RoktViewState>()

            val backgroundThread = Thread {
                assertTrue(uxReplayPaused.await(5, TimeUnit.SECONDS))
                viewModel.dispatchViewStateChange(concurrentNewerState)
                concurrentDispatched.countDown()
            }
            backgroundThread.start()

            viewModel.updateCallbacks(
                ownerToken = Any(),
                onUxEvent = { event ->
                    when ((event as RoktUxEvent.OfferEngagement).layoutId) {
                        "ux-pause-concurrent" -> {
                            uxReplayPaused.countDown()
                            assertTrue(concurrentDispatched.await(5, TimeUnit.SECONDS))
                        }

                        "ux-reentrant" -> {
                            viewModel.dispatchViewStateChange(reentrantNewestState)
                        }
                    }
                },
                onPlatformEvent = {},
                onViewStateChange = { state ->
                    deliveredStates.add(state)
                },
            )
            backgroundThread.join(5000)

            assertEquals(
                "Stale buffered view state must never overwrite newer concurrent or reentrant states",
                listOf(reentrantNewestState),
                deliveredStates,
            )
        } finally {
            viewModelStore.clear()
            testImageLoader.shutdown()
        }
    }

    @Test
    fun `platform event integration metadata uses rendering Activity locale instead of application locale`() {
        val experienceJson = TestJsonLoader.loadJsonFromAssetsDirectory(
            "Snapshot",
            "EmbeddedStretchSiblingAboveOneByOne.json",
        )
        val dispatcher = UnconfinedTestDispatcher()
        val testImageLoader = createTestImageLoader()
        val strategy = object : ImageHandlingStrategy {
            override fun getImageLoader(context: Context): ImageLoader = testImageLoader
        }
        val appLocale = RoktUx.getIntegrationConfig(RuntimeEnvironment.getApplication()).deviceLocale
        assertNotEquals(
            "Test requires Application locale to differ from Activity override locale",
            Locale.JAPAN.toString(),
            appLocale,
        )

        val receivedWrappers = CopyOnWriteArrayList<RoktPlatformEventsWrapper>()
        val controller = Robolectric.buildActivity(LocalizedHostActivity::class.java).setup()
        try {
            val activity = controller.get()
            val config = RoktUxConfig.builder()
                .imageHandlingStrategy(strategy)
                .build()
            activity.setContent {
                RoktLayout(
                    experienceResponse = experienceJson,
                    parsedExperienceResponse = null,
                    location = "Location1",
                    roktUxConfig = config,
                    mainDispatcher = dispatcher,
                    ioDispatcher = dispatcher,
                    onUxEvent = {},
                    onPlatformEvent = { wrapper ->
                        receivedWrappers.add(wrapper)
                    },
                )
            }
            for (attempt in 0 until 100) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                if (receivedWrappers.isNotEmpty()) break
                Thread.sleep(20)
            }

            assertTrue("Expected at least one platform event batch to be emitted", receivedWrappers.isNotEmpty())
            assertEquals(
                "Platform event integration metadata must preserve the rendering Activity's locale",
                Locale.JAPAN.toString(),
                receivedWrappers.first().integration.deviceLocale,
            )
        } finally {
            controller.pause().stop().destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            testImageLoader.shutdown()
        }
    }

    @Test
    fun `clearing ViewModel after rotation logs warning when Activity-bound platform callback was collected`() {
        val dispatcher = UnconfinedTestDispatcher()
        val testImageLoader = createTestImageLoader()
        val viewModelStore = ViewModelStore()
        val previousLogLevel = RoktUXLogger.logLevel
        val previousHandler = RoktUXLogger.handler
        val warnings = mutableListOf<String>()
        RoktUXLogger.logLevel = RoktUXLogLevel.WARNING
        RoktUXLogger.handler = LogHandler { level, _, message, _ ->
            if (level == RoktUXLogLevel.WARNING) {
                warnings.add(message)
            }
        }
        try {
            val viewModel = createViewModel(viewModelStore, testImageLoader, dispatcher)
            val ownerToken = Any()
            var ephemeralAnchor: Any? = Any()
            val anchorRef = WeakReference(ephemeralAnchor)
            fun bindEphemeralCallback(anchor: Any) {
                viewModel.updateCallbacks(
                    ownerToken = ownerToken,
                    onUxEvent = {},
                    onPlatformEvent = { anchor.hashCode() },
                    onViewStateChange = {},
                )
            }
            bindEphemeralCallback(ephemeralAnchor!!)
            ephemeralAnchor = null

            viewModel.clearCallbacksForOwner(ownerToken)
            awaitGc(anchorRef)
            assertNull(
                "Activity-bound platform callback closure must be garbage collected after clearCallbacksForOwner",
                anchorRef.get(),
            )

            viewModel.dispatchPlatformEvent(listOf(RoktPlatformEvent(EventType.SignalImpression, "session-lost-1")))
            viewModelStore.clear()
            viewModel.dispatchPlatformEvent(listOf(RoktPlatformEvent(EventType.SignalImpression, "session-lost-2")))

            assertTrue(
                "Clearing ViewModel with unreachable callback must log dropped buffered platform batch count",
                warnings.any { it.contains("Dropped 1 buffered platform event batch(es) on ViewModel clear") },
            )
            assertTrue(
                "Final flush with unreachable callback must log dropped platform event count",
                warnings.any { it.contains("Dropped 1 final-flush platform event(s) on ViewModel clear") },
            )
        } finally {
            viewModelStore.clear()
            RoktUXLogger.logLevel = previousLogLevel
            RoktUXLogger.handler = previousHandler
            testImageLoader.shutdown()
        }
    }

    private fun createViewModel(
        viewModelStore: ViewModelStore,
        imageLoader: ImageLoader,
        dispatcher: CoroutineDispatcher,
    ): DIComponentViewModel {
        val factory = DIComponentViewModel.DIComponentViewModelFactory(
            experienceResponse = null,
            parsedExperienceResponse = null,
            location = "Location1",
            startTimeStamp = 0L,
            uxEvent = {},
            platformEvent = {},
            integrationConfig = RoktUx.getIntegrationConfig(RuntimeEnvironment.getApplication()),
            viewStateChange = {},
            createImageLoader = { imageLoader.forLayoutImages(RuntimeEnvironment.getApplication()) },
            currentOffer = 0,
            customStates = emptyMap(),
            offerCustomStates = emptyMap(),
            domainStates = emptyMap(),
            handleUrlByApp = false,
            edgeToEdgeDisplay = false,
            completedDevicePayCartItemIds = emptySet(),
            mainDispatcher = dispatcher,
            ioDispatcher = dispatcher,
        )
        return ViewModelProvider(viewModelStore, factory)[DIComponentViewModel::class.java]
    }

    private fun attachAndTrackActivity(
        activity: ComponentActivity,
        experienceJson: String,
        strategy: ImageHandlingStrategy,
        dispatcher: CoroutineDispatcher,
    ): WeakReference<ComponentActivity> {
        attachRoktLayout(
            activity = activity,
            experienceJson = experienceJson,
            strategy = strategy,
            dispatcher = dispatcher,
        )
        return WeakReference(activity)
    }

    private fun attachRoktLayout(
        activity: ComponentActivity,
        experienceJson: String,
        strategy: ImageHandlingStrategy,
        dispatcher: CoroutineDispatcher,
    ) {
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
                parsedExperienceResponse = null,
                location = "Location1",
                roktUxConfig = config,
                mainDispatcher = dispatcher,
                ioDispatcher = dispatcher,
                onUxEvent = {
                    capturedActivity.hashCode()
                },
                onPlatformEvent = {
                    capturedActivity.hashCode()
                },
            )
        }
    }

    private fun createTestImageLoader(): ImageLoader {
        val engine = FakeImageLoaderEngine.Builder()
            .default(ColorImage(Color.RED))
            .build()
        return ImageLoader.Builder(RuntimeEnvironment.getApplication())
            .components { add(engine) }
            .build()
    }

    private fun rotatedConfiguration(current: Configuration): Configuration = Configuration(current).apply {
        orientation = if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
            Configuration.ORIENTATION_PORTRAIT
        } else {
            Configuration.ORIENTATION_LANDSCAPE
        }
    }

    private class StaticViewModelStoreOwner(override val viewModelStore: ViewModelStore) : ViewModelStoreOwner

    private fun findExistingLayoutViewModel(owner: ViewModelStoreOwner): LayoutViewModel {
        val existingOnlyFactory = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val message = "Expected existing ${modelClass.simpleName} in ViewModelStore"
                throw AssertionError(message)
            }
        }
        val holderClass = ComposableScopedViewModelStoreOwnerHolder::class.java
        val outerHolder = ViewModelProvider(owner, existingOnlyFactory)[holderClass]
        val diOwner = StaticViewModelStoreOwner(outerHolder.heldViewModelStores().single())
        val innerHolder = ViewModelProvider(diOwner, existingOnlyFactory)[holderClass]
        val layoutOwner = StaticViewModelStoreOwner(innerHolder.heldViewModelStores().single())
        return ViewModelProvider(layoutOwner, existingOnlyFactory)[LayoutViewModel::class.java]
    }

    private fun awaitGc(ref: WeakReference<*>) {
        repeat(50) {
            if (ref.get() == null) return
            Runtime.getRuntime().gc()
            System.runFinalization()
            Thread.sleep(50)
        }
    }

    class LocalizedHostActivity : ComponentActivity() {
        override fun attachBaseContext(newBase: Context) {
            val localizedConfig = Configuration(newBase.resources.configuration).apply {
                setLocale(Locale.JAPAN)
            }
            super.attachBaseContext(newBase.createConfigurationContext(localizedConfig))
        }
    }

    class BackStackLeakHostActivity : FragmentActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            setContentView(FrameLayout(this).apply { id = CONTAINER_ID })
        }

        fun showLayoutFragment() {
            supportFragmentManager.beginTransaction()
                .replace(CONTAINER_ID, LayoutHostFragment())
                .commitNow()
        }

        fun showLayoutFragmentOnBackStack() {
            supportFragmentManager.beginTransaction()
                .replace(CONTAINER_ID, LayoutHostFragment(), LAYOUT_FRAGMENT_TAG)
                .addToBackStack(LAYOUT_BACK_STACK_NAME)
                .commit()
            supportFragmentManager.executePendingTransactions()
        }

        fun hasLayoutBackStackEntry(): Boolean {
            val fm = supportFragmentManager
            for (index in 0 until fm.backStackEntryCount) {
                if (fm.getBackStackEntryAt(index).name == LAYOUT_BACK_STACK_NAME) return true
            }
            return false
        }

        fun findLayoutFragment(): Fragment? = supportFragmentManager.findFragmentByTag(LAYOUT_FRAGMENT_TAG)

        fun navigateToSecondFragment() {
            supportFragmentManager.beginTransaction()
                .replace(CONTAINER_ID, SecondScreenFragment())
                .addToBackStack("second-screen")
                .commit()
            supportFragmentManager.executePendingTransactions()
        }

        fun removeLayoutFragmentWithoutReturning(): Boolean {
            val flags = FragmentManager.POP_BACK_STACK_INCLUSIVE
            return supportFragmentManager.popBackStackImmediate(LAYOUT_BACK_STACK_NAME, flags)
        }

        class LayoutHostFragment : Fragment() {
            override fun onCreateView(
                inflater: LayoutInflater,
                container: ViewGroup?,
                savedInstanceState: Bundle?,
            ): View {
                layoutCreateViewCount.incrementAndGet()
                val capturedActivity = requireActivity()
                val experienceJson = testExperienceJson.orEmpty()
                val strategy = requireNotNull(testImageStrategy)
                val dispatcher = requireNotNull(testDispatcher)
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
                val platformEventCallback: (RoktPlatformEventsWrapper) -> Unit = if (captureActivityInPlatformEvent) {
                    { events ->
                        capturedActivity.hashCode()
                        testPlatformEventHandler?.invoke(events)
                    }
                } else {
                    retainedPlatformEventCallback
                }
                return ComposeView(requireContext()).apply {
                    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                    setContent {
                        RoktLayout(
                            experienceResponse = experienceJson,
                            parsedExperienceResponse = null,
                            location = "Location1",
                            roktUxConfig = config,
                            mainDispatcher = dispatcher,
                            ioDispatcher = dispatcher,
                            onUxEvent = {
                                capturedActivity.hashCode()
                            },
                            onPlatformEvent = platformEventCallback,
                        )
                    }
                }
            }
        }

        class SecondScreenFragment : Fragment() {
            override fun onCreateView(
                inflater: LayoutInflater,
                container: ViewGroup?,
                savedInstanceState: Bundle?,
            ): View = FrameLayout(requireContext())
        }

        companion object {
            const val CONTAINER_ID = 0x524F4B55
            const val LAYOUT_BACK_STACK_NAME = "layout-screen"
            const val LAYOUT_FRAGMENT_TAG = "layout-fragment"

            @Volatile
            var testExperienceJson: String? = null

            @Volatile
            var testImageStrategy: ImageHandlingStrategy? = null

            @Volatile
            var testDispatcher: CoroutineDispatcher? = null

            @Volatile
            var testPlatformEventHandler: ((RoktPlatformEventsWrapper) -> Unit)? = null

            val retainedPlatformEventCallback: (RoktPlatformEventsWrapper) -> Unit = { events ->
                testPlatformEventHandler?.invoke(events)
            }

            @Volatile
            var captureActivityInPlatformEvent: Boolean = true

            val layoutCreateViewCount = AtomicInteger(0)

            fun clearTestConfig() {
                testExperienceJson = null
                testImageStrategy = null
                testDispatcher = null
                testPlatformEventHandler = null
                captureActivityInPlatformEvent = true
                layoutCreateViewCount.set(0)
            }
        }
    }
}
