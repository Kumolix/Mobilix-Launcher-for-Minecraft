package dev.mobilix.launcher

import android.animation.ValueAnimator
import android.content.ContentValues
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.io.File
import java.util.Calendar

// «Итоги года» в виде историй: с 20 декабря по 5 января. Данные — Stats (учёт сессий игры).

internal fun wrapSeason(): Boolean {
    val c = Calendar.getInstance(); val m = c.get(Calendar.MONTH); val d = c.get(Calendar.DAY_OF_MONTH)
    return (m == Calendar.DECEMBER && d >= 20) || (m == Calendar.JANUARY && d <= 5)
}
internal fun wrapYear(): Int { val c = Calendar.getInstance(); return if (c.get(Calendar.MONTH) == Calendar.JANUARY) c.get(Calendar.YEAR) - 1 else c.get(Calendar.YEAR) }
internal fun MainActivity.wrapSeen() = prefs.getBoolean("wrapSeen" + wrapYear(), false)
/** Тем, кто начал играть после 25 декабря этого года, итоги не показываем (мало данных); уже виденные не убираем. */
internal fun MainActivity.wrapAvail(): Boolean {
    if (!wrapSeason()) return false
    if (wrapSeen()) return true
    val lim = Calendar.getInstance().apply { set(wrapYear(), Calendar.DECEMBER, 25, 0, 0, 0) }.timeInMillis / 1000
    return Stats.since(this) < lim
}

private val PXA: Map<String, Pair<List<String>, Map<Char, String>>> = mapOf(
    "clock" to (listOf("...oooooo...", "..oggggggo..", ".ogwwwhwwgo.", "ogwwwwhwwwgo", "ogwwwwhwwwgo", "ogwwwwhhhwgo", "ogwwwwwwwwgo", "ogwwwwwwwwgo", ".ogwwwwwwgo.", "..oggggggo..", "...oooooo...") to mapOf('o' to "#4a2f14", 'g' to "#e8b43a", 'w' to "#f6e6a8", 'h' to "#2b2b2b")),
    "hourglass" to (listOf("oooooooo", "oggggggo", ".osssso.", "..osso..", "...oo...", "..osso..", ".osssso.", "oggggggo", "oooooooo") to mapOf('o' to "#3a2412", 'g' to "#a8692f", 's' to "#f0c75e")),
    "flame" to (listOf("....o....", "...oyo.o.", "..oyyoyo.", "..oyyyyyo", ".oyrrrryo", ".oyrwwryo", ".oyrwwryo", "..oyrrryo", "...ooooo.") to mapOf('o' to "#b3360b", 'y' to "#ffb21a", 'r' to "#ff6a1a", 'w' to "#fff3a0")),
    "star" to (listOf(".....o.....", "....oyo....", "....oyo....", "ooooyyyoooo", ".oyyyyyyyo.", "..oyyyyyo..", "...oyyyo...", "..oyyoyyo..", "..oyo.oyo..", ".oyo...oyo.", ".oo.....oo.") to mapOf('o' to "#a8741a", 'y' to "#ffd83a")),
    "forge" to (listOf("oooooooooooo", "oEEEEEEEEEEo", ".oLLLLLLLLo.", "..oGGGGGGo..", "...oGGGGo...", "...oGGGGo...", "..oGGGGGGo..", ".oGGGGGGGGo.", ".oooooooooo.") to mapOf('o' to "#22262b", 'E' to "#d9622b", 'L' to "#9aa0a6", 'G' to "#5b6068")),
    "neoforge" to (listOf("o..........o", "oo........oo", "oOo......oOo", "oOOooooooOOo", "oOOOOOOOOOOo", "oOkOOOOOOkOo", "owOOOOOOOOwo", ".owwOOOOwwo.", "..owwnnwwo..", "...oooooo...") to mapOf('o' to "#8a3d10", 'O' to "#e8782a", 'w' to "#f5ede0", 'k' to "#222222", 'n' to "#222222")),
)

private fun MainActivity.pxIcon(name: String, sizeDp: Int): View {
    val rows: List<String>; val pal: Map<Char, String>
    when (name) {
        "vanilla" -> { // плоская грань блока травы
            rows = (0 until 14).map { y -> (0 until 14).joinToString("") { x -> val n = (x * 7 + y * 13) % 5; if (y < 3) (if (n == 0) "G" else "g") else if (y == 3 && x % 3 != 1) "g" else if (n == 1) "D" else "d" } }
            pal = mapOf('g' to "#5da13a", 'G' to "#44862a", 'd' to "#8a5a33", 'D' to "#6b4426")
        }
        "fabric" -> {
            rows = (0 until 12).map { y -> (0 until 12).joinToString("") { x ->
                val e = x == 0 || y == 0 || x == 11 || y == 11; val st = (x == 1 || y == 1 || x == 10 || y == 10) && (x + y) % 2 == 0
                val f = (x == 4 && y in 3..8) || (y == 3 && x in 4..7) || (y == 5 && x in 4..6)
                if (e) "o" else if (st) "s" else if (f) "f" else "t" } }
            pal = mapOf('o' to "#7d6c48", 's' to "#a08f66", 't' to "#e2d8bc", 'f' to "#6b5a3a")
        }
        "quilt" -> {
            rows = (0 until 12).map { y -> (0 until 12).joinToString("") { x ->
                val e = x == 0 || y == 0 || x == 11 || y == 11; val m = x == 5 || x == 6 || y == 5 || y == 6
                if (e) "o" else if (m) "s" else if ((x < 6) == (y < 6)) "a" else "b" } }
            pal = mapOf('o' to "#6a4a86", 's' to "#f6eefb", 'a' to "#e8c7f0", 'b' to "#b07fd0")
        }
        else -> { val a = PXA[name] ?: PXA.getValue("forge"); rows = a.first; pal = a.second }
    }
    val v = PixelIcon(this, rows, pal.mapValues { Color.parseColor(it.value) })
    v.layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    return v
}

/** Голова игрока: лицо и второй слой (шляпа) из скина, без сглаживания. */
private fun MainActivity.headIcon(sizeDp: Int): View {
    val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val skin = try { skinFile()?.let { BitmapFactory.decodeFile(it.path) } } catch (_: Exception) { null }
    if (skin != null && skin.width >= 64 && skin.height >= 16) {
        c.drawBitmap(skin, Rect(8, 8, 16, 16), Rect(0, 0, 8, 8), null)
        c.drawBitmap(skin, Rect(40, 8, 48, 16), Rect(0, 0, 8, 8), null)
    } else {
        val p = Paint(); p.color = Color.parseColor("#c68e6a"); c.drawRect(0f, 0f, 8f, 8f, p)
        p.color = Color.parseColor("#4a2f1a"); c.drawRect(0f, 0f, 8f, 2f, p)
        p.color = Color.WHITE; c.drawRect(1f, 4f, 3f, 5f, p); c.drawRect(5f, 4f, 7f, 5f, p)
        p.color = Color.parseColor("#3b3b9a"); c.drawRect(2f, 4f, 3f, 5f, p); c.drawRect(5f, 4f, 6f, 5f, p)
        p.color = Color.parseColor("#8a5a3a"); c.drawRect(3f, 6f, 5f, 7f, p)
    }
    val big = Bitmap.createScaledBitmap(bmp, 160, 160, false)
    return ImageView(this).apply { setImageBitmap(big); scaleType = ImageView.ScaleType.FIT_CENTER; layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)) }
}

private fun fmtDur(c: MainActivity, sec: Long): String {
    val h = sec / 3600; val m = (sec % 3600) / 60
    return if (h > 0) "$h ${c.tr("ч", "h")} $m ${c.tr("мин", "min")}" else "$m ${c.tr("мин", "min")}"
}

internal fun MainActivity.openWrapped() {
    val yr = wrapYear()
    prefs.edit().putBoolean("wrapSeen$yr", true).apply()
    val g = Stats.aggregate(this)
    val layer = FrameLayout(this).apply { setBackgroundColor(Th.bg); isClickable = true }
    rootFrame.addView(layer, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    val tl = tr("Данные с ", "Data from ")
    fun date(sec: Long) = java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(sec * 1000))
    val loaderName = { n: String -> mapOf("vanilla" to "Vanilla", "fabric" to "Fabric", "quilt" to "Quilt", "forge" to "Forge", "neoforge" to "NeoForge")[n] ?: n }
    val nick = nickName()

    fun tv(text: String, sp: Float, col: Int = Th.text, bold: Boolean = false, top: Int = 8) = TextView(this).apply {
        this.text = text; textSize = sp; setTextColor(col); gravity = Gravity.CENTER
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top); leftMargin = dp(24); rightMargin = dp(24) }
    }
    fun blob(inner: View?, sizeDp: Int = 150) = FrameLayout(this).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor((Th.accent and 0xFFFFFF) or 0x30000000); setStroke(dp(3), (Th.accent and 0xFFFFFF) or 0xAA000000.toInt()) }
        if (inner != null) addView(inner, FrameLayout.LayoutParams(inner.layoutParams?.width ?: dp(80), inner.layoutParams?.height ?: dp(80), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(10) }
    }
    fun count(to: Long, fmt: (Long) -> String, sp: Float = 54f): TextView {
        val t = tv(fmt(0), sp, Th.text, true, 12)
        ValueAnimator.ofFloat(0f, 1f).apply { duration = 1400; startDelay = 250
            addUpdateListener { t.text = fmt((to * (it.animatedValue as Float)).toLong()) } }.start()
        return t
    }
    fun bars(list: List<Stats.Named>, fmt: (Stats.Named) -> String): View {
        val mx = maxOf(1L, list.maxOfOrNull { it.sec } ?: 1L)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14); leftMargin = dp(28); rightMargin = dp(28) }
            list.take(5).forEach { x ->
                val row = LinearLayout(this@openWrapped).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.addView(TextView(this@openWrapped).apply { text = fmt(x); textSize = 12f; setTextColor(Th.dim) }, LinearLayout.LayoutParams(dp(78), ViewGroup.LayoutParams.WRAP_CONTENT))
                val bar = ProgressBar(this@openWrapped, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 1000; progress = (x.sec * 1000 / mx).toInt(); progressDrawable = GradientDrawable().apply { setColor(Th.accent); cornerRadius = dp(4).toFloat() }
                }
                row.addView(bar, LinearLayout.LayoutParams(0, dp(8), 1f))
                row.addView(TextView(this@openWrapped).apply { text = fmtDur(this@openWrapped, x.sec); textSize = 12f; setTextColor(Th.dim); gravity = Gravity.END }, LinearLayout.LayoutParams(dp(78), ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(26)))
            }
        }
    }

    // ---- слайды ----
    class Slide(val dur: Long, val build: (LinearLayout) -> Unit)
    val slides = ArrayList<Slide>()
    fun q(a: String, b: String? = null) = Slide(1700) { it.addView(tv(a, 22f, Th.text, true)); if (b != null) it.addView(tv(b, 28f, Th.accent, true)) }
    slides.add(Slide(1700) { it.addView(blob(null)); it.addView(tv(tr("Собираем твой год…", "Putting your year together…"), 20f, Th.dim, true)) })
    if (g.totalSec < 60) {
        slides.add(Slide(0) { it.addView(blob(headIcon(110))); it.addView(tv(tr("Пока мало данных", "Not enough data yet"), 26f, Th.text, true)); it.addView(tv(tr("Сыграйте немного — статистика начала вестись с обновления 2.0.0.", "Play a bit — stats started with 2.0.0."), 14f, Th.dim)) })
    } else {
        slides.add(Slide(0) { it.addView(blob(headIcon(110))); it.addView(tv(tr("Привет, ", "Hi, ") + nick + "!", 16f, Th.dim)); it.addView(tv(tr("Твой год", "Your year"), 30f, Th.text, true)); it.addView(tv(tr("в Minecraft $yr", "in Minecraft $yr"), 26f, Th.accent, true)); it.addView(tv(tr("Нажми справа, чтобы листать", "Tap the right side to continue"), 13f, Th.dim, false, 22)) })
        slides.add(q(tr("Сколько ты провёл в игре?", "How long did you play?")))
        slides.add(Slide(6500) { it.addView(blob(pxIcon("clock", 78), 130)); it.addView(count(g.totalSec, { v -> fmtDur(this, v) })); it.addView(tv(tr("в игре за это время", "in game"), 15f, Th.dim)); it.addView(tv(tr("В среднем по ", "Average ") + fmtDur(this, g.avgSec) + tr(" за запуск · ", " per session · ") + g.sessions + tr(" запусков", " sessions"), 12f, Th.dim)) })
        slides.add(Slide(7000) { it.addView(tv(tr("Любимая версия", "Favourite version"), 18f, Th.text, true)); it.addView(blob(pxIcon("star", 78), 130)); it.addView(tv(g.favVersion, 44f, Th.text, true)); it.addView(bars(g.versions) { x -> x.name }) })
        slides.add(q(tr("А что тебе по душе?", "What's your style?")))
        slides.add(Slide(7000) { it.addView(tv(tr("Любимый загрузчик", "Favourite loader"), 18f, Th.text, true)); it.addView(blob(pxIcon(g.favLoader.ifEmpty { "vanilla" }, 78), 130)); it.addView(tv(loaderName(g.favLoader), 44f, Th.text, true)); it.addView(bars(g.loaders) { x -> loaderName(x.name) }) })
        slides.add(Slide(6500) { it.addView(blob(pxIcon("flame", 78), 130)); it.addView(count(g.bestStreak.toLong(), { v -> v.toString() })); it.addView(tv(tr("дней подряд — лучшая серия", "days in a row — best streak"), 15f, Th.dim)); it.addView(tv("${g.daysPlayed} " + tr("дней в игре", "days played"), 12f, Th.dim)) })
        val peak = g.hours.indices.maxByOrNull { g.hours[it] } ?: 0
        val tot = maxOf(1L, g.totalSec)
        val night = (g.hours.slice(0..5).sum() * 100 / tot).toInt(); val wknd = ((g.weekdays[5] + g.weekdays[6]) * 100 / tot).toInt()
        val kind = when { night >= 30 -> tr("сова", "night owl"); peak in 5..11 -> tr("жаворонок", "early bird"); peak in 12..17 -> tr("дневной игрок", "daytime player"); else -> tr("вечерний игрок", "evening player") }
        val days = listOf("понедельник", "вторник", "среду", "четверг", "пятницу", "субботу", "воскресенье")
        val daysEn = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        val topDay = g.weekdays.indices.maxByOrNull { g.weekdays[it] } ?: 0
        slides.add(q(tr("Когда ты играешь?", "When do you play?")))
        slides.add(Slide(7500) { box ->
            box.addView(tv(String.format("%02d:00", peak), 54f, Th.text, true)); box.addView(tv(tr("любимое время для игры", "your favourite time to play"), 15f, Th.dim))
            box.addView(tv(tr("Ты — ", "You are a ") + kind + tr(". Чаще всего играешь в ${days[topDay]}.", ". You play most on ${daysEn[topDay]}."), 13f, Th.dim))
            val mx = maxOf(1L, g.hours.max())
            val hist = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
            g.hours.forEachIndexed { i, v ->
                hist.addView(View(this).apply { setBackgroundColor(if (i == peak) Th.accent else (Th.accent and 0xFFFFFF) or 0x66000000) },
                    LinearLayout.LayoutParams(0, maxOf(dp(3), (dp(110) * v / mx).toInt()), 1f).apply { setMargins(dp(1), 0, dp(1), 0) })
            }
            box.addView(hist, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(112)).apply { topMargin = dp(20); leftMargin = dp(22); rightMargin = dp(22) })
            box.addView(tv("00      04      08      12      16      20", 10f, Th.dim, false, 4))
            box.addView(tv("$night% " + tr("ночью", "at night") + "   ·   $wknd% " + tr("в выходные", "on weekends"), 14f, Th.accent, true, 16))
        })
        slides.add(q(tr("Один день.", "One day."), tr("Один марафон.", "One marathon.")))
        slides.add(Slide(6000) { it.addView(blob(pxIcon("hourglass", 78), 130)); it.addView(count(g.longestSec, { v -> fmtDur(this, v) })); it.addView(tv(tr("самая длинная сессия", "your longest session"), 15f, Th.dim)) })
        val arch = when { night >= 30 -> tr("Ночной странник", "Night wanderer"); g.longestSec >= 4 * 3600 -> tr("Марафонец", "Marathoner"); g.bestStreak >= 5 -> tr("Постоянный игрок", "Regular"); wknd >= 55 -> tr("Игрок выходного дня", "Weekend player"); else -> tr("Исследователь", "Explorer") }
        slides.add(Slide(0) { box ->
            box.addView(tv(tr("Твой тип игрока", "Your player type"), 18f, Th.text, true)); box.addView(tv(arch, 28f, Th.accent, true))
            val bmp = wrapBitmap(g, yr, arch, loaderName(g.favLoader), nick)
            box.addView(ImageView(this).apply { setImageBitmap(bmp); adjustViewBounds = true }, LinearLayout.LayoutParams(dp(230), dp(287)).apply { topMargin = dp(12); gravity = Gravity.CENTER_HORIZONTAL })
            box.addView(Button(this).apply {
                text = tr("Сохранить PNG", "Save PNG"); setTextColor(Th.accent); isAllCaps = false
                background = GradientDrawable().apply { setColor(Th.chip); setStroke(dp(2), Th.act); cornerRadius = dp(14).toFloat() }
                setOnClickListener { Toast.makeText(this@openWrapped, savePng(bmp), Toast.LENGTH_LONG).show() }
            }, LinearLayout.LayoutParams(dp(200), dp(46)).apply { topMargin = dp(12); gravity = Gravity.CENTER_HORIZONTAL })
        })
    }

    // ---- каркас ----
    val seg = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val bars = ArrayList<ProgressBar>()
    for (k in 1 until slides.size) {
        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; progress = 0
            progressDrawable = GradientDrawable().apply { setColor(Th.accent); cornerRadius = dp(2).toFloat() }
            background = GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = dp(2).toFloat() } }
        bars.add(pb); seg.addView(pb, LinearLayout.LayoutParams(0, dp(3), 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
    }
    val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
    layer.addView(body, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { topMargin = dp(60); bottomMargin = dp(48) })
    layer.addView(seg, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.TOP).apply { topMargin = dp(40); leftMargin = dp(10); rightMargin = dp(10) })
    layer.addView(TextView(this).apply { text = "Mobilix"; textSize = 16f; setTextColor(Th.accent); typeface = Typeface.DEFAULT_BOLD }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply { topMargin = dp(54); marginStart = dp(16) })
    layer.addView(TextView(this).apply { text = "✕"; textSize = 20f; setTextColor(Th.text); gravity = Gravity.CENTER; setOnClickListener { cur?.cancel(); rootFrame.removeView(layer) } },
        FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply { topMargin = dp(46) })
    layer.addView(TextView(this).apply { text = tl + date(g.since) + tr(" до ", " to ") + date(g.until); textSize = 11f; setTextColor(Th.dim); gravity = Gravity.CENTER },
        FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply { bottomMargin = dp(16) })
    var i = 0
    fun show(n: Int) {
        cur?.cancel()
        i = n.coerceIn(0, slides.size - 1)
        body.removeAllViews(); slides[i].build(body)
        bars.forEachIndexed { k, pb -> pb.progress = if (k + 1 < i) 1000 else 0 }
        val sl = slides[i]
        if (sl.dur > 0) {
            cur = ValueAnimator.ofInt(0, 1000).apply {
                duration = sl.dur; interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener { if (i >= 1) bars.getOrNull(i - 1)?.progress = it.animatedValue as Int }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    var cancelled = false
                    override fun onAnimationCancel(a: android.animation.Animator) { cancelled = true }
                    override fun onAnimationEnd(a: android.animation.Animator) { if (!cancelled) show(i + 1) }
                }); start()
            }
        } else bars.getOrNull(i - 1)?.progress = 1000
    }
    var downT = 0L
    layer.setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downT = System.currentTimeMillis(); cur?.pause() }
            MotionEvent.ACTION_UP -> {
                cur?.resume()
                if (System.currentTimeMillis() - downT < 300 && e.y > dp(100) && e.y < v.height - dp(40)) {
                    if (e.x < v.width / 2f) show(maxOf(1, i - 1)) else if (i < slides.size - 1) show(i + 1)
                }
            }
            MotionEvent.ACTION_CANCEL -> cur?.resume()
        }
        true
    }
    show(0)
}

private var cur: ValueAnimator? = null

private fun MainActivity.wrapBitmap(g: Stats.Agg, yr: Int, arch: String, loader: String, nick: String): Bitmap {
    val W = 1080; val H = 1350
    val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888); val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG); p.textAlign = Paint.Align.CENTER
    c.drawColor(Th.bg)
    p.shader = RadialGradient(220f, 0f, 1300f, (Th.accent and 0xFFFFFF) or 0x88000000.toInt(), Th.bg, Shader.TileMode.CLAMP); c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), p); p.shader = null
    fun text(s: String, y: Float, size: Float, col: Int, bold: Boolean = false) { p.color = col; p.textSize = size; p.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT; c.drawText(s, W / 2f, y, p) }
    text("MOBILIX  ·  " + tr("ИТОГИ ", "WRAPPED ") + yr, 110f, 34f, Th.accent, true)
    text(arch, 190f, 46f, Th.accent, true)
    text(fmtDur(this, g.totalSec), 330f, 110f, Th.text, true)
    text(tr("в игре", "in game") + " · " + g.sessions + " " + tr("запусков", "sessions"), 390f, 34f, Th.dim)
    fun row(y: Float, label: String, v: String) { text(label, y, 32f, Th.dim); text(v, y + 76, 66f, Th.text, true) }
    row(500f, tr("Любимая версия", "Favourite version"), g.favVersion.ifEmpty { "—" })
    row(700f, tr("Любимый загрузчик", "Favourite loader"), loader.ifEmpty { "—" })
    row(900f, tr("Лучшая серия дней", "Best day streak"), "${g.bestStreak} " + tr("дн.", "d"))
    row(1100f, tr("Самая долгая сессия", "Longest session"), fmtDur(this, g.longestSec))
    text(nick, 1290f, 28f, Th.dim)
    return bmp
}

private fun MainActivity.savePng(bmp: Bitmap): String {
    val name = "Mobilix-wrapped-${System.currentTimeMillis() / 1000}.png"
    return try {
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, "image/png"); put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Mobilix") }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)!!
            contentResolver.openOutputStream(uri)!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            tr("Сохранено в Pictures/Mobilix", "Saved to Pictures/Mobilix")
        } else {
            val f = File(getExternalFilesDir(null) ?: filesDir, name); f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            tr("Сохранено: ", "Saved: ") + f.path
        }
    } catch (e: Exception) { tr("Не удалось сохранить: ", "Could not save: ") + e.message }
}
