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
    const val BUNDLE = "corelix-bundle.zip"
    const val VERSIONS = "corelix-versions.txt"
    const val FABRICORE = "corelix-fabricore.jar"
    /** Запасной вариант, пока ни разу не удалось получить corelix-versions.txt. */
    const val DEFAULT_MC = "1.21.3"
}

// Распакованный релиз: corelix-loader.jar, папки libs, mods и clients (clients лежит рядом с mods, загрузчик находит её сам)
internal class CorelixBundle(val dir: File, val tag: String) {
    val loader = File(dir, "corelix-loader.jar")
    val libs = File(dir, "libs")
    val mods = File(dir, "mods")
    /** Папка с corelix-fabricore.jar (если включена настройка «Fabric-моды» и файл скачан). */
    var fabricore: File? = null
    /** Значение для -Dcorelix.mods: папка бандла, а с FabriCore ещё и его папка через «:». */
    fun modsArg(): String = mods.path + (fabricore?.let { ":" + it.path } ?: "")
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

/** Разбор corelix-versions.txt: по версии в строке, пустые строки и # игнорируются. */
internal fun parseCorelixVersions(text: String): List<String> =
    text.lineSequence().map { it.substringBefore('#').trim() }.filter { it.matches(Regex("[0-9][0-9A-Za-z._-]{0,15}")) }.distinct().toList()

/** Версии, для которых Corelix доступен: список из corelix-versions.txt; пока его не удалось получить, запасная версия. */
internal fun MainActivity.corelixSupported(): Set<String> =
    parseCorelixVersions((prefs.getString("corelixMc", "") ?: "").replace(',', '\n')).toSet().ifEmpty { setOf(CorelixManager.DEFAULT_MC) }

/** Есть ли уже скачанный бандл Corelix (кеш по тегу). */
internal fun MainActivity.corelixCached(): Boolean {
    val tag = prefs.getString("corelixTag", "") ?: ""
    return tag.isNotEmpty() && CorelixBundle(File(File(filesDir, "corelix"), "bundle-$tag"), tag).isValid()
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

private class CorelixRelease(val tag: String, val urls: Map<String, String>)

private fun fetchCorelixRelease(): CorelixRelease =
    try { fetchCorelixReleaseApi() } catch (e: Exception) { fetchCorelixReleaseDirect() ?: throw e }

private fun fetchCorelixReleaseApi(): CorelixRelease {
    val rel = JSONObject(httpText("https://api.github.com/repos/${CorelixManager.REPO}/releases/latest"))
    val tag = rel.getString("tag_name")
    if (!tag.matches(Regex("[A-Za-z0-9._-]{1,40}"))) throw java.io.IOException("bad tag")
    val assets = rel.getJSONArray("assets")
    val urls = HashMap<String, String>()
    for (i in 0 until assets.length()) { val a = assets.getJSONObject(i); urls[a.getString("name")] = a.getString("browser_download_url") }
    return CorelixRelease(tag, urls)
}

/** Запасной путь без API (у него лимит запросов на IP, под VPN часто исчерпан): тег из редиректа, ссылки по известным именам. */
private fun fetchCorelixReleaseDirect(): CorelixRelease? = try {
    val c = URL("https://github.com/${CorelixManager.REPO}/releases/latest").openConnection() as HttpURLConnection
    c.connectTimeout = 6000
    c.readTimeout = 10000
    c.instanceFollowRedirects = false
    val location = try { c.getHeaderField("Location") } finally { c.disconnect() }
    val tag = location?.substringAfter("/releases/tag/", "") ?: ""
    if (!tag.matches(Regex("[A-Za-z0-9._-]{1,40}"))) null else {
        val names = listOf(CorelixManager.BUNDLE, CorelixManager.FABRICORE).flatMap { listOf(it, "$it.sha256") } + CorelixManager.VERSIONS
        CorelixRelease(tag, names.associateWith { "https://github.com/${CorelixManager.REPO}/releases/download/$tag/$it" })
    }
} catch (_: Exception) { null }

/** Обновляет список версий из corelix-versions.txt релиза (если файл не получен или пуст, прежний список остаётся). */
private fun MainActivity.storeCorelixVersions(r: CorelixRelease) {
    val u = r.urls[CorelixManager.VERSIONS] ?: return
    val list = try { parseCorelixVersions(httpText(u)) } catch (_: Exception) { return }
    if (list.isNotEmpty()) prefs.edit().putString("corelixMc", list.joinToString(",")).apply()
}

/** Скачивает файл релиза и сверяет с .sha256. */
private fun MainActivity.downloadVerified(r: CorelixRelease, name: String, dst: File) {
    val shaUrl = r.urls["$name.sha256"] ?: throw java.io.IOException("нет $name.sha256")
    val expected = httpText(shaUrl).trim().lowercase().take(64)
    dst.delete()
    if (!download(r.urls[name] ?: throw java.io.IOException("нет $name"), dst, null)) throw java.io.IOException(lastDownloadError)
    if (sha256Of(dst) != expected) { dst.delete(); throw java.io.IOException("sha256 не совпал ($name)") }
}

private fun MainActivity.installCorelixBundle(r: CorelixRelease, base: File): CorelixBundle {
    log(tr("Corelix: скачиваю релиз ${r.tag}...", "Corelix: downloading release ${r.tag}..."))
    val tmpZip = File(base, "download-bundle.zip")
    downloadVerified(r, CorelixManager.BUNDLE, tmpZip)
    val target = File(base, "bundle-${r.tag}")
    val tmpDir = File(base, "bundle-${r.tag}.tmp").also { it.deleteRecursively() }
    unzipSafe(tmpZip, tmpDir)
    tmpZip.delete()
    if (!File(tmpDir, "corelix-loader.jar").isFile) { tmpDir.deleteRecursively(); throw java.io.IOException("в бандле нет загрузчика") }
    File(tmpDir, "READY").writeText(r.tag)
    target.deleteRecursively()
    if (!tmpDir.renameTo(target)) throw java.io.IOException("не удалось сохранить бандл")
    prefs.edit().putString("corelixTag", r.tag).apply()
    base.listFiles()?.filter { it.name.startsWith("bundle-") && it != target }?.forEach { it.deleteRecursively() }
    // кеш прежних версий: по бандлу на каждую Minecraft, теперь один общий
    prefs.all.keys.filter { it.startsWith("corelixTag-") }.forEach { prefs.edit().remove(it).apply() }
    log(tr("Corelix ${r.tag} установлен.", "Corelix ${r.tag} installed."))
    return CorelixBundle(target, r.tag)
}

/** FabriCore: отдельный jar в corelix/fabricore-<тег>. null, если не вышло (Corelix тогда работает без Fabric-модов). */
private fun MainActivity.ensureFabricore(r: CorelixRelease?, base: File): File? {
    fun dirFor(tag: String) = File(base, "fabricore-$tag")
    fun ok(d: File) = File(d, CorelixManager.FABRICORE).isFile
    val cachedTag = prefs.getString("fabricoreTag", "") ?: ""
    val cached = if (cachedTag.isNotEmpty()) dirFor(cachedTag).takeIf { ok(it) } else null
    if (r == null) return cached
    if (cached != null && cachedTag == r.tag) return cached
    return try {
        log(tr("Corelix: скачиваю FabriCore ${r.tag}...", "Corelix: downloading FabriCore ${r.tag}..."))
        val target = dirFor(r.tag)
        val tmp = File(base, "fabricore-${r.tag}.tmp").also { it.deleteRecursively(); it.mkdirs() }
        downloadVerified(r, CorelixManager.FABRICORE, File(tmp, CorelixManager.FABRICORE))
        target.deleteRecursively()
        if (!tmp.renameTo(target)) throw java.io.IOException("не удалось сохранить FabriCore")
        prefs.edit().putString("fabricoreTag", r.tag).apply()
        base.listFiles()?.filter { it.name.startsWith("fabricore-") && it != target }?.forEach { it.deleteRecursively() }
        target
    } catch (e: Exception) {
        log(tr("Corelix: FabriCore не скачался ($e), запускаю без Fabric-модов.", "Corelix: FabriCore download failed ($e), launching without Fabric mods."))
        cached
    }
}

/**
 * Возвращает бандл Corelix для версии mc. Один corelix-bundle.zip на все версии, кеш только по тегу релиза.
 * Список поддерживаемых версий берётся из corelix-versions.txt; если версии там нет, null (запуск ванильный).
 * Без сети (или при сбое) берёт ранее скачанный бандл.
 */
internal fun MainActivity.ensureCorelix(mc: String): CorelixBundle? {
    val base = File(filesDir, "corelix").apply { mkdirs() }
    val withFab = prefs.getBoolean("fabricore", false)
    val cachedTag = prefs.getString("corelixTag", "") ?: ""
    val cached = if (cachedTag.isNotEmpty()) CorelixBundle(File(base, "bundle-$cachedTag"), cachedTag).takeIf { it.isValid() } else null
    try {
        val rel = fetchCorelixRelease()
        storeCorelixVersions(rel)
        if (mc !in corelixSupported()) {
            log(tr("Corelix: для Minecraft $mc бандла нет, запускаю ванильную игру.", "Corelix: no bundle for Minecraft $mc, launching vanilla."))
            return null
        }
        val b = if (cached != null && cached.tag == rel.tag) cached else installCorelixBundle(rel, base)
        if (withFab) b.fabricore = ensureFabricore(rel, base)
        return b
    } catch (e: Exception) {
        if (cached != null && mc in corelixSupported()) {
            log(tr("Corelix: проверка обновления не удалась ($e), использую ${cached.tag}.", "Corelix: update check failed ($e), using ${cached.tag}."))
            if (withFab) cached.fabricore = ensureFabricore(null, base)
            return cached
        }
        log(tr("Corelix: не удалось получить релиз ($e), запускаю ванильную игру.", "Corelix: could not get a release ($e), launching vanilla."))
        return null
    }
}

/** Только обновляет список версий (без скачивания бандла). */
internal fun MainActivity.refreshCorelixVersions() {
    try { storeCorelixVersions(fetchCorelixRelease()) } catch (_: Exception) {}
}
