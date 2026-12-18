/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.data

import java.io.File

data class FrequencyState(
    val frequencyMhz: Int,
    val timeMs: Long,
    val percent: Float
)

data class ResidencyGroup(
    val name: String,
    val cpus: String?,
    val states: List<FrequencyState>
)

object FrequencyResidency {

    private val TRANS_STAT_ROW = Regex("""^\*?\s*(\d+):\s+(.*)$""")

    fun cpu(): List<ResidencyGroup> {
        val policies = File("/sys/devices/system/cpu/cpufreq").listFiles { f ->
            f.isDirectory && f.name.startsWith("policy")
        } ?: return emptyList()
        return policies
            .sortedBy { it.name.removePrefix("policy").toIntOrNull() ?: Int.MAX_VALUE }
            .mapNotNull { dir ->
                val raw = read(File(dir, "stats/time_in_state")) ?: return@mapNotNull null
                val entries = raw.lineSequence().mapNotNull { line ->
                    val parts = line.trim().split(Regex("\\s+"))
                    val khz = parts.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
                    val ticks = parts.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
                    KernelConfig.scaleFreqToMhz(khz) to ticks * 10L
                }.toList()
                val cpus = read(File(dir, "related_cpus"))?.trim()?.let(::compactCpuList)
                group(dir.name, cpus, entries)
            }
    }

    fun gpu(): ResidencyGroup? {
        val candidates = listOfNotNull(
            File("/sys/class/kgsl/kgsl-3d0/devfreq/trans_stat"),
            KernelConfig.gpuConfig.node?.let { File(it, "trans_stat") }
        )
        for (file in candidates) {
            val raw = read(file) ?: continue
            val entries = raw.lineSequence().mapNotNull { line ->
                val match = TRANS_STAT_ROW.find(line.trim()) ?: return@mapNotNull null
                val hz = match.groupValues[1].toLongOrNull() ?: return@mapNotNull null
                val timeMs = match.groupValues[2].trim().split(Regex("\\s+")).lastOrNull()
                    ?.toLongOrNull() ?: return@mapNotNull null
                KernelConfig.scaleFreqToMhz(hz) to timeMs
            }.toList()
            group("gpu", null, entries)?.let { return it }
        }
        return null
    }

    private fun group(name: String, cpus: String?, entries: List<Pair<Int, Long>>): ResidencyGroup? {
        val merged = entries
            .filter { it.first > 0 }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.sum() }
        val total = merged.values.sum()
        if (merged.isEmpty() || total <= 0L) return null
        val states = merged.entries
            .sortedByDescending { it.key }
            .map { FrequencyState(it.key, it.value, it.value * 100f / total) }
        return ResidencyGroup(name, cpus, states)
    }

    private fun compactCpuList(raw: String): String {
        val cpus = raw.split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }.sorted()
        if (cpus.isEmpty()) return raw
        return if (cpus.last() - cpus.first() == cpus.size - 1 && cpus.size > 1) {
            "${cpus.first()}–${cpus.last()}"
        } else {
            cpus.joinToString(", ")
        }
    }

    private fun read(file: File): String? =
        runCatching { file.readText() }.getOrNull()?.takeIf { it.isNotBlank() }
}
