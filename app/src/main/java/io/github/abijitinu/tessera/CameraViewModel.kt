// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.StringRes
import android.view.Display
import androidx.camera.core.Camera
import androidx.camera.core.DisplayOrientedMeteringPointFactory
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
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
import io.github.abijitinu.tessera.engine.cropTo
import io.github.abijitinu.tessera.engine.sampleScene
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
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
    /** The running Crowd burst takes a moment at each shutter press instead of on a timer. */
    val crowdManual: Boolean = false,
    /** Which back camera is in use, when the phone lists more than one, and how many there are. */
    val lens: Int = 0,
    val lensCount: Int = 1,
    /** The camera's zoom, and how far it can go each way. Below 1 is the ultra-wide. */
    val zoom: Float = 1f,
    val zoomMin: Float = 1f,
    val zoomMax: Float = 1f,
    /** Manual camera settings, and what the camera in use allows (null when it allows none). */
    val pro: Pro = Pro(),
    val limits: ProLimits? = null,
    /** What auto exposure is choosing right now, for the readout. */
    val autoIso: Int? = null,
    val autoShutter: Long? = null,
    /** The phone maker's modes this camera offers, and the one in use (ExtensionMode.NONE for none). */
    val modes: List<Int> = emptyList(),
    val mode: Int = 0,
    /** False when the chosen mode can't send live frames: the plain camera shows and the effect comes after. */
    val liveEffect: Boolean = true,
    /** Counts shutter presses, so the screen can flash for each. */
    val shutterCount: Int = 0,
    val busy: Boolean = false,
) {
    val settings: Settings get() = edit?.settings ?: camera
}

/** Where checking for and installing a newer Tessera has got to. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val progress: Float) : UpdateState
    data object Failed : UpdateState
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

    private val _update = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val update: StateFlow<UpdateState> = _update.asStateFlow()

    /** This app's version, as shown to people and compared with GitHub's. */
    val version: String = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "0"

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    /** The photo behind the picture being edited. */
    private var photo: PixelBuffer? = null
    /** Double's other exposure for the picture being edited. */
    private var editSecond: PixelBuffer? = null
    /** Double's first shot as the preview saw it, shown under the live camera while waiting for the second. */
    @Volatile private var firstExposure: PixelBuffer? = null
    /** Double's first shot at full size, which may still be arriving from the camera. */
    private var firstStill: Deferred<PixelBuffer>? = null

    /** The running camera and its full-size still capture, if it has one. */
    @Volatile private var camera: Camera? = null
    @Volatile private var still: ImageCapture? = null
    @Volatile private var zoomKnown = false
    /** The edit's effect and plain photo, so painting only has to mix them again. */
    private var layers: Layers? = null
    private var renderJob: Job? = null
    private var frameCount = 0L

    /** A Crowd burst being gathered from the camera. */
    private class Burst(val settings: Settings, val front: Boolean, val millis: Long) {
        val manual = millis <= 0L
        val started = SystemClock.elapsedRealtime()
        val every = millis / CrowdBuilder.MAX_FRAMES
        var lastAdded = 0L
        var builder: CrowdBuilder? = null
        var skipped = 0
        /** Manual bursts: the shutter asked for the next frame to be kept. */
        @Volatile var tapped = false
        /** Manual bursts: the crowd so far, shown faintly over the camera. */
        @Volatile var soFar: PixelBuffer? = null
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
        // Look for a newer version at most once a day, quietly.
        if (System.currentTimeMillis() - prefs.getLong(KEY_UPDATE_CHECKED, 0) > DAY_MILLIS) checkForUpdate(quiet = true)
    }

    /** Asks GitHub whether a newer Tessera is out. [quiet] checks say nothing when there isn't one. */
    fun checkForUpdate(quiet: Boolean = false) {
        val now = _update.value
        if (now is UpdateState.Checking || now is UpdateState.Downloading) return
        _update.value = UpdateState.Checking
        viewModelScope.launch {
            _update.value = try {
                val release = Updater.latest()
                prefs.edit { putLong(KEY_UPDATE_CHECKED, System.currentTimeMillis()) }
                if (Updater.isNewer(release.version, version)) UpdateState.Available(release) else UpdateState.UpToDate
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Tessera", "Update check failed", e)
                if (quiet) UpdateState.Idle else UpdateState.Failed
            }
        }
    }

    /** Downloads the newer version and opens Android's installer for it. */
    fun installUpdate() {
        val release = (_update.value as? UpdateState.Available)?.release ?: return
        _update.value = UpdateState.Downloading(release, 0f)
        viewModelScope.launch {
            try {
                val app = getApplication<Application>()
                val apk = Updater.download(app, release) { _update.value = UpdateState.Downloading(release, it) }
                withContext(Dispatchers.IO) { Updater.install(app, apk) }
                _update.value = UpdateState.Available(release)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Tessera", "Update download failed", e)
                _update.value = UpdateState.Failed
            }
        }
    }

    /** Hides the update banner until the next check. */
    fun dismissUpdate() {
        if (_update.value is UpdateState.Available) _update.value = UpdateState.Idle
    }

    /** Called on the camera thread for every frame. */
    fun onFrame(image: ImageProxy) = image.use {
        val now = _state.value
        if (now.screen != Screen.CAMERA) return@use
        // A copy, because the reader reuses its memory and the shutter may keep this frame.
        val frame = reader.read(image).copy()
        latestFrame = frame to now.frontCamera
        if (!zoomKnown) readZoom()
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
        if (run.manual) return gatherByHand(run, frame)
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

    /** Manual Crowd: keeps a frame when the shutter asks, and shows the camera with the crowd so far over it. */
    private fun gatherByHand(run: Burst, frame: PixelBuffer) {
        val seen = if (run.front) frame.mirrored() else frame
        if (run.tapped) {
            run.tapped = false
            val builder = run.builder ?: CrowdBuilder.sizeFor(run.settings.shape, seen.width, seen.height)
                .let { (w, h) -> CrowdBuilder(w, h) }.also { run.builder = it }
            val added = synchronized(builder) {
                if (burst !== run) return
                builder.add(CrowdBuilder.prepare(seen, run.settings.shape, builder.width, builder.height))
            }
            if (added) {
                run.soFar = synchronized(builder) { builder.preview(ghosts = run.settings.tuning.style == 1) }
                _state.update { it.copy(crowdFrames = builder.count) }
                if (builder.full) return finishBurst()
            } else {
                report(R.string.crowd_moved)
            }
        }
        val live = try {
            liveRenderer.render(frame, run.settings, LIVE_SIZE, mirror = run.front, grainSeed = frameCount++).image
        } catch (e: Exception) {
            android.util.Log.w("Tessera", "Frame failed", e)
            return
        }
        val soFar = run.soFar
        val shown = if (soFar == null) live else CrowdBuilder.onionSkin(live, soFar)
        if (burst === run && _state.value.screen == Screen.CAMERA) _picture.value = Rendered(shown, crisp = false)
    }

    /** Saves the crowd gathered so far: the end of a manual Crowd. */
    fun saveCrowd() = finishBurst()

    /** Throws away a Crowd in progress. */
    fun discardCrowd() {
        burst = null
        _state.update { it.copy(crowdFrames = null, crowdManual = false) }
    }

    /** Switches Crowd between taking moments by hand and on a timer. */
    fun setCrowdManual(manual: Boolean) = updateSettings { s ->
        s.tune { it.copy(detail = if (manual) 0 else Effect.CROWD.defaultDetail) }
    }

    /** Ends a running burst and saves the crowd it gathered. */
    private fun finishBurst() {
        val run = burst ?: return
        burst = null
        _state.update { it.copy(crowdFrames = null, crowdManual = false) }
        val builder = run.builder
        if (builder == null || builder.count < 2) {
            report(if (run.manual) R.string.crowd_need_two else R.string.crowd_too_shaky)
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
        // Crowd on a timer: the shutter starts a burst, and a second press ends it early.
        // Crowd by hand: every press keeps one moment, until Save.
        burst?.let { run ->
            if (!run.manual) return finishBurst()
            run.tapped = true
            _state.update { it.copy(shutterCount = it.shutterCount + 1) }
            return
        }
        if (now.camera.effect == Effect.CROWD) {
            if (latestFrame == null) return
            val run = Burst(now.camera, now.frontCamera, now.camera.tuning.detail * 1000L)
            run.tapped = run.manual
            burst = run
            _state.update {
                it.copy(crowdFrames = 0, crowdManual = run.manual, shutterCount = it.shutterCount + if (run.manual) 1 else 0)
            }
            return
        }
        // In a phone maker's mode without live frames there is only the still to go on.
        val (frame, front) = latestFrame ?: (if (!now.liveEffect && still != null) null to now.frontCamera else return)
        if (frame == null && now.camera.effect == Effect.CROWD) return
        _state.update { it.copy(shutterCount = it.shutterCount + 1) }
        // Front camera shots are mirrored like the preview, so the picture matches what was seen.
        val seen = frame?.let { if (front) it.mirrored() else it }
        // The full-size still, or the frame on screen if the camera can't give one in time.
        val photo = viewModelScope.async {
            takeStill(front) ?: seen ?: throw java.io.IOException("The camera gave no picture")
        }
        val first = firstStill
        if (now.camera.effect == Effect.DOUBLE && first == null) {
            firstExposure = seen
            firstStill = photo
            _state.update { it.copy(awaitingSecond = true) }
        } else {
            firstExposure = null
            firstStill = null
            _state.update { it.copy(awaitingSecond = false, saving = it.saving + 1) }
            viewModelScope.launch {
                try {
                    takeShot(photo.await(), now.camera, first?.await())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("Tessera", "Shot failed", e)
                    report(R.string.save_failed)
                } finally {
                    _state.update { it.copy(saving = it.saving - 1) }
                }
            }
        }
    }

    /** Takes a full-size still, or returns null if this camera can't. */
    private suspend fun takeStill(front: Boolean): PixelBuffer? {
        val capture = still ?: return null
        return try {
            val (jpeg, rotation) = suspendCancellableCoroutine { done ->
                capture.takePicture(
                    Dispatchers.IO.asExecutor(),
                    object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            val result = image.use {
                                val buffer = it.planes[0].buffer
                                ByteArray(buffer.remaining()).also(buffer::get) to it.imageInfo.rotationDegrees
                            }
                            done.resume(result)
                        }

                        override fun onError(exception: ImageCaptureException) = done.resumeWithException(exception)
                    },
                )
            }
            withContext(Dispatchers.Default) { decodeStill(jpeg, rotation, front, STILL_SIZE) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("Tessera", "Full-size still failed; using the preview frame", e)
            null
        } catch (e: OutOfMemoryError) {
            android.util.Log.w("Tessera", "Full-size still too big; using the preview frame", e)
            null
        }
    }

    /** Called by the camera feed when a camera starts or stops. [limits] is null where manual control isn't allowed. */
    fun attachCamera(camera: Camera?, still: ImageCapture?, limits: ProLimits?) {
        this.camera = camera
        this.still = still
        zoomKnown = false
        if (camera != null) readZoom()
        if (camera == null) return
        _state.update { it.copy(limits = limits) }
        if (limits != null) applyPro(camera, _state.value.pro, limits, autoExposure)
    }

    /** What auto exposure last chose, from the camera thread. */
    @Volatile private var autoExposure: Pair<Int, Long>? = null
    @Volatile private var exposureShown = 0L

    fun onExposure(iso: Int?, shutter: Long?) {
        if (iso == null || shutter == null) return
        val pro = _state.value.pro
        if (!pro.manualExposure) autoExposure = iso to shutter
        val now = SystemClock.elapsedRealtime()
        if (now - exposureShown < 300) return
        exposureShown = now
        _state.update { if (it.autoIso == iso && it.autoShutter == shutter) it else it.copy(autoIso = iso, autoShutter = shutter) }
    }

    /** Changes the manual camera settings and sends them to the camera. */
    fun setPro(change: (Pro) -> Pro) {
        val pro = change(_state.value.pro)
        _state.update { it.copy(pro = pro) }
        val cam = camera ?: return
        val limits = _state.value.limits ?: return
        applyPro(cam, pro, limits, autoExposure)
    }

    fun setModes(modes: List<Int>) {
        if (modes != _state.value.modes) _state.update { it.copy(modes = modes) }
    }

    fun setLiveEffect(live: Boolean) {
        if (!live) latestFrame = null
        _state.update { it.copy(liveEffect = live) }
    }

    /** Switches to one of the phone maker's modes, or back to the normal camera. */
    fun setMode(mode: Int) {
        if (burst != null) return
        latestFrame = null
        _state.update { it.copy(mode = mode, pro = Pro()) }
    }

    private fun readZoom() {
        val zoom = camera?.cameraInfo?.zoomState?.value ?: return
        zoomKnown = true
        _state.update { it.copy(zoom = zoom.zoomRatio, zoomMin = zoom.minZoomRatio, zoomMax = zoom.maxZoomRatio) }
    }

    fun setLensCount(count: Int) {
        if (count != _state.value.lensCount) _state.update { it.copy(lensCount = count, lens = it.lens.coerceIn(0, maxOf(0, count - 1))) }
    }

    /** Moves to the next back camera, on phones that list them separately. */
    fun nextLens() {
        if (burst != null || _state.value.frontCamera) return
        latestFrame = null
        _state.update { it.copy(lens = (it.lens + 1) % maxOf(1, it.lensCount), pro = Pro()) }
    }

    /** Zooms to [ratio], within what the camera allows. */
    fun setZoom(ratio: Float) {
        val control = camera?.cameraControl ?: return
        val now = _state.value
        val zoom = ratio.coerceIn(now.zoomMin, now.zoomMax)
        control.setZoomRatio(zoom)
        _state.update { it.copy(zoom = zoom) }
    }

    /**
     * Focuses and sets exposure for the spot at ([u], [v]) on the picture, each 0 to 1. The picture
     * is the camera's view cut to the chosen shape, so the spot is moved back into the full view first.
     */
    fun focusAt(u: Float, v: Float, display: Display) {
        val cam = camera ?: return
        val (frame, _) = latestFrame ?: return
        val crop = cropTo(frame.width, frame.height, _state.value.camera.shape)
        val x = (crop.left + u * crop.width) / frame.width
        val y = (crop.top + v * crop.height) / frame.height
        val point = DisplayOrientedMeteringPointFactory(display, cam.cameraInfo, 1f, 1f).createPoint(x, y)
        val pro = _state.value.pro
        // Settings chosen by hand win over a tap.
        val flags = (if (pro.focus == null) FocusMeteringAction.FLAG_AF else 0) or
            (if (!pro.manualExposure) FocusMeteringAction.FLAG_AE else 0)
        if (flags == 0) return
        val action = FocusMeteringAction.Builder(point, flags)
            .setAutoCancelDuration(5, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        cam.cameraControl.startFocusAndMetering(action)
    }

    /** Forgets Double's first shot, to start again. */
    fun discardFirstExposure() {
        firstExposure = null
        firstStill = null
        _state.update { it.copy(awaitingSecond = false) }
    }

    /** Renders [source] at full size and saves it straight away. [second] is Double's other shot. */
    private suspend fun takeShot(source: PixelBuffer, settings: Settings, second: PixelBuffer?) {
        _state.update { it.copy(saving = it.saving + 1) }
        try {
            saveQueue.withLock {
                val saved = attempt(R.string.save_failed) {
                    val art = renderStill(source, settings, null, second)
                    val shot = store.save(art.image, art.crisp, source, settings, second)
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
        _state.update { it.copy(crowdFrames = null, crowdManual = false) }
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
                    val art = renderStill(source, edit.settings, edit.area, second)
                    val shot = if (edit.shot != null) store.replace(edit.shot, art.image, source, edit.settings, second)
                    else store.save(art.image, art.crisp, source, edit.settings, second)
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

    /**
     * Renders a picture to keep, as large as its photo allows up to [EXPORT_SIZE], dropping to a
     * smaller size if the phone runs short of memory.
     */
    private fun renderStill(source: PixelBuffer, settings: Settings, area: AreaMask?, second: PixelBuffer?): Rendered =
        synchronized(stillRenderer) {
            val size = maxOf(source.width, source.height).coerceIn(SMALL_EXPORT_SIZE, EXPORT_SIZE)
            try {
                stillRenderer.render(source, settings, size, area = area, grainSeed = STILL_SEED, second = second)
            } catch (e: OutOfMemoryError) {
                android.util.Log.w("Tessera", "Out of memory at $size; rendering smaller", e)
                stillRenderer.render(source, settings, SMALL_EXPORT_SIZE, area = area, grainSeed = STILL_SEED, second = second)
            }
        }

    fun switchCamera() {
        if (burst != null) return
        latestFrame = null
        _state.update { it.copy(frontCamera = !it.frontCamera, zoom = 1f, pro = Pro()) }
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
        const val EXPORT_SIZE = 3072
        const val SMALL_EXPORT_SIZE = 1920
        /** The long side full-size stills are shrunk to before effects run. */
        const val STILL_SIZE = 3072
        const val THUMB_SIZE = 216
        const val STILL_SEED = 20261211L
        /** Brush radius as a fraction of the picture's width. */
        const val BRUSH = 0.045f

        const val KEY_SETTINGS = "camera"
        const val KEY_FRONT = "front"
        const val KEY_UPDATE_CHECKED = "update_checked"
        const val DAY_MILLIS = 24 * 60 * 60 * 1000L
    }
}
