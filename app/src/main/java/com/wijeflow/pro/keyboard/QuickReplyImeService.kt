package com.wijeflow.pro.keyboard

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.wijeflow.pro.R
import com.wijeflow.pro.data.AppPrefs
import com.wijeflow.pro.data.QuickReplyDatabase
import com.wijeflow.pro.ui.MainActivity

class QuickReplyImeService : InputMethodService() {

    private enum class KbMode { SINHALA, ENGLISH, SYMBOLS_1, SYMBOLS_2 }
    private enum class PanelMode { KEYS, QUICK_REPLY, CLIPBOARD, EMOJI }

    private lateinit var prefs: AppPrefs
    private lateinit var db: QuickReplyDatabase
    private val engine = WijesekeraEngine()
    private val handler = Handler(Looper.getMainLooper())

    private var kbMode = KbMode.SINHALA
    private var panelMode = PanelMode.KEYS
    private var isShifted = false
    private var currentPackage = ""
    private var activeQuickCategory = "All"

    private lateinit var rootLayout: LinearLayout
    private lateinit var toolbarLayout: LinearLayout
    private lateinit var toolbarDivider: View
    private lateinit var contentContainer: LinearLayout
    private var popupWindow: PopupWindow? = null

    private var isBackspaceHeld = false
    private val repeatBackspaceRunnable = object : Runnable {
        override fun run() {
            if (isBackspaceHeld) {
                currentInputConnection?.let { engine.backspace(it) }
                handler.postDelayed(this, 52L)
            }
        }
    }

    private var clipboardManager: ClipboardManager? = null
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        val text = clipboardManager?.primaryClip?.getItemAt(0)?.text?.toString()
        if (!text.isNullOrBlank()) {
            prefs.pushClipboard(text)
            if (panelMode == PanelMode.CLIPBOARD) renderContent()
        }
    }

    // Mathematical Noto Sans Sinhala vector drawables — zero dotted circles anywhere
    private val sinhalaVectorMap: Map<String, Int> = mapOf(
        "ු" to R.drawable.sym_si_u,
        "ූ" to R.drawable.sym_si_uu,
        "ැ" to R.drawable.sym_si_ae,
        "ෑ" to R.drawable.sym_si_aee,
        "්" to R.drawable.sym_si_al,
        "ි" to R.drawable.sym_si_i,
        "ී" to R.drawable.sym_si_ii,
        "ා" to R.drawable.sym_si_aa,
        "ෙ" to R.drawable.sym_si_e,
        "ේ" to R.drawable.sym_si_ee,
        "ෛ" to R.drawable.sym_si_ai,
        "ො" to R.drawable.sym_si_o,
        "ෝ" to R.drawable.sym_si_oo,
        "ෞ" to R.drawable.sym_si_au,
        "ෘ" to R.drawable.sym_si_ru,
        "ෟ" to R.drawable.sym_si_gayanukitta,
        "ං" to R.drawable.sym_si_anusvara,
        "ඃ" to R.drawable.sym_si_visarga,
        "්‍ර" to R.drawable.sym_si_rakar,
        "්‍ය" to R.drawable.sym_si_yans
    )

    override fun onCreate() {
        super.onCreate()
        prefs = AppPrefs(this)
        db = QuickReplyDatabase(this)
        kbMode = if (prefs.lastLanguage == "en") KbMode.ENGLISH else KbMode.SINHALA
        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboardManager?.addPrimaryClipChangedListener(clipListener)
    }

    override fun onDestroy() {
        clipboardManager?.removePrimaryClipChangedListener(clipListener)
        handler.removeCallbacksAndMessages(null)
        popupWindow?.dismiss()
        super.onDestroy()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        currentPackage = info?.packageName ?: ""
        engine.reset()
        panelMode = PanelMode.KEYS
        kbMode = if (prefs.lastLanguage == "en") KbMode.ENGLISH else KbMode.SINHALA
        if (::rootLayout.isInitialized) {
            applyTheme()
            renderToolbar()
            renderContent()
        }
    }

    override fun onCreateInputView(): View {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, 0, 0, dp(6))
        }

        toolbarLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(42)
            )
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }

        toolbarDivider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                1
            )
        }

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(dp(3), dp(5), dp(3), dp(2))
        }

        rootLayout.addView(toolbarLayout)
        rootLayout.addView(toolbarDivider)
        rootLayout.addView(contentContainer)

        applyTheme()
        renderToolbar()
        renderContent()
        return rootLayout
    }

    private fun isDark(): Boolean = prefs.darkKeyboardTheme
    private fun bgColor() = ContextCompat.getColor(this, if (isDark()) R.color.kb_dark_bg else R.color.kb_light_bg)
    private fun barColor() = ContextCompat.getColor(this, if (isDark()) R.color.kb_dark_bar else R.color.kb_light_bar)
    private fun dividerColor() = ContextCompat.getColor(this, if (isDark()) R.color.kb_dark_divider else R.color.kb_light_divider)
    private fun spaceColor() = ContextCompat.getColor(this, if (isDark()) R.color.kb_dark_space else R.color.kb_light_space)
    private fun cardColor() = ContextCompat.getColor(this, if (isDark()) R.color.kb_dark_card else R.color.kb_light_card)
    private fun pressedKeyColor() = ContextCompat.getColor(this, if (isDark()) R.color.kb_dark_key_pressed else R.color.kb_light_key_pressed)
    private fun enterColor() = ContextCompat.getColor(this, if (isDark()) R.color.kb_dark_enter else R.color.kb_light_enter)
    private fun enterIconColor() = ContextCompat.getColor(this, if (isDark()) R.color.kb_dark_enter_icon else R.color.kb_light_enter_icon)
    private fun textColor() = ContextCompat.getColor(this, if (isDark()) R.color.kb_dark_text else R.color.kb_light_text)
    private fun hintColor() = ContextCompat.getColor(this, if (isDark()) R.color.kb_dark_hint else R.color.kb_light_hint)
    private fun accentColor() = ContextCompat.getColor(this, R.color.wf_emerald)
    private fun amberColor() = ContextCompat.getColor(this, R.color.wf_amber)

    private fun activeTabBg(): Int = if (isDark()) Color.parseColor("#282E38") else Color.parseColor("#E6ECF4")

    private fun keyHeightPx(): Int = when (prefs.keyHeightLevel) {
        0 -> dp(46)
        2 -> dp(56)
        else -> dp(51)
    }

    private fun isWhatsApp(): Boolean =
        currentPackage == "com.whatsapp" || currentPackage == "com.whatsapp.w4b"

    private fun applyTheme() {
        rootLayout.setBackgroundColor(bgColor())
        toolbarLayout.setBackgroundColor(barColor())
        toolbarDivider.setBackgroundColor(dividerColor())
    }

    private fun renderToolbar() {
        toolbarLayout.removeAllViews()

        fun addLangTab(label: String, active: Boolean, onClick: () -> Unit) {
            val tv = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = if (active) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT
                setTextColor(if (active) textColor() else hintColor())
                gravity = Gravity.CENTER
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f).apply {
                    marginStart = dp(2)
                    marginEnd = dp(2)
                }
                background = roundedDrawable(if (active) activeTabBg() else Color.TRANSPARENT, 8f)
                setOnClickListener {
                    haptic(it)
                    onClick()
                }
            }
            toolbarLayout.addView(tv)
        }

        fun addIconTab(iconRes: Int, active: Boolean, tintOverride: Int? = null, onClick: () -> Unit) {
            val iv = ImageView(this).apply {
                setImageResource(iconRes)
                setColorFilter(tintOverride ?: if (active) accentColor() else hintColor())
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f).apply {
                    marginStart = dp(2)
                    marginEnd = dp(2)
                }
                background = roundedDrawable(if (active) activeTabBg() else Color.TRANSPARENT, 8f)
                setOnClickListener {
                    haptic(it)
                    onClick()
                }
            }
            toolbarLayout.addView(iv)
        }

        addLangTab("En", panelMode == PanelMode.KEYS && kbMode == KbMode.ENGLISH) {
            kbMode = KbMode.ENGLISH
            prefs.lastLanguage = "en"
            isShifted = false
            panelMode = PanelMode.KEYS
            renderToolbar()
            renderContent()
        }

        addLangTab("සිං", panelMode == PanelMode.KEYS && kbMode == KbMode.SINHALA) {
            kbMode = KbMode.SINHALA
            prefs.lastLanguage = "si"
            isShifted = false
            panelMode = PanelMode.KEYS
            renderToolbar()
            renderContent()
        }

        addIconTab(
            R.drawable.ic_bolt,
            panelMode == PanelMode.QUICK_REPLY,
            if (panelMode == PanelMode.QUICK_REPLY) accentColor() else amberColor()
        ) {
            panelMode = if (panelMode == PanelMode.QUICK_REPLY) PanelMode.KEYS else PanelMode.QUICK_REPLY
            renderToolbar()
            renderContent()
        }

        addIconTab(R.drawable.ic_clipboard, panelMode == PanelMode.CLIPBOARD) {
            panelMode = if (panelMode == PanelMode.CLIPBOARD) PanelMode.KEYS else PanelMode.CLIPBOARD
            renderToolbar()
            renderContent()
        }

        addIconTab(R.drawable.ic_emoji, panelMode == PanelMode.EMOJI) {
            panelMode = if (panelMode == PanelMode.EMOJI) PanelMode.KEYS else PanelMode.EMOJI
            renderToolbar()
            renderContent()
        }

        addIconTab(R.drawable.ic_settings, false) {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        }
    }

    private fun renderContent() {
        contentContainer.removeAllViews()
        when (panelMode) {
            PanelMode.KEYS -> renderKeyboard()
            PanelMode.QUICK_REPLY -> renderQuickReplyPanel()
            PanelMode.CLIPBOARD -> renderClipboardPanel()
            PanelMode.EMOJI -> renderEmojiPanel()
        }
    }

    private fun renderKeyboard() {
        val kh = keyHeightPx()
        val rows: List<List<String>> = when (kbMode) {
            KbMode.SINHALA -> if (isShifted) WijesekeraLayout.sinhalaShift else WijesekeraLayout.sinhalaNormal
            KbMode.ENGLISH -> if (isShifted) WijesekeraLayout.englishUpper else WijesekeraLayout.englishLower
            KbMode.SYMBOLS_1 -> WijesekeraLayout.symbolsPage1
            KbMode.SYMBOLS_2 -> WijesekeraLayout.symbolsPage2
        }

        // Row 1
        contentContainer.addView(buildKeyRow(rows[0], kh, topGapDp = 2))

        // Row 2
        val row2 = buildKeyRow(rows[1], kh, topGapDp = 3)
        if (kbMode == KbMode.ENGLISH) {
            row2.setPadding(dp(16), 0, dp(16), 0)
        }
        contentContainer.addView(row2)

        // Row 3 (Shift/PageToggle + Keys + Backspace)
        val row3 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(3)
            }
        }

        if (kbMode == KbMode.SYMBOLS_1 || kbMode == KbMode.SYMBOLS_2) {
            val nextLabel = if (kbMode == KbMode.SYMBOLS_1) "=\\<" else "?123"
            row3.addView(buildActionTextKey(nextLabel, 1.35f, kh) {
                kbMode = if (kbMode == KbMode.SYMBOLS_1) KbMode.SYMBOLS_2 else KbMode.SYMBOLS_1
                renderContent()
            })
        } else {
            row3.addView(buildActionIconKey(
                R.drawable.ic_shift,
                1.35f,
                kh,
                active = isShifted
            ) {
                isShifted = !isShifted
                renderContent()
            })
        }

        rows[2].forEach { label ->
            val hint = if (kbMode == KbMode.SINHALA && !isShifted) {
                WijesekeraLayout.longPressHints[label]
            } else null
            row3.addView(buildCharKey(label, hint, 1f, kh))
        }

        row3.addView(buildBackspaceKey(1.35f, kh))
        contentContainer.addView(row3)

        // Bottom Row (airy minimal pill design)
        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(2)
            }
        }

        val symToggleLabel = if (kbMode == KbMode.SYMBOLS_1 || kbMode == KbMode.SYMBOLS_2) "ABC" else "?123"
        bottomRow.addView(buildActionTextKey(symToggleLabel, 1.32f, kh - dp(4)) {
            kbMode = if (kbMode == KbMode.SYMBOLS_1 || kbMode == KbMode.SYMBOLS_2) {
                if (prefs.lastLanguage == "en") KbMode.ENGLISH else KbMode.SINHALA
            } else {
                KbMode.SYMBOLS_1
            }
            renderContent()
        })

        bottomRow.addView(buildActionIconKey(R.drawable.ic_globe, 1.05f, kh - dp(4), active = false) {
            kbMode = if (kbMode == KbMode.SINHALA) {
                prefs.lastLanguage = "en"
                KbMode.ENGLISH
            } else {
                prefs.lastLanguage = "si"
                KbMode.SINHALA
            }
            isShifted = false
            renderToolbar()
            renderContent()
        })

        bottomRow.addView(buildCharKey(",", null, 0.78f, kh - dp(4)))

        val spaceLabel = when (kbMode) {
            KbMode.SINHALA -> "සිංහල"
            KbMode.ENGLISH -> "English"
            else -> "space"
        }
        bottomRow.addView(buildSpaceKey(spaceLabel, 3.85f, kh - dp(8)))
        bottomRow.addView(buildCharKey(".", null, 0.78f, kh - dp(4)))
        bottomRow.addView(buildEnterKey(1.38f, kh - dp(8)))

        contentContainer.addView(bottomRow)
    }

    private fun buildKeyRow(keys: List<String>, heightPx: Int, topGapDp: Int): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(topGapDp)
            }
        }
        keys.forEach { label ->
            val hint = if (kbMode == KbMode.SINHALA && !isShifted) {
                WijesekeraLayout.longPressHints[label]
            } else null
            row.addView(buildCharKey(label, hint, 1f, heightPx))
        }
        return row
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildCharKey(label: String, hint: String?, weight: Float, heightPx: Int): View {
        val vecRes = if (kbMode == KbMode.SINHALA) sinhalaVectorMap[label] else null

        val container = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, heightPx, weight).apply {
                marginStart = dp(1)
                marginEnd = dp(1)
            }
            background = null
        }

        if (vecRes != null) {
            val iv = ImageView(this).apply {
                setImageResource(vecRes)
                setColorFilter(textColor())
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER)
            }
            container.addView(iv)
        } else {
            val tv = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (kbMode == KbMode.SINHALA) 19f else 20.5f)
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                setTextColor(textColor())
                gravity = Gravity.CENTER
                includeFontPadding = false
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER
                )
            }
            container.addView(tv)
        }

        if (!hint.isNullOrEmpty()) {
            val hintVec = sinhalaVectorMap[hint]
            if (hintVec != null) {
                val hintIv = ImageView(this).apply {
                    setImageResource(hintVec)
                    setColorFilter(hintColor())
                    alpha = 0.62f
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = FrameLayout.LayoutParams(dp(10), dp(10), Gravity.END or Gravity.TOP).apply {
                        topMargin = dp(4)
                        marginEnd = dp(3)
                    }
                }
                container.addView(hintIv)
            } else {
                val hintTv = TextView(this).apply {
                    text = hint
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
                    setTextColor(hintColor())
                    alpha = 0.62f
                    gravity = Gravity.END or Gravity.TOP
                    includeFontPadding = false
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.END or Gravity.TOP
                    ).apply {
                        topMargin = dp(3)
                        marginEnd = dp(3)
                    }
                }
                container.addView(hintTv)
            }
        }

        container.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.background = roundedDrawable(pressedKeyColor(), 10f)
                    haptic(v)
                    false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.background = null
                    false
                }
                else -> false
            }
        }

        container.setOnClickListener {
            currentInputConnection?.let { ic ->
                if (kbMode == KbMode.SINHALA) {
                    engine.commit(ic, label)
                    if (isShifted) {
                        isShifted = false
                        renderContent()
                    }
                } else {
                    ic.commitText(label, 1)
                    if (kbMode == KbMode.ENGLISH && isShifted) {
                        isShifted = false
                        renderContent()
                    }
                }
            }
        }

        if (kbMode == KbMode.SINHALA && WijesekeraLayout.longPressAlternatives.containsKey(label)) {
            container.setOnLongClickListener { v ->
                val alts = WijesekeraLayout.longPressAlternatives[label] ?: return@setOnLongClickListener false
                showLongPressPopup(v, alts)
                true
            }
        }

        return container
    }

    private fun showLongPressPopup(anchor: View, alts: List<String>) {
        popupWindow?.dismiss()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(6), dp(4))
            background = roundedDrawable(
                cardColor(),
                14f,
                if (isDark()) Color.parseColor("#384050") else Color.parseColor("#D0D7E2")
            )
        }
        alts.forEach { alt ->
            val vecRes = sinhalaVectorMap[alt]
            val itemView: View = if (vecRes != null) {
                ImageView(this).apply {
                    setImageResource(vecRes)
                    setColorFilter(textColor())
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(42))
                }
            } else {
                TextView(this).apply {
                    text = if (alt == "\u200D") "ZWJ" else alt
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (alt == "\u200D") 11f else 19f)
                    setTextColor(textColor())
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                }
            }
            itemView.setOnClickListener {
                haptic(it)
                currentInputConnection?.let { ic -> engine.commit(ic, alt) }
                popupWindow?.dismiss()
            }
            row.addView(itemView)
        }
        popupWindow = PopupWindow(
            row,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            elevation = 16f
            showAsDropDown(anchor, -dp(8), -anchor.height - dp(54))
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildSpaceKey(label: String, weight: Float, heightPx: Int): View {
        val tv = TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            setTextColor(hintColor())
            gravity = Gravity.CENTER
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(0, heightPx, weight).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            background = roundedDrawable(spaceColor(), 10f)
        }
        tv.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.background = roundedDrawable(pressedKeyColor(), 10f)
                    haptic(v)
                    false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.background = roundedDrawable(spaceColor(), 10f)
                    false
                }
                else -> false
            }
        }
        tv.setOnClickListener {
            currentInputConnection?.commitText(" ", 1)
        }
        return tv
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildActionTextKey(label: String, weight: Float, heightPx: Int, onClick: () -> Unit): View {
        val tv = TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(textColor())
            gravity = Gravity.CENTER
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(0, heightPx, weight).apply {
                marginStart = dp(1)
                marginEnd = dp(1)
            }
            background = null
        }
        tv.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.background = roundedDrawable(pressedKeyColor(), 10f)
                    haptic(v)
                    false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.background = null
                    false
                }
                else -> false
            }
        }
        tv.setOnClickListener { onClick() }
        return tv
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildActionIconKey(iconRes: Int, weight: Float, heightPx: Int, active: Boolean, onClick: () -> Unit): View {
        val defaultBg = if (active) Color.argb(42, 94, 194, 183) else Color.TRANSPARENT
        val iv = ImageView(this).apply {
            setImageResource(iconRes)
            setColorFilter(if (active) accentColor() else textColor())
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(11), dp(11), dp(11), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, heightPx, weight).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            }
            background = if (active) roundedDrawable(defaultBg, 10f) else null
        }
        iv.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.background = roundedDrawable(pressedKeyColor(), 10f)
                    haptic(v)
                    false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.background = if (active) roundedDrawable(defaultBg, 10f) else null
                    false
                }
                else -> false
            }
        }
        iv.setOnClickListener { onClick() }
        return iv
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildBackspaceKey(weight: Float, heightPx: Int): View {
        return ImageView(this).apply {
            setImageResource(R.drawable.ic_backspace)
            setColorFilter(textColor())
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(11), dp(11), dp(11), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, heightPx, weight).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            }
            background = null
            setOnTouchListener { v, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        v.background = roundedDrawable(pressedKeyColor(), 10f)
                        haptic(v)
                        currentInputConnection?.let { engine.backspace(it) }
                        isBackspaceHeld = true
                        handler.postDelayed(repeatBackspaceRunnable, 360L)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.background = null
                        isBackspaceHeld = false
                        handler.removeCallbacks(repeatBackspaceRunnable)
                        true
                    }
                    else -> false
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildEnterKey(weight: Float, heightPx: Int): View {
        val iv = ImageView(this).apply {
            setImageResource(R.drawable.ic_enter)
            setColorFilter(enterIconColor())
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, heightPx, weight).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            background = roundedDrawable(enterColor(), 26f)
        }
        iv.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.alpha = 0.8f
                    haptic(v)
                    false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.alpha = 1f
                    false
                }
                else -> false
            }
        }
        iv.setOnClickListener { sendEnterOrAction() }
        return iv
    }

    private fun sendEnterOrAction() {
        val ic = currentInputConnection ?: return
        engine.reset()
        val action = currentInputEditorInfo?.imeOptions ?: 0
        val actionId = action and EditorInfo.IME_MASK_ACTION
        if (isWhatsApp() || actionId == EditorInfo.IME_ACTION_NONE || actionId == EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        } else {
            ic.performEditorAction(actionId)
        }
    }

    // ---------- Quick Reply Panel ----------
    private fun renderQuickReplyPanel() {
        val panelHeight = (keyHeightPx() * 4) + dp(12)

        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(38)
            )
            setPadding(dp(6), dp(2), dp(6), dp(2))
        }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val cats = mutableListOf("All", "Pinned")
        cats.addAll(db.getCategories())

        cats.forEach { cat ->
            val selected = activeQuickCategory == cat
            val chip = TextView(this).apply {
                text = if (cat == "Pinned") "📌 Pinned" else cat
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = if (selected) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT
                setTextColor(if (selected) enterIconColor() else textColor())
                setPadding(dp(12), dp(5), dp(12), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                background = roundedDrawable(if (selected) enterColor() else spaceColor(), 18f)
                setOnClickListener {
                    haptic(it)
                    activeQuickCategory = cat
                    renderContent()
                }
            }
            chipRow.addView(chip)
        }
        chipScroll.addView(chipRow)
        contentContainer.addView(chipScroll)

        val waActive = isWhatsApp() && prefs.autoSendWhatsApp
        val statusBar = TextView(this).apply {
            text = if (waActive) {
                "⚡ WhatsApp One-Touch Send ON  •  Tap to send instantly"
            } else {
                "Tap any reply to insert into chat"
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(if (waActive) accentColor() else hintColor())
            setPadding(dp(10), dp(2), dp(10), dp(4))
        }
        contentContainer.addView(statusBar)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                panelHeight - dp(58)
            )
        }
        val listLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(2), dp(6), dp(8))
        }

        val replies = db.getAll(category = activeQuickCategory)
        if (replies.isEmpty()) {
            val empty = TextView(this).apply {
                text = "මෙතන තවම replies නෑ.\nSettings icon (⚙️) එක ඔබලා Quick Replies add කරන්න."
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(hintColor())
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(36), dp(16), dp(36))
            }
            listLayout.addView(empty)
        } else {
            replies.forEach { item ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                    background = roundedDrawable(
                        cardColor(),
                        12f,
                        if (item.isPinned) Color.argb(120, 94, 194, 183) else Color.TRANSPARENT
                    )
                    setOnClickListener {
                        haptic(it)
                        currentInputConnection?.let { ic ->
                            ic.commitText(item.body, 1)
                            db.incrementUseCount(item.id)
                            if (waActive) {
                                handler.postDelayed({ sendEnterOrAction() }, 60L)
                            }
                            panelMode = PanelMode.KEYS
                            renderToolbar()
                            renderContent()
                        }
                    }
                }

                val topLine = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val titleTv = TextView(this).apply {
                    text = if (item.isPinned) "📌 ${item.title}" else item.title
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(textColor())
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val badge = TextView(this).apply {
                    text = if (waActive) "SEND ⚡" else item.category
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (waActive) accentColor() else hintColor())
                    setPadding(dp(7), dp(2), dp(7), dp(2))
                    background = roundedDrawable(spaceColor(), 8f)
                }
                topLine.addView(titleTv)
                topLine.addView(badge)

                val bodyTv = TextView(this).apply {
                    text = item.body
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(hintColor())
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(3), 0, 0)
                }

                card.addView(topLine)
                card.addView(bodyTv)
                listLayout.addView(card)
            }
        }
        scroll.addView(listLayout)
        contentContainer.addView(scroll)
    }

    // ---------- Clipboard Panel ----------
    private fun renderClipboardPanel() {
        val panelHeight = (keyHeightPx() * 4) + dp(12)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(4))
        }
        val title = TextView(this).apply {
            text = "Recent Clipboard"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(textColor())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val clearBtn = TextView(this).apply {
            text = "Clear"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(accentColor())
            setOnClickListener {
                prefs.clearClipboard()
                renderContent()
            }
        }
        header.addView(title)
        header.addView(clearBtn)
        contentContainer.addView(header)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                panelHeight - dp(34)
            )
        }
        val listLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(2), dp(6), dp(8))
        }

        val clips = prefs.getClipboardHistory()
        if (clips.isEmpty()) {
            listLayout.addView(TextView(this).apply {
                text = "Clipboard හිස් — copy කරන text මෙතන ඉබේම save වෙනවා."
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(hintColor())
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(40), dp(16), dp(40))
            })
        } else {
            clips.forEach { clip ->
                listLayout.addView(TextView(this).apply {
                    text = clip
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(textColor())
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                    background = roundedDrawable(cardColor(), 10f)
                    setOnClickListener {
                        haptic(it)
                        currentInputConnection?.commitText(clip, 1)
                        Toast.makeText(this@QuickReplyImeService, "Inserted", Toast.LENGTH_SHORT).show()
                    }
                })
            }
        }
        scroll.addView(listLayout)
        contentContainer.addView(scroll)
    }

    // ---------- Emoji Panel ----------
    private fun renderEmojiPanel() {
        val panelHeight = (keyHeightPx() * 4) + dp(12)
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                panelHeight
            )
        }
        val grid = GridLayout(this).apply {
            columnCount = 8
            setPadding(dp(6), dp(8), dp(6), dp(8))
        }
        WijesekeraLayout.quickEmojis.forEach { emoji ->
            val tv = TextView(this).apply {
                text = emoji
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                gravity = Gravity.CENTER
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = dp(48)
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                }
                setOnClickListener {
                    haptic(it)
                    currentInputConnection?.commitText(emoji, 1)
                }
            }
            grid.addView(tv)
        }
        scroll.addView(grid)
        contentContainer.addView(scroll)
    }

    private fun haptic(view: View) {
        if (prefs.hapticEnabled) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    private fun roundedDrawable(fillColor: Int, radiusDp: Float, strokeColor: Int = Color.TRANSPARENT): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            cornerRadius = dp(radiusDp.toInt()).toFloat()
            if (strokeColor != Color.TRANSPARENT) {
                setStroke(dp(1), strokeColor)
            }
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}
