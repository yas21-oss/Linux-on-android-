package com.example.ui.desktop

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.net.http.SslError
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.logging.AppLogger
import com.example.runtime.RootfsInstallStage
import com.example.runtime.RootfsInstallState
import com.example.ui.components.CyberButton
import com.example.ui.components.CyberButtonStyle
import com.example.ui.components.CyberCard
import com.example.ui.components.CyberCutShape
import com.example.ui.components.GlitchTitle
import com.example.ui.components.MissingProotBinaryCard
import com.example.ui.components.performLightHaptic
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DesktopScreen(
  environmentId: String,
  onNavigateBack: () -> Unit,
  onOpenAbout: () -> Unit = {},
  modifier: Modifier = Modifier,
  viewModel: DesktopViewModel = viewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val view = LocalView.current

  LaunchedEffect(environmentId) { viewModel.bindEnvironment(environmentId) }

  DisposableEffect(uiState.isFullscreen, view) {
    val window = (view.context as? Activity)?.window
    val controller = window?.let { WindowCompat.getInsetsController(it, view) }
    if (controller != null) {
      controller.systemBarsBehavior =
        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      if (uiState.isFullscreen) {
        controller.hide(WindowInsetsCompat.Type.systemBars())
      } else {
        controller.show(WindowInsetsCompat.Type.systemBars())
      }
    }
    onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
  }

  Box(modifier = modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
      AnimatedVisibility(
        visible = !uiState.isFullscreen,
        enter = fadeIn() + slideInVertically(),
        exit = fadeOut() + slideOutVertically(),
      ) {
        Column {
          TopAppBar(
            windowInsets =
              WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            navigationIcon = {
              IconButton(
                onClick = {
                  performLightHaptic(view)
                  onNavigateBack()
                },
                modifier = Modifier.testTag("desktop_back_button"),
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
                  text = uiState.statusLabel.uppercase(),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.primary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            },
            actions = {
              CyberButton(
                onClick = { viewModel.toggleFullscreen() },
                style = CyberButtonStyle.TONAL,
                cutSize = 8.dp,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.padding(end = 8.dp).testTag("desktop_fullscreen_button"),
              ) {
                Icon(
                  imageVector = Icons.Rounded.Fullscreen,
                  contentDescription = stringResource(R.string.cd_fullscreen),
                  modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.desktop_fullscreen))
              }
            },
            colors =
              TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
              ),
          )
          HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        }
      }

      val viewportModifier =
        Modifier.weight(1f)
          .fillMaxWidth()
          .then(
            if (uiState.isFullscreen) Modifier
            else
              Modifier.windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
              )
          )

      val missingBinaries = uiState.missingBinaries
      val pendingPrompt = uiState.pendingInstallPrompt
      val errorMsg = uiState.errorMessage
      when {
        missingBinaries != null -> {
          Box(
            modifier = viewportModifier.verticalScroll(rememberScrollState()).padding(16.dp),
            contentAlignment = Alignment.Center,
          ) {
            MissingProotBinaryCard(
              status = missingBinaries,
              onRecheck = { viewModel.retryLaunch() },
              onOpenAbout = onOpenAbout,
              modifier = Modifier.widthIn(max = 560.dp),
            )
          }
        }

        uiState.isBlockedNotReady -> {
          DesktopNotReadyCard(
            environmentName = uiState.environmentName,
            installState = uiState.activeInstallState,
            onRetryInstall = { viewModel.retryInstall() },
            onCancelInstall = {
              viewModel.cancelInstall()
              onNavigateBack()
            },
            onNavigateBack = onNavigateBack,
            modifier = viewportModifier,
          )
        }

        pendingPrompt != null -> {
          Box(
            modifier = viewportModifier.verticalScroll(rememberScrollState()).padding(20.dp),
            contentAlignment = Alignment.Center,
          ) {
            CyberCard(
              modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().testTag("desktop_confirm_install_card"),
              cutSize = 14.dp,
              highlighted = true,
            ) {
              Column(
                modifier = Modifier.fillMaxWidth().padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                Text(
                  text = "Install ${pendingPrompt.desktopName} Desktop Packages?",
                  style = MaterialTheme.typography.titleMedium,
                  color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                  text = "Desktop environment, TigerVNC, and noVNC are not installed yet inside ${uiState.environmentName}. Estimated download: ~${pendingPrompt.estimatedDownloadMb} MB via ${pendingPrompt.packageManager}.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                  shape = CyberCutShape(8.dp),
                  color = MaterialTheme.colorScheme.surfaceContainerLow,
                  border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Text(
                    text = pendingPrompt.packageCommandPreview,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(10.dp),
                  )
                }
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  CyberButton(
                    onClick = { viewModel.confirmDesktopInstall() },
                    style = CyberButtonStyle.PRIMARY,
                    modifier = Modifier.weight(1f).testTag("desktop_confirm_install_button"),
                  ) {
                    Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Install & Launch")
                  }
                  CyberButton(
                    onClick = onNavigateBack,
                    style = CyberButtonStyle.OUTLINED,
                    modifier = Modifier.weight(1f).testTag("desktop_cancel_confirm_button"),
                  ) {
                    Text("Cancel")
                  }
                }
              }
            }
          }
        }

        uiState.isLaunching -> {
          val logListState = rememberLazyListState()
          LaunchedEffect(uiState.installLogLines.size) {
            if (uiState.installLogLines.isNotEmpty()) {
              logListState.scrollToItem(uiState.installLogLines.lastIndex)
            }
          }
          Box(
            modifier = viewportModifier.padding(20.dp),
            contentAlignment = Alignment.Center,
          ) {
            CyberCard(
              modifier = Modifier.widthIn(max = 540.dp).fillMaxWidth().testTag("desktop_launching_card"),
              cutSize = 14.dp,
              highlighted = true,
            ) {
              Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                Text(
                  text = "Starting ${uiState.desktopName} / TigerVNC / noVNC",
                  style = MaterialTheme.typography.titleMedium,
                  color = MaterialTheme.colorScheme.onSurface,
                  textAlign = TextAlign.Center,
                )
                Text(
                  text = uiState.launchProgress,
                  style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  textAlign = TextAlign.Center,
                )
                if (uiState.installLogLines.isNotEmpty()) {
                  Surface(
                    shape = CyberCutShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 260.dp).testTag("desktop_install_live_log"),
                  ) {
                    LazyColumn(
                      state = logListState,
                      modifier = Modifier.fillMaxWidth().padding(10.dp),
                      verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                      items(uiState.installLogLines) { line ->
                        Text(
                          text = line,
                          style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                      }
                    }
                  }
                }
              }
            }
          }
        }

        errorMsg != null -> {
          Box(
            modifier = viewportModifier.verticalScroll(rememberScrollState()).padding(20.dp),
            contentAlignment = Alignment.Center,
          ) {
            CyberCard(
              modifier = Modifier.widthIn(max = 540.dp).fillMaxWidth().testTag("desktop_error_card"),
              cutSize = 14.dp,
              borderColor = MaterialTheme.colorScheme.error,
              accentColor = MaterialTheme.colorScheme.error,
            ) {
              Column(
                modifier = Modifier.fillMaxWidth().padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                Icon(
                  imageVector = Icons.Outlined.ErrorOutline,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.error,
                  modifier = Modifier.size(30.dp),
                )
                Text(
                  text =
                    if (uiState.isNetworkDnsError) "Network / DNS Problem (exit=4)"
                    else "Desktop Launch Failed",
                  style = MaterialTheme.typography.titleMedium,
                  color = MaterialTheme.colorScheme.error,
                  textAlign = TextAlign.Center,
                )
                Text(
                  text = errorMsg,
                  style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  textAlign = TextAlign.Center,
                )
                if (uiState.errorDetailLog.isNotBlank()) {
                  Surface(
                    shape = CyberCutShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).testTag("desktop_error_detail_log"),
                  ) {
                    Text(
                      text = uiState.errorDetailLog,
                      style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      modifier = Modifier.verticalScroll(rememberScrollState()).padding(10.dp),
                    )
                  }
                }
                CyberButton(
                  onClick = { viewModel.retryLaunch() },
                  style = CyberButtonStyle.TONAL,
                  modifier = Modifier.testTag("desktop_retry_launch_button"),
                ) {
                  Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(modifier = Modifier.width(6.dp))
                  Text(text = "Retry")
                }
              }
            }
          }
        }

        else -> {
          Box(modifier = viewportModifier) {
            DesktopWebView(
              url = uiState.url,
              environmentName = uiState.environmentName,
              hardwareAcceleration = uiState.hardwareAcceleration,
              touchModeLabel = uiState.touchModeLabel,
              reloadNonce = uiState.reloadNonce,
              keyboardTriggerNonce = uiState.keyboardTriggerNonce,
              onReconnect = { viewModel.retryLaunch() },
              onSetFullscreen = { enabled -> viewModel.setFullscreen(enabled) },
              onNoVncError = { msg -> viewModel.onNoVncConnectionError(msg) },
              modifier = Modifier.fillMaxSize().testTag("desktop_webview"),
            )

            val novncErr = uiState.novncConnectionError
            if (novncErr != null) {
              Box(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                contentAlignment = Alignment.BottomCenter,
              ) {
                CyberCard(
                  modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().testTag("desktop_novnc_diag_card"),
                  cutSize = 12.dp,
                  borderColor = MaterialTheme.colorScheme.error,
                  accentColor = MaterialTheme.colorScheme.error,
                ) {
                  Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                  ) {
                    Row(
                      modifier = Modifier.fillMaxWidth(),
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                      Text(
                        text = "VNC Diagnostic • $novncErr",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                      )
                      IconButton(
                        onClick = { viewModel.dismissNoVncConnectionError() },
                        modifier = Modifier.size(32.dp),
                      ) {
                        Icon(
                          imageVector = Icons.Outlined.Close,
                          contentDescription = "Dismiss diagnostics",
                          modifier = Modifier.size(18.dp),
                        )
                      }
                    }
                    if (uiState.novncDiagnosticLog.isNotBlank()) {
                      Surface(
                        shape = CyberCutShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp),
                      ) {
                        Text(
                          text = uiState.novncDiagnosticLog,
                          style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                          modifier = Modifier.verticalScroll(rememberScrollState()).padding(10.dp),
                        )
                      }
                    }
                    Row(
                      modifier = Modifier.fillMaxWidth(),
                      horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                      CyberButton(
                        onClick = { viewModel.retryLaunch() },
                        style = CyberButtonStyle.PRIMARY,
                        modifier = Modifier.weight(1f).testTag("desktop_diag_retry_button"),
                      ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Restart VNC")
                      }
                      CyberButton(
                        onClick = { viewModel.reinstallDesktopPackages() },
                        style = CyberButtonStyle.OUTLINED,
                        modifier = Modifier.weight(1f).testTag("desktop_diag_repair_button"),
                      ) {
                        Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Repair Pkgs")
                      }
                    }
                  }
                }
              }
            }
          }
        }
      }

      AnimatedVisibility(
        visible = !uiState.isFullscreen,
        enter = fadeIn(),
        exit = fadeOut(),
      ) {
        Surface(
          color = MaterialTheme.colorScheme.surface,
          modifier =
            Modifier.fillMaxWidth()
              .windowInsetsPadding(
                WindowInsets.safeDrawing.only(
                  WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                )
              ),
        ) {
          Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              AssistChip(
                onClick = {
                  performLightHaptic(view)
                  viewModel.toggleVirtualKeyboard()
                },
                shape = CyberCutShape(6.dp),
                label = { Text(stringResource(R.string.desktop_action_keyboard)) },
                leadingIcon = {
                  Icon(
                    imageVector = Icons.Outlined.Keyboard,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                  )
                },
                modifier = Modifier.testTag("desktop_keyboard_button"),
              )
              AssistChip(
                onClick = {
                  performLightHaptic(view)
                  viewModel.toggleTouchMode()
                },
                shape = CyberCutShape(6.dp),
                label = { Text(uiState.touchModeLabel) },
                leadingIcon = {
                  Icon(
                    imageVector = Icons.Outlined.TouchApp,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                  )
                },
                modifier = Modifier.testTag("desktop_touch_button"),
              )
              Spacer(modifier = Modifier.weight(1f))
              IconButton(
                onClick = {
                  performLightHaptic(view)
                  viewModel.reloadDesktop()
                },
                modifier = Modifier.testTag("desktop_reload_button"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.Refresh,
                  contentDescription = stringResource(R.string.desktop_action_reload),
                )
              }
              IconButton(
                onClick = {
                  performLightHaptic(view)
                  viewModel.disconnectSession()
                },
                modifier = Modifier.testTag("desktop_disconnect_button"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.PowerSettingsNew,
                  contentDescription = stringResource(R.string.desktop_action_disconnect),
                  tint = MaterialTheme.colorScheme.error,
                )
              }
            }
          }
        }
      }
    }

    AnimatedVisibility(
      visible = uiState.isFullscreen,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp),
    ) {
      SmallFloatingActionButton(
        onClick = {
          performLightHaptic(view)
          viewModel.exitFullscreen()
        },
        shape = CyberCutShape(8.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
        contentColor = MaterialTheme.colorScheme.primary,
        elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp),
        modifier = Modifier.testTag("desktop_exit_fullscreen_pill"),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = Icons.Rounded.FullscreenExit,
            contentDescription = stringResource(R.string.cd_exit_fullscreen),
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = stringResource(R.string.desktop_exit_fullscreen),
            style = MaterialTheme.typography.labelMedium,
          )
        }
      }
    }
  }
}

private class WebViewHolder {
  var instance: WebView? = null
}

private class YasDesktopJsBridge(
  private val onSetFullscreen: (Boolean) -> Unit,
  private val onNoVncError: (String) -> Unit,
) {
  @JavascriptInterface
  fun requestAppFullscreen(enabled: Boolean) {
    onSetFullscreen(enabled)
  }

  @JavascriptInterface
  fun reportNoVncError(message: String) {
    onNoVncError(message)
  }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun DesktopWebView(
  url: String,
  environmentName: String,
  hardwareAcceleration: Boolean,
  touchModeLabel: String,
  reloadNonce: Int,
  keyboardTriggerNonce: Int,
  onReconnect: () -> Unit,
  onSetFullscreen: (Boolean) -> Unit,
  onNoVncError: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val safeUrl = remember(url) { sanitizeLoopbackDesktopUrl(url) }
  val isStandby = safeUrl == null
  if (isStandby) {
    DesktopStandbyViewport(
      environmentName = environmentName,
      url = url.ifBlank { "about:blank" },
      onReconnect = onReconnect,
      modifier = modifier,
    )
    return
  }
  val targetUrl = safeUrl!!

  var rendererCrashed by rememberSaveable(targetUrl) { mutableStateOf(false) }
  var webViewKey by remember { mutableIntStateOf(0) }
  var lastReloadNonce by remember { mutableIntStateOf(reloadNonce) }
  var lastKeyboardNonce by remember { mutableIntStateOf(keyboardTriggerNonce) }
  val webViewHolder = remember { WebViewHolder() }
  val lifecycleOwner = LocalLifecycleOwner.current
  val canvasColor = MaterialTheme.colorScheme.background.toArgb()

  LaunchedEffect(reloadNonce) {
    if (reloadNonce != lastReloadNonce) {
      lastReloadNonce = reloadNonce
      webViewHolder.instance?.reload()
    }
  }

  LaunchedEffect(keyboardTriggerNonce) {
    if (keyboardTriggerNonce != lastKeyboardNonce) {
      lastKeyboardNonce = keyboardTriggerNonce
      webViewHolder.instance?.let { wv ->
        wv.requestFocus()
        val imm =
          wv.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(wv, InputMethodManager.SHOW_IMPLICIT)
      }
    }
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> webViewHolder.instance?.onResume()
        Lifecycle.Event.ON_PAUSE -> webViewHolder.instance?.onPause()
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  if (rendererCrashed) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(24.dp),
      ) {
        Text(
          text = "Desktop renderer stopped",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = "The WebView renderer process exited in this environment. Tap below to reload.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )
        CyberButton(
          onClick = {
            rendererCrashed = false
            webViewKey++
          },
          style = CyberButtonStyle.TONAL,
          modifier = Modifier.testTag("desktop_retry_webview_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Refresh,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(text = "Retry WebView")
        }
      }
    }
  } else {
    key(webViewKey) {
      AndroidView(
        modifier = modifier,
        factory = { context ->
          WebView(context).apply {
            layoutParams =
              ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
              )
            setBackgroundColor(canvasColor)
            setLayerType(
              if (hardwareAcceleration) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_SOFTWARE,
              null,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
              setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
              settings.safeBrowsingEnabled = false
            }
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            isFocusable = true
            isFocusableInTouchMode = true
            val jsBridge =
              YasDesktopJsBridge(
                onSetFullscreen = { enabled -> post { onSetFullscreen(enabled) } },
                onNoVncError = { msg -> post { onNoVncError(msg) } },
              )
            addJavascriptInterface(jsBridge, "YasDesktopBridge")
            webChromeClient =
              object : WebChromeClient() {
                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                  post { onSetFullscreen(true) }
                  callback?.onCustomViewHidden()
                }

                override fun onHideCustomView() {
                  post { onSetFullscreen(false) }
                }

                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                  if (consoleMessage != null) {
                    val level = consoleMessage.messageLevel()
                    val msg =
                      "[WebViewJS:${consoleMessage.lineNumber()}] ${consoleMessage.message()}"
                    when (level) {
                      ConsoleMessage.MessageLevel.ERROR -> AppLogger.error("WebViewJS", msg)
                      ConsoleMessage.MessageLevel.WARNING -> AppLogger.warn("WebViewJS", msg)
                      else -> AppLogger.info("WebViewJS", msg)
                    }
                  }
                  return true
                }
              }
            webViewClient =
              object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                  view: WebView?,
                  request: WebResourceRequest?,
                ): Boolean {
                  val nextUrl = request?.url?.toString()
                  return nextUrl == null || sanitizeLoopbackDesktopUrl(nextUrl) == null
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                  super.onPageFinished(view, url)
                  val shimScript =
                    """
                    (function() {
                      if (window.__yasShimInstalled) return;
                      window.__yasShimInstalled = true;
                      try {
                        Object.defineProperty(document, 'fullscreenEnabled', { get: function() { return true; }, configurable: true });
                        Object.defineProperty(document, 'webkitFullscreenEnabled', { get: function() { return true; }, configurable: true });
                        Object.defineProperty(document, 'fullscreenElement', { get: function() { return window.__yasAppFullscreen ? document.documentElement : null; }, configurable: true });
                        Object.defineProperty(document, 'webkitFullscreenElement', { get: function() { return window.__yasAppFullscreen ? document.documentElement : null; }, configurable: true });
                      } catch (e) {}
                      var toggleAppFs = function(enable) {
                        try {
                          if (window.YasDesktopBridge && window.YasDesktopBridge.requestAppFullscreen) {
                            window.YasDesktopBridge.requestAppFullscreen(!!enable);
                          }
                        } catch (e) {}
                      };
                      var patchReqFs = function(proto) {
                        if (!proto) return;
                        var fn = function() {
                          window.__yasAppFullscreen = true;
                          toggleAppFs(true);
                          try { document.dispatchEvent(new Event('fullscreenchange')); } catch (e) {}
                          return Promise.resolve();
                        };
                        proto.requestFullscreen = fn;
                        proto.webkitRequestFullscreen = fn;
                        proto.webkitRequestFullScreen = fn;
                      };
                      patchReqFs(Element.prototype);
                      var exitFn = function() {
                        window.__yasAppFullscreen = false;
                        toggleAppFs(false);
                        try { document.dispatchEvent(new Event('fullscreenchange')); } catch (e) {}
                        return Promise.resolve();
                      };
                      document.exitFullscreen = exitFn;
                      document.webkitExitFullscreen = exitFn;
                      document.webkitCancelFullScreen = exitFn;

                      var lastReportedErr = '';
                      var checkStatus = function() {
                        var el = document.getElementById('noVNC_status');
                        if (!el) return;
                        var cls = el.className || '';
                        var txt = (el.textContent || '').trim();
                        if (txt && (cls.indexOf('error') !== -1 || txt.toLowerCase().indexOf('failed to connect') !== -1)) {
                          if (txt !== lastReportedErr) {
                            lastReportedErr = txt;
                            if (window.YasDesktopBridge && window.YasDesktopBridge.reportNoVncError) {
                              window.YasDesktopBridge.reportNoVncError(txt);
                            }
                          }
                        }
                      };
                      var attachObserver = function() {
                        var target = document.getElementById('noVNC_status');
                        if (target) {
                          checkStatus();
                          new MutationObserver(checkStatus).observe(target, {
                            attributes: true,
                            childList: true,
                            characterData: true,
                            subtree: true
                          });
                        } else {
                          setTimeout(attachObserver, 500);
                        }
                      };
                      attachObserver();
                    })();
                    """.trimIndent()
                  view?.evaluateJavascript(shimScript, null)
                }

                override fun onReceivedError(
                  view: WebView?,
                  request: WebResourceRequest?,
                  error: WebResourceError?,
                ) {
                  AppLogger.error(
                    "WebView",
                    "WebView resource error code=${error?.errorCode}, description=${error?.description}, mainFrame=${request?.isForMainFrame}, url=${request?.url}",
                  )
                  super.onReceivedError(view, request, error)
                }

                override fun onReceivedHttpError(
                  view: WebView?,
                  request: WebResourceRequest?,
                  errorResponse: WebResourceResponse?,
                ) {
                  AppLogger.warn(
                    "WebView",
                    "WebView HTTP error status=${errorResponse?.statusCode}, reason=${errorResponse?.reasonPhrase}, mainFrame=${request?.isForMainFrame}, url=${request?.url}",
                  )
                  super.onReceivedHttpError(view, request, errorResponse)
                }

                override fun onReceivedSslError(
                  view: WebView?,
                  handler: SslErrorHandler?,
                  error: SslError?,
                ) {
                  AppLogger.error(
                    "WebView",
                    "WebView SSL error primaryError=${error?.primaryError}, url=${error?.url}",
                  )
                  handler?.cancel()
                }

                override fun onRenderProcessGone(
                  view: WebView?,
                  detail: RenderProcessGoneDetail?,
                ): Boolean {
                  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    AppLogger.error(
                      "WebView",
                      "Render process gone: didCrash=${detail?.didCrash()}, priority=${detail?.rendererPriorityAtExit()}",
                    )
                    view?.let { crashedView ->
                      if (webViewHolder.instance === crashedView) {
                        webViewHolder.instance = null
                      }
                      safelyDestroyWebView(crashedView, detachFromParent = true)
                    }
                    rendererCrashed = true
                    return true
                  }
                  return super.onRenderProcessGone(view, detail)
                }
              }
            tag = targetUrl
            webViewHolder.instance = this
            post {
              if (getTag(R.id.webview_destroyed_tag) != true) {
                loadUrl(targetUrl)
              }
            }
          }
        },
        update = { webView ->
          webView.setLayerType(
            if (hardwareAcceleration) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_SOFTWARE,
            null,
          )
          val dragMode = touchModeLabel == "Direct Touch"
          webView.evaluateJavascript(
            "window.__yasTouchMode='${if (dragMode) "direct" else "trackpad"}';",
            null,
          )
          if (webView.getTag(R.id.webview_destroyed_tag) != true && webView.tag != targetUrl) {
            webView.tag = targetUrl
            webView.loadUrl(targetUrl)
          }
        },
        onRelease = { webView ->
          if (webViewHolder.instance === webView) {
            webViewHolder.instance = null
          }
          safelyDestroyWebView(webView, detachFromParent = false)
        },
      )
    }
  }
}

@Composable
private fun DesktopStandbyViewport(
  environmentName: String,
  url: String,
  onReconnect: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier = modifier.padding(24.dp),
    contentAlignment = Alignment.Center,
  ) {
    CyberCard(
      modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
      cutSize = 14.dp,
      highlighted = true,
    ) {
      Column(
        modifier = Modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Surface(
          shape = CyberCutShape(10.dp),
          color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
          modifier = Modifier.size(56.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = Icons.Outlined.DesktopWindows,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(28.dp),
            )
          }
        }

        Text(
          text = stringResource(R.string.desktop_standby_title),
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
          textAlign = TextAlign.Center,
        )

        Text(
          text = stringResource(R.string.desktop_standby_subtitle, environmentName, url),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )

        CyberButton(
          onClick = onReconnect,
          style = CyberButtonStyle.TONAL,
          modifier = Modifier.testTag("desktop_reconnect_button"),
        ) {
          Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text(text = "Start ${environmentName} Desktop")
        }
      }
    }
  }
}

@Composable
private fun DesktopNotReadyCard(
  environmentName: String,
  installState: RootfsInstallState?,
  onRetryInstall: () -> Unit,
  onCancelInstall: () -> Unit,
  onNavigateBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val isFailed = installState?.stage == RootfsInstallStage.FAILED
  val isActive = installState?.isActive == true
  val mbDone = (installState?.bytesProcessed ?: 0L) / (1024L * 1024L)
  val totalMb =
    if ((installState?.totalBytes ?: -1L) > 0L) {
      "${installState!!.totalBytes / (1024L * 1024L)} MB"
    } else {
      "..."
    }

  Box(
    modifier = modifier.padding(24.dp),
    contentAlignment = Alignment.Center,
  ) {
    CyberCard(
      modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth().testTag("desktop_not_ready_card"),
      cutSize = 14.dp,
      borderColor = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
      accentColor = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
      highlighted = isActive,
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(
          text =
            when {
              isActive -> "Installing $environmentName"
              isFailed -> "Rootfs Installation Failed"
              else -> "Environment Not Installed"
            },
          style = MaterialTheme.typography.titleMedium,
          color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
          textAlign = TextAlign.Center,
        )
        Text(
          text =
            when {
              isActive && installState != null -> {
                val pct =
                  installState.fraction?.let { "${(it * 100f).toInt().coerceIn(0, 100)}%" } ?: "Active"
                "${installState.detail.ifBlank { installState.stage.label }} ($mbDone MB / $totalMb • $pct)"
              }
              isFailed ->
                installState?.errorMessage
                  ?: "Installation interrupted. Desktop stays blocked until rootfs reaches READY."
              else ->
                "\"$environmentName\" must finish installing its rootfs before launching VNC / noVNC."
            },
          style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )
        if (isActive && installState != null) {
          val fraction = installState.fraction
          if (fraction != null) {
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
          } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          if (isActive) {
            CyberButton(
              onClick = onCancelInstall,
              style = CyberButtonStyle.DANGER,
              modifier = Modifier.weight(1f).testTag("desktop_cancel_install_button"),
            ) {
              Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("Cancel")
            }
          } else {
            CyberButton(
              onClick = onRetryInstall,
              style = CyberButtonStyle.PRIMARY,
              modifier = Modifier.weight(1f).testTag("desktop_resume_install_button"),
            ) {
              Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text(if (isFailed) "Resume Install" else "Install HTTPS")
            }
          }
          CyberButton(
            onClick = onNavigateBack,
            style = CyberButtonStyle.OUTLINED,
            modifier = Modifier.weight(1f),
          ) {
            Text("Return Home")
          }
        }
      }
    }
  }
}

private fun sanitizeLoopbackDesktopUrl(rawUrl: String): String? {
  val trimmed = rawUrl.trim()
  if (trimmed.isEmpty() || trimmed.equals("about:blank", ignoreCase = true)) return null
  val parsed = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return null
  val scheme = parsed.scheme?.lowercase()
  val host = parsed.host?.lowercase()
  return if ((scheme == "http" || scheme == "https") && (host == "127.0.0.1" || host == "localhost")) {
    trimmed
  } else {
    null
  }
}

private fun safelyDestroyWebView(webView: WebView, detachFromParent: Boolean) {
  if (webView.getTag(R.id.webview_destroyed_tag) == true) return
  webView.setTag(R.id.webview_destroyed_tag, true)
  webView.removeJavascriptInterface("YasDesktopBridge")
  webView.stopLoading()
  webView.webChromeClient = null
  webView.webViewClient = WebViewClient()
  if (detachFromParent) {
    (webView.parent as? ViewGroup)?.removeView(webView)
  }
  webView.destroy()
}
