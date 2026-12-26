package com.karawin.app

import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

data class RuntimeStatus(
    val rootfsDir: File,
    val winePrefixDir: File,
    val hasProot: Boolean,
    val hasBox64: Boolean,
    val hasWine: Boolean
) {
    val isReady: Boolean get() = hasProot && hasBox64 && hasWine
}

class RuntimeEngine(private val baseDir: File) {

    val rootfsDir: File get() = File(baseDir, "rootfs")
    val winePrefixDir: File get() = File(baseDir, "wineprefix")
    val programsDir: File get() = File(baseDir, "programs")

    fun ensureDirectories() {
        rootfsDir.mkdirs()
        File(winePrefixDir, "drive_c/windows/system32").mkdirs()
        programsDir.mkdirs()
    }

    fun inspectStatus(): RuntimeStatus {
        ensureDirectories()
        val proot = findBinary("proot")
        val box64 = findBinary("box64")
        val wine = findBinary("wine64") ?: findBinary("wine")
        return RuntimeStatus(
            rootfsDir = rootfsDir,
            winePrefixDir = winePrefixDir,
            hasProot = proot != null,
            hasBox64 = box64 != null,
            hasWine = wine != null
        )
    }

    private fun findBinary(name: String): File? {
        val candidates = listOf(
            File(rootfsDir, "usr/local/bin/$name"),
            File(rootfsDir, "usr/bin/$name"),
            File(rootfsDir, "bin/$name"),
            File(baseDir, "bin/$name")
        )
        return candidates.firstOrNull { it.exists() && it.isFile }
    }

    fun buildEnvironment(config: ContainerConfig): Map<String, String> {
        val env = LinkedHashMap<String, String>()
        env["WINEPREFIX"] = winePrefixDir.absolutePath
        env["WINEDEBUG"] = "-all"
        env["WINEESYNC"] = "1"
        env["DISPLAY"] = ":0"
        env["KARAWIN_RESOLUTION"] = config.resolution
        env["KARAWIN_WINVER"] = config.windowsVersion.wineVer
        env.putAll(config.box64Preset.env)
        env.putAll(config.graphicsBackend.env)
        return env
    }

    fun buildLaunchCommand(exeFile: File, config: ContainerConfig, peInfo: PeInfo?): List<String> {
        val prootBin = findBinary("proot")?.absolutePath ?: "${rootfsDir.absolutePath}/usr/bin/proot"
        val wineBin = if (peInfo?.is64Bit == true) "/usr/local/bin/wine64" else "/usr/local/bin/wine"
        val cmd = mutableListOf(
            prootBin,
            "--link2symlink",
            "-0",
            "-r", rootfsDir.absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "${programsDir.absolutePath}:/mnt/programs",
            "-b", "${winePrefixDir.absolutePath}:/root/.wine",
            "-w", "/mnt/programs",
            "/usr/local/bin/box64",
            wineBin
        )
        if (peInfo?.isGui != false) {
            cmd.add("explorer")
            cmd.add("/desktop=KARA-WIN,${config.resolution}")
        }
        cmd.add("/mnt/programs/${exeFile.name}")
        return cmd
    }

    fun buildShellCommandString(exeFile: File, config: ContainerConfig, peInfo: PeInfo?): String {
        val envPrefix = buildEnvironment(config).entries.joinToString(" ") { (k, v) -> "$k=$v" }
        val cmd = buildLaunchCommand(exeFile, config, peInfo).joinToString(" ") { arg ->
            if (arg.contains(" ")) "\"$arg\"" else arg
        }
        return "$envPrefix $cmd"
    }

    fun execute(
        exeFile: File,
        config: ContainerConfig,
        peInfo: PeInfo?,
        onLog: (String) -> Unit
    ): Int {
        val status = inspectStatus()
        if (!status.isReady) {
            onLog("HATA: Rootfs bileşenleri eksik.")
            onLog("proot: ${if (status.hasProot) "HAZIR" else "EKSİK"}")
            onLog("box64: ${if (status.hasBox64) "HAZIR" else "EKSİK"}")
            onLog("wine : ${if (status.hasWine) "HAZIR" else "EKSİK"}")
            onLog("ÇÖZÜM: 'ROOTFS İÇE AKTAR' ile proot+box64+wine .tar.gz paketini yükleyin veya 'KOMUTU KOPYALA' ile Termux/ADB üzerinden çalıştırın.")
            return -1
        }

        val command = buildLaunchCommand(exeFile, config, peInfo)
        onLog("BAŞLATILIYOR: ${exeFile.name}")
        onLog("PROFİL: ${config.windowsVersion.label} / ${config.box64Preset.label} / ${config.graphicsBackend.label}")

        return try {
            val pb = ProcessBuilder(command)
            pb.redirectErrorStream(true)
            pb.environment().putAll(buildEnvironment(config))
            val process = pb.start()
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String? = reader.readLine()
                while (line != null) {
                    onLog(line)
                    line = reader.readLine()
                }
            }
            val exitCode = process.waitFor()
            onLog("İŞLEM SONLANDI (ÇIKIŞ KODU: $exitCode)")
            exitCode
        } catch (e: Exception) {
            onLog("ÇALIŞTIRMA HATASI: ${e.message}")
            -2
        }
    }

    /**
     * Extracts a standard POSIX tar or tar.gz rootfs archive into rootfsDir.
     */
    fun importRootfsTar(inputStream: InputStream, isGzip: Boolean, onLog: (String) -> Unit): Int {
        ensureDirectories()
        val stream = if (isGzip) GZIPInputStream(inputStream) else inputStream
        var extracted = 0
        val header = ByteArray(512)
        val rootCanonical = rootfsDir.canonicalPath

        stream.use { s ->
            while (true) {
                val read = readFully(s, header)
                if (read < 512) break
                if (header.all { it == 0.toByte() }) break

                val name = extractString(header, 0, 100)
                val prefix = extractString(header, 345, 155)
                val fullName = if (prefix.isNotEmpty()) "$prefix/$name" else name
                val sizeOctal = extractString(header, 124, 12).trim()
                val fileSize = sizeOctal.toLongOrNull(8) ?: 0L
                val modeOctal = extractString(header, 100, 8).trim()
                val mode = modeOctal.toIntOrNull(8) ?: 0
                val typeFlag = header[156].toInt().toChar()

                val target = File(rootfsDir, fullName.removePrefix("./").removePrefix("/"))
                val safe = target.canonicalPath.startsWith(rootCanonical)

                if (safe && fullName.isNotBlank()) {
                    if (typeFlag == '5') {
                        target.mkdirs()
                    } else if (typeFlag == '0' || typeFlag == '\u0000') {
                        target.parentFile?.mkdirs()
                        target.outputStream().use { out ->
                            var remaining = fileSize
                            val buf = ByteArray(8192)
                            while (remaining > 0) {
                                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                                val n = s.read(buf, 0, toRead)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                remaining -= n
                            }
                        }
                        if ((mode and 0x49) != 0) {
                            target.setExecutable(true, false)
                        }
                        extracted++
                    } else {
                        skipBytes(s, fileSize)
                    }
                } else {
                    skipBytes(s, fileSize)
                }

                val pad = ((512 - (fileSize % 512)) % 512)
                if (pad > 0) skipBytes(s, pad)
            }
        }
        onLog("ROOTFS AKTARILDI: $extracted dosya çıkarıldı.")
        return extracted
    }

    private fun readFully(s: InputStream, buf: ByteArray): Int {
        var offset = 0
        while (offset < buf.size) {
            val n = s.read(buf, offset, buf.size - offset)
            if (n <= 0) break
            offset += n
        }
        return offset
    }

    private fun skipBytes(s: InputStream, count: Long) {
        var remaining = count
        val buf = ByteArray(4096)
        while (remaining > 0) {
            val n = s.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
            if (n <= 0) break
            remaining -= n
        }
    }

    private fun extractString(buf: ByteArray, offset: Int, length: Int): String {
        val sb = StringBuilder()
        for (i in offset until offset + length) {
            val b = buf[i].toInt()
            if (b == 0) break
            sb.append(b.toChar())
        }
        return sb.toString()
    }
}
