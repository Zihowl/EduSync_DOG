package dev.zihowl.dog.data.repository

import android.content.Context
import dev.zihowl.dog.data.model.Notification
import dev.zihowl.dog.data.model.OfficialBlock
import dev.zihowl.dog.data.remote.CatalogClient
import dev.zihowl.dog.data.session.SessionManager
import dev.zihowl.dog.notifications.NotificationHelper
import dev.zihowl.dog.util.ScheduleFormatter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * Personalización del horario del alumno, serializada en
 * [SessionManager.scheduleConfigJson].
 *
 * @param discarded materias oficiales que el alumno adelantó/descartó.
 * @param dragged materias arrastradas de otros grupos/subgrupos (semestres
 *   anteriores reprobados), cada una con el grupo del que proviene.
 */
data class ScheduleConfig(
    val discarded: Set<String> = emptySet(),
    val dragged: List<DraggedSubject> = emptyList()
) {
    data class DraggedSubject(val groupId: Int, val name: String)

    fun toJson(): String {
        val draggedArr = JSONArray()
        dragged.forEach {
            draggedArr.put(JSONObject().put("groupId", it.groupId).put("name", it.name))
        }
        return JSONObject()
            .put("discarded", JSONArray(discarded.toList()))
            .put("dragged", draggedArr)
            .toString()
    }

    companion object {
        fun fromJson(raw: String?): ScheduleConfig {
            if (raw.isNullOrBlank()) return ScheduleConfig()
            return runCatching {
                val o = JSONObject(raw)
                val discarded = mutableSetOf<String>()
                o.optJSONArray("discarded")?.let { arr ->
                    for (i in 0 until arr.length()) discarded.add(arr.optString(i))
                }
                val dragged = mutableListOf<DraggedSubject>()
                o.optJSONArray("dragged")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val d = arr.optJSONObject(i) ?: continue
                        dragged.add(DraggedSubject(d.optInt("groupId"), d.optString("name")))
                    }
                }
                ScheduleConfig(discarded, dragged)
            }.getOrDefault(ScheduleConfig())
        }
    }
}

/**
 * Descarga del servidor los horarios publicados y materializa las materias
 * oficiales (solo lectura) en la base de datos local. Reutilizado por la
 * pantalla "Mi grupo y materias" (alumno) y por la importación automática del
 * docente.
 *
 * Además detecta los cambios de salón, horario o docente entre el estado
 * local previo y el recién descargado, y genera las notificaciones
 * correspondientes (RQF-APP-27/28/29). La detección se hace a nivel de
 * **bloque** (slot temporal `sourceGroupId|dayOfWeek|HH:MM`), de modo que:
 * - un cambio de salón identifica el bloque exacto (día/hora), no solo la
 *   materia;
 * - el reemplazo de la materia que ocupa un slot se distingue de la
 *   adición/eliminación pura;
 * - dos profesores distintos enseñando una materia con nombre común no
 *   colisionan, porque la clave de comparación incluye el slot.
 *
 * Como el snapshot por bloque vive persistido en Room (`official_blocks`),
 * la detección es offline-first: los cambios ocurridos mientras el
 * dispositivo estuvo sin servidor se notifican en la primera sincronización
 * exitosa tras recuperar el acceso.
 *
 * @param appContext contexto de aplicación para emitir la notificación del
 *   sistema. Si es `null` solo se persiste la entrada en la bandeja in-app.
 */
class OfficialScheduleSyncer(
    private val repository: DogRepository,
    private val session: SessionManager,
    private val weekDays: List<String>,
    private val catalogClient: CatalogClient = CatalogClient(),
    private val appContext: Context? = null
) {
    sealed class Result {
        object Success : Result()
        object NotConfigured : Result()
        data class Error(val message: String) : Result()
        /** El servidor rechazó la sesión: la cuenta ya no es válida. */
        object SessionInvalid : Result()
    }

    companion object {
        /**
         * Serializa todas las corridas de `applyAndNotify` del proceso. Como
         * el login dispara una corrida directa (MainActivity) y otra vía
         * WorkManager, sin este mutex podrían intercalar el snapshot
         * before/after y producir notificaciones falsas.
         */
        private val syncMutex = Mutex()
    }

    /**
     * Sincroniza el horario del alumno según su configuración guardada.
     *
     * @param notify si es `false`, materializa el snapshot sin emitir
     *   notificaciones (se usa cuando el cambio lo originó el propio usuario
     *   desde "Mi grupo y materias"; el servidor no cambió, solo la
     *   selección local).
     */
    suspend fun syncForStudent(notify: Boolean = true): Result {
        val baseUrl = session.serverBaseUrl ?: return Result.Error("Sin servidor")
        val token = session.accessToken ?: return Result.Error("Sin sesión")
        val groupId = session.selectedGroupId
        val subgroupId = session.selectedSubgroupId
        if (groupId <= 0 || subgroupId <= 0) return Result.NotConfigured

        val config = ScheduleConfig.fromJson(session.scheduleConfigJson)
        val groupIds = (listOf(groupId, subgroupId) + config.dragged.map { it.groupId })
            .distinct()

        val slots = when (val r = catalogClient.getPublishedSchedule(baseUrl, token, groupIds)) {
            is CatalogClient.ScheduleResult.Success -> r.slots
            is CatalogClient.ScheduleResult.Error ->
                return Result.Error(r.cause?.message ?: "Error de red")
            CatalogClient.ScheduleResult.Unauthorized -> return Result.SessionInvalid
        }

        // Defensa contra respuesta cruda vacía: si el servidor no devolvió
        // ningún slot para los groupIds solicitados pero localmente sí hay
        // snapshot, asume error transitorio y no toques la BD (evita "Materia
        // eliminada" en masa). Importante: no se aplica cuando la respuesta
        // tiene slots pero el combinado queda vacío por filtros del usuario
        // (descartes/grupo distinto); en ese caso la lista vacía es legítima
        // y la BD debe vaciarse.
        if (slots.isEmpty()) {
            val owner = session.currentOwner()
            val localHasData = repository.getOfficialBlocks(owner).isNotEmpty()
            if (localHasData) {
                android.util.Log.w(
                    "ScheduleSyncer",
                    "syncForStudent: respuesta cruda vacía con snapshot local; se omite"
                )
                return Result.Error("Respuesta vacía: se omite para evitar borrado")
            }
        }

        val combined = combineStudentSlots(slots, groupId, subgroupId, config)
        android.util.Log.i(
            "ScheduleSyncer",
            "syncForStudent: groupIds=$groupIds rawSlots=${slots.size} combined=${combined.size} notify=$notify"
        )
        // Huella por slot para diagnosticar discrepancias con el admin: si el
        // admin marca un bloque como "Borrador" pero aquí sigue listado,
        // significa que el filtro is_published=true del servidor no lo está
        // excluyendo (o que la mutación SetSchedulesPublished no se aplicó).
        slots.forEachIndexed { i, s ->
            android.util.Log.i(
                "ScheduleSyncer",
                "raw[$i] g=${s.groupId} d=${s.dayOfWeek} ${s.startTime.take(5)}-${s.endTime.take(5)} subj=${s.subjectName} sub=${s.subgroup ?: "-"} room=${s.classroomName ?: "-"}"
            )
        }
        combined.forEachIndexed { i, s ->
            android.util.Log.i(
                "ScheduleSyncer",
                "combined[$i] g=${s.groupId} d=${s.dayOfWeek} ${s.startTime.take(5)}-${s.endTime.take(5)} subj=${s.subjectName}"
            )
        }
        return applyAndNotify(combined, config.discarded, notify)
    }

    /** Importa automáticamente el horario publicado del docente autenticado. */
    suspend fun syncForTeacher(notify: Boolean = true): Result {
        val baseUrl = session.serverBaseUrl ?: return Result.Error("Sin servidor")
        val token = session.accessToken ?: return Result.Error("Sin sesión")

        val slots = when (val r = catalogClient.getMyTeacherSchedule(baseUrl, token)) {
            is CatalogClient.ScheduleResult.Success -> r.slots
            is CatalogClient.ScheduleResult.Error ->
                return Result.Error(r.cause?.message ?: "Error de red")
            CatalogClient.ScheduleResult.Unauthorized -> return Result.SessionInvalid
        }
        return applyAndNotify(slots, emptySet(), notify)
    }

    /**
     * Materializa el snapshot por bloque y, comparando contra el snapshot
     * previo, emite notificaciones precisas a nivel de bloque.
     *
     * Se serializa con [syncMutex] para evitar que dos corridas concurrentes
     * (MainActivity y WorkManager al login, periódico y on-resume, etc.)
     * intercalen lecturas/escrituras del snapshot y produzcan diffs ficticios.
     */
    private suspend fun applyAndNotify(
        slots: List<CatalogClient.RemoteSlot>,
        discardedNames: Set<String>,
        notify: Boolean
    ): Result = syncMutex.withLock {
        val owner = session.currentOwner()
        val before = repository.getOfficialBlocks(owner).associateBy { it.slotKey() }
        repository.syncOfficialSubjects(slots, discardedNames, owner, weekDays)
        val after = repository.getOfficialBlocks(owner).associateBy { it.slotKey() }

        // Bootstrap real: la flag es el único indicador autoritativo. Antes
        // se trataba `before.isEmpty()` como bootstrap, pero eso silenciaba
        // adiciones legítimas tras un wipe transitorio (p. ej. cuando el
        // usuario ocultó todas sus materias desde "Mi grupo y materias" y
        // luego el servidor publicó cambios).
        val flagBootstrap = !session.hasSyncedScheduleFor(owner)
        if (!notify || flagBootstrap) {
            // Solo marcamos la flag cuando realmente quedó un snapshot
            // poblado: así un fallo parcial no envenena la próxima corrida.
            if (after.isNotEmpty()) session.markScheduleSyncedFor(owner)
            return@withLock Result.Success
        }
        detectChanges(before, after, owner, discardedNames)
        Result.Success
    }

    private suspend fun detectChanges(
        before: Map<String, OfficialBlock>,
        after: Map<String, OfficialBlock>,
        owner: String,
        discardedNames: Set<String>
    ) {
        val removedSubjects = mutableSetOf<String>()
        val addedSubjects = mutableSetOf<String>()
        val newSlots = mutableListOf<OfficialBlock>()

        for ((slotKey, newBlock) in after) {
            val oldBlock = before[slotKey]
            if (oldBlock == null) {
                // Slot nuevo. Puede ser una materia totalmente nueva, un
                // bloque adicional de una materia existente, o el destino
                // de un bloque que se movió de hora (lo emparejamos abajo).
                addedSubjects.add(newBlock.subjectName)
                newSlots.add(newBlock)
                continue
            }

            if (oldBlock.subjectName != newBlock.subjectName ||
                (oldBlock.subjectId != 0 && newBlock.subjectId != 0 &&
                    oldBlock.subjectId != newBlock.subjectId)
            ) {
                // El mismo slot temporal ahora imparte otra materia. Es el
                // caso típico que confunde al alumno cuando hay dos profes
                // distintos con materias de nombre parecido: aquí se hace
                // explícito qué se reemplazó, con quién, en qué día/hora.
                buildSubjectReplaced(owner, oldBlock, newBlock)
                continue
            }

            // Misma materia en el slot: detectar cambios de docente / salón /
            // grupo / hora de fin. El horario general (inicio) no cambia porque
            // la clave es day+start.
            buildChange(
                owner, newBlock, Notification.TYPE_TEACHER,
                oldBlock.professorName, newBlock.professorName
            )
            buildChange(
                owner, newBlock, Notification.TYPE_ROOM,
                oldBlock.classroom, newBlock.classroom
            )
            buildChange(
                owner, newBlock, Notification.TYPE_GROUP,
                oldBlock.groupLabel, newBlock.groupLabel
            )
            // Si todo lo demás es igual pero ampliaron o acortaron la hora de fin
            buildChange(
                owner, newBlock, Notification.TYPE_SCHEDULE,
                oldBlock.endTime.take(5), newBlock.endTime.take(5)
            )
        }

        // Slots desaparecidos. Antes de tratarlos como eliminación, intentar
        // emparejarlos con slots nuevos de la misma materia: si existe un
        // nuevo bloque para esa materia, es un cambio de horario (el bloque
        // se movió de día/hora), no una eliminación.
        val afterSubjects = after.values.map { it.subjectName }.toSet()
        val unmatchedNewBySubject = newSlots.groupByTo(mutableMapOf()) { it.subjectName }
        for ((slotKey, oldBlock) in before) {
            if (slotKey in after) continue
            if (oldBlock.subjectName in discardedNames) continue

            val candidates = unmatchedNewBySubject[oldBlock.subjectName]
            val match = candidates?.let { list ->
                // Preferir un nuevo bloque del mismo día; si no, cualquiera.
                val sameDayIdx = list.indexOfFirst { it.dayOfWeek == oldBlock.dayOfWeek }
                val idx = if (sameDayIdx >= 0) sameDayIdx else 0
                list.removeAt(idx)
            }
            if (match != null) {
                buildBlockMoved(owner, oldBlock, match)
                addedSubjects.remove(oldBlock.subjectName)
                continue
            }

            if (oldBlock.subjectName in afterSubjects) {
                buildBlockRemoved(owner, oldBlock)
            } else {
                removedSubjects.add(oldBlock.subjectName)
            }
        }

        // Materias completamente nuevas / completamente eliminadas: emitir
        // un único aviso por materia, no uno por bloque.
        val beforeSubjects = before.values.map { it.subjectName }.toSet()

        // Bloques nuevos de materias que ya existían (ej. publicar un bloque oculto)
        for ((_, blocks) in unmatchedNewBySubject) {
            for (newBlock in blocks) {
                if (newBlock.subjectName in beforeSubjects) {
                    buildBlockAdded(owner, newBlock)
                }
            }
        }

        for (name in addedSubjects) {
            if (name !in beforeSubjects) buildPresence(owner, name, Notification.TYPE_ADDED)
        }
        for (name in removedSubjects) {
            buildPresence(owner, name, Notification.TYPE_REMOVED)
        }
    }

    /** Un bloque se movió de día/hora dentro de la misma materia. */
    private suspend fun buildBlockMoved(
        owner: String,
        oldBlock: OfficialBlock,
        newBlock: OfficialBlock
    ) {
        val oldStart = oldBlock.startTime.take(5)
        val newStart = newBlock.startTime.take(5)
        val oldEnd = oldBlock.endTime.take(5)
        val newEnd = newBlock.endTime.take(5)

        val group = newBlock.groupLabel?.takeIf { it.isNotBlank() }
        val title = if (group != null)
            "Cambio de horario — ${newBlock.subjectName} · $group"
        else
            "Cambio de horario — ${newBlock.subjectName}"

        val body: String
        if (oldBlock.dayOfWeek == newBlock.dayOfWeek) {
            val day = weekDays.getOrNull(newBlock.dayOfWeek - 1)?.takeIf { it.isNotBlank() }
                ?: "Día ${newBlock.dayOfWeek}"
            body = when {
                oldStart != newStart && oldEnd != newEnd ->
                    "$day: horario $oldStart–$oldEnd → $newStart–$newEnd"
                oldStart != newStart ->
                    "$day: hora de inicio $oldStart → $newStart"
                else ->
                    "$day: hora de fin $oldEnd → $newEnd"
            }
        } else {
            val oldSlot = describeSlot(oldBlock)
            val newSlot = describeSlot(newBlock)
            body = "El bloque pasó de $oldSlot a $newSlot."
        }

        emit(Notification(
            owner = owner, title = title, body = body,
            type = Notification.TYPE_SCHEDULE,
            subjectName = newBlock.subjectName,
            newValue = newBlock.slotKey(), oldValue = oldBlock.slotKey(),
            blockKey = newBlock.slotKey()
        ))

        // Si en la misma operación también cambió el salón, docente o grupo
        // del bloque, hay que avisarlo aparte: buildBlockMoved solo describe
        // el desplazamiento temporal, y de otro modo esos cambios se pierden
        // porque el slotKey nuevo no existía en el snapshot anterior.
        buildChange(
            owner, newBlock, Notification.TYPE_ROOM,
            oldBlock.classroom, newBlock.classroom
        )
        buildChange(
            owner, newBlock, Notification.TYPE_TEACHER,
            oldBlock.professorName, newBlock.professorName
        )
        buildChange(
            owner, newBlock, Notification.TYPE_GROUP,
            oldBlock.groupLabel, newBlock.groupLabel
        )
    }

    /** Notificación de materia añadida o eliminada por completo del horario. */
    private suspend fun buildPresence(owner: String, subjectName: String, type: String) {
        val title: String
        val body: String
        if (type == Notification.TYPE_ADDED) {
            title = "Materia añadida"
            body = "Se añadió la materia \"$subjectName\" a tu horario."
        } else {
            title = "Materia eliminada"
            body = "La materia \"$subjectName\" ya no aparece en tu horario."
        }
        val notification = Notification(
            owner = owner,
            title = title,
            body = body,
            type = type,
            subjectName = subjectName,
            newValue = subjectName
        )
        emit(notification)
    }

    /** Un bloque específico desapareció (la materia conserva otros bloques). */
    private suspend fun buildBlockRemoved(owner: String, oldBlock: OfficialBlock) {
        val slotNoGroup = describeSlotNoGroup(oldBlock)
        val group = oldBlock.groupLabel?.takeIf { it.isNotBlank() }
        val title = if (group != null)
            "Cambio de horario — ${oldBlock.subjectName} · $group"
        else
            "Cambio de horario — ${oldBlock.subjectName}"
        val notification = Notification(
            owner = owner,
            title = title,
            body = "Se quitó el bloque $slotNoGroup.",
            type = Notification.TYPE_SCHEDULE,
            subjectName = oldBlock.subjectName,
            newValue = "",
            oldValue = describeSlot(oldBlock),
            blockKey = oldBlock.slotKey()
        )
        emit(notification)
    }

    /** Un bloque específico apareció (la materia ya tenía otros bloques). */
    private suspend fun buildBlockAdded(owner: String, newBlock: OfficialBlock) {
        val slotNoGroup = describeSlotNoGroup(newBlock)
        val group = newBlock.groupLabel?.takeIf { it.isNotBlank() }
        val title = if (group != null)
            "Cambio de horario — ${newBlock.subjectName} · $group"
        else
            "Cambio de horario — ${newBlock.subjectName}"
        val notification = Notification(
            owner = owner,
            title = title,
            body = "Se añadió el bloque $slotNoGroup.",
            type = Notification.TYPE_SCHEDULE,
            subjectName = newBlock.subjectName,
            newValue = describeSlot(newBlock),
            oldValue = "",
            blockKey = newBlock.slotKey()
        )
        emit(notification)
    }

    /** Reemplazo de la materia que ocupa un mismo slot. */
    private suspend fun buildSubjectReplaced(
        owner: String,
        oldBlock: OfficialBlock,
        newBlock: OfficialBlock
    ) {
        val slot = describeSlot(newBlock)
        val oldTeacher = oldBlock.professorName?.takeIf { it.isNotBlank() }
        val newTeacher = newBlock.professorName?.takeIf { it.isNotBlank() }
        val teacherTag = when {
            oldTeacher != null && newTeacher != null && oldTeacher != newTeacher ->
                " (con $newTeacher en lugar de $oldTeacher)"
            newTeacher != null -> " (imparte $newTeacher)"
            else -> ""
        }
        val notification = Notification(
            owner = owner,
            title = "Cambio de materia — $slot",
            body = "El bloque $slot pasó de \"${oldBlock.subjectName}\" a " +
                "\"${newBlock.subjectName}\"$teacherTag.",
            type = Notification.TYPE_SUBJECT_REPLACED,
            subjectName = newBlock.subjectName,
            newValue = newBlock.subjectName,
            oldValue = oldBlock.subjectName,
            blockKey = newBlock.slotKey()
        )
        emit(notification)
    }

    /**
     * Cambio de salón, docente o grupo en un slot existente. Construye un
     * cuerpo que identifica el bloque exacto (día + hora + grupo) para que
     * el alumno sepa cuál materia/bloque cambió.
     */
    private suspend fun buildChange(
        owner: String,
        block: OfficialBlock,
        type: String,
        oldValue: String?,
        newValue: String?
    ) {
        val current = newValue?.takeIf { it.isNotBlank() } ?: return
        val previous = oldValue.orEmpty()
        if (previous == current) return

        val slot = describeSlot(block)
        val subject = block.subjectName
        val title: String
        val body: String
        when (type) {
            Notification.TYPE_ROOM -> {
                title = "Cambio de salón — $subject"
                val previousDisplay = ScheduleFormatter.formatClassroomForDisplay(previous).orEmpty()
                val currentDisplay = ScheduleFormatter.formatClassroomForDisplay(current) ?: current
                body = if (previousDisplay.isBlank()) {
                    "$slot: nuevo salón → $currentDisplay"
                } else {
                    "$slot: salón $previousDisplay → $currentDisplay"
                }
            }
            Notification.TYPE_TEACHER -> {
                title = "Cambio de docente — $subject"
                body = if (previous.isBlank()) {
                    "$slot: nuevo docente → $current"
                } else {
                    "$slot: docente $previous → $current"
                }
            }
            Notification.TYPE_GROUP -> {
                title = "Cambio de grupo — $subject"
                body = if (previous.isBlank()) {
                    "$slot: nuevo grupo → $current"
                } else {
                    "$slot: grupo $previous → $current"
                }
            }
            Notification.TYPE_SCHEDULE -> {
                val group = block.groupLabel?.takeIf { it.isNotBlank() }
                title = if (group != null)
                    "Cambio de horario — $subject · $group"
                else
                    "Cambio de horario — $subject"
                val day = weekDays.getOrNull(block.dayOfWeek - 1)?.takeIf { it.isNotBlank() }
                    ?: "Día ${block.dayOfWeek}"
                val start = block.startTime.take(5)
                val slotPrefix = if (start.isNotBlank()) "$day $start" else day
                body = if (previous.isBlank()) {
                    "$slotPrefix: hora de fin → $current"
                } else {
                    "$slotPrefix: hora de fin $previous → $current"
                }
            }
            else -> return
        }

        val notification = Notification(
            owner = owner,
            title = title,
            body = body,
            type = type,
            subjectName = subject,
            newValue = current,
            oldValue = previous,
            blockKey = block.slotKey()
        )
        emit(notification)
    }

    /** "Lun 09:00–11:00 · 1A-1" o equivalente, según los datos disponibles. */
    private fun describeSlot(block: OfficialBlock): String {
        val day = weekDays.getOrNull(block.dayOfWeek - 1)?.takeIf { it.isNotBlank() }
            ?: "Día ${block.dayOfWeek}"
        val start = block.startTime.take(5)
        val end = block.endTime.take(5)
        val group = block.groupLabel?.takeIf { it.isNotBlank() }
        val base = if (start.isNotBlank() && end.isNotBlank()) {
            "$day $start–$end"
        } else {
            day
        }
        return if (group != null) "$base · $group" else base
    }

    private fun describeSlotNoGroup(block: OfficialBlock): String {
        val day = weekDays.getOrNull(block.dayOfWeek - 1)?.takeIf { it.isNotBlank() }
            ?: "Día ${block.dayOfWeek}"
        val start = block.startTime.take(5)
        val end = block.endTime.take(5)
        return if (start.isNotBlank() && end.isNotBlank()) "$day $start–$end" else day
    }

    private suspend fun emit(notification: Notification) {
        val inserted = repository.recordNotificationIfNew(notification)
        if (inserted) {
            if (appContext != null) {
                NotificationHelper.notifyScheduleChange(appContext, notification)
                // Retraso de 1500ms (1.5s) para evadir límite drástico de Android de max. 1 por segundo
                // por canal. (Muting recently noisy flag)
                kotlinx.coroutines.delay(1500)
            } else {
                android.util.Log.e("ScheduleSyncer", "appContext is null; cannot show system notification for: ${notification.title}")
            }
        }
    }

    /**
     * Combina los bloques del grupo/subgrupo principal (excluyendo materias
     * descartadas) con los bloques de las materias arrastradas.
     */
    fun combineStudentSlots(
        slots: List<CatalogClient.RemoteSlot>,
        groupId: Int,
        subgroupId: Int,
        config: ScheduleConfig
    ): List<CatalogClient.RemoteSlot> {
        val primary = slots.filter {
            (it.groupId == groupId || it.groupId == subgroupId) &&
                it.subjectName !in config.discarded
        }
        val draggedKeys = config.dragged.map { it.groupId to it.name }.toSet()
        val dragged = slots.filter { (it.groupId to it.subjectName) in draggedKeys }
        return primary + dragged
    }
}
