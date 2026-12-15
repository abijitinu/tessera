// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.extensions.ExtensionMode
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ExecutionException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Manual camera settings. Null means the camera decides. */
data class Pro(
    /** Exposure compensation, in the camera's own steps. */
    val ev: Int = 0,
    val iso: Int? = null,
    /** Shutter speed in nanoseconds. */
    val shutter: Long? = null,
    /** Focus distance in dioptres: 0 is infinity, larger is closer. */
    val focus: Float? = null,
    /** A Camera2 white balance mode, other than auto. */
    val whiteBalance: Int? = null,
) {
    val manualExposure: Boolean get() = iso != null || shutter != null
    val anyManual: Boolean get() = ev != 0 || manualExposure || focus != null || whiteBalance != null
}

/** What the camera in use lets an app control. Empty lists and ranges mean not available. */
data class ProLimits(
    val evSteps: IntRange = 0..0,
    /** How many EV one step is. */
    val evStep: Float = 1f,
    val isoRange: IntRange? = null,
    val shutterRange: LongRange? = null,
    /** The closest focus in dioptres, or 0 if the lens has fixed focus. */
    val closestFocus: Float = 0f,
    val whiteBalances: List<Int> = emptyList(),
) {
    val hasEv: Boolean get() = evSteps.first < evSteps.last

    companion object {
        @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
        fun of(camera: Camera): ProLimits {
            val info = Camera2CameraInfo.from(camera.cameraInfo)
            val exposure = camera.cameraInfo.exposureState
            val manual = info.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                ?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) == true
            val iso = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            val time = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            val afModes = info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
            val closest = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            val awb = info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
            return ProLimits(
                evSteps = if (exposure.isExposureCompensationSupported) {
                    exposure.exposureCompensationRange.lower..exposure.exposureCompensationRange.upper
                } else 0..0,
                evStep = exposure.exposureCompensationStep.toFloat().takeIf { it > 0f } ?: 1f,
                isoRange = if (manual && iso != null) iso.lower..iso.upper else null,
                shutterRange = if (manual && time != null) time.lower..time.upper else null,
                closestFocus = if (afModes?.contains(CameraMetadata.CONTROL_AF_MODE_OFF) == true) closest else 0f,
                whiteBalances = awb?.filter { it in WHITE_BALANCES }.orEmpty(),
            )
        }

        /** White balance presets worth offering, warmest light first. */
        val WHITE_BALANCES = listOf(
            CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT,
            CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT,
            CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT,
            CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
            CameraMetadata.CONTROL_AWB_MODE_SHADE,
            CameraMetadata.CONTROL_AWB_MODE_TWILIGHT,
        )

        /** Standard ISO stops. */
        val ISO_STOPS = listOf(50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400)

        /** Standard shutter speeds, as fractions of a second (negative) or whole seconds. */
        val SHUTTER_STOPS: List<Long> = listOf(8000, 4000, 2000, 1000, 500, 250, 125, 60, 30, 15, 8, 4, 2)
            .map { 1_000_000_000L / it } + listOf(1_000_000_000L, 2_000_000_000L, 4_000_000_000L)

        /** Focus distances in metres, far to near. */
        val FOCUS_METRES = listOf(5f, 2f, 1f, 0.5f, 0.3f, 0.2f, 0.12f, 0.08f)

        /** Phone maker modes Tessera can ask for, when the phone offers them to apps. */
        val MODES = listOf(ExtensionMode.NIGHT, ExtensionMode.HDR, ExtensionMode.BOKEH, ExtensionMode.AUTO)
    }
}

/** Sends [pro] to the camera. Exposure compensation goes through CameraX; the rest straight to Camera2. */
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
fun applyPro(camera: Camera, pro: Pro, limits: ProLimits, auto: Pair<Int, Long>?) {
    if (limits.hasEv) camera.cameraControl.setExposureCompensationIndex(pro.ev.coerceIn(limits.evSteps))
    val options = CaptureRequestOptions.Builder()
    if (pro.manualExposure && limits.isoRange != null && limits.shutterRange != null) {
        // With auto exposure off both must be given, so the unset one keeps what auto last chose.
        val iso = (pro.iso ?: auto?.first ?: 400).coerceIn(limits.isoRange)
        val shutter = (pro.shutter ?: auto?.second ?: 16_666_666L).coerceIn(limits.shutterRange)
        options.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
        options.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
        options.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, shutter)
    }
    if (pro.focus != null && limits.closestFocus > 0f) {
        options.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
        options.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, pro.focus.coerceIn(0f, limits.closestFocus))
    }
    if (pro.whiteBalance != null && pro.whiteBalance in limits.whiteBalances) {
        options.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, pro.whiteBalance)
    }
    Camera2CameraControl.from(camera.cameraControl).setCaptureRequestOptions(options.build())
}

/** "1/250" for fractions of a second, "2s" for longer. */
fun shutterLabel(nanos: Long): String =
    if (nanos >= 1_000_000_000L) "${nanos / 1_000_000_000L}s" else "1/${(1_000_000_000.0 / nanos).let { kotlin.math.round(it).toLong() }}"

/** Waits for a Guava future without blocking. */
suspend fun <T> ListenableFuture<T>.awaitResult(): T = suspendCancellableCoroutine { done ->
    addListener({
        try {
            done.resume(get())
        } catch (e: ExecutionException) {
            done.resumeWithException(e.cause ?: e)
        }
    }, Runnable::run)
    done.invokeOnCancellation { cancel(false) }
}
