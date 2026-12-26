package io.github.henrikuayezee.grab

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.henrikuayezee.grab.core.Links
import io.github.henrikuayezee.grab.data.GrabDatabase
import io.github.henrikuayezee.grab.data.LegacyImport
import io.github.henrikuayezee.grab.data.Settings
import io.github.henrikuayezee.grab.data.ThemeChoice
import io.github.henrikuayezee.grab.ui.AppRoot
import io.github.henrikuayezee.grab.ui.Effect
import io.github.henrikuayezee.grab.ui.GrabActions
import io.github.henrikuayezee.grab.ui.GrabTheme
import io.github.henrikuayezee.grab.ui.GrabViewModel
import io.github.henrikuayezee.grab.ui.LibraryActions
import io.github.henrikuayezee.grab.ui.RootActions
import io.github.henrikuayezee.grab.ui.UpdateActions
import io.github.henrikuayezee.grab.ui.UpdateViewModel
import io.github.henrikuayezee.grab.update.Updater
import java.io.File
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    companion object {
        /** Opens a saved video in the in-app player; the video's MediaStore uri is the intent data. */
        const val ACTION_PLAY = "io.github.henrikuayezee.grab.PLAY"
        private const val K_PENDING_DELETE = "pendingDelete"
    }

    private val vm: GrabViewModel by viewModels()
    private val updates: UpdateViewModel by viewModels()
    /** A downloaded update waiting for "Install unknown apps" to be allowed in Settings. */
    private var pendingInstall: File? = null
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private var pendingDeleteKey: String? = null
    private lateinit var confirmDelete: ActivityResultLauncher<IntentSenderRequest>
    /** Timestamp of the last clipboard item looked at, so each copy is checked (and toasted by Android) once. */
    private var lastClipStamp = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android may kill Grab while its "delete this video?" dialog is up; keep which entry it was for.
        pendingDeleteKey = savedInstanceState?.getString(K_PENDING_DELETE)
        confirmDelete = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            val key = pendingDeleteKey
            pendingDeleteKey = null
            if (result.resultCode == RESULT_OK && key != null) vm.deleted(key)
        }
        lifecycleScope.launch { LegacyImport.runOnce(this@MainActivity, Settings(applicationContext), GrabDatabase.get(this@MainActivity)) }

        setContent {
            val ui by vm.ui.collectAsStateWithLifecycle()
            val history by vm.history.collectAsStateWithLifecycle()
            val choice by vm.theme.collectAsStateWithLifecycle()
            val dynamic by vm.dynamicColor.collectAsStateWithLifecycle()
            val asList by vm.libraryAsList.collectAsStateWithLifecycle()
            val update by updates.ui.collectAsStateWithLifecycle()
            val dark = when (choice) {
                ThemeChoice.DARK -> true
                ThemeChoice.LIGHT -> false
                ThemeChoice.SYSTEM -> isSystemInDarkTheme()
            }
            // The player is always black, so it gets light bar icons whatever the theme.
            val darkBars = dark || ui.playing != null
            LaunchedEffect(darkBars) {
                val bars = if (darkBars) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(bars, bars)
            }
            LaunchedEffect(Unit) { vm.effects.collect(::handle) }
            LaunchedEffect(Unit) { updates.install.collect { install(it.apk) } }

            GrabTheme(dark, dynamic) {
                AppRoot(
                    ui = ui,
                    history = history,
                    theme = choice,
                    dynamicColor = dynamic,
                    libraryAsList = asList,
                    update = update,
                    actions = RootActions(
                        grab = GrabActions(
                            onInput = vm::setInput,
                            onClear = vm::clearInput,
                            onFind = vm::run,
                            onPaste = vm::paste,
                            onUseSuggestion = vm::useSuggestion,
                            onDismissSuggestion = vm::dismissSuggestion,
                            onSaveWhenFound = {
                                askNotificationsOnce()
                                if (vm.saveWhenFound()) vm.say(getString(R.string.will_save))
                            },
                            onSave = { post, v -> askNotificationsOnce(); vm.toggleSave(post, v) },
                            onPlay = vm::play,
                        ),
                        library = LibraryActions(
                            onOpen = vm::open,
                            onShare = vm::share,
                            onLookUp = vm::lookUpAgain,
                            onOpenPost = vm::openPost,
                            onRemove = vm::remove,
                            onDelete = vm::deleteVideo,
                        ),
                        onTab = vm::selectTab,
                        onClearLibrary = vm::clearHistory,
                        onTheme = vm::setTheme,
                        onDynamicColor = vm::setDynamicColor,
                        onLibraryAsList = vm::setLibraryAsList,
                        onMessageShown = vm::messageShown,
                        onClosePlayer = vm::closePlayer,
                        update = UpdateActions(
                            onCheck = { updates.check(manual = true) },
                            onDownload = updates::download,
                            onInstall = updates::install,
                            onDismiss = updates::dismiss,
                        ),
                    ),
                )
            }
        }

        // Only a fresh start acts on the launching intent. A restored activity already showed it,
        // and a relaunch from Recents re-delivers whatever intent first started the task (an old
        // share or notification), which shouldn't run a lookup or open the player again.
        val fromRecents = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromRecents) handleIntent(intent)
        // Look for a newer Grab X once per launch, quietly. A failure here shows nothing.
        if (savedInstanceState == null) updates.check(manual = false)
    }

    override fun onResume() {
        super.onResume()
        // Back from "Install unknown apps": finish the update if it's now allowed.
        val apk = pendingInstall ?: return
        if (Updater.canInstall(this)) {
            pendingInstall = null
            install(apk)
        }
    }

    /** Hands a downloaded update to Android's installer, asking for "Install unknown apps" first if needed. */
    private fun install(apk: File) {
        if (!apk.isFile) return
        if (!Updater.canInstall(this)) {
            pendingInstall = apk
            Toast.makeText(this, R.string.update_allow, Toast.LENGTH_LONG).show()
            launch(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        launch(Updater.installIntent(this, apk))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingDeleteKey?.let { outState.putString(K_PENDING_DELETE, it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** Android only lets an app read the clipboard while it has focus, so this is the moment to look. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) checkClipboard()
    }

    private fun checkClipboard() {
        val cm = getSystemService(ClipboardManager::class.java) ?: return
        // Look at the description first: reading the clip itself makes Android show a
        // "pasted from your clipboard" notice, so only read text that's new since last time.
        val desc = cm.primaryClipDescription ?: return
        if (!desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) && !desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_URILIST)) return
        val stamp = desc.timestamp
        if (stamp != 0L && stamp == lastClipStamp) return
        lastClipStamp = stamp
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        vm.clipboardSeen(text)
    }

    private fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            ACTION_PLAY -> intent.data?.let(vm::play)
            Intent.ACTION_SEND -> Links.sharedLink(intent.getCharSequenceExtra(Intent.EXTRA_TEXT))?.let(vm::openShared)
        }
    }

    private fun handle(effect: Effect) {
        when (effect) {
            is Effect.Share -> launch(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, effect.uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    null,
                )
            )
            is Effect.OpenLink -> launch(Intent(Intent.ACTION_VIEW, Uri.parse(effect.url)))
            is Effect.ConfirmDelete -> {
                pendingDeleteKey = effect.key
                confirmDelete.launch(IntentSenderRequest.Builder(effect.sender).build())
            }
        }
    }

    private fun launch(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.err_no_app, Toast.LENGTH_SHORT).show()
        }
    }

    /** Progress and "Saved" notifications. Saving works the same if they say no. */
    private fun askNotificationsOnce() {
        if (Build.VERSION.SDK_INT < 33) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
