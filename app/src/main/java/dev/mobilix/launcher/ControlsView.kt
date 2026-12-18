package dev.mobilix.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

const val K_KEY = 0
const val K_MOUSE = 1
const val K_SCROLL = 2
const val K_KEYBOARD = 3
const val K_HIDE = 4
const val K_VMOUSE = 5
/** Поделиться адресом ZeroTier и портом открытого для сети мира (пишет их в чат и копирует). */
const val K_SHAREIP = 6
/** Макрос: последовательность нажатий (Macros), код — id макроса. */
const val K_MACRO = 7

class Btn(
    var label: String, var kind: Int, var code: Int,
    var cx: Float, var cy: Float, var w: Int, var h: Int, var toggle: Boolean = false
) {
    var pressed = false
    var on = false
    /** Дополнительные действия комбинации (тип, код): нажимаются вместе с основным. */
    val extra = ArrayList<IntArray>()
    fun toJson(): JSONObject {
        val o = JSONObject().put("l", label).put("k", kind).put("c", code).put("x", cx.toDouble())
            .put("y", cy.toDouble()).put("w", w).put("h", h).put("t", toggle)
        if (extra.isNotEmpty()) o.put("e", JSONArray().also { a -> extra.forEach { a.put(JSONArray().put(it[0]).put(it[1])) } })
        return o
    }
}

/** Имена клавиш для назначения: (название, тип, код GLFW). */
private val KEY_CHOICES: List<Triple<String, Int, Int>> = buildList {
    add(Triple("Мышь: левая (ломать/бить)", K_MOUSE, 0))
    add(Triple("Мышь: правая (ставить/использовать)", K_MOUSE, 1))
    add(Triple("Мышь: средняя", K_MOUSE, 2))
    add(Triple("Экранная клавиатура", K_KEYBOARD, 0))
    add(Triple("Скрыть/показать кнопки", K_HIDE, 0))
    add(Triple("Виртуальная мышь вкл/выкл", K_VMOUSE, 0))
    add(Triple("Поделиться IP (ZeroTier)", K_SHAREIP, 0))
    add(Triple("Макрос…", K_MACRO, 0))
    add(Triple("Колесо вверх", K_SCROLL, 1))
    add(Triple("Колесо вниз", K_SCROLL, -1))
    add(Triple("Пробел", K_KEY, 32)); add(Triple("Esc", K_KEY, 256)); add(Triple("Enter", K_KEY, 257))
    add(Triple("Tab", K_KEY, 258)); add(Triple("Backspace", K_KEY, 259))
    add(Triple("Стрелка вверх", K_KEY, 265)); add(Triple("Стрелка вниз", K_KEY, 264))
    add(Triple("Стрелка влево", K_KEY, 263)); add(Triple("Стрелка вправо", K_KEY, 262))
    add(Triple("Левый Shift", K_KEY, 340)); add(Triple("Левый Ctrl", K_KEY, 341)); add(Triple("Левый Alt", K_KEY, 342))
    for (c in 'A'..'Z') add(Triple(c.toString(), K_KEY, c.code))
    for (c in '0'..'9') add(Triple(c.toString(), K_KEY, c.code))
    for (i in 1..12) add(Triple("F$i", K_KEY, 289 + i))
    add(Triple("/", K_KEY, 47)); add(Triple(",", K_KEY, 44)); add(Triple(".", K_KEY, 46))
    add(Triple("-", K_KEY, 45)); add(Triple("=", K_KEY, 61)); add(Triple("`", K_KEY, 96))
    add(Triple("Page Up", K_KEY, 266)); add(Triple("Page Down", K_KEY, 267))
}

fun keyName(kind: Int, code: Int): String =
    if (kind == K_MACRO) "Макрос: " + Macros.nameOf(code) else KEY_CHOICES.firstOrNull { it.second == kind && it.third == code }?.first ?: "?"

/** Слой управления поверх игры: кнопки, камера, режим редактирования раскладки. */
class ControlsView(ctx: Context) : View(ctx) {
    /** Режим «Управление Bedrock»: касание — удар, удержание — добыча; своя раскладка кнопок (controls_bedrock.json). */
    private val bedrock: Boolean = try { JSONObject(File(ctx.filesDir, "game_settings.json").readText()).optBoolean("bedrock", false) } catch (_: Throwable) { false }
    private val file = File(ctx.filesDir, if (bedrock) "controls_bedrock.json" else "controls.json")
    private val d = ctx.resources.displayMetrics.density
    val buttons = ArrayList<Btn>()
    var sens = 1.0f
    var gameScale = 1f
    /** Сдвиг касаний влево (px экрана): окно без «рисования под вырезом» игра видит смещённым на ширину выреза. */
    var shiftX = 0f
    /** Игра в окне без «рисования под вырезом» видит курсор как (x + mapR) * mapK (px вида); в остальных режимах mapR=0, mapK=1. */
    var mapR = 0f
    var mapK = 1f
    private fun gxv(vx: Double): Double {
        if (mapR <= 0f) return vx
        // по замерам: слева нужно ~57% выреза, справа ~100% (сдвиг растёт линейно вдоль экрана)
        val w = (width * gameScale).toDouble().coerceAtLeast(1.0)
        return vx + mapR * gameScale * (0.57 + 0.43 * (vx / w).coerceIn(0.0, 1.0))
    }
    private val joy: Boolean = try { JSONObject(File(ctx.filesDir, "game_settings.json").readText()).optBoolean("joystick", false) } catch (_: Throwable) { false }
    private var joyPtr = -1
    private var jdx = 0f
    private var jdy = 0f
    private val joyKeys = booleanArrayOf(false, false, false, false, false) // W A S D Ctrl
    private fun isDpad(b: Btn) = joy && b.kind == K_KEY && b.label in setOf("▲", "▼", "◀", "▶")
    private fun joyCx() = 0.13f * width
    private fun joyCy() = 0.74f * height
    private fun joyR() = 62f * d
    private var hidden = false
    var editing = false
        set(v) { field = v; if (!v) save(); invalidate() }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * d }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER }

    private sealed class Owner {
        class B(val b: Btn, var sx: Float, var sy: Float, var moved: Boolean = false) : Owner()
        class Cam(var lx: Float, var ly: Float, val sx: Float = 0f, val sy: Float = 0f, val t0: Long = 0L, var moved: Boolean = false, var held: Boolean = false, var hold: Runnable? = null) : Owner()
        class Pad(val sx: Float, val sy: Float, var lx: Float, var ly: Float, val t0: Long, var moved: Boolean = false) : Owner()
        object Gui : Owner()
    }
    private val owners = HashMap<Int, Owner>()
    private var vx = 0.0
    private var vy = 0.0

    // ---------- виртуальная мышь ----------
    /** Включена ли виртуальная мышь (палец двигает курсор, клик отдельными кнопками). */
    var vm = false
        private set
    private var lastGui = false
    private var scrollAcc = 0f
    private val vbtns = listOf(
        Btn("▲", K_SCROLL, 1, 0.95f, 0.26f, 56, 56),
        Btn("ЛКМ", K_MOUSE, 0, 0.95f, 0.42f, 56, 56),
        Btn("ПКМ", K_MOUSE, 1, 0.95f, 0.58f, 56, 56),
        Btn("▼", K_SCROLL, -1, 0.95f, 0.74f, 56, 56)
    )
    private val cursorPath = android.graphics.Path()

    /** Мышь работает только пока открыт интерфейс (курсор не захвачен игрой). */
    private fun vmActive() = vm && !editing && !cursorDisabled()

    private fun centerCursor() {
        vx = width * gameScale / 2.0; vy = height * gameScale / 2.0
        try { Native.pushEvent(3, gxv(vx), vy, 0) } catch (_: Throwable) {}
    }

    private fun setVm(on: Boolean) {
        vm = on
        if (on) centerCursor()
        save(); invalidate()
    }

    private val tick = object : Runnable {
        override fun run() {
            val g = !cursorDisabled()
            if (g != lastGui) {
                lastGui = g
                if (g && vm) centerCursor()   // игра ставит курсор в центр при открытии меню
                invalidate()
            }
            postDelayed(this, 250)
        }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(tick) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

    init { load() }

    // ---------- раскладка ----------
    private fun bedrockDefaults() {
        buttons.clear()
        fun k(l: String, c: Int, x: Float, y: Float, w: Int, h: Int = w, t: Boolean = false) = buttons.add(Btn(l, K_KEY, c, x, y, w, h, t))
        // крестовина слева (как в Pocket Edition), в центре — бег
        k("▲", 'W'.code, 0.12f, 0.62f, 56); k("▼", 'S'.code, 0.12f, 0.90f, 56)
        k("◀", 'A'.code, 0.06f, 0.76f, 56); k("▶", 'D'.code, 0.18f, 0.76f, 56)
        k("Бег", 341, 0.12f, 0.76f, 40, 40, true)
        // справа: прыжок, приседание, «ставить» (ПКМ)
        k("Прыжок", 32, 0.90f, 0.76f, 84)
        k("Присед", 340, 0.80f, 0.88f, 52, 52, true)
        buttons.add(Btn("Ставить", K_MOUSE, 1, 0.90f, 0.55f, 64, 64))
        // верхний ряд: пауза по центру
        buttons.add(Btn("GUI", K_HIDE, 0, 0.035f, 0.09f, 40, 40))
        buttons.add(Btn("⌨", K_KEYBOARD, 0, 0.12f, 0.07f, 40, 40))
        k("Чат", 'T'.code, 0.19f, 0.07f, 40); k("F5", 294, 0.26f, 0.07f, 40)
        k("II", 256, 0.50f, 0.07f, 44)
        buttons.add(Btn("↘", K_SHAREIP, 0, 0.61f, 0.07f, 40, 40))
        buttons.add(Btn("Мышь", K_VMOUSE, 0, 0.68f, 0.07f, 40, 40))
        k("Бросить", 'Q'.code, 0.88f, 0.07f, 40)
        // хотбар по центру, инвентарь справа от него
        for (i in 1..9) k(i.toString(), 48 + i, 0.5f + (i - 5) * 0.043f, 0.94f, 36)
        k("Инв.", 'E'.code, 0.72f, 0.94f, 44)
        sens = 1.0f
    }

    private fun defaults() {
        if (bedrock) { bedrockDefaults(); return }
        buttons.clear()
        fun k(l: String, c: Int, x: Float, y: Float, w: Int, h: Int = w, t: Boolean = false) =
            buttons.add(Btn(l, K_KEY, c, x, y, w, h, t))
        // крестовина слева
        k("▲", 'W'.code, 0.13f, 0.60f, 56); k("▼", 'S'.code, 0.13f, 0.88f, 56)
        k("◀", 'A'.code, 0.065f, 0.74f, 56); k("▶", 'D'.code, 0.195f, 0.74f, 56)
        // действия справа
        buttons.add(Btn("Бить", K_MOUSE, 0, 0.77f, 0.73f, 76, 76))
        buttons.add(Btn("Ставить", K_MOUSE, 1, 0.89f, 0.60f, 76, 76))
        k("Прыжок", 32, 0.91f, 0.84f, 88)
        k("Присед", 340, 0.77f, 0.91f, 56, 56, true)
        k("Бег", 341, 0.27f, 0.70f, 56, 56, true)
        // верхний ряд
        buttons.add(Btn("⌨", K_KEYBOARD, 0, 0.12f, 0.07f, 40, 40)); k("F3", 292, 0.33f, 0.07f, 40)
        buttons.add(Btn("GUI", K_HIDE, 0, 0.035f, 0.09f, 40, 40))
        buttons.add(Btn("↘", K_SHAREIP, 0, 0.61f, 0.07f, 40, 40))
        buttons.add(Btn("Мышь", K_VMOUSE, 0, 0.68f, 0.07f, 40, 40))
        k("F5", 294, 0.26f, 0.07f, 40); k("Чат", 'T'.code, 0.19f, 0.07f, 40); k("Esc", 256, 0.40f, 0.07f, 40)
        k("Инв.", 'E'.code, 0.47f, 0.07f, 40); k("Бросить", 'Q'.code, 0.54f, 0.07f, 40)
        // хотбар
        for (i in 1..9) k(i.toString(), 48 + i, 0.335f + (i - 1) * 0.041f, 0.94f, 34)
        sens = 1.0f
    }

    fun save() {
        try {
            val a = JSONArray()
            buttons.forEach { a.put(it.toJson()) }
            file.writeText(JSONObject().put("v", 7).put("sens", sens.toDouble()).put("vm", vm).put("buttons", a).toString())
        } catch (_: Throwable) {
        }
    }

    private fun load() {
        try {
            if (file.exists()) {
                val j = JSONObject(file.readText())
                sens = j.optDouble("sens", 1.0).toFloat()
                vm = j.optBoolean("vm", false)
                val a = j.getJSONArray("buttons")
                buttons.clear()
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    val nb = Btn(o.getString("l"), o.getInt("k"), o.getInt("c"), o.getDouble("x").toFloat(),
                        o.getDouble("y").toFloat(), o.getInt("w"), o.getInt("h"), o.optBoolean("t"))
                    o.optJSONArray("e")?.let { e -> for (q in 0 until e.length()) { val p = e.getJSONArray(q); nb.extra.add(intArrayOf(p.getInt(0), p.getInt(1))) } }
                    buttons.add(nb)
                }
                val ver = j.optInt("v", 0)
                if (ver < 2) migrate()
                if (ver < 3) addNew()
                if (ver < 4) migrate4()
                if (ver < 5) { buttons.firstOrNull { it.kind == K_KEY && it.code == 341 && it.label == "Бег" }?.toggle = true; save() }
                if (ver < 6) {
                    if (buttons.none { it.kind == K_VMOUSE }) buttons.add(Btn("Мышь", K_VMOUSE, 0, 0.61f, 0.07f, 40, 40))
                    save()
                }
                if (ver < 7) {
                    // кнопка «Поделиться IP» встаёт перед мышью, мышь сдвигается правее (только если она стояла на месте по умолчанию)
                    if (buttons.none { it.kind == K_SHAREIP }) {
                        buttons.firstOrNull { it.kind == K_VMOUSE && it.cx == 0.61f && it.cy == 0.07f }?.let {
                            it.cx = 0.68f
                            buttons.add(Btn("↘", K_SHAREIP, 0, 0.61f, 0.07f, 40, 40))
                        }
                    }
                    save()
                }
                if (buttons.isNotEmpty()) return
            }
        } catch (_: Throwable) {
        }
        defaults()
    }

    /** Перенос старой раскладки: бить/ставить местами, бить чуть выше, присед под ним, прыжок крупнее. */
    private fun migrate() {
        val atk = buttons.firstOrNull { it.kind == K_MOUSE && it.code == 0 }
        val use = buttons.firstOrNull { it.kind == K_MOUSE && it.code == 1 }
        if (atk != null && use != null) {
            val ax = atk.cx; val ay = atk.cy
            atk.cx = use.cx; atk.cy = use.cy - 0.03f
            use.cx = ax; use.cy = ay
            buttons.firstOrNull { it.kind == K_KEY && it.code == 340 }?.let { it.cx = atk.cx; it.cy = 0.91f }
        }
        buttons.firstOrNull { it.kind == K_KEY && it.code == 32 }?.let { it.w = 88; it.h = 88 }
        save()
    }

    /** Версия 3: кнопки клавиатуры, F3 и GUI (F1). */
    private fun addNew() {
        if (buttons.none { it.kind == K_KEYBOARD }) buttons.add(Btn("⌨", K_KEYBOARD, 0, 0.12f, 0.07f, 40, 40))
        if (buttons.none { it.kind == K_KEY && it.code == 292 }) buttons.add(Btn("F3", K_KEY, 292, 0.19f, 0.07f, 40, 40))
        if (buttons.none { it.kind == K_KEY && it.code == 290 }) buttons.add(Btn("GUI", K_KEY, 290, 0.035f, 0.09f, 40, 40))
        save()
    }

    /** Версия 4: GUI скрывает кнопки (не F1), чат и F3 поменялись местами. */
    private fun migrate4() {
        buttons.filter { it.kind == K_KEY && it.code == 290 && it.label == "GUI" }.forEach { it.kind = K_HIDE; it.code = 0 }
        val f3 = buttons.firstOrNull { it.kind == K_KEY && it.code == 292 }
        val chat = buttons.firstOrNull { it.kind == K_KEY && it.code == 'T'.code }
        if (f3 != null && chat != null && f3.cx < chat.cx) { val t = f3.cx; f3.cx = chat.cx; chat.cx = t }
        save()
    }

    fun reset() { defaults(); save(); invalidate() }

    // ---------- отрисовка ----------
    private fun rect(b: Btn): RectF {
        val cx = b.cx * width; val cy = b.cy * height
        return RectF(cx - b.w * d / 2, cy - b.h * d / 2, cx + b.w * d / 2, cy + b.h * d / 2)
    }

    private fun drawBtn(c: Canvas, b: Btn) {
        val r = rect(b)
        val lit = b.pressed || b.on || (b.kind == K_VMOUSE && vm)
        // плоский современный вид: тёмная полупрозрачная плашка, тонкая рамка, скругление от размера кнопки
        val rad = minOf(r.width(), r.height()) * 0.3f
        fill.color = if (lit) 0xB3FFFFFF.toInt() else if (editing) 0x66FFD54F else 0x66181C22
        c.drawRoundRect(r, rad, rad, fill)
        val sw = line.strokeWidth; line.strokeWidth = 1f * d
        line.color = if (editing) 0xFFFFC107.toInt() else if (lit) 0x00000000 else 0x55FFFFFF
        c.drawRoundRect(r, rad, rad, line)
        line.strokeWidth = sw
        txt.color = if (lit) Color.BLACK else Color.WHITE
        txt.textSize = (if (b.label.length > 3) 11f else 15f).coerceAtMost(b.h * 0.4f) * d
        c.drawText(b.label, r.centerX(), r.centerY() + txt.textSize * 0.35f, txt)
    }

    private fun drawCursor(c: Canvas) {
        val x = (vx / gameScale).toFloat(); val y = (vy / gameScale).toFloat()
        val s = 22f * d
        cursorPath.reset()
        cursorPath.moveTo(x, y); cursorPath.lineTo(x, y + s); cursorPath.lineTo(x + s * 0.3f, y + s * 0.75f)
        cursorPath.lineTo(x + s * 0.55f, y + s * 1.1f); cursorPath.lineTo(x + s * 0.72f, y + s * 1.0f)
        cursorPath.lineTo(x + s * 0.48f, y + s * 0.66f); cursorPath.lineTo(x + s * 0.78f, y + s * 0.66f)
        cursorPath.close()
        fill.color = Color.WHITE; c.drawPath(cursorPath, fill)
        line.color = Color.BLACK; line.strokeWidth = 1.5f * d; c.drawPath(cursorPath, line)
        line.strokeWidth = 2f * d
    }

    override fun onDraw(c: Canvas) {
        for (b in buttons) {
            if (hidden && !editing && b.kind != K_HIDE) continue
            if (isDpad(b)) continue
            drawBtn(c, b)
        }
        if (vmActive()) {
            for (b in vbtns) drawBtn(c, b)
            drawCursor(c)
        }
        if (joy && (!hidden || editing)) {
            val cx = joyCx(); val cy = joyCy(); val r = joyR()
            fill.color = 0x33FFFFFF; c.drawCircle(cx, cy, r, fill)
            line.color = 0x88FFFFFF.toInt(); c.drawCircle(cx, cy, r, line)
            fill.color = if (joyPtr >= 0) 0xCCFFFFFF.toInt() else 0x88FFFFFF.toInt()
            c.drawCircle(cx + jdx, cy + jdy, r * 0.42f, fill)
        }
        if (editing) {
            txt.color = Color.YELLOW; txt.textSize = 13f * d
            c.drawText("Режим раскладки: тяните кнопки, нажмите на кнопку для настройки", width / 2f, height * 0.17f, txt)
        }
    }

    // ---------- события ----------
    private fun cursorDisabled() = try { Native.cursorMode() == 0x34003 } catch (_: Throwable) { false }

    private fun setJoyKey(i: Int, on: Boolean) {
        if (joyKeys[i] == on) return
        joyKeys[i] = on
        val code = intArrayOf('W'.code, 'A'.code, 'S'.code, 'D'.code, 341)[i]
        try { Native.pushEvent(1, code.toDouble(), 0.0, if (on) 1 else 0) } catch (_: Throwable) {}
    }

    private fun joyUpdate(x: Float, y: Float) {
        val r = joyR()
        var dx = x - joyCx(); var dy = y - joyCy()
        val len = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
        val maxLen = r * 1.6f
        if (len > maxLen) { dx *= maxLen / len; dy *= maxLen / len }
        jdx = dx.coerceIn(-r, r); jdy = dy.coerceIn(-r, r)   // ручка рисуется внутри круга
        val dead = r * 0.3f
        setJoyKey(0, dy < -dead); setJoyKey(2, dy > dead)
        setJoyKey(1, dx < -dead); setJoyKey(3, dx > dead)
        setJoyKey(4, len > r * 1.15f && dy < -dead)           // бег: потянуть за край вперёд
    }

    private fun joyRelease() {
        joyPtr = -1; jdx = 0f; jdy = 0f
        for (i in 0..4) setJoyKey(i, false)
    }

    private fun hit(x: Float, y: Float): Btn? {
        if (vmActive()) vbtns.lastOrNull { rect(it).contains(x, y) }?.let { return it }
        return hitMain(x, y)
    }

    private fun hitMain(x: Float, y: Float): Btn? = buttons.lastOrNull { (!hidden || editing || it.kind == K_HIDE) && !isDpad(it) && rect(it).contains(x, y) }

    private var kbd = false
    private fun pk(type: Int, a: Int) { try { Native.pushEvent(type, a.toDouble(), 0.0, 0) } catch (_: Throwable) {} }
    private fun key(code: Int) {
        try { Native.pushEvent(1, code.toDouble(), 0.0, 1); Native.pushEvent(1, code.toDouble(), 0.0, 0) } catch (_: Throwable) {}
    }

    private fun toggleKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        kbd = !kbd
        if (kbd) {
            isFocusableInTouchMode = true
            requestFocus()
            imm.restartInput(this)
            imm.showSoftInput(this, android.view.inputmethod.InputMethodManager.SHOW_FORCED)
        } else {
            imm.hideSoftInputFromWindow(windowToken, 0)
        }
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(outAttrs: android.view.inputmethod.EditorInfo): android.view.inputmethod.InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        return object : android.view.inputmethod.BaseInputConnection(this, false) {
            // Некоторые клавиатуры (MIUI/Poco и др.) присылают текст как «составляемый» (setComposingText) или цифры и знаки
            // как обычные нажатия клавиш: раньше такой ввод (например, IP сервера) терялся. Теперь текст пишется по мере набора.
            private var comp = ""
            private fun applyComp(n: String) {
                var i = 0
                while (i < comp.length && i < n.length && comp[i] == n[i]) i++
                repeat(comp.length - i) { key(259) }
                n.substring(i).codePoints().forEach { pk(2, it) }
                comp = n
            }
            override fun commitText(t: CharSequence, p: Int): Boolean { applyComp(t.toString()); comp = ""; return true }
            override fun setComposingText(t: CharSequence, p: Int): Boolean { applyComp(t.toString()); return true }
            override fun finishComposingText(): Boolean { comp = ""; return true }
            override fun deleteSurroundingText(b: Int, a: Int): Boolean { repeat(maxOf(b, 1)) { key(259); if (comp.isNotEmpty()) comp = comp.dropLast(1) }; return true }
            override fun sendKeyEvent(e: android.view.KeyEvent): Boolean {
                if (e.action == android.view.KeyEvent.ACTION_DOWN) {
                    when (e.keyCode) {
                        android.view.KeyEvent.KEYCODE_DEL -> { key(259); if (comp.isNotEmpty()) comp = comp.dropLast(1) }
                        android.view.KeyEvent.KEYCODE_FORWARD_DEL -> key(261)
                        android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> key(257)
                        android.view.KeyEvent.KEYCODE_TAB -> key(258)
                        android.view.KeyEvent.KEYCODE_DPAD_LEFT -> key(263)
                        android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> key(262)
                        else -> { val u = e.unicodeChar; if (u > 0 && !e.isCtrlPressed) pk(2, u) }   // цифры, точка, двоеточие и т. п.
                    }
                }
                return true
            }
            override fun performEditorAction(a: Int): Boolean { key(257); return true }
        }
    }

    private fun fireOne(kind: Int, code: Int, down: Boolean) {
        try {
            when (kind) {
                K_KEY -> Native.pushEvent(1, code.toDouble(), 0.0, if (down) 1 else 0)
                K_MOUSE -> Native.pushEvent(4, code.toDouble(), 0.0, if (down) 1 else 0)
                K_SCROLL -> if (down) Native.pushEvent(5, 0.0, code.toDouble(), 0)
            }
        } catch (_: Throwable) {
        }
    }

    /** Проигрывает макрос: шаги выстраиваются по времени и выполняются на потоке интерфейса. */
    private fun runMacro(id: Int) {
        val steps = Macros.parse(Macros.find(context, id)?.text ?: return)
        var t = 0L
        for (s in steps) {
            val kind = s[0]; val code = s[1]
            when (s[2]) {
                3 -> t += code
                0 -> { postDelayed({ fireOne(kind, code, true) }, t); t += 30; postDelayed({ fireOne(kind, code, false) }, t); t += 30 }
                1 -> { postDelayed({ fireOne(kind, code, true) }, t); t += 20 }
                2 -> { postDelayed({ fireOne(kind, code, false) }, t); t += 20 }
            }
        }
    }

    private fun fire(b: Btn, down: Boolean) {
        if (b.kind == K_HIDE) { if (down && !editing) { hidden = !hidden; invalidate() }; return }
        if (b.kind == K_KEYBOARD) { if (down && !editing) toggleKeyboard(); return }
        if (b.kind == K_VMOUSE) { if (down && !editing) setVm(!vm); return }
        if (b.kind == K_SHAREIP) { if (down && !editing) onShareIp?.invoke(); return }
        if (b.kind == K_MACRO) { if (down && !editing) runMacro(b.code); return }
        if (b.extra.isEmpty()) { fireOne(b.kind, b.code, down); return }
        // комбинация: нажимаем по порядку, отпускаем в обратном
        val all = listOf(intArrayOf(b.kind, b.code)) + b.extra
        if (down) all.forEach { fireOne(it[0], it[1], true) } else all.asReversed().forEach { fireOne(it[0], it[1], false) }
    }

    /** Вызывается, если Esc (в Bedrock — «II») удерживать 5 секунд: вход/выход из режима раскладки. */
    var onHoldEsc: (() -> Unit)? = null
    var onShareIp: (() -> Unit)? = null
    private var escHold: Runnable? = null

    private fun press(b: Btn, down: Boolean) {
        if (!editing && b.kind == K_KEY && b.code == 256) {
            escHold?.let { removeCallbacks(it) }
            if (down) { val r = Runnable { onHoldEsc?.invoke() }; escHold = r; postDelayed(r, 5000) }
        }
        if (b.toggle) {
            if (down) { b.on = !b.on; fire(b, b.on) }
        } else {
            b.pressed = down
            fire(b, down)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val idx = e.actionIndex
        val id = e.getPointerId(idx)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val x = e.getX(idx); val y = e.getY(idx)
                val b = hit(x, y)
                if (joy && !editing && b == null && Math.hypot((x - joyCx()).toDouble(), (y - joyCy()).toDouble()) < joyR() * 1.5) {
                    joyPtr = id; joyUpdate(x, y)
                    owners[id] = Owner.Gui   // чтобы подъём пальца не считался кликом
                } else if (b != null) {
                    owners[id] = Owner.B(b, x, y)
                    if (!editing) press(b, true)
                } else if (editing) {
                    owners[id] = Owner.Gui
                } else if (vmActive()) {
                    // второй палец — прокрутка, одиночные касания больше не считаются кликом
                    if (owners.values.any { it is Owner.Pad }) owners.values.forEach { if (it is Owner.Pad) it.moved = true }
                    owners[id] = Owner.Pad(x, y, x, y, android.os.SystemClock.uptimeMillis())
                    scrollAcc = 0f
                } else if (cursorDisabled()) {
                    val cam = Owner.Cam(x, y, x, y, android.os.SystemClock.uptimeMillis())
                    owners[id] = cam
                    if (bedrock) {
                        // удержание без движения = добыча (ЛКМ зажата)
                        val r = Runnable { if (owners[id] === cam && !cam.moved && !cam.held) { cam.held = true; try { Native.pushEvent(4, 0.0, 0.0, 1) } catch (_: Throwable) {} } }
                        cam.hold = r; postDelayed(r, 300)
                    }
                } else {
                    owners[id] = Owner.Gui
                    vx = x.toDouble() * gameScale; vy = y.toDouble() * gameScale
                    try { Native.pushEvent(3, gxv(vx), vy, 0); Native.pushEvent(4, 0.0, 0.0, 1) } catch (_: Throwable) {}
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val o = owners[e.getPointerId(i)] ?: continue
                    val x = e.getX(i); val y = e.getY(i)
                    if (e.getPointerId(i) == joyPtr) { joyUpdate(x, y); continue }
                    when (o) {
                        is Owner.B -> if (editing) {
                            if (Math.abs(x - o.sx) > 8 * d || Math.abs(y - o.sy) > 8 * d) o.moved = true
                            if (o.moved) {
                                o.b.cx = (x / width).coerceIn(0.02f, 0.98f)
                                o.b.cy = (y / height).coerceIn(0.03f, 0.97f)
                            }
                        }
                        is Owner.Cam -> {
                            if (bedrock && !o.held && !o.moved && (Math.abs(x - o.sx) > 10 * d || Math.abs(y - o.sy) > 10 * d)) { o.moved = true; o.hold?.let { removeCallbacks(it) } }
                            vx += (x - o.lx) * sens; vy += (y - o.ly) * sens
                            o.lx = x; o.ly = y
                            try { Native.pushEvent(3, gxv(vx), vy, 0) } catch (_: Throwable) {}
                        }
                        is Owner.Pad -> {
                            val dx = x - o.lx; val dy = y - o.ly
                            o.lx = x; o.ly = y
                            if (Math.abs(x - o.sx) > 10 * d || Math.abs(y - o.sy) > 10 * d) o.moved = true
                            if (owners.values.count { it is Owner.Pad } >= 2) {
                                // два пальца: прокрутка списков и настроек
                                scrollAcc += dy
                                val step = 28f * d
                                while (scrollAcc >= step) { scrollAcc -= step; try { Native.pushEvent(5, 0.0, 1.0, 0) } catch (_: Throwable) {} }
                                while (scrollAcc <= -step) { scrollAcc += step; try { Native.pushEvent(5, 0.0, -1.0, 0) } catch (_: Throwable) {} }
                            } else {
                                vx = (vx + dx * gameScale * 1.4).coerceIn(0.0, (width * gameScale).toDouble())
                                vy = (vy + dy * gameScale * 1.4).coerceIn(0.0, (height * gameScale).toDouble())
                                try { Native.pushEvent(3, gxv(vx), vy, 0) } catch (_: Throwable) {}
                            }
                        }
                        is Owner.Gui -> if (!editing) {
                            try { Native.pushEvent(3, gxv(x.toDouble() * gameScale), y.toDouble() * gameScale, 0) } catch (_: Throwable) {}
                        }
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val o = owners.remove(id)
                if (id == joyPtr) { joyRelease(); invalidate(); return true }
                val x = e.getX(idx); val y = e.getY(idx)
                when (o) {
                    is Owner.B -> if (editing) { if (!o.moved) editButton(o.b) else save() } else if (!o.b.toggle) press(o.b, false)
                    is Owner.Gui -> if (!editing) {
                        try { Native.pushEvent(3, gxv(x.toDouble() * gameScale), y.toDouble() * gameScale, 0); Native.pushEvent(4, 0.0, 0.0, 0) } catch (_: Throwable) {}
                    }
                    is Owner.Pad -> if (!o.moved && e.actionMasked != MotionEvent.ACTION_CANCEL &&
                        android.os.SystemClock.uptimeMillis() - o.t0 < 350) {
                        // короткое касание = левый клик в позиции курсора
                        try { Native.pushEvent(4, 0.0, 0.0, 1); Native.pushEvent(4, 0.0, 0.0, 0) } catch (_: Throwable) {}
                    }
                    is Owner.Cam -> if (bedrock) {
                        o.hold?.let { removeCallbacks(it) }
                        if (o.held) { try { Native.pushEvent(4, 0.0, 0.0, 0) } catch (_: Throwable) {} }
                        else if (!o.moved && e.actionMasked != MotionEvent.ACTION_CANCEL && android.os.SystemClock.uptimeMillis() - o.t0 < 300) {
                            // короткое касание = удар
                            try { Native.pushEvent(4, 0.0, 0.0, 1) } catch (_: Throwable) {}
                            postDelayed({ try { Native.pushEvent(4, 0.0, 0.0, 0) } catch (_: Throwable) {} }, 70)
                        }
                    }
                    else -> {}
                }
                if (e.actionMasked == MotionEvent.ACTION_CANCEL) {
                    joyRelease()
                    buttons.forEach { if (it.pressed) { it.pressed = false; fire(it, false) } }
                }
            }
        }
        invalidate()
        return true
    }

    // ---------- редактор ----------
    private fun seek(ctx: Context, title: String, min: Int, max: Int, value: Int, onChange: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val t = TextView(ctx).apply { text = "$title: $value" }
        val s = SeekBar(ctx).apply {
            this.max = max - min; progress = value - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) {
                    t.text = "$title: ${p + min}"; onChange(p + min); invalidate()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        box.addView(t); box.addView(s)
        return box
    }

    fun newButton() {
        val b = Btn("?", K_KEY, 32, 0.5f, 0.5f, 56, 56)
        buttons.add(b)
        invalidate()
        editButton(b)
    }

    private fun pickMacro(onPick: (id: Int, name: String) -> Unit) {
        val list = Macros.load(context)
        if (list.isEmpty()) {
            android.widget.Toast.makeText(context, "Сначала создайте макрос: Настройки → в самом конце, раздел «Макросы»", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        MobDialog(context).setTitle("Макрос").setItems(list.map { it.name }.toTypedArray()) { _, i -> onPick(list[i].id, list[i].name) }.show()
    }

    private fun pickKey(onPick: (kind: Int, code: Int, name: String) -> Unit) {
        val names = KEY_CHOICES.map { it.first }.toTypedArray()
        MobDialog(context).setTitle("Назначить клавишу").setItems(names) { _, i ->
            val (n, k, c) = KEY_CHOICES[i]
            onPick(k, c, n)
        }.show()
    }

    private fun editButton(b: Btn) {
        val ctx = context
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 10) }
        val name = EditText(ctx).apply {
            setText(b.label); hint = "Название"; inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
        }
        var picked = false   // в этом окне уже выбрана клавиша: следующий выбор добавляет её в комбинацию
        val keyBtn = android.widget.Button(ctx)
        val hint = TextView(ctx).apply { text = "Нажмите ещё раз, чтобы создать комбинацию клавиш"; textSize = 12f; visibility = View.GONE }
        val resetBtn = android.widget.Button(ctx).apply { text = "Сбросить комбинацию" }
        fun refresh() {
            keyBtn.text = "Клавиша: " + (listOf(keyName(b.kind, b.code)) + b.extra.map { keyName(it[0], it[1]) }).joinToString(" + ")
            resetBtn.visibility = if (b.extra.isEmpty()) View.GONE else View.VISIBLE
            hint.visibility = if (picked && b.extra.isEmpty()) View.VISIBLE else View.GONE
        }
        keyBtn.setOnClickListener {
            pickKey { k, c, n ->
                if (k == K_MACRO) {
                    pickMacro { id, nm ->
                        if (!picked) {
                            b.kind = K_MACRO; b.code = id; b.extra.clear()
                            if (b.label == "?" || b.label.isEmpty()) b.label = nm.take(5)
                            picked = true
                            refresh(); invalidate(); save()
                        }
                    }
                    return@pickKey
                }
                if (!picked) {
                    b.kind = k; b.code = c; b.extra.clear()
                    if (b.label == "?" || b.label.isEmpty()) b.label = if (n.length <= 3) n else n.take(5)
                    picked = true
                } else if (b.extra.size < 4 && k != K_KEYBOARD && k != K_HIDE && k != K_VMOUSE && k != K_SHAREIP && k != K_MACRO) {
                    b.extra.add(intArrayOf(k, c))
                }
                refresh(); invalidate(); save()
            }
        }
        resetBtn.setOnClickListener { b.extra.clear(); picked = false; refresh(); save() }
        refresh()
        val tg = CheckBox(ctx).apply { text = "Фиксировать (нажал — включено, ещё раз — выключено)"; isChecked = b.toggle }
        box.addView(name); box.addView(keyBtn); box.addView(hint); box.addView(resetBtn)
        box.addView(seek(ctx, "Ширина", 24, 200, b.w) { b.w = it })
        box.addView(seek(ctx, "Высота", 24, 200, b.h) { b.h = it })
        box.addView(tg)
        MobDialog(ctx).setTitle("Кнопка").setView(box)
            .setPositiveButton("Готово") { _, _ ->
                b.label = name.text.toString().ifEmpty { if (b.extra.isEmpty()) "?" else (listOf(keyName(b.kind, b.code)) + b.extra.map { keyName(it[0], it[1]) }).joinToString("+") { n -> n.take(3) } }
                b.toggle = tg.isChecked
                if (!b.toggle) b.on = false
                save(); invalidate()
            }
            .setNeutralButton("Удалить") { _, _ -> buttons.remove(b); save(); invalidate() }
            .setNegativeButton("Отмена") { _, _ -> invalidate() }
            .show()
    }

    // ---------- шаблоны раскладки ----------
    private val presetDir get() = File(context.filesDir, if (bedrock) "ctl_presets_bedrock" else "ctl_presets")
    private fun userPresets(): List<String> = (presetDir.listFiles() ?: emptyArray()).filter { it.name.endsWith(".json") }.map { it.name.removeSuffix(".json") }.sorted()
    private fun presetFile(name: String) = File(presetDir, name.replace(Regex("[^\\p{L}\\p{N} _.-]"), "_").take(32) + ".json")

    /** Встроенные шаблоны строятся из раскладки по умолчанию. */
    private fun applyBuiltin(which: Int) {
        defaults()
        when (which) {
            1 -> { // Минимал: только движение, прыжок, присед, бить/ставить, инвентарь, меню, скрытие и клавиатура
                val keep = setOf('W'.code, 'A'.code, 'S'.code, 'D'.code, 32, 340, 'E'.code, 256)
                buttons.retainAll { (it.kind == K_KEY && it.code in keep) || (it.kind == K_MOUSE && it.code <= 1) || it.kind == K_HIDE || it.kind == K_KEYBOARD }
            }
            2 -> { // PvP: крупные бить/прыжок/движение, хотбар и бег под рукой
                for (b in buttons) if ((b.kind == K_MOUSE && b.code == 0) || (b.kind == K_KEY && (b.code == 32 || b.code == 'W'.code))) { b.w = (b.w * 1.3f).toInt(); b.h = (b.h * 1.3f).toInt() }
            }
        }
        save(); invalidate()
    }

    private fun applyUser(name: String) {
        try { file.writeText(presetFile(name).readText()); buttons.clear(); load(); invalidate() } catch (_: Throwable) {}
    }

    fun templatesDialog() {
        val user = userPresets()
        val items = ArrayList<String>()
        items.add("По умолчанию"); items.add("Минимал"); items.add("PvP")
        user.forEach { items.add("★ $it") }
        items.add("+ Сохранить текущую раскладку…")
        if (user.isNotEmpty()) items.add("Удалить шаблон…")
        MobDialog(context).setTitle("Шаблоны раскладки").setItems(items.toTypedArray()) { _, i ->
            when {
                i <= 2 -> applyBuiltin(i)
                i < 3 + user.size -> applyUser(user[i - 3])
                i == 3 + user.size -> {
                    val et = android.widget.EditText(context).apply { hint = "Название"; setSingleLine(true); filters = arrayOf(android.text.InputFilter.LengthFilter(24)) }
                    val box = LinearLayout(context).apply { setPadding(40, 20, 40, 10); addView(et) }
                    MobDialog(context).setTitle("Сохранить шаблон").setView(box)
                        .setPositiveButton("Сохранить") { _, _ ->
                            val n = et.text.toString().trim()
                            if (n.isNotEmpty()) { try { presetDir.mkdirs(); save(); presetFile(n).writeText(file.readText()) } catch (_: Throwable) {} }
                        }.setNegativeButton("Отмена", null).show()
                }
                else -> MobDialog(context).setTitle("Удалить шаблон").setItems(user.toTypedArray()) { _, j -> presetFile(user[j]).delete() }.show()
            }
        }.show()
    }

    fun cameraDialog() {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 10) }
        box.addView(seek(context, "Чувствительность камеры, %", 20, 400, (sens * 100).toInt()) { sens = it / 100f })
        MobDialog(context).setTitle("Камера").setView(box)
            .setPositiveButton("Готово") { _, _ -> save() }.show()
    }
}
