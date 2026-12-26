package io.github.henrikuayezee.grab.ui

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.henrikuayezee.grab.R
import io.github.henrikuayezee.grab.core.Post
import io.github.henrikuayezee.grab.core.Variant
import kotlinx.coroutines.launch

class GrabActions(
    val onInput: (String) -> Unit,
    val onClear: () -> Unit,
    val onFind: () -> Unit,
    val onPaste: (String?) -> Unit,
    val onUseSuggestion: () -> Unit,
    val onDismissSuggestion: () -> Unit,
    val onSaveWhenFound: () -> Unit,
    val onSave: (Post, Variant) -> Unit,
    val onPlay: (Uri) -> Unit,
)

@Composable
fun GrabTab(
    ui: UiState,
    actions: GrabActions,
    contentPadding: PaddingValues,
    update: UpdateUi = UpdateUi(),
    updateActions: UpdateActions? = null,
) {
    val list = rememberLazyListState()
    LaunchedEffect(ui.busy) { if (ui.busy) list.animateScrollToItem(0) }

    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = list,
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = contentPadding.calculateTopPadding() + 8.dp,
                bottom = contentPadding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (updateActions != null) {
                item("update") {
                    AnimatedVisibility(update.showsBanner(), enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                        UpdateBanner(update, updateActions)
                    }
                }
            }
            item("input") { LinkField(ui, actions) }
            item("clip") {
                AnimatedVisibility(ui.clipSuggestion != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    ClipSuggestion(ui.clipSuggestion.orEmpty(), actions.onUseSuggestion, actions.onDismissSuggestion)
                }
            }
            when {
                ui.busy -> item("loading") { LoadingCard(ui.lookingUp.orEmpty(), actions.onSaveWhenFound) }
                ui.problem != null -> item("problem") {
                    ProblemCard(ui.problem, if (ui.problem.canRetry) actions.onFind else null)
                }
                else -> {}
            }
            val post = ui.post
            if (post != null && !ui.busy) {
                item("post-${post.platform.key}:${post.id}") {
                    PostCard(post, ui.saves, { v -> actions.onSave(post, v) }, actions.onPlay)
                }
            } else if (!ui.busy && ui.problem == null) {
                item("how") { HowItWorks() }
            }
        }
    }
}

@Composable
private fun LinkField(ui: UiState, actions: GrabActions) {
    val focus = LocalFocusManager.current
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val find = {
        focus.clearFocus()
        actions.onFind()
    }

    Column {
        OutlinedTextField(
            value = ui.input,
            onValueChange = actions.onInput,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.input_label)) },
            placeholder = { Text(stringResource(R.string.input_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Rounded.Link, null) },
            trailingIcon = {
                if (ui.input.isNotEmpty()) {
                    IconButton(onClick = actions.onClear) { Icon(Icons.Rounded.Close, stringResource(R.string.clear)) }
                }
            },
            maxLines = 3,
            shape = MaterialTheme.shapes.medium,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(onGo = { find() }),
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                onClick = {
                    scope.launch {
                        val text = runCatching {
                            clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                        }.getOrNull()
                        focus.clearFocus()
                        actions.onPaste(text)
                    }
                },
                modifier = Modifier.height(52.dp),
                shape = MaterialTheme.shapes.medium,
            ) {
                Icon(Icons.Rounded.ContentPaste, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.paste))
            }
            Button(
                onClick = find,
                enabled = !ui.busy && ui.input.isNotBlank(),
                modifier = Modifier.weight(1f).height(52.dp),
                shape = MaterialTheme.shapes.medium,
            ) {
                Icon(Icons.Rounded.Search, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.find))
            }
        }
    }
}

@Composable
private fun ClipSuggestion(link: String, onUse: () -> Unit, onDismiss: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 14.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.ContentPaste, null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.clip_title), style = MaterialTheme.typography.titleSmall)
                Text(link, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.clip_dismiss)) }
            Spacer(Modifier.width(4.dp))
            FilledTonalButton(onClick = onUse) { Text(stringResource(R.string.clip_use)) }
        }
    }
}

@Composable
private fun HowItWorks() {
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(20.dp)) {
            Text(stringResource(R.string.how_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(16.dp))
            listOf(R.string.how_1, R.string.how_2, R.string.how_3).forEachIndexed { i, res ->
                Row(Modifier.padding(bottom = 14.dp), verticalAlignment = Alignment.Top) {
                    Box(
                        Modifier.size(28.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary)
                    }
                    Spacer(Modifier.width(14.dp))
                    Text(stringResource(res), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                }
            }
            Text(
                stringResource(R.string.how_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.how_rights),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
