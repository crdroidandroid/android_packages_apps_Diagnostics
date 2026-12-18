/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.ui.screens.tests

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.crdroid.diagnostics.R

@Composable
fun PermissionGate(
    permissions: List<String>,
    @StringRes rationale: Int,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    fun allGranted() = permissions.all {
        context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }
    var granted by remember(permissions) { mutableStateOf(allGranted()) }
    var denied by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        granted = allGranted()
        denied = !granted
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = allGranted() }

    if (granted) {
        content()
        return
    }
    Text(stringResource(rationale), style = MaterialTheme.typography.bodyMedium)
    Button(
        onClick = { launcher.launch(permissions.toTypedArray()) },
        shapes = ButtonDefaults.shapes()
    ) {
        Text(stringResource(R.string.diagnostics_tests_grant))
    }
    if (denied) {
        OutlinedButton(
            onClick = {
                context.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null)
                    )
                )
            },
            shapes = ButtonDefaults.shapes()
        ) {
            Text(stringResource(R.string.diagnostics_tests_app_settings))
        }
    }
}

@Composable
internal fun SettingsButton(action: String, @StringRes label: Int) {
    val context = LocalContext.current
    OutlinedButton(
        onClick = {
            runCatching {
                context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        },
        shapes = ButtonDefaults.shapes()
    ) {
        Text(stringResource(label))
    }
}

@Composable
internal fun SignalBar(fraction: Float) {
    LinearProgressIndicator(
        progress = { fraction.coerceIn(0f, 1f) },
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(MaterialTheme.shapes.extraSmall),
        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    )
}
