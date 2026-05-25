package dev.zihowl.dog.ui.schedule.detail

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.FragmentManager
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import dev.zihowl.dog.ui.theme.DogAppTheme

/**
 * Bottom sheet único que muestra el detalle de un bloque de horario.
 * Se invoca tanto desde la pantalla Compose de horarios del profesor como
 * desde el calendario View-based del horario propio del alumno.
 */
class ScheduleSlotDetailBottomSheet : BottomSheetDialogFragment() {

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val details = @Suppress("DEPRECATION")
        (requireArguments().getSerializable(ARG_DETAILS) as? ScheduleSlotDetails)
            ?: error("ScheduleSlotDetailBottomSheet sin detalle")

        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                DogAppTheme {
                    ScheduleSlotDetailContent(details)
                }
            }
        }
    }

    companion object {
        private const val ARG_DETAILS = "details"
        const val TAG = "schedule_slot_detail"

        fun show(fragmentManager: FragmentManager, details: ScheduleSlotDetails) {
            ScheduleSlotDetailBottomSheet().apply {
                arguments = Bundle().apply { putSerializable(ARG_DETAILS, details) }
            }.show(fragmentManager, TAG)
        }
    }
}
