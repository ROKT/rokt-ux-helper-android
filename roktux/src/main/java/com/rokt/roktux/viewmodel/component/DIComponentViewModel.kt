package com.rokt.roktux.viewmodel.component

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import com.rokt.modelmapper.model.txn.SelectResponse
import com.rokt.roktux.RoktViewState
import com.rokt.roktux.di.layout.LayoutComponent
import com.rokt.roktux.event.RoktPlatformEvent
import com.rokt.roktux.event.RoktUxEvent
import com.rokt.roktux.imagehandler.LayoutImageLoader
import kotlinx.coroutines.CoroutineDispatcher

internal class DIComponentViewModel(
    private val experienceResponse: String?,
    private val parsedExperienceResponse: SelectResponse?,
    private val location: String,
    private val startTimeStamp: Long,
    private val onUxEvent: (uxEvent: RoktUxEvent) -> Unit,
    private val onPlatformEvent: (platformEvents: List<RoktPlatformEvent>) -> Unit,
    private val onViewStateChange: (state: RoktViewState) -> Unit,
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

    val component = LayoutComponent(
        experienceResponse,
        parsedExperienceResponse,
        location,
        startTimeStamp,
        onUxEvent,
        onPlatformEvent,
        onViewStateChange,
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

    override fun onCleared() {
        imageLoader.shutdown()
        super.onCleared()
    }

    class DIComponentViewModelFactory(
        private val experienceResponse: String?,
        private val parsedExperienceResponse: SelectResponse?,
        private val location: String,
        private val startTimeStamp: Long,
        private val uxEvent: (uxEvent: RoktUxEvent) -> Unit,
        private val platformEvent: (platformEvents: List<RoktPlatformEvent>) -> Unit,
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
