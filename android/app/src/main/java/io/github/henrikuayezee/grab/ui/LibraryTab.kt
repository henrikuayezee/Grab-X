package io.github.henrikuayezee.grab.ui

import android.content.Context
import android.net.Uri
import android.text.format.DateFormat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistRemove
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.henrikuayezee.grab.R
import io.github.henrikuayezee.grab.core.Platform
import io.github.henrikuayezee.grab.core.formatDuration
import io.github.henrikuayezee.grab.data.HistoryEntry
import io.github.henrikuayezee.grab.save.Gallery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Date
import java.util.Locale

class LibraryActions(
    val onOpen: (HistoryEntry) -> Unit,
    val onShare: (HistoryEntry) -> Unit,
    val onLookUp: (HistoryEntry) -> Unit,
    val onOpenPost: (HistoryEntry) -> Unit,
    val onRemove: (HistoryEntry) -> Unit,
    val onDelete: (HistoryEntry) -> Unit,
)

@Composable
fun LibraryTab(items: List<HistoryEntry>, actions: LibraryActions, contentPadding: PaddingValues, asList: Boolean) {
    if (items.isEmpty()) {
        EmptyLibrary(contentPadding)
        return
    }
    val padding = PaddingValues(
        start = 16.dp, end = 16.dp,
        top = contentPadding.calculateTopPadding() + 4.dp,
        bottom = contentPadding.calculateBottomPadding() + 24.dp,
    )
    val count: @Composable () -> Unit = {
        Text(
            pluralStringResource(R.plurals.library_count, items.size, items.size),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
        )
    }
    // Both layouts are lazy: only what's on screen is drawn, and each entry asks the gallery
    // about its file only when it scrolls into view, so a long library stays smooth.
    if (asList) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item { count() }
            items(items, key = { it.key }) { e -> ListRow(e, actions, Modifier.animateItem()) }
        }
    } else {
        LazyVerticalGrid(
            // Three across on a typical phone, more on wider screens.
            columns = GridCells.Adaptive(minSize = 104.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = padding,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) { count() }
            items(items, key = { it.key }) { e -> Tile(e, actions, Modifier.animateItem()) }
        }
    }
}

/** What a tile knows once it has asked the gallery about its file. */
private data class TileInfo(val image: ImageBitmap?, val durationMs: Long, val onPhone: Boolean)

@Composable
private fun rememberTileInfo(e: HistoryEntry): TileInfo {
    val context = LocalContext.current
    val fallback = rememberBytesImage(e.thumb)
    val info by produceState(TileInfo(fallback, 0, e.mediaUri != null), e.mediaUri, fallback) {
        val uri = e.mediaUri?.let(Uri::parse)
        value = if (uri == null) {
            TileInfo(fallback, 0, false)
        } else withContext(Dispatchers.IO) {
            if (!Gallery.exists(context, uri)) TileInfo(fallback, 0, false)
            else TileInfo(Gallery.thumbnail(context, uri, 480)?.asImageBitmap() ?: fallback, Gallery.durationMs(context, uri), true)
        }
    }
    return info
}

@Composable
private fun subtitle(e: HistoryEntry, info: TileInfo): String {
    val context = LocalContext.current
    val platform = Platform.fromKey(e.platform)
    return if (info.onPhone) listOfNotNull(whenSaved(context, e.savedAt), platform?.label).joinToString(" · ")
    else stringResource(R.string.library_not_on_phone)
}

/** The ⋮ button with its menu, plus the delete confirmation it can open. */
@Composable
private fun EntryMenu(e: HistoryEntry, info: TileInfo, actions: LibraryActions) {
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }, Modifier.size(28.dp)) {
            Icon(Icons.Rounded.MoreVert, stringResource(R.string.more), Modifier.size(18.dp))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (info.onPhone) {
                MenuItem(R.string.action_share, Icons.Rounded.Share) { menu = false; actions.onShare(e) }
            }
            MenuItem(R.string.action_look_up, Icons.Rounded.Refresh) { menu = false; actions.onLookUp(e) }
            MenuItem(R.string.action_open_post, Icons.AutoMirrored.Rounded.OpenInNew) { menu = false; actions.onOpenPost(e) }
            MenuItem(R.string.action_remove, Icons.Rounded.PlaylistRemove) { menu = false; actions.onRemove(e) }
            if (info.onPhone) {
                MenuItem(R.string.action_delete, Icons.Rounded.Delete) { menu = false; confirmDelete = true }
            }
        }
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = R.string.delete_title,
            body = R.string.delete_body,
            confirm = R.string.delete_confirm,
            onDismiss = { confirmDelete = false },
            onConfirm = { confirmDelete = false; actions.onDelete(e) },
        )
    }
}

/** Thumbnail, or the platform's initials when there isn't one. */
@Composable
private fun Thumb(e: HistoryEntry, info: TileInfo, modifier: Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        val img = info.image
        if (img != null) {
            Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Text(
                Platform.fromKey(e.platform)?.short ?: "?",
                Modifier.align(Alignment.Center),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Tile(e: HistoryEntry, actions: LibraryActions, modifier: Modifier) {
    val info = rememberTileInfo(e)
    val platform = Platform.fromKey(e.platform)

    Column(modifier) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .clip(MaterialTheme.shapes.medium)
                .clickable { actions.onOpen(e) },
        ) {
            Thumb(e, info, Modifier.fillMaxSize())
            if (info.onPhone) {
                Surface(Modifier.align(Alignment.Center).size(34.dp), shape = CircleShape, color = Color.Black.copy(alpha = 0.45f)) {
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.padding(6.dp), tint = Color.White)
                }
                if (info.durationMs > 0) Badge(formatDuration(info.durationMs), Modifier.align(Alignment.BottomEnd).padding(6.dp))
            } else {
                Surface(
                    Modifier.align(Alignment.BottomStart).padding(8.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                ) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.CloudOff, null, Modifier.size(14.dp))
                    }
                }
            }
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(start = 2.dp)) {
                Text(
                    e.name.ifEmpty { platform?.label ?: "" },
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle(e, info),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            EntryMenu(e, info, actions)
        }
    }
}

/** One row of the list view: small thumbnail, name, when/where, length. */
@Composable
private fun ListRow(e: HistoryEntry, actions: LibraryActions, modifier: Modifier) {
    val info = rememberTileInfo(e)
    val platform = Platform.fromKey(e.platform)
    Row(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable { actions.onOpen(e) }
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 56.dp, height = 72.dp).clip(MaterialTheme.shapes.small)) {
            Thumb(e, info, Modifier.fillMaxSize())
            if (!info.onPhone) {
                Icon(Icons.Rounded.CloudOff, null, Modifier.align(Alignment.Center).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                e.name.ifEmpty { platform?.label ?: "" },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle(e, info),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (info.onPhone && info.durationMs > 0) {
                Text(
                    formatDuration(info.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        EntryMenu(e, info, actions)
    }
}

@Composable
private fun MenuItem(label: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = onClick, leadingIcon = { Icon(icon, null) })
}

@Composable
private fun EmptyLibrary(contentPadding: PaddingValues) {
    Column(
        Modifier.fillMaxSize().padding(contentPadding).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(Modifier.size(96.dp), shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
            Icon(
                Icons.Rounded.VideoLibrary,
                null,
                Modifier.padding(26.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(stringResource(R.string.library_empty_title), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.library_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
fun ConfirmDialog(title: Int, body: Int, confirm: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(body)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** "Today", "Yesterday", "3 Nov", or "3 Nov 2025". */
private fun whenSaved(context: Context, at: Long): String? {
    if (at <= 0) return null
    val then = Calendar.getInstance().apply { timeInMillis = at }
    val now = Calendar.getInstance()
    fun sameDay(a: Calendar, b: Calendar) =
        a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    if (sameDay(then, now)) return context.getString(R.string.today)
    if (sameDay(then, (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) })) return context.getString(R.string.yesterday)
    val skeleton = if (then.get(Calendar.YEAR) == now.get(Calendar.YEAR)) "dMMM" else "dMMMyyyy"
    return DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton), Date(at)).toString()
}
