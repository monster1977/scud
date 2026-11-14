package ru.local.scud.repo

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A reference face: image path, person name, file stamp and cached embedding. */
data class FaceEntry(
    val path: String,
    val name: String,
    val mtime: Long,
    val size: Long,
    val embedding: FloatArray,
)

/** SQLite cache of embeddings keyed by image path; reindex only re-embeds changed files. */
class EmbeddingCache(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE embeddings(
                path TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                mtime INTEGER NOT NULL,
                size INTEGER NOT NULL,
                embedding BLOB NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS embeddings")
        onCreate(db)
    }

    fun all(): List<FaceEntry> {
        val out = ArrayList<FaceEntry>()
        readableDatabase.query("embeddings", null, null, null, null, null, null).use { c ->
            val iPath = c.getColumnIndexOrThrow("path")
            val iName = c.getColumnIndexOrThrow("name")
            val iMtime = c.getColumnIndexOrThrow("mtime")
            val iSize = c.getColumnIndexOrThrow("size")
            val iEmb = c.getColumnIndexOrThrow("embedding")
            while (c.moveToNext()) {
                out.add(
                    FaceEntry(
                        path = c.getString(iPath),
                        name = c.getString(iName),
                        mtime = c.getLong(iMtime),
                        size = c.getLong(iSize),
                        embedding = bytesToFloats(c.getBlob(iEmb)),
                    )
                )
            }
        }
        return out
    }

    fun upsert(path: String, name: String, mtime: Long, size: Long, embedding: FloatArray) {
        writableDatabase.insertWithOnConflict(
            "embeddings", null,
            ContentValues().apply {
                put("path", path)
                put("name", name)
                put("mtime", mtime)
                put("size", size)
                put("embedding", floatsToBytes(embedding))
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    /** Drop cached rows whose files no longer exist. */
    fun pruneMissing(existingPaths: Set<String>) {
        val db = writableDatabase
        val keep = existingPaths.toSortedSet()
        if (keep.isEmpty()) {
            db.delete("embeddings", null, null)
            return
        }
        val placeholders = keep.joinToString(",") { "?" }
        db.delete("embeddings", "path NOT IN ($placeholders)", keep.toTypedArray())
    }

    fun count(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM embeddings", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    companion object {
        private const val DB_NAME = "faces.db"
        private const val DB_VERSION = 1

        private fun floatsToBytes(v: FloatArray): ByteArray =
            ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
                .also { buf -> v.forEach { buf.putFloat(it) } }
                .array()

        private fun bytesToFloats(bytes: ByteArray): FloatArray {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(bytes.size / 4) { buf.float }
        }
    }
}
