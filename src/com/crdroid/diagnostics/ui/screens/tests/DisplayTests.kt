/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.ui.screens.tests

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.crdroid.diagnostics.R
import com.crdroid.diagnostics.ui.screens.findActivity
import kotlinx.coroutines.delay
import kotlin.math.max

private val DISPLAY_FIELDS: List<Brush> = listOf(
    SolidColor(Color.White),
    SolidColor(Color.Black),
    SolidColor(Color.Red),
    SolidColor(Color.Green),
    SolidColor(Color.Blue),
    SolidColor(Color(0xFF808080)),
    Brush.horizontalGradient(listOf(Color.Black, Color.White))
)

@Composable
fun FullscreenLauncher(onStart: () -> Unit) {
    Button(onClick = onStart, shapes = ButtonDefaults.shapes()) {
        Text(stringResource(R.string.diagnostics_tests_start))
    }
}

@Composable
fun DisplayColorSurface(onFinished: () -> Unit) {
    var index by remember { mutableIntStateOf(0) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DISPLAY_FIELDS[index])
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                if (index < DISPLAY_FIELDS.lastIndex) index++ else onFinished()
            },
        contentAlignment = Alignment.Center
    ) {
        if (index == 0) {
            Text(
                stringResource(R.string.diagnostics_test_display_hint),
                style = MaterialTheme.typography.titleMedium,
                color = Color.Black.copy(alpha = 0.6f)
            )
        }
    }
}

@Composable
fun MultitouchSurface() {
    val strokes = remember { mutableStateListOf<SnapshotStateList<Offset>>() }
    val strokeIds = remember { mutableStateListOf<Long>() }
    val active = remember { mutableStateMapOf<Long, Offset>() }
    var maxPointers by remember { mutableIntStateOf(0) }
    val colors = MaterialTheme.colorScheme
    val palette = listOf(colors.primary, colors.tertiary, colors.secondary, colors.error)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.surface)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    val open = HashMap<Long, SnapshotStateList<Offset>>()
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { change ->
                            val id = change.id.value
                            if (change.pressed) {
                                val stroke = open.getOrPut(id) {
                                    mutableStateListOf<Offset>().also {
                                        strokes.add(it)
                                        strokeIds.add(id)
                                    }
                                }
                                stroke.add(change.position)
                                active[id] = change.position
                            } else {
                                open.remove(id)
                                active.remove(id)
                            }
                            change.consume()
                        }
                        maxPointers = max(maxPointers, active.size)
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val width = 6.dp.toPx()
            strokes.forEachIndexed { i, stroke ->
                val color = palette[(strokeIds.getOrElse(i) { 0L } % palette.size).toInt()]
                if (stroke.size == 1) {
                    drawCircle(color, width / 2, stroke[0])
                } else {
                    drawPoints(stroke, PointMode.Polygon, color, width, StrokeCap.Round)
                }
            }
            active.forEach { (id, point) ->
                val color = palette[(id % palette.size).toInt()]
                drawCircle(color.copy(alpha = 0.3f), 40.dp.toPx(), point)
                drawCircle(color, 6.dp.toPx(), point)
            }
        }
        Text(
            stringResource(R.string.diagnostics_test_multitouch_status, active.size, maxPointers),
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurfaceVariant,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(16.dp)
        )
    }
}

@Composable
fun BrightnessTest() {
    val activity = LocalContext.current.findActivity() ?: return
    var level by remember { mutableFloatStateOf(0.5f) }
    var sweeping by remember { mutableStateOf(false) }

    DisposableEffect(activity) {
        val original = activity.window.attributes.screenBrightness
        onDispose {
            activity.window.attributes = activity.window.attributes.apply {
                screenBrightness = original
            }
        }
    }
    LaunchedEffect(level) {
        activity.window.attributes = activity.window.attributes.apply {
            screenBrightness = level.coerceIn(0.01f, 1f)
        }
    }
    LaunchedEffect(sweeping) {
        if (!sweeping) return@LaunchedEffect
        val steps = 40
        for (i in 0..steps * 2) {
            val t = i.toFloat() / steps
            level = if (t <= 1f) t else 2f - t
            delay(75)
        }
        level = 0.5f
        sweeping = false
    }

    Text(
        stringResource(R.string.diagnostics_test_brightness_level, (level * 100).toInt()),
        style = MaterialTheme.typography.displaySmallEmphasized
    )
    Slider(
        value = level,
        onValueChange = { level = it },
        enabled = !sweeping
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(MaterialTheme.shapes.large)
            .background(Brush.horizontalGradient(listOf(Color.Black, Color.White)))
    )
    Row {
        OutlinedButton(
            onClick = { sweeping = true },
            enabled = !sweeping,
            shapes = ButtonDefaults.shapes()
        ) {
            Text(stringResource(R.string.diagnostics_test_brightness_sweep))
        }
    }
}
