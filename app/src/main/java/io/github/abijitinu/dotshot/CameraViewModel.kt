// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.dotshot

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.camera.core.ImageProxy
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.abijitinu.dotshot.engine.Dither
import io.github.abijitinu.dotshot.engine.GRID_SIZES
import io.github.abijitinu.dotshot.engine.LIGHT_STEPS
import io.github.abijitinu.dotshot.engine.Palettes
import io.github.abijitinu.dotshot.engine.PixelBuffer
import io.github.abijitinu.dotshot.engine.PixelEngine
import io.github.abijitinu.dotshot.engine.PixelSettings
import io.github.abijitinu.dotshot.engine.Shape
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UiState(
    val settings: PixelSettings,
    val frontCamera: Boolean = false,
    /** True while looking at a taken or opened photo instead of the live camera. */
    val still: Boolean = false,
    /** Save at true pixel size instead of enlarged. */
    val actualSize: Boolean = false,
    val busy: Boolean = false,
)

sealed interface UiEvent {
    data class Message(@param:StringRes val text: Int) : UiEvent
    data class Share(val uri: Uri) : UiEvent
}

class CameraViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val store = PictureStore(app)
    private val engine = PixelEngine()
    private val reader = FrameReader()

    private val _state = MutableStateFlow(
        UiState(
            settings = loadSettings(),
            frontCamera = prefs.getBoolean(KEY_FRONT, false),
            actualSize = prefs.getBoolean(KEY_ACTUAL, false),
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _picture = MutableStateFlow<PixelBuffer?>(null)
    /** The pixel art on screen right now. */
    val picture: StateFlow<PixelBuffer?> = _picture.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    /** The full photo behind a still, kept so every setting can change after the shot. */
    private var photo: PixelBuffer? = null
    private var photoMirrored = false
    private var renderJob: Job? = null

    @Volatile private var captureRequested = false

    /** Called on the camera thread for every frame. */
    fun onFrame(image: ImageProxy) = image.use {
        val now = _state.value
        if (now.still) return@use
        val frame = reader.read(image)
        val art = engine.render(frame, now.settings, mirror = now.frontCamera)
        if (!captureRequested) {
            if (!_state.value.still) _picture.value = art
            return@use
        }
        captureRequested = false
        val copy = frame.copy()
        viewModelScope.launch { showStill(copy, now.frontCamera) }
    }

    fun capture() {
        if (!_state.value.still) captureRequested = true
    }

    fun openPhoto(uri: Uri) {
        viewModelScope.launch {
            val opened = attempt(R.string.open_failed) { decodePhoto(getApplication<Application>().contentResolver, uri) }
            if (opened != null) showStill(opened, mirrored = false)
        }
    }

    fun backToCamera() {
        renderJob?.cancel()
        captureRequested = false
        photo = null
        _picture.value = null
        _state.update { it.copy(still = false) }
    }

    fun updateSettings(change: (PixelSettings) -> PixelSettings) {
        _state.update { it.copy(settings = change(it.settings)) }
        val s = _state.value.settings
        prefs.edit {
            putString(KEY_PALETTE, s.paletteId)
            putInt(KEY_SIZE, s.size)
            putString(KEY_DITHER, s.dither.name)
            putString(KEY_SHAPE, s.shape.name)
            putInt(KEY_LIGHT, s.light)
        }
        if (_state.value.still) renderStill()
    }

    fun switchCamera() {
        _state.update { it.copy(frontCamera = !it.frontCamera) }
        prefs.edit { putBoolean(KEY_FRONT, _state.value.frontCamera) }
    }

    fun setActualSize(actual: Boolean) {
        _state.update { it.copy(actualSize = actual) }
        prefs.edit { putBoolean(KEY_ACTUAL, actual) }
    }

    fun save() = export(R.string.save_failed) {
        store.save(it)
        UiEvent.Message(R.string.saved)
    }

    fun share() = export(R.string.share_failed) { UiEvent.Share(store.prepareShare(it)) }

    fun report(@StringRes message: Int) {
        _events.trySend(UiEvent.Message(message))
    }

    private fun showStill(source: PixelBuffer, mirrored: Boolean) {
        photo = source
        photoMirrored = mirrored
        _state.update { it.copy(still = true) }
        renderStill()
    }

    private fun renderStill() {
        val source = photo ?: return
        val mirrored = photoMirrored
        val settings = _state.value.settings
        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            _picture.value = withContext(Dispatchers.Default) { engine.render(source, settings, mirrored) }
        }
    }

    private fun export(@StringRes failure: Int, write: (PixelBuffer) -> UiEvent) {
        if (_state.value.busy || !_state.value.still) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                // A setting may have just changed, so wait for the picture to catch up.
                renderJob?.join()
                val art = _picture.value ?: return@launch
                val actual = _state.value.actualSize
                attempt(failure) {
                    write(if (actual) art else PixelEngine.enlarge(art, PixelEngine.enlargeFactor(art.width, art.height)))
                }?.let { _events.send(it) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    /** Runs [work] off the main thread. If it fails, tells the user and returns null. */
    private suspend fun <T> attempt(@StringRes failure: Int, work: () -> T): T? = try {
        withContext(Dispatchers.IO) { work() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("Dotshot", "Operation failed", e)
        report(failure)
        null
    }

    private fun loadSettings(): PixelSettings {
        val base = PixelSettings()
        return PixelSettings(
            paletteId = Palettes.byId(prefs.getString(KEY_PALETTE, null) ?: base.paletteId).id,
            size = prefs.getInt(KEY_SIZE, base.size).takeIf { it in GRID_SIZES } ?: base.size,
            dither = Dither.entries.find { it.name == prefs.getString(KEY_DITHER, null) } ?: base.dither,
            shape = Shape.entries.find { it.name == prefs.getString(KEY_SHAPE, null) } ?: base.shape,
            light = prefs.getInt(KEY_LIGHT, base.light).coerceIn(-LIGHT_STEPS, LIGHT_STEPS),
        )
    }

    private companion object {
        const val KEY_PALETTE = "palette"
        const val KEY_SIZE = "size"
        const val KEY_DITHER = "dither"
        const val KEY_SHAPE = "shape"
        const val KEY_LIGHT = "light"
        const val KEY_FRONT = "front"
        const val KEY_ACTUAL = "actual"
    }
}
