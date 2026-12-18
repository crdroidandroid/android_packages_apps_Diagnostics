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

import android.app.ActivityThread
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class DrainSample(
    val timestamp: Long,
    val levelPercent: Int,
    val currentMa: Int,
    val currentAvgMa: Int,
    val voltageV: Float,
    val temperatureC: Float,
    val screenOn: Boolean,
    val charging: Boolean
)

data class DrainWindow(
    val label: String,
    val durationMs: Long,
    val drainPercent: Float,
    val drainPerHour: Float,
    val avgCurrentMa: Float,
    val avgTempC: Float,
    val screenOnPercent: Float,
    val sampleCount: Int
)

data class DrainSummary(
    val currentLevel: Int,
    val currentMa: Int,
    val isCharging: Boolean,
    val isScreenOn: Boolean,
    val instantDrainPerHour: Float,
    val last5minDrain: DrainWindow,
    val last15minDrain: DrainWindow,
    val last30minDrain: DrainWindow,
    val last1hrDrain: DrainWindow,
    val screenOnDrainPerHour: Float,
    val screenOffDrainPerHour: Float,
    val samples: List<DrainSample>,
    val hourlyBreakdown: List<HourlyDrain>
)

data class HourlyDrain(
    val hour: String,
    val drainPercent: Float,
    val avgCurrentMa: Float,
    val screenOnPercent: Float
)

data class ScreenStateStats(
    val screenOn: Boolean,
    val durationMs: Long,
    val drainPercent: Float,
    val mahConsumed: Float,
    val avgCurrentMa: Float,
    val drainPerHour: Float
)

data class MonitorBreakdown(
    val screenOn: ScreenStateStats,
    val screenOff: ScreenStateStats,
    val sessionDurationMs: Long,
    val totalDrainPercent: Float,
    val deviceScreenOnDurationMs: Long,
    val deviceScreenOffDurationMs: Long,
    val hasDeviceScreenDurations: Boolean,
    val deepSleepDurationMs: Long,
    val awakeDurationMs: Long
)

object DrainTracker {

    private val samples = CopyOnWriteArrayList<DrainSample>()
    private val currentReadings = CopyOnWriteArrayList<Int>()
    private const val MAX_SAMPLES = 3600
    private const val MAX_MAH_SEGMENT_MS = 120_000L

    @Volatile
    var isTracking = false
        private set

    @Volatile private var capacityUah = 0

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var samplerJob: Job? = null
    private const val SAMPLE_INTERVAL_MS = 5_000L

    @Synchronized
    fun startTracking(poll: Boolean = true) {
        isTracking = true
        samples.clear()
        currentReadings.clear()
        samplerJob?.cancel()
        samplerJob = if (poll) {
            scope.launch {
                while (isActive && isTracking) {
                    ActivityThread.currentApplication()?.let { app ->
                        runCatching { recordSample(app) }
                    }
                    delay(SAMPLE_INTERVAL_MS)
                }
            }
        } else {
            null
        }
    }

    @Synchronized
    fun stopTracking() {
        isTracking = false
        samplerJob?.cancel()
        samplerJob = null
    }

    fun recordSample(context: Context) {
        if (!isTracking) return
        recordSample(
            context,
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        )
    }

    fun recordBatteryEvent(context: Context, batteryIntent: Intent) {
        if (!isTracking) return
        recordSample(context, batteryIntent)
    }

    private fun recordSample(context: Context, batteryIntent: Intent?) {
        if (!isTracking) return

        val bm = context.getSystemService(BatteryManager::class.java)
        val pm = context.getSystemService(PowerManager::class.java)

        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        if (level < 0 || scale <= 0) return

        val statusInt = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pluggedInt = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val tempRaw = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val voltageRaw = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val currentNow = normalizeBatteryCurrentMa(
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
        )
        val currentAvg = normalizeBatteryCurrentMa(
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE) ?: 0
        )
        val screenOn = pm?.isInteractive ?: true
        val charging = pluggedInt != 0 || statusInt == BatteryManager.BATTERY_STATUS_CHARGING

        val levelPercent = if (scale > 0) level * 100 / scale else level
        val chargeCounter = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) ?: 0
        capacityUah = readBatteryCapacity().takeIf { it > 0 }
            ?: if (chargeCounter > 0 && levelPercent > 0) {
                (chargeCounter.toLong() * 100 / levelPercent).toInt()
            } else {
                capacityUah
            }

        val sample = DrainSample(
            timestamp = System.currentTimeMillis(),
            levelPercent = levelPercent,
            currentMa = currentNow,
            currentAvgMa = currentAvg,
            voltageV = if (voltageRaw > 1000) voltageRaw / 1000f else voltageRaw.toFloat(),
            temperatureC = tempRaw / 10f,
            screenOn = screenOn,
            charging = charging
        )

        samples.add(sample)
        currentReadings.add(currentNow)

        while (samples.size > MAX_SAMPLES) {
            samples.removeAt(0)
        }
        while (currentReadings.size > MAX_SAMPLES) {
            currentReadings.removeAt(0)
        }
    }

    fun getSummary(): DrainSummary? {
        if (samples.isEmpty()) return null
        val latest = samples.last()
        val now = latest.timestamp

        val instantDrain = if (!latest.charging && currentReadings.size >= 3) {
            val avgMa = currentReadings.takeLast(5).map { abs(it) }.average().toFloat()
            estimateDrainPerHour(avgMa)
        } else {
            0f
        }

        val snapshot = samples.toList()
        val screenOnDrain = computeStateRate(snapshot, screenOn = true)
        val screenOffDrain = computeStateRate(snapshot, screenOn = false)

        return DrainSummary(
            currentLevel = latest.levelPercent,
            currentMa = latest.currentMa,
            isCharging = latest.charging,
            isScreenOn = latest.screenOn,
            instantDrainPerHour = instantDrain,
            last5minDrain = computeWindow("5 min", now, 5 * 60_000L),
            last15minDrain = computeWindow("15 min", now, 15 * 60_000L),
            last30minDrain = computeWindow("30 min", now, 30 * 60_000L),
            last1hrDrain = computeWindow("1 hour", now, 60 * 60_000L),
            screenOnDrainPerHour = screenOnDrain,
            screenOffDrainPerHour = screenOffDrain,
            samples = samples.toList(),
            hourlyBreakdown = computeHourlyBreakdown()
        )
    }

    fun getBreakdown(context: Context): MonitorBreakdown? {
        val snapshot = samples.toList()
        if (snapshot.isEmpty()) return null

        var onMs = 0L
        var offMs = 0L
        var onMah = 0f
        var offMah = 0f
        var onDrain = 0f
        var offDrain = 0f
        val now = System.currentTimeMillis()

        for (i in 1 until snapshot.size) {
            val prev = snapshot[i - 1]
            val cur = snapshot[i]
            val dt = (cur.timestamp - prev.timestamp).coerceAtLeast(0L)
            if (dt == 0L) continue

            if (prev.screenOn) {
                onMs += dt
            } else {
                offMs += dt
            }
            if (prev.charging || cur.charging) continue

            val hours = dt / 3_600_000f
            val mah = if (dt <= MAX_MAH_SEGMENT_MS) {
                abs(prev.currentMa.toFloat()) * hours
            } else {
                0f
            }
            val drop = (prev.levelPercent - cur.levelPercent).coerceAtLeast(0).toFloat()

            if (prev.screenOn) {
                onMah += mah
                onDrain += drop
            } else {
                offMah += mah
                offDrain += drop
            }
        }

        val latest = snapshot.last()
        val activeDt = (now - latest.timestamp).coerceAtLeast(0L)
        if (activeDt > 0) {
            if (latest.screenOn) {
                onMs += activeDt
            } else {
                offMs += activeDt
            }
        }

        val deviceUsage = DeviceUsageCollector.collect(context)
        val sampleWindowMs = if (snapshot.size >= 2) {
            snapshot.last().timestamp - snapshot.first().timestamp
        } else {
            activeDt
        }
        val sessionMs = maxOf(onMs + offMs, sampleWindowMs)
        return MonitorBreakdown(
            screenOn = buildStateStats(true, onMs, onDrain, onMah),
            screenOff = buildStateStats(false, offMs, offDrain, offMah),
            sessionDurationMs = sessionMs,
            totalDrainPercent = onDrain + offDrain,
            deviceScreenOnDurationMs = deviceUsage.screenOnDurationMs,
            deviceScreenOffDurationMs = deviceUsage.screenOffDurationMs,
            hasDeviceScreenDurations = deviceUsage.hasScreenDurations,
            deepSleepDurationMs = deviceUsage.deepSleepDurationMs,
            awakeDurationMs = deviceUsage.awakeDurationMs
        )
    }

    private fun buildStateStats(
        screenOn: Boolean,
        durationMs: Long,
        drainPercent: Float,
        mahConsumed: Float
    ): ScreenStateStats {
        val hours = durationMs / 3_600_000f
        val avgCurrent = if (hours > 0f) mahConsumed / hours else 0f
        val drainPerHour = if (hours > 0f) drainPercent / hours else 0f
        return ScreenStateStats(
            screenOn,
            durationMs,
            drainPercent,
            mahConsumed,
            avgCurrent,
            drainPerHour
        )
    }

    private fun computeWindow(label: String, now: Long, windowMs: Long): DrainWindow {
        val windowSamples = samples.filter { now - it.timestamp <= windowMs }
        if (windowSamples.size < 2) return DrainWindow(label, windowMs, 0f, 0f, 0f, 0f, 0f, 0)
        val elapsed = windowSamples.last().timestamp - windowSamples.first().timestamp
        val stats = dischargeStats(windowSamples)
        return DrainWindow(
            label = label,
            durationMs = elapsed,
            drainPercent = stats.drop,
            drainPerHour = stats.ratePerHour(),
            avgCurrentMa = stats.avgCurrentMa,
            avgTempC = windowSamples.map { it.temperatureC }.average().toFloat(),
            screenOnPercent = windowSamples.count { it.screenOn }.toFloat() /
                windowSamples.size * 100f,
            sampleCount = windowSamples.size
        )
    }

    private class DischargeStats(
        val durationMs: Long,
        val drop: Float,
        val avgCurrentMa: Float,
        val capacityMah: Float
    ) {
        fun ratePerHour(): Float {
            val hours = durationMs / 3_600_000f
            if (hours <= 0f) return 0f
            if (capacityMah > 0f && avgCurrentMa > 0f) return avgCurrentMa / capacityMah * 100f
            return if (durationMs >= 600_000L) drop / hours else 0f
        }
    }

    private fun dischargeStats(
        list: List<DrainSample>,
        filter: (DrainSample) -> Boolean = { true }
    ): DischargeStats {
        var durationMs = 0L
        var drop = 0f
        var mah = 0f
        var mahMs = 0L
        for (k in 1 until list.size) {
            val prev = list[k - 1]
            val cur = list[k]
            if (prev.charging || cur.charging || !filter(prev)) continue
            val dt = (cur.timestamp - prev.timestamp).coerceAtLeast(0L)
            if (dt == 0L) continue
            durationMs += dt
            drop += (prev.levelPercent - cur.levelPercent).coerceAtLeast(0)
            if (dt <= MAX_MAH_SEGMENT_MS) {
                mah += abs(prev.currentMa) * (dt / 3_600_000f)
                mahMs += dt
            }
        }
        val avgCurrent = if (mahMs > 0) mah / (mahMs / 3_600_000f) else 0f
        return DischargeStats(durationMs, drop, avgCurrent, capacityUah / 1000f)
    }

    private fun computeStateRate(list: List<DrainSample>, screenOn: Boolean): Float {
        val stats = dischargeStats(list) { it.screenOn == screenOn }
        return if (stats.durationMs >= 60_000L) stats.ratePerHour() else 0f
    }

    private fun computeHourlyBreakdown(): List<HourlyDrain> {
        if (samples.size < 2) return emptyList()
        val sdf = SimpleDateFormat("HH:mm", Locale.US)
        val bucketMs = 3_600_000L
        val result = mutableListOf<HourlyDrain>()
        val snapshot = samples.toList()
        val last = snapshot.last().timestamp
        var bucketStart = snapshot.first().timestamp

        while (bucketStart < last) {
            val bucketEnd = bucketStart + bucketMs
            val bucketSamples = snapshot.filter { it.timestamp in bucketStart until bucketEnd }
            if (bucketSamples.size >= 2) {
                val stats = dischargeStats(bucketSamples)
                result.add(
                    HourlyDrain(
                        hour = sdf.format(Date(bucketStart)),
                        drainPercent = stats.drop,
                        avgCurrentMa = stats.avgCurrentMa,
                        screenOnPercent = bucketSamples.count { it.screenOn }
                            .toFloat() / bucketSamples.size * 100f
                    )
                )
            }
            bucketStart = bucketEnd
        }
        return result
    }

    private fun estimateDrainPerHour(avgMa: Float): Float {
        val capacityUah = capacityUah
        if (capacityUah <= 0) return 0f
        val absMa = abs(avgMa)
        return (absMa / (capacityUah / 1000f)) * 100f
    }

    private fun readBatteryCapacity(): Int {
        val paths = listOf(
            "/sys/class/power_supply/battery/charge_full",
            "/sys/class/power_supply/Battery/charge_full"
        )
        for (path in paths) {
            val file = File(path)
            if (file.exists()) {
                return runCatching { file.readText().trim().toInt() }.getOrDefault(0)
            }
        }
        return 0
    }

    fun exportDrainLog(): String {
        val sb = StringBuilder()
        val sdf = SimpleDateFormat("HH:mm:ss", Locale.US)
        sb.appendLine("== DRAIN LOG ==")
        sb.appendLine(
            "%-10s %5s %6s %6s %5s %4s %5s".format(
                "Time",
                "Level",
                "mA",
                "AvgmA",
                "Temp",
                "Scr",
                "Chg"
            )
        )
        samples.forEach { s ->
            sb.appendLine("%-10s %4d%% %5dmA %5dmA %4.1f°C %4s %4s".format(
                sdf.format(Date(s.timestamp)),
                s.levelPercent,
                s.currentMa,
                s.currentAvgMa,
                s.temperatureC,
                if (s.screenOn) "ON" else "OFF",
                if (s.charging) "YES" else "NO"
            ))
        }
        return sb.toString()
    }
}
