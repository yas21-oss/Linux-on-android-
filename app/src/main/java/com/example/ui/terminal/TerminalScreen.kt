package com.example.ui.terminal

import android.util.TypedValue
import android.view.ViewGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.TextDecrease
import androidx.compose.material.icons.outlined.TextIncrease
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.data.AppSettings
import com.example.model.EnvironmentInstallStatus
import com.example.terminal.PtyConnectionState
import com.example.ui.components.CyberButton
import com.example.ui.components.CyberButtonStyle
import com.example.ui.components.CyberCard
import com.example.ui.components.CyberCutShape
import com.example.ui.components.GlitchTitle
import com.example.ui.components.MissingProotBinaryCard
import com.example.ui.components.performLightHaptic
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.termux.terminal.TerminalColors
import com.termux.terminal.TextStyle
import com.termux.view.TerminalView

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalScreen(
  environmentId: String,
  useWideLayout: Boolean,
  onNavigateBack: () -> Unit,
  onOpenAbout: () -> Unit = {},
  onOpenAiAssistant: (String) -> Unit = {},
  modifier: Modifier = Modifier,
  viewModel: TerminalViewModel = viewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val scheme = uiState.colorScheme
  val view = LocalView.current
  val isSessionActive = uiState.connectionState is PtyConnectionState.Active

  LaunchedEffect(environmentId) { viewModel.bindEnvironment(environmentId) }

  DisposableEffect(viewModel) {
    onDispose { viewModel.ptyBridge.attachView(null) }
  }

  Column(modifier = modifier.fillMaxSize().background(scheme.backgroundColor)) {
    val activeHeaderSubtitle =
      when (val conn = uiState.connectionState) {
        is PtyConnectionState.Active ->
          uiState.terminalTitle.ifBlank { "${uiState.promptLabel} (${conn.shellPath})" }
        is PtyConnectionState.MissingBinaries -> "PROOT BINARIES MISSING"
        is PtyConnectionState.Installing ->
          "${conn.installStatus.label.uppercase()} • BLOCKED UNTIL READY"
        is PtyConnectionState.NotInstalled -> "ROOTFS NOT INSTALLED"
        is PtyConnectionState.Connecting -> "CONNECTING PTY..."
        is PtyConnectionState.Exited -> "EXITED (${conn.exitCode})"
        is PtyConnectionState.Error -> "PTY ERROR"
        PtyConnectionState.Idle -> uiState.promptLabel
      }

    if (useWideLayout) {
      Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
              )
              .heightIn(min = 48.dp)
              .padding(horizontal = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(
            onClick = {
              performLightHaptic(view)
              onNavigateBack()
            },
            modifier = Modifier.testTag("terminal_back_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
              contentDescription = stringResource(R.string.cd_back),
            )
          }
          GlitchTitle(
            text = "${uiState.environmentName} • $activeHeaderSubtitle • ${uiState.fontSizeSp}sp",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
          )
          TerminalToolbarActions(
            uiState = uiState,
            viewModel = viewModel,
            onOpenAiAssistant = { onOpenAiAssistant(environmentId) },
          )
        }
      }
    } else {
      TopAppBar(
        windowInsets =
          WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        navigationIcon = {
          IconButton(
            onClick = {
              performLightHaptic(view)
              onNavigateBack()
            },
            modifier = Modifier.testTag("terminal_back_button"),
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
              text = uiState.environmentName,
              style = MaterialTheme.typography.titleMedium,
            )
            Text(
              text = "$activeHeaderSubtitle • ${uiState.fontSizeSp}sp".uppercase(),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        },
        actions = {
          TerminalToolbarActions(
            uiState = uiState,
            viewModel = viewModel,
            onOpenAiAssistant = { onOpenAiAssistant(environmentId) },
          )
        },
        colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
          ),
      )
    }

    Box(
      modifier =
        Modifier.weight(1f)
          .fillMaxWidth()
          .background(scheme.backgroundColor)
          .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
          .testTag("terminal_output_viewport"),
      contentAlignment = Alignment.Center,
    ) {
      when (val conn = uiState.connectionState) {
        is PtyConnectionState.Active -> {
          val viewClient = remember(viewModel) { viewModel.ptyBridge.createViewClient() }
          AndroidView(
            modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 2.dp),
            factory = { ctx ->
              TerminalView(ctx, null).apply {
                layoutParams =
                  ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                  )
                isFocusable = true
                isFocusableInTouchMode = true
                keepScreenOn = true
                setTerminalViewClient(viewClient)
                setBackgroundColor(scheme.backgroundColor.toArgb())
                val px =
                  TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP,
                    uiState.fontSizeSp.toFloat(),
                    ctx.resources.displayMetrics,
                  ).toInt()
                setTextSize(px)
                viewModel.ptyBridge.attachView(this)
              }
            },
            update = { tv ->
              tv.setBackgroundColor(scheme.backgroundColor.toArgb())
              val px =
                TypedValue.applyDimension(
                  TypedValue.COMPLEX_UNIT_SP,
                  uiState.fontSizeSp.toFloat(),
                  tv.resources.displayMetrics,
                ).toInt()
              tv.setTextSize(px)
              val colors = conn.session.emulator?.mColors?.mCurrentColors
              if (colors != null) {
                colors[TextStyle.COLOR_INDEX_BACKGROUND] = scheme.backgroundColor.toArgb()
                colors[TextStyle.COLOR_INDEX_FOREGROUND] = scheme.textColor.toArgb()
                colors[TextStyle.COLOR_INDEX_CURSOR] = scheme.borderColor.toArgb()
              } else {
                TerminalColors.COLOR_SCHEME.mDefaultColors[TextStyle.COLOR_INDEX_BACKGROUND] =
                  scheme.backgroundColor.toArgb()
                TerminalColors.COLOR_SCHEME.mDefaultColors[TextStyle.COLOR_INDEX_FOREGROUND] =
                  scheme.textColor.toArgb()
              }
              viewModel.ptyBridge.attachView(tv)
              tv.onScreenUpdated()
            },
          )
        }

        is PtyConnectionState.MissingBinaries -> {
          Box(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            contentAlignment = Alignment.Center,
          ) {
            MissingProotBinaryCard(
              status = conn.status,
              onRecheck = { viewModel.reconnect() },
              onOpenAbout = onOpenAbout,
              modifier = Modifier.widthIn(max = 560.dp),
            )
          }
        }

        is PtyConnectionState.Installing -> {
          TerminalInstallingCard(
            state = conn,
            onRetryInstall = { viewModel.retryInstall() },
            onCancelInstall = {
              viewModel.cancelInstall()
              onNavigateBack()
            },
            onNavigateBack = onNavigateBack,
          )
        }

        is PtyConnectionState.NotInstalled -> {
          TerminalStatusCard(
            title = "Rootfs Not Installed",
            message =
              "\"${conn.environmentName}\" is not ready yet. Return to Home to download over HTTPS or import a local tarball.",
            actionLabel = "Back to Home",
            onAction = onNavigateBack,
          )
        }

        is PtyConnectionState.Exited -> {
          val exitTitle =
            when (conn.exitCode) {
              0 -> "PTY Session Ended (exit 0)"
              127 -> "Command Not Found (exit 127)"
              126 -> "Permission Denied (exit 126)"
              else -> "PTY Session Failed (exit ${conn.exitCode})"
            }
          val exitMessage =
            when (conn.exitCode) {
              0 -> "The shell (${conn.targetCommand}) exited cleanly with status 0."
              127 -> "Command not found: ${conn.targetCommand}. The shell or required shared library was not found inside rootfs. Open Settings -> View log for full PRoot launch diagnostics."
              126 -> "Permission denied executing ${conn.targetCommand}. Check execute permissions in rootfs."
              else -> "Shell process (${conn.targetCommand}) exited with non-zero status ${conn.exitCode}. Open Settings -> View log for full PRoot launch diagnostics."
            }
          TerminalStatusCard(
            title = exitTitle,
            message = exitMessage,
            actionLabel = "Reconnect PTY",
            onAction = { viewModel.reconnect() },
            isError = conn.exitCode != 0,
          )
        }

        is PtyConnectionState.Error -> {
          TerminalStatusCard(
            title = "Terminal Startup Failed",
            message = conn.message,
            actionLabel = "Retry PTY",
            onAction = { viewModel.reconnect() },
            isError = true,
          )
        }

        PtyConnectionState.Connecting,
        PtyConnectionState.Idle -> {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Text(
              text = "Attaching PRoot PTY session...",
              style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    HorizontalDivider(color = scheme.borderColor)

    Surface(
      color = MaterialTheme.colorScheme.surface,
      modifier =
        Modifier.fillMaxWidth()
          .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
          .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
    ) {
      Column(modifier = Modifier.fillMaxWidth()) {
        LazyRow(
          contentPadding =
            PaddingValues(horizontal = 12.dp, vertical = if (useWideLayout) 6.dp else 8.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(uiState.extraKeys) { keyLabel ->
            val armed =
              (keyLabel == "CTRL" && uiState.ctrlArmed) || (keyLabel == "ALT" && uiState.altArmed)
            Surface(
              shape = CyberCutShape(6.dp),
              color =
                if (armed) MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                else MaterialTheme.colorScheme.surfaceContainerHigh,
              border =
                BorderStroke(
                  1.dp,
                  if (armed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                ),
              modifier =
                Modifier.testTag("terminal_key_$keyLabel")
                  .clickable(enabled = isSessionActive) {
                    performLightHaptic(view)
                    viewModel.onExtraKeyPress(keyLabel)
                  },
            ) {
              Text(
                text = keyLabel,
                style = MaterialTheme.typography.labelMedium,
                color =
                  if (isSessionActive) MaterialTheme.colorScheme.primary
                  else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                modifier =
                  Modifier.padding(
                    horizontal = 14.dp,
                    vertical = if (useWideLayout) 8.dp else 10.dp,
                  ),
              )
            }
          }
        }

        Row(
          modifier =
            Modifier.fillMaxWidth()
              .padding(start = 12.dp, end = 12.dp, bottom = if (useWideLayout) 8.dp else 12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedTextField(
            value = uiState.commandInput,
            onValueChange = viewModel::onCommandInputChange,
            enabled = isSessionActive,
            placeholder = { Text(stringResource(R.string.terminal_input_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { viewModel.sendCommand() }),
            modifier = Modifier.weight(1f).testTag("terminal_command_input"),
          )
          Spacer(modifier = Modifier.width(8.dp))
          CyberButton(
            onClick = { viewModel.sendCommand() },
            enabled = isSessionActive,
            style = CyberButtonStyle.PRIMARY,
            cutSize = 8.dp,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.size(48.dp).testTag("terminal_send_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.Send,
              contentDescription = stringResource(R.string.terminal_send),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun TerminalInstallingCard(
  state: PtyConnectionState.Installing,
  onRetryInstall: () -> Unit,
  onCancelInstall: () -> Unit,
  onNavigateBack: () -> Unit,
) {
  val isFailed = state.installStatus == EnvironmentInstallStatus.FAILED
  val installState = state.installState
  val mbDone = (installState?.bytesProcessed ?: 0L) / (1024L * 1024L)
  val totalMb =
    if ((installState?.totalBytes ?: -1L) > 0L) {
      "${(installState!!.totalBytes / (1024L * 1024L))} MB"
    } else {
      "..."
    }
  val pctText =
    installState?.fraction?.let { "${(it * 100f).toInt().coerceIn(0, 100)}%" } ?: "Active"

  Box(
    modifier = Modifier.fillMaxSize().padding(20.dp),
    contentAlignment = Alignment.Center,
  ) {
    CyberCard(
      modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth().testTag("terminal_installing_card"),
      cutSize = 14.dp,
      borderColor = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
      accentColor = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
      highlighted = !isFailed,
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(
          text =
            if (isFailed) "Rootfs Installation Failed"
            else "Installing ${state.environmentName}",
          style = MaterialTheme.typography.titleMedium,
          color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
          textAlign = TextAlign.Center,
        )
        Text(
          text =
            if (isFailed) {
              installState?.errorMessage ?: "The rootfs install did not complete. Terminal remains locked until READY."
            } else {
              val detail = installState?.detail?.ifBlank { state.installStatus.label } ?: state.installStatus.label
              "$detail ($mbDone MB / $totalMb • $pctText)"
            },
          style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )
        if (!isFailed) {
          val fraction = installState?.fraction
          if (fraction != null) {
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
          } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
          }
          Text(
            text = "Terminal shell unlocks automatically when rootfs setup finishes.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          if (isFailed) {
            CyberButton(
              onClick = onRetryInstall,
              style = CyberButtonStyle.PRIMARY,
              modifier = Modifier.weight(1f).testTag("terminal_retry_install_button"),
            ) {
              Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text(text = "Resume Install")
            }
          } else {
            CyberButton(
              onClick = onCancelInstall,
              style = CyberButtonStyle.DANGER,
              modifier = Modifier.weight(1f).testTag("terminal_cancel_install_button"),
            ) {
              Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text(text = "Cancel")
            }
          }
          CyberButton(
            onClick = onNavigateBack,
            style = CyberButtonStyle.OUTLINED,
            modifier = Modifier.weight(1f),
          ) {
            Text(text = "Return Home")
          }
        }
      }
    }
  }
}

@Composable
private fun TerminalStatusCard(
  title: String,
  message: String,
  actionLabel: String,
  onAction: () -> Unit,
  isError: Boolean = false,
) {
  Box(
    modifier = Modifier.fillMaxSize().padding(20.dp),
    contentAlignment = Alignment.Center,
  ) {
    CyberCard(
      modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
      cutSize = 14.dp,
      borderColor = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline,
      accentColor = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (isError) {
          Icon(
            imageVector = Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(28.dp),
          )
        }
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium,
          color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
          textAlign = TextAlign.Center,
        )
        Text(
          text = message,
          style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )
        CyberButton(
          onClick = onAction,
          style = CyberButtonStyle.TONAL,
          modifier = Modifier.testTag("terminal_reconnect_button"),
        ) {
          Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text(text = actionLabel)
        }
      }
    }
  }
}

@Composable
private fun TerminalToolbarActions(
  uiState: TerminalUiState,
  viewModel: TerminalViewModel,
  onOpenAiAssistant: () -> Unit,
) {
  val view = LocalView.current
  val isSessionActive = uiState.connectionState is PtyConnectionState.Active
  IconButton(
    onClick = {
      performLightHaptic(view)
      onOpenAiAssistant()
    },
    modifier = Modifier.testTag("terminal_ai_button"),
  ) {
    Icon(
      imageVector = Icons.Outlined.AutoAwesome,
      contentDescription = stringResource(R.string.terminal_ai_assistant_cd),
    )
  }
  IconButton(
    onClick = {
      performLightHaptic(view)
      viewModel.decreaseFontSize()
    },
    enabled = uiState.fontSizeSp > AppSettings.MIN_FONT_SIZE_SP,
    modifier = Modifier.testTag("terminal_font_dec_button"),
  ) {
    Icon(
      imageVector = Icons.Outlined.TextDecrease,
      contentDescription = stringResource(R.string.terminal_font_dec),
    )
  }
  IconButton(
    onClick = {
      performLightHaptic(view)
      viewModel.increaseFontSize()
    },
    enabled = uiState.fontSizeSp < AppSettings.MAX_FONT_SIZE_SP,
    modifier = Modifier.testTag("terminal_font_inc_button"),
  ) {
    Icon(
      imageVector = Icons.Outlined.TextIncrease,
      contentDescription = stringResource(R.string.terminal_font_inc),
    )
  }
  IconButton(
    onClick = {
      performLightHaptic(view)
      viewModel.pasteFromClipboard()
    },
    enabled = isSessionActive,
    modifier = Modifier.testTag("terminal_paste_button"),
  ) {
    Icon(
      imageVector = Icons.Outlined.ContentPaste,
      contentDescription = stringResource(R.string.terminal_paste),
    )
  }
  IconButton(
    onClick = {
      performLightHaptic(view)
      viewModel.clearTerminal()
    },
    enabled = isSessionActive,
    modifier = Modifier.testTag("terminal_clear_button"),
  ) {
    Icon(
      imageVector = Icons.Outlined.CleaningServices,
      contentDescription = stringResource(R.string.terminal_clear),
    )
  }
}
