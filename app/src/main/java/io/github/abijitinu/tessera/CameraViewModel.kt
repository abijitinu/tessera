// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.camera.core.ImageProxy
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.abijitinu.tessera.engine.AreaMask
import io.github.abijitinu.tessera.engine.CrowdBuilder
import io.github.abijitinu.tessera.engine.Effect
import io.github.abijitinu.tessera.engine.Layers
import io.github.abijitinu.tessera.engine.PixelBuffer
import io.github.abijitinu.tessera.engine.Rendered
import io.github.abijitinu.tessera.engine.Renderer
import io.github.abijitinu.tessera.engine.Settings
import io.github.abijitinu.tessera.engine.Shape
import io.github.abijitinu.tessera.engine.sampleScene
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class Screen { CAMERA, VIEWER, EDIT }

/** What a finger does on a picture being edited. */
enum class AreaTool { NONE, PAINT, ERASE }

/** A picture being edited: a saved [shot], or a photo opened from the gallery when [shot] is null. */
data class Edit(
    val settings: Settings,
    val shot: Shot?,
    /** When not null, only the painted part gets the effect. */
    val area: AreaMask? = null,
    val tool: AreaTool = AreaTool.NONE,
)

data class UiState(
    /** The camera's settings. Edits have their own, in [edit]. */
    val camera: Settings,
    val frontCamera: Boolean = false,
    val screen: Screen = Screen.CAMERA,
    val edit: Edit? = null,
    /** Saved pictures, newest first. */
    val shots: List<Shot> = emptyList(),
    /** The picture the viewer opens on. */
    val viewing: Int = 0,
    /** Shots being rendered and saved right now. */
    val saving: Int = 0,
    /** Double's first shot is taken and the camera waits for the second. */
    val awaitingSecond: Boolean = false,
    /** While a Crowd burst runs: how many moments it has gathered. */
    val crowdFrames: Int? = null,
    /** Counts shutter presses, so the screen can flash for each. */
    val shutterCount: Int = 0,
    val busy: Boolean = false,
) {
    val settings: Settings get() = edit?.settings ?: camera
}

sealed interface UiEvent {
    data class Message(@param:StringRes val text: Int) : UiEvent
    data class Share(val uri: Uri) : UiEvent
}

class CameraViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val store = PictureStore(app)
    private val liveRenderer = Renderer(AndroidTextPainter())
    private val stillRenderer = Renderer(AndroidTextPainter())
    private val reader = FrameReader()
    /** Saving goes one picture at a time, in the order they were taken. */
    private val saveQueue = Mutex()

    private val _state = MutableStateFlow(
        UiState(camera = Settings.decode(prefs.getString(KEY_SETTINGS, null)), frontCamera = prefs.getBoolean(KEY_FRONT, false)),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _picture = MutableStateFlow<Rendered?>(null)
    /** The live preview, or the picture being edited. */
    val picture: StateFlow<Rendered?> = _picture.asStateFlow()

    private val _thumbnails = MutableStateFlow<Map<Effect, PixelBuffer>>(emptyMap())
    /** A small sample of every effect, for the effect picker. */
    val thumbnails: StateFlow<Map<Effect, PixelBuffer>> = _thumbnails.asStateFlow()

    private val _latest = MutableStateFlow<Bitmap?>(null)
    /** A small copy of the newest saved picture, for the gallery button. */
    val latest: StateFlow<Bitmap?> = _latest.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    /** The photo behind the picture being edited. */
    private var photo: PixelBuffer? = null
    /** Double's other exposure for the picture being edited. */
    private var editSecond: PixelBuffer? = null
    /** Double's first shot, waiting for the second. */
    @Volatile private var firstExposure: PixelBuffer? = null
    /** The edit's effect and plain photo, so painting only has to mix them again. */
    private var layers: Layers? = null
    private var renderJob: Job? = null
    private var frameCount = 0L

    /** A Crowd burst being gathered from the camera. */
    private class Burst(val settings: Settings, val front: Boolean, val millis: Long) {
        val started = SystemClock.elapsedRealtime()
        val every = millis / CrowdBuilder.MAX_FRAMES
        var lastAdded = 0L
        var builder: CrowdBuilder? = null
        var skipped = 0
    }

    @Volatile private var burst: Burst? = null

    /** The newest camera frame and whether it came from the front camera. */
    @Volatile private var latestFrame: Pair<PixelBuffer, Boolean>? = null

    init {
        viewModelScope.launch(Dispatchers.Default) {
            val sample = sampleScene()
            val painter = Renderer(AndroidTextPainter())
            val base = Settings(shape = Shape.SQUARE)
            val done = LinkedHashMap<Effect, PixelBuffer>()
            for (effect in Effect.entries) {
                done[effect] = painter.render(sample, effect.select(base), THUMB_SIZE).image
                _thumbnails.value = LinkedHashMap(done)
            }
        }
        refreshShots()
    }

    /** Called on the camera thread for every frame. */
    fun onFrame(image: ImageProxy) = image.use {
        val now = _state.value
        if (now.screen != Screen.CAMERA) return@use
        // A copy, because the reader reuses its memory and the shutter may keep this frame.
        val frame = reader.read(image).copy()
        latestFrame = frame to now.frontCamera
        burst?.let {
            gather(it, frame)
            return@use
        }
        val first = firstExposure
        val double = now.camera.effect == Effect.DOUBLE
        // Before Double's first shot, show the camera as it is: an even mix of a frame with itself.
        val live = if (double && first == null) now.camera.tune { it.copy(style = 2) } else now.camera
        val art = try {
            liveRenderer.render(
                frame, live, LIVE_SIZE, mirror = now.frontCamera, grid = true, grainSeed = frameCount++,
                second = if (double) first ?: (if (now.frontCamera) frame.mirrored() else frame) else null,
            )
        } catch (e: Exception) {
            android.util.Log.w("Tessera", "Frame failed", e)
            return@use
        }
        if (_state.value.screen == Screen.CAMERA) _picture.value = art
    }

    /** Adds a moment to a running burst, now and then, and shows the crowd so far. Camera thread. */
    private fun gather(run: Burst, frame: PixelBuffer) {
        val now = SystemClock.elapsedRealtime()
        if (now - run.lastAdded >= run.every) {
            run.lastAdded = now
            val seen = if (run.front) frame.mirrored() else frame
            val builder = run.builder ?: CrowdBuilder.sizeFor(run.settings.shape, seen.width, seen.height)
                .let { (w, h) -> CrowdBuilder(w, h) }.also { run.builder = it }
            val added = synchronized(builder) {
                if (burst !== run) return
                builder.add(CrowdBuilder.prepare(seen, run.settings.shape, builder.width, builder.height))
            }
            if (added) {
                _state.update { it.copy(crowdFrames = builder.count) }
                val preview = synchronized(builder) { builder.preview(ghosts = run.settings.tuning.style == 1) }
                if (burst === run && _state.value.screen == Screen.CAMERA) _picture.value = Rendered(preview, crisp = false)
            } else {
                run.skipped++
            }
        }
        if (now - run.started >= run.millis || run.builder?.full == true) finishBurst()
    }

    /** Ends a running burst and saves the crowd it gathered. */
    private fun finishBurst() {
        val run = burst ?: return
        burst = null
        _state.update { it.copy(crowdFrames = null) }
        val builder = run.builder
        if (builder == null || builder.count < 2) {
            report(R.string.crowd_too_shaky)
            return
        }
        if (run.skipped > builder.count / 2) report(R.string.crowd_shaky)
        _state.update { it.copy(shutterCount = it.shutterCount + 1) }
        viewModelScope.launch {
            _state.update { it.copy(saving = it.saving + 1) }
            try {
                val crowd = withContext(Dispatchers.Default) {
                    synchronized(builder) { builder.finish(ghosts = run.settings.tuning.style == 1) }
                }
                takeShot(crowd, run.settings, null)
            } finally {
                _state.update { it.copy(saving = it.saving - 1) }
            }
        }
    }

    /** Takes the frame on screen right now, so there is no shutter delay and no shot is lost. */
    fun capture() {
        val now = _state.value
        if (now.screen != Screen.CAMERA) return
        // Crowd: the shutter starts a burst, and a second press ends it early.
        if (burst != null) return finishBurst()
        if (now.camera.effect == Effect.CROWD) {
            if (latestFrame == null) return
            burst = Burst(now.camera, now.frontCamera, now.camera.tuning.detail * 1000L)
            _state.update { it.copy(crowdFrames = 0) }
            return
        }
        val (frame, front) = latestFrame ?: return
        _state.update { it.copy(shutterCount = it.shutterCount + 1) }
        // Front camera shots are mirrored like the preview, so the picture matches what was seen.
        val shot = if (front) frame.mirrored() else frame
        val first = firstExposure
        if (now.camera.effect == Effect.DOUBLE && first == null) {
            firstExposure = shot
            _state.update { it.copy(awaitingSecond = true) }
        } else {
            firstExposure = null
            _state.update { it.copy(awaitingSecond = false) }
            viewModelScope.launch { takeShot(shot, now.camera, first) }
        }
    }

    /** Forgets Double's first shot, to start again. */
    fun discardFirstExposure() {
        firstExposure = null
        _state.update { it.copy(awaitingSecond = false) }
    }

    /** Renders [source] at full size and saves it straight away. [second] is Double's other shot. */
    private suspend fun takeShot(source: PixelBuffer, settings: Settings, second: PixelBuffer?) {
        _state.update { it.copy(saving = it.saving + 1) }
        try {
            saveQueue.withLock {
                val saved = attempt(R.string.save_failed) {
                    val art = synchronized(stillRenderer) {
                        stillRenderer.render(source, settings, EXPORT_SIZE, grainSeed = STILL_SEED, second = second)
                    }
                    val shot = store.save(art.image, source, settings, second)
                    _latest.value = smallCopy(art.image)
                    shot
                }
                if (saved != null) _state.update { it.copy(shots = listOf(saved) + it.shots) }
            }
        } finally {
            _state.update { it.copy(saving = it.saving - 1) }
        }
    }

    fun openViewer(index: Int = 0) {
        finishBurst()
        if (_state.value.shots.isEmpty()) return
        latestFrame = null
        _state.update { it.copy(screen = Screen.VIEWER, viewing = index.coerceIn(0, it.shots.lastIndex)) }
    }

    fun backToCamera() {
        renderJob?.cancel()
        photo = null
        layers = null
        _picture.value = null
        _state.update { it.copy(screen = Screen.CAMERA, edit = null) }
    }

    fun loadShot(shot: Shot, maxSide: Int): Bitmap = store.load(shot, maxSide)

    fun share(shot: Shot) {
        _events.trySend(UiEvent.Share(shot.uri))
    }

    fun delete(shot: Shot) {
        viewModelScope.launch {
            attempt(R.string.delete_failed) { store.delete(shot) } ?: return@launch
            val left = _state.value.shots - shot
            _state.update { it.copy(shots = left, viewing = it.viewing.coerceAtMost(maxOf(0, left.lastIndex))) }
            if (left.isEmpty()) backToCamera()
            refreshLatest(left)
        }
    }

    /** Opens a saved picture for editing, starting from the photo and settings it was made with. */
    fun edit(shot: Shot) {
        viewModelScope.launch {
            val kept = attempt(R.string.edit_failed) { store.original(shot) }
            if (kept == null) {
                report(R.string.edit_unavailable)
                return@launch
            }
            startEdit(kept.photo, Edit(kept.settings, shot), kept.second)
        }
    }

    /** Opens a photo from the phone's gallery for editing. */
    fun openPhoto(uri: Uri) {
        viewModelScope.launch {
            val opened = attempt(R.string.open_failed) { decodePhoto(getApplication<Application>().contentResolver, uri) }
            if (opened != null) startEdit(opened, Edit(_state.value.camera, shot = null))
        }
    }

    private fun startEdit(source: PixelBuffer, edit: Edit, second: PixelBuffer? = null) {
        burst = null
        _state.update { it.copy(crowdFrames = null) }
        photo = source
        editSecond = second
        latestFrame = null
        layers = null
        _picture.value = null
        _state.update { it.copy(screen = Screen.EDIT, edit = edit) }
        renderEdit()
    }

    /** Leaves the editor without saving. */
    fun cancelEdit() {
        val shot = _state.value.edit?.shot
        renderJob?.cancel()
        photo = null
        layers = null
        _picture.value = null
        if (shot != null) {
            _state.update { s -> s.copy(screen = Screen.VIEWER, edit = null, viewing = maxOf(0, s.shots.indexOf(shot))) }
        } else {
            backToCamera()
        }
    }

    /** Saves the edit, over the original picture if it was one, then shows it. */
    fun finishEdit() {
        val now = _state.value
        val edit = now.edit ?: return
        val source = photo ?: return
        val second = editSecond
        if (now.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                renderJob?.join()
                val saved = attempt(R.string.save_failed) {
                    val art = synchronized(stillRenderer) {
                        stillRenderer.render(source, edit.settings, EXPORT_SIZE, area = edit.area, grainSeed = STILL_SEED, second = second)
                    }
                    val shot = if (edit.shot != null) store.replace(edit.shot, art.image, source, edit.settings, second)
                    else store.save(art.image, source, edit.settings, second)
                    shot to smallCopy(art.image)
                } ?: return@launch
                val (shot, small) = saved
                photo = null
                layers = null
                _picture.value = null
                _state.update { s ->
                    val shots = if (edit.shot != null) s.shots.map { if (it.id == shot.id) shot else it } else listOf(shot) + s.shots
                    if (shots.first().id == shot.id) _latest.value = small
                    s.copy(shots = shots, screen = Screen.VIEWER, edit = null, viewing = shots.indexOfFirst { it.id == shot.id })
                }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun updateSettings(change: (Settings) -> Settings) {
        val edit = _state.value.edit
        if (edit != null) {
            val after = change(edit.settings)
            // A painted area belongs to one framing of the photo.
            val reframed = after.shape != edit.settings.shape && edit.area != null
            _state.update { it.copy(edit = edit.copy(settings = after, area = if (reframed) AreaMask.empty(after.shape) else edit.area)) }
            renderEdit()
        } else {
            // Double's first shot only makes sense while Double is chosen.
            if (change(_state.value.camera).effect != Effect.DOUBLE) discardFirstExposure()
            if (burst != null) return
            _state.update { it.copy(camera = change(it.camera)) }
            prefs.edit { putString(KEY_SETTINGS, _state.value.camera.encode()) }
        }
    }

    fun selectEffect(effect: Effect) = updateSettings { if (it.effect == effect) it else effect.select(it) }

    fun newMix() = updateSettings { it.copy(seed = it.seed + 1) }

    fun cycleShape() = updateSettings { it.copy(shape = Shape.entries[(it.shape.ordinal + 1) % Shape.entries.size]) }

    /** Whole picture, or only a painted area. */
    fun setAreaMode(on: Boolean) {
        val edit = _state.value.edit ?: return
        if (on == (edit.area != null)) return
        updateEdit {
            it.copy(area = if (on) AreaMask.empty(it.settings.shape) else null, tool = if (on) AreaTool.PAINT else AreaTool.NONE)
        }
        areaChanged()
    }

    fun setTool(tool: AreaTool) = updateEdit { it.copy(tool = tool) }

    fun clearArea() {
        updateEdit { it.copy(area = AreaMask.empty(it.settings.shape)) }
        areaChanged()
    }

    /** Paints or rubs out a stroke between two points given as fractions of the picture. */
    fun paint(x0: Float, y0: Float, x1: Float, y1: Float) {
        val edit = _state.value.edit ?: return
        val area = edit.area ?: return
        if (edit.tool == AreaTool.NONE) return
        updateEdit { it.copy(area = area.stroke(x0, y0, x1, y1, BRUSH, on = edit.tool == AreaTool.PAINT)) }
        areaChanged()
    }

    private fun updateEdit(change: (Edit) -> Edit) = _state.update { s -> s.edit?.let { s.copy(edit = change(it)) } ?: s }

    private fun areaChanged() {
        // Streaks start inside the painted subject, so a new area means new streaks.
        if (_state.value.settings.effect == Effect.STRETCH) renderEdit() else showLayers()
    }

    fun switchCamera() {
        if (burst != null) return
        latestFrame = null
        _state.update { it.copy(frontCamera = !it.frontCamera) }
        prefs.edit { putBoolean(KEY_FRONT, _state.value.frontCamera) }
    }

    fun report(@StringRes message: Int) {
        _events.trySend(UiEvent.Message(message))
    }

    private fun renderEdit() {
        val source = photo ?: return
        val edit = _state.value.edit ?: return
        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            val made = withContext(Dispatchers.Default) {
                synchronized(stillRenderer) {
                    stillRenderer.layers(
                        source, edit.settings, EDIT_SIZE, mirror = false, subject = edit.area, grainSeed = STILL_SEED, second = editSecond,
                    )
                }
            }
            layers = made
            mix(made)
        }
    }

    /** Shows the edit with the current area, without running the effect again. */
    private fun showLayers() {
        val made = layers ?: return
        renderJob?.cancel()
        renderJob = viewModelScope.launch { mix(made) }
    }

    private suspend fun mix(made: Layers) {
        val area = _state.value.edit?.area
        val shown = if (area == null) Rendered(made.effect, made.crisp) else withContext(Dispatchers.Default) { made.blend(area) }
        if (_state.value.screen == Screen.EDIT) _picture.value = shown
    }

    private fun refreshShots() {
        viewModelScope.launch {
            val shots = attempt(0) { store.list() } ?: return@launch
            // A shot taken while the list loaded is kept: MediaStore ids only grow, so newest is highest.
            _state.update { s -> s.copy(shots = (s.shots + shots).distinctBy { it.id }.sortedByDescending { it.id }) }
            refreshLatest(_state.value.shots)
        }
    }

    private suspend fun refreshLatest(shots: List<Shot>) {
        _latest.value = shots.firstOrNull()?.let { attempt(0) { store.thumbnail(it, THUMB_SIZE) } }
    }

    private fun smallCopy(image: PixelBuffer): Bitmap {
        val scale = THUMB_SIZE.toFloat() / maxOf(image.width, image.height)
        return Bitmap.createScaledBitmap(
            image.toBitmap(), maxOf(1, (image.width * scale).toInt()), maxOf(1, (image.height * scale).toInt()), true,
        )
    }

    /** Runs [work] off the main thread. If it fails, tells the user (unless [failure] is 0) and returns null. */
    private suspend fun <T> attempt(@StringRes failure: Int, work: () -> T): T? = try {
        withContext(Dispatchers.IO) { work() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("Tessera", "Operation failed", e)
        if (failure != 0) report(failure)
        null
    }

    private companion object {
        const val LIVE_SIZE = 720
        const val EDIT_SIZE = 1280
        const val EXPORT_SIZE = 1920
        const val THUMB_SIZE = 216
        const val STILL_SEED = 20261211L
        /** Brush radius as a fraction of the picture's width. */
        const val BRUSH = 0.045f

        const val KEY_SETTINGS = "camera"
        const val KEY_FRONT = "front"
    }
}
