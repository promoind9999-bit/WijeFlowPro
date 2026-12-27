package com.wijeflow.pro.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray

class AppPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("wijeflow_prefs", Context.MODE_PRIVATE)

    var autoSendWhatsApp: Boolean
        get() = prefs.getBoolean("auto_send_wa", true)
        set(value) = prefs.edit().putBoolean("auto_send_wa", value).apply()

    var darkKeyboardTheme: Boolean
        get() = prefs.getBoolean("dark_kb_theme", true)
        set(value) = prefs.edit().putBoolean("dark_kb_theme", value).apply()

    var hapticEnabled: Boolean
        get() = prefs.getBoolean("haptic_enabled", true)
        set(value) = prefs.edit().putBoolean("haptic_enabled", value).apply()

    var keyHeightLevel: Int
        get() = prefs.getInt("key_height_level", 1) // 0=Compact, 1=Standard, 2=Tall
        set(value) = prefs.edit().putInt("key_height_level", value).apply()

    var lastLanguage: String
        get() = prefs.getString("last_lang", "si") ?: "si"
        set(value) = prefs.edit().putString("last_lang", value).apply()

    fun getClipboardHistory(): List<String> {
        val raw = prefs.getString("clip_history", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getString(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun pushClipboard(text: String) {
        val clean = text.trim()
        if (clean.isEmpty() || clean.length > 1000) return
        val current = getClipboardHistory().toMutableList()
        current.remove(clean)
        current.add(0, clean)
        val trimmed = current.take(15)
        val arr = JSONArray()
        trimmed.forEach { arr.put(it) }
        prefs.edit().putString("clip_history", arr.toString()).apply()
    }

    fun clearClipboard() {
        prefs.edit().putString("clip_history", "[]").apply()
    }
}
