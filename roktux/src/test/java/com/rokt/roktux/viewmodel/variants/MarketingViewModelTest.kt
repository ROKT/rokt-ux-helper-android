package com.rokt.roktux.viewmodel.variants

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.rokt.modelmapper.mappers.ModelMapper
import com.rokt.modelmapper.uimodel.PluginModel
import com.rokt.modelmapper.uimodel.SlotModel
import com.rokt.roktux.viewmodel.BaseViewModelTest
import com.rokt.roktux.viewmodel.base.BaseContract
import com.rokt.roktux.viewmodel.layout.LayoutContract
import io.mockk.every
import io.mockk.mockk
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.Before
import org.junit.Test

class MarketingViewModelTest : BaseViewModelTest() {

    private val slot: SlotModel = mockk(relaxed = true)
    private val modelMapper: ModelMapper = mockk {
        every { getSavedExperience()?.plugins } returns listOf(
            mockk<PluginModel> {
                every { slots } returns listOf(slot).toImmutableList()
            },
        ).toImmutableList()
    }
    private val ioDispatcher: CoroutineDispatcher = StandardTestDispatcher()

    private lateinit var viewModel: MarketingViewModel

    @Before
    fun setUpTest() {
        viewModel = MarketingViewModel(0, modelMapper, ioDispatcher, emptyMap())
    }

    @Test
    fun `viewModel initialisation should set the success state with correct view state`() = runTest {
        // Given
        val layoutVariantSchema = slot.layoutVariant?.layoutVariantSchema
        val creativeCopy = slot.offer?.creative?.copy

        // When
        val viewState = viewModel.viewState.value

        // Then
        assertThat(viewState).isInstanceOf(BaseContract.BaseViewState.Success::class.java)
        val successState = viewState as BaseContract.BaseViewState.Success
        assertThat(successState.value.uiModel).isEqualTo(layoutVariantSchema)
        assertThat(successState.value.creativeCopy).isEqualTo(creativeCopy)
    }

    @Test
    fun `SetCustomState event should update the custom state and propagate the event`() = runTest {
        // Given
        val key = "key"
        val value = 1

        // When
        viewModel.setEvent(LayoutContract.LayoutEvent.SetCustomState(key, value))
        val viewState = viewModel.viewState.value
        val effect = viewModel.effect.first()

        // Then
        val successState = viewState as BaseContract.BaseViewState.Success
        assertThat(successState.value.customState).containsEntry(key, value)
        assertThat(effect).isInstanceOf(MarketingVariantContract.LayoutVariantEffect.PropagateEvent::class.java)
        val propagateEvent = effect as MarketingVariantContract.LayoutVariantEffect.PropagateEvent
        assertThat(propagateEvent.event).isEqualTo(
            LayoutContract.LayoutEvent.SetOfferCustomState(
                0,
                mapOf(key to value),
            ),
        )
    }

    @Test
    fun `SetCustomState event should preserve existing custom state when propagating the event`() = runTest {
        // Given
        viewModel = MarketingViewModel(
            0,
            modelMapper,
            ioDispatcher,
            mapOf("existingKey" to 2),
        )
        val key = "key"
        val value = 1

        // When
        viewModel.setEvent(LayoutContract.LayoutEvent.SetCustomState(key, value))
        val viewState = viewModel.viewState.value
        val effect = viewModel.effect.first()

        // Then
        val successState = viewState as BaseContract.BaseViewState.Success
        assertThat(successState.value.customState)
            .containsEntry("existingKey", 2)
            .containsEntry(key, value)
        assertThat(effect).isInstanceOf(MarketingVariantContract.LayoutVariantEffect.PropagateEvent::class.java)
        val propagateEvent = effect as MarketingVariantContract.LayoutVariantEffect.PropagateEvent
        assertThat(propagateEvent.event).isEqualTo(
            LayoutContract.LayoutEvent.SetOfferCustomState(
                0,
                mapOf("existingKey" to 2, key to value),
            ),
        )
    }

    @Test
    fun `SetOfferCustomState event for currentOffer should preserve selection across subsequent SetCustomState`() = runTest {
        val dropdownKey = "CatalogDropdown.0.selectedIndex"
        val otherKey = "otherKey"

        viewModel.setEvent(
            LayoutContract.LayoutEvent.SetOfferCustomState(
                0,
                mapOf(dropdownKey to 1),
            ),
        )
        val firstEffect = viewModel.effect.first()
        assertThat(firstEffect).isInstanceOf(MarketingVariantContract.LayoutVariantEffect.PropagateEvent::class.java)
        assertThat((firstEffect as MarketingVariantContract.LayoutVariantEffect.PropagateEvent).event).isEqualTo(
            LayoutContract.LayoutEvent.SetOfferCustomState(
                0,
                mapOf(dropdownKey to 1),
            ),
        )

        viewModel.setEvent(LayoutContract.LayoutEvent.SetCustomState(otherKey, 2))
        val viewState = viewModel.viewState.value as BaseContract.BaseViewState.Success
        val secondEffect = viewModel.effect.first()
        assertThat(viewState.value.customState)
            .containsEntry(dropdownKey, 1)
            .containsEntry(otherKey, 2)
        assertThat((secondEffect as MarketingVariantContract.LayoutVariantEffect.PropagateEvent).event).isEqualTo(
            LayoutContract.LayoutEvent.SetOfferCustomState(
                0,
                mapOf(dropdownKey to 1, otherKey to 2),
            ),
        )
    }

    @Test
    fun `UserInteracted should set the SetSignalViewed effect only once`() = runTest {
        // Given
        val event = LayoutContract.LayoutEvent.UserInteracted

        // When
        viewModel.setEvent(event)
        viewModel.setEvent(event)
        val effects = mutableListOf<MarketingVariantContract.LayoutVariantEffect>()
        val job = launch {
            viewModel.effect.collect { effects.add(it) }
        }
        advanceUntilIdle()
        job.cancel()

        // Then
        assertThat(effects).hasSize(1)
        assertThat(effects[0]).isEqualTo(MarketingVariantContract.LayoutVariantEffect.SetSignalViewed(0))
    }

    @Test
    fun `OfferVisibilityChanged should trigger SetSignalViewed effect if the visibility was not changed within 1 second`() = runTest(ioDispatcher) {
        // Given
        val event = LayoutContract.LayoutEvent.OfferVisibilityChanged(0, true)

        // When
        viewModel.setEvent(event)
        advanceUntilIdle()
        val effect = viewModel.effect.first()

        // Then
        assertThat(effect).isEqualTo(MarketingVariantContract.LayoutVariantEffect.SetSignalViewed(0))
    }

    @Test
    fun `OfferVisibilityChanged should not trigger SetSignalViewed effect when the visibility changed within 1 second`() = runTest(ioDispatcher) {
        // Given
        val event = LayoutContract.LayoutEvent.OfferVisibilityChanged(0, true)

        // When
        viewModel.setEvent(event)
        viewModel.setEvent(event.copy(visible = false))
        val effects = mutableListOf<MarketingVariantContract.LayoutVariantEffect>()
        val job = launch {
            viewModel.effect.collect { effects.add(it) }
        }
        advanceUntilIdle()
        job.cancel()

        // Then
        assertThat(effects).isEmpty()
    }

    @Test
    fun `OfferVisibilityChanged should not trigger SetSignalViewed if it was already triggered by UserInteracted event`() = runTest(ioDispatcher) {
        // Given
        val offerVisibilityEvent = LayoutContract.LayoutEvent.OfferVisibilityChanged(0, true)
        val userInteractedEvent = LayoutContract.LayoutEvent.UserInteracted

        // When
        viewModel.setEvent(offerVisibilityEvent)
        viewModel.setEvent(userInteractedEvent)
        val effects = mutableListOf<MarketingVariantContract.LayoutVariantEffect>()
        val job = launch {
            viewModel.effect.collect { effects.add(it) }
        }
        advanceUntilIdle()
        job.cancel()

        // Then
        assertThat(effects).hasSize(1)
        assertThat(effects[0]).isEqualTo(MarketingVariantContract.LayoutVariantEffect.SetSignalViewed(0))
    }

    @Test
    fun `offer hidden within 1 second and shown again sends viewed after a further second`() = runTest(ioDispatcher) {
        val effects = collectEffects()
        val visible = LayoutContract.LayoutEvent.OfferVisibilityChanged(0, true)

        viewModel.setEvent(visible)
        advanceTimeBy(500)
        viewModel.setEvent(visible.copy(visible = false))
        advanceTimeBy(200)
        viewModel.setEvent(visible)
        advanceTimeBy(999)
        runCurrent()
        assertThat(effects).isEmpty()

        advanceTimeBy(2)
        runCurrent()
        assertThat(effects).containsExactly(MarketingVariantContract.LayoutVariantEffect.SetSignalViewed(0))
    }

    @Test
    fun `multiple quick hide and show cycles send viewed once after one stable second`() = runTest(ioDispatcher) {
        val effects = collectEffects()
        val visible = LayoutContract.LayoutEvent.OfferVisibilityChanged(0, true)

        repeat(3) {
            viewModel.setEvent(visible)
            advanceTimeBy(300)
            viewModel.setEvent(visible.copy(visible = false))
            advanceTimeBy(100)
        }
        viewModel.setEvent(visible)
        advanceTimeBy(999)
        runCurrent()
        assertThat(effects).isEmpty()

        advanceTimeBy(3_000)
        runCurrent()
        assertThat(effects).containsExactly(MarketingVariantContract.LayoutVariantEffect.SetSignalViewed(0))
    }

    @Test
    fun `repeated visible events do not delay viewed`() = runTest(ioDispatcher) {
        val effects = collectEffects()
        val visible = LayoutContract.LayoutEvent.OfferVisibilityChanged(0, true)

        viewModel.setEvent(visible)
        advanceTimeBy(600)
        viewModel.setEvent(visible)
        advanceTimeBy(401)
        runCurrent()

        assertThat(effects).containsExactly(MarketingVariantContract.LayoutVariantEffect.SetSignalViewed(0))
    }

    @Test
    fun `visibility changes after viewed is sent do not send viewed again`() = runTest(ioDispatcher) {
        val effects = collectEffects()
        val visible = LayoutContract.LayoutEvent.OfferVisibilityChanged(0, true)

        viewModel.setEvent(visible)
        advanceTimeBy(1_001)
        viewModel.setEvent(visible.copy(visible = false))
        viewModel.setEvent(visible)
        advanceTimeBy(5_000)
        runCurrent()

        assertThat(effects).containsExactly(MarketingVariantContract.LayoutVariantEffect.SetSignalViewed(0))
    }

    @Test
    fun `user interaction during a restarted timer sends viewed once`() = runTest(ioDispatcher) {
        val effects = collectEffects()
        val visible = LayoutContract.LayoutEvent.OfferVisibilityChanged(0, true)

        viewModel.setEvent(visible)
        advanceTimeBy(300)
        viewModel.setEvent(visible.copy(visible = false))
        advanceTimeBy(100)
        viewModel.setEvent(visible)
        advanceTimeBy(500)
        viewModel.setEvent(LayoutContract.LayoutEvent.UserInteracted)
        runCurrent()
        assertThat(effects).containsExactly(MarketingVariantContract.LayoutVariantEffect.SetSignalViewed(0))

        advanceTimeBy(5_000)
        runCurrent()
        assertThat(effects).containsExactly(MarketingVariantContract.LayoutVariantEffect.SetSignalViewed(0))
    }

    @Test
    fun `clearing the view model cancels a pending viewed`() = runTest(ioDispatcher) {
        val store = ViewModelStore()
        val scopedViewModel = ViewModelProvider(
            store,
            MarketingViewModel.MarketingViewModelFactory(0, modelMapper, ioDispatcher, emptyMap()),
        )[MarketingViewModel::class.java]
        val effects = mutableListOf<MarketingVariantContract.LayoutVariantEffect>()
        backgroundScope.launch { scopedViewModel.effect.collect { effects.add(it) } }
        runCurrent()

        scopedViewModel.setEvent(LayoutContract.LayoutEvent.OfferVisibilityChanged(0, true))
        advanceTimeBy(500)
        store.clear()
        advanceTimeBy(5_000)
        runCurrent()

        assertThat(effects).isEmpty()
    }

    private fun TestScope.collectEffects(): List<MarketingVariantContract.LayoutVariantEffect> {
        val effects = mutableListOf<MarketingVariantContract.LayoutVariantEffect>()
        backgroundScope.launch { viewModel.effect.collect { effects.add(it) } }
        runCurrent()
        return effects
    }

    @Test
    fun `Other LayoutEvents should be propagated as LayoutVariantEffect`() = runTest {
        // Given
        val event = LayoutContract.LayoutEvent.FirstOfferLoaded

        // When
        viewModel.setEvent(event)
        val effect = viewModel.effect.first()

        // Then
        assertThat(effect).isEqualTo(MarketingVariantContract.LayoutVariantEffect.PropagateEvent(event))
    }
}
