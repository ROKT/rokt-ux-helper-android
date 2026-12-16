package com.rokt.roktux.di.layout

import coil3.ImageLoader
import com.rokt.core.di.Module
import com.rokt.modelmapper.data.DataBinding
import com.rokt.modelmapper.data.DataBindingImpl
import com.rokt.modelmapper.mappers.ExperienceModelMapperImpl
import com.rokt.modelmapper.mappers.ModelMapper
import com.rokt.modelmapper.model.txn.SelectResponse
import com.rokt.roktux.RoktViewState
import com.rokt.roktux.component.LayoutUiModelFactory
import com.rokt.roktux.event.RoktPlatformEvent
import com.rokt.roktux.event.RoktUxEvent
import com.rokt.roktux.imagehandler.DecodedImageBudget
import com.rokt.roktux.validation.ValidationCoordinator
import com.rokt.roktux.viewmodel.layout.LayoutViewModel
import kotlinx.coroutines.CoroutineDispatcher

internal class LayoutModule(
    private val experience: String?,
    private val parsedExperience: SelectResponse?,
    private val location: String,
    private val startTimeStamp: Long,
    private val uxEvent: (uxEvent: RoktUxEvent) -> Unit,
    private val platformEvent: (platformEvents: List<RoktPlatformEvent>) -> Unit,
    private val viewStateChange: (state: RoktViewState) -> Unit,
    private val imageLoader: ImageLoader,
    private val handleUrlByApp: Boolean,
    private val currentOffer: Int,
    private val customStates: Map<String, Int>,
    private val offerCustomStates: Map<String, Map<String, Int>>,
    private val domainStates: Map<String, Int>,
    private val edgeToEdgeDisplay: Boolean,
    private val completedDevicePayCartItemIds: Set<String>,
    private val mainDispatcher: CoroutineDispatcher,
    private val ioDispatcher: CoroutineDispatcher,
    private val decodedImageBudget: DecodedImageBudget = DecodedImageBudget(DecodedImageBudget.DEFAULT_MAX_BYTES),
) : Module() {
    init {
        this.bind<DataBinding, DataBindingImpl>()
        this.bind<ModelMapper, ExperienceModelMapperImpl>()

        this.provideModuleScoped { DataBindingImpl() }
        this.provideModuleScoped { LayoutUiModelFactory() }
        this.provideModuleScoped { ValidationCoordinator() }
        this.provideModuleScoped { ExperienceModelMapperImpl(experience, parsedExperience, get()) }
        this.provideModuleScoped(LOCATION) { location }
        this.provideModuleScoped<CoroutineDispatcher>(IO) { ioDispatcher }
        this.provideModuleScoped<CoroutineDispatcher>(MAIN) { mainDispatcher }
        this.provideModuleScoped {
            LayoutViewModel.RoktViewModelFactory(
                location = get(LOCATION),
                startTimeStamp = startTimeStamp,
                uxEvent = uxEvent,
                platformEvent = platformEvent,
                viewStateChange = viewStateChange,
                modelMapper = get(),
                ioDispatcher = get(IO),
                mainDispatcher = get(MAIN),
                handleUrlByApp = handleUrlByApp,
                currentOffer = currentOffer,
                customStates = customStates,
                offerCustomStates = offerCustomStates,
                domainStates = domainStates,
                validationCoordinator = get(),
                edgeToEdgeDisplay = edgeToEdgeDisplay,
                completedDevicePayCartItemIds = completedDevicePayCartItemIds,
            )
        }
        this.provideModuleScoped {
            imageLoader
        }
        this.provideModuleScoped {
            decodedImageBudget
        }
    }

    companion object {
        const val LOCATION = "Location"
        const val IO = "IO"
        const val MAIN = "MAIN"
    }
}
