package com.bdhackers.aputui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.bdhackers.aputui.data.ApuRepository
import com.bdhackers.aputui.engine.EngineConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProfileUiState(
    val isLoading: Boolean = true,
    val hasProfile: Boolean = false,
    val tp: String = "",
    val intake: String = "",
    val group: String = "",
    val availableIntakes: List<String> = emptyList(),
    val isSaving: Boolean = false,
    val tpError: String? = null,
    val loadError: String? = null,
    val syncError: String? = null,
)

class ProfileViewModel(private val repository: ApuRepository) : ViewModel() {
    private val _state = MutableStateFlow(ProfileUiState())
    val state: StateFlow<ProfileUiState> = _state.asStateFlow()

    init {
        retryLoad()
    }

    fun retryLoad() {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, loadError = null) }
            try {
                val config = repository.loadConfig()
                _state.update {
                    it.copy(
                        isLoading = false,
                        hasProfile = config.tp.isNotBlank(),
                        tp = config.tp,
                        intake = config.intake,
                        group = config.group,
                        availableIntakes = config.availableIntakes,
                    )
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                _state.update {
                    it.copy(
                        isLoading = false,
                        loadError = "Couldn't load your profile. Try again.",
                    )
                }
            }
        }
    }

    fun onTpChange(value: String) {
        _state.update {
            it.copy(tp = value, tpError = null, syncError = null)
        }
    }

    fun continueWithTp() {
        val current = _state.value
        if (current.isSaving) return
        val tp = current.tp.trim()
        if (tp.isEmpty()) {
            _state.update { it.copy(tpError = "Enter your TP number.") }
            return
        }

        viewModelScope.launch {
            _state.update {
                it.copy(isSaving = true, tp = tp, tpError = null, syncError = null)
            }
            val updatedConfig = try {
                val config = repository.loadConfig()
                val profile = repository.syncProfile(tp)
                config.copy(
                    tp = tp,
                    intake = profile.intakes.lastOrNull() ?: config.intake,
                    group = profile.group,
                    availableIntakes = profile.intakes,
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                _state.update {
                    it.copy(
                        isSaving = false,
                        syncError = "Couldn't sync your profile. Check your connection and try again.",
                    )
                }
                return@launch
            }

            try {
                repository.saveConfig(updatedConfig)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                _state.update {
                    it.copy(
                        isSaving = false,
                        syncError = "Profile synced, but couldn't be saved. Try again.",
                    )
                }
                return@launch
            }

            _state.update {
                it.copy(
                    isSaving = false,
                    hasProfile = true,
                    tp = updatedConfig.tp,
                    intake = updatedConfig.intake,
                    group = updatedConfig.group,
                    availableIntakes = updatedConfig.availableIntakes,
                )
            }
        }
    }

    companion object {
        fun factory(repository: ApuRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { ProfileViewModel(repository) }
        }
    }
}
