package io.github.henrikuayezee.grab.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.henrikuayezee.grab.R
import io.github.henrikuayezee.grab.core.Platform
import io.github.henrikuayezee.grab.data.Accounts

/** Settings → Accounts: optional sign-in per platform, see data/Accounts. */
@Composable
fun AccountsSection() {
    val context = LocalContext.current
    // Bumped after a sign-in or disconnect so the rows re-read the cookie store.
    var version by remember { mutableIntStateOf(0) }
    val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { version++ }

    Text(stringResource(R.string.settings_accounts), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(4.dp))
    Text(stringResource(R.string.accounts_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(8.dp))
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (site in Accounts.sites) {
            val connected = remember(version) { Accounts.isConnected(site.platform) }
            val use = when (site.platform) {
                Platform.INSTAGRAM -> R.string.account_use_instagram
                else -> R.string.account_use_fallback
            }
            ListItem(
                headlineContent = { Text(site.platform.label) },
                supportingContent = {
                    Text(
                        if (connected) stringResource(R.string.account_connected) + " · " + stringResource(use)
                        else stringResource(R.string.account_not_connected),
                    )
                },
                trailingContent = {
                    if (connected) {
                        OutlinedButton(onClick = { Accounts.disconnect(site.platform); version++ }) {
                            Text(stringResource(R.string.account_disconnect))
                        }
                    } else {
                        FilledTonalButton(onClick = { login.launch(LoginActivity.intent(context, site.platform)) }) {
                            Text(stringResource(R.string.account_connect))
                        }
                    }
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    Text(stringResource(R.string.accounts_risk), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
