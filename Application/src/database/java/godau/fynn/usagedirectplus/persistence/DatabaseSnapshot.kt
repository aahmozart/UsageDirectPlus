package godau.fynn.usagedirectplus.persistence

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import godau.fynn.usagedirectplus.wrapper.UsageStatsManagerWrapper
import java.io.File
import java.io.IOException

/** A self-contained copy of the history database, including committed WAL records. */
internal object DatabaseSnapshot {
    fun create(context: Context): File {
        val snapshot = File.createTempFile("history-export-", ".sqlite3", context.cacheDir)
        try {
            if (UsageStatsManagerWrapper.isPermissionGranted(context)) {
                EventLogRunnable(context).run()
            }
            // Ensure the database exists and has completed any Room migrations.
            val database = HistoryDatabase.get(context)
            try {
                database.openHelper.writableDatabase
                copy(context.getDatabasePath(HistoryDatabase.DATABASE_NAME), snapshot)
            } finally {
                database.close()
            }
            return snapshot
        } catch (e: Exception) {
            snapshot.delete()
            throw IOException("Could not create a consistent history snapshot", e)
        }
    }

    /**
     * Read the live database through SQLite, in one transaction. ATTACH and INSERT SELECT
     * work on all supported Android SQLite versions, including those without VACUUM INTO.
     * Opening a separate destination connection leaves the original Room connections alone.
     */
    internal fun copy(source: File, destination: File) {
        require(source.isFile && source.length() > 0) { "History database is missing" }
        require(destination.length() == 0L) { "Snapshot destination must be empty" }

        SQLiteDatabase.openOrCreateDatabase(destination, null).use { db ->
            db.execSQL("ATTACH DATABASE ? AS history_source", arrayOf(source.absolutePath))
            db.beginTransaction()
            try {
                val tables = mutableListOf<Pair<String, String>>()
                db.rawQuery("""
                    SELECT name, sql FROM history_source.sqlite_master
                    WHERE type = 'table' AND sql IS NOT NULL
                      AND name NOT LIKE 'sqlite_%' AND name != 'android_metadata'
                    ORDER BY rowid
                """.trimIndent(), null).use { cursor ->
                    while (cursor.moveToNext()) {
                        tables.add(cursor.getString(0) to cursor.getString(1))
                    }
                }
                for ((name, sql) in tables) {
                    db.execSQL(sql)
                    val table = quoteIdentifier(name)
                    db.execSQL("INSERT INTO main.$table SELECT * FROM history_source.$table")
                }
                // AUTOINCREMENT sequences can exceed the current highest row ID.
                if (hasSequence(db)) {
                    db.execSQL("DELETE FROM main.sqlite_sequence")
                    db.execSQL("INSERT INTO main.sqlite_sequence SELECT * FROM history_source.sqlite_sequence")
                }
                db.rawQuery("""
                    SELECT sql FROM history_source.sqlite_master
                    WHERE type IN ('index', 'view', 'trigger') AND sql IS NOT NULL
                    ORDER BY CASE type WHEN 'index' THEN 0 WHEN 'view' THEN 1 ELSE 2 END, rowid
                """.trimIndent(), null).use { cursor ->
                    while (cursor.moveToNext()) {
                        db.execSQL(cursor.getString(0))
                    }
                }
                db.version = db.rawQuery("PRAGMA history_source.user_version", null).use { cursor ->
                    check(cursor.moveToFirst())
                    cursor.getInt(0)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    private fun hasSequence(db: SQLiteDatabase): Boolean =
        db.rawQuery("SELECT 1 FROM history_source.sqlite_master WHERE name = 'sqlite_sequence'", null)
            .use { it.moveToFirst() }

    private fun quoteIdentifier(name: String): String = "\"${name.replace("\"", "\"\"")}\""
}
