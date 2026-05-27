package dev.zihowl.dog.data.session

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.SecureRandom

class SessionManager(context: Context) {
    companion object {
        private const val PREFS_NAME = "dog_prefs"
        private const val KEY_USERNAME = "username"
        private const val KEY_ACCOUNT_USERNAME = "account_username"
        private const val KEY_ROLE = "role"
        private const val KEY_DB_PASSPHRASE = "db_passphrase"
        private const val KEY_SYNC_AES_KEY = "sync_aes_key"
        private const val KEY_IS_LOGGED_IN = "is_logged_in"
        private const val KEY_IS_GUEST_MODE = "is_guest_mode"
        private const val KEY_SERVER_URL = "server_base_url"
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_TOKEN_EXPIRES_AT = "token_expires_at"
        private const val KEY_LOCKOUT_UNTIL = "lockout_until"
        private const val KEY_PENDING_VERIFICATION_TOKEN = "pending_verification_token"
        private const val KEY_PENDING_VERIFICATION_EXPIRES_AT = "pending_verification_expires_at"
        private const val KEY_PENDING_VERIFICATION_EMAIL = "pending_verification_email"
        private const val KEY_PENDING_RESET_TOKEN = "pending_reset_token"
        private const val KEY_PENDING_RESET_EXPIRES_AT = "pending_reset_expires_at"
        private const val KEY_PENDING_RESET_EMAIL = "pending_reset_email"
        private const val KEY_SELECTED_GROUP_ID = "selected_group_id"
        private const val KEY_SELECTED_SUBGROUP_ID = "selected_subgroup_id"
        private const val KEY_SCHEDULE_CONFIG_JSON = "schedule_config_json"
        private const val KEY_ACCOUNT_KEY = "account_key"
        private const val KEY_BACKUP_KEY = "backup_key"
        private const val KEY_LAST_BACKUP_AT = "last_backup_at"
        private const val KEY_LAST_CORRUPTION_AT = "last_corruption_at"
        private const val KEY_LAST_QUARANTINED_DB_PATH = "last_quarantined_db_path"
        private const val KEY_CLEAN_SHUTDOWN = "clean_shutdown"
        private const val KEY_LAST_INTEGRITY_CHECK_AT = "last_integrity_check_at"
        private const val KEY_PENDING_FCM_TOKEN = "pending_fcm_token"
        private const val KEY_REGISTERED_FCM_TOKEN = "registered_fcm_token"
        private const val KEY_LAST_NOTIF_EVENT_AT = "last_notif_event_at"
        const val ROLE_ALUMNO = "alumno"
        const val ROLE_DOCENTE = "docente"
        const val ROLE_UNSUPPORTED = "unsupported"
        private const val DEFAULT_ROLE = ROLE_ALUMNO
        /** Clave de propietario para los datos creados en modo invitado. */
        const val GUEST_KEY = "__guest__"
    }

    private val prefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Exception) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    var username: String
        get() = prefs.getString(KEY_USERNAME, "Alumno") ?: "Alumno"
        set(value) = prefs.edit().putString(KEY_USERNAME, value).apply()

    /**
     * Nombre de usuario único de la cuenta (handle elegido en el registro).
     * `null` en modo invitado o en sesiones previas a este campo.
     */
    var accountUsername: String?
        get() = prefs.getString(KEY_ACCOUNT_USERNAME, null)
        set(value) = prefs.edit().putString(KEY_ACCOUNT_USERNAME, value).apply()

    var role: String
        get() = prefs.getString(KEY_ROLE, DEFAULT_ROLE) ?: DEFAULT_ROLE
        set(value) = prefs.edit().putString(KEY_ROLE, value).apply()

    var isLoggedIn: Boolean
        get() = prefs.getBoolean(KEY_IS_LOGGED_IN, false)
        set(value) = prefs.edit().putBoolean(KEY_IS_LOGGED_IN, value).apply()

    var isGuestMode: Boolean
        get() = prefs.getBoolean(KEY_IS_GUEST_MODE, false)
        set(value) = prefs.edit().putBoolean(KEY_IS_GUEST_MODE, value).apply()

    var serverBaseUrl: String?
        get() = prefs.getString(KEY_SERVER_URL, null)
        set(value) = prefs.edit().putString(KEY_SERVER_URL, value).apply()

    var accessToken: String?
        get() = prefs.getString(KEY_ACCESS_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_ACCESS_TOKEN, value).apply()

    var tokenExpiresAt: Long
        get() = prefs.getLong(KEY_TOKEN_EXPIRES_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_TOKEN_EXPIRES_AT, value).apply()

    var lockoutUntilEpochMs: Long
        get() = prefs.getLong(KEY_LOCKOUT_UNTIL, 0L)
        set(value) = prefs.edit().putLong(KEY_LOCKOUT_UNTIL, value).apply()

    var pendingVerificationToken: String?
        get() = prefs.getString(KEY_PENDING_VERIFICATION_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_PENDING_VERIFICATION_TOKEN, value).apply()

    var pendingVerificationExpiresAt: Long
        get() = prefs.getLong(KEY_PENDING_VERIFICATION_EXPIRES_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_PENDING_VERIFICATION_EXPIRES_AT, value).apply()

    var pendingVerificationEmail: String?
        get() = prefs.getString(KEY_PENDING_VERIFICATION_EMAIL, null)
        set(value) = prefs.edit().putString(KEY_PENDING_VERIFICATION_EMAIL, value).apply()

    var pendingResetToken: String?
        get() = prefs.getString(KEY_PENDING_RESET_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_PENDING_RESET_TOKEN, value).apply()

    var pendingResetExpiresAt: Long
        get() = prefs.getLong(KEY_PENDING_RESET_EXPIRES_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_PENDING_RESET_EXPIRES_AT, value).apply()

    var pendingResetEmail: String?
        get() = prefs.getString(KEY_PENDING_RESET_EMAIL, null)
        set(value) = prefs.edit().putString(KEY_PENDING_RESET_EMAIL, value).apply()

    /** Token FCM aún no enviado al backend (cuando se rota sin sesión activa). */
    var pendingFcmToken: String?
        get() = prefs.getString(KEY_PENDING_FCM_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_PENDING_FCM_TOKEN, value).apply()

    /** Último token FCM ya registrado en backend, para evitar reenvíos. */
    var registeredFcmToken: String?
        get() = prefs.getString(KEY_REGISTERED_FCM_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_REGISTERED_FCM_TOKEN, value).apply()

    /** Marca ISO-8601 del último evento durable de notificación procesado. */
    var lastNotificationEventAt: String?
        get() = prefs.getString(KEY_LAST_NOTIF_EVENT_AT, null)
        set(value) = prefs.edit().putString(KEY_LAST_NOTIF_EVENT_AT, value).apply()

    /** Grupo padre (tronco común) elegido por el alumno. -1 = sin selección. */
    var selectedGroupId: Int
        get() = prefs.getInt(KEY_SELECTED_GROUP_ID, -1)
        set(value) = prefs.edit().putInt(KEY_SELECTED_GROUP_ID, value).apply()

    /** Subgrupo (carrera) elegido por el alumno. -1 = sin selección. */
    var selectedSubgroupId: Int
        get() = prefs.getInt(KEY_SELECTED_SUBGROUP_ID, -1)
        set(value) = prefs.edit().putInt(KEY_SELECTED_SUBGROUP_ID, value).apply()

    /**
     * JSON con la personalización del horario del alumno: materias oficiales
     * descartadas (adelantadas) y materias arrastradas de otros grupos.
     */
    var scheduleConfigJson: String?
        get() = prefs.getString(KEY_SCHEDULE_CONFIG_JSON, null)
        set(value) = prefs.edit().putString(KEY_SCHEDULE_CONFIG_JSON, value).apply()

    /**
     * Clave estable de cuenta (email del usuario). Es el `owner` de todos los
     * registros locales. En modo invitado no se fija; ver [currentOwner].
     */
    var accountKey: String?
        get() = prefs.getString(KEY_ACCOUNT_KEY, null)
        set(value) = prefs.edit().putString(KEY_ACCOUNT_KEY, value).apply()

    /**
     * Clave AES-256 (Base64) derivada de la contraseña para cifrar el respaldo.
     * Solo vive mientras dura la sesión; nunca se envía al servidor.
     */
    var backupKeyBase64: String?
        get() = prefs.getString(KEY_BACKUP_KEY, null)
        set(value) = prefs.edit().putString(KEY_BACKUP_KEY, value).apply()

    /**
     * Epoch ms del último respaldo subido por ESTE dispositivo. Se usa para
     * decidir, por Última Escritura Gana, si el perfil del respaldo remoto es
     * más reciente que el local.
     */
    var lastBackupAt: Long
        get() = prefs.getLong(KEY_LAST_BACKUP_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_BACKUP_AT, value).apply()

    /**
     * Marca temporal de la última vez que se detectó una BD local corrupta y
     * se puso en cuarentena. La MainActivity la usa para mostrar un aviso una
     * sola vez y luego limpiar el flag.
     */
    var lastCorruptionAt: Long
        get() = prefs.getLong(KEY_LAST_CORRUPTION_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_CORRUPTION_AT, value).apply()

    var lastQuarantinedDbPath: String?
        get() = prefs.getString(KEY_LAST_QUARANTINED_DB_PATH, null)
        set(value) = prefs.edit().putString(KEY_LAST_QUARANTINED_DB_PATH, value).apply()

    /**
     * `false` mientras el proceso está vivo; se pone en `true` sólo cuando
     * ProcessLifecycleOwner emite ON_STOP. Si al siguiente arranque el flag
     * sigue en `false`, hubo un cierre anómalo (kill por el sistema, crash,
     * batería) y conviene ejecutar `cipher_integrity_check`.
     */
    var cleanShutdown: Boolean
        get() = prefs.getBoolean(KEY_CLEAN_SHUTDOWN, true)
        set(value) = prefs.edit().putBoolean(KEY_CLEAN_SHUTDOWN, value).apply()

    var lastIntegrityCheckAt: Long
        get() = prefs.getLong(KEY_LAST_INTEGRITY_CHECK_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_INTEGRITY_CHECK_AT, value).apply()

    /** Propietario actual de los datos: la cuenta si hay sesión, o invitado. */
    fun currentOwner(): String = accountKey?.takeIf { it.isNotBlank() } ?: GUEST_KEY

    /**
     * Marca si el horario oficial ya se materializó al menos una vez para
     * [owner]. Permite distinguir "primer arranque" (no notificar) de
     * "estado oculto" (sí notificar al republicar). Scope por owner para
     * no mezclar cuentas en el mismo dispositivo.
     */
    fun hasSyncedScheduleFor(owner: String): Boolean =
        prefs.getBoolean("schedule_synced_once_$owner", false)

    fun markScheduleSyncedFor(owner: String) {
        prefs.edit().putBoolean("schedule_synced_once_$owner", true).apply()
    }

    /**
     * Borra la flag para que el siguiente sync se trate como bootstrap. Debe
     * llamarse cuando se eliminan los `official_blocks` del owner (logout,
     * invalidación de sesión); de lo contrario el syncer compara contra un
     * `before` vacío con flag puesta y emite "Materia añadida" para cada
     * materia del servidor.
     */
    fun clearScheduleSyncedFor(owner: String) {
        prefs.edit().remove("schedule_synced_once_$owner").apply()
    }

    fun getDbPassphrase(): ByteArray {
        var passphrase = prefs.getString(KEY_DB_PASSPHRASE, null)
        if (passphrase == null) {
            passphrase = generatePassphrase()
            prefs.edit().putString(KEY_DB_PASSPHRASE, passphrase).apply()
        }
        return passphrase.toByteArray(Charsets.UTF_8)
    }

    fun getSyncAesKey(): ByteArray {
        val stored = prefs.getString(KEY_SYNC_AES_KEY, null)
        if (stored != null) {
            return Base64.decode(stored, Base64.NO_WRAP)
        }
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        prefs.edit().putString(KEY_SYNC_AES_KEY, Base64.encodeToString(key, Base64.NO_WRAP)).apply()
        return key
    }

    private fun generatePassphrase(): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!@#$%^&*"
        return (1..32)
            .map { chars.random() }
            .joinToString("")
    }

    fun clear() {
        prefs.edit().clear().apply()
    }
}
