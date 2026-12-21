package com.focrypt.app.ui

import android.app.Activity
import android.app.Dialog
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import com.focrypt.app.FocryptApp
import com.focrypt.app.R
import com.focrypt.app.data.InstalledAppsRepository
import com.focrypt.app.domain.AppGroup
import java.util.UUID

class AppGroupEditorDialog : DialogFragment() {

    private lateinit var editGroupName: EditText
    private lateinit var appsSummaryText: TextView
    private lateinit var errorText: TextView

    private val selectedPackages = LinkedHashSet<String>()
    private var editingGroupId: String? = null

    private val appPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val picked = result.data
                ?.getStringArrayListExtra(AppPickerActivity.EXTRA_RESULT_SELECTED_PACKAGES)
                ?: return@registerForActivityResult
            selectedPackages.clear()
            selectedPackages.addAll(picked)
            renderAppsSummary()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            editingGroupId = savedInstanceState.getString(STATE_GROUP_ID)
            selectedPackages.addAll(
                savedInstanceState.getStringArrayList(STATE_SELECTED_PACKAGES).orEmpty(),
            )
            return
        }

        val groupId = arguments?.getString(ARG_GROUP_ID)
        editingGroupId = groupId?.takeIf { it.isNotBlank() }
        if (editingGroupId != null) {
            val app = requireActivity().application as FocryptApp
            val existing = app.configRepository.getConfig().appGroups.find { it.id == editingGroupId }
            if (existing != null) {
                selectedPackages.addAll(existing.packages)
            }
        } else {
            selectedPackages.addAll(
                arguments?.getStringArrayList(ARG_INITIAL_PACKAGES).orEmpty(),
            )
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_GROUP_ID, editingGroupId)
        outState.putStringArrayList(STATE_SELECTED_PACKAGES, ArrayList(selectedPackages))
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val view = layoutInflater.inflate(R.layout.dialog_app_group_editor, null)

        val titleView: TextView = view.findViewById(R.id.appGroupEditorTitle)
        editGroupName = view.findViewById(R.id.editAppGroupName)
        appsSummaryText = view.findViewById(R.id.appGroupAppsSummary)
        errorText = view.findViewById(R.id.appGroupEditorError)
        val btnSelectApps: Button = view.findViewById(R.id.btnSelectAppGroupApps)
        val btnDelete: Button = view.findViewById(R.id.btnDeleteAppGroup)
        val btnCancel: Button = view.findViewById(R.id.btnCancelAppGroup)
        val btnSave: Button = view.findViewById(R.id.btnSaveAppGroup)

        val isEditing = editingGroupId != null
        val isFromPicker = !isEditing && !arguments?.getStringArrayList(ARG_INITIAL_PACKAGES).isNullOrEmpty()
        titleView.setText(
            when {
                isEditing -> R.string.app_group_editor_edit_title
                isFromPicker -> R.string.picker_save_group_title
                else -> R.string.app_group_editor_new_title
            },
        )
        btnDelete.visibility = if (isEditing) View.VISIBLE else View.GONE

        if (savedInstanceState == null && editingGroupId != null) {
            val app = requireActivity().application as FocryptApp
            val existing = app.configRepository.getConfig().appGroups.find { it.id == editingGroupId }
            if (existing != null) {
                editGroupName.setText(existing.name)
            }
        }

        renderAppsSummary()

        btnSelectApps.setOnClickListener {
            val intent = AppPickerActivity.createIntent(
                context = requireContext(),
                initialPackages = selectedPackages,
                showGroups = false,
            )
            appPickerLauncher.launch(intent)
        }

        btnDelete.setOnClickListener {
            val groupId = editingGroupId ?: return@setOnClickListener
            val app = requireActivity().application as FocryptApp
            val groupName = app.configRepository.getConfig().appGroups
                .find { it.id == groupId }
                ?.name
                .orEmpty()
            app.configRepository.deleteAppGroup(groupId)
            if (groupName.isNotEmpty()) {
                Toast.makeText(
                    requireContext(),
                    getString(R.string.picker_group_deleted_format, groupName),
                    Toast.LENGTH_SHORT,
                ).show()
            }
            parentFragmentManager.setFragmentResult(REQ_APP_GROUP_CHANGED, Bundle())
            dismiss()
        }

        btnCancel.setOnClickListener { dismiss() }

        btnSave.setOnClickListener {
            errorText.visibility = View.GONE
            val cleanName = editGroupName.text.toString().trim()
            if (cleanName.isEmpty()) {
                errorText.setText(R.string.app_group_error_name)
                errorText.visibility = View.VISIBLE
                return@setOnClickListener
            }
            if (selectedPackages.isEmpty()) {
                errorText.setText(R.string.app_group_error_apps)
                errorText.visibility = View.VISIBLE
                return@setOnClickListener
            }
            val app = requireActivity().application as FocryptApp
            val group = AppGroup(
                id = editingGroupId ?: UUID.randomUUID().toString(),
                name = cleanName,
                packages = selectedPackages.toSet(),
            )
            app.configRepository.upsertAppGroup(group)
            Toast.makeText(
                requireContext(),
                getString(R.string.picker_group_saved_format, cleanName),
                Toast.LENGTH_SHORT,
            ).show()
            parentFragmentManager.setFragmentResult(REQ_APP_GROUP_CHANGED, Bundle())
            dismiss()
        }

        return AlertDialog.Builder(requireContext())
            .setView(view)
            .create()
            .also { it.window?.setBackgroundDrawableResource(android.R.color.transparent) }
    }

    private fun renderAppsSummary() {
        if (!::appsSummaryText.isInitialized || !isAdded) return
        if (selectedPackages.isEmpty()) {
            appsSummaryText.setText(R.string.editor_apps_none)
            return
        }
        val ctx = requireContext()
        val labels = selectedPackages.take(4).map { InstalledAppsRepository.getAppLabel(ctx, it) }
        val preview = if (selectedPackages.size > 4) {
            "${labels.joinToString(", ")}, +${selectedPackages.size - 4}"
        } else {
            labels.joinToString(", ")
        }
        appsSummaryText.text = if (selectedPackages.size == 1) {
            getString(R.string.app_group_summary_single_format, preview)
        } else {
            getString(R.string.app_group_summary_format, selectedPackages.size, preview)
        }
    }

    companion object {
        const val TAG = "AppGroupEditorDialog"
        const val REQ_APP_GROUP_CHANGED = "req_app_group_changed"

        private const val ARG_GROUP_ID = "arg_group_id"
        private const val ARG_INITIAL_PACKAGES = "arg_initial_packages"
        private const val STATE_GROUP_ID = "state_group_id"
        private const val STATE_SELECTED_PACKAGES = "state_selected_packages"

        fun newInstance(
            groupId: String? = null,
            initialPackages: Collection<String> = emptySet(),
        ): AppGroupEditorDialog {
            return AppGroupEditorDialog().apply {
                arguments = Bundle().apply {
                    if (!groupId.isNullOrBlank()) {
                        putString(ARG_GROUP_ID, groupId)
                    }
                    if (initialPackages.isNotEmpty()) {
                        putStringArrayList(ARG_INITIAL_PACKAGES, ArrayList(initialPackages))
                    }
                }
            }
        }
    }
}
