package com.duallyrics.overlay

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

class LyricsCacheDb(context: Context) : SQLiteOpenHelper(context, "lyrics_cache.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS tracks (" +
                "track_key TEXT PRIMARY KEY, " +
                "payload_json TEXT NOT NULL, " +
                "has_translation INTEGER NOT NULL DEFAULT 0, " +
                "updated_at INTEGER NOT NULL)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS tracks")
        onCreate(db)
    }

    fun getLyrics(trackKey: String): Pair<List<LyricLine>, Boolean>? {
        readableDatabase.rawQuery(
            "SELECT payload_json, has_translation FROM tracks WHERE track_key = ?",
            arrayOf(trackKey)
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            val arr = JSONArray(cursor.getString(0))
            val hasTr = cursor.getInt(1) == 1
            val lines = ArrayList<LyricLine>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                lines.add(
                    LyricLine(
                        timeMs = obj.optLong("t", 0L),
                        original = obj.optString("o", ""),
                        turkish = obj.optString("tr", "").takeIf { it.isNotBlank() }
                    )
                )
            }
            return lines to hasTr
        }
    }

    fun saveLyrics(trackKey: String, lines: List<LyricLine>, hasTranslation: Boolean) {
        val arr = JSONArray()
        for (line in lines) {
            arr.put(
                JSONObject().apply {
                    put("t", line.timeMs)
                    put("o", line.original)
                    put("tr", line.turkish ?: "")
                }
            )
        }
        val values = ContentValues().apply {
            put("track_key", trackKey)
            put("payload_json", arr.toString())
            put("has_translation", if (hasTranslation) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("tracks", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getCachedTrackCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM tracks", null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    fun clearAll() {
        writableDatabase.delete("tracks", null, null)
    }
}
