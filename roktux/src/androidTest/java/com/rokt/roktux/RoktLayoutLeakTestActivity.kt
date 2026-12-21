package com.rokt.roktux

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import com.rokt.roktux.event.RoktPlatformEventsWrapper
import com.rokt.roktux.imagehandler.ImageHandlingStrategy
import java.util.concurrent.atomic.AtomicInteger

class RoktLayoutLeakTestActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(this).apply {
            id = CONTAINER_ID
        }
        setContentView(container)
    }

    fun showLayoutFragment() {
        supportFragmentManager.beginTransaction()
            .replace(CONTAINER_ID, LayoutHostFragment())
            .commitNow()
    }

    fun showLayoutFragmentOnBackStack() {
        supportFragmentManager.beginTransaction()
            .replace(CONTAINER_ID, LayoutHostFragment())
            .addToBackStack(LAYOUT_BACK_STACK_NAME)
            .commit()
        supportFragmentManager.executePendingTransactions()
    }

    fun navigateToSecondFragment() {
        supportFragmentManager.beginTransaction()
            .replace(CONTAINER_ID, SecondScreenFragment())
            .addToBackStack("second-screen")
            .commit()
        supportFragmentManager.executePendingTransactions()
    }

    fun removeLayoutFragmentWithoutReturning() {
        supportFragmentManager.popBackStackImmediate(
            LAYOUT_BACK_STACK_NAME,
            FragmentManager.POP_BACK_STACK_INCLUSIVE,
        )
    }

    class LayoutHostFragment : Fragment() {
        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
            layoutCreateViewCount.incrementAndGet()
            val capturedActivity = requireActivity()
            val experienceJson = checkNotNull(testExperienceJson) { "testExperienceJson must be configured" }
            val strategy = checkNotNull(testImageStrategy) { "testImageStrategy must be configured" }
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
                        location = "Location1",
                        roktUxConfig = config,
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
        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
            FrameLayout(requireContext())
    }

    companion object {
        const val CONTAINER_ID = 0x524F4B54
        const val LAYOUT_BACK_STACK_NAME = "layout-screen"

        @Volatile
        var testExperienceJson: String? = null

        @Volatile
        var testImageStrategy: ImageHandlingStrategy? = null

        @Volatile
        var testPlatformEventHandler: ((RoktPlatformEventsWrapper) -> Unit)? = null

        val retainedPlatformEventCallback: (RoktPlatformEventsWrapper) -> Unit = { events ->
            testPlatformEventHandler?.invoke(events)
        }

        @Volatile
        var captureActivityInPlatformEvent: Boolean = false

        val layoutCreateViewCount = AtomicInteger(0)

        fun clearTestConfig() {
            testExperienceJson = null
            testImageStrategy = null
            testPlatformEventHandler = null
            captureActivityInPlatformEvent = false
            layoutCreateViewCount.set(0)
        }
    }
}
