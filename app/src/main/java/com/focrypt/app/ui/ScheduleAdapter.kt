package com.focrypt.app.ui

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.focrypt.app.R
import com.focrypt.app.data.InstalledAppsRepository
import com.focrypt.app.domain.BlockMode
import com.focrypt.app.domain.BlockSchedule
import com.focrypt.app.domain.BreakStatus
import com.focrypt.app.domain.ScheduleLockState
import com.focrypt.app.domain.formatMinutesCeil
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

class ScheduleAdapter(
    private val onClick: (BlockSchedule) -> Unit,
    private val onToggleEnabled: (BlockSchedule, Boolean) -> Unit,
    private val onStartBreak: (BlockSchedule, Int) -> Unit,
    private val onEndBreak: (BlockSchedule) -> Unit,
) : RecyclerView.Adapter<ScheduleAdapter.ViewHolder>() {

    private var items: List<BlockSchedule> = emptyList()
    private var activeIds: Set<String> = emptySet()
    private var breakStatuses: Map<String, BreakStatus> = emptyMap()
    private var lockStates: Map<String, ScheduleLockState> = emptyMap()

    fun submitList(
        schedules: List<BlockSchedule>,
        activeScheduleIds: Set<String>,
        scheduleBreakStatuses: Map<String, BreakStatus> = emptyMap(),
        scheduleLockStates: Map<String, ScheduleLockState> = emptyMap(),
    ) {
        items = schedules
        activeIds = activeScheduleIds
        breakStatuses = scheduleBreakStatuses
        lockStates = scheduleLockStates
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
        val lockState = lockStates[item.id] ?: ScheduleLockState.Unlocked
        holder.bind(item, isActive, breakStatus, lockState, onClick, onToggleEnabled, onStartBreak, onEndBreak)
    }

    override fun getItemCount(): Int = items.size

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val nameText: TextView = itemView.findViewById(R.id.scheduleName)
        private val activeBadge: TextView = itemView.findViewById(R.id.scheduleActiveBadge)
        private val rangeText: TextView = itemView.findViewById(R.id.scheduleTimeRange)
        private val daysDotsContainer: LinearLayout = itemView.findViewById(R.id.scheduleDaysDotsContainer)
        private val daysText: TextView = itemView.findViewById(R.id.scheduleDays)
        private val appsSummaryText: TextView = itemView.findViewById(R.id.scheduleAppsSummary)
        private val breakInfoText: TextView = itemView.findViewById(R.id.scheduleBreakInfo)
        private val enabledSwitch: SwitchCompat = itemView.findViewById(R.id.scheduleEnabledSwitch)
        private val btnBreakAction: Button = itemView.findViewById(R.id.btnScheduleBreakAction)
        private val dayDotViews = ArrayList<TextView>(7)

        init {
            val ctx = itemView.context
            val density = ctx.resources.displayMetrics.density
            val sizePx = (24 * density).toInt()
            val gapPx = (5 * density).toInt()

            for ((index, day) in DayOfWeek.entries.withIndex()) {
                val dot = TextView(ctx).apply {
                    text = day.getDisplayName(TextStyle.NARROW, Locale.getDefault())
                    gravity = Gravity.CENTER
                    textSize = 11f
                    setTypeface(null, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                        if (index > 0) marginStart = gapPx
                    }
                }
                dayDotViews.add(dot)
                daysDotsContainer.addView(dot)
            }
        }

        fun bind(
            schedule: BlockSchedule,
            isActive: Boolean,
            breakStatus: BreakStatus,
            lockState: ScheduleLockState,
            onClick: (BlockSchedule) -> Unit,
            onToggleEnabled: (BlockSchedule, Boolean) -> Unit,
            onStartBreak: (BlockSchedule, Int) -> Unit,
            onEndBreak: (BlockSchedule) -> Unit,
        ) {
            val ctx = itemView.context
            nameText.text = schedule.name.ifBlank {
                ctx.getString(R.string.editor_default_name)
            }
            when {
                isActive -> {
                    activeBadge.visibility = View.VISIBLE
                    activeBadge.setText(R.string.badge_active)
                    activeBadge.setBackgroundResource(R.drawable.bg_badge_active)
                    activeBadge.setTextColor(ContextCompat.getColor(ctx, R.color.status_active_text))
                }

                lockState is ScheduleLockState.StartingSoon -> {
                    activeBadge.visibility = View.VISIBLE
                    activeBadge.text = ctx.getString(
                        R.string.badge_starts_soon_format,
                        formatMinutesCeil(lockState.remainingMs),
                    )
                    val density = ctx.resources.displayMetrics.density
                    activeBadge.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 999f * density
                        setColor(ContextCompat.getColor(ctx, R.color.status_setup_bg))
                    }
                    activeBadge.setTextColor(ContextCompat.getColor(ctx, R.color.status_setup_text))
                }

                else -> {
                    activeBadge.visibility = View.GONE
                }
            }
            rangeText.text = schedule.formatRange()
            rangeText.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (schedule.enabled) R.color.text_primary else R.color.text_secondary,
                ),
            )
            daysText.text = schedule.formatDays()
            daysDotsContainer.contentDescription = schedule.formatDays()
            bindDayDots(schedule)

            val appSummary = if (schedule.blockedPackages.isEmpty()) {
                if (schedule.blockMode == BlockMode.ALLOWLIST) {
                    ctx.getString(R.string.editor_apps_allowlist_none)
                } else {
                    ctx.getString(R.string.editor_apps_none)
                }
            } else {
                val labels = schedule.blockedPackages
                    .map { InstalledAppsRepository.getAppLabel(ctx, it) }
                    .sortedWith(String.CASE_INSENSITIVE_ORDER)
                val preview = labels.take(2).joinToString(", ")
                val extra = labels.size - 2
                val appWord = if (labels.size == 1) "app" else "apps"
                val modePrefix = when (schedule.blockMode) {
                    BlockMode.BLOCKLIST -> "Block"
                    BlockMode.ALLOWLIST -> "Allow"
                }
                if (extra > 0) {
                    "$modePrefix ${labels.size} $appWord · $preview, +$extra"
                } else {
                    "$modePrefix ${labels.size} $appWord · $preview"
                }
            }
            appsSummaryText.text = if (schedule.blockedWebsites.isNotEmpty()) {
                val siteWord = if (schedule.blockedWebsites.size == 1) "site" else "sites"
                "$appSummary · ${schedule.blockedWebsites.size} $siteWord"
            } else {
                appSummary
            }

            val rule = schedule.formatBreakRule()
            if (rule == null) {
                breakInfoText.visibility = View.GONE
            } else {
                breakInfoText.visibility = View.VISIBLE
                val suffix = when (breakStatus) {
                    is BreakStatus.OnBreak -> " · On break (${formatMinutesCeil(breakStatus.remainingMs)} left)"
                    is BreakStatus.Available -> " · Break ready"
                    is BreakStatus.Cooldown -> " · Ready in ${formatMinutesCeil(breakStatus.remainingMs)}"
                    BreakStatus.Disabled -> ""
                }
                breakInfoText.text = rule + suffix
            }

            if (isActive && schedule.hasBlockingEffect) {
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

        private fun bindDayDots(schedule: BlockSchedule) {
            val ctx = itemView.context
            val activeBg = ContextCompat.getColor(ctx, R.color.status_active_bg)
            val activeFg = ContextCompat.getColor(ctx, R.color.status_active_text)
            val inactiveBg = ContextCompat.getColor(ctx, R.color.day_chip_unselected_bg)
            val inactiveFg = ContextCompat.getColor(ctx, R.color.day_chip_unselected_text)

            for ((index, day) in DayOfWeek.entries.withIndex()) {
                val selected = day in schedule.daysOfWeek
                val dot = dayDotViews[index]
                dot.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (selected) activeBg else inactiveBg)
                }
                dot.setTextColor(if (selected) activeFg else inactiveFg)
            }
        }
    }
}
