package dev.zihowl.dog.ui.teacherschedules

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import dev.zihowl.dog.R
import dev.zihowl.dog.ui.theme.DogAppTheme

/**
 * Pantalla de consulta de horarios de profesores (RQF-APP-54/55). Se muestra
 * en el contenedor de fragmentos de `MainActivity`, abierta desde la sidebar.
 *
 * Cada profesor se presenta como una tarjeta seleccionable con su nombre y
 * número de empleado. Al tocarla se navega a [TeacherDayScheduleFragment].
 */
class TeacherSchedulesFragment : Fragment() {

    private val stateHolder = mutableStateOf<TeacherSchedulesViewModel.UiState>(
        TeacherSchedulesViewModel.UiState.Loading
    )
    private val onlyMineHolder = mutableStateOf(false)
    private lateinit var viewModel: TeacherSchedulesViewModel

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        viewModel = ViewModelProvider(requireActivity())[TeacherSchedulesViewModel::class.java]

        viewModel.state.observe(viewLifecycleOwner) { stateHolder.value = it }
        viewModel.onlyMine.observe(viewLifecycleOwner) { onlyMineHolder.value = it }

        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                DogAppTheme {
                    TeacherSchedulesScreen(
                        state = stateHolder.value,
                        onlyMine = onlyMineHolder.value,
                        onToggleOnlyMine = { viewModel.setOnlyMine(it) },
                        onRetry = { viewModel.load() },
                        onTeacherSelected = { teacher ->
                            (activity as? dev.zihowl.dog.ui.main.MainActivity)
                                ?.showTeacherDayScheduleFragment(teacher.key, teacher.teacherName)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun TeacherSchedulesScreen(
    state: TeacherSchedulesViewModel.UiState,
    onlyMine: Boolean,
    onToggleOnlyMine: (Boolean) -> Unit,
    onRetry: () -> Unit,
    onTeacherSelected: (TeacherSchedulesViewModel.TeacherSchedule) -> Unit
) {
    var query by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Buscar profesor") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = onlyMine, onCheckedChange = onToggleOnlyMine)
            Spacer(Modifier.size(8.dp))
            Text(
                text = "Solo mis profesores",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Spacer(Modifier.height(8.dp))

        when (state) {
            is TeacherSchedulesViewModel.UiState.Loading ->
                CenterBox { CircularProgressIndicator() }

            is TeacherSchedulesViewModel.UiState.Error ->
                CenterBox {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = state.message,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Reintentar",
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { onRetry() }
                        )
                    }
                }

            is TeacherSchedulesViewModel.UiState.Ready -> {
                val filtered = state.teachers.filter {
                    it.teacherName.contains(query.trim(), ignoreCase = true)
                }
                if (filtered.isEmpty()) {
                    CenterBox {
                        Text(
                            text = if (onlyMine)
                                "No se encontraron profesores de tus materias inscritas."
                            else
                                "No hay horarios de profesores para mostrar.",
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(24.dp)
                        )
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(filtered, key = { it.key }) { teacher ->
                            TeacherCard(teacher, onClick = { onTeacherSelected(teacher) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TeacherCard(
    teacher: TeacherSchedulesViewModel.TeacherSchedule,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(22.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = teacher.teacherName.initials(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Spacer(Modifier.size(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = teacher.teacherName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = teacher.employeeNumber?.let { "Código: $it" } ?: "Sin código de profesor",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                painter = androidx.compose.ui.res.painterResource(R.drawable.ic_expand_more),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

private fun String.initials(): String {
    val parts = trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (parts.isEmpty()) return "·"
    return (parts.first().take(1) + (parts.getOrNull(1)?.take(1).orEmpty())).uppercase()
}

@Composable
private fun CenterBox(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) { content() }
}
