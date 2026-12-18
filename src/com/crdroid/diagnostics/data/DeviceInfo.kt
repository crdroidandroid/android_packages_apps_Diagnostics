/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.crdroid.diagnostics.data

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.os.SELinux
import android.os.SystemProperties
import android.view.Display
import androidx.annotation.StringRes
import com.crdroid.diagnostics.R
import com.crdroid.diagnostics.util.formatBytes

data class InfoField(
    val key: String,
    @StringRes val label: Int,
    val value: String
)

data class InfoSection(
    val key: String,
    @StringRes val title: Int,
    val fields: List<InfoField>
)

object DeviceInfoCollector {

    private data class GlInfo(val vendor: String, val renderer: String, val version: String)

    private val glInfo: GlInfo? by lazy { queryGl() }

    fun collect(context: Context): List<InfoSection> = listOf(
        hardware(context),
        display(context),
        graphics(context),
        system(context),
        bootIntegrity(context)
    ).filter { it.fields.isNotEmpty() }

    private fun hardware(context: Context): InfoSection {
        val am = context.getSystemService(ActivityManager::class.java)
        val totalMem = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }.totalMem
        return InfoSection(
            "hardware", R.string.diagnostics_device_hardware, fields(
                "soc_manufacturer" to R.string.diagnostics_device_soc_manufacturer to Build.SOC_MANUFACTURER,
                "soc_model" to R.string.diagnostics_device_soc_model to Build.SOC_MODEL,
                "platform" to R.string.diagnostics_device_platform to prop("ro.board.platform"),
                "hardware" to R.string.diagnostics_device_hardware_name to Build.HARDWARE,
                "board" to R.string.diagnostics_device_board to Build.BOARD,
                "cpu_cores" to R.string.diagnostics_device_cpu_cores to
                    Runtime.getRuntime().availableProcessors().toString(),
                "abis" to R.string.diagnostics_device_abis to Build.SUPPORTED_ABIS.joinToString(),
                "total_ram" to R.string.diagnostics_device_total_ram to
                    totalMem.takeIf { it > 0 }?.let { formatBytes(it) }
            )
        )
    }

    private fun display(context: Context): InfoSection {
        val display = context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: return InfoSection("display", R.string.diagnostics_device_display, emptyList())
        val mode = display.mode
        val rates = display.supportedModes
            .filter {
                it.physicalWidth == mode.physicalWidth && it.physicalHeight == mode.physicalHeight
            }
            .map { "%.0f".format(it.refreshRate) }
            .distinct()
        val hdr = mode.supportedHdrTypes.distinct().map { hdrName(it) }
        return InfoSection(
            "display", R.string.diagnostics_device_display, fields(
                "resolution" to R.string.diagnostics_device_resolution to
                    "${mode.physicalWidth} × ${mode.physicalHeight}",
                "density" to R.string.diagnostics_device_density to
                    "${context.resources.displayMetrics.densityDpi} dpi",
                "refresh_rate" to R.string.diagnostics_device_refresh_rate to
                    "%.0f Hz".format(mode.refreshRate),
                "refresh_rates" to R.string.diagnostics_device_refresh_rates to
                    rates.joinToString(" / ") { "$it Hz" },
                "hdr" to R.string.diagnostics_device_hdr to
                    hdr.ifEmpty { listOf(context.getString(R.string.common_no)) }.joinToString(),
                "wide_color" to R.string.diagnostics_device_wide_color to
                    yesNo(context, display.isWideColorGamut)
            )
        )
    }

    private fun graphics(context: Context): InfoSection {
        val gl = glInfo
        val vulkan = context.packageManager.systemAvailableFeatures
            .firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
            ?.version
            ?.let { "${it shr 22}.${(it shr 12) and 0x3ff}.${it and 0xfff}" }
        return InfoSection(
            "graphics", R.string.diagnostics_device_graphics, fields(
                "gpu_vendor" to R.string.diagnostics_device_gpu_vendor to gl?.vendor,
                "gpu_renderer" to R.string.diagnostics_device_gpu_renderer to gl?.renderer,
                "opengl_es" to R.string.diagnostics_device_opengl_es to gl?.version,
                "vulkan" to R.string.diagnostics_device_vulkan to vulkan
            )
        )
    }

    private fun system(context: Context): InfoSection = InfoSection(
        "system", R.string.diagnostics_device_system, fields(
            "manufacturer" to R.string.diagnostics_device_manufacturer to Build.MANUFACTURER,
            "brand" to R.string.diagnostics_device_brand to Build.BRAND,
            "model" to R.string.label_device to Build.MODEL,
            "device" to R.string.diagnostics_device_codename to Build.DEVICE,
            "android" to R.string.label_android to
                "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
            "security_patch" to R.string.diagnostics_device_security_patch to
                Build.VERSION.SECURITY_PATCH,
            "vendor_security_patch" to R.string.diagnostics_device_vendor_security_patch to
                prop("ro.vendor.build.security_patch"),
            "build" to R.string.label_build to Build.DISPLAY,
            "build_type" to R.string.diagnostics_device_build_type to
                "${Build.TYPE} (${Build.TAGS})",
            "fingerprint" to R.string.diagnostics_device_fingerprint to Build.FINGERPRINT,
            "bootloader" to R.string.diagnostics_device_bootloader to Build.BOOTLOADER,
            "baseband" to R.string.diagnostics_device_baseband to Build.getRadioVersion(),
            "kernel" to R.string.label_kernel to System.getProperty("os.version"),
            "selinux" to R.string.diagnostics_device_selinux to context.getString(
                when {
                    !SELinux.isSELinuxEnabled() -> R.string.diagnostics_device_selinux_disabled
                    SELinux.isSELinuxEnforced() -> R.string.diagnostics_device_selinux_enforcing
                    else -> R.string.diagnostics_device_selinux_permissive
                }
            )
        )
    )

    private fun bootIntegrity(context: Context): InfoSection = InfoSection(
        "boot", R.string.diagnostics_device_boot_integrity, fields(
            "verified_boot_state" to R.string.diagnostics_device_verified_boot to
                prop("ro.boot.verifiedbootstate"),
            "bootloader_locked" to R.string.diagnostics_device_bootloader_locked to
                prop("ro.boot.flash.locked")?.let { yesNo(context, it == "1") },
            "vbmeta_state" to R.string.diagnostics_device_vbmeta_state to
                prop("ro.boot.vbmeta.device_state"),
            "verity_mode" to R.string.diagnostics_device_verity_mode to
                prop("ro.boot.veritymode"),
            "debuggable" to R.string.diagnostics_device_debuggable to
                yesNo(context, prop("ro.debuggable") == "1")
        )
    )

    private fun fields(vararg entries: Pair<Pair<String, Int>, String?>): List<InfoField> =
        entries.mapNotNull { (keyLabel, value) ->
            value?.takeIf { it.isNotBlank() && it != Build.UNKNOWN }
                ?.let { InfoField(keyLabel.first, keyLabel.second, it) }
        }

    private fun prop(key: String): String? =
        SystemProperties.get(key).takeIf { it.isNotBlank() }

    private fun yesNo(context: Context, value: Boolean): String =
        context.getString(if (value) R.string.common_yes else R.string.common_no)

    private fun hdrName(type: Int): String = when (type) {
        Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
        Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
        Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
        Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
        else -> "HDR($type)"
    }

    private fun queryGl(): GlInfo? = runCatching {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 1))
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val attribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE
        )
        check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) && count[0] > 0)
        val context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
        )
        val surface = EGL14.eglCreatePbufferSurface(
            display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0
        )
        try {
            check(EGL14.eglMakeCurrent(display, surface, surface, context))
            GlInfo(
                vendor = GLES20.glGetString(GLES20.GL_VENDOR).orEmpty(),
                renderer = GLES20.glGetString(GLES20.GL_RENDERER).orEmpty(),
                version = GLES20.glGetString(GLES20.GL_VERSION).orEmpty()
            )
        } finally {
            EGL14.eglMakeCurrent(
                display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
            )
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
        }
    }.getOrNull()
}
