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
    val skin = skinCache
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
    return ImageView(this).apply { setImageBitmap(big); scaleType = ImageView.ScaleType.FIT_CENTER; layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, v.width * 0.16f) } }; clipToOutline = true }
}

private fun fmtDur(c: MainActivity, sec: Long): String {
    val h = sec / 3600; val m = (sec % 3600) / 60
    return if (h > 0) "$h ${c.tr("ч", "h")} $m ${c.tr("мин", "min")}" else "$m ${c.tr("мин", "min")}"
}

internal fun MainActivity.openWrapped() {
    val yr = wrapYear()
    prefs.edit().putBoolean("wrapSeen$yr", true).apply()
    val g = Stats.aggregate(this)
    skinCache = try { skinFile()?.let { BitmapFactory.decodeFile(it.path) } } catch (_: Exception) { null }
    val layer = FrameLayout(this).apply { setBackgroundColor(Th.bg); isClickable = true; clipChildren = false }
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
    fun blob(inner: View?, sizeDp: Int = 150, dim: Boolean = false) = FrameLayout(this).apply {
        clipChildren = false; clipToPadding = false
        addView(BlobView(this@openWrapped, dim), FrameLayout.LayoutParams((dp(sizeDp) * 1.8f).toInt(), (dp(sizeDp) * 1.8f).toInt(), Gravity.CENTER))
        if (inner != null) {
            val ring = FrameLayout(this@openWrapped).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Th.bg) } }
            addView(ring, FrameLayout.LayoutParams((dp(sizeDp) * 0.62f).toInt(), (dp(sizeDp) * 0.62f).toInt(), Gravity.CENTER))
            val w = inner.layoutParams?.width ?: dp(80); val h = inner.layoutParams?.height ?: dp(80)
            addView(inner, FrameLayout.LayoutParams(w, h, Gravity.CENTER))
            inner.animate().cancel(); inner.translationY = 0f
            val fl = ValueAnimator.ofFloat(0f, 1f).apply { duration = 2600; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                addUpdateListener { inner.translationY = -dp(4) * (it.animatedValue as Float) } }
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener { override fun onViewAttachedToWindow(v: View) { fl.start() }; override fun onViewDetachedFromWindow(v: View) { fl.cancel() } })
        }
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(10) }
    }
    fun count(to: Long, fmt: (Long) -> String, sp: Float = 54f): TextView {
        val t = tv(fmt(0), sp, Th.text, true, 12)
        ValueAnimator.ofFloat(0f, 1f).apply { duration = 1900; startDelay = 350; interpolator = android.view.animation.DecelerateInterpolator(2.6f)
            addUpdateListener { t.text = fmt((to * (it.animatedValue as Float)).toLong()) } }.start()
        return t
    }
    fun bars(list: List<Stats.Named>, fmt: (Stats.Named) -> String): View {
        val mx = maxOf(1L, list.maxOfOrNull { it.sec } ?: 1L)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14); leftMargin = dp(28); rightMargin = dp(28) }
            list.take(5).forEachIndexed { idx, x ->
                val row = LinearLayout(this@openWrapped).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.addView(TextView(this@openWrapped).apply { text = fmt(x); textSize = 12f; setTextColor(Th.dim) }, LinearLayout.LayoutParams(dp(78), ViewGroup.LayoutParams.WRAP_CONTENT))
                val bar = GrowBar(this@openWrapped, x.sec.toFloat() / mx, idx * 140L)
                row.addView(bar, LinearLayout.LayoutParams(0, dp(10), 1f).apply { marginStart = dp(6); marginEnd = dp(6) })
                row.addView(TextView(this@openWrapped).apply { text = fmtDur(this@openWrapped, x.sec); textSize = 12f; setTextColor(Th.dim); gravity = Gravity.END }, LinearLayout.LayoutParams(dp(78), ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(26)))
            }
        }
    }

    // ---- слайды ----
    class Slide(val dur: Long, val build: (LinearLayout) -> Unit)
    val slides = ArrayList<Slide>()
    fun q(a: String, b: String? = null) = Slide(1700) { it.addView(tv(a, 22f, Th.text, true)); if (b != null) it.addView(tv(b, 28f, Th.accent, true)) }
    slides.add(Slide(2800) { it.addView(blob(null, 150, true)); it.addView(tv(tr("Собираем твой год…", "Putting your year together…"), 20f, Th.dim, true)) })
    if (g.totalSec < 60) {
        slides.add(Slide(0) { it.addView(blob(headIcon(72))); it.addView(tv(tr("Пока мало данных", "Not enough data yet"), 26f, Th.text, true)); it.addView(tv(tr("Сыграйте немного — статистика начала вестись с обновления 2.0.0.", "Play a bit — stats started with 2.0.0."), 14f, Th.dim)) })
    } else {
        slides.add(Slide(0) { it.addView(blob(headIcon(72))); it.addView(tv(tr("Привет, ", "Hi, ") + nick + "!", 16f, Th.dim)); it.addView(tv(tr("Твой год", "Your year"), 30f, Th.text, true)); it.addView(tv(tr("в Minecraft $yr", "in Minecraft $yr"), 26f, Th.accent, true)); it.addView(tv(tr("Нажми справа, чтобы листать", "Tap the right side to continue"), 13f, Th.dim, false, 22)) })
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
            box.addView(HistView(this, g.hours, peak), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150)).apply { topMargin = dp(18); leftMargin = dp(18); rightMargin = dp(18) })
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
    val bars = ArrayList<SegBar>()
    for (k in 1 until slides.size) { val pb = SegBar(this); bars.add(pb); seg.addView(pb, LinearLayout.LayoutParams(0, dp(4), 1f).apply { setMargins(dp(2), 0, dp(2), 0) }) }
    layer.addView(TwinkleView(this, 46, 7), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; clipChildren = false; clipToPadding = false }
    layer.addView(body, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { topMargin = dp(60); bottomMargin = dp(48) })
    layer.addView(TwinkleView(this, 16, 31), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    layer.addView(seg, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4), Gravity.TOP).apply { topMargin = dp(40); leftMargin = dp(10); rightMargin = dp(10) })
    layer.addView(TextView(this).apply { text = "MOBILIX"; textSize = 15f; letterSpacing = 0.22f; typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        setTextColor(Th.accent); post { paint.shader = LinearGradient(0f, 0f, width.toFloat(), 0f, intArrayOf(Th.accent, Color.WHITE, Th.accent), null, Shader.TileMode.CLAMP); invalidate() } }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply { topMargin = dp(54); marginStart = dp(16) })
    layer.addView(TextView(this).apply { text = "✕"; textSize = 20f; setTextColor(Th.text); gravity = Gravity.CENTER; setOnClickListener { cur?.cancel(); rootFrame.removeView(layer) } },
        FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply { topMargin = dp(46) })
    layer.addView(TextView(this).apply { text = tl + date(g.since) + tr(" до ", " to ") + date(g.until); textSize = 11f; setTextColor(Th.dim); gravity = Gravity.CENTER },
        FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply { bottomMargin = dp(16) })
    var i = 0
    fun show(n: Int) {
        cur?.cancel()
        i = n.coerceIn(0, slides.size - 1)
        body.removeAllViews(); slides[i].build(body)
        bars.forEachIndexed { k, pb -> pb.frac = if (k + 1 < i) 1f else 0f }
        animateIn(body)
        val sl = slides[i]
        if (sl.dur > 0) {
            cur = ValueAnimator.ofInt(0, 1000).apply {
                duration = sl.dur; interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener { if (i >= 1) bars.getOrNull(i - 1)?.frac = (it.animatedValue as Int) / 1000f }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    var cancelled = false
                    override fun onAnimationCancel(a: android.animation.Animator) { cancelled = true }
                    override fun onAnimationEnd(a: android.animation.Animator) { if (!cancelled) show(i + 1) }
                }); start()
            }
        } else bars.getOrNull(i - 1)?.frac = 1f
    }
    var downT = 0L
    layer.setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downT = System.currentTimeMillis(); if (i > 0) cur?.pause() }
            MotionEvent.ACTION_UP -> {
                if (i > 0) cur?.resume()
                if (i > 0 && System.currentTimeMillis() - downT < 300 && e.y > dp(100) && e.y < v.height - dp(40)) {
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
private var skinCache: Bitmap? = null

private fun MainActivity.wrapBitmap(g: Stats.Agg, yr: Int, arch: String, loader: String, nick: String): Bitmap {
    val W = 1080; val H = 1350
    val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888); val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG); p.textAlign = Paint.Align.CENTER
    c.drawColor(Th.bg)
    fun glow(x: Float, y: Float, r: Float, a: Int) { p.shader = RadialGradient(x, y, r, (Th.accent and 0xFFFFFF) or (a shl 24), Color.TRANSPARENT, Shader.TileMode.CLAMP); c.drawCircle(x, y, r, p); p.shader = null }
    glow(180f, 120f, 620f, 0x66); glow(940f, 1180f, 560f, 0x55); glow(900f, 380f, 300f, 0x33)
    fun text(s: String, y: Float, size: Float, col: Int, bold: Boolean = false, x: Float = W / 2f, al: Paint.Align = Paint.Align.CENTER) { p.color = col; p.textSize = size; p.textAlign = al; p.typeface = if (bold) Typeface.create("sans-serif-black", Typeface.NORMAL) else Typeface.DEFAULT; c.drawText(s, x, y, p) }
    p.letterSpacing = 0.2f; text("MOBILIX  ·  " + tr("ИТОГИ ", "WRAPPED ") + yr, 110f, 32f, Th.accent, true); p.letterSpacing = 0f
    text(arch, 195f, 60f, Th.text, true)
    fun card(l: Float, t: Float, r: Float, b: Float) {
        p.color = 0x22FFFFFF; c.drawRoundRect(RectF(l, t, r, b), 48f, 48f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 3f; p.color = (Th.accent and 0xFFFFFF) or 0x66000000; c.drawRoundRect(RectF(l, t, r, b), 48f, 48f, p); p.style = Paint.Style.FILL
    }
    card(60f, 260f, 1020f, 560f)
    text(fmtDur(this, g.totalSec), 440f, 130f, Th.text, true)
    text(tr("в игре", "in game") + " · " + g.sessions + " " + tr("запусков", "sessions"), 510f, 34f, Th.dim)
    fun cell(x: Float, y: Float, label: String, v: String) { card(x, y, x + 468f, y + 300f); text(label, y + 95f, 30f, Th.dim, false, x + 234f); text(v, y + 215f, if (v.length > 9) 50f else 66f, Th.text, true, x + 234f) }
    cell(60f, 600f, tr("Любимая версия", "Favourite version"), g.favVersion.ifEmpty { "—" })
    cell(552f, 600f, tr("Любимый загрузчик", "Favourite loader"), loader.ifEmpty { "—" })
    cell(60f, 930f, tr("Серия дней", "Day streak"), "${g.bestStreak} " + tr("дн.", "d"))
    cell(552f, 930f, tr("Самая долгая сессия", "Longest session"), fmtDur(this, g.longestSec))
    text(nick, 1300f, 30f, Th.dim)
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


// ---------- вспомогательные виды ----------

/** Волнистый «живой» круг: форма и размер плавно меняются, градиент вращается, снаружи свечение. */
private class BlobView(ctx: android.content.Context, val dim: Boolean) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val t0 = System.nanoTime()
    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }
    override fun onDraw(c: Canvas) {
        val t = (System.nanoTime() - t0) / 1e9f
        val w = width.toFloat(); val h = height.toFloat(); val cx = w / 2; val cy = h / 2
        val base = minOf(w, h) / 1.8f / 2f * 0.82f
        val pulse = 1f + 0.05f * Math.sin(t * 1.7).toFloat()
        val n = 8
        val pts = Array(n) { k ->
            val a = (k * 2 * Math.PI / n).toFloat() + t * 0.18f
            val rr = base * pulse * (1f + 0.11f * Math.sin(t * 1.3 + k * 1.9).toFloat() + 0.06f * Math.sin(t * 2.1 + k * 0.7).toFloat())
            floatArrayOf(cx + rr * Math.cos(a.toDouble()).toFloat(), cy + rr * Math.sin(a.toDouble()).toFloat())
        }
        path.reset()
        for (k in 0 until n) {
            val p0 = pts[(k + n - 1) % n]; val p1 = pts[k]; val p2 = pts[(k + 1) % n]; val p3 = pts[(k + 2) % n]
            if (k == 0) path.moveTo(p1[0], p1[1])
            path.cubicTo(p1[0] + (p2[0] - p0[0]) / 6f, p1[1] + (p2[1] - p0[1]) / 6f, p2[0] - (p3[0] - p1[0]) / 6f, p2[1] - (p3[1] - p1[1]) / 6f, p2[0], p2[1])
        }
        path.close()
        val acc = Th.accent
        glow.color = (acc and 0xFFFFFF) or 0x66000000; glow.setShadowLayer(base * 0.45f, 0f, 0f, (acc and 0xFFFFFF) or 0xAA000000.toInt())
        c.drawPath(path, glow)
        val light = Color.rgb(minOf(255, Color.red(acc) + 90), minOf(255, Color.green(acc) + 90), minOf(255, Color.blue(acc) + 90))
        val sg = SweepGradient(cx, cy, intArrayOf(acc, Th.act, light, Th.act, acc), null)
        val m = Matrix(); m.postRotate(t * 22f, cx, cy); sg.setLocalMatrix(m)
        p.shader = sg; p.alpha = if (dim) 90 else 255
        c.drawPath(path, p)
        p.shader = null
        postInvalidateOnAnimation()
    }
}

/** Мерцающие звёздочки на фоне. */
private class TwinkleView(ctx: android.content.Context, n: Int, seed: Long) : View(ctx) {
    private val rnd = java.util.Random(seed)
    private val xs = FloatArray(n) { rnd.nextFloat() }; private val ys = FloatArray(n) { rnd.nextFloat() }
    private val ph = FloatArray(n) { rnd.nextFloat() * 6.28f }; private val sp = FloatArray(n) { 0.8f + rnd.nextFloat() * 1.8f }; private val sz = FloatArray(n) { 1.5f + rnd.nextFloat() * 3.5f }
    init { isClickable = false }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t0 = System.nanoTime()
    override fun onDraw(c: Canvas) {
        val t = (System.nanoTime() - t0) / 1e9f; val d = resources.displayMetrics.density
        for (i in xs.indices) {
            val a = (0.5f + 0.5f * Math.sin((t * sp[i] + ph[i]).toDouble()).toFloat())
            p.color = Color.WHITE; p.alpha = (a * 190).toInt()
            val x = xs[i] * width; val y = ys[i] * height; val r = sz[i] * d * (0.6f + 0.6f * a)
            c.drawCircle(x, y, r * 0.55f, p)
            p.strokeWidth = d; c.drawLine(x - r * 1.6f, y, x + r * 1.6f, y, p); c.drawLine(x, y - r * 1.6f, x, y + r * 1.6f, p)
        }
        postInvalidateOnAnimation()
    }
}

/** Сегмент прогресса сверху: заполняется на долю frac. */
private class SegBar(ctx: android.content.Context) : View(ctx) {
    var frac = 0f; set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val r = height / 2f
        p.color = 0x33FFFFFF; c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
        if (frac > 0f) { p.color = Th.accent; c.drawRoundRect(0f, 0f, width * frac, height.toFloat(), r, r, p) }
    }
}

/** Полоска-диаграмма с плавным ростом. */
private class GrowBar(ctx: android.content.Context, val target: Float, val delay: Long) : View(ctx) {
    private var f = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { ValueAnimator.ofFloat(0f, 1f).apply { duration = 900; startDelay = 500 + delay; interpolator = android.view.animation.DecelerateInterpolator(2f); addUpdateListener { f = it.animatedValue as Float; invalidate() } }.start() }
    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val r = h / 2
        p.shader = null; p.color = 0x22FFFFFF; c.drawRoundRect(0f, 0f, width.toFloat(), h, r, r, p)
        val w = maxOf(h, width * target * f)
        p.shader = LinearGradient(0f, 0f, w, 0f, Th.act, Th.accent, Shader.TileMode.CLAMP); c.drawRoundRect(0f, 0f, w, h, r, r, p); p.shader = null
    }
}

/** Гистограмма по часам: скруглённые столбики с градиентом, рост по очереди, подсвеченный пик. */
private class HistView(ctx: android.content.Context, val hours: LongArray, val peak: Int) : View(ctx) {
    private var f = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { setLayerType(LAYER_TYPE_SOFTWARE, null)
        ValueAnimator.ofFloat(0f, 1f).apply { duration = 1600; startDelay = 450; addUpdateListener { f = it.animatedValue as Float; invalidate() } }.start() }
    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val mx = maxOf(1L, hours.max()).toFloat(); val labelH = 18f * d; val top = 6f * d
        val avail = height - labelH - top; val slot = width / 24f; val bw = slot * 0.62f
        for (i in 0 until 24) {
            val local = ((f * 1.6f) - i * 0.03f).coerceIn(0f, 1f); val e = 1f - (1f - local) * (1f - local) * (1f - local)
            val bh = maxOf(bw, avail * (hours[i] / mx)) * e
            val l = i * slot + (slot - bw) / 2; val b = top + avail; val t = b - bh
            if (i == peak) { p.setShadowLayer(10f * d, 0f, 0f, Th.accent); p.shader = LinearGradient(0f, t, 0f, b, Th.accent, Th.act, Shader.TileMode.CLAMP) }
            else { p.clearShadowLayer(); p.shader = LinearGradient(0f, t, 0f, b, (Th.accent and 0xFFFFFF) or 0xAA000000.toInt(), (Th.act and 0xFFFFFF) or 0x55000000, Shader.TileMode.CLAMP) }
            c.drawRoundRect(l, t, l + bw, b, bw / 2, bw / 2, p)
        }
        p.clearShadowLayer(); p.shader = null; p.color = Th.dim; p.textSize = 10f * d; p.textAlign = Paint.Align.CENTER
        for (i in 0 until 24 step 4) c.drawText("%02d".format(i), i * slot + slot / 2, height - 3f * d, p)
    }
}

/** Появление содержимого слайда: элементы по очереди выезжают и проявляются. */
private fun animateIn(box: LinearLayout) {
    for (i in 0 until box.childCount) {
        val v = box.getChildAt(i)
        v.alpha = 0f; v.translationY = 46f * box.resources.displayMetrics.density; v.scaleX = 0.92f; v.scaleY = 0.92f
        v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setStartDelay(60L + i * 110L).setDuration(520)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.1f)).start()
    }
}
