package com.example

import android.app.Application
import com.example.data.EnvironmentRepository
import com.example.data.SettingsRepository
import com.example.logging.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class LinuxBoxApplication : Application() {
  private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  override fun onCreate() {
    super.onCreate()
    AppLogger.init(this)
    AppLogger.info("App", "YAS started")
    EnvironmentRepository.init(this)

    val repository = SettingsRepository.getInstance(this)
    applicationScope.launch {
      repository.settingsFlow.collect { saved ->
        AppLogger.setVerboseEnabled(saved.verboseLogging)
      }
    }
  }
}
