package com.example.ui.home

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.model.AutoOpenTarget
import com.example.model.DesktopOption
import com.example.model.EnvironmentStatus
import com.example.model.LinuxEnvironment
import com.example.runtime.BatteryOptimizationHelper
import com.example.runtime.ProotBinaryStatus
import com.example.runtime.RootfsInstallStage
import com.example.runtime.RootfsInstallState
import com.example.ui.components.CyberBackground
import com.example.ui.components.CyberButton
import com.example.ui.components.CyberButtonStyle
import com.example.ui.components.CyberCard
import com.example.ui.components.CyberCutShape
import com.example.ui.components.CyberSectionLabel
import com.example.ui.components.GlitchTitle
import com.example.ui.components.MissingProotBinaryCard
import com.example.ui.components.YasLogo
import com.example.ui.components.performLightHaptic
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalLinuxBoxColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
  useWideLayout: Boolean,
  onOpenTerminal: (String) -> Unit,
  onOpenDesktop: (String) -> Unit,
  onOpenEnvironmentSettings: (String) -> Unit,
  onCreateEnvironment: () -> Unit = {},
  onOpenAbout: () -> Unit = {},
  onOpenAiAssistant: (String?) -> Unit = {},
  modifier: Modifier = Modifier,
  viewModel: HomeViewModel = viewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  var pendingTarballEnvId by remember { mutableStateOf<String?>(null) }

  val notificationLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

  val requestNotificationsIfNeeded = {
    if (
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED
    ) {
      runCatching { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }
  }

  val tarballPicker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      val envId = pendingTarballEnvId
      pendingTarballEnvId = null
      if (uri != null && envId != null) {
        runCatching {
          context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
          )
        }
        requestNotificationsIfNeeded()
        viewModel.importLocalTarball(envId, uri)
      }
    }

  LaunchedEffect(viewModel) {
    viewModel.autoOpenEvents.collect { event ->
      when (event.target) {
        AutoOpenTarget.TERMINAL -> onOpenTerminal(event.environmentId)
        AutoOpenTarget.DESKTOP -> onOpenDesktop(event.environmentId)
        AutoOpenTarget.NOTHING -> Unit
      }
    }
  }

  val runningCount =
    remember(uiState.environments) {
      uiState.environments.count { it.status == EnvironmentStatus.RUNNING }
    }
  val selectedEnv =
    remember(uiState.environments, uiState.selectedEnvironmentId) {
      uiState.environments.find { it.id == uiState.selectedEnvironmentId }
        ?: uiState.environments.firstOrNull()
    }

  val topBarInsets =
    if (useWideLayout) {
      WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End)
    } else {
      WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    }

  val view = LocalView.current
  val missingBinaryStatus = uiState.prootBinaryStatus as? ProotBinaryStatus.Missing

  CyberBackground(modifier = modifier.fillMaxSize(), animatedGrid = true) {
    Column(modifier = Modifier.fillMaxSize()) {
      TopAppBar(
        windowInsets = topBarInsets,
        title = {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            YasLogo(
              size = 48.dp,
              modifier = Modifier.testTag("home_yas_logo"),
            )
            Column {
              GlitchTitle(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium,
              )
              Text(
                text = stringResource(R.string.home_subtitle).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        },
        actions = {
          IconButton(
            onClick = {
              performLightHaptic(view)
              onOpenAiAssistant(selectedEnv?.id)
            },
            modifier = Modifier.testTag("home_ai_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.AutoAwesome,
              contentDescription = stringResource(R.string.home_ai_assistant_cd),
            )
          }
          IconButton(
            onClick = {
              performLightHaptic(view)
              viewModel.refreshEnvironments()
            },
            modifier = Modifier.testTag("home_refresh_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Refresh,
              contentDescription = "Refresh environments",
            )
          }
        },
        colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            titleContentColor = MaterialTheme.colorScheme.onBackground,
          ),
      )

      val cloudSyncError = uiState.cloudSyncError
      if (!cloudSyncError.isNullOrBlank()) {
        Surface(
          shape = CyberCutShape(8.dp),
          color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
          modifier =
            Modifier.fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 4.dp)
              .testTag("home_cloud_sync_error"),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Outlined.ErrorOutline,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.error,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = cloudSyncError,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
              modifier = Modifier.weight(1f),
            )
            IconButton(
              onClick = viewModel::dismissCloudSyncError,
              modifier = Modifier.size(32.dp),
            ) {
              Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "Dismiss sync error",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(16.dp),
              )
            }
          }
        }
      }

      val hasActiveInstall =
        remember(uiState.installStates) { uiState.installStates.values.any { it.isActive } }
      val showBatteryPrompt =
        hasActiveInstall && !BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)

      if (showBatteryPrompt) {
        BatteryOptimizationPromptBanner(
          onRequestIgnore = {
            BatteryOptimizationHelper.createIgnoreBatteryOptimizationsIntent(context)?.let { intent ->
              runCatching { context.startActivity(intent) }
            }
          }
        )
      }

      if (uiState.environments.isEmpty()) {
        EmptyEnvironmentsState(
          useWideLayout = useWideLayout,
          missingBinaryStatus = missingBinaryStatus,
          onRecheckBinaries = viewModel::recheckProotBinaries,
          onOpenAbout = onOpenAbout,
          onCreateEnvironment = onCreateEnvironment,
          modifier = Modifier.fillMaxSize(),
        )
      } else if (useWideLayout) {
        HomeTwoPaneLayout(
          environments = uiState.environments,
          selectedEnvironment = selectedEnv,
          runningCount = runningCount,
          isRootDetected = uiState.isRootDetected,
          missingBinaryStatus = missingBinaryStatus,
          installStates = uiState.installStates,
          runtimeErrors = uiState.runtimeErrors,
          onRecheckBinaries = viewModel::recheckProotBinaries,
          onOpenAbout = onOpenAbout,
          onSelectEnvironment = viewModel::selectEnvironment,
          onOpenTerminal = onOpenTerminal,
          onOpenDesktop = onOpenDesktop,
          onOpenEnvironmentSettings = onOpenEnvironmentSettings,
          onStart = viewModel::startEnvironment,
          onStop = viewModel::stopEnvironment,
          onRestart = viewModel::restartEnvironment,
          onDelete = viewModel::deleteEnvironment,
          onInstallHttps = { envId ->
            requestNotificationsIfNeeded()
            viewModel.installHttps(envId)
          },
          onImportTarball = { envId ->
            pendingTarballEnvId = envId
            tarballPicker.launch(
              arrayOf("*/*", "application/x-tar", "application/gzip", "application/x-xz")
            )
          },
          onCancelInstall = viewModel::cancelInstall,
          onDismissRuntimeError = viewModel::dismissRuntimeError,
          modifier =
            Modifier.fillMaxSize()
              .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.End)
              ),
        )
      } else {
        val listState = rememberLazyListState()
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
          LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            if (missingBinaryStatus != null) {
              item(key = "missing_proot_banner") {
                MissingProotBinaryCard(
                  status = missingBinaryStatus,
                  onRecheck = viewModel::recheckProotBinaries,
                  onOpenAbout = onOpenAbout,
                )
              }
            }

            item(key = "summary_banner") {
              EnvironmentSummaryBanner(
                totalCount = uiState.environments.size,
                runningCount = runningCount,
                isRootDetected = uiState.isRootDetected,
              )
            }

            items(items = uiState.environments, key = { it.id }) { env ->
              EnvironmentCard(
                environment = env,
                installState = uiState.installStates[env.id],
                runtimeError = uiState.runtimeErrors[env.id],
                onSelect = { viewModel.selectEnvironment(env.id) },
                onOpenTerminal = {
                  viewModel.selectEnvironment(env.id)
                  onOpenTerminal(env.id)
                },
                onOpenDesktop = {
                  viewModel.selectEnvironment(env.id)
                  onOpenDesktop(env.id)
                },
                onOpenSettings = {
                  viewModel.selectEnvironment(env.id)
                  onOpenEnvironmentSettings(env.id)
                },
                onStart = { viewModel.startEnvironment(env.id) },
                onStop = { viewModel.stopEnvironment(env.id) },
                onRestart = { viewModel.restartEnvironment(env.id) },
                onDelete = { viewModel.deleteEnvironment(env.id) },
                onInstallHttps = {
                  requestNotificationsIfNeeded()
                  viewModel.installHttps(env.id)
                },
                onImportTarball = {
                  pendingTarballEnvId = env.id
                  tarballPicker.launch(
                    arrayOf("*/*", "application/x-tar", "application/gzip", "application/x-xz")
                  )
                },
                onCancelInstall = { viewModel.cancelInstall(env.id) },
                onDismissError = { viewModel.dismissRuntimeError(env.id) },
              )
            }

            item { Spacer(modifier = Modifier.height(12.dp)) }
          }
        }
      }
    }
  }
}

@Composable
private fun EmptyEnvironmentsState(
  useWideLayout: Boolean,
  missingBinaryStatus: ProotBinaryStatus.Missing?,
  onRecheckBinaries: () -> Unit,
  onOpenAbout: () -> Unit,
  onCreateEnvironment: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val insets =
    if (useWideLayout) {
      WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.End)
    } else {
      WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    }
  Box(
    modifier = modifier.windowInsetsPadding(insets).padding(20.dp),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      CyberCard(
        modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().testTag("home_empty_state"),
        cutSize = 14.dp,
      ) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(24.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Text(
            text = "No environments yet",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
          )
          CyberButton(
            onClick = onCreateEnvironment,
            style = CyberButtonStyle.PRIMARY,
            modifier = Modifier.testTag("home_empty_create_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Add,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = stringResource(R.string.create_button_submit))
          }
        }
      }

      if (missingBinaryStatus != null) {
        MissingProotBinaryCard(
          status = missingBinaryStatus,
          onRecheck = onRecheckBinaries,
          onOpenAbout = onOpenAbout,
        )
      }
    }
  }
}

@Composable
private fun BatteryOptimizationPromptBanner(onRequestIgnore: () -> Unit) {
  Surface(
    shape = CyberCutShape(8.dp),
    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.28f),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
    modifier =
      Modifier.fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 4.dp)
        .testTag("home_battery_optimization_banner"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = Icons.Outlined.BatteryChargingFull,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.secondary,
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = stringResource(R.string.settings_battery_protection_prompt),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.weight(1f),
      )
      TextButton(
        onClick = onRequestIgnore,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
      ) {
        Text(text = "Allow")
      }
    }
  }
}

@Composable
private fun HomeTwoPaneLayout(
  environments: List<LinuxEnvironment>,
  selectedEnvironment: LinuxEnvironment?,
  runningCount: Int,
  isRootDetected: Boolean,
  missingBinaryStatus: ProotBinaryStatus.Missing?,
  installStates: Map<String, RootfsInstallState>,
  runtimeErrors: Map<String, String>,
  onRecheckBinaries: () -> Unit,
  onOpenAbout: () -> Unit,
  onSelectEnvironment: (String) -> Unit,
  onOpenTerminal: (String) -> Unit,
  onOpenDesktop: (String) -> Unit,
  onOpenEnvironmentSettings: (String) -> Unit,
  onStart: (String) -> Unit,
  onStop: (String) -> Unit,
  onRestart: (String) -> Unit,
  onDelete: (String) -> Unit,
  onInstallHttps: (String) -> Unit,
  onImportTarball: (String) -> Unit,
  onCancelInstall: (String) -> Unit,
  onDismissRuntimeError: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val leftListState = rememberLazyListState()

  Row(
    modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    LazyColumn(
      state = leftListState,
      modifier = Modifier.weight(0.44f).fillMaxHeight().testTag("home_master_list"),
      verticalArrangement = Arrangement.spacedBy(10.dp),
      contentPadding = PaddingValues(bottom = 12.dp),
    ) {
      if (missingBinaryStatus != null) {
        item(key = "landscape_missing_proot") {
          MissingProotBinaryCard(
            status = missingBinaryStatus,
            onRecheck = onRecheckBinaries,
            onOpenAbout = onOpenAbout,
          )
        }
      }

      item(key = "landscape_summary") {
        EnvironmentSummaryBanner(
          totalCount = environments.size,
          runningCount = runningCount,
          isRootDetected = isRootDetected,
        )
      }

      items(items = environments, key = { it.id }) { env ->
        EnvironmentListRow(
          environment = env,
          selected = selectedEnvironment?.id == env.id,
          onClick = { onSelectEnvironment(env.id) },
        )
      }
    }

    Box(modifier = Modifier.weight(0.56f).fillMaxHeight().testTag("home_detail_pane")) {
      if (selectedEnvironment != null) {
        EnvironmentDetailPane(
          environment = selectedEnvironment,
          installState = installStates[selectedEnvironment.id],
          runtimeError = runtimeErrors[selectedEnvironment.id],
          onOpenTerminal = { onOpenTerminal(selectedEnvironment.id) },
          onOpenDesktop = { onOpenDesktop(selectedEnvironment.id) },
          onOpenSettings = { onOpenEnvironmentSettings(selectedEnvironment.id) },
          onStart = { onStart(selectedEnvironment.id) },
          onStop = { onStop(selectedEnvironment.id) },
          onRestart = { onRestart(selectedEnvironment.id) },
          onDelete = { onDelete(selectedEnvironment.id) },
          onInstallHttps = { onInstallHttps(selectedEnvironment.id) },
          onImportTarball = { onImportTarball(selectedEnvironment.id) },
          onCancelInstall = { onCancelInstall(selectedEnvironment.id) },
          onDismissError = { onDismissRuntimeError(selectedEnvironment.id) },
        )
      }
    }
  }
}

@Composable
private fun EnvironmentListRow(
  environment: LinuxEnvironment,
  selected: Boolean,
  onClick: () -> Unit,
) {
  val extendedColors = LocalLinuxBoxColors.current
  val isRunning = environment.status == EnvironmentStatus.RUNNING

  CyberCard(
    modifier = Modifier.fillMaxWidth().testTag("env_list_row_${environment.id}"),
    cutSize = 10.dp,
    containerColor =
      if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f)
      else MaterialTheme.colorScheme.surface,
    highlighted = selected,
    onClick = onClick,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier =
          Modifier.size(38.dp)
            .clip(CyberCutShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = environment.distroBadgeCode,
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.primary,
          fontWeight = FontWeight.Bold,
        )
      }

      Spacer(modifier = Modifier.width(10.dp))

      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = environment.name,
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = "${environment.distroDisplayName} ${environment.distroVersionTag} • ${environment.targetArch}",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Spacer(modifier = Modifier.width(8.dp))

      Surface(
        shape = CyberCutShape(6.dp),
        color =
          if (isRunning) extendedColors.runningContainer else extendedColors.stoppedContainer,
      ) {
        Text(
          text = environment.status.label.uppercase(),
          style = MaterialTheme.typography.labelSmall,
          color = if (isRunning) extendedColors.runningText else extendedColors.stoppedText,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
      }
    }
  }
}

@Composable
private fun EnvironmentDetailPane(
  environment: LinuxEnvironment,
  installState: RootfsInstallState?,
  runtimeError: String?,
  onOpenTerminal: () -> Unit,
  onOpenDesktop: () -> Unit,
  onOpenSettings: () -> Unit,
  onStart: () -> Unit,
  onStop: () -> Unit,
  onRestart: () -> Unit,
  onDelete: () -> Unit,
  onInstallHttps: () -> Unit,
  onImportTarball: () -> Unit,
  onCancelInstall: () -> Unit,
  onDismissError: () -> Unit,
) {
  val extendedColors = LocalLinuxBoxColors.current
  val isRunning = environment.status == EnvironmentStatus.RUNNING

  CyberCard(
    modifier = Modifier.fillMaxSize(),
    cutSize = 14.dp,
    highlighted = isRunning,
  ) {
    Column(
      modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          modifier =
            Modifier.size(48.dp)
              .clip(CyberCutShape(10.dp))
              .background(MaterialTheme.colorScheme.surfaceContainerHigh),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = environment.distroBadgeCode,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
          )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = environment.name,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = "${environment.distroDisplayName} ${environment.distroVersionTag} • ${environment.targetArch}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        Surface(
          shape = RoundedCornerShape(999.dp),
          color =
            if (isRunning) extendedColors.runningContainer else extendedColors.stoppedContainer,
        ) {
          Text(
            text = environment.status.label,
            style = MaterialTheme.typography.labelMedium,
            color = if (isRunning) extendedColors.runningText else extendedColors.stoppedText,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
          )
        }
      }

      RootfsAndErrorStatusBlock(
        environment = environment,
        installState = installState,
        runtimeError = runtimeError,
        onInstallHttps = onInstallHttps,
        onImportTarball = onImportTarball,
        onCancelInstall = onCancelInstall,
        onDismissError = onDismissError,
      )

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        DetailSpecTile(
          label = "HOST",
          value = "${environment.username}@${environment.hostname}",
          modifier = Modifier.weight(1f),
        )
        DetailSpecTile(
          label = "DESKTOP",
          value =
            if (environment.desktop == DesktopOption.NONE) "CLI Only"
            else environment.desktop.displayName,
          modifier = Modifier.weight(1f),
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        DetailSpecTile(
          label = "DISK USAGE",
          value = environment.diskUsageLabel,
          modifier = Modifier.weight(1f),
        )
        DetailSpecTile(
          label = "UPTIME",
          value = environment.uptimeLabel,
          modifier = Modifier.weight(1f),
        )
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      val canLaunch = environment.isReady && !(installState?.isActive == true)
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        CyberButton(
          onClick = onOpenTerminal,
          enabled = canLaunch,
          style = CyberButtonStyle.TONAL,
          modifier = Modifier.weight(1f).testTag("detail_open_terminal_${environment.id}"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Terminal,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(text = stringResource(R.string.home_action_terminal))
        }

        CyberButton(
          onClick = onOpenDesktop,
          enabled = canLaunch,
          style = CyberButtonStyle.OUTLINED,
          modifier = Modifier.weight(1f).testTag("detail_open_desktop_${environment.id}"),
        ) {
          Icon(
            imageVector = Icons.Outlined.DesktopWindows,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(text = stringResource(R.string.home_action_desktop))
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        CyberButton(
          onClick = if (isRunning) onStop else onStart,
          enabled = canLaunch || isRunning,
          style = if (isRunning) CyberButtonStyle.OUTLINED else CyberButtonStyle.TONAL,
          modifier = Modifier.weight(1f).testTag("detail_toggle_power_${environment.id}"),
        ) {
          Icon(
            imageVector = if (isRunning) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text =
              if (isRunning) stringResource(R.string.home_action_stop)
              else stringResource(R.string.home_action_start)
          )
        }

        CyberButton(
          onClick = onRestart,
          enabled = canLaunch,
          style = CyberButtonStyle.OUTLINED,
          modifier = Modifier.weight(1f).testTag("detail_restart_${environment.id}"),
        ) {
          Icon(
            imageVector = Icons.Outlined.RestartAlt,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(text = stringResource(R.string.home_action_restart))
        }

        CyberButton(
          onClick = onDelete,
          style = CyberButtonStyle.DANGER,
          modifier = Modifier.testTag("detail_delete_${environment.id}"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Delete,
            contentDescription = stringResource(R.string.home_action_delete),
            modifier = Modifier.size(18.dp),
          )
        }
      }

      CyberButton(
        onClick = onOpenSettings,
        style = CyberButtonStyle.OUTLINED,
        modifier = Modifier.fillMaxWidth().testTag("detail_env_settings_${environment.id}"),
      ) {
        Icon(
          imageVector = Icons.Outlined.Settings,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = stringResource(R.string.home_action_env_settings))
      }
    }
  }
}

@Composable
private fun DetailSpecTile(label: String, value: String, modifier: Modifier = Modifier) {
  Surface(
    modifier = modifier,
    shape = CyberCutShape(8.dp),
    color = MaterialTheme.colorScheme.surfaceContainer,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
        text = label.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text = value,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun EnvironmentSummaryBanner(
  totalCount: Int,
  runningCount: Int,
  isRootDetected: Boolean = false,
) {
  val extendedColors = LocalLinuxBoxColors.current
  val gradientBrush =
    Brush.horizontalGradient(
      colors =
        listOf(
          MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
          MaterialTheme.colorScheme.surfaceContainer,
        )
    )

  CyberCard(
    modifier = Modifier.fillMaxWidth().testTag("home_summary_banner"),
    cutSize = 14.dp,
    highlighted = runningCount > 0,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().background(gradientBrush).padding(16.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(
        modifier = Modifier.weight(1f).padding(end = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        CyberSectionLabel(text = "WORKSPACE OVERVIEW")
        Text(
          text = "$runningCount active of $totalCount environments",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text =
            if (isRootDetected) "PRoot default (Root chroot optional in Settings)"
            else "Non-root PRoot user-space • Kernel drivers unavailable",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      Surface(
        shape = CyberCutShape(6.dp),
        color = extendedColors.runningContainer,
      ) {
        Text(
          text = if (isRootDetected) "PROOT/SU" else "PROOT",
          style = MaterialTheme.typography.labelMedium,
          color = extendedColors.runningText,
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
      }
    }
  }
}

@Composable
private fun EnvironmentCard(
  environment: LinuxEnvironment,
  installState: RootfsInstallState?,
  runtimeError: String?,
  onSelect: () -> Unit,
  onOpenTerminal: () -> Unit,
  onOpenDesktop: () -> Unit,
  onOpenSettings: () -> Unit,
  onStart: () -> Unit,
  onStop: () -> Unit,
  onRestart: () -> Unit,
  onDelete: () -> Unit,
  onInstallHttps: () -> Unit,
  onImportTarball: () -> Unit,
  onCancelInstall: () -> Unit,
  onDismissError: () -> Unit,
) {
  val extendedColors = LocalLinuxBoxColors.current
  val isRunning = environment.status == EnvironmentStatus.RUNNING
  var menuExpanded by rememberSaveable { mutableStateOf(false) }

  val view = LocalView.current

  CyberCard(
    modifier = Modifier.fillMaxWidth().testTag("env_card_${environment.id}"),
    cutSize = 14.dp,
    highlighted = isRunning,
    onClick = onSelect,
  ) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          modifier =
            Modifier.size(44.dp)
              .clip(CyberCutShape(9.dp))
              .background(MaterialTheme.colorScheme.surfaceContainerHigh),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = environment.distroBadgeCode,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
          )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = environment.name,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "${environment.distroDisplayName} ${environment.distroVersionTag} • ${environment.targetArch}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }

        Surface(
          shape = CyberCutShape(6.dp),
          color =
            if (isRunning) extendedColors.runningContainer else extendedColors.stoppedContainer,
        ) {
          Text(
            text = environment.status.label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = if (isRunning) extendedColors.runningText else extendedColors.stoppedText,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
          )
        }

        Box {
          IconButton(
            onClick = {
              performLightHaptic(view)
              menuExpanded = true
            },
            modifier = Modifier.testTag("env_menu_${environment.id}"),
          ) {
            Icon(
              imageVector = Icons.Outlined.MoreVert,
              contentDescription = "Environment options",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
          ) {
            DropdownMenuItem(
              text = { Text(stringResource(R.string.home_action_env_settings)) },
              leadingIcon = {
                Icon(Icons.Outlined.Settings, contentDescription = null)
              },
              modifier = Modifier.testTag("env_menu_settings_${environment.id}"),
              onClick = {
                performLightHaptic(view)
                menuExpanded = false
                onOpenSettings()
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.home_action_restart)) },
              leadingIcon = {
                Icon(Icons.Outlined.RestartAlt, contentDescription = null)
              },
              onClick = {
                performLightHaptic(view)
                menuExpanded = false
                onRestart()
              },
            )
            DropdownMenuItem(
              text = {
                Text(
                  text = stringResource(R.string.home_action_delete),
                  color = MaterialTheme.colorScheme.error,
                )
              },
              leadingIcon = {
                Icon(
                  Icons.Outlined.Delete,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.error,
                )
              },
              onClick = {
                performLightHaptic(view)
                menuExpanded = false
                onDelete()
              },
            )
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        MetadataChip(label = "${environment.username}@${environment.hostname}")
        MetadataChip(
          label =
            if (environment.desktop == DesktopOption.NONE) "CLI"
            else environment.desktop.displayName
        )
        MetadataChip(
          label =
            if (isRunning) environment.uptimeLabel
            else if (environment.isReady) environment.diskUsageLabel
            else environment.installStatus.label
        )
      }

      RootfsAndErrorStatusBlock(
        environment = environment,
        installState = installState,
        runtimeError = runtimeError,
        onInstallHttps = onInstallHttps,
        onImportTarball = onImportTarball,
        onCancelInstall = onCancelInstall,
        onDismissError = onDismissError,
      )

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      val canLaunch = environment.isReady && !(installState?.isActive == true)
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        CyberButton(
          onClick = onOpenTerminal,
          enabled = canLaunch,
          style = CyberButtonStyle.TONAL,
          modifier = Modifier.weight(1f).testTag("open_terminal_${environment.id}"),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.Terminal,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = stringResource(R.string.home_action_terminal),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }

        CyberButton(
          onClick = onOpenDesktop,
          enabled = canLaunch,
          style = CyberButtonStyle.OUTLINED,
          modifier = Modifier.weight(1f).testTag("open_desktop_${environment.id}"),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.DesktopWindows,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = stringResource(R.string.home_action_desktop),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }

        CyberButton(
          onClick = if (isRunning) onStop else onStart,
          enabled = canLaunch || isRunning,
          style = if (isRunning) CyberButtonStyle.OUTLINED else CyberButtonStyle.TONAL,
          modifier = Modifier.testTag("toggle_power_${environment.id}"),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        ) {
          Icon(
            imageVector = if (isRunning) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
            contentDescription =
              if (isRunning) stringResource(R.string.home_action_stop)
              else stringResource(R.string.home_action_start),
            modifier = Modifier.size(18.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun RootfsAndErrorStatusBlock(
  environment: LinuxEnvironment,
  installState: RootfsInstallState?,
  runtimeError: String?,
  onInstallHttps: () -> Unit,
  onImportTarball: () -> Unit,
  onCancelInstall: () -> Unit,
  onDismissError: () -> Unit,
) {
  if (installState != null && installState.isActive) {
    Surface(
      shape = CyberCutShape(8.dp),
      color = MaterialTheme.colorScheme.surfaceContainer,
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
      modifier = Modifier.fillMaxWidth().testTag("install_progress_${environment.id}"),
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "${installState.stage.label}: ${installState.detail}",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          TextButton(
            onClick = onCancelInstall,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            modifier = Modifier.testTag("cancel_install_${environment.id}"),
          ) {
            Text(text = stringResource(R.string.home_action_cancel_install))
          }
        }
        val fraction = installState.fraction
        if (fraction != null) {
          LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth(),
          )
        } else {
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
      }
    }
  } else if (installState?.stage == RootfsInstallStage.FAILED && !installState.errorMessage.isNullOrBlank()) {
    Surface(
      shape = CyberCutShape(8.dp),
      color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = installState.errorMessage,
          style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
          color = MaterialTheme.colorScheme.error,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          CyberButton(
            onClick = onInstallHttps,
            style = CyberButtonStyle.OUTLINED,
            modifier = Modifier.weight(1f).testTag("install_https_${environment.id}"),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
          ) {
            Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = stringResource(R.string.home_action_install_https))
          }
          CyberButton(
            onClick = onImportTarball,
            style = CyberButtonStyle.OUTLINED,
            modifier = Modifier.weight(1f).testTag("import_tarball_${environment.id}"),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
          ) {
            Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = stringResource(R.string.home_action_import_tarball))
          }
        }
      }
    }
  } else if (!environment.installed) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      CyberButton(
        onClick = onInstallHttps,
        style = CyberButtonStyle.OUTLINED,
        modifier = Modifier.weight(1f).testTag("install_https_${environment.id}"),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
      ) {
        Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = stringResource(R.string.home_action_install_https))
      }
      CyberButton(
        onClick = onImportTarball,
        style = CyberButtonStyle.OUTLINED,
        modifier = Modifier.weight(1f).testTag("import_tarball_${environment.id}"),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
      ) {
        Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = stringResource(R.string.home_action_import_tarball))
      }
    }
  }

  if (!runtimeError.isNullOrBlank()) {
    Surface(
      shape = CyberCutShape(8.dp),
      color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
      modifier = Modifier.fillMaxWidth().testTag("runtime_error_${environment.id}"),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.ErrorOutline,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.error,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = runtimeError,
          style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDismissError, modifier = Modifier.size(28.dp)) {
          Icon(
            imageVector = Icons.Outlined.Close,
            contentDescription = "Dismiss error",
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(16.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun MetadataChip(label: String) {
  Surface(
    shape = CyberCutShape(6.dp),
    color = MaterialTheme.colorScheme.surfaceContainer,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
