/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.ui.screens.tests

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbPortStatus
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.crdroid.diagnostics.R
import com.crdroid.diagnostics.ui.components.StatCard
import com.crdroid.diagnostics.ui.components.StatRow

private data class UsbPortState(val id: String, val status: UsbPortStatus?)

private data class UsbState(
    val ports: List<UsbPortState> = emptyList(),
    val devices: List<UsbDevice> = emptyList(),
    val functions: String? = null,
    val speedMbps: Int? = null,
    val connected: Boolean = false,
    val configured: Boolean = false
) {
    val cableConnected get() = connected || ports.any { it.status?.isConnected == true }
    val dataConnected get() = configured || devices.isNotEmpty()
}

@SuppressLint("MissingPermission")
@Composable
fun UsbTest() {
    val context = LocalContext.current
    val usb = remember { context.getSystemService(UsbManager::class.java) }
    var state by remember { mutableStateOf(UsbState()) }
    var connected by remember { mutableStateOf(false) }
    var configured by remember { mutableStateOf(false) }

    fun refresh() {
        state = UsbState(
            ports = runCatching { usb.ports.map { UsbPortState(it.id, it.status) } }
                .getOrDefault(emptyList()),
            devices = runCatching { usb.deviceList.values.sortedBy { it.deviceName } }
                .getOrDefault(emptyList()),
            functions = runCatching { usb.currentFunctions }.getOrNull()
                ?.takeIf { it != UsbManager.FUNCTION_NONE }
                ?.let { UsbManager.usbFunctionsToString(it) },
            speedMbps = runCatching { usb.usbBandwidthMbps }.getOrNull()?.takeIf { it > 0 },
            connected = connected,
            configured = configured
        )
    }

    DisposableEffect(usb) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.action == UsbManager.ACTION_USB_STATE) {
                    connected = intent.getBooleanExtra(UsbManager.USB_CONNECTED, false)
                    configured = intent.getBooleanExtra(UsbManager.USB_CONFIGURED, false)
                }
                refresh()
            }
        }
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_STATE)
            addAction(UsbManager.ACTION_USB_PORT_CHANGED)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        refresh()
        onDispose { context.unregisterReceiver(receiver) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }

    CheckRow(stringResource(R.string.diagnostics_test_usb_cable), state.cableConnected)
    CheckRow(stringResource(R.string.diagnostics_test_usb_data), state.dataConnected)

    state.ports.forEach { port ->
        val title = if (state.ports.size > 1) {
            stringResource(R.string.diagnostics_test_usb_port_named, port.id)
        } else {
            stringResource(R.string.diagnostics_test_usb_port)
        }
        StatCard(title) {
            val status = port.status
            StatRow(
                stringResource(R.string.diagnostics_test_usb_connected),
                yesNo(status?.isConnected == true)
            )
            if (status != null && status.isConnected) {
                StatRow(
                    stringResource(R.string.diagnostics_test_usb_mode),
                    stringResource(modeName(status.currentMode))
                )
                StatRow(
                    stringResource(R.string.diagnostics_test_usb_power_role),
                    stringResource(powerRoleName(status.currentPowerRole))
                )
                StatRow(
                    stringResource(R.string.diagnostics_test_usb_data_role),
                    stringResource(dataRoleName(status.currentDataRole))
                )
                StatRow(
                    stringResource(R.string.diagnostics_test_usb_data_status),
                    stringResource(dataStatusName(status.usbDataStatus))
                )
                when (status.powerBrickConnectionStatus) {
                    UsbPortStatus.POWER_BRICK_STATUS_CONNECTED -> true
                    UsbPortStatus.POWER_BRICK_STATUS_DISCONNECTED -> false
                    else -> null
                }?.let {
                    StatRow(stringResource(R.string.diagnostics_test_usb_charger), yesNo(it))
                }
                StatRow(
                    stringResource(R.string.diagnostics_test_usb_pd),
                    yesNo(status.isPdCompliant)
                )
                val warnings = status.complianceWarnings.map { warningName(it) }
                if (warnings.isNotEmpty()) {
                    StatRow(
                        stringResource(R.string.diagnostics_test_usb_warnings),
                        warnings.joinToString("\n"),
                        valueColor = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }

    if (state.functions != null || state.speedMbps != null) {
        StatCard(stringResource(R.string.diagnostics_test_usb_connection)) {
            state.functions?.let {
                StatRow(stringResource(R.string.diagnostics_test_usb_functions), it)
            }
            state.speedMbps?.let {
                StatRow(
                    stringResource(R.string.diagnostics_test_usb_speed),
                    stringResource(R.string.diagnostics_test_usb_mbps, it)
                )
            }
        }
    }

    StatCard(stringResource(R.string.diagnostics_test_usb_devices, state.devices.size)) {
        if (state.devices.isEmpty()) {
            Text(
                stringResource(R.string.diagnostics_test_usb_no_devices),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        state.devices.forEach { device -> UsbDeviceRow(device) }
    }
}

@Composable
private fun UsbDeviceRow(device: UsbDevice) {
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        Text(
            device.productName ?: device.deviceName,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            listOfNotNull(
                "%04x:%04x".format(device.vendorId, device.productId),
                device.manufacturerName,
                className(device)
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@StringRes
private fun modeName(mode: Int): Int = when (mode) {
    UsbPortStatus.MODE_UFP -> R.string.diagnostics_test_usb_role_device
    UsbPortStatus.MODE_DFP -> R.string.diagnostics_test_usb_role_host
    UsbPortStatus.MODE_DUAL -> R.string.diagnostics_test_usb_mode_dual
    UsbPortStatus.MODE_AUDIO_ACCESSORY -> R.string.diagnostics_test_usb_mode_audio
    UsbPortStatus.MODE_DEBUG_ACCESSORY -> R.string.diagnostics_test_usb_mode_debug
    else -> R.string.diagnostics_test_usb_none
}

@StringRes
private fun powerRoleName(role: Int): Int = when (role) {
    UsbPortStatus.POWER_ROLE_SOURCE -> R.string.diagnostics_test_usb_power_source
    UsbPortStatus.POWER_ROLE_SINK -> R.string.diagnostics_test_usb_power_sink
    else -> R.string.diagnostics_test_usb_none
}

@StringRes
private fun dataRoleName(role: Int): Int = when (role) {
    UsbPortStatus.DATA_ROLE_HOST -> R.string.diagnostics_test_usb_role_host
    UsbPortStatus.DATA_ROLE_DEVICE -> R.string.diagnostics_test_usb_role_device
    else -> R.string.diagnostics_test_usb_none
}

@StringRes
private fun dataStatusName(status: Int): Int = when {
    status and UsbPortStatus.DATA_STATUS_ENABLED != 0 ->
        R.string.diagnostics_test_usb_data_enabled
    status and UsbPortStatus.DATA_STATUS_DISABLED_OVERHEAT != 0 ->
        R.string.diagnostics_test_usb_data_overheat
    status and UsbPortStatus.DATA_STATUS_DISABLED_CONTAMINANT != 0 ->
        R.string.diagnostics_test_usb_data_contaminant
    status == UsbPortStatus.DATA_STATUS_UNKNOWN -> R.string.diagnostics_test_usb_unknown
    else -> R.string.diagnostics_test_usb_data_disabled
}

private fun warningName(warning: Int): String = when (warning) {
    UsbPortStatus.COMPLIANCE_WARNING_DEBUG_ACCESSORY -> "Debug accessory"
    UsbPortStatus.COMPLIANCE_WARNING_BC_1_2 -> "BC 1.2"
    UsbPortStatus.COMPLIANCE_WARNING_MISSING_RP -> "Missing Rp"
    UsbPortStatus.COMPLIANCE_WARNING_INPUT_POWER_LIMITED -> "Input power limited"
    UsbPortStatus.COMPLIANCE_WARNING_MISSING_DATA_LINES -> "Missing data lines"
    UsbPortStatus.COMPLIANCE_WARNING_ENUMERATION_FAIL -> "Enumeration failed"
    UsbPortStatus.COMPLIANCE_WARNING_FLAKY_CONNECTION -> "Flaky connection"
    UsbPortStatus.COMPLIANCE_WARNING_UNRELIABLE_IO -> "Unreliable I/O"
    else -> "Other"
}

private fun className(device: UsbDevice): String? {
    val usbClass = device.deviceClass.takeIf { it != UsbConstants.USB_CLASS_PER_INTERFACE }
        ?: device.takeIf { it.interfaceCount > 0 }?.getInterface(0)?.interfaceClass
    return when (usbClass) {
        UsbConstants.USB_CLASS_AUDIO -> "Audio"
        UsbConstants.USB_CLASS_COMM, UsbConstants.USB_CLASS_CDC_DATA -> "Communications"
        UsbConstants.USB_CLASS_HID -> "HID"
        UsbConstants.USB_CLASS_PRINTER -> "Printer"
        UsbConstants.USB_CLASS_MASS_STORAGE -> "Mass storage"
        UsbConstants.USB_CLASS_HUB -> "Hub"
        UsbConstants.USB_CLASS_VIDEO -> "Video"
        UsbConstants.USB_CLASS_WIRELESS_CONTROLLER -> "Wireless"
        UsbConstants.USB_CLASS_STILL_IMAGE -> "Camera"
        UsbConstants.USB_CLASS_VENDOR_SPEC -> "Vendor specific"
        else -> null
    }
}
