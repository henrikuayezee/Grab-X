package io.github.henrikuayezee.grab.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.henrikuayezee.grab.core.Net
import io.github.henrikuayezee.grab.core.Release
import io.github.henrikuayezee.grab.core.Updates
import io.github.henrikuayezee.grab.update.Updater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Where an in-app update stands. */
enum class UpdatePhase { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, READY, FAILED }

data class UpdateUi(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val release: Release? = null,
    /** 0..1 while downloading, or null while the size isn't known. */
    val fraction: Float? = null,
    /** True once the user has hidden the banner for this version. */
    val dismissed: Boolean = false,
    /** True when the last check was asked for in Settings, so "up to date" and failures are shown. */
    val manual: Boolean = false,
)

/** The Activity hands the downloaded APK to Android's installer. */
data class InstallRequest(val apk: File)

/**
 * Checks GitHub for a newer Grab X, downloads its APK and asks Android to install it.
 * MainActivity checks once per fresh start; Settings can check again by hand.
 */
class UpdateViewModel(app: Application) : AndroidViewModel(app) {

    private val _ui = MutableStateFlow(UpdateUi())
    val ui: StateFlow<UpdateUi> = _ui

    private val _install = Channel<InstallRequest>(Channel.BUFFERED)
    val install = _install.receiveAsFlow()

    private var job: Job? = null
    private var apk: File? = null

    private val current: String
        get() = runCatching { Updater.installed(getApplication<Application>()).versionName }.getOrNull().orEmpty()

    fun check(manual: Boolean) {
        val phase = _ui.value.phase
        if (phase == UpdatePhase.CHECKING || phase == UpdatePhase.DOWNLOADING) return
        // A newer version already found (or downloaded) stays on offer; only Settings re-checks.
        if (!manual && (phase == UpdatePhase.AVAILABLE || phase == UpdatePhase.READY)) return
        _ui.update { it.copy(phase = UpdatePhase.CHECKING, manual = manual) }
        job = viewModelScope.launch {
            val release = try {
                withContext(Dispatchers.IO) { Updates.parse(Net.text(Updates.LATEST)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(phase = if (manual) UpdatePhase.FAILED else UpdatePhase.IDLE, release = null) }
                return@launch
            }
            _ui.update {
                if (release != null && Updates.isNewer(release.version, current)) {
                    it.copy(
                        phase = UpdatePhase.AVAILABLE,
                        release = release,
                        // A hand check always shows the banner again.
                        dismissed = if (manual) false else it.dismissed && it.release?.version == release.version,
                    )
                } else {
                    it.copy(phase = UpdatePhase.UP_TO_DATE, release = null)
                }
            }
        }
    }

    fun download() {
        val release = _ui.value.release ?: return
        if (_ui.value.phase == UpdatePhase.DOWNLOADING) return
        _ui.update { it.copy(phase = UpdatePhase.DOWNLOADING, fraction = null, manual = true) }
        job = viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    Updater.download(getApplication<Application>(), release) { f -> _ui.update { it.copy(fraction = f) } }
                }
                apk = file
                _ui.update { it.copy(phase = UpdatePhase.READY, fraction = 1f) }
                _install.send(InstallRequest(file))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(phase = UpdatePhase.FAILED) }
            }
        }
    }

    /** Opens the installer again for an APK that's already downloaded. */
    fun install() {
        val file = apk?.takeIf { it.isFile }
        if (file == null) {
            download()
            return
        }
        viewModelScope.launch { _install.send(InstallRequest(file)) }
    }

    fun dismiss() = _ui.update { it.copy(dismissed = true) }
}
