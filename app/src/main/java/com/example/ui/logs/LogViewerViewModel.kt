package com.example.ui.logs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.logging.AppLogger
import com.example.logging.LogEntry
import com.example.logging.LogLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LogFilter(val label: String) {
  ALL("All"),
  WARN_PLUS("Warn+"),
  ERROR_ONLY("Error"),
}

data class LogViewerUiState(
  val selectedFilter: LogFilter = LogFilter.ALL,
  val visibleEntries: List<LogEntry> = emptyList(),
  val totalBufferedCount: Int = 0,
)

class LogViewerViewModel : ViewModel() {
  private val selectedFilterFlow = MutableStateFlow(LogFilter.ALL)
  private val _uiState = MutableStateFlow(LogViewerUiState())
  val uiState: StateFlow<LogViewerUiState> = _uiState.asStateFlow()

  init {
    viewModelScope.launch {
      combine(AppLogger.entriesFlow, selectedFilterFlow) { entries, filter ->
        val capped = entries.takeLast(AppLogger.MAX_IN_MEMORY_LINES)
        val filtered =
          when (filter) {
            LogFilter.ALL -> capped
            LogFilter.WARN_PLUS ->
              capped.filter { it.level == LogLevel.WARN || it.level == LogLevel.ERROR }
            LogFilter.ERROR_ONLY -> capped.filter { it.level == LogLevel.ERROR }
          }
        LogViewerUiState(
          selectedFilter = filter,
          visibleEntries = filtered,
          totalBufferedCount = capped.size,
        )
      }.collect { next -> _uiState.value = next }
    }
  }

  fun selectFilter(filter: LogFilter) {
    selectedFilterFlow.value = filter
    AppLogger.debug("LogViewer", "Log filter changed to ${filter.name}")
  }

  fun refreshLog() {
    AppLogger.refreshFromDisk()
  }
}
