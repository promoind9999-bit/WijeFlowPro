package com.wijeflow.pro.keyboard

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * 100% offline, privacy-first word frequency predictor.
 * Pre-seeded with everyday Sinhala & Sri Lankan WhatsApp business vocabulary
 * plus common English words. Learns from the user's own typing automatically.
 */
class WordPredictor(context: Context) : SQLiteOpenHelper(context, "wijeflow_words.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS words (
                word TEXT NOT NULL,
                lang TEXT NOT NULL,
                freq INTEGER NOT NULL DEFAULT 1,
                last_used INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (word, lang)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_words_lang_freq ON words(lang, freq DESC)")
        seedDefaults(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private fun seedDefaults(db: SQLiteDatabase) {
        val sinhalaSeed = listOf(
            "මචං" to 40, "ඔයාට" to 38, "කොහොමද" to 37, "හරි" to 36, "ස්තූතියි" to 35,
            "මිල" to 34, "ඩිලිවරි" to 33, "ඕඩර්" to 32, "ලිපිනය" to 31, "දුරකථන" to 30,
            "නම්බර්" to 29, "විස්තර" to 28, "කරන්න" to 28, "තියෙනවා" to 27, "පුළුවන්" to 27,
            "දෙන්න" to 26, "ගන්න" to 26, "එවන්න" to 25, "සල්ලි" to 25, "ගෙවීම" to 24,
            "බැංකු" to 24, "ගිණුම්" to 23, "අංකය" to 23, "අද" to 22, "හෙට" to 22,
            "දැන්" to 22, "ඔව්" to 22, "නෑ" to 22, "නැහැ" to 21, "බොහොම" to 21,
            "අපි" to 21, "ඔයා" to 21, "මම" to 21, "ඒක" to 20, "මේක" to 20,
            "එක" to 20, "එකක්" to 20, "දෙකක්" to 18, "ලැබුණා" to 19, "ලැබෙයි" to 18,
            "පැය" to 17, "දවස්" to 18, "සතියක්" to 16, "කතා" to 17, "වෙලාව" to 17,
            "වැඩ" to 17, "වැඩේ" to 18, "ලස්සනයි" to 16, "සුපිරි" to 19, "නියමයි" to 17,
            "ආයුබෝවන්" to 18, "සුභ" to 18, "උදෑසනක්" to 15, "රාත්‍රියක්" to 15,
            "දැනුම්" to 16, "කරලා" to 18, "බලන්න" to 19, "බලමු" to 17, "යවන්න" to 18,
            "යැව්වා" to 17, "ආවා" to 17, "ගියා" to 15, "ඉන්නවා" to 16, "එන්න" to 16,
            "සමාවෙන්න" to 17, "කරුණාකර" to 17, "වගකීම" to 15, "තොග" to 15, "භාණ්ඩ" to 16,
            "ගාස්තු" to 16, "රුපියල්" to 17, "කොළඹ" to 16, "නගරය" to 14, "ගෙදර" to 15,
            "කඩේ" to 14, "නම" to 17, "සම්පූර්ණ" to 16, "රෙසිප්ට්" to 15, "ස්ලිප්" to 16,
            "කෝල්" to 16, "මැසේජ්" to 16, "ෆොටෝ" to 16, "වීඩියෝ" to 15, "ලින්ක්" to 15
        )
        val englishSeed = listOf(
            "the" to 40, "and" to 38, "you" to 37, "for" to 35, "please" to 34,
            "thank" to 34, "thanks" to 34, "order" to 33, "price" to 33, "delivery" to 32,
            "address" to 30, "number" to 30, "payment" to 29, "confirm" to 28, "send" to 28,
            "available" to 27, "today" to 26, "tomorrow" to 26, "details" to 25, "hello" to 25,
            "good" to 24, "okay" to 24, "yes" to 24, "sorry" to 22, "cash" to 22,
            "bank" to 22, "account" to 22, "slip" to 21, "received" to 21, "location" to 20,
            "phone" to 20, "whatsapp" to 20, "call" to 19, "message" to 19, "stock" to 19,
            "total" to 18, "discount" to 18, "shipping" to 18, "tracking" to 17, "name" to 18,
            "with" to 22, "that" to 22, "this" to 22, "have" to 21, "will" to 21,
            "your" to 22, "from" to 20, "what" to 19, "when" to 18, "done" to 19
        )

        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            sinhalaSeed.forEach { (w, f) ->
                val cv = ContentValues().apply {
                    put("word", w)
                    put("lang", "si")
                    put("freq", f)
                    put("last_used", now)
                }
                db.insertWithOnConflict("words", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }
            englishSeed.forEach { (w, f) ->
                val cv = ContentValues().apply {
                    put("word", w)
                    put("lang", "en")
                    put("freq", f)
                    put("last_used", now)
                }
                db.insertWithOnConflict("words", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun learnWord(rawWord: String, lang: String) {
        val word = rawWord.trim()
        if (word.length < 2 || word.length > 32) return
        if (word.all { it.isDigit() }) return
        try {
            val db = writableDatabase
            val now = System.currentTimeMillis()
            db.execSQL(
                """
                INSERT INTO words (word, lang, freq, last_used) VALUES (?, ?, 1, ?)
                ON CONFLICT(word, lang) DO UPDATE SET freq = freq + 1, last_used = ?
                """.trimIndent(),
                arrayOf(word, lang, now, now)
            )
        } catch (_: Exception) {
            // Keep IME silky-smooth even if storage is busy
        }
    }

    fun suggest(prefix: String, lang: String, limit: Int = 3): List<String> {
        val clean = prefix.trim()
        if (clean.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        try {
            val db = readableDatabase
            val cursor = db.rawQuery(
                "SELECT word FROM words WHERE lang = ? AND word LIKE ? AND word != ? ORDER BY freq DESC, last_used DESC LIMIT ?",
                arrayOf(lang, "$clean%", clean, limit.toString())
            )
            cursor.use {
                while (it.moveToNext()) {
                    out.add(it.getString(0))
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return out
    }
}
