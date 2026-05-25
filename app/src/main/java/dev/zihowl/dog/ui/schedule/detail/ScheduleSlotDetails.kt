package dev.zihowl.dog.ui.schedule.detail

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.zihowl.dog.R
import java.io.Serializable

/**
 * Modelo neutro que describe los datos de un bloque de horario para mostrar en
 * el bottom sheet de detalle. Lo usan tanto [dev.zihowl.dog.ui.teacherschedules.TeacherDayScheduleFragment]
 * (vía conversión desde `CatalogClient.RemoteSlot`) como el horario propio del
 * alumno en `ScheduleFragment` (desde `Subject` o `ManualEvent`).
 */
data class ScheduleSlotDetails(
    val title: String,
    val dayLabel: String? = null,
    val startTime: String,
    val endTime: String,
    val classroom: String? = null,
    val building: String? = null,
    val groupName: String? = null,
    val subgroup: String? = null,
    val teacherName: String? = null,
    val extraNote: String? = null
) : Serializable {
    companion object {
        private const val serialVersionUID: Long = 1L
    }
}

/** Devuelve el nombre del día (lunes..domingo) leyendo `R.array.week_days`. */
fun dayLabelFor(context: Context, dayOfWeek: Int): String? {
    if (dayOfWeek !in 1..7) return null
    val arr = context.resources.getStringArray(R.array.week_days)
    return arr.getOrNull(dayOfWeek - 1)
}

@Composable
fun ScheduleSlotDetailContent(details: ScheduleSlotDetails) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = details.title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        DetailRow(
            label = "Horario",
            value = buildString {
                details.dayLabel?.let { append(it).append(" · ") }
                append(details.startTime).append(" - ").append(details.endTime)
            }
        )
        details.classroom?.takeIf { it.isNotBlank() }?.let {
            DetailRow(
                label = "Aula",
                value = buildString {
                    append(it)
                    details.building?.takeIf { b -> b.isNotBlank() }?.let { b ->
                        append(" · ").append(b)
                    }
                }
            )
        }
        details.groupName?.takeIf { it.isNotBlank() }?.let {
            DetailRow(label = "Grupo", value = it)
        }
        details.subgroup?.takeIf { it.isNotBlank() }?.let {
            DetailRow(label = "Subgrupo", value = it)
        }
        details.teacherName?.takeIf { it.isNotBlank() }?.let {
            DetailRow(label = "Docente", value = it)
        }
        details.extraNote?.takeIf { it.isNotBlank() }?.let {
            DetailRow(label = "Nota", value = it)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            modifier = Modifier.width(96.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
