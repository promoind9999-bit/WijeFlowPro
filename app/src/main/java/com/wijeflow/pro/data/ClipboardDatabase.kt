package com.wijeflow.pro.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class ClipboardItem(
    val id: Long = 0L,
    val text: String,
    val updatedAt: Long,
    val isPinned: Boolean = false
)

/**
 * Pure-Kotlin clipboard history rules (unit-tested on JVM without Robolectric):
 * - Up to 30 items total, deduplicated
 * - Pinned items persist permanently and NEVER auto-expire or get evicted by unpinned copies
 * - Unpinned items auto-expire after 60 minutes when Ghost Clipboard is enabled
 * - Sorted: pinned first (newest pin/copy first), then unpinned (newest first)
 */
object ClipboardRules {
    const val MAX_ITEMS = 30
    const val GHOST_EXPIRY_MS = 60L * 60L * 1000L
    const val MAX_TEXT_LEN = 2000

    fun sortAndPrune(
        items: List<ClipboardItem>,
        ghostEnabled: Boolean,
        nowMs: Long,
        maxItems: Int = MAX_ITEMS
    ): List<ClipboardItem> {
        val valid = items.filter { item ->
            item.text.isNotBlank() && (item.isPinned || !ghostEnabled || (nowMs - item.updatedAt) <= GHOST_EXPIRY_MS)
        }
        val pinned = valid.filter { it.isPinned }.sortedByDescending { it.updatedAt }
        val unpinned = valid.filterNot { it.isPinned }.sortedByDescending { it.updatedAt }
        val remainingUnpinnedSlots = (maxItems - pinned.size).coerceAtLeast(0)
        return pinned + unpinned.take(remainingUnpinnedSlots)
    }

    fun upsertCopy(
        existing: List<ClipboardItem>,
        rawText: String,
        nowMs: Long,
        ghostEnabled: Boolean,
        maxItems: Int = MAX_ITEMS
    ): List<ClipboardItem> {
        val clean = rawText.trim()
        if (clean.isEmpty() || clean.length > MAX_TEXT_LEN) {
            return sortAndPrune(existing, ghostEnabled, nowMs, maxItems)
        }
        val prior = existing.firstOrNull { it.text == clean }
        val others = existing.filterNot { it.text == clean }
        val updated = ClipboardItem(
            id = prior?.id ?: 0L,
            text = clean,
            updatedAt = nowMs,
            isPinned = prior?.isPinned ?: false
        )
        return sortAndPrune(listOf(updated) + others, ghostEnabled, nowMs, maxItems)
    }

    fun togglePin(items: List<ClipboardItem>, id: Long, nowMs: Long): List<ClipboardItem> {
        return items.map {
            if (it.id == id) it.copy(isPinned = !it.isPinned, updatedAt = nowMs) else it
        }.sortedWith(compareByDescending<ClipboardItem> { it.isPinned }.thenByDescending { it.updatedAt })
    }

    fun deleteById(items: List<ClipboardItem>, id: Long): List<ClipboardItem> =
        items.filterNot { it.id == id }

    fun clearUnpinned(items: List<ClipboardItem>): List<ClipboardItem> =
        items.filter { it.isPinned }
}

/**
 * Dedicated offline SQLite store for DBord v1.8 Clipboard Manager (wijeflow_clipboard.db).
 * Keeps QuickReplyDatabase untouched and migrates legacy AppPrefs clipboard entries once.
 */
class ClipboardDatabase(context: Context) :
    SQLiteOpenHelper(AppPrefs.storageContext(context), "wijeflow_clipboard.db", null, 1) {

    companion object {
        const val TABLE = "clipboard_items"
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                text TEXT NOT NULL UNIQUE,
                updated_at INTEGER NOT NULL,
                is_pinned INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun migrateFromPrefsIfNeeded(prefs: AppPrefs) {
        if (prefs.clipMigratedToDb) return
        try {
            val legacy = prefs.getClipboardRawPairs()
            if (legacy.isNotEmpty()) {
                val db = writableDatabase
                db.beginTransaction()
                try {
                    legacy.forEach { (text, ts) ->
                        val cv = ContentValues().apply {
                            put("text", text.trim())
                            put("updated_at", ts)
                            put("is_pinned", 0)
                        }
                        db.insertWithOnConflict(TABLE, null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
            prefs.clipMigratedToDb = true
        } catch (_: Exception) {
            // Leave flag unset if locked
        }
    }

    fun pushCopy(text: String, ghostEnabled: Boolean, nowMs: Long = System.currentTimeMillis()) {
        val clean = text.trim()
        if (clean.isEmpty() || clean.length > ClipboardRules.MAX_TEXT_LEN) return
        try {
            val db = writableDatabase
            db.execSQL(
                """
                INSERT INTO $TABLE (text, updated_at, is_pinned) VALUES (?, ?, 0)
                ON CONFLICT(text) DO UPDATE SET updated_at = ?
                """.trimIndent(),
                arrayOf(clean, nowMs, nowMs)
            )
            prune(ghostEnabled, nowMs)
        } catch (_: Exception) {
        }
    }

    fun getAll(ghostEnabled: Boolean, nowMs: Long = System.currentTimeMillis()): List<ClipboardItem> {
        return try {
            prune(ghostEnabled, nowMs)
            val list = mutableListOf<ClipboardItem>()
            val cursor = readableDatabase.query(
                TABLE,
                null,
                null,
                null,
                null,
                null,
                "is_pinned DESC, updated_at DESC"
            )
            cursor.use { c ->
                while (c.moveToNext()) {
                    list.add(
                        ClipboardItem(
                            id = c.getLong(c.getColumnIndexOrThrow("id")),
                            text = c.getString(c.getColumnIndexOrThrow("text")),
                            updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at")),
                            isPinned = c.getInt(c.getColumnIndexOrThrow("is_pinned")) == 1
                        )
                    )
                }
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun setPinned(id: Long, pinned: Boolean, nowMs: Long = System.currentTimeMillis()) {
        try {
            val cv = ContentValues().apply {
                put("is_pinned", if (pinned) 1 else 0)
                put("updated_at", nowMs)
            }
            writableDatabase.update(TABLE, cv, "id = ?", arrayOf(id.toString()))
        } catch (_: Exception) {
        }
    }

    fun delete(id: Long) {
        try {
            writableDatabase.delete(TABLE, "id = ?", arrayOf(id.toString()))
        } catch (_: Exception) {
        }
    }

    fun clearUnpinned() {
        try {
            writableDatabase.delete(TABLE, "is_pinned = 0", null)
        } catch (_: Exception) {
        }
    }

    private fun prune(ghostEnabled: Boolean, nowMs: Long) {
        val db = writableDatabase
        if (ghostEnabled) {
            val cutoff = nowMs - ClipboardRules.GHOST_EXPIRY_MS
            db.delete(TABLE, "is_pinned = 0 AND updated_at < ?", arrayOf(cutoff.toString()))
        }
        val pinnedCount = db.rawQuery("SELECT COUNT(*) FROM $TABLE WHERE is_pinned = 1", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        val maxUnpinned = (ClipboardRules.MAX_ITEMS - pinnedCount).coerceAtLeast(0)
        val unpinnedIdsToKeep = mutableListOf<Long>()
        db.rawQuery(
            "SELECT id FROM $TABLE WHERE is_pinned = 0 ORDER BY updated_at DESC LIMIT ?",
            arrayOf(maxUnpinned.toString())
        ).use { c ->
            while (c.moveToNext()) unpinnedIdsToKeep.add(c.getLong(0))
        }
        if (maxUnpinned == 0) {
            db.delete(TABLE, "is_pinned = 0", null)
        } else if (unpinnedIdsToKeep.isNotEmpty()) {
            val placeholders = unpinnedIdsToKeep.joinToString(",") { "?" }
            db.delete(
                TABLE,
                "is_pinned = 0 AND id NOT IN ($placeholders)",
                unpinnedIdsToKeep.map { it.toString() }.toTypedArray()
            )
        }
    }
}
