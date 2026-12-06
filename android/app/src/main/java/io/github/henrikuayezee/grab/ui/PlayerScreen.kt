package io.github.henrikuayezee.grab.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.material3.Button
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import io.github.henrikuayezee.grab.R
import io.github.henrikuayezee.grab.core.Platform
import io.github.henrikuayezee.grab.data.HistoryEntry

/** Full-screen playback of a saved video, with share / delete / open original post. */
@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    entry: HistoryEntry,
    onClose: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onOpenPost: () -> Unit,
) {
    val context = LocalContext.current
    var confirmDelete by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    // Some hardware decoders accept a stream and then fail on its first buffer (seen with the
    // API 37 emulator's c2.goldfish.h264.decoder), which left a silent black screen. So a failure
    // retries once with software decoders first, and a second failure says so and offers the
    // system's own player instead.
    var softwareFirst by remember(entry.mediaUri) { mutableStateOf(false) }
    var failed by remember(entry.mediaUri) { mutableStateOf(false) }
    // Where playback was, kept across rotation (which rebuilds the player) and process death.
    var position by rememberSaveable(entry.mediaUri) { mutableLongStateOf(0L) }
    var playing by rememberSaveable(entry.mediaUri) { mutableStateOf(true) }
    val player = remember(entry.mediaUri, softwareFirst) {
        val renderers = DefaultRenderersFactory(context).setEnableDecoderFallback(true).apply {
            if (softwareFirst) setMediaCodecSelector { mime, secure, tunneling ->
                MediaCodecUtil.getDecoderInfos(mime, secure, tunneling).sortedBy { !it.softwareOnly }
            }
        }
        ExoPlayer.Builder(context, renderers).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.parse(entry.mediaUri)))
            repeatMode = Player.REPEAT_MODE_ONE // these are mostly short clips
            playWhenReady = playing
            if (position > 0) seekTo(position)
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    if (!softwareFirst) softwareFirst = true else failed = true
                }
            })
            prepare()
        }
    }
    // Pause when the app leaves the screen (Home, another app, screen off) and carry on where it
    // was on return; without this the sound kept playing in the background.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(player, lifecycle) {
        var resumeOnStart = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    resumeOnStart = player.playWhenReady
                    player.pause()
                    position = player.currentPosition
                    playing = resumeOnStart
                }
                Lifecycle.Event.ON_START -> if (resumeOnStart) player.play()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            position = player.currentPosition
            playing = player.playWhenReady
            player.release()
        }
    }
    BackHandler(onBack = onClose)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v -> controlsVisible = v == android.view.View.VISIBLE })
                }
            },
            update = { it.player = player },
            modifier = Modifier.fillMaxSize(),
        )
        if (failed) {
            Column(
                Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.player_failed), color = Color.White, style = MaterialTheme.typography.bodyLarge)
                Button(
                    onClick = {
                        val view = Intent(Intent.ACTION_VIEW)
                            .setDataAndType(Uri.parse(entry.mediaUri), "video/mp4")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        runCatching { context.startActivity(Intent.createChooser(view, null)) }
                    },
                    modifier = Modifier.padding(top = 16.dp),
                ) { Text(stringResource(R.string.player_open_elsewhere)) }
            }
        }
        if (controlsVisible || failed) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val white = IconButtonDefaults.iconButtonColors(contentColor = Color.White)
                    IconButton(onClick = onClose, colors = white) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
                    Column(Modifier.weight(1f)) {
                        Text(entry.name, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val sub = listOfNotNull(Platform.fromKey(entry.platform)?.label, entry.handle.takeIf { it.isNotEmpty() }?.let { "@$it" })
                        Text(sub.joinToString(" · "), color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = onOpenPost, colors = white) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, stringResource(R.string.action_open_post)) }
                    IconButton(onClick = onShare, colors = white) { Icon(Icons.Rounded.Share, stringResource(R.string.action_share)) }
                    IconButton(onClick = { confirmDelete = true }, colors = white) { Icon(Icons.Rounded.Delete, stringResource(R.string.action_delete)) }
                }
            }
        }
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = R.string.delete_title,
            body = R.string.delete_body,
            confirm = R.string.delete_confirm,
            onDismiss = { confirmDelete = false },
            onConfirm = { confirmDelete = false; player.pause(); onDelete() },
        )
    }
}
