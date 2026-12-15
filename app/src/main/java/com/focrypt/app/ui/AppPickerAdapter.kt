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

    fun submitList(apps: List<InstalledApp>, selected: Set<String>) {
        items = apps
        selectedPackages = selected
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        holder.bind(item, item.packageName in selectedPackages, onToggleApp)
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
            onToggleApp: (InstalledApp) -> Unit,
        ) {
            if (app.icon != null) {
                iconView.setImageDrawable(app.icon)
            } else {
                iconView.setImageResource(R.drawable.ic_shield)
            }
            labelView.text = app.label
            packageView.text = app.packageName
            checkbox.isChecked = isSelected

            itemView.setOnClickListener {
                onToggleApp(app)
            }
        }
    }
}
