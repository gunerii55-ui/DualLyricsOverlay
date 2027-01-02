package com.duallyrics.overlay

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

data class CachedLyrics(
    val lines: List<LyricLine>,
    val translationLevel: Int,
    val isSynced: Boolean = true,
    val trackSyncOffsetMs: Long = 0L
)

class LyricsCacheDb(context: Context) : SQLiteOpenHelper(context, "lyrics_cache.db", null, DB_VERSION) {

    companion object {
        const val DB_VERSION = 5
        const val LEVEL_NONE = 0
        const val LEVEL_AUTO_FREE = 1
        const val LEVEL_AI_OR_TURKISH = 2
        const val MIN_SYNC_OFFSET_MS = -15_000L
        const val MAX_SYNC_OFFSET_MS = 15_000L
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS tracks (" +
                "track_key TEXT PRIMARY KEY, " +
                "payload_json TEXT NOT NULL, " +
                "translation_level INTEGER NOT NULL DEFAULT 0, " +
                "is_synced INTEGER NOT NULL DEFAULT 1, " +
                "updated_at INTEGER NOT NULL)"
        )
        createTrackOffsetsTable(db)
    }

    private fun createTrackOffsetsTable(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS track_offsets (" +
                "track_key TEXT PRIMARY KEY, " +
                "sync_offset_ms INTEGER NOT NULL DEFAULT 0)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 4) {
            db.execSQL("DROP TABLE IF EXISTS tracks")
            onCreate(db)
            return
        }
        createTrackOffsetsTable(db)
    }

    fun getLyrics(trackKey: String): CachedLyrics? {
        readableDatabase.rawQuery(
            "SELECT t.payload_json, t.translation_level, t.is_synced, COALESCE(o.sync_offset_ms, 0) " +
                "FROM tracks t " +
                "LEFT JOIN track_offsets o ON t.track_key = o.track_key " +
                "WHERE t.track_key = ?",
            arrayOf(trackKey)
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            val arr = JSONArray(cursor.getString(0))
            val level = cursor.getInt(1).coerceIn(LEVEL_NONE, LEVEL_AI_OR_TURKISH)
            val isSynced = cursor.getInt(2) != 0
            val offsetMs = cursor.getLong(3).coerceIn(MIN_SYNC_OFFSET_MS, MAX_SYNC_OFFSET_MS)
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
            return CachedLyrics(
                lines = lines,
                translationLevel = level,
                isSynced = isSynced,
                trackSyncOffsetMs = offsetMs
            )
        }
    }

    fun getTrackSyncOffset(trackKey: String): Long {
        readableDatabase.rawQuery(
            "SELECT sync_offset_ms FROM track_offsets WHERE track_key = ?",
            arrayOf(trackKey)
        ).use { cursor ->
            return if (cursor.moveToFirst()) {
                cursor.getLong(0).coerceIn(MIN_SYNC_OFFSET_MS, MAX_SYNC_OFFSET_MS)
            } else {
                0L
            }
        }
    }

    fun saveTrackSyncOffset(trackKey: String, offsetMs: Long) {
        val clamped = offsetMs.coerceIn(MIN_SYNC_OFFSET_MS, MAX_SYNC_OFFSET_MS)
        if (clamped == 0L) {
            writableDatabase.delete("track_offsets", "track_key = ?", arrayOf(trackKey))
            return
        }
        val values = ContentValues().apply {
            put("track_key", trackKey)
            put("sync_offset_ms", clamped)
        }
        writableDatabase.insertWithOnConflict("track_offsets", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun saveLyrics(
        trackKey: String,
        lines: List<LyricLine>,
        translationLevel: Int,
        isSynced: Boolean = true
    ) {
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
            put("translation_level", translationLevel.coerceIn(LEVEL_NONE, LEVEL_AI_OR_TURKISH))
            put("is_synced", if (isSynced) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("tracks", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun saveLyrics(trackKey: String, lines: List<LyricLine>, hasTranslation: Boolean) {
        saveLyrics(
            trackKey = trackKey,
            lines = lines,
            translationLevel = if (hasTranslation) LEVEL_AI_OR_TURKISH else LEVEL_NONE,
            isSynced = true
        )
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
