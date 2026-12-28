package com.wijeflow.pro.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.UserManager
import org.json.JSONArray
import org.json.JSONObject

class AppPrefs(context: Context) {
    private val safeContext: Context = storageContext(context)
    private val prefs: SharedPreferences =
        safeContext.getSharedPreferences("wijeflow_prefs", Context.MODE_PRIVATE)

    companion object {
        fun isUserUnlocked(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                (context.getSystemService(Context.USER_SERVICE) as? UserManager)?.isUserUnlocked ?: true
            } else {
                true
            }
        }

        fun storageContext(context: Context): Context {
            val appCtx = context.applicationContext ?: context
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !isUserUnlocked(appCtx)) {
                appCtx.createDeviceProtectedStorageContext()
            } else {
                appCtx
            }
        }
    }

    var autoSendWhatsApp: Boolean
        get() = prefs.getBoolean("auto_send_wa", true)
        set(value) = prefs.edit().putBoolean("auto_send_wa", value).apply()

    var darkKeyboardTheme: Boolean
        get() = kbTheme != "light"
        set(value) {
            kbTheme = if (value) "graphite" else "light"
        }

    // "graphite" | "oled" | "indigo" | "forest" | "light"
    var kbTheme: String
        get() = prefs.getString("kb_theme", if (prefs.getBoolean("dark_kb_theme", true)) "graphite" else "light") ?: "graphite"
        set(value) = prefs.edit()
            .putString("kb_theme", value)
            .putBoolean("dark_kb_theme", value != "light")
            .apply()

    // "teal" | "emerald" | "amber" | "mono"
    var accentTheme: String
        get() = prefs.getString("accent_theme", "teal") ?: "teal"
        set(value) = prefs.edit().putString("accent_theme", value).apply()

    var hapticEnabled: Boolean
        get() = hapticLevel > 0
        set(value) {
            hapticLevel = if (value) 1 else 0
        }

    // 0 = Off, 1 = Crisp (6ms), 2 = Medium (12ms), 3 = Strong (18ms)
    var hapticLevel: Int
        get() = prefs.getInt("haptic_level", if (prefs.getBoolean("haptic_enabled", true)) 1 else 0)
        set(value) = prefs.edit()
            .putInt("haptic_level", value.coerceIn(0, 3))
            .putBoolean("haptic_enabled", value > 0)
            .apply()

    var numberRowEnabled: Boolean
        get() = prefs.getBoolean("number_row_enabled", false)
        set(value) = prefs.edit().putBoolean("number_row_enabled", value).apply()

    var keyPreviewEnabled: Boolean
        get() = prefs.getBoolean("key_preview_enabled", true)
        set(value) = prefs.edit().putBoolean("key_preview_enabled", value).apply()

    var suggestionsEnabled: Boolean
        get() = prefs.getBoolean("suggestions_enabled", true)
        set(value) = prefs.edit().putBoolean("suggestions_enabled", value).apply()

    var doubleSpacePeriod: Boolean
        get() = prefs.getBoolean("double_space_period", true)
        set(value) = prefs.edit().putBoolean("double_space_period", value).apply()

    var ghostClipboardEnabled: Boolean
        get() = prefs.getBoolean("ghost_clipboard_enabled", true)
        set(value) = prefs.edit().putBoolean("ghost_clipboard_enabled", value).apply()

    var smartAutoCap: Boolean
        get() = prefs.getBoolean("smart_auto_cap", true)
        set(value) = prefs.edit().putBoolean("smart_auto_cap", value).apply()

    // "off" | "left" | "right"
    var oneHandMode: String
        get() = prefs.getString("one_hand_mode", "off") ?: "off"
        set(value) = prefs.edit().putString("one_hand_mode", value).apply()

    // 0 = Normal, 1 = Extra (+10dp), 2 = High (+20dp)
    var bottomPaddingLevel: Int
        get() = prefs.getInt("bottom_padding_level", 0)
        set(value) = prefs.edit().putInt("bottom_padding_level", value).apply()

    var keyHeightLevel: Int
        get() = prefs.getInt("key_height_level", 1)
        set(value) = prefs.edit().putInt("key_height_level", value).apply()

    var lastLanguage: String
        get() = prefs.getString("last_lang", "si") ?: "si"
        set(value) = prefs.edit().putString("last_lang", value).apply()

    // Gallery Background Image (v1.8)
    var bgImagePath: String
        get() = prefs.getString("bg_image_path", "") ?: ""
        set(value) = prefs.edit().putString("bg_image_path", value).apply()

    // Dim / overlay opacity percentage (20..85)
    var bgDimOpacity: Int
        get() = prefs.getInt("bg_dim_opacity", 55).coerceIn(20, 85)
        set(value) = prefs.edit().putInt("bg_dim_opacity", value.coerceIn(20, 85)).apply()

    var bgBlurEnabled: Boolean
        get() = prefs.getBoolean("bg_blur_enabled", false)
        set(value) = prefs.edit().putBoolean("bg_blur_enabled", value).apply()

    var bgVersion: Long
        get() = prefs.getLong("bg_version", 0L)
        set(value) = prefs.edit().putLong("bg_version", value).apply()

    var clipMigratedToDb: Boolean
        get() = prefs.getBoolean("clip_migrated_db_v18", false)
        set(value) = prefs.edit().putBoolean("clip_migrated_db_v18", value).apply()

    fun getClipboardRawPairs(): List<Pair<String, Long>> = getClipboardEntries()

    private fun getClipboardEntries(): MutableList<Pair<String, Long>> {
        val raw = prefs.getString("clip_history", "[]") ?: "[]"
        val now = System.currentTimeMillis()
        val maxAgeMs = 60L * 60L * 1000L // Ghost Clipboard: 60 minutes auto-expire
        val validEntries = mutableListOf<Pair<String, Long>>()
        val keptJson = JSONArray()
        var mutated = false
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val elem = arr.opt(i)
                if (elem is JSONObject) {
                    val t = elem.optString("text", "")
                    val ts = elem.optLong("ts", now)
                    if (t.isNotBlank() && (!ghostClipboardEnabled || (now - ts) <= maxAgeMs)) {
                        validEntries.add(t to ts)
                        keptJson.put(elem)
                    } else {
                        mutated = true
                    }
                } else if (elem is String && elem.isNotBlank()) {
                    validEntries.add(elem to now)
                    keptJson.put(JSONObject().put("text", elem).put("ts", now))
                    mutated = true
                }
            }
            if (mutated) {
                prefs.edit().putString("clip_history", keptJson.toString()).apply()
            }
        } catch (_: Exception) {
            return mutableListOf()
        }
        return validEntries
    }

    fun getClipboardHistory(): List<String> = getClipboardEntries().map { it.first }

    fun pushClipboard(text: String) {
        val clean = text.trim()
        if (clean.isEmpty() || clean.length > 1000) return
        val now = System.currentTimeMillis()
        val current = getClipboardEntries()
        current.removeAll { it.first == clean }
        current.add(0, clean to now)
        val trimmed = current.take(20)
        val arr = JSONArray()
        trimmed.forEach { (itemText, itemTs) ->
            arr.put(JSONObject().put("text", itemText).put("ts", itemTs))
        }
        prefs.edit().putString("clip_history", arr.toString()).apply()
    }

    fun clearClipboard() {
        prefs.edit().putString("clip_history", "[]").apply()
    }

    fun getRecentEmojis(): List<String> {
        val raw = prefs.getString("recent_emojis", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getString(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun pushRecentEmoji(emoji: String) {
        if (emoji.isBlank()) return
        val current = getRecentEmojis().toMutableList()
        current.remove(emoji)
        current.add(0, emoji)
        val trimmed = current.take(40)
        val arr = JSONArray()
        trimmed.forEach { arr.put(it) }
        prefs.edit().putString("recent_emojis", arr.toString()).apply()
    }
}
