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

package com.crdroid.diagnostics.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileInputStream

data class CpuClusterConfig(
    val id: String,
    val group: String,
    val minNode: String?,
    val maxNode: String?,
    val availablePath: String?,
    val governorNode: String?,
    val governorAvailablePath: String?
)

data class GpuConfig(
    val node: String?,
    val currentNode: String?,
    val usageNode: String?,
    val frequencyMultiplier: Long,
    val values: List<Int>
)

object KernelConfig {
    private const val CONFIG_PATH = "/system_ext/etc/ax_kernel_manager.xml"

    val cpuClusters: List<CpuClusterConfig> by lazy {
        parseCpuClusters().ifEmpty { detectCpuClusters() }
    }

    val gpuConfig: GpuConfig by lazy {
        parseGpuConfig().takeIf { it.currentNode != null } ?: detectGpuConfig()
    }

    fun scaleFreqToMhz(raw: Long): Int {
        return when {
            raw >= 10_000_000L -> (raw / 1_000_000L).toInt()
            raw >= 10_000L -> (raw / 1_000L).toInt()
            else -> raw.toInt()
        }
    }

    private fun parseCpuClusters(): List<CpuClusterConfig> {
        val file = File(CONFIG_PATH)
        if (!file.exists()) return emptyList()

        val clusters = mutableListOf<CpuClusterConfig>()
        runCatching {
            FileInputStream(file).use { stream ->
                val parser = Xml.newPullParser()
                parser.setInput(stream, null)
                var eventType = parser.eventType
                while (eventType != XmlPullParser.END_DOCUMENT) {
                    if (eventType == XmlPullParser.START_TAG && parser.name == "cpu") {
                        val id = parser.getAttributeValue(null, "id") ?: ""
                        val group = parser.getAttributeValue(null, "group") ?: ""
                        val minNode = parser.getAttributeValue(null, "minNode")
                        val maxNode = parser.getAttributeValue(null, "maxNode")
                        val availablePath = parser.getAttributeValue(null, "availablePath")
                        val governorNode = parser.getAttributeValue(null, "governorNode")
                        val governorAvailablePath = parser.getAttributeValue(null, "governorAvailablePath")
                        
                        if (id.isNotEmpty()) {
                            clusters.add(
                                CpuClusterConfig(
                                    id = id,
                                    group = group,
                                    minNode = minNode,
                                    maxNode = maxNode,
                                    availablePath = availablePath,
                                    governorNode = governorNode,
                                    governorAvailablePath = governorAvailablePath
                                )
                            )
                        }
                    }
                    eventType = parser.next()
                }
            }
        }
        return clusters
    }

    private fun parseGpuConfig(): GpuConfig {
        val file = File(CONFIG_PATH)
        if (!file.exists()) return GpuConfig(null, null, null, 1L, emptyList())

        var node: String? = null
        var currentNode: String? = null
        var usageNode: String? = null
        var multiplier = 1L
        var values = emptyList<Int>()

        runCatching {
            FileInputStream(file).use { stream ->
                val parser = Xml.newPullParser()
                parser.setInput(stream, null)
                var eventType = parser.eventType
                while (eventType != XmlPullParser.END_DOCUMENT) {
                    if (eventType == XmlPullParser.START_TAG && parser.name == "gpu") {
                        node = parser.getAttributeValue(null, "node")
                        currentNode = parser.getAttributeValue(null, "currentNode")
                        usageNode = parser.getAttributeValue(null, "usageNode")
                        val multStr = parser.getAttributeValue(null, "frequencyMultiplier")
                        multiplier = multStr?.toLongOrNull() ?: 1L
                        
                        val valStr = parser.getAttributeValue(null, "values")
                        values = valStr?.split(",")
                            ?.mapNotNull { it.trim().toLongOrNull() }
                            ?.map { scaleFreqToMhz(it) } ?: emptyList()
                        break
                    }
                    eventType = parser.next()
                }
            }
        }
        return GpuConfig(node, currentNode, usageNode, multiplier, values)
    }

    private fun detectCpuClusters(): List<CpuClusterConfig> {
        val policies = File("/sys/devices/system/cpu/cpufreq").listFiles { f ->
            f.isDirectory && f.name.startsWith("policy")
        } ?: return emptyList()
        return policies
            .sortedBy { it.name.removePrefix("policy").toIntOrNull() ?: Int.MAX_VALUE }
            .map { dir ->
                CpuClusterConfig(
                    id = dir.name,
                    group = dir.name,
                    minNode = File(dir, "scaling_min_freq").path,
                    maxNode = File(dir, "scaling_max_freq").path,
                    availablePath = File(dir, "scaling_available_frequencies").path,
                    governorNode = File(dir, "scaling_governor").path,
                    governorAvailablePath = File(dir, "scaling_available_governors").path
                )
            }
    }

    private fun detectGpuConfig(): GpuConfig {
        val kgsl = File("/sys/class/kgsl/kgsl-3d0")
        if (kgsl.isDirectory) {
            val devfreq = File(kgsl, "devfreq")
            val current = listOf(File(kgsl, "gpuclk"), File(devfreq, "cur_freq")).firstOrNull { it.exists() }
            if (current != null) {
                val usage = File(kgsl, "gpu_busy_percentage").takeIf { it.exists() }
                val values = readFrequencies(File(kgsl, "gpu_available_frequencies"))
                    .ifEmpty { readFrequencies(File(devfreq, "available_frequencies")) }
                return GpuConfig(devfreq.path, current.path, usage?.path, 1L, values)
            }
        }
        val devfreq = File("/sys/class/devfreq").listFiles()?.firstOrNull { dir ->
            val name = dir.name.lowercase()
            (name.contains("gpu") || name.contains("mali") || name.contains("kgsl")) &&
                File(dir, "cur_freq").exists()
        }
        if (devfreq != null) {
            val usage = listOf("/sys/kernel/gpu/gpu_busy", File(devfreq, "utilization").path)
                .firstOrNull { File(it).exists() }
            val values = readFrequencies(File(devfreq, "available_frequencies"))
            return GpuConfig(devfreq.path, File(devfreq, "cur_freq").path, usage, 1L, values)
        }
        return GpuConfig(null, null, null, 1L, emptyList())
    }

    private fun readFrequencies(file: File): List<Int> =
        runCatching {
            file.readText().trim().split("\\s+".toRegex())
                .mapNotNull { it.toLongOrNull() }
                .map { scaleFreqToMhz(it) }
                .filter { it > 0 }
                .distinct()
                .sorted()
        }.getOrDefault(emptyList())
}
