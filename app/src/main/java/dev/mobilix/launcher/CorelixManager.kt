package dev.mobilix.launcher

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Corelix: загрузчик с оптимизациями для клиента (репозиторий с публичными релизами). */
internal object CorelixManager {
    const val REPO = "Kumolix/OptiCore"
    const val MAIN = "dev.corelix.loader.CorelixMain"
    /** Версия, для которой в релизе лежит общий бандл corelix-bundle.zip. */
    const val DEFAULT_MC = "1.21.3"
    /** Имена ассетов бандла для версии: отдельный corelix-bundle-<mc>.zip (с v0.7.2), для 1.21.3 ещё прежний corelix-bundle.zip. */
    fun bundleAssets(mc: String): List<String> =
        listOf("corelix-bundle-$mc.zip") + (if (mc == DEFAULT_MC) listOf("corelix-bundle.zip") else emptyList())
}

// Распакованный релиз: corelix-loader.jar, папки libs и mods
internal class CorelixBundle(val dir: File, val tag: String) {
    val loader = File(dir, "corelix-loader.jar")
    val libs = File(dir, "libs")
    val mods = File(dir, "mods")
}

/** Профиль Corelix: отдельный загрузчик поверх ванильной версии, id вида corelix-1.21.3. */
internal fun corelixProfileId(mc: String) = "corelix-$mc"

private fun httpText(url: String): String {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 6000
    c.readTimeout = 10000
    c.setRequestProperty("User-Agent", "Mobilix-Labs")
    c.setRequestProperty("Accept", "application/vnd.github+json")
    try {
        if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
        return c.inputStream.bufferedReader().use { it.readText() }
    } finally { c.disconnect() }
}

private fun sha256Of(f: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    f.inputStream().use { i ->
        val buf = ByteArray(65536)
        while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

/** Версии, для которых Corelix доступен: встроенный минимум + список из последнего скачанного релиза. */
internal fun MainActivity.corelixSupported(): Set<String> =
    setOf(CorelixManager.DEFAULT_MC) + (prefs.getString("corelixMc", "") ?: "").split(",").map { it.trim() }.filter { it.matches(Regex("[0-9][0-9A-Za-z._-]{0,15}")) }

/** Есть ли уже скачанный релиз Corelix (кеш). */
internal fun MainActivity.corelixCached(mc: String = CorelixManager.DEFAULT_MC): Boolean {
    val tag = prefs.getString("corelixTag-$mc", "") ?: ""
    return tag.isNotEmpty() && CorelixBundle(File(File(filesDir, "corelix"), "bundle-$tag-$mc"), tag).isValid()
}

private fun CorelixBundle.isValid() = File(dir, "READY").isFile && loader.isFile

private fun unzipSafe(zip: File, dest: File) {
    dest.mkdirs()
    val root = dest.canonicalPath + File.separator
    ZipInputStream(zip.inputStream().buffered()).use { zin ->
        while (true) {
            val e = zin.nextEntry ?: break
            val out = File(dest, e.name)
            if (!out.canonicalPath.startsWith(root)) throw java.io.IOException("bad entry ${e.name}")
            if (e.isDirectory) { out.mkdirs(); continue }
            out.parentFile?.mkdirs()
            out.outputStream().use { zin.copyTo(it) }
        }
    }
}

/**
 * Возвращает последний релиз Corelix. Проверяет GitHub Releases; если вышел новый, скачивает бандл,
 * сверяет sha256 и распаковывает. Без сети (или при сбое) берёт ранее скачанный. null: Corelix недоступен.
 */
internal fun MainActivity.ensureCorelix(mc: String): CorelixBundle? {
    val base = File(filesDir, "corelix").apply { mkdirs() }
    val key = "corelixTag-$mc"
    val cachedTag = prefs.getString(key, "") ?: ""
    val cached = if (cachedTag.isNotEmpty()) CorelixBundle(File(base, "bundle-$cachedTag-$mc"), cachedTag).takeIf { it.isValid() } else null
    try {
        val rel = JSONObject(httpText("https://api.github.com/repos/${CorelixManager.REPO}/releases/latest"))
        val tag = rel.getString("tag_name")
        if (!tag.matches(Regex("[A-Za-z0-9._-]{1,40}"))) throw java.io.IOException("bad tag")
        val assets = rel.getJSONArray("assets")
        val urls = HashMap<String, String>()
        for (i in 0 until assets.length()) { val a = assets.getJSONObject(i); urls[a.getString("name")] = a.getString("browser_download_url") }
        // версии Minecraft, для которых в релизе есть бандл с контрольной суммой
        val have = urls.keys.mapNotNull { n -> Regex("^corelix-bundle-([0-9][0-9A-Za-z._]{0,15})\\.zip$").find(n)?.groupValues?.get(1)?.takeIf { urls.containsKey("$n.sha256") } }
        prefs.edit().putString("corelixMc", have.distinct().joinToString(",")).apply()
        if (cached != null && cached.tag == tag) return cached
        val name = CorelixManager.bundleAssets(mc).firstOrNull { urls.containsKey(it) && urls.containsKey("$it.sha256") }
        if (name == null) {
            log(tr("Corelix: для Minecraft $mc бандла нет, запускаю ванильную игру.", "Corelix: no bundle for Minecraft $mc, launching vanilla."))
            return null
        }
        log(tr("Corelix: скачиваю релиз $tag ($mc)...", "Corelix: downloading release $tag ($mc)..."))
        val expected = httpText(urls["$name.sha256"]!!).trim().lowercase().take(64)
        val tmpZip = File(base, "download-$mc.zip").also { it.delete() }
        if (!download(urls[name]!!, tmpZip, null)) throw java.io.IOException(lastDownloadError)
        val actual = sha256Of(tmpZip)
        if (actual != expected) { tmpZip.delete(); throw java.io.IOException("sha256 не совпал") }
        val target = File(base, "bundle-$tag-$mc")
        val tmpDir = File(base, "bundle-$tag-$mc.tmp").also { it.deleteRecursively() }
        unzipSafe(tmpZip, tmpDir)
        tmpZip.delete()
        if (!File(tmpDir, "corelix-loader.jar").isFile) { tmpDir.deleteRecursively(); throw java.io.IOException("в бандле нет загрузчика") }
        File(tmpDir, "READY").writeText(tag)
        target.deleteRecursively()
        if (!tmpDir.renameTo(target)) throw java.io.IOException("не удалось сохранить бандл")
        prefs.edit().putString(key, tag).apply()
        base.listFiles()?.filter { it.name.startsWith("bundle-") && it.name.endsWith("-$mc") && it != target }?.forEach { it.deleteRecursively() }
        log(tr("Corelix $tag ($mc) установлен.", "Corelix $tag ($mc) installed."))
        return CorelixBundle(target, tag)
    } catch (e: Exception) {
        if (cached != null) {
            log(tr("Corelix: проверка обновления не удалась ($e), использую ${cached.tag}.", "Corelix: update check failed ($e), using ${cached.tag}."))
            return cached
        }
        log(tr("Corelix: не удалось получить релиз ($e), запускаю ванильную игру.", "Corelix: could not get a release ($e), launching vanilla."))
        return null
    }
}

/** Только обновляет список версий с бандлами (без скачивания). */
internal fun MainActivity.refreshCorelixVersions() {
    try {
        val rel = JSONObject(httpText("https://api.github.com/repos/${CorelixManager.REPO}/releases/latest"))
        val assets = rel.getJSONArray("assets")
        val names = (0 until assets.length()).map { assets.getJSONObject(it).getString("name") }.toSet()
        val have = names.mapNotNull { n -> Regex("^corelix-bundle-([0-9][0-9A-Za-z._]{0,15})\\.zip$").find(n)?.groupValues?.get(1)?.takeIf { names.contains("$n.sha256") } }
        prefs.edit().putString("corelixMc", have.distinct().joinToString(",")).apply()
    } catch (_: Exception) {}
}
