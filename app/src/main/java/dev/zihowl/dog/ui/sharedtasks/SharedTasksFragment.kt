package dev.zihowl.dog.ui.sharedtasks

import android.os.Bundle
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import dev.zihowl.dog.R
import dev.zihowl.dog.data.model.SharedTaskInbox
import dev.zihowl.dog.data.model.Task
import dev.zihowl.dog.data.remote.CollaborationClient
import dev.zihowl.dog.data.remote.displayIdentity
import java.util.Date

/**
 * Pantalla de colaboración (RQF-APP-45/46/47). Vista previa descifrada,
 * estado "completada" en outbox y archivar tras la respuesta.
 */
class SharedTasksFragment : Fragment() {

    private val inboxHolder = mutableStateOf<List<SharedTaskInbox>>(emptyList())
    private val outboxHolder = mutableStateOf<List<CollaborationClient.OutboxItem>>(emptyList())
    private val previewsHolder = mutableStateOf<Map<String, SharedTasksViewModel.TaskPreview>>(emptyMap())
    private val loadingHolder = mutableStateOf(false)

    private lateinit var viewModel: SharedTasksViewModel

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        viewModel = ViewModelProvider(this)[SharedTasksViewModel::class.java]

        viewModel.inbox.observe(viewLifecycleOwner) { inboxHolder.value = it ?: emptyList() }
        viewModel.outbox.observe(viewLifecycleOwner) { outboxHolder.value = it ?: emptyList() }
        viewModel.previews.observe(viewLifecycleOwner) { previewsHolder.value = it ?: emptyMap() }
        viewModel.loading.observe(viewLifecycleOwner) { loadingHolder.value = it ?: false }
        viewModel.message.observe(viewLifecycleOwner) { msg ->
            if (!msg.isNullOrBlank()) {
                Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
                viewModel.consumeMessage()
            }
        }
        viewModel.refresh()

        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val isDark = (resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                MaterialTheme(
                    colorScheme = if (isDark) darkColorScheme() else lightColorScheme()
                ) {
                    SharedTasksScreen(
                        inbox = inboxHolder.value,
                        outbox = outboxHolder.value,
                        previews = previewsHolder.value,
                        loading = loadingHolder.value,
                        onRespond = viewModel::respond,
                        onRemind = viewModel::sendReminder,
                        onArchive = viewModel::archive,
                        onRefresh = viewModel::refresh
                    )
                }
            }
        }
    }
}

@Composable
private fun SharedTasksScreen(
    inbox: List<SharedTaskInbox>,
    outbox: List<CollaborationClient.OutboxItem>,
    previews: Map<String, SharedTasksViewModel.TaskPreview>,
    loading: Boolean,
    onRespond: (SharedTaskInbox, Boolean) -> Unit,
    onRemind: (String, CollaborationClient.RecipientStatus) -> Unit,
    onArchive: (String) -> Unit,
    onRefresh: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = onRefresh, enabled = !loading) {
                Text(if (loading) "Actualizando…" else "Actualizar")
            }
        }
        if (inbox.isEmpty() && outbox.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Aún no hay tareas compartidas.\nComparte una tarea desde la " +
                        "pestaña Tareas para empezar a colaborar.",
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(32.dp)
                )
            }
            return
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { SectionTitle("Recibidas") }
            if (inbox.isEmpty()) {
                item { EmptyHint("No te han compartido tareas.") }
            }
            items(inbox.size) { i ->
                InboxCard(
                    item = inbox[i],
                    preview = previews[inbox[i].sharedTaskId],
                    onRespond = onRespond,
                    onArchive = onArchive
                )
            }

            item { Spacer(Modifier.height(8.dp)) }
            item { SectionTitle("Enviadas") }
            if (outbox.isEmpty()) {
                item { EmptyHint("No has compartido tareas.") }
            }
            items(outbox.size) { i -> OutboxCard(outbox[i], onRemind, onArchive) }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
    )
}

@Composable
private fun EmptyHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 4.dp)
    )
}

@Composable
private fun InboxCard(
    item: SharedTaskInbox,
    preview: SharedTasksViewModel.TaskPreview?,
    onRespond: (SharedTaskInbox, Boolean) -> Unit,
    onArchive: (String) -> Unit
) {
    var expanded by rememberSaveable(item.sharedTaskId) { mutableStateOf(item.status == SharedTaskInbox.STATUS_PENDING) }
    val title = preview?.title?.takeIf { it.isNotBlank() }
        ?: item.titlePreview.ifBlank { "Tarea compartida" }
    val identity = displayIdentity(item.ownerFullName, item.ownerUsername)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        onClick = { expanded = !expanded }
    ) {
        Column(modifier = Modifier.padding(dimensionResource(R.dimen.card_padding))) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AvatarBubble(identity)
                Spacer(Modifier.size(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "De $identity",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusPill(item.status)
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    preview?.let { p ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            p.subjectName?.takeIf { it.isNotBlank() }?.let {
                                AssistChip(onClick = {}, label = { Text(it) })
                            }
                            AssistChip(
                                onClick = {},
                                label = { Text(priorityLabel(p.priority)) },
                                colors = AssistChipDefaults.assistChipColors(
                                    labelColor = priorityColor(p.priority)
                                )
                            )
                        }
                        p.dueDate?.let { ts ->
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Para: ${formatDateAbsolute(ts)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!p.description.isNullOrBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = p.description,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    } ?: Text(
                        text = "No se pudo descifrar la previsualización.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            when (item.status) {
                SharedTaskInbox.STATUS_PENDING -> Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(onClick = { onRespond(item, true) }) { Text("Aceptar") }
                    OutlinedButton(onClick = { onRespond(item, false) }) { Text("Rechazar") }
                }
                SharedTaskInbox.STATUS_ACCEPTED -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Aceptada · Está en tus tareas",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    TextButton(onClick = { onArchive(item.sharedTaskId) }) { Text("Archivar") }
                }
                else -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Rechazada",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.error
                    )
                    TextButton(onClick = { onArchive(item.sharedTaskId) }) { Text("Archivar") }
                }
            }
        }
    }
}

@Composable
private fun OutboxCard(
    item: CollaborationClient.OutboxItem,
    onRemind: (String, CollaborationClient.RecipientStatus) -> Unit,
    onArchive: (String) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(dimensionResource(R.dimen.card_padding))) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = item.titlePreview.ifBlank { "Tarea compartida" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { onArchive(item.sharedTaskId) }) { Text("Archivar") }
            }
            Spacer(Modifier.height(6.dp))
            item.recipients.forEach { recipient ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    AvatarBubble(displayIdentity(recipient.fullName, recipient.username))
                    Spacer(Modifier.size(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = displayIdentity(recipient.fullName, recipient.username),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = statusLabel(recipient),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (recipient.completed) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val left = 3 - recipient.remindersSent24h
                    when {
                        recipient.completed -> Text(
                            text = "Completó",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        recipient.status == "ACCEPTED" -> OutlinedButton(
                            onClick = { onRemind(item.sharedTaskId, recipient) },
                            enabled = left > 0
                        ) {
                            Text(if (left > 0) "Recordar ($left)" else "Sin toques")
                        }
                        else -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(status: String) {
    val label = when (status) {
        SharedTaskInbox.STATUS_PENDING -> "Pendiente"
        SharedTaskInbox.STATUS_ACCEPTED -> "Aceptada"
        else -> "Rechazada"
    }
    val color = when (status) {
        SharedTaskInbox.STATUS_PENDING -> MaterialTheme.colorScheme.tertiary
        SharedTaskInbox.STATUS_ACCEPTED -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.error
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.1f))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

@Composable
private fun AvatarBubble(identity: String) {
    val seed = identity.firstOrNull { it.isLetterOrDigit() } ?: '·'
    Box(
        modifier = Modifier
            .size(32.dp)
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

private fun statusLabel(r: CollaborationClient.RecipientStatus): String {
    if (r.completed) return "Completó la tarea"
    return when (r.status) {
        "ACCEPTED" -> "Aceptada"
        "REJECTED" -> "Rechazada"
        else -> "Pendiente de respuesta"
    }
}

private fun priorityLabel(priority: String): String = when (priority) {
    Task.PRIORITY_HIGH -> "Alta"
    Task.PRIORITY_LOW -> "Baja"
    else -> "Media"
}

@Composable
private fun priorityColor(priority: String): Color = when (priority) {
    Task.PRIORITY_HIGH -> MaterialTheme.colorScheme.error
    Task.PRIORITY_LOW -> MaterialTheme.colorScheme.outline
    else -> MaterialTheme.colorScheme.primary
}

private fun formatDateAbsolute(ts: Long): String {
    val now = System.currentTimeMillis()
    val diff = ts - now
    val one = DateUtils.DAY_IN_MILLIS
    return when {
        diff in 0 until one -> "hoy"
        diff in one until 2 * one -> "mañana"
        else -> DateFormat.format("d MMM yyyy", Date(ts)).toString()
    }
}
