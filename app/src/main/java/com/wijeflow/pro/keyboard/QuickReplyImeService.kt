package com.wijeflow.pro.keyboard

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.inputmethod.ExtractedTextRequest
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
import androidx.core.content.res.ResourcesCompat
import com.wijeflow.pro.R
import com.wijeflow.pro.data.AppPrefs
import com.wijeflow.pro.data.QuickReplyDatabase
import com.wijeflow.pro.ui.MainActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class QuickReplyImeService : InputMethodService() {

    private enum class KbMode { SINHALA, ENGLISH, SYMBOLS_1, SYMBOLS_2 }
    private enum class PanelMode { KEYS, QUICK_REPLY, CLIPBOARD, EMOJI }
    private enum class ShiftState { OFF, ONCE, LOCKED }

    private lateinit var prefs: AppPrefs
    private lateinit var db: QuickReplyDatabase
    private lateinit var predictor: WordPredictor
    private val engine = WijesekeraEngine()
    private val handler = Handler(Looper.getMainLooper())

    private var kbMode = KbMode.SINHALA
    private var panelMode = PanelMode.KEYS
    private var shiftState = ShiftState.OFF
    private var currentPackage = ""
    private var activeQuickCategory = "All"
    private var activeEmojiTab = "smileys"

    // Suggestions & OTP chip state
    private var currentSuggestions: List<String> = emptyList()
    private var detectedOtp: String? = null
    private var showSuggestionsInBar = false
    private val undoStack = ArrayDeque<String>()
    private var lastDeletedForChip: String? = null
    private var activeCalc: SmartTools.CalcResult? = null
    private var activeCurrency: Pair<String, List<String>>? = null
    private var activeAtTrigger: Pair<String, List<Pair<String, String>>>? = null
    private val dotLongPressAlts = listOf(".com", ".lk", "@gmail.com", ".net", ".org")

    // Double-tap tracking
    private var lastSpaceTapTime = 0L
    private var lastShiftTapTime = 0L

    private lateinit var rootLayout: LinearLayout
    private lateinit var oneHandRow: LinearLayout
    private lateinit var mainColumn: LinearLayout
    private lateinit var toolbarLayout: LinearLayout
    private lateinit var toolbarDivider: View
    private lateinit var contentContainer: LinearLayout
    private var keyRowsWrapper: LinearLayout? = null
    private var vibrator: Vibrator? = null
    private var sinhalaTypeface: Typeface? = null
    // Cached drawables per theme to eliminate allocation overhead during fast rolling typing
    private var cachedPressedKeyBg: GradientDrawable? = null
    private var cachedSpaceBg: GradientDrawable? = null
    private var cachedSpacePressedBg: GradientDrawable? = null
    private var cachedEnterBg: GradientDrawable? = null

    private var popupWindow: PopupWindow? = null
    private var previewPopup: PopupWindow? = null
    private val dismissPreviewRunnable = Runnable {
        try {
            previewPopup?.dismiss()
        } catch (_: Exception) {
        }
    }

    private var isBackspaceHeld = false
    private val repeatBackspaceRunnable = object : Runnable {
        override fun run() {
            if (isBackspaceHeld) {
                currentInputConnection?.let {
                    engine.backspace(it)
                    updateSuggestionsFromCursor()
                }
                handler.postDelayed(this, 50L)
            }
        }
    }

    private var clipboardManager: ClipboardManager? = null
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        val text = clipboardManager?.primaryClip?.getItemAt(0)?.text?.toString()
        if (!text.isNullOrBlank()) {
            prefs.pushClipboard(text)
            detectedOtp = extractOtp(text)
            if (::toolbarLayout.isInitialized) renderToolbar()
            if (panelMode == PanelMode.CLIPBOARD && ::contentContainer.isInitialized) renderContent()
        }
    }

    // Exact mathematical Noto Sans Sinhala vector drawables — zero dotted circles anywhere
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

    private val commaLongPressAlts = listOf("?", "!", "@", ":", ";", "-", "/", "(")

    override fun onCreate() {
        super.onCreate()
        prefs = AppPrefs(this)
        db = QuickReplyDatabase(this)
        predictor = WordPredictor(this)
        sinhalaTypeface = try {
            ResourcesCompat.getFont(this, R.font.noto_sans_sinhala_regular)
        } catch (_: Exception) {
            null
        }
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        kbMode = if (prefs.lastLanguage == "en") KbMode.ENGLISH else KbMode.SINHALA
        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboardManager?.addPrimaryClipChangedListener(clipListener)
        if (prefs.getRecentEmojis().isNotEmpty()) {
            activeEmojiTab = "recents"
        }
    }

    override fun onDestroy() {
        clipboardManager?.removePrimaryClipChangedListener(clipListener)
        handler.removeCallbacksAndMessages(null)
        popupWindow?.dismiss()
        previewPopup?.dismiss()
        super.onDestroy()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        currentPackage = info?.packageName ?: ""
        engine.reset()
        panelMode = PanelMode.KEYS
        showSuggestionsInBar = false
        currentSuggestions = emptyList()
        activeCalc = null
        activeCurrency = null
        activeAtTrigger = null
        lastDeletedForChip = null
        kbMode = if (prefs.lastLanguage == "en") KbMode.ENGLISH else KbMode.SINHALA
        try {
            val latestClip = clipboardManager?.primaryClip?.getItemAt(0)?.text?.toString()
            detectedOtp = if (!latestClip.isNullOrBlank()) extractOtp(latestClip) else null
        } catch (_: Exception) {
            detectedOtp = null
        }
        if (::rootLayout.isInitialized) {
            applyThemeAndLayout()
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
        }

        oneHandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        mainColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        toolbarLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(42)
            )
            setPadding(dp(6), dp(2), dp(6), dp(2))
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

        mainColumn.addView(toolbarLayout)
        mainColumn.addView(toolbarDivider)
        mainColumn.addView(contentContainer)
        val topHairline = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            setBackgroundColor(if (isLight()) Color.argb(24, 0, 0, 0) else Color.argb(22, 255, 255, 255))
        }
        rootLayout.addView(topHairline)
        rootLayout.addView(oneHandRow)

        applyThemeAndLayout()
        renderToolbar()
        renderContent()
        return rootLayout
    }

    // ---------- Theme & Accent Helpers ----------
    private fun isLight(): Boolean = prefs.kbTheme == "light"
    private fun isOled(): Boolean = prefs.kbTheme == "oled"
    private fun isIndigo(): Boolean = prefs.kbTheme == "indigo"
    private fun isForest(): Boolean = prefs.kbTheme == "forest"

    private fun bgColor(): Int = ContextCompat.getColor(
        this,
        when {
            isLight() -> R.color.kb_light_bg
            isOled() -> R.color.kb_oled_bg
            isIndigo() -> R.color.kb_indigo_bg
            isForest() -> R.color.kb_forest_bg
            else -> R.color.kb_dark_bg
        }
    )

    private fun barColor(): Int = ContextCompat.getColor(
        this,
        when {
            isLight() -> R.color.kb_light_bar
            isOled() -> R.color.kb_oled_bar
            isIndigo() -> R.color.kb_indigo_bar
            isForest() -> R.color.kb_forest_bar
            else -> R.color.kb_dark_bar
        }
    )

    private fun dividerColor(): Int = ContextCompat.getColor(
        this,
        when {
            isLight() -> R.color.kb_light_divider
            isOled() -> R.color.kb_oled_divider
            isIndigo() -> R.color.kb_indigo_divider
            isForest() -> R.color.kb_forest_divider
            else -> R.color.kb_dark_divider
        }
    )

    private fun spaceColor(): Int = ContextCompat.getColor(
        this,
        when {
            isLight() -> R.color.kb_light_space
            isOled() -> R.color.kb_oled_space
            isIndigo() -> R.color.kb_indigo_space
            isForest() -> R.color.kb_forest_space
            else -> R.color.kb_dark_space
        }
    )

    private fun cardColor(): Int = ContextCompat.getColor(
        this,
        when {
            isLight() -> R.color.kb_light_card
            isOled() -> R.color.kb_oled_card
            isIndigo() -> R.color.kb_indigo_card
            isForest() -> R.color.kb_forest_card
            else -> R.color.kb_dark_card
        }
    )

    private fun pressedKeyColor(): Int = ContextCompat.getColor(
        this,
        when {
            isLight() -> R.color.kb_light_key_pressed
            isOled() -> R.color.kb_oled_key_pressed
            isIndigo() -> R.color.kb_indigo_key_pressed
            isForest() -> R.color.kb_forest_key_pressed
            else -> R.color.kb_dark_key_pressed
        }
    )

    private fun textColor(): Int = ContextCompat.getColor(
        this,
        when {
            isLight() -> R.color.kb_light_text
            isOled() -> R.color.kb_oled_text
            isIndigo() -> R.color.kb_indigo_text
            isForest() -> R.color.kb_forest_text
            else -> R.color.kb_dark_text
        }
    )

    private fun hintColor(): Int = ContextCompat.getColor(
        this,
        when {
            isLight() -> R.color.kb_light_hint
            isOled() -> R.color.kb_oled_hint
            isIndigo() -> R.color.kb_indigo_hint
            isForest() -> R.color.kb_forest_hint
            else -> R.color.kb_dark_hint
        }
    )

    private fun accentColor(): Int = when (prefs.accentTheme) {
        "emerald" -> Color.parseColor(if (isLight()) "#059669" else "#34D399")
        "amber" -> Color.parseColor(if (isLight()) "#D97706" else "#F5B041")
        "mono" -> Color.parseColor(if (isLight()) "#1F2937" else "#E5E7EB")
        else -> ContextCompat.getColor(this, if (isLight()) R.color.kb_light_enter else R.color.kb_dark_enter)
    }

    private fun onAccentColor(): Int = when (prefs.accentTheme) {
        "amber" -> Color.parseColor("#1F1300")
        "mono" -> Color.parseColor(if (isLight()) "#FFFFFF" else "#111318")
        else -> Color.parseColor(if (isLight()) "#FFFFFF" else "#0D1D1B")
    }

    private fun subtleRimColor(): Int = if (isLight()) Color.argb(26, 26, 30, 38) else Color.argb(24, 255, 255, 255)

    private fun activeTabBg(): Int = when {
        isLight() -> Color.parseColor("#E6ECF4")
        isOled() -> Color.parseColor("#1C2029")
        else -> Color.parseColor("#282E38")
    }

    private fun keyHeightPx(): Int = when (prefs.keyHeightLevel) {
        0 -> dp(46)
        2 -> dp(56)
        else -> dp(51)
    }

    private fun extraBottomPaddingPx(): Int = when (prefs.bottomPaddingLevel) {
        1 -> dp(10)
        2 -> dp(20)
        else -> 0
    }

    private fun isWhatsApp(): Boolean =
        currentPackage == "com.whatsapp" || currentPackage == "com.whatsapp.w4b"

    private fun applyThemeAndLayout() {
        rootLayout.setBackgroundColor(bgColor())
        rootLayout.setPadding(0, 0, 0, dp(6) + extraBottomPaddingPx())
        toolbarLayout.setBackgroundColor(barColor())
        toolbarDivider.setBackgroundColor(dividerColor())
        cachedPressedKeyBg = roundedDrawable(pressedKeyColor(), 10f)
        cachedSpaceBg = roundedDrawable(spaceColor(), 11f, subtleRimColor())
        cachedSpacePressedBg = roundedDrawable(pressedKeyColor(), 10f)
        cachedEnterBg = roundedDrawable(accentColor(), 26f, Color.argb(40, 255, 255, 255))

        // Detach mainColumn cleanly before re-attaching inside oneHandRow
        (mainColumn.parent as? ViewGroup)?.removeView(mainColumn)
        oneHandRow.removeAllViews()

        val mode = prefs.oneHandMode
        if (mode == "left" || mode == "right") {
            val sideSpacer = buildOneHandExpandRail(isLeftSide = mode == "right")
            mainColumn.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.86f)
            if (mode == "left") {
                oneHandRow.addView(mainColumn)
                oneHandRow.addView(sideSpacer)
            } else {
                oneHandRow.addView(sideSpacer)
                oneHandRow.addView(mainColumn)
            }
        } else {
            mainColumn.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            oneHandRow.addView(mainColumn)
        }
    }

    private fun buildOneHandExpandRail(isLeftSide: Boolean): View {
        return FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.14f)
            val icon = ImageView(this@QuickReplyImeService).apply {
                setImageResource(R.drawable.ic_arrow_back)
                rotation = if (isLeftSide) 0f else 180f
                setColorFilter(hintColor())
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = roundedDrawable(spaceColor(), 16f)
                layoutParams = FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER)
                setOnClickListener {
                    haptic(it)
                    prefs.oneHandMode = "off"
                    applyThemeAndLayout()
                    renderToolbar()
                    renderContent()
                }
            }
            addView(icon)
        }
    }

    // ---------- Toolbar (with Smart Suggestions & OTP Auto-Chip) ----------
    private fun renderToolbar() {
        toolbarLayout.alpha = 0.72f
        toolbarLayout.removeAllViews()
        toolbarLayout.animate().alpha(1f).setDuration(95).start()

        // 0a. In-Chat Live Calculator pill (e.g. 450*3+250 -> = 1,600)
        val calc = activeCalc
        if (calc != null && panelMode == PanelMode.KEYS) {
            val ansChip = TextView(this).apply {
                text = "= ${calc.formatted}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(onAccentColor())
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(5), dp(16), dp(5))
                background = roundedDrawable(accentColor(), 16f)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(6) }
                setOnClickListener {
                    haptic(it)
                    currentInputConnection?.let { ic ->
                        ic.deleteSurroundingText(calc.expression.length, 0)
                        ic.commitText(calc.formatted, 1)
                    }
                    activeCalc = null
                    renderToolbar()
                }
            }
            val eqChip = TextView(this).apply {
                text = "Append = ${calc.formatted}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(textColor())
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(5), dp(12), dp(5))
                background = roundedDrawable(activeTabBg(), 16f)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30))
                setOnClickListener {
                    haptic(it)
                    currentInputConnection?.commitText(" = ${calc.formatted}", 1)
                    activeCalc = null
                    renderToolbar()
                }
            }
            toolbarLayout.addView(ansChip)
            toolbarLayout.addView(eqChip)
            return
        }

        // 0b. Auto LKR / Rs. Currency Formatter chips
        val curr = activeCurrency
        if (curr != null && panelMode == PanelMode.KEYS) {
            val (rawMatch, options) = curr
            options.forEachIndexed { idx, formatted ->
                val chip = TextView(this).apply {
                    text = formatted
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = if (idx == 0) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT
                    setTextColor(if (idx == 0) onAccentColor() else textColor())
                    gravity = Gravity.CENTER
                    setPadding(dp(14), dp(5), dp(14), dp(5))
                    background = roundedDrawable(if (idx == 0) accentColor() else activeTabBg(), 16f)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(6) }
                    setOnClickListener {
                        haptic(it)
                        currentInputConnection?.let { ic ->
                            ic.deleteSurroundingText(rawMatch.length, 0)
                            ic.commitText(formatted, 1)
                        }
                        activeCurrency = null
                        renderToolbar()
                    }
                }
                toolbarLayout.addView(chip)
            }
            return
        }

        // 0c. Smart @ Instant Triggers (@hi, @date, @time, @bank, @<reply>)
        val atTrig = activeAtTrigger
        if (atTrig != null && panelMode == PanelMode.KEYS) {
            val (token, items) = atTrig
            items.take(3).forEachIndexed { idx, (label, insertText) ->
                val chip = TextView(this).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    typeface = if (idx == 0) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT
                    setTextColor(if (idx == 0) onAccentColor() else textColor())
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(12), dp(5), dp(12), dp(5))
                    background = roundedDrawable(if (idx == 0) accentColor() else activeTabBg(), 16f)
                    layoutParams = LinearLayout.LayoutParams(0, dp(30), 1f).apply { marginEnd = dp(4) }
                    setOnClickListener {
                        haptic(it)
                        currentInputConnection?.let { ic ->
                            ic.deleteSurroundingText(token.length, 0)
                            ic.commitText(expandTemplateVariables(insertText), 1)
                        }
                        activeAtTrigger = null
                        renderToolbar()
                    }
                }
                toolbarLayout.addView(chip)
            }
            return
        }

        // 0d. One-Tap Undo pill right after a word-delete
        val undoText = lastDeletedForChip
        if (!undoText.isNullOrEmpty() && panelMode == PanelMode.KEYS && !showSuggestionsInBar) {
            val undoBtn = TextView(this).apply {
                text = "↩ Undo"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(onAccentColor())
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(5), dp(14), dp(5))
                background = roundedDrawable(accentColor(), 16f)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(8) }
                setOnClickListener {
                    haptic(it)
                    currentInputConnection?.commitText(undoText, 1)
                    if (undoStack.isNotEmpty()) undoStack.removeLast()
                    lastDeletedForChip = null
                    renderToolbar()
                }
            }
            val dismissBtn = TextView(this).apply {
                text = "×"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(hintColor())
                gravity = Gravity.CENTER
                setPadding(dp(10), 0, dp(10), 0)
                setOnClickListener {
                    lastDeletedForChip = null
                    renderToolbar()
                }
            }
            toolbarLayout.addView(undoBtn)
            toolbarLayout.addView(dismissBtn)
            return
        }

        // 1. Show OTP chip if freshly copied
        val otp = detectedOtp
        if (otp != null && panelMode == PanelMode.KEYS && !showSuggestionsInBar) {
            val dismissBtn = ImageView(this).apply {
                setImageResource(R.drawable.ic_arrow_back)
                setColorFilter(hintColor())
                setPadding(dp(6), dp(6), dp(6), dp(6))
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                setOnClickListener {
                    detectedOtp = null
                    renderToolbar()
                }
            }
            val otpPill = TextView(this).apply {
                text = "Paste $otp"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(onAccentColor())
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(6), dp(16), dp(6))
                background = roundedDrawable(accentColor(), 16f)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(30)
                ).apply { marginStart = dp(6) }
                setOnClickListener {
                    haptic(it)
                    currentInputConnection?.commitText(otp, 1)
                    detectedOtp = null
                    renderToolbar()
                }
            }
            toolbarLayout.addView(dismissBtn)
            toolbarLayout.addView(otpPill)
            return
        }

        // 2. Show live offline word suggestions while typing
        if (prefs.suggestionsEnabled && panelMode == PanelMode.KEYS && showSuggestionsInBar && currentSuggestions.isNotEmpty()) {
            val backBtn = ImageView(this).apply {
                setImageResource(R.drawable.ic_arrow_back)
                setColorFilter(hintColor())
                setPadding(dp(6), dp(6), dp(6), dp(6))
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                setOnClickListener {
                    haptic(it)
                    showSuggestionsInBar = false
                    renderToolbar()
                }
            }
            toolbarLayout.addView(backBtn)

            currentSuggestions.take(3).forEachIndexed { idx, word ->
                val chip = TextView(this).apply {
                    text = word
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    typeface = if (idx == 0) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT
                    setTextColor(if (idx == 0) accentColor() else textColor())
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f).apply {
                        marginStart = dp(2)
                        marginEnd = dp(2)
                    }
                    background = if (idx == 0) roundedDrawable(activeTabBg(), 8f) else null
                    setOnClickListener {
                        haptic(it)
                        applyWordSuggestion(word)
                    }
                }
                toolbarLayout.addView(chip)
            }
            return
        }

        // 3. Default sleek icon toolbar
        fun addLangTab(label: String, active: Boolean, onClick: () -> Unit) {
            val tv = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = if (label == "සිං" && sinhalaTypeface != null) sinhalaTypeface else if (active) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT
                setTextColor(if (active) textColor() else hintColor())
                gravity = Gravity.CENTER
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f).apply {
                    marginStart = dp(2)
                    marginEnd = dp(2)
                }
                background = if (active) roundedDrawable(activeTabBg(), 9f, subtleRimColor()) else null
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
                background = if (active) roundedDrawable(activeTabBg(), 9f, subtleRimColor()) else null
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
            shiftState = ShiftState.OFF
            panelMode = PanelMode.KEYS
            showSuggestionsInBar = false
            renderToolbar()
            renderContent()
        }

        addLangTab("සිං", panelMode == PanelMode.KEYS && kbMode == KbMode.SINHALA) {
            kbMode = KbMode.SINHALA
            prefs.lastLanguage = "si"
            shiftState = ShiftState.OFF
            panelMode = PanelMode.KEYS
            showSuggestionsInBar = false
            renderToolbar()
            renderContent()
        }

        addIconTab(
            R.drawable.ic_bolt,
            panelMode == PanelMode.QUICK_REPLY,
            if (panelMode == PanelMode.QUICK_REPLY) accentColor() else Color.parseColor("#F5B041")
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

    private fun extractOtp(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.length > 180) return null
        val lower = trimmed.lowercase(Locale.ROOT)
        val isPureCode = Regex("^\\d{4,8}$").matches(trimmed)
        if (isPureCode) return trimmed
        if (lower.contains("otp") || lower.contains("code") || lower.contains("verification") || lower.contains("pin")) {
            return Regex("\\b(\\d{4,8})\\b").find(trimmed)?.groupValues?.get(1)
        }
        return null
    }

    private fun getCurrentWordBeforeCursor(): String {
        val before = currentInputConnection?.getTextBeforeCursor(28, 0)?.toString() ?: return ""
        var i = before.length
        while (i > 0 && !before[i - 1].isWhitespace() && before[i - 1] !in ",.!?;:()[]{}\"'") {
            i--
        }
        return before.substring(i)
    }

    private fun updateSuggestionsFromCursor() {
        if (panelMode != PanelMode.KEYS) return
        val before = currentInputConnection?.getTextBeforeCursor(40, 0)?.toString() ?: ""

        // Live Calculator check
        val calc = SmartTools.detectCalculation(before)
        if (calc != null) {
            activeCalc = calc
            activeCurrency = null
            activeAtTrigger = null
            showSuggestionsInBar = false
            renderToolbar()
            return
        }
        activeCalc = null

        // Currency formatter check
        val curr = SmartTools.detectCurrency(before)
        if (curr != null) {
            activeCurrency = curr
            activeAtTrigger = null
            showSuggestionsInBar = false
            renderToolbar()
            return
        }
        activeCurrency = null

        // Smart @ trigger check
        val atMatch = Regex("(@[a-zA-Z0-9_]*)$").find(before)
        if (atMatch != null) {
            val token = atMatch.groupValues[1]
            val q = token.removePrefix("@").lowercase(Locale.ROOT)
            val options = mutableListOf<Pair<String, String>>()
            if (q.isEmpty() || "hi".startsWith(q)) options.add("@hi Greeting" to SmartTools.timeAwareGreeting())
            if (q.isEmpty() || "date".startsWith(q)) options.add("@date" to SmartTools.todayDate())
            if (q.isEmpty() || "time".startsWith(q)) options.add("@time" to SmartTools.currentTime())
            if (q.isNotEmpty()) {
                db.getAll(query = q, category = "All").take(3).forEach { qr ->
                    options.add(qr.title to qr.body)
                }
            }
            if (options.isNotEmpty()) {
                activeAtTrigger = token to options
                showSuggestionsInBar = false
                renderToolbar()
                return
            }
        }
        activeAtTrigger = null

        // Clear undo pill after user starts typing new text
        if (lastDeletedForChip != null && before.isNotEmpty()) {
            lastDeletedForChip = null
        }

        if (!prefs.suggestionsEnabled || (kbMode != KbMode.SINHALA && kbMode != KbMode.ENGLISH)) {
            if (showSuggestionsInBar) {
                showSuggestionsInBar = false
                renderToolbar()
            }
            return
        }
        val prefix = getCurrentWordBeforeCursor()
        if (prefix.isEmpty()) {
            currentSuggestions = emptyList()
            showSuggestionsInBar = false
            renderToolbar()
            return
        }
        val lang = if (kbMode == KbMode.SINHALA) "si" else "en"
        val results = predictor.suggest(prefix, lang, 3)
        currentSuggestions = results
        showSuggestionsInBar = results.isNotEmpty()
        renderToolbar()
    }

    private fun learnPreviousWordIfReady() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(32, 0)?.toString() ?: return
        var i = before.length
        while (i > 0 && !before[i - 1].isWhitespace() && before[i - 1] !in ",.!?;:()[]{}\"'") {
            i--
        }
        val word = before.substring(i)
        if (word.length >= 2) {
            val lang = if (word.any { it.code in 0x0D80..0x0DFF }) "si" else "en"
            predictor.learnWord(word, lang)
        }
    }

    private fun applyWordSuggestion(word: String) {
        val ic = currentInputConnection ?: return
        engine.reset()
        val prefix = getCurrentWordBeforeCursor()
        if (prefix.isNotEmpty()) {
            ic.deleteSurroundingText(prefix.length, 0)
        }
        ic.commitText("$word ", 1)
        val lang = if (word.any { it.code in 0x0D80..0x0DFF }) "si" else "en"
        predictor.learnWord(word, lang)
        currentSuggestions = emptyList()
        showSuggestionsInBar = false
        renderToolbar()
    }

    // ---------- Main Content ----------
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
        val isShiftedNow = shiftState != ShiftState.OFF
        val rows: List<List<String>> = when (kbMode) {
            KbMode.SINHALA -> if (isShiftedNow) WijesekeraLayout.sinhalaShift else WijesekeraLayout.sinhalaNormal
            KbMode.ENGLISH -> if (isShiftedNow) WijesekeraLayout.englishUpper else WijesekeraLayout.englishLower
            KbMode.SYMBOLS_1 -> WijesekeraLayout.symbolsPage1
            KbMode.SYMBOLS_2 -> WijesekeraLayout.symbolsPage2
        }

        val rowsWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        keyRowsWrapper = rowsWrap

        // Optional Top Number Row (1–0)
        if (prefs.numberRowEnabled && (kbMode == KbMode.SINHALA || kbMode == KbMode.ENGLISH)) {
            rowsWrap.addView(buildNumberRow())
        }

        // Row 1
        rowsWrap.addView(buildKeyRow(rows[0], kh, topGapDp = 2))

        // Row 2
        val row2 = buildKeyRow(rows[1], kh, topGapDp = 3)
        if (kbMode == KbMode.ENGLISH) {
            row2.setPadding(dp(16), 0, dp(16), 0)
        }
        rowsWrap.addView(row2)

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
            val shiftIcon = if (shiftState == ShiftState.LOCKED) R.drawable.ic_shift_lock else R.drawable.ic_shift
            row3.addView(buildActionIconKey(
                shiftIcon,
                1.35f,
                kh,
                active = shiftState != ShiftState.OFF
            ) {
                val now = System.currentTimeMillis()
                shiftState = when {
                    shiftState == ShiftState.LOCKED -> ShiftState.OFF
                    shiftState == ShiftState.ONCE && (now - lastShiftTapTime) < 350L -> ShiftState.LOCKED
                    shiftState == ShiftState.ONCE -> ShiftState.OFF
                    else -> ShiftState.ONCE
                }
                lastShiftTapTime = now
                renderContent()
            })
        }

        rows[2].forEach { label ->
            val hint = if (kbMode == KbMode.SINHALA && !isShiftedNow) {
                WijesekeraLayout.longPressHints[label]
            } else null
            row3.addView(buildCharKey(label, hint, 1f, kh))
        }

        row3.addView(buildBackspaceKey(1.35f, kh))
        rowsWrap.addView(row3)
        contentContainer.addView(rowsWrap)

        // Bottom Row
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
        bottomRow.addView(buildActionTextKey(symToggleLabel, 1.3f, kh - dp(4)) {
            kbMode = if (kbMode == KbMode.SYMBOLS_1 || kbMode == KbMode.SYMBOLS_2) {
                if (prefs.lastLanguage == "en") KbMode.ENGLISH else KbMode.SINHALA
            } else {
                KbMode.SYMBOLS_1
            }
            showSuggestionsInBar = false
            renderToolbar()
            renderContent()
        })

        bottomRow.addView(buildActionIconKey(R.drawable.ic_globe, 1.02f, kh - dp(4), active = false) {
            kbMode = if (kbMode == KbMode.SINHALA) {
                prefs.lastLanguage = "en"
                KbMode.ENGLISH
            } else {
                prefs.lastLanguage = "si"
                KbMode.SINHALA
            }
            shiftState = ShiftState.OFF
            showSuggestionsInBar = false
            renderToolbar()
            renderContent()
        })

        bottomRow.addView(buildCharKey(",", null, 0.72f, kh - dp(4), customLongPress = commaLongPressAlts))

        val spaceLabel = when (kbMode) {
            KbMode.SINHALA -> "සිංහල"
            KbMode.ENGLISH -> "English"
            else -> "space"
        }
        bottomRow.addView(buildSpaceKey(spaceLabel, 3.95f, kh - dp(8)))
        bottomRow.addView(buildCharKey(".", null, 0.72f, kh - dp(4), customLongPress = dotLongPressAlts))
        bottomRow.addView(buildEnterKey(1.36f, kh - dp(8)))

        contentContainer.addView(bottomRow)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildNumberRow(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(2)
            }
        }
        val digits = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
        digits.forEach { d ->
            val tv = TextView(this).apply {
                text = d
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                setTextColor(hintColor())
                gravity = Gravity.CENTER
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(0, dp(33), 1f)
            }
            tv.setOnTouchListener { v, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        v.background = roundedDrawable(pressedKeyColor(), 8f)
                        (v as TextView).setTextColor(textColor())
                        haptic(v)
                        false
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.background = null
                        (v as TextView).setTextColor(hintColor())
                        false
                    }
                    else -> false
                }
            }
            tv.setOnClickListener {
                currentInputConnection?.commitText(d, 1)
            }
            row.addView(tv)
        }
        return row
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
        val isShiftedNow = shiftState != ShiftState.OFF
        keys.forEach { label ->
            val hint = if (kbMode == KbMode.SINHALA && !isShiftedNow) {
                WijesekeraLayout.longPressHints[label]
            } else null
            row.addView(buildCharKey(label, hint, 1f, heightPx))
        }
        return row
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildCharKey(
        label: String,
        hint: String?,
        weight: Float,
        heightPx: Int,
        customLongPress: List<String>? = null
    ): View {
        val vecRes = if (kbMode == KbMode.SINHALA) sinhalaVectorMap[label] else null

        val container = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, heightPx, weight)
            background = null
        }

        if (vecRes != null) {
            val iv = ImageView(this).apply {
                setImageResource(vecRes)
                setColorFilter(textColor())
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = FrameLayout.LayoutParams(dp(23), dp(23), Gravity.CENTER)
            }
            container.addView(iv)
        } else {
            val tv = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (kbMode == KbMode.SINHALA) 19.5f else 20f)
                typeface = if (kbMode == KbMode.SINHALA && sinhalaTypeface != null) sinhalaTypeface else Typeface.create("sans-serif", Typeface.NORMAL)
                letterSpacing = if (kbMode == KbMode.SINHALA) 0f else 0.01f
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
                    alpha = 0.42f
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
                    alpha = 0.42f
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
                    v.background = cachedPressedKeyBg ?: roundedDrawable(pressedKeyColor(), 10f)
                    v.animate().scaleX(0.93f).scaleY(0.93f).setDuration(32).start()
                    haptic(v)
                    if (prefs.keyPreviewEnabled && label != "," && label != ".") {
                        showKeyPreview(v, label, vecRes)
                    }
                    false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.background = null
                    v.animate().scaleX(1f).scaleY(1f).setDuration(45).start()
                    handler.removeCallbacks(dismissPreviewRunnable)
                    handler.postDelayed(dismissPreviewRunnable, 55L)
                    false
                }
                else -> false
            }
        }

        container.setOnClickListener {
            currentInputConnection?.let { ic ->
                if (kbMode == KbMode.SINHALA) {
                    if (label in ",.") learnPreviousWordIfReady()
                    engine.commit(ic, label)
                    if (shiftState == ShiftState.ONCE) {
                        shiftState = ShiftState.OFF
                        renderContent()
                    }
                    updateSuggestionsFromCursor()
                } else {
                    if (label in ",.") learnPreviousWordIfReady()
                    ic.commitText(label, 1)
                    if (kbMode == KbMode.ENGLISH && shiftState == ShiftState.ONCE) {
                        shiftState = ShiftState.OFF
                        renderContent()
                    }
                    updateSuggestionsFromCursor()
                }
            }
        }

        val longAlts = customLongPress
            ?: if (kbMode == KbMode.SINHALA) WijesekeraLayout.longPressAlternatives[label] else null
        if (!longAlts.isNullOrEmpty()) {
            container.setOnLongClickListener { v ->
                handler.removeCallbacks(dismissPreviewRunnable)
                previewPopup?.dismiss()
                showLongPressPopup(v, longAlts)
                true
            }
        }

        return container
    }

    private fun showKeyPreview(anchor: View, label: String, vecRes: Int?) {
        try {
            handler.removeCallbacks(dismissPreviewRunnable)
            previewPopup?.dismiss()
            val bubbleW = dp(52)
            val bubbleH = dp(56)
            val frame = FrameLayout(this).apply {
                background = roundedDrawable(
                    cardColor(),
                    14f,
                    if (isLight()) Color.parseColor("#D5DCE6") else Color.parseColor("#394150")
                )
            }
            if (vecRes != null) {
                frame.addView(ImageView(this).apply {
                    setImageResource(vecRes)
                    setColorFilter(textColor())
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)
                })
            } else {
                frame.addView(TextView(this).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
                    typeface = if (kbMode == KbMode.SINHALA && sinhalaTypeface != null) sinhalaTypeface else Typeface.create("sans-serif", Typeface.NORMAL)
                    setTextColor(textColor())
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        Gravity.CENTER
                    )
                })
            }
            previewPopup = PopupWindow(frame, bubbleW, bubbleH, false).apply {
                elevation = 14f
                isTouchable = false
                val xOff = (anchor.width - bubbleW) / 2
                val yOff = -anchor.height - bubbleH - dp(4)
                showAsDropDown(anchor, xOff, yOff)
            }
        } catch (_: Exception) {
            // Ignore transient window detach
        }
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
                if (isLight()) Color.parseColor("#D0D7E2") else Color.parseColor("#3A4252")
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
                updateSuggestionsFromCursor()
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

    // ---------- Spacebar (Cursor Scrub + Double-Space Period) ----------
    @SuppressLint("ClickableViewAccessibility")
    private fun buildSpaceKey(label: String, weight: Float, heightPx: Int): View {
        val tv = TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = if (label == "සිංහල" && sinhalaTypeface != null) sinhalaTypeface else Typeface.create("sans-serif", Typeface.NORMAL)
            setTextColor(hintColor())
            gravity = Gravity.CENTER
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(0, heightPx, weight).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            background = cachedSpaceBg ?: roundedDrawable(spaceColor(), 11f, subtleRimColor())
        }

        var downX = 0f
        var lastStepX = 0f
        var scrubbing = false
        val stepPx = dp(18).toFloat()

        tv.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    lastStepX = event.x
                    scrubbing = false
                    v.background = cachedPressedKeyBg ?: roundedDrawable(pressedKeyColor(), 10f)
                    haptic(v)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dxTotal = event.x - downX
                    if (!scrubbing && abs(dxTotal) > dp(14)) {
                        scrubbing = true
                        keyRowsWrapper?.animate()?.alpha(0.28f)?.setDuration(90)?.start()
                        tv.text = "◀   Trackpad   ▶"
                        tv.setTextColor(accentColor())
                    }
                    if (scrubbing) {
                        val delta = event.x - lastStepX
                        if (abs(delta) >= stepPx) {
                            val steps = (delta / stepPx).toInt()
                            val keyCode = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                            repeat(abs(steps)) {
                                currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                                currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
                            }
                            lastStepX += steps * stepPx
                            haptic(v)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.background = cachedSpaceBg ?: roundedDrawable(spaceColor(), 10f)
                    if (scrubbing) {
                        keyRowsWrapper?.animate()?.alpha(1f)?.setDuration(100)?.start()
                        tv.text = label
                        tv.setTextColor(hintColor())
                    } else if (event.action == MotionEvent.ACTION_UP) {
                        handleSpaceTap()
                    }
                    scrubbing = false
                    true
                }
                else -> false
            }
        }
        return tv
    }

    private fun handleSpaceTap() {
        val ic = currentInputConnection ?: return
        val now = System.currentTimeMillis()
        if (prefs.doubleSpacePeriod && (now - lastSpaceTapTime) < 360L) {
            val before = ic.getTextBeforeCursor(2, 0)?.toString() ?: ""
            if (before.length == 2 && before[1] == ' ' && !before[0].isWhitespace() && before[0] != '.') {
                ic.deleteSurroundingText(1, 0)
                ic.commitText(". ", 1)
                lastSpaceTapTime = 0L
                updateSuggestionsFromCursor()
                return
            }
        }
        learnPreviousWordIfReady()
        ic.commitText(" ", 1)
        if (prefs.smartAutoCap && kbMode == KbMode.ENGLISH && shiftState == ShiftState.OFF) {
            val prev = ic.getTextBeforeCursor(3, 0)?.toString() ?: ""
            if (prev.endsWith(". ") || prev.endsWith("? ") || prev.endsWith("! ")) {
                shiftState = ShiftState.ONCE
                renderContent()
            }
        }
        lastSpaceTapTime = now
        updateSuggestionsFromCursor()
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
                    v.background = cachedPressedKeyBg ?: roundedDrawable(pressedKeyColor(), 10f)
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
        val defaultBg = if (active) Color.argb(38, Color.red(accentColor()), Color.green(accentColor()), Color.blue(accentColor())) else Color.TRANSPARENT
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
                    v.background = cachedPressedKeyBg ?: roundedDrawable(pressedKeyColor(), 10f)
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

    // ---------- Backspace (Repeat + Swipe-Left Delete Word) ----------
    @SuppressLint("ClickableViewAccessibility")
    private fun buildBackspaceKey(weight: Float, heightPx: Int): View {
        val iv = ImageView(this).apply {
            setImageResource(R.drawable.ic_backspace)
            setColorFilter(textColor())
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(11), dp(11), dp(11), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, heightPx, weight).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            }
            background = null
        }

        var downX = 0f
        var swipeMode = false
        var selectedWordCount = 0
        var anchorSelEnd = -1
        var beforeSnapshot = ""

        iv.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    swipeMode = false
                    selectedWordCount = 0
                    anchorSelEnd = -1
                    beforeSnapshot = ""
                    v.background = cachedPressedKeyBg ?: roundedDrawable(pressedKeyColor(), 10f)
                    haptic(v)
                    isBackspaceHeld = true
                    handler.postDelayed(repeatBackspaceRunnable, 340L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - downX
                    if (!swipeMode && dx < -dp(20)) {
                        swipeMode = true
                        isBackspaceHeld = false
                        handler.removeCallbacks(repeatBackspaceRunnable)
                        val ic = currentInputConnection
                        if (ic != null) {
                            val ext = try { ic.getExtractedText(ExtractedTextRequest(), 0) } catch (_: Exception) { null }
                            if (ext != null && ext.text != null) {
                                anchorSelEnd = (ext.startOffset + ext.selectionEnd).coerceAtLeast(0)
                                beforeSnapshot = ext.text.subSequence(0, ext.selectionEnd.coerceIn(0, ext.text.length)).toString()
                            }
                        }
                        v.background = roundedDrawable(Color.argb(65, 255, 90, 103), 10f)
                        (v as ImageView).setColorFilter(Color.parseColor("#FF5A67"))
                    }
                    if (swipeMode) {
                        val targetWords = ((-dx - dp(12)) / dp(28)).toInt().coerceAtLeast(0)
                        if (targetWords != selectedWordCount) {
                            selectedWordCount = targetWords
                            val ic = currentInputConnection
                            if (ic != null && anchorSelEnd >= 0) {
                                var pos = beforeSnapshot.length
                                repeat(selectedWordCount) {
                                    while (pos > 0 && beforeSnapshot[pos - 1].isWhitespace()) pos--
                                    while (pos > 0 && !beforeSnapshot[pos - 1].isWhitespace()) pos--
                                }
                                val startAbs = (anchorSelEnd - (beforeSnapshot.length - pos)).coerceAtLeast(0)
                                ic.setSelection(startAbs, anchorSelEnd)
                            }
                            haptic(v)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.background = null
                    (v as ImageView).setColorFilter(textColor())
                    isBackspaceHeld = false
                    handler.removeCallbacks(repeatBackspaceRunnable)
                    val ic = currentInputConnection
                    if (ic != null) {
                        if (swipeMode) {
                            if (event.action == MotionEvent.ACTION_UP && selectedWordCount > 0) {
                                val sel = ic.getSelectedText(0)?.toString()
                                if (!sel.isNullOrEmpty()) {
                                    undoStack.addLast(sel)
                                    if (undoStack.size > 12) undoStack.removeFirst()
                                    lastDeletedForChip = sel
                                    ic.commitText("", 1)
                                } else {
                                    val snap = ic.getTextBeforeCursor(40, 0)?.toString().orEmpty()
                                    if (snap.isNotEmpty()) {
                                        lastDeletedForChip = snap.takeLast(24)
                                    }
                                    repeat(selectedWordCount) { engine.deleteWord(ic) }
                                }
                            } else if (anchorSelEnd >= 0) {
                                ic.setSelection(anchorSelEnd, anchorSelEnd)
                            }
                        } else if (event.action == MotionEvent.ACTION_UP) {
                            engine.backspace(ic)
                        }
                        updateSuggestionsFromCursor()
                    }
                    swipeMode = false
                    selectedWordCount = 0
                    true
                }
                else -> false
            }
        }
        return iv
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildEnterKey(weight: Float, heightPx: Int): View {
        val iv = ImageView(this).apply {
            setImageResource(R.drawable.ic_enter)
            setColorFilter(onAccentColor())
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, heightPx, weight).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            background = cachedEnterBg ?: roundedDrawable(accentColor(), 26f)
        }
        iv.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.alpha = 0.82f
                    v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(40).start()
                    haptic(v)
                    false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.alpha = 1f
                    v.animate().scaleX(1f).scaleY(1f).setDuration(45).start()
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
        learnPreviousWordIfReady()
        engine.reset()
        val action = currentInputEditorInfo?.imeOptions ?: 0
        val actionId = action and EditorInfo.IME_MASK_ACTION
        if (isWhatsApp() || actionId == EditorInfo.IME_ACTION_NONE || actionId == EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        } else {
            ic.performEditorAction(actionId)
        }
        currentSuggestions = emptyList()
        showSuggestionsInBar = false
        renderToolbar()
    }

    // ---------- Quick Reply Panel v2 (Dynamic {date} / {time}) ----------
    private fun expandTemplateVariables(text: String): String {
        val now = Date()
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(now)
        val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        return text
            .replace("{date}", dateStr)
            .replace("{time}", timeStr)
    }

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
                setTextColor(if (selected) onAccentColor() else textColor())
                setPadding(dp(12), dp(5), dp(12), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                background = roundedDrawable(if (selected) accentColor() else spaceColor(), 18f)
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
                "Tap any reply to insert  •  Supports {date} & {time}"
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
                        if (item.isPinned) Color.argb(120, Color.red(accentColor()), Color.green(accentColor()), Color.blue(accentColor())) else Color.TRANSPARENT
                    )
                    setOnClickListener {
                        haptic(it)
                        currentInputConnection?.let { ic ->
                            val finalBody = expandTemplateVariables(item.body)
                            ic.commitText(finalBody, 1)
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
            text = if (prefs.ghostClipboardEnabled) "Ghost Clipboard (60m auto-clear)" else "Recent Clipboard"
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
                detectedOtp = null
                renderToolbar()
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

    // ---------- Rich Categorized Emoji Panel (330+ Emojis + Recents) ----------
    private fun renderEmojiPanel() {
        val panelHeight = (keyHeightPx() * 4) + dp(12)

        val tabRowOuter = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(38)
            )
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        val tabScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val tabs = mutableListOf(Triple("recents", "🕒", prefs.getRecentEmojis()))
        EmojiData.categories.forEach { cat ->
            tabs.add(Triple(cat.id, cat.icon, cat.emojis))
        }

        if (activeEmojiTab == "recents" && tabs[0].third.isEmpty()) {
            activeEmojiTab = "smileys"
        }

        tabs.forEach { (id, icon, _) ->
            val selected = activeEmojiTab == id
            val tabBtn = TextView(this).apply {
                text = icon
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                gravity = Gravity.CENTER
                alpha = if (selected) 1f else 0.55f
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(32)).apply {
                    marginStart = dp(1)
                    marginEnd = dp(1)
                }
                background = roundedDrawable(if (selected) activeTabBg() else Color.TRANSPARENT, 8f)
                setOnClickListener {
                    haptic(it)
                    activeEmojiTab = id
                    renderContent()
                }
            }
            tabBar.addView(tabBtn)
        }

        // Backspace shortcut inside emoji tab bar for ultra-fast editing
        val bsBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_backspace)
            setColorFilter(hintColor())
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(32))
            setOnClickListener {
                haptic(it)
                currentInputConnection?.let { ic -> engine.backspace(ic) }
            }
        }
        tabScroll.addView(tabBar)
        tabRowOuter.addView(tabScroll)
        tabRowOuter.addView(bsBtn)

        contentContainer.addView(tabRowOuter)

        val selectedList = tabs.firstOrNull { it.first == activeEmojiTab }?.third.orEmpty()
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                panelHeight - dp(38)
            )
        }
        val grid = GridLayout(this).apply {
            columnCount = 8
            setPadding(dp(4), dp(4), dp(4), dp(8))
        }
        selectedList.forEach { emoji ->
            val tv = TextView(this).apply {
                text = emoji
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                gravity = Gravity.CENTER
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = dp(44)
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                }
                setOnClickListener {
                    haptic(it)
                    currentInputConnection?.commitText(emoji, 1)
                    prefs.pushRecentEmoji(emoji)
                }
            }
            grid.addView(tv)
        }
        scroll.addView(grid)
        contentContainer.addView(scroll)
    }

    private fun haptic(view: View) {
        val level = prefs.hapticLevel
        if (level <= 0) return
        val durationMs = when (level) {
            1 -> 6L
            2 -> 12L
            else -> 18L
        }
        val vib = vibrator
        if (vib != null && vib.hasVibrator() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                vib.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
                return
            } catch (_: Exception) {
            }
        }
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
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
