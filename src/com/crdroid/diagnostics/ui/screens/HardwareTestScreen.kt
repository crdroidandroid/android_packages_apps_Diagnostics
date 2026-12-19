/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.crdroid.diagnostics.R
import com.crdroid.diagnostics.data.HardwareTest
import com.crdroid.diagnostics.data.HardwareTestResults
import com.crdroid.diagnostics.data.TestResult
import com.crdroid.diagnostics.ui.screens.tests.BiometricTest
import com.crdroid.diagnostics.ui.screens.tests.BluetoothTest
import com.crdroid.diagnostics.ui.screens.tests.BrightnessTest
import com.crdroid.diagnostics.ui.screens.tests.ButtonsTest
import com.crdroid.diagnostics.ui.screens.tests.CameraTest
import com.crdroid.diagnostics.ui.screens.tests.ChargingTest
import com.crdroid.diagnostics.ui.screens.tests.DisplayColorSurface
import com.crdroid.diagnostics.ui.screens.tests.FlashlightTest
import com.crdroid.diagnostics.ui.screens.tests.FullscreenLauncher
import com.crdroid.diagnostics.ui.screens.tests.GpsTest
import com.crdroid.diagnostics.ui.screens.tests.HeadsetTest
import com.crdroid.diagnostics.ui.screens.tests.MicrophoneTest
import com.crdroid.diagnostics.ui.screens.tests.MultitouchSurface
import com.crdroid.diagnostics.ui.screens.tests.NetworkTest
import com.crdroid.diagnostics.ui.screens.tests.SensorTest
import com.crdroid.diagnostics.ui.screens.tests.ToneTest
import com.crdroid.diagnostics.ui.screens.tests.UsbTest
import com.crdroid.diagnostics.ui.screens.tests.VibrationTest
import com.crdroid.diagnostics.ui.screens.tests.WifiTest

@Composable
fun HardwareTestScreen(test: HardwareTest, onClose: () -> Unit) {
    val context = LocalContext.current
    val results by remember { HardwareTestResults.results(context) }.collectAsState()
    var immersive by remember(test) { mutableStateOf(false) }

    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    ImmersiveMode(immersive)
    BackHandler { if (immersive) immersive = false else onClose() }

    if (immersive) {
        when (test) {
            HardwareTest.DISPLAY_COLORS -> DisplayColorSurface(onFinished = { immersive = false })
            HardwareTest.MULTITOUCH -> MultitouchSurface()
            else -> Unit
        }
        return
    }

    val container = MaterialTheme.colorScheme.surfaceContainer
    Scaffold(
        containerColor = container,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(test.title)) },
                navigationIcon = {
                    IconButton(onClick = onClose, shapes = IconButtonDefaults.shapes()) {
                        Icon(
                            painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.diagnostics_tests_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = container,
                    scrolledContainerColor = container
                )
            )
        },
        bottomBar = {
            ResultBar(
                current = results[test],
                onResult = { result ->
                    HardwareTestResults.record(context, test, result)
                    onClose()
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                stringResource(test.summary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            when (test) {
                HardwareTest.DISPLAY_COLORS,
                HardwareTest.MULTITOUCH -> FullscreenLauncher(onStart = { immersive = true })
                HardwareTest.BRIGHTNESS -> BrightnessTest()
                HardwareTest.BUTTONS -> ButtonsTest()
                HardwareTest.VIBRATION -> VibrationTest()
                HardwareTest.SPEAKERS -> ToneTest(earpiece = false)
                HardwareTest.EARPIECE -> ToneTest(earpiece = true)
                HardwareTest.MICROPHONE -> MicrophoneTest()
                HardwareTest.HEADSET -> HeadsetTest()
                HardwareTest.ACCELEROMETER,
                HardwareTest.GYROSCOPE,
                HardwareTest.LIGHT,
                HardwareTest.PROXIMITY,
                HardwareTest.MAGNETIC_FIELD -> SensorTest(test)
                HardwareTest.NETWORK -> NetworkTest()
                HardwareTest.WIFI -> WifiTest()
                HardwareTest.BLUETOOTH -> BluetoothTest()
                HardwareTest.GPS -> GpsTest()
                HardwareTest.USB -> UsbTest()
                HardwareTest.CAMERA -> CameraTest()
                HardwareTest.FLASHLIGHT -> FlashlightTest()
                HardwareTest.CHARGING -> ChargingTest()
                HardwareTest.BIOMETRIC -> BiometricTest()
            }
        }
    }
}

@Composable
private fun ResultBar(current: TestResult?, onResult: (TestResult) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(
                stringResource(
                    when (current) {
                        TestResult.PASSED -> R.string.diagnostics_tests_last_passed
                        TestResult.FAILED -> R.string.diagnostics_tests_last_failed
                        null -> R.string.diagnostics_tests_record_hint
                    }
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { onResult(TestResult.FAILED) },
                    shapes = ButtonDefaults.shapes(),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.diagnostics_tests_mark_failed))
                }
                Button(
                    onClick = { onResult(TestResult.PASSED) },
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.diagnostics_tests_mark_passed))
                }
            }
        }
    }
}

@Composable
private fun ImmersiveMode(enabled: Boolean) {
    val activity = LocalContext.current.findActivity() ?: return
    DisposableEffect(enabled) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (enabled) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
