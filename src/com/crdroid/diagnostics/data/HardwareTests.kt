/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.data

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.VibratorManager
import android.view.KeyEvent
import androidx.annotation.StringRes
import com.crdroid.diagnostics.R
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class TestGroup(@StringRes val title: Int) {
    DISPLAY(R.string.diagnostics_tests_group_display),
    INPUT(R.string.diagnostics_tests_group_input),
    AUDIO(R.string.diagnostics_tests_group_audio),
    SENSORS(R.string.diagnostics_tests_group_sensors),
    CONNECTIVITY(R.string.diagnostics_tests_group_connectivity),
    OTHER(R.string.diagnostics_tests_group_other)
}

enum class HardwareTest(
    val group: TestGroup,
    @StringRes val title: Int,
    @StringRes val summary: Int,
    val fullscreen: Boolean = false,
    val sensorType: Int? = null
) {
    DISPLAY_COLORS(
        TestGroup.DISPLAY,
        R.string.diagnostics_test_display,
        R.string.diagnostics_test_display_summary,
        fullscreen = true
    ),
    MULTITOUCH(
        TestGroup.DISPLAY,
        R.string.diagnostics_test_multitouch,
        R.string.diagnostics_test_multitouch_summary,
        fullscreen = true
    ),
    BRIGHTNESS(
        TestGroup.DISPLAY,
        R.string.diagnostics_test_brightness,
        R.string.diagnostics_test_brightness_summary
    ),
    BUTTONS(
        TestGroup.INPUT,
        R.string.diagnostics_test_buttons,
        R.string.diagnostics_test_buttons_summary
    ),
    VIBRATION(
        TestGroup.INPUT,
        R.string.diagnostics_test_vibration,
        R.string.diagnostics_test_vibration_summary
    ),
    SPEAKERS(
        TestGroup.AUDIO,
        R.string.diagnostics_test_speakers,
        R.string.diagnostics_test_speakers_summary
    ),
    EARPIECE(
        TestGroup.AUDIO,
        R.string.diagnostics_test_earpiece,
        R.string.diagnostics_test_earpiece_summary
    ),
    MICROPHONE(
        TestGroup.AUDIO,
        R.string.diagnostics_test_microphone,
        R.string.diagnostics_test_microphone_summary
    ),
    HEADSET(
        TestGroup.AUDIO,
        R.string.diagnostics_test_headset,
        R.string.diagnostics_test_headset_summary
    ),
    ACCELEROMETER(
        TestGroup.SENSORS,
        R.string.diagnostics_test_accelerometer,
        R.string.diagnostics_test_sensor_summary,
        sensorType = Sensor.TYPE_ACCELEROMETER
    ),
    GYROSCOPE(
        TestGroup.SENSORS,
        R.string.diagnostics_test_gyroscope,
        R.string.diagnostics_test_sensor_summary,
        sensorType = Sensor.TYPE_GYROSCOPE
    ),
    LIGHT(
        TestGroup.SENSORS,
        R.string.diagnostics_test_light,
        R.string.diagnostics_test_light_summary,
        sensorType = Sensor.TYPE_LIGHT
    ),
    PROXIMITY(
        TestGroup.SENSORS,
        R.string.diagnostics_test_proximity,
        R.string.diagnostics_test_proximity_summary,
        sensorType = Sensor.TYPE_PROXIMITY
    ),
    MAGNETIC_FIELD(
        TestGroup.SENSORS,
        R.string.diagnostics_test_magnetic,
        R.string.diagnostics_test_sensor_summary,
        sensorType = Sensor.TYPE_MAGNETIC_FIELD
    ),
    NETWORK(
        TestGroup.CONNECTIVITY,
        R.string.diagnostics_test_network,
        R.string.diagnostics_test_network_summary
    ),
    WIFI(
        TestGroup.CONNECTIVITY,
        R.string.diagnostics_test_wifi,
        R.string.diagnostics_test_wifi_summary
    ),
    BLUETOOTH(
        TestGroup.CONNECTIVITY,
        R.string.diagnostics_test_bluetooth,
        R.string.diagnostics_test_bluetooth_summary
    ),
    GPS(
        TestGroup.CONNECTIVITY,
        R.string.diagnostics_test_gps,
        R.string.diagnostics_test_gps_summary
    ),
    USB(
        TestGroup.CONNECTIVITY,
        R.string.diagnostics_test_usb,
        R.string.diagnostics_test_usb_summary
    ),
    CAMERA(
        TestGroup.OTHER,
        R.string.diagnostics_test_camera,
        R.string.diagnostics_test_camera_summary
    ),
    FLASHLIGHT(
        TestGroup.OTHER,
        R.string.diagnostics_test_flashlight,
        R.string.diagnostics_test_flashlight_summary
    ),
    CHARGING(
        TestGroup.OTHER,
        R.string.diagnostics_test_charging,
        R.string.diagnostics_test_charging_summary
    ),
    BIOMETRIC(
        TestGroup.OTHER,
        R.string.diagnostics_test_biometric,
        R.string.diagnostics_test_biometric_summary
    )
}

enum class TestResult { PASSED, FAILED }

object HardwareTestResults {

    private const val PREFS = "hardware_tests"

    private val state = MutableStateFlow<Map<HardwareTest, TestResult>>(emptyMap())

    @Volatile
    private var loaded = false

    fun results(context: Context): StateFlow<Map<HardwareTest, TestResult>> {
        load(context)
        return state.asStateFlow()
    }

    fun record(context: Context, test: HardwareTest, result: TestResult) {
        load(context)
        prefs(context).edit().putString(test.name, result.name).apply()
        state.update { it + (test to result) }
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
        state.value = emptyMap()
    }

    private fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val prefs = prefs(context)
            state.value = HardwareTest.entries.mapNotNull { test ->
                prefs.getString(test.name, null)
                    ?.let { value -> TestResult.entries.firstOrNull { it.name == value } }
                    ?.let { test to it }
            }.toMap()
            loaded = true
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

object HardwareTestSupport {

    fun isSupported(context: Context, test: HardwareTest): Boolean = runCatching {
        test.sensorType?.let { type ->
            return@runCatching context.getSystemService(SensorManager::class.java)
                .getDefaultSensor(type) != null
        }
        when (test) {
            HardwareTest.SPEAKERS -> hasOutput(context, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
            HardwareTest.EARPIECE -> hasOutput(context, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
            HardwareTest.MICROPHONE -> context.getSystemService(AudioManager::class.java)
                .getDevices(AudioManager.GET_DEVICES_INPUTS)
                .any { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
            HardwareTest.VIBRATION -> context.getSystemService(VibratorManager::class.java)
                .defaultVibrator.hasVibrator()
            HardwareTest.FLASHLIGHT -> flashCameraId(context) != null
            HardwareTest.CAMERA -> context.getSystemService(CameraManager::class.java)
                .cameraIdList.isNotEmpty()
            HardwareTest.WIFI ->
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI)
            HardwareTest.BLUETOOTH ->
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
            HardwareTest.GPS ->
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS)
            HardwareTest.BIOMETRIC -> context.packageManager.let { pm ->
                pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT) ||
                    pm.hasSystemFeature(PackageManager.FEATURE_FACE) ||
                    pm.hasSystemFeature(PackageManager.FEATURE_IRIS)
            }
            else -> true
        }
    }.getOrDefault(false)

    fun flashCameraId(context: Context): String? = runCatching {
        val manager = context.getSystemService(CameraManager::class.java)
        manager.cameraIdList.firstOrNull { id ->
            manager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    }.getOrNull()

    private fun hasOutput(context: Context, type: Int): Boolean =
        context.getSystemService(AudioManager::class.java)
            .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .any { it.type == type }
}

object KeyCapture {

    @Volatile
    var active = false

    private val pressed = MutableSharedFlow<Int>(extraBufferCapacity = 16)

    val keys: SharedFlow<Int> = pressed.asSharedFlow()

    fun handles(keyCode: Int): Boolean = active && keyCode != KeyEvent.KEYCODE_BACK

    fun emit(keyCode: Int) {
        pressed.tryEmit(keyCode)
    }
}
