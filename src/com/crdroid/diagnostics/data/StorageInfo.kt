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
import android.app.usage.StorageStatsManager
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.system.Os
import android.system.OsConstants
import java.io.File

enum class StorageVolumeRole {
    DATA,
    CACHE,
    SYSTEM,
    SYSTEM_EXT,
    PRODUCT,
    VENDOR,
    EXTERNAL
}

data class StorageVolumeSnapshot(
    val role: StorageVolumeRole,
    val path: String,
    val totalBytes: Long,
    val freeBytes: Long,
    val availableBytes: Long,
    val readOnly: Boolean = false
) {
    val usedBytes get() = (totalBytes - availableBytes).coerceAtLeast(0L)
    val usedPercent get() = if (totalBytes > 0) usedBytes.toFloat() / totalBytes * 100f else 0f
    val availablePercent get() = if (totalBytes > 0) {
        availableBytes.toFloat() / totalBytes * 100f
    } else {
        0f
    }
}

data class StorageSnapshot(
    val volumes: List<StorageVolumeSnapshot>,
    val lifetimeEstimation: String? = null,
    val lifetimeEstimationB: String? = null,
    val preEolInfo: String? = null,
    val deviceCapacityBytes: Long = 0L
) {
    val dataVolume get() = volumes.firstOrNull { it.role == StorageVolumeRole.DATA }
    val deviceCapacityLabel get() = "${deviceCapacityBytes / 1_000_000_000L} GB"
}

object StorageCollector {

    fun collect(): StorageSnapshot {
        val volumes = listOf(
            StorageVolumeRole.DATA to Environment.getDataDirectory(),
            StorageVolumeRole.CACHE to Environment.getDownloadCacheDirectory(),
            StorageVolumeRole.SYSTEM to Environment.getRootDirectory(),
            StorageVolumeRole.SYSTEM_EXT to File("/system_ext"),
            StorageVolumeRole.PRODUCT to File("/product"),
            StorageVolumeRole.VENDOR to File("/vendor"),
            StorageVolumeRole.EXTERNAL to Environment.getExternalStorageDirectory()
        ).mapNotNull { (role, file) ->
            readVolume(role, file)
        }.let { all ->
            // /data/cache and the FUSE view of /data/media are the same filesystem as /data
            // here; listing them again just repeats /data's numbers.
            val data = all.firstOrNull { it.role == StorageVolumeRole.DATA }
            all.filterNot { v ->
                data != null && v !== data &&
                    (v.role == StorageVolumeRole.CACHE || v.role == StorageVolumeRole.EXTERNAL) &&
                    v.totalBytes == data.totalBytes && v.availableBytes == data.availableBytes
            }
        }

        val health = readHealth()

        return StorageSnapshot(
            volumes = volumes,
            lifetimeEstimation = health.lifeA,
            lifetimeEstimationB = health.lifeB,
            preEolInfo = health.eol,
            deviceCapacityBytes = readDeviceCapacity()
        )
    }

    private fun readDeviceCapacity(): Long = runCatching {
        ActivityThread.currentApplication()
            ?.getSystemService(StorageStatsManager::class.java)
            ?.getTotalBytes(StorageManager.UUID_DEFAULT)
    }.getOrNull() ?: 0L

    private fun isReadOnly(path: String): Boolean = runCatching {
        (Os.statvfs(path).f_flag and OsConstants.ST_RDONLY.toLong()) != 0L
    }.getOrDefault(false)

    private fun readVolume(role: StorageVolumeRole, file: File): StorageVolumeSnapshot? {
        if (!file.exists()) return null
        return runCatching {
            val stat = StatFs(file.absolutePath)
            val totalBytes = stat.totalBytes
            if (totalBytes <= 0L) return null
            StorageVolumeSnapshot(
                role = role,
                path = file.absolutePath,
                totalBytes = totalBytes,
                freeBytes = stat.freeBytes,
                availableBytes = stat.availableBytes,
                readOnly = isReadOnly(file.absolutePath)
            )
        }.getOrNull()
    }

    private val UFS_HEALTH_DIRS = listOf(
        "/sys/devices/platform/soc/4804000.ufshc/health_descriptor",
        "/sys/devices/platform/soc/1d84000.ufshc/health_descriptor",
        "/sys/devices/platform/soc/1da4000.ufshc/health_descriptor",
        "/sys/devices/platform/soc/1d87000.ufshc/health_descriptor",
        "/sys/devices/platform/bootdevice/health_descriptor",
        "/sys/class/scsi_host/host0/health_descriptor",
        "/sys/class/block/sdc/device/health_descriptor",
        "/sys/class/block/sda/device/health_descriptor",
        "/sys/class/block/sdb/device/health_descriptor"
    )

    private const val MI_HEALTH_DUMP =
        "/sys/devices/virtual/mi_memory/mi_memory_device/ufshcd0/dump_health_desc"

    private val EMMC_DIRS = listOf(
        "/sys/block/mmcblk0/device",
        "/sys/class/block/mmcblk0/device",
        "/sys/class/mmc_host/mmc0/mmc0:0001",
        "/sys/devices/platform/bootdevice"
    )

    private data class Health(val lifeA: String?, val lifeB: String?, val eol: String?) {
        val empty get() = lifeA == null && lifeB == null && eol == null
    }

    private fun readHealth(): Health {
        for (dir in UFS_HEALTH_DIRS) {
            val health = Health(
                read("$dir/life_time_estimation_a")?.let(::decodeLifeTime),
                read("$dir/life_time_estimation_b")?.let(::decodeLifeTime),
                (read("$dir/eol_info") ?: read("$dir/pre_eol_info"))?.let(::decodeEol)
            )
            if (!health.empty) return health
        }
        read(MI_HEALTH_DUMP)?.let { dump ->
            fun field(name: String) = Regex("$name\\s*=\\s*(0x[0-9a-fA-F]+|[0-9]+)")
                .find(dump)?.groupValues?.get(1)
            val health = Health(
                field("bDeviceLifeTimeEstA")?.let(::decodeLifeTime),
                field("bDeviceLifeTimeEstB")?.let(::decodeLifeTime),
                field("bPreEOLInfo")?.let(::decodeEol)
            )
            if (!health.empty) return health
        }
        for (dir in EMMC_DIRS) {
            val life = read("$dir/life_time")?.split("\\s+".toRegex())
            val health = Health(
                life?.getOrNull(0)?.let(::decodeLifeTime),
                life?.getOrNull(1)?.let(::decodeLifeTime),
                read("$dir/pre_eol_info")?.let(::decodeEol)
            )
            if (!health.empty) return health
        }
        return Health(null, null, null)
    }

    private fun read(path: String): String? =
        runCatching { File(path).readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() }

    private fun parse(hex: String): Int? = hex.lowercase().trim().removePrefix("0x").toIntOrNull(16)

    private fun decodeLifeTime(hex: String): String? {
        val value = parse(hex) ?: return null
        return when (value) {
            in 1..10 -> "${(value - 1) * 10}% - ${value * 10}% used"
            11 -> "Exceeded life expectancy"
            else -> null
        }
    }

    private fun decodeEol(hex: String): String? = when (parse(hex)) {
        1 -> "Normal (< 80% reserved blocks consumed)"
        2 -> "Warning (~ 80% reserved blocks consumed)"
        3 -> "Critical (> 90% reserved blocks consumed)"
        else -> null
    }
}
