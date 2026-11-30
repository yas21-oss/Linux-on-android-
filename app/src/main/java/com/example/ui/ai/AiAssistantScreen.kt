package com.example.ui.ai

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.ui.components.CyberBackground
import com.example.ui.components.CyberButton
import com.example.ui.components.CyberButtonStyle
import com.example.ui.components.CyberCard
import com.example.ui.components.CyberCutShape
import com.example.ui.components.CyberSectionLabel
import com.example.ui.components.GlitchTitle
import com.example.ui.components.performLightHaptic
import com.example.ui.theme.JetBrainsMonoFontFamily

private val QuickPrompts =
  listOf(
    "Update packages safely in PRoot",
    "Fix apt DNS resolution failed",
    "Install XFCE + TigerVNC",
    "Check open listening ports",
  )

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiAssistantScreen(
  environmentId: String?,
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
  viewModel: AiAssistantViewModel = viewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val clipboard = LocalClipboardManager.current
  val context = LocalContext.current
  val view = LocalView.current
  val listState = rememberLazyListState()

  LaunchedEffect(environmentId) { viewModel.bindEnvironment(environmentId) }

  LaunchedEffect(uiState.messages.size) {
    if (uiState.messages.isNotEmpty()) {
      listState.animateScrollToItem(uiState.messages.lastIndex)
    }
  }

  val isBusy =
    uiState.generationState is AiGenerationState.Loading ||
      uiState.generationState is AiGenerationState.Streaming

  CyberBackground(modifier = modifier.fillMaxSize(), animatedGrid = false) {
    Column(modifier = Modifier.fillMaxSize()) {
      TopAppBar(
        windowInsets =
          WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        navigationIcon = {
          IconButton(
            onClick = {
              performLightHaptic(view)
              onNavigateBack()
            },
            modifier = Modifier.testTag("ai_back_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
              contentDescription = stringResource(R.string.cd_back),
            )
          }
        },
        title = {
          Column {
            GlitchTitle(
              text = stringResource(R.string.ai_assistant_title),
              style = MaterialTheme.typography.titleLarge,
            )
            Text(
              text = uiState.environmentLabel.uppercase(),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        },
        actions = {
          IconButton(
            onClick = {
              performLightHaptic(view)
              viewModel.clearChat()
            },
            modifier = Modifier.testTag("ai_clear_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.DeleteOutline,
              contentDescription = stringResource(R.string.ai_clear_button),
            )
          }
        },
        colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            titleContentColor = MaterialTheme.colorScheme.onBackground,
          ),
      )

      Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
          state = listState,
          modifier = Modifier.fillMaxSize().widthIn(max = 720.dp),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          if (uiState.messages.isEmpty()) {
            item(key = "ai_welcome_card") {
              CyberCard(
                modifier = Modifier.fillMaxWidth().testTag("ai_welcome_card"),
                cutSize = 14.dp,
              ) {
                Column(
                  modifier = Modifier.fillMaxWidth().padding(18.dp),
                  verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                  ) {
                    Icon(
                      imageVector = Icons.Outlined.AutoAwesome,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.primary,
                      modifier = Modifier.size(20.dp),
                    )
                    CyberSectionLabel(text = "GEMINI 3.8 FLASH • FIREBASE AI LOGIC")
                  }
                  Text(
                    text = stringResource(R.string.ai_assistant_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
          }

          items(items = uiState.messages, key = { it.id }) { msg ->
            CyberCard(
              modifier = Modifier.fillMaxWidth(),
              cutSize = 12.dp,
              containerColor =
                if (msg.isUser) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                else MaterialTheme.colorScheme.surface,
              highlighted = !msg.isUser && msg.isStreaming,
            ) {
              Column(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  CyberSectionLabel(
                    text = if (msg.isUser) "YOU" else "GEMINI ASSISTANT",
                    color =
                      if (msg.isUser) MaterialTheme.colorScheme.secondary
                      else MaterialTheme.colorScheme.primary,
                  )
                  if (!msg.isUser && msg.text.isNotBlank() && !msg.isStreaming) {
                    IconButton(
                      onClick = {
                        clipboard.setText(AnnotatedString(msg.text))
                        Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                      },
                      modifier = Modifier.size(32.dp),
                    ) {
                      Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.ai_copy_response),
                        modifier = Modifier.size(16.dp),
                      )
                    }
                  }
                }

                if (msg.isStreaming && msg.text.isBlank()) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                  ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(
                      text = "Generating response…",
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                } else {
                  Text(
                    text = msg.text,
                    style =
                      MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurface,
                  )
                }
              }
            }
          }

          val errorState = uiState.generationState as? AiGenerationState.Error
          if (errorState != null) {
            item(key = "ai_error_banner") {
              Surface(
                shape = CyberCutShape(10.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.28f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth().testTag("ai_error_card"),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth().padding(12.dp),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                  )
                  Text(
                    text = errorState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                  )
                }
              }
            }
          }
        }
      }

      Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier =
          Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
      ) {
        Column(modifier = Modifier.fillMaxWidth()) {
          LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            items(QuickPrompts) { suggestion ->
              FilterChip(
                selected = false,
                enabled = !isBusy,
                onClick = { viewModel.sendPrompt(suggestion) },
                label = { Text(text = suggestion, style = MaterialTheme.typography.labelSmall) },
              )
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            OutlinedTextField(
              value = uiState.promptInput,
              onValueChange = viewModel::onPromptInputChange,
              placeholder = { Text(stringResource(R.string.ai_input_hint)) },
              singleLine = true,
              keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
              keyboardActions = KeyboardActions(onSend = { viewModel.sendPrompt() }),
              modifier = Modifier.weight(1f).testTag("ai_prompt_input"),
            )
            Spacer(modifier = Modifier.width(8.dp))
            CyberButton(
              onClick = { viewModel.sendPrompt() },
              enabled = !isBusy && uiState.promptInput.isNotBlank(),
              style = CyberButtonStyle.PRIMARY,
              cutSize = 8.dp,
              contentPadding = PaddingValues(0.dp),
              modifier = Modifier.size(48.dp).testTag("ai_send_button"),
            ) {
              Icon(
                imageVector = Icons.AutoMirrored.Rounded.Send,
                contentDescription = stringResource(R.string.ai_send_button),
              )
            }
          }
        }
      }
    }
  }
}
