/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.ui.screens.tests

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.crdroid.diagnostics.R
import com.crdroid.diagnostics.data.HardwareTest
import com.crdroid.diagnostics.ui.components.StatCard
import com.crdroid.diagnostics.ui.components.StatRow
import kotlin.math.sqrt

private const val DARK_LUX = 5f
private const val BRIGHT_LUX = 500f
private const val ROTATION_RAD_S = 1.5f
private const val MOTION_DELTA = 3f

@Composable
fun SensorTest(test: HardwareTest) {
    val context = LocalContext.current
    val manager = remember { context.getSystemService(SensorManager::class.java) }
    val sensor = remember(test) { test.sensorType?.let { manager.getDefaultSensor(it) } } ?: return
    val unit = sensorUnit(sensor.type)

    var values by remember { mutableStateOf(FloatArray(0)) }
    var events by remember { mutableIntStateOf(0) }
    var minValue by remember { mutableFloatStateOf(Float.MAX_VALUE) }
    var maxValue by remember { mutableFloatStateOf(-Float.MAX_VALUE) }
    var near by remember { mutableStateOf(false) }
    var far by remember { mutableStateOf(false) }
    var moved by remember { mutableStateOf(false) }

    LifecycleResumeEffect(sensor) {
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val v = event.values.copyOf()
                val primary = when (sensor.type) {
                    Sensor.TYPE_LIGHT, Sensor.TYPE_PROXIMITY -> v.firstOrNull() ?: 0f
                    else -> magnitude(v)
                }
                minValue = minOf(minValue, primary)
                maxValue = maxOf(maxValue, primary)
                when (sensor.type) {
                    Sensor.TYPE_PROXIMITY -> {
                        if (primary < sensor.maximumRange) near = true else far = true
                    }
                    Sensor.TYPE_ACCELEROMETER ->
                        if (maxValue - minValue > MOTION_DELTA) moved = true
                    Sensor.TYPE_GYROSCOPE -> if (primary > ROTATION_RAD_S) moved = true
                    Sensor.TYPE_MAGNETIC_FIELD -> if (maxValue - minValue > 20f) moved = true
                }
                values = v
                events++
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onPauseOrDispose { manager.unregisterListener(listener) }
    }

    StatCard(stringResource(R.string.diagnostics_test_sensor_info)) {
        StatRow(stringResource(R.string.diagnostics_test_sensor_name), sensor.name)
        StatRow(stringResource(R.string.diagnostics_test_sensor_vendor), sensor.vendor)
        StatRow(
            stringResource(R.string.diagnostics_test_sensor_range),
            "%.2f %s".format(sensor.maximumRange, unit)
        )
        StatRow(
            stringResource(R.string.diagnostics_test_sensor_resolution),
            "%.4f %s".format(sensor.resolution, unit)
        )
        StatRow(
            stringResource(R.string.diagnostics_test_sensor_power),
            "%.2f mA".format(sensor.power)
        )
        StatRow(stringResource(R.string.diagnostics_test_sensor_events), events.toString())
    }

    when (sensor.type) {
        Sensor.TYPE_LIGHT -> {
            Text(
                "%.0f lx".format(values.firstOrNull() ?: 0f),
                style = MaterialTheme.typography.displaySmallEmphasized
            )
            CheckRow(stringResource(R.string.diagnostics_test_light_dark), minValue <= DARK_LUX)
            CheckRow(
                stringResource(R.string.diagnostics_test_light_bright),
                events > 0 && maxValue >= BRIGHT_LUX
            )
        }
        Sensor.TYPE_PROXIMITY -> {
            Text(
                stringResource(
                    if ((values.firstOrNull() ?: sensor.maximumRange) < sensor.maximumRange) {
                        R.string.diagnostics_test_proximity_near
                    } else {
                        R.string.diagnostics_test_proximity_far
                    }
                ),
                style = MaterialTheme.typography.displaySmallEmphasized
            )
            CheckRow(stringResource(R.string.diagnostics_test_proximity_near), near)
            CheckRow(stringResource(R.string.diagnostics_test_proximity_far), far)
        }
        else -> {
            StatCard(stringResource(R.string.diagnostics_test_sensor_live)) {
                listOf("X", "Y", "Z").forEachIndexed { index, axis ->
                    StatRow(axis, "%+.3f %s".format(values.getOrElse(index) { 0f }, unit))
                }
                StatRow(
                    stringResource(R.string.diagnostics_test_sensor_magnitude),
                    "%.3f %s".format(magnitude(values), unit)
                )
            }
            CheckRow(
                stringResource(
                    when (sensor.type) {
                        Sensor.TYPE_GYROSCOPE -> R.string.diagnostics_test_gyroscope_check
                        Sensor.TYPE_MAGNETIC_FIELD -> R.string.diagnostics_test_magnetic_check
                        else -> R.string.diagnostics_test_accelerometer_check
                    }
                ),
                moved
            )
        }
    }
}

private fun magnitude(values: FloatArray): Float {
    var sum = 0f
    for (i in 0 until minOf(3, values.size)) sum += values[i] * values[i]
    return sqrt(sum)
}

private fun sensorUnit(type: Int): String = when (type) {
    Sensor.TYPE_ACCELEROMETER -> "m/s²"
    Sensor.TYPE_GYROSCOPE -> "rad/s"
    Sensor.TYPE_MAGNETIC_FIELD -> "µT"
    Sensor.TYPE_LIGHT -> "lx"
    Sensor.TYPE_PROXIMITY -> "cm"
    else -> ""
}
