package com.focrypt.app.ui

import android.app.Activity
import android.app.Dialog
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import com.focrypt.app.FocryptApp
import com.focrypt.app.R
import com.focrypt.app.data.InstalledAppsRepository
import com.focrypt.app.domain.BlockMode
import com.focrypt.app.domain.QuickLockSession

class QuickLockDialog : DialogFragment() {

    private var initialMinutesText: String = DEFAULT_MINUTES_TEXT
    private val selectedPackages = LinkedHashSet<String>()
    private var blockMode: BlockMode = BlockMode.BLOCKLIST

    private lateinit var editQuickLockMinutes: EditText
    private lateinit var quickLockAppsSummary: TextView
    private lateinit var quickLockErrorText: TextView
    private lateinit var checkAllowOnlyApps: CheckBox

    private val appPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val picked = result.data
                ?.getStringArrayListExtra(AppPickerActivity.EXTRA_RESULT_SELECTED_PACKAGES)
                ?: return@registerForActivityResult
            selectedPackages.clear()
            selectedPackages.addAll(picked.filter { it.isNotBlank() })
            if (::quickLockAppsSummary.isInitialized) {
                updateAppsSummary()
            }
            if (::quickLockErrorText.isInitialized && selectedPackages.isNotEmpty()) {
                quickLockErrorText.visibility = View.GONE
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            initialMinutesText = savedInstanceState.getString(STATE_MINUTES_TEXT, DEFAULT_MINUTES_TEXT)
            selectedPackages.addAll(savedInstanceState.getStringArrayList(STATE_PACKAGES).orEmpty())
        } else {
            selectedPackages.addAll(arguments?.getStringArrayList(ARG_INITIAL_PACKAGES).orEmpty())
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(
            STATE_MINUTES_TEXT,
            if (::editQuickLockMinutes.isInitialized) editQuickLockMinutes.text.toString() else initialMinutesText,
        )
        outState.putStringArrayList(STATE_PACKAGES, ArrayList(selectedPackages))
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val view = layoutInflater.inflate(R.layout.dialog_quick_lock, null)

        editQuickLockMinutes = view.findViewById(R.id.editQuickLockMinutes)
        quickLockAppsSummary = view.findViewById(R.id.quickLockAppsSummary)
        checkAllowOnlyApps = view.findViewById(R.id.checkAllowOnlyApps)
        checkAllowOnlyApps.isChecked = blockMode == BlockMode.ALLOWLIST
        checkAllowOnlyApps.setOnCheckedChangeListener { _, isChecked ->
            blockMode = if (isChecked) BlockMode.ALLOWLIST else BlockMode.BLOCKLIST
        }
        quickLockErrorText = view.findViewById(R.id.quickLockErrorText)

        editQuickLockMinutes.setText(initialMinutesText)
        updateAppsSummary()

        view.findViewById<Button>(R.id.btnPreset30m).setOnClickListener {
            editQuickLockMinutes.setText("30")
        }
        view.findViewById<Button>(R.id.btnPreset1h).setOnClickListener {
            editQuickLockMinutes.setText("60")
        }
        view.findViewById<Button>(R.id.btnPreset2h).setOnClickListener {
            editQuickLockMinutes.setText("120")
        }
        view.findViewById<Button>(R.id.btnPreset4h).setOnClickListener {
            editQuickLockMinutes.setText("240")
        }

        view.findViewById<Button>(R.id.btnQuickLockSelectApps).setOnClickListener {
            appPickerLauncher.launch(
                AppPickerActivity.createIntent(requireContext(), selectedPackages),
            )
        }

        view.findViewById<Button>(R.id.btnQuickLockCancel).setOnClickListener { dismiss() }

        view.findViewById<Button>(R.id.btnQuickLockStart).setOnClickListener {
            val minutes = editQuickLockMinutes.text.toString().trim().toIntOrNull()
            if (minutes == null ||
                minutes !in QuickLockSession.MIN_DURATION_MINUTES..QuickLockSession.MAX_DURATION_MINUTES
            ) {
                quickLockErrorText.setText(R.string.quick_lock_error_duration)
                quickLockErrorText.visibility = View.VISIBLE
                return@setOnClickListener
            }
            if (selectedPackages.isEmpty()) {
                quickLockErrorText.setText(R.string.quick_lock_error_apps)
                quickLockErrorText.visibility = View.VISIBLE
                return@setOnClickListener
            }
            quickLockErrorText.visibility = View.GONE
            (requireActivity().application as FocryptApp)
                .configRepository
                .startQuickLock(selectedPackages, blockMode, minutes)
            dismiss()
        }

        return AlertDialog.Builder(requireContext())
            .setView(view)
            .create()
            .also { it.window?.setBackgroundDrawableResource(android.R.color.transparent) }
    }

    private fun updateAppsSummary() {
        val ctx = context ?: return
        if (selectedPackages.isEmpty()) {
            quickLockAppsSummary.setText(R.string.editor_apps_none)
            return
        }
        val labels = selectedPackages
            .map { InstalledAppsRepository.getAppLabel(ctx, it) }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
        val preview = labels.take(3).joinToString(", ")
        val extra = labels.size - 3
        val appWord = if (labels.size == 1) "app" else "apps"
        quickLockAppsSummary.text = if (extra > 0) {
            "${labels.size} $appWord: $preview, +$extra more"
        } else {
            "${labels.size} $appWord: $preview"
        }
    }

    companion object {
        const val TAG = "QuickLockDialog"
        private const val DEFAULT_MINUTES_TEXT = "60"
        private const val ARG_INITIAL_PACKAGES = "arg_initial_packages"
        private const val STATE_MINUTES_TEXT = "state_minutes_text"
        private const val STATE_PACKAGES = "state_packages"

        fun newInstance(initialPackages: Collection<String> = emptyList()): QuickLockDialog {
            return QuickLockDialog().apply {
                arguments = Bundle().apply {
                    putStringArrayList(ARG_INITIAL_PACKAGES, ArrayList(initialPackages))
                }
            }
        }
    }
}
