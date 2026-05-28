package dev.zihowl.dog.ui.notifications

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.zihowl.dog.R
import dev.zihowl.dog.data.model.SharedTaskInbox
import dev.zihowl.dog.data.model.Task
import dev.zihowl.dog.data.remote.CollaborationClient
import dev.zihowl.dog.data.remote.displayIdentity
import dev.zihowl.dog.ui.sharedtasks.SharedTasksViewModel
import java.util.Date

@Composable
internal fun SharedTasksScreen(
    inbox: List<SharedTaskInbox>,
    outbox: List<CollaborationClient.OutboxItem>,
    previews: Map<String, SharedTasksViewModel.TaskPreview>,
    onRespond: (SharedTaskInbox, Boolean) -> Unit,
    onRemind: (String, CollaborationClient.RecipientStatus) -> Unit,
    onDismiss: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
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
        var receivedExpanded by rememberSaveable { mutableStateOf(true) }
        var sentExpanded by rememberSaveable { mutableStateOf(true) }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                SectionHeader(
                    text = "Recibidas",
                    count = inbox.size,
                    expanded = receivedExpanded,
                    onToggle = { receivedExpanded = !receivedExpanded }
                )
            }
            if (receivedExpanded) {
                if (inbox.isEmpty()) {
                    item { EmptyHint("No te han compartido tareas.") }
                }
                items(inbox.size) { i ->
                    InboxCard(
                        item = inbox[i],
                        preview = previews[inbox[i].sharedTaskId],
                        onRespond = onRespond,
                        onDismiss = onDismiss
                    )
                }
            }

            item { Spacer(Modifier.height(8.dp)) }
            item {
                SectionHeader(
                    text = "Enviadas",
                    count = outbox.size,
                    expanded = sentExpanded,
                    onToggle = { sentExpanded = !sentExpanded }
                )
            }
            if (sentExpanded) {
                if (outbox.isEmpty()) {
                    item { EmptyHint("No has compartido tareas.") }
                }
                items(outbox.size) { i -> OutboxCard(outbox[i], onRemind, onDismiss) }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun SectionHeader(
    text: String,
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 0f else 180f,
        label = "section-chevron"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onToggle)
            .padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (count > 0) "$text ($count)" else text,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = "▾",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.rotate(rotation)
        )
    }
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
    onDismiss: (String) -> Unit
) {
    var expanded by rememberSaveable(item.sharedTaskId) {
        mutableStateOf(item.status == SharedTaskInbox.STATUS_PENDING)
    }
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
                    TextButton(onClick = { onDismiss(item.sharedTaskId) }) { Text("Descartar") }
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
                    TextButton(onClick = { onDismiss(item.sharedTaskId) }) { Text("Descartar") }
                }
            }
        }
    }
}

@Composable
private fun OutboxCard(
    item: CollaborationClient.OutboxItem,
    onRemind: (String, CollaborationClient.RecipientStatus) -> Unit,
    onDismiss: (String) -> Unit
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
                TextButton(onClick = { onDismiss(item.sharedTaskId) }) { Text("Descartar") }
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
