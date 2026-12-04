package com.example.navigation

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.R

object LinuxBoxRoutes {
  const val HOME = "home"
  const val CREATE_ENVIRONMENT = "create_environment"
  const val SETTINGS = "settings"
  const val TERMINAL_ARG_ENV_ID = "envId"
  const val TERMINAL = "terminal/{$TERMINAL_ARG_ENV_ID}"
  const val DESKTOP_ARG_ENV_ID = "envId"
  const val DESKTOP = "desktop/{$DESKTOP_ARG_ENV_ID}"
  const val ENV_SETTINGS_ARG_ENV_ID = "envId"
  const val ENVIRONMENT_SETTINGS = "environment_settings/{$ENV_SETTINGS_ARG_ENV_ID}"
  const val LOG_VIEWER = "log_viewer"
  const val ABOUT = "about"
  const val AI_ARG_ENV_ID = "envId"
  const val AI_ASSISTANT = "ai_assistant?envId={$AI_ARG_ENV_ID}"

  fun terminalRoute(envId: String): String = "terminal/${Uri.encode(envId)}"

  fun desktopRoute(envId: String): String = "desktop/${Uri.encode(envId)}"

  fun environmentSettingsRoute(envId: String): String =
    "environment_settings/${Uri.encode(envId)}"

  fun aiAssistantRoute(envId: String? = null): String {
    val clean = sanitizeOptionalEnvId(envId)
    return if (clean == null) "ai_assistant" else "ai_assistant?envId=${Uri.encode(clean)}"
  }

  fun sanitizeOptionalEnvId(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty() || trimmed == "{$AI_ARG_ENV_ID}") return null
    return trimmed
  }
}

enum class BottomNavTab(
  val route: String,
  @StringRes val labelRes: Int,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
  val testTag: String,
) {
  HOME(
    route = LinuxBoxRoutes.HOME,
    labelRes = R.string.nav_home,
    selectedIcon = Icons.Filled.Home,
    unselectedIcon = Icons.Outlined.Home,
    testTag = "bottom_nav_home",
  ),
  CREATE(
    route = LinuxBoxRoutes.CREATE_ENVIRONMENT,
    labelRes = R.string.nav_create,
    selectedIcon = Icons.Filled.AddCircle,
    unselectedIcon = Icons.Outlined.AddCircleOutline,
    testTag = "bottom_nav_create",
  ),
  SETTINGS(
    route = LinuxBoxRoutes.SETTINGS,
    labelRes = R.string.nav_settings,
    selectedIcon = Icons.Filled.Settings,
    unselectedIcon = Icons.Outlined.Settings,
    testTag = "bottom_nav_settings",
  ),
}
