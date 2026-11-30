package com.example

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.windowsizeclass.WindowHeightSizeClass
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.firebase.authStateFlow
import com.example.firebase.signOutUser
import com.example.logging.AppLogger
import com.example.navigation.BottomNavTab
import com.example.navigation.LinuxBoxRoutes
import com.example.ui.about.AboutScreen
import com.example.ui.ai.AiAssistantScreen
import com.example.ui.auth.AuthScreen
import com.example.ui.components.performLightHaptic
import com.example.ui.create.CreateEnvironmentScreen
import com.example.ui.desktop.DesktopScreen
import com.example.ui.envsettings.EnvironmentSettingsScreen
import com.example.ui.home.HomeScreen
import com.example.ui.home.HomeViewModel
import com.example.ui.logs.LogViewerScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.settings.SettingsViewModel
import com.example.ui.terminal.TerminalScreen
import com.example.ui.theme.LinuxBoxTheme
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val ROUTE_AUTH = "auth"

@Composable
fun LinuxBoxApp(windowSizeClass: WindowSizeClass) {
  val context = LocalContext.current
  val settingsViewModel: SettingsViewModel =
    viewModel(factory = SettingsViewModel.factory(context))
  val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()

  val useWideLayout =
    windowSizeClass.widthSizeClass != WindowWidthSizeClass.Compact ||
      windowSizeClass.heightSizeClass == WindowHeightSizeClass.Compact

  KeepScreenOnEffect(enabled = settingsState.keepScreenAwake)

  val isFirebaseReady = remember(context) { FirebaseApp.getApps(context).isNotEmpty() }
  val currentUser by
    produceState<FirebaseUser?>(initialValue = null, isFirebaseReady) {
      if (isFirebaseReady) {
        val auth = withContext(Dispatchers.IO) { Firebase.auth }
        value = auth.currentUser
        auth.authStateFlow().collect { user -> value = user }
      } else {
        value = null
      }
    }

  LinuxBoxTheme(
    themeMode = settingsState.selectedThemeMode,
    accentColor = settingsState.selectedAccentColor,
    reduceEffects = settingsState.reduceEffects,
  ) {
    val user = currentUser
    if (user == null) {
      UnauthenticatedNavHost(useWideLayout = useWideLayout)
    } else {
      val credentialManager = remember(context) { CredentialManager.create(context) }
      val scope = rememberCoroutineScope()
      key(user.uid) {
        AuthenticatedLinuxBoxContent(
          currentUserId = user.uid,
          userEmail = user.email,
          userDisplayName = user.displayName,
          enableCloudSync = true,
          useWideLayout = useWideLayout,
          settingsViewModel = settingsViewModel,
          onSignOut = { signOutUser(credentialManager = credentialManager, scope = scope) },
        )
      }
    }
  }
}

@Composable
private fun UnauthenticatedNavHost(useWideLayout: Boolean) {
  val navController = rememberNavController()
  NavHost(
    navController = navController,
    startDestination = ROUTE_AUTH,
    modifier = Modifier.fillMaxSize(),
  ) {
    composable(ROUTE_AUTH) {
      AuthScreen(
        onAuthSuccess = { /* authStateFlow switches to AuthenticatedLinuxBoxContent automatically */ },
        onOpenAbout = { navController.navigate(LinuxBoxRoutes.ABOUT) },
      )
    }
    composable(LinuxBoxRoutes.ABOUT) {
      AboutScreen(
        useWideLayout = useWideLayout,
        onNavigateBack = { navController.popBackStack() },
      )
    }
  }
}

@Composable
internal fun AuthenticatedLinuxBoxContent(
  currentUserId: String,
  userEmail: String?,
  userDisplayName: String?,
  enableCloudSync: Boolean,
  useWideLayout: Boolean,
  settingsViewModel: SettingsViewModel,
  onSignOut: () -> Unit,
) {
  val context = LocalContext.current
  val view = LocalView.current
  val navController = rememberNavController()

  DisposableEffect(navController) {
    val listener =
      NavController.OnDestinationChangedListener { _, destination, arguments ->
        val route = destination.route ?: "unknown"
        val envId = arguments?.getString("envId")
        val suffix = if (!envId.isNullOrBlank()) " (envId=$envId)" else ""
        AppLogger.info("Navigation", "Navigated to $route$suffix")
      }
    navController.addOnDestinationChangedListener(listener)
    onDispose { navController.removeOnDestinationChangedListener(listener) }
  }

  val navBackStackEntry by navController.currentBackStackEntryAsState()
  val currentDestination = navBackStackEntry?.destination
  val currentRoute = currentDestination?.route

  val showNavigationChrome =
    currentRoute == LinuxBoxRoutes.HOME ||
      currentRoute == LinuxBoxRoutes.CREATE_ENVIRONMENT ||
      currentRoute == LinuxBoxRoutes.SETTINGS

  Scaffold(
    modifier = Modifier.fillMaxSize(),
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
    bottomBar = {
      if (showNavigationChrome && !useWideLayout) {
        NavigationBar(
          containerColor = MaterialTheme.colorScheme.surface,
          contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
          BottomNavTab.entries.forEach { tab ->
            val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
            NavigationBarItem(
              selected = selected,
              onClick = {
                performLightHaptic(view)
                navController.navigate(tab.route) {
                  popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                  launchSingleTop = true
                  restoreState = true
                }
              },
              icon = {
                Icon(
                  imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                  contentDescription = stringResource(tab.labelRes),
                )
              },
              label = { Text(text = stringResource(tab.labelRes)) },
              modifier = Modifier.testTag(tab.testTag),
            )
          }
        }
      }
    },
  ) { innerPadding ->
    Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
      if (showNavigationChrome && useWideLayout) {
        NavigationRail(
          containerColor = MaterialTheme.colorScheme.surface,
          contentColor = MaterialTheme.colorScheme.onSurface,
          windowInsets =
            WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start),
          modifier = Modifier.fillMaxHeight().testTag("landscape_navigation_rail"),
        ) {
          Spacer(modifier = Modifier.weight(1f))
          BottomNavTab.entries.forEach { tab ->
            val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
            NavigationRailItem(
              selected = selected,
              onClick = {
                performLightHaptic(view)
                navController.navigate(tab.route) {
                  popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                  launchSingleTop = true
                  restoreState = true
                }
              },
              icon = {
                Icon(
                  imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                  contentDescription = stringResource(tab.labelRes),
                )
              },
              label = { Text(text = stringResource(tab.labelRes)) },
              modifier = Modifier.testTag("rail_${tab.testTag}"),
            )
          }
          Spacer(modifier = Modifier.weight(1f))
        }
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      }

      NavHost(
        navController = navController,
        startDestination = LinuxBoxRoutes.HOME,
        modifier = Modifier.weight(1f).fillMaxHeight(),
      ) {
        composable(LinuxBoxRoutes.HOME) {
          val homeViewModel: HomeViewModel =
            viewModel(
              key = "home_$currentUserId",
              factory =
                HomeViewModel.factory(
                  context = context,
                  currentUserId = currentUserId,
                  enableCloudSync = enableCloudSync,
                ),
            )
          HomeScreen(
            useWideLayout = useWideLayout,
            onOpenTerminal = { envId ->
              navController.navigate(LinuxBoxRoutes.terminalRoute(envId))
            },
            onOpenDesktop = { envId ->
              navController.navigate(LinuxBoxRoutes.desktopRoute(envId))
            },
            onOpenEnvironmentSettings = { envId ->
              navController.navigate(LinuxBoxRoutes.environmentSettingsRoute(envId))
            },
            onCreateEnvironment = {
              navController.navigate(LinuxBoxRoutes.CREATE_ENVIRONMENT) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
              }
            },
            onOpenAbout = { navController.navigate(LinuxBoxRoutes.ABOUT) },
            onOpenAiAssistant = { envId ->
              navController.navigate(LinuxBoxRoutes.aiAssistantRoute(envId))
            },
            viewModel = homeViewModel,
          )
        }

        composable(LinuxBoxRoutes.CREATE_ENVIRONMENT) {
          CreateEnvironmentScreen(
            useWideLayout = useWideLayout,
            onEnvironmentCreated = {
              navController.navigate(LinuxBoxRoutes.HOME) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
              }
            },
          )
        }

        composable(LinuxBoxRoutes.SETTINGS) {
          SettingsScreen(
            useWideLayout = useWideLayout,
            onOpenLogViewer = { navController.navigate(LinuxBoxRoutes.LOG_VIEWER) },
            onOpenAbout = { navController.navigate(LinuxBoxRoutes.ABOUT) },
            userEmail = userEmail,
            userDisplayName = userDisplayName,
            onSignOut = onSignOut,
            viewModel = settingsViewModel,
          )
        }

        composable(LinuxBoxRoutes.LOG_VIEWER) {
          LogViewerScreen(
            useWideLayout = useWideLayout,
            onNavigateBack = { navController.popBackStack() },
          )
        }

        composable(LinuxBoxRoutes.ABOUT) {
          AboutScreen(
            useWideLayout = useWideLayout,
            onNavigateBack = { navController.popBackStack() },
          )
        }

        composable(
          route = LinuxBoxRoutes.AI_ASSISTANT,
          arguments =
            listOf(
              navArgument(LinuxBoxRoutes.AI_ARG_ENV_ID) {
                type = NavType.StringType
                defaultValue = ""
                nullable = true
              }
            ),
        ) { backStackEntry ->
          val envId = backStackEntry.arguments?.getString(LinuxBoxRoutes.AI_ARG_ENV_ID)
          AiAssistantScreen(
            environmentId = envId,
            onNavigateBack = { navController.popBackStack() },
          )
        }

        composable(
          route = LinuxBoxRoutes.TERMINAL,
          arguments =
            listOf(
              navArgument(LinuxBoxRoutes.TERMINAL_ARG_ENV_ID) { type = NavType.StringType }
            ),
        ) { backStackEntry ->
          val envId =
            backStackEntry.arguments?.getString(LinuxBoxRoutes.TERMINAL_ARG_ENV_ID).orEmpty()
          TerminalScreen(
            environmentId = envId,
            useWideLayout = useWideLayout,
            onNavigateBack = { navController.popBackStack() },
            onOpenAbout = { navController.navigate(LinuxBoxRoutes.ABOUT) },
            onOpenAiAssistant = { id ->
              navController.navigate(LinuxBoxRoutes.aiAssistantRoute(id))
            },
          )
        }

        composable(
          route = LinuxBoxRoutes.DESKTOP,
          arguments =
            listOf(
              navArgument(LinuxBoxRoutes.DESKTOP_ARG_ENV_ID) { type = NavType.StringType }
            ),
        ) { backStackEntry ->
          val envId =
            backStackEntry.arguments?.getString(LinuxBoxRoutes.DESKTOP_ARG_ENV_ID).orEmpty()
          DesktopScreen(
            environmentId = envId,
            onNavigateBack = { navController.popBackStack() },
            onOpenAbout = { navController.navigate(LinuxBoxRoutes.ABOUT) },
          )
        }

        composable(
          route = LinuxBoxRoutes.ENVIRONMENT_SETTINGS,
          arguments =
            listOf(
              navArgument(LinuxBoxRoutes.ENV_SETTINGS_ARG_ENV_ID) { type = NavType.StringType }
            ),
        ) { backStackEntry ->
          val envId =
            backStackEntry.arguments?.getString(LinuxBoxRoutes.ENV_SETTINGS_ARG_ENV_ID).orEmpty()
          EnvironmentSettingsScreen(
            environmentId = envId,
            useWideLayout = useWideLayout,
            onNavigateBack = { navController.popBackStack() },
          )
        }
      }
    }
  }
}

@Composable
private fun KeepScreenOnEffect(enabled: Boolean) {
  val view = LocalView.current
  DisposableEffect(enabled, view) {
    val window = (view.context as? Activity)?.window
    if (window != null) {
      if (enabled) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      } else {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      }
    }
    onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
  }
}
