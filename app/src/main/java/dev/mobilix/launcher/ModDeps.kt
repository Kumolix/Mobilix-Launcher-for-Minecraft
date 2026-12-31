package dev.mobilix.launcher

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

// Что мод требует от других модов — по описанию внутри jar (fabric.mod.json, mods.toml).
// Нужно, чтобы обновление не заменило версию, без которой другой установленный мод не запустится.

internal class ModMeta(val id: String, val name: String, val version: String, val maven: Boolean, val depends: Map<String, List<String>>) {
    /** Устраивает ли этот мод версия ver мода other (если он от него зависит). */
    fun accepts(other: String, ver: String): Boolean {
        val ranges = depends[other] ?: return true
        return ver.isEmpty() || ranges.any { if (maven) mavenRange(it, ver) else fabricRange(it, ver) }
    }
}

private fun ZipFile.text(path: String): String? = getEntry(path)?.let { e -> getInputStream(e).bufferedReader().readText() }

internal fun readModMeta(jar: File): ModMeta? = try {
    ZipFile(jar).use { z ->
        val fabric = z.text("fabric.mod.json")
        if (fabric != null) {
            // в описаниях встречаются переносы строк внутри строк
            val j = JSONObject(fabric.replace('\r', ' ').replace('\n', ' ').replace('\t', ' '))
            val deps = HashMap<String, List<String>>()
            j.optJSONObject("depends")?.let { d ->
                for (key in d.keys()) {
                    val v = d.get(key)
                    deps[key] = if (v is JSONArray) (0 until v.length()).map { v.getString(it) } else listOf(v.toString())
                }
            }
            val id = j.optString("id")
            if (id.isEmpty()) null else ModMeta(id, j.optString("name", id), j.optString("version"), false, deps)
        } else {
            (z.text("META-INF/neoforge.mods.toml") ?: z.text("META-INF/mods.toml"))?.let { parseModsToml(it, z.text("META-INF/MANIFEST.MF")) }
        }
    }
} catch (_: Exception) { null }

private fun parseModsToml(toml: String, manifest: String?): ModMeta? {
    var id = ""; var name = ""; var version = ""
    var section = ""; var dep = ""; var range = ""; var required = true
    val deps = HashMap<String, List<String>>()
    fun flush() {
        if (dep.isNotEmpty() && range.isNotEmpty() && required) deps[dep] = listOf(range)
        dep = ""; range = ""; required = true
    }
    for (raw in toml.lineSequence()) {
        val line = raw.trim()
        if (line.startsWith("[")) { flush(); section = line; continue }
        val eq = line.indexOf('=')
        if (eq < 0) continue
        val k = line.substring(0, eq).trim()
        var v = line.substring(eq + 1).trim()
        v = if (v.length > 1 && (v[0] == '"' || v[0] == '\'') && v.indexOf(v[0], 1) > 0) v.substring(1, v.indexOf(v[0], 1)) else v.substringBefore(' ')
        if (section == "[[mods]]") {
            if (k == "modId" && id.isEmpty()) id = v
            if (k == "version" && version.isEmpty()) version = v
            if (k == "displayName" && name.isEmpty()) name = v
        } else if (section.startsWith("[[dependencies.")) {
            if (k == "modId") dep = v
            if (k == "versionRange") range = v
            if ((k == "mandatory" && v == "false") || (k == "type" && v != "required")) required = false
        }
    }
    flush()
    if (version.contains("\${")) version = manifest?.lineSequence()?.firstOrNull { it.startsWith("Implementation-Version:") }?.substringAfter(':')?.trim() ?: ""
    return if (id.isEmpty()) null else ModMeta(id, name.ifEmpty { id }, version, true, deps)
}

private fun verParts(v: String): List<Int> = v.substringBefore('+').substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }

internal fun modCmpVer(a: String, b: String): Int {
    val x = verParts(a); val y = verParts(b)
    for (i in 0 until maxOf(x.size, y.size)) {
        val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
        if (c != 0) return c
    }
    return 0
}

private fun samePrefix(v: String, want: List<String>): Boolean {
    val have = verParts(v)
    for ((i, w) in want.withIndex()) {
        if (w == "x" || w == "X" || w == "*") break
        if (have.getOrElse(i) { 0 } != (w.toIntOrNull() ?: 0)) return false
    }
    return true
}

internal fun fabricRange(range: String, v: String): Boolean = range.split("||").any { alt ->
    alt.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.all { c ->
        val op = c.takeWhile { it in "<>=~^" }
        val x = c.drop(op.length)
        val parts = x.substringBefore('-').substringBefore('+').split('.')
        when (op) {
            ">=" -> modCmpVer(v, x) >= 0
            "<=" -> modCmpVer(v, x) <= 0
            ">" -> modCmpVer(v, x) > 0
            "<" -> modCmpVer(v, x) < 0
            "~" -> modCmpVer(v, x) >= 0 && samePrefix(v, parts.take(2))
            "^" -> modCmpVer(v, x) >= 0 && samePrefix(v, parts.take(1))
            else -> when {
                x == "*" -> true
                parts.any { it == "x" || it == "X" || it == "*" } -> samePrefix(v, parts)
                else -> modCmpVer(v, x) == 0
            }
        }
    }
}

/** Диапазоны Forge/NeoForge: "[1,2)", "[1.5]", "(,1.0],[1.2,)"; голое "1.0" — любая версия. */
internal fun mavenRange(range: String, v: String): Boolean {
    val r = range.replace(" ", "")
    if (r.none { it == '[' || it == '(' }) return true
    return Regex("([\\[(])([^\\])]*)([\\])])").findAll(r).any { m ->
        val (open, body, close) = m.destructured
        if (',' !in body) modCmpVer(v, body) == 0 else {
            val lo = body.substringBefore(','); val hi = body.substringAfter(',')
            (lo.isEmpty() || modCmpVer(v, lo) > 0 || (open == "[" && modCmpVer(v, lo) == 0)) &&
                (hi.isEmpty() || modCmpVer(v, hi) < 0 || (close == "]" && modCmpVer(v, hi) == 0))
        }
    }
}

/** Описания включённых модов папки: файл -> описание. */
internal fun modJars(mods: File): Map<String, ModMeta> {
    val out = HashMap<String, ModMeta>()
    mods.listFiles { f -> f.isFile && f.name.endsWith(".jar") }?.forEach { f -> readModMeta(f)?.let { out[f.name] = it } }
    return out
}

/** Кто из остальных модов работает со старой версией, но не примет новую. skip — старый и новый файлы. */
internal fun neededBy(jars: Map<String, ModMeta>, old: ModMeta, new: ModMeta, skip: Set<String>): List<String> =
    jars.filter { (file, m) -> file !in skip && m.id != old.id && m.depends.containsKey(old.id) && m.accepts(old.id, old.version) && !m.accepts(old.id, new.version) }
        .map { it.value.name }

/** Обновлённый мод требует от установленного мода версию, которой нет, хотя старый обходился. */
internal fun brokenByUpdate(jars: Map<String, ModMeta>, old: ModMeta, new: ModMeta, skip: Set<String>): Boolean =
    jars.any { (file, m) -> file !in skip && new.depends.containsKey(m.id) && !new.accepts(m.id, m.version) && old.accepts(m.id, m.version) }
