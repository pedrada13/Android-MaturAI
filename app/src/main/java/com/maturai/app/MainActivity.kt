package com.maturai.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.maturai.app.data.ConfigStore
import com.maturai.app.hub.HubForegroundService
import com.maturai.app.ui.CameraScreen
import com.maturai.app.ui.MaturAITheme
import com.maturai.app.ui.SetupScreen
import com.maturai.app.ui.ViewerScreen
import com.maturai.app.util.BatteryHelper

private sealed interface AppScreen {
    data object Setup : AppScreen
    data class Camera(val serverUrl: String, val allowInsecureTls: Boolean = false) : AppScreen
    data class Viewer(
        val serverUrl: String,
        val isHubMode: Boolean,
        val allowInsecureTls: Boolean = false
    ) : AppScreen
}

class MainActivity : ComponentActivity() {
    private var hasCameraPermission by mutableStateOf(false)
    private var isIgnoringBattery by mutableStateOf(false)
    private var currentScreen by mutableStateOf<AppScreen>(AppScreen.Setup)
    private var isDarkTheme by mutableStateOf(false)

    private val cameraPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPermission = granted }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* apenas habilita notificação do ForegroundService no Android 13+ */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = ConfigStore(this)
        isDarkTheme = store.load().darkTheme
        applySystemBars(isDarkTheme)
        refreshSystemStates()

        setContent {
            LaunchedEffect(isDarkTheme) {
                applySystemBars(isDarkTheme)
            }
            MaturAITheme(darkTheme = isDarkTheme) {
                when (val s = currentScreen) {
                    is AppScreen.Setup -> SetupScreen(
                        initialConfig = store.load(),
                        hasCameraPermission = hasCameraPermission,
                        isIgnoringBattery = isIgnoringBattery,
                        isDarkTheme = isDarkTheme,
                        onToggleTheme = {
                            val next = !isDarkTheme
                            isDarkTheme = next
                            store.save(store.load().copy(darkTheme = next))
                        },
                        onRequestCameraPermission = {
                            cameraPermLauncher.launch(Manifest.permission.CAMERA)
                        },
                        onRequestBatteryExemption = {
                            BatteryHelper.requestIgnoreBatteryOptimizations(this)
                        },
                        onRequestNotificationsIfNeeded = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onSaveConfig = { store.save(it.copy(darkTheme = isDarkTheme)) },
                        onOpenCamera = { url, insecure -> currentScreen = AppScreen.Camera(url, insecure) },
                        onOpenViewer = { url, insecure -> currentScreen = AppScreen.Viewer(url, isHubMode = false, allowInsecureTls = insecure) },
                        onStartHub = { cfg ->
                            HubForegroundService.start(this)
                            val scheme = if (cfg.hubUseHttps) "https" else "http"
                            // Vai DIRETO ao Viewer + RAM/CPU (sem perguntar se quer ser Câmera)
                            currentScreen = AppScreen.Viewer("$scheme://127.0.0.1:${cfg.hubPort}", isHubMode = true)
                        }
                    )

                    is AppScreen.Camera -> CameraScreen(
                        serverUrl = s.serverUrl,
                        initialConfig = store.load(),
                        hasCameraPermission = hasCameraPermission,
                        allowInsecureTls = s.allowInsecureTls,
                        onRequestCameraPermission = {
                            cameraPermLauncher.launch(Manifest.permission.CAMERA)
                        },
                        onSaveConfig = { store.save(it) },
                        onBack = { currentScreen = AppScreen.Setup }
                    )

                    is AppScreen.Viewer -> ViewerScreen(
                        serverUrl = s.serverUrl,
                        isHubMode = s.isHubMode,
                        initialConfig = store.load(),
                        allowInsecureTls = s.allowInsecureTls,
                        onSaveConfig = { store.save(it) },
                        onStopHubAndExit = {
                            HubForegroundService.stop(this)
                            currentScreen = AppScreen.Setup
                        },
                        onBack = { currentScreen = AppScreen.Setup }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSystemStates()
    }

    private fun applySystemBars(darkTheme: Boolean) {
        val style = if (darkTheme) {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }

    private fun refreshSystemStates() {
        hasCameraPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        isIgnoringBattery = BatteryHelper.isIgnoringBatteryOptimizations(this)
    }
}
