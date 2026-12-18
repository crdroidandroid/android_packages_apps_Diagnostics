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

import android.app.ActivityManager
import android.app.ActivityThread
import android.os.Debug
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class ProcessSnapshot(
    val pid: Int,
    val name: String,
    val state: String,
    val cpuPercent: Float,
    val rssKb: Long,
    val threads: Int,
    val uid: Int,
    val oomAdj: Int
)

object ProcessCollector {

    private val clkTck = 100L
    private val lock = Any()
    private var previousTicks = mutableMapOf<Int, Pair<Long, Long>>()
    private var previousUidTicks = mutableMapOf<Int, Long>()
    @Volatile
    private var previousSystemTotal: Long = 0L

    private var last: List<ProcessSnapshot> = emptyList()
    private var lastAtMs = 0L

    /** CPU% is measured against the previous call; see [CpuCollector.collect]. */
    fun collect(topN: Int = 30, maxAgeMs: Long = 0L): List<ProcessSnapshot> =
        synchronized(lock) {
            val fresh = maxAgeMs > 0 && lastAtMs > 0 &&
                android.os.SystemClock.elapsedRealtime() - lastAtMs <= maxAgeMs
            if (!fresh) {
                last = sample()
                lastAtMs = android.os.SystemClock.elapsedRealtime()
            }
            last.take(topN)
        }

    internal fun runningAppProcesses(): List<ActivityManager.RunningAppProcessInfo> {
        val am = activityManager() ?: return emptyList()
        return runCatching { am.runningAppProcesses }.getOrNull().orEmpty().filter { it.pid > 0 }
    }

    internal fun processMemoryInfo(pids: List<Int>): Array<Debug.MemoryInfo>? {
        if (pids.isEmpty()) return null
        val am = activityManager() ?: return null
        return runCatching { am.getProcessMemoryInfo(pids.toIntArray()) }.getOrNull()
    }

    private val deniedPids: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    internal fun isReadable(info: ActivityManager.RunningAppProcessInfo): Boolean =
        info.uid == android.os.Process.myUid() && info.processName != "system" &&
            info.pid !in deniedPids

    internal fun markUnreadable(pid: Int) {
        deniedPids.add(pid)
    }

    internal fun retainLivePids(live: Collection<Int>) {
        deniedPids.retainAll(live.toSet())
    }

    private fun activityManager(): ActivityManager? = runCatching {
        ActivityThread.currentApplication()?.getSystemService(ActivityManager::class.java)
    }.getOrNull()

    private fun sample(): List<ProcessSnapshot> {
        val systemTotal = readSystemTotalTicks()
        val systemDelta = systemTotal - previousSystemTotal

        val infos = runningAppProcesses()
        val memInfos = processMemoryInfo(infos.map { it.pid })
        val processes = mutableListOf<ProcessSnapshot>()
        val unreadable = mutableListOf<Pair<ActivityManager.RunningAppProcessInfo, Long>>()

        retainLivePids(infos.map { it.pid })
        infos.forEachIndexed { index, info ->
            val pidDir = File("/proc/${info.pid}")
            val stat = if (isReadable(info)) {
                readProcStat(pidDir).also { if (it == null) markUnreadable(info.pid) }
            } else {
                null
            }
            if (stat == null) {
                unreadable.add(info to (memInfos?.getOrNull(index)?.totalRss?.toLong() ?: 0L))
                return@forEachIndexed
            }
            val status = readProcStatus(pidDir)

            val totalTicks = stat.utime + stat.stime
            val prev = previousTicks[info.pid]
            val cpuPercent = if (prev != null && systemDelta > 0) {
                val tickDelta = totalTicks - prev.first
                (tickDelta.toFloat() / systemDelta * 100f).coerceIn(0f, 800f)
            } else {
                0f
            }
            previousTicks[info.pid] = Pair(totalTicks, systemTotal)

            val oomAdj = runCatching {
                File(pidDir, "oom_score_adj").readText().trim().toInt()
            }.getOrDefault(0)

            processes.add(
                ProcessSnapshot(
                    pid = info.pid,
                    name = info.processName,
                    state = stat.state,
                    cpuPercent = cpuPercent,
                    rssKb = status.rssKb,
                    threads = stat.numThreads,
                    uid = info.uid,
                    oomAdj = oomAdj
                )
            )
        }

        processes.addAll(buildUnreadable(unreadable, processes, systemDelta))

        previousSystemTotal = systemTotal
        previousTicks.keys.retainAll(processes.map { it.pid }.toSet())

        return processes.sortedByDescending { it.cpuPercent }
    }

    private fun buildUnreadable(
        infos: List<Pair<ActivityManager.RunningAppProcessInfo, Long>>,
        known: List<ProcessSnapshot>,
        systemDelta: Long
    ): List<ProcessSnapshot> {
        if (infos.isEmpty()) return emptyList()

        val uidTicks = readUidCpuTicks()
        val knownCpuByUid = known.groupBy { it.uid }
            .mapValues { (_, list) -> list.sumOf { it.cpuPercent.toDouble() }.toFloat() }
        val uidCpu = mutableMapOf<Int, Float>()
        for (uid in infos.map { it.first.uid }.toSet()) {
            val ticks = uidTicks[uid] ?: continue
            val prev = previousUidTicks[uid]
            if (prev != null && systemDelta > 0) {
                val pct = (ticks - prev).toFloat() / systemDelta * 100f - (knownCpuByUid[uid] ?: 0f)
                uidCpu[uid] = pct.coerceIn(0f, 800f)
            }
        }
        previousUidTicks = uidTicks.toMutableMap()

        val mainPidByUid = infos.map { it.first }.groupBy { it.uid }.mapValues { (_, list) ->
            (list.firstOrNull { !it.processName.contains(':') } ?: list.first()).pid
        }

        return infos.map { (info, rssKb) ->
            ProcessSnapshot(
                pid = info.pid,
                name = info.processName,
                state = "S",
                cpuPercent = if (mainPidByUid[info.uid] == info.pid) uidCpu[info.uid] ?: 0f else 0f,
                rssKb = rssKb,
                threads = 0,
                uid = info.uid,
                oomAdj = 0
            )
        }
    }

    private fun readUidCpuTicks(): Map<Int, Long> {
        val result = mutableMapOf<Int, Long>()
        runCatching {
            File("/proc/uid_cputime/show_uid_stat").forEachLine { line ->
                val parts = line.split(":")
                if (parts.size != 2) return@forEachLine
                val uid = parts[0].trim().toIntOrNull() ?: return@forEachLine
                val times = parts[1].trim().split("\\s+".toRegex())
                val userUs = times.getOrNull(0)?.toLongOrNull() ?: 0L
                val sysUs = times.getOrNull(1)?.toLongOrNull() ?: 0L
                result[uid] = (userUs + sysUs) / (1_000_000L / clkTck)
            }
        }
        return result
    }

    private data class ProcStat(
        val comm: String,
        val state: String,
        val utime: Long,
        val stime: Long,
        val numThreads: Int
    )

    private data class ProcStatus(
        val uid: Int,
        val rssKb: Long
    )

    private fun readProcStat(pidDir: File): ProcStat? {
        val line = runCatching { File(pidDir, "stat").readText() }.getOrNull() ?: return null
        val commStart = line.indexOf('(')
        val commEnd = line.lastIndexOf(')')
        if (commStart < 0 || commEnd < 0) return null

        val comm = line.substring(commStart + 1, commEnd)
        val rest = line.substring(commEnd + 2).split(" ")
        if (rest.size < 18) return null

        return ProcStat(
            comm = comm,
            state = rest[0],
            utime = rest[11].toLongOrNull() ?: 0L,
            stime = rest[12].toLongOrNull() ?: 0L,
            numThreads = rest[17].toIntOrNull() ?: 1
        )
    }

    private fun readProcStatus(pidDir: File): ProcStatus {
        var uid = 0
        var rssKb = 0L
        runCatching {
            File(pidDir, "status").forEachLine { line ->
                when {
                    line.startsWith("Uid:") -> {
                        uid = line.split("\\s+".toRegex()).getOrNull(1)?.toIntOrNull() ?: 0
                    }
                    line.startsWith("VmRSS:") -> {
                        rssKb = line.split("\\s+".toRegex()).getOrNull(1)?.toLongOrNull() ?: 0L
                    }
                }
            }
        }
        return ProcStatus(uid, rssKb)
    }

    private fun readSystemTotalTicks(): Long {
        val line = runCatching { File("/proc/stat").readLines().first { it.startsWith("cpu ") } }.getOrNull()
            ?: return 0L
        return line.trim().split("\\s+".toRegex()).drop(1).sumOf { it.toLongOrNull() ?: 0L }
    }
}
