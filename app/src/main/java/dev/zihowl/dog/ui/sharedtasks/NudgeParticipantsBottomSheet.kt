package dev.zihowl.dog.ui.sharedtasks

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import dev.zihowl.dog.R
import dev.zihowl.dog.data.model.SharedTaskParticipantCache
import dev.zihowl.dog.data.remote.CollaborationClient
import dev.zihowl.dog.data.remote.displayIdentity
import dev.zihowl.dog.data.session.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.widget.Toast

/**
 * Hoja inferior para enviar toques (recordatorios) entre los participantes de
 * una tarea compartida. Sin importar si el usuario es dueño o destinatario,
 * carga la lista desde `CollaborationClient.sharedTaskParticipants()` (dueño +
 * destinatarios ACCEPTED, excluyéndome). Cachea el resultado en
 * `shared_task_participants` para que la hoja funcione offline.
 *
 * El argumento `isOwner` se conserva por compatibilidad pero ya no altera la
 * lógica de carga.
 */
class NudgeParticipantsBottomSheet : BottomSheetDialogFragment() {

    private data class Participant(
        val userId: String,
        val username: String,
        val fullName: String,
        /** "OWNER" o "RECIPIENT". */
        val role: String,
        val status: String,
        /** OPEN | COMPLETED | DISMISSED_DONE | "OWNER" (modelo viral). */
        val subState: String,
        val completed: Boolean,
        val remindersSent24h: Int
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val sharedTaskId = arguments?.getString(ARG_SHARED_TASK_ID).orEmpty()
        val isOwner = arguments?.getBoolean(ARG_IS_OWNER, false) ?: false
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val isDark = (resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                MaterialTheme(
                    colorScheme = if (isDark) darkColorScheme() else lightColorScheme()
                ) {
                    NudgeContent(
                        sharedTaskId = sharedTaskId,
                        isOwner = isOwner,
                        onClose = { dismiss() }
                    )
                }
            }
        }
    }

    @Composable
    private fun NudgeContent(
        sharedTaskId: String,
        isOwner: Boolean,
        onClose: () -> Unit
    ) {
        val context = androidx.compose.ui.platform.LocalContext.current
        val session = remember { SessionManager(context) }
        val client = remember { CollaborationClient() }
        val scope = androidx.compose.runtime.rememberCoroutineScope()

        var loading by remember { mutableStateOf(true) }
        var error by remember { mutableStateOf<String?>(null) }
        var participants by remember { mutableStateOf<List<Participant>>(emptyList()) }
        var pendingFor by remember { mutableStateOf<String?>(null) }

        suspend fun reload() {
            val baseUrl = session.serverBaseUrl
            val token = session.accessToken
            val app = context.applicationContext as dev.zihowl.dog.DogApplication
            loading = true
            error = null

            val loaded = withContext(Dispatchers.IO) {
                val repo = app.repository()
                val remote = if (!session.isGuestMode &&
                    !baseUrl.isNullOrBlank() && !token.isNullOrBlank()
                ) {
                    client.sharedTaskParticipants(baseUrl, token, sharedTaskId)
                } else null

                if (remote != null) {
                    // Persistir el snapshot fresco para futuras aperturas offline.
                    repo.replaceSharedTaskParticipants(
                        sharedTaskId,
                        remote.map {
                            SharedTaskParticipantCache(
                                sharedTaskId = sharedTaskId,
                                userId = it.userId,
                                username = it.username,
                                fullName = it.fullName,
                                role = it.role,
                                status = it.status,
                                subState = it.subState,
                                inviterUserId = it.inviterUserId.orEmpty(),
                                completed = it.completed,
                                remindersSent24h = it.remindersSent24h
                            )
                        }
                    )
                    remote.map {
                        Participant(
                            userId = it.userId,
                            username = it.username,
                            fullName = it.fullName,
                            role = it.role,
                            status = it.status,
                            subState = it.subState,
                            completed = it.completed,
                            remindersSent24h = it.remindersSent24h
                        )
                    }
                } else {
                    repo.sharedTaskParticipantsCache(sharedTaskId).map {
                        Participant(
                            userId = it.userId,
                            username = it.username,
                            fullName = it.fullName,
                            role = it.role,
                            status = it.status,
                            subState = it.subState,
                            completed = it.completed,
                            remindersSent24h = it.remindersSent24h
                        )
                    }
                }
            }
            participants = loaded
            loading = false
            if (loaded.isEmpty()) {
                error = context.getString(R.string.nudge_empty)
            }
        }

        LaunchedEffect(sharedTaskId, isOwner) { reload() }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = stringResource(R.string.nudge_sheet_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.nudge_sheet_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))

                when {
                    loading -> Box(
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) { CircularProgressIndicator() }

                    error != null && participants.isEmpty() -> Text(
                        text = error!!,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )

                    else -> LazyColumn(modifier = Modifier.heightIn(min = 80.dp, max = 360.dp)) {
                        items(participants, key = { it.userId }) { p ->
                            ParticipantRow(
                                participant = p,
                                isPending = pendingFor == p.userId,
                                onNudge = {
                                    val baseUrl = session.serverBaseUrl
                                    val token = session.accessToken
                                    if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) {
                                        Toast.makeText(
                                            context,
                                            R.string.nudge_no_session,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        return@ParticipantRow
                                    }
                                    scope.launch {
                                        pendingFor = p.userId
                                        val result = client.sendTaskReminder(
                                            baseUrl, token, sharedTaskId, p.userId
                                        )
                                        pendingFor = null
                                        val msg = when (result) {
                                            is CollaborationClient.ReminderResult.Success ->
                                                context.getString(
                                                    R.string.nudge_remaining,
                                                    result.remaining,
                                                    displayIdentity(p.fullName, p.username)
                                                )
                                            is CollaborationClient.ReminderResult.LimitReached ->
                                                context.getString(R.string.nudge_limit_reached)
                                            is CollaborationClient.ReminderResult.Error ->
                                                result.message
                                                    ?: "No se pudo enviar el toque"
                                        }
                                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                        if (result is CollaborationClient.ReminderResult.Success) {
                                            reload()
                                        }
                                    }
                                }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    androidx.compose.material3.TextButton(onClick = onClose) {
                        Text("Cerrar")
                    }
                }
            }
        }
    }

    @Composable
    private fun ParticipantRow(
        participant: Participant,
        isPending: Boolean,
        onNudge: () -> Unit
    ) {
        // Modelo viral: el botón tiene tri-estado — Pendiente (status=PENDING),
        // Cerrada (sub_state ∈ {COMPLETED, DISMISSED_DONE}), o el botón activo
        // de toque. El dueño (sub_state="OWNER") y los ACCEPTED+OPEN sí reciben.
        val closed = participant.subState == "COMPLETED" ||
            participant.subState == "DISMISSED_DONE"
        val isPendingInvitation = participant.status == "PENDING"
        val statusLabel = when {
            isPendingInvitation -> stringResource(R.string.nudge_status_pending)
            closed -> stringResource(R.string.nudge_status_closed)
            participant.status == "REJECTED" -> stringResource(R.string.nudge_status_rejected)
            participant.role == "OWNER" -> stringResource(R.string.nudge_status_owner)
            else -> stringResource(R.string.nudge_status_accepted)
        }
        val canNudge = !closed && participant.status != "REJECTED" && !isPendingInvitation
        val buttonLabel = when {
            isPendingInvitation -> stringResource(R.string.nudge_button_pending)
            closed -> stringResource(R.string.nudge_button_closed)
            else -> stringResource(R.string.nudge_button)
        }
        val identity = displayIdentity(participant.fullName, participant.username)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AvatarBubble(identity)
            Spacer(Modifier.size(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = identity,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(2.dp))
                AssistChip(
                    onClick = {},
                    label = { Text(statusLabel, style = MaterialTheme.typography.labelSmall) },
                    colors = AssistChipDefaults.assistChipColors()
                )
            }
            Spacer(Modifier.size(8.dp))
            Button(
                onClick = onNudge,
                enabled = canNudge && !isPending
            ) {
                if (isPending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Text(buttonLabel)
                }
            }
        }
    }

    @Composable
    private fun AvatarBubble(identity: String) {
        val seed = identity.firstOrNull { it.isLetterOrDigit() } ?: '·'
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = seed.uppercase(),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }

    companion object {
        private const val ARG_SHARED_TASK_ID = "sharedTaskId"
        private const val ARG_IS_OWNER = "isOwner"

        fun newInstance(sharedTaskId: String, isOwner: Boolean): NudgeParticipantsBottomSheet =
            NudgeParticipantsBottomSheet().apply {
                arguments = Bundle().apply {
                    putString(ARG_SHARED_TASK_ID, sharedTaskId)
                    putBoolean(ARG_IS_OWNER, isOwner)
                }
            }
    }
}
