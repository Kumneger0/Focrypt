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
import com.focrypt.app.domain.ScheduleTighteningChecker
import com.focrypt.app.domain.WebsiteMatcher
import kotlin.math.ceil

class QuickLockDialog : DialogFragment() {

    private var initialMinutesText: String = DEFAULT_MINUTES_TEXT
    private val selectedPackages = LinkedHashSet<String>()
    private var initialWebsitesText: String = ""
    private var blockMode: BlockMode = BlockMode.BLOCKLIST
    private var allowEssentialApps: Boolean = true
    private var isTighteningActive: Boolean = false
    private var initialRemainingMinutesOnOpen: Int = 0

    private lateinit var editQuickLockMinutes: EditText
    private lateinit var quickLockAppsSummary: TextView
    private lateinit var editQuickLockWebsites: EditText
    private lateinit var quickLockErrorText: TextView
    private lateinit var checkAllowOnlyApps: CheckBox
    private lateinit var checkAllowEssentialApps: CheckBox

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
            if (::quickLockErrorText.isInitialized &&
                (blockMode == BlockMode.ALLOWLIST || selectedPackages.isNotEmpty())
            ) {
                quickLockErrorText.visibility = View.GONE
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            initialMinutesText = savedInstanceState.getString(STATE_MINUTES_TEXT, DEFAULT_MINUTES_TEXT)
            selectedPackages.addAll(savedInstanceState.getStringArrayList(STATE_PACKAGES).orEmpty())
            initialWebsitesText = savedInstanceState.getString(STATE_WEBSITES, "")
            blockMode = BlockMode.valueOf(
                savedInstanceState.getString(STATE_BLOCK_MODE, BlockMode.BLOCKLIST.name),
            )
            allowEssentialApps = savedInstanceState.getBoolean(STATE_ALLOW_ESSENTIAL_APPS, true)
            isTighteningActive = savedInstanceState.getBoolean(STATE_TIGHTENING_ACTIVE, false)
            initialRemainingMinutesOnOpen = savedInstanceState.getInt(STATE_INITIAL_REMAINING_MINUTES, 0)
        } else {
            val app = requireActivity().application as FocryptApp
            val nowMs = System.currentTimeMillis()
            val activeSession = app.configRepository.getConfig().quickLock?.takeIf { it.isActive(nowMs) }
            if (activeSession != null) {
                isTighteningActive = true
                blockMode = activeSession.blockMode
                allowEssentialApps = activeSession.allowEssentialApps
                selectedPackages.addAll(activeSession.blockedPackages)
                initialWebsitesText = activeSession.blockedWebsites.joinToString(", ")
                val remainingMin = ceil(activeSession.remainingMs(nowMs) / 60_000.0).toInt().coerceAtLeast(1)
                initialRemainingMinutesOnOpen = remainingMin
                initialMinutesText = remainingMin.toString()
            } else {
                selectedPackages.addAll(arguments?.getStringArrayList(ARG_INITIAL_PACKAGES).orEmpty())
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(
            STATE_MINUTES_TEXT,
            if (::editQuickLockMinutes.isInitialized) editQuickLockMinutes.text.toString() else initialMinutesText,
        )
        outState.putStringArrayList(STATE_PACKAGES, ArrayList(selectedPackages))
        outState.putString(
            STATE_WEBSITES,
            if (::editQuickLockWebsites.isInitialized) editQuickLockWebsites.text.toString() else initialWebsitesText,
        )
        outState.putString(STATE_BLOCK_MODE, blockMode.name)
        outState.putBoolean(STATE_ALLOW_ESSENTIAL_APPS, allowEssentialApps)
        outState.putBoolean(STATE_TIGHTENING_ACTIVE, isTighteningActive)
        outState.putInt(STATE_INITIAL_REMAINING_MINUTES, initialRemainingMinutesOnOpen)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val view = layoutInflater.inflate(R.layout.dialog_quick_lock, null)

        val dialogTitle: TextView = view.findViewById(R.id.quickLockDialogTitle)
        val dialogSubtitle: TextView = view.findViewById(R.id.quickLockDialogSubtitle)
        editQuickLockMinutes = view.findViewById(R.id.editQuickLockMinutes)
        quickLockAppsSummary = view.findViewById(R.id.quickLockAppsSummary)
        editQuickLockWebsites = view.findViewById(R.id.editQuickLockWebsites)
        editQuickLockWebsites.setText(initialWebsitesText)
        checkAllowOnlyApps = view.findViewById(R.id.checkAllowOnlyApps)
        checkAllowEssentialApps = view.findViewById(R.id.checkAllowEssentialApps)
        quickLockErrorText = view.findViewById(R.id.quickLockErrorText)
        val btnStart: Button = view.findViewById(R.id.btnQuickLockStart)

        if (isTighteningActive) {
            dialogTitle.setText(R.string.quick_lock_dialog_tighten_title)
            dialogSubtitle.setText(R.string.quick_lock_dialog_tighten_subtitle)
            btnStart.setText(R.string.btn_save)
        } else {
            dialogTitle.setText(R.string.quick_lock_dialog_title)
            dialogSubtitle.setText(R.string.quick_lock_dialog_subtitle)
            btnStart.setText(R.string.btn_start_quick_lock_action)
        }

        checkAllowOnlyApps.isChecked = blockMode == BlockMode.ALLOWLIST
        checkAllowEssentialApps.isChecked = allowEssentialApps
        checkAllowEssentialApps.visibility = if (blockMode == BlockMode.ALLOWLIST) View.VISIBLE else View.GONE
        checkAllowOnlyApps.setOnCheckedChangeListener { _, isChecked ->
            blockMode = if (isChecked) BlockMode.ALLOWLIST else BlockMode.BLOCKLIST
            checkAllowEssentialApps.visibility = if (isChecked) View.VISIBLE else View.GONE
            updateAppsSummary()
        }
        checkAllowEssentialApps.setOnCheckedChangeListener { _, isChecked ->
            allowEssentialApps = isChecked
        }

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
            val app = requireActivity().application as FocryptApp
            val activeSession = app.configRepository.getConfig().quickLock
                ?.takeIf { it.isActive(System.currentTimeMillis()) }
            val lockedSelected = if (
                activeSession != null &&
                activeSession.blockMode == BlockMode.BLOCKLIST &&
                blockMode == BlockMode.BLOCKLIST
            ) {
                activeSession.blockedPackages
            } else {
                emptySet()
            }
            val allowedToSelect = if (
                activeSession != null &&
                blockMode == BlockMode.ALLOWLIST
            ) {
                if (activeSession.blockMode == BlockMode.ALLOWLIST) {
                    activeSession.blockedPackages
                } else {
                    emptySet()
                }
            } else {
                null
            }
            appPickerLauncher.launch(
                AppPickerActivity.createIntent(
                    context = requireContext(),
                    initialPackages = selectedPackages,
                    lockedSelectedPackages = lockedSelected,
                    allowedToSelectPackages = allowedToSelect,
                ),
            )
        }

        view.findViewById<Button>(R.id.btnQuickLockCancel).setOnClickListener { dismiss() }

        btnStart.setOnClickListener {
            val minutes = editQuickLockMinutes.text.toString().trim().toIntOrNull()
            if (minutes == null ||
                minutes !in QuickLockSession.MIN_DURATION_MINUTES..QuickLockSession.MAX_DURATION_MINUTES
            ) {
                quickLockErrorText.setText(R.string.quick_lock_error_duration)
                quickLockErrorText.visibility = View.VISIBLE
                return@setOnClickListener
            }
            val parsedWebsites = WebsiteMatcher.parseEntries(editQuickLockWebsites.text.toString())
            if (blockMode == BlockMode.BLOCKLIST && selectedPackages.isEmpty() && parsedWebsites.isEmpty()) {
                quickLockErrorText.setText(R.string.quick_lock_error_apps)
                quickLockErrorText.visibility = View.VISIBLE
                return@setOnClickListener
            }

            val app = requireActivity().application as FocryptApp
            val nowMs = System.currentTimeMillis()
            val activeSession = app.configRepository.getConfig().quickLock?.takeIf { it.isActive(nowMs) }
            if (activeSession != null) {
                val computedEndsAt = nowMs + minutes * 60_000L
                val targetEndsAt = if (minutes >= initialRemainingMinutesOnOpen) {
                    maxOf(activeSession.endsAtEpochMs, computedEndsAt)
                } else {
                    computedEndsAt
                }
                if (!ScheduleTighteningChecker.isStrictTighteningQuickLock(
                        existing = activeSession,
                        updatedPackages = selectedPackages,
                        updatedMode = blockMode,
                        updatedEndsAtEpochMs = targetEndsAt,
                        updatedWebsites = parsedWebsites,
                        updatedAllowEssentialApps = allowEssentialApps,
                    )
                ) {
                    quickLockErrorText.setText(R.string.quick_lock_error_weaken)
                    quickLockErrorText.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                quickLockErrorText.visibility = View.GONE
                app.configRepository.tightenQuickLock(
                    packages = selectedPackages,
                    blockMode = blockMode,
                    endsAtEpochMs = targetEndsAt,
                    blockedWebsites = parsedWebsites,
                    allowEssentialApps = allowEssentialApps,
                )
                dismiss()
                return@setOnClickListener
            }

            quickLockErrorText.visibility = View.GONE
            app.configRepository.startQuickLock(
                blockedPackages = selectedPackages,
                blockMode = blockMode,
                durationMinutes = minutes,
                nowEpochMs = nowMs,
                blockedWebsites = parsedWebsites,
                allowEssentialApps = allowEssentialApps,
            )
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
            quickLockAppsSummary.setText(
                if (blockMode == BlockMode.ALLOWLIST) {
                    R.string.editor_apps_allowlist_none
                } else {
                    R.string.editor_apps_none
                },
            )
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
        private const val STATE_WEBSITES = "state_websites"
        private const val STATE_BLOCK_MODE = "state_block_mode"
        private const val STATE_ALLOW_ESSENTIAL_APPS = "state_allow_essential_apps"
        private const val STATE_TIGHTENING_ACTIVE = "state_tightening_active"
        private const val STATE_INITIAL_REMAINING_MINUTES = "state_initial_remaining_minutes"

        fun newInstance(initialPackages: Collection<String> = emptyList()): QuickLockDialog {
            return QuickLockDialog().apply {
                arguments = Bundle().apply {
                    putStringArrayList(ARG_INITIAL_PACKAGES, ArrayList(initialPackages))
                }
            }
        }
    }
}
