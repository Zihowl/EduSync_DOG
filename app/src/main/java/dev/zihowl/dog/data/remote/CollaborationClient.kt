package dev.zihowl.dog.data.remote

import android.util.Log
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject

private const val TAG = "CollaborationClient"

/**
 * Identidad mostrable de un usuario: su nombre si lo tiene (docentes) o su
 * `@usuario` si no (alumnos, que ya no registran nombre).
 */
fun displayIdentity(fullName: String, username: String): String =
    fullName.takeIf { it.isNotBlank() } ?: "@$username"

/**
 * Cliente GraphQL de la colaboración de tareas (RQF-APP-45/46/47): publica el
 * perfil académico, lista compañeros candidatos, comparte tareas, responde y
 * envía recordatorios.
 */
class CollaborationClient(
    private val client: OkHttpClient = GraphQL.defaultClient
) {

    data class ShareCandidate(
        val userId: String,
        val username: String,
        val fullName: String,
        val role: String,
        /**
         * En contexto de reenvío (`shareCandidates(sharedTaskId=…)`), `true`
         * cuando el candidato ya recibió una invitación PENDING para esa
         * tarea. Se muestra deshabilitado con mensaje genérico, sin revelar
         * al inviter. Fuera de ese contexto siempre es `false`.
         */
        val alreadyInvited: Boolean = false,
        /**
         * En contexto de reenvío, `true` cuando el candidato ya tiene una
         * copia ACCEPTED activa (sub_state ∈ {OPEN, COMPLETED, DISMISSED_DONE}).
         */
        val alreadyHasCopy: Boolean = false
    )

    data class InboxItem(
        val sharedTaskId: String,
        val ciphertext: String,
        val encKey: String,
        val scope: String,
        val titlePreview: String,
        val status: String,
        /** OPEN | COMPLETED | DISMISSED_DONE | UNLINKED. */
        val subState: String,
        val ownerUserId: String,
        val ownerUsername: String,
        val ownerFullName: String,
        val inviterUserId: String?,
        val inviterUsername: String?,
        val inviterFullName: String?
    )

    /**
     * Participante de una tarea compartida con el que el usuario actual puede
     * intercambiar toques: incluye al dueño y a los destinatarios `ACCEPTED`,
     * excluyendo al propio solicitante.
     */
    data class Participant(
        val userId: String,
        val username: String,
        val fullName: String,
        /** "OWNER" o "RECIPIENT". */
        val role: String,
        /** "OWNER" para el dueño, "ACCEPTED" para destinatarios. */
        val status: String,
        /** OPEN | COMPLETED | DISMISSED_DONE para RECIPIENT; "OWNER" para dueño. */
        val subState: String,
        /** Inviter directo de esta fila (modelo viral). */
        val inviterUserId: String?,
        val completed: Boolean,
        val remindersSent24h: Int
    )

    data class RecipientStatus(
        val userId: String,
        val username: String,
        val fullName: String,
        val status: String,
        /** OPEN | COMPLETED | DISMISSED_DONE | UNLINKED. */
        val subState: String,
        val inviterUserId: String?,
        val remindersSent24h: Int,
        val completed: Boolean = false,
        val archivedByRecipient: Boolean = false
    )

    data class OutboxItem(
        val sharedTaskId: String,
        val scope: String,
        val titlePreview: String,
        val recipients: List<RecipientStatus>
    )

    /** Resultado de `ForwardSharedTask`: clasificación por anti-duplicado. */
    sealed class ForwardResult {
        data class Success(
            val sharedTaskId: String,
            val invited: List<String>,
            val alreadyInvited: List<String>,
            val alreadyHasCopy: List<String>
        ) : ForwardResult()
        data class Error(val message: String?) : ForwardResult()
    }

    /**
     * Evento durable de notificación devuelto por `MyNotificationEvents`.
     * El cliente lo materializa en la bandeja in-app cuando FCM no entregó
     * el push.
     */
    data class NotificationEvent(
        val id: String,
        val eventType: String,
        val sharedTaskId: String?,
        val actorUserId: String?,
        val actorUsername: String?,
        val actorFullName: String?,
        val titlePreview: String?,
        val payloadJson: String,
        val createdAt: String,
        val acked: Boolean
    ) {
        companion object {
            const val TYPE_TASK_SHARED = "TASK_SHARED"
            const val TYPE_TASK_ACCEPTED = "TASK_ACCEPTED"
            const val TYPE_TASK_REJECTED = "TASK_REJECTED"
            const val TYPE_TASK_REMINDER = "TASK_REMINDER"
            const val TYPE_TASK_COMPLETED = "TASK_COMPLETED"
            /** Modelo viral: respuesta dirigida solo al inviter directo. */
            const val TYPE_TASK_INVITATION_RESPONDED = "TASK_INVITATION_RESPONDED"
            /** Modelo viral: la invitación se cancela por <2 activos. */
            const val TYPE_INVITATION_CANCELED = "INVITATION_CANCELED"
            /**
             * Modelo viral: el sobreviviente quedó solo. El cliente limpia el
             * vínculo local para que el badge y el listado de compartidas se
             * actualicen, conservando la tarea como local pura.
             */
            const val TYPE_SHARED_TASK_ORPHANED = "SHARED_TASK_ORPHANED"
        }
    }

    sealed class ShareResult {
        data class Success(val sharedTaskId: String, val recipientCount: Int) : ShareResult()
        data class Error(val message: String?) : ShareResult()
    }

    sealed class RespondResult {
        data class Success(val accepted: Boolean, val ciphertext: String?, val encKey: String?) :
            RespondResult()
        /** El servidor canceló la invitación entre que llegó y respondí. */
        object InvitationCanceled : RespondResult()
        data class Error(val message: String?) : RespondResult()
    }

    sealed class ReminderResult {
        data class Success(val remaining: Int) : ReminderResult()
        /** Se alcanzó el límite de 3 recordatorios en 24 h (RQNF-APP-45). */
        object LimitReached : ReminderResult()
        data class Error(val message: String?) : ReminderResult()
    }

    /** Publica el grupo/subgrupo del alumno para derivar compañeros (RQNF-APP-43). */
    suspend fun setAcademicProfile(
        baseUrl: String,
        accessToken: String,
        groupId: Int?,
        subgroupId: Int?
    ): Boolean {
        val query = """
            mutation(${'$'}i: AcademicProfileInput!) { SetAcademicProfile(input: ${'$'}i) }
        """.trimIndent()
        val input = JSONObject()
        if (groupId != null && groupId > 0) input.put("groupId", groupId)
        if (subgroupId != null && subgroupId > 0) input.put("subgroupId", subgroupId)
        val variables = JSONObject().put("i", input)
        Log.d(TAG, "setAcademicProfile -> groupId=$groupId subgroupId=$subgroupId url=$baseUrl")
        return runCatching {
            GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
        }.fold(
            onSuccess = { resp ->
                val err = resp.firstErrorMessage()
                if (err != null) {
                    Log.w(TAG, "setAcademicProfile server error: $err")
                    false
                } else {
                    Log.d(TAG, "setAcademicProfile OK")
                    true
                }
            },
            onFailure = { t ->
                Log.w(TAG, "setAcademicProfile failed: ${t.message}", t)
                false
            }
        )
    }

    /**
     * Candidatos para compartir/reenviar. Si se pasa `sharedTaskId`, el
     * servidor calcula `alreadyInvited`/`alreadyHasCopy` para mostrarlos
     * deshabilitados sin revelar al inviter previo.
     */
    suspend fun shareCandidates(
        baseUrl: String,
        accessToken: String,
        search: String?,
        sharedTaskId: String? = null
    ): Result<List<ShareCandidate>> {
        val query = """
            query(${'$'}s: String, ${'$'}t: String) {
              ShareCandidates(search: ${'$'}s, sharedTaskId: ${'$'}t) {
                userId username fullName role alreadyInvited alreadyHasCopy
              }
            }
        """.trimIndent()
        val variables = JSONObject()
        if (!search.isNullOrBlank()) variables.put("s", search.trim())
        if (!sharedTaskId.isNullOrBlank()) variables.put("t", sharedTaskId)
        return runCatching {
            GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
        }.map { resp ->
            val arr = resp.data?.optJSONArray("ShareCandidates") ?: JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let {
                    ShareCandidate(
                        userId = it.optString("userId"),
                        username = it.optString("username"),
                        fullName = it.optString("fullName"),
                        role = it.optString("role"),
                        alreadyInvited = it.optBoolean("alreadyInvited", false),
                        alreadyHasCopy = it.optBoolean("alreadyHasCopy", false)
                    )
                }
            }
        }
    }

    suspend fun shareTask(
        baseUrl: String,
        accessToken: String,
        ciphertext: String,
        encKey: String,
        scope: String,
        titlePreview: String,
        recipientIds: List<String>
    ): ShareResult {
        val query = """
            mutation(${'$'}i: ShareTaskInput!) {
              ShareTask(input: ${'$'}i) { sharedTaskId recipientCount }
            }
        """.trimIndent()
        val input = JSONObject()
            .put("ciphertext", ciphertext)
            .put("encKey", encKey)
            .put("scope", scope)
            .put("titlePreview", titlePreview)
            .put("recipientIds", JSONArray(recipientIds))
        val variables = JSONObject().put("i", input)
        return runCatching {
            GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
        }.fold(
            onSuccess = { resp ->
                val msg = resp.firstErrorMessage()
                if (msg != null) {
                    ShareResult.Error(msg)
                } else {
                    val r = resp.data?.optJSONObject("ShareTask")
                    if (r == null) ShareResult.Error(null)
                    else ShareResult.Success(
                        r.optString("sharedTaskId"),
                        r.optInt("recipientCount", 0)
                    )
                }
            },
            onFailure = { ShareResult.Error(it.message) }
        )
    }

    suspend fun respondSharedTask(
        baseUrl: String,
        accessToken: String,
        sharedTaskId: String,
        accept: Boolean
    ): RespondResult {
        val query = """
            mutation(${'$'}i: RespondSharedTaskInput!) {
              RespondSharedTask(input: ${'$'}i) { accepted ciphertext encKey }
            }
        """.trimIndent()
        val input = JSONObject()
            .put("sharedTaskId", sharedTaskId)
            .put("accept", accept)
        val variables = JSONObject().put("i", input)
        return runCatching {
            GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
        }.fold(
            onSuccess = { resp ->
                val msg = resp.firstErrorMessage()
                when {
                    msg == null -> {
                        val r = resp.data?.optJSONObject("RespondSharedTask")
                        if (r == null) RespondResult.Error(null)
                        else RespondResult.Success(
                            accepted = r.optBoolean("accepted", false),
                            ciphertext = r.optString("ciphertext").takeIf { it.isNotBlank() },
                            encKey = r.optString("encKey").takeIf { it.isNotBlank() }
                        )
                    }
                    msg.contains("INVITATION_CANCELED", ignoreCase = true) ->
                        RespondResult.InvitationCanceled
                    else -> RespondResult.Error(msg)
                }
            },
            onFailure = { RespondResult.Error(it.message) }
        )
    }

    suspend fun sendTaskReminder(
        baseUrl: String,
        accessToken: String,
        sharedTaskId: String,
        recipientId: String
    ): ReminderResult {
        val query = """
            mutation(${'$'}i: SendTaskReminderInput!) {
              SendTaskReminder(input: ${'$'}i) { remaining }
            }
        """.trimIndent()
        val input = JSONObject()
            .put("sharedTaskId", sharedTaskId)
            .put("recipientId", recipientId)
        val variables = JSONObject().put("i", input)
        return runCatching {
            GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
        }.fold(
            onSuccess = { resp ->
                val msg = resp.firstErrorMessage()
                when {
                    msg == null -> {
                        val remaining = resp.data
                            ?.optJSONObject("SendTaskReminder")
                            ?.optInt("remaining", 0) ?: 0
                        ReminderResult.Success(remaining)
                    }
                    msg.contains("límite", ignoreCase = true) ||
                        msg.contains("limite", ignoreCase = true) -> ReminderResult.LimitReached
                    else -> ReminderResult.Error(msg)
                }
            },
            onFailure = { ReminderResult.Error(it.message) }
        )
    }

    suspend fun inbox(baseUrl: String, accessToken: String): List<InboxItem> {
        val query = """
            query {
              SharedTaskInbox {
                sharedTaskId ciphertext encKey scope titlePreview status subState
                ownerUserId ownerUsername ownerFullName
                inviterUserId inviterUsername inviterFullName
              }
            }
        """.trimIndent()
        return runCatching {
            GraphQL.post(client, baseUrl, query, JSONObject(), bearerToken = accessToken)
        }.fold(
            onSuccess = { resp ->
                val arr = resp.data?.optJSONArray("SharedTaskInbox") ?: JSONArray()
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { parseInboxItem(it) }
                }
            },
            onFailure = { emptyList() }
        )
    }

    private fun parseInboxItem(it: JSONObject): InboxItem = InboxItem(
        sharedTaskId = it.optString("sharedTaskId"),
        ciphertext = it.optString("ciphertext"),
        encKey = it.optString("encKey"),
        scope = it.optString("scope"),
        titlePreview = it.optString("titlePreview"),
        status = it.optString("status"),
        subState = it.optString("subState").ifBlank { "OPEN" },
        ownerUserId = it.optString("ownerUserId"),
        ownerUsername = it.optString("ownerUsername"),
        ownerFullName = it.optString("ownerFullName"),
        inviterUserId = it.optString("inviterUserId").takeIf { s -> s.isNotBlank() && s != "null" },
        inviterUsername = it.optString("inviterUsername").takeIf { s -> s.isNotBlank() && s != "null" },
        inviterFullName = it.optString("inviterFullName").takeIf { s -> s.isNotBlank() && s != "null" }
    )

    /**
     * Carga la pestaña unificada de la pantalla de tareas compartidas:
     * `INVITATIONS` o `LINKED` (modelo viral). Devuelve los mismos campos que
     * `SharedTaskInbox` para que la UI los pueda mostrar con preview cifrada.
     */
    suspend fun mySharedTasks(
        baseUrl: String,
        accessToken: String,
        filter: String
    ): List<InboxItem> {
        val query = """
            query(${'$'}f: String!) {
              MySharedTasks(filter: ${'$'}f) {
                sharedTaskId ciphertext encKey scope titlePreview status subState
                ownerUserId ownerUsername ownerFullName
                inviterUserId inviterUsername inviterFullName
              }
            }
        """.trimIndent()
        val variables = JSONObject().put("f", filter)
        return runCatching {
            GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
        }.fold(
            onSuccess = { resp ->
                val arr = resp.data?.optJSONArray("MySharedTasks") ?: JSONArray()
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { parseInboxItem(it) }
                }
            },
            onFailure = { emptyList() }
        )
    }

    /**
     * Lista los participantes de una tarea compartida con los que puedo
     * intercambiar toques (dueño + destinatarios ACCEPTED, sin incluirme).
     * Devuelve `null` cuando el servidor responde con un error (típicamente
     * "No participas en esta tarea") para que el llamador pueda diferenciar
     * "no hay nadie" (lista vacía válida) de un fallo.
     */
    suspend fun sharedTaskParticipants(
        baseUrl: String,
        accessToken: String,
        sharedTaskId: String
    ): List<Participant>? {
        val query = """
            query(${'$'}id: String!) {
              SharedTaskParticipants(sharedTaskId: ${'$'}id) {
                userId username fullName role status subState inviterUserId
                completed remindersSent24H
              }
            }
        """.trimIndent()
        val variables = JSONObject().put("id", sharedTaskId)
        return runCatching {
            GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
        }.fold(
            onSuccess = { resp ->
                val err = resp.firstErrorMessage()
                if (err != null) {
                    android.util.Log.w(
                        "CollaborationClient",
                        "SharedTaskParticipants error for id=$sharedTaskId: $err"
                    )
                    return@fold null
                }
                val arr = resp.data?.optJSONArray("SharedTaskParticipants") ?: JSONArray()
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let {
                        Participant(
                            userId = it.optString("userId"),
                            username = it.optString("username"),
                            fullName = it.optString("fullName"),
                            role = it.optString("role"),
                            status = it.optString("status"),
                            subState = it.optString("subState").ifBlank { "" },
                            inviterUserId = it.optString("inviterUserId")
                                .takeIf { s -> s.isNotBlank() && s != "null" },
                            completed = it.optBoolean("completed", false),
                            remindersSent24h = it.optInt("remindersSent24H", 0)
                        )
                    }
                }
            },
            onFailure = {
                android.util.Log.w(
                    "CollaborationClient",
                    "SharedTaskParticipants network failure for id=$sharedTaskId",
                    it
                )
                null
            }
        )
    }

    suspend fun outbox(baseUrl: String, accessToken: String): List<OutboxItem> {
        val query = """
            query {
              SharedTaskOutbox {
                sharedTaskId scope titlePreview
                recipients {
                  userId username fullName status subState inviterUserId
                  remindersSent24H completed archivedByRecipient
                }
              }
            }
        """.trimIndent()
        return runCatching {
            GraphQL.post(client, baseUrl, query, JSONObject(), bearerToken = accessToken)
        }.fold(
            onSuccess = { resp ->
                val arr = resp.data?.optJSONArray("SharedTaskOutbox") ?: JSONArray()
                (0 until arr.length()).mapNotNull { i ->
                    val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                    val recArr = obj.optJSONArray("recipients") ?: JSONArray()
                    val recipients = (0 until recArr.length()).mapNotNull { j ->
                        recArr.optJSONObject(j)?.let {
                            RecipientStatus(
                                userId = it.optString("userId"),
                                username = it.optString("username"),
                                fullName = it.optString("fullName"),
                                status = it.optString("status"),
                                subState = it.optString("subState").ifBlank { "OPEN" },
                                inviterUserId = it.optString("inviterUserId")
                                    .takeIf { s -> s.isNotBlank() && s != "null" },
                                remindersSent24h = it.optInt("remindersSent24H", 0),
                                completed = it.optBoolean("completed", false),
                                archivedByRecipient = it.optBoolean("archivedByRecipient", false)
                            )
                        }
                    }
                    OutboxItem(
                        sharedTaskId = obj.optString("sharedTaskId"),
                        scope = obj.optString("scope"),
                        titlePreview = obj.optString("titlePreview"),
                        recipients = recipients
                    )
                }
            },
            onFailure = { emptyList() }
        )
    }

    /** Registra un token FCM contra el usuario autenticado. */
    suspend fun registerDeviceToken(
        baseUrl: String,
        accessToken: String,
        token: String
    ): Boolean = simpleTokenMutation(baseUrl, accessToken, token, register = true)

    /** Da de baja el token FCM (logout / desinstalación). */
    suspend fun unregisterDeviceToken(
        baseUrl: String,
        accessToken: String,
        token: String
    ): Boolean = simpleTokenMutation(baseUrl, accessToken, token, register = false)

    private suspend fun simpleTokenMutation(
        baseUrl: String,
        accessToken: String,
        token: String,
        register: Boolean
    ): Boolean {
        val name = if (register) "RegisterDeviceToken" else "UnregisterDeviceToken"
        val query = """
            mutation(${'$'}i: DeviceTokenInput!) {
              $name(input: ${'$'}i)
            }
        """.trimIndent()
        val variables = JSONObject().put("i", JSONObject().put("token", token))
        return runCatching {
            GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
        }.fold(
            onSuccess = { it.firstErrorMessage() == null },
            onFailure = { t ->
                Log.w(TAG, "$name failed: ${t.message}")
                false
            }
        )
    }

    /** El destinatario marca/desmarca completada la tarea. */
    suspend fun markSharedTaskCompleted(
        baseUrl: String,
        accessToken: String,
        sharedTaskId: String,
        completed: Boolean
    ): Boolean {
        val query = """
            mutation(${'$'}i: MarkSharedTaskCompletedInput!) {
              MarkSharedTaskCompleted(input: ${'$'}i)
            }
        """.trimIndent()
        val variables = JSONObject().put(
            "i",
            JSONObject()
                .put("sharedTaskId", sharedTaskId)
                .put("completed", completed)
        )
        return runCatching {
            GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
        }.fold(
            onSuccess = { it.firstErrorMessage() == null },
            onFailure = { false }
        )
    }

    /** Archiva la tarea por el lado del llamador (owner o destinatario). */
    suspend fun archiveSharedTask(
        baseUrl: String,
        accessToken: String,
        sharedTaskId: String
    ): Boolean {
        val query = """
            mutation(${'$'}i: ArchiveSharedTaskInput!) {
              ArchiveSharedTask(input: ${'$'}i)
            }
        """.trimIndent()
        val variables = JSONObject().put(
            "i",
            JSONObject().put("sharedTaskId", sharedTaskId)
        )
        return runCatching {
            GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
        }.fold(
            onSuccess = { it.firstErrorMessage() == null },
            onFailure = { false }
        )
    }

    /** Eventos durables — fallback para cuando FCM no entregó. */
    suspend fun myNotificationEvents(
        baseUrl: String,
        accessToken: String,
        sinceIso: String? = null,
        limit: Int = 50
    ): List<NotificationEvent> {
        val query = """
            query(${'$'}s: DateTime, ${'$'}l: Int) {
              MyNotificationEvents(since: ${'$'}s, limit: ${'$'}l) {
                id eventType sharedTaskId actorUserId actorUsername actorFullName
                titlePreview payloadJson createdAt acked
              }
            }
        """.trimIndent()
        val variables = JSONObject().apply {
            if (sinceIso != null) put("s", sinceIso)
            put("l", limit)
        }
        return runCatching {
            GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
        }.fold(
            onSuccess = { resp ->
                val arr = resp.data?.optJSONArray("MyNotificationEvents") ?: JSONArray()
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let {
                        NotificationEvent(
                            id = it.optString("id"),
                            eventType = it.optString("eventType"),
                            sharedTaskId = it.optString("sharedTaskId").takeIf { s -> s.isNotBlank() && s != "null" },
                            actorUserId = it.optString("actorUserId").takeIf { s -> s.isNotBlank() && s != "null" },
                            actorUsername = it.optString("actorUsername").takeIf { s -> s.isNotBlank() && s != "null" },
                            actorFullName = it.optString("actorFullName").takeIf { s -> s.isNotBlank() && s != "null" },
                            titlePreview = it.optString("titlePreview").takeIf { s -> s.isNotBlank() && s != "null" },
                            payloadJson = it.optString("payloadJson"),
                            createdAt = it.optString("createdAt"),
                            acked = it.optBoolean("acked", false)
                        )
                    }
                }
            },
            onFailure = { emptyList() }
        )
    }

    /**
     * Reenvía una tarea compartida existente a más compañeros (modelo viral).
     * El servidor aplica anti-duplicado por `(sharedTaskId, recipient)` y
     * devuelve la clasificación. Cualquier participante activo puede invocarlo.
     */
    suspend fun forwardSharedTask(
        baseUrl: String,
        accessToken: String,
        sharedTaskId: String,
        recipientIds: List<String>
    ): ForwardResult {
        val query = """
            mutation(${'$'}i: ForwardSharedTaskInput!) {
              ForwardSharedTask(input: ${'$'}i) {
                sharedTaskId invited alreadyInvited alreadyHasCopy
              }
            }
        """.trimIndent()
        val variables = JSONObject().put(
            "i",
            JSONObject()
                .put("sharedTaskId", sharedTaskId)
                .put("recipientIds", JSONArray(recipientIds))
        )
        return runCatching {
            GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
        }.fold(
            onSuccess = { resp ->
                val msg = resp.firstErrorMessage()
                if (msg != null) ForwardResult.Error(msg)
                else {
                    val r = resp.data?.optJSONObject("ForwardSharedTask")
                    if (r == null) ForwardResult.Error(null)
                    else ForwardResult.Success(
                        sharedTaskId = r.optString("sharedTaskId"),
                        invited = jsonArrayToStringList(r.optJSONArray("invited")),
                        alreadyInvited = jsonArrayToStringList(r.optJSONArray("alreadyInvited")),
                        alreadyHasCopy = jsonArrayToStringList(r.optJSONArray("alreadyHasCopy"))
                    )
                }
            },
            onFailure = { ForwardResult.Error(it.message) }
        )
    }

    private fun jsonArrayToStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map { arr.optString(it) }
    }

    /**
     * Desvincula al usuario de la tarea (modelo viral). Devuelve el número de
     * invitaciones PENDING canceladas como huérfanas, o `null` si falló.
     */
    suspend fun unlinkSharedTask(
        baseUrl: String,
        accessToken: String,
        sharedTaskId: String
    ): Int? {
        val query = """
            mutation(${'$'}i: UnlinkSharedTaskInput!) {
              UnlinkSharedTask(input: ${'$'}i)
            }
        """.trimIndent()
        val variables = JSONObject().put(
            "i",
            JSONObject().put("sharedTaskId", sharedTaskId)
        )
        return runCatching {
            GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
        }.fold(
            onSuccess = { resp ->
                if (resp.firstErrorMessage() != null) null
                else resp.data?.optInt("UnlinkSharedTask", 0)
            },
            onFailure = {
                Log.w(TAG, "unlinkSharedTask failed: ${it.message}")
                null
            }
        )
    }

    /**
     * Cambia el sub-estado de la copia local: `OPEN`, `COMPLETED` o
     * `DISMISSED_DONE`. Para desvincular usa [unlinkSharedTask].
     */
    suspend fun setSharedTaskSubState(
        baseUrl: String,
        accessToken: String,
        sharedTaskId: String,
        subState: String
    ): Boolean {
        val query = """
            mutation(${'$'}i: SetSharedTaskSubStateInput!) {
              SetSharedTaskSubState(input: ${'$'}i)
            }
        """.trimIndent()
        val variables = JSONObject().put(
            "i",
            JSONObject()
                .put("sharedTaskId", sharedTaskId)
                .put("subState", subState)
        )
        return runCatching {
            GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
        }.fold(
            onSuccess = { it.firstErrorMessage() == null },
            onFailure = { false }
        )
    }

    /** Marca como entregados los eventos durables procesados por el cliente. */
    suspend fun ackNotificationEvents(
        baseUrl: String,
        accessToken: String,
        ids: List<String>
    ): Boolean {
        if (ids.isEmpty()) return true
        val query = """
            mutation(${'$'}i: AckNotificationEventsInput!) {
              AckNotificationEvents(input: ${'$'}i)
            }
        """.trimIndent()
        val variables = JSONObject().put(
            "i",
            JSONObject().put("ids", JSONArray(ids))
        )
        return runCatching {
            GraphQL.post(client, baseUrl, query, variables, bearerToken = accessToken)
        }.fold(
            onSuccess = { it.firstErrorMessage() == null },
            onFailure = { false }
        )
    }
}
