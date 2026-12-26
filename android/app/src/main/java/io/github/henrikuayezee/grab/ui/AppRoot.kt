package io.github.henrikuayezee.grab.ui

import androidx.compose.foundation.Image
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.henrikuayezee.grab.R
import io.github.henrikuayezee.grab.data.HistoryEntry
import io.github.henrikuayezee.grab.data.ThemeChoice

/** Everything the app shell needs from the Activity. */
class RootActions(
    val grab: GrabActions,
    val library: LibraryActions,
    val onTab: (Tab) -> Unit,
    val onClearLibrary: () -> Unit,
    val onTheme: (ThemeChoice) -> Unit,
    val onDynamicColor: (Boolean) -> Unit,
    val onLibraryAsList: (Boolean) -> Unit,
    val onMessageShown: () -> Unit,
    val onClosePlayer: () -> Unit,
    val update: UpdateActions,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(
    ui: UiState,
    history: List<HistoryEntry>,
    theme: ThemeChoice,
    dynamicColor: Boolean,
    libraryAsList: Boolean,
    update: UpdateUi,
    actions: RootActions,
) {
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var overflow by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(ui.message) {
        ui.message?.let {
            // Cleared only afterwards: clearing changes this effect's key, which cancels it, and
            // the message used to vanish as soon as it appeared.
            snackbar.showSnackbar(it)
            actions.onMessageShown()
        }
    }

    // Back from Library goes to the Grab tab, the app's home; Back on the Grab tab leaves the app
    // as usual. The player registers its own handler later, so while it's open Back closes it first.
    BackHandler(enabled = ui.tab == Tab.LIBRARY && ui.playing == null) { actions.onTab(Tab.GRAB) }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        if (ui.tab == Tab.GRAB) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                LogoMark()
                                Spacer(Modifier.width(12.dp))
                                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
                            }
                        } else {
                            Text(stringResource(R.string.tab_library), style = MaterialTheme.typography.headlineSmall)
                        }
                    },
                    actions = {
                        if (ui.tab == Tab.LIBRARY && history.isNotEmpty()) {
                            // Shows the layout you'd switch to.
                            IconButton(onClick = { actions.onLibraryAsList(!libraryAsList) }) {
                                if (libraryAsList) Icon(Icons.Rounded.GridView, stringResource(R.string.library_show_grid))
                                else Icon(Icons.AutoMirrored.Rounded.ViewList, stringResource(R.string.library_show_list))
                            }
                            Box {
                                IconButton(onClick = { overflow = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
                                DropdownMenu(overflow, onDismissRequest = { overflow = false }) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.library_clear)) },
                                        leadingIcon = { Icon(Icons.Rounded.DeleteSweep, null) },
                                        onClick = { overflow = false; confirmClear = true },
                                    )
                                }
                            }
                        }
                        IconButton(onClick = { settingsOpen = true }) { Icon(Icons.Rounded.Settings, stringResource(R.string.settings)) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                )
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = ui.tab == Tab.GRAB,
                        onClick = { actions.onTab(Tab.GRAB) },
                        icon = { Icon(if (ui.tab == Tab.GRAB) Icons.Rounded.Download else Icons.Outlined.Download, null) },
                        label = { Text(stringResource(R.string.tab_grab)) },
                    )
                    NavigationBarItem(
                        selected = ui.tab == Tab.LIBRARY,
                        onClick = { actions.onTab(Tab.LIBRARY) },
                        icon = { Icon(if (ui.tab == Tab.LIBRARY) Icons.Rounded.VideoLibrary else Icons.Outlined.VideoLibrary, null) },
                        label = { Text(stringResource(R.string.tab_library)) },
                    )
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
            containerColor = MaterialTheme.colorScheme.surface,
        ) { padding ->
            AnimatedContent(
                ui.tab,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                label = "tab",
            ) { tab ->
                when (tab) {
                    Tab.GRAB -> GrabTab(ui, actions.grab, padding, update, actions.update)
                    Tab.LIBRARY -> LibraryTab(history, actions.library, padding, libraryAsList)
                }
            }
        }

        AnimatedVisibility(
            ui.playing != null,
            enter = fadeIn() + scaleIn(initialScale = 0.96f),
            exit = fadeOut() + scaleOut(targetScale = 0.96f),
        ) {
            // Keep the last entry while the exit animation runs.
            val entry = remember(ui.playing) { ui.playing } ?: return@AnimatedVisibility
            PlayerScreen(
                entry = entry,
                onClose = actions.onClosePlayer,
                onShare = { actions.library.onShare(entry) },
                onDelete = { actions.library.onDelete(entry) },
                onOpenPost = { actions.library.onOpenPost(entry) },
            )
        }
    }

    if (settingsOpen) {
        SettingsSheet(theme, dynamicColor, actions.onTheme, actions.onDynamicColor, update, actions.update) { settingsOpen = false }
    }
    if (confirmClear) {
        ConfirmDialog(
            title = R.string.clear_title,
            body = R.string.clear_body,
            confirm = R.string.clear_confirm,
            onDismiss = { confirmClear = false },
            onConfirm = { confirmClear = false; actions.onClearLibrary() },
        )
    }
}

/** The app icon, small, for the top bar. Always in its own colours, not the theme's. */
@Composable
fun LogoMark(size: androidx.compose.ui.unit.Dp = 32.dp) {
    Image(
        painterResource(R.drawable.ic_logo),
        contentDescription = null,
        modifier = Modifier.size(size).clip(MaterialTheme.shapes.small),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(
    theme: ThemeChoice,
    dynamicColor: Boolean,
    onTheme: (ThemeChoice) -> Unit,
    onDynamicColor: (Boolean) -> Unit,
    update: UpdateUi,
    updateActions: UpdateActions,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
            Text(stringResource(R.string.settings), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(24.dp))
            Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(12.dp))
            val choices = listOf(
                ThemeChoice.SYSTEM to R.string.theme_system,
                ThemeChoice.LIGHT to R.string.theme_light,
                ThemeChoice.DARK to R.string.theme_dark,
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                choices.forEachIndexed { i, (choice, label) ->
                    SegmentedButton(
                        selected = theme == choice,
                        onClick = { onTheme(choice) },
                        shape = SegmentedButtonDefaults.itemShape(i, choices.size),
                    ) { Text(stringResource(label)) }
                }
            }
            if (Build.VERSION.SDK_INT >= 31) {
                Spacer(Modifier.height(8.dp))
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_dynamic)) },
                    supportingContent = { Text(stringResource(R.string.settings_dynamic_desc)) },
                    trailingContent = { Switch(checked = dynamicColor, onCheckedChange = onDynamicColor) },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                )
            }
            Spacer(Modifier.height(24.dp))
            Text(stringResource(R.string.settings_about), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(12.dp))
            val version = remember {
                runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.settings_version, version), style = MaterialTheme.typography.bodyMedium)
                UpdateSettingsRow(update, updateActions)
                Text(stringResource(R.string.settings_where), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.how_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.how_rights), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
