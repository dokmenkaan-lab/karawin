package com.karawin.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * KARA-WIN: Android üzerinde Windows (.exe) programları için Box64 + Wine çalıştırıcı.
 * Tasarım kuralı: Sıfır kutucuk, yalnızca saf kara (#000000) veya saf beyaz (#FFFFFF).
 */
class MainActivity : AppCompatActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var store: ContainerStore
    private lateinit var engine: RuntimeEngine
    private var config = ContainerConfig()

    private var selectedExeFile: File? = null
    private var selectedPeInfo: PeInfo? = null
    private val logs = mutableListOf<String>()

    private lateinit var rootScroll: ScrollView
    private lateinit var rootContainer: LinearLayout

    private val pickExeLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) handlePickedExe(uri)
    }

    private val pickRootfsLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) handlePickedRootfs(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ContainerStore(this)
        engine = RuntimeEngine(filesDir)
        config = store.load()

        rootScroll = ScrollView(this).apply {
            isFillViewport = true
        }
        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(24)
            setPadding(pad, dp(48), pad, dp(48))
        }
        rootScroll.addView(rootContainer)
        setContentView(rootScroll)

        appendLog("KARA-WIN v1.0.0 hazır.")
        appendLog("Çalışma dizini: ${filesDir.absolutePath}")
        renderUi()
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private fun bgColor(): Int = if (config.darkMode) Color.BLACK else Color.WHITE
    private fun fgColor(): Int = if (config.darkMode) Color.WHITE else Color.BLACK

    private fun applySystemBars() {
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.statusBarColor = bgColor()
        window.navigationBarColor = bgColor()
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !config.darkMode
        controller.isAppearanceLightNavigationBars = !config.darkMode
    }

    private fun renderUi() {
        applySystemBars()
        rootScroll.setBackgroundColor(bgColor())
        rootContainer.setBackgroundColor(bgColor())
        rootContainer.removeAllViews()

        val status = engine.inspectStatus()

        // ÜST BAŞLIK + KARA/BEYAZ GEÇİŞİ
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        headerRow.addView(
            monoText("KARA-WIN", 28f, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        headerRow.addView(
            actionText(if (config.darkMode) "BEYAZ" else "KARA") {
                config = config.copy(darkMode = !config.darkMode)
                store.save(config)
                renderUi()
            }
        )
        rootContainer.addView(headerRow)
        rootContainer.addView(monoText("ANDROID İÇİN WINDOWS (.EXE) ÇALIŞTIRICI — BOX64 + WINE", 12f, topMargin = 6))
        addRule()

        // 1. PROGRAM SEÇİMİ VE PE ANALİZİ
        rootContainer.addView(sectionHeading("01 / WINDOWS PROGRAMI (.EXE)"))
        rootContainer.addView(
            actionText("→ .EXE DOSYASI SEÇ") {
                pickExeLauncher.launch(arrayOf("*/*"))
            }
        )

        val pe = selectedPeInfo
        if (pe == null) {
            rootContainer.addView(monoText("Henüz .exe seçilmedi.", 13f, topMargin = 10))
        } else if (!pe.isValidPe) {
            rootContainer.addView(monoText("DOSYA: ${pe.fileName}", 13f, bold = true, topMargin = 10))
            rootContainer.addView(monoText("HATA : ${pe.error}", 13f, topMargin = 4))
        } else {
            val kb = (pe.fileSizeBytes / 1024L).coerceAtLeast(1L)
            rootContainer.addView(monoText("DOSYA     : ${pe.fileName} ($kb KB)", 13f, bold = true, topMargin = 10))
            rootContainer.addView(monoText("MİMARİ    : ${pe.architecture}", 13f, topMargin = 4))
            rootContainer.addView(monoText("ALT SİSTEM: ${pe.subsystem}", 13f, topMargin = 4))
            rootContainer.addView(monoText("BÖLÜMLER  : ${pe.sectionCount}  |  GİRİŞ: 0x${pe.entryPointRva.toString(16).uppercase()}", 13f, topMargin = 4))
            rootContainer.addView(monoText("DIRECTX   : ${if (pe.requiresDirectX) "EVET (DXVK ÖNERİLİR)" else "HAYIR"}", 13f, topMargin = 4))
            rootContainer.addView(monoText("MOTOR     : ${pe.recommendedRunner}", 13f, topMargin = 4))
            if (pe.importedDlls.isNotEmpty()) {
                val preview = pe.importedDlls.take(10).joinToString(", ")
                rootContainer.addView(monoText("DLL LİSTE : $preview", 12f, topMargin = 4))
            }
        }
        addRule()

        // 2. KONTEYNER AYARLARI (DOKUNARAK DEĞİŞTİR)
        rootContainer.addView(sectionHeading("02 / KONTEYNER AYARLARI"))
        rootContainer.addView(
            settingRow("WINDOWS SÜRÜMÜ", config.windowsVersion.label) {
                val next = WindowsVersion.entries[(config.windowsVersion.ordinal + 1) % WindowsVersion.entries.size]
                config = config.copy(windowsVersion = next)
                store.save(config)
                renderUi()
            }
        )
        rootContainer.addView(
            settingRow("BOX64 PROFİLİ", config.box64Preset.label) {
                val next = Box64Preset.entries[(config.box64Preset.ordinal + 1) % Box64Preset.entries.size]
                config = config.copy(box64Preset = next)
                store.save(config)
                renderUi()
            }
        )
        rootContainer.addView(
            settingRow("GRAFİK SÜRÜCÜSÜ", config.graphicsBackend.label) {
                val next = GraphicsBackend.entries[(config.graphicsBackend.ordinal + 1) % GraphicsBackend.entries.size]
                config = config.copy(graphicsBackend = next)
                store.save(config)
                renderUi()
            }
        )
        val resolutions = listOf("1280x720", "1920x1080", "800x600")
        rootContainer.addView(
            settingRow("ÇÖZÜNÜRLÜK", config.resolution) {
                val idx = resolutions.indexOf(config.resolution).let { if (it < 0) 0 else (it + 1) % resolutions.size }
                config = config.copy(resolution = resolutions[idx])
                store.save(config)
                renderUi()
            }
        )
        addRule()

        // 3. ÇALIŞTIRMA MOTORU (PROOT + BOX64 + WINE)
        rootContainer.addView(sectionHeading("03 / ÇALIŞTIRMA MOTORU"))
        rootContainer.addView(
            monoText(
                "PROOT: ${if (status.hasProot) "HAZIR" else "EKSİK"}   " +
                    "BOX64: ${if (status.hasBox64) "HAZIR" else "EKSİK"}   " +
                    "WINE: ${if (status.hasWine) "HAZIR" else "EKSİK"}",
                12f,
                topMargin = 4
            )
        )
        rootContainer.addView(
            actionText("→ PROGRAMI ÇALIŞTIR", topMargin = 14) {
                runSelectedExe()
            }
        )
        rootContainer.addView(
            actionText("→ ROOTFS PAKETİ İÇE AKTAR (.TAR / .TAR.GZ)", topMargin = 12) {
                pickRootfsLauncher.launch(arrayOf("*/*"))
            }
        )
        rootContainer.addView(
            actionText("→ ÇALIŞTIRMA KOMUTUNU KOPYALA", topMargin = 12) {
                copyCommandToClipboard()
            }
        )
        addRule()

        // 4. CANLI ÇIKTI GÜNLÜĞÜ
        val logHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        logHeaderRow.addView(
            sectionHeading("04 / GÜNLÜK").apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        logHeaderRow.addView(
            actionText("TEMİZLE") {
                logs.clear()
                renderUi()
            }
        )
        rootContainer.addView(logHeaderRow)

        val logText = if (logs.isEmpty()) "Çıktı yok." else logs.takeLast(60).joinToString("\n")
        rootContainer.addView(monoText(logText, 12f, topMargin = 8))
    }

    private fun handlePickedExe(uri: Uri) {
        scope.launch {
            val fileName = resolveDisplayName(uri) ?: "program.exe"
            appendLog("YÜKLENİYOR: $fileName")
            val copied = withContext(Dispatchers.IO) {
                engine.ensureDirectories()
                val dest = File(engine.programsDir, fileName)
                contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                }
                dest
            }
            val parsed = withContext(Dispatchers.IO) { PeParser.parse(copied) }
            selectedExeFile = copied
            selectedPeInfo = parsed
            if (parsed.isValidPe) {
                appendLog("PE DOĞRULANDI: ${parsed.architecture}, ${parsed.subsystem}, ${parsed.importedDlls.size} DLL.")
            } else {
                appendLog("PE HATASI: ${parsed.error}")
            }
            renderUi()
        }
    }

    private fun handlePickedRootfs(uri: Uri) {
        scope.launch {
            val fileName = resolveDisplayName(uri) ?: "rootfs.tar.gz"
            val isGzip = fileName.endsWith(".gz", ignoreCase = true) || fileName.endsWith(".tgz", ignoreCase = true)
            appendLog("ROOTFS AKTARILIYOR: $fileName")
            renderUi()
            withContext(Dispatchers.IO) {
                try {
                    contentResolver.openInputStream(uri)?.use { input ->
                        engine.importRootfsTar(input, isGzip) { msg ->
                            scope.launch {
                                appendLog(msg)
                                renderUi()
                            }
                        }
                    }
                } catch (e: Exception) {
                    scope.launch {
                        appendLog("ROOTFS HATASI: ${e.message}")
                        renderUi()
                    }
                }
            }
            renderUi()
        }
    }

    private fun runSelectedExe() {
        val exe = selectedExeFile
        if (exe == null) {
            appendLog("UYARI: Önce bir .exe dosyası seçin.")
            renderUi()
            return
        }
        scope.launch {
            withContext(Dispatchers.IO) {
                engine.execute(exe, config, selectedPeInfo) { line ->
                    scope.launch {
                        appendLog(line)
                        renderUi()
                    }
                }
            }
        }
    }

    private fun copyCommandToClipboard() {
        val exe = selectedExeFile ?: File(engine.programsDir, "uygulama.exe")
        val cmd = engine.buildShellCommandString(exe, config, selectedPeInfo)
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("KARA-WIN", cmd))
        appendLog("KOMUT PANOYA KOPYALANDI.")
        renderUi()
    }

    private fun resolveDisplayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun appendLog(line: String) {
        logs.add(line)
        if (logs.size > 200) logs.removeAt(0)
    }

    private fun sectionHeading(title: String): TextView =
        monoText(title, 13f, bold = true, topMargin = 4, bottomMargin = 10)

    private fun settingRow(label: String, value: String, onClick: () -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(10)
            layoutParams = lp
            setOnClickListener { onClick() }

            addView(
                monoText(label, 13f).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
            addView(
                monoText(value, 13f, bold = true).apply {
                    paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
                }
            )
        }
    }

    private fun actionText(label: String, topMargin: Int = 0, onClick: () -> Unit): TextView {
        return monoText(label, 15f, bold = true, topMargin = topMargin).apply {
            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
            setOnClickListener { onClick() }
        }
    }

    private fun monoText(
        content: String,
        sp: Float,
        bold: Boolean = false,
        topMargin: Int = 0,
        bottomMargin: Int = 0
    ): TextView {
        return TextView(this).apply {
            text = content
            textSize = sp
            typeface = if (bold) Typeface.MONOSPACE else Typeface.MONOSPACE
            if (bold) setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(fgColor())
            setBackgroundColor(Color.TRANSPARENT)
            setLineSpacing(dp(3).toFloat(), 1f)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(topMargin)
            lp.bottomMargin = dp(bottomMargin)
            layoutParams = lp
        }
    }

    private fun addRule() {
        val rule = View(this).apply {
            setBackgroundColor(fgColor())
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1))
            lp.topMargin = dp(22)
            lp.bottomMargin = dp(22)
            layoutParams = lp
        }
        rootContainer.addView(rule)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
