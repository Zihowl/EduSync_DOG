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
import dev.zihowl.dog.data.model.OfficialBlock
import dev.zihowl.dog.data.model.SharedTaskInbox
import dev.zihowl.dog.data.model.SharedTaskParticipantCache
import dev.zihowl.dog.data.model.Subject
import dev.zihowl.dog.data.model.SyncQueueItem
import dev.zihowl.dog.data.model.Task
import android.util.Log
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(entities = [Subject::class, Task::class, Note::class, ManualEvent::class, SyncQueueItem::class, Notification::class, SharedTaskInbox::class, OfficialBlock::class, SharedTaskParticipantCache::class], version = 19, exportSchema = false)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun subjectDao(): SubjectDao
    abstract fun taskDao(): TaskDao
    abstract fun noteDao(): NoteDao
    abstract fun manualEventDao(): ManualEventDao
    abstract fun syncQueueDao(): SyncQueueDao
    abstract fun notificationDao(): NotificationDao
    abstract fun sharedTaskDao(): SharedTaskDao
    abstract fun sharedTaskParticipantDao(): SharedTaskParticipantDao
    abstract fun officialBlockDao(): OfficialBlockDao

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

        /**
         * v13: campo `groupLabel` en subjects para que los docentes registren el
         * grupo/subgrupo (ej. "1A-1") en lugar de su propio nombre.
         */
        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE subjects ADD COLUMN groupLabel TEXT")
            }
        }

        /**
         * v14: snapshot por bloque del horario oficial (`official_blocks`) y
         * columna `blockKey` en notifications. Permite detectar cambios al
         * nivel de slot (día/hora) — necesario para distinguir cambios de
         * salón de un solo bloque y reemplazos de materia que conservan el
         * slot. No requiere preservar datos: el snapshot se repuebla en la
         * siguiente sincronización, y las notificaciones existentes mantienen
         * `blockKey = ''`.
         */
        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE notifications ADD COLUMN blockKey TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS official_blocks (" +
                        "id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, " +
                        "owner TEXT NOT NULL, " +
                        "sourceGroupId INTEGER NOT NULL, " +
                        "subjectId INTEGER NOT NULL, " +
                        "subjectName TEXT NOT NULL, " +
                        "professorName TEXT, " +
                        "classroom TEXT, " +
                        "groupLabel TEXT, " +
                        "dayOfWeek INTEGER NOT NULL, " +
                        "startTime TEXT NOT NULL, " +
                        "endTime TEXT NOT NULL, " +
                        "subgroup TEXT)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_official_blocks_owner_sourceGroupId_dayOfWeek_startTime " +
                        "ON official_blocks(owner, sourceGroupId, dayOfWeek, startTime)"
                )
            }
        }

        /**
         * v15: enlace de tareas locales con su tarea compartida de origen.
         * Cuando la app del destinatario acepta una tarea compartida (RQF-APP-46)
         * crea una copia local con `linkedSharedTaskId = sharedTaskId`. Esa
         * referencia se usa al marcarla completada para notificar al sender
         * y bloquearle nuevos toques (RQF-APP-47 + decisión de producto).
         */
        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tasks ADD COLUMN linkedSharedTaskId TEXT")
            }
        }

        /**
         * v16: marcador local de tareas compartidas por el usuario actual.
         * Cuando `shareTask` regresa exitosamente, guardamos el `sharedTaskId`
         * en la propia tarea para mostrar el badge "Compartida" y abrir la
         * hoja de toques sin depender de consultar el outbox del servidor.
         */
        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tasks ADD COLUMN sharedOutTaskId TEXT")
            }
        }

        /**
         * v17: `ownerUserId` en `shared_task_inbox` y caché local de
         * participantes (`shared_task_participants`) para mostrar a quién
         * tocar offline. El UUID del dueño se mantenía sólo en el servidor;
         * sin él, el cliente enviaba un `username` y el backend respondía
         * "Compañero inválido". Las filas existentes quedan con `ownerUserId`
         * vacío hasta el siguiente sync del inbox.
         */
        private val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE shared_task_inbox ADD COLUMN ownerUserId TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS shared_task_participants (" +
                        "sharedTaskId TEXT NOT NULL, " +
                        "userId TEXT NOT NULL, " +
                        "username TEXT NOT NULL, " +
                        "fullName TEXT NOT NULL, " +
                        "role TEXT NOT NULL, " +
                        "status TEXT NOT NULL, " +
                        "completed INTEGER NOT NULL, " +
                        "remindersSent24h INTEGER NOT NULL, " +
                        "updatedAt INTEGER NOT NULL, " +
                        "PRIMARY KEY(sharedTaskId, userId))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_shared_task_participants_sharedTaskId " +
                        "ON shared_task_participants(sharedTaskId)"
                )
            }
        }

        /**
         * v18: índices en columnas frecuentemente filtradas (owner, deletedAt, subjectName)
         * para evitar full table scans. Sin estos índices, `recalculateAllSubjectCounters()`
         * hace O(N) full scans seriales sobre la única conexión TRUNCATE, bloqueando el render
         * de datos al arrancar.
         */
        private val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS index_subjects_owner ON subjects(owner)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_subjects_deletedAt ON subjects(deletedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tasks_owner ON tasks(owner)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tasks_subjectName ON tasks(subjectName)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tasks_deletedAt ON tasks(deletedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_notes_owner ON notes(owner)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_notes_subjectName ON notes(subjectName)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_notes_deletedAt ON notes(deletedAt)")
            }
        }

        /**
         * v19: modelo viral de tareas compartidas (010_collab_viral). Añade
         * `subState` y campos del inviter a `shared_task_inbox`/`shared_task_participants`
         * y `sharedSubState` a `tasks`. Backfill: tareas locales con
         * `linkedSharedTaskId`/`sharedOutTaskId` arrancan en OPEN; las filas
         * del inbox heredan inviter del owner para no perder el push directo.
         */
        private val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tasks ADD COLUMN sharedSubState TEXT")
                db.execSQL(
                    "UPDATE tasks SET sharedSubState = 'OPEN' " +
                        "WHERE sharedSubState IS NULL AND (linkedSharedTaskId IS NOT NULL OR sharedOutTaskId IS NOT NULL)"
                )

                db.execSQL("ALTER TABLE shared_task_inbox ADD COLUMN subState TEXT NOT NULL DEFAULT 'OPEN'")
                db.execSQL("ALTER TABLE shared_task_inbox ADD COLUMN inviterUserId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE shared_task_inbox ADD COLUMN inviterUsername TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE shared_task_inbox ADD COLUMN inviterFullName TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    "UPDATE shared_task_inbox SET " +
                        "inviterUserId = ownerUserId, " +
                        "inviterUsername = ownerUsername, " +
                        "inviterFullName = ownerFullName"
                )

                db.execSQL("ALTER TABLE shared_task_participants ADD COLUMN subState TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE shared_task_participants ADD COLUMN inviterUserId TEXT NOT NULL DEFAULT ''")
            }
        }

        private const val DB_NAME = "dog_database.db"
        private const val TAG = "AppDatabase"

        /**
         * Resultado de verificar el archivo cifrado antes de pasarlo a Room.
         * Si la BD está corrupta, el archivo se preserva con sufijo `.corrupt-<ts>`
         * para evitar pérdidas silenciosas y permitir restauración posterior.
         */
        sealed class VerifyResult {
            object Fresh : VerifyResult()
            object Ok : VerifyResult()
            data class Corrupted(val quarantinedPath: String) : VerifyResult()
        }

        @Volatile
        var lastVerifyResult: VerifyResult = VerifyResult.Ok
            private set

        /**
         * Verifica integridad del archivo cifrado antes de instanciar Room.
         * Debe llamarse desde un dispatcher de IO en `DogApplication`/widgets.
         * Nunca elimina datos: si detecta corrupción los mueve a cuarentena.
         */
        fun verifyOrQuarantine(context: Context, passphrase: ByteArray): VerifyResult {
            val dbFile = context.getDatabasePath(DB_NAME)
            if (!dbFile.exists()) {
                lastVerifyResult = VerifyResult.Fresh
                return VerifyResult.Fresh
            }
            System.loadLibrary("sqlcipher")
            var db: SQLiteDatabase? = null
            val ok = try {
                db = SQLiteDatabase.openDatabase(
                    dbFile.absolutePath,
                    passphrase,
                    null,
                    SQLiteDatabase.OPEN_READONLY,
                    null
                )
                db!!.rawQuery("PRAGMA cipher_integrity_check;", null).use { cursor ->
                    var allOk = true
                    while (cursor.moveToNext()) {
                        val row = cursor.getString(0)
                        if (!row.equals("ok", ignoreCase = true)) {
                            allOk = false
                            Log.e(TAG, "cipher_integrity_check: $row")
                        }
                    }
                    allOk
                }
            } catch (e: Exception) {
                Log.e(TAG, "Falló apertura/integridad de BD cifrada", e)
                false
            } finally {
                try { db?.close() } catch (_: Exception) {}
            }
            if (ok) {
                lastVerifyResult = VerifyResult.Ok
                return VerifyResult.Ok
            }
            val suffix = ".corrupt-${System.currentTimeMillis()}"
            val parent = dbFile.parentFile
            val quarantined = java.io.File(parent, dbFile.name + suffix)
            try {
                dbFile.renameTo(quarantined)
                java.io.File(parent, "${dbFile.name}-wal").let { if (it.exists()) it.renameTo(java.io.File(parent, it.name + suffix)) }
                java.io.File(parent, "${dbFile.name}-shm").let { if (it.exists()) it.renameTo(java.io.File(parent, it.name + suffix)) }
            } catch (e: Exception) {
                Log.e(TAG, "No se pudo poner en cuarentena la BD corrupta", e)
            }
            val result = VerifyResult.Corrupted(quarantined.absolutePath)
            lastVerifyResult = result
            return result
        }

        fun getInstance(context: Context, passphrase: ByteArray): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: run {
                    System.loadLibrary("sqlcipher")
                    val factory = SupportOpenHelperFactory(passphrase)
                    // TRUNCATE mode forces Room to use a single physical connection.
                    // SQLCipher keys each physical connection once (~400 ms); with WAL
                    // mode Room opens multiple reader connections causing "Long monitor
                    // contention" at startup. A single connection serializes access at
                    // the SQLite layer — acceptable for a small local DB.
                    val instance = Room.databaseBuilder(
                        context.applicationContext,
                        AppDatabase::class.java,
                        "dog_database.db"
                    )
                        .openHelperFactory(factory)
                        .setJournalMode(JournalMode.TRUNCATE)
                        .addMigrations(
                            MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11,
                            MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15,
                            MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19
                        )
                        .fallbackToDestructiveMigration()
                        .build()
                    INSTANCE = instance
                    instance
                }
            }
        }
    }
}
