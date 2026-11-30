package com.example.ui.create

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.model.DesktopOption
import com.example.model.DistroOption
import com.example.model.EnvironmentConfig
import com.example.ui.components.CyberButton
import com.example.ui.components.CyberButtonStyle
import com.example.ui.components.CyberCard
import com.example.ui.components.CyberCutShape
import com.example.ui.components.CyberSectionLabel
import com.example.ui.components.GlitchTitle
import com.example.ui.components.performLightHaptic
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CreateEnvironmentScreen(
  useWideLayout: Boolean,
  onEnvironmentCreated: () -> Unit = {},
  modifier: Modifier = Modifier,
  viewModel: CreateEnvironmentViewModel = viewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val config = uiState.config
  var desktopExpanded by rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
  val snackbarHostState = remember { SnackbarHostState() }
  val context = LocalContext.current

  val tarballPicker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) {
        runCatching {
          context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
          )
        }
        val displayName = resolveDocumentDisplayName(context, uri)
        viewModel.onLocalTarballSelected(uri, displayName)
      }
    }

  LaunchedEffect(uiState.createdEnvironmentId) {
    if (uiState.createdEnvironmentId != null) {
      viewModel.resetDefaults()
      onEnvironmentCreated()
    }
  }

  LaunchedEffect(uiState.errorMessage) {
    val message = uiState.errorMessage
    if (!message.isNullOrBlank()) {
      snackbarHostState.showSnackbar(message)
    }
  }

  val topBarInsets =
    if (useWideLayout) {
      WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End)
    } else {
      WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    }

  val view = LocalView.current

  Box(modifier = modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
      TopAppBar(
        windowInsets = topBarInsets,
        title = {
          Column {
            GlitchTitle(
              text = stringResource(R.string.create_title),
              style = MaterialTheme.typography.headlineMedium,
            )
            Text(
              text = stringResource(R.string.create_subtitle).uppercase(),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
        actions = {
          IconButton(
            onClick = {
              performLightHaptic(view)
              viewModel.resetDefaults()
            },
            modifier = Modifier.testTag("create_reset_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.RestartAlt,
              contentDescription = "Reset defaults",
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
            verticalArrangement = Arrangement.spacedBy(18.dp),
          ) {
            DistroSection(
              availableDistros = uiState.availableDistros,
              selectedDistro = config.distro,
              onSelectDistro = viewModel::onSelectDistro,
            )
            IdentitySection(
              config = config,
              passwordVisible = uiState.passwordVisible,
              onNameChange = viewModel::onNameChange,
              onUsernameChange = viewModel::onUsernameChange,
              onPasswordChange = viewModel::onPasswordChange,
              onTogglePasswordVisibility = viewModel::onTogglePasswordVisibility,
              onHostnameChange = viewModel::onHostnameChange,
            )
          }

          Column(
            modifier =
              Modifier.weight(1f)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
          ) {
            DesktopDropdownSection(
              selectedDesktop = config.desktop,
              availableDesktops = uiState.availableDesktops,
              isDesktopSupportedForDistro = uiState.isDesktopSupportedForDistro,
              expanded = desktopExpanded,
              onExpandedChange = { desktopExpanded = it },
              onSelectDesktop = {
                viewModel.onSelectDesktop(it)
                desktopExpanded = false
              },
            )
            ExtraPackagesSection(
              uiState = uiState,
              selectedPackages = config.extraPackages,
              onTogglePackage = viewModel::onTogglePackage,
            )
            RootfsSourceSection(
              sourceMode = uiState.sourceMode,
              selectedTarballName = uiState.selectedTarballName,
              onSelectSourceMode = viewModel::onSelectSourceMode,
              onPickTarball = {
                tarballPicker.launch(
                  arrayOf("*/*", "application/x-tar", "application/gzip", "application/x-xz")
                )
              },
            )
            FootprintEstimateSection(
              estimatedDownloadSize = uiState.estimatedDownloadSize,
              estimatedDiskSize = uiState.estimatedDiskSize,
            )
            CreateSubmitButton(onClick = { viewModel.createEnvironment(config) })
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
            verticalArrangement = Arrangement.spacedBy(20.dp),
          ) {
            DistroSection(
              availableDistros = uiState.availableDistros,
              selectedDistro = config.distro,
              onSelectDistro = viewModel::onSelectDistro,
            )
            IdentitySection(
              config = config,
              passwordVisible = uiState.passwordVisible,
              onNameChange = viewModel::onNameChange,
              onUsernameChange = viewModel::onUsernameChange,
              onPasswordChange = viewModel::onPasswordChange,
              onTogglePasswordVisibility = viewModel::onTogglePasswordVisibility,
              onHostnameChange = viewModel::onHostnameChange,
            )
            DesktopDropdownSection(
              selectedDesktop = config.desktop,
              availableDesktops = uiState.availableDesktops,
              isDesktopSupportedForDistro = uiState.isDesktopSupportedForDistro,
              expanded = desktopExpanded,
              onExpandedChange = { desktopExpanded = it },
              onSelectDesktop = {
                viewModel.onSelectDesktop(it)
                desktopExpanded = false
              },
            )
            ExtraPackagesSection(
              uiState = uiState,
              selectedPackages = config.extraPackages,
              onTogglePackage = viewModel::onTogglePackage,
            )
            RootfsSourceSection(
              sourceMode = uiState.sourceMode,
              selectedTarballName = uiState.selectedTarballName,
              onSelectSourceMode = viewModel::onSelectSourceMode,
              onPickTarball = {
                tarballPicker.launch(
                  arrayOf("*/*", "application/x-tar", "application/gzip", "application/x-xz")
                )
              },
            )
            FootprintEstimateSection(
              estimatedDownloadSize = uiState.estimatedDownloadSize,
              estimatedDiskSize = uiState.estimatedDiskSize,
            )
            CreateSubmitButton(onClick = { viewModel.createEnvironment(config) })
            Spacer(modifier = Modifier.height(12.dp))
          }
        }
      }
    }

    SnackbarHost(
      hostState = snackbarHostState,
      modifier =
        Modifier.align(Alignment.BottomCenter)
          .windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
          )
          .testTag("create_snackbar_host"),
    )
  }
}

@Composable
private fun DistroSection(
  availableDistros: List<DistroOption>,
  selectedDistro: DistroOption,
  onSelectDistro: (DistroOption) -> Unit,
) {
  SectionBlock(title = stringResource(R.string.create_section_distro)) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      availableDistros.chunked(2).forEach { rowDistros ->
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          rowDistros.forEach { distro ->
            DistroCard(
              distro = distro,
              selected = selectedDistro == distro,
              onClick = { onSelectDistro(distro) },
              modifier = Modifier.weight(1f),
            )
          }
          if (rowDistros.size == 1) {
            Spacer(modifier = Modifier.weight(1f))
          }
        }
      }
    }
  }
}

@Composable
private fun IdentitySection(
  config: EnvironmentConfig,
  passwordVisible: Boolean,
  onNameChange: (String) -> Unit,
  onUsernameChange: (String) -> Unit,
  onPasswordChange: (String) -> Unit,
  onTogglePasswordVisibility: () -> Unit,
  onHostnameChange: (String) -> Unit,
) {
  SectionBlock(title = stringResource(R.string.create_section_identity)) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      OutlinedTextField(
        value = config.name,
        onValueChange = onNameChange,
        label = { Text(stringResource(R.string.create_label_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("create_name_input"),
      )
      OutlinedTextField(
        value = config.username,
        onValueChange = onUsernameChange,
        label = { Text(stringResource(R.string.create_label_username)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("create_username_input"),
      )
      OutlinedTextField(
        value = config.password,
        onValueChange = onPasswordChange,
        label = { Text(stringResource(R.string.create_label_password)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation =
          if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
          IconButton(
            onClick = onTogglePasswordVisibility,
            modifier = Modifier.testTag("create_password_toggle"),
          ) {
            Icon(
              imageVector =
                if (passwordVisible) Icons.Outlined.VisibilityOff
                else Icons.Outlined.Visibility,
              contentDescription = stringResource(R.string.cd_toggle_password),
            )
          }
        },
        modifier = Modifier.fillMaxWidth().testTag("create_password_input"),
      )
      OutlinedTextField(
        value = config.hostname,
        onValueChange = onHostnameChange,
        label = { Text(stringResource(R.string.create_label_hostname)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("create_hostname_input"),
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DesktopDropdownSection(
  selectedDesktop: DesktopOption,
  availableDesktops: List<DesktopOption>,
  isDesktopSupportedForDistro: Boolean,
  expanded: Boolean,
  onExpandedChange: (Boolean) -> Unit,
  onSelectDesktop: (DesktopOption) -> Unit,
) {
  SectionBlock(title = stringResource(R.string.create_section_desktop)) {
    ExposedDropdownMenuBox(
      expanded = expanded,
      onExpandedChange = { onExpandedChange(!expanded) },
    ) {
      OutlinedTextField(
        value = selectedDesktop.displayName,
        onValueChange = {},
        readOnly = true,
        label = { Text(stringResource(R.string.create_label_desktop)) },
        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
        modifier =
          Modifier.fillMaxWidth()
            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
            .testTag("create_desktop_dropdown"),
      )
      ExposedDropdownMenu(
        expanded = expanded,
        onDismissRequest = { onExpandedChange(false) },
      ) {
        availableDesktops.forEach { desktopOption ->
          DropdownMenuItem(
            text = { Text(desktopOption.displayName) },
            onClick = { onSelectDesktop(desktopOption) },
            modifier = Modifier.testTag("desktop_option_${desktopOption.name}"),
          )
        }
      }
    }
    if (!isDesktopSupportedForDistro && selectedDesktop == DesktopOption.XFCE) {
      Surface(
        shape = CyberCutShape(8.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.padding(10.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = "Automated TigerVNC/XFCE/noVNC desktop provisioning is officially supported on Ubuntu and Debian.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExtraPackagesSection(
  uiState: CreateEnvironmentUiState,
  selectedPackages: Set<String>,
  onTogglePackage: (String) -> Unit,
) {
  SectionBlock(title = stringResource(R.string.create_section_packages)) {
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      uiState.availablePackages.forEach { pkg ->
        val selected = pkg.id in selectedPackages
        FilterChip(
          selected = selected,
          onClick = { onTogglePackage(pkg.id) },
          label = { Text(text = pkg.label, style = MaterialTheme.typography.labelMedium) },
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
          modifier = Modifier.testTag("package_chip_${pkg.id}"),
        )
      }
    }
  }
}

@Composable
private fun RootfsSourceSection(
  sourceMode: RootfsSourceMode,
  selectedTarballName: String?,
  onSelectSourceMode: (RootfsSourceMode) -> Unit,
  onPickTarball: () -> Unit,
) {
  SectionBlock(title = stringResource(R.string.create_section_source)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      val httpsSelected = sourceMode == RootfsSourceMode.OFFICIAL_HTTPS
      CyberCard(
        modifier = Modifier.weight(1f).testTag("create_source_https"),
        cutSize = 10.dp,
        containerColor =
          if (httpsSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
          else MaterialTheme.colorScheme.surface,
        highlighted = httpsSelected,
        onClick = { onSelectSourceMode(RootfsSourceMode.OFFICIAL_HTTPS) },
      ) {
        Row(
          modifier = Modifier.padding(12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.CloudDownload,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = stringResource(R.string.create_source_https),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
      }

      val tarSelected = sourceMode == RootfsSourceMode.LOCAL_TARBALL
      CyberCard(
        modifier = Modifier.weight(1f).testTag("create_source_tarball"),
        cutSize = 10.dp,
        containerColor =
          if (tarSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
          else MaterialTheme.colorScheme.surface,
        highlighted = tarSelected,
        onClick = { onSelectSourceMode(RootfsSourceMode.LOCAL_TARBALL) },
      ) {
        Row(
          modifier = Modifier.padding(12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.FolderOpen,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = stringResource(R.string.create_source_tarball),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
      }
    }

    if (sourceMode == RootfsSourceMode.LOCAL_TARBALL) {
      CyberCard(
        modifier = Modifier.fillMaxWidth(),
        cutSize = 10.dp,
      ) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = selectedTarballName ?: "No archive selected yet (.tar, .tar.gz, .tar.xz)",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          CyberButton(
            onClick = onPickTarball,
            style = CyberButtonStyle.OUTLINED,
            modifier = Modifier.fillMaxWidth().testTag("create_pick_tarball_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.FolderOpen,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = stringResource(R.string.create_pick_tarball))
          }
        }
      }
    }
  }
}

@Composable
private fun FootprintEstimateSection(
  estimatedDownloadSize: String,
  estimatedDiskSize: String,
) {
  SectionBlock(title = stringResource(R.string.create_section_estimate)) {
    CyberCard(
      modifier = Modifier.fillMaxWidth().testTag("create_estimate_card"),
      cutSize = 12.dp,
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        FootprintMetric(
          icon = Icons.Outlined.Download,
          label = stringResource(R.string.create_label_download),
          value = estimatedDownloadSize,
          modifier = Modifier.weight(1f),
        )
        FootprintMetric(
          icon = Icons.Outlined.Storage,
          label = stringResource(R.string.create_label_disk),
          value = estimatedDiskSize,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

@Composable
private fun CreateSubmitButton(onClick: () -> Unit) {
  CyberButton(
    onClick = onClick,
    style = CyberButtonStyle.PRIMARY,
    modifier = Modifier.fillMaxWidth().height(52.dp).testTag("create_submit_button"),
  ) {
    Icon(
      imageVector = Icons.Outlined.AddBox,
      contentDescription = null,
      modifier = Modifier.size(20.dp),
    )
    Spacer(modifier = Modifier.width(8.dp))
    Text(text = stringResource(R.string.create_button_submit))
  }
}

@Composable
private fun SectionBlock(title: String, content: @Composable () -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    CyberSectionLabel(text = title)
    content()
  }
}

@Composable
private fun DistroCard(
  distro: DistroOption,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  CyberCard(
    modifier = modifier.testTag("distro_card_${distro.id}"),
    cutSize = 11.dp,
    containerColor =
      if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
      else MaterialTheme.colorScheme.surface,
    highlighted = selected,
    onClick = onClick,
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = distro.badgeCode,
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.primary,
          fontWeight = FontWeight.Bold,
        )
        Text(
          text = distro.versionTag,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Text(
        text = distro.displayName,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = distro.tagline,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun FootprintMetric(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  label: String,
  value: String,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.primary,
      modifier = Modifier.size(22.dp),
    )
    Column {
      Text(
        text = label,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text = value,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface,
      )
    }
  }
}

private fun resolveDocumentDisplayName(context: Context, uri: Uri): String {
  return runCatching {
      context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
          val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          if (idx >= 0) return@use cursor.getString(idx)
        }
        null
      }
    }
    .getOrNull()
    ?: uri.lastPathSegment
    ?: "rootfs-archive.tar"
}
