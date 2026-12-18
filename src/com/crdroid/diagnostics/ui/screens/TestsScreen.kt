/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.crdroid.diagnostics.R
import com.crdroid.diagnostics.data.HardwareTest
import com.crdroid.diagnostics.data.HardwareTestResults
import com.crdroid.diagnostics.data.HardwareTestSupport
import com.crdroid.diagnostics.data.TestGroup
import com.crdroid.diagnostics.data.TestResult
import com.crdroid.diagnostics.ui.components.SectionHeader
import com.crdroid.diagnostics.ui.components.StatCard
import com.crdroid.diagnostics.ui.components.StatRow

@Composable
fun TestsScreen(onOpenTest: (HardwareTest) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val results by remember { HardwareTestResults.results(context) }.collectAsState()
    val supported = remember {
        HardwareTest.entries.filter { HardwareTestSupport.isSupported(context, it) }.toSet()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TestSummaryCard(
            total = supported.size,
            passed = results.count { it.key in supported && it.value == TestResult.PASSED },
            failed = results.count { it.key in supported && it.value == TestResult.FAILED },
            onReset = { HardwareTestResults.clear(context) }
        )

        TestGroup.entries.forEach { group ->
            val tests = HardwareTest.entries.filter { it.group == group }
            if (tests.isEmpty()) return@forEach
            Column {
                SectionHeader(stringResource(group.title))
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    tests.forEachIndexed { index, test ->
                        TestRow(
                            test = test,
                            result = results[test],
                            supported = test in supported,
                            index = index,
                            count = tests.size,
                            onClick = { onOpenTest(test) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TestSummaryCard(total: Int, passed: Int, failed: Int, onReset: () -> Unit) {
    val run = passed + failed
    StatCard(stringResource(R.string.diagnostics_tests_summary)) {
        Text(
            stringResource(R.string.diagnostics_tests_progress, run, total),
            style = MaterialTheme.typography.headlineSmallEmphasized,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        LinearProgressIndicator(
            progress = { if (total > 0) run.toFloat() / total else 0f },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(MaterialTheme.shapes.extraSmall),
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
        )
        Column(modifier = Modifier.padding(top = 8.dp)) {
            StatRow(
                stringResource(R.string.diagnostics_tests_passed),
                passed.toString(),
                MaterialTheme.colorScheme.primary
            )
            StatRow(
                stringResource(R.string.diagnostics_tests_failed),
                failed.toString(),
                if (failed > 0) MaterialTheme.colorScheme.error else Color.Unspecified
            )
        }
        if (run > 0) {
            OutlinedButton(
                onClick = onReset,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Text(stringResource(R.string.diagnostics_tests_reset))
            }
        }
    }
}

@Composable
private fun TestRow(
    test: HardwareTest,
    result: TestResult?,
    supported: Boolean,
    index: Int,
    count: Int,
    onClick: () -> Unit
) {
    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        enabled = supported,
        supportingContent = { Text(stringResource(test.summary), maxLines = 2) },
        trailingContent = { ResultPill(if (supported) result else null, supported) }
    ) {
        Text(stringResource(test.title))
    }
}

@Composable
private fun ResultPill(result: TestResult?, supported: Boolean) {
    val colors = MaterialTheme.colorScheme
    val (label, container, content) = when {
        !supported -> Triple(
            R.string.diagnostics_tests_unavailable,
            colors.surfaceContainerHighest,
            colors.onSurfaceVariant
        )
        result == TestResult.PASSED -> Triple(
            R.string.diagnostics_tests_passed,
            colors.primaryContainer,
            colors.onPrimaryContainer
        )
        result == TestResult.FAILED -> Triple(
            R.string.diagnostics_tests_failed,
            colors.errorContainer,
            colors.onErrorContainer
        )
        else -> Triple(
            R.string.diagnostics_tests_not_run,
            colors.secondaryContainer,
            colors.onSecondaryContainer
        )
    }
    Row(
        modifier = Modifier
            .clip(MaterialTheme.shapes.extraLarge)
            .background(container)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            stringResource(label),
            style = MaterialTheme.typography.labelMedium,
            color = content
        )
    }
}
