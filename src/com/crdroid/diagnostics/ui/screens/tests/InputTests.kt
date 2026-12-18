/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.ui.screens.tests

import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.view.KeyEvent
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.crdroid.diagnostics.R
import com.crdroid.diagnostics.data.BatteryCollector
import com.crdroid.diagnostics.data.BatterySnapshot
import com.crdroid.diagnostics.data.HardwareTestSupport
import com.crdroid.diagnostics.data.KeyCapture
import com.crdroid.diagnostics.ui.components.StatCard
import com.crdroid.diagnostics.ui.components.StatRow
import com.crdroid.diagnostics.ui.screens.findActivity
import com.crdroid.diagnostics.util.LaunchedActiveEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private const val UNPLUGGED = "Unplugged"

@Composable
internal fun CheckRow(label: String, detected: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(14.dp)
                .then(
                    if (detected) {
                        Modifier.background(colors.primary, CircleShape)
                    } else {
                        Modifier.border(2.dp, colors.outline, CircleShape)
                    }
                )
        )
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(
            stringResource(
                if (detected) R.string.diagnostics_tests_detected
                else R.string.diagnostics_tests_waiting
            ),
            style = MaterialTheme.typography.labelLarge,
            color = if (detected) colors.primary else colors.onSurfaceVariant
        )
    }
}

@Composable
internal fun yesNo(value: Boolean): String =
    stringResource(if (value) R.string.diagnostics_tests_yes else R.string.diagnostics_tests_no)

@Composable
fun ButtonsTest() {
    val seen = remember { mutableStateListOf<Int>() }
    var last by remember { mutableStateOf<Int?>(null) }

    DisposableEffect(Unit) {
        KeyCapture.active = true
        onDispose { KeyCapture.active = false }
    }
    LaunchedEffect(Unit) {
        KeyCapture.keys.collect { code ->
            last = code
            if (code !in seen) seen.add(code)
        }
    }

    StatCard(stringResource(R.string.diagnostics_test_buttons_keys)) {
        CheckRow(
            stringResource(R.string.diagnostics_test_buttons_volume_up),
            KeyEvent.KEYCODE_VOLUME_UP in seen
        )
        CheckRow(
            stringResource(R.string.diagnostics_test_buttons_volume_down),
            KeyEvent.KEYCODE_VOLUME_DOWN in seen
        )
        seen.filter { it != KeyEvent.KEYCODE_VOLUME_UP && it != KeyEvent.KEYCODE_VOLUME_DOWN }
            .forEach { CheckRow(keyName(it), true) }
    }
    Text(
        last?.let { stringResource(R.string.diagnostics_test_buttons_last, keyName(it)) }
            ?: stringResource(R.string.diagnostics_test_buttons_waiting),
        style = MaterialTheme.typography.titleMedium
    )
}

private fun keyName(code: Int): String =
    KeyEvent.keyCodeToString(code)
        .removePrefix("KEYCODE_")
        .replace('_', ' ')
        .lowercase()
        .replaceFirstChar { it.uppercase() }

private data class VibrationPattern(@StringRes val label: Int, val effect: VibrationEffect)

@Composable
fun VibrationTest() {
    val context = LocalContext.current
    val vibrator = remember {
        context.getSystemService(VibratorManager::class.java).defaultVibrator
    }
    val patterns = remember(vibrator) {
        buildList {
            add(VibrationPattern(
                R.string.diagnostics_test_vibration_click,
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            ))
            add(VibrationPattern(
                R.string.diagnostics_test_vibration_heavy_click,
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
            ))
            add(VibrationPattern(
                R.string.diagnostics_test_vibration_double_click,
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
            ))
            add(VibrationPattern(
                R.string.diagnostics_test_vibration_tick,
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            ))
            add(VibrationPattern(
                R.string.diagnostics_test_vibration_long,
                VibrationEffect.createOneShot(800, VibrationEffect.DEFAULT_AMPLITUDE)
            ))
            if (vibrator.hasAmplitudeControl()) {
                val steps = 20
                add(VibrationPattern(
                    R.string.diagnostics_test_vibration_ramp,
                    VibrationEffect.createWaveform(
                        LongArray(steps) { 50L },
                        IntArray(steps) { (it + 1) * 255 / steps },
                        -1
                    )
                ))
            }
            if (vibrator.areAllPrimitivesSupported(
                    VibrationEffect.Composition.PRIMITIVE_SLOW_RISE,
                    VibrationEffect.Composition.PRIMITIVE_QUICK_FALL
                )
            ) {
                add(VibrationPattern(
                    R.string.diagnostics_test_vibration_rise_fall,
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_SLOW_RISE)
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_FALL)
                        .compose()
                ))
            }
        }
    }
    val attributes = remember {
        VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM)
    }

    DisposableEffect(vibrator) { onDispose { vibrator.cancel() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { vibrator.cancel() }

    StatCard(stringResource(R.string.diagnostics_test_vibration_motor)) {
        StatRow(
            stringResource(R.string.diagnostics_test_vibration_amplitude),
            yesNo(vibrator.hasAmplitudeControl())
        )
        val resonant = vibrator.resonantFrequency
        if (!resonant.isNaN()) {
            StatRow(
                stringResource(R.string.diagnostics_test_vibration_resonant),
                "%.0f Hz".format(resonant)
            )
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        patterns.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { pattern ->
                    OutlinedButton(
                        onClick = { vibrator.vibrate(pattern.effect, attributes) },
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(pattern.label))
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun FlashlightTest() {
    val context = LocalContext.current
    val manager = remember { context.getSystemService(CameraManager::class.java) }
    val cameraId = remember { HardwareTestSupport.flashCameraId(context) } ?: return
    val characteristics = remember(cameraId) {
        runCatching { manager.getCameraCharacteristics(cameraId) }.getOrNull()
    }
    val maxLevel = characteristics
        ?.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
    var on by remember { mutableStateOf(false) }
    var owned by remember { mutableStateOf(false) }
    var level by remember {
        mutableIntStateOf(
            characteristics?.get(CameraCharacteristics.FLASH_INFO_STRENGTH_DEFAULT_LEVEL) ?: 1
        )
    }
    var error by remember { mutableStateOf<String?>(null) }

    fun setTorch(enabled: Boolean) {
        runCatching {
            if (enabled && maxLevel > 1) {
                manager.turnOnTorchWithStrengthLevel(cameraId, level.coerceIn(1, maxLevel))
            } else {
                manager.setTorchMode(cameraId, enabled)
            }
            owned = enabled
            error = null
        }.onFailure { error = it.message }
    }

    DisposableEffect(cameraId) {
        val callback = object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(id: String, enabled: Boolean) {
                if (id == cameraId) on = enabled
            }

            override fun onTorchStrengthLevelChanged(id: String, newStrengthLevel: Int) {
                if (id == cameraId) level = newStrengthLevel
            }
        }
        manager.registerTorchCallback(callback, Handler(Looper.getMainLooper()))
        onDispose {
            manager.unregisterTorchCallback(callback)
            if (owned) runCatching { manager.setTorchMode(cameraId, false) }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { if (owned) setTorch(false) }

    Text(
        stringResource(
            if (on) R.string.diagnostics_test_flashlight_on
            else R.string.diagnostics_test_flashlight_off
        ),
        style = MaterialTheme.typography.displaySmallEmphasized,
        color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    )
    Button(onClick = { setTorch(!on) }, shapes = ButtonDefaults.shapes()) {
        Text(
            stringResource(
                if (on) R.string.diagnostics_test_flashlight_turn_off
                else R.string.diagnostics_test_flashlight_turn_on
            )
        )
    }
    if (maxLevel > 1) {
        StatCard(stringResource(R.string.diagnostics_test_flashlight_strength)) {
            Text(
                stringResource(R.string.diagnostics_test_flashlight_level, level, maxLevel),
                style = MaterialTheme.typography.bodyMedium
            )
            Slider(
                value = level.toFloat(),
                onValueChange = { level = it.roundToInt().coerceIn(1, maxLevel) },
                onValueChangeFinished = { if (on) setTorch(true) },
                valueRange = 1f..maxLevel.toFloat(),
                steps = (maxLevel - 2).coerceAtLeast(0)
            )
        }
    }
    error?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
fun ChargingTest() {
    val context = LocalContext.current
    var battery by remember { mutableStateOf<BatterySnapshot?>(null) }
    var connected by remember { mutableStateOf(false) }
    var disconnected by remember { mutableStateOf(false) }
    var previous by remember { mutableStateOf<String?>(null) }

    LaunchedActiveEffect {
        while (true) {
            val snapshot = withContext(Dispatchers.IO) { BatteryCollector.collect(context) }
            previous?.let { before ->
                if (before == UNPLUGGED && snapshot.plugged != UNPLUGGED) connected = true
                if (before != UNPLUGGED && snapshot.plugged == UNPLUGGED) disconnected = true
            }
            previous = snapshot.plugged
            battery = snapshot
            delay(1000)
        }
    }

    StatCard(stringResource(R.string.diagnostics_test_charging_events)) {
        CheckRow(stringResource(R.string.diagnostics_test_charging_connected), connected)
        CheckRow(stringResource(R.string.diagnostics_test_charging_disconnected), disconnected)
    }
    battery?.let { b ->
        StatCard(stringResource(R.string.diagnostics_test_charging_live)) {
            StatRow(stringResource(R.string.diagnostics_test_charging_source), b.plugged)
            StatRow(stringResource(R.string.diagnostics_test_charging_status), b.status)
            StatRow(stringResource(R.string.diagnostics_test_charging_level), "${b.levelPercent}%")
            StatRow(stringResource(R.string.diagnostics_test_charging_current), "${b.currentNowMa} mA")
            StatRow(stringResource(R.string.diagnostics_test_charging_voltage), "%.2f V".format(b.voltageV))
            StatRow(
                stringResource(R.string.diagnostics_test_charging_power),
                "%.2f W".format(abs(b.currentNowMa) * b.voltageV / 1000f)
            )
            StatRow(
                stringResource(R.string.diagnostics_test_charging_temperature),
                "%.1f °C".format(b.temperatureC)
            )
        }
    }
}

@Composable
fun BiometricTest() {
    val context = LocalContext.current
    val activity = context.findActivity() ?: return
    val pm = context.packageManager
    val status = remember {
        context.getSystemService(BiometricManager::class.java)
            .canAuthenticate(Authenticators.BIOMETRIC_WEAK)
    }
    var signal by remember { mutableStateOf<CancellationSignal?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var success by remember { mutableStateOf(false) }
    val title = stringResource(R.string.diagnostics_test_biometric)
    val cancel = stringResource(android.R.string.cancel)
    val succeeded = stringResource(R.string.diagnostics_test_biometric_success)

    DisposableEffect(Unit) { onDispose { signal?.cancel() } }

    StatCard(stringResource(R.string.diagnostics_test_biometric_hardware)) {
        StatRow(
            stringResource(R.string.diagnostics_test_biometric_fingerprint),
            yesNo(pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT))
        )
        StatRow(
            stringResource(R.string.diagnostics_test_biometric_face),
            yesNo(pm.hasSystemFeature(PackageManager.FEATURE_FACE))
        )
        StatRow(
            stringResource(R.string.diagnostics_test_biometric_status),
            stringResource(
                when (status) {
                    BiometricManager.BIOMETRIC_SUCCESS -> R.string.diagnostics_test_biometric_ready
                    BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
                        R.string.diagnostics_test_biometric_not_enrolled
                    else -> R.string.diagnostics_test_biometric_unavailable
                }
            )
        )
    }
    CheckRow(stringResource(R.string.diagnostics_test_biometric_authenticated), success)
    Button(
        onClick = {
            signal?.cancel()
            val cancellation = CancellationSignal()
            signal = cancellation
            val executor = context.mainExecutor
            BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setNegativeButton(cancel, executor) { _, _ -> }
                .setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK)
                .build()
                .authenticate(
                    cancellation,
                    executor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(
                            result: BiometricPrompt.AuthenticationResult
                        ) {
                            success = true
                            message = succeeded
                        }

                        override fun onAuthenticationError(code: Int, error: CharSequence) {
                            message = error.toString()
                        }
                    }
                )
        },
        enabled = status == BiometricManager.BIOMETRIC_SUCCESS,
        shapes = ButtonDefaults.shapes()
    ) {
        Text(stringResource(R.string.diagnostics_test_biometric_authenticate))
    }
    message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
}
