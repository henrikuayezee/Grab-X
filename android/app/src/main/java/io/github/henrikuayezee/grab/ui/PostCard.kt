package io.github.henrikuayezee.grab.ui

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Gif
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.henrikuayezee.grab.R
import io.github.henrikuayezee.grab.core.Post
import io.github.henrikuayezee.grab.core.Problem
import io.github.henrikuayezee.grab.core.Variant
import io.github.henrikuayezee.grab.core.formatDuration
import kotlinx.coroutines.delay

/**
 * A looked-up post: poster, who posted it, the caption, one big Save for the best
 * quality, and the rest tucked under "Other qualities".
 */
@Composable
fun PostCard(
    post: Post,
    saves: Map<String, SaveState>,
    onSave: (Variant) -> Unit,
    onPlay: (Uri) -> Unit,
    modifier: Modifier = Modifier,
    posterMaxHeight: Dp = 440.dp,
) {
    ElevatedCard(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        PosterArea(post, posterMaxHeight)
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 20.dp)) {
            Author(post)
            if (post.caption.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Caption(post.caption)
            }
            Spacer(Modifier.height(20.dp))
            val best = post.variants.first()
            SaveArea(
                state = saves[best.src],
                idleLabel = when {
                    best.isGif -> stringResource(R.string.save_gif)
                    best.height > 0 -> stringResource(R.string.save_best, "${best.height}p")
                    else -> stringResource(R.string.save_video)
                },
                onSave = { onSave(best) },
                onPlay = onPlay,
            )
            if (best.isGif) {
                Spacer(Modifier.height(10.dp))
                Text(
                    stringResource(R.string.gif_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (post.variants.size > 1) OtherQualities(post.variants.drop(1), post.best.size > 1, saves, onSave, onPlay)
        }
    }
}

@Composable
private fun PosterArea(post: Post, maxHeight: Dp) {
    val image = if (post.poster.isNotEmpty()) rememberRemoteImage(post.poster) else null
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val ratio = image?.let { (it.width.toFloat() / it.height).coerceIn(0.6f, 1.9f) } ?: (16f / 9f)
        val height = minOf(maxWidth / ratio, maxHeight)
        Box(Modifier.fillMaxWidth().height(height).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            if (image != null) {
                Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else if (post.poster.isNotEmpty()) {
                Shimmer(Modifier.fillMaxSize())
            }
            if (post.durationMs > 0) {
                Badge(formatDuration(post.durationMs), Modifier.align(Alignment.BottomEnd).padding(12.dp))
            }
        }
    }
}

@Composable
fun Badge(text: String, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(6.dp), color = Color.Black.copy(alpha = 0.66f)) {
        Text(text, Modifier.padding(horizontal = 7.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium, color = Color.White)
    }
}

@Composable
private fun Author(post: Post) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val avatar = if (post.avatar.isNotEmpty()) rememberRemoteImage(post.avatar, 128) else null
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            if (avatar != null) {
                Image(avatar, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(
                    post.name.firstOrNull()?.uppercase() ?: post.platform.short,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(post.name.ifEmpty { post.platform.label }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (post.handle.isNotEmpty()) {
                Text("@" + post.handle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Caption(text: String) {
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    Text(
        text,
        Modifier.animateContentSize().clickable { expanded = !expanded },
        style = MaterialTheme.typography.bodyMedium,
        maxLines = if (expanded) Int.MAX_VALUE else 3,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The main Save button, which becomes progress while saving and Play once saved. */
@Composable
fun SaveArea(state: SaveState?, idleLabel: String, onSave: () -> Unit, onPlay: (Uri) -> Unit) {
    when {
        state == null -> Button(
            onClick = onSave,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = MaterialTheme.shapes.medium,
        ) {
            Icon(Icons.Rounded.Download, null)
            Spacer(Modifier.width(10.dp))
            Text(idleLabel, style = MaterialTheme.typography.titleMedium)
        }
        state.running -> Surface(
            Modifier.fillMaxWidth().heightIn(min = 56.dp),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Row(Modifier.padding(start = 18.dp, end = 6.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(state.text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    Spacer(Modifier.height(8.dp))
                    val f = state.fraction
                    if (f != null) {
                        LinearProgressIndicator(progress = { f }, Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                TextButton(onClick = onSave) { Text(stringResource(R.string.cancel)) }
            }
        }
        else -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(
                Modifier.weight(1f).height(56.dp),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Text(state.text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            state.savedUri?.let { uri ->
                Button(onClick = { onPlay(uri) }, Modifier.height(56.dp), shape = MaterialTheme.shapes.medium) {
                    Icon(Icons.Rounded.PlayArrow, null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.play))
                }
            }
        }
    }
}

@Composable
private fun OtherQualities(rest: List<Variant>, numbered: Boolean, saves: Map<String, SaveState>, onSave: (Variant) -> Unit, onPlay: (Uri) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Spacer(Modifier.height(8.dp))
    TextButton(onClick = { open = !open }, Modifier.fillMaxWidth()) {
        Text(if (open) stringResource(R.string.hide_qualities) else stringResource(if (numbered) R.string.other_videos else R.string.other_qualities, rest.size))
        Spacer(Modifier.width(4.dp))
        Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
    }
    AnimatedVisibility(open, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        Column {
            rest.forEachIndexed { i, v ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                QualityRow(v, numbered, saves[v.src], { onSave(v) }, onPlay)
            }
        }
    }
}

@Composable
private fun QualityRow(v: Variant, numbered: Boolean, state: SaveState?, onSave: () -> Unit, onPlay: (Uri) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (v.isGif) Icons.Rounded.Gif else Icons.Rounded.Download,
            null,
            Modifier.padding(end = 14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f)) {
            Text(qualityTitle(v, numbered), style = MaterialTheme.typography.bodyLarge)
            Text(
                state?.text ?: qualityDetail(v),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state?.running == true) {
                Spacer(Modifier.height(6.dp))
                val f = state.fraction
                if (f != null) LinearProgressIndicator(progress = { f }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        Spacer(Modifier.width(8.dp))
        when {
            state == null -> FilledTonalButton(onClick = onSave) { Text(stringResource(R.string.save)) }
            state.running -> IconButton(onClick = onSave) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel)) }
            state.savedUri != null -> IconButton(onClick = { onPlay(state.savedUri) }) { Icon(Icons.Rounded.PlayArrow, stringResource(R.string.play)) }
        }
    }
}

@Composable
private fun qualityTitle(v: Variant, numbered: Boolean): String {
    val quality = when {
        v.isGif -> stringResource(R.string.gif_loop)
        v.height > 0 -> "${v.height}p"
        else -> "MP4"
    }
    return if (numbered) stringResource(R.string.clip_quality, v.clip + 1, quality) else quality
}

@Composable
private fun qualityDetail(v: Variant): String {
    val rate = if (v.bitrate > 0) stringResource(R.string.kbps, Math.round(v.bitrate / 1000.0).toInt()) else stringResource(R.string.unknown_rate)
    return if (v.width > 0) stringResource(R.string.quality_line, "${v.width}×${v.height}", rate) else rate
}

/**
 * Placeholder card while a lookup runs. The wait can be long, so it offers a way out of it:
 * [onSaveWhenFound] minimizes the lookup into a background save.
 */
@Composable
fun LoadingCard(postId: String, onSaveWhenFound: () -> Unit, modifier: Modifier = Modifier) {
    ElevatedCard(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Shimmer(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp)
                Spacer(Modifier.width(12.dp))
                Text(
                    stringResource(R.string.looking_up, postId),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Most lookups now go through FxTwitter, which can take ~16s for a post it hasn't
            // fetched recently, so after a few seconds say so instead of looking stuck.
            var slow by remember(postId) { mutableStateOf(false) }
            LaunchedEffect(postId) {
                delay(4_000)
                slow = true
            }
            if (slow) {
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.looking_up_slow),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(20.dp))
            // Where the Save button will be, and the same size, so the card doesn't jump.
            FilledTonalButton(
                onClick = onSaveWhenFound,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = MaterialTheme.shapes.medium,
            ) {
                Icon(Icons.Rounded.Download, null)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.save_when_found), style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.save_when_found_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun ProblemCard(problem: Problem, onRetry: (() -> Unit)?, modifier: Modifier = Modifier) {
    Card(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Rounded.ErrorOutline, null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(problem.text, style = MaterialTheme.typography.bodyMedium)
                if (onRetry != null) {
                    TextButton(
                        onClick = onRetry,
                        contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
                    ) {
                        Text(stringResource(R.string.retry))
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun Shimmer(modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "shimmer")
    val a by t.animateFloat(0.45f, 0.9f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    Box(modifier.alpha(a).background(MaterialTheme.colorScheme.surfaceContainerHighest))
}
