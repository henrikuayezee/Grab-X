package io.github.henrikuayezee.grab.ui

import android.app.Application
import android.content.IntentSender
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import io.github.henrikuayezee.grab.R
import io.github.henrikuayezee.grab.core.Extract
import io.github.henrikuayezee.grab.core.GoneException
import io.github.henrikuayezee.grab.core.HttpException
import io.github.henrikuayezee.grab.core.Links
import io.github.henrikuayezee.grab.core.Post
import io.github.henrikuayezee.grab.core.PostState
import io.github.henrikuayezee.grab.core.TombstoneException
import io.github.henrikuayezee.grab.core.Variant
import io.github.henrikuayezee.grab.core.formatBytes
import io.github.henrikuayezee.grab.data.GrabDatabase
import io.github.henrikuayezee.grab.data.HistoryEntry
import io.github.henrikuayezee.grab.data.Settings
import io.github.henrikuayezee.grab.data.ThemeChoice
import io.github.henrikuayezee.grab.save.Gallery
import io.github.henrikuayezee.grab.save.SaveWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

enum class Tab { GRAB, LIBRARY }

/** A problem to show, in plain words: what happened and what to do. */
data class Problem(val text: String, val canRetry: Boolean = false)

/** A save in progress (or just finished) for one quality. */
data class SaveState(
    val workId: UUID,
    val text: String,
    /** 0..1, or null while the size isn't known. */
    val fraction: Float?,
    val running: Boolean,
    /** Set once the video is in the gallery. */
    val savedUri: Uri? = null,
)

data class UiState(
    val tab: Tab = Tab.GRAB,
    val input: String = "",
    val busy: Boolean = false,
    /** The post id being looked up, for the loading card. */
    val lookingUp: String? = null,
    val problem: Problem? = null,
    val post: Post? = null,
    /** Keyed by [Variant.src]. */
    val saves: Map<String, SaveState> = emptyMap(),
    /** A post link found on the clipboard, offered rather than pasted. */
    val clipSuggestion: String? = null,
    /** The saved video open in the in-app player. */
    val playing: HistoryEntry? = null,
    /** A short confirmation ("Removed from library"). */
    val message: String? = null,
)

/** Things only the Activity can do. */
sealed interface Effect {
    data class Share(val uri: Uri) : Effect
    data class OpenLink(val url: String) : Effect
    data class ConfirmDelete(val sender: IntentSender, val key: String) : Effect
}

/**
 * Screen state for MainActivity and ShareActivity (one instance each).
 *
 * A ViewModel survives rotation but not Android killing the process in the background, which
 * it does routinely. So the parts of [UiState] a user would miss (tab, link, the result on
 * screen, a lookup in flight, the video in the player) are mirrored into [saved], which Android
 * keeps across process death, and restored in init. Saves run as WorkManager work and outlive
 * the process anyway; [reattachSaves] picks their progress back up.
 */
class GrabViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {

    private companion object {
        const val K_TAB = "tab"
        const val K_INPUT = "input"
        const val K_POST = "post"
        const val K_LOOKING_UP = "lookingUp"
        const val K_PLAYING = "playing"
        /** WorkManager tag prefix carrying a save's media URL, so a restarted process can match work to a quality. */
        const val SRC_TAG = "src:"
    }

    private val db = GrabDatabase.get(app)
    private val settings = Settings(app)
    private val work = WorkManager.getInstance(app)

    private val _ui = MutableStateFlow(
        UiState(
            tab = saved.get<String>(K_TAB)?.let { name -> Tab.entries.firstOrNull { it.name == name } } ?: Tab.GRAB,
            input = saved.get<String>(K_INPUT).orEmpty(),
            post = PostState.decode(saved.get<String>(K_POST)),
        )
    )
    val ui: StateFlow<UiState> = _ui

    val history: StateFlow<List<HistoryEntry>> =
        db.history().all().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val theme: StateFlow<ThemeChoice> =
        settings.theme.stateIn(viewModelScope, SharingStarted.Eagerly, ThemeChoice.SYSTEM)

    val dynamicColor: StateFlow<Boolean> =
        settings.dynamicColor.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    private val _effects = Channel<Effect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    private var lookupJob: Job? = null
    /** Clipboard links already offered (or typed), so the same one isn't offered twice. */
    private val offered = mutableSetOf<String>()

    private fun str(id: Int, vararg args: Any) = getApplication<Application>().getString(id, *args)

    init {
        val restoringLookup = saved.get<Boolean>(K_LOOKING_UP) == true && _ui.value.post == null
        val restoringPlayer = saved.get<String>(K_PLAYING)
        viewModelScope.launch {
            // Mirror what's worth restoring. Only changed values are written, and the post is
            // re-encoded only when it changes.
            var lastPost: Post? = _ui.value.post
            _ui.collect { s ->
                saved[K_TAB] = s.tab.name
                saved[K_INPUT] = s.input
                saved[K_LOOKING_UP] = s.busy
                saved[K_PLAYING] = s.playing?.key
                if (s.post !== lastPost) {
                    lastPost = s.post
                    saved[K_POST] = s.post?.let(PostState::encode)
                }
            }
        }
        // The process died mid-lookup: run it again rather than show an empty screen.
        if (restoringLookup && _ui.value.input.isNotBlank()) run()
        if (restoringPlayer != null) viewModelScope.launch {
            val entry = kotlinx.coroutines.withTimeoutOrNull(3_000) {
                history.first { list -> list.any { it.key == restoringPlayer } }.first { it.key == restoringPlayer }
            }
            if (entry != null && stillThere(entry)) _ui.update { it.copy(playing = entry) }
        }
        reattachSaves()
    }

    /**
     * Shows progress again for saves still running (after process death, or started from the
     * share sheet), and "Saved" for ones of the post on screen that already finished.
     */
    private fun reattachSaves() = viewModelScope.launch {
        val infos = work.getWorkInfosByTagFlow(SaveWorker.TAG).first()
        val onScreen = _ui.value.post?.variants?.map { it.src }.orEmpty().toSet()
        for (info in infos) {
            val src = info.tags.firstOrNull { it.startsWith(SRC_TAG) }?.removePrefix(SRC_TAG) ?: continue
            if (src in _ui.value.saves) continue
            when {
                !info.state.isFinished -> {
                    setSave(src, SaveState(info.id, str(R.string.row_starting), null, true))
                    watch(src, info.id)
                }
                info.state == WorkInfo.State.SUCCEEDED && src in onScreen -> finish(src, info.id, info)
                else -> {}
            }
        }
    }

    // --------------------------------------------------------------- general

    fun selectTab(tab: Tab) = _ui.update { it.copy(tab = tab) }

    fun setTheme(choice: ThemeChoice) {
        viewModelScope.launch { settings.setTheme(choice) }
    }

    val libraryAsList: StateFlow<Boolean> =
        settings.libraryAsList.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setLibraryAsList(on: Boolean) {
        viewModelScope.launch { settings.setLibraryAsList(on) }
    }

    fun setDynamicColor(on: Boolean) {
        viewModelScope.launch { settings.setDynamicColor(on) }
    }

    fun messageShown() = _ui.update { it.copy(message = null) }

    // ------------------------------------------------------------------ input

    fun setInput(text: String) {
        // Links never contain line breaks; the keyboard's action key means "Find".
        _ui.update { it.copy(input = text.replace("\n", "").replace("\r", "")) }
    }

    fun clearInput() = _ui.update { it.copy(input = "", problem = null, post = null) }

    fun paste(text: String?) {
        if (text.isNullOrBlank()) {
            _ui.update { it.copy(problem = Problem(str(R.string.err_clipboard_empty))) }
            return
        }
        val link = Links.sharedLink(text) ?: text.trim()
        offered += link
        _ui.update { it.copy(clipSuggestion = null) }
        setInput(link)
        // Always run: for something Grab doesn't recognise, run() says what it expected,
        // where skipping it left an empty share sheet with no message.
        run()
    }

    /** Called when the app comes to the front with something on the clipboard. */
    fun clipboardSeen(text: String?) {
        val link = Links.sharedLink(text) ?: return
        val s = _ui.value
        if (link in offered || link == s.input.trim() || !Links.isActionable(link)) return
        offered += link
        _ui.update { it.copy(clipSuggestion = link) }
    }

    fun useSuggestion() {
        val link = _ui.value.clipSuggestion ?: return
        _ui.update { it.copy(clipSuggestion = null, tab = Tab.GRAB) }
        setInput(link)
        run()
    }

    fun dismissSuggestion() = _ui.update { it.copy(clipSuggestion = null) }

    /** A link shared in from another app. */
    fun openShared(link: String) {
        offered += link
        _ui.update { it.copy(tab = Tab.GRAB, playing = null) }
        setInput(link)
        // Always run: for something Grab doesn't recognise, run() says what it expected,
        // where skipping it left an empty share sheet with no message.
        run()
    }

    // ----------------------------------------------------------------- lookup

    fun run() {
        val raw = _ui.value.input.trim()
        offered += raw
        val hit = Links.identify(raw)
        val platform = hit.platform
        if (platform == null) {
            fail(str(R.string.err_not_a_link))
            return
        }
        val id = hit.id
        if (id == null) {
            fail(str(R.string.err_not_a_post))
            return
        }

        lookupJob?.cancel()
        _ui.update { it.copy(post = null, problem = null, busy = true, lookingUp = id, clipSuggestion = null) }
        lookupJob = viewModelScope.launch {
            try {
                val post = withContext(Dispatchers.IO) { Extract.lookup(raw, id) }
                if (post == null || post.variants.isEmpty()) {
                    fail(str(R.string.err_no_video_twitter))
                } else {
                    _ui.update { it.copy(post = post) }
                }
            } catch (e: TombstoneException) {
                fail(str(R.string.err_tombstone))
            } catch (e: GoneException) {
                fail(str(R.string.err_gone))
            } catch (e: HttpException) {
                fail(str(R.string.err_lookup, e.message.orEmpty()), retry = true)
            } catch (e: IOException) {
                fail(str(R.string.err_offline, platform.label), retry = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(str(R.string.err_lookup, e.message ?: e.javaClass.simpleName), retry = true)
            } finally {
                _ui.update { it.copy(busy = false, lookingUp = null) }
            }
        }
    }

    private fun fail(text: String, retry: Boolean = false) = _ui.update { it.copy(post = null, problem = Problem(text, retry)) }

    // ------------------------------------------------------------------- save

    /** Save, or cancel a save already in progress for this quality. */
    fun toggleSave(post: Post, v: Variant) {
        _ui.value.saves[v.src]?.let { s ->
            if (s.running) {
                work.cancelWorkById(s.workId)
                return
            }
        }
        val handle = post.handle.ifEmpty { post.platform.key }
        val filename = "$handle-${post.id}" + (if (v.height > 0) "-${v.height}p" else "") + ".mp4"
        val request = OneTimeWorkRequestBuilder<SaveWorker>()
            .setInputData(
                workDataOf(
                    SaveWorker.SRC to v.src,
                    SaveWorker.IS_GIF to v.isGif,
                    SaveWorker.FILENAME to filename,
                    SaveWorker.KEY to "${post.platform.key}:${post.id}",
                    SaveWorker.LINK to post.link,
                    SaveWorker.PLATFORM to post.platform.key,
                    SaveWorker.NAME to post.name.ifEmpty { post.platform.label },
                    SaveWorker.HANDLE to post.handle,
                    SaveWorker.POSTER to post.poster,
                )
            )
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(SaveWorker.TAG)
            .addTag(SRC_TAG + v.src)
            .build()
        work.enqueue(request)
        setSave(v.src, SaveState(request.id, str(R.string.row_starting), null, true))
        watch(v.src, request.id)
    }

    /** Mirrors the work's progress into the save state until it finishes. */
    private fun watch(src: String, id: UUID) = viewModelScope.launch {
        work.getWorkInfoByIdFlow(id).filterNotNull().first { info ->
            if (info.state.isFinished) finish(src, id, info) else progress(src, id, info)
            info.state.isFinished
        }
    }

    private fun progress(src: String, id: UUID, info: WorkInfo) {
        val p = info.progress
        val s = when (p.getString(SaveWorker.PHASE)) {
            SaveWorker.PHASE_DOWNLOAD -> {
                val done = p.getLong(SaveWorker.DONE, 0)
                val total = p.getLong(SaveWorker.TOTAL, 0)
                if (total > 0) {
                    val f = done.toFloat() / total
                    SaveState(id, str(R.string.row_percent, (f * 100).toInt(), formatBytes(total)), f, true)
                } else {
                    SaveState(id, str(R.string.row_so_far, formatBytes(done).ifEmpty { "0 MB" }), null, true)
                }
            }
            SaveWorker.PHASE_CONVERT -> {
                val f = p.getFloat(SaveWorker.CONVERT, 0f)
                SaveState(id, str(R.string.row_converting, (f * 100).toInt()), f, true)
            }
            SaveWorker.PHASE_SAVE -> SaveState(id, str(R.string.row_saving), null, true)
            else -> SaveState(id, str(R.string.row_starting), null, true)
        }
        setSave(src, s)
    }

    private fun finish(src: String, id: UUID, info: WorkInfo) {
        when (info.state) {
            WorkInfo.State.SUCCEEDED -> {
                val size = info.outputData.getLong(SaveWorker.SIZE, 0)
                val uri = info.outputData.getString(SaveWorker.URI)?.let(Uri::parse)
                setSave(src, SaveState(id, str(R.string.row_saved, formatBytes(size)), 1f, false, uri))
            }
            WorkInfo.State.FAILED -> {
                _ui.update { it.copy(saves = it.saves - src) }
                val why = info.outputData.getString(SaveWorker.ERROR) ?: "unknown error"
                _ui.update { it.copy(problem = Problem(str(R.string.err_save, why))) }
            }
            else -> _ui.update { it.copy(saves = it.saves - src) } // cancelled
        }
    }

    private fun setSave(src: String, s: SaveState) = _ui.update { it.copy(saves = it.saves + (src to s)) }

    // ---------------------------------------------------------------- library

    /** Plays the saved video in Grab, or looks the post up again if the file is gone (or predates 2.0). */
    fun open(entry: HistoryEntry) {
        viewModelScope.launch {
            if (stillThere(entry)) {
                _ui.update { it.copy(playing = entry) }
            } else {
                lookUpAgain(entry)
            }
        }
    }

    /** From a "Saved" notification or the result card: play the file with this uri. */
    fun play(uri: Uri) {
        viewModelScope.launch {
            // History may not have loaded yet when this comes from a notification.
            val entry = kotlinx.coroutines.withTimeoutOrNull(3_000) {
                history.first { list -> list.any { it.mediaUri == uri.toString() } }.first { it.mediaUri == uri.toString() }
            } ?: return@launch
            _ui.update { it.copy(playing = entry, tab = Tab.LIBRARY) }
        }
    }

    fun closePlayer() = _ui.update { it.copy(playing = null) }

    fun lookUpAgain(entry: HistoryEntry) {
        _ui.update { it.copy(tab = Tab.GRAB, playing = null) }
        setInput(entry.url)
        run()
    }

    fun share(entry: HistoryEntry) {
        viewModelScope.launch {
            if (stillThere(entry)) _effects.send(Effect.Share(Uri.parse(entry.mediaUri))) else lookUpAgain(entry)
        }
    }

    fun openPost(entry: HistoryEntry) {
        viewModelScope.launch { _effects.send(Effect.OpenLink(entry.url)) }
    }

    /** Removes the entry; the video stays in the gallery. */
    fun remove(entry: HistoryEntry) {
        viewModelScope.launch {
            db.history().remove(entry.key)
            _ui.update { it.copy(message = str(R.string.msg_removed)) }
        }
    }

    /** Deletes the video file and its entry. Android may ask the user to confirm first. */
    fun deleteVideo(entry: HistoryEntry) {
        val uri = entry.mediaUri?.let(Uri::parse) ?: return remove(entry)
        viewModelScope.launch {
            val confirm = try {
                withContext(Dispatchers.IO) { Gallery.delete(getApplication(), uri) }
            } catch (e: Exception) {
                _ui.update { it.copy(message = str(R.string.msg_delete_failed)) }
                return@launch
            }
            if (confirm != null) {
                _effects.send(Effect.ConfirmDelete(confirm, entry.key))
            } else {
                deleted(entry.key)
            }
        }
    }

    /** The video is gone (deleted here, or confirmed in Android's dialog). */
    fun deleted(key: String) {
        viewModelScope.launch {
            db.history().remove(key)
            _ui.update { s -> s.copy(playing = s.playing?.takeIf { it.key != key }, message = str(R.string.msg_deleted)) }
        }
    }

    fun clearHistory() {
        viewModelScope.launch { db.history().clear() }
    }

    private suspend fun stillThere(entry: HistoryEntry): Boolean {
        val uri = entry.mediaUri?.let(Uri::parse) ?: return false
        return withContext(Dispatchers.IO) { Gallery.exists(getApplication(), uri) }
    }
}
