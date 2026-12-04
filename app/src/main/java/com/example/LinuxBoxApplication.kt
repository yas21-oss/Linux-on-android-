package com.example

import android.app.Application
import com.example.data.EnvironmentRepository
import com.example.data.SettingsRepository
import com.example.logging.AppLogger
import com.example.runtime.RootfsInstaller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class LinuxBoxApplication : Application() {
  private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  override fun onCreate() {
    super.onCreate()
    AppLogger.init(this)
    EnvironmentRepository.init(this)
    val installer = RootfsInstaller.getInstance(this)

    applicationScope.launch {
      EnvironmentRepository.get().refresh()
      installer.resumePendingInstallsIfAny()
      AppLogger.info("App", "YAS started")
    }

    val repository = SettingsRepository.getInstance(this)
    applicationScope.launch {
      repository.settingsFlow.collect { saved ->
        AppLogger.setVerboseEnabled(saved.verboseLogging)
      }
    }
  }
}
