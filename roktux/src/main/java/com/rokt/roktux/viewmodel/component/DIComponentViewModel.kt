package com.rokt.roktux.viewmodel.component

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import com.rokt.modelmapper.model.txn.SelectResponse
import com.rokt.roktux.RoktIntegrationConfig
import com.rokt.roktux.RoktViewState
import com.rokt.roktux.di.layout.LayoutComponent
import com.rokt.roktux.event.RoktPlatformEvent
import com.rokt.roktux.event.RoktPlatformEventsWrapper
import com.rokt.roktux.event.RoktUxEvent
import com.rokt.roktux.imagehandler.LayoutImageLoader
import com.rokt.roktux.logging.RoktUXLogger
import kotlinx.coroutines.CoroutineDispatcher
import java.lang.ref.WeakReference

internal class DIComponentViewModel(
    private val experienceResponse: String?,
    private val parsedExperienceResponse: SelectResponse?,
    private val location: String,
    private val startTimeStamp: Long,
    onUxEvent: (uxEvent: RoktUxEvent) -> Unit,
    onPlatformEvent: (platformEvents: RoktPlatformEventsWrapper) -> Unit,
    integrationConfig: RoktIntegrationConfig,
    onViewStateChange: (state: RoktViewState) -> Unit,
    private val imageLoader: LayoutImageLoader,
    private val currentOffer: Int,
    private val customStates: Map<String, Int>,
    private val offerCustomStates: Map<String, Map<String, Int>>,
    private val domainStates: Map<String, Int>,
    private val handleUrlByApp: Boolean,
    private val edgeToEdgeDisplay: Boolean,
    private val completedDevicePayCartItemIds: Set<String>,
    private val mainDispatcher: CoroutineDispatcher,
    private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private class ActivityBoundCallbacks(
        val ownerToken: Any?,
        val onUxEvent: (uxEvent: RoktUxEvent) -> Unit,
        val onPlatformEvent: (platformEvents: RoktPlatformEventsWrapper) -> Unit,
        val onViewStateChange: (state: RoktViewState) -> Unit,
    )

    private class PendingPlatformDelivery(
        val callback: (RoktPlatformEventsWrapper) -> Unit,
        val integration: RoktIntegrationConfig,
        val events: List<RoktPlatformEvent>,
    )

    private val callbackLock = Any()
    private var cleared = false
    private var isReplaying = false
    private var isDeliveringViewState = false
    private var latestIntegrationConfig: RoktIntegrationConfig = integrationConfig
    private var activityCallbacks: ActivityBoundCallbacks? = ActivityBoundCallbacks(
        ownerToken = null,
        onUxEvent = onUxEvent,
        onPlatformEvent = onPlatformEvent,
        onViewStateChange = onViewStateChange,
    )
    private var detachedPlatformEventRef: WeakReference<(RoktPlatformEventsWrapper) -> Unit> =
        WeakReference(onPlatformEvent)
    private var normalExitPlatformCallback: ((RoktPlatformEventsWrapper) -> Unit)? = null
    private val pendingUxEvents = ArrayDeque<RoktUxEvent>()
    private val pendingPlatformEvents = ArrayDeque<List<RoktPlatformEvent>>()
    private var viewStateSequence = 0L
    private var lastDeliveredViewStateSequence = 0L
    private var pendingViewState: Pair<Long, RoktViewState>? = null
    private var watchedOwnerToken: Any? = null
    private var activityDestroyUnregister: (() -> Unit)? = null

    val component = LayoutComponent(
        experienceResponse,
        parsedExperienceResponse,
        location,
        startTimeStamp,
        ::dispatchUxEvent,
        ::dispatchPlatformEvent,
        ::dispatchViewStateChange,
        imageLoader,
        handleUrlByApp,
        currentOffer,
        customStates,
        offerCustomStates,
        domainStates,
        edgeToEdgeDisplay,
        completedDevicePayCartItemIds,
        mainDispatcher,
        ioDispatcher,
    )

    @VisibleForTesting
    internal fun dispatchUxEvent(event: RoktUxEvent) {
        var dropped = false
        val target = synchronized(callbackLock) {
            val callbacks = activityCallbacks
            if (callbacks == null || isReplaying) {
                if (pendingUxEvents.size >= MAX_PENDING_UX_EVENTS) {
                    pendingUxEvents.removeFirst()
                    dropped = true
                }
                pendingUxEvents.addLast(event)
                null
            } else {
                callbacks.onUxEvent
            }
        }
        if (dropped) {
            RoktUXLogger.warning { "Dropped 1 buffered UX event because buffer reached cap ($MAX_PENDING_UX_EVENTS)" }
        }
        target?.invoke(event)
    }

    @VisibleForTesting
    internal fun dispatchPlatformEvent(events: List<RoktPlatformEvent>) {
        var dropped = false
        var droppedFinalFlush = false
        val target: Pair<(RoktPlatformEventsWrapper) -> Unit, RoktIntegrationConfig>? = synchronized(callbackLock) {
            val callbacks = activityCallbacks
            when {
                cleared -> {
                    val flushTarget = normalExitPlatformCallback ?: detachedPlatformEventRef.get()
                    if (flushTarget != null) {
                        flushTarget to latestIntegrationConfig
                    } else {
                        droppedFinalFlush = true
                        null
                    }
                }

                callbacks == null || isReplaying -> {
                    if (pendingPlatformEvents.size >= MAX_PENDING_PLATFORM_EVENTS) {
                        pendingPlatformEvents.removeFirst()
                        dropped = true
                    }
                    pendingPlatformEvents.addLast(events)
                    null
                }

                else -> {
                    callbacks.onPlatformEvent to latestIntegrationConfig
                }
            }
        }
        if (dropped) {
            RoktUXLogger.warning {
                "Dropped 1 buffered platform event batch because buffer reached cap ($MAX_PENDING_PLATFORM_EVENTS)"
            }
        }
        if (droppedFinalFlush) {
            RoktUXLogger.warning {
                "Dropped ${events.size} final-flush platform event(s) on ViewModel clear " +
                    "because no platform callback remained reachable"
            }
        }
        target?.let { (callback, integration) ->
            callback(RoktPlatformEventsWrapper(integration = integration, events = events))
        }
    }

    @VisibleForTesting
    internal fun dispatchViewStateChange(state: RoktViewState) {
        var nextDelivery: Pair<(RoktViewState) -> Unit, RoktViewState>? = synchronized(callbackLock) {
            val seq = ++viewStateSequence
            val callbacks = activityCallbacks
            if (callbacks == null || isReplaying || isDeliveringViewState) {
                pendingViewState = seq to state
                null
            } else {
                isDeliveringViewState = true
                lastDeliveredViewStateSequence = seq
                callbacks.onViewStateChange to state
            }
        }
        if (nextDelivery == null) return
        var holdsDeliveryFlag = true
        try {
            while (nextDelivery != null) {
                val (callback, currentState) = nextDelivery
                callback(currentState)
                nextDelivery = synchronized(callbackLock) {
                    val callbacks = activityCallbacks
                    val pending = pendingViewState
                    if (cleared || callbacks == null || isReplaying || pending == null) {
                        isDeliveringViewState = false
                        holdsDeliveryFlag = false
                        null
                    } else {
                        pendingViewState = null
                        val (seq, pendingState) = pending
                        if (seq > lastDeliveredViewStateSequence) {
                            lastDeliveredViewStateSequence = seq
                            callbacks.onViewStateChange to pendingState
                        } else {
                            isDeliveringViewState = false
                            holdsDeliveryFlag = false
                            null
                        }
                    }
                }
            }
        } finally {
            if (holdsDeliveryFlag) {
                synchronized(callbackLock) {
                    isDeliveringViewState = false
                }
            }
        }
    }

    fun updateCallbacks(
        ownerToken: Any,
        activity: Activity? = null,
        onUxEvent: (uxEvent: RoktUxEvent) -> Unit,
        onPlatformEvent: (platformEvents: RoktPlatformEventsWrapper) -> Unit,
        integrationConfig: RoktIntegrationConfig = latestIntegrationConfig,
        onViewStateChange: (state: RoktViewState) -> Unit,
    ) {
        val shouldStartReplay: Boolean
        val toUnregister: (() -> Unit)?
        val toRegister: Pair<Application, Application.ActivityLifecycleCallbacks>?
        synchronized(callbackLock) {
            activityCallbacks = ActivityBoundCallbacks(
                ownerToken = ownerToken,
                onUxEvent = onUxEvent,
                onPlatformEvent = onPlatformEvent,
                onViewStateChange = onViewStateChange,
            )
            latestIntegrationConfig = integrationConfig
            detachedPlatformEventRef = WeakReference(onPlatformEvent)
            val hasPending = pendingUxEvents.isNotEmpty() ||
                pendingPlatformEvents.isNotEmpty() ||
                pendingViewState != null
            if (!cleared && !isReplaying && hasPending) {
                isReplaying = true
                shouldStartReplay = true
            } else {
                shouldStartReplay = false
            }
            if (cleared || watchedOwnerToken === ownerToken) {
                toUnregister = null
                toRegister = null
            } else {
                toUnregister = activityDestroyUnregister
                activityDestroyUnregister = null
                watchedOwnerToken = ownerToken
                val application = activity?.application
                if (application != null) {
                    val activityRef = WeakReference(activity)
                    val lifecycleCallbacks = createActivityDestroyWatcher(ownerToken, activityRef)
                    activityDestroyUnregister = {
                        application.unregisterActivityLifecycleCallbacks(lifecycleCallbacks)
                    }
                    toRegister = application to lifecycleCallbacks
                } else {
                    toRegister = null
                }
            }
        }
        toUnregister?.invoke()
        toRegister?.let { (application, lifecycleCallbacks) ->
            application.registerActivityLifecycleCallbacks(lifecycleCallbacks)
        }
        if (shouldStartReplay) {
            drainPendingEvents()
        }
    }

    private fun drainPendingEvents() {
        var holdsReplayFlag = true
        try {
            while (true) {
                var nextUx: Pair<(RoktUxEvent) -> Unit, RoktUxEvent>? = null
                var nextPlatform: PendingPlatformDelivery? = null
                var nextViewState: Pair<(RoktViewState) -> Unit, RoktViewState>? = null

                synchronized(callbackLock) {
                    val callbacks = activityCallbacks
                    if (cleared || callbacks == null) {
                        isReplaying = false
                        holdsReplayFlag = false
                        return
                    }
                    when {
                        pendingUxEvents.isNotEmpty() -> {
                            nextUx = callbacks.onUxEvent to pendingUxEvents.removeFirst()
                        }

                        pendingPlatformEvents.isNotEmpty() -> {
                            nextPlatform = PendingPlatformDelivery(
                                callback = callbacks.onPlatformEvent,
                                integration = latestIntegrationConfig,
                                events = pendingPlatformEvents.removeFirst(),
                            )
                        }

                        pendingViewState != null && !isDeliveringViewState -> {
                            val (seq, state) = pendingViewState!!
                            pendingViewState = null
                            if (seq > lastDeliveredViewStateSequence) {
                                lastDeliveredViewStateSequence = seq
                                nextViewState = callbacks.onViewStateChange to state
                            }
                        }

                        else -> {
                            isReplaying = false
                            holdsReplayFlag = false
                            return
                        }
                    }
                }

                nextUx?.let { (callback, event) ->
                    try {
                        callback(event)
                    } catch (e: Exception) {
                        RoktUXLogger.error(error = e) { "Failed to replay buffered UX event" }
                    }
                }
                nextPlatform?.let { delivery ->
                    try {
                        delivery.callback(
                            RoktPlatformEventsWrapper(
                                integration = delivery.integration,
                                events = delivery.events,
                            ),
                        )
                    } catch (e: Exception) {
                        RoktUXLogger.error(error = e) { "Failed to replay buffered platform event batch" }
                    }
                }
                nextViewState?.let { (callback, state) ->
                    try {
                        callback(state)
                    } catch (e: Exception) {
                        RoktUXLogger.error(error = e) { "Failed to replay buffered view state" }
                    }
                }
            }
        } finally {
            if (holdsReplayFlag) {
                synchronized(callbackLock) {
                    isReplaying = false
                }
            }
        }
    }

    fun clearCallbacksForOwner(ownerToken: Any) {
        synchronized(callbackLock) {
            if (activityCallbacks?.ownerToken === ownerToken) {
                activityCallbacks = null
            }
        }
    }

    private fun createActivityDestroyWatcher(
        ownerToken: Any,
        activityRef: WeakReference<Activity>,
    ): Application.ActivityLifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) {
            if (activity !== activityRef.get()) return
            if (activity.isChangingConfigurations) {
                clearCallbacksForOwner(ownerToken)
            }
            unregisterWatcherIfOwner(ownerToken)
        }
    }

    private fun unregisterWatcherIfOwner(ownerToken: Any) {
        val toUnregister = synchronized(callbackLock) {
            if (watchedOwnerToken === ownerToken) {
                watchedOwnerToken = null
                activityDestroyUnregister.also { activityDestroyUnregister = null }
            } else {
                null
            }
        }
        toUnregister?.invoke()
    }

    override fun onCleared() {
        val droppedUxCount: Int
        val bufferedPlatformBatches: List<List<RoktPlatformEvent>>
        val flushCallback: ((RoktPlatformEventsWrapper) -> Unit)?
        val integration: RoktIntegrationConfig
        val toUnregister = synchronized(callbackLock) {
            cleared = true
            normalExitPlatformCallback = activityCallbacks?.onPlatformEvent
            activityCallbacks = null
            droppedUxCount = pendingUxEvents.size
            pendingUxEvents.clear()
            bufferedPlatformBatches = pendingPlatformEvents.toList().also { pendingPlatformEvents.clear() }
            flushCallback = normalExitPlatformCallback ?: detachedPlatformEventRef.get()
            integration = latestIntegrationConfig
            pendingViewState = null
            watchedOwnerToken = null
            activityDestroyUnregister.also { activityDestroyUnregister = null }
        }
        if (droppedUxCount > 0) {
            RoktUXLogger.warning { "Dropped $droppedUxCount buffered UX event(s) on ViewModel clear" }
        }
        if (bufferedPlatformBatches.isNotEmpty()) {
            if (flushCallback != null) {
                bufferedPlatformBatches.forEach { batch ->
                    try {
                        flushCallback(RoktPlatformEventsWrapper(integration = integration, events = batch))
                    } catch (e: Exception) {
                        RoktUXLogger.error(error = e) {
                            "Failed to deliver buffered platform event batch on ViewModel clear"
                        }
                    }
                }
            } else {
                RoktUXLogger.warning {
                    "Dropped ${bufferedPlatformBatches.size} buffered platform event batch(es) on ViewModel clear " +
                        "because no platform callback remained reachable"
                }
            }
        }
        toUnregister?.invoke()
        imageLoader.shutdown()
        super.onCleared()
    }

    internal companion object {
        internal const val MAX_PENDING_UX_EVENTS = 64
        internal const val MAX_PENDING_PLATFORM_EVENTS = 64
    }

    class DIComponentViewModelFactory(
        private val experienceResponse: String?,
        private val parsedExperienceResponse: SelectResponse?,
        private val location: String,
        private val startTimeStamp: Long,
        private val uxEvent: (uxEvent: RoktUxEvent) -> Unit,
        private val platformEvent: (platformEvents: RoktPlatformEventsWrapper) -> Unit,
        private val integrationConfig: RoktIntegrationConfig,
        private val viewStateChange: (state: RoktViewState) -> Unit,
        private val createImageLoader: () -> LayoutImageLoader,
        private val currentOffer: Int,
        private val customStates: Map<String, Int>,
        private val offerCustomStates: Map<String, Map<String, Int>>,
        private val domainStates: Map<String, Int>,
        private val handleUrlByApp: Boolean,
        private val edgeToEdgeDisplay: Boolean,
        private val completedDevicePayCartItemIds: Set<String>,
        private val mainDispatcher: CoroutineDispatcher,
        private val ioDispatcher: CoroutineDispatcher,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            if (modelClass.isAssignableFrom(DIComponentViewModel::class.java)) {
                return DIComponentViewModel(
                    experienceResponse = experienceResponse,
                    parsedExperienceResponse = parsedExperienceResponse,
                    location = location,
                    startTimeStamp = startTimeStamp,
                    onUxEvent = uxEvent,
                    onPlatformEvent = platformEvent,
                    integrationConfig = integrationConfig,
                    onViewStateChange = viewStateChange,
                    imageLoader = createImageLoader(),
                    currentOffer = currentOffer,
                    customStates = customStates,
                    offerCustomStates = offerCustomStates,
                    domainStates = domainStates,
                    handleUrlByApp = handleUrlByApp,
                    edgeToEdgeDisplay = edgeToEdgeDisplay,
                    completedDevicePayCartItemIds = completedDevicePayCartItemIds,
                    mainDispatcher = mainDispatcher,
                    ioDispatcher = ioDispatcher,
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel type")
        }
    }
}
