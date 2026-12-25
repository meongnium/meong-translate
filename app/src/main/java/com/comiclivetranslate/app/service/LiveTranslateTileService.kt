package com.comiclivetranslate.app.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.comiclivetranslate.app.ComicTranslateApp
import com.comiclivetranslate.app.MainActivity
import com.comiclivetranslate.app.R
import com.comiclivetranslate.app.domain.model.CaptureSessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class LiveTranslateTileService : TileService() {

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateJob: Job? = null

    private val serviceStateHolder
        get() = (application as ComicTranslateApp).container.serviceStateHolder

    override fun onStartListening() {
        super.onStartListening()
        stateJob?.cancel()
        stateJob = tileScope.launch {
            serviceStateHolder.state.collect { runtime ->
                updateTile(runtime.sessionState)
            }
        }
    }

    override fun onStopListening() {
        stateJob?.cancel()
        super.onStopListening()
    }

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val currentState = serviceStateHolder.state.value.sessionState
        if (currentState != CaptureSessionState.STOPPED) {
            startService(LiveTranslateService.stopIntent(this))
            return
        }

        val canUseA11yDirect = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            Settings.canDrawOverlays(this) &&
            ScrollAcceleratorAccessibilityService.activeInstance != null

        if (canUseA11yDirect) {
            ContextCompat.startForegroundService(
                this,
                LiveTranslateService.startAccessibilityIntent(this),
            )
            return
        }

        val targetIntent = if (Settings.canDrawOverlays(this)) {
            Intent(this, CapturePermissionActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                targetIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(targetIntent)
        }
    }

    private fun updateTile(sessionState: CaptureSessionState) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.qs_tile_label)
        tile.state = when (sessionState) {
            CaptureSessionState.STOPPED -> Tile.STATE_INACTIVE
            CaptureSessionState.RUNNING, CaptureSessionState.PAUSED -> Tile.STATE_ACTIVE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when (sessionState) {
                CaptureSessionState.RUNNING -> getString(R.string.qs_tile_subtitle_active)
                CaptureSessionState.PAUSED -> getString(R.string.qs_tile_subtitle_paused)
                CaptureSessionState.STOPPED -> getString(R.string.qs_tile_subtitle_off)
            }
        }
        tile.updateTile()
    }
}
