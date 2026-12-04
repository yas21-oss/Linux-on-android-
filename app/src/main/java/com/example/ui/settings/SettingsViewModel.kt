package com.example.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.AppSettings
import com.example.data.SettingsRepository
import com.example.logging.AppLogger
import com.example.runtime.RootfsInstaller
import com.example.ui.theme.AccentColor
import com.example.ui.theme.TerminalColorScheme
import com.example.ui.theme.ThemeMode
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
  val selectedThemeMode: ThemeMode = ThemeMode.DARK,
  val selectedAccentColor: AccentColor = AccentColor.TEAL,
  val defaultTerminalFontSizeSp: Int = AppSettings.DEFAULT_FONT_SIZE_SP,
  val terminalColorScheme: TerminalColorScheme = TerminalColorScheme.CLASSIC_GREEN,
  val keepScreenAwake: Boolean = false,
  val verboseLogging: Boolean = false,
  val reduceEffects: Boolean = false,
  val hardwareAcceleration: Boolean = true,
  val defaultShell: String = AppSettings.DEFAULT_SHELL,
  val showResetDialog: Boolean = false,
  val showClearLogDialog: Boolean = false,
  val isRunningNetworkTest: Boolean = false,
  val networkTestSuccess: Boolean? = null,
  val networkTestSummary: String? = null,
  val networkTestDetail: String? = null,
  val appVersion: String = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
)

class SettingsViewModel(
  private val appContext: Context,
  private val repository: SettingsRepository,
) : ViewModel() {
  private val _uiState = MutableStateFlow(SettingsUiState())
  val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

  private val _toastMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
  val toastMessages: SharedFlow<String> = _toastMessages.asSharedFlow()

  init {
    viewModelScope.launch {
      repository.settingsFlow.collect { saved ->
        AppLogger.setVerboseEnabled(saved.verboseLogging)
        _uiState.update { current ->
          current.copy(
            selectedThemeMode = saved.themeMode,
            selectedAccentColor = saved.accentColor,
            defaultTerminalFontSizeSp = saved.terminalFontSizeSp,
            terminalColorScheme = saved.terminalColorScheme,
            keepScreenAwake = saved.keepScreenOn,
            verboseLogging = saved.verboseLogging,
            reduceEffects = saved.reduceEffects,
            hardwareAcceleration = saved.hardwareAcceleration,
            defaultShell = saved.defaultShell,
          )
        }
      }
    }
  }

  fun selectThemeMode(themeMode: ThemeMode) {
    AppLogger.info("Settings", "Theme mode changed to ${themeMode.name}")
    viewModelScope.launch { repository.setThemeMode(themeMode) }
  }

  fun selectAccentColor(accentColor: AccentColor) {
    AppLogger.info("Settings", "Accent color changed to ${accentColor.name}")
    viewModelScope.launch { repository.setAccentColor(accentColor) }
  }

  fun setTerminalFontSize(sizeSp: Int) {
    if (_uiState.value.defaultTerminalFontSizeSp != sizeSp) {
      AppLogger.debug("Settings", "Terminal font size changed to ${sizeSp}sp")
    }
    viewModelScope.launch { repository.setTerminalFontSizeSp(sizeSp) }
  }

  fun increaseDefaultFontSize() {
    AppLogger.info("Settings", "Terminal font size increased (+1sp)")
    viewModelScope.launch { repository.stepTerminalFontSize(1) }
  }

  fun decreaseDefaultFontSize() {
    AppLogger.info("Settings", "Terminal font size decreased (-1sp)")
    viewModelScope.launch { repository.stepTerminalFontSize(-1) }
  }

  fun selectTerminalColorScheme(scheme: TerminalColorScheme) {
    AppLogger.info("Settings", "Terminal color scheme changed to ${scheme.name}")
    viewModelScope.launch { repository.setTerminalColorScheme(scheme) }
  }

  fun toggleKeepScreenAwake(enabled: Boolean) {
    AppLogger.info("Settings", "Keep screen on changed to $enabled")
    viewModelScope.launch { repository.setKeepScreenOn(enabled) }
  }

  fun toggleVerboseLogging(enabled: Boolean) {
    AppLogger.setVerboseEnabled(enabled)
    AppLogger.info("Settings", "Verbose logging changed to $enabled")
    viewModelScope.launch { repository.setVerboseLogging(enabled) }
  }

  fun toggleReduceEffects(enabled: Boolean) {
    AppLogger.info("Settings", "Reduce effects changed to $enabled")
    viewModelScope.launch { repository.setReduceEffects(enabled) }
  }

  fun requestResetSettings() {
    _uiState.update { it.copy(showResetDialog = true) }
  }

  fun dismissResetDialog() {
    _uiState.update { it.copy(showResetDialog = false) }
  }

  fun confirmResetSettings() {
    _uiState.update { it.copy(showResetDialog = false) }
    AppLogger.info("Settings", "Settings reset to defaults")
    viewModelScope.launch { repository.resetPreferences() }
  }

  fun requestClearLog() {
    _uiState.update { it.copy(showClearLogDialog = true) }
  }

  fun dismissClearLogDialog() {
    _uiState.update { it.copy(showClearLogDialog = false) }
  }

  fun confirmClearLog() {
    _uiState.update { it.copy(showClearLogDialog = false) }
    AppLogger.clearLogs()
  }

  fun getLastLogLinesForClipboard(): String {
    val text = AppLogger.getLastLinesText(300)
    AppLogger.info("Settings", "Copied diagnostic log snippet to clipboard")
    return text
  }

  fun getShareableLogFile(): File? {
    AppLogger.info("Settings", "Prepared diagnostic log file for sharing")
    return AppLogger.getShareableLogFile()
  }

  fun toggleHardwareAcceleration(enabled: Boolean) {
    AppLogger.info("Settings", "WebView hardware acceleration changed to $enabled")
    viewModelScope.launch { repository.setHardwareAcceleration(enabled) }
  }

  fun selectDefaultShell(shell: String) {
    AppLogger.info("Settings", "Default login shell changed to $shell")
    viewModelScope.launch { repository.setDefaultShell(shell) }
  }

  fun clearDownloadCache() {
    viewModelScope.launch(Dispatchers.IO) {
      val freedBytes = RootfsInstaller.getInstance(appContext).clearDownloadCache()
      val label =
        when {
          freedBytes <= 0L -> "Download cache is already empty"
          freedBytes >= 1024L * 1024L -> "Cleared %.1f MB of cached rootfs archives".format(freedBytes / (1024.0 * 1024.0))
          else -> "Cleared ${freedBytes / 1024L} KB of cached rootfs archives"
        }
      _toastMessages.tryEmit(label)
    }
  }

  fun runNetworkTest() {
    if (_uiState.value.isRunningNetworkTest) return
    _uiState.update {
      it.copy(
        isRunningNetworkTest = true,
        networkTestSuccess = null,
        networkTestSummary = "Resolving dl-cdn.alpinelinux.org & testing HTTPS fetch...",
        networkTestDetail = null,
      )
    }
    viewModelScope.launch(Dispatchers.IO) {
      val result = com.example.runtime.ResilientHttp.runNetworkDiagnosticTest()
      _uiState.update {
        it.copy(
          isRunningNetworkTest = false,
          networkTestSuccess = result.success,
          networkTestSummary = result.summary,
          networkTestDetail = result.detail,
        )
      }
    }
  }

  companion object {
    fun factory(context: Context): ViewModelProvider.Factory {
      val appContext = context.applicationContext
      return object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
          return SettingsViewModel(appContext, SettingsRepository.getInstance(appContext)) as T
        }
      }
    }
  }
}
