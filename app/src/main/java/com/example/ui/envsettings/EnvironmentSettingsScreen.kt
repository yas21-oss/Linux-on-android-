package com.example.ui.envsettings

import android.widget.Toast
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.model.AutoOpenTarget
import com.example.model.DesktopResolutionPreset
import com.example.model.EnvironmentSettings
import com.example.runtime.RootCapabilityInfo
import com.example.ui.components.CyberButton
import com.example.ui.components.CyberButtonStyle
import com.example.ui.components.CyberCard
import com.example.ui.components.CyberSectionLabel
import com.example.ui.components.GlitchTitle
import com.example.ui.components.performLightHaptic
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnvironmentSettingsScreen(
  environmentId: String,
  useWideLayout: Boolean,
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
  viewModel: EnvironmentSettingsViewModel = viewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val view = LocalView.current
  val savedToastText = stringResource(R.string.env_settings_saved_toast)

  LaunchedEffect(environmentId) { viewModel.bindEnvironment(environmentId) }

  val onSaveClick = {
    viewModel.saveEnvironmentSettings(uiState.environmentId, uiState.settings)
    Toast.makeText(context, savedToastText, Toast.LENGTH_SHORT).show()
    onNavigateBack()
  }

  Column(modifier = modifier.fillMaxSize().imePadding()) {
    TopAppBar(
      windowInsets =
        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
      navigationIcon = {
        IconButton(
          onClick = {
            performLightHaptic(view)
            onNavigateBack()
          },
          modifier = Modifier.testTag("env_settings_back_button"),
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
            text = stringResource(R.string.env_settings_title),
            style = MaterialTheme.typography.titleLarge,
          )
          if (uiState.distroSummary.isNotBlank()) {
            Text(
              text = "${uiState.settings.name.ifBlank { uiState.environmentId }} • ${uiState.distroSummary}".uppercase(),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
        }
      },
      colors =
        TopAppBarDefaults.topAppBarColors(
          containerColor = MaterialTheme.colorScheme.surface,
          titleContentColor = MaterialTheme.colorScheme.onSurface,
        ),
    )

    HorizontalDivider(color = MaterialTheme.colorScheme.outline)

    if (useWideLayout) {
      Row(
        modifier =
          Modifier.fillMaxSize()
            .windowInsetsPadding(
              WindowInsets.safeDrawing.only(
                WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
              )
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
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
          IdentityAndNetworkCard(
            settings = uiState.settings,
            onNameChange = viewModel::onNameChange,
            onDnsServersChange = viewModel::onDnsServersChange,
          )
          ExecutionAndRootCard(
            settings = uiState.settings,
            rootCapability = uiState.rootCapability,
            onToggleRootChroot = viewModel::onToggleRootChroot,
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
          LaunchAndDisplayCard(
            settings = uiState.settings,
            onSelectResolution = viewModel::onSelectDesktopResolution,
            onStartupCommandChange = viewModel::onStartupCommandChange,
            onSelectAutoOpenTarget = viewModel::onSelectAutoOpenTarget,
          )
          SaveEnvironmentSettingsButton(onClick = onSaveClick)
        }
      }
    } else {
      Box(
        modifier =
          Modifier.fillMaxSize()
            .windowInsetsPadding(
              WindowInsets.safeDrawing.only(
                WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
              )
            ),
        contentAlignment = Alignment.TopCenter,
      ) {
        Column(
          modifier =
            Modifier.fillMaxSize()
              .widthIn(max = 680.dp)
              .verticalScroll(rememberScrollState())
              .padding(horizontal = 16.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
          IdentityAndNetworkCard(
            settings = uiState.settings,
            onNameChange = viewModel::onNameChange,
            onDnsServersChange = viewModel::onDnsServersChange,
          )
          LaunchAndDisplayCard(
            settings = uiState.settings,
            onSelectResolution = viewModel::onSelectDesktopResolution,
            onStartupCommandChange = viewModel::onStartupCommandChange,
            onSelectAutoOpenTarget = viewModel::onSelectAutoOpenTarget,
          )
          ExecutionAndRootCard(
            settings = uiState.settings,
            rootCapability = uiState.rootCapability,
            onToggleRootChroot = viewModel::onToggleRootChroot,
          )
          SaveEnvironmentSettingsButton(onClick = onSaveClick)
          Spacer(modifier = Modifier.height(12.dp))
        }
      }
    }
  }
}

@Composable
private fun ExecutionAndRootCard(
  settings: EnvironmentSettings,
  rootCapability: RootCapabilityInfo,
  onToggleRootChroot: (Boolean) -> Unit,
) {
  val view = LocalView.current
  SettingsSectionGroup(title = stringResource(R.string.env_settings_section_execution)) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
          Text(
            text = stringResource(R.string.env_settings_root_chroot_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text =
              if (rootCapability.isRootDetected) {
                stringResource(
                  R.string.env_settings_root_chroot_available,
                  rootCapability.suBinaryPath ?: "su",
                )
              } else {
                stringResource(R.string.env_settings_root_chroot_unavailable)
              },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(
          checked = settings.useRootChroot && rootCapability.isRootDetected,
          enabled = rootCapability.isRootDetected,
          onCheckedChange = { enabled ->
            performLightHaptic(view)
            onToggleRootChroot(enabled)
          },
          modifier = Modifier.testTag("env_settings_root_chroot_switch"),
        )
      }
    }
  }
}

@Composable
private fun IdentityAndNetworkCard(
  settings: EnvironmentSettings,
  onNameChange: (String) -> Unit,
  onDnsServersChange: (String) -> Unit,
) {
  SettingsSectionGroup(title = stringResource(R.string.env_settings_section_identity)) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      OutlinedTextField(
        value = settings.name,
        onValueChange = onNameChange,
        label = { Text(stringResource(R.string.env_settings_label_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("env_settings_name_input"),
      )

      OutlinedTextField(
        value = settings.dnsServers,
        onValueChange = onDnsServersChange,
        label = { Text(stringResource(R.string.env_settings_label_dns)) },
        supportingText = { Text("Comma-separated DNS servers (default: 1.1.1.1, 8.8.8.8)") },
        singleLine = true,
        textStyle = TextStyle(fontFamily = JetBrainsMonoFontFamily),
        modifier = Modifier.fillMaxWidth().testTag("env_settings_dns_input"),
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LaunchAndDisplayCard(
  settings: EnvironmentSettings,
  onSelectResolution: (DesktopResolutionPreset) -> Unit,
  onStartupCommandChange: (String) -> Unit,
  onSelectAutoOpenTarget: (AutoOpenTarget) -> Unit,
) {
  val view = LocalView.current
  SettingsSectionGroup(title = stringResource(R.string.env_settings_section_launch)) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = stringResource(R.string.env_settings_label_resolution),
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          DesktopResolutionPreset.entries.forEach { preset ->
            val selected = settings.desktopResolution == preset
            FilterChip(
              selected = selected,
              onClick = {
                performLightHaptic(view)
                onSelectResolution(preset)
              },
              label = { Text(preset.label, style = MaterialTheme.typography.labelMedium) },
              leadingIcon =
                if (selected) {
                  {
                    Icon(
                      imageVector = Icons.Outlined.Check,
                      contentDescription = null,
                      modifier = Modifier.size(16.dp),
                    )
                  }
                } else null,
              modifier = Modifier.testTag("env_settings_res_${preset.name}"),
            )
          }
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      OutlinedTextField(
        value = settings.startupCommand,
        onValueChange = onStartupCommandChange,
        label = { Text(stringResource(R.string.env_settings_label_startup)) },
        placeholder = { Text(stringResource(R.string.env_settings_hint_startup)) },
        singleLine = true,
        textStyle = TextStyle(fontFamily = JetBrainsMonoFontFamily),
        modifier = Modifier.fillMaxWidth().testTag("env_settings_startup_input"),
      )

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = stringResource(R.string.env_settings_label_auto_open),
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          AutoOpenTarget.entries.forEach { target ->
            val selected = settings.autoOpenOnStart == target
            FilterChip(
              selected = selected,
              onClick = {
                performLightHaptic(view)
                onSelectAutoOpenTarget(target)
              },
              label = { Text(target.label) },
              leadingIcon =
                if (selected) {
                  {
                    Icon(
                      imageVector = Icons.Outlined.Check,
                      contentDescription = null,
                      modifier = Modifier.size(16.dp),
                    )
                  }
                } else null,
              modifier = Modifier.testTag("env_settings_auto_${target.name}"),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun SaveEnvironmentSettingsButton(onClick: () -> Unit) {
  CyberButton(
    onClick = onClick,
    style = CyberButtonStyle.PRIMARY,
    cutSize = 10.dp,
    modifier = Modifier.fillMaxWidth().height(52.dp).testTag("env_settings_save_button"),
  ) {
    Icon(
      imageVector = Icons.Outlined.Save,
      contentDescription = null,
      modifier = Modifier.size(20.dp),
    )
    Spacer(modifier = Modifier.width(8.dp))
    Text(text = stringResource(R.string.env_settings_save))
  }
}

@Composable
private fun SettingsSectionGroup(title: String, content: @Composable () -> Unit) {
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
