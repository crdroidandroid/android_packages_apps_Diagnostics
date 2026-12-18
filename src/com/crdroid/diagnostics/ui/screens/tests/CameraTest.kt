/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.ui.screens.tests

import android.Manifest
import android.annotation.SuppressLint
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.crdroid.diagnostics.R
import com.crdroid.diagnostics.ui.components.StatCard
import com.crdroid.diagnostics.ui.components.StatRow
import java.util.concurrent.Executor

private const val MAX_PREVIEW_WIDTH = 1920
private const val MAX_PREVIEW_HEIGHT = 1080

private data class CameraEntry(
    val id: String,
    val facing: Int?,
    val characteristics: CameraCharacteristics
)

@Composable
fun CameraTest() {
    PermissionGate(
        listOf(Manifest.permission.CAMERA),
        R.string.diagnostics_test_camera_permission
    ) {
        CameraPreview()
    }
}

@Composable
private fun CameraPreview() {
    val context = LocalContext.current
    val manager = remember { context.getSystemService(CameraManager::class.java) }
    val cameras = remember {
        runCatching {
            manager.cameraIdList.map { id ->
                val chars = manager.getCameraCharacteristics(id)
                CameraEntry(id, chars.get(CameraCharacteristics.LENS_FACING), chars)
            }
        }.getOrDefault(emptyList())
    }
    if (cameras.isEmpty()) return

    var selected by remember { mutableIntStateOf(0) }
    var surfaceTexture by remember { mutableStateOf<SurfaceTexture?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val camera = cameras[selected.coerceIn(0, cameras.lastIndex)]
    val previewSize = remember(camera.id) { previewSize(camera.characteristics) }
    val sensorOrientation =
        camera.characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
    val displayRotation = LocalView.current.display?.rotation ?: Surface.ROTATION_0
    val displayQuarterTurned =
        displayRotation == Surface.ROTATION_90 || displayRotation == Surface.ROTATION_270
    val swapped = (sensorOrientation % 180 != 0) != displayQuarterTurned
    val aspect = if (swapped) {
        previewSize.height.toFloat() / previewSize.width
    } else {
        previewSize.width.toFloat() / previewSize.height
    }

    LifecycleResumeEffect(camera.id, surfaceTexture) {
        val texture = surfaceTexture
        var closed = false
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        var surface: Surface? = null
        if (texture != null) {
            texture.setDefaultBufferSize(previewSize.width, previewSize.height)
            val target = Surface(texture).also { surface = it }
            val handler = Handler(Looper.getMainLooper())
            val executor = Executor { handler.post(it) }
            openCamera(manager, camera.id, handler, object : CameraDevice.StateCallback() {
                override fun onOpened(opened: CameraDevice) {
                    if (closed) {
                        opened.close()
                        return
                    }
                    device = opened
                    val config = SessionConfiguration(
                        SessionConfiguration.SESSION_REGULAR,
                        listOf(OutputConfiguration(target)),
                        executor,
                        object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(configured: CameraCaptureSession) {
                                if (closed) {
                                    configured.close()
                                    return
                                }
                                session = configured
                                runCatching {
                                    val request = opened
                                        .createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                        .apply {
                                            addTarget(target)
                                            set(
                                                CaptureRequest.CONTROL_MODE,
                                                CameraMetadata.CONTROL_MODE_AUTO
                                            )
                                        }
                                        .build()
                                    configured.setRepeatingRequest(request, null, handler)
                                    error = null
                                }.onFailure { error = it.message }
                            }

                            override fun onConfigureFailed(failed: CameraCaptureSession) {
                                error = context.getString(R.string.diagnostics_test_camera_failed)
                            }
                        }
                    )
                    runCatching { opened.createCaptureSession(config) }
                        .onFailure { error = it.message }
                }

                override fun onDisconnected(disconnected: CameraDevice) {
                    disconnected.close()
                    error = context.getString(R.string.diagnostics_test_camera_disconnected)
                }

                override fun onError(failed: CameraDevice, code: Int) {
                    failed.close()
                    error = context.getString(R.string.diagnostics_test_camera_error, code)
                }
            }) { error = it }
        }
        onPauseOrDispose {
            closed = true
            session?.close()
            device?.close()
            surface?.release()
        }
    }

    if (cameras.size > 1) {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            cameras.forEachIndexed { index, entry ->
                SegmentedButton(
                    selected = index == selected,
                    onClick = { selected = index },
                    shape = SegmentedButtonDefaults.itemShape(index, cameras.size)
                ) {
                    Text(cameraLabel(entry), maxLines = 1)
                }
            }
        }
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(
                        texture: SurfaceTexture,
                        width: Int,
                        height: Int
                    ) {
                        surfaceTexture = texture
                    }

                    override fun onSurfaceTextureSizeChanged(
                        texture: SurfaceTexture,
                        width: Int,
                        height: Int
                    ) = Unit

                    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                        surfaceTexture = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                }
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspect)
            .clip(MaterialTheme.shapes.extraLarge)
    )
    Text(
        error ?: stringResource(R.string.diagnostics_test_camera_not_saved),
        style = MaterialTheme.typography.bodySmall,
        color = if (error != null) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    )
    CameraDetails(camera.characteristics, previewSize)
}

@SuppressLint("MissingPermission")
private fun openCamera(
    manager: CameraManager,
    id: String,
    handler: Handler,
    callback: CameraDevice.StateCallback,
    onError: (String?) -> Unit
) {
    runCatching { manager.openCamera(id, callback, handler) }
        .onFailure { onError(it.message) }
}

private fun previewSize(chars: CameraCharacteristics): Size =
    chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        ?.getOutputSizes(SurfaceTexture::class.java)
        ?.filter {
            maxOf(it.width, it.height) <= MAX_PREVIEW_WIDTH &&
                minOf(it.width, it.height) <= MAX_PREVIEW_HEIGHT
        }
        ?.maxByOrNull { it.width.toLong() * it.height }
        ?: Size(640, 480)

@Composable
private fun cameraLabel(entry: CameraEntry): String = stringResource(
    when (entry.facing) {
        CameraMetadata.LENS_FACING_FRONT -> R.string.diagnostics_test_camera_front
        CameraMetadata.LENS_FACING_BACK -> R.string.diagnostics_test_camera_back
        else -> R.string.diagnostics_test_camera_external
    },
    entry.id
)

@Composable
private fun CameraDetails(chars: CameraCharacteristics, preview: Size) {
    StatCard(stringResource(R.string.diagnostics_test_camera_details)) {
        chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)?.let { size ->
            StatRow(
                stringResource(R.string.diagnostics_test_camera_resolution),
                "%.1f MP · %d × %d".format(
                    size.width.toLong() * size.height / 1_000_000f,
                    size.width,
                    size.height
                )
            )
        }
        chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.takeIf { it.isNotEmpty() }
            ?.let { lengths ->
                StatRow(
                    stringResource(R.string.diagnostics_test_camera_focal_length),
                    lengths.joinToString { "%.2f mm".format(it) }
                )
            }
        chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)
            ?.takeIf { it.isNotEmpty() }
            ?.let { apertures ->
                StatRow(
                    stringResource(R.string.diagnostics_test_camera_aperture),
                    apertures.joinToString { "f/%.1f".format(it) }
                )
            }
        StatRow(
            stringResource(R.string.diagnostics_test_camera_autofocus),
            yesNo((chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f) > 0f)
        )
        StatRow(
            stringResource(R.string.diagnostics_test_camera_ois),
            yesNo(
                chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
                    ?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true
            )
        )
        StatRow(
            stringResource(R.string.diagnostics_test_camera_flash),
            yesNo(chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true)
        )
        chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { range ->
            StatRow(
                stringResource(R.string.diagnostics_test_camera_zoom),
                "%.1f× – %.1f×".format(range.lower, range.upper)
            )
        }
        StatRow(
            stringResource(R.string.diagnostics_test_camera_level),
            when (chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "Legacy"
                CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "Limited"
                CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "Full"
                CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "Level 3"
                CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "External"
                else -> "—"
            }
        )
        StatRow(
            stringResource(R.string.diagnostics_test_camera_preview),
            "${preview.width} × ${preview.height}"
        )
    }
}
