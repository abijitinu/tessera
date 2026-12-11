// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.dotshot.ui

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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.abijitinu.dotshot.CameraFeed
import io.github.abijitinu.dotshot.CameraViewModel
import io.github.abijitinu.dotshot.PictureStore
import io.github.abijitinu.dotshot.R
import io.github.abijitinu.dotshot.UiEvent
import io.github.abijitinu.dotshot.UiState
import io.github.abijitinu.dotshot.engine.PixelEngine
import io.github.abijitinu.dotshot.toBitmap

@Composable
fun DotshotApp(model: CameraViewModel) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var camera by remember { mutableStateOf<Camera?>(null) }

    fun hasPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var allowed by remember { mutableStateOf(hasPermission()) }
    // Permission can also be granted or removed in system settings while the app is in the background.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = hasPermission() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.openPhoto(uri)
    }
    val openPhoto = {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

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

    BackHandler(enabled = state.still) { model.backToCamera() }

    Box(Modifier.fillMaxSize().background(Night).safeDrawingPadding()) {
        if (!allowed && !state.still) {
            PermissionScreen(onGranted = { allowed = true }, onOpenPhoto = openPhoto)
        } else {
            if (!state.still) {
                CameraFeed(model, state.frontCamera) { camera = it }
                KeepScreenOn()
            }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                if (maxWidth > maxHeight) {
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        Picture(model, state.still, Modifier.weight(1f).fillMaxHeight())
                        Column(
                            Modifier.width(360.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.Center,
                        ) { Panel(model, state, camera, openPhoto) }
                    }
                } else {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Picture(model, state.still, Modifier.weight(1f).fillMaxWidth())
                        Column(Modifier.widthIn(max = 560.dp)) { Panel(model, state, camera, openPhoto) }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter))
    }
}

@Composable
private fun Panel(model: CameraViewModel, state: UiState, camera: Camera?, openPhoto: () -> Unit) {
    SettingsTray(state.settings, model::updateSettings)
    if (state.still) StillActions(model, state) else LiveActions(model, camera, openPhoto)
}

@Composable
private fun Picture(model: CameraViewModel, still: Boolean, modifier: Modifier) {
    val picture by model.picture.collectAsStateWithLifecycle()
    val description = stringResource(if (still) R.string.preview_still else R.string.preview_live)
    val bitmap = remember(picture) { picture?.toBitmap()?.asImageBitmap() }
    Canvas(modifier.semantics { contentDescription = description }) {
        val image = bitmap ?: return@Canvas
        // Whole-number zoom keeps every pixel the same size. Only shrink when there is no room.
        val fit = minOf(size.width / image.width, size.height / image.height)
        val zoom = if (fit >= 1f) fit.toInt().toFloat() else fit
        val shown = IntSize((image.width * zoom).toInt(), (image.height * zoom).toInt())
        drawImage(
            image,
            dstOffset = IntOffset(((size.width - shown.width) / 2).toInt(), ((size.height - shown.height) / 2).toInt()),
            dstSize = shown,
            filterQuality = FilterQuality.None,
        )
    }
}

@Composable
private fun LiveActions(model: CameraViewModel, camera: Camera?, openPhoto: () -> Unit) {
    val hasLight = camera?.cameraInfo?.hasFlashUnit() == true
    var lightOn by remember(camera) { mutableStateOf(camera?.cameraInfo?.torchState?.value == TorchState.ON) }
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f)) { IconButton(PixelIcon.PHOTO, R.string.open_photo, openPhoto) }
        Shutter(model::capture)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
            if (hasLight) {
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
            IconButton(PixelIcon.FLIP, R.string.switch_camera, model::switchCamera)
        }
    }
}

@Composable
private fun StillActions(model: CameraViewModel, state: UiState) {
    val (w, h) = PixelEngine.gridSize(state.settings.shape, state.settings.size)
    val factor = PixelEngine.enlargeFactor(w, h)
    Column(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Option(
                stringResource(R.string.export_large, w * factor, h * factor),
                !state.actualSize, { model.setActualSize(false) }, Modifier.weight(1f),
            )
            Option(
                stringResource(R.string.export_actual, w, h),
                state.actualSize, { model.setActualSize(true) }, Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconButton(PixelIcon.BACK, R.string.back_to_camera, model::backToCamera)
            WideButton(
                R.string.save, model::save, Modifier.weight(1f), PixelIcon.SAVE, enabled = !state.busy,
            )
            IconButton(PixelIcon.SHARE, R.string.share, model::share)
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
        type = PictureStore.MIME
        putExtra(Intent.EXTRA_STREAM, uri)
        // The clip is what gives the share sheet permission to show a thumbnail.
        clipData = ClipData.newRawUri(null, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    },
    null,
)
