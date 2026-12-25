package com.comiclivetranslate.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.comiclivetranslate.app.service.LiveTranslateService
import com.comiclivetranslate.app.ui.main.MainScreen
import com.comiclivetranslate.app.ui.main.MainUiEffect
import com.comiclivetranslate.app.ui.main.MainUiEvent
import com.comiclivetranslate.app.ui.main.MainViewModel
import com.comiclivetranslate.app.ui.theme.ComicLiveTranslateTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        MainViewModel.factory((application as ComicTranslateApp).container)
    }

    private var showNotificationRationale by mutableStateOf(false)

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            refreshPermissions()
            if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (!shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                    openAppDetailsSettings()
                }
            }
        }

    private val mediaProjectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                val startIntent = LiveTranslateService.startIntent(
                    context = this,
                    resultCode = result.resultCode,
                    resultData = data,
                )
                ContextCompat.startForegroundService(this, startIntent)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        setContent {
            ComicLiveTranslateTheme {
                val state by viewModel.state.collectAsStateWithLifecycle()

                LaunchedEffect(Unit) {
                    viewModel.effects.collect { effect ->
                        handleEffect(effect)
                    }
                }

                MainScreen(
                    state = state,
                    onEvent = viewModel::onEvent,
                )

                if (showNotificationRationale) {
                    AlertDialog(
                        onDismissRequest = { showNotificationRationale = false },
                        title = { Text(text = stringResource(R.string.dialog_notification_rationale_title)) },
                        text = { Text(text = stringResource(R.string.dialog_notification_rationale_body)) },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    showNotificationRationale = false
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                },
                            ) {
                                Text(text = stringResource(R.string.action_continue))
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showNotificationRationale = false }) {
                                Text(text = stringResource(R.string.action_cancel))
                            }
                        },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (application as ComicTranslateApp).container.serviceStateHolder.setAppInForeground(true)
        refreshPermissions()
    }

    override fun onPause() {
        (application as ComicTranslateApp).container.serviceStateHolder.setAppInForeground(false)
        super.onPause()
    }

    private fun refreshPermissions() {
        val overlayGranted = Settings.canDrawOverlays(this)
        val notificationGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val accessibilityEnabled = isScrollAcceleratorEnabled()
        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoringBattery = powerManager?.isIgnoringBatteryOptimizations(packageName) ?: true
        viewModel.onEvent(
            MainUiEvent.PermissionsRefreshed(
                overlayGranted = overlayGranted,
                notificationGranted = notificationGranted,
                accessibilityEnabled = accessibilityEnabled,
                ignoringBatteryOptimizations = ignoringBattery,
            ),
        )
    }

    private fun isScrollAcceleratorEnabled(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        return enabled.contains("$packageName/.service.ScrollAcceleratorAccessibilityService") ||
            enabled.contains("$packageName/com.comiclivetranslate.app.service.ScrollAcceleratorAccessibilityService")
    }

    private fun handleEffect(effect: MainUiEffect) {
        when (effect) {
            MainUiEffect.LaunchOverlayPermissionSettings -> {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                )
                startActivity(intent)
            }
            MainUiEffect.LaunchNotificationPermissionRequest -> {
                requestNotificationPermissionSafely()
            }
            MainUiEffect.LaunchAccessibilitySettings -> {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            MainUiEffect.LaunchBatteryOptimizationSettings -> {
                runCatching {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }.onFailure {
                    openAppDetailsSettings()
                }
            }
            MainUiEffect.StartAccessibilityCaptureService -> {
                ContextCompat.startForegroundService(
                    this,
                    LiveTranslateService.startAccessibilityIntent(this),
                )
            }
            MainUiEffect.LaunchMediaProjectionRequest -> {
                val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                mediaProjectionLauncher.launch(manager.createScreenCaptureIntent())
            }
            MainUiEffect.StopLiveTranslateService -> {
                startService(LiveTranslateService.stopIntent(this))
            }
            is MainUiEffect.OpenExternalUrl -> {
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(effect.url)))
                }
            }
        }
    }

    private fun requestNotificationPermissionSafely() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val permission = Manifest.permission.POST_NOTIFICATIONS
        when {
            ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED -> {
                refreshPermissions()
            }
            shouldShowRequestPermissionRationale(permission) -> {
                showNotificationRationale = true
            }
            else -> {
                notificationPermissionLauncher.launch(permission)
            }
        }
    }

    private fun openAppDetailsSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        startActivity(intent)
    }
}
