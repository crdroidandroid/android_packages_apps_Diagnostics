/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.ui.screens

import android.graphics.BitmapFactory
import android.text.format.DateFormat
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.crdroid.diagnostics.R
import com.crdroid.diagnostics.data.HeapBitmap
import com.crdroid.diagnostics.data.HeapCapture
import com.crdroid.diagnostics.data.HeapCaptureState
import com.crdroid.diagnostics.data.HeapSnapshot
import com.crdroid.diagnostics.data.HeapTarget
import com.crdroid.diagnostics.ui.components.MonoText
import com.crdroid.diagnostics.ui.components.SectionHeader
import com.crdroid.diagnostics.ui.components.StatCard
import com.crdroid.diagnostics.ui.components.StatRow
import com.crdroid.diagnostics.util.formatBytes
import java.util.Date

@Composable
fun HeapCard() {
    val context = LocalContext.current
    var target by rememberSaveable { mutableStateOf(HeapTarget.SYSTEMUI) }
    val state by HeapCapture.state(target).collectAsState()
    val anyBusy = HeapTarget.entries.map { HeapCapture.state(it).collectAsState().value }
        .any { it is HeapCaptureState.Capturing || it is HeapCaptureState.Analyzing }
    var includeImages by rememberSaveable { mutableStateOf(false) }

    StatCard(stringResource(R.string.diagnostics_heap_title)) {
        Text(
            stringResource(R.string.diagnostics_heap_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            HeapTarget.entries.forEachIndexed { index, option ->
                SegmentedButton(
                    shape = SegmentedButtonDefaults.itemShape(index, HeapTarget.entries.size),
                    onClick = { target = option },
                    selected = target == option
                ) {
                    Text(stringResource(targetLabel(option)))
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.diagnostics_heap_include_images),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            Switch(
                checked = includeImages,
                onCheckedChange = { includeImages = it },
                enabled = !anyBusy
            )
        }
        Row(
            modifier = Modifier.padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                shapes = ButtonDefaults.shapes(),
                onClick = { HeapCapture.capture(context, target, includeImages) },
                enabled = !anyBusy
            ) { Text(stringResource(R.string.diagnostics_heap_capture)) }
            OutlinedButton(
                shapes = ButtonDefaults.shapes(),
                onClick = { HeapCapture.clear(context, target) },
                enabled = !anyBusy
            ) { Text(stringResource(R.string.action_clear)) }
        }

        when (val s = state) {
            HeapCaptureState.Idle -> Unit
            HeapCaptureState.Capturing -> {
                StatusText(stringResource(R.string.diagnostics_heap_capturing))
                LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
            is HeapCaptureState.Analyzing -> {
                StatusText(stringResource(R.string.diagnostics_heap_analyzing, (s.progress * 100).toInt()))
                LinearWavyProgressIndicator(
                    progress = { s.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                )
            }
            is HeapCaptureState.Failed -> Text(
                stringResource(R.string.diagnostics_heap_failed, s.message),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 8.dp)
            )
            is HeapCaptureState.Done -> HeapResults(s.snapshot)
        }
    }
}

private fun targetLabel(target: HeapTarget): Int = when (target) {
    HeapTarget.SYSTEMUI -> R.string.diagnostics_heap_target_systemui
    HeapTarget.LAUNCHER -> R.string.diagnostics_heap_target_launcher
}

@Composable
private fun StatusText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp)
    )
}

@Composable
private fun HeapResults(snapshot: HeapSnapshot) {
    val context = LocalContext.current
    val analysis = snapshot.analysis
    val timeFormat = DateFormat.getTimeFormat(context)

    Spacer(Modifier.height(8.dp))
    StatRow(stringResource(R.string.diagnostics_heap_captured_at), timeFormat.format(Date(snapshot.capturedAt)))
    StatRow(stringResource(R.string.diagnostics_heap_objects), "%,d".format(analysis.totalObjects))
    StatRow(stringResource(R.string.diagnostics_heap_java_size), formatBytes(analysis.totalBytes))
    StatRow(
        stringResource(R.string.diagnostics_heap_bitmaps),
        "${analysis.bitmapCount} / ${formatBytes(analysis.bitmapBytes)}"
    )
    MonoText(snapshot.file.absolutePath, modifier = Modifier.padding(top = 4.dp))

    SectionHeader(stringResource(R.string.diagnostics_heap_top_classes))
    analysis.classes.take(15).forEach { stat ->
        ClassRow(stat.name, "%,d".format(stat.count), formatBytes(stat.bytes))
    }

    SectionHeader(stringResource(R.string.diagnostics_heap_changes))
    val previous = snapshot.previousCapturedAt
    if (previous == null) {
        StatusText(stringResource(R.string.diagnostics_heap_no_previous))
    } else {
        StatusText(stringResource(R.string.diagnostics_heap_since, timeFormat.format(Date(previous))))
        val growth = snapshot.deltas.filter { it.bytesDelta > 0 }.take(10)
        if (growth.isEmpty()) {
            StatusText(stringResource(R.string.diagnostics_heap_no_growth))
        } else {
            growth.forEach { delta ->
                ClassRow(
                    delta.name,
                    "%+,d".format(delta.countDelta),
                    "+${formatBytes(delta.bytesDelta)}",
                    MaterialTheme.colorScheme.error
                )
            }
        }
    }

    if (analysis.bitmaps.isNotEmpty()) {
        SectionHeader(stringResource(R.string.diagnostics_heap_largest_bitmaps))
        analysis.bitmaps.forEach { bitmap ->
            BitmapRow(bitmap)
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        }
    }
}

@Composable
private fun ClassRow(
    name: String,
    count: String,
    size: String,
    sizeColor: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        MonoText(name, modifier = Modifier.weight(1f).padding(end = 8.dp))
        MonoText(count, modifier = Modifier.width(64.dp))
        MonoText(size, color = sizeColor, modifier = Modifier.width(72.dp))
    }
}

@Composable
private fun BitmapRow(bitmap: HeapBitmap) {
    val preview = remember(bitmap) {
        bitmap.image?.let { bytes ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 96 && bounds.outHeight / (sample * 2) >= 96) {
                sample *= 2
            }
            BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )?.asImageBitmap()
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (preview != null) {
            Image(
                bitmap = preview,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp))
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                "${bitmap.width} × ${bitmap.height}  ·  ${formatBytes(bitmap.bytes)}" +
                    if (bitmap.exactSize) "" else " ${stringResource(R.string.diagnostics_heap_estimated)}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                bitmap.holders.joinToString(" ← ").ifEmpty { stringResource(R.string.diagnostics_heap_no_holder) },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
