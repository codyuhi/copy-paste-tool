package online.codyuhi.copypastetool.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SectionEntity::class,
        ButtonEntity::class,
        SyncStateEntity::class,
    ],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun copyPasteDao(): CopyPasteDao

    companion object {
        /**
         * Adds IDs shared with the server and the sync state. The state row without a
         * base marks data from an older version, which the first sync merges by content.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sections ADD COLUMN uid TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE buttons ADD COLUMN uid TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE TABLE IF NOT EXISTS sync_state (id INTEGER NOT NULL, userId TEXT NOT NULL, revision INTEGER NOT NULL, baseJson TEXT, PRIMARY KEY(id))")
                db.execSQL("INSERT INTO sync_state (id, userId, revision, baseJson) VALUES (1, '', 0, NULL)")
                db.execSQL("DROP TABLE IF EXISTS outbox")
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "copypaste.db"
                ).addMigrations(MIGRATION_1_2).build().also { INSTANCE = it }
            }
    }
}
