package com.focrypt.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.recyclerview.widget.RecyclerView
import com.focrypt.app.R
import com.focrypt.app.data.InstalledAppsRepository
import com.focrypt.app.domain.BlockSchedule
import com.focrypt.app.domain.BreakStatus
import com.focrypt.app.domain.formatMinutesCeil

class ScheduleAdapter(
    private val onClick: (BlockSchedule) -> Unit,
    private val onToggleEnabled: (BlockSchedule, Boolean) -> Unit,
    private val onStartBreak: (BlockSchedule, Int) -> Unit,
    private val onEndBreak: (BlockSchedule) -> Unit,
) : RecyclerView.Adapter<ScheduleAdapter.ViewHolder>() {

    private var items: List<BlockSchedule> = emptyList()
    private var activeIds: Set<String> = emptySet()
    private var breakStatuses: Map<String, BreakStatus> = emptyMap()

    fun submitList(
        schedules: List<BlockSchedule>,
        activeScheduleIds: Set<String>,
        scheduleBreakStatuses: Map<String, BreakStatus> = emptyMap(),
    ) {
        items = schedules
        activeIds = activeScheduleIds
        breakStatuses = scheduleBreakStatuses
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_schedule, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        val isActive = item.id in activeIds
        val breakStatus = breakStatuses[item.id] ?: BreakStatus.Disabled
        holder.bind(item, isActive, breakStatus, onClick, onToggleEnabled, onStartBreak, onEndBreak)
    }

    override fun getItemCount(): Int = items.size

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val nameText: TextView = itemView.findViewById(R.id.scheduleName)
        private val activeBadge: TextView = itemView.findViewById(R.id.scheduleActiveBadge)
        private val rangeText: TextView = itemView.findViewById(R.id.scheduleTimeRange)
        private val daysText: TextView = itemView.findViewById(R.id.scheduleDays)
        private val appsSummaryText: TextView = itemView.findViewById(R.id.scheduleAppsSummary)
        private val breakInfoText: TextView = itemView.findViewById(R.id.scheduleBreakInfo)
        private val enabledSwitch: SwitchCompat = itemView.findViewById(R.id.scheduleEnabledSwitch)
        private val btnBreakAction: Button = itemView.findViewById(R.id.btnScheduleBreakAction)

        fun bind(
            schedule: BlockSchedule,
            isActive: Boolean,
            breakStatus: BreakStatus,
            onClick: (BlockSchedule) -> Unit,
            onToggleEnabled: (BlockSchedule, Boolean) -> Unit,
            onStartBreak: (BlockSchedule, Int) -> Unit,
            onEndBreak: (BlockSchedule) -> Unit,
        ) {
            val ctx = itemView.context
            nameText.text = schedule.name.ifBlank {
                ctx.getString(R.string.editor_default_name)
            }
            activeBadge.visibility = if (isActive) View.VISIBLE else View.GONE
            rangeText.text = schedule.formatRange()
            daysText.text = schedule.formatDays()

            if (schedule.blockedPackages.isEmpty()) {
                appsSummaryText.setText(R.string.editor_apps_none)
            } else {
                val labels = schedule.blockedPackages
                    .map { InstalledAppsRepository.getAppLabel(ctx, it) }
                    .sortedWith(String.CASE_INSENSITIVE_ORDER)
                val preview = labels.take(2).joinToString(", ")
                val extra = labels.size - 2
                val appWord = if (labels.size == 1) "app" else "apps"
                appsSummaryText.text = if (extra > 0) {
                    "${labels.size} $appWord · $preview, +$extra"
                } else {
                    "${labels.size} $appWord · $preview"
                }
            }

            val rule = schedule.formatBreakRule()
            if (rule == null) {
                breakInfoText.visibility = View.GONE
            } else {
                breakInfoText.visibility = View.VISIBLE
                val suffix = when (breakStatus) {
                    is BreakStatus.OnBreak -> " · On break (${formatMinutesCeil(breakStatus.remainingMs)} left)"
                    is BreakStatus.Available -> " · Break available"
                    is BreakStatus.Cooldown -> " · Available in ${formatMinutesCeil(breakStatus.remainingMs)}"
                    BreakStatus.Disabled -> ""
                }
                breakInfoText.text = rule + suffix
            }

            if (isActive && schedule.blockedPackages.isNotEmpty()) {
                when (breakStatus) {
                    is BreakStatus.Available -> {
                        btnBreakAction.visibility = View.VISIBLE
                        btnBreakAction.text = ctx.getString(
                            R.string.btn_take_break_format,
                            breakStatus.durationMinutes,
                        )
                        btnBreakAction.setOnClickListener {
                            onStartBreak(schedule, breakStatus.durationMinutes)
                        }
                    }

                    is BreakStatus.OnBreak -> {
                        btnBreakAction.visibility = View.VISIBLE
                        btnBreakAction.setText(R.string.btn_end_break_early)
                        btnBreakAction.setOnClickListener {
                            onEndBreak(schedule)
                        }
                    }

                    else -> {
                        btnBreakAction.visibility = View.GONE
                    }
                }
            } else {
                btnBreakAction.visibility = View.GONE
            }

            enabledSwitch.setOnCheckedChangeListener(null)
            enabledSwitch.isChecked = schedule.enabled
            enabledSwitch.setOnCheckedChangeListener { _, isChecked ->
                onToggleEnabled(schedule, isChecked)
            }

            itemView.setOnClickListener { onClick(schedule) }
        }
    }
}
