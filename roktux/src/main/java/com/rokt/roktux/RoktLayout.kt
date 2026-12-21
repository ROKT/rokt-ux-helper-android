package com.rokt.roktux

import android.annotation.SuppressLint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rokt.core.composablescoped.WithComposableScopedViewModelStoreOwner
import com.rokt.modelmapper.model.txn.SelectResponse
import com.rokt.modelmapper.utils.FIRST_OFFER_INDEX
import com.rokt.modelmapper.utils.ROKT_ICONS_FONT_FAMILY
import com.rokt.roktux.component.CatalogGallerySelectionScope
import com.rokt.roktux.component.LayoutUiModelFactory
import com.rokt.roktux.component.LocalCatalogGallerySelectionScope
import com.rokt.roktux.component.LocalOfferLayoutsHostSubcomposition
import com.rokt.roktux.component.LocalRichTextParseCache
import com.rokt.roktux.component.RichTextParseCache
import com.rokt.roktux.di.layout.LocalFontFamilyProvider
import com.rokt.roktux.di.layout.LocalLayoutComponent
import com.rokt.roktux.event.RoktPlatformEventsWrapper
import com.rokt.roktux.event.RoktUxEvent
import com.rokt.roktux.imagehandler.forLayoutImages
import com.rokt.roktux.imagehandler.ownsCreatedImageLoader
import com.rokt.roktux.logging.RoktUXLogger
import com.rokt.roktux.utils.AnimationState
import com.rokt.roktux.utils.InternalActivityResultContract
import com.rokt.roktux.utils.calculateBreakpoint
import com.rokt.roktux.utils.findActivity
import com.rokt.roktux.utils.findActivityOrNull
import com.rokt.roktux.utils.getScreenHeightInPixels
import com.rokt.roktux.utils.isSystemInDarkMode
import com.rokt.roktux.utils.layoutExitAnimationModifier
import com.rokt.roktux.utils.openUrl
import com.rokt.roktux.utils.userInteractionDetector
import com.rokt.roktux.viewmodel.base.BaseContract
import com.rokt.roktux.viewmodel.component.DIComponentViewModel
import com.rokt.roktux.viewmodel.layout.LayoutContract
import com.rokt.roktux.viewmodel.layout.LayoutViewModel
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.onEach

/**
 * Composable function to render the Rokt layout.
 *
 * @param experienceResponse The response string containing the experience data.
 * @param location The location identifier for the layout.
 * @param modifier The modifier to be applied to the layout.
 * @param roktUxConfig The configuration for the Rokt UX.
 * @param startTimeStamp Optional - The start timestamp of the layout request.
 * @param onUxEvent Callback for UX events.
 * @param onPlatformEvent Callback for platform events. Released on configuration change so Activity-capturing
 *   callbacks do not leak; buffered batches replay on rebind, and final flushes on teardown after rotation without
 *   rebind are delivered when the callback remains strongly reachable outside the Activity.
 */
@Composable
fun RoktLayout(
    experienceResponse: String,
    location: String,
    modifier: Modifier = Modifier,
    roktUxConfig: RoktUxConfig,
    startTimeStamp: Long = System.currentTimeMillis(),
    onUxEvent: (event: RoktUxEvent) -> Unit = { },
    onPlatformEvent: (platformEvents: RoktPlatformEventsWrapper) -> Unit = { },
) {
    LaunchedEffect(location) {
        RoktUXLogger.sessionId = null
        RoktUXLogger.verbose { "RoktLayout loading for location: $location" }
    }
    RoktLayout(
        experienceResponse = experienceResponse,
        parsedExperienceResponse = null,
        location = location,
        roktUxConfig = roktUxConfig,
        mainDispatcher = Dispatchers.Main,
        ioDispatcher = Dispatchers.IO,
        modifier = modifier,
        startTimeStamp = startTimeStamp,
        onUxEvent = onUxEvent,
        onPlatformEvent = onPlatformEvent,
    )
}

/**
 * Composable function to render the Rokt layout from a pre-parsed experience response.
 *
 * @param experienceResponse The parsed experience response.
 * @param location The location identifier for the layout.
 * @param modifier The modifier to be applied to the layout.
 * @param roktUxConfig The configuration for the Rokt UX.
 * @param startTimeStamp Optional - The start timestamp of the layout request.
 * @param onUxEvent Callback for UX events.
 * @param onPlatformEvent Callback for platform events. Released on configuration change so Activity-capturing
 *   callbacks do not leak; buffered batches replay on rebind, and final flushes on teardown after rotation without
 *   rebind are delivered when the callback remains strongly reachable outside the Activity.
 */
@Composable
fun RoktLayout(
    experienceResponse: SelectResponse,
    location: String,
    modifier: Modifier = Modifier,
    roktUxConfig: RoktUxConfig,
    startTimeStamp: Long = System.currentTimeMillis(),
    onUxEvent: (event: RoktUxEvent) -> Unit = { },
    onPlatformEvent: (platformEvents: RoktPlatformEventsWrapper) -> Unit = { },
) {
    LaunchedEffect(location) {
        RoktUXLogger.sessionId = null
        RoktUXLogger.verbose { "RoktLayout loading for location: $location" }
    }
    RoktLayout(
        experienceResponse = null,
        parsedExperienceResponse = experienceResponse,
        location = location,
        roktUxConfig = roktUxConfig,
        mainDispatcher = Dispatchers.Main,
        ioDispatcher = Dispatchers.IO,
        modifier = modifier,
        startTimeStamp = startTimeStamp,
        onUxEvent = onUxEvent,
        onPlatformEvent = onPlatformEvent,
    )
}

@Composable
internal fun RoktLayout(
    experienceResponse: String?,
    parsedExperienceResponse: SelectResponse? = null,
    location: String,
    roktUxConfig: RoktUxConfig,
    mainDispatcher: CoroutineDispatcher,
    ioDispatcher: CoroutineDispatcher,
    modifier: Modifier = Modifier,
    startTimeStamp: Long = System.currentTimeMillis(),
    onUxEvent: (event: RoktUxEvent) -> Unit = { },
    onPlatformEvent: (platformEvents: RoktPlatformEventsWrapper) -> Unit = { },
) {
    val experienceHash = parsedExperienceResponse?.stableExperienceKey()
        ?: experienceResponse.orEmpty().hashCode().toString()
    val context = LocalContext.current
    var currentOffer by rememberSaveable(key = experienceHash) {
        roktUxConfig.viewStateConfig?.viewState?.offerIndex?.let { mutableIntStateOf(it) } ?: mutableIntStateOf(
            FIRST_OFFER_INDEX,
        )
    }
    var customState by rememberSaveable(
        key = experienceHash,
        saver = mapSaver(
            save = { it.value },
            restore = {
                mutableStateOf(
                    it.filterValues { value -> value is Int }.mapValues { (_, value) -> value as Int },
                )
            },
        ),
    ) {
        roktUxConfig.viewStateConfig?.viewState?.customStates?.let { mutableStateOf(it) } ?: mutableStateOf(mapOf())
    }
    var domainStates by rememberSaveable(
        key = experienceHash,
        saver = mapSaver(
            save = { it.value },
            restore = {
                mutableStateOf(
                    it.filterValues { value -> value is Int }.mapValues { (_, value) -> value as Int },
                )
            },
        ),
    ) {
        roktUxConfig.viewStateConfig?.viewState?.domainStates?.let { mutableStateOf(it) } ?: mutableStateOf(mapOf())
    }
    val offerCustomStates by remember {
        roktUxConfig.viewStateConfig?.viewState?.offerCustomStates?.let { mutableStateOf(it) }
            ?: mutableStateOf(mapOf())
    }
    if (LocalViewModelStoreOwner.current != null && roktUxConfig.viewStateConfig?.viewState?.pluginDismissed != true) {
        WithComposableScopedViewModelStoreOwner(key = experienceHash) {
            val appContext = context.applicationContext
            val configuration = LocalConfiguration.current
            val integrationConfig = remember(context, configuration) {
                RoktUx.getIntegrationConfig(context)
            }
            val onViewStateChange = roktUxConfig.viewStateConfig?.viewStateChange
            val currentViewStateChange: (RoktViewState) -> Unit = { state ->
                onViewStateChange?.invoke(state)
            }
            val viewModel = viewModel<DIComponentViewModel>(
                factory = DIComponentViewModel.DIComponentViewModelFactory(
                    experienceResponse = experienceResponse,
                    parsedExperienceResponse = parsedExperienceResponse,
                    location = location,
                    uxEvent = onUxEvent,
                    startTimeStamp = startTimeStamp,
                    platformEvent = onPlatformEvent,
                    integrationConfig = integrationConfig,
                    viewStateChange = currentViewStateChange,
                    createImageLoader = {
                        val strategy = roktUxConfig.imageHandlingStrategy
                        strategy.getImageLoader(appContext).forLayoutImages(
                            context = appContext,
                            ownsOriginal = strategy.ownsCreatedImageLoader(),
                        )
                    },
                    currentOffer = currentOffer,
                    customStates = customState,
                    offerCustomStates = offerCustomStates,
                    domainStates = domainStates,
                    handleUrlByApp = roktUxConfig.handleUrlByApp,
                    edgeToEdgeDisplay = roktUxConfig.edgeToEdgeDisplay,
                    completedDevicePayCartItemIds = roktUxConfig.completedDevicePayCartItemIds,
                    mainDispatcher = mainDispatcher,
                    ioDispatcher = ioDispatcher,
                ),
            )
            val callbackOwnerToken = remember(viewModel, context) { Any() }
            val hostActivity = remember(context) { context.findActivityOrNull() }
            SideEffect {
                viewModel.updateCallbacks(
                    ownerToken = callbackOwnerToken,
                    activity = hostActivity,
                    onUxEvent = onUxEvent,
                    onPlatformEvent = onPlatformEvent,
                    integrationConfig = integrationConfig,
                    onViewStateChange = currentViewStateChange,
                )
            }
            DisposableEffect(viewModel, context) {
                onDispose {
                    if (hostActivity?.isChangingConfigurations == true) {
                        viewModel.clearCallbacksForOwner(callbackOwnerToken)
                    }
                }
            }

            DIComponentInjector(
                viewModel = viewModel,
                modifier = modifier,
                fontMap = roktUxConfig.composeFontMap?.toImmutableMap() ?: persistentMapOf(),
                colorMode = roktUxConfig.colorMode,
                updateSavedState = { offer, state, updatedDomainStates ->
                    currentOffer = offer
                    customState = state
                    domainStates = updatedDomainStates
                },
            )
        }
    } else {
        onUxEvent(RoktUxEvent.LayoutCompleted(roktUxConfig.viewStateConfig?.viewState?.pluginId ?: ""))
    }
}

/**
 * Builds a key for local layout state only. Blank page-context GUIDs fall back to the
 * top-level page GUID here; event payloads still use the page-context GUID when present.
 */
internal fun SelectResponse.stableExperienceKey(): String =
    plugins?.firstOrNull()?.plugin?.config?.instanceGuid?.takeIf { it.isNotBlank() }
        ?: "$sessionId:${pageContext?.pageInstanceGuid?.takeIf { it.isNotBlank() } ?: pageInstanceGuid}"

@SuppressLint("ComposeViewModelInjection")
@Composable
private fun DIComponentInjector(
    viewModel: DIComponentViewModel,
    fontMap: ImmutableMap<String, FontFamily>,
    modifier: Modifier = Modifier,
    colorMode: ColorMode? = null,
    updateSavedState: (currentOffer: Int, customState: Map<String, Int>, domainStates: Map<String, Int>) -> Unit,
) {
    CompositionLocalProvider(
        LocalLayoutComponent provides viewModel.component,
    ) {
        WithComposableScopedViewModelStoreOwner(key = viewModel.component) {
            val layoutViewModel = viewModel<LayoutViewModel>(
                factory = viewModel.component[LayoutViewModel.RoktViewModelFactory::class.java],
            )
            RoktLayout(
                viewModel = layoutViewModel,
                modifier = modifier,
                fontMap = fontMap,
                colorMode = colorMode,
                updateSavedState = updateSavedState,
            )
        }
    }
}

@Composable
private fun RoktLayout(
    viewModel: LayoutViewModel,
    fontMap: ImmutableMap<String, FontFamily>,
    modifier: Modifier = Modifier,
    colorMode: ColorMode? = null,
    updateSavedState: (currentOffer: Int, customState: Map<String, Int>, domainStates: Map<String, Int>) -> Unit,
) {
    val component = LocalLayoutComponent.current
    val context = LocalContext.current
    val factory = remember { component[LayoutUiModelFactory::class.java] }
    val viewState by viewModel.viewState.collectAsStateWithLifecycle()
    var animateLayoutExit by rememberSaveable {
        mutableStateOf(AnimationState.Show)
    }
    var visible by rememberSaveable {
        mutableStateOf(true)
    }
    var onLayoutExit by remember {
        mutableStateOf({ })
    }
    val customTabContract = remember {
        InternalActivityResultContract()
    }
    val customTabLauncher = rememberLauncherForActivityResult(contract = customTabContract) { result ->
        result()
    }
    var currentUrlEffect: LayoutContract.LayoutEffect.OpenUrlExternal? by remember { mutableStateOf(null) }
    // Register ActivityLifecycleCallbacks
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                currentUrlEffect?.let { effect ->
                    effect.onClose(effect.id)
                    currentUrlEffect = null
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    LaunchedEffect(viewModel.effect) {
        viewModel.effect.onEach { effect ->
            when (effect) {
                is LayoutContract.LayoutEffect.CloseLayout -> {
                    animateLayoutExit = AnimationState.Hide
                    onLayoutExit = effect.onClose
                }

                is LayoutContract.LayoutEffect.OpenUrlExternal -> {
                    currentUrlEffect = effect
                    context.openUrl(
                        effect.url,
                        effect.id,
                        effect.onClose,
                    ) { throwable ->
                        currentUrlEffect = null
                        effect.onError(effect.id, throwable)
                    }
                }

                is LayoutContract.LayoutEffect.OpenUrlInternal -> {
                    launchCustomTabEffect(customTabLauncher, effect)
                }
            }
        }.collect()
    }
    when (val state = viewState) {
        BaseContract.BaseViewState.Empty -> {
        }

        is BaseContract.BaseViewState.Error -> {
        }

        is BaseContract.BaseViewState.Success -> {
            if (visible) {
                LaunchedEffect(Unit) {
                    viewModel.setEvent(LayoutContract.LayoutEvent.LayoutReady)
                }
                updateSavedState(
                    state.value.offerUiState.currentOfferIndex,
                    state.value.offerUiState.customState,
                    state.value.offerUiState.domainStates,
                )
                var isLayoutInteractive by remember { mutableStateOf(false) }
                var hasUserInteracted by remember { mutableStateOf(false) }
                val richTextParseCache = remember(viewModel, state.value.model) { RichTextParseCache() }
                CompositionLocalProvider(
                    LocalFontFamilyProvider provides (
                        persistentMapOf(
                            ROKT_ICONS_FONT_FAMILY to FontFamily(
                                Font(resId = R.font.rokt_icons),
                            ),
                        ) + fontMap
                        ).toImmutableMap(),
                    LocalOfferLayoutsHostSubcomposition provides state.value.offerLayoutsHostSubcomposition,
                    LocalCatalogGallerySelectionScope provides remember(viewModel) { CatalogGallerySelectionScope() },
                    LocalRichTextParseCache provides richTextParseCache,
                ) {
                    factory.CreateComposable(
                        model = state.value.model,
                        modifier = Modifier
                            .userInteractionDetector(
                                state.value.model,
                            ) {
                                hasUserInteracted = true
                            }
                            .onGloballyPositioned {
                                isLayoutInteractive = true
                            }
                            .layoutExitAnimationModifier(
                                state.value.model,
                                animateLayoutExit,
                                (LocalContext.current.findActivity()).getScreenHeightInPixels(),
                            ) {
                                visible = false
                                onLayoutExit()
                            }
                            .then(modifier),
                        isPressed = false,
                        offerState = state.value.offerUiState,
                        isDarkModeEnabled = isSystemInDarkMode(colorMode),
                        breakpointIndex = (LocalContext.current.findActivity()).calculateBreakpoint(
                            breakpoints = state.value.offerUiState.breakpoints,
                        ),
                    ) { event ->
                        viewModel.setEvent(event = event)
                    }
                }

                if (isLayoutInteractive) {
                    LaunchedEffect(Unit) {
                        viewModel.setEvent(LayoutContract.LayoutEvent.LayoutInteractive)
                    }
                }

                if (hasUserInteracted) {
                    LaunchedEffect(Unit) {
                        viewModel.setEvent(LayoutContract.LayoutEvent.UserInteracted)
                    }
                }
            }
        }
    }
    LaunchedEffect(key1 = viewModel) {
        viewModel.setEvent(LayoutContract.LayoutEvent.LayoutInitialised)
    }
}

internal fun launchCustomTabEffect(
    launcher: ActivityResultLauncher<LayoutContract.LayoutEffect.OpenUrlInternal>,
    effect: LayoutContract.LayoutEffect.OpenUrlInternal,
) {
    try {
        launcher.launch(effect)
    } catch (e: Exception) {
        effect.onError(effect.id, e)
    }
}
