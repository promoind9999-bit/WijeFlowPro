package com.wijeflow.pro.keyboard

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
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
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.wijeflow.pro.R
import com.wijeflow.pro.data.AppPrefs
import com.wijeflow.pro.data.ClipboardDatabase
import com.wijeflow.pro.data.QuickReply
import com.wijeflow.pro.data.QuickReplyDatabase
import com.wijeflow.pro.ui.MainActivity
import java.io.File
import java.util.Locale
import kotlin.math.abs

class QuickReplyImeService : InputMethodService(), DbordKeyboardView.Listener {

    private enum class KbMode { SINHALA, ENGLISH, SYMBOLS_1, SYMBOLS_2 }
    private enum class PanelMode { KEYS, QUICK_REPLY, CLIPBOARD, EMOJI }
    private enum class ShiftState { OFF, ONCE, LOCKED }

    private lateinit var prefs: AppPrefs
    private lateinit var db: QuickReplyDatabase
    private lateinit var clipDb: ClipboardDatabase
    private lateinit var predictor: WordPredictor
    private val engine = WijesekeraEngine()
    private val handler = Handler(Looper.getMainLooper())

    private var kbMode = KbMode.SINHALA
    private var panelMode = PanelMode.KEYS
    private var shiftState = ShiftState.OFF
    private var currentPackage = ""
    private var activeQuickCategory = "All"
    private var activeEmojiTab = "smileys"
    private var emojiFilterOpen = false
    private var activeEmojiFilter: String? = null
    private var cachedQuickReplies: List<QuickReply> = emptyList()

    // Toolbar dynamic state
    private var currentSuggestions: List<String> = emptyList()
    private var detectedOtp: String? = null
    private var showSuggestionsInBar = false
    private val undoStack = ArrayDeque<String>()
    private var lastDeletedForChip: String? = null
    private var activeCalc: SmartTools.CalcResult? = null
    private var activeCurrency: Pair<String, List<String>>? = null
    private var activeAtTrigger: Pair<String, List<Pair<String, String>>>? = null

    // Double-tap tracking
    private var lastSpaceTapTime = 0L
    private var lastShiftTapTime = 0L

    // Theme & cached resources
    private lateinit var palette: KeyboardPalette
    private var sinhalaTypeface: Typeface? = null
    private val sansTypeface: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private val sansMediumTypeface: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    // Cached gallery background bitmap state (never re-decodes on typing)
    private var cachedBgBitmap: Bitmap? = null
    private var cachedBgVersion = -1L
    private var cachedBgBlur = false
    private var hasBgImageActive = false

    // Pre-built VibrationEffect instances (API 26+) to eliminate per-tap allocations
    private var vibrator: Vibrator? = null
    private var vibEffects: Array<VibrationEffect?> = arrayOfNulls(4)

    // Persistent root views (kept alive across onStartInputView for instant open)
    private lateinit var bgRoot: FrameLayout
    private lateinit var bgImageView: ImageView
    private lateinit var bgScrimView: View
    private lateinit var rootLayout: LinearLayout
    private lateinit var topHairline: View
    private lateinit var oneHandRow: LinearLayout
    private lateinit var mainColumn: LinearLayout
    private lateinit var toolbarHost: FrameLayout
    private lateinit var defaultToolbarRow: LinearLayout
    private lateinit var chipToolbarRow: LinearLayout
    private lateinit var toolbarDivider: View
    private lateinit var contentHost: FrameLayout
    private lateinit var keyboardView: DbordKeyboardView
    private var secondaryPanelView: LinearLayout? = null
    private var emojiAdapter: EmojiGridAdapter? = null

    // Persistent default toolbar tab views (updated in-place, zero removeAllViews thrash)
    private lateinit var tabEn: TextView
    private lateinit var tabSi: TextView
    private lateinit var tabQuick: ImageView
    private lateinit var tabClip: ImageView
    private lateinit var tabEmoji: ImageView
    private lateinit var tabSettings: ImageView
    private var lastChipBarMode = ""

    // Single reusable key preview PopupWindow (zero per-keystroke allocations)
    private var previewPopup: PopupWindow? = null
    private var previewContainer: FrameLayout? = null
    private var previewImage: ImageView? = null
    private var previewText: TextView? = null
    private val dismissPreviewRunnable = Runnable {
        try {
            if (previewPopup?.isShowing == true) previewPopup?.dismiss()
        } catch (_: Exception) {
        }
    }

    // Long-press popup with slide-to-select support
    private var popupWindow: PopupWindow? = null
    private var popupItemViews: List<Pair<View, String>> = emptyList()
    private var highlightedPopupIdx = -1
    private val popupLoc = IntArray(2)

    // Backspace swipe-delete snapshot state
    private var bsAnchorSelEnd = -1
    private var bsBeforeSnapshot = ""

    private var clipboardManager: ClipboardManager? = null
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        val text = readLatestClipboardText()
        if (!text.isNullOrBlank()) {
            clipDb.pushCopy(text, prefs.ghostClipboardEnabled)
            detectedOtp = extractOtp(text)
            if (::toolbarHost.isInitialized) renderToolbar()
            if (panelMode == PanelMode.CLIPBOARD && ::contentHost.isInitialized) renderSecondaryPanel()
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = AppPrefs(this)
        db = QuickReplyDatabase(this)
        clipDb = ClipboardDatabase(this)
        clipDb.migrateFromPrefsIfNeeded(prefs)
        predictor = WordPredictor(this)
        sinhalaTypeface = KeyboardTheme.loadSinhalaTypeface(this)
        palette = KeyboardTheme.resolve(this, prefs.kbTheme, prefs.accentTheme)
        initVibrator()
        refreshQuickReplyCache()

        kbMode = if (prefs.lastLanguage == "en") KbMode.ENGLISH else KbMode.SINHALA
        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboardManager?.addPrimaryClipChangedListener(clipListener)
        if (prefs.getRecentEmojis().isNotEmpty()) {
            activeEmojiTab = "recents"
        }
    }

    private fun initVibrator() {
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibEffects[1] = VibrationEffect.createOneShot(6L, VibrationEffect.DEFAULT_AMPLITUDE)
            vibEffects[2] = VibrationEffect.createOneShot(12L, VibrationEffect.DEFAULT_AMPLITUDE)
            vibEffects[3] = VibrationEffect.createOneShot(18L, VibrationEffect.DEFAULT_AMPLITUDE)
        }
    }

    override fun onDestroy() {
        clipboardManager?.removePrimaryClipChangedListener(clipListener)
        handler.removeCallbacksAndMessages(null)
        dismissPopups()
        cachedBgBitmap?.recycle()
        cachedBgBitmap = null
        if (::db.isInitialized) db.close()
        if (::clipDb.isInitialized) clipDb.close()
        if (::predictor.isInitialized) predictor.close()
        super.onDestroy()
    }

    private fun dismissPopups() {
        try {
            popupWindow?.dismiss()
        } catch (_: Exception) {
        }
        try {
            previewPopup?.dismiss()
        } catch (_: Exception) {
        }
        popupItemViews = emptyList()
        highlightedPopupIdx = -1
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        currentPackage = info?.packageName ?: ""
        engine.reset()
        dismissPopups()
        if (::keyboardView.isInitialized) keyboardView.cancelGestures()

        panelMode = PanelMode.KEYS
        showSuggestionsInBar = false
        currentSuggestions = emptyList()
        activeCalc = null
        activeCurrency = null
        activeAtTrigger = null
        lastDeletedForChip = null
        lastChipBarMode = ""
        kbMode = if (prefs.lastLanguage == "en") KbMode.ENGLISH else KbMode.SINHALA
        refreshQuickReplyCache()

        val latestClip = readLatestClipboardText()
        detectedOtp = if (!latestClip.isNullOrBlank()) extractOtp(latestClip) else null

        if (::rootLayout.isInitialized) {
            applyThemeAndLayout()
            renderToolbar()
            showActiveContent()
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        dismissPopups()
        if (::keyboardView.isInitialized) keyboardView.cancelGestures()
        super.onFinishInputView(finishingInput)
    }

    override fun onCreateInputView(): View {
        bgRoot = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        bgImageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
        }

        bgScrimView = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
        }

        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }

        topHairline = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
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

        // Toolbar with persistent default tab bar + swappable chip bar (zero thrash)
        toolbarHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(39)
            )
        }

        defaultToolbarRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(6), dp(5), dp(6), 0)
        }
        buildDefaultToolbarTabs()

        chipToolbarRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(8), dp(4), dp(8), dp(4))
            visibility = View.GONE
        }

        toolbarHost.addView(defaultToolbarRow)
        toolbarHost.addView(chipToolbarRow)

        toolbarDivider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                1
            )
        }

        contentHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // Unified multi-touch Canvas keyboard View — kept alive for instant open!
        keyboardView = DbordKeyboardView(this).apply {
            listener = this@QuickReplyImeService
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }
        contentHost.addView(keyboardView)

        mainColumn.addView(toolbarHost)
        mainColumn.addView(toolbarDivider)
        mainColumn.addView(contentHost)

        rootLayout.addView(topHairline)
        rootLayout.addView(oneHandRow)

        bgRoot.addView(bgImageView)
        bgRoot.addView(bgScrimView)
        bgRoot.addView(rootLayout)

        initReusablePreviewPopup()
        applyThemeAndLayout()
        renderToolbar()
        showActiveContent()
        return bgRoot
    }

    private fun buildDefaultToolbarTabs() {
        fun makeTextTab(label: String, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = if (label == "සිං" && sinhalaTypeface != null) sinhalaTypeface else sansMediumTypeface
                gravity = Gravity.CENTER
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    marginStart = dp(2)
                    marginEnd = dp(2)
                }
                setOnClickListener {
                    haptic(it)
                    onClick()
                }
            }
        }

        fun makeIconTab(iconRes: Int, onClick: () -> Unit): ImageView {
            return ImageView(this).apply {
                setImageResource(iconRes)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(7), dp(7), dp(7), dp(7))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    marginStart = dp(2)
                    marginEnd = dp(2)
                }
                setOnClickListener {
                    haptic(it)
                    onClick()
                }
            }
        }

        tabEn = makeTextTab("En") {
            kbMode = KbMode.ENGLISH
            prefs.lastLanguage = "en"
            shiftState = ShiftState.OFF
            panelMode = PanelMode.KEYS
            showSuggestionsInBar = false
            renderToolbar()
            showActiveContent()
        }
        tabSi = makeTextTab("සිං") {
            kbMode = KbMode.SINHALA
            prefs.lastLanguage = "si"
            shiftState = ShiftState.OFF
            panelMode = PanelMode.KEYS
            showSuggestionsInBar = false
            renderToolbar()
            showActiveContent()
        }
        tabQuick = makeIconTab(R.drawable.ic_bolt) {
            panelMode = if (panelMode == PanelMode.QUICK_REPLY) PanelMode.KEYS else PanelMode.QUICK_REPLY
            if (panelMode == PanelMode.QUICK_REPLY) refreshQuickReplyCache()
            renderToolbar()
            showActiveContent()
        }
        tabClip = makeIconTab(R.drawable.ic_clipboard) {
            panelMode = if (panelMode == PanelMode.CLIPBOARD) PanelMode.KEYS else PanelMode.CLIPBOARD
            renderToolbar()
            showActiveContent()
        }
        tabEmoji = makeIconTab(R.drawable.ic_emoji) {
            panelMode = if (panelMode == PanelMode.EMOJI) PanelMode.KEYS else PanelMode.EMOJI
            renderToolbar()
            showActiveContent()
        }
        tabSettings = makeIconTab(R.drawable.ic_settings) {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        }

        defaultToolbarRow.addView(tabEn)
        defaultToolbarRow.addView(tabSi)
        defaultToolbarRow.addView(tabQuick)
        defaultToolbarRow.addView(tabClip)
        defaultToolbarRow.addView(tabEmoji)
        defaultToolbarRow.addView(tabSettings)
    }

    private fun refreshQuickReplyCache() {
        cachedQuickReplies = try {
            db.getAll()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun readLatestClipboardText(): String? {
        return try {
            val clip = clipboardManager?.primaryClip
            if (clip != null && clip.itemCount > 0) clip.getItemAt(0)?.text?.toString() else null
        } catch (_: Exception) {
            null
        }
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
        palette = KeyboardTheme.resolve(this, prefs.kbTheme, prefs.accentTheme)
        val path = prefs.bgImagePath
        val bgExists = path.isNotBlank() && File(path).exists()

        if (bgExists) {
            if (cachedBgVersion != prefs.bgVersion || cachedBgBlur != prefs.bgBlurEnabled || cachedBgBitmap == null) {
                cachedBgBitmap?.recycle()
                cachedBgBitmap = BgImageHelper.loadBitmap(prefs)
                cachedBgVersion = prefs.bgVersion
                cachedBgBlur = prefs.bgBlurEnabled
            }
            val bmp = cachedBgBitmap
            if (bmp != null) {
                hasBgImageActive = true
                bgImageView.setImageBitmap(bmp)
                bgImageView.visibility = View.VISIBLE
                val dimAlpha = (prefs.bgDimOpacity * 255) / 100
                val scrimColor = if (palette.isLight) Color.argb(dimAlpha, 245, 247, 250) else Color.argb(dimAlpha, 0, 0, 0)
                bgScrimView.setBackgroundColor(scrimColor)
                bgScrimView.visibility = View.VISIBLE
                bgRoot.setBackgroundColor(palette.bg)
                rootLayout.setBackgroundColor(Color.TRANSPARENT)
                toolbarHost.setBackgroundColor(
                    if (palette.isLight) Color.argb(120, 255, 255, 255) else Color.argb(95, 0, 0, 0)
                )
                toolbarDivider.setBackgroundColor(Color.TRANSPARENT)
            } else {
                applySolidBgTheme()
            }
        } else {
            applySolidBgTheme()
        }

        rootLayout.setPadding(0, 0, 0, dp(6) + extraBottomPaddingPx())
        topHairline.setBackgroundColor(if (palette.isLight) Color.argb(24, 0, 0, 0) else Color.argb(18, 255, 255, 255))

        // Refresh reusable key preview theme
        previewContainer?.background = roundedDrawable(
            palette.card,
            14f,
            if (palette.isLight) Color.parseColor("#D5DCE6") else Color.parseColor("#3E4A52")
        )
        previewImage?.setColorFilter(palette.text)
        previewText?.setTextColor(palette.text)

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

        syncKeyboardConfig()
    }

    private fun applySolidBgTheme() {
        hasBgImageActive = false
        cachedBgBitmap?.recycle()
        cachedBgBitmap = null
        cachedBgVersion = -1L
        bgImageView.setImageDrawable(null)
        bgImageView.visibility = View.GONE
        bgScrimView.visibility = View.GONE
        bgRoot.setBackgroundColor(palette.bg)
        rootLayout.setBackgroundColor(palette.bg)
        toolbarHost.setBackgroundColor(palette.bar)
        toolbarDivider.setBackgroundColor(palette.divider)
    }

    private fun syncKeyboardConfig() {
        if (!::keyboardView.isInitialized) return
        keyboardView.configure(
            newPalette = palette,
            sinhala = kbMode == KbMode.SINHALA,
            english = kbMode == KbMode.ENGLISH,
            symbols1 = kbMode == KbMode.SYMBOLS_1,
            symbols2 = kbMode == KbMode.SYMBOLS_2,
            shifted = shiftState != ShiftState.OFF,
            capsLocked = shiftState == ShiftState.LOCKED,
            numberRow = prefs.numberRowEnabled,
            keyHeight = keyHeightPx(),
            previewEnabled = prefs.keyPreviewEnabled,
            bgImageActive = hasBgImageActive
        )
    }

    private fun buildOneHandExpandRail(isLeftSide: Boolean): View {
        return FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.14f)
            val icon = ImageView(this@QuickReplyImeService).apply {
                setImageResource(R.drawable.ic_arrow_back)
                rotation = if (isLeftSide) 0f else 180f
                setColorFilter(palette.hint)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = roundedDrawable(palette.space, 16f)
                layoutParams = FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER)
                setOnClickListener {
                    haptic(it)
                    prefs.oneHandMode = "off"
                    applyThemeAndLayout()
                    renderToolbar()
                    showActiveContent()
                }
            }
            addView(icon)
        }
    }

    // ---------- Toolbar (Seamless Active Tabs + Zero-Thrash Chip Bar) ----------
    private fun activeTabDrawable(): GradientDrawable {
        val r = dp(9).toFloat()
        val tabColor = if (hasBgImageActive) {
            Color.argb(120, Color.red(palette.activeTabBg), Color.green(palette.activeTabBg), Color.blue(palette.activeTabBg))
        } else {
            palette.activeTabBg
        }
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(tabColor)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
    }

    private fun updateDefaultToolbarTabStyles() {
        val enActive = panelMode == PanelMode.KEYS && kbMode == KbMode.ENGLISH
        val siActive = panelMode == PanelMode.KEYS && kbMode == KbMode.SINHALA
        val qrActive = panelMode == PanelMode.QUICK_REPLY
        val clipActive = panelMode == PanelMode.CLIPBOARD
        val emojiActive = panelMode == PanelMode.EMOJI

        tabEn.setTextColor(if (enActive) palette.text else palette.hint)
        tabEn.background = if (enActive) activeTabDrawable() else null

        tabSi.setTextColor(if (siActive) palette.text else palette.hint)
        tabSi.background = if (siActive) activeTabDrawable() else null

        tabQuick.setColorFilter(if (qrActive) palette.accent else palette.hint)
        tabQuick.background = if (qrActive) activeTabDrawable() else null

        tabClip.setColorFilter(if (clipActive) palette.accent else palette.hint)
        tabClip.background = if (clipActive) activeTabDrawable() else null

        tabEmoji.setColorFilter(if (emojiActive) palette.accent else palette.hint)
        tabEmoji.background = if (emojiActive) activeTabDrawable() else null

        tabSettings.setColorFilter(palette.hint)
        tabSettings.background = null
    }

    private fun renderToolbar() {
        val calc = activeCalc
        val curr = activeCurrency
        val atTrig = activeAtTrigger
        val undoText = lastDeletedForChip
        val otp = detectedOtp

        val desiredMode = when {
            calc != null && panelMode == PanelMode.KEYS -> "calc:${calc.expression}=${calc.formatted}"
            curr != null && panelMode == PanelMode.KEYS -> "curr:${curr.first}"
            atTrig != null && panelMode == PanelMode.KEYS -> "at:${atTrig.first}:${atTrig.second.size}"
            !undoText.isNullOrEmpty() && panelMode == PanelMode.KEYS && !showSuggestionsInBar -> "undo:$undoText"
            otp != null && panelMode == PanelMode.KEYS && !showSuggestionsInBar -> "otp:$otp"
            prefs.suggestionsEnabled && panelMode == PanelMode.KEYS && showSuggestionsInBar && currentSuggestions.isNotEmpty() ->
                "sug:${currentSuggestions.joinToString("|")}"
            else -> "default"
        }

        if (desiredMode == "default") {
            updateDefaultToolbarTabStyles()
            chipToolbarRow.visibility = View.GONE
            defaultToolbarRow.visibility = View.VISIBLE
            lastChipBarMode = "default"
            return
        }

        if (desiredMode == lastChipBarMode && chipToolbarRow.visibility == View.VISIBLE) {
            return
        }

        val transitioningFromDefault = lastChipBarMode == "default" || lastChipBarMode.isEmpty()
        lastChipBarMode = desiredMode
        chipToolbarRow.removeAllViews()
        defaultToolbarRow.visibility = View.GONE
        chipToolbarRow.visibility = View.VISIBLE
        if (transitioningFromDefault) {
            chipToolbarRow.alpha = 0.78f
            chipToolbarRow.animate().alpha(1f).setDuration(90).start()
        }

        when {
            calc != null && panelMode == PanelMode.KEYS -> {
                chipToolbarRow.addView(buildToolbarPill("= ${calc.formatted}", primary = true) {
                    currentInputConnection?.let { ic ->
                        ic.deleteSurroundingText(calc.expression.length, 0)
                        ic.commitText(calc.formatted, 1)
                    }
                    activeCalc = null
                    renderToolbar()
                })
                chipToolbarRow.addView(buildToolbarPill("Append = ${calc.formatted}", primary = false) {
                    currentInputConnection?.commitText(" = ${calc.formatted}", 1)
                    activeCalc = null
                    renderToolbar()
                })
            }
            curr != null && panelMode == PanelMode.KEYS -> {
                val (rawMatch, options) = curr
                options.forEachIndexed { idx, formatted ->
                    chipToolbarRow.addView(buildToolbarPill(formatted, primary = idx == 0) {
                        currentInputConnection?.let { ic ->
                            ic.deleteSurroundingText(rawMatch.length, 0)
                            ic.commitText(formatted, 1)
                        }
                        activeCurrency = null
                        renderToolbar()
                    })
                }
            }
            atTrig != null && panelMode == PanelMode.KEYS -> {
                val (token, items) = atTrig
                items.take(3).forEachIndexed { idx, (label, insertText) ->
                    val chip = buildToolbarPill(label, primary = idx == 0) {
                        currentInputConnection?.let { ic ->
                            ic.deleteSurroundingText(token.length, 0)
                            ic.commitText(expandTemplateVariables(insertText), 1)
                        }
                        activeAtTrigger = null
                        renderToolbar()
                    }.apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(0, dp(30), 1f).apply { marginEnd = dp(4) }
                    }
                    chipToolbarRow.addView(chip)
                }
            }
            !undoText.isNullOrEmpty() && panelMode == PanelMode.KEYS && !showSuggestionsInBar -> {
                chipToolbarRow.addView(buildToolbarPill("↩ Undo", primary = true) {
                    currentInputConnection?.commitText(undoText, 1)
                    if (undoStack.isNotEmpty()) undoStack.removeLast()
                    lastDeletedForChip = null
                    renderToolbar()
                })
                chipToolbarRow.addView(TextView(this).apply {
                    text = "×"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    setTextColor(palette.hint)
                    gravity = Gravity.CENTER
                    setPadding(dp(12), 0, dp(12), 0)
                    setOnClickListener {
                        lastDeletedForChip = null
                        renderToolbar()
                    }
                })
            }
            otp != null && panelMode == PanelMode.KEYS && !showSuggestionsInBar -> {
                chipToolbarRow.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ic_arrow_back)
                    setColorFilter(palette.hint)
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                    layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(6) }
                    setOnClickListener {
                        detectedOtp = null
                        renderToolbar()
                    }
                })
                chipToolbarRow.addView(buildToolbarPill("Paste $otp", primary = true) {
                    currentInputConnection?.commitText(otp, 1)
                    detectedOtp = null
                    renderToolbar()
                })
            }
            else -> {
                chipToolbarRow.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ic_arrow_back)
                    setColorFilter(palette.hint)
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                    layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                    setOnClickListener {
                        haptic(it)
                        showSuggestionsInBar = false
                        renderToolbar()
                    }
                })
                currentSuggestions.take(3).forEachIndexed { idx, word ->
                    chipToolbarRow.addView(TextView(this).apply {
                        text = word
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                        typeface = if (kbMode == KbMode.SINHALA && sinhalaTypeface != null) sinhalaTypeface
                        else if (idx == 0) sansMediumTypeface else sansTypeface
                        setTextColor(if (idx == 0) palette.accent else palette.text)
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f).apply {
                            marginStart = dp(2)
                            marginEnd = dp(2)
                        }
                        background = if (idx == 0) roundedDrawable(palette.space, 8f) else null
                        setOnClickListener {
                            haptic(it)
                            applyWordSuggestion(word)
                        }
                    })
                }
            }
        }
    }

    private fun buildToolbarPill(label: String, primary: Boolean, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
            typeface = if (primary) sansMediumTypeface else sansTypeface
            setTextColor(if (primary) palette.onAccent else palette.text)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(dp(14), dp(5), dp(14), dp(5))
            background = roundedDrawable(if (primary) palette.accent else palette.space, 16f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(30)
            ).apply { marginEnd = dp(6) }
            setOnClickListener {
                haptic(it)
                onClick()
            }
        }
    }

    // ---------- DbordKeyboardView.Listener ----------
    override fun onKeyPressFeedback(view: View) {
        haptic(view)
    }

    override fun onCharCommit(commitText: String) {
        lastDeletedForChip = null
        val ic = currentInputConnection ?: return
        if (kbMode == KbMode.SINHALA) {
            if (commitText in ",.") learnPreviousWordIfReady()
            engine.commit(ic, commitText)
            if (shiftState == ShiftState.ONCE) {
                shiftState = ShiftState.OFF
                syncKeyboardConfig()
            }
            updateSuggestionsFromCursor()
        } else {
            if (commitText in ",.") learnPreviousWordIfReady()
            ic.commitText(commitText, 1)
            if (kbMode == KbMode.ENGLISH && shiftState == ShiftState.ONCE) {
                shiftState = ShiftState.OFF
                syncKeyboardConfig()
            }
            updateSuggestionsFromCursor()
        }
    }

    override fun onShiftTap() {
        val now = System.currentTimeMillis()
        shiftState = when {
            shiftState == ShiftState.LOCKED -> ShiftState.OFF
            shiftState == ShiftState.ONCE && (now - lastShiftTapTime) < 350L -> ShiftState.LOCKED
            shiftState == ShiftState.ONCE -> ShiftState.OFF
            else -> ShiftState.ONCE
        }
        lastShiftTapTime = now
        syncKeyboardConfig()
    }

    override fun onSymToggle() {
        kbMode = if (kbMode == KbMode.SYMBOLS_1 || kbMode == KbMode.SYMBOLS_2) {
            if (prefs.lastLanguage == "en") KbMode.ENGLISH else KbMode.SINHALA
        } else {
            KbMode.SYMBOLS_1
        }
        showSuggestionsInBar = false
        renderToolbar()
        syncKeyboardConfig()
    }

    override fun onPageToggle() {
        kbMode = if (kbMode == KbMode.SYMBOLS_1) KbMode.SYMBOLS_2 else KbMode.SYMBOLS_1
        syncKeyboardConfig()
    }

    override fun onGlobeTap() {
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
        syncKeyboardConfig()
    }

    override fun onSpaceTap() {
        handleSpaceTap()
    }

    override fun onEnterTap() {
        sendEnterOrAction()
    }

    override fun onBackspaceTap() {
        currentInputConnection?.let {
            engine.backspace(it)
            updateSuggestionsFromCursor()
        }
    }

    override fun onBackspaceRepeatTick() {
        currentInputConnection?.let {
            engine.backspace(it)
            updateSuggestionsFromCursor()
        }
    }

    override fun onBackspaceSwipeStart() {
        bsAnchorSelEnd = -1
        bsBeforeSnapshot = ""
        val ic = currentInputConnection ?: return
        val ext = try {
            ic.getExtractedText(ExtractedTextRequest(), 0)
        } catch (_: Exception) {
            null
        }
        if (ext != null && ext.text != null) {
            val selEnd = ext.selectionEnd.coerceIn(0, ext.text.length)
            bsAnchorSelEnd = (ext.startOffset + selEnd).coerceAtLeast(0)
            bsBeforeSnapshot = ext.text.subSequence(0, selEnd).toString()
        }
    }

    override fun onBackspaceSwipeUpdate(targetWords: Int) {
        val ic = currentInputConnection ?: return
        if (bsAnchorSelEnd >= 0) {
            var pos = bsBeforeSnapshot.length
            repeat(targetWords) {
                while (pos > 0 && bsBeforeSnapshot[pos - 1].isWhitespace()) pos--
                while (pos > 0 && !bsBeforeSnapshot[pos - 1].isWhitespace()) pos--
            }
            val startAbs = (bsAnchorSelEnd - (bsBeforeSnapshot.length - pos)).coerceAtLeast(0)
            ic.setSelection(startAbs, bsAnchorSelEnd)
        }
        haptic(keyboardView)
    }

    override fun onBackspaceSwipeEnd(commit: Boolean, selectedWords: Int) {
        val ic = currentInputConnection ?: return
        if (commit && selectedWords > 0) {
            val sel = ic.getSelectedText(0)?.toString()
            if (!sel.isNullOrEmpty()) {
                recordUndo(sel)
                ic.commitText("", 1)
            } else {
                // Capture the exact slice to be deleted instead of blindly taking last 24 chars
                val before = ic.getTextBeforeCursor(160, 0)?.toString().orEmpty()
                var pos = before.length
                repeat(selectedWords) {
                    while (pos > 0 && before[pos - 1].isWhitespace()) pos--
                    while (pos > 0 && !before[pos - 1].isWhitespace()) pos--
                }
                val toDelete = before.substring(pos)
                if (toDelete.isNotEmpty()) {
                    recordUndo(toDelete)
                    ic.deleteSurroundingText(toDelete.length, 0)
                }
            }
        } else if (bsAnchorSelEnd >= 0) {
            ic.setSelection(bsAnchorSelEnd, bsAnchorSelEnd)
        }
        bsAnchorSelEnd = -1
        bsBeforeSnapshot = ""
        updateSuggestionsFromCursor()
    }

    private fun recordUndo(text: String) {
        undoStack.addLast(text)
        if (undoStack.size > 12) undoStack.removeFirst()
        lastDeletedForChip = text
    }

    override fun onTrackpadStep(steps: Int) {
        val ic = currentInputConnection ?: return
        val keyCode = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        repeat(abs(steps)) {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
        haptic(keyboardView)
    }

    // ---------- Reusable Key Preview Bubble (Zero Per-Keystroke Allocations) ----------
    private fun initReusablePreviewPopup() {
        val frame = FrameLayout(this).apply {
            background = roundedDrawable(
                palette.card,
                14f,
                if (palette.isLight) Color.parseColor("#D5DCE6") else Color.parseColor("#3E4A52")
            )
        }
        val iv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)
            visibility = View.GONE
        }
        val tv = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            gravity = Gravity.CENTER
            includeFontPadding = false
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
            visibility = View.GONE
        }
        frame.addView(iv)
        frame.addView(tv)

        previewContainer = frame
        previewImage = iv
        previewText = tv
        previewPopup = PopupWindow(frame, dp(52), dp(56), false).apply {
            elevation = 14f
            isTouchable = false
            isClippingEnabled = false
        }
    }

    override fun onShowPreview(key: DbordKeyboardView.KeyCell, anchorView: View) {
        if (!prefs.keyPreviewEnabled) return
        val popup = previewPopup ?: return
        val iv = previewImage ?: return
        val tv = previewText ?: return

        try {
            handler.removeCallbacks(dismissPreviewRunnable)
            val vecRes = key.vectorRes
            if (vecRes != null) {
                iv.setImageResource(vecRes)
                iv.setColorFilter(palette.text)
                iv.visibility = View.VISIBLE
                tv.visibility = View.GONE
            } else {
                tv.text = key.label
                tv.typeface = if (kbMode == KbMode.SINHALA && sinhalaTypeface != null) sinhalaTypeface else sansTypeface
                tv.setTextColor(palette.text)
                tv.visibility = View.VISIBLE
                iv.visibility = View.GONE
            }

            val bubbleW = dp(52)
            val bubbleH = dp(56)
            val xOff = (key.drawRect.centerX() - bubbleW / 2f).toInt()
            val yOff = (key.drawRect.top - anchorView.height - bubbleH - dp(6)).toInt()

            if (popup.isShowing) {
                popup.update(anchorView, xOff, yOff, bubbleW, bubbleH)
            } else {
                popup.showAsDropDown(anchorView, xOff, yOff)
            }
        } catch (_: Exception) {
            // Ignore transient window detach
        }
    }

    override fun onHidePreview(delayMs: Long) {
        handler.removeCallbacks(dismissPreviewRunnable)
        if (delayMs <= 0L) {
            dismissPreviewRunnable.run()
        } else {
            handler.postDelayed(dismissPreviewRunnable, delayMs)
        }
    }

    // ---------- Long-Press Popup with Slide-to-Select ----------
    override fun onLongPress(key: DbordKeyboardView.KeyCell, anchorView: View, alts: List<String>): Boolean {
        try {
            popupWindow?.dismiss()
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(4), dp(6), dp(4))
                background = roundedDrawable(
                    palette.card,
                    14f,
                    if (palette.isLight) Color.parseColor("#D0D7E2") else Color.parseColor("#3E4A52")
                )
            }

            val items = mutableListOf<Pair<View, String>>()
            alts.forEach { alt ->
                val vecRes = if (kbMode == KbMode.SINHALA) KeyboardTheme.sinhalaVectorMap[alt] else null
                val itemView: View = if (vecRes != null) {
                    ImageView(this).apply {
                        setImageResource(vecRes)
                        setColorFilter(palette.text)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                        layoutParams = LinearLayout.LayoutParams(dp(44), dp(42))
                    }
                } else {
                    TextView(this).apply {
                        text = if (alt == "\u200D") "ZWJ" else alt
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (alt == "\u200D") 11f else 19f)
                        if (kbMode == KbMode.SINHALA && alt != "\u200D" && sinhalaTypeface != null) {
                            typeface = sinhalaTypeface
                        }
                        setTextColor(palette.text)
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setPadding(dp(12), dp(8), dp(12), dp(8))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            dp(42)
                        )
                    }
                }
                itemView.setOnClickListener {
                    commitLongPressAlt(alt)
                    popupWindow?.dismiss()
                    popupItemViews = emptyList()
                    highlightedPopupIdx = -1
                }
                row.addView(itemView)
                items.add(itemView to alt)
            }

            row.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val popupW = row.measuredWidth
            val popupH = row.measuredHeight
            val xOff = (key.drawRect.centerX() - popupW / 2f).toInt()
                .coerceIn(dp(4), (anchorView.width - popupW - dp(4)).coerceAtLeast(dp(4)))
            val yOff = (key.drawRect.top - anchorView.height - popupH - dp(8)).toInt()

            popupItemViews = items
            highlightedPopupIdx = 0
            updatePopupHighlight(0)

            popupWindow = PopupWindow(row, popupW, popupH, false).apply {
                elevation = 16f
                isClippingEnabled = false
                showAsDropDown(anchorView, xOff, yOff)
            }
            return true
        } catch (_: Exception) {
            return false
        }
    }

    override fun onLongPressMove(rawX: Float, rawY: Float) {
        if (popupItemViews.isEmpty()) return
        var bestIdx = -1
        var bestDist = Float.MAX_VALUE
        popupItemViews.forEachIndexed { idx, (view, _) ->
            view.getLocationOnScreen(popupLoc)
            val cx = popupLoc[0] + view.width / 2f
            val dist = abs(rawX - cx)
            if (dist < bestDist) {
                bestDist = dist
                bestIdx = idx
            }
        }
        if (bestIdx >= 0 && bestIdx != highlightedPopupIdx) {
            highlightedPopupIdx = bestIdx
            updatePopupHighlight(bestIdx)
            haptic(keyboardView)
        }
    }

    override fun onLongPressUp(rawX: Float, rawY: Float): Boolean {
        val chosenIdx = highlightedPopupIdx
        val items = popupItemViews
        popupWindow?.dismiss()
        popupItemViews = emptyList()
        highlightedPopupIdx = -1
        if (chosenIdx in items.indices) {
            commitLongPressAlt(items[chosenIdx].second)
            return true
        }
        return false
    }

    private fun updatePopupHighlight(activeIdx: Int) {
        popupItemViews.forEachIndexed { idx, (view, _) ->
            view.background = if (idx == activeIdx) roundedDrawable(palette.accent, 10f) else null
            val tint = if (idx == activeIdx) palette.onAccent else palette.text
            if (view is ImageView) view.setColorFilter(tint)
            if (view is TextView) view.setTextColor(tint)
        }
    }

    private fun commitLongPressAlt(alt: String) {
        lastDeletedForChip = null
        currentInputConnection?.let { ic ->
            if (kbMode == KbMode.SINHALA) engine.commit(ic, alt)
            else ic.commitText(alt, 1)
        }
        updateSuggestionsFromCursor()
    }

    // ---------- Space, Enter & Suggestions ----------
    private fun handleSpaceTap() {
        val ic = currentInputConnection ?: return
        lastDeletedForChip = null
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
                syncKeyboardConfig()
            }
        }
        lastSpaceTapTime = now
        updateSuggestionsFromCursor()
    }

    private fun sendEnterOrAction() {
        val ic = currentInputConnection ?: return
        lastDeletedForChip = null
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

    private fun extractOtp(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.length > 180) return null
        val lower = trimmed.lowercase(Locale.ROOT)
        if (Regex("^\\d{4,8}$").matches(trimmed)) return trimmed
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

        // Smart @ instant trigger check (queries in-memory snapshot — zero main-thread DB I/O!)
        val atMatch = Regex("(@[a-zA-Z0-9_]*)$").find(before)
        if (atMatch != null) {
            val token = atMatch.groupValues[1]
            val q = token.removePrefix("@").lowercase(Locale.ROOT)
            val options = mutableListOf<Pair<String, String>>()
            if (q.isEmpty() || "hi".startsWith(q)) options.add("@hi Greeting" to SmartTools.timeAwareGreeting())
            if (q.isEmpty() || "date".startsWith(q)) options.add("@date" to SmartTools.todayDate())
            if (q.isEmpty() || "time".startsWith(q)) options.add("@time" to SmartTools.currentTime())
            if (q.isNotEmpty()) {
                cachedQuickReplies
                    .asSequence()
                    .filter {
                        it.title.contains(q, ignoreCase = true) ||
                            it.body.contains(q, ignoreCase = true) ||
                            it.category.contains(q, ignoreCase = true)
                    }
                    .take(3)
                    .forEach { qr -> options.add(qr.title to qr.body) }
            }
            if (options.isNotEmpty()) {
                activeAtTrigger = token to options
                showSuggestionsInBar = false
                renderToolbar()
                return
            }
        }
        activeAtTrigger = null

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
        lastDeletedForChip = null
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

    // ---------- Panel Switching (Keeps DbordKeyboardView Alive!) ----------
    private fun showActiveContent() {
        dismissPopups()
        if (panelMode == PanelMode.KEYS) {
            secondaryPanelView?.let {
                contentHost.removeView(it)
                secondaryPanelView = null
            }
            keyboardView.visibility = View.VISIBLE
            syncKeyboardConfig()
        } else {
            keyboardView.cancelGestures()
            keyboardView.visibility = View.GONE
            renderSecondaryPanel()
        }
    }

    private fun renderSecondaryPanel() {
        secondaryPanelView?.let { contentHost.removeView(it) }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(dp(3), dp(5), dp(3), dp(2))
        }
        when (panelMode) {
            PanelMode.QUICK_REPLY -> fillQuickReplyPanel(panel)
            PanelMode.CLIPBOARD -> fillClipboardPanel(panel)
            PanelMode.EMOJI -> fillEmojiPanel(panel)
            PanelMode.KEYS -> Unit
        }
        secondaryPanelView = panel
        contentHost.addView(panel)
    }

    // ---------- Quick Reply Panel (Dynamic {date} / {time} + Safe WhatsApp Auto-Send) ----------
    private fun expandTemplateVariables(text: String): String {
        return text
            .replace("{date}", SmartTools.todayDate())
            .replace("{time}", SmartTools.currentTime())
    }

    private fun fillQuickReplyPanel(container: LinearLayout) {
        val panelHeight = (keyHeightPx() * 4) + dp(12)

        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38))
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
            chipRow.addView(TextView(this).apply {
                text = if (cat == "Pinned") "📌 Pinned" else cat
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = if (selected) sansMediumTypeface else sansTypeface
                setTextColor(if (selected) palette.onAccent else palette.text)
                setPadding(dp(12), dp(5), dp(12), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                background = roundedDrawable(if (selected) palette.accent else palette.space, 18f)
                setOnClickListener {
                    haptic(it)
                    activeQuickCategory = cat
                    renderSecondaryPanel()
                }
            })
        }
        chipScroll.addView(chipRow)
        container.addView(chipScroll)

        val waActive = isWhatsApp() && prefs.autoSendWhatsApp
        container.addView(TextView(this).apply {
            text = if (waActive) {
                "⚡ WhatsApp One-Touch Send ON  •  Tap to send instantly"
            } else {
                "Tap any reply to insert  •  Supports {date} & {time}"
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(if (waActive) palette.accent else palette.hint)
            setPadding(dp(10), dp(2), dp(10), dp(4))
        })

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, panelHeight - dp(58))
        }
        val listLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(2), dp(6), dp(8))
        }

        val replies = db.getAll(category = activeQuickCategory)
        if (replies.isEmpty()) {
            listLayout.addView(TextView(this).apply {
                text = "මෙතන තවම replies නෑ.\nSettings icon (⚙️) එක ඔබලා Quick Replies add කරන්න."
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                if (sinhalaTypeface != null) typeface = sinhalaTypeface
                setTextColor(palette.hint)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(36), dp(16), dp(36))
            })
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
                        palette.card,
                        12f,
                        if (item.isPinned) {
                            Color.argb(120, Color.red(palette.accent), Color.green(palette.accent), Color.blue(palette.accent))
                        } else Color.TRANSPARENT
                    )
                    setOnClickListener {
                        haptic(it)
                        val targetPkg = currentPackage
                        val targetIc = currentInputConnection ?: return@setOnClickListener
                        val finalBody = expandTemplateVariables(item.body)
                        targetIc.commitText(finalBody, 1)
                        db.incrementUseCount(item.id)
                        refreshQuickReplyCache()
                        if (waActive) {
                            handler.postDelayed({
                                if (currentPackage == targetPkg && currentInputConnection === targetIc) {
                                    sendEnterOrAction()
                                }
                            }, 60L)
                        }
                        panelMode = PanelMode.KEYS
                        renderToolbar()
                        showActiveContent()
                    }
                }

                val topLine = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                topLine.addView(TextView(this).apply {
                    text = if (item.isPinned) "📌 ${item.title}" else item.title
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = sansMediumTypeface
                    setTextColor(palette.text)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                topLine.addView(TextView(this).apply {
                    text = if (waActive) "SEND ⚡" else item.category
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (waActive) palette.accent else palette.hint)
                    setPadding(dp(7), dp(2), dp(7), dp(2))
                    background = roundedDrawable(palette.space, 8f)
                })

                val bodyTv = TextView(this).apply {
                    text = item.body
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    if (sinhalaTypeface != null) typeface = sinhalaTypeface
                    setTextColor(palette.hint)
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
        container.addView(scroll)
    }

    // ---------- Clipboard Manager (Pin / Unpin, Delete, Clear Unpinned, 30 Items) ----------
    private fun fillClipboardPanel(container: LinearLayout) {
        val panelHeight = (keyHeightPx() * 4) + dp(12)
        val clips = clipDb.getAll(prefs.ghostClipboardEnabled)
        val pinnedCount = clips.count { it.isPinned }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(10), dp(4))
        }
        header.addView(TextView(this).apply {
            text = when {
                pinnedCount > 0 -> "Clipboard  •  $pinnedCount pinned / ${clips.size}"
                prefs.ghostClipboardEnabled -> "Ghost Clipboard (60m auto-clear)"
                else -> "Clipboard History (${clips.size}/30)"
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = sansMediumTypeface
            setTextColor(palette.text)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(this).apply {
            text = "Clear Unpinned"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = sansMediumTypeface
            setTextColor(palette.accent)
            setPadding(dp(8), dp(2), dp(4), dp(2))
            setOnClickListener {
                haptic(it)
                clipDb.clearUnpinned()
                detectedOtp = null
                renderToolbar()
                renderSecondaryPanel()
            }
        })
        container.addView(header)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, panelHeight - dp(34))
        }
        val listLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(2), dp(6), dp(8))
        }

        if (clips.isEmpty()) {
            listLayout.addView(TextView(this).apply {
                text = "Clipboard හිස් — copy කරන text මෙතන ඉබේම save වෙනවා.\nPin කළ items හැමදාම save වෙලා තියෙනවා."
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                if (sinhalaTypeface != null) typeface = sinhalaTypeface
                setTextColor(palette.hint)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(36), dp(16), dp(36))
            })
        } else {
            clips.forEach { item ->
                val cardBgColor = if (hasBgImageActive) {
                    Color.argb(200, Color.red(palette.card), Color.green(palette.card), Color.blue(palette.card))
                } else {
                    palette.card
                }
                val strokeCol = if (item.isPinned) {
                    Color.argb(145, Color.red(palette.accent), Color.green(palette.accent), Color.blue(palette.accent))
                } else {
                    Color.TRANSPARENT
                }

                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(8), dp(6), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                    background = roundedDrawable(cardBgColor, 10f, strokeCol)
                }

                val textTv = TextView(this).apply {
                    text = if (item.isPinned) "📌 ${item.text}" else item.text
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
                    if (sinhalaTypeface != null && item.text.any { it.code in 0x0D80..0x0DFF }) {
                        typeface = sinhalaTypeface
                    }
                    setTextColor(palette.text)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(4)
                    }
                    setOnClickListener {
                        haptic(it)
                        currentInputConnection?.commitText(item.text, 1)
                        Toast.makeText(this@QuickReplyImeService, "Pasted", Toast.LENGTH_SHORT).show()
                    }
                }

                val pinBtn = ImageView(this).apply {
                    setImageResource(R.drawable.ic_pin)
                    setColorFilter(if (item.isPinned) palette.accent else palette.hint)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                    layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
                    setOnClickListener {
                        haptic(it)
                        clipDb.setPinned(item.id, !item.isPinned)
                        renderSecondaryPanel()
                    }
                }

                val delBtn = ImageView(this).apply {
                    setImageResource(R.drawable.ic_delete)
                    setColorFilter(Color.parseColor("#FF6B77"))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                    layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
                    setOnClickListener {
                        haptic(it)
                        clipDb.delete(item.id)
                        renderSecondaryPanel()
                    }
                }

                row.addView(textTv)
                row.addView(pinBtn)
                row.addView(delBtn)
                listLayout.addView(row)
            }
        }
        scroll.addView(listLayout)
        container.addView(scroll)
    }

    // ---------- Fast Recycled Emoji Panel (1,827 Unique Emojis + Keyword Filter) ----------
    private fun fillEmojiPanel(container: LinearLayout) {
        val panelHeight = (keyHeightPx() * 4) + dp(12)

        val tabRowOuter = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36))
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
            val selected = activeEmojiFilter == null && activeEmojiTab == id
            tabBar.addView(TextView(this).apply {
                text = icon
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
                gravity = Gravity.CENTER
                alpha = if (selected) 1f else 0.55f
                layoutParams = LinearLayout.LayoutParams(dp(39), dp(30)).apply {
                    marginStart = dp(1)
                    marginEnd = dp(1)
                }
                background = roundedDrawable(if (selected) palette.space else Color.TRANSPARENT, 8f)
                setOnClickListener {
                    haptic(it)
                    activeEmojiFilter = null
                    activeEmojiTab = id
                    renderSecondaryPanel()
                }
            })
        }

        val searchBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_search)
            setColorFilter(if (emojiFilterOpen || activeEmojiFilter != null) palette.accent else palette.hint)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(30))
            setOnClickListener {
                haptic(it)
                emojiFilterOpen = !emojiFilterOpen
                if (!emojiFilterOpen) activeEmojiFilter = null
                renderSecondaryPanel()
            }
        }

        val bsBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_backspace)
            setColorFilter(palette.hint)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(30))
            setOnClickListener {
                haptic(it)
                currentInputConnection?.let { ic -> engine.backspace(ic) }
            }
        }
        tabScroll.addView(tabBar)
        tabRowOuter.addView(tabScroll)
        tabRowOuter.addView(searchBtn)
        tabRowOuter.addView(bsBtn)
        container.addView(tabRowOuter)

        // Optional lightweight 1-tap keyword filter strip (zero-jank on Galaxy A05s)
        var filterBarHeight = 0
        if (emojiFilterOpen) {
            filterBarHeight = dp(32)
            val filterScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, filterBarHeight)
                setPadding(dp(6), dp(2), dp(6), dp(2))
            }
            val filterRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            EmojiData.quickFilterTags.forEach { (key, label) ->
                val selected = activeEmojiFilter == key
                filterRow.addView(TextView(this).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                    typeface = if (selected) sansMediumTypeface else sansTypeface
                    setTextColor(if (selected) palette.onAccent else palette.text)
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6) }
                    background = roundedDrawable(if (selected) palette.accent else palette.space, 14f)
                    setOnClickListener {
                        haptic(it)
                        activeEmojiFilter = if (selected) null else key
                        renderSecondaryPanel()
                    }
                })
            }
            filterScroll.addView(filterRow)
            container.addView(filterScroll)
        }

        val selectedList = if (activeEmojiFilter != null) {
            EmojiData.search(activeEmojiFilter.orEmpty())
        } else {
            tabs.firstOrNull { it.first == activeEmojiTab }?.third.orEmpty()
        }
        val adapter = emojiAdapter ?: EmojiGridAdapter { emoji ->
            haptic(container)
            currentInputConnection?.commitText(emoji, 1)
            prefs.pushRecentEmoji(emoji)
        }.also { emojiAdapter = it }
        adapter.submit(selectedList, dp(42))

        val recycler = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@QuickReplyImeService, 8)
            setHasFixedSize(true)
            setItemViewCacheSize(32)
            recycledViewPool.setMaxRecycledViews(0, 64)
            setPadding(dp(4), dp(4), dp(4), dp(8))
            clipToPadding = false
            this.adapter = adapter
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (panelHeight - dp(36) - filterBarHeight).coerceAtLeast(dp(100))
            )
        }
        container.addView(recycler)
    }

    private fun haptic(view: View) {
        val level = prefs.hapticLevel.coerceIn(0, 3)
        if (level <= 0) return
        val vib = vibrator
        if (vib != null && vib.hasVibrator() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val effect = vibEffects[level]
            if (effect != null) {
                try {
                    vib.vibrate(effect)
                    return
                } catch (_: Exception) {
                }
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
