package com.example.ui.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.runtime.ProotBinaryResolver
import com.example.runtime.ProotBinaryStatus
import com.example.runtime.RootCapabilityDetector
import com.example.ui.components.CyberBackground
import com.example.ui.components.CyberCard
import com.example.ui.components.CyberCutShape
import com.example.ui.components.CyberSectionLabel
import com.example.ui.components.GlitchTitle
import com.example.ui.components.MissingProotBinaryCard
import com.example.ui.components.YasLogo
import com.example.ui.components.performLightHaptic
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalLinuxBoxColors

private data class OpenSourceCredit(
  val name: String,
  val license: String,
  val summary: String,
  val source: String,
)

private val OpenSourceCredits =
  listOf(
    OpenSourceCredit(
      name = "PRoot (Termux pkg 5.1.107.102)",
      license = "GPLv2+",
      summary = "User-space chroot, bind-mount, and binfmt_misc implementation used to run Linux containers without root.",
      source = "https://proot-me.github.io",
    ),
    OpenSourceCredit(
      name = "talloc / libtalloc (Termux pkg 2.5.0)",
      license = "LGPL-3.0+",
      summary = "Hierarchical, reference-counted memory pool allocator required by PRoot.",
      source = "https://talloc.samba.org/talloc/doc/html/index.html",
    ),
    OpenSourceCredit(
      name = "libandroid-shmem (Termux pkg 0.7)",
      license = "Apache License 2.0",
      summary = "System V shared memory emulation on Android using ashmem, required by PRoot and X11/VNC.",
      source = "https://github.com/termux/libandroid-shmem",
    ),
    OpenSourceCredit(
      name = "Termux Terminal Libraries (v0.118.0)",
      license = "Apache License 2.0",
      summary = "VT100 / xterm-256color pseudo-terminal emulator (terminal-emulator) and terminal view canvas (terminal-view).",
      source = "https://github.com/termux/termux-app",
    ),
    OpenSourceCredit(
      name = "Apache Commons Compress",
      license = "Apache License 2.0",
      summary = "Pure JVM archive reader used for safe TAR and GZIP rootfs extraction.",
      source = "https://commons.apache.org/proper/commons-compress/",
    ),
    OpenSourceCredit(
      name = "XZ for Java (Tukaani)",
      license = "0BSD / Public Domain",
      summary = "Pure Java XZ decompression stream for .tar.xz distribution archives.",
      source = "https://tukaani.org/xz/java.html",
    ),
    OpenSourceCredit(
      name = "OkHttp",
      license = "Apache License 2.0",
      summary = "Streaming HTTPS client for official Linux rootfs downloads.",
      source = "https://square.github.io/okhttp/",
    ),
  )

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
  useWideLayout: Boolean,
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val view = LocalView.current
  var prootStatus by remember { mutableStateOf(ProotBinaryResolver.resolve(context)) }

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
            modifier = Modifier.testTag("about_back_button"),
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
              text = stringResource(R.string.about_title),
              style = MaterialTheme.typography.titleLarge,
            )
            Text(
              text = stringResource(R.string.about_subtitle).uppercase(),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
            )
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
            AboutIdentityCard()
            RuntimeBinaryDiagnosticsCard(
              status = prootStatus,
              onRecheck = { prootStatus = ProotBinaryResolver.resolve(context) },
            )
          }

          Column(
            modifier =
              Modifier.weight(1f)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            CyberSectionLabel(text = stringResource(R.string.about_section_licenses))
            OpenSourceCredits.forEach { credit -> OpenSourceCreditCard(credit = credit) }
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
          ) {
            AboutIdentityCard()
            RuntimeBinaryDiagnosticsCard(
              status = prootStatus,
              onRecheck = { prootStatus = ProotBinaryResolver.resolve(context) },
            )
            CyberSectionLabel(text = stringResource(R.string.about_section_licenses))
            OpenSourceCredits.forEach { credit -> OpenSourceCreditCard(credit = credit) }
            Spacer(modifier = Modifier.height(12.dp))
          }
        }
      }
    }
  }
}

@Composable
private fun AboutIdentityCard() {
  CyberCard(
    modifier = Modifier.fillMaxWidth().testTag("about_identity_card"),
    cutSize = 14.dp,
    highlighted = true,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(18.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      YasLogo(size = 64.dp, modifier = Modifier.testTag("about_yas_logo"))
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = stringResource(R.string.app_name),
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
          style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
          color = MaterialTheme.colorScheme.primary,
        )
        Text(
          text = stringResource(R.string.about_identity_description),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun RuntimeBinaryDiagnosticsCard(
  status: ProotBinaryStatus,
  onRecheck: () -> Unit,
) {
  val extended = LocalLinuxBoxColors.current
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    CyberSectionLabel(text = stringResource(R.string.about_section_runtime))
    when (status) {
      is ProotBinaryStatus.Ready -> {
        CyberCard(
          modifier = Modifier.fillMaxWidth().testTag("about_runtime_ready_card"),
          cutSize = 12.dp,
          highlighted = true,
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Surface(
              shape = CyberCutShape(6.dp),
              color = extended.runningContainer,
            ) {
              Text(
                text = "PROOT BUNDLED • ${status.primaryAbi.uppercase()}",
                style = MaterialTheme.typography.labelSmall,
                color = extended.runningText,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
              )
            }
            val rootInfo = remember { RootCapabilityDetector.detect() }
            Text(
              text = "Supported ABIs: ${status.supportedAbis.joinToString(", ")}",
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = "QEMU User-Mode (-q): ${if (status.qemuBinaries.isEmpty()) "None bundled" else status.qemuBinaries.keys.joinToString(", ")}",
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = "Root chroot capability: ${if (rootInfo.isRootDetected) "su detected (${rootInfo.suBinaryPath})" else "Not rooted (PRoot user-space active)"}",
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = "nativeLibraryDir: ${status.nativeLibDir}",
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = "Termux PTY JNI (libtermux.so): ${if (status.hasTermuxPtyNativeLib) "Detected" else "Bundled via AAR or missing"}",
              style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
        }
      }
      is ProotBinaryStatus.Missing -> {
        MissingProotBinaryCard(
          status = status,
          onRecheck = onRecheck,
        )
      }
    }
  }
}

@Composable
private fun OpenSourceCreditCard(credit: OpenSourceCredit) {
  CyberCard(
    modifier = Modifier.fillMaxWidth().testTag("about_credit_${credit.name}"),
    cutSize = 12.dp,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = credit.name,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Surface(
          shape = CyberCutShape(6.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
        ) {
          Text(
            text = credit.license,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
          )
        }
      }
      Text(
        text = credit.summary,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text = credit.source,
        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
      )
    }
  }
}
