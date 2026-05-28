package dev.zihowl.dog.data.repository

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.switchMap
import dev.zihowl.dog.data.local.ManualEventDao
import dev.zihowl.dog.data.local.NoteDao
import dev.zihowl.dog.data.local.NotificationDao
import dev.zihowl.dog.data.local.OfficialBlockDao
import dev.zihowl.dog.data.local.SharedTaskDao
import dev.zihowl.dog.data.local.SharedTaskParticipantDao
import dev.zihowl.dog.data.local.SubjectDao
import dev.zihowl.dog.data.local.SyncQueueDao
import dev.zihowl.dog.data.local.TaskDao
import dev.zihowl.dog.data.model.ManualEvent
import dev.zihowl.dog.data.model.Note
import dev.zihowl.dog.data.model.Notification
import dev.zihowl.dog.data.model.OfficialBlock
import dev.zihowl.dog.data.model.SharedTaskInbox
import dev.zihowl.dog.data.model.SharedTaskParticipantCache
import dev.zihowl.dog.data.model.Subject
import dev.zihowl.dog.data.model.SyncQueueItem
import dev.zihowl.dog.data.model.Task
import dev.zihowl.dog.data.remote.CollaborationClient
import dev.zihowl.dog.utils.Aes256Crypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

class DogRepository(
    private val subjectDao: SubjectDao,
    private val taskDao: TaskDao,
    private val noteDao: NoteDao,
    private val manualEventDao: ManualEventDao,
    private val syncQueueDao: SyncQueueDao,
    private val notificationDao: NotificationDao,
    private val sharedTaskDao: SharedTaskDao,
    private val sharedTaskParticipantDao: SharedTaskParticipantDao,
    private val officialBlockDao: OfficialBlockDao,
    private val syncKeyProvider: (() -> ByteArray)? = null,
    initialOwner: String = ""
) {
    /**
     * Propietario activo de los datos. Los LiveData expuestos a la UI se
     * recalculan automáticamente cuando cambia (cambio de cuenta / logout).
     */
    private val activeOwner = MutableLiveData(initialOwner)

    /**
     * Serializa las re-sincronizaciones del horario oficial. [syncOfficialSubjects]
     * borra y reinserta las materias oficiales en pasos separados (no es una
     * transacción atómica); si dos sincronizaciones se solapan —p. ej. el guardado
     * de "Mi grupo y materias" y el re-sync que dispara MainActivity al pasar el
     * estado a "Sincronizado"— sus borrados e inserciones se intercalan y las
     * materias quedan duplicadas. Este mutex obliga a que se ejecuten una tras otra.
     */
    private val officialSyncMutex = Mutex()

    /** Fija qué cuenta ve la UI. Debe llamarse al iniciar sesión o en MainActivity. */
    fun setActiveOwner(owner: String) {
        if (activeOwner.value != owner) activeOwner.postValue(owner)
    }

    fun currentActiveOwner(): String = activeOwner.value ?: ""

    private fun now() = System.currentTimeMillis()

    private fun enc(value: String?): String? {
        if (value.isNullOrEmpty()) return value
        val key = syncKeyProvider?.invoke() ?: return value
        return Aes256Crypto.encrypt(value, key) ?: value
    }

    private fun enqueue(
        entityType: String,
        entityId: Int,
        operation: String,
        owner: String,
        build: JSONObject.() -> Unit
    ) {
        val payload = JSONObject().apply {
            put("id", entityId)
            put("encrypted", syncKeyProvider != null)
            build()
        }
        syncQueueDao.insert(
            SyncQueueItem(
                entityType = entityType,
                entityId = entityId,
                operation = operation,
                payloadJson = payload.toString(),
                owner = owner
            )
        )
    }

    val allSubjects: LiveData<List<Subject>> =
        activeOwner.switchMap { subjectDao.getAllForOwnerLive(it) }
    val allTasks: LiveData<List<Task>> =
        activeOwner.switchMap { taskDao.getAllForOwnerLive(it) }
    val allNotes: LiveData<List<Note>> =
        activeOwner.switchMap { noteDao.getAllForOwnerLive(it) }

    suspend fun subjectExists(name: String): Boolean {
        return withContext(Dispatchers.IO) {
            subjectDao.exists(name)
        }
    }

    suspend fun addSubject(
        name: String,
        professorName: String,
        schedule: String,
        owner: String = "",
        groupLabel: String? = null
    ): Boolean {
        return withContext(Dispatchers.IO) {
            if (subjectDao.exists(name)) {
                false
            } else {
                subjectDao.insert(
                    Subject(
                        name = name,
                        professorName = professorName,
                        schedule = schedule,
                        owner = owner,
                        groupLabel = groupLabel,
                        uuid = UUID.randomUUID().toString(),
                        updatedAt = now()
                    )
                )
                true
            }
        }
    }

    suspend fun updateSubject(
        subject: Subject,
        newName: String,
        newProfessorName: String,
        newSchedule: String,
        newGroupLabel: String? = subject.groupLabel
    ) {
        withContext(Dispatchers.IO) {
            val oldName = subject.name
            val updated = subject.copy(
                name = newName,
                professorName = newProfessorName,
                schedule = newSchedule,
                groupLabel = newGroupLabel,
                uuid = subject.uuid.ifBlank { UUID.randomUUID().toString() },
                updatedAt = now()
            )
            subjectDao.update(updated)
            if (oldName != newName) {
                taskDao.getBySubjectName(oldName).forEach { task ->
                    taskDao.update(task.copy(subjectName = newName, updatedAt = now()))
                }
                noteDao.getBySubjectName(oldName).forEach { note ->
                    noteDao.update(note.copy(subjectName = newName, updatedAt = now()))
                }
            }
        }
    }

    /**
     * Borra una materia. Las materias oficiales se eliminan físicamente (se
     * regeneran del catálogo); las manuales se marcan como tombstone para que
     * el borrado se propague vía respaldo (LWW).
     */
    private fun softDeleteSubject(subject: Subject) {
        if (subject.isOfficial) {
            subjectDao.delete(subject)
        } else {
            subjectDao.update(subject.copy(deletedAt = now(), updatedAt = now()))
        }
    }

    private fun softDeleteTasks(tasks: List<Task>) {
        tasks.forEach { taskDao.update(it.copy(deletedAt = now(), updatedAt = now())) }
    }

    private fun softDeleteNotes(notes: List<Note>) {
        notes.forEach { noteDao.update(it.copy(deletedAt = now(), updatedAt = now())) }
    }

    suspend fun deleteSubjects(subjects: List<Subject>) {
        withContext(Dispatchers.IO) {
            subjects.forEach { softDeleteSubject(it) }
        }
    }

    suspend fun disassociateAndDeleteSubject(subjectId: Int) {
        withContext(Dispatchers.IO) {
            val subject = subjectDao.getById(subjectId) ?: return@withContext
            taskDao.getBySubjectName(subject.name).forEach { task ->
                taskDao.update(task.copy(subjectName = null, updatedAt = now()))
            }
            noteDao.getBySubjectName(subject.name).forEach { note ->
                noteDao.update(note.copy(subjectName = null, updatedAt = now()))
            }
            softDeleteSubject(subject)
        }
    }

    suspend fun deleteSubjectWithContent(subjectId: Int) {
        withContext(Dispatchers.IO) {
            val subject = subjectDao.getById(subjectId) ?: return@withContext
            softDeleteTasks(taskDao.getBySubjectName(subject.name))
            softDeleteNotes(noteDao.getBySubjectName(subject.name))
            softDeleteSubject(subject)
        }
    }

    suspend fun disassociateAndDeleteSubjects(subjectIds: List<Int>) {
        withContext(Dispatchers.IO) {
            subjectIds.forEach { subjectId ->
                val subject = subjectDao.getById(subjectId) ?: return@forEach
                taskDao.getBySubjectName(subject.name).forEach { task ->
                    taskDao.update(task.copy(subjectName = null, updatedAt = now()))
                }
                noteDao.getBySubjectName(subject.name).forEach { note ->
                    noteDao.update(note.copy(subjectName = null, updatedAt = now()))
                }
                softDeleteSubject(subject)
            }
        }
    }

    suspend fun deleteSubjectsWithContent(subjectIds: List<Int>) {
        withContext(Dispatchers.IO) {
            subjectIds.forEach { subjectId ->
                val subject = subjectDao.getById(subjectId) ?: return@forEach
                softDeleteTasks(taskDao.getBySubjectName(subject.name))
                softDeleteNotes(noteDao.getBySubjectName(subject.name))
                softDeleteSubject(subject)
            }
        }
    }

    /**
     * Reemplaza las materias oficiales locales con las derivadas de los
     * bloques de horario publicados [slots]. Las materias cuyo nombre esté en
     * [discardedNames] (adelantadas por el alumno) se omiten. Si ya existe una
     * materia manual con el mismo nombre, se conserva la manual y se omite la
     * oficial para no pisar el contenido del usuario.
     *
     * @return nombres de materias oficiales que colisionaron con materias
     *   manuales (no se materializaron).
     */
    suspend fun syncOfficialSubjects(
        slots: List<dev.zihowl.dog.data.remote.CatalogClient.RemoteSlot>,
        discardedNames: Set<String>,
        owner: String,
        weekDays: List<String>
    ): List<String> {
        return officialSyncMutex.withLock {
            withContext(Dispatchers.IO) {
            val collisions = mutableListOf<String>()
            subjectDao.deleteAllOfficialForOwner(owner)
            officialBlockDao.deleteAllForOwner(owner)

            // Persiste el snapshot por bloque del horario publicado: la
            // comparación a nivel de slot (sourceGroupId|day|startTime) entre
            // sincronizaciones es lo que permite detectar reemplazos de
            // materia y cambios de salón de un bloque específico.
            val nonDiscarded = slots.filter { it.subjectName !in discardedNames }
            if (nonDiscarded.isNotEmpty()) {
                officialBlockDao.insertAll(nonDiscarded.map { slot ->
                    OfficialBlock(
                        owner = owner,
                        sourceGroupId = slot.groupId,
                        subjectId = slot.subjectId,
                        subjectName = slot.subjectName,
                        professorName = slot.teacherName,
                        classroom = slot.classroomName?.let { room ->
                            slot.buildingName?.let { "$it:$room" } ?: room
                        },
                        groupLabel = slot.groupName?.let { gName ->
                            slot.subgroup?.takeIf { it.isNotBlank() }
                                ?.let { sub -> "$gName-$sub" } ?: gName
                        },
                        dayOfWeek = slot.dayOfWeek,
                        startTime = slot.startTime,
                        endTime = slot.endTime,
                        subgroup = slot.subgroup
                    )
                })
            }

            val bySubject = nonDiscarded.groupBy { it.subjectName }

            for ((name, subjectSlots) in bySubject) {
                val existing = subjectDao.getByNameForOwner(name, owner)
                if (existing != null && !existing.isOfficial) {
                    collisions.add(name)
                    continue
                }
                val schedule = subjectSlots
                    .distinctBy { listOf(it.dayOfWeek, it.startTime, it.endTime) }
                    .sortedWith(compareBy({ it.dayOfWeek }, { it.startTime }))
                    .joinToString("\n") { slot ->
                        val day = weekDays.getOrNull(slot.dayOfWeek - 1) ?: ""
                        val start = slot.startTime.take(5)
                        val end = slot.endTime.take(5)
                        "$day $start - $end"
                    }
                val professor = subjectSlots
                    .firstNotNullOfOrNull { it.teacherName }
                val classroom = subjectSlots
                    .firstNotNullOfOrNull { slot ->
                        slot.classroomName?.let { room ->
                            slot.buildingName?.let { "$it:$room" } ?: room
                        }
                    }
                val groupLabel = subjectSlots
                    .firstNotNullOfOrNull { slot ->
                        slot.groupName?.let { gName ->
                            slot.subgroup?.takeIf { it.isNotBlank() }
                                ?.let { sub -> "$gName-$sub" } ?: gName
                        }
                    }
                subjectDao.insert(
                    Subject(
                        name = name,
                        professorName = professor,
                        schedule = schedule,
                        owner = owner,
                        isOfficial = true,
                        sourceGroupId = subjectSlots.first().groupId,
                        classroom = classroom,
                        groupLabel = groupLabel
                    )
                )
            }
            collisions
            }
        }
    }

    suspend fun getTasksForSubject(subjectName: String): List<Task> {
        return withContext(Dispatchers.IO) {
            taskDao.getBySubjectName(subjectName)
        }
    }

    suspend fun getNotesForSubject(subjectName: String): List<Note> {
        return withContext(Dispatchers.IO) {
            noteDao.getBySubjectName(subjectName)
        }
    }

    private fun enqueueTask(task: Task, op: String) {
        enqueue(SyncQueueItem.TYPE_TASK, task.id, op, task.owner) {
            put("title", task.title)
            put("description", enc(task.description))
            put("dueDate", task.dueDate?.time)
            put("status", task.status)
            put("subjectName", task.subjectName)
            put("priority", task.priority)
        }
    }

    suspend fun addTask(task: Task): Task {
        return withContext(Dispatchers.IO) {
            val stamped = task.copy(
                uuid = task.uuid.ifBlank { UUID.randomUUID().toString() },
                updatedAt = now()
            )
            val rowId = taskDao.insert(stamped)
            val saved = if (stamped.id == 0) stamped.copy(id = rowId.toInt()) else stamped
            enqueueTask(saved, SyncQueueItem.OP_INSERT)
            saved
        }
    }

    suspend fun updateTask(task: Task) {
        withContext(Dispatchers.IO) {
            val stamped = task.copy(
                uuid = task.uuid.ifBlank { UUID.randomUUID().toString() },
                updatedAt = now()
            )
            taskDao.update(stamped)
            enqueueTask(stamped, SyncQueueItem.OP_UPDATE)
        }
    }

    suspend fun deleteTasks(tasks: List<Task>) {
        withContext(Dispatchers.IO) {
            tasks.forEach { task ->
                val tombstone = task.copy(deletedAt = now(), updatedAt = now())
                taskDao.update(tombstone)
                enqueueTask(tombstone, SyncQueueItem.OP_DELETE)
            }
        }
    }

    private fun enqueueNote(note: Note, op: String) {
        enqueue(SyncQueueItem.TYPE_NOTE, note.id, op, note.owner) {
            put("title", note.title)
            put("content", enc(note.content))
            put("subjectName", note.subjectName)
            put("attachmentName", enc(note.attachmentName))
            put("attachmentSize", note.attachmentSize)
        }
    }

    suspend fun addNote(note: Note) {
        withContext(Dispatchers.IO) {
            val stamped = note.copy(
                uuid = note.uuid.ifBlank { UUID.randomUUID().toString() },
                updatedAt = now()
            )
            val rowId = noteDao.insert(stamped)
            val saved = if (stamped.id == 0) stamped.copy(id = rowId.toInt()) else stamped
            enqueueNote(saved, SyncQueueItem.OP_INSERT)
        }
    }

    suspend fun updateNote(note: Note) {
        withContext(Dispatchers.IO) {
            val stamped = note.copy(
                uuid = note.uuid.ifBlank { UUID.randomUUID().toString() },
                updatedAt = now()
            )
            noteDao.update(stamped)
            enqueueNote(stamped, SyncQueueItem.OP_UPDATE)
        }
    }

    suspend fun deleteNotes(notes: List<Note>) {
        withContext(Dispatchers.IO) {
            notes.forEach { note ->
                val tombstone = note.copy(deletedAt = now(), updatedAt = now())
                noteDao.update(tombstone)
                enqueueNote(tombstone, SyncQueueItem.OP_DELETE)
            }
        }
    }

    suspend fun getAllSubjectsList(owner: String = ""): List<Subject> {
        return withContext(Dispatchers.IO) {
            if (owner.isBlank()) subjectDao.getAllList() else subjectDao.getAllForOwner(owner)
        }
    }

    suspend fun getAllTasksList(owner: String = ""): List<Task> {
        return withContext(Dispatchers.IO) {
            if (owner.isBlank()) taskDao.getAllList() else taskDao.getAllForOwner(owner)
        }
    }

    suspend fun getAllNotesList(owner: String = ""): List<Note> {
        return withContext(Dispatchers.IO) {
            if (owner.isBlank()) noteDao.getAllList() else noteDao.getAllForOwner(owner)
        }
    }

    suspend fun recalculateSubjectCounters(subjectName: String) {
        withContext(Dispatchers.IO) {
            val subject = subjectDao.getByName(subjectName) ?: return@withContext
            val pendingCount = taskDao.getBySubjectName(subjectName).count { it.status == Task.STATUS_PENDING }
            val notesCount = noteDao.getBySubjectName(subjectName).size
            subjectDao.update(subject.copy(tasksPending = pendingCount, notesCount = notesCount))
        }
    }

    suspend fun recalculateAllSubjectCounters() {
        withContext(Dispatchers.IO) {
            val subjects = subjectDao.getAllList()
            if (subjects.isEmpty()) return@withContext
            val taskCounts = taskDao.countPendingBySubjectName()
                .associate { it.subjectName to it.count }
            val noteCounts = noteDao.countBySubjectName()
                .associate { it.subjectName to it.count }
            subjects.forEach { subject ->
                val pending = taskCounts[subject.name] ?: 0
                val notes = noteCounts[subject.name] ?: 0
                if (subject.tasksPending != pending || subject.notesCount != notes) {
                    subjectDao.update(subject.copy(tasksPending = pending, notesCount = notes))
                }
            }
        }
    }

    val allManualEvents: LiveData<List<ManualEvent>> =
        activeOwner.switchMap { manualEventDao.getAllForOwnerLive(it) }

    private fun enqueueManualEvent(event: ManualEvent, op: String) {
        enqueue(SyncQueueItem.TYPE_MANUAL_EVENT, event.id, op, event.owner) {
            put("title", enc(event.title))
            put("location", enc(event.location))
            put("startTime", event.startTime)
            put("endTime", event.endTime)
            put("frequencyType", event.frequencyType)
            put("dayOfWeek", event.dayOfWeek)
            put("date", event.date?.time)
        }
    }

    suspend fun addManualEvent(event: ManualEvent) {
        withContext(Dispatchers.IO) {
            val stamped = event.copy(
                uuid = event.uuid.ifBlank { UUID.randomUUID().toString() },
                updatedAt = now()
            )
            val rowId = manualEventDao.insert(stamped)
            val saved = if (stamped.id == 0) stamped.copy(id = rowId.toInt()) else stamped
            enqueueManualEvent(saved, SyncQueueItem.OP_INSERT)
        }
    }

    suspend fun updateManualEvent(event: ManualEvent) {
        withContext(Dispatchers.IO) {
            val stamped = event.copy(
                uuid = event.uuid.ifBlank { UUID.randomUUID().toString() },
                updatedAt = now()
            )
            manualEventDao.update(stamped)
            enqueueManualEvent(stamped, SyncQueueItem.OP_UPDATE)
        }
    }

    suspend fun deleteManualEvents(events: List<ManualEvent>) {
        withContext(Dispatchers.IO) {
            events.forEach { event ->
                val tombstone = event.copy(deletedAt = now(), updatedAt = now())
                manualEventDao.update(tombstone)
                enqueueManualEvent(tombstone, SyncQueueItem.OP_DELETE)
            }
        }
    }

    suspend fun getManualEventsByDayOfWeek(dayOfWeek: Int): List<ManualEvent> {
        return withContext(Dispatchers.IO) {
            manualEventDao.getByDayOfWeek(dayOfWeek)
        }
    }

    suspend fun getManualEventsByDate(date: java.util.Date): List<ManualEvent> {
        return withContext(Dispatchers.IO) {
            manualEventDao.getByDate(date.time)
        }
    }

    suspend fun getAllManualEventsList(owner: String = ""): List<ManualEvent> {
        return withContext(Dispatchers.IO) {
            if (owner.isBlank()) manualEventDao.getAllList() else manualEventDao.getAllForOwner(owner)
        }
    }

    suspend fun getPendingSyncCount(owner: String): Int {
        return withContext(Dispatchers.IO) {
            syncQueueDao.getPendingCountForOwner(owner)
        }
    }

    suspend fun getPendingSyncItems(owner: String): List<SyncQueueItem> {
        return withContext(Dispatchers.IO) {
            syncQueueDao.getAllListForOwner(owner)
        }
    }

    suspend fun enqueueSyncItem(item: SyncQueueItem) {
        withContext(Dispatchers.IO) {
            syncQueueDao.insert(item)
        }
    }

    suspend fun clearSyncQueue(owner: String) {
        withContext(Dispatchers.IO) {
            syncQueueDao.clearForOwner(owner)
        }
    }

    /** Número total de registros locales (materias/tareas/notas/eventos) de [owner]. */
    suspend fun countRecordsForOwner(owner: String): Int {
        return withContext(Dispatchers.IO) {
            subjectDao.countForOwner(owner) +
                taskDao.countForOwner(owner) +
                noteDao.countForOwner(owner) +
                manualEventDao.countForOwner(owner)
        }
    }

    /** Reasigna todos los registros de [from] a [to] (migración invitado→cuenta). */
    suspend fun reassignOwner(from: String, to: String) {
        withContext(Dispatchers.IO) {
            subjectDao.reassignOwner(from, to)
            taskDao.reassignOwner(from, to)
            noteDao.reassignOwner(from, to)
            manualEventDao.reassignOwner(from, to)
            syncQueueDao.reassignOwner(from, to)
            notificationDao.reassignOwner(from, to)
            sharedTaskDao.reassignOwner(from, to)
            officialBlockDao.reassignOwner(from, to)
        }
    }

    /** Borra todos los datos locales de [owner] (logout tras respaldo confirmado). */
    suspend fun deleteByOwner(owner: String) {
        withContext(Dispatchers.IO) {
            subjectDao.deleteByOwner(owner)
            taskDao.deleteByOwner(owner)
            noteDao.deleteByOwner(owner)
            manualEventDao.deleteByOwner(owner)
            syncQueueDao.clearForOwner(owner)
            notificationDao.deleteByOwner(owner)
            sharedTaskDao.deleteByOwner(owner)
            officialBlockDao.deleteByOwner(owner)
        }
    }

    /** Snapshot por bloque del último horario oficial sincronizado. */
    suspend fun getOfficialBlocks(owner: String): List<OfficialBlock> {
        return withContext(Dispatchers.IO) {
            officialBlockDao.getAllForOwner(owner)
        }
    }

    /**
     * Borra solo las materias oficiales (sincronizadas del servidor) de [owner].
     * Se usa al invalidar la sesión, para eliminar las materias "fantasma" sin
     * tocar las materias manuales, tareas ni notas del usuario.
     */
    suspend fun clearOfficialSubjects(owner: String) {
        withContext(Dispatchers.IO) {
            subjectDao.deleteAllOfficialForOwner(owner)
            officialBlockDao.deleteAllForOwner(owner)
        }
    }

    /** Materias oficiales (sincronizadas del servidor) de [owner]. */
    suspend fun getOfficialSubjects(owner: String): List<Subject> {
        return withContext(Dispatchers.IO) {
            subjectDao.getAllForOwner(owner).filter { it.isOfficial }
        }
    }

    // --- Bandeja de notificaciones (RQF-APP-27/28/29) ---

    val notifications: LiveData<List<Notification>> =
        activeOwner.switchMap { notificationDao.getAllForOwnerLive(it) }

    val unreadNotificationCount: LiveData<Int> =
        activeOwner.switchMap { notificationDao.unreadCountForOwnerLive(it) }

    /**
     * Registra una notificación si representa un cambio nuevo. Devuelve `true`
     * solo si se insertó (deduplica contra el último valor conocido para esa
     * materia y tipo de cambio, evitando avisos repetidos al re-sincronizar).
     */
    suspend fun recordNotificationIfNew(notification: Notification): Boolean {
        return withContext(Dispatchers.IO) {
            // Si la notificación está asociada a un bloque específico,
            // deduplicamos por (owner, type, blockKey) para no perder avisos
            // cuando dos bloques de la misma materia tienen el mismo valor.
            val last = if (notification.blockKey.isNotEmpty()) {
                notificationDao.latestValueForBlock(
                    notification.owner, notification.type, notification.blockKey
                )
            } else {
                notificationDao.latestValueFor(
                    notification.owner, notification.type, notification.subjectName
                )
            }
            // Si entre la última notificación del mismo tipo y ahora hubo otro
            // evento sobre el mismo bloque/materia (típicamente un TYPE_REMOVED
            // seguido de un TYPE_ADDED al republicarse), la dedup por valor ya
            // no aplica: el estado se "reseteó" y el alumno debe enterarse.
            val latestType = if (notification.blockKey.isNotEmpty()) {
                notificationDao.latestTypeForBlock(notification.owner, notification.blockKey)
            } else {
                notificationDao.latestTypeFor(notification.owner, notification.subjectName)
            }
            val stateReset = latestType != null && latestType != notification.type
            if (!stateReset && last == notification.newValue) {
                false
            } else {
                notificationDao.insert(notification)
                true
            }
        }
    }

    suspend fun markNotificationsRead(owner: String) {
        withContext(Dispatchers.IO) { notificationDao.markAllReadForOwner(owner) }
    }

    /** Descarta una notificación individual de la bandeja in-app. */
    suspend fun deleteNotification(id: Int) {
        withContext(Dispatchers.IO) { notificationDao.deleteById(id) }
    }

    /** Borra todas las notificaciones de [owner]. */
    suspend fun deleteAllNotifications(owner: String) {
        withContext(Dispatchers.IO) { notificationDao.deleteByOwner(owner) }
    }

    /** Inserta una notificación in-app sin deduplicar (toques, tareas compartidas). */
    suspend fun addNotification(notification: Notification) {
        withContext(Dispatchers.IO) { notificationDao.insert(notification) }
    }

    // --- Colaboración de tareas (RQF-APP-45/46/47) ---

    /** Bandeja local de tareas compartidas conmigo, reactiva por cuenta activa. */
    val sharedTaskInbox: LiveData<List<SharedTaskInbox>> =
        activeOwner.switchMap { sharedTaskDao.getInboxForOwnerLive(it) }

    /** Conteo reactivo de tareas compartidas pendientes (para badge del drawer). */
    val pendingSharedTaskCount: LiveData<Int> =
        activeOwner.switchMap { sharedTaskDao.pendingCountForOwnerLive(it) }

    /**
     * Ids de tareas compartidas con relación de colaboración "viva":
     * - Existe una invitación PENDING/ACCEPTED en mi bandeja (soy receptor), o
     * - Existe al menos un destinatario PENDING/ACCEPTED no archivado en mi outbox (soy dueño).
     *
     * `null` = aún no se ha sincronizado con el servidor; la UI debe asumir el
     * estado previo (mantener el badge) para no parpadear sin red.
     */
    private val _activeSharedTaskIds = MutableLiveData<Set<String>?>(null)
    val activeSharedTaskIds: LiveData<Set<String>?> = _activeSharedTaskIds

    fun setActiveSharedTaskIds(ids: Set<String>) {
        _activeSharedTaskIds.postValue(ids)
    }

    /**
     * Añade un `sharedTaskId` al set activo de forma optimista (ej. justo
     * después de un share exitoso) para que el badge "Compartida" aparezca al
     * instante en la lista de tareas sin esperar al primer `refresh()` del
     * servidor. Idempotente.
     */
    fun markSharedTaskActive(sharedTaskId: String) {
        val current = _activeSharedTaskIds.value
        if (current == null) {
            _activeSharedTaskIds.postValue(setOf(sharedTaskId))
        } else if (sharedTaskId !in current) {
            _activeSharedTaskIds.postValue(current + sharedTaskId)
        }
    }

    /**
     * Resultado de una reconciliación con el servidor para tareas compartidas.
     * Se devuelve al caller para que descifre previews y aplique filtros UI
     * sin tener que volver a pedir inbox/outbox.
     */
    data class SharedSync(
        val inbox: List<CollaborationClient.InboxItem>,
        val outbox: List<CollaborationClient.OutboxItem>
    )

    /**
     * Fuente de verdad para "qué tareas siguen vivas como compartidas": pide
     * inbox+outbox al servidor, actualiza el inbox local, recalcula el set
     * activo (`status=PENDING` o `status=ACCEPTED && subState!=UNLINKED`) y
     * limpia el vínculo de las locales huérfanas. Devuelve `null` si falla la
     * red para que el caller no toque la UI por un timeout transitorio.
     */
    suspend fun refreshSharedActiveSet(
        baseUrl: String,
        token: String,
        owner: String
    ): SharedSync? {
        val client = CollaborationClient()
        val remoteInbox = try {
            client.inbox(baseUrl, token)
        } catch (t: Throwable) {
            return null
        }
        val outboxList = try {
            client.outbox(baseUrl, token)
        } catch (t: Throwable) {
            return null
        }
        withContext(Dispatchers.IO) {
            for (item in remoteInbox) {
                sharedTaskDao.upsert(
                    SharedTaskInbox(
                        sharedTaskId = item.sharedTaskId,
                        owner = owner,
                        titlePreview = item.titlePreview,
                        scope = item.scope,
                        status = item.status,
                        subState = item.subState,
                        ownerUserId = item.ownerUserId,
                        ownerUsername = item.ownerUsername,
                        ownerFullName = item.ownerFullName,
                        inviterUserId = item.inviterUserId.orEmpty(),
                        inviterUsername = item.inviterUsername.orEmpty(),
                        inviterFullName = item.inviterFullName.orEmpty(),
                        ciphertext = item.ciphertext,
                        encKey = item.encKey
                    )
                )
            }
        }
        val active = HashSet<String>()
        for (item in remoteInbox) {
            val activeStatus = item.status == SharedTaskInbox.STATUS_PENDING ||
                item.status == SharedTaskInbox.STATUS_ACCEPTED
            val notUnlinked = item.subState != SharedTaskInbox.SUB_STATE_UNLINKED
            if (activeStatus && notUnlinked) active.add(item.sharedTaskId)
        }
        for (item in outboxList) {
            val anyActive = item.recipients.any { r ->
                r.status == "PENDING" ||
                    (r.status == "ACCEPTED" && r.subState != "UNLINKED")
            }
            if (anyActive) active.add(item.sharedTaskId)
        }
        val orphaned = localSharedTaskIds(owner) - active
        for (sid in orphaned) {
            clearSharedLinkage(owner, sid)
        }
        setActiveSharedTaskIds(active)
        return SharedSync(remoteInbox, outboxList)
    }

    /** Ids de tareas compartidas ya conocidas localmente (para detectar nuevas). */
    suspend fun knownSharedTaskIds(owner: String): Set<String> {
        return withContext(Dispatchers.IO) { sharedTaskDao.getKnownIds(owner).toSet() }
    }

    /**
     * Ids de tareas compartidas que el usuario actual mantiene vivas localmente
     * (como dueño con `sharedOutTaskId`, o como receptor con `linkedSharedTaskId`).
     * Se usa para sostener el badge "Compartida" aún cuando el inbox del
     * receptor fue descartado: la colaboración sigue viva mientras existan
     * copias locales referenciando ese `sharedTaskId`.
     */
    suspend fun localSharedTaskIds(owner: String): Set<String> {
        return withContext(Dispatchers.IO) {
            taskDao.localSharedTaskIdsForOwner(owner).toSet()
        }
    }

    /** Snapshot puntual del inbox compartido (no reactivo) para consultas únicas. */
    suspend fun sharedTaskInboxSnapshot(owner: String): List<SharedTaskInbox> {
        return withContext(Dispatchers.IO) { sharedTaskDao.getInboxForOwner(owner) }
    }

    suspend fun upsertSharedTask(item: SharedTaskInbox) {
        withContext(Dispatchers.IO) { sharedTaskDao.upsert(item) }
    }

    suspend fun updateSharedTaskStatus(sharedTaskId: String, status: String) {
        withContext(Dispatchers.IO) { sharedTaskDao.updateStatus(sharedTaskId, status) }
    }

    suspend fun deleteSharedTask(sharedTaskId: String) {
        withContext(Dispatchers.IO) { sharedTaskDao.deleteById(sharedTaskId) }
    }

    /**
     * Limpia el vínculo de colaboración cuando el usuario queda solo en la
     * tarea compartida: la copia local pasa a tarea local pura (sin badge ni
     * presencia en el listado de compartidas), preservando título/descr/estado
     * congelados en el último estado sincronizado.
     */
    suspend fun clearSharedLinkage(owner: String, sharedTaskId: String) {
        withContext(Dispatchers.IO) {
            val local = taskDao.findBySharedTaskId(owner, sharedTaskId)
            if (local != null && local.isShared()) {
                val cleaned = local.copy(
                    linkedSharedTaskId = null,
                    sharedOutTaskId = null,
                    sharedSubState = null,
                    updatedAt = now()
                )
                taskDao.update(cleaned)
                enqueueTask(cleaned, SyncQueueItem.OP_UPDATE)
            }
            sharedTaskDao.deleteById(sharedTaskId)
        }
        val current = _activeSharedTaskIds.value
        if (current != null && sharedTaskId in current) {
            _activeSharedTaskIds.postValue(current - sharedTaskId)
        }
    }

    suspend fun updateSharedTaskSubState(sharedTaskId: String, subState: String) {
        withContext(Dispatchers.IO) { sharedTaskDao.updateSubState(sharedTaskId, subState) }
    }

    suspend fun findSharedTaskInbox(sharedTaskId: String): SharedTaskInbox? {
        return withContext(Dispatchers.IO) { sharedTaskDao.findById(sharedTaskId) }
    }

    /**
     * Devuelve la tarea local vinculada a una colaboración (como dueño o
     * receptor aceptado). Se usa para reflejar bidireccionalmente el
     * `sharedSubState` al recibir cambios desde el servidor y para
     * desvincular/cerrar sin hacer desde la pantalla de Tareas.
     */
    suspend fun findTaskBySharedId(owner: String, sharedTaskId: String): Task? {
        return withContext(Dispatchers.IO) {
            taskDao.findBySharedTaskId(owner, sharedTaskId)
        }
    }

    /** Lee la caché local de participantes (para `NudgeParticipantsBottomSheet` offline). */
    suspend fun sharedTaskParticipantsCache(sharedTaskId: String): List<SharedTaskParticipantCache> {
        return withContext(Dispatchers.IO) {
            sharedTaskParticipantDao.getBySharedTaskId(sharedTaskId)
        }
    }

    /** Reemplaza atómicamente la caché de participantes de una tarea compartida. */
    suspend fun replaceSharedTaskParticipants(
        sharedTaskId: String,
        items: List<SharedTaskParticipantCache>
    ) {
        withContext(Dispatchers.IO) {
            sharedTaskParticipantDao.replaceForSharedTask(sharedTaskId, items)
        }
    }

    /**
     * Fusiona los registros de un respaldo con los datos locales aplicando
     * Última Escritura Gana (RQNF-APP-27): por cada `uuid`, gana el registro
     * con `updatedAt` mayor; en empate gana el remoto (desempate determinista).
     * Un registro ganador con `deletedAt` no nulo queda como tombstone. No
     * encola sync: la fusión proviene del propio respaldo del usuario.
     */
    suspend fun mergeBackup(
        subjects: List<Subject>,
        tasks: List<Task>,
        notes: List<Note>,
        events: List<ManualEvent>
    ) {
        withContext(Dispatchers.IO) {
            subjects.forEach { remote ->
                if (remote.uuid.isBlank()) return@forEach
                val local = subjectDao.getByUuid(remote.uuid)
                if (local == null) {
                    subjectDao.insert(remote.copy(id = 0))
                } else if (remote.updatedAt >= local.updatedAt) {
                    subjectDao.update(remote.copy(id = local.id))
                }
            }
            tasks.forEach { remote ->
                if (remote.uuid.isBlank()) return@forEach
                val local = taskDao.getByUuid(remote.uuid)
                if (local == null) {
                    taskDao.insert(remote.copy(id = 0))
                } else if (remote.updatedAt >= local.updatedAt) {
                    taskDao.update(remote.copy(id = local.id))
                }
            }
            notes.forEach { remote ->
                if (remote.uuid.isBlank()) return@forEach
                val local = noteDao.getByUuid(remote.uuid)
                if (local == null) {
                    noteDao.insert(remote.copy(id = 0))
                } else if (remote.updatedAt >= local.updatedAt) {
                    // El archivo adjunto vive en el dispositivo: se conserva la
                    // ruta local si el adjunto no cambió (BackupManager la
                    // descargará después si falta).
                    val keepPath = if (local.attachmentUuid != null &&
                        local.attachmentUuid == remote.attachmentUuid
                    ) local.attachmentPath else null
                    noteDao.update(remote.copy(id = local.id, attachmentPath = keepPath))
                }
            }
            events.forEach { remote ->
                if (remote.uuid.isBlank()) return@forEach
                val local = manualEventDao.getByUuid(remote.uuid)
                if (local == null) {
                    manualEventDao.insert(remote.copy(id = 0))
                } else if (remote.updatedAt >= local.updatedAt) {
                    manualEventDao.update(remote.copy(id = local.id))
                }
            }
            deduplicateSubjectsByName()
        }
    }

    /**
     * Tras la fusión, si dos materias vivas del mismo propietario comparten
     * nombre, conserva la de `updatedAt` mayor y marca tombstone la otra.
     */
    private fun deduplicateSubjectsByName() {
        subjectDao.getAllList()
            .filter { !it.isOfficial && it.deletedAt == null }
            .groupBy { it.owner to it.name }
            .values
            .filter { it.size > 1 }
            .forEach { group ->
                val keep = group.maxByOrNull { it.updatedAt }
                group.filter { it.id != keep?.id }.forEach { loser ->
                    subjectDao.update(loser.copy(deletedAt = now(), updatedAt = now()))
                }
            }
    }

    /** Materias del respaldo (incluye tombstones), sin las oficiales. */
    suspend fun subjectsForBackup(owner: String): List<Subject> =
        withContext(Dispatchers.IO) {
            subjectDao.getAllForOwnerIncludingDeleted(owner).filter { !it.isOfficial }
        }

    suspend fun tasksForBackup(owner: String): List<Task> =
        withContext(Dispatchers.IO) { taskDao.getAllForOwnerIncludingDeleted(owner) }

    suspend fun notesForBackup(owner: String): List<Note> =
        withContext(Dispatchers.IO) { noteDao.getAllForOwnerIncludingDeleted(owner) }

    suspend fun eventsForBackup(owner: String): List<ManualEvent> =
        withContext(Dispatchers.IO) { manualEventDao.getAllForOwnerIncludingDeleted(owner) }

    /** Actualiza una nota durante el respaldo (p. ej. para fijar attachmentUuid). */
    suspend fun updateNoteRaw(note: Note) {
        withContext(Dispatchers.IO) { noteDao.update(note) }
    }
}
