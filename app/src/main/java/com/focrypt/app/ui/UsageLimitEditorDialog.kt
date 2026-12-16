package com.focrypt.app.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import com.focrypt.app.FocryptApp
import com.focrypt.app.R
import com.focrypt.app.data.InstalledAppsRepository
import com.focrypt.app.domain.ScheduleChangePolicy
import com.focrypt.app.domain.ScheduleTighteningChecker
import com.focrypt.app.domain.UsageLimitRule
import java.time.ZonedDateTime
import java.util.UUID

class UsageLimitEditorDialog : DialogFragment() {

    private var ruleId: String = ""
    private var isEditing: Boolean = false
    private var ruleEnabled: Boolean = true
    private var initialTimeText: String = DEFAULT_TIME_TEXT
    private var initialOpensText: String = DEFAULT_OPENS_TEXT
    private val selectedPackages = LinkedHashSet<String>()

    private lateinit var lockNoticeText: TextView
    private lateinit var nameInput: EditText
    private lateinit var appsSummaryText: TextView
    private lateinit var editTimeMinutes: EditText
    private lateinit var editOpenLimit: EditText
    private lateinit var errorText: TextView
    private lateinit var btnDeleteRef: Button

    private val appPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val picked = result.data
                ?.getStringArrayListExtra(AppPickerActivity.EXTRA_RESULT_SELECTED_PACKAGES)
                ?: return@registerForActivityResult
            selectedPackages.clear()
            selectedPackages.addAll(picked.filter { it.isNotBlank() })
            if (::appsSummaryText.isInitialized) {
                updateAppsSummary()
            }
            if (::errorText.isInitialized && selectedPackages.isNotEmpty()) {
                errorText.visibility = View.GONE
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            ruleId = savedInstanceState.getString(STATE_ID, "")
            isEditing = savedInstanceState.getBoolean(STATE_EDITING, false)
            ruleEnabled = savedInstanceState.getBoolean(STATE_ENABLED, true)
            initialTimeText = savedInstanceState.getString(STATE_TIME_TEXT, DEFAULT_TIME_TEXT)
            initialOpensText = savedInstanceState.getString(STATE_OPENS_TEXT, DEFAULT_OPENS_TEXT)
            selectedPackages.addAll(savedInstanceState.getStringArrayList(STATE_PACKAGES).orEmpty())
        } else {
            val args = arguments
            val existingId = args?.getString(ARG_ID)
            if (!existingId.isNullOrBlank()) {
                isEditing = true
                ruleId = existingId
                ruleEnabled = args.getBoolean(ARG_ENABLED, true)
                initialTimeText = args.getInt(ARG_TIME_LIMIT, 0).toString()
                initialOpensText = args.getInt(ARG_OPEN_LIMIT, 0).toString()
                selectedPackages.addAll(args.getStringArrayList(ARG_PACKAGES).orEmpty())
            } else {
                isEditing = false
                ruleId = UUID.randomUUID().toString()
                ruleEnabled = true
                initialTimeText = DEFAULT_TIME_TEXT
                initialOpensText = DEFAULT_OPENS_TEXT
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_ID, ruleId)
        outState.putBoolean(STATE_EDITING, isEditing)
        outState.putBoolean(STATE_ENABLED, ruleEnabled)
        outState.putString(
            STATE_TIME_TEXT,
            if (::editTimeMinutes.isInitialized) editTimeMinutes.text.toString() else initialTimeText,
        )
        outState.putString(
            STATE_OPENS_TEXT,
            if (::editOpenLimit.isInitialized) editOpenLimit.text.toString() else initialOpensText,
        )
        outState.putStringArrayList(STATE_PACKAGES, ArrayList(selectedPackages))
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val view = layoutInflater.inflate(R.layout.dialog_usage_limit_editor, null)

        val titleText: TextView = view.findViewById(R.id.usageEditorTitle)
        lockNoticeText = view.findViewById(R.id.usageEditorLockNoticeText)
        nameInput = view.findViewById(R.id.editUsageRuleName)
        appsSummaryText = view.findViewById(R.id.usageRuleAppsSummary)
        val btnSelectApps: Button = view.findViewById(R.id.btnSelectUsageRuleApps)
        editTimeMinutes = view.findViewById(R.id.editDailyTimeLimitMinutes)
        editOpenLimit = view.findViewById(R.id.editDailyOpenLimit)
        errorText = view.findViewById(R.id.usageEditorErrorText)
        val btnDelete: Button = view.findViewById(R.id.btnDeleteUsageRule)
        btnDeleteRef = btnDelete
        val btnCancel: Button = view.findViewById(R.id.btnCancelUsageRule)
        val btnSave: Button = view.findViewById(R.id.btnSaveUsageRule)

        val density = resources.displayMetrics.density
        lockNoticeText.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 10f * density
            setColor(ContextCompat.getColor(requireContext(), R.color.status_setup_bg))
            setStroke((1 * density).toInt().coerceAtLeast(1), ContextCompat.getColor(requireContext(), R.color.status_setup_border))
        }

        titleText.setText(if (isEditing) R.string.usage_limit_edit_title else R.string.usage_limit_new_title)
        if (savedInstanceState == null) {
            nameInput.setText(arguments?.getString(ARG_NAME).orEmpty())
        }
        editTimeMinutes.setText(initialTimeText)
        editOpenLimit.setText(initialOpensText)
        updateAppsSummary()

        btnSelectApps.setOnClickListener {
            val app = requireActivity().application as FocryptApp
            val config = app.configRepository.getConfig()
            val existing = if (isEditing) resolveExistingRule(app) else null
            val lockedSelected = if (
                existing != null &&
                !config.tamperConfig.isLocked() &&
                isRuleReachedToday(app, existing)
            ) {
                existing.targetPackages
            } else {
                emptySet()
            }
            appPickerLauncher.launch(
                AppPickerActivity.createIntent(
                    context = requireContext(),
                    initialPackages = selectedPackages,
                    lockedSelectedPackages = lockedSelected,
                ),
            )
        }

        childFragmentManager.setFragmentResultListener(REQ_CONFIRM_WEAKEN_SAVE, this) { _, _ ->
            errorText.visibility = View.GONE
            val rule = buildValidatedRuleFromInputs() ?: return@setFragmentResultListener
            (requireActivity().application as FocryptApp)
                .configRepository
                .upsertUsageLimit(rule)
            dismiss()
        }

        childFragmentManager.setFragmentResultListener(REQ_CONFIRM_DELETE, this) { _, _ ->
            errorText.visibility = View.GONE
            (requireActivity().application as FocryptApp)
                .configRepository
                .deleteUsageLimit(ruleId)
            dismiss()
        }

        if (isEditing) {
            btnDelete.visibility = View.VISIBLE
            val app = requireActivity().application as FocryptApp
            val config = app.configRepository.getConfig()
            val existing = resolveExistingRule(app)
            if (existing != null) {
                refreshLockBanner(
                    reached = isRuleReachedToday(app, existing),
                    hasPasscode = config.tamperConfig.isLocked(),
                )
            }
            btnDelete.setOnClickListener {
                errorText.visibility = View.GONE
                val currentExisting = resolveExistingRule(app)
                if (currentExisting == null) {
                    app.configRepository.deleteUsageLimit(ruleId)
                    dismiss()
                    return@setOnClickListener
                }
                val currentConfig = app.configRepository.getConfig()
                val reached = isRuleReachedToday(app, currentExisting)
                when (ScheduleTighteningChecker.evaluateUsageRuleDeletePolicy(
                    config = currentConfig,
                    isLimitReachedToday = reached,
                )) {
                    ScheduleChangePolicy.Allowed -> {
                        app.configRepository.deleteUsageLimit(ruleId)
                        dismiss()
                    }

                    is ScheduleChangePolicy.BlockedByScheduleLock -> {
                        showLockError()
                    }

                    ScheduleChangePolicy.RequiresPasscode -> {
                        if (app.passcodeSession.isUnlocked(currentConfig.tamperConfig)) {
                            app.configRepository.deleteUsageLimit(ruleId)
                            dismiss()
                        } else if (childFragmentManager.findFragmentByTag(PasscodeVerifyDialog.TAG) == null) {
                            PasscodeVerifyDialog.newInstance(
                                requestKey = REQ_CONFIRM_DELETE,
                                subtitle = getString(R.string.tamper_verify_weaken_usage_limit),
                                confirmLabel = getString(R.string.btn_delete),
                                isDestructive = true,
                            ).show(childFragmentManager, PasscodeVerifyDialog.TAG)
                        }
                    }
                }
            }
        }

        btnCancel.setOnClickListener { dismiss() }

        btnSave.setOnClickListener {
            errorText.visibility = View.GONE
            val rule = buildValidatedRuleFromInputs() ?: return@setOnClickListener
            val app = requireActivity().application as FocryptApp
            if (!isEditing) {
                app.configRepository.upsertUsageLimit(rule)
                dismiss()
                return@setOnClickListener
            }
            val existing = resolveExistingRule(app)
            if (existing == null) {
                app.configRepository.upsertUsageLimit(rule)
                dismiss()
                return@setOnClickListener
            }
            val currentConfig = app.configRepository.getConfig()
            val reached = isRuleReachedToday(app, existing)
            when (ScheduleTighteningChecker.evaluateUsageRuleEditPolicy(
                config = currentConfig,
                existing = existing,
                updated = rule,
                isLimitReachedToday = reached,
            )) {
                ScheduleChangePolicy.Allowed -> {
                    app.configRepository.upsertUsageLimit(rule)
                    dismiss()
                }

                is ScheduleChangePolicy.BlockedByScheduleLock -> {
                    showLockError()
                }

                ScheduleChangePolicy.RequiresPasscode -> {
                    if (app.passcodeSession.isUnlocked(currentConfig.tamperConfig)) {
                        app.configRepository.upsertUsageLimit(rule)
                        dismiss()
                    } else if (childFragmentManager.findFragmentByTag(PasscodeVerifyDialog.TAG) == null) {
                        PasscodeVerifyDialog.newInstance(
                            requestKey = REQ_CONFIRM_WEAKEN_SAVE,
                            subtitle = getString(R.string.tamper_verify_weaken_usage_limit),
                            confirmLabel = getString(R.string.btn_save),
                            isDestructive = false,
                        ).show(childFragmentManager, PasscodeVerifyDialog.TAG)
                    }
                }
            }
        }

        return AlertDialog.Builder(requireContext())
            .setView(view)
            .create()
            .also { it.window?.setBackgroundDrawableResource(android.R.color.transparent) }
    }

    private fun buildValidatedRuleFromInputs(): UsageLimitRule? {
        if (selectedPackages.isEmpty()) {
            errorText.setText(R.string.usage_limit_error_apps)
            errorText.visibility = View.VISIBLE
            return null
        }
        val timeMin = editTimeMinutes.text.toString().trim().ifEmpty { "0" }.toIntOrNull()
        val openLimit = editOpenLimit.text.toString().trim().ifEmpty { "0" }.toIntOrNull()
        if (timeMin == null ||
            openLimit == null ||
            timeMin !in 0..UsageLimitRule.MAX_DAILY_TIME_MINUTES ||
            openLimit !in 0..UsageLimitRule.MAX_DAILY_OPENS ||
            (timeMin == 0 && openLimit == 0)
        ) {
            errorText.setText(R.string.usage_limit_error_values)
            errorText.visibility = View.VISIBLE
            return null
        }
        val name = nameInput.text.toString().trim().ifEmpty {
            getString(R.string.usage_limit_default_name)
        }
        return UsageLimitRule(
            id = ruleId,
            name = name,
            enabled = ruleEnabled,
            targetPackages = selectedPackages.toSet(),
            dailyTimeLimitMinutes = timeMin,
            dailyOpenLimit = openLimit,
        )
    }

    private fun resolveExistingRule(app: FocryptApp): UsageLimitRule? {
        return app.configRepository.getConfig().usageLimits.firstOrNull { it.id == ruleId }
            ?: existingRuleFromArgs()
    }

    private fun existingRuleFromArgs(): UsageLimitRule? {
        val args = arguments ?: return null
        val id = args.getString(ARG_ID)?.takeIf { it.isNotBlank() } ?: return null
        return UsageLimitRule(
            id = id,
            name = args.getString(ARG_NAME).orEmpty(),
            enabled = args.getBoolean(ARG_ENABLED, true),
            targetPackages = args.getStringArrayList(ARG_PACKAGES).orEmpty().toSet(),
            dailyTimeLimitMinutes = args.getInt(ARG_TIME_LIMIT, 0),
            dailyOpenLimit = args.getInt(ARG_OPEN_LIMIT, 0),
        )
    }

    private fun isRuleReachedToday(app: FocryptApp, rule: UsageLimitRule): Boolean {
        val usage = app.usageTracker.getTodayUsage(ZonedDateTime.now(), forceRefresh = true)
        return app.usageLimitEvaluator.evaluateRule(rule, usage).isLimitReached
    }

    private fun refreshLockBanner(reached: Boolean, hasPasscode: Boolean = false) {
        if (reached) {
            lockNoticeText.setText(
                if (hasPasscode) {
                    R.string.usage_limit_lock_notice_passcode
                } else {
                    R.string.usage_limit_lock_notice
                },
            )
            lockNoticeText.visibility = View.VISIBLE
        } else {
            lockNoticeText.visibility = View.GONE
        }
        if (::btnDeleteRef.isInitialized) {
            btnDeleteRef.alpha = if (reached && !hasPasscode) 0.45f else 1f
        }
    }

    private fun showLockError() {
        refreshLockBanner(reached = true, hasPasscode = false)
        errorText.setText(R.string.usage_limit_lock_error)
        errorText.visibility = View.VISIBLE
    }

    private fun updateAppsSummary() {
        val ctx = context ?: return
        if (selectedPackages.isEmpty()) {
            appsSummaryText.setText(R.string.editor_apps_none)
            return
        }
        val labels = selectedPackages
            .map { InstalledAppsRepository.getAppLabel(ctx, it) }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
        val preview = labels.take(3).joinToString(", ")
        val extra = labels.size - 3
        val appWord = if (labels.size == 1) "app" else "apps"
        appsSummaryText.text = if (extra > 0) {
            "${labels.size} $appWord: $preview, +$extra more"
        } else {
            "${labels.size} $appWord: $preview"
        }
    }

    companion object {
        const val TAG = "UsageLimitEditorDialog"

        private const val DEFAULT_TIME_TEXT = "30"
        private const val DEFAULT_OPENS_TEXT = "0"

        private const val ARG_ID = "arg_id"
        private const val ARG_NAME = "arg_name"
        private const val ARG_ENABLED = "arg_enabled"
        private const val ARG_TIME_LIMIT = "arg_time_limit"
        private const val ARG_OPEN_LIMIT = "arg_open_limit"
        private const val ARG_PACKAGES = "arg_packages"

        private const val REQ_CONFIRM_WEAKEN_SAVE = "req_confirm_weaken_usage_save"
        private const val REQ_CONFIRM_DELETE = "req_confirm_usage_delete"

        private const val STATE_ID = "state_id"
        private const val STATE_EDITING = "state_editing"
        private const val STATE_ENABLED = "state_enabled"
        private const val STATE_TIME_TEXT = "state_time_text"
        private const val STATE_OPENS_TEXT = "state_opens_text"
        private const val STATE_PACKAGES = "state_packages"

        fun newInstance(existing: UsageLimitRule?): UsageLimitEditorDialog {
            val dialog = UsageLimitEditorDialog()
            if (existing != null) {
                dialog.arguments = Bundle().apply {
                    putString(ARG_ID, existing.id)
                    putString(ARG_NAME, existing.name)
                    putBoolean(ARG_ENABLED, existing.enabled)
                    putInt(ARG_TIME_LIMIT, existing.dailyTimeLimitMinutes)
                    putInt(ARG_OPEN_LIMIT, existing.dailyOpenLimit)
                    putStringArrayList(ARG_PACKAGES, ArrayList(existing.targetPackages))
                }
            }
            return dialog
        }
    }
}
