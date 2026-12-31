package dev.mobilix.launcher

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import java.io.File

private const val ISSUES = "https://github.com/Kumolix/Mobilix-Launcher-for-Minecraft/issues/new"
private const val REPORT_LIMIT = 60_000   // предел текста Issue на GitHub — 65536 знаков

/** Копирует лог вылета в буфер и открывает новый Issue: игроку остаётся вставить и отправить. */
internal fun MainActivity.reportBug(det: CrashDoctor.Detected) {
    Thread {
        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "?" } catch (_: Exception) { "?" }
        val info = "Mobilix $ver · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}"
        val report = StringBuilder()
        try {
            val cr = File(det.gameDir, "crash-reports").listFiles()?.filter { it.lastModified() >= det.start - 5000 }?.maxByOrNull { it.lastModified() }
            val hs = listOf("hs_err.log", "hs_err.old").map { File(det.gameDir, it) }.firstOrNull { it.exists() && it.lastModified() >= det.start - 5000 }
            cr?.let { f -> report.append("=== ${f.name} ===\n").append(f.readText().take(20_000)).append('\n') }
            hs?.let { f -> report.append("=== hs_err ===\n").append(f.readText().take(10_000)).append('\n') }
        } catch (_: Exception) {}
        val run = try { readRunLog(false) } catch (_: Exception) { "" }
        val head = "$info\n\n" + report
        val room = (REPORT_LIMIT - head.length).coerceAtLeast(0)
        val text = redactLog(head + run.takeLast(room), nickName()).take(REPORT_LIMIT)
        runOnUiThread {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Mobilix log", "```\n$text\n```"))
            val body = tr("**Что делали перед вылетом:**\n\n\n**Лог** (уже скопирован, вставьте сюда):\n\n\n---\n$info",
                "**What you were doing before the crash:**\n\n\n**Log** (already copied, paste it here):\n\n\n---\n$info")
            val url = Uri.parse(ISSUES).buildUpon().appendQueryParameter("title", tr("Вылет", "Crash") + ": Mobilix $ver, ${Build.MODEL}").appendQueryParameter("body", body).build()
            try {
                startActivity(Intent(Intent.ACTION_VIEW, url))
                Toast.makeText(this, tr("Лог скопирован: вставьте его в Issue", "Log copied: paste it into the issue"), Toast.LENGTH_LONG).show()
            } catch (_: Exception) {
                Toast.makeText(this, tr("Лог скопирован, но браузер не найден", "Log copied, but no browser was found"), Toast.LENGTH_LONG).show()
            }
        }
    }.start()
}
