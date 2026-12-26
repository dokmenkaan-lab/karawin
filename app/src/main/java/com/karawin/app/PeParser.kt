package com.karawin.app

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class PeInfo(
    val fileName: String,
    val fileSizeBytes: Long,
    val isValidPe: Boolean,
    val architecture: String,
    val is64Bit: Boolean,
    val subsystem: String,
    val isGui: Boolean,
    val sectionCount: Int,
    val entryPointRva: Long,
    val importedDlls: List<String>,
    val requiresDirectX: Boolean,
    val recommendedRunner: String,
    val error: String? = null
)

object PeParser {

    private data class SectionHeader(
        val virtualSize: Long,
        val virtualAddress: Long,
        val rawSize: Long,
        val rawPointer: Long
    )

    fun parse(file: File): PeInfo {
        if (!file.exists() || !file.isFile) {
            return invalid(file.name, 0L, "Dosya bulunamadı.")
        }
        val size = file.length()
        if (size < 64) {
            return invalid(file.name, size, "Dosya geçerli bir Windows PE (.exe) başlığı için çok küçük.")
        }
        return try {
            RandomAccessFile(file, "r").use { raf ->
                parseRandomAccess(raf, file.name, size)
            }
        } catch (e: Exception) {
            invalid(file.name, size, "PE okuma hatası: ${e.message}")
        }
    }

    fun parseBytes(bytes: ByteArray, fileName: String): PeInfo {
        if (bytes.size < 64) {
            return invalid(fileName, bytes.size.toLong(), "Dosya geçerli bir Windows PE (.exe) başlığı için çok küçük.")
        }
        val tmp = File.createTempFile("karawin_pe_", ".bin")
        return try {
            tmp.writeBytes(bytes)
            parse(tmp).copy(fileName = fileName)
        } finally {
            tmp.delete()
        }
    }

    private fun parseRandomAccess(raf: RandomAccessFile, fileName: String, size: Long): PeInfo {
        val dosHeader = ByteArray(64)
        raf.seek(0)
        raf.readFully(dosHeader)

        if (dosHeader[0].toInt() != 'M'.code || dosHeader[1].toInt() != 'Z'.code) {
            return invalid(fileName, size, "MZ imzası bulunamadı. Geçerli bir Windows .exe dosyası değil.")
        }

        val peOffset = ByteBuffer.wrap(dosHeader, 60, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
        if (peOffset < 64 || peOffset + 24 > size) {
            return invalid(fileName, size, "Geçersiz PE başlık konumu.")
        }

        val peSigAndCoff = ByteArray(24)
        raf.seek(peOffset)
        raf.readFully(peSigAndCoff)

        if (peSigAndCoff[0].toInt() != 'P'.code ||
            peSigAndCoff[1].toInt() != 'E'.code ||
            peSigAndCoff[2].toInt() != 0 ||
            peSigAndCoff[3].toInt() != 0
        ) {
            return invalid(fileName, size, "PE\\0\\0 imzası doğrulanamadı.")
        }

        val coff = ByteBuffer.wrap(peSigAndCoff, 4, 20).order(ByteOrder.LITTLE_ENDIAN)
        val machine = coff.short.toInt() and 0xFFFF
        val numberOfSections = coff.short.toInt() and 0xFFFF
        coff.int // TimeDateStamp
        coff.int // PointerToSymbolTable
        coff.int // NumberOfSymbols
        val sizeOfOptionalHeader = coff.short.toInt() and 0xFFFF
        coff.short // Characteristics

        val archName = when (machine) {
            0x014c -> "x86 (32-bit)"
            0x8664 -> "x86_64 (64-bit)"
            0xAA64 -> "ARM64"
            0x01c0, 0x01c4 -> "ARM (32-bit)"
            else -> "Bilinmeyen (0x${machine.toString(16).uppercase()})"
        }

        val optOffset = peOffset + 24
        if (sizeOfOptionalHeader < 96 || optOffset + sizeOfOptionalHeader > size) {
            return invalid(fileName, size, "PE Optional Header eksik veya bozuk.")
        }

        val optBytes = ByteArray(sizeOfOptionalHeader)
        raf.seek(optOffset)
        raf.readFully(optBytes)
        val opt = ByteBuffer.wrap(optBytes).order(ByteOrder.LITTLE_ENDIAN)

        val magic = opt.short.toInt() and 0xFFFF
        val is64Bit = magic == 0x20B
        if (magic != 0x10B && magic != 0x20B) {
            return invalid(fileName, size, "Desteklenmeyen PE magic: 0x${magic.toString(16)}")
        }

        val entryPointRva = ByteBuffer.wrap(optBytes, 16, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
        val subsystemCode = if (optBytes.size >= 70) {
            ByteBuffer.wrap(optBytes, 68, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
        } else 0

        val subsystemName = when (subsystemCode) {
            1 -> "Native"
            2 -> "Windows GUI (Masaüstü)"
            3 -> "Windows CUI (Konsol)"
            9 -> "Windows CE GUI"
            10 -> "EFI Uygulaması"
            else -> "Diğer ($subsystemCode)"
        }
        val isGui = subsystemCode == 2

        val dataDirOffset = if (is64Bit) 112 else 96
        val importRva = if (optBytes.size >= dataDirOffset + 16) {
            ByteBuffer.wrap(optBytes, dataDirOffset + 8, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
        } else 0L

        val sectionsOffset = optOffset + sizeOfOptionalHeader
        val sections = mutableListOf<SectionHeader>()
        if (numberOfSections in 1..96 && sectionsOffset + numberOfSections * 40L <= size) {
            val secBuf = ByteArray(numberOfSections * 40)
            raf.seek(sectionsOffset)
            raf.readFully(secBuf)
            for (i in 0 until numberOfSections) {
                val base = i * 40
                val bb = ByteBuffer.wrap(secBuf, base + 8, 16).order(ByteOrder.LITTLE_ENDIAN)
                val vSize = bb.int.toLong() and 0xFFFFFFFFL
                val vAddr = bb.int.toLong() and 0xFFFFFFFFL
                val rSize = bb.int.toLong() and 0xFFFFFFFFL
                val rPtr = bb.int.toLong() and 0xFFFFFFFFL
                sections.add(SectionHeader(vSize, vAddr, rSize, rPtr))
            }
        }

        val dlls = if (importRva > 0L && sections.isNotEmpty()) {
            readImportedDlls(raf, size, importRva, sections)
        } else {
            emptyList()
        }

        val requiresDx = dlls.any { dll ->
            val lower = dll.lowercase()
            lower.startsWith("d3d") || lower.startsWith("dxgi") || lower.startsWith("ddraw") || lower.startsWith("xinput")
        }

        val runner = buildString {
            append(if (is64Bit) "Box64 + Wine64" else "Box64 (WoW64) + Wine")
            if (requiresDx) append(" + DXVK")
            if (isGui) append(" + X11") else append(" (Konsol)")
        }

        return PeInfo(
            fileName = fileName,
            fileSizeBytes = size,
            isValidPe = true,
            architecture = archName,
            is64Bit = is64Bit,
            subsystem = subsystemName,
            isGui = isGui,
            sectionCount = numberOfSections,
            entryPointRva = entryPointRva,
            importedDlls = dlls,
            requiresDirectX = requiresDx,
            recommendedRunner = runner
        )
    }

    private fun rvaToOffset(rva: Long, sections: List<SectionHeader>): Long? {
        for (sec in sections) {
            val span = maxOf(sec.virtualSize, sec.rawSize)
            if (rva >= sec.virtualAddress && rva < sec.virtualAddress + span) {
                return sec.rawPointer + (rva - sec.virtualAddress)
            }
        }
        return null
    }

    private fun readImportedDlls(
        raf: RandomAccessFile,
        fileSize: Long,
        importRva: Long,
        sections: List<SectionHeader>
    ): List<String> {
        val startOffset = rvaToOffset(importRva, sections) ?: return emptyList()
        val result = mutableListOf<String>()
        val desc = ByteArray(20)
        var cursor = startOffset
        var guard = 0
        while (cursor + 20 <= fileSize && guard < 128) {
            raf.seek(cursor)
            raf.readFully(desc)
            val nameRva = ByteBuffer.wrap(desc, 12, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            val firstThunk = ByteBuffer.wrap(desc, 16, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            if (nameRva == 0L && firstThunk == 0L) break
            val nameOffset = rvaToOffset(nameRva, sections)
            if (nameOffset != null && nameOffset < fileSize) {
                val dllName = readCString(raf, nameOffset, fileSize)
                if (dllName.isNotBlank()) result.add(dllName)
            }
            cursor += 20
            guard++
        }
        return result.distinct()
    }

    private fun readCString(raf: RandomAccessFile, offset: Long, fileSize: Long): String {
        val sb = StringBuilder()
        raf.seek(offset)
        var count = 0
        while (offset + count < fileSize && count < 128) {
            val b = raf.read()
            if (b <= 0) break
            if (b in 32..126) sb.append(b.toChar())
            count++
        }
        return sb.toString()
    }

    private fun invalid(fileName: String, size: Long, error: String): PeInfo = PeInfo(
        fileName = fileName,
        fileSizeBytes = size,
        isValidPe = false,
        architecture = "-",
        is64Bit = false,
        subsystem = "-",
        isGui = false,
        sectionCount = 0,
        entryPointRva = 0L,
        importedDlls = emptyList(),
        requiresDirectX = false,
        recommendedRunner = "-",
        error = error
    )
}
