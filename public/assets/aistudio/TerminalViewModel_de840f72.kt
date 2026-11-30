package com.example.ui.terminal

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.AppSettings
import com.example.data.SettingsRepository
import com.example.logging.AppLogger
import com.example.data.EnvironmentRepository
import com.example.terminal.FakeTerminalSession
import com.example.terminal.TerminalSession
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
  val outputText: String = "",
  val commandInput: String = "",
  val fontSizeSp: Int = AppSettings.DEFAULT_FONT_SIZE_SP,
  val colorScheme: TerminalColorScheme = TerminalColorScheme.CLASSIC_GREEN,
  val extraKeys: List<String> = listOf("ESC", "TAB", "CTRL", "ALT", "↑", "↓", "←", "→"),
)

class TerminalViewModel(
  private val settingsRepository: SettingsRepository,
  private val session: TerminalSession = FakeTerminalSession(),
) : ViewModel() {
  private val _uiState = MutableStateFlow(TerminalUiState())
  val uiState: StateFlow<TerminalUiState> = _uiState.asStateFlow()

  init {
    viewModelScope.launch {
      session.output.collect { text ->
        _uiState.update { it.copy(outputText = text) }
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
    val env = EnvironmentRepository.get().get(environmentId) ?: return
    _uiState.update {
      it.copy(
        environmentId = env.id,
        environmentName = env.name,
        promptLabel = "${env.username}@${env.hostname}:~$",
      )
    }
  }

  fun onCommandInputChange(input: String) {
    AppLogger.debug("Terminal", "Command input changed (length=${input.length})")
    _uiState.update { it.copy(commandInput = input) }
  }

  fun sendCommand() {
    val command = _uiState.value.commandInput
    AppLogger.info("Terminal", "TODO action: sendCommand(length=${command.length})")
    session.write(command)
    // TODO: Append newline, submit command to PTY, and clear command input buffer
  }

  fun onExtraKeyPress(key: String) {
    AppLogger.info("Terminal", "TODO action: onExtraKeyPress(key=$key)")
    session.write(key)
    // TODO: Translate virtual key label into ANSI/VT control sequence
  }

  fun clearTerminal() {
    AppLogger.info("Terminal", "TODO action: clearTerminal()")
    // TODO: Clear active terminal scrollback buffer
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
    AppLogger.info("Terminal", "TODO action: pasteFromClipboard()")
    // TODO: Read clipboard text and forward to TerminalSession.write()
  }

  companion object {
    fun factory(context: Context): ViewModelProvider.Factory {
      val appContext = context.applicationContext
      return object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
          return TerminalViewModel(SettingsRepository.getInstance(appContext)) as T
        }
      }
    }
  }
}
