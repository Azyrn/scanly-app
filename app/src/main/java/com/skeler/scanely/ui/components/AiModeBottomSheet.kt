package com.skeler.scanely.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.skeler.scanely.R
import com.skeler.scanely.core.ai.AiFeature
import com.skeler.scanely.core.ai.AiMode
import com.skeler.scanely.core.ai.feature

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiModeBottomSheet(
    sheetState: SheetState,
    onDismiss: () -> Unit,
    onModeSelected: (AiMode) -> Unit,
    /** Features switched off server-side are left out; see `FeatureSwitches`. */
    offeredFeatures: Set<AiFeature> = AiFeature.entries.toSet(),
    /** Extraction is paid-only and its presets come from the server; hidden until both are true. */
    showExtractData: Boolean = false,
    /** The sheet's own window gaining or losing focus: it loses it once a picker covers it. */
    onWindowFocusChanged: (Boolean) -> Unit = {}
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        val windowInfo = LocalWindowInfo.current
        val focusChanged by rememberUpdatedState(onWindowFocusChanged)
        LaunchedEffect(windowInfo) {
            snapshotFlow { windowInfo.isWindowFocused }.collect { focusChanged(it) }
        }
        Column(
            modifier = Modifier.padding(bottom = 32.dp)
        ) {
            Text(
                text = stringResource(R.string.cmp_ai_scan_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp)
            )

            if (AiMode.EXTRACT_TEXT.feature in offeredFeatures) {
                AiModeItem(
                    iconRes = R.drawable.ic_action_extract_text,
                    title = stringResource(R.string.cmp_ai_mode_extract_text_title),
                    subtitle = stringResource(R.string.cmp_ai_mode_extract_text_subtitle),
                    onClick = { onModeSelected(AiMode.EXTRACT_TEXT) }
                )
            }

            if (AiMode.EXTRACT_PDF_TEXT.feature in offeredFeatures) {
                AiModeItem(
                    iconRes = R.drawable.ic_action_extract_pdf,
                    title = stringResource(R.string.cmp_ai_mode_extract_document_title),
                    subtitle = stringResource(R.string.cmp_ai_mode_extract_document_subtitle),
                    onClick = { onModeSelected(AiMode.EXTRACT_PDF_TEXT) }
                )
            }

            if (showExtractData && AiMode.EXTRACT_DATA.feature in offeredFeatures) {
                AiModeItem(
                    icon = Icons.Rounded.DataObject,
                    title = stringResource(R.string.cmp_ai_mode_extract_data_title),
                    subtitle = stringResource(R.string.cmp_ai_mode_extract_data_subtitle),
                    onClick = { onModeSelected(AiMode.EXTRACT_DATA) }
                )
            }

            if (AiMode.TRANSCRIBE_AUDIO.feature in offeredFeatures) {
                AiModeItem(
                    iconRes = R.drawable.ic_action_waveform,
                    title = stringResource(R.string.cmp_ai_mode_audio_title),
                    subtitle = stringResource(R.string.cmp_ai_mode_audio_subtitle),
                    onClick = { onModeSelected(AiMode.TRANSCRIBE_AUDIO) }
                )
            }

            // One entry for every AI-written document: describing one is the Custom tile, so
            // a separate Create Document card would only duplicate it.
            if (AiMode.DESIGN_DOCUMENT.feature in offeredFeatures) {
                AiModeItem(
                    icon = Icons.Rounded.AutoAwesome,
                    title = stringResource(R.string.ai_build_documents_title),
                    subtitle = stringResource(R.string.ai_build_documents_subtitle),
                    onClick = { onModeSelected(AiMode.DESIGN_DOCUMENT) }
                )
            }
        }
    }
}

@Composable
private fun AiModeItem(
    @DrawableRes iconRes: Int,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) = AiModeItem(title, subtitle, onClick) {
    Icon(
        painter = painterResource(iconRes),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(28.dp)
    )
}

@Composable
private fun AiModeItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) = AiModeItem(title, subtitle, onClick) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(28.dp)
    )
}

@Composable
private fun AiModeItem(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    leading: @Composable () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        ListItem(
            supportingContent = {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            leadingContent = leading
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium
            )
        }
    }
}
