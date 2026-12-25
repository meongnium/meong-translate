package com.comiclivetranslate.app.service

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.comiclivetranslate.app.ComicTranslateApp
import com.comiclivetranslate.app.R
import com.comiclivetranslate.app.domain.model.ScanDebugEntry
import com.comiclivetranslate.app.ui.theme.ComicLiveTranslateTheme
import kotlinx.coroutines.delay

/**
 * Lightweight translucent dialog Activity showing the last scan's Raw OCR -> Translated pairs,
 * active engine / fallback reason, and a Copy button. Does NOT mark the main app as foreground
 * so inspecting never clears the user's active comic translation overlays.
 */
class ScanInspectorActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val stateHolder = (application as ComicTranslateApp).container.serviceStateHolder

        setContent {
            ComicLiveTranslateTheme {
                val runtime by stateHolder.state.collectAsStateWithLifecycle()
                ScanInspectorDialogContent(
                    badge = runtime.lastEngineBadge,
                    entries = runtime.lastScanEntries,
                    onCopyAll = { copyToClipboard(runtime.lastEngineBadge, runtime.lastScanEntries) },
                    onDismiss = { finish() },
                )
            }
        }
    }

    private fun copyToClipboard(badge: String, entries: List<ScanDebugEntry>) {
        val text = buildString {
            if (badge.isNotBlank()) appendLine("Engine: $badge")
            entries.forEachIndexed { idx, entry ->
                appendLine("${idx + 1}. Raw OCR: ${entry.rawOcr}")
                if (entry.sanitizedText.isNotBlank() && entry.sanitizedText != entry.rawOcr) {
                    appendLine("   Sanitized: ${entry.sanitizedText}")
                }
                appendLine("   Translated: ${entry.translated}")
            }
        }.trim()
        if (text.isNotEmpty()) {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Comic Live Translate Debug", text))
        }
    }
}

@Composable
private fun ScanInspectorDialogContent(
    badge: String,
    entries: List<ScanDebugEntry>,
    onCopyAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500L)
            copied = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .safeDrawingPadding()
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 280.dp, max = 380.dp)
                .heightIn(max = 520.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF111827))
                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(16.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.debug_inspector_title),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (badge.isNotBlank()) {
                        val isFallback = badge.startsWith("Fallback", ignoreCase = true)
                        Text(
                            text = badge,
                            color = if (isFallback) Color(0xFFFCD34D) else Color(0xFF93C5FD),
                            fontSize = 12.sp,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            onCopyAll()
                            copied = true
                        },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(R.string.cd_copy_debug),
                            tint = if (copied) Color(0xFF4ADE80) else Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cd_close_debug),
                            tint = Color(0xFFFCA5A5),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (entries.isEmpty()) {
                    Text(
                        text = stringResource(R.string.debug_inspector_empty),
                        color = Color(0xFF94A3B8),
                        fontSize = 13.sp,
                    )
                } else {
                    entries.forEachIndexed { idx, entry ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF1E293B))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "${idx + 1}. Raw OCR: ${entry.rawOcr}",
                                color = Color(0xFF94A3B8),
                                fontSize = 12.sp,
                            )
                            if (entry.sanitizedText.isNotBlank() && entry.sanitizedText != entry.rawOcr) {
                                Text(
                                    text = "Sanitized: ${entry.sanitizedText}",
                                    color = Color(0xFF93C5FD),
                                    fontSize = 12.sp,
                                )
                            }
                            Text(
                                text = "Translated: ${entry.translated}",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }
    }
}
