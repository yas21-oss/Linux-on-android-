package com.example.ui.ai

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.EnvironmentRepository
import com.example.navigation.LinuxBoxRoutes
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

private const val TAG = "AiAssistantVM"

data class AiChatMessage(
  val id: Long,
  val isUser: Boolean,
  val text: String,
  val isStreaming: Boolean = false,
)

sealed interface AiGenerationState {
  data object Idle : AiGenerationState
  data object Loading : AiGenerationState
  data class Streaming(val text: String) : AiGenerationState
  data class Success(val text: String) : AiGenerationState
  data class Error(val message: String) : AiGenerationState
}

data class AiAssistantUiState(
  val environmentId: String = "",
  val environmentLabel: String = "General Linux Workspace",
  val promptInput: String = "",
  val messages: List<AiChatMessage> = emptyList(),
  val generationState: AiGenerationState = AiGenerationState.Idle,
)

class AiAssistantViewModel : ViewModel() {
  private val model by lazy {
    Firebase.ai.generativeModel(
      modelName = "gemini-3.8-flash",
      systemInstruction =
        content {
          text(
            "You are a concise Linux systems and PRoot container assistant inside the YAS Android app. " +
              "Help users with Ubuntu, Debian, Kali, Arch Linux ARM, Alpine, Fedora, openSUSE, and Void Linux shell commands, " +
              "package managers (apt, pacman, apk, dnf, zypper, xbps), XFCE/LXDE + TigerVNC + noVNC troubleshooting, " +
              "networking/DNS (/etc/resolv.conf), and bash scripts. " +
              "Keep answers practical and include copyable shell commands in fenced ```sh blocks when helpful. " +
              "Remember non-root containers run under PRoot on Android without systemd init and cannot load kernel drivers."
          )
        },
    )
  }

  private val _uiState = MutableStateFlow(AiAssistantUiState())
  val uiState: StateFlow<AiAssistantUiState> = _uiState.asStateFlow()

  private var nextMessageId = 1L

  fun bindEnvironment(environmentId: String?) {
    val cleanId = LinuxBoxRoutes.sanitizeOptionalEnvId(environmentId).orEmpty()
    val env =
      if (cleanId.isNotEmpty()) runCatching { EnvironmentRepository.get().get(cleanId) }.getOrNull()
      else null
    val label =
      if (env != null) {
        "${env.name} • ${env.distroDisplayName} ${env.distroVersionTag} (${env.targetArch}, ${env.username}@${env.hostname})"
      } else {
        "General Linux Workspace"
      }
    _uiState.update { it.copy(environmentId = cleanId, environmentLabel = label) }
  }

  fun onPromptInputChange(value: String) {
    _uiState.update { it.copy(promptInput = value) }
  }

  fun clearChat() {
    _uiState.update {
      it.copy(
        messages = emptyList(),
        generationState = AiGenerationState.Idle,
      )
    }
  }

  fun sendPrompt(overridePrompt: String? = null) {
    val rawPrompt = (overridePrompt ?: _uiState.value.promptInput).trim()
    if (rawPrompt.isEmpty()) return
    if (_uiState.value.generationState is AiGenerationState.Loading ||
      _uiState.value.generationState is AiGenerationState.Streaming
    ) {
      return
    }

    val contextLabel = _uiState.value.environmentLabel
    val userMessage =
      AiChatMessage(id = nextMessageId++, isUser = true, text = rawPrompt, isStreaming = false)
    val assistantId = nextMessageId++

    _uiState.update { state ->
      state.copy(
        promptInput = if (overridePrompt == null) "" else state.promptInput,
        messages =
          state.messages +
            userMessage +
            AiChatMessage(id = assistantId, isUser = false, text = "", isStreaming = true),
        generationState = AiGenerationState.Loading,
      )
    }

    val fullPrompt =
      "Target environment context: $contextLabel\n\nUser request:\n$rawPrompt"

    viewModelScope.launch {
      val accumulated = StringBuilder()
      try {
        withTimeout(60_000L) {
          model.generateContentStream(fullPrompt).collect { chunk ->
            val piece = chunk.text.orEmpty()
            if (piece.isNotEmpty()) {
              accumulated.append(piece)
              val textSoFar = accumulated.toString()
              _uiState.update { state ->
                state.copy(
                  messages =
                    state.messages.map { msg ->
                      if (msg.id == assistantId) msg.copy(text = textSoFar, isStreaming = true) else msg
                    },
                  generationState = AiGenerationState.Streaming(textSoFar),
                )
              }
            }
          }
        }

        val finalText = accumulated.toString().trim()
        if (finalText.isNotEmpty()) {
          _uiState.update { state ->
            state.copy(
              messages =
                state.messages.map { msg ->
                  if (msg.id == assistantId) msg.copy(text = finalText, isStreaming = false) else msg
                },
              generationState = AiGenerationState.Success(finalText),
            )
          }
        } else {
          val emptyError = "Gemini returned an empty response."
          removePlaceholderMessage(assistantId, emptyError)
        }
      } catch (e: TimeoutCancellationException) {
        Log.e(TAG, "Gemini generation timed out after 60s", e)
        removePlaceholderMessage(
          assistantId,
          "Request timed out after 60 seconds. Please check your connection and retry.",
        )
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Firebase AI Logic generation failed", e)
        removePlaceholderMessage(
          assistantId,
          e.localizedMessage ?: "Gemini request failed.",
        )
      }
    }
  }

  private fun removePlaceholderMessage(assistantId: Long, errorMessage: String) {
    _uiState.update { state ->
      state.copy(
        messages =
          state.messages
            .filterNot { it.id == assistantId && it.text.isBlank() }
            .map { msg -> if (msg.id == assistantId) msg.copy(isStreaming = false) else msg },
        generationState = AiGenerationState.Error(errorMessage),
      )
    }
  }
}
