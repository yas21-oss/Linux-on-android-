package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.logging.AppLogger
import com.example.runtime.Sanitizer
import com.example.ui.theme.AccentColor
import com.example.ui.theme.TerminalColorScheme
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.linuxBoxDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "linuxbox_settings")

data class AppSettings(
  val themeMode: ThemeMode = ThemeMode.DARK,
  val accentColor: AccentColor = AccentColor.TEAL,
  val terminalFontSizeSp: Int = DEFAULT_FONT_SIZE_SP,
  val terminalColorScheme: TerminalColorScheme = TerminalColorScheme.CLASSIC_GREEN,
  val keepScreenOn: Boolean = false,
  val verboseLogging: Boolean = false,
  val reduceEffects: Boolean = false,
  val hardwareAcceleration: Boolean = true,
  val defaultShell: String = DEFAULT_SHELL,
) {
  companion object {
    const val MIN_FONT_SIZE_SP = 10
    const val MAX_FONT_SIZE_SP = 24
    const val DEFAULT_FONT_SIZE_SP = 13
    const val DEFAULT_SHELL = "/bin/bash"
  }
}

class SettingsRepository private constructor(private val dataStore: DataStore<Preferences>) {

  val settingsFlow: Flow<AppSettings> =
    dataStore.data.map { prefs ->
      val themeMode =
        prefs[KEY_THEME_MODE]?.let { stored ->
          ThemeMode.entries.find { it.name == stored }
        } ?: ThemeMode.DARK

      val accentColor =
        prefs[KEY_ACCENT_COLOR]?.let { stored ->
          AccentColor.entries.find { it.name == stored }
        } ?: AccentColor.TEAL

      val fontSizeSp =
        (prefs[KEY_TERMINAL_FONT_SIZE] ?: AppSettings.DEFAULT_FONT_SIZE_SP).coerceIn(
          AppSettings.MIN_FONT_SIZE_SP,
          AppSettings.MAX_FONT_SIZE_SP,
        )

      val terminalScheme =
        prefs[KEY_TERMINAL_COLOR_SCHEME]?.let { stored ->
          TerminalColorScheme.entries.find { it.name == stored }
        } ?: TerminalColorScheme.CLASSIC_GREEN

      val keepScreenOn = prefs[KEY_KEEP_SCREEN_ON] ?: false
      val verboseLogging = prefs[KEY_VERBOSE_LOGGING] ?: false
      val reduceEffects = prefs[KEY_REDUCE_EFFECTS] ?: false
      val hardwareAcceleration = prefs[KEY_HARDWARE_ACCEL] ?: true
      val defaultShell =
        prefs[KEY_DEFAULT_SHELL]?.let { Sanitizer.sanitizeShellPath(it) } ?: AppSettings.DEFAULT_SHELL

      AppSettings(
        themeMode = themeMode,
        accentColor = accentColor,
        terminalFontSizeSp = fontSizeSp,
        terminalColorScheme = terminalScheme,
        keepScreenOn = keepScreenOn,
        verboseLogging = verboseLogging,
        reduceEffects = reduceEffects,
        hardwareAcceleration = hardwareAcceleration,
        defaultShell = defaultShell,
      )
    }

  suspend fun setThemeMode(themeMode: ThemeMode) {
    dataStore.edit { prefs -> prefs[KEY_THEME_MODE] = themeMode.name }
  }

  suspend fun setAccentColor(accentColor: AccentColor) {
    dataStore.edit { prefs -> prefs[KEY_ACCENT_COLOR] = accentColor.name }
  }

  suspend fun setTerminalFontSizeSp(fontSizeSp: Int) {
    val clamped =
      fontSizeSp.coerceIn(AppSettings.MIN_FONT_SIZE_SP, AppSettings.MAX_FONT_SIZE_SP)
    dataStore.edit { prefs -> prefs[KEY_TERMINAL_FONT_SIZE] = clamped }
  }

  suspend fun stepTerminalFontSize(delta: Int) {
    dataStore.edit { prefs ->
      val current = prefs[KEY_TERMINAL_FONT_SIZE] ?: AppSettings.DEFAULT_FONT_SIZE_SP
      prefs[KEY_TERMINAL_FONT_SIZE] =
        (current + delta).coerceIn(AppSettings.MIN_FONT_SIZE_SP, AppSettings.MAX_FONT_SIZE_SP)
    }
  }

  suspend fun setTerminalColorScheme(scheme: TerminalColorScheme) {
    dataStore.edit { prefs -> prefs[KEY_TERMINAL_COLOR_SCHEME] = scheme.name }
  }

  suspend fun setKeepScreenOn(enabled: Boolean) {
    dataStore.edit { prefs -> prefs[KEY_KEEP_SCREEN_ON] = enabled }
  }

  suspend fun setVerboseLogging(enabled: Boolean) {
    AppLogger.setVerboseEnabled(enabled)
    dataStore.edit { prefs -> prefs[KEY_VERBOSE_LOGGING] = enabled }
  }

  suspend fun setReduceEffects(enabled: Boolean) {
    dataStore.edit { prefs -> prefs[KEY_REDUCE_EFFECTS] = enabled }
  }

  suspend fun setHardwareAcceleration(enabled: Boolean) {
    dataStore.edit { prefs -> prefs[KEY_HARDWARE_ACCEL] = enabled }
  }

  suspend fun setDefaultShell(shell: String) {
    val sanitized = Sanitizer.sanitizeShellPath(shell)
    dataStore.edit { prefs -> prefs[KEY_DEFAULT_SHELL] = sanitized }
  }

  suspend fun resetPreferences() {
    dataStore.edit { prefs ->
      prefs[KEY_THEME_MODE] = ThemeMode.DARK.name
      prefs[KEY_ACCENT_COLOR] = AccentColor.TEAL.name
      prefs[KEY_TERMINAL_FONT_SIZE] = AppSettings.DEFAULT_FONT_SIZE_SP
      prefs[KEY_TERMINAL_COLOR_SCHEME] = TerminalColorScheme.CLASSIC_GREEN.name
      prefs[KEY_KEEP_SCREEN_ON] = false
    }
  }

  companion object {
    private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
    private val KEY_ACCENT_COLOR = stringPreferencesKey("accent_color")
    private val KEY_TERMINAL_FONT_SIZE = intPreferencesKey("terminal_font_size_sp")
    private val KEY_TERMINAL_COLOR_SCHEME = stringPreferencesKey("terminal_color_scheme")
    private val KEY_KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
    private val KEY_VERBOSE_LOGGING = booleanPreferencesKey("verbose_logging")
    private val KEY_REDUCE_EFFECTS = booleanPreferencesKey("reduce_effects")
    private val KEY_HARDWARE_ACCEL = booleanPreferencesKey("webview_hardware_accel")
    private val KEY_DEFAULT_SHELL = stringPreferencesKey("default_login_shell")

    @Volatile private var instance: SettingsRepository? = null

    fun getInstance(context: Context): SettingsRepository {
      return instance
        ?: synchronized(this) {
          instance
            ?: SettingsRepository(context.applicationContext.linuxBoxDataStore).also {
              instance = it
            }
        }
    }
  }
}
