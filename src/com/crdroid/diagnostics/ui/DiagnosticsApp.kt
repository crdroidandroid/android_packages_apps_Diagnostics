/*
 * Copyright 2025-2026 AxionOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.crdroid.diagnostics.ui

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.crdroid.diagnostics.data.HardwareTest
import com.crdroid.diagnostics.ui.screens.HardwareTestScreen
import com.crdroid.diagnostics.ui.screens.TestsScreen
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.crdroid.diagnostics.DiagnosticsActivity
import com.crdroid.diagnostics.R
import com.crdroid.diagnostics.service.MonitorService
import com.crdroid.diagnostics.service.CpuOverlayService
import com.crdroid.diagnostics.ui.screens.AppPowerScreen
import com.crdroid.diagnostics.ui.screens.BatteryScreen
import com.crdroid.diagnostics.ui.screens.CpuScreen
import com.crdroid.diagnostics.ui.screens.DeviceScreen
import com.crdroid.diagnostics.ui.screens.DrainScreen
import com.crdroid.diagnostics.ui.screens.GpuScreen
import com.crdroid.diagnostics.ui.screens.LeakScreen
import com.crdroid.diagnostics.ui.screens.MemoryScreen
import com.crdroid.diagnostics.ui.screens.MoreScreen
import com.crdroid.diagnostics.ui.screens.OverviewScreen
import com.crdroid.diagnostics.ui.screens.RegressionScreen
import com.crdroid.diagnostics.ui.screens.StorageScreen
import com.crdroid.diagnostics.ui.screens.SystemServerScreen
import com.crdroid.diagnostics.ui.screens.ThermalScreen
import com.crdroid.diagnostics.ui.theme.DiagnosticsTheme

private val tabTitles = listOf(
    R.string.tab_overview,
    R.string.diagnostics_tab_device,
    R.string.tab_apps,
    R.string.tab_cpu,
    R.string.tab_gpu,
    R.string.tab_memory,
    R.string.tab_battery,
    R.string.diagnostics_tab_drain,
    R.string.tab_thermal,
    R.string.more_storage,
    R.string.diagnostics_tab_leaks,
    R.string.diagnostics_tab_regression,
    R.string.diagnostics_tab_system_server,
    R.string.diagnostics_tab_tests,
    R.string.tab_more
)

@Composable
fun DiagnosticsApp() {
    DiagnosticsTheme {
        val context = LocalContext.current
        val cr = context.contentResolver
        var enabled by remember {
            mutableStateOf(
                Settings.Secure.getInt(cr, DiagnosticsActivity.SETTING_KEY, 0) == 1
            )
        }

        if (!enabled) {
            DisabledScreen(
                onEnable = {
                    Settings.Secure.putInt(cr, DiagnosticsActivity.SETTING_KEY, 1)
                    MonitorService.setComponentEnabled(context, true)
                    MonitorService.start(context)
                    enabled = true
                }
            )
            return@DiagnosticsTheme
        }

        var activeTest by rememberSaveable { mutableStateOf<HardwareTest?>(null) }
        val pagerState = rememberPagerState(pageCount = { tabTitles.size })
        val coroutineScope = rememberCoroutineScope()
        val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
        val container = MaterialTheme.colorScheme.surfaceContainer

        Box(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
                containerColor = container,
                contentWindowInsets = WindowInsets.safeDrawing,
                topBar = {
                    Column {
                        LargeFlexibleTopAppBar(
                            title = {
                                Text(
                                    stringResource(R.string.app_name),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            actions = {
                                FilledTonalButton(
                                    onClick = {
                                        Settings.Secure.putInt(cr, DiagnosticsActivity.SETTING_KEY, 0)
                                        MonitorService.stop(context)
                                        CpuOverlayService.stop(context)
                                        MonitorService.setComponentEnabled(context, false)
                                        enabled = false
                                    },
                                    shapes = ButtonDefaults.shapes(),
                                    modifier = Modifier.padding(end = 12.dp)
                                ) {
                                    Text(stringResource(R.string.action_disable))
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = container,
                                scrolledContainerColor = container
                            ),
                            scrollBehavior = scrollBehavior
                        )
                        PrimaryScrollableTabRow(
                            selectedTabIndex = pagerState.currentPage,
                            containerColor = container,
                            edgePadding = 16.dp
                        ) {
                            tabTitles.forEachIndexed { index, titleRes ->
                                Tab(
                                    selected = pagerState.currentPage == index,
                                    onClick = {
                                        coroutineScope.launch {
                                            pagerState.animateScrollToPage(index)
                                        }
                                    },
                                    text = { Text(stringResource(titleRes)) }
                                )
                            }
                        }
                    }
                }
            ) { padding ->
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                ) { page ->
                    when (page) {
                        0 -> OverviewScreen()
                        1 -> DeviceScreen()
                        2 -> AppPowerScreen()
                        3 -> CpuScreen()
                        4 -> GpuScreen()
                        5 -> MemoryScreen()
                        6 -> BatteryScreen()
                        7 -> DrainScreen()
                        8 -> ThermalScreen()
                        9 -> StorageScreen()
                        10 -> LeakScreen()
                        11 -> RegressionScreen()
                        12 -> SystemServerScreen()
                        13 -> TestsScreen(onOpenTest = { activeTest = it })
                        14 -> MoreScreen()
                    }
                }
            }
            activeTest?.let { test ->
                HardwareTestScreen(test = test, onClose = { activeTest = null })
            }
        }
    }
}

@Composable
private fun DisabledScreen(onEnable: () -> Unit) {
    Scaffold(containerColor = MaterialTheme.colorScheme.surfaceContainer) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(128.dp)
                    .clip(MaterialShapes.Cookie9Sided.toShape())
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(128.dp)
                )
            }
            Spacer(Modifier.height(28.dp))
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMediumEmphasized,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.disabled_message),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(32.dp))
            Button(
                onClick = onEnable,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.heightIn(min = 56.dp)
            ) {
                Text(
                    stringResource(R.string.action_enable),
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }
    }
}
