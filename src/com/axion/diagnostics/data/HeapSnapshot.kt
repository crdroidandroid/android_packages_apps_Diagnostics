/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.axion.diagnostics.data

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class HeapClassDelta(
    val name: String,
    val countDelta: Int,
    val bytesDelta: Long
)

data class HeapSnapshot(
    val capturedAt: Long,
    val file: File,
    val analysis: HeapAnalysis,
    val previousCapturedAt: Long?,
    val deltas: List<HeapClassDelta>
)

sealed interface HeapCaptureState {
    data object Idle : HeapCaptureState
    data object Capturing : HeapCaptureState
    data class Analyzing(val progress: Float) : HeapCaptureState
    data class Done(val snapshot: HeapSnapshot) : HeapCaptureState
    data class Failed(val message: String) : HeapCaptureState
}

object SystemUiHeapCapture {

    private const val AUTHORITY = "com.android.systemui.heapdump"
    private const val KEEP_DUMPS = 2

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<HeapCaptureState>(HeapCaptureState.Idle)
    val state: StateFlow<HeapCaptureState> = _state
    private var job: Job? = null

    @Synchronized
    fun capture(context: Context, includeImages: Boolean) {
        if (job?.isActive == true) return
        val appContext = context.applicationContext
        job = scope.launch {
            _state.value = HeapCaptureState.Capturing
            _state.value = runCatching { captureAndAnalyze(appContext, includeImages) }
                .fold(
                    onSuccess = { HeapCaptureState.Done(it) },
                    onFailure = { HeapCaptureState.Failed(it.message ?: it.javaClass.simpleName) }
                )
        }
    }

    @Synchronized
    fun clear(context: Context) {
        if (job?.isActive == true) return
        dumpDir(context.applicationContext).listFiles()?.forEach { it.delete() }
        _state.value = HeapCaptureState.Idle
    }

    private fun captureAndAnalyze(context: Context, includeImages: Boolean): HeapSnapshot {
        val dir = dumpDir(context)
        val capturedAt = System.currentTimeMillis()
        val target = File(dir, "systemui-$capturedAt.hprof")
        val uri = Uri.Builder()
            .scheme("content")
            .authority(AUTHORITY)
            .path("heap")
            .apply { if (includeImages) appendQueryParameter("bitmaps", "png") }
            .build()
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IllegalStateException("SystemUI returned no heap dump")
        try {
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output, 1 shl 20) }
            }
            val analysis = HprofParser(target) { progress ->
                _state.value = HeapCaptureState.Analyzing(progress)
            }.parse()

            val previous = latestSummary(dir)
            writeSummary(dir, capturedAt, analysis)
            pruneOld(dir)

            return HeapSnapshot(
                capturedAt = capturedAt,
                file = target,
                analysis = analysis,
                previousCapturedAt = previous?.first,
                deltas = previous?.let { computeDeltas(it.second, analysis.classes) }.orEmpty()
            )
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
    }

    private fun dumpDir(context: Context): File {
        val root = context.getExternalFilesDir(null) ?: context.filesDir
        return File(root, "heap").apply { mkdirs() }
    }

    private fun summaryFile(dir: File, capturedAt: Long) = File(dir, "summary-$capturedAt.tsv")

    private fun writeSummary(dir: File, capturedAt: Long, analysis: HeapAnalysis) {
        summaryFile(dir, capturedAt).bufferedWriter().use { out ->
            analysis.classes.forEach { out.write("${it.name}\t${it.count}\t${it.bytes}\n") }
        }
    }

    private fun latestSummary(dir: File): Pair<Long, Map<String, HeapClassStat>>? {
        val file = dir.listFiles { f -> f.name.startsWith("summary-") && f.name.endsWith(".tsv") }
            ?.maxByOrNull { it.name.removePrefix("summary-").removeSuffix(".tsv").toLongOrNull() ?: 0L }
            ?: return null
        val capturedAt = file.name.removePrefix("summary-").removeSuffix(".tsv").toLongOrNull()
            ?: return null
        val stats = HashMap<String, HeapClassStat>()
        file.forEachLine { line ->
            val parts = line.split('\t')
            if (parts.size == 3) {
                val count = parts[1].toIntOrNull() ?: return@forEachLine
                val bytes = parts[2].toLongOrNull() ?: return@forEachLine
                stats[parts[0]] = HeapClassStat(parts[0], count, bytes)
            }
        }
        return capturedAt to stats
    }

    private fun computeDeltas(
        previous: Map<String, HeapClassStat>,
        current: List<HeapClassStat>
    ): List<HeapClassDelta> {
        val names = previous.keys + current.map { it.name }
        val byName = current.associateBy { it.name }
        return names.mapNotNull { name ->
            val now = byName[name]
            val before = previous[name]
            val countDelta = (now?.count ?: 0) - (before?.count ?: 0)
            val bytesDelta = (now?.bytes ?: 0L) - (before?.bytes ?: 0L)
            if (countDelta == 0 && bytesDelta == 0L) null else HeapClassDelta(name, countDelta, bytesDelta)
        }.sortedByDescending { it.bytesDelta }
    }

    private fun pruneOld(dir: File) {
        listOf("systemui-" to ".hprof", "summary-" to ".tsv").forEach { (prefix, suffix) ->
            dir.listFiles { f -> f.name.startsWith(prefix) && f.name.endsWith(suffix) }
                ?.sortedByDescending { it.name.removePrefix(prefix).removeSuffix(suffix).toLongOrNull() ?: 0L }
                ?.drop(KEEP_DUMPS)
                ?.forEach { it.delete() }
        }
    }
}
