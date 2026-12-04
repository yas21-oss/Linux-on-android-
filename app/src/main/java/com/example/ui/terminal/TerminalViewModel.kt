package com.example.ui.terminal

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppSettings
import com.example.data.EnvironmentRepository
import com.example.data.SettingsRepository
import com.example.logging.AppLogger
import com.example.model.EnvironmentInstallStatus
import com.example.runtime.RootfsInstallStage
import com.example.runtime.RootfsInstaller
import com.example.terminal.PtyConnectionState
import com.example.terminal.PtyTerminalBridge
import com.example.ui.theme.TerminalColorScheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TerminalUiState(
  val environmentId: String = "",
  val environmentName: String = "ubuntu-dev",
  val promptLabel: String = "dev@linuxbox:~$",
  val commandInput: String = "",
  val fontSizeSp: Int = AppSettings.DEFAULT_FONT_SIZE_SP,
  val colorScheme: TerminalColorScheme = TerminalColorScheme.CLASSIC_GREEN,
  val extraKeys: List<String> = listOf("ESC", "TAB", "CTRL", "ALT", "↑", "↓", "←", "→", "CTRL+C"),
  val ctrlArmed: Boolean = false,
  val altArmed: Boolean = false,
  val connectionState: PtyConnectionState = PtyConnectionState.Idle,
  val terminalTitle: String = "",
)

class TerminalViewModel(application: Application) : AndroidViewModel(application) {
  private val appContext = application.applicationContext
  private val settingsRepository = SettingsRepository.getInstance(appContext)
  private val installer = RootfsInstaller.getInstance(appContext)
  private val repo = EnvironmentRepository.get()
  val ptyBridge = PtyTerminalBridge(appContext)

  private val _uiState = MutableStateFlow(TerminalUiState())
  val uiState: StateFlow<TerminalUiState> = _uiState.asStateFlow()

  private var boundId: String = ""

  init {
    ptyBridge.setUiHooks(
      clearModifiers = {
        _uiState.update { it.copy(ctrlArmed = false, altArmed = false) }
      },
      onScaleRequested = { scale ->
        if (scale > 1.15f) {
          increaseFontSize()
        } else if (scale < 0.85f) {
          decreaseFontSize()
        }
        1.0f
      },
    )

    viewModelScope.launch {
      ptyBridge.state.collect { connState ->
        _uiState.update { it.copy(connectionState = connState) }
      }
    }

    viewModelScope.launch {
      installer.installStates.collect { states ->
        val id = boundId
        if (id.isBlank()) return@collect
        val currentConn = _uiState.value.connectionState
        val installState = states[id]
        val env = repo.get(id)
        if (installState != null && installState.isActive) {
          _uiState.update {
            it.copy(
              connectionState =
                PtyConnectionState.Installing(
                  environmentName = env?.name ?: it.environmentName,
                  installState = installState,
                  installStatus = installState.toInstallStatus(),
                )
            )
          }
        } else if (installState?.stage == RootfsInstallStage.FAILED) {
          _uiState.update {
            it.copy(
              connectionState =
                PtyConnectionState.Installing(
                  environmentName = env?.name ?: it.environmentName,
                  installState = installState,
                  installStatus = EnvironmentInstallStatus.FAILED,
                )
            )
          }
        } else if (currentConn is PtyConnectionState.Installing && env?.isReady == true && installer.isEnvironmentReady(id)) {
          ptyBridge.connect(id)
        }
      }
    }

    viewModelScope.launch {
      ptyBridge.title.collect { title ->
        _uiState.update { it.copy(terminalTitle = title) }
      }
    }

    viewModelScope.launch {
      settingsRepository.settingsFlow.collect { saved ->
        _uiState.update {
          it.copy(
            fontSizeSp = saved.terminalFontSizeSp,
            colorScheme = saved.terminalColorScheme,
          )
        }
      }
    }
  }

  fun bindEnvironment(environmentId: String) {
    if (environmentId.isBlank()) return
    boundId = environmentId
    val env = repo.get(environmentId)
    if (env != null) {
      _uiState.update {
        it.copy(
          environmentId = env.id,
          environmentName = env.name,
          promptLabel = "${env.username}@${env.hostname}:~$",
        )
      }
    }
    viewModelScope.launch {
      ptyBridge.connect(environmentId)
    }
  }

  fun reconnect() {
    val targetId = boundId.ifBlank { _uiState.value.environmentId }
    if (targetId.isBlank()) return
    viewModelScope.launch {
      ptyBridge.connect(targetId)
    }
  }

  fun cancelInstall() {
    val targetId = boundId.ifBlank { _uiState.value.environmentId }
    if (targetId.isBlank()) return
    installer.cancelInstall(targetId)
  }

  fun retryInstall() {
    val targetId = boundId.ifBlank { _uiState.value.environmentId }
    if (targetId.isBlank()) return
    installer.startHttpsInstall(targetId)
  }

  fun onCommandInputChange(input: String) {
    AppLogger.debug("Terminal", "Command input changed (length=${input.length})")
    _uiState.update { it.copy(commandInput = input) }
  }

  fun sendCommand() {
    if (_uiState.value.connectionState !is PtyConnectionState.Active) return
    val command = _uiState.value.commandInput
    ptyBridge.writeLine(command)
    _uiState.update { it.copy(commandInput = "") }
  }

  fun onExtraKeyPress(key: String) {
    if (_uiState.value.connectionState !is PtyConnectionState.Active) return
    when (key) {
      "CTRL" -> {
        val next = !_uiState.value.ctrlArmed
        ptyBridge.ctrlArmed = next
        _uiState.update { it.copy(ctrlArmed = next) }
      }
      "ALT" -> {
        val next = !_uiState.value.altArmed
        ptyBridge.altArmed = next
        _uiState.update { it.copy(altArmed = next) }
      }
      else -> ptyBridge.sendExtraKey(key)
    }
  }

  fun clearTerminal() {
    ptyBridge.clearScrollback()
  }

  fun increaseFontSize() {
    AppLogger.info("Terminal", "Terminal font size increased (+1sp)")
    viewModelScope.launch { settingsRepository.stepTerminalFontSize(1) }
  }

  fun decreaseFontSize() {
    AppLogger.info("Terminal", "Terminal font size decreased (-1sp)")
    viewModelScope.launch { settingsRepository.stepTerminalFontSize(-1) }
  }

  fun pasteFromClipboard() {
    if (_uiState.value.connectionState !is PtyConnectionState.Active) return
    ptyBridge.pasteFromClipboard()
  }

  override fun onCleared() {
    ptyBridge.disconnect()
    super.onCleared()
  }
}
