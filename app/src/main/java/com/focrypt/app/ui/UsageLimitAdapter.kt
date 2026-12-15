package com.focrypt.app.ui

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.focrypt.app.R
import com.focrypt.app.data.InstalledAppsRepository
import com.focrypt.app.domain.UsageLimitRule
import com.focrypt.app.domain.UsageRuleStatus

class UsageLimitAdapter(
    private val onClick: (UsageLimitRule) -> Unit,
    private val onToggleEnabled: (UsageLimitRule, Boolean) -> Unit,
) : RecyclerView.Adapter<UsageLimitAdapter.ViewHolder>() {

    private var items: List<UsageLimitRule> = emptyList()
    private var statuses: Map<String, UsageRuleStatus> = emptyMap()

    fun submitList(
        rules: List<UsageLimitRule>,
        ruleStatuses: Map<String, UsageRuleStatus> = emptyMap(),
    ) {
        items = rules
        statuses = ruleStatuses
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_usage_limit, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        holder.bind(item, statuses[item.id], onClick, onToggleEnabled)
    }

    override fun getItemCount(): Int = items.size

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val nameText: TextView = itemView.findViewById(R.id.usageLimitName)
        private val reachedBadge: TextView = itemView.findViewById(R.id.usageLimitReachedBadge)
        private val summaryText: TextView = itemView.findViewById(R.id.usageLimitSummary)
        private val progressText: TextView = itemView.findViewById(R.id.usageLimitProgress)
        private val appsSummaryText: TextView = itemView.findViewById(R.id.usageLimitAppsSummary)
        private val enabledSwitch: SwitchCompat = itemView.findViewById(R.id.usageLimitEnabledSwitch)

        fun bind(
            rule: UsageLimitRule,
            status: UsageRuleStatus?,
            onClick: (UsageLimitRule) -> Unit,
            onToggleEnabled: (UsageLimitRule, Boolean) -> Unit,
        ) {
            val ctx = itemView.context
            nameText.text = rule.name.ifBlank { ctx.getString(R.string.usage_limit_default_name) }
            summaryText.text = rule.formatRuleSummary()
            summaryText.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (rule.enabled) R.color.text_primary else R.color.text_secondary,
                ),
            )

            val reached = status?.isLimitReached == true
            if (reached) {
                reachedBadge.visibility = View.VISIBLE
                val density = ctx.resources.displayMetrics.density
                reachedBadge.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f * density
                    setColor(ContextCompat.getColor(ctx, R.color.status_disabled_bg))
                }
            } else {
                reachedBadge.visibility = View.GONE
            }

            if (status != null && rule.hasLimitConfigured) {
                val parts = ArrayList<String>(2)
                if (rule.dailyTimeLimitMinutes > 0) {
                    val usedMin = (status.usedForegroundMs / 60_000L).toInt()
                    parts.add("${usedMin}m / ${rule.dailyTimeLimitMinutes}m today")
                }
                if (rule.dailyOpenLimit > 0) {
                    parts.add("${status.usedOpens} / ${rule.dailyOpenLimit} opens")
                }
                progressText.text = parts.joinToString(" · ")
                progressText.visibility = View.VISIBLE
            } else {
                progressText.visibility = View.GONE
            }

            if (rule.targetPackages.isEmpty()) {
                appsSummaryText.setText(R.string.editor_apps_none)
            } else {
                val labels = rule.targetPackages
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

            enabledSwitch.setOnCheckedChangeListener(null)
            enabledSwitch.isChecked = rule.enabled
            enabledSwitch.setOnCheckedChangeListener { _, isChecked ->
                onToggleEnabled(rule, isChecked)
            }

            itemView.setOnClickListener { onClick(rule) }
        }
    }
}
