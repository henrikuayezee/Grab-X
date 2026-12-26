package io.github.henrikuayezee.grab

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.henrikuayezee.grab.core.Links
import io.github.henrikuayezee.grab.data.ThemeChoice
import io.github.henrikuayezee.grab.ui.GrabTheme
import io.github.henrikuayezee.grab.ui.GrabViewModel
import io.github.henrikuayezee.grab.ui.LoadingCard
import io.github.henrikuayezee.grab.ui.LogoMark
import io.github.henrikuayezee.grab.ui.PostCard
import io.github.henrikuayezee.grab.ui.ProblemCard
import kotlinx.coroutines.launch

/**
 * "Share → Grab" from another app. Instead of switching to Grab, a sheet opens over
 * the app the user was in: it looks the post up straight away and saves from there.
 * The save runs as background work, so closing the sheet doesn't stop it.
 */
class ShareActivity : ComponentActivity() {

    private val vm: GrabViewModel by viewModels()
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Asked while minimizing: the lookup is already handed over, so there's nothing left to show.
        val ui = vm.ui.value
        if (!ui.busy && ui.post == null && ui.problem == null) finish()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            val link = Links.sharedLink(intent?.getCharSequenceExtra(Intent.EXTRA_TEXT))
            if (link == null) {
                finish()
                return
            }
            vm.openShared(link)
        }

        setContent {
            val ui by vm.ui.collectAsStateWithLifecycle()
            val choice by vm.theme.collectAsStateWithLifecycle()
            val dynamic by vm.dynamicColor.collectAsStateWithLifecycle()
            val dark = when (choice) {
                ThemeChoice.DARK -> true
                ThemeChoice.LIGHT -> false
                ThemeChoice.SYSTEM -> isSystemInDarkTheme()
            }
            val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            val scope = rememberCoroutineScope()
            val close: () -> Unit = { scope.launch { sheet.hide() }.invokeOnCompletion { finish() } }

            GrabTheme(dark, dynamic) {
                ModalBottomSheet(onDismissRequest = { finish() }, sheetState = sheet) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp)
                            .navigationBarsPadding()
                            .padding(bottom = 16.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LogoMark(28.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                            IconButton(onClick = close) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
                        }
                        Spacer(Modifier.height(12.dp))
                        val post = ui.post
                        // A failed save keeps the post under the message, so it can be tried again.
                        ui.problem?.let {
                            ProblemCard(it, if (it.canRetry) vm::run else null)
                            Spacer(Modifier.height(12.dp))
                        }
                        when {
                            ui.busy -> LoadingCard(ui.lookingUp.orEmpty(), onSaveWhenFound = { minimize(close) })
                            post != null -> PostCard(
                                post = post,
                                saves = ui.saves,
                                onSave = { v -> askNotificationsOnce(); vm.toggleSave(post, v) },
                                onPlay = ::play,
                                posterMaxHeight = 280.dp,
                            )
                        }
                        if (ui.saves.values.any { it.running }) {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                stringResource(R.string.sheet_background),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = ::openApp) { Text(stringResource(R.string.sheet_open_app)) }
                            if (ui.saves.values.any { !it.running }) {
                                TextButton(onClick = close) { Text(stringResource(R.string.sheet_done)) }
                            }
                        }
                    }
                }
            }
        }
    }

    /** A sheet left open can be handed a second share (same task, intent re-delivered): show the new link. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Links.sharedLink(intent.getCharSequenceExtra(Intent.EXTRA_TEXT))?.let { vm.openShared(it) }
    }

    /** Carries the lookup on in the background and gets out of the way. */
    private fun minimize(close: () -> Unit) {
        if (!vm.saveWhenFound()) return
        Toast.makeText(this, R.string.will_save, Toast.LENGTH_LONG).show()
        // The result arrives as a notification, so this is the moment to ask; the answer closes the sheet.
        if (!askNotificationsOnce()) close()
    }

    private fun play(uri: Uri) {
        startActivity(Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_PLAY).setData(uri))
        finish()
    }

    private fun openApp() {
        val link = vm.ui.value.input
        startActivity(
            Intent(this, MainActivity::class.java)
                .setAction(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, link)
        )
        finish()
    }

    /** True if Android's question is now on screen. */
    private fun askNotificationsOnce(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return false
        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        return true
    }
}
