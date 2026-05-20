package dev.zihowl.dog.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.zihowl.dog.data.model.ManualEvent
import dev.zihowl.dog.data.model.Note
import dev.zihowl.dog.data.model.Notification
import dev.zihowl.dog.data.model.SharedTaskInbox
import dev.zihowl.dog.data.model.Subject
import dev.zihowl.dog.data.model.SyncQueueItem
import dev.zihowl.dog.data.model.Task
import net.sqlcipher.database.SupportFactory

@Database(entities = [Subject::class, Task::class, Note::class, ManualEvent::class, SyncQueueItem::class, Notification::class, SharedTaskInbox::class], version = 12, exportSchema = false)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun subjectDao(): SubjectDao
    abstract fun taskDao(): TaskDao
    abstract fun noteDao(): NoteDao
    abstract fun manualEventDao(): ManualEventDao
    abstract fun syncQueueDao(): SyncQueueDao
    abstract fun notificationDao(): NotificationDao
    abstract fun sharedTaskDao(): SharedTaskDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /** v8: materias oficiales (RQF-APP-36). Preserva tareas/notas locales. */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE subjects ADD COLUMN isOfficial INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE subjects ADD COLUMN sourceGroupId INTEGER")
            }
        }

        /**
         * v9: bandeja de notificaciones (RQF-APP-27/28/29) y salón de las
         * materias oficiales. Preserva materias, tareas y notas locales.
         */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE subjects ADD COLUMN classroom TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS notifications (" +
                        "id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, " +
                        "owner TEXT NOT NULL, " +
                        "title TEXT NOT NULL, " +
                        "body TEXT NOT NULL, " +
                        "type TEXT NOT NULL, " +
                        "subjectName TEXT NOT NULL, " +
                        "newValue TEXT NOT NULL, " +
                        "timestamp INTEGER NOT NULL, " +
                        "isRead INTEGER NOT NULL DEFAULT 0)"
                )
            }
        }

        /**
         * v10: columna `oldValue` en notifications para describir el cambio
         * con valores antes→después (RQNF-APP-24). Preserva los datos locales.
         */
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE notifications ADD COLUMN oldValue TEXT NOT NULL DEFAULT ''"
                )
            }
        }

        /**
         * v11: bandeja de tareas compartidas (RQF-APP-45/46/47). Preserva las
         * materias, tareas, notas y notificaciones locales.
         */
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS shared_task_inbox (" +
                        "sharedTaskId TEXT NOT NULL PRIMARY KEY, " +
                        "owner TEXT NOT NULL, " +
                        "titlePreview TEXT NOT NULL, " +
                        "scope TEXT NOT NULL, " +
                        "status TEXT NOT NULL, " +
                        "ownerUsername TEXT NOT NULL, " +
                        "ownerFullName TEXT NOT NULL, " +
                        "ciphertext TEXT NOT NULL, " +
                        "encKey TEXT NOT NULL, " +
                        "createdAt INTEGER NOT NULL)"
                )
            }
        }

        /**
         * v12: campos de Última Escritura Gana (`uuid`, `updatedAt`, `deletedAt`)
         * en las entidades sincronizables y `attachmentUuid` en notas, para el
         * respaldo cifrado completo y la fusión LWW (RQNF-APP-27). El `uuid` de
         * las filas existentes se rellena de forma determinística (`tabla:id`)
         * para garantizar unicidad sin generador de UUID en SQLite.
         */
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val now = System.currentTimeMillis()
                for (table in listOf("subjects", "tasks", "notes", "manual_events")) {
                    db.execSQL("ALTER TABLE $table ADD COLUMN uuid TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE $table ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE $table ADD COLUMN deletedAt INTEGER")
                    db.execSQL("UPDATE $table SET uuid = '$table:' || id, updatedAt = $now")
                    db.execSQL("CREATE INDEX IF NOT EXISTS index_${table}_uuid ON $table(uuid)")
                }
                db.execSQL("ALTER TABLE notes ADD COLUMN attachmentUuid TEXT")
            }
        }

        fun getInstance(context: Context, passphrase: ByteArray): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val factory = SupportFactory(passphrase)
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "dog_database.db"
                )
                    .openHelperFactory(factory)
                    .addMigrations(
                        MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11,
                        MIGRATION_11_12
                    )
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
