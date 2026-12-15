package app.comicly.ui.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.data.CoreGateway
import app.comicly.data.OnboardingStep
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OnboardingUiState(
    val loading: Boolean = true,
    /** Steps pending when the app started; the flow walks through them in order. */
    val steps: List<OnboardingStep> = emptyList(),
    val index: Int = 0,
) {
    val current: OnboardingStep? get() = steps.getOrNull(index)
    val finished: Boolean get() = !loading && current == null
}

/**
 * Drives first-launch setup from the core's list of pending steps, so later milestones can add
 * steps (tracker, upscaling) and existing users see only those, once.
 */
class OnboardingViewModel(private val core: CoreGateway) : ViewModel() {
    private val _state = MutableStateFlow(OnboardingUiState())
    val state: StateFlow<OnboardingUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val steps = runCatching { core.pendingOnboardingSteps() }.getOrDefault(emptyList())
            _state.value = OnboardingUiState(loading = false, steps = steps)
        }
    }

    /** Finishes the current step (Continue / Get started) and moves on. */
    fun next() = completeCurrent()

    /** Skip / Later: the step counts as seen and is not shown again. */
    fun skip() = completeCurrent()

    fun back() = _state.update { if (it.index > 0) it.copy(index = it.index - 1) else it }

    private fun completeCurrent() {
        val step = _state.value.current ?: return
        _state.update { it.copy(index = it.index + 1) }
        viewModelScope.launch { runCatching { core.completeOnboardingStep(step) } }
    }
}
