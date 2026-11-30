package com.example.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.EnvironmentRepository
import com.example.logging.AppLogger
import com.example.model.LinuxEnvironment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
  val environments: List<LinuxEnvironment> = emptyList(),
  val selectedEnvironmentId: String = "",
  val selectedStatusFilter: String = "All",
)

class HomeViewModel : ViewModel() {
  private val repo = EnvironmentRepository.get()

  private val _uiState = MutableStateFlow(HomeUiState())
  val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

  init {
    viewModelScope.launch {
      repo.environments.collect { list ->
        _uiState.update { state ->
          val keep = list.any { it.id == state.selectedEnvironmentId }
          state.copy(
            environments = list,
            selectedEnvironmentId = if (keep) state.selectedEnvironmentId else list.firstOrNull()?.id.orEmpty(),
          )
        }
      }
    }
  }

  fun selectEnvironment(environmentId: String) {
    _uiState.update { it.copy(selectedEnvironmentId = environmentId) }
  }

  // Start/stop/restart are wired to the real engine in step 3 (proot).
  fun startEnvironment(environmentId: String) {
    AppLogger.info("Home", "TODO step 3: startEnvironment(id=$environmentId)")
  }

  fun stopEnvironment(environmentId: String) {
    AppLogger.info("Home", "TODO step 3: stopEnvironment(id=$environmentId)")
  }

  fun restartEnvironment(environmentId: String) {
    AppLogger.info("Home", "TODO step 3: restartEnvironment(id=$environmentId)")
  }

  fun deleteEnvironment(environmentId: String) {
    viewModelScope.launch(Dispatchers.IO) { repo.delete(environmentId) }
  }

  fun refreshEnvironments() {
    viewModelScope.launch(Dispatchers.IO) { repo.refresh() }
  }
}
