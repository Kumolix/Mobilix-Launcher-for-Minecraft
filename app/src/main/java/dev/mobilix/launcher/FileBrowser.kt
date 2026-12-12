package dev.mobilix.launcher

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.DateFormat
import java.util.Date

/** MobiLabs: встроенный проводник по папке данных лаунчера. Нужен там, где системные приложения не открывают Android/data (краш-репорты, логи). */
internal fun MainActivity.openBuiltinExplorer(start: File) {
    val root = dataRoot().canonicalFile
    var cur = try { start.canonicalFile } catch (_: Exception) { root }
    if (!cur.path.startsWith(root.path)) cur = root
    val lv = ListView(this)
    val dlg = AlertDialog.Builder(this).setView(lv).setNegativeButton(tr("Закрыть", "Close"), null).create()
    var entries: List<File?> = emptyList()   // null = «наверх»

    fun size(f: File): String {
        val n = f.length()
        return if (n < 1024) "$n B" else if (n < 1024 * 1024) "${n / 1024} KB" else "%.1f MB".format(n / 1048576.0)
    }
    fun share(f: File) {
        try {
            val dir = File(cacheDir, "share").apply { mkdirs() }
            val c = File(dir, f.name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
            f.copyTo(c, overwrite = true)
            val uri = Uri.parse("content://$packageName.share/${Uri.encode(c.name)}")
            val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(i, f.name))
        } catch (e: Exception) { Toast.makeText(this, tr("Не удалось отправить: ", "Could not share: ") + e.message, Toast.LENGTH_LONG).show() }
    }
    fun view(f: File) {
        val limit = 256 * 1024L
        val txt = try {
            if (f.length() <= limit) f.readText() else {
                java.io.RandomAccessFile(f, "r").use { r -> r.seek(f.length() - limit); val b = ByteArray(limit.toInt()); r.readFully(b); "… (${tr("показан конец файла", "showing the end of the file")})\n" + String(b) }
            }
        } catch (e: Exception) { "?: $e" }
        val tv = TextView(this).apply { text = txt; textSize = 11f; setTextIsSelectable(true); setPadding(dp(12), dp(8), dp(12), dp(8)); typeface = android.graphics.Typeface.MONOSPACE }
        val sv = android.widget.ScrollView(this).apply { addView(tv, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        AlertDialog.Builder(this).setTitle(f.name).setView(sv)
            .setPositiveButton(tr("Отправить", "Share")) { _, _ -> share(f) }
            .setNegativeButton(tr("Закрыть", "Close"), null).show()
    }
    fun refresh() {
        val list = (cur.listFiles() ?: emptyArray()).sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
        entries = (if (cur != root) listOf<File?>(null) else emptyList()) + list
        dlg.setTitle(cur.path.removePrefix(root.parent ?: "").ifEmpty { "/" })
        lv.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, entries.map { f ->
            when {
                f == null -> "⬆ .."
                f.isDirectory -> "📁 " + f.name
                else -> "📄 " + f.name + "  (" + size(f) + ", " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(f.lastModified())) + ")"
            }
        })
    }
    lv.setOnItemClickListener { _, _, pos, _ ->
        val f = entries[pos]
        when {
            f == null -> { cur = cur.parentFile ?: root; refresh() }
            f.isDirectory -> { cur = f; refresh() }
            else -> view(f)
        }
    }
    lv.setOnItemLongClickListener { _, _, pos, _ ->
        val f = entries[pos] ?: return@setOnItemLongClickListener true
        val items = if (f.isFile) arrayOf(tr("Отправить / сохранить", "Share / save"), tr("Копировать путь", "Copy path")) else arrayOf(tr("Копировать путь", "Copy path"))
        AlertDialog.Builder(this).setTitle(f.name).setItems(items) { _, i ->
            if (f.isFile && i == 0) share(f) else {
                (getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("path", f.path))
                Toast.makeText(this, tr("Путь скопирован", "Path copied"), Toast.LENGTH_SHORT).show()
            }
        }.show()
        true
    }
    refresh()
    dlg.show()
}
