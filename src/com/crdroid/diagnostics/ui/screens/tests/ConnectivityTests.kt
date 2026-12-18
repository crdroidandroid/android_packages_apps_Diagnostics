/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.ui.screens.tests

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.crdroid.diagnostics.R
import com.crdroid.diagnostics.ui.components.StatCard
import com.crdroid.diagnostics.ui.components.StatRow
import kotlinx.coroutines.delay

private const val BLE_SCAN_MS = 12_000L
private const val MAX_SATELLITES = 16
private const val MAX_CN0 = 50f
private const val L5_MIN_HZ = 1_160_000_000f
private const val L5_MAX_HZ = 1_210_000_000f

private val LOCATION_PERMISSIONS = listOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION
)

private fun rssiFraction(rssi: Int): Float = (rssi + 100) / 70f

@Composable
private fun SignalRow(title: String, detail: String, rssi: Int) {
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                "$rssi dBm",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        SignalBar(rssiFraction(rssi))
    }
}

@Composable
fun WifiTest() {
    PermissionGate(LOCATION_PERMISSIONS, R.string.diagnostics_test_location_permission) {
        WifiScanner()
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun WifiScanner() {
    val context = LocalContext.current
    val wifi = remember { context.applicationContext.getSystemService(WifiManager::class.java) }
    val location = remember { context.getSystemService(LocationManager::class.java) }
    var results by remember { mutableStateOf<List<ScanResult>>(emptyList()) }
    var status by remember { mutableStateOf<Int?>(null) }
    var wifiEnabled by remember { mutableStateOf(wifi.isWifiEnabled) }
    var locationEnabled by remember { mutableStateOf(location.isLocationEnabled) }

    fun refresh() {
        results = runCatching { wifi.scanResults.sortedByDescending { it.level } }
            .getOrDefault(emptyList())
    }

    DisposableEffect(wifi) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                refresh()
                status = if (intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false)) {
                    R.string.diagnostics_test_wifi_done
                } else {
                    R.string.diagnostics_test_wifi_throttled
                }
            }
        }
        context.registerReceiver(
            receiver,
            IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
            Context.RECEIVER_NOT_EXPORTED
        )
        refresh()
        onDispose { context.unregisterReceiver(receiver) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        wifiEnabled = wifi.isWifiEnabled
        locationEnabled = location.isLocationEnabled
    }

    StatCard(stringResource(R.string.diagnostics_test_wifi_capabilities)) {
        StatRow(stringResource(R.string.diagnostics_test_wifi_enabled), yesNo(wifiEnabled))
        StatRow(stringResource(R.string.diagnostics_test_location_enabled), yesNo(locationEnabled))
        StatRow(stringResource(R.string.diagnostics_test_wifi_5ghz), yesNo(wifi.is5GHzBandSupported))
        StatRow(stringResource(R.string.diagnostics_test_wifi_6ghz), yesNo(wifi.is6GHzBandSupported))
        StatRow(
            stringResource(R.string.diagnostics_test_wifi_6),
            yesNo(wifi.isWifiStandardSupported(ScanResult.WIFI_STANDARD_11AX))
        )
        StatRow(
            stringResource(R.string.diagnostics_test_wifi_7),
            yesNo(wifi.isWifiStandardSupported(ScanResult.WIFI_STANDARD_11BE))
        )
    }
    if (!wifiEnabled) {
        SettingsButton(Settings.ACTION_WIFI_SETTINGS, R.string.diagnostics_test_wifi_settings)
    }
    if (!locationEnabled) {
        SettingsButton(
            Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            R.string.diagnostics_test_location_settings
        )
    }
    Button(
        onClick = {
            @Suppress("DEPRECATION")
            val started = wifi.startScan()
            status = if (started) {
                R.string.diagnostics_test_wifi_scanning
            } else {
                R.string.diagnostics_test_wifi_rejected
            }
            refresh()
        },
        enabled = wifiEnabled,
        shapes = ButtonDefaults.shapes()
    ) {
        Text(stringResource(R.string.diagnostics_test_wifi_scan))
    }
    status?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
    CheckRow(stringResource(R.string.diagnostics_test_wifi_found), results.isNotEmpty())
    if (results.isNotEmpty()) {
        StatCard(stringResource(R.string.diagnostics_test_wifi_networks, results.size)) {
            results.forEach { result ->
                SignalRow(
                    title = ssid(result) ?: stringResource(R.string.diagnostics_test_wifi_hidden),
                    detail = listOfNotNull(
                        bandName(result.frequency),
                        channel(result.frequency)?.let { "ch $it" },
                        standardName(result.wifiStandard),
                        security(result.capabilities),
                        result.BSSID
                    ).joinToString(" · "),
                    rssi = result.level
                )
            }
        }
    }
}

private fun ssid(result: ScanResult): String? =
    result.wifiSsid?.toString()?.removeSurrounding("\"")?.takeIf { it.isNotBlank() }

private fun bandName(frequency: Int): String = when {
    frequency < 3000 -> "2.4 GHz"
    frequency < 5925 -> "5 GHz"
    frequency < 7200 -> "6 GHz"
    else -> "60 GHz"
}

private fun channel(frequency: Int): Int? =
    ScanResult.convertFrequencyMhzToChannelIfSupported(frequency).takeIf { it > 0 }

private fun standardName(standard: Int): String? = when (standard) {
    ScanResult.WIFI_STANDARD_11N -> "Wi-Fi 4"
    ScanResult.WIFI_STANDARD_11AC -> "Wi-Fi 5"
    ScanResult.WIFI_STANDARD_11AX -> "Wi-Fi 6"
    ScanResult.WIFI_STANDARD_11BE -> "Wi-Fi 7"
    ScanResult.WIFI_STANDARD_11AD -> "WiGig"
    ScanResult.WIFI_STANDARD_LEGACY -> "Legacy"
    else -> null
}

private fun security(capabilities: String): String = when {
    "SAE" in capabilities -> "WPA3"
    "EAP" in capabilities -> "Enterprise"
    "PSK" in capabilities || "RSN" in capabilities -> "WPA2"
    "WEP" in capabilities -> "WEP"
    "OWE" in capabilities -> "Enhanced open"
    else -> "Open"
}

@Composable
fun BluetoothTest() {
    PermissionGate(
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT),
        R.string.diagnostics_test_bluetooth_permission
    ) {
        BluetoothScanner()
    }
}

private data class FoundDevice(val name: String?, val rssi: Int)

@SuppressLint("MissingPermission")
@Composable
private fun BluetoothScanner() {
    val context = LocalContext.current
    val adapter = remember { context.getSystemService(BluetoothManager::class.java)?.adapter }
        ?: return
    var enabled by remember { mutableStateOf(adapter.isEnabled) }
    var scanning by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val found = remember { mutableStateMapOf<String, FoundDevice>() }
    val callback = remember {
        object : ScanCallback() {
            override fun onScanResult(type: Int, result: android.bluetooth.le.ScanResult) {
                val name = runCatching { result.device.name }.getOrNull()
                    ?: result.scanRecord?.deviceName
                found[result.device.address] = FoundDevice(name, result.rssi)
            }

            override fun onScanFailed(code: Int) {
                error = context.getString(R.string.diagnostics_test_bluetooth_failed, code)
                scanning = false
            }
        }
    }

    fun stopScan() {
        runCatching { adapter.bluetoothLeScanner?.stopScan(callback) }
        scanning = false
    }

    DisposableEffect(adapter) { onDispose { stopScan() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { stopScan() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { enabled = adapter.isEnabled }
    LaunchedEffect(scanning) {
        if (scanning) {
            delay(BLE_SCAN_MS)
            stopScan()
        }
    }

    StatCard(stringResource(R.string.diagnostics_test_bluetooth_adapter)) {
        StatRow(stringResource(R.string.diagnostics_test_bluetooth_enabled), yesNo(enabled))
        runCatching { adapter.name }.getOrNull()?.let {
            StatRow(stringResource(R.string.diagnostics_test_bluetooth_name), it)
        }
        StatRow(
            stringResource(R.string.diagnostics_test_bluetooth_2m_phy),
            yesNo(adapter.isLe2MPhySupported)
        )
        StatRow(
            stringResource(R.string.diagnostics_test_bluetooth_coded_phy),
            yesNo(adapter.isLeCodedPhySupported)
        )
        StatRow(
            stringResource(R.string.diagnostics_test_bluetooth_extended_adv),
            yesNo(adapter.isLeExtendedAdvertisingSupported)
        )
        StatRow(
            stringResource(R.string.diagnostics_test_bluetooth_le_audio),
            yesNo(adapter.isLeAudioSupported == BluetoothStatusCodes.FEATURE_SUPPORTED)
        )
    }
    if (!enabled) {
        SettingsButton(
            Settings.ACTION_BLUETOOTH_SETTINGS,
            R.string.diagnostics_test_bluetooth_settings
        )
    }
    Button(
        onClick = {
            if (scanning) {
                stopScan()
                return@Button
            }
            found.clear()
            error = null
            runCatching {
                val scanner = checkNotNull(adapter.bluetoothLeScanner)
                scanner.startScan(
                    null,
                    ScanSettings.Builder()
                        .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                        .build(),
                    callback
                )
                scanning = true
            }.onFailure { error = it.message }
        },
        enabled = enabled,
        shapes = ButtonDefaults.shapes()
    ) {
        Text(
            stringResource(
                if (scanning) R.string.diagnostics_test_bluetooth_stop
                else R.string.diagnostics_test_bluetooth_scan
            )
        )
    }
    error?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    CheckRow(stringResource(R.string.diagnostics_test_bluetooth_found), found.isNotEmpty())

    val paired = remember(enabled) {
        runCatching { adapter.bondedDevices.toList() }.getOrDefault(emptyList())
    }
    if (paired.isNotEmpty()) {
        StatCard(stringResource(R.string.diagnostics_test_bluetooth_paired, paired.size)) {
            paired.forEach { device ->
                StatRow(
                    runCatching { device.name }.getOrNull() ?: device.address,
                    deviceKind(device.type)
                )
            }
        }
    }
    if (found.isNotEmpty()) {
        StatCard(stringResource(R.string.diagnostics_test_bluetooth_nearby, found.size)) {
            found.entries.sortedByDescending { it.value.rssi }.forEach { (address, device) ->
                SignalRow(
                    title = device.name
                        ?: stringResource(R.string.diagnostics_test_bluetooth_unnamed),
                    detail = address,
                    rssi = device.rssi
                )
            }
        }
    }
}

private fun deviceKind(type: Int): String = when (type) {
    BluetoothDevice.DEVICE_TYPE_CLASSIC -> "Classic"
    BluetoothDevice.DEVICE_TYPE_LE -> "LE"
    BluetoothDevice.DEVICE_TYPE_DUAL -> "Dual"
    else -> "—"
}

@Composable
fun GpsTest() {
    PermissionGate(LOCATION_PERMISSIONS, R.string.diagnostics_test_location_permission) {
        GpsMonitor()
    }
}

private data class Satellite(
    val constellation: Int,
    val svid: Int,
    val cn0: Float,
    val used: Boolean,
    val carrierHz: Float?
)

@SuppressLint("MissingPermission")
@Composable
private fun GpsMonitor() {
    val context = LocalContext.current
    val manager = remember { context.getSystemService(LocationManager::class.java) }
    var fix by remember { mutableStateOf<Location?>(null) }
    var satellites by remember { mutableStateOf<List<Satellite>>(emptyList()) }
    var ttffMs by remember { mutableStateOf<Int?>(null) }
    var startedAt by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var enabled by remember { mutableStateOf(manager.isLocationEnabled) }
    var error by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }

    LaunchedEffect(ttffMs) {
        while (ttffMs == null) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }

    LifecycleResumeEffect(manager) {
        enabled = manager.isLocationEnabled
        startedAt = SystemClock.elapsedRealtime()
        val listener = LocationListener { fix = it }
        val callback = object : GnssStatus.Callback() {
            override fun onFirstFix(ttffMillis: Int) {
                ttffMs = ttffMillis
            }

            override fun onSatelliteStatusChanged(status: GnssStatus) {
                satellites = (0 until status.satelliteCount).map { i ->
                    Satellite(
                        constellation = status.getConstellationType(i),
                        svid = status.getSvid(i),
                        cn0 = status.getCn0DbHz(i),
                        used = status.usedInFix(i),
                        carrierHz = if (status.hasCarrierFrequencyHz(i)) {
                            status.getCarrierFrequencyHz(i)
                        } else {
                            null
                        }
                    )
                }
            }
        }
        runCatching {
            manager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                1000L,
                0f,
                listener,
                Looper.getMainLooper()
            )
            manager.registerGnssStatusCallback(context.mainExecutor, callback)
            error = null
        }.onFailure { error = it.message }
        onPauseOrDispose {
            manager.removeUpdates(listener)
            manager.unregisterGnssStatusCallback(callback)
        }
    }

    val hardwareModel = remember { manager.gnssHardwareModelName }
    val hardwareYear = remember { manager.gnssYearOfHardware }
    val capabilities = remember { manager.gnssCapabilities }
    val dualFrequency = satellites.any { sat ->
        sat.carrierHz?.let { it in L5_MIN_HZ..L5_MAX_HZ } == true
    }

    StatCard(stringResource(R.string.diagnostics_test_gps_receiver)) {
        hardwareModel?.let {
            StatRow(stringResource(R.string.diagnostics_test_gps_model), it)
        }
        if (hardwareYear > 0) {
            StatRow(stringResource(R.string.diagnostics_test_gps_year), hardwareYear.toString())
        }
        StatRow(stringResource(R.string.diagnostics_test_location_enabled), yesNo(enabled))
        StatRow(
            stringResource(R.string.diagnostics_test_gps_measurements),
            yesNo(capabilities.hasMeasurements())
        )
        StatRow(
            stringResource(R.string.diagnostics_test_gps_antenna),
            yesNo(capabilities.hasAntennaInfo())
        )
        StatRow(stringResource(R.string.diagnostics_test_gps_dual_frequency), yesNo(dualFrequency))
    }
    if (!enabled) {
        SettingsButton(
            Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            R.string.diagnostics_test_location_settings
        )
    }
    error?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }

    CheckRow(stringResource(R.string.diagnostics_test_gps_satellites_seen), satellites.isNotEmpty())
    CheckRow(stringResource(R.string.diagnostics_test_gps_fix), fix != null)

    StatCard(stringResource(R.string.diagnostics_test_gps_position)) {
        StatRow(
            stringResource(R.string.diagnostics_test_gps_ttff),
            ttffMs?.let { "%.1f s".format(it / 1000f) }
                ?: stringResource(
                    R.string.diagnostics_test_gps_searching,
                    ((now - startedAt) / 1000).coerceAtLeast(0)
                )
        )
        StatRow(
            stringResource(R.string.diagnostics_test_gps_in_use),
            "${satellites.count { it.used }} / ${satellites.size}"
        )
        fix?.let { location ->
            StatRow(
                stringResource(R.string.diagnostics_test_gps_coordinates),
                "%.5f, %.5f".format(location.latitude, location.longitude)
            )
            StatRow(
                stringResource(R.string.diagnostics_test_gps_accuracy),
                "%.1f m".format(location.accuracy)
            )
            if (location.hasAltitude()) {
                StatRow(
                    stringResource(R.string.diagnostics_test_gps_altitude),
                    "%.0f m".format(location.altitude)
                )
            }
            if (location.hasSpeed()) {
                StatRow(
                    stringResource(R.string.diagnostics_test_gps_speed),
                    "%.1f m/s".format(location.speed)
                )
            }
        }
    }

    if (satellites.isNotEmpty()) {
        StatCard(stringResource(R.string.diagnostics_test_gps_constellations)) {
            satellites.groupBy { it.constellation }
                .toSortedMap()
                .forEach { (type, sats) ->
                    StatRow(constellationName(type), "${sats.count { it.used }} / ${sats.size}")
                }
        }
        StatCard(stringResource(R.string.diagnostics_test_gps_signal)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                satellites.sortedByDescending { it.cn0 }.take(MAX_SATELLITES).forEach { sat ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "${constellationName(sat.constellation)} ${sat.svid}" +
                                if (sat.used) " ✓" else "",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "%.0f dB-Hz".format(sat.cn0),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SignalBar(sat.cn0 / MAX_CN0)
                }
            }
        }
    }
}

private fun constellationName(type: Int): String = when (type) {
    GnssStatus.CONSTELLATION_GPS -> "GPS"
    GnssStatus.CONSTELLATION_GLONASS -> "GLONASS"
    GnssStatus.CONSTELLATION_GALILEO -> "Galileo"
    GnssStatus.CONSTELLATION_BEIDOU -> "BeiDou"
    GnssStatus.CONSTELLATION_QZSS -> "QZSS"
    GnssStatus.CONSTELLATION_SBAS -> "SBAS"
    GnssStatus.CONSTELLATION_IRNSS -> "NavIC"
    else -> "Other"
}
