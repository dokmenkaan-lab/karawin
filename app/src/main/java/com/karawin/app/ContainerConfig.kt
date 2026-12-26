package com.karawin.app

import android.content.Context

enum class WindowsVersion(val label: String, val wineVer: String) {
    WIN10("Windows 10", "win10"),
    WIN11("Windows 11", "win11"),
    WIN7("Windows 7", "win7")
}

enum class Box64Preset(val label: String, val env: Map<String, String>) {
    PERFORMANCE(
        "Performans",
        mapOf(
            "BOX64_DYNAREC" to "1",
            "BOX64_DYNAREC_SAFEFLAGS" to "1",
            "BOX64_DYNAREC_FASTNAN" to "1",
            "BOX64_DYNAREC_FASTROUND" to "1",
            "BOX64_DYNAREC_STRONGMEM" to "0"
        )
    ),
    COMPATIBILITY(
        "Uyumluluk",
        mapOf(
            "BOX64_DYNAREC" to "1",
            "BOX64_DYNAREC_SAFEFLAGS" to "2",
            "BOX64_DYNAREC_STRONGMEM" to "1",
            "BOX64_DYNAREC_BIGBLOCK" to "1"
        )
    ),
    STABILITY(
        "Kararlılık",
        mapOf(
            "BOX64_DYNAREC" to "1",
            "BOX64_DYNAREC_SAFEFLAGS" to "2",
            "BOX64_DYNAREC_STRONGMEM" to "2",
            "BOX64_DYNAREC_BIGBLOCK" to "0"
        )
    )
}

enum class GraphicsBackend(val label: String, val env: Map<String, String>) {
    TURNIP_DXVK(
        "Turnip + DXVK",
        mapOf(
            "MESA_LOADER_DRIVER_OVERRIDE" to "zink",
            "TU_DEBUG" to "noconform",
            "DXVK_HUD" to "0"
        )
    ),
    VIRGL(
        "VirGL (OpenGL)",
        mapOf(
            "GALLIUM_DRIVER" to "virpipe",
            "MESA_GL_VERSION_OVERRIDE" to "4.3"
        )
    ),
    SOFTWARE(
        "Yazılım (LLVMpipe)",
        mapOf(
            "LIBGL_ALWAYS_SOFTWARE" to "1",
            "GALLIUM_DRIVER" to "llvmpipe"
        )
    )
}

data class ContainerConfig(
    val windowsVersion: WindowsVersion = WindowsVersion.WIN10,
    val box64Preset: Box64Preset = Box64Preset.COMPATIBILITY,
    val graphicsBackend: GraphicsBackend = GraphicsBackend.TURNIP_DXVK,
    val resolution: String = "1280x720",
    val darkMode: Boolean = true
)

class ContainerStore(context: Context) {
    private val prefs = context.getSharedPreferences("karawin_prefs", Context.MODE_PRIVATE)

    fun load(): ContainerConfig {
        val win = WindowsVersion.entries.getOrElse(prefs.getInt("win", 0)) { WindowsVersion.WIN10 }
        val box = Box64Preset.entries.getOrElse(prefs.getInt("box", 1)) { Box64Preset.COMPATIBILITY }
        val gfx = GraphicsBackend.entries.getOrElse(prefs.getInt("gfx", 0)) { GraphicsBackend.TURNIP_DXVK }
        val res = prefs.getString("res", "1280x720") ?: "1280x720"
        val dark = prefs.getBoolean("dark", true)
        return ContainerConfig(win, box, gfx, res, dark)
    }

    fun save(config: ContainerConfig) {
        prefs.edit()
            .putInt("win", config.windowsVersion.ordinal)
            .putInt("box", config.box64Preset.ordinal)
            .putInt("gfx", config.graphicsBackend.ordinal)
            .putString("res", config.resolution)
            .putBoolean("dark", config.darkMode)
            .apply()
    }
}
