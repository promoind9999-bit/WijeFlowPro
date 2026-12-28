package com.wijeflow.pro.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.SparseArray
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.wijeflow.pro.R
import kotlin.math.abs
import kotlin.math.min

/**
 * Unified multi-touch Canvas keyboard renderer for DBord v1.7.
 *
 * Replaces the per-key FrameLayout grid with a single hardware-accelerated View:
 * - Zero dead zones via row-band + closest-center hit mapping
 * - Zero dropped fast two-thumb rolling taps (commits previous resting char key on overlapping down)
 * - Renders all 20 standalone Sinhala vowel marks from res/drawable/sym_si_*.xml (no \u25CC)
 * - Uses bundled noto_sans_sinhala_regular.ttf for crisp balanced typography
 * - Integrated Spacebar Trackpad scrub, Backspace repeat + safe swipe-delete, and per-pointer long-press
 * - Zero allocations inside onDraw()
 */
class DbordKeyboardView(context: Context) : View(context) {

    enum class KeyKind { CHAR, SHIFT, SYM_TOGGLE, PAGE_TOGGLE, GLOBE, SPACE, BACKSPACE, ENTER, NUMBER }

    data class KeyCell(
        val kind: KeyKind,
        val label: String,
        val commitText: String,
        val hint: String?,
        val longPressAlts: List<String>?,
        val rowIndex: Int,
        val weight: Float,
        val drawRect: RectF,
        val hitRect: RectF,
        val vectorRes: Int? = null,
        val hintVectorRes: Int? = null
    )

    interface Listener {
        fun onKeyPressFeedback(view: View)
        fun onCharCommit(commitText: String)
        fun onShiftTap()
        fun onSymToggle()
        fun onPageToggle()
        fun onGlobeTap()
        fun onSpaceTap()
        fun onEnterTap()
        fun onBackspaceTap()
        fun onBackspaceRepeatTick()
        fun onBackspaceSwipeStart()
        fun onBackspaceSwipeUpdate(targetWords: Int)
        fun onBackspaceSwipeEnd(commit: Boolean, selectedWords: Int)
        fun onTrackpadStep(steps: Int)
        fun onShowPreview(key: KeyCell, anchorView: View)
        fun onHidePreview(delayMs: Long)
        fun onLongPress(key: KeyCell, anchorView: View, alts: List<String>): Boolean
        fun onLongPressMove(rawX: Float, rawY: Float)
        fun onLongPressUp(rawX: Float, rawY: Float): Boolean
    }

    var listener: Listener? = null

    private var palette: KeyboardPalette = KeyboardTheme.resolve(context, "graphite", "teal")
    private var sinhalaTypeface: Typeface? = KeyboardTheme.loadSinhalaTypeface(context)
    private val sansTypeface: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private val sansMediumTypeface: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private var isSinhala = true
    private var isEnglish = false
    private var isSymbols1 = false
    private var isSymbols2 = false
    private var isShifted = false
    private var isCapsLocked = false
    private var showNumberRow = false
    private var keyHeightPx = dp(51).toFloat()
    private var keyPreviewEnabled = true
    private var hasBgImage = false

    private val keys = mutableListOf<KeyCell>()
    private val rows = mutableListOf<MutableList<KeyCell>>()
    private val rowBounds = mutableListOf<Pair<Float, Float>>()

    // Cached vector drawables — loaded once and reused on every frame
    private val sinhalaDrawables = HashMap<Int, Drawable>(24)
    private var shiftIcon: Drawable? = null
    private var shiftLockIcon: Drawable? = null
    private var backspaceIcon: Drawable? = null
    private var globeIcon: Drawable? = null
    private var enterIcon: Drawable? = null

    // Pre-allocated Paints & geometry objects (zero GC in onDraw)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pressedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1).toFloat().coerceAtLeast(1f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
    }
    private val spacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val tmpRect = RectF()
    private val iconBounds = Rect()
    private val screenLoc = IntArray(2)

    private val handler = Handler(Looper.getMainLooper())
    private val activePointers = SparseArray<PointerState>()
    private val pressedKeys = HashSet<Int>() // key indices currently highlighted

    private var isScrubbing = false
    private var isBackspaceSwiping = false
    private var isBackspaceHeld = false
    private var activeLongPressPointer = -1
    private var spaceScrubPointer = -1
    private var backspacePointer = -1

    private val repeatBackspaceRunnable = object : Runnable {
        override fun run() {
            if (isBackspaceHeld && !isBackspaceSwiping) {
                listener?.onBackspaceRepeatTick()
                handler.postDelayed(this, 50L)
            }
        }
    }

    private val commaAlts = listOf("?", "!", "@", ":", ";", "-", "/", "(")
    private val dotAlts = listOf(".com", ".lk", "@gmail.com", ".net", ".org", "෴")
    private val sinhalaDotAlts = listOf("෴", ".com", ".lk", "@gmail.com", ".net", ".org")

    private class PointerState(
        val pointerId: Int,
        var keyIndex: Int,
        var downX: Float,
        var downY: Float,
        var lastX: Float,
        var lastStepX: Float,
        var committed: Boolean = false,
        var longPressed: Boolean = false,
        var selectedWords: Int = 0,
        var longPressRunnable: Runnable? = null
    )

    init {
        isClickable = true
        isFocusable = true
        preloadDrawables()
        applyPalettePaints()
    }

    private fun preloadDrawables() {
        KeyboardTheme.sinhalaVectorMap.values.toSet().forEach { resId ->
            ContextCompat.getDrawable(context, resId)?.mutate()?.let { d ->
                sinhalaDrawables[resId] = d
            }
        }
        shiftIcon = ContextCompat.getDrawable(context, R.drawable.ic_shift)?.mutate()
        shiftLockIcon = ContextCompat.getDrawable(context, R.drawable.ic_shift_lock)?.mutate()
        backspaceIcon = ContextCompat.getDrawable(context, R.drawable.ic_backspace)?.mutate()
        globeIcon = ContextCompat.getDrawable(context, R.drawable.ic_globe)?.mutate()
        enterIcon = ContextCompat.getDrawable(context, R.drawable.ic_enter)?.mutate()
    }

    private fun applyPalettePaints() {
        bgPaint.color = palette.bg
        pressedPaint.color = palette.keyPressed
        rimPaint.color = palette.rim
        textPaint.color = palette.text
        hintPaint.color = withAlpha(palette.hint, 138) // subtle ~54% alpha matching reference
        spacePaint.color = palette.hint
    }

    fun configure(
        newPalette: KeyboardPalette,
        sinhala: Boolean,
        english: Boolean,
        symbols1: Boolean,
        symbols2: Boolean,
        shifted: Boolean,
        capsLocked: Boolean,
        numberRow: Boolean,
        keyHeight: Int,
        previewEnabled: Boolean,
        bgImageActive: Boolean = false
    ) {
        val layoutChanged = showNumberRow != numberRow ||
            keyHeightPx != keyHeight.toFloat() ||
            isSinhala != sinhala ||
            isEnglish != english ||
            isSymbols1 != symbols1 ||
            isSymbols2 != symbols2 ||
            isShifted != shifted ||
            isCapsLocked != capsLocked

        val heightChanged = showNumberRow != numberRow || keyHeightPx != keyHeight.toFloat()

        palette = newPalette
        isSinhala = sinhala
        isEnglish = english
        isSymbols1 = symbols1
        isSymbols2 = symbols2
        isShifted = shifted
        isCapsLocked = capsLocked
        showNumberRow = numberRow
        keyHeightPx = keyHeight.toFloat()
        keyPreviewEnabled = previewEnabled
        hasBgImage = bgImageActive

        applyPalettePaints()

        if (heightChanged) {
            requestLayout()
        }
        if (layoutChanged && width > 0) {
            layoutKeys(width, computeDesiredHeight())
        }
        invalidate()
    }

    fun cancelGestures() {
        for (i in 0 until activePointers.size()) {
            activePointers.valueAt(i).longPressRunnable?.let { handler.removeCallbacks(it) }
        }
        handler.removeCallbacks(repeatBackspaceRunnable)
        activePointers.clear()
        pressedKeys.clear()
        isScrubbing = false
        isBackspaceSwiping = false
        isBackspaceHeld = false
        activeLongPressPointer = -1
        spaceScrubPointer = -1
        backspacePointer = -1
        listener?.onHidePreview(0L)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        cancelGestures()
        super.onDetachedFromWindow()
    }

    private fun computeDesiredHeight(): Int {
        val kh = keyHeightPx
        val numH = if (showNumberRow && (isSinhala || isEnglish)) dp(34).toFloat() else 0f
        val topPad = dp(4).toFloat()
        val rowGap = dp(3).toFloat()
        val bottomRowH = kh - dp(4).toFloat()
        val bottomPad = dp(4).toFloat()
        return (topPad + numH + (kh * 3f) + (rowGap * 3f) + bottomRowH + bottomPad).toInt()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = computeDesiredHeight()
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            layoutKeys(w, h)
        }
    }

    private fun layoutKeys(totalW: Int, totalH: Int) {
        keys.clear()
        rows.clear()
        rowBounds.clear()
        pressedKeys.clear()

        val w = totalW.toFloat()
        val kh = keyHeightPx
        val padH = dp(3).toFloat()
        val usableW = (w - padH * 2f).coerceAtLeast(1f)
        val rowGap = dp(3).toFloat()
        var y = dp(4).toFloat()

        // Optional top number row
        if (showNumberRow && (isSinhala || isEnglish)) {
            val numH = dp(34).toFloat()
            val digits = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
            val rIdx = rows.size
            val rowList = mutableListOf<KeyCell>()
            val cw = usableW / 10f
            digits.forEachIndexed { i, d ->
                val left = padH + i * cw
                val right = left + cw
                val cell = KeyCell(
                    kind = KeyKind.NUMBER,
                    label = d,
                    commitText = d,
                    hint = null,
                    longPressAlts = null,
                    rowIndex = rIdx,
                    weight = 1f,
                    drawRect = RectF(left + dp(1), y, right - dp(1), y + numH - dp(2)),
                    hitRect = RectF(if (i == 0) 0f else left, y - dp(2), if (i == 9) w else right, y + numH + rowGap / 2f)
                )
                rowList.add(cell)
                keys.add(cell)
            }
            rows.add(rowList)
            rowBounds.add((y - dp(2)) to (y + numH))
            y += numH
        }

        val layoutRows: List<List<String>> = when {
            isSinhala -> if (isShifted) WijesekeraLayout.sinhalaShift else WijesekeraLayout.sinhalaNormal
            isEnglish -> if (isShifted) WijesekeraLayout.englishUpper else WijesekeraLayout.englishLower
            isSymbols1 -> WijesekeraLayout.symbolsPage1
            else -> WijesekeraLayout.symbolsPage2
        }

        // Row 1
        addUniformCharRow(layoutRows[0], y, kh, padH, usableW, w, sideInset = 0f, topGap = rowGap)
        y += kh + rowGap

        // Row 2 (staggered inset for English QWERTY)
        val row2Inset = if (isEnglish) dp(16).toFloat() else 0f
        addUniformCharRow(layoutRows[1], y, kh, padH, usableW, w, sideInset = row2Inset, topGap = rowGap)
        y += kh + rowGap

        // Row 3: Shift/PageToggle + characters + Backspace
        run {
            val rIdx = rows.size
            val rowList = mutableListOf<KeyCell>()
            val specs = mutableListOf<RowItem>()
            if (isSymbols1 || isSymbols2) {
                specs.add(RowItem(KeyKind.PAGE_TOGGLE, if (isSymbols1) "=\\<" else "?123", "", 1.35f, null, null))
            } else {
                specs.add(RowItem(KeyKind.SHIFT, "", "", 1.35f, null, null))
            }
            layoutRows[2].forEach { ch ->
                val hint = if (isSinhala) {
                    if (isShifted) WijesekeraLayout.shiftLongPressHints[ch]
                    else WijesekeraLayout.longPressHints[ch]
                } else null
                val alts = if (isSinhala) WijesekeraLayout.longPressAlternatives[ch] else null
                specs.add(RowItem(KeyKind.CHAR, ch, ch, 1f, hint, alts))
            }
            specs.add(RowItem(KeyKind.BACKSPACE, "", "", 1.35f, null, null))

            val totalWeight = specs.sumOf { it.weight.toDouble() }.toFloat()
            var x = padH
            specs.forEachIndexed { idx, item ->
                val cw = usableW * (item.weight / totalWeight)
                val vecRes = if (isSinhala && item.kind == KeyKind.CHAR) {
                    KeyboardTheme.sinhalaVectorMap[item.label]
                } else null
                val hintVecRes = if (item.hint != null) {
                    KeyboardTheme.sinhalaVectorMap[item.hint]
                } else null
                val cell = KeyCell(
                    kind = item.kind,
                    label = item.label,
                    commitText = item.commit,
                    hint = item.hint,
                    longPressAlts = item.alts,
                    rowIndex = rIdx,
                    weight = item.weight,
                    drawRect = RectF(x + dp(1), y, x + cw - dp(1), y + kh),
                    hitRect = RectF(
                        if (idx == 0) 0f else x,
                        y - rowGap / 2f,
                        if (idx == specs.lastIndex) w else x + cw,
                        y + kh + rowGap / 2f
                    ),
                    vectorRes = vecRes,
                    hintVectorRes = hintVecRes
                )
                rowList.add(cell)
                keys.add(cell)
                x += cw
            }
            rows.add(rowList)
            rowBounds.add((y - rowGap / 2f) to (y + kh + rowGap / 2f))
        }
        y += kh + rowGap

        // Bottom Row
        run {
            val bh = (totalH - y - dp(4)).coerceAtLeast(dp(40).toFloat())
            val rIdx = rows.size
            val rowList = mutableListOf<KeyCell>()
            val symLabel = if (isSymbols1 || isSymbols2) "ABC" else "?123"
            val spaceLabel = when {
                isSinhala -> "සිංහල"
                isEnglish -> "English"
                else -> ""
            }
            val dotLabel = if (isSymbols2) "..." else "."
            val dotAltsForMode = if (isSinhala) sinhalaDotAlts else dotAlts
            val specs = listOf(
                RowItem(KeyKind.SYM_TOGGLE, symLabel, "", 1.30f, null, null),
                RowItem(KeyKind.GLOBE, "", "", 1.02f, null, null),
                RowItem(KeyKind.CHAR, ",", ",", 0.72f, null, commaAlts),
                RowItem(KeyKind.SPACE, spaceLabel, " ", 3.95f, null, null),
                RowItem(KeyKind.CHAR, dotLabel, dotLabel, 0.72f, null, dotAltsForMode),
                RowItem(KeyKind.ENTER, "", "\n", 1.36f, null, null)
            )
            val totalWeight = specs.sumOf { it.weight.toDouble() }.toFloat()
            var x = padH
            specs.forEachIndexed { idx, item ->
                val cw = usableW * (item.weight / totalWeight)
                val cell = KeyCell(
                    kind = item.kind,
                    label = item.label,
                    commitText = item.commit,
                    hint = null,
                    longPressAlts = item.alts,
                    rowIndex = rIdx,
                    weight = item.weight,
                    drawRect = RectF(x + dp(1), y, x + cw - dp(1), y + bh),
                    hitRect = RectF(
                        if (idx == 0) 0f else x,
                        y - rowGap / 2f,
                        if (idx == specs.lastIndex) w else x + cw,
                        totalH.toFloat()
                    )
                )
                rowList.add(cell)
                keys.add(cell)
                x += cw
            }
            rows.add(rowList)
            rowBounds.add((y - rowGap / 2f) to totalH.toFloat())
        }
    }

    private data class RowItem(
        val kind: KeyKind,
        val label: String,
        val commit: String,
        val weight: Float,
        val hint: String?,
        val alts: List<String>?
    )

    private fun addUniformCharRow(
        labels: List<String>,
        y: Float,
        kh: Float,
        padH: Float,
        usableW: Float,
        totalW: Float,
        sideInset: Float,
        topGap: Float
    ) {
        val rIdx = rows.size
        val rowList = mutableListOf<KeyCell>()
        val rowW = (usableW - sideInset * 2f).coerceAtLeast(1f)
        val cw = rowW / labels.size.toFloat()
        var x = padH + sideInset

        labels.forEachIndexed { i, ch ->
            val hint = if (isSinhala) {
                if (isShifted) WijesekeraLayout.shiftLongPressHints[ch]
                else WijesekeraLayout.longPressHints[ch]
            } else null
            val alts = if (isSinhala) WijesekeraLayout.longPressAlternatives[ch] else null
            val vecRes = if (isSinhala) KeyboardTheme.sinhalaVectorMap[ch] else null
            val hintVecRes = if (hint != null) KeyboardTheme.sinhalaVectorMap[hint] else null
            val cell = KeyCell(
                kind = KeyKind.CHAR,
                label = ch,
                commitText = ch,
                hint = hint,
                longPressAlts = alts,
                rowIndex = rIdx,
                weight = 1f,
                drawRect = RectF(x + dp(1), y, x + cw - dp(1), y + kh),
                hitRect = RectF(
                    if (i == 0) 0f else x,
                    y - topGap / 2f,
                    if (i == labels.lastIndex) totalW else x + cw,
                    y + kh + topGap / 2f
                ),
                vectorRes = vecRes,
                hintVectorRes = hintVecRes
            )
            rowList.add(cell)
            keys.add(cell)
            x += cw
        }
        rows.add(rowList)
        rowBounds.add((y - topGap / 2f) to (y + kh + topGap / 2f))
    }

    // ---------- Drawing (Zero allocations) ----------
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!hasBgImage) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        }

        val keyCount = keys.size
        val mainRadius = dp(9)
        val vectorSize = dp(23).toInt()
        val hintVectorSize = dp(10).toInt()
        val bottomRowIdx = rows.lastIndex

        for (i in 0 until keyCount) {
            val k = keys[i]
            val pressed = pressedKeys.contains(i)
            val isBottomRow = k.rowIndex == bottomRowIdx
            val rowAlpha = if (isScrubbing && !isBottomRow) 62 else 255

            when (k.kind) {
                KeyKind.SPACE -> drawSpaceKey(canvas, k, pressed)
                KeyKind.ENTER -> drawEnterKey(canvas, k, pressed)
                KeyKind.SHIFT -> drawShiftKey(canvas, k, pressed, rowAlpha)
                KeyKind.BACKSPACE -> drawBackspaceKey(canvas, k, pressed, rowAlpha)
                KeyKind.GLOBE -> drawGlobeKey(canvas, k, pressed)
                KeyKind.SYM_TOGGLE, KeyKind.PAGE_TOGGLE -> drawActionTextKey(canvas, k, pressed, rowAlpha)
                KeyKind.NUMBER -> drawNumberKey(canvas, k, pressed, rowAlpha)
                KeyKind.CHAR -> drawCharKey(canvas, k, pressed, rowAlpha, mainRadius, vectorSize, hintVectorSize)
            }
        }
    }

    private fun drawCharKey(
        canvas: Canvas,
        k: KeyCell,
        pressed: Boolean,
        alpha: Int,
        radius: Float,
        vecSize: Int,
        hintVecSize: Int
    ) {
        if (pressed) {
            pressedPaint.color = palette.keyPressed
            pressedPaint.alpha = 255
            canvas.drawRoundRect(k.drawRect, radius, radius, pressedPaint)
        }

        val cx = k.drawRect.centerX()
        val cy = k.drawRect.centerY()

        val vecId = k.vectorRes
        val vec = if (vecId != null) sinhalaDrawables[vecId] else null
        if (vec != null) {
            // Compact, centered standalone Sinhala vowel mark from sym_si_*.xml — zero dotted circles
            val half = vecSize / 2
            iconBounds.set(cx.toInt() - half, cy.toInt() - half, cx.toInt() + half, cy.toInt() + half)
            vec.bounds = iconBounds
            vec.setTint(withAlpha(palette.text, alpha))
            vec.alpha = alpha
            vec.draw(canvas)
        } else {
            val isPunct = k.label == "," || k.label == "." || k.label == "..."
            textPaint.typeface = if (isSinhala && sinhalaTypeface != null) sinhalaTypeface else sansTypeface
            textPaint.textSize = sp(if (isPunct) 22f else if (isSinhala) 20.5f else 21f)
            textPaint.color = withAlpha(palette.text, alpha)
            val baseline = cy - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(k.label, cx, baseline, textPaint)
        }

        // Subtle muted top-right secondary hint with safe inner padding
        val hint = k.hint
        if (!hint.isNullOrEmpty()) {
            val hAlpha = (alpha * 138) / 255
            val hvId = k.hintVectorRes
            val hv = if (hvId != null) sinhalaDrawables[hvId] else null
            if (hv != null) {
                val r = (k.drawRect.right - dp(3.5f)).toInt()
                val t = (k.drawRect.top + dp(3.5f)).toInt()
                iconBounds.set(r - hintVecSize, t, r, t + hintVecSize)
                hv.bounds = iconBounds
                hv.setTint(withAlpha(palette.hint, hAlpha))
                hv.alpha = hAlpha
                hv.draw(canvas)
            } else {
                hintPaint.typeface = if (sinhalaTypeface != null) sinhalaTypeface else sansTypeface
                hintPaint.textSize = sp(8.8f)
                hintPaint.color = withAlpha(palette.hint, hAlpha)
                val hx = k.drawRect.right - dp(3.5f)
                val hy = k.drawRect.top + dp(2.5f) - hintPaint.ascent()
                canvas.drawText(hint, hx, hy, hintPaint)
            }
        }
    }

    private fun drawNumberKey(canvas: Canvas, k: KeyCell, pressed: Boolean, alpha: Int) {
        if (pressed) {
            pressedPaint.color = palette.keyPressed
            pressedPaint.alpha = 255
            canvas.drawRoundRect(k.drawRect, dp(8).toFloat(), dp(8).toFloat(), pressedPaint)
        }
        textPaint.typeface = sansTypeface
        textPaint.textSize = sp(14f)
        textPaint.color = withAlpha(if (pressed) palette.text else palette.hint, alpha)
        val baseline = k.drawRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(k.label, k.drawRect.centerX(), baseline, textPaint)
    }

    private fun drawActionTextKey(canvas: Canvas, k: KeyCell, pressed: Boolean, alpha: Int) {
        if (pressed) {
            pressedPaint.color = palette.keyPressed
            pressedPaint.alpha = 255
            canvas.drawRoundRect(k.drawRect, dp(9).toFloat(), dp(9).toFloat(), pressedPaint)
        }
        textPaint.typeface = sansMediumTypeface
        textPaint.textSize = sp(13.5f)
        textPaint.color = withAlpha(palette.text, alpha)
        val baseline = k.drawRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(k.label, k.drawRect.centerX(), baseline, textPaint)
    }

    private fun drawShiftKey(canvas: Canvas, k: KeyCell, pressed: Boolean, alpha: Int) {
        val active = isShifted || isCapsLocked
        if (pressed) {
            pressedPaint.color = palette.keyPressed
            pressedPaint.alpha = 255
            canvas.drawRoundRect(k.drawRect, dp(9), dp(9), pressedPaint)
        }
        val d = if (isCapsLocked) shiftLockIcon else shiftIcon
        d?.let {
            val size = dp(24).toInt()
            val half = size / 2
            val cx = k.drawRect.centerX().toInt()
            val cy = k.drawRect.centerY().toInt()
            iconBounds.set(cx - half, cy - half, cx + half, cy + half)
            it.bounds = iconBounds
            it.setTint(withAlpha(if (active) palette.accent else palette.text, alpha))
            it.alpha = alpha
            it.draw(canvas)
        }
    }

    private fun drawBackspaceKey(canvas: Canvas, k: KeyCell, pressed: Boolean, alpha: Int) {
        if (isBackspaceSwiping) {
            pressedPaint.color = Color.argb(68, 255, 90, 103)
            canvas.drawRoundRect(k.drawRect, dp(9), dp(9), pressedPaint)
        } else if (pressed) {
            pressedPaint.color = palette.keyPressed
            pressedPaint.alpha = 255
            canvas.drawRoundRect(k.drawRect, dp(9), dp(9), pressedPaint)
        }
        backspaceIcon?.let {
            val size = dp(24).toInt()
            val half = size / 2
            val cx = k.drawRect.centerX().toInt()
            val cy = k.drawRect.centerY().toInt()
            iconBounds.set(cx - half, cy - half, cx + half, cy + half)
            it.bounds = iconBounds
            val tint = if (isBackspaceSwiping) Color.parseColor("#FF5A67") else palette.text
            it.setTint(withAlpha(tint, alpha))
            it.alpha = alpha
            it.draw(canvas)
        }
    }

    private fun drawGlobeKey(canvas: Canvas, k: KeyCell, pressed: Boolean) {
        if (pressed) {
            pressedPaint.color = palette.keyPressed
            pressedPaint.alpha = 255
            canvas.drawRoundRect(k.drawRect, dp(9), dp(9), pressedPaint)
        }
        globeIcon?.let {
            val size = dp(22).toInt()
            val half = size / 2
            val cx = k.drawRect.centerX().toInt()
            val cy = k.drawRect.centerY().toInt()
            iconBounds.set(cx - half, cy - half, cx + half, cy + half)
            it.bounds = iconBounds
            it.setTint(palette.text)
            it.alpha = 255
            it.draw(canvas)
        }
    }

    private fun drawSpaceKey(canvas: Canvas, k: KeyCell, pressed: Boolean) {
        // Slimmer borderless rounded Spacebar pill (#323B41) with bright #E8EDF1 label
        val pillH = min(dp(31), k.drawRect.height() - dp(10))
        val hInset = dp(8)
        val cy = k.drawRect.centerY()
        tmpRect.set(k.drawRect.left + hInset, cy - pillH / 2f, k.drawRect.right - hInset, cy + pillH / 2f)
        val radius = dp(8)

        pillPaint.color = when {
            pressed -> if (hasBgImage) withAlpha(palette.keyPressed, 210) else palette.keyPressed
            hasBgImage -> withAlpha(palette.space, 195)
            else -> palette.space
        }
        canvas.drawRoundRect(tmpRect, radius, radius, pillPaint)
        if (palette.isLight && !pressed) {
            rimPaint.color = palette.rim
            canvas.drawRoundRect(tmpRect, radius, radius, rimPaint)
        }

        val label = if (isScrubbing) "◀   Trackpad   ▶" else k.label
        if (label.isNotEmpty()) {
            spacePaint.typeface = if (!isScrubbing && isSinhala && sinhalaTypeface != null) sinhalaTypeface else sansTypeface
            spacePaint.textSize = sp(12.5f)
            spacePaint.color = when {
                isScrubbing -> palette.accent
                palette.isLight -> palette.hint
                else -> Color.parseColor("#E8EDF1")
            }
            val baseline = cy - (spacePaint.descent() + spacePaint.ascent()) / 2f
            canvas.drawText(label, tmpRect.centerX(), baseline, spacePaint)
        }
    }

    private fun drawEnterKey(canvas: Canvas, k: KeyCell, pressed: Boolean) {
        // Pastel mint-teal circular Enter button with crisp white return arrow
        val diameter = min(k.drawRect.width() - dp(6), k.drawRect.height() - dp(4))
        val r = diameter / 2f
        val cx = k.drawRect.centerX()
        val cy = k.drawRect.centerY()

        pillPaint.color = palette.accent
        pillPaint.alpha = if (pressed) 210 else 255
        canvas.drawCircle(cx, cy, if (pressed) r * 0.94f else r, pillPaint)
        pillPaint.alpha = 255

        enterIcon?.let {
            val size = dp(22).toInt()
            val half = size / 2
            iconBounds.set(cx.toInt() - half, cy.toInt() - half, cx.toInt() + half, cy.toInt() + half)
            it.bounds = iconBounds
            it.setTint(palette.onAccent)
            it.alpha = 255
            it.draw(canvas)
        }
    }

    // ---------- Zero-Dead-Zone Closest-Key Hit Mapping ----------
    private fun hitTestKeyIndex(x: Float, y: Float): Int {
        if (keys.isEmpty() || rows.isEmpty()) return -1
        val cx = x.coerceIn(0f, width.toFloat())
        val cy = y.coerceIn(0f, height.toFloat())

        // Find matching or closest row band
        var bestRow = 0
        var bestRowDist = Float.MAX_VALUE
        for (r in rowBounds.indices) {
            val (top, bottom) = rowBounds[r]
            if (cy in top..bottom) {
                bestRow = r
                break
            }
            val dist = min(abs(cy - top), abs(cy - bottom))
            if (dist < bestRowDist) {
                bestRowDist = dist
                bestRow = r
            }
        }

        // Closest key center inside row (exact hitRect wins ties)
        val row = rows[bestRow]
        var bestCell: KeyCell = row[0]
        var bestDist = Float.MAX_VALUE
        for (cell in row) {
            if (cx >= cell.hitRect.left && cx <= cell.hitRect.right) {
                bestCell = cell
                break
            }
            val d = abs(cx - cell.drawRect.centerX())
            if (d < bestDist) {
                bestDist = d
                bestCell = cell
            }
        }
        return keys.indexOf(bestCell)
    }

    // ---------- Multi-Touch Rolling Pointer Engine ----------
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (keys.isEmpty()) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val pid = event.getPointerId(idx)
                val x = event.getX(idx)
                val y = event.getY(idx)
                handlePointerDown(pid, x, y)
            }
            MotionEvent.ACTION_MOVE -> {
                getLocationOnScreen(screenLoc)
                for (i in 0 until event.pointerCount) {
                    val pid = event.getPointerId(i)
                    val px = event.getX(i)
                    val py = event.getY(i)
                    handlePointerMove(pid, px, py, screenLoc[0] + px, screenLoc[1] + py)
                }
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                getLocationOnScreen(screenLoc)
                val idx = event.actionIndex
                val pid = event.getPointerId(idx)
                val px = event.getX(idx)
                val py = event.getY(idx)
                handlePointerUp(pid, screenLoc[0] + px, screenLoc[1] + py, isCancel = false)
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelGestures()
            }
        }
        return true
    }

    private fun handlePointerDown(pid: Int, x: Float, y: Float) {
        val keyIdx = hitTestKeyIndex(x, y)
        if (keyIdx < 0) return
        val key = keys[keyIdx]

        // Rolling two-thumb commit: commit any earlier resting char key immediately so fast alternating
        // taps NEVER drop or reorder characters!
        if (key.kind == KeyKind.CHAR || key.kind == KeyKind.NUMBER) {
            for (i in 0 until activePointers.size()) {
                val other = activePointers.valueAt(i)
                if (!other.committed && !other.longPressed && other.keyIndex in keys.indices) {
                    val otherKey = keys[other.keyIndex]
                    if (otherKey.kind == KeyKind.CHAR || otherKey.kind == KeyKind.NUMBER) {
                        other.longPressRunnable?.let { handler.removeCallbacks(it) }
                        other.longPressRunnable = null
                        other.committed = true
                        listener?.onCharCommit(otherKey.commitText)
                    }
                }
            }
        }

        val state = PointerState(
            pointerId = pid,
            keyIndex = keyIdx,
            downX = x,
            downY = y,
            lastX = x,
            lastStepX = x
        )
        activePointers.put(pid, state)
        pressedKeys.add(keyIdx)
        listener?.onKeyPressFeedback(this)

        when (key.kind) {
            KeyKind.SPACE -> {
                spaceScrubPointer = pid
                isScrubbing = false
            }
            KeyKind.BACKSPACE -> {
                backspacePointer = pid
                isBackspaceSwiping = false
                isBackspaceHeld = true
                handler.removeCallbacks(repeatBackspaceRunnable)
                handler.postDelayed(repeatBackspaceRunnable, 340L)
            }
            KeyKind.CHAR -> {
                if (keyPreviewEnabled && key.label != "," && key.label != "." && key.label != "...") {
                    listener?.onShowPreview(key, this)
                }
                val alts = key.longPressAlts
                if (!alts.isNullOrEmpty()) {
                    val lp = Runnable {
                        val cur = activePointers.get(pid)
                        if (cur != null && !cur.committed && cur.keyIndex == keyIdx) {
                            cur.longPressed = true
                            activeLongPressPointer = pid
                            listener?.onHidePreview(0L)
                            listener?.onLongPress(key, this, alts)
                        }
                    }
                    state.longPressRunnable = lp
                    handler.postDelayed(lp, 380L)
                }
            }
            KeyKind.NUMBER -> {
                if (keyPreviewEnabled) {
                    listener?.onShowPreview(key, this)
                }
            }
            else -> Unit
        }
        invalidate()
    }

    private fun handlePointerMove(pid: Int, x: Float, y: Float, rawX: Float, rawY: Float) {
        val state = activePointers.get(pid) ?: return
        state.lastX = x

        // Slide-to-select inside active long-press popup
        if (pid == activeLongPressPointer && state.longPressed) {
            listener?.onLongPressMove(rawX, rawY)
            return
        }

        // Spacebar trackpad scrub
        if (pid == spaceScrubPointer) {
            val dxTotal = x - state.downX
            if (!isScrubbing && abs(dxTotal) > dp(12)) {
                isScrubbing = true
                invalidate()
            }
            if (isScrubbing) {
                val stepPx = dp(16).toFloat()
                val delta = x - state.lastStepX
                if (abs(delta) >= stepPx) {
                    val steps = (delta / stepPx).toInt()
                    listener?.onTrackpadStep(steps)
                    state.lastStepX += steps * stepPx
                }
            }
            return
        }

        // Backspace swipe-left word selection/delete
        if (pid == backspacePointer) {
            val dx = x - state.downX
            if (!isBackspaceSwiping && dx < -dp(18)) {
                isBackspaceSwiping = true
                isBackspaceHeld = false
                handler.removeCallbacks(repeatBackspaceRunnable)
                listener?.onBackspaceSwipeStart()
                invalidate()
            }
            if (isBackspaceSwiping) {
                val targetWords = ((-dx - dp(10)) / dp(28)).toInt().coerceAtLeast(0)
                if (targetWords != state.selectedWords) {
                    state.selectedWords = targetWords
                    listener?.onBackspaceSwipeUpdate(targetWords)
                }
            }
            return
        }

        // Finger slide across char keys before committing
        if (!state.committed && !state.longPressed && state.keyIndex in keys.indices) {
            val curKey = keys[state.keyIndex]
            if (curKey.kind == KeyKind.CHAR || curKey.kind == KeyKind.NUMBER) {
                val newIdx = hitTestKeyIndex(x, y)
                if (newIdx in keys.indices && newIdx != state.keyIndex) {
                    val newKey = keys[newIdx]
                    if (newKey.kind == KeyKind.CHAR || newKey.kind == KeyKind.NUMBER) {
                        state.longPressRunnable?.let { handler.removeCallbacks(it) }
                        state.longPressRunnable = null
                        pressedKeys.remove(state.keyIndex)
                        state.keyIndex = newIdx
                        pressedKeys.add(newIdx)
                        if (keyPreviewEnabled && newKey.label != "," && newKey.label != "." && newKey.label != "...") {
                            listener?.onShowPreview(newKey, this)
                        } else {
                            listener?.onHidePreview(0L)
                        }
                        val alts = newKey.longPressAlts
                        if (!alts.isNullOrEmpty()) {
                            val lp = Runnable {
                                val cur = activePointers.get(pid)
                                if (cur != null && !cur.committed && cur.keyIndex == newIdx) {
                                    cur.longPressed = true
                                    activeLongPressPointer = pid
                                    listener?.onHidePreview(0L)
                                    listener?.onLongPress(newKey, this, alts)
                                }
                            }
                            state.longPressRunnable = lp
                            handler.postDelayed(lp, 380L)
                        }
                        invalidate()
                    }
                }
            }
        }
    }

    private fun handlePointerUp(pid: Int, rawX: Float, rawY: Float, isCancel: Boolean) {
        val state = activePointers.get(pid) ?: return
        state.longPressRunnable?.let { handler.removeCallbacks(it) }
        activePointers.remove(pid)

        // Rebuild pressedKeys strictly from remaining active pointers
        pressedKeys.clear()
        for (i in 0 until activePointers.size()) {
            pressedKeys.add(activePointers.valueAt(i).keyIndex)
        }

        if (pid == activeLongPressPointer) {
            activeLongPressPointer = -1
            if (!isCancel) {
                listener?.onLongPressUp(rawX, rawY)
            }
            invalidate()
            return
        }

        if (pid == spaceScrubPointer) {
            spaceScrubPointer = -1
            val wasScrubbing = isScrubbing
            isScrubbing = false
            if (!wasScrubbing && !isCancel) {
                listener?.onSpaceTap()
            }
            invalidate()
            return
        }

        if (pid == backspacePointer) {
            backspacePointer = -1
            val wasSwiping = isBackspaceSwiping
            isBackspaceSwiping = false
            isBackspaceHeld = false
            handler.removeCallbacks(repeatBackspaceRunnable)
            if (wasSwiping) {
                listener?.onBackspaceSwipeEnd(commit = !isCancel, selectedWords = state.selectedWords)
            } else if (!isCancel) {
                listener?.onBackspaceTap()
            }
            invalidate()
            return
        }

        if (!isCancel && !state.committed && !state.longPressed && state.keyIndex in keys.indices) {
            val key = keys[state.keyIndex]
            when (key.kind) {
                KeyKind.CHAR, KeyKind.NUMBER -> listener?.onCharCommit(key.commitText)
                KeyKind.SHIFT -> listener?.onShiftTap()
                KeyKind.SYM_TOGGLE -> listener?.onSymToggle()
                KeyKind.PAGE_TOGGLE -> listener?.onPageToggle()
                KeyKind.GLOBE -> listener?.onGlobeTap()
                KeyKind.ENTER -> listener?.onEnterTap()
                else -> Unit
            }
        }
        listener?.onHidePreview(52L)
        invalidate()
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        return Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun dp(value: Int): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    )

    private fun dp(value: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value,
        resources.displayMetrics
    )

    private fun sp(value: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        value,
        resources.displayMetrics
    )
}
