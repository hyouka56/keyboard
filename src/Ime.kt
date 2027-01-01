package com.keyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.*
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.view.inputmethod.EditorInfo


class Key(val label: String, val w: Float = 1f, val hint: String = "") { val box = RectF() }

private fun chars(s: String) = s.split(" ").map { Key(it) }

class Ime : InputMethodService() {
    private var view: KeysView? = null
    override fun onCreateInputView(): View = KeysView(this).also { view = it }
    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) { view?.reset(info) }
    override fun onFinishInputView(finishing: Boolean) { view?.cancel(); super.onFinishInputView(finishing) }
    override fun onEvaluateFullscreenMode() = false
    override fun onUpdateSelection(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int) {
        super.onUpdateSelection(a, b, c, d, e, f)
        view?.autoCaps()
    }

    // TV boxes are driven by a remote: detect them by UI mode or a missing touchscreen.
    val tv by lazy {
        resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION ||
            !packageManager.hasSystemFeature("android.hardware.touchscreen")
    }
    override fun onEvaluateInputViewShown(): Boolean { val shown = super.onEvaluateInputViewShown(); return tv || shown }
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        tv && isInputViewShown && view?.remoteDown(keyCode, event) == true || super.onKeyDown(keyCode, event)
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        tv && isInputViewShown && view?.remoteUp(keyCode) == true || super.onKeyUp(keyCode, event)

    fun type(s: String) { currentInputConnection?.commitText(s, 1) }
    fun paste() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)
        if (text.isNullOrEmpty()) android.widget.Toast.makeText(this, "مفيش نص منسوخ", android.widget.Toast.LENGTH_SHORT).show()
        else currentInputConnection?.commitText(text.toString(), 1)
    }
    fun delete() = sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
    fun enter() {
        val o = currentInputEditorInfo?.imeOptions ?: 0
        val action = o and EditorInfo.IME_MASK_ACTION
        if (o and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0 && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED)
            currentInputConnection?.performEditorAction(action)
        else sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
    }
}

class KeysView(private val ime: Ime) : View(ime) {
    private val dp = resources.displayMetrics.density
    private val rowDp = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) 42f else 56.67f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val main = Handler(Looper.getMainLooper())
    private var arabic = false
    private var page = 0            // 0 letters, 1 symbols, 2 more symbols
    private var shift = 0           // 0 off, 1 once, 2 caps
    private var lastShift = 0L
    private val cache = HashMap<Int, List<List<Key>>>()
    private var rows = layout()
    private var keys = rows.flatten()
    private var inset = 0
    private fun layout() = cache.getOrPut(page * 2 + if (arabic) 1 else 0) { build() }
    private val pressed = HashMap<Int, Key>()
    private var held: Runnable? = null
    private var longDone = false
    private var focusRow = 0
    private var focusCol = 0
    private var okKey: Key? = null

    private fun build(): List<List<Key>> {
        val back = Key("⌫", 1.5f)
        fun hinted(s: String) = s.split(" ").mapIndexed { i, c -> Key(c, 1f, if (i < 10) "${(i + 1) % 10}" else "") }
        fun bottom(mode: String, a: String, b: String) = listOf(Key(mode, 1.5f), Key(if (arabic) "،" else ","), Key(a),
            Key("space", if (page == 0) 4f else 3f), Key(b), Key(".", 1f, if (arabic && page == 0) "ّ" else ""), Key("⏎", 1.5f))
        if (page == 0) {
            val last = bottom(if (arabic) "٣٢١؟" else "?123", "🌐", "").filter { it.label != "" }
            return if (arabic) listOf(hinted("ض ص ث ق ف غ ع ه خ ح ج"), chars("ش س ي ب ل ا ت ن م ك ط"),
                chars("ذ ء ؤ ر ى ة و ز ظ د") + Key("⌫"), last)
            else listOf(hinted("q w e r t y u i o p"), chars("a s d f g h j k l"),
                listOf(Key("⇧", 1.5f)) + chars("z x c v b n m") + back, last)
        }
        val abc = if (arabic) "أبج" else "ABC"
        if (page == 1) return listOf(
            chars(if (arabic) "١ ٢ ٣ ٤ ٥ ٦ ٧ ٨ ٩ ٠" else "1 2 3 4 5 6 7 8 9 0"),
            chars("@ # $ ${if (arabic) "٪" else "%"} & - + ( )"),
            listOf(Key("=\\<", 1.5f)) + chars(if (arabic) "* \" ' : ؛ ! ؟" else "* \" ' : ; ! ?") + back,
            bottom(abc, "_", "/"))
        return listOf(chars("~ ` | • √ π ÷ × ¶ ∆"), chars("£ ¢ € ¥ ^ ° = { }"),
            listOf(Key(if (arabic) "٣٢١؟" else "?123", 1.5f)) + chars("\\ © ® ™ ℅ [ ]") + back,
            bottom(abc, "<", ">"))
    }

    private fun refresh() { rows = layout(); keys = rows.flatten(); layoutKeys(); invalidate() }
    fun cancel() { held?.let { main.removeCallbacks(it) }; held = null; pressed.clear(); okKey = null; invalidate() }
    fun reset(info: EditorInfo?) {
        cancel()
        val cls = (info?.inputType ?: 0) and android.text.InputType.TYPE_MASK_CLASS
        page = if (cls == android.text.InputType.TYPE_CLASS_NUMBER || cls == android.text.InputType.TYPE_CLASS_PHONE) 1 else 0
        shift = 0; refresh(); autoCaps()
    }

    fun autoCaps() {
        if (arabic || page != 0 || shift == 2) return
        val type = ime.currentInputEditorInfo?.inputType ?: 0
        val next = if ((ime.currentInputConnection?.getCursorCapsMode(type) ?: 0) != 0) 1 else 0
        if (next != shift) { shift = next; invalidate() }
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), ((rowDp * 4 - 3.68f) * dp).toInt() + inset)
    override fun onApplyWindowInsets(i: WindowInsets): WindowInsets {
        if (inset != i.systemWindowInsetBottom) { inset = i.systemWindowInsetBottom; requestLayout() }
        return i
    }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = layoutKeys()

    private fun layoutKeys() {
        val rowH = rowDp * dp
        rows.forEachIndexed { r, row ->
            val total = row.sumOf { it.w.toDouble() }.toFloat()
            val unit = width / maxOf(total, 10f)
            var x = (width - total * unit) / 2
            row.forEach { it.box.set(x, r * rowH - 2 * dp, x + it.w * unit, (r + 1) * rowH - 2 * dp); x += it.w * unit }
        }
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.BLACK)
        if (ime.tv) {
            paint.color = Color.rgb(30, 90, 200)
            c.drawRoundRect(focused().box, 6 * dp, 6 * dp, paint)
        }
        for (k in keys) {
            if (drawIcon(c, k)) continue
            val text = when {
                k.label == "space" -> if (arabic) "العربية" else "English"
                shift > 0 && page == 0 && !arabic && k.label.length == 1 -> k.label.uppercase()
                else -> k.label
            }
            paint.color = if (k.label == "space") Color.GRAY else Color.WHITE
            paint.textSize = dp * if (text.length > 1) 15 else 24
            c.drawText(text, k.box.centerX(), k.box.centerY() - (paint.ascent() + paint.descent()) / 2, paint)
            paint.color = Color.LTGRAY; paint.textSize = 11 * dp; paint.typeface = Typeface.DEFAULT_BOLD
            c.drawText(k.hint, k.box.right - 8 * dp, k.box.centerY() - 11 * dp, paint)
            paint.typeface = Typeface.DEFAULT
        }
    }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 2 * dp
        strokeJoin = Paint.Join.MITER; strokeCap = Paint.Cap.BUTT
    }

    // Icons are described in dp around the key centre and built once
    private fun poly(vararg v: Float) = Path().apply {
        moveTo(v[0], v[1])
        for (i in 2 until v.size step 2) lineTo(v[i], v[i + 1])
    }
    private val shiftIcon = poly(0f, -10f, 11f, 1f, 5f, 1f, 5f, 9f, -5f, 9f, -5f, 1f, -11f, 1f).apply { close() }
    private val capsIcon = Path(shiftIcon).apply { addPath(poly(-5f, 12f, 5f, 12f)) }
    private val deleteIcon = poly(-12f, 0f, -5f, -8f, 11f, -8f, 11f, 8f, -5f, 8f).apply {
        close(); addPath(poly(-2f, -4f, 6f, 4f)); addPath(poly(6f, -4f, -2f, 4f))
    }
    private val enterIcon = poly(9f, -7f, 9f, 2f, -8f, 2f).apply { addPath(poly(-3f, -3f, -8f, 2f, -3f, 7f)) }
    private val globeIcon = Path().apply {
        addCircle(0f, 0f, 9f, Path.Direction.CW)
        addOval(RectF(-4f, -9f, 4f, 9f), Path.Direction.CW)
        addPath(poly(-9f, 0f, 9f, 0f))
    }

    private fun drawIcon(c: Canvas, k: Key): Boolean {
        val path = when (k.label) {
            "⇧" -> if (shift == 2) capsIcon else shiftIcon
            "⌫" -> deleteIcon
            "⏎" -> enterIcon
            "🌐" -> globeIcon
            else -> return false
        }
        line.style = if (k.label == "⇧" && shift > 0) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
        c.save(); c.translate(k.box.centerX(), k.box.centerY()); c.scale(dp, dp)
        line.strokeWidth = 2f
        c.drawPath(path, line); c.restore()
        return true
    }

    private fun name(k: Key) = when (k.label) {
        "⇧" -> "Shift"; "⌫" -> "Delete"; "⏎" -> "Enter"; "🌐" -> "Change language"; "space" -> "Space"
        else -> k.label
    }

    private val nodes = object : AccessibilityNodeProvider() {
        override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
            val v = this@KeysView
            if (id == HOST_VIEW_ID) return AccessibilityNodeInfo.obtain(v).also {
                v.onInitializeAccessibilityNodeInfo(it)
                keys.indices.forEach { i -> it.addChild(v, i) }
            }
            val k = keys.getOrNull(id) ?: return null
            val at = IntArray(2).also { v.getLocationOnScreen(it) }
            val r = Rect(); k.box.round(r)
            return AccessibilityNodeInfo.obtain(v, id).apply {
                packageName = context.packageName
                className = "android.widget.Button"
                setParent(v)
                contentDescription = name(k)
                setBoundsInParent(r)
                r.offset(at[0], at[1]); setBoundsInScreen(r)
                isEnabled = true; isVisibleToUser = true; isClickable = true
                addAction(AccessibilityNodeInfo.ACTION_CLICK)
                addAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
                addAction(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS)
            }
        }
        override fun performAction(id: Int, action: Int, args: Bundle?): Boolean {
            val k = keys.getOrNull(id) ?: return false
            when (action) {
                AccessibilityNodeInfo.ACTION_CLICK -> { tap(k); send(id, AccessibilityEvent.TYPE_VIEW_CLICKED) }
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                else -> return false
            }
            return true
        }
    }
    override fun getAccessibilityNodeProvider() = nodes

    private fun send(id: Int, type: Int) {
        val k = keys.getOrNull(id) ?: return
        val e = AccessibilityEvent.obtain(type)
        e.packageName = context.packageName
        e.contentDescription = name(k)
        e.setSource(this, id)
        parent?.requestSendAccessibilityEvent(this, e)
    }

    // TalkBack explore-by-touch
    override fun dispatchHoverEvent(e: MotionEvent): Boolean {
        val i = keys.indexOfFirst { it.box.contains(e.x, e.y) }
        if (i >= 0 && e.actionMasked != MotionEvent.ACTION_HOVER_EXIT) send(i, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
        return true
    }

    private fun tap(k: Key) {
        when (k.label) {
            "⇧" -> {
                val now = System.currentTimeMillis()
                shift = if (shift == 1 && now - lastShift < 350) 2 else if (shift == 0) 1 else 0
                lastShift = now; invalidate()
            }
            "⌫" -> ime.delete()
            "⏎" -> ime.enter()
            "🌐" -> { arabic = !arabic; shift = 0; refresh(); autoCaps() }
            "?123", "٣٢١؟" -> { page = 1; refresh() }
            "=\\<" -> { page = 2; refresh() }
            "ABC", "أبج" -> { page = 0; refresh(); autoCaps() }
            "space" -> ime.type(" ")
            else -> {
                ime.type(if (shift > 0 && page == 0 && !arabic) k.label.uppercase() else k.label)
                if (shift == 1) { shift = 0; invalidate() }
            }
        }
    }

    private fun focused(): Key {
        focusRow = focusRow.coerceIn(0, rows.size - 1)
        focusCol = focusCol.coerceIn(0, rows[focusRow].size - 1)
        return rows[focusRow][focusCol]
    }

    private fun moveRow(step: Int) {
        val x = focused().box.centerX()
        focusRow = (focusRow + step + rows.size) % rows.size
        focusCol = rows[focusRow].indices.minByOrNull { Math.abs(rows[focusRow][it].box.centerX() - x) } ?: 0
    }

    private fun isOk(code: Int) = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER ||
        code == KeyEvent.KEYCODE_NUMPAD_ENTER

    // Arrows move the highlight, OK types, holding OK does the long-press action.
    fun remoteDown(code: Int, e: KeyEvent): Boolean {
        val key = focused()
        when {
            code == KeyEvent.KEYCODE_DPAD_LEFT -> focusCol = (focusCol - 1 + rows[focusRow].size) % rows[focusRow].size
            code == KeyEvent.KEYCODE_DPAD_RIGHT -> focusCol = (focusCol + 1) % rows[focusRow].size
            code == KeyEvent.KEYCODE_DPAD_UP -> moveRow(-1)
            code == KeyEvent.KEYCODE_DPAD_DOWN -> moveRow(1)
            !isOk(code) -> return false
            e.repeatCount == 0 -> { okKey = key; longDone = false; if (key.label == "⌫") ime.delete() }
            okKey?.label == "⌫" -> ime.delete()
            e.repeatCount == 1 -> okKey?.let {
                if (it.label == "," || it.label == "،") { longDone = true; ime.paste() }
                else if (it.hint.isNotEmpty()) { longDone = true; ime.type(it.hint) }
            }
        }
        invalidate()
        return true
    }

    fun remoteUp(code: Int): Boolean {
        if (code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) return true
        if (!isOk(code)) return false
        val key = okKey ?: return false
        okKey = null
        if (!longDone && key.label != "⌫") tap(key)
        invalidate()
        return true
    }

    private fun release(id: Int) {
        val k = pressed.remove(id) ?: return
        held?.let { main.removeCallbacks(it) }; held = null
        if (!longDone && k.label != "⌫") tap(k)
        invalidate()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                pressed.keys.toList().forEach { release(it) }   // fast typing rollover
                val x = e.getX(i); val y = e.getY(i)
                val row = rows[((y + 2 * dp) / (rowDp * dp)).toInt().coerceIn(0, 3)]
                val k = row.minByOrNull { Math.abs(it.box.centerX() - x) - it.box.width() / 2 } ?: return true
                pressed[e.getPointerId(i)] = k
                longDone = false
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                if (k.label == "⌫") ime.delete()
                held = object : Runnable {
                    override fun run() {
                        when {
                            k.label == "⌫" -> { ime.delete(); main.postDelayed(this, 50) }
                            k.label == "🌐" -> longDone = true   // long press does nothing
                            k.label == "," || k.label == "،" -> { longDone = true; ime.paste() }
                            k.hint.isNotEmpty() -> { longDone = true; ime.type(k.hint) }
                        }
                    }
                }.also { main.postDelayed(it, 400) }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> release(e.getPointerId(i))
            MotionEvent.ACTION_CANCEL -> cancel()
        }
        return true
    }
}
