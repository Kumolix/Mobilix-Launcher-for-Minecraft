package dev.mobilix.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/** Учёт игровых сессий для «Итогов»: stats.json в filesDir. Пишет процесс игры, читает лаунчер. */
object Stats {
    private val lock = Any()
    private fun file(c: Context) = File(c.filesDir, "stats.json")

    private fun load(c: Context): JSONObject = try {
        JSONObject(file(c).readText())
    } catch (_: Exception) { JSONObject() }

    private fun save(c: Context, d: JSONObject) {
        val f = file(c); val tmp = File(f.parentFile, "stats.json.tmp")
        try { tmp.writeText(d.toString()); tmp.renameTo(f) } catch (_: Exception) {}
    }

    /** Момент, с которого ведётся статистика (первое обращение). */
    fun since(c: Context): Long = synchronized(lock) {
        val d = load(c)
        var s = d.optLong("since", 0)
        if (s == 0L) { s = System.currentTimeMillis() / 1000; d.put("since", s); if (!d.has("sessions")) d.put("sessions", JSONArray()); save(c, d) }
        s
    }

    fun begin(c: Context, mc: String, ld: String) = synchronized(lock) {
        val d = load(c)
        if (!d.has("since")) d.put("since", System.currentTimeMillis() / 1000)
        val arr = d.optJSONArray("sessions") ?: JSONArray()
        val now = System.currentTimeMillis() / 1000
        arr.put(JSONObject().put("s", now).put("e", now).put("mc", mc).put("ld", ld))
        d.put("sessions", arr); save(c, d)
    }

    /** Обновляет конец последней сессии (вызывается раз в минуту и при закрытии игры). */
    fun touch(c: Context) = synchronized(lock) {
        val d = load(c); val arr = d.optJSONArray("sessions") ?: return@synchronized
        if (arr.length() == 0) return@synchronized
        arr.getJSONObject(arr.length() - 1).put("e", System.currentTimeMillis() / 1000)
        save(c, d)
    }

    class Named(val name: String, val sec: Long)
    class Agg(
        val since: Long, val until: Long, val totalSec: Long, val sessions: Int, val daysPlayed: Int, val bestStreak: Int, val longestSec: Long,
        val favVersion: String, val favLoader: String, val versions: List<Named>, val loaders: List<Named>,
        val hours: LongArray, val weekdays: LongArray, val avgSec: Long,
    )

    fun aggregate(c: Context): Agg {
        val since = since(c)
        val d = synchronized(lock) { load(c) }
        val arr = d.optJSONArray("sessions") ?: JSONArray()
        var total = 0L; var longest = 0L; var n = 0
        val ver = HashMap<String, Long>(); val ld = HashMap<String, Long>()
        val hours = LongArray(24); val wd = LongArray(7)
        val cal = Calendar.getInstance()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i); val s = o.optLong("s"); val e = o.optLong("e")
            val sec = e - s; if (sec < 30) continue
            n++; total += sec; if (sec > longest) longest = sec
            o.optString("mc").takeIf { it.isNotEmpty() }?.let { ver[it] = (ver[it] ?: 0) + sec }
            o.optString("ld").takeIf { it.isNotEmpty() }?.let { ld[it] = (ld[it] ?: 0) + sec }
            var t = s
            while (t < e) {
                cal.timeInMillis = t * 1000
                val nextHour = ((t / 3600) + 1) * 3600
                val step = minOf(e, nextHour) - t
                hours[cal.get(Calendar.HOUR_OF_DAY)] += step
                wd[(cal.get(Calendar.DAY_OF_WEEK) + 5) % 7] += step
                t += step
            }
        }
        val localDays = HashSet<Long>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i); val s = o.optLong("s"); val e = o.optLong("e")
            if (e - s < 30) continue
            val tz = java.util.TimeZone.getDefault()
            var dd = (s * 1000 + tz.getOffset(s * 1000)) / 86400000
            val de = (e * 1000 + tz.getOffset(e * 1000)) / 86400000
            while (dd <= de) { localDays.add(dd); dd++ }
        }
        var best = 0; var cur = 0; var prev = Long.MIN_VALUE
        for (x in localDays.toSortedSet()) { cur = if (x == prev + 1) cur + 1 else 1; if (cur > best) best = cur; prev = x }
        fun top(m: Map<String, Long>) = m.entries.sortedByDescending { it.value }.map { Named(it.key, it.value) }
        val vs = top(ver); val ls = top(ld)
        return Agg(since, System.currentTimeMillis() / 1000, total, n, localDays.size, best, longest,
            vs.firstOrNull()?.name ?: "", ls.firstOrNull()?.name ?: "", vs, ls, hours, wd, if (n > 0) total / n else 0)
    }
}
