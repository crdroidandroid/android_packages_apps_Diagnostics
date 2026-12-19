/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.ui.screens.tests

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.crdroid.diagnostics.R
import com.crdroid.diagnostics.ui.components.StatCard
import com.crdroid.diagnostics.ui.components.StatRow
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DEFAULT_HOST = "example.com"
private const val HTTPS_PORT = 443
private const val CONNECT_TIMEOUT_MS = 3000
private const val MAX_ADDRESSES = 4

private val HOST_PATTERN = Regex("[A-Za-z0-9.:-]{1,253}")

private data class NetworkState(
    @StringRes val transport: Int,
    val validated: Boolean,
    val captivePortal: Boolean,
    val metered: Boolean,
    val addresses: List<String>,
    val dns: List<String>,
    val privateDnsActive: Boolean,
    val privateDnsServer: String?
)

private data class Connection(val address: String, val millis: Long?, @StringRes val error: Int?)

private data class ProbeResult(
    val host: String,
    val dnsMillis: Long?,
    val connections: List<Connection>,
    @StringRes val error: Int?
) {
    val reachable get() = connections.any { it.millis != null }
}

@Composable
fun NetworkTest() {
    val context = LocalContext.current
    val connectivity = remember { context.getSystemService(ConnectivityManager::class.java) }
    val scope = rememberCoroutineScope()
    var network by remember { mutableStateOf<NetworkState?>(null) }
    var host by remember { mutableStateOf(DEFAULT_HOST) }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ProbeResult?>(null) }

    DisposableEffect(connectivity) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var capabilities: NetworkCapabilities? = null
            private var link: LinkProperties? = null

            private fun publish() {
                network = capabilities?.let { networkState(it, link) }
            }

            override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) {
                capabilities = c
                publish()
            }

            override fun onLinkPropertiesChanged(n: Network, l: LinkProperties) {
                link = l
                publish()
            }

            override fun onLost(n: Network) {
                capabilities = null
                link = null
                network = null
            }
        }
        connectivity.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
        onDispose { connectivity.unregisterNetworkCallback(callback) }
    }

    val state = network
    StatCard(stringResource(R.string.diagnostics_test_network_active)) {
        if (state == null) {
            StatRow(
                stringResource(R.string.diagnostics_test_network_type),
                stringResource(R.string.diagnostics_test_network_none)
            )
        } else {
            StatRow(
                stringResource(R.string.diagnostics_test_network_type),
                stringResource(state.transport)
            )
            StatRow(
                stringResource(R.string.diagnostics_test_network_validated),
                yesNo(state.validated)
            )
            if (state.captivePortal) {
                StatRow(
                    stringResource(R.string.diagnostics_test_network_captive),
                    yesNo(true)
                )
            }
            StatRow(stringResource(R.string.diagnostics_test_network_metered), yesNo(state.metered))
            if (state.addresses.isNotEmpty()) {
                StatRow(
                    stringResource(R.string.diagnostics_test_network_addresses),
                    state.addresses.joinToString("\n")
                )
            }
            if (state.dns.isNotEmpty()) {
                StatRow(
                    stringResource(R.string.diagnostics_test_network_dns),
                    state.dns.joinToString("\n")
                )
            }
            StatRow(
                stringResource(R.string.diagnostics_test_network_private_dns),
                state.privateDnsServer ?: stringResource(
                    if (state.privateDnsActive) {
                        R.string.diagnostics_test_network_private_dns_auto
                    } else {
                        R.string.diagnostics_test_network_private_dns_off
                    }
                )
            )
        }
    }
    CheckRow(stringResource(R.string.diagnostics_test_network_validated), state?.validated == true)

    val target = cleanHost(host)
    OutlinedTextField(
        value = host,
        onValueChange = { host = it },
        label = { Text(stringResource(R.string.diagnostics_test_network_host)) },
        singleLine = true,
        isError = host.isNotBlank() && !HOST_PATTERN.matches(target),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Done
        ),
        modifier = Modifier.fillMaxWidth()
    )
    Button(
        onClick = {
            running = true
            scope.launch {
                result = withContext(Dispatchers.IO) { probe(target) }
                running = false
            }
        },
        enabled = !running && HOST_PATTERN.matches(target),
        shapes = ButtonDefaults.shapes()
    ) {
        Text(
            stringResource(
                if (running) R.string.diagnostics_test_network_running
                else R.string.diagnostics_test_network_run
            )
        )
    }

    result?.let { probe ->
        StatCard(stringResource(R.string.diagnostics_test_network_results, probe.host)) {
            probe.error?.let {
                Text(
                    stringResource(it),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            probe.dnsMillis?.let {
                StatRow(
                    stringResource(R.string.diagnostics_test_network_dns_lookup),
                    stringResource(R.string.diagnostics_test_network_ms, it)
                )
            }
            probe.connections.forEach { connection ->
                StatRow(
                    connection.address,
                    connection.millis?.let {
                        stringResource(R.string.diagnostics_test_network_ms, it)
                    } ?: stringResource(connection.error ?: R.string.diagnostics_test_network_failed),
                    valueColor = if (connection.millis == null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                )
            }
        }
        CheckRow(stringResource(R.string.diagnostics_test_network_reachable), probe.reachable)
    }
}

private fun networkState(capabilities: NetworkCapabilities, link: LinkProperties?) = NetworkState(
    transport = when {
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ->
            R.string.diagnostics_test_network_vpn
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
            R.string.diagnostics_test_wifi
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
            R.string.diagnostics_test_network_cellular
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
            R.string.diagnostics_test_network_ethernet
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) ->
            R.string.diagnostics_test_bluetooth
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_USB) ->
            R.string.diagnostics_test_usb
        else -> R.string.diagnostics_test_network_other
    },
    validated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
    captivePortal = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
    metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
    addresses = link?.linkAddresses.orEmpty().mapNotNull { address(it.address) },
    dns = link?.dnsServers.orEmpty().mapNotNull { address(it) },
    privateDnsActive = link?.isPrivateDnsActive == true,
    privateDnsServer = link?.privateDnsServerName
)

private fun address(address: InetAddress): String? = address.hostAddress?.substringBefore('%')

private fun cleanHost(input: String): String = input.trim()
    .substringAfter("://")
    .substringBefore('/')
    .substringBefore('?')
    .removeSurrounding("[", "]")

private fun probe(host: String): ProbeResult {
    val start = SystemClock.elapsedRealtime()
    val addresses = try {
        InetAddress.getAllByName(host).toList()
    } catch (e: UnknownHostException) {
        return ProbeResult(host, null, emptyList(), R.string.diagnostics_test_network_dns_failed)
    } catch (e: SecurityException) {
        return ProbeResult(host, null, emptyList(), R.string.diagnostics_test_network_failed)
    }
    val dnsMillis = SystemClock.elapsedRealtime() - start
    val connections = addresses.take(MAX_ADDRESSES).map { address ->
        val label = address(address) ?: host
        val begin = SystemClock.elapsedRealtime()
        try {
            Socket().use { it.connect(InetSocketAddress(address, HTTPS_PORT), CONNECT_TIMEOUT_MS) }
            Connection(label, SystemClock.elapsedRealtime() - begin, null)
        } catch (e: SocketTimeoutException) {
            Connection(label, null, R.string.diagnostics_test_network_timeout)
        } catch (e: IOException) {
            Connection(label, null, R.string.diagnostics_test_network_unreachable)
        } catch (e: SecurityException) {
            Connection(label, null, R.string.diagnostics_test_network_failed)
        }
    }
    return ProbeResult(host, dnsMillis, connections, null)
}
