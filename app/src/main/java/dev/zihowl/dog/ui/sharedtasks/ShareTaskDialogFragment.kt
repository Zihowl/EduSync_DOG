package dev.zihowl.dog.ui.sharedtasks

import android.app.Dialog
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import dev.zihowl.dog.data.remote.CollaborationClient
import dev.zihowl.dog.data.remote.displayIdentity
import dev.zihowl.dog.data.session.SessionManager
import kotlinx.coroutines.launch

/**
 * Diálogo de selección de destinatarios para compartir una tarea (RQF-APP-45).
 * Mejoras sobre el `MultiChoice` plano: búsqueda en vivo, switch "Todo el
 * grupo", avatares y chips de rol. La lógica de compartir (`shareTask`) la
 * mantiene quien lo invoca, recibiendo la lista vía [Listener.onConfirm].
 */
class ShareTaskDialogFragment : DialogFragment() {

    interface Listener {
        fun onConfirm(
            recipients: List<CollaborationClient.ShareCandidate>,
            scope: String
        )
    }

    private var listener: Listener? = null
    private var taskTitle: String = ""

    fun setListener(l: Listener) {
        listener = l
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        taskTitle = arguments?.getString(ARG_TASK_TITLE).orEmpty()
        val view = ComposeView(requireContext()).apply {
            setContent {
                val isDark = (resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                MaterialTheme(
                    colorScheme = if (isDark) darkColorScheme() else lightColorScheme()
                ) {
                    ShareContent(
                        taskTitle = taskTitle,
                        onCancel = { dismiss() },
                        onShare = { picked, scope ->
                            listener?.onConfirm(picked, scope)
                            dismiss()
                        }
                    )
                }
            }
        }
        return AlertDialog.Builder(requireContext())
            .setView(view)
            .create()
    }

    companion object {
        private const val ARG_TASK_TITLE = "task_title"
        fun newInstance(taskTitle: String): ShareTaskDialogFragment {
            return ShareTaskDialogFragment().apply {
                arguments = Bundle().apply { putString(ARG_TASK_TITLE, taskTitle) }
            }
        }
    }
}

@Composable
private fun ShareContent(
    taskTitle: String,
    onCancel: () -> Unit,
    onShare: (List<CollaborationClient.ShareCandidate>, String) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val session = remember { SessionManager(context) }
    val baseUrl = session.serverBaseUrl
    val token = session.accessToken
    val client = remember { CollaborationClient() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    var candidates by remember { mutableStateOf<List<CollaborationClient.ShareCandidate>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var allGroup by remember { mutableStateOf(false) }
    val checked = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(Unit) {
        if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) {
            error = "Compartir tareas requiere conexión con el servidor"
            loading = false
            return@LaunchedEffect
        }
        val result = client.shareCandidates(baseUrl, token, null)
        loading = false
        result.fold(
            onSuccess = { list ->
                candidates = list
                if (list.isEmpty()) {
                    error = "No hay compañeros en tu grupo. Verifica tu configuración en 'Mi grupo y materias'."
                }
            },
            onFailure = {
                error = "No se pudo cargar la lista de compañeros. Revisa tu conexión al servidor."
            }
        )
    }

    val filtered = remember(query, candidates) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) candidates
        else candidates.filter {
            it.fullName.lowercase().contains(q) || it.username.lowercase().contains(q)
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Compartir \"$taskTitle\"",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))

            when {
                loading -> Box(
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }

                error != null -> Text(
                    text = error!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = 16.dp)
                )

                else -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Todo el grupo",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Switch(
                            checked = allGroup,
                            onCheckedChange = { v ->
                                allGroup = v
                                if (v) {
                                    candidates.forEach { checked[it.userId] = true }
                                } else {
                                    checked.clear()
                                }
                            }
                        )
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("Buscar compañero") },
                        enabled = !allGroup,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(modifier = Modifier.heightIn(min = 120.dp, max = 360.dp)) {
                        items(filtered.size) { i ->
                            val c = filtered[i]
                            val isChecked = checked[c.userId] == true
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { v -> checked[c.userId] = v },
                                    enabled = !allGroup
                                )
                                Spacer(Modifier.size(4.dp))
                                AvatarBubble(displayIdentity(c.fullName, c.username))
                                Spacer(Modifier.size(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = displayIdentity(c.fullName, c.username),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = if (c.role.equals("TEACHER", true)) "Docente" else "Alumno",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    val pickedCount = if (allGroup) candidates.size else checked.values.count { it }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Compartir con $pickedCount compañero(s)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                androidx.compose.material3.TextButton(onClick = onCancel) { Text("Cancelar") }
                Spacer(Modifier.size(8.dp))
                androidx.compose.material3.Button(
                    enabled = !loading && error == null && (allGroup || checked.values.any { it }),
                    onClick = {
                        val picked = if (allGroup) candidates
                        else candidates.filter { checked[it.userId] == true }
                        val resolvedScope =
                            if (allGroup || picked.size == candidates.size) "GROUP" else "SELECTED"
                        onShare(picked, resolvedScope)
                    }
                ) {
                    Text("Compartir")
                }
            }
        }
    }
}

@Composable
private fun AvatarBubble(identity: String) {
    val seed = identity.firstOrNull { it.isLetterOrDigit() } ?: '·'
    Box(
        modifier = Modifier
            .size(28.dp)
            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = seed.uppercase(),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onPrimaryContainer
        )
    }
}
