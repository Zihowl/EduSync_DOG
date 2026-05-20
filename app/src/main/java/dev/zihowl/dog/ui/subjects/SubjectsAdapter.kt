package dev.zihowl.dog.ui.subjects

import com.google.android.material.color.MaterialColors
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.cardview.widget.CardView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import dev.zihowl.dog.R
import dev.zihowl.dog.data.model.Subject
import dev.zihowl.dog.data.session.SessionManager
import dev.zihowl.dog.util.ScheduleFormatter

class SubjectsAdapter(
    private val onItemClick: (Subject, Int) -> Unit,
    private val onItemLongClick: (Subject, Int) -> Unit
) : ListAdapter<Subject, SubjectsAdapter.SubjectViewHolder>(DIFF_CALLBACK) {

    private var selectedItems: Set<Subject> = emptySet()

    fun setSelectedItems(selected: Set<Subject>?) {
        selectedItems = selected ?: emptySet()
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SubjectViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_subject, parent, false)
        return SubjectViewHolder(view)
    }

    override fun onBindViewHolder(holder: SubjectViewHolder, position: Int) {
        val subject = getItem(position)
        holder.bind(subject, onItemClick, onItemLongClick)

        val cardView = holder.itemView as CardView
        if (selectedItems.contains(subject)) {
            cardView.setCardBackgroundColor(MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorPrimaryContainer))
        } else {
            cardView.setCardBackgroundColor(holder.defaultCardBackgroundColor.defaultColor)
        }
    }

    class SubjectViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val name: TextView = itemView.findViewById(R.id.textViewSubjectName)
        val badgeOfficial: TextView = itemView.findViewById(R.id.badgeOfficial)
        val professorName: TextView = itemView.findViewById(R.id.textViewProfessorName)
        val schedule: TextView = itemView.findViewById(R.id.textViewSubjectSchedule)
        val tasksPending: TextView = itemView.findViewById(R.id.textViewTasksPending)
        val notesCount: TextView = itemView.findViewById(R.id.textViewNotesCount)
        val defaultCardBackgroundColor = (itemView as CardView).cardBackgroundColor

        fun bind(
            subject: Subject,
            clickListener: (Subject, Int) -> Unit,
            longClickListener: (Subject, Int) -> Unit
        ) {
            name.text = subject.name
            badgeOfficial.visibility = if (subject.isOfficial) View.VISIBLE else View.GONE
            schedule.text = ScheduleFormatter.format(subject.schedule, subject.classroom)

            val isTeacher = SessionManager(itemView.context).role == SessionManager.ROLE_DOCENTE
            val secondaryText = if (isTeacher) subject.groupLabel else subject.professorName
            if (!secondaryText.isNullOrEmpty()) {
                professorName.text = secondaryText
                professorName.visibility = View.VISIBLE
            } else {
                professorName.visibility = View.GONE
            }

            val res = itemView.resources
            tasksPending.text = res.getString(R.string.subject_tasks_pending, subject.tasksPending)
            notesCount.text = res.getString(R.string.subject_notes_count, subject.notesCount)

            itemView.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    clickListener(subject, position)
                }
            }
            itemView.setOnLongClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    longClickListener(subject, position)
                }
                true
            }
        }

    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<Subject>() {
            override fun areItemsTheSame(oldItem: Subject, newItem: Subject): Boolean {
                return oldItem.id == newItem.id
            }

            override fun areContentsTheSame(oldItem: Subject, newItem: Subject): Boolean {
                return oldItem.name == newItem.name
                        && oldItem.professorName == newItem.professorName
                        && oldItem.groupLabel == newItem.groupLabel
                        && oldItem.schedule == newItem.schedule
                        && oldItem.tasksPending == newItem.tasksPending
                        && oldItem.notesCount == newItem.notesCount
                        && oldItem.isOfficial == newItem.isOfficial
            }
        }
    }
}
