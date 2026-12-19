/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.export

import android.content.Context
import android.os.SystemClock
import com.crdroid.diagnostics.data.BatteryCollector
import com.crdroid.diagnostics.data.CpuCollector
import com.crdroid.diagnostics.data.DeviceInfoCollector
import com.crdroid.diagnostics.data.FrequencyResidency
import com.crdroid.diagnostics.data.GpuCollector
import com.crdroid.diagnostics.data.HardwareTest
import com.crdroid.diagnostics.data.HardwareTestResults
import com.crdroid.diagnostics.data.HardwareTestSupport
import com.crdroid.diagnostics.data.HealthAnalyzer
import com.crdroid.diagnostics.data.MemCollector
import com.crdroid.diagnostics.data.ProcessCollector
import com.crdroid.diagnostics.data.ResidencyGroup
import com.crdroid.diagnostics.data.StorageCollector
import com.crdroid.diagnostics.data.ThermalCollector
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

object JsonReportExporter {

    private const val SAMPLE_REUSE_MS = 60_000L
    private const val TOP_PROCESSES = 30

    fun export(context: Context): String {
        ReportExporter.primeSamples()

        val root = JSONObject()
            .put("format", 1)
            .put(
                "generated",
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date())
            )
            .put("uptime_ms", SystemClock.elapsedRealtime())
            .put("device", device(context))
            .put("health", health(context))
            .put("cpu", cpu())
            .put("gpu", gpu())
            .put("memory", memory())
            .put("battery", battery(context))
            .put("thermal", thermal())
            .put("storage", storage())
            .put("processes", processes())
            .put("hardware_tests", hardwareTests(context))

        val file = ReportFiles.create(context, "diag", "json")
        file.writeText(root.toString(2))
        return file.absolutePath
    }

    private fun device(context: Context): JSONObject {
        val device = JSONObject()
        DeviceInfoCollector.collect(context).forEach { section ->
            val fields = JSONObject()
            section.fields.forEach { fields.put(it.key, it.value) }
            device.put(section.key, fields)
        }
        return device
    }

    private fun health(context: Context): JSONObject {
        val report = HealthAnalyzer.analyze(context)
        val insights = JSONArray()
        report.insights.forEach { insight ->
            insights.put(
                JSONObject()
                    .put("severity", insight.severity.name.lowercase())
                    .put("category", insight.category)
                    .put("title", insight.title)
                    .put("detail", insight.detail)
                    .put("metric", insight.metric)
            )
        }
        return JSONObject()
            .put("score", report.overallScore)
            .put("label", report.overallLabel)
            .put("insights", insights)
    }

    private fun cpu(): JSONObject {
        val cpu = CpuCollector.collect(SAMPLE_REUSE_MS)
        val cores = JSONArray()
        cpu.cores.forEach { core ->
            cores.put(
                JSONObject()
                    .put("index", core.index)
                    .put("online", core.online)
                    .put("usage_percent", num(core.usagePercent))
                    .put("frequency_mhz", core.frequencyMhz)
                    .put("min_mhz", core.minFrequencyMhz)
                    .put("max_mhz", core.maxFrequencyMhz)
                    .put("governor", core.governor)
            )
        }
        return JSONObject()
            .put("usage_percent", num(cpu.totalUsage))
            .put("user_percent", num(cpu.userPercent))
            .put("system_percent", num(cpu.systemPercent))
            .put("iowait_percent", num(cpu.iowaitPercent))
            .put("irq_percent", num(cpu.irqPercent))
            .put(
                "load_average",
                JSONArray().put(num(cpu.loadAvg1)).put(num(cpu.loadAvg5)).put(num(cpu.loadAvg15))
            )
            .put("context_switches", cpu.contextSwitches)
            .put("ddr_mhz", cpu.ddrFreqMhz)
            .put("l3_mhz", cpu.l3FreqMhz)
            .put("cores", cores)
            .put("residency", residency(FrequencyResidency.cpu()))
    }

    private fun gpu(): JSONObject {
        val gpu = GpuCollector.collect()
        return JSONObject()
            .put("available", gpu.available)
            .put("frequency_mhz", gpu.frequencyMhz)
            .put("min_mhz", gpu.minFrequencyMhz)
            .put("max_mhz", gpu.maxFrequencyMhz)
            .put("busy_percent", gpu.busyPercent)
            .put("governor", gpu.governor)
            .put("available_mhz", JSONArray(gpu.availableFrequencies))
            .put("residency", residency(listOfNotNull(FrequencyResidency.gpu())))
    }

    private fun residency(groups: List<ResidencyGroup>): JSONArray {
        val out = JSONArray()
        groups.forEach { group ->
            val states = JSONArray()
            group.states.forEach { state ->
                states.put(
                    JSONObject()
                        .put("mhz", state.frequencyMhz)
                        .put("time_ms", state.timeMs)
                        .put("percent", num(state.percent))
                )
            }
            out.put(
                JSONObject()
                    .put("name", group.name)
                    .put("cpus", group.cpus ?: JSONObject.NULL)
                    .put("states", states)
            )
        }
        return out
    }

    private fun memory(): JSONObject {
        val mem = MemCollector.collect()
        return JSONObject()
            .put("total_kb", mem.totalKb)
            .put("available_kb", mem.availableKb)
            .put("used_kb", mem.usedKb)
            .put("used_percent", num(mem.usedPercent))
            .put("free_kb", mem.freeKb)
            .put("cached_kb", mem.cachedKb)
            .put("buffers_kb", mem.buffersKb)
            .put("anon_kb", mem.anonPagesKb)
            .put("slab_kb", mem.slabKb)
            .put("swap_total_kb", mem.swapTotalKb)
            .put("swap_used_kb", mem.swapUsedKb)
            .put("zram_total_kb", mem.zramTotalKb)
            .put("zram_used_kb", mem.zramUsedKb)
            .put("zram_original_kb", mem.zramOrigKb)
    }

    private fun battery(context: Context): JSONObject {
        val battery = BatteryCollector.collect(context)
        return JSONObject()
            .put("level_percent", battery.levelPercent)
            .put("status", battery.status)
            .put("health", battery.health)
            .put("plugged", battery.plugged)
            .put("technology", battery.technology)
            .put("temperature_c", num(battery.temperatureC))
            .put("voltage_v", num(battery.voltageV))
            .put("current_now_ma", battery.currentNowMa)
            .put("current_avg_ma", battery.currentAvgMa)
            .put("charge_counter_uah", battery.chargeCounterUah)
            .put("capacity_uah", battery.capacityUah)
            .put("design_capacity_uah", battery.designCapacityUah)
            .put("cycle_count", battery.cycleCount)
            .put("drain_percent_per_hour", num(battery.drainRatePerHour))
    }

    private fun thermal(): JSONObject {
        val thermal = ThermalCollector.collect()
        val zones = JSONArray()
        thermal.zones.sortedByDescending { it.temperatureC }.forEach { zone ->
            zones.put(
                JSONObject()
                    .put("name", zone.type)
                    .put("temperature_c", num(zone.temperatureC))
            )
        }
        return JSONObject()
            .put("hottest", thermal.hottest)
            .put("max_temperature_c", num(thermal.maxTemperature))
            .put("active_cooling", thermal.coolingDevices.count { it.currentState > 0 })
            .put("zones", zones)
    }

    private fun storage(): JSONObject {
        val storage = StorageCollector.collect()
        val volumes = JSONArray()
        storage.volumes.forEach { volume ->
            volumes.put(
                JSONObject()
                    .put("role", volume.role.name.lowercase())
                    .put("path", volume.path)
                    .put("read_only", volume.readOnly)
                    .put("total_bytes", volume.totalBytes)
                    .put("available_bytes", volume.availableBytes)
            )
        }
        return JSONObject()
            .put("device_capacity_bytes", storage.deviceCapacityBytes)
            .put("lifetime_estimation", storage.lifetimeEstimation ?: JSONObject.NULL)
            .put("lifetime_estimation_b", storage.lifetimeEstimationB ?: JSONObject.NULL)
            .put("pre_eol", storage.preEolInfo ?: JSONObject.NULL)
            .put("volumes", volumes)
    }

    private fun processes(): JSONArray {
        val out = JSONArray()
        ProcessCollector.collect(TOP_PROCESSES, SAMPLE_REUSE_MS).forEach { proc ->
            out.put(
                JSONObject()
                    .put("pid", proc.pid)
                    .put("name", proc.name)
                    .put("uid", proc.uid)
                    .put("cpu_percent", num(proc.cpuPercent))
                    .put("rss_kb", proc.rssKb)
                    .put("threads", proc.threads)
            )
        }
        return out
    }

    private fun hardwareTests(context: Context): JSONObject {
        val results = HardwareTestResults.results(context).value
        val out = JSONObject()
        HardwareTest.entries.forEach { test ->
            val value = when {
                !HardwareTestSupport.isSupported(context, test) -> "unavailable"
                else -> results[test]?.name?.lowercase() ?: "not_run"
            }
            out.put(test.name.lowercase(), value)
        }
        return out
    }

    private fun num(value: Float): Double {
        if (value.isNaN() || value.isInfinite()) return 0.0
        return Math.round(value * 100.0) / 100.0
    }
}
