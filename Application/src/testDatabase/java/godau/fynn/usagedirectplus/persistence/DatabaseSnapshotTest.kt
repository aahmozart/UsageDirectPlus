package godau.fynn.usagedirectplus.persistence

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class DatabaseSnapshotTest {
    @Test
    fun snapshotIncludesCommittedWalWithoutClosingWriter() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File.createTempFile("history-source", ".sqlite3", context.cacheDir)
        val snapshot = File.createTempFile("history-snapshot", ".sqlite3", context.cacheDir)
        try {
            SQLiteDatabase.openOrCreateDatabase(source, null).use { writer ->
                writer.enableWriteAheadLogging()
                writer.execSQL("CREATE TABLE screenEvents (timestamp INTEGER PRIMARY KEY, eventType INTEGER NOT NULL)")
                writer.execSQL("CREATE TABLE apps (id INTEGER PRIMARY KEY AUTOINCREMENT, applicationId TEXT NOT NULL)")
                writer.execSQL("CREATE UNIQUE INDEX app_name ON apps(applicationId)")
                writer.version = 9
                writer.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
                writer.execSQL("INSERT INTO screenEvents VALUES (1766276737000, 16)")
                writer.execSQL("INSERT INTO apps VALUES (20, 'test.app')")
                writer.execSQL("DELETE FROM apps")
                assertThat(File(source.path + "-wal").length()).isGreaterThan(0L)

                DatabaseSnapshot.copy(source, snapshot)

                SQLiteDatabase.openDatabase(snapshot.path, null, SQLiteDatabase.OPEN_READONLY).use { copy ->
                    assertThat(copy.version).isEqualTo(9)
                    copy.rawQuery("SELECT eventType FROM screenEvents", null).use {
                        assertThat(it.moveToFirst()).isTrue()
                        assertThat(it.getInt(0)).isEqualTo(16)
                    }
                    copy.rawQuery("SELECT seq FROM sqlite_sequence WHERE name = 'apps'", null).use {
                        assertThat(it.moveToFirst()).isTrue()
                        assertThat(it.getLong(0)).isEqualTo(20L)
                    }
                    copy.rawQuery("PRAGMA integrity_check", null).use {
                        assertThat(it.moveToFirst()).isTrue()
                        assertThat(it.getString(0)).isEqualTo("ok")
                    }
                }
                assertThat(writer.isOpen).isTrue()
            }
        } finally {
            SQLiteDatabase.deleteDatabase(source)
            SQLiteDatabase.deleteDatabase(snapshot)
        }
    }
}
