package dev.zihowl.dog.data.backup

import android.content.Context
import android.util.Base64
import dev.zihowl.dog.data.model.ManualEvent
import dev.zihowl.dog.data.model.Note
import dev.zihowl.dog.data.model.Subject
import dev.zihowl.dog.data.model.Task
import dev.zihowl.dog.data.remote.BackupClient
import dev.zihowl.dog.data.remote.UserFileClient
import dev.zihowl.dog.data.repository.DogRepository
import dev.zihowl.dog.data.session.SessionManager
import dev.zihowl.dog.utils.Aes256Crypto
import dev.zihowl.dog.utils.AttachmentUtils
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Date
import java.util.UUID

/**
 * Respalda y recupera TODA la información personal del usuario contra el
 * servidor: materias manuales, tareas, notas, eventos de agenda, perfil
 * académico, personalización del horario y los archivos adjuntos de las notas.
 *
 * El respaldo es zero-knowledge: el JSON se cifra en el dispositivo con
 * AES-256-GCM usando una clave derivada de la contraseña ([BackupCrypto]); los
 * archivos adjuntos se cifran archivo por archivo. El servidor solo almacena
 * texto cifrado.
 *
 * La restauración aplica Última Escritura Gana (RQNF-APP-27): por cada `uuid`,
 * gana el registro con `updatedAt` más reciente; los tombstones propagan los
 * borrados. Las materias oficiales no se respaldan: provienen del catálogo.
 */
class BackupManager(
    private val context: Context,
    private val repository: DogRepository,
    private val session: SessionManager,
    private val backupClient: BackupClient = BackupClient(),
    private val fileClient: UserFileClient = UserFileClient()
) {

    sealed class Result {
        data object Success : Result()
        /** No había nada que respaldar / restaurar; se considera éxito silencioso. */
        data object Empty : Result()
        data class Error(val message: String) : Result()
    }

    /** Cifra y sube al servidor todos los datos locales de [owner]. */
    suspend fun uploadBackup(owner: String): Result {
        val baseUrl = session.serverBaseUrl ?: return Result.Error("Sin servidor")
        val token = session.accessToken ?: return Result.Error("Sin sesión")
        val key = backupKey() ?: return Result.Error("Sin clave de cifrado")

        val subjects = repository.subjectsForBackup(owner)
        val tasks = repository.tasksForBackup(owner)
        var notes = repository.notesForBackup(owner)
        val events = repository.eventsForBackup(owner)

        if (subjects.isEmpty() && tasks.isEmpty() && notes.isEmpty() && events.isEmpty()) {
            session.lastBackupAt = System.currentTimeMillis()
            return Result.Empty
        }

        // Sube los adjuntos antes de serializar para que cada nota tenga ya su
        // `attachmentUuid` asignado y persistido.
        notes = backupAttachments(notes, key, baseUrl, token)

        val json = serialize(subjects, tasks, notes, events)
        val ciphertext = Aes256Crypto.encrypt(json, key)
            ?: return Result.Error("No se pudo cifrar el respaldo")

        return when (val r = backupClient.uploadBackup(baseUrl, token, ciphertext)) {
            is BackupClient.UploadResult.Success -> {
                session.lastBackupAt = System.currentTimeMillis()
                Result.Success
            }
            is BackupClient.UploadResult.Error ->
                Result.Error(r.cause?.message ?: "Error de red al respaldar")
        }
    }

    /**
     * Descarga el respaldo del servidor, lo fusiona con los datos locales
     * (Última Escritura Gana), restaura los adjuntos y el perfil académico, y
     * vuelve a subir el respaldo fusionado. Pensado para ejecutarse tras login.
     */
    suspend fun syncBackup(owner: String): Result {
        val baseUrl = session.serverBaseUrl ?: return Result.Error("Sin servidor")
        val token = session.accessToken ?: return Result.Error("Sin sesión")
        val key = backupKey() ?: return Result.Error("Sin clave de cifrado")

        val ciphertext = when (val r = backupClient.downloadBackup(baseUrl, token)) {
            is BackupClient.DownloadResult.Success -> r.ciphertext
            is BackupClient.DownloadResult.Error ->
                return Result.Error(r.cause?.message ?: "Error de red al recuperar")
        }

        if (ciphertext != null) {
            val json = Aes256Crypto.decrypt(ciphertext, key)
                ?: return Result.Error("No se pudo descifrar el respaldo")
            val parsed = runCatching { deserialize(json, owner) }.getOrNull()
                ?: return Result.Error("Respaldo corrupto")

            repository.mergeBackup(parsed.subjects, parsed.tasks, parsed.notes, parsed.events)
            restoreAttachments(owner, key, baseUrl, token)
            restoreProfile(parsed)
        }

        // Sube el estado fusionado para que el servidor quede al día.
        return when (val up = uploadBackup(owner)) {
            is Result.Error -> up
            else -> Result.Success
        }
    }

    private fun backupKey(): ByteArray? =
        session.backupKeyBase64?.let { runCatching { BackupCrypto.decodeKey(it) }.getOrNull() }

    // --- Archivos adjuntos ----------------------------------------------

    /** Tamaño máximo del adjunto en claro (RQNF-APP-47: 10 MB). */
    private val maxAttachmentBytes = 10L * 1024 * 1024

    /**
     * Sube al servidor los adjuntos de las notas vivas y borra (tombstone) los
     * de las notas eliminadas. Devuelve las notas con su `attachmentUuid` ya
     * asignado y persistido.
     */
    private suspend fun backupAttachments(
        notes: List<Note>,
        key: ByteArray,
        baseUrl: String,
        token: String
    ): List<Note> = notes.map { note ->
        if (note.deletedAt != null) {
            // Nota borrada: propaga el borrado del adjunto al servidor.
            note.attachmentUuid?.let { fileClient.deleteFile(baseUrl, token, it) }
            return@map note
        }
        val path = note.attachmentPath
        if (path.isNullOrEmpty()) return@map note
        val file = File(path)
        if (!file.exists() || file.length() > maxAttachmentBytes) return@map note

        val fileUuid = note.attachmentUuid ?: UUID.randomUUID().toString()
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@map note
        val plainBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val ciphertext = Aes256Crypto.encrypt(plainBase64, key) ?: return@map note
        val encName = Aes256Crypto.encrypt(note.attachmentName ?: "", key) ?: ""
        fileClient.uploadFile(
            baseUrl, token, fileUuid, ciphertext, encName, note.attachmentSize ?: bytes.size.toLong()
        )

        if (note.attachmentUuid == null) {
            // Persiste el uuid del adjunto sin contar como edición (no toca updatedAt).
            val stamped = note.copy(attachmentUuid = fileUuid)
            repository.updateNoteRaw(stamped)
            stamped
        } else {
            note
        }
    }

    /**
     * Descarga y reconstruye en el almacenamiento interno los adjuntos que la
     * BD referencia (`attachmentUuid`) pero cuyo archivo local falta.
     */
    private suspend fun restoreAttachments(
        owner: String,
        key: ByteArray,
        baseUrl: String,
        token: String
    ) {
        val remote = fileClient.listFiles(baseUrl, token).associateBy { it.fileUuid }
        repository.notesForBackup(owner)
            .filter { it.deletedAt == null && !it.attachmentUuid.isNullOrEmpty() }
            .forEach { note ->
                val uuid = note.attachmentUuid ?: return@forEach
                val localOk = note.attachmentPath?.let { File(it).exists() } == true
                if (localOk) return@forEach
                val meta = remote[uuid]
                if (meta == null || meta.isDeleted) return@forEach

                val full = fileClient.downloadFile(baseUrl, token, uuid) ?: return@forEach
                val cipher = full.ciphertext ?: return@forEach
                val plainBase64 = Aes256Crypto.decrypt(cipher, key) ?: return@forEach
                val bytes = runCatching { Base64.decode(plainBase64, Base64.NO_WRAP) }
                    .getOrNull() ?: return@forEach
                val name = Aes256Crypto.decrypt(full.fileName, key) ?: note.attachmentName
                val written = AttachmentUtils.writeRestoredAttachment(context, uuid, name, bytes)
                    ?: return@forEach
                repository.updateNoteRaw(
                    note.copy(
                        attachmentPath = written.absolutePath,
                        attachmentName = name ?: note.attachmentName,
                        attachmentSize = bytes.size.toLong()
                    )
                )
            }
    }

    // --- Perfil académico -----------------------------------------------

    /**
     * Aplica el perfil del respaldo (grupo, subgrupo, personalización del
     * horario) si proviene de un dispositivo que respaldó después que este.
     */
    private fun restoreProfile(parsed: Parsed) {
        val localEmpty = session.selectedGroupId <= 0 &&
            session.selectedSubgroupId <= 0 &&
            session.scheduleConfigJson.isNullOrBlank()
        if (!localEmpty && parsed.profileUpdatedAt <= session.lastBackupAt) return
        parsed.selectedGroupId?.let { session.selectedGroupId = it }
        parsed.selectedSubgroupId?.let { session.selectedSubgroupId = it }
        parsed.scheduleConfigJson?.let { session.scheduleConfigJson = it }
    }

    // --- Serialización ---------------------------------------------------

    private data class Parsed(
        val subjects: List<Subject>,
        val tasks: List<Task>,
        val notes: List<Note>,
        val events: List<ManualEvent>,
        val selectedGroupId: Int?,
        val selectedSubgroupId: Int?,
        val scheduleConfigJson: String?,
        val profileUpdatedAt: Long
    )

    private fun serialize(
        subjects: List<Subject>,
        tasks: List<Task>,
        notes: List<Note>,
        events: List<ManualEvent>
    ): String {
        val root = JSONObject()
        root.put("version", 2)
        root.put("profile", JSONObject().apply {
            put("selectedGroupId", session.selectedGroupId)
            put("selectedSubgroupId", session.selectedSubgroupId)
            put("scheduleConfigJson", session.scheduleConfigJson)
            put("updatedAt", System.currentTimeMillis())
        })
        root.put("subjects", JSONArray().apply {
            subjects.forEach { s ->
                put(JSONObject().apply {
                    put("uuid", s.uuid)
                    put("updatedAt", s.updatedAt)
                    put("deletedAt", s.deletedAt)
                    put("name", s.name)
                    put("professorName", s.professorName)
                    put("schedule", s.schedule)
                })
            }
        })
        root.put("tasks", JSONArray().apply {
            tasks.forEach { t ->
                put(JSONObject().apply {
                    put("uuid", t.uuid)
                    put("updatedAt", t.updatedAt)
                    put("deletedAt", t.deletedAt)
                    put("title", t.title)
                    put("description", t.description)
                    put("dueDate", t.dueDate?.time)
                    put("status", t.status)
                    put("subjectName", t.subjectName)
                    put("priority", t.priority)
                    put("linkedSharedTaskId", t.linkedSharedTaskId)
                })
            }
        })
        root.put("notes", JSONArray().apply {
            notes.forEach { n ->
                put(JSONObject().apply {
                    put("uuid", n.uuid)
                    put("updatedAt", n.updatedAt)
                    put("deletedAt", n.deletedAt)
                    put("title", n.title)
                    put("content", n.content)
                    put("subjectName", n.subjectName)
                    put("attachmentUuid", n.attachmentUuid)
                    put("attachmentName", n.attachmentName)
                    put("attachmentSize", n.attachmentSize)
                })
            }
        })
        root.put("events", JSONArray().apply {
            events.forEach { e ->
                put(JSONObject().apply {
                    put("uuid", e.uuid)
                    put("updatedAt", e.updatedAt)
                    put("deletedAt", e.deletedAt)
                    put("title", e.title)
                    put("location", e.location)
                    put("startTime", e.startTime)
                    put("endTime", e.endTime)
                    put("frequencyType", e.frequencyType)
                    put("dayOfWeek", e.dayOfWeek)
                    put("date", e.date?.time)
                })
            }
        })
        return root.toString()
    }

    private fun deserialize(json: String, owner: String): Parsed {
        val root = JSONObject(json)
        // Compatibilidad: los respaldos v1 no traen uuid/updatedAt.
        val legacy = root.optInt("version", 1) < 2

        fun uuidOf(o: JSONObject): String =
            o.optStringOrNull("uuid") ?: UUID.randomUUID().toString()
        fun updatedAtOf(o: JSONObject): Long =
            if (legacy) 1L else o.optLong("updatedAt", 1L)

        val subjects = root.optJSONArray("subjects").map { o ->
            Subject(
                name = o.getString("name"),
                professorName = o.optStringOrNull("professorName"),
                schedule = o.optStringOrNull("schedule"),
                owner = owner,
                uuid = uuidOf(o),
                updatedAt = updatedAtOf(o),
                deletedAt = o.optLongOrNull("deletedAt")
            )
        }
        val tasks = root.optJSONArray("tasks").map { o ->
            Task(
                title = o.getString("title"),
                description = o.optStringOrNull("description"),
                dueDate = o.optLongOrNull("dueDate")?.let { Date(it) },
                status = o.optString("status", Task.STATUS_PENDING),
                subjectName = o.optStringOrNull("subjectName"),
                owner = owner,
                priority = o.optString("priority", "MEDIUM"),
                uuid = uuidOf(o),
                updatedAt = updatedAtOf(o),
                deletedAt = o.optLongOrNull("deletedAt"),
                linkedSharedTaskId = o.optStringOrNull("linkedSharedTaskId")
            )
        }
        val notes = root.optJSONArray("notes").map { o ->
            Note(
                title = o.getString("title"),
                content = o.optStringOrNull("content"),
                subjectName = o.optStringOrNull("subjectName"),
                owner = owner,
                attachmentUuid = o.optStringOrNull("attachmentUuid"),
                attachmentName = o.optStringOrNull("attachmentName"),
                attachmentSize = o.optLongOrNull("attachmentSize"),
                uuid = uuidOf(o),
                updatedAt = updatedAtOf(o),
                deletedAt = o.optLongOrNull("deletedAt")
            )
        }
        val events = root.optJSONArray("events").map { o ->
            ManualEvent(
                title = o.getString("title"),
                location = o.optStringOrNull("location"),
                startTime = o.getString("startTime"),
                endTime = o.getString("endTime"),
                frequencyType = o.getString("frequencyType"),
                dayOfWeek = o.optIntOrNull("dayOfWeek"),
                date = o.optLongOrNull("date")?.let { Date(it) },
                owner = owner,
                uuid = uuidOf(o),
                updatedAt = updatedAtOf(o),
                deletedAt = o.optLongOrNull("deletedAt")
            )
        }
        val profile = root.optJSONObject("profile")
        return Parsed(
            subjects = subjects,
            tasks = tasks,
            notes = notes,
            events = events,
            selectedGroupId = profile?.optIntOrNull("selectedGroupId"),
            selectedSubgroupId = profile?.optIntOrNull("selectedSubgroupId"),
            scheduleConfigJson = profile?.optStringOrNull("scheduleConfigJson"),
            profileUpdatedAt = profile?.optLong("updatedAt", 0L) ?: 0L
        )
    }

    private fun <T> JSONArray?.map(transform: (JSONObject) -> T): List<T> {
        if (this == null) return emptyList()
        val out = ArrayList<T>(length())
        for (i in 0 until length()) {
            optJSONObject(i)?.let { out.add(transform(it)) }
        }
        return out
    }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

    private fun JSONObject.optLongOrNull(key: String): Long? =
        if (isNull(key)) null else optLong(key)

    private fun JSONObject.optIntOrNull(key: String): Int? =
        if (isNull(key)) null else optInt(key)
}
