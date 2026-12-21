package io.github.henrikuayezee.grab.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.henrikuayezee.grab.R

class UpdateActions(
    val onCheck: () -> Unit,
    val onDownload: () -> Unit,
    val onInstall: () -> Unit,
    val onDismiss: () -> Unit,
)

/** Whether the Grab tab should show the update card. */
fun UpdateUi.showsBanner(): Boolean = release != null && when (phase) {
    UpdatePhase.AVAILABLE -> !dismissed
    UpdatePhase.DOWNLOADING, UpdatePhase.READY, UpdatePhase.FAILED -> true
    else -> false
}

/** The card at the top of the Grab tab when a newer Grab X is on GitHub. */
@Composable
fun UpdateBanner(update: UpdateUi, actions: UpdateActions) {
    val version = update.release?.version.orEmpty()
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 14.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.SystemUpdate, null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                val title = when (update.phase) {
                    UpdatePhase.DOWNLOADING -> stringResource(R.string.update_downloading, version)
                    UpdatePhase.READY -> stringResource(R.string.update_ready, version)
                    UpdatePhase.FAILED -> stringResource(R.string.update_failed)
                    else -> stringResource(R.string.update_available, version)
                }
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (update.phase == UpdatePhase.AVAILABLE || update.phase == UpdatePhase.READY) {
                    Text(stringResource(R.string.update_keeps_library), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (update.phase == UpdatePhase.DOWNLOADING) {
            Spacer(Modifier.height(12.dp))
            val f = update.fraction
            if (f != null) LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            else LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            Spacer(Modifier.height(16.dp))
        } else {
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.End) {
                if (update.phase == UpdatePhase.AVAILABLE) {
                    TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.clip_dismiss)) }
                    Spacer(Modifier.width(4.dp))
                }
                when (update.phase) {
                    UpdatePhase.READY -> FilledTonalButton(onClick = actions.onInstall) { Text(stringResource(R.string.update_install)) }
                    UpdatePhase.FAILED -> FilledTonalButton(onClick = actions.onDownload) { Text(stringResource(R.string.retry)) }
                    else -> FilledTonalButton(onClick = actions.onDownload) { Text(stringResource(R.string.update_now)) }
                }
            }
        }
    }
}

/** The "Updates" row in Settings. */
@Composable
fun UpdateSettingsRow(update: UpdateUi, actions: UpdateActions) {
    val version = update.release?.version.orEmpty()
    val status = when (update.phase) {
        UpdatePhase.IDLE -> stringResource(R.string.update_check_desc)
        UpdatePhase.CHECKING -> stringResource(R.string.update_checking)
        UpdatePhase.UP_TO_DATE -> stringResource(R.string.update_latest)
        UpdatePhase.AVAILABLE -> stringResource(R.string.update_available, version)
        UpdatePhase.DOWNLOADING -> stringResource(R.string.update_downloading, version)
        UpdatePhase.READY -> stringResource(R.string.update_ready, version)
        UpdatePhase.FAILED -> stringResource(if (update.release == null) R.string.update_check_failed else R.string.update_failed)
    }
    ListItem(
        headlineContent = { Text(stringResource(R.string.update_title)) },
        supportingContent = { Text(status) },
        trailingContent = {
            when (update.phase) {
                UpdatePhase.AVAILABLE -> FilledTonalButton(onClick = actions.onDownload) { Text(stringResource(R.string.update_now)) }
                UpdatePhase.READY -> FilledTonalButton(onClick = actions.onInstall) { Text(stringResource(R.string.update_install)) }
                UpdatePhase.FAILED ->
                    TextButton(onClick = if (update.release == null) actions.onCheck else actions.onDownload) { Text(stringResource(R.string.retry)) }
                else -> TextButton(
                    onClick = actions.onCheck,
                    enabled = update.phase != UpdatePhase.CHECKING && update.phase != UpdatePhase.DOWNLOADING,
                ) { Text(stringResource(R.string.update_check)) }
            }
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    )
}
