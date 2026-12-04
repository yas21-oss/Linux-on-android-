package com.example

import android.content.Context
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.core.app.ApplicationProvider
import com.example.data.EnvironmentRepository
import com.example.ui.settings.SettingsViewModel
import com.example.ui.theme.LinuxBoxTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class EnvironmentManagerRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  @After
  fun cleanUpEnvironments() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    EnvironmentRepository.init(context)
    val repo = EnvironmentRepository.get()
    repo.environments.value.forEach { repo.delete(it.id) }
  }

  private fun setAuthenticatedContent(onSignOut: (() -> Unit)? = null) {
    composeTestRule.setContent {
      val context = LocalContext.current
      val settingsVm: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(context))
      LinuxBoxTheme {
        AuthenticatedLinuxBoxContent(
          currentUserId = "test-user-uid",
          userEmail = "dev@linuxbox.test",
          userDisplayName = "Dev User",
          enableCloudSync = false,
          useWideLayout = false,
          settingsViewModel = settingsVm,
          onSignOut = onSignOut,
        )
      }
    }
  }

  @Test
  fun `create environment, persist dns settings, reopen settings, and delete environment`() {
    setAuthenticatedContent()

    // 1. Starts empty on Home
    composeTestRule.onNodeWithTag("home_empty_state").assertIsDisplayed()
    composeTestRule.onNodeWithText("No environments yet").assertIsDisplayed()

    // 2. Navigate to Create via empty state button and create default environment
    composeTestRule.onNodeWithTag("home_empty_create_button").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("create_submit_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("create_submit_button").performScrollTo().performClick()

    // 3. Returns to Home automatically and displays the created environment
    composeTestRule.waitUntil(5_000L) {
      val env = EnvironmentRepository.get().environments.value.firstOrNull()
      env != null &&
        composeTestRule.onAllNodesWithTag("env_card_${env.id}").fetchSemanticsNodes().isNotEmpty()
    }
    val createdEnv = EnvironmentRepository.get().environments.value.single()
    assertEquals("ubuntu-dev", createdEnv.name)
    composeTestRule.onNodeWithTag("env_card_${createdEnv.id}").performScrollTo().assertIsDisplayed()

    // 4. Open Environment Settings from card menu, change DNS, and Save
    composeTestRule.onNodeWithTag("env_menu_${createdEnv.id}").performClick()
    composeTestRule.onNodeWithTag("env_menu_settings_${createdEnv.id}").performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("env_settings_dns_input").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("env_settings_dns_input").performTextReplacement("9.9.9.9, 1.0.0.1")
    composeTestRule.onNodeWithTag("env_settings_save_button").performScrollTo().performClick()

    // Wait for async Dispatchers.IO saveSettings() to persist on disk and navigate back
    composeTestRule.waitUntil(5_000L) {
      EnvironmentRepository.get().getSettings(createdEnv.id)?.dnsServers == "9.9.9.9, 1.0.0.1" &&
        composeTestRule.onAllNodesWithTag("env_card_${createdEnv.id}").fetchSemanticsNodes().isNotEmpty()
    }

    // Re-read from disk to confirm persistence beyond memory
    EnvironmentRepository.get().refresh()
    assertEquals(
      "9.9.9.9, 1.0.0.1",
      EnvironmentRepository.get().getSettings(createdEnv.id)?.dnsServers,
    )

    // 5. Reopen Environment Settings and verify saved DNS appears in UI
    composeTestRule.onNodeWithTag("env_menu_${createdEnv.id}").performScrollTo().performClick()
    composeTestRule.onNodeWithTag("env_menu_settings_${createdEnv.id}").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("env_settings_dns_input").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("env_settings_dns_input").assertTextContains("9.9.9.9, 1.0.0.1")
    composeTestRule.onNodeWithTag("env_settings_back_button").performClick()

    // 6. Delete environment from Home and confirm empty state returns
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("env_menu_${createdEnv.id}").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("env_menu_${createdEnv.id}").performScrollTo().performClick()
    composeTestRule.onNodeWithText("Delete").performClick()

    composeTestRule.waitUntil(5_000L) {
      EnvironmentRepository.get().environments.value.isEmpty() &&
        composeTestRule.onAllNodesWithTag("home_empty_state").fetchSemanticsNodes().isNotEmpty()
    }
    assertTrue(EnvironmentRepository.get().environments.value.isEmpty())
    composeTestRule.onNodeWithText("No environments yet").assertIsDisplayed()
  }

  @Test
  fun `duplicate environment name shows error snackbar on create screen`() {
    setAuthenticatedContent()

    composeTestRule.onNodeWithTag("home_empty_create_button").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("create_submit_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("create_submit_button").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      val env = EnvironmentRepository.get().environments.value.firstOrNull()
      env != null &&
        composeTestRule.onAllNodesWithTag("env_card_${env.id}").fetchSemanticsNodes().isNotEmpty()
    }

    // Open Create tab again and try creating the same default "ubuntu-dev" name
    composeTestRule.onNodeWithTag("bottom_nav_create").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("create_submit_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("create_submit_button").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule
        .onAllNodesWithText("An environment named \"ubuntu-dev\" already exists")
        .fetchSemanticsNodes()
        .isNotEmpty()
    }
    composeTestRule
      .onNodeWithText("An environment named \"ubuntu-dev\" already exists")
      .assertIsDisplayed()
  }

  @Test
  fun `ai assistant route opens from home and settings shows sign out button`() {
    var signOutClicked = false
    setAuthenticatedContent(onSignOut = { signOutClicked = true })

    composeTestRule.onNodeWithTag("home_ai_button").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("ai_welcome_card").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("ai_welcome_card").assertIsDisplayed()
    composeTestRule.onNodeWithTag("ai_back_button").performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("bottom_nav_settings").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("bottom_nav_settings").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("settings_sign_out_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("settings_sign_out_button").performScrollTo().performClick()
    assertTrue(signOutClicked)
  }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class StartupWorkspaceRobolectricTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<MainActivity>()

  @Test
  fun `startup opens HomeScreen directly without Google Sign-In gate and allows About navigation`() {
    composeTestRule.waitUntil(5_000L) {
      composeTestRule
        .onAllNodesWithTag("home_empty_state")
        .fetchSemanticsNodes()
        .isNotEmpty()
    }
    composeTestRule.onNodeWithTag("home_empty_state").assertIsDisplayed()
    assertTrue(
      composeTestRule
        .onAllNodesWithTag("auth_google_sign_in_button")
        .fetchSemanticsNodes()
        .isEmpty()
    )

    composeTestRule.onNodeWithTag("bottom_nav_settings").performClick()
    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("settings_about_button").fetchSemanticsNodes().isNotEmpty()
    }
    assertTrue(
      composeTestRule
        .onAllNodesWithTag("settings_sign_out_button")
        .fetchSemanticsNodes()
        .isEmpty()
    )
    composeTestRule.onNodeWithTag("settings_about_button").performScrollTo().performClick()

    composeTestRule.waitUntil(5_000L) {
      composeTestRule.onAllNodesWithTag("about_back_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("about_back_button").performClick()
    composeTestRule.onNodeWithTag("settings_about_button").performScrollTo().assertIsDisplayed()
  }
}
