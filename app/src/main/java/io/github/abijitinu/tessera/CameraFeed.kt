// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.Preview
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import java.util.concurrent.Executors

/**
 * Runs the camera for as long as this is on screen: small frames go to [model] for the live
 * effect, and a full-resolution still is taken when the shutter is pressed. [lens] picks among the
 * back cameras when a phone lists more than one. [mode] asks for one of the phone maker's modes
 * (night, HDR, portrait); when the phone can't send live frames in that mode, the plain camera goes
 * to [surface] instead and the effect is added after the shot.
 */
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
@Composable
fun CameraFeed(
    model: CameraViewModel,
    front: Boolean,
    lens: Int,
    mode: Int,
    surface: Preview.SurfaceProvider?,
    onCamera: (Camera?) -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val owner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) { onDispose { executor.shutdown() } }

    LaunchedEffect(owner, front, lens, mode, surface) {
        val rotation = view.display?.rotation ?: Surface.ROTATION_0
        // Both streams share the sensor's 4:3 shape, so the photo frames exactly what the preview showed.
        val fourByThree = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        val analysisBuilder = ImageAnalysis.Builder()
        // Each frame's result says what ISO and shutter speed auto exposure chose, for the pro readout.
        Camera2Interop.Extender(analysisBuilder).setSessionCaptureCallback(object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                model.onExposure(result.get(CaptureResult.SENSOR_SENSITIVITY), result.get(CaptureResult.SENSOR_EXPOSURE_TIME))
            }
        })
        val analysis = analysisBuilder
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(fourByThree)
                    .setResolutionStrategy(ResolutionStrategy(Size(960, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build(),
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setOutputImageRotationEnabled(true)
            .setTargetRotation(rotation)
            .build()
        val still = ImageCapture.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(fourByThree)
                    .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
                    .build(),
            )
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setTargetRotation(rotation)
            .build()
        analysis.setAnalyzer(executor, model::onFrame)
        val preview = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(fourByThree).build())
            .setTargetRotation(rotation)
            .build()
        preview.surfaceProvider = surface
        var provider: ProcessCameraProvider? = null
        try {
            provider = ProcessCameraProvider.awaitInstance(context)
            val backs = provider.availableCameraInfos.filter { it.lensFacing == CameraSelector.LENS_FACING_BACK }
            model.setLensCount(backs.size)
            val wanted = when {
                front -> CameraSelector.DEFAULT_FRONT_CAMERA
                lens in backs.indices -> backs[lens].cameraSelector
                else -> CameraSelector.DEFAULT_BACK_CAMERA
            }
            // Some devices have a single camera, so fall back to whichever exists.
            val base = if (provider.hasCamera(wanted)) wanted else CameraSelector.Builder().build()
            val extensions = try {
                ExtensionsManager.getInstanceAsync(context, provider).awaitResult()
            } catch (e: Exception) {
                Log.w("Tessera", "No phone maker modes", e)
                null
            }
            val modes = extensions?.let { m -> ProLimits.MODES.filter { m.isExtensionAvailable(base, it) } }.orEmpty()
            model.setModes(modes)
            val special = extensions != null && mode != ExtensionMode.NONE && mode in modes
            val selector = if (special) extensions.getExtensionEnabledCameraSelector(base, mode) else base
            val live = !special || extensions.isImageAnalysisSupported(selector, mode)
            model.setLiveEffect(live)
            provider.unbindAll()
            val camera = if (!live) {
                provider.bindToLifecycle(owner, selector, preview, still)
            } else {
                try {
                    provider.bindToLifecycle(owner, selector, analysis, still)
                } catch (e: IllegalArgumentException) {
                    // A camera that can't run both streams at once still gives a live picture.
                    Log.w("Tessera", "No full-size stills on this camera", e)
                    provider.unbindAll()
                    provider.bindToLifecycle(owner, selector, analysis)
                }
            }
            val canStill = provider.isBound(still)
            // The maker's modes do their own exposure, so manual controls only apply to the normal camera.
            model.attachCamera(camera, if (canStill) still else null, if (special) null else ProLimits.of(camera))
            onCamera(camera)
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Tessera", "Camera didn't start", e)
            model.report(R.string.camera_failed)
        } finally {
            analysis.clearAnalyzer()
            provider?.unbind(analysis, still, preview)
            model.attachCamera(null, null, null)
            onCamera(null)
        }
    }
}
