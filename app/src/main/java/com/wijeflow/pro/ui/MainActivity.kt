package com.wijeflow.pro.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.wijeflow.pro.R
import com.wijeflow.pro.data.AppPrefs
import com.wijeflow.pro.data.QuickReply
import com.wijeflow.pro.data.QuickReplyDatabase
import com.wijeflow.pro.databinding.ActivityMainBinding
import com.wijeflow.pro.databinding.DialogReplyEditorBinding
import com.wijeflow.pro.databinding.DialogSettingsBinding
import com.wijeflow.pro.keyboard.BgImageHelper
import com.wijeflow.pro.keyboard.KeyboardTheme

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: AppPrefs
    private lateinit var db: QuickReplyDatabase
    private lateinit var adapter: QuickReplyAdapter

    private var selectedCategory = "All"
    private var searchQuery = ""
    private var onBgPickedCallback: (() -> Unit)? = null

    private val pickMediaLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val saved = BgImageHelper.savePickedImage(this, uri, prefs)
            if (saved) {
                Toast.makeText(this, "Background image updated ✓", Toast.LENGTH_SHORT).show()
                onBgPickedCallback?.invoke()
            } else {
                Toast.makeText(this, "Could not load selected image", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = AppPrefs(this)
        db = QuickReplyDatabase(this)

        adapter = QuickReplyAdapter(
            onPin = { item ->
                db.togglePin(item.id, !item.isPinned)
                refreshReplies()
            },
            onCopy = { item ->
                copyToClipboard("DBord Reply", item.body)
                Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
            },
            onEdit = { item -> showReplyEditor(item) },
            onDelete = { item ->
                AlertDialog.Builder(this)
                    .setTitle("Delete Quick Reply?")
                    .setMessage("\"${item.title}\" remove කරන්නද?")
                    .setPositiveButton("Delete") { _, _ ->
                        db.delete(item.id)
                        refreshReplies()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        )

        binding.rvReplies.layoutManager = LinearLayoutManager(this)
        binding.rvReplies.adapter = adapter

        binding.btnEnableKb.setOnClickListener {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }

        binding.btnSelectKb.setOnClickListener {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        }

        binding.btnBackupMenu.setOnClickListener { showSettingsSheet() }
        binding.fabAdd.setOnClickListener { showReplyEditor(null) }

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString() ?: ""
                refreshReplies()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        renderCategories()
        refreshReplies()
    }

    override fun onResume() {
        super.onResume()
        updateKeyboardStatus()
        renderCategories()
        refreshReplies()
    }

    override fun onDestroy() {
        if (::db.isInitialized) db.close()
        super.onDestroy()
    }

    private fun updateKeyboardStatus() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val isEnabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val defaultIme = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: ""
        val isSelected = defaultIme.startsWith(packageName)

        when {
            isSelected -> {
                binding.tvStatusTitle.text = "DBord Active ✓"
                binding.tvStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.wf_emerald))
                binding.tvStatusSubtitle.text = "WhatsApp එකේ ⚡ icon එකෙන් one-touch replies යවන්න."
            }
            isEnabled -> {
                binding.tvStatusTitle.text = "Enabled — Ready to Select"
                binding.tvStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.wf_amber))
                binding.tvStatusSubtitle.text = "Tap '2. Select Keyboard' to make DBord active."
            }
            else -> {
                binding.tvStatusTitle.text = "Setup DBord"
                binding.tvStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.wf_text_primary))
                binding.tvStatusSubtitle.text = "Tap '1. Enable' and switch ON DBord."
            }
        }
    }

    private fun renderCategories() {
        binding.categoryChipsContainer.removeAllViews()
        val categories = mutableListOf("All", "Pinned")
        categories.addAll(db.getCategories())

        categories.forEach { cat ->
            val selected = selectedCategory == cat
            val chip = TextView(this).apply {
                text = if (cat == "Pinned") "📌 Pinned" else cat
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(
                    if (selected) Color.parseColor("#071310")
                    else ContextCompat.getColor(this@MainActivity, R.color.wf_text_secondary)
                )
                setPadding(dp(14), dp(7), dp(14), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(20).toFloat()
                    setColor(
                        if (selected) ContextCompat.getColor(this@MainActivity, R.color.wf_emerald)
                        else ContextCompat.getColor(this@MainActivity, R.color.wf_surface)
                    )
                    if (!selected) {
                        setStroke(dp(1), ContextCompat.getColor(this@MainActivity, R.color.wf_stroke))
                    }
                }
                setOnClickListener {
                    selectedCategory = cat
                    renderCategories()
                    refreshReplies()
                }
            }
            binding.categoryChipsContainer.addView(chip)
        }
    }

    private fun refreshReplies() {
        val list = db.getAll(query = searchQuery, category = selectedCategory)
        adapter.submitList(list)
        binding.tvReplyCount.text = "${list.size} replies"
        binding.tvEmptyState.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun showReplyEditor(existing: QuickReply?) {
        val dialog = BottomSheetDialog(this, R.style.Theme_WijeFlowPro_BottomSheet)
        val b = DialogReplyEditorBinding.inflate(layoutInflater)
        dialog.setContentView(b.root)

        if (existing != null) {
            b.tvDialogTitle.text = "Edit Quick Reply"
            b.etTitle.setText(existing.title)
            b.etCategory.setText(existing.category)
            b.etBody.setText(existing.body)
            b.swPinned.isChecked = existing.isPinned
        } else {
            b.etCategory.setText(
                if (selectedCategory == "All" || selectedCategory == "Pinned") "General"
                else selectedCategory
            )
        }

        b.btnSaveReply.setOnClickListener {
            val title = b.etTitle.text?.toString()?.trim().orEmpty()
            val body = b.etBody.text?.toString()?.trim().orEmpty()
            val category = b.etCategory.text?.toString()?.trim().orEmpty().ifEmpty { "General" }

            if (title.isEmpty() || body.isEmpty()) {
                Toast.makeText(this, "Title සහ Message දෙකම ලියන්න", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            db.addOrUpdate(
                QuickReply(
                    id = existing?.id ?: 0L,
                    title = title,
                    body = body,
                    category = category,
                    isPinned = b.swPinned.isChecked
                )
            )
            dialog.dismiss()
            renderCategories()
            refreshReplies()
        }

        dialog.show()
    }

    private fun showSettingsSheet() {
        val dialog = BottomSheetDialog(this, R.style.Theme_WijeFlowPro_BottomSheet)
        val b = DialogSettingsBinding.inflate(layoutInflater)
        dialog.setContentView(b.root)

        val sinhalaTypeface = KeyboardTheme.loadSinhalaTypeface(this)
        if (sinhalaTypeface != null) {
            b.previewRow1.typeface = sinhalaTypeface
            b.previewSpace.typeface = sinhalaTypeface
        }

        var previewBgVersion = -1L
        var previewBgBlur = !prefs.bgBlurEnabled

        fun refreshPreview() {
            val palette = KeyboardTheme.resolve(this, prefs.kbTheme, prefs.accentTheme)
            val hasBg = prefs.bgImagePath.isNotBlank() && java.io.File(prefs.bgImagePath).exists()

            b.previewCardWrap.setCardBackgroundColor(palette.bg)
            b.previewCard.setBackgroundColor(if (hasBg) Color.TRANSPARENT else palette.bg)

            if (hasBg) {
                if (previewBgVersion != prefs.bgVersion || previewBgBlur != prefs.bgBlurEnabled) {
                    val bmp = BgImageHelper.loadBitmap(prefs, maxW = 640, maxH = 360)
                    if (bmp != null) {
                        b.previewBgImage.setImageBitmap(bmp)
                    }
                    previewBgVersion = prefs.bgVersion
                    previewBgBlur = prefs.bgBlurEnabled
                }
                b.previewBgImage.visibility = View.VISIBLE
                b.previewBgScrim.visibility = View.VISIBLE
                val dimAlpha = (prefs.bgDimOpacity * 255) / 100
                val scrimColor = if (palette.isLight) Color.argb(dimAlpha, 245, 247, 250) else Color.argb(dimAlpha, 0, 0, 0)
                b.previewBgScrim.setBackgroundColor(scrimColor)
                b.btnRemoveBg.visibility = View.VISIBLE
                b.bgControlsContainer.visibility = View.VISIBLE
            } else {
                b.previewBgImage.setImageDrawable(null)
                b.previewBgImage.visibility = View.GONE
                b.previewBgScrim.visibility = View.GONE
                b.btnRemoveBg.visibility = View.GONE
                b.bgControlsContainer.visibility = View.GONE
                previewBgVersion = -1L
            }

            b.previewNumRow.visibility = if (prefs.numberRowEnabled) View.VISIBLE else View.GONE
            b.previewNumRow.setTextColor(palette.hint)
            b.previewRow1.setTextColor(palette.text)
            b.previewSpace.setTextColor(if (!palette.isLight) Color.parseColor("#E8EDF1") else palette.hint)
            b.previewSpace.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                val spColor = if (hasBg) {
                    Color.argb(195, Color.red(palette.space), Color.green(palette.space), Color.blue(palette.space))
                } else {
                    palette.space
                }
                setColor(spColor)
            }
            b.previewEnter.setTextColor(palette.onAccent)
            b.previewEnter.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.accent)
            }
        }

        fun renderThemeChips() {
            b.themeChipsContainer.removeAllViews()
            KeyboardTheme.allThemes.forEach { opt ->
                val selected = prefs.kbTheme == opt.id
                val swatchColor = ContextCompat.getColor(this, opt.swatchRes)
                val chip = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(7), dp(12), dp(7))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(8) }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(18).toFloat()
                        setColor(ContextCompat.getColor(this@MainActivity, R.color.wf_surface_elevated))
                        setStroke(
                            dp(if (selected) 2 else 1),
                            ContextCompat.getColor(
                                this@MainActivity,
                                if (selected) R.color.wf_emerald else R.color.wf_stroke
                            )
                        )
                    }
                    setOnClickListener {
                        prefs.kbTheme = opt.id
                        renderThemeChips()
                        refreshPreview()
                    }
                }
                val dot = View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(6) }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(swatchColor)
                        setStroke(dp(1), Color.argb(90, 255, 255, 255))
                    }
                }
                val label = TextView(this).apply {
                    text = opt.label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.wf_text_primary))
                }
                chip.addView(dot)
                chip.addView(label)
                b.themeChipsContainer.addView(chip)
            }
        }

        when (prefs.accentTheme) {
            "emerald" -> b.rbAccentEmerald.isChecked = true
            "amber" -> b.rbAccentAmber.isChecked = true
            "mono" -> b.rbAccentMono.isChecked = true
            else -> b.rbAccentTeal.isChecked = true
        }
        b.sbBgDim.progress = (prefs.bgDimOpacity - 20).coerceIn(0, 65)
        b.tvBgDimValue.text = "${prefs.bgDimOpacity}%"
        b.swBgBlur.isChecked = prefs.bgBlurEnabled

        b.swNumberRow.isChecked = prefs.numberRowEnabled
        b.swAutoSend.isChecked = prefs.autoSendWhatsApp
        b.swSuggestions.isChecked = prefs.suggestionsEnabled
        b.swKeyPreview.isChecked = prefs.keyPreviewEnabled
        b.swDoubleSpace.isChecked = prefs.doubleSpacePeriod
        b.swAutoCap.isChecked = prefs.smartAutoCap
        b.swGhostClip.isChecked = prefs.ghostClipboardEnabled

        when (prefs.hapticLevel) {
            0 -> b.rbHapOff.isChecked = true
            2 -> b.rbHapMed.isChecked = true
            3 -> b.rbHapStrong.isChecked = true
            else -> b.rbHapCrisp.isChecked = true
        }
        when (prefs.keyHeightLevel) {
            0 -> b.rbCompact.isChecked = true
            2 -> b.rbTall.isChecked = true
            else -> b.rbStandard.isChecked = true
        }
        when (prefs.oneHandMode) {
            "left" -> b.rbOhLeft.isChecked = true
            "right" -> b.rbOhRight.isChecked = true
            else -> b.rbOhOff.isChecked = true
        }
        when (prefs.bottomPaddingLevel) {
            1 -> b.rbPadMedium.isChecked = true
            2 -> b.rbPadHigh.isChecked = true
            else -> b.rbPadNormal.isChecked = true
        }

        renderThemeChips()
        refreshPreview()

        onBgPickedCallback = { refreshPreview() }
        dialog.setOnDismissListener { onBgPickedCallback = null }

        b.btnPickBg.setOnClickListener {
            pickMediaLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }
        b.btnRemoveBg.setOnClickListener {
            BgImageHelper.removeBackground(this, prefs)
            refreshPreview()
            Toast.makeText(this, "Background image removed", Toast.LENGTH_SHORT).show()
        }
        b.sbBgDim.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = (20 + progress).coerceIn(20, 85)
                prefs.bgDimOpacity = pct
                b.tvBgDimValue.text = "$pct%"
                refreshPreview()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        b.swBgBlur.setOnCheckedChangeListener { _, checked ->
            prefs.bgBlurEnabled = checked
            refreshPreview()
        }
        b.rgAccent.setOnCheckedChangeListener { _, checkedId ->
            prefs.accentTheme = when (checkedId) {
                b.rbAccentEmerald.id -> "emerald"
                b.rbAccentAmber.id -> "amber"
                b.rbAccentMono.id -> "mono"
                else -> "teal"
            }
            refreshPreview()
        }
        b.swNumberRow.setOnCheckedChangeListener { _, checked ->
            prefs.numberRowEnabled = checked
            refreshPreview()
        }
        b.swAutoSend.setOnCheckedChangeListener { _, checked -> prefs.autoSendWhatsApp = checked }
        b.swSuggestions.setOnCheckedChangeListener { _, checked -> prefs.suggestionsEnabled = checked }
        b.swKeyPreview.setOnCheckedChangeListener { _, checked -> prefs.keyPreviewEnabled = checked }
        b.swDoubleSpace.setOnCheckedChangeListener { _, checked -> prefs.doubleSpacePeriod = checked }
        b.swAutoCap.setOnCheckedChangeListener { _, checked -> prefs.smartAutoCap = checked }
        b.swGhostClip.setOnCheckedChangeListener { _, checked -> prefs.ghostClipboardEnabled = checked }

        b.rgHaptic.setOnCheckedChangeListener { _, checkedId ->
            prefs.hapticLevel = when (checkedId) {
                b.rbHapOff.id -> 0
                b.rbHapMed.id -> 2
                b.rbHapStrong.id -> 3
                else -> 1
            }
        }
        b.rgKeyHeight.setOnCheckedChangeListener { _, checkedId ->
            prefs.keyHeightLevel = when (checkedId) {
                b.rbCompact.id -> 0
                b.rbTall.id -> 2
                else -> 1
            }
        }
        b.rgOneHand.setOnCheckedChangeListener { _, checkedId ->
            prefs.oneHandMode = when (checkedId) {
                b.rbOhLeft.id -> "left"
                b.rbOhRight.id -> "right"
                else -> "off"
            }
        }
        b.rgBottomPad.setOnCheckedChangeListener { _, checkedId ->
            prefs.bottomPaddingLevel = when (checkedId) {
                b.rbPadMedium.id -> 1
                b.rbPadHigh.id -> 2
                else -> 0
            }
        }

        b.btnExportJson.setOnClickListener {
            val json = db.exportToJson()
            copyToClipboard("DBord Backup", json)
            Toast.makeText(this, "Backup JSON copied to clipboard ✓", Toast.LENGTH_SHORT).show()
        }

        b.btnImportJson.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clipText = try {
                val clip = cm.primaryClip
                if (clip != null && clip.itemCount > 0) clip.getItemAt(0)?.text?.toString() else null
            } catch (_: Exception) {
                null
            }
            if (clipText.isNullOrBlank()) {
                Toast.makeText(this, "Clipboard එකේ JSON නෑ", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            try {
                val count = db.importFromJson(clipText)
                Toast.makeText(this, "$count replies imported ✓", Toast.LENGTH_SHORT).show()
                renderCategories()
                refreshReplies()
                dialog.dismiss()
            } catch (e: Exception) {
                Toast.makeText(this, "Invalid JSON format", Toast.LENGTH_SHORT).show()
            }
        }

        dialog.show()
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()
}
