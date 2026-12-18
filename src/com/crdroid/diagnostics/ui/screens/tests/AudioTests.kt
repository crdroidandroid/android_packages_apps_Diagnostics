/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.ui.screens.tests

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.crdroid.diagnostics.R
import com.crdroid.diagnostics.ui.components.StatCard
import com.crdroid.diagnostics.ui.components.StatRow
import java.io.File
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SAMPLE_RATE = 48_000
private const val TONE_SECONDS = 3
private const val RECORD_LIMIT_MS = 10_000
private const val MAX_AMPLITUDE = 32_767f

private enum class Channel(@StringRes val label: Int) {
    LEFT(R.string.diagnostics_test_audio_left),
    RIGHT(R.string.diagnostics_test_audio_right),
    BOTH(R.string.diagnostics_test_audio_both)
}

private enum class Tone(@StringRes val label: Int) {
    LOW(R.string.diagnostics_test_audio_low),
    MID(R.string.diagnostics_test_audio_mid),
    SWEEP(R.string.diagnostics_test_audio_sweep)
}

private val HEADSET_TYPES = setOf(
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
    AudioDeviceInfo.TYPE_HEARING_AID
)

private fun generateTone(tone: Tone, channel: Channel): ShortArray {
    val frames = SAMPLE_RATE * TONE_SECONDS
    val fade = SAMPLE_RATE / 50
    val out = ShortArray(frames * 2)
    var phase = 0.0
    for (i in 0 until frames) {
        val t = i.toDouble() / frames
        val frequency = when (tone) {
            Tone.LOW -> 250.0
            Tone.MID -> 1000.0
            Tone.SWEEP -> 100.0 * (100.0).pow(t)
        }
        phase += 2 * PI * frequency / SAMPLE_RATE
        val envelope = min(1.0, min(i, frames - 1 - i).toDouble() / fade)
        val sample = (sin(phase) * envelope * 0.3 * Short.MAX_VALUE).toInt().toShort()
        out[i * 2] = if (channel == Channel.RIGHT) 0 else sample
        out[i * 2 + 1] = if (channel == Channel.LEFT) 0 else sample
    }
    return out
}

private class TonePlayer(private val audio: AudioManager) {

    private var track: AudioTrack? = null
    private var communication = false

    fun play(samples: ShortArray, earpiece: Boolean, device: AudioDeviceInfo?) {
        stop()
        val attributes = AudioAttributes.Builder()
            .setUsage(
                if (earpiece) AudioAttributes.USAGE_VOICE_COMMUNICATION
                else AudioAttributes.USAGE_MEDIA
            )
            .setContentType(
                if (earpiece) AudioAttributes.CONTENT_TYPE_SPEECH
                else AudioAttributes.CONTENT_TYPE_SONIFICATION
            )
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()
        if (earpiece && device != null) {
            communication = audio.setCommunicationDevice(device)
        }
        track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
            .apply {
                write(samples, 0, samples.size)
                device?.let { setPreferredDevice(it) }
                play()
            }
    }

    fun stop() {
        track?.let { runCatching { it.stop() }; it.release() }
        track = null
        if (communication) {
            audio.clearCommunicationDevice()
            communication = false
        }
    }
}

@Composable
private fun rememberTonePlayer(): TonePlayer {
    val context = LocalContext.current
    val player = remember { TonePlayer(context.getSystemService(AudioManager::class.java)) }
    DisposableEffect(player) { onDispose { player.stop() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.stop() }
    return player
}

@Composable
private fun <T : Enum<T>> ChoiceRow(
    options: List<T>,
    selected: T,
    label: (T) -> Int,
    onSelect: (T) -> Unit
) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size)
            ) {
                Text(stringResource(label(option)))
            }
        }
    }
}

@Composable
fun ToneTest(earpiece: Boolean) {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(AudioManager::class.java) }
    val device = remember {
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
            it.type == if (earpiece) AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            else AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        }
    }
    val player = rememberTonePlayer()
    val scope = rememberCoroutineScope()
    var channel by remember { mutableStateOf(Channel.BOTH) }
    var tone by remember { mutableStateOf(Tone.MID) }
    var job by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val stream = if (earpiece) AudioManager.STREAM_VOICE_CALL else AudioManager.STREAM_MUSIC

    fun stop() {
        job?.cancel()
        job = null
        player.stop()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { stop() }

    if (audio.getStreamVolume(stream) == 0) {
        Text(
            stringResource(R.string.diagnostics_test_audio_muted),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
    }
    Text(
        stringResource(R.string.diagnostics_test_audio_tone),
        style = MaterialTheme.typography.labelLarge
    )
    ChoiceRow(Tone.entries, tone, { it.label }) { tone = it }
    if (!earpiece) {
        Text(
            stringResource(R.string.diagnostics_test_audio_channel),
            style = MaterialTheme.typography.labelLarge
        )
        ChoiceRow(Channel.entries, channel, { it.label }) { channel = it }
    }
    Button(
        onClick = {
            if (job != null) {
                stop()
                return@Button
            }
            job = scope.launch {
                val samples = withContext(Dispatchers.Default) {
                    generateTone(tone, if (earpiece) Channel.BOTH else channel)
                }
                runCatching { player.play(samples, earpiece, device) }
                    .onSuccess {
                        error = null
                        delay(TONE_SECONDS * 1000L)
                    }
                    .onFailure { error = it.message }
                player.stop()
                job = null
            }
        },
        shapes = ButtonDefaults.shapes()
    ) {
        Text(
            stringResource(
                if (job != null) R.string.diagnostics_test_audio_stop
                else R.string.diagnostics_test_audio_play
            )
        )
    }
    error?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
fun MicrophoneTest() {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted = it }

    if (!granted) {
        Text(
            stringResource(R.string.diagnostics_test_microphone_permission),
            style = MaterialTheme.typography.bodyMedium
        )
        Button(
            onClick = { launcher.launch(Manifest.permission.RECORD_AUDIO) },
            shapes = ButtonDefaults.shapes()
        ) {
            Text(stringResource(R.string.diagnostics_test_microphone_grant))
        }
        return
    }

    val audio = remember { context.getSystemService(AudioManager::class.java) }
    val mics = remember {
        audio.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
    }
    val file = remember { File(context.cacheDir, "mic-test.m4a") }
    var selected by remember { mutableIntStateOf(0) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var level by remember { mutableFloatStateOf(0f) }
    var peak by remember { mutableIntStateOf(0) }
    var elapsedMs by remember { mutableIntStateOf(0) }
    var hasRecording by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun stopRecording() {
        recorder?.let {
            val ok = runCatching { it.stop() }.isSuccess
            it.release()
            hasRecording = ok && file.length() > 0
        }
        recorder = null
        level = 0f
    }

    fun stopPlayback() {
        player?.release()
        player = null
    }

    DisposableEffect(Unit) {
        onDispose {
            stopRecording()
            stopPlayback()
            file.delete()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        stopRecording()
        stopPlayback()
    }
    LaunchedEffect(recorder) {
        val active = recorder ?: return@LaunchedEffect
        val started = System.currentTimeMillis()
        while (recorder === active) {
            val amplitude = runCatching { active.maxAmplitude }.getOrDefault(0)
            level = (amplitude / MAX_AMPLITUDE).coerceIn(0f, 1f)
            if (amplitude > peak) peak = amplitude
            elapsedMs = (System.currentTimeMillis() - started).toInt()
            delay(80)
        }
    }

    if (mics.size > 1) {
        Text(
            stringResource(R.string.diagnostics_test_microphone_select),
            style = MaterialTheme.typography.labelLarge
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            mics.forEachIndexed { index, mic ->
                SegmentedButton(
                    selected = index == selected,
                    onClick = { if (recorder == null) selected = index },
                    shape = SegmentedButtonDefaults.itemShape(index, mics.size)
                ) {
                    Text(micLabel(mic, index))
                }
            }
        }
    }

    StatCard(stringResource(R.string.diagnostics_test_microphone_level)) {
        LinearProgressIndicator(
            progress = { level },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(MaterialTheme.shapes.extraSmall),
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
        )
        StatRow(
            stringResource(R.string.diagnostics_test_microphone_peak),
            if (peak > 0) "%.1f dBFS".format(20 * log10(peak / MAX_AMPLITUDE)) else "—"
        )
        StatRow(
            stringResource(R.string.diagnostics_test_microphone_duration),
            "%.1f s".format(elapsedMs / 1000f)
        )
    }

    Button(
        onClick = {
            if (recorder != null) {
                stopRecording()
                return@Button
            }
            stopPlayback()
            peak = 0
            elapsedMs = 0
            hasRecording = false
            file.delete()
            runCatching {
                MediaRecorder(context).apply {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioSamplingRate(SAMPLE_RATE)
                    setAudioEncodingBitRate(128_000)
                    setOutputFile(file.absolutePath)
                    setMaxDuration(RECORD_LIMIT_MS)
                    mics.getOrNull(selected)?.let { setPreferredDevice(it) }
                    setOnInfoListener { _, what, _ ->
                        if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) {
                            stopRecording()
                        }
                    }
                    prepare()
                    start()
                }
            }.onSuccess {
                recorder = it
                error = null
            }.onFailure {
                error = it.message
            }
        },
        shapes = ButtonDefaults.shapes()
    ) {
        Text(
            stringResource(
                if (recorder != null) R.string.diagnostics_test_microphone_stop
                else R.string.diagnostics_test_microphone_record
            )
        )
    }
    if (hasRecording && recorder == null) {
        OutlinedButton(
            onClick = {
                stopPlayback()
                runCatching {
                    MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        setDataSource(file.absolutePath)
                        setOnCompletionListener { stopPlayback() }
                        prepare()
                        start()
                    }
                }.onSuccess { player = it }.onFailure { error = it.message }
            },
            shapes = ButtonDefaults.shapes()
        ) {
            Text(stringResource(R.string.diagnostics_test_microphone_play))
        }
    }
    error?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun micLabel(mic: AudioDeviceInfo, index: Int): String =
    mic.address.takeIf { it.isNotBlank() && !it.contains(':') }
        ?.replace('_', ' ')
        ?.replaceFirstChar { it.uppercase() }
        ?: stringResource(R.string.diagnostics_test_microphone_index, index + 1)

@Composable
fun HeadsetTest() {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(AudioManager::class.java) }
    var outputs by remember {
        mutableStateOf(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList())
    }
    val player = rememberTonePlayer()
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(audio) {
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
            }

            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
            }
        }
        audio.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        onDispose { audio.unregisterAudioDeviceCallback(callback) }
    }

    val headsets = outputs.filter { it.type in HEADSET_TYPES }
    CheckRow(stringResource(R.string.diagnostics_test_headset_connected), headsets.isNotEmpty())
    StatCard(stringResource(R.string.diagnostics_test_headset_outputs)) {
        outputs.distinctBy { it.type to it.productName.toString() }.forEach { device ->
            StatRow(deviceTypeName(device.type), device.productName.toString())
        }
    }
    Button(
        onClick = {
            if (job != null) {
                job?.cancel()
                job = null
                player.stop()
                return@Button
            }
            job = scope.launch {
                val samples = withContext(Dispatchers.Default) {
                    generateTone(Tone.MID, Channel.BOTH)
                }
                val target = headsets.firstOrNull {
                    it.type != AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                }
                runCatching { player.play(samples, earpiece = false, device = target) }
                    .onSuccess { delay(TONE_SECONDS * 1000L) }
                player.stop()
                job = null
            }
        },
        enabled = headsets.isNotEmpty(),
        shapes = ButtonDefaults.shapes()
    ) {
        Text(
            stringResource(
                if (job != null) R.string.diagnostics_test_audio_stop
                else R.string.diagnostics_test_audio_play
            )
        )
    }
}

@Composable
private fun deviceTypeName(type: Int): String = stringResource(
    when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> R.string.diagnostics_test_audio_type_speaker
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> R.string.diagnostics_test_audio_type_earpiece
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> R.string.diagnostics_test_audio_type_wired
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> R.string.diagnostics_test_audio_type_usb
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> R.string.diagnostics_test_audio_type_bluetooth
        AudioDeviceInfo.TYPE_HEARING_AID -> R.string.diagnostics_test_audio_type_hearing_aid
        else -> R.string.diagnostics_test_audio_type_other
    }
)
