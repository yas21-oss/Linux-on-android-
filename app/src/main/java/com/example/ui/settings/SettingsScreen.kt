package com.example.ui.settings

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.data.AppSettings
import com.example.runtime.BatteryOptimizationHelper
import com.example.ui.components.CyberButton
import com.example.ui.components.CyberButtonStyle
import com.example.ui.components.CyberCard
import com.example.ui.components.CyberCutShape
import com.example.ui.components.CyberSectionLabel
import com.example.ui.components.GlitchTitle
import com.example.ui.components.performLightHaptic
import com.example.ui.theme.AccentColor
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.TerminalColorScheme
import com.example.ui.theme.ThemeMode
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
  useWideLayout: Boolean,
  onOpenLogViewer: () -> Unit,
  onOpenAbout: () -> Unit = {},
  userEmail: String? = null,
  userDisplayName: String? = null,
  onSignOut: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
  viewModel: SettingsViewModel =
    viewModel(factory = SettingsViewModel.factory(LocalContext.current)),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current

  LaunchedEffect(viewModel) {
    viewModel.toastMessages.collect { msg ->
      Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }
  }

  if (uiState.showResetDialog) {
    AlertDialog(
      onDismissRequest = viewModel::dismissResetDialog,
      title = { Text(text = "Reset preferences?") },
      text = {
        Text(
          text =
            "This restores theme mode, accent color, terminal font size, terminal color scheme, and keep-screen-on to their defaults. Your Linux environments will not be affected."
        )
      },
      confirmButton = {
        TextButton(
          onClick = viewModel::confirmResetSettings,
          modifier = Modifier.testTag("settings_reset_confirm_button"),
        ) {
          Text(text = "Reset", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(
          onClick = viewModel::dismissResetDialog,
          modifier = Modifier.testTag("settings_reset_cancel_button"),
        ) {
          Text(text = "Cancel")
        }
      },
    )
  }

  if (uiState.showClearLogDialog) {
    val clearedMessage = stringResource(R.string.diagnostics_cleared_toast)
    AlertDialog(
      onDismissRequest = viewModel::dismissClearLogDialog,
      title = { Text(text = stringResource(R.string.diagnostics_clear_dialog_title)) },
      text = { Text(text = stringResource(R.string.diagnostics_clear_dialog_message)) },
      confirmButton = {
        TextButton(
          onClick = {
            viewModel.confirmClearLog()
            Toast.makeText(context, clearedMessage, Toast.LENGTH_SHORT).show()
          },
          modifier = Modifier.testTag("settings_clear_log_confirm_button"),
        ) {
          Text(
            text = stringResource(R.string.diagnostics_clear_confirm),
            color = MaterialTheme.colorScheme.error,
          )
        }
      },
      dismissButton = {
        TextButton(
          onClick = viewModel::dismissClearLogDialog,
          modifier = Modifier.testTag("settings_clear_log_cancel_button"),
        ) {
          Text(text = stringResource(R.string.diagnostics_clear_cancel))
        }
      },
    )
  }

  val topBarInsets =
    if (useWideLayout) {
      WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End)
    } else {
      WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    }

  Column(modifier = modifier.fillMaxSize()) {
    TopAppBar(
      windowInsets = topBarInsets,
      title = {
        Column {
          GlitchTitle(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.headlineMedium,
          )
          Text(
            text = stringResource(R.string.settings_subtitle).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      },
      colors =
        TopAppBarDefaults.topAppBarColors(
          containerColor = MaterialTheme.colorScheme.background,
          titleContentColor = MaterialTheme.colorScheme.onBackground,
        ),
    )

    if (useWideLayout) {
      Row(
        modifier =
          Modifier.fillMaxSize()
            .windowInsetsPadding(
              WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.End)
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        Column(
          modifier =
            Modifier.weight(1f)
              .fillMaxHeight()
              .verticalScroll(rememberScrollState())
              .padding(bottom = 12.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          if (onSignOut != null) {
            AccountAndSyncCard(
              userEmail = userEmail,
              userDisplayName = userDisplayName,
              onSignOut = onSignOut,
            )
          }
          AppearanceSettingsCard(uiState = uiState, viewModel = viewModel)
          MaintenanceSettingsCard(
            uiState = uiState,
            viewModel = viewModel,
            onOpenAbout = onOpenAbout,
          )
        }

        Column(
          modifier =
            Modifier.weight(1f)
              .fillMaxHeight()
              .verticalScroll(rememberScrollState())
              .padding(bottom = 12.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          TerminalAndDisplaySettingsCard(uiState = uiState, viewModel = viewModel)
          DiagnosticsSettingsCard(
            uiState = uiState,
            viewModel = viewModel,
            onOpenLogViewer = onOpenLogViewer,
          )
        }
      }
    } else {
      Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
          modifier =
            Modifier.fillMaxSize()
              .widthIn(max = 680.dp)
              .verticalScroll(rememberScrollState())
              .padding(horizontal = 16.dp, vertical = 12.dp),
          verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
          if (onSignOut != null) {
            AccountAndSyncCard(
              userEmail = userEmail,
              userDisplayName = userDisplayName,
              onSignOut = onSignOut,
            )
          }
          AppearanceSettingsCard(uiState = uiState, viewModel = viewModel)
          TerminalAndDisplaySettingsCard(uiState = uiState, viewModel = viewModel)
          MaintenanceSettingsCard(
            uiState = uiState,
            viewModel = viewModel,
            onOpenAbout = onOpenAbout,
          )
          DiagnosticsSettingsCard(
            uiState = uiState,
            viewModel = viewModel,
            onOpenLogViewer = onOpenLogViewer,
          )
          Spacer(modifier = Modifier.height(12.dp))
        }
      }
    }
  }
}

@Composable
private fun AccountAndSyncCard(
  userEmail: String?,
  userDisplayName: String?,
  onSignOut: () -> Unit,
) {
  val view = LocalView.current
  SettingsCardGroup(title = stringResource(R.string.settings_account_section)) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.AccountCircle,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(28.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
          val identityLabel =
            userDisplayName?.takeIf { it.isNotBlank() }
              ?: userEmail?.takeIf { it.isNotBlank() }
              ?: "Signed-in Account"
          Text(
            text = stringResource(R.string.settings_signed_in_as, identityLabel),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
          )
          if (!userEmail.isNullOrBlank() && userEmail != identityLabel) {
            Text(
              text = userEmail,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Text(
            text = stringResource(R.string.settings_cloud_sync_active),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }

      CyberButton(
        onClick = {
          performLightHaptic(view)
          onSignOut()
        },
        style = CyberButtonStyle.OUTLINED,
        modifier = Modifier.fillMaxWidth().testTag("settings_sign_out_button"),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Outlined.Logout,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = stringResource(R.string.settings_sign_out))
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceSettingsCard(uiState: SettingsUiState, viewModel: SettingsViewModel) {
  val view = LocalView.current
  SettingsCardGroup(title = "APPEARANCE") {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Text(
        text = "Theme Mode",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ThemeMode.entries.forEach { mode ->
          val selected = uiState.selectedThemeMode == mode
          FilterChip(
            selected = selected,
            onClick = {
              performLightHaptic(view)
              viewModel.selectThemeMode(mode)
            },
            label = { Text(mode.label) },
            modifier = Modifier.testTag("settings_theme_${mode.name}"),
          )
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      Text(
        text = "Accent Color",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        AccentColor.entries.forEach { accent ->
          val selected = uiState.selectedAccentColor == accent
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier =
              Modifier.clip(RoundedCornerShape(999.dp))
                .clickable {
                  performLightHaptic(view)
                  viewModel.selectAccentColor(accent)
                }
                .border(
                  width = if (selected) 1.5.dp else 1.dp,
                  color =
                    if (selected) accent.swatchDark else MaterialTheme.colorScheme.outline,
                  shape = RoundedCornerShape(999.dp),
                )
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("settings_accent_${accent.name}"),
          ) {
            Box(
              modifier = Modifier.size(16.dp).clip(CircleShape).background(accent.swatchDark),
              contentAlignment = Alignment.Center,
            ) {
              if (selected) {
                Icon(
                  imageVector = Icons.Outlined.Check,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onPrimary,
                  modifier = Modifier.size(12.dp),
                )
              }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = accent.label, style = MaterialTheme.typography.bodySmall)
          }
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      SettingsSwitchRow(
        title = stringResource(R.string.settings_reduce_effects_title),
        subtitle = stringResource(R.string.settings_reduce_effects_subtitle),
        checked = uiState.reduceEffects,
        onCheckedChange = viewModel::toggleReduceEffects,
        testTag = "settings_reduce_effects_switch",
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TerminalAndDisplaySettingsCard(
  uiState: SettingsUiState,
  viewModel: SettingsViewModel,
) {
  val view = LocalView.current
  SettingsCardGroup(title = "TERMINAL & DISPLAY") {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column {
          Text(
            text = "Terminal Font Size",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text =
              "${uiState.defaultTerminalFontSizeSp} sp (${AppSettings.MIN_FONT_SIZE_SP}–${AppSettings.MAX_FONT_SIZE_SP} sp)",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.testTag("settings_font_size_readout"),
          )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(
            onClick = {
              performLightHaptic(view)
              viewModel.decreaseDefaultFontSize()
            },
            enabled = uiState.defaultTerminalFontSizeSp > AppSettings.MIN_FONT_SIZE_SP,
            modifier = Modifier.testTag("settings_font_dec"),
          ) {
            Icon(Icons.Outlined.Remove, contentDescription = "Decrease font size")
          }
          IconButton(
            onClick = {
              performLightHaptic(view)
              viewModel.increaseDefaultFontSize()
            },
            enabled = uiState.defaultTerminalFontSizeSp < AppSettings.MAX_FONT_SIZE_SP,
            modifier = Modifier.testTag("settings_font_inc"),
          ) {
            Icon(Icons.Outlined.Add, contentDescription = "Increase font size")
          }
        }
      }

      Slider(
        value = uiState.defaultTerminalFontSizeSp.toFloat(),
        onValueChange = { viewModel.setTerminalFontSize(it.roundToInt()) },
        valueRange = AppSettings.MIN_FONT_SIZE_SP.toFloat()..AppSettings.MAX_FONT_SIZE_SP.toFloat(),
        steps = AppSettings.MAX_FONT_SIZE_SP - AppSettings.MIN_FONT_SIZE_SP - 1,
        modifier = Modifier.fillMaxWidth().testTag("settings_font_size_slider"),
      )

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      Text(
        text = "Terminal Color Scheme",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
      )

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        TerminalColorScheme.entries.forEach { scheme ->
          val selected = uiState.terminalColorScheme == scheme
          FilterChip(
            selected = selected,
            onClick = {
              performLightHaptic(view)
              viewModel.selectTerminalColorScheme(scheme)
            },
            leadingIcon = {
              Box(
                modifier =
                  Modifier.size(12.dp)
                    .clip(CircleShape)
                    .background(scheme.backgroundColor)
                    .border(1.dp, scheme.promptColor, CircleShape)
              )
            },
            label = { Text(scheme.label) },
            modifier = Modifier.testTag("settings_terminal_scheme_${scheme.name}"),
          )
        }
      }

      TerminalPreviewBox(
        scheme = uiState.terminalColorScheme,
        fontSizeSp = uiState.defaultTerminalFontSizeSp,
      )

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      Text(
        text = "Default Login Shell",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("/bin/bash", "/bin/zsh", "/bin/sh").forEach { shell ->
          FilterChip(
            selected = uiState.defaultShell == shell,
            onClick = {
              performLightHaptic(view)
              viewModel.selectDefaultShell(shell)
            },
            label = { Text(shell, style = MaterialTheme.typography.labelMedium) },
            modifier = Modifier.testTag("settings_shell_$shell"),
          )
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      SettingsSwitchRow(
        title = "Keep Screen On",
        subtitle = "Keep the display awake while YAS is open",
        checked = uiState.keepScreenAwake,
        onCheckedChange = viewModel::toggleKeepScreenAwake,
        testTag = "settings_keep_awake_switch",
      )

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      SettingsSwitchRow(
        title = "WebView Hardware Acceleration",
        subtitle = "Enable GPU compositing for Desktop sessions",
        checked = uiState.hardwareAcceleration,
        onCheckedChange = viewModel::toggleHardwareAcceleration,
        testTag = "settings_hw_accel_switch",
      )
    }
  }
}

@Composable
private fun MaintenanceSettingsCard(
  uiState: SettingsUiState,
  viewModel: SettingsViewModel,
  onOpenAbout: () -> Unit,
) {
  SettingsCardGroup(title = "MAINTENANCE") {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        CyberButton(
          onClick = { viewModel.clearDownloadCache() },
          style = CyberButtonStyle.OUTLINED,
          modifier = Modifier.weight(1f).testTag("settings_clear_cache_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.DeleteSweep,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text("Clear Cache")
        }
        CyberButton(
          onClick = { viewModel.requestResetSettings() },
          style = CyberButtonStyle.OUTLINED,
          modifier = Modifier.weight(1f).testTag("settings_reset_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Restore,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text("Reset")
        }
      }

      val context = LocalContext.current
      val isBatteryUnrestricted = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
      CyberButton(
        onClick = {
          if (!isBatteryUnrestricted) {
            BatteryOptimizationHelper.createIgnoreBatteryOptimizationsIntent(context)?.let { intent ->
              runCatching { context.startActivity(intent) }
            }
          }
        },
        enabled = !isBatteryUnrestricted,
        style = CyberButtonStyle.OUTLINED,
        modifier = Modifier.fillMaxWidth().testTag("settings_battery_protection_button"),
      ) {
        Icon(
          imageVector = Icons.Outlined.BatteryChargingFull,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text =
            if (isBatteryUnrestricted) stringResource(R.string.settings_battery_protection_granted)
            else stringResource(R.string.settings_battery_protection_title)
        )
      }

      if (!isBatteryUnrestricted) {
        Text(
          text = stringResource(R.string.settings_battery_protection_prompt),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      CyberButton(
        onClick = onOpenAbout,
        style = CyberButtonStyle.TONAL,
        modifier = Modifier.fillMaxWidth().testTag("settings_about_button"),
      ) {
        Icon(
          imageVector = Icons.Outlined.Info,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = stringResource(R.string.settings_about_licenses))
      }

      Text(
        text = "YAS ${uiState.appVersion} • Self-Contained PRoot Runtime",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun DiagnosticsSettingsCard(
  uiState: SettingsUiState,
  viewModel: SettingsViewModel,
  onOpenLogViewer: () -> Unit,
) {
  val context = LocalContext.current
  val clipboardManager = LocalClipboardManager.current
  val emptyToast = stringResource(R.string.diagnostics_empty_toast)
  val shareChooserTitle = stringResource(R.string.diagnostics_share_chooser)
  val shareUnavailable = stringResource(R.string.diagnostics_share_unavailable)

  SettingsCardGroup(title = stringResource(R.string.diagnostics_section_title)) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      SettingsSwitchRow(
        title = stringResource(R.string.diagnostics_verbose_title),
        subtitle = stringResource(R.string.diagnostics_verbose_subtitle),
        checked = uiState.verboseLogging,
        onCheckedChange = viewModel::toggleVerboseLogging,
        testTag = "settings_verbose_logging_switch",
      )

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      CyberButton(
        onClick = { viewModel.runNetworkTest() },
        enabled = !uiState.isRunningNetworkTest,
        style = CyberButtonStyle.OUTLINED,
        modifier = Modifier.fillMaxWidth().testTag("settings_network_test_button"),
      ) {
        if (uiState.isRunningNetworkTest) {
          CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary,
          )
        } else {
          Icon(
            imageVector = Icons.Outlined.NetworkCheck,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text =
            if (uiState.isRunningNetworkTest) stringResource(R.string.settings_network_test_running)
            else stringResource(R.string.settings_network_test_button),
        )
      }

      val netSummary = uiState.networkTestSummary
      if (netSummary != null) {
        val statusBorder =
          when (uiState.networkTestSuccess) {
            true -> MaterialTheme.colorScheme.primary
            false -> MaterialTheme.colorScheme.error
            null -> MaterialTheme.colorScheme.outline
          }
        Surface(
          shape = CyberCutShape(8.dp),
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          border = BorderStroke(1.dp, statusBorder),
          modifier = Modifier.fillMaxWidth().testTag("settings_network_test_result"),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Text(
              text = netSummary,
              style = MaterialTheme.typography.labelMedium,
              color = statusBorder,
            )
            val netDetail = uiState.networkTestDetail
            if (!netDetail.isNullOrBlank()) {
              Text(
                text = netDetail,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }

      CyberButton(
        onClick = onOpenLogViewer,
        style = CyberButtonStyle.TONAL,
        modifier = Modifier.fillMaxWidth().testTag("settings_view_log_button"),
      ) {
        Icon(
          imageVector = Icons.Outlined.Description,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = stringResource(R.string.diagnostics_view_log))
      }

      CyberButton(
        onClick = {
          val snippet = viewModel.getLastLogLinesForClipboard()
          if (snippet.isBlank()) {
            Toast.makeText(context, emptyToast, Toast.LENGTH_SHORT).show()
          } else {
            clipboardManager.setText(AnnotatedString(snippet))
            val lineCount = snippet.lineSequence().count()
            Toast.makeText(
                context,
                context.getString(R.string.diagnostics_copied_toast, lineCount),
                Toast.LENGTH_SHORT,
              )
              .show()
          }
        },
        style = CyberButtonStyle.OUTLINED,
        modifier = Modifier.fillMaxWidth().testTag("settings_copy_log_button"),
      ) {
        Icon(
          imageVector = Icons.Outlined.ContentCopy,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = stringResource(R.string.diagnostics_copy_log))
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        CyberButton(
          onClick = {
            val file = viewModel.getShareableLogFile()
            if (file == null) {
              Toast.makeText(context, shareUnavailable, Toast.LENGTH_SHORT).show()
            } else {
              val uri =
                FileProvider.getUriForFile(
                  context,
                  "${context.packageName}.fileprovider",
                  file,
                )
              val shareIntent =
                Intent(Intent.ACTION_SEND).apply {
                  type = "text/plain"
                  putExtra(Intent.EXTRA_STREAM, uri)
                  addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
              context.startActivity(Intent.createChooser(shareIntent, shareChooserTitle))
            }
          },
          style = CyberButtonStyle.OUTLINED,
          modifier = Modifier.weight(1f).testTag("settings_share_log_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Share,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(text = stringResource(R.string.diagnostics_share_log))
        }

        CyberButton(
          onClick = { viewModel.requestClearLog() },
          style = CyberButtonStyle.DANGER,
          modifier = Modifier.weight(1f).testTag("settings_clear_log_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.DeleteOutline,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(text = stringResource(R.string.diagnostics_clear_log))
        }
      }
    }
  }
}

@Composable
private fun TerminalPreviewBox(
  scheme: TerminalColorScheme,
  fontSizeSp: Int,
) {
  Surface(
    modifier = Modifier.fillMaxWidth().testTag("settings_terminal_preview_box"),
    shape = CyberCutShape(10.dp),
    color = scheme.backgroundColor,
    border = BorderStroke(1.dp, scheme.borderColor),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text(
        text = "PREVIEW • ${scheme.label.uppercase()} • ${fontSizeSp}SP",
        style = MaterialTheme.typography.labelSmall,
        color = scheme.promptColor.copy(alpha = 0.85f),
      )
      Text(
        text =
          buildAnnotatedString {
            withStyle(SpanStyle(color = scheme.promptColor)) { append("dev@linuxbox:~$ ") }
            withStyle(SpanStyle(color = scheme.textColor)) { append("uname -sr\n") }
            withStyle(SpanStyle(color = scheme.textColor)) { append("Linux 6.8.0-linuxbox\n") }
            withStyle(SpanStyle(color = scheme.promptColor)) { append("dev@linuxbox:~$ ") }
            withStyle(SpanStyle(color = scheme.textColor)) { append("_") }
          },
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = fontSizeSp.sp,
        lineHeight = (fontSizeSp + 6).sp,
      )
    }
  }
}

@Composable
private fun SettingsCardGroup(title: String, content: @Composable () -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    CyberSectionLabel(text = title)
    CyberCard(
      modifier = Modifier.fillMaxWidth(),
      cutSize = 14.dp,
    ) {
      content()
    }
  }
}

@Composable
private fun SettingsSwitchRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  testTag: String,
) {
  val view = LocalView.current
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Switch(
      checked = checked,
      onCheckedChange = { newValue ->
        performLightHaptic(view)
        onCheckedChange(newValue)
      },
      modifier = Modifier.testTag(testTag),
    )
  }
}
