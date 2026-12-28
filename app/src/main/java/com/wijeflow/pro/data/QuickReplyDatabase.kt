package com.wijeflow.pro.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

class QuickReplyDatabase(context: Context) :
    SQLiteOpenHelper(AppPrefs.storageContext(context), "wijeflow_replies.db", null, 1) {

    companion object {
        const val TABLE = "quick_replies"
        val DEFAULT_CATEGORIES = listOf(
            "Prices",
            "Payments",
            "Delivery",
            "Location",
            "Greetings",
            "General"
        )
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                body TEXT NOT NULL,
                category TEXT NOT NULL,
                is_pinned INTEGER NOT NULL DEFAULT 0,
                use_count INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        seedDefaults(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $TABLE")
        onCreate(db)
    }

    private fun seedDefaults(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()
        val starters = listOf(
            QuickReply(
                title = "Welcome Greeting",
                body = "ආයුබෝවන්! අපිව සම්බන්ධ කරගත්තාට ස්තුතියි. ඔබට කෙසේද උදව් කළ හැක්කේ? 😊",
                category = "Greetings",
                isPinned = true,
                updatedAt = now
            ),
            QuickReply(
                title = "Price Request",
                body = "මිල ගණන් දැනගන්න ඔබට අවශ්‍ය item එකේ නම හෝ screenshot එකක් එවන්න. අපි ඉක්මනින් විස්තර එවන්නම් 👍",
                category = "Prices",
                isPinned = true,
                updatedAt = now - 100
            ),
            QuickReply(
                title = "Bank Details",
                body = "ගෙවීම් කිරීමට Bank Transfer / QR පහසුකම් තිබේ. මුදල් දැම්මට පස්සේ slip එකේ photo එකක් මෙතනට එවන්න. ✅",
                category = "Payments",
                isPinned = true,
                updatedAt = now - 200
            ),
            QuickReply(
                title = "Islandwide Delivery",
                body = "ලංකාවේ ඕනෑම තැනකට courier හරහා දින 1–3 ඇතුළත deliver කරනවා. ඔබේ නම, ලිපිනය සහ phone number එක එවන්න 📦",
                category = "Delivery",
                isPinned = false,
                updatedAt = now - 300
            ),
            QuickReply(
                title = "Order Confirmed",
                body = "ඔබේ ඇණවුම සාර්ථකව confirm වුණා! 🎉 Tracking විස්තර ඉක්මනින් ඔබට එවන්නම්. ස්තුතියි!",
                category = "Delivery",
                isPinned = false,
                updatedAt = now - 400
            ),
            QuickReply(
                title = "Ask Location",
                body = "කරුණාකර ඔබේ WhatsApp Location එක share කරන්න පුළුවන්ද? 📍",
                category = "Location",
                isPinned = false,
                updatedAt = now - 500
            )
        )
        starters.forEach { insertInto(db, it) }
    }

    private fun insertInto(db: SQLiteDatabase, item: QuickReply): Long {
        val values = ContentValues().apply {
            put("title", item.title.trim())
            put("body", item.body.trim())
            put("category", item.category.trim().ifEmpty { "General" })
            put("is_pinned", if (item.isPinned) 1 else 0)
            put("use_count", item.useCount)
            put("updated_at", System.currentTimeMillis())
        }
        return db.insert(TABLE, null, values)
    }

    fun getAll(query: String = "", category: String? = null, pinnedOnly: Boolean = false): List<QuickReply> {
        val list = mutableListOf<QuickReply>()
        val db = readableDatabase
        val args = mutableListOf<String>()
        val whereClauses = mutableListOf<String>()

        if (query.isNotBlank()) {
            whereClauses.add("(title LIKE ? OR body LIKE ? OR category LIKE ?)")
            val like = "%${query.trim()}%"
            args.add(like); args.add(like); args.add(like)
        }
        if (!category.isNullOrBlank() && category != "All" && category != "Pinned") {
            whereClauses.add("category = ?")
            args.add(category)
        }
        if (pinnedOnly || category == "Pinned") {
            whereClauses.add("is_pinned = 1")
        }

        val whereSql = if (whereClauses.isEmpty()) null else whereClauses.joinToString(" AND ")
        val cursor = db.query(
            TABLE,
            null,
            whereSql,
            if (args.isEmpty()) null else args.toTypedArray(),
            null,
            null,
            "is_pinned DESC, use_count DESC, updated_at DESC"
        )
        cursor.use { c ->
            while (c.moveToNext()) {
                list.add(
                    QuickReply(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        title = c.getString(c.getColumnIndexOrThrow("title")),
                        body = c.getString(c.getColumnIndexOrThrow("body")),
                        category = c.getString(c.getColumnIndexOrThrow("category")),
                        isPinned = c.getInt(c.getColumnIndexOrThrow("is_pinned")) == 1,
                        useCount = c.getInt(c.getColumnIndexOrThrow("use_count")),
                        updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"))
                    )
                )
            }
        }
        return list
    }

    fun getCategories(): List<String> {
        val set = linkedSetOf<String>()
        set.addAll(DEFAULT_CATEGORIES)
        val cursor = readableDatabase.rawQuery("SELECT DISTINCT category FROM $TABLE", null)
        cursor.use {
            while (it.moveToNext()) {
                val cat = it.getString(0)
                if (!cat.isNullOrBlank()) set.add(cat)
            }
        }
        return set.toList()
    }

    fun addOrUpdate(reply: QuickReply): Long {
        val db = writableDatabase
        return if (reply.id == 0L) {
            insertInto(db, reply)
        } else {
            val values = ContentValues().apply {
                put("title", reply.title.trim())
                put("body", reply.body.trim())
                put("category", reply.category.trim().ifEmpty { "General" })
                put("is_pinned", if (reply.isPinned) 1 else 0)
                put("updated_at", System.currentTimeMillis())
            }
            db.update(TABLE, values, "id = ?", arrayOf(reply.id.toString()))
            reply.id
        }
    }

    fun togglePin(id: Long, newPinned: Boolean) {
        val values = ContentValues().apply {
            put("is_pinned", if (newPinned) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update(TABLE, values, "id = ?", arrayOf(id.toString()))
    }

    fun incrementUseCount(id: Long) {
        writableDatabase.execSQL(
            "UPDATE $TABLE SET use_count = use_count + 1, updated_at = ? WHERE id = ?",
            arrayOf(System.currentTimeMillis(), id)
        )
    }

    fun delete(id: Long) {
        writableDatabase.delete(TABLE, "id = ?", arrayOf(id.toString()))
    }

    fun exportToJson(): String {
        val arr = JSONArray()
        getAll().forEach { r ->
            arr.put(JSONObject().apply {
                put("title", r.title)
                put("body", r.body)
                put("category", r.category)
                put("isPinned", r.isPinned)
                put("useCount", r.useCount)
            })
        }
        return arr.toString(2)
    }

    fun importFromJson(jsonText: String): Int {
        val arr = JSONArray(jsonText.trim())
        var count = 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val title = obj.optString("title").trim()
                val body = obj.optString("body").trim()
                if (title.isNotEmpty() && body.isNotEmpty()) {
                    insertInto(
                        db,
                        QuickReply(
                            title = title,
                            body = body,
                            category = obj.optString("category", "General"),
                            isPinned = obj.optBoolean("isPinned", false),
                            useCount = obj.optInt("useCount", 0)
                        )
                    )
                    count++
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return count
    }
}
