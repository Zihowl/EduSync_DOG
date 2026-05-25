package dev.zihowl.dog.ui.teacherschedules

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import dev.zihowl.dog.R
import dev.zihowl.dog.data.remote.CatalogClient
import dev.zihowl.dog.ui.theme.DogAppTheme
import dev.zihowl.dog.ui.theme.ScheduleNowLineColor
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Vista detallada de un profesor: muestra **un día a la vez** con swipe
 * horizontal para cambiar de día y una línea de tiempo vertical estilo
 * "Horario". Al tocar un bloque se abre un [ModalBottomSheet] con grupo,
 * subgrupo, aula y edificio. Comparte [TeacherSchedulesViewModel] con la
 * pantalla padre vía `ViewModelProvider(requireActivity())` para no
 * re-descargar el catálogo.
 */
class TeacherDayScheduleFragment : Fragment() {

    companion object {
        private const val ARG_TEACHER_KEY = "teacherKey"

        fun newInstance(teacherKey: String) = TeacherDayScheduleFragment().apply {
            arguments = Bundle().apply { putString(ARG_TEACHER_KEY, teacherKey) }
        }
    }

    private lateinit var viewModel: TeacherSchedulesViewModel

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        viewModel = ViewModelProvider(requireActivity())[TeacherSchedulesViewModel::class.java]
        val teacherKey = requireArguments().getString(ARG_TEACHER_KEY).orEmpty()

        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                DogAppTheme {
                    val teacher = remember(teacherKey) { viewModel.findTeacherByKey(teacherKey) }
                    if (teacher == null) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "No se encontró el horario de este profesor.",
                                textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(24.dp)
                            )
                        }
                    } else {
                        TeacherDayScreen(teacher = teacher)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TeacherDayScreen(teacher: TeacherSchedulesViewModel.TeacherSchedule) {
    val weekDays = stringArrayResource(R.array.week_days)
    val todayIndex = remember { currentDayIndex() }
    val pagerState = rememberPagerState(initialPage = todayIndex, pageCount = { 7 })
    val coroutineScope = rememberCoroutineScope()

    // Rango horario común a todas las páginas (basado en TODOS los slots del
    // profesor) para que la grilla mantenga la misma escala al deslizar.
    val (startHour, endHour) = remember(teacher.key) { hourRangeFor(teacher.slots) }

    // Agrupa slots por día (1..7).
    val byDay = remember(teacher.key) {
        teacher.slots.groupBy { it.dayOfWeek }
    }

    var selectedSlot by remember { mutableStateOf<CatalogClient.RemoteSlot?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    Column(modifier = Modifier.fillMaxSize()) {
        // Encabezado: nombre + código (debajo) + chips de días sincronizados con el pager.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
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
            Spacer(Modifier.height(10.dp))
            DayChipsRow(
                weekDays = weekDays,
                selected = pagerState.currentPage,
                onChipClick = { idx ->
                    coroutineScope.launch { pagerState.animateScrollToPage(idx) }
                }
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Pager: una página por día (Lun..Dom).
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) { page ->
            val daySlots = byDay[page + 1].orEmpty()
            DayTimeline(
                slots = daySlots,
                startHour = startHour,
                endHour = endHour,
                showNowMarker = (page == todayIndex),
                onSlotClick = { slot -> selectedSlot = slot }
            )
        }
    }

    if (selectedSlot != null) {
        ModalBottomSheet(
            onDismissRequest = { selectedSlot = null },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            SlotDetailContent(selectedSlot!!, weekDays)
        }
    }
}

@Composable
private fun DayChipsRow(
    weekDays: Array<String>,
    selected: Int,
    onChipClick: (Int) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        for (i in 0 until 7) {
            val isSelected = i == selected
            val bg = if (isSelected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.surfaceContainerHigh
            val fg = if (isSelected) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurface
            Text(
                text = weekDays.getOrNull(i)?.take(3).orEmpty(),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = fg,
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(bg)
                    .clickable { onChipClick(i) }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }
    }
}

private const val HOUR_HEIGHT_DP = 72

@Composable
private fun DayTimeline(
    slots: List<CatalogClient.RemoteSlot>,
    startHour: Int,
    endHour: Int,
    showNowMarker: Boolean,
    onSlotClick: (CatalogClient.RemoteSlot) -> Unit
) {
    if (slots.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Sin clases este día",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(24.dp)
            )
        }
        return
    }

    val totalHours = (endHour - startHour).coerceAtLeast(1)
    val totalHeight = (HOUR_HEIGHT_DP * totalHours).dp
    val scroll = rememberScrollState()
    val density = LocalDensity.current

    // Auto-scroll a la primera clase del día.
    LaunchedEffect(slots) {
        val firstStart = slots.minOf { parseMinutes(it.startTime) }
        val offsetDp = ((firstStart - startHour * 60).coerceAtLeast(0) / 60f) * HOUR_HEIGHT_DP
        val offsetPx = with(density) { offsetDp.dp.toPx() }.toInt().coerceAtLeast(0)
        scroll.scrollTo(offsetPx)
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
    ) {
        // Columna de horas.
        Column(
            modifier = Modifier
                .width(56.dp)
                .height(totalHeight)
        ) {
            for (h in startHour until endHour) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(HOUR_HEIGHT_DP.dp)
                        .padding(end = 8.dp, top = 2.dp),
                    contentAlignment = Alignment.TopEnd
                ) {
                    Text(
                        text = "%02d:00".format(h),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Columna de eventos (con líneas horarias de fondo).
        Box(
            modifier = Modifier
                .weight(1f)
                .height(totalHeight)
                .padding(end = 12.dp)
        ) {
            // Líneas horizontales por hora.
            Column(Modifier.fillMaxSize()) {
                for (h in startHour until endHour) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(HOUR_HEIGHT_DP.dp)
                    ) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        )
                    }
                }
            }

            // Línea "ahora" si corresponde.
            if (showNowMarker) {
                val nowMin = remember { currentMinuteOfDay() }
                if (nowMin in (startHour * 60)..(endHour * 60)) {
                    val topDp = ((nowMin - startHour * 60) / 60f) * HOUR_HEIGHT_DP
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .offset(y = topDp.dp)
                            .height(2.dp)
                            .background(ScheduleNowLineColor)
                    )
                }
            }

            // Bloques.
            slots.forEach { slot ->
                val startMin = parseMinutes(slot.startTime)
                val endMin = parseMinutes(slot.endTime).coerceAtLeast(startMin + 15)
                val topDp = ((startMin - startHour * 60).coerceAtLeast(0) / 60f) * HOUR_HEIGHT_DP
                val heightDp = ((endMin - startMin) / 60f) * HOUR_HEIGHT_DP
                SlotBlock(
                    slot = slot,
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset(y = topDp.dp)
                        .height(heightDp.dp),
                    onClick = { onSlotClick(slot) }
                )
            }
        }
    }
}

@Composable
private fun SlotBlock(
    slot: CatalogClient.RemoteSlot,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Column {
            Text(
                text = slot.subjectName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 2
            )
            Text(
                text = "${slot.startTime.take(5)} - ${slot.endTime.take(5)}" +
                    (slot.classroomName?.let { " · $it" }.orEmpty()),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SlotDetailContent(
    slot: CatalogClient.RemoteSlot,
    weekDays: Array<String>
) {
    val day = weekDays.getOrNull(slot.dayOfWeek - 1) ?: "—"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = slot.subjectName,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        DetailRow("Horario", "$day · ${slot.startTime.take(5)} - ${slot.endTime.take(5)}")
        DetailRow("Grupo", slot.groupName ?: "—")
        slot.subgroup?.takeIf { it.isNotBlank() }?.let {
            DetailRow("Subgrupo", it)
        }
        DetailRow(
            "Aula",
            buildString {
                append(slot.classroomName ?: "—")
                slot.buildingName?.let { append(" · $it") }
            }
        )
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

// --- Helpers ---

private fun parseMinutes(time: String): Int {
    val parts = time.split(":")
    val h = parts.getOrNull(0)?.toIntOrNull() ?: 0
    val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
    return h * 60 + m
}

private fun hourRangeFor(slots: List<CatalogClient.RemoteSlot>): Pair<Int, Int> {
    val defaultStart = 6
    val defaultEnd = 22
    if (slots.isEmpty()) return defaultStart to defaultEnd
    val minStart = slots.minOf { parseMinutes(it.startTime) } / 60
    val maxEnd = slots.maxOf { parseMinutes(it.endTime) }
    val maxEndHour = (maxEnd + 59) / 60 // redondeo hacia arriba a la hora
    val start = minOf(minStart, defaultStart)
    val end = maxOf(maxEndHour, defaultEnd)
    return start to end
}

/** Índice 0..6 con lunes = 0, mapeando [Calendar.DAY_OF_WEEK]. */
private fun currentDayIndex(): Int {
    val cal = Calendar.getInstance()
    // Calendar.DAY_OF_WEEK: DOM=1, LUN=2, ..., SAB=7
    return when (val d = cal.get(Calendar.DAY_OF_WEEK)) {
        Calendar.SUNDAY -> 6
        else -> d - Calendar.MONDAY
    }
}

private fun currentMinuteOfDay(): Int {
    val cal = Calendar.getInstance()
    return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
}

