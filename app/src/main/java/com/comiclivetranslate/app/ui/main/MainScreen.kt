package com.comiclivetranslate.app.ui.main

import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.os.Build
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.comiclivetranslate.app.R
import com.comiclivetranslate.app.data.ocr.OnnxOcrModelManager
import com.comiclivetranslate.app.data.translation.MlKitModelManager
import com.comiclivetranslate.app.domain.model.CaptureSessionState
import com.comiclivetranslate.app.domain.model.ModelDownloadState
import com.comiclivetranslate.app.domain.model.OcrEngineMode
import com.comiclivetranslate.app.domain.model.OcrScript
import com.comiclivetranslate.app.domain.model.ReadingZonePreset
import com.comiclivetranslate.app.domain.model.SourceLanguage
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    state: MainUiState,
    onEvent: (MainUiEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isPortrait = LocalConfiguration.current.orientation != Configuration.ORIENTATION_LANDSCAPE
    val effectiveTopCrop = state.readingZonePreset.resolveTopCropPercent(isPortrait, state.topCropPercent)
    val effectiveBottomCrop = state.readingZonePreset.resolveBottomCropPercent(state.bottomCropPercent)
    var cropPreviewTick by remember { mutableIntStateOf(0) }
    var showCropGuide by remember { mutableStateOf(false) }
    var pendingDeleteLanguage by remember { mutableStateOf<SourceLanguage?>(null) }
    var showAppPickerDialog by remember { mutableStateOf(false) }

    LaunchedEffect(cropPreviewTick) {
        if (cropPreviewTick > 0) {
            showCropGuide = true
            delay(1000L)
            showCropGuide = false
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                        )
                    },
                )
            },
            bottomBar = {
                Surface(tonalElevation = 2.dp) {
                    PrimaryActionSection(
                        state = state,
                        onToggle = { onEvent(MainUiEvent.ToggleLiveTranslate) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                    )
                }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                PermissionsSection(
                    overlayGranted = state.overlayPermissionGranted,
                    notificationGranted = state.notificationPermissionGranted,
                    accessibilityConnected = state.isAccessibilityConnected,
                    accessibilitySettingEnabled = state.isAccessibilitySettingEnabled,
                    ignoringBatteryOptimizations = state.isIgnoringBatteryOptimizations,
                    onGrantOverlay = { onEvent(MainUiEvent.RequestOverlayPermission) },
                    onGrantNotification = { onEvent(MainUiEvent.RequestNotificationPermission) },
                    onOpenAccessibility = { onEvent(MainUiEvent.RequestAccessibilitySettings) },
                    onOpenBatterySettings = { onEvent(MainUiEvent.RequestBatteryOptimizationSettings) },
                )

                LanguageSection(
                    selectedLanguage = state.sourceLanguage,
                    onSelectLanguage = { onEvent(MainUiEvent.SelectSourceLanguage(it)) },
                )

                OcrEngineSection(
                    ocrEngineMode = state.ocrEngineMode,
                    onnxScriptStates = state.onnxScriptStates,
                    onSelectMode = { onEvent(MainUiEvent.SelectOcrEngineMode(it)) },
                    onDownloadScript = { onEvent(MainUiEvent.DownloadOnnxScript(it)) },
                    onDeleteScript = { onEvent(MainUiEvent.DeleteOnnxScript(it)) },
                )

                OfflinePackManagerSection(
                    selectedLanguage = state.sourceLanguage,
                    modelStates = state.allModelStates,
                    onDownload = { onEvent(MainUiEvent.DownloadModel(it)) },
                    onRequestDelete = { pendingDeleteLanguage = it },
                )

                FontScaleSection(
                    fontScalePercent = state.fontScalePercent,
                    onChangeFontScale = { onEvent(MainUiEvent.ChangeFontScale(it)) },
                )

                SettleDelaySection(
                    settleDelayMs = state.settleDelayMs,
                    onChangeDelay = { onEvent(MainUiEvent.ChangeSettleDelay(it)) },
                )

                ReadingZoneSection(
                    preset = state.readingZonePreset,
                    effectiveTopCrop = effectiveTopCrop,
                    effectiveBottomCrop = effectiveBottomCrop,
                    onSelectPreset = { preset ->
                        cropPreviewTick++
                        onEvent(MainUiEvent.SelectReadingZonePreset(preset))
                    },
                    onChangeTopCrop = { percent ->
                        cropPreviewTick++
                        onEvent(MainUiEvent.ChangeTopCrop(percent))
                    },
                    onChangeBottomCrop = { percent ->
                        cropPreviewTick++
                        onEvent(MainUiEvent.ChangeBottomCrop(percent))
                    },
                )

                if (state.supportsAccessibilityCapture) {
                    CompatibilityCaptureSection(
                        enabled = state.compatibilityMediaProjection,
                        isServiceActive = state.isServiceActive,
                        onToggle = { onEvent(MainUiEvent.ToggleCompatibilityCapture(it)) },
                    )
                }

                ActiveAppsSection(
                    restrictToSelectedApps = state.restrictToSelectedApps,
                    selectedCount = state.allowedPackages.size,
                    onToggleRestrict = { onEvent(MainUiEvent.ToggleRestrictToSelectedApps(it)) },
                    onOpenPicker = { showAppPickerDialog = true },
                )

                AboutAndUpdatesSection(
                    appVersionName = state.appVersionName,
                    updateState = state.updateState,
                    onCheckForUpdates = { onEvent(MainUiEvent.CheckForUpdates) },
                    onDownloadApk = { url -> onEvent(MainUiEvent.OpenDownloadUrl(url)) },
                )
            }
        }

        if (showCropGuide) {
            CropBoundaryGuideOverlay(
                topCropPercent = effectiveTopCrop,
                bottomCropPercent = effectiveBottomCrop,
            )
        }

        if (showAppPickerDialog) {
            AppAllowlistPickerDialog(
                allowedPackages = state.allowedPackages,
                onTogglePackage = { pkg -> onEvent(MainUiEvent.ToggleAllowedPackage(pkg)) },
                onDismiss = { showAppPickerDialog = false },
            )
        }

        pendingDeleteLanguage?.let { lang ->
            AlertDialog(
                onDismissRequest = { pendingDeleteLanguage = null },
                title = { Text(text = stringResource(R.string.dialog_delete_pack_title, lang.displayName)) },
                text = {
                    Text(
                        text = stringResource(
                            R.string.dialog_delete_pack_body,
                            MlKitModelManager.ESTIMATED_PACK_SIZE_MB,
                        ),
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            onEvent(MainUiEvent.DeleteModel(lang))
                            pendingDeleteLanguage = null
                        },
                    ) {
                        Text(
                            text = stringResource(R.string.action_delete),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDeleteLanguage = null }) {
                        Text(text = stringResource(R.string.action_cancel))
                    }
                },
            )
        }
    }
}

@Composable
private fun CropBoundaryGuideOverlay(
    topCropPercent: Int,
    bottomCropPercent: Int,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val hPx = constraints.maxHeight.coerceAtLeast(1)
        val topLineY = ((0.04f + topCropPercent / 100f).coerceIn(0.04f, 0.45f) * hPx).roundToInt()
        val bottomLineY = ((0.96f - bottomCropPercent / 100f).coerceIn(0.55f, 0.96f) * hPx).roundToInt()

        Box(
            modifier = Modifier
                .offset { IntOffset(0, topLineY) }
                .fillMaxWidth()
                .height(2.dp)
                .background(Color(0xDD38BDF8)),
        )
        Box(
            modifier = Modifier
                .offset { IntOffset(0, bottomLineY) }
                .fillMaxWidth()
                .height(2.dp)
                .background(Color(0xDD38BDF8)),
        )
    }
}

@Composable
private fun PermissionsSection(
    overlayGranted: Boolean,
    notificationGranted: Boolean,
    accessibilityConnected: Boolean,
    accessibilitySettingEnabled: Boolean,
    ignoringBatteryOptimizations: Boolean,
    onGrantOverlay: () -> Unit,
    onGrantNotification: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionLabel(text = stringResource(R.string.section_permissions))

        PermissionRow(
            title = stringResource(R.string.permission_overlay_title),
            granted = overlayGranted,
            isOptional = false,
            onGrant = onGrantOverlay,
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PermissionRow(
                title = stringResource(R.string.permission_notification_title),
                granted = notificationGranted,
                isOptional = false,
                onGrant = onGrantNotification,
            )
        }

        AccessibilityStatusRow(
            connected = accessibilityConnected,
            settingEnabled = accessibilitySettingEnabled,
            onOpenSettings = onOpenAccessibility,
        )

        BatteryOptimizationRow(
            unrestricted = ignoringBatteryOptimizations,
            onOpenSettings = onOpenBatterySettings,
        )
    }
}

@Composable
private fun BatteryOptimizationRow(
    unrestricted: Boolean,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.permission_battery_title),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(
                    if (unrestricted) R.string.battery_status_unrestricted else R.string.battery_status_restricted,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = if (unrestricted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (!unrestricted) {
            TextButton(onClick = onOpenSettings) {
                Text(text = stringResource(R.string.action_allow))
            }
        }
    }
}

@Composable
private fun AccessibilityStatusRow(
    connected: Boolean,
    settingEnabled: Boolean,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.permission_a11y_title),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(
                    when {
                        connected -> R.string.a11y_status_connected
                        settingEnabled -> R.string.a11y_status_disconnected
                        else -> R.string.status_optional
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    connected -> MaterialTheme.colorScheme.primary
                    settingEnabled -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }

        if (!connected) {
            TextButton(onClick = onOpenSettings) {
                Text(
                    text = stringResource(
                        if (settingEnabled) R.string.action_reconnect else R.string.action_enable,
                    ),
                )
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    granted: Boolean,
    isOptional: Boolean,
    onGrant: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(
                    when {
                        granted -> R.string.status_granted
                        isOptional -> R.string.status_optional
                        else -> R.string.status_required
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    granted -> MaterialTheme.colorScheme.primary
                    isOptional -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.error
                },
            )
        }

        if (!granted) {
            TextButton(onClick = onGrant) {
                Text(text = stringResource(if (isOptional) R.string.action_enable else R.string.action_grant))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanguageSection(
    selectedLanguage: SourceLanguage,
    onSelectLanguage: (SourceLanguage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val primaryLanguages = listOf(SourceLanguage.KOREAN, SourceLanguage.SPANISH, SourceLanguage.JAPANESE)
    val romanceLanguages = listOf(SourceLanguage.PORTUGUESE, SourceLanguage.FRENCH, SourceLanguage.ITALIAN)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionLabel(text = stringResource(R.string.section_source_language))

        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            primaryLanguages.forEachIndexed { index, language ->
                SegmentedButton(
                    selected = language == selectedLanguage,
                    onClick = { onSelectLanguage(language) },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = primaryLanguages.size,
                    ),
                ) {
                    Text(text = language.displayName)
                }
            }
        }

        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            romanceLanguages.forEachIndexed { index, language ->
                SegmentedButton(
                    selected = language == selectedLanguage,
                    onClick = { onSelectLanguage(language) },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = romanceLanguages.size,
                    ),
                ) {
                    Text(text = language.displayName)
                }
            }
        }

        Text(
            text = stringResource(R.string.target_language_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OcrEngineSection(
    ocrEngineMode: OcrEngineMode,
    onnxScriptStates: Map<OcrScript, ModelDownloadState>,
    onSelectMode: (OcrEngineMode) -> Unit,
    onDownloadScript: (OcrScript) -> Unit,
    onDeleteScript: (OcrScript) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionLabel(text = stringResource(R.string.section_ocr_engine))

        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = ocrEngineMode == OcrEngineMode.FAST_MLKIT,
                onClick = { onSelectMode(OcrEngineMode.FAST_MLKIT) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            ) {
                Text(text = stringResource(R.string.ocr_fast_mlkit))
            }
            SegmentedButton(
                selected = ocrEngineMode == OcrEngineMode.SHARP_ONNX,
                onClick = { onSelectMode(OcrEngineMode.SHARP_ONNX) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            ) {
                Text(text = stringResource(R.string.ocr_sharp_onnx))
            }
        }

        if (ocrEngineMode == OcrEngineMode.SHARP_ONNX) {
            Text(
                text = stringResource(R.string.ocr_sharp_caption),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OcrScript.entries.forEach { script ->
                val spec = OnnxOcrModelManager.specFor(script)
                val state = onnxScriptStates[script] ?: ModelDownloadState.Checking
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = spec.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            val statusText = when (state) {
                                ModelDownloadState.Checking -> stringResource(R.string.model_status_checking)
                                ModelDownloadState.Downloaded -> stringResource(
                                    R.string.pack_status_ready,
                                    spec.estimatedTotalMb,
                                )
                                ModelDownloadState.NotDownloaded -> stringResource(
                                    R.string.pack_status_not_downloaded,
                                    spec.estimatedTotalMb,
                                )
                                ModelDownloadState.Downloading -> stringResource(R.string.model_status_downloading)
                                is ModelDownloadState.Error -> stringResource(R.string.model_status_error, state.message)
                            }
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.bodySmall,
                                color = when (state) {
                                    ModelDownloadState.Downloaded -> MaterialTheme.colorScheme.primary
                                    is ModelDownloadState.Error -> MaterialTheme.colorScheme.error
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }

                        when (state) {
                            ModelDownloadState.Downloaded -> {
                                IconButton(onClick = { onDeleteScript(script) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = stringResource(R.string.action_delete),
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                            ModelDownloadState.NotDownloaded -> {
                                FilledTonalButton(onClick = { onDownloadScript(script) }) {
                                    Text(text = stringResource(R.string.action_download))
                                }
                            }
                            is ModelDownloadState.Error -> {
                                FilledTonalButton(onClick = { onDownloadScript(script) }) {
                                    Text(text = stringResource(R.string.action_retry))
                                }
                            }
                            else -> Unit
                        }
                    }
                    if (state is ModelDownloadState.Downloading) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun CompatibilityCaptureSection(
    enabled: Boolean,
    isServiceActive: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = stringResource(R.string.compat_capture_title),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(
                    if (isServiceActive) R.string.compat_capture_applies_next else R.string.compat_capture_caption,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = onToggle,
        )
    }
}

@Composable
private fun OfflinePackManagerSection(
    selectedLanguage: SourceLanguage,
    modelStates: Map<SourceLanguage, ModelDownloadState>,
    onDownload: (SourceLanguage) -> Unit,
    onRequestDelete: (SourceLanguage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val downloadedCount = modelStates.values.count { it == ModelDownloadState.Downloaded }
    val totalMb = downloadedCount * MlKitModelManager.ESTIMATED_PACK_SIZE_MB

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionLabel(text = stringResource(R.string.section_offline_model))
            Text(
                text = stringResource(R.string.pack_manager_summary, downloadedCount, totalMb),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        SourceLanguage.entries.forEach { language ->
            val state = modelStates[language] ?: ModelDownloadState.Checking
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val title = if (language == selectedLanguage) {
                            "${language.displayName} (${language.shortTag}) • Active"
                        } else {
                            "${language.displayName} (${language.shortTag})"
                        }
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        val statusText = when (state) {
                            ModelDownloadState.Checking -> stringResource(R.string.model_status_checking)
                            ModelDownloadState.Downloaded -> stringResource(
                                R.string.pack_status_ready,
                                MlKitModelManager.ESTIMATED_PACK_SIZE_MB,
                            )
                            ModelDownloadState.NotDownloaded -> stringResource(
                                R.string.pack_status_not_downloaded,
                                MlKitModelManager.ESTIMATED_PACK_SIZE_MB,
                            )
                            ModelDownloadState.Downloading -> stringResource(R.string.model_status_downloading)
                            is ModelDownloadState.Error -> stringResource(R.string.model_status_error, state.message)
                        }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = when (state) {
                                ModelDownloadState.Downloaded -> MaterialTheme.colorScheme.primary
                                is ModelDownloadState.Error -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }

                    when (state) {
                        ModelDownloadState.Downloaded -> {
                            IconButton(onClick = { onRequestDelete(language) }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.action_delete),
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        ModelDownloadState.NotDownloaded -> {
                            FilledTonalButton(onClick = { onDownload(language) }) {
                                Text(text = stringResource(R.string.action_download))
                            }
                        }
                        is ModelDownloadState.Error -> {
                            FilledTonalButton(onClick = { onDownload(language) }) {
                                Text(text = stringResource(R.string.action_retry))
                            }
                        }
                        else -> Unit
                    }
                }
                if (state is ModelDownloadState.Downloading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun FontScaleSection(
    fontScalePercent: Int,
    onChangeFontScale: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionLabel(text = stringResource(R.string.section_font_scale))
            Text(
                text = stringResource(R.string.font_scale_value, fontScalePercent),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        Slider(
            value = fontScalePercent.toFloat(),
            onValueChange = { v ->
                val snapped = ((v / 5f).roundToInt() * 5).coerceIn(85, 125)
                onChangeFontScale(snapped)
            },
            valueRange = 85f..125f,
            steps = 7,
            modifier = Modifier.fillMaxWidth(),
        )

        Text(
            text = stringResource(R.string.font_scale_caption),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SettleDelaySection(
    settleDelayMs: Long,
    onChangeDelay: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val seconds = settleDelayMs / 1000f
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionLabel(text = stringResource(R.string.section_settle_delay))
            Text(
                text = stringResource(R.string.settle_delay_value, seconds),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        Slider(
            value = seconds,
            onValueChange = { value ->
                val snappedMs = ((value * 10f).roundToLong() * 100L).coerceIn(200L, 1500L)
                onChangeDelay(snappedMs)
            },
            valueRange = 0.2f..1.5f,
            steps = 12,
            modifier = Modifier.fillMaxWidth(),
        )

        Text(
            text = stringResource(R.string.settle_delay_caption),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReadingZoneSection(
    preset: ReadingZonePreset,
    effectiveTopCrop: Int,
    effectiveBottomCrop: Int,
    onSelectPreset: (ReadingZonePreset) -> Unit,
    onChangeTopCrop: (Int) -> Unit,
    onChangeBottomCrop: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isBrowserPreset = preset == ReadingZonePreset.BROWSER_ADAPTIVE
    val isFullscreenPreset = preset == ReadingZonePreset.FULLSCREEN

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionLabel(text = stringResource(R.string.section_reading_zone))

        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = isBrowserPreset,
                onClick = { onSelectPreset(ReadingZonePreset.BROWSER_ADAPTIVE) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            ) {
                Text(text = stringResource(R.string.preset_browser_mode))
            }
            SegmentedButton(
                selected = isFullscreenPreset,
                onClick = { onSelectPreset(ReadingZonePreset.FULLSCREEN) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            ) {
                Text(text = stringResource(R.string.preset_fullscreen_reader))
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.reading_zone_top),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = stringResource(R.string.reading_zone_percent, effectiveTopCrop),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Slider(
                    value = effectiveTopCrop.toFloat(),
                    onValueChange = { v ->
                        val snapped = v.roundToInt().coerceIn(0, 25)
                        onChangeTopCrop(snapped)
                    },
                    valueRange = 0f..25f,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.reading_zone_bottom),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = stringResource(R.string.reading_zone_percent, effectiveBottomCrop),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Slider(
                    value = effectiveBottomCrop.toFloat(),
                    onValueChange = { v ->
                        val snapped = v.roundToInt().coerceIn(0, 20)
                        onChangeBottomCrop(snapped)
                    },
                    valueRange = 0f..20f,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            val topWeight = (0.06f + effectiveTopCrop / 100f).coerceIn(0.06f, 0.35f)
            val bottomWeight = (0.06f + effectiveBottomCrop / 100f).coerceIn(0.06f, 0.30f)
            val activeWeight = (1f - topWeight - bottomWeight).coerceAtLeast(0.35f)

            Column(
                modifier = Modifier
                    .width(44.dp)
                    .height(84.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(topWeight)
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.28f)),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(activeWeight)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(bottomWeight)
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.28f)),
                )
            }
        }

        Text(
            text = stringResource(R.string.reading_zone_caption),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AboutAndUpdatesSection(
    appVersionName: String,
    updateState: UpdateUiState,
    onCheckForUpdates: () -> Unit,
    onDownloadApk: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionLabel(text = stringResource(R.string.section_about_updates))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(R.string.app_version_label, appVersionName),
                    style = MaterialTheme.typography.bodyLarge,
                )
                val statusText = when (updateState) {
                    UpdateUiState.Idle -> null
                    UpdateUiState.Checking -> stringResource(R.string.update_checking)
                    UpdateUiState.UpToDate -> stringResource(R.string.update_up_to_date)
                    is UpdateUiState.Available ->
                        stringResource(R.string.update_available, updateState.latestVersion)
                    UpdateUiState.NoReleases -> stringResource(R.string.update_no_releases)
                    UpdateUiState.Offline -> stringResource(R.string.update_offline)
                    is UpdateUiState.Error ->
                        stringResource(R.string.update_failed, updateState.message)
                }
                if (statusText != null) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = when (updateState) {
                            is UpdateUiState.Available, UpdateUiState.UpToDate ->
                                MaterialTheme.colorScheme.primary
                            is UpdateUiState.Error -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }

            if (updateState is UpdateUiState.Available) {
                FilledTonalButton(onClick = { onDownloadApk(updateState.downloadUrl) }) {
                    Text(text = stringResource(R.string.action_download_apk))
                }
            } else {
                TextButton(
                    onClick = onCheckForUpdates,
                    enabled = updateState !is UpdateUiState.Checking,
                ) {
                    Text(text = stringResource(R.string.action_check_updates))
                }
            }
        }
    }
}

@Composable
private fun PrimaryActionSection(
    state: MainUiState,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.isServiceActive) {
            val statusText = when (state.sessionState) {
                CaptureSessionState.RUNNING -> stringResource(R.string.session_status_running)
                CaptureSessionState.PAUSED -> stringResource(R.string.session_status_paused)
                CaptureSessionState.STOPPED -> ""
            }
            if (statusText.isNotEmpty()) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        } else if (!state.overlayPermissionGranted) {
            Text(
                text = stringResource(R.string.hint_grant_overlay_first),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (state.usesAccessibilityCapture && !state.isAccessibilityConnected) {
            Text(
                text = stringResource(R.string.hint_enable_a11y_first),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        state.lastError?.let { error ->
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        Button(
            onClick = onToggle,
            enabled = state.isServiceActive || state.canStart,
            colors = if (state.isServiceActive) {
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                )
            } else {
                ButtonDefaults.buttonColors()
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
        ) {
            Text(
                text = stringResource(
                    if (state.isServiceActive) R.string.action_stop_translate else R.string.action_start_translate,
                ),
            )
        }
    }
}

@Composable
private fun ActiveAppsSection(
    restrictToSelectedApps: Boolean,
    selectedCount: Int,
    onToggleRestrict: (Boolean) -> Unit,
    onOpenPicker: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionLabel(text = stringResource(R.string.section_active_apps))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(R.string.active_apps_toggle_title),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = stringResource(R.string.active_apps_toggle_caption),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = restrictToSelectedApps,
                onCheckedChange = onToggleRestrict,
            )
        }

        FilledTonalButton(
            onClick = onOpenPicker,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(text = stringResource(R.string.action_choose_apps, selectedCount))
        }
    }
}

private data class LaunchableAppEntry(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
)

@Composable
private fun AppAllowlistPickerDialog(
    allowedPackages: Set<String>,
    onTogglePackage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var apps by remember { mutableStateOf<List<LaunchableAppEntry>?>(null) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val ownPkg = context.packageName
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launcherIntent, 0)
            }
            val seen = HashSet<String>()
            resolved.mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == ownPkg || !seen.add(pkg)) return@mapNotNull null
                val label = info.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
                val icon = runCatching { info.loadIcon(pm) }.getOrNull()
                LaunchableAppEntry(packageName = pkg, label = label, icon = icon)
            }
        }
    }

    val filteredApps = remember(apps, searchQuery, allowedPackages) {
        val list = apps ?: return@remember emptyList()
        val q = searchQuery.trim().lowercase()
        val matching = if (q.isEmpty()) {
            list
        } else {
            list.filter {
                it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
        matching.sortedWith(
            compareByDescending<LaunchableAppEntry> { it.packageName in allowedPackages }
                .thenBy { it.label.lowercase() },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.dialog_choose_apps_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(text = stringResource(R.string.dialog_choose_apps_search)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                when {
                    apps == null -> {
                        Text(
                            text = stringResource(R.string.dialog_choose_apps_loading),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    filteredApps.isEmpty() -> {
                        Text(
                            text = stringResource(R.string.dialog_choose_apps_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            items(filteredApps, key = { it.packageName }) { item ->
                                val checked = item.packageName in allowedPackages
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onTogglePackage(item.packageName) }
                                        .padding(horizontal = 4.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    if (item.icon != null) {
                                        AndroidView(
                                            factory = { ctx ->
                                                ImageView(ctx).apply {
                                                    scaleType = ImageView.ScaleType.FIT_CENTER
                                                }
                                            },
                                            update = { imageView -> imageView.setImageDrawable(item.icon) },
                                            modifier = Modifier.size(32.dp),
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = item.packageName,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { onTogglePackage(item.packageName) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.action_done))
            }
        },
    )
}

@Composable
private fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}
