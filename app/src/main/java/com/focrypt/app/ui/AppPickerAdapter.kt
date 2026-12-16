package com.focrypt.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.focrypt.app.R
import com.focrypt.app.data.InstalledApp

class AppPickerAdapter(
    private val onToggleApp: (InstalledApp) -> Unit,
) : RecyclerView.Adapter<AppPickerAdapter.ViewHolder>() {

    private var items: List<InstalledApp> = emptyList()
    private var selectedPackages: Set<String> = emptySet()
    private var lockedSelectedPackages: Set<String> = emptySet()
    private var allowedToSelectPackages: Set<String>? = null

    fun submitList(
        apps: List<InstalledApp>,
        selected: Set<String>,
        lockedSelected: Set<String> = emptySet(),
        allowedToSelect: Set<String>? = null,
    ) {
        items = apps
        selectedPackages = selected
        lockedSelectedPackages = lockedSelected
        allowedToSelectPackages = allowedToSelect
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        val isSelected = item.packageName in selectedPackages
        val isLocked = (isSelected && item.packageName in lockedSelectedPackages) ||
            (!isSelected && allowedToSelectPackages != null && item.packageName !in allowedToSelectPackages!!)
        holder.bind(item, isSelected, isLocked, onToggleApp)
    }

    override fun getItemCount(): Int = items.size

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val iconView: ImageView = itemView.findViewById(R.id.appIcon)
        private val labelView: TextView = itemView.findViewById(R.id.appLabel)
        private val packageView: TextView = itemView.findViewById(R.id.appPackage)
        private val checkbox: CheckBox = itemView.findViewById(R.id.appCheckbox)

        fun bind(
            app: InstalledApp,
            isSelected: Boolean,
            isLocked: Boolean,
            onToggleApp: (InstalledApp) -> Unit,
        ) {
            if (app.icon != null) {
                iconView.setImageDrawable(app.icon)
            } else {
                iconView.setImageResource(R.drawable.ic_shield)
            }
            labelView.text = app.label
            packageView.text = if (app.isSystemApp) {
                itemView.context.getString(R.string.picker_system_badge_format, app.packageName)
            } else {
                app.packageName
            }
            checkbox.isChecked = isSelected
            checkbox.isEnabled = !isLocked
            itemView.alpha = if (isLocked) 0.55f else 1f

            itemView.setOnClickListener {
                onToggleApp(app)
            }
        }
    }
}
