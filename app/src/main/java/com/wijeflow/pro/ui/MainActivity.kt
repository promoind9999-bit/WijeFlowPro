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
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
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

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: AppPrefs
    private lateinit var db: QuickReplyDatabase
    private lateinit var adapter: QuickReplyAdapter

    private var selectedCategory = "All"
    private var searchQuery = ""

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

        fun refreshPreview() {
            val isLight = prefs.kbTheme == "light"
            val isOled = prefs.kbTheme == "oled"
            val isIndigo = prefs.kbTheme == "indigo"
            val isForest = prefs.kbTheme == "forest"
            val bg = ContextCompat.getColor(
                this,
                when {
                    isLight -> R.color.kb_light_bg
                    isOled -> R.color.kb_oled_bg
                    isIndigo -> R.color.kb_indigo_bg
                    isForest -> R.color.kb_forest_bg
                    else -> R.color.kb_dark_bg
                }
            )
            val spaceBg = ContextCompat.getColor(
                this,
                when {
                    isLight -> R.color.kb_light_space
                    isOled -> R.color.kb_oled_space
                    isIndigo -> R.color.kb_indigo_space
                    isForest -> R.color.kb_forest_space
                    else -> R.color.kb_dark_space
                }
            )
            val textCol = ContextCompat.getColor(
                this,
                when {
                    isLight -> R.color.kb_light_text
                    isOled -> R.color.kb_oled_text
                    isIndigo -> R.color.kb_indigo_text
                    isForest -> R.color.kb_forest_text
                    else -> R.color.kb_dark_text
                }
            )
            val hintCol = ContextCompat.getColor(
                this,
                when {
                    isLight -> R.color.kb_light_hint
                    isOled -> R.color.kb_oled_hint
                    isIndigo -> R.color.kb_indigo_hint
                    isForest -> R.color.kb_forest_hint
                    else -> R.color.kb_dark_hint
                }
            )
            val accentCol = when (prefs.accentTheme) {
                "emerald" -> Color.parseColor(if (isLight) "#059669" else "#34D399")
                "amber" -> Color.parseColor(if (isLight) "#D97706" else "#F5B041")
                "mono" -> Color.parseColor(if (isLight) "#1F2937" else "#E5E7EB")
                else -> ContextCompat.getColor(this, if (isLight) R.color.kb_light_enter else R.color.kb_dark_enter)
            }
            val onAccentCol = when (prefs.accentTheme) {
                "amber" -> Color.parseColor("#1F1300")
                "mono" -> Color.parseColor(if (isLight) "#FFFFFF" else "#111318")
                else -> Color.parseColor(if (isLight) "#FFFFFF" else "#0D1D1B")
            }
            b.previewCard.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(bg)
                setStroke(dp(1), ContextCompat.getColor(this@MainActivity, R.color.wf_stroke))
            }
            b.previewNumRow.visibility = if (prefs.numberRowEnabled) View.VISIBLE else View.GONE
            b.previewNumRow.setTextColor(hintCol)
            b.previewRow1.setTextColor(textCol)
            b.previewSpace.setTextColor(hintCol)
            b.previewSpace.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(spaceBg)
            }
            b.previewEnter.setTextColor(onAccentCol)
            b.previewEnter.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(13).toFloat()
                setColor(accentCol)
            }
        }

        when (prefs.kbTheme) {
            "oled" -> b.rbThemeOled.isChecked = true
            "indigo" -> b.rbThemeIndigo.isChecked = true
            "forest" -> b.rbThemeForest.isChecked = true
            "light" -> b.rbThemeLight.isChecked = true
            else -> b.rbThemeGraphite.isChecked = true
        }
        when (prefs.accentTheme) {
            "emerald" -> b.rbAccentEmerald.isChecked = true
            "amber" -> b.rbAccentAmber.isChecked = true
            "mono" -> b.rbAccentMono.isChecked = true
            else -> b.rbAccentTeal.isChecked = true
        }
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

        refreshPreview()

        b.rgTheme.setOnCheckedChangeListener { _, checkedId ->
            prefs.kbTheme = when (checkedId) {
                b.rbThemeOled.id -> "oled"
                b.rbThemeIndigo.id -> "indigo"
                b.rbThemeForest.id -> "forest"
                b.rbThemeLight.id -> "light"
                else -> "graphite"
            }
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
            val clipText = cm.primaryClip?.getItemAt(0)?.text?.toString()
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
