/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.crdroid.diagnostics.R
import com.crdroid.diagnostics.data.ResidencyGroup

const val RESIDENCY_REFRESH_MS = 10_000L

private const val MIN_VISIBLE_PERCENT = 0.1f

@Composable
fun ResidencyCard(groups: List<ResidencyGroup>) {
    if (groups.isEmpty()) return
    StatCard(stringResource(R.string.diagnostics_residency_title)) {
        Text(
            stringResource(R.string.diagnostics_residency_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        groups.forEach { group ->
            if (groups.size > 1 || group.cpus != null) {
                SectionHeader(
                    if (group.cpus != null) {
                        stringResource(R.string.diagnostics_residency_cluster, group.cpus)
                    } else {
                        group.name
                    }
                )
            }
            group.states.filter { it.percent >= MIN_VISIBLE_PERCENT }.forEach { state ->
                UsageBar(
                    label = "${state.frequencyMhz} MHz",
                    percent = state.percent,
                    detail = "%.1f%%".format(state.percent)
                )
            }
        }
    }
}
