// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.TorchState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.abijitinu.tessera.AreaTool
import io.github.abijitinu.tessera.CameraFeed
import io.github.abijitinu.tessera.CameraViewModel
import io.github.abijitinu.tessera.PictureStore
import io.github.abijitinu.tessera.R
import io.github.abijitinu.tessera.Screen
import io.github.abijitinu.tessera.Shot
import io.github.abijitinu.tessera.UiEvent
import io.github.abijitinu.tessera.UiState
import io.github.abijitinu.tessera.UpdateState
import androidx.camera.extensions.ExtensionMode
import androidx.camera.view.PreviewView
import androidx.compose.ui.viewinterop.AndroidView
import io.github.abijitinu.tessera.engine.Effect
import io.github.abijitinu.tessera.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun TesseraApp(model: CameraViewModel) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    fun hasPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var allowed by remember { mutableStateOf(hasPermission()) }
    // Permission can also be granted or removed in system settings while the app is in the background.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = hasPermission() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.openPhoto(uri)
    }
    val openPhoto = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    LaunchedEffect(model) {
        model.events.collect { event ->
            when (event) {
                is UiEvent.Message -> {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(resources.getString(event.text), duration = SnackbarDuration.Short)
                }
                is UiEvent.Share -> context.startActivity(shareIntent(event.uri))
            }
        }
    }

    BackHandler(enabled = state.screen == Screen.VIEWER) { model.backToCamera() }
    BackHandler(enabled = state.screen == Screen.EDIT) { model.cancelEdit() }

    Box(Modifier.fillMaxSize().background(Night).safeDrawingPadding()) {
        when (state.screen) {
            Screen.CAMERA ->
                if (allowed) CameraScreen(model, state, openPhoto)
                else PermissionScreen(onGranted = { allowed = true }, onOpenPhoto = openPhoto)
            Screen.VIEWER -> ViewerScreen(model, state)
            Screen.EDIT -> EditScreen(model, state)
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter))
    }
}

/**
 * Portrait puts [top] above the picture and [bottom] below it. Landscape gives the picture the
 * whole height and stacks [top] and [bottom] in a column on the right, which scrolls if needed.
 */
@Composable
private fun ScreenLayout(
    picture: @Composable (Modifier) -> Unit,
    top: @Composable ColumnScope.() -> Unit,
    bottom: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) {
            val panelWidth: Dp = minOf(380.dp, maxWidth * 0.48f)
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                picture(Modifier.weight(1f).fillMaxHeight())
                Column(
                    Modifier.width(panelWidth).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column { top() }
                    Column { bottom() }
                }
            }
        } else {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.widthIn(max = 560.dp)) { top() }
                picture(Modifier.weight(1f).fillMaxWidth())
                Column(Modifier.widthIn(max = 560.dp)) { bottom() }
            }
        }
    }
}

@Composable
private fun CameraScreen(model: CameraViewModel, state: UiState, openPhoto: () -> Unit) {
    var camera by remember { mutableStateOf<Camera?>(null) }
    var tuning by rememberSaveable { mutableStateOf(false) }
    var proOpen by rememberSaveable { mutableStateOf(false) }
    // The plain camera view, used only in a phone maker's mode that can't send live frames.
    val context = LocalContext.current
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }
    CameraFeed(model, state.frontCamera, state.lens, state.mode, if (state.liveEffect) null else previewView.surfaceProvider) { camera = it }
    KeepScreenOn()
    val flash = remember { Animatable(0f) }
    LaunchedEffect(state.shutterCount) {
        if (state.shutterCount > 0) {
            flash.snapTo(0.75f)
            flash.animateTo(0f, tween(320))
        }
    }
    ScreenLayout(
        picture = { modifier ->
            Box(modifier) {
                val display = LocalView.current.display
                if (state.liveEffect) {
                    Picture(
                        model, editing = false, painting = false, hint = false, modifier = Modifier.fillMaxSize(),
                        onZoom = { change -> model.setZoom(model.state.value.zoom * change) },
                        onTap = { u, v -> display?.let { model.focusAt(u, v, it) } },
                    )
                } else {
                    AndroidView({ previewView }, Modifier.fillMaxSize())
                    Text(
                        stringResource(R.string.mode_after, stringResource(modeLabel(state.mode))),
                        Modifier.align(Alignment.TopCenter).padding(12.dp).background(Night.copy(alpha = 0.85f)).padding(10.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = Cream,
                    )
                }
                if (flash.value > 0f) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = flash.value)))
                Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) {
                if (state.crowdFrames == null) ZoomChips(model, state)
                if (state.camera.effect == Effect.CROWD) CrowdBar(model, state, Modifier)
                if (state.camera.effect == Effect.DOUBLE) {
                    Row(
                        Modifier.padding(12.dp).background(Night.copy(alpha = 0.85f))
                            .padding(start = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(if (state.awaitingSecond) R.string.double_second else R.string.double_first),
                            Modifier.weight(1f, fill = false).padding(vertical = 12.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = Cream,
                        )
                        if (state.awaitingSecond) {
                            TextButton(model::discardFirstExposure) { Text(stringResource(R.string.double_restart), color = Coral) }
                        } else {
                            Spacer(Modifier.width(12.dp))
                        }
                    }
                }
                }
            }
        },
        top = {
            UpdateBanner(model)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LightButton(camera)
                ShapeButton(model, state)
                ProButton(state, proOpen) {
                    proOpen = !proOpen
                    if (proOpen) tuning = false
                }
                Spacer(Modifier.weight(1f))
                IconButton(PixelIcon.TUNE, R.string.more_settings, {
                    tuning = !tuning
                    if (tuning) proOpen = false
                }, active = tuning)
                IconButton(PixelIcon.PHOTO, R.string.open_photo, openPhoto)
            }
        },
        bottom = {
            if (tuning) SettingsTray(model, state.camera, edit = null)
            if (proOpen) ProTray(model, state)
            EffectStrip(model, state.camera.effect, Modifier.padding(top = 4.dp))
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) { GalleryButton(model, state) }
                Shutter(model::capture, recording = state.crowdFrames != null && !state.crowdManual)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    if (state.crowdFrames == null) IconButton(PixelIcon.FLIP, R.string.switch_camera, model::switchCamera)
                }
            }
        },
    )
}

/**
 * Zoom steps like a phone camera's: ultra-wide when the camera has it, 1×, 2× and a long one.
 * The chosen step shows the exact zoom, which pinching changes. A lens button appears on phones
 * that list their back cameras separately.
 */
@Composable
private fun ZoomChips(model: CameraViewModel, state: UiState) {
    val steps = buildList {
        if (state.zoomMin < 0.95f) add(state.zoomMin)
        add(1f)
        if (state.zoomMax >= 2f) add(2f)
        if (state.zoomMax >= 5f) add(5f) else if (state.zoomMax >= 3f) add(3f)
    }
    val lenses = state.lensCount > 1 && !state.frontCamera
    if (steps.size < 2 && !lenses) return
    val current = steps.lastOrNull { it <= state.zoom + 0.01f } ?: steps.first()
    Row(
        Modifier.padding(top = 8.dp).background(Night.copy(alpha = 0.6f)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (steps.size > 1) steps.forEach { step ->
            val chosen = step == current
            val label = if (chosen) zoomLabel(state.zoom) + "×" else zoomLabel(step)
            val description = stringResource(R.string.zoom_to, zoomLabel(step))
            Box(
                Modifier.size(width = if (chosen) 52.dp else 40.dp, height = 40.dp)
                    .background(if (chosen) Cream else Panel)
                    .clickable(role = Role.Button) { model.setZoom(step) }
                    .semantics { contentDescription = description },
                contentAlignment = Alignment.Center,
            ) { Text(label, style = MaterialTheme.typography.labelMedium, color = if (chosen) Night else Cream) }
        }
        if (lenses) {
            val label = stringResource(R.string.lens_number, state.lens + 1, state.lensCount)
            Box(
                Modifier.height(40.dp).background(Panel).clickable(role = Role.Button, onClick = model::nextLens).padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, style = MaterialTheme.typography.labelMedium, color = Cream) }
        }
    }
}

/** 0.5 as ".5", 1 as "1", 1.4 as "1.4". */
private fun zoomLabel(zoom: Float): String {
    val tenths = (zoom * 10).roundToInt()
    return when {
        tenths % 10 == 0 -> (tenths / 10).toString()
        tenths < 10 -> "." + tenths
        else -> "${tenths / 10}.${tenths % 10}"
    }
}

/** Opens the manual controls. It shows the maker's mode in use, and lights up when anything is set by hand. */
@Composable
private fun ProButton(state: UiState, open: Boolean, onClick: () -> Unit) {
    val active = open || state.pro.anyManual || state.mode != ExtensionMode.NONE
    val label = if (state.mode != ExtensionMode.NONE) stringResource(modeLabel(state.mode)) else stringResource(R.string.pro)
    val description = stringResource(R.string.pro_controls)
    Box(
        Modifier
            .height(56.dp)
            .background(if (active) Cream else Panel)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = MaterialTheme.typography.labelLarge, color = if (active) Night else Cream) }
}

/** Says when a newer Tessera is out, and installs it. */
@Composable
private fun UpdateBanner(model: CameraViewModel) {
    val update by model.update.collectAsStateWithLifecycle()
    val now = update
    if (now !is UpdateState.Available && now !is UpdateState.Downloading) return
    Row(
        Modifier.fillMaxWidth().background(Panel).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            when (now) {
                is UpdateState.Downloading -> stringResource(R.string.update_downloading, (now.progress * 100).toInt())
                is UpdateState.Available -> stringResource(R.string.update_ready, now.release.version)
                else -> ""
            },
            Modifier.weight(1f).padding(vertical = 12.dp),
            style = MaterialTheme.typography.labelMedium,
            color = Cream,
        )
        if (now is UpdateState.Available) {
            TextButton(model::dismissUpdate) { Text(stringResource(R.string.update_later), color = Cream) }
            TextButton(model::installUpdate) { Text(stringResource(R.string.update_install), color = Coral) }
        }
    }
}

/** Crowd's tips, progress and buttons, over the bottom of the picture. */
@Composable
private fun CrowdBar(model: CameraViewModel, state: UiState, modifier: Modifier) {
    val frames = state.crowdFrames
    val manual = if (frames != null) state.crowdManual else state.camera.tuning.detail == 0
    Row(
        modifier.padding(12.dp).background(Night.copy(alpha = 0.85f)).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            when {
                frames == null && manual -> stringResource(R.string.crowd_ready_hand)
                frames == null -> stringResource(R.string.crowd_ready)
                manual -> stringResource(R.string.crowd_hand, frames)
                else -> stringResource(R.string.crowd_recording, frames)
            },
            Modifier.weight(1f, fill = false).padding(vertical = 12.dp),
            style = MaterialTheme.typography.labelMedium,
            color = if (frames != null) Coral else Cream,
        )
        when {
            frames == null -> TextButton({ model.setCrowdManual(!manual) }) {
                Text(stringResource(if (manual) R.string.crowd_mode_timer else R.string.crowd_mode_hand), color = Coral)
            }
            manual -> {
                TextButton(model::discardCrowd) { Text(stringResource(R.string.double_restart), color = Cream) }
                TextButton(model::saveCrowd, enabled = frames >= 2) {
                    Text(stringResource(R.string.crowd_save), color = if (frames >= 2) Coral else Cream.copy(alpha = 0.4f))
                }
            }
            else -> Spacer(Modifier.width(12.dp))
        }
    }
}

@Composable
private fun LightButton(camera: Camera?) {
    if (camera?.cameraInfo?.hasFlashUnit() != true) return
    var lightOn by remember(camera) { mutableStateOf(camera.cameraInfo.torchState.value == TorchState.ON) }
    IconButton(
        PixelIcon.LIGHT,
        if (lightOn) R.string.light_off else R.string.light_on,
        onClick = {
            lightOn = !lightOn
            camera.cameraControl.enableTorch(lightOn)
        },
        active = lightOn,
    )
}

@Composable
private fun ShapeButton(model: CameraViewModel, state: UiState) {
    val label = stringResource(state.camera.shape.label)
    val description = stringResource(R.string.change_shape, label)
    Box(
        Modifier
            .size(width = 64.dp, height = 56.dp)
            .background(Panel)
            .clickable(role = Role.Button, onClick = model::cycleShape)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Text(label, style = MaterialTheme.typography.labelLarge, color = Cream) }
}

/** The newest picture, small. Tapping it opens all your pictures. */
@Composable
private fun GalleryButton(model: CameraViewModel, state: UiState) {
    val latest by model.latest.collectAsStateWithLifecycle()
    val image = remember(latest) { latest?.asImageBitmap() }
    val description = stringResource(R.string.open_gallery)
    Box(
        Modifier
            .size(60.dp)
            .border(2.dp, Cream)
            .padding(4.dp)
            .background(Panel)
            .clickable(enabled = state.shots.isNotEmpty(), role = Role.Button) { model.openViewer(0) }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) CoverImage(image, Modifier.fillMaxSize())
        if (state.saving > 0) CircularProgressIndicator(Modifier.size(28.dp), color = Coral, strokeWidth = 3.dp)
    }
}

/** Fills the space with [image], cutting off whatever doesn't fit. */
@Composable
private fun CoverImage(image: ImageBitmap, modifier: Modifier) {
    Canvas(modifier) {
        val scale = maxOf(size.width / image.width, size.height / image.height)
        val w = (size.width / scale).toInt().coerceAtMost(image.width)
        val h = (size.height / scale).toInt().coerceAtMost(image.height)
        drawImage(
            image,
            srcOffset = IntOffset((image.width - w) / 2, (image.height - h) / 2),
            srcSize = IntSize(w, h),
            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
            filterQuality = FilterQuality.Low,
        )
    }
}

@Composable
private fun ViewerScreen(model: CameraViewModel, state: UiState) {
    val shots = state.shots
    // The pager keeps its first page-count function, so it must always read the latest list.
    val latestShots by rememberUpdatedState(shots)
    if (shots.isEmpty()) return
    val pager = rememberPagerState(initialPage = state.viewing.coerceIn(0, shots.lastIndex)) { latestShots.size }
    val current = shots.getOrNull(pager.currentPage) ?: shots.last()
    var confirmDelete by remember { mutableStateOf<Shot?>(null) }
    // Opened while a shot was still saving: show that shot as soon as it arrives.
    val waitingForShot = remember { state.saving > 0 && state.viewing == 0 }
    val newest = shots.first().id
    val newestAtOpen = remember { newest }
    LaunchedEffect(newest) {
        if (waitingForShot && newest != newestAtOpen && pager.currentPage <= 1) pager.scrollToPage(0)
    }
    ScreenLayout(
        picture = { modifier ->
            HorizontalPager(pager, modifier, key = { latestShots.getOrNull(it)?.id ?: -it.toLong() }) { page ->
                latestShots.getOrNull(page)?.let { ShotImage(model, it) }
            }
        },
        top = {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(PixelIcon.CLOSE, R.string.close, model::backToCamera)
                Text(
                    stringResource(R.string.picture_count, pager.currentPage + 1, shots.size),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge,
                    color = Muted,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.size(56.dp))
            }
        },
        bottom = {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(PixelIcon.SHARE, R.string.share, { model.share(current) })
                WideButton(R.string.edit, { model.edit(current) }, Modifier.weight(1f), PixelIcon.EDIT)
                IconButton(PixelIcon.TRASH, R.string.delete, { confirmDelete = current })
            }
        },
    )
    confirmDelete?.let { shot ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.delete_title)) },
            text = { Text(stringResource(R.string.delete_body)) },
            confirmButton = {
                TextButton({ confirmDelete = null; model.delete(shot) }) { Text(stringResource(R.string.delete), color = Coral) }
            },
            dismissButton = { TextButton({ confirmDelete = null }) { Text(stringResource(R.string.cancel), color = Cream) } },
            containerColor = Panel,
            titleContentColor = Cream,
            textContentColor = Muted,
        )
    }
}

/** One saved picture, loaded off the main thread and fitted to the space. */
@Composable
private fun ShotImage(model: CameraViewModel, shot: Shot) {
    val image by produceState<ImageBitmap?>(null, shot) {
        value = withContext(Dispatchers.IO) { runCatching { model.loadShot(shot, 2048).asImageBitmap() }.getOrNull() }
    }
    Canvas(Modifier.fillMaxSize()) {
        val bitmap = image ?: return@Canvas
        val fit = minOf(size.width / bitmap.width, size.height / bitmap.height)
        val shown = IntSize((bitmap.width * fit).toInt(), (bitmap.height * fit).toInt())
        drawImage(
            bitmap,
            dstOffset = IntOffset(((size.width - shown.width) / 2).toInt(), ((size.height - shown.height) / 2).toInt()),
            dstSize = shown,
            filterQuality = FilterQuality.Low,
        )
    }
}

@Composable
private fun EditScreen(model: CameraViewModel, state: UiState) {
    val edit = state.edit ?: return
    val painting = edit.area != null && edit.tool != AreaTool.NONE
    ScreenLayout(
        picture = { modifier ->
            Picture(model, editing = true, painting = painting, hint = painting && edit.area?.isEmpty() == true, modifier = modifier)
        },
        top = {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WideButton(R.string.cancel, model::cancelEdit, primary = false)
                Spacer(Modifier.weight(1f))
                WideButton(R.string.done, model::finishEdit, enabled = !state.busy)
            }
        },
        bottom = {
            SettingsTray(model, edit.settings, edit)
            EffectStrip(model, edit.settings.effect, Modifier.padding(top = 4.dp, bottom = 12.dp))
        },
    )
}

/** The live preview or the picture being edited. While [painting], a finger paints the area. */
@Composable
private fun Picture(
    model: CameraViewModel,
    editing: Boolean,
    painting: Boolean,
    hint: Boolean,
    modifier: Modifier,
    onZoom: ((Float) -> Unit)? = null,
    onTap: ((Float, Float) -> Unit)? = null,
) {
    val picture by model.picture.collectAsStateWithLifecycle()
    val description = stringResource(if (editing) R.string.preview_still else R.string.preview_live)
    val bitmap = remember(picture) { picture?.image?.toBitmap()?.asImageBitmap() }
    val crisp = picture?.crisp == true
    // Where the picture was last drawn, so a finger can be turned into a spot on the picture.
    var shownAt by remember { mutableStateOf(Rect.Zero) }
    // Where the camera was last asked to focus, shown briefly as a square.
    var focusMark by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(focusMark) {
        if (focusMark != null) {
            delay(1200)
            focusMark = null
        }
    }
    val zoomNow by rememberUpdatedState(onZoom)
    val tapNow by rememberUpdatedState(onTap)
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(
            Modifier.fillMaxSize().semantics { contentDescription = description }.then(
                if (!painting) Modifier
                    .pointerInput(Unit) { detectTransformGestures { _, _, zoom, _ -> if (zoom != 1f) zoomNow?.invoke(zoom) } }
                    .pointerInput(Unit) {
                        detectTapGestures { p ->
                            val tap = tapNow ?: return@detectTapGestures
                            if (!shownAt.contains(p)) return@detectTapGestures
                            focusMark = p
                            tap((p.x - shownAt.left) / shownAt.width, (p.y - shownAt.top) / shownAt.height)
                        }
                    }
                else Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun spot(p: Offset) = Offset((p.x - shownAt.left) / shownAt.width, (p.y - shownAt.top) / shownAt.height)
                        var last = spot(down.position)
                        model.paint(last.x, last.y, last.x, last.y)
                        down.consume()
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val next = spot(change.position)
                            model.paint(last.x, last.y, next.x, next.y)
                            last = next
                            change.consume()
                        }
                    }
                },
            ),
        ) {
            val image = bitmap ?: return@Canvas
            val fit = minOf(size.width / image.width, size.height / image.height)
            // Sharp pixel art keeps a whole-number zoom so every pixel is the same size.
            val zoom = if (crisp && fit >= 1f) fit.toInt().toFloat() else fit
            val shown = IntSize((image.width * zoom).toInt(), (image.height * zoom).toInt())
            val at = IntOffset(((size.width - shown.width) / 2).toInt(), ((size.height - shown.height) / 2).toInt())
            shownAt = Rect(at.x.toFloat(), at.y.toFloat(), (at.x + shown.width).toFloat(), (at.y + shown.height).toFloat())
            drawImage(image, dstOffset = at, dstSize = shown, filterQuality = if (crisp) FilterQuality.None else FilterQuality.Low)
            focusMark?.let { mark ->
                val half = 36.dp.toPx()
                drawRect(Coral, Offset(mark.x - half, mark.y - half), androidx.compose.ui.geometry.Size(half * 2, half * 2), style = Stroke(3.dp.toPx()))
            }
        }
        if (hint) {
            Text(
                stringResource(R.string.area_hint),
                Modifier.align(Alignment.BottomCenter).padding(12.dp).background(Night.copy(alpha = 0.8f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelMedium,
                color = Cream,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PermissionScreen(onGranted: () -> Unit, onOpenPhoto: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    // Once Android stops showing the question, system settings is the only way left to allow it.
    var blocked by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onGranted() else blocked = activity?.cannotAskAgain() == true
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.permission_title),
            style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.permission_body),
            Modifier.widthIn(max = 420.dp).padding(top = 12.dp, bottom = 28.dp),
            style = MaterialTheme.typography.bodyLarge, color = Muted, textAlign = TextAlign.Center,
        )
        WideButton(
            if (blocked) R.string.permission_settings else R.string.permission_allow,
            onClick = {
                if (blocked) {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        ),
                    )
                } else {
                    request.launch(Manifest.permission.CAMERA)
                }
            },
            Modifier.widthIn(min = 260.dp),
        )
        Spacer(Modifier.size(8.dp))
        WideButton(R.string.open_photo, onOpenPhoto, Modifier.widthIn(min = 260.dp), primary = false)
    }
}

@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

private fun Activity.cannotAskAgain() = !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)

private fun shareIntent(uri: Uri): Intent = Intent.createChooser(
    Intent(Intent.ACTION_SEND).apply {
        type = "image/*"
        putExtra(Intent.EXTRA_STREAM, uri)
        // The clip is what gives the share sheet permission to show a thumbnail.
        clipData = ClipData.newRawUri(null, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    },
    null,
)
