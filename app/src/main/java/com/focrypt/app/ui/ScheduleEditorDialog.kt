package com.focrypt.app.ui

import android.app.Activity
import android.app.Dialog
import android.app.TimePickerDialog
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import com.focrypt.app.FocryptApp
import com.focrypt.app.R
import com.focrypt.app.data.InstalledAppsRepository
import com.focrypt.app.domain.BlockMode
import com.focrypt.app.domain.BlockSchedule
import com.focrypt.app.domain.ScheduleChangePolicy
import com.focrypt.app.domain.ScheduleLockState
import com.focrypt.app.domain.ScheduleTighteningChecker
import com.focrypt.app.domain.WeakeningReason
import com.focrypt.app.domain.WebsiteMatcher
import com.focrypt.app.domain.formatMinutesCeil
import java.time.DayOfWeek
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

class ScheduleEditorDialog : DialogFragment() {

    private var scheduleId: String = ""
    private var isEditing: Boolean = false
    private var scheduleEnabled: Boolean = true
    private var startMinuteOfDay: Int = DEFAULT_START_MINUTE
    private var endMinuteOfDay: Int = DEFAULT_END_MINUTE
    private var allowBreaks: Boolean = false
    private var initialBreakDurationText: String = DEFAULT_BREAK_DURATION_TEXT
    private var initialBreakIntervalText: String = DEFAULT_BREAK_INTERVAL_TEXT
    private val selectedDays = LinkedHashSet<DayOfWeek>()
    private val selectedPackages = LinkedHashSet<String>()
    private var initialWebsitesText: String = ""
    private var blockMode: BlockMode = BlockMode.BLOCKLIST
    private var allowEssentialApps: Boolean = true

    private lateinit var nameInput: EditText
    private lateinit var editBlockedWebsites: EditText
    private lateinit var editorLockNoticeText: TextView
    private lateinit var editorActionErrorText: TextView
    private lateinit var btnStartTime: Button
    private lateinit var btnEndTime: Button
    private lateinit var previewText: TextView
    private lateinit var daysErrorText: TextView
    private lateinit var scheduleAppsSummary: TextView
    private lateinit var checkAllowOnlyApps: CheckBox
    private lateinit var checkAllowEssentialApps: CheckBox
    private lateinit var checkAllowBreaks: CheckBox
    private lateinit var breakInputsContainer: LinearLayout
    private lateinit var editBreakDuration: EditText
    private lateinit var editBreakInterval: EditText
    private lateinit var breakErrorText: TextView
    private lateinit var btnDeleteRef: Button
    private val dayButtons = LinkedHashMap<DayOfWeek, TextView>()

    private val appPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val picked = result.data
                ?.getStringArrayListExtra(AppPickerActivity.EXTRA_RESULT_SELECTED_PACKAGES)
                ?: return@registerForActivityResult
            selectedPackages.clear()
            selectedPackages.addAll(picked.filter { it.isNotBlank() })
            if (::scheduleAppsSummary.isInitialized) {
                updateAppsSummary()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            scheduleId = savedInstanceState.getString(STATE_ID, "")
            isEditing = savedInstanceState.getBoolean(STATE_EDITING, false)
            scheduleEnabled = savedInstanceState.getBoolean(STATE_ENABLED, true)
            startMinuteOfDay = savedInstanceState.getInt(STATE_START_MINUTE, DEFAULT_START_MINUTE)
            endMinuteOfDay = savedInstanceState.getInt(STATE_END_MINUTE, DEFAULT_END_MINUTE)
            allowBreaks = savedInstanceState.getBoolean(STATE_ALLOW_BREAKS, false)
            initialBreakDurationText = savedInstanceState.getString(
                STATE_BREAK_DURATION_TEXT,
                DEFAULT_BREAK_DURATION_TEXT,
            )
            initialBreakIntervalText = savedInstanceState.getString(
                STATE_BREAK_INTERVAL_TEXT,
                DEFAULT_BREAK_INTERVAL_TEXT,
            )
            val days = savedInstanceState.getStringArrayList(STATE_DAYS).orEmpty()
            for (dayName in days) {
                runCatching { DayOfWeek.valueOf(dayName) }.getOrNull()?.let { selectedDays.add(it) }
            }
            selectedPackages.addAll(savedInstanceState.getStringArrayList(STATE_PACKAGES).orEmpty())
            initialWebsitesText = savedInstanceState.getString(STATE_WEBSITES, "")
            blockMode = BlockMode.valueOf(savedInstanceState.getString(STATE_BLOCK_MODE, BlockMode.BLOCKLIST.name))
            allowEssentialApps = savedInstanceState.getBoolean(STATE_ALLOW_ESSENTIAL_APPS, true)
        } else {
            val args = arguments
            val existingId = args?.getString(ARG_ID)
            if (!existingId.isNullOrBlank()) {
                isEditing = true
                scheduleId = existingId
                scheduleEnabled = args.getBoolean(ARG_ENABLED, true)
                startMinuteOfDay = args.getInt(ARG_START_MINUTE, DEFAULT_START_MINUTE)
                endMinuteOfDay = args.getInt(ARG_END_MINUTE, DEFAULT_END_MINUTE)
                val dur = args.getInt(ARG_BREAK_DURATION, 0)
                val interval = args.getInt(ARG_BREAK_INTERVAL, 0)
                allowBreaks = dur > 0 && interval > 0
                initialBreakDurationText = if (allowBreaks) dur.toString() else DEFAULT_BREAK_DURATION_TEXT
                initialBreakIntervalText = if (allowBreaks) interval.toString() else DEFAULT_BREAK_INTERVAL_TEXT
                val days = args.getStringArrayList(ARG_DAYS).orEmpty()
                for (dayName in days) {
                    runCatching { DayOfWeek.valueOf(dayName) }.getOrNull()?.let { selectedDays.add(it) }
                }
                selectedPackages.addAll(args.getStringArrayList(ARG_BLOCKED_PACKAGES).orEmpty())
                initialWebsitesText = args.getStringArrayList(ARG_BLOCKED_WEBSITES)
                    .orEmpty()
                    .joinToString(", ")
                blockMode = BlockMode.valueOf(args.getString(ARG_BLOCK_MODE, BlockMode.BLOCKLIST.name))
                allowEssentialApps = args.getBoolean(ARG_ALLOW_ESSENTIAL_APPS, true)
            } else {
                isEditing = false
                scheduleId = UUID.randomUUID().toString()
                scheduleEnabled = true
                startMinuteOfDay = DEFAULT_START_MINUTE
                endMinuteOfDay = DEFAULT_END_MINUTE
                allowBreaks = false
                initialBreakDurationText = DEFAULT_BREAK_DURATION_TEXT
                initialBreakIntervalText = DEFAULT_BREAK_INTERVAL_TEXT
                selectedDays.addAll(BlockSchedule.WEEKDAYS)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_ID, scheduleId)
        outState.putBoolean(STATE_EDITING, isEditing)
        outState.putBoolean(STATE_ENABLED, scheduleEnabled)
        outState.putInt(STATE_START_MINUTE, startMinuteOfDay)
        outState.putInt(STATE_END_MINUTE, endMinuteOfDay)
        outState.putBoolean(STATE_ALLOW_BREAKS, allowBreaks)
        outState.putString(
            STATE_BREAK_DURATION_TEXT,
            if (::editBreakDuration.isInitialized) editBreakDuration.text.toString() else initialBreakDurationText,
        )
        outState.putString(
            STATE_BREAK_INTERVAL_TEXT,
            if (::editBreakInterval.isInitialized) editBreakInterval.text.toString() else initialBreakIntervalText,
        )
        outState.putStringArrayList(STATE_DAYS, ArrayList(selectedDays.map { it.name }))
        outState.putStringArrayList(STATE_PACKAGES, ArrayList(selectedPackages))
        outState.putString(
            STATE_WEBSITES,
            if (::editBlockedWebsites.isInitialized) editBlockedWebsites.text.toString() else initialWebsitesText,
        )
        outState.putString(STATE_BLOCK_MODE, blockMode.name)
        outState.putBoolean(STATE_ALLOW_ESSENTIAL_APPS, allowEssentialApps)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val view = layoutInflater.inflate(R.layout.dialog_schedule_editor, null)

        val titleText: TextView = view.findViewById(R.id.editorTitle)
        editorLockNoticeText = view.findViewById(R.id.editorLockNoticeText)
        editorActionErrorText = view.findViewById(R.id.editorActionErrorText)
        nameInput = view.findViewById(R.id.editScheduleName)
        btnStartTime = view.findViewById(R.id.btnStartTime)
        btnEndTime = view.findViewById(R.id.btnEndTime)
        previewText = view.findViewById(R.id.schedulePreviewText)
        daysErrorText = view.findViewById(R.id.daysErrorText)
        scheduleAppsSummary = view.findViewById(R.id.scheduleAppsSummary)
        editBlockedWebsites = view.findViewById(R.id.editBlockedWebsites)
        editBlockedWebsites.setText(initialWebsitesText)
        checkAllowOnlyApps = view.findViewById(R.id.checkAllowOnlyApps)
        checkAllowEssentialApps = view.findViewById(R.id.checkAllowEssentialApps)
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
        val btnSelectScheduleApps: Button = view.findViewById(R.id.btnSelectScheduleApps)
        checkAllowBreaks = view.findViewById(R.id.checkAllowBreaks)
        breakInputsContainer = view.findViewById(R.id.breakInputsContainer)
        editBreakDuration = view.findViewById(R.id.editBreakDuration)
        editBreakInterval = view.findViewById(R.id.editBreakInterval)
        breakErrorText = view.findViewById(R.id.breakErrorText)
        val daysContainer: LinearLayout = view.findViewById(R.id.daysContainer)
        val btnDelete: Button = view.findViewById(R.id.btnDeleteSchedule)
        btnDeleteRef = btnDelete
        val btnCancel: Button = view.findViewById(R.id.btnCancelSchedule)
        val btnSave: Button = view.findViewById(R.id.btnSaveSchedule)

        val density = resources.displayMetrics.density
        editorLockNoticeText.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 10f * density
            setColor(ContextCompat.getColor(requireContext(), R.color.status_setup_bg))
            setStroke((1 * density).toInt().coerceAtLeast(1), ContextCompat.getColor(requireContext(), R.color.status_setup_border))
        }

        titleText.setText(if (isEditing) R.string.editor_edit_title else R.string.editor_new_title)
        if (savedInstanceState == null) {
            nameInput.setText(arguments?.getString(ARG_NAME).orEmpty())
            editBreakDuration.setText(initialBreakDurationText)
            editBreakInterval.setText(initialBreakIntervalText)
        } else {
            editBreakDuration.setText(initialBreakDurationText)
            editBreakInterval.setText(initialBreakIntervalText)
        }

        checkAllowBreaks.isChecked = allowBreaks
        breakInputsContainer.visibility = if (allowBreaks) View.VISIBLE else View.GONE
        checkAllowBreaks.setOnCheckedChangeListener { _, isChecked ->
            allowBreaks = isChecked
            breakInputsContainer.visibility = if (isChecked) View.VISIBLE else View.GONE
            if (!isChecked) {
                breakErrorText.visibility = View.GONE
            }
        }

        btnSelectScheduleApps.setOnClickListener {
            val app = requireActivity().application as FocryptApp
            val config = app.configRepository.getConfig()
            val existing = if (isEditing) resolveExistingSchedule(app) else null
            val lockState = if (existing != null) {
                ScheduleTighteningChecker.evaluateLockState(
                    schedule = existing,
                    now = ZonedDateTime.now(),
                    evaluator = app.scheduleEvaluator,
                    preStartLockMinutes = config.preStartLockMinutes,
                )
            } else {
                ScheduleLockState.Unlocked
            }
            val hardLocked = lockState.isLocked && !config.tamperConfig.isLocked()
            val lockedSelected = if (
                existing != null &&
                hardLocked &&
                existing.blockMode == BlockMode.BLOCKLIST &&
                blockMode == BlockMode.BLOCKLIST
            ) {
                existing.blockedPackages
            } else {
                emptySet()
            }
            val allowedToSelect = if (
                existing != null &&
                hardLocked &&
                blockMode == BlockMode.ALLOWLIST
            ) {
                if (existing.blockMode == BlockMode.ALLOWLIST) {
                    existing.blockedPackages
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

        buildDayChips(daysContainer)
        updateTimeButtonsAndPreview()
        updateDayChips()
        updateAppsSummary()

        btnStartTime.setOnClickListener {
            showTimePicker(startMinuteOfDay) { picked ->
                startMinuteOfDay = picked
                updateTimeButtonsAndPreview()
            }
        }

        btnEndTime.setOnClickListener {
            showTimePicker(endMinuteOfDay) { picked ->
                endMinuteOfDay = picked
                updateTimeButtonsAndPreview()
            }
        }

        childFragmentManager.setFragmentResultListener(REQ_CONFIRM_WEAKEN_SAVE, this) { _, _ ->
            editorActionErrorText.visibility = View.GONE
            val schedule = buildValidatedScheduleFromInputs() ?: return@setFragmentResultListener
            (requireActivity().application as FocryptApp)
                .configRepository
                .upsertSchedule(schedule)
            dismiss()
        }
        childFragmentManager.setFragmentResultListener(REQ_CONFIRM_DELETE, this) { _, _ ->
            editorActionErrorText.visibility = View.GONE
            (requireActivity().application as FocryptApp)
                .configRepository
                .deleteSchedule(scheduleId)
            dismiss()
        }

        if (isEditing) {
            btnDelete.visibility = View.VISIBLE
            val app = requireActivity().application as FocryptApp
            val config = app.configRepository.getConfig()
            val existing = resolveExistingSchedule(app)
            if (existing != null) {
                refreshLockBanner(
                    lockState = ScheduleTighteningChecker.evaluateLockState(
                        schedule = existing,
                        now = ZonedDateTime.now(),
                        evaluator = app.scheduleEvaluator,
                        preStartLockMinutes = config.preStartLockMinutes,
                    ),
                    preStartLockMinutes = config.preStartLockMinutes,
                    hasPasscode = config.tamperConfig.isLocked(),
                )
            }
            btnDelete.setOnClickListener {
                editorActionErrorText.visibility = View.GONE
                val currentConfig = app.configRepository.getConfig()
                val currentExisting = resolveExistingSchedule(app)
                if (currentExisting == null) {
                    app.configRepository.deleteSchedule(scheduleId)
                    dismiss()
                    return@setOnClickListener
                }
                when (val policy = ScheduleTighteningChecker.evaluateDeletePolicy(
                    config = currentConfig,
                    existing = currentExisting,
                    now = ZonedDateTime.now(),
                    evaluator = app.scheduleEvaluator,
                )) {
                    ScheduleChangePolicy.Allowed -> {
                        app.configRepository.deleteSchedule(scheduleId)
                        dismiss()
                    }

                    is ScheduleChangePolicy.BlockedByScheduleLock -> {
                        showLockError(policy.lockState, currentConfig.preStartLockMinutes)
                    }

                    ScheduleChangePolicy.RequiresPasscode -> {
                        if (app.passcodeSession.isUnlocked(currentConfig.tamperConfig)) {
                            app.configRepository.deleteSchedule(scheduleId)
                            dismiss()
                        } else if (childFragmentManager.findFragmentByTag(PasscodeVerifyDialog.TAG) == null) {
                            PasscodeVerifyDialog.newInstance(
                                requestKey = REQ_CONFIRM_DELETE,
                                subtitle = getString(R.string.tamper_verify_weaken_schedule),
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
            editorActionErrorText.visibility = View.GONE
            val schedule = buildValidatedScheduleFromInputs() ?: return@setOnClickListener
            val app = requireActivity().application as FocryptApp
            if (!isEditing) {
                app.configRepository.upsertSchedule(schedule)
                dismiss()
                return@setOnClickListener
            }
            val config = app.configRepository.getConfig()
            val existing = resolveExistingSchedule(app)
            if (existing == null) {
                app.configRepository.upsertSchedule(schedule)
                dismiss()
                return@setOnClickListener
            }
            when (val policy = ScheduleTighteningChecker.evaluateEditPolicy(
                config = config,
                existing = existing,
                updated = schedule,
                now = ZonedDateTime.now(),
                evaluator = app.scheduleEvaluator,
            )) {
                ScheduleChangePolicy.Allowed -> {
                    app.configRepository.upsertSchedule(schedule)
                    dismiss()
                }

                is ScheduleChangePolicy.BlockedByScheduleLock -> {
                    showLockError(policy.lockState, config.preStartLockMinutes, existing, schedule)
                }

                ScheduleChangePolicy.RequiresPasscode -> {
                    if (app.passcodeSession.isUnlocked(config.tamperConfig)) {
                        app.configRepository.upsertSchedule(schedule)
                        dismiss()
                    } else if (childFragmentManager.findFragmentByTag(PasscodeVerifyDialog.TAG) == null) {
                        PasscodeVerifyDialog.newInstance(
                            requestKey = REQ_CONFIRM_WEAKEN_SAVE,
                            subtitle = getString(R.string.tamper_verify_weaken_schedule),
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

    private fun buildValidatedScheduleFromInputs(): BlockSchedule? {
        if (selectedDays.isEmpty()) {
            daysErrorText.visibility = View.VISIBLE
            return null
        }

        var breakDuration = 0
        var breakInterval = 0
        if (checkAllowBreaks.isChecked) {
            val parsedDur = editBreakDuration.text.toString().trim().toIntOrNull()
            val parsedInt = editBreakInterval.text.toString().trim().toIntOrNull()
            if (parsedDur == null ||
                parsedInt == null ||
                parsedDur !in 1..BlockSchedule.MAX_BREAK_DURATION_MINUTES ||
                parsedInt !in BlockSchedule.MIN_BREAK_INTERVAL_MINUTES..BlockSchedule.MAX_BREAK_INTERVAL_MINUTES
            ) {
                breakErrorText.setText(R.string.editor_break_error)
                breakErrorText.visibility = View.VISIBLE
                return null
            }
            if (!BlockSchedule.isValidBreakRule(parsedDur, parsedInt)) {
                breakErrorText.text = getString(
                    R.string.editor_break_ratio_error_format,
                    BlockSchedule.maxBreakDurationForInterval(parsedInt),
                    parsedInt,
                )
                breakErrorText.visibility = View.VISIBLE
                return null
            }
            breakErrorText.visibility = View.GONE
            breakDuration = parsedDur
            breakInterval = parsedInt
        }

        val name = nameInput.text.toString().trim().ifEmpty {
            getString(R.string.editor_default_name)
        }
        return BlockSchedule(
            id = scheduleId,
            name = name,
            enabled = scheduleEnabled,
            daysOfWeek = selectedDays.toSet(),
            startMinuteOfDay = startMinuteOfDay,
            endMinuteOfDay = endMinuteOfDay,
            blockedPackages = selectedPackages.toSet(),
            blockedWebsites = WebsiteMatcher.parseEntries(editBlockedWebsites.text.toString()),
            blockMode = blockMode,
            allowEssentialApps = allowEssentialApps,
            breakDurationMinutes = breakDuration,
            breakIntervalMinutes = breakInterval,
        )
    }

    private fun resolveExistingSchedule(app: FocryptApp): BlockSchedule? {
        return app.configRepository.getConfig().schedules.firstOrNull { it.id == scheduleId }
            ?: existingScheduleFromArgs()
    }

    private fun refreshLockBanner(
        lockState: ScheduleLockState,
        preStartLockMinutes: Int,
        hasPasscode: Boolean = false,
    ) {
        when (lockState) {
            ScheduleLockState.Active -> {
                editorLockNoticeText.setText(
                    if (hasPasscode) {
                        R.string.editor_lock_notice_active_passcode
                    } else {
                        R.string.editor_lock_notice_active
                    },
                )
                editorLockNoticeText.visibility = View.VISIBLE
            }
            is ScheduleLockState.StartingSoon -> {
                editorLockNoticeText.text = if (hasPasscode) {
                    getString(
                        R.string.editor_lock_notice_soon_passcode_format,
                        formatMinutesCeil(lockState.remainingMs),
                    )
                } else {
                    getString(
                        R.string.editor_lock_notice_soon_format,
                        formatMinutesCeil(lockState.remainingMs),
                        preStartLockMinutes,
                    )
                }
                editorLockNoticeText.visibility = View.VISIBLE
            }
            ScheduleLockState.Unlocked -> {
                editorLockNoticeText.visibility = View.GONE
            }
        }
        if (::btnDeleteRef.isInitialized) {
            btnDeleteRef.alpha = if (lockState.isLocked && !hasPasscode) 0.45f else 1f
        }
    }

    private fun showLockError(
        lockState: ScheduleLockState,
        preStartLockMinutes: Int,
        existing: BlockSchedule? = null,
        updated: BlockSchedule? = null,
    ) {
        refreshLockBanner(lockState, preStartLockMinutes, hasPasscode = false)
        val reasonsText = if (existing != null && updated != null) {
            ScheduleTighteningChecker.findWeakeningReasons(existing, updated)
                .joinToString(", ") { formatWeakeningReason(it) }
                .takeIf { it.isNotEmpty() }
        } else {
            null
        }
        when (lockState) {
            ScheduleLockState.Active -> {
                editorActionErrorText.text = if (reasonsText != null) {
                    getString(R.string.editor_lock_error_active_reasons_format, reasonsText)
                } else {
                    getString(R.string.editor_lock_error_active)
                }
                editorActionErrorText.visibility = View.VISIBLE
            }
            is ScheduleLockState.StartingSoon -> {
                val timeLeft = formatMinutesCeil(lockState.remainingMs)
                editorActionErrorText.text = if (reasonsText != null) {
                    getString(
                        R.string.editor_lock_error_soon_reasons_format,
                        timeLeft,
                        reasonsText,
                        preStartLockMinutes,
                    )
                } else {
                    getString(
                        R.string.editor_lock_error_soon_format,
                        timeLeft,
                        preStartLockMinutes,
                    )
                }
                editorActionErrorText.visibility = View.VISIBLE
            }
            ScheduleLockState.Unlocked -> {
                editorActionErrorText.visibility = View.GONE
            }
        }
    }

    private fun formatWeakeningReason(reason: WeakeningReason): String {
        val resId = when (reason) {
            WeakeningReason.DISABLED -> R.string.weaken_reason_disabled
            WeakeningReason.REMOVED_BLOCKED_APPS -> R.string.weaken_reason_removed_blocked_apps
            WeakeningReason.REMOVED_BLOCKED_WEBSITES -> R.string.weaken_reason_removed_blocked_websites
            WeakeningReason.ADDED_ALLOWED_APPS -> R.string.weaken_reason_added_allowed_apps
            WeakeningReason.CHANGED_MODE -> R.string.weaken_reason_changed_mode
            WeakeningReason.REMOVED_DAYS -> R.string.weaken_reason_removed_days
            WeakeningReason.SHORTENED_WINDOW -> R.string.weaken_reason_shortened_window
            WeakeningReason.LOOSENED_BREAKS -> R.string.weaken_reason_loosened_breaks
        }
        return getString(resId)
    }

    private fun existingScheduleFromArgs(): BlockSchedule? {
        val args = arguments ?: return null
        val id = args.getString(ARG_ID)?.takeIf { it.isNotBlank() } ?: return null
        val days = args.getStringArrayList(ARG_DAYS)
            .orEmpty()
            .mapNotNull { runCatching { DayOfWeek.valueOf(it) }.getOrNull() }
            .toSet()
        return BlockSchedule(
            id = id,
            name = args.getString(ARG_NAME).orEmpty(),
            enabled = args.getBoolean(ARG_ENABLED, true),
            daysOfWeek = days,
            startMinuteOfDay = args.getInt(ARG_START_MINUTE, DEFAULT_START_MINUTE),
            endMinuteOfDay = args.getInt(ARG_END_MINUTE, DEFAULT_END_MINUTE),
            blockedPackages = args.getStringArrayList(ARG_BLOCKED_PACKAGES).orEmpty().toSet(),
            blockedWebsites = args.getStringArrayList(ARG_BLOCKED_WEBSITES).orEmpty().toSet(),
            blockMode = BlockMode.valueOf(args.getString(ARG_BLOCK_MODE, BlockMode.BLOCKLIST.name)),
            allowEssentialApps = args.getBoolean(ARG_ALLOW_ESSENTIAL_APPS, true),
            breakDurationMinutes = args.getInt(ARG_BREAK_DURATION, 0),
            breakIntervalMinutes = args.getInt(ARG_BREAK_INTERVAL, 0),
        )
    }

    private fun updateAppsSummary() {
        val ctx = context ?: return
        if (selectedPackages.isEmpty()) {
            scheduleAppsSummary.setText(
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
        scheduleAppsSummary.text = if (extra > 0) {
            "${labels.size} $appWord: $preview, +$extra more"
        } else {
            "${labels.size} $appWord: $preview"
        }
    }

    private fun buildDayChips(container: LinearLayout) {
        container.removeAllViews()
        dayButtons.clear()

        val density = resources.displayMetrics.density
        val marginPx = (3 * density).toInt()
        val heightPx = (38 * density).toInt()

        for ((index, day) in DayOfWeek.entries.withIndex()) {
            val chip = TextView(requireContext()).apply {
                text = day.getDisplayName(TextStyle.NARROW, Locale.getDefault())
                gravity = Gravity.CENTER
                textSize = 13f
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(0, heightPx, 1f).apply {
                    if (index > 0) marginStart = marginPx
                    if (index < DayOfWeek.entries.lastIndex) marginEnd = marginPx
                }
                setOnClickListener {
                    if (day in selectedDays) {
                        selectedDays.remove(day)
                    } else {
                        selectedDays.add(day)
                        daysErrorText.visibility = View.GONE
                    }
                    updateDayChips()
                }
            }
            dayButtons[day] = chip
            container.addView(chip)
        }
    }

    private fun updateDayChips() {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        val selectedBg = ContextCompat.getColor(ctx, R.color.accent_primary)
        val selectedText = ContextCompat.getColor(ctx, R.color.text_on_accent)
        val unselectedBg = ContextCompat.getColor(ctx, R.color.day_chip_unselected_bg)
        val unselectedText = ContextCompat.getColor(ctx, R.color.day_chip_unselected_text)

        for ((day, chip) in dayButtons) {
            val isSelected = day in selectedDays
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8f * density
                setColor(if (isSelected) selectedBg else unselectedBg)
            }
            chip.background = bg
            chip.setTextColor(if (isSelected) selectedText else unselectedText)
            chip.isSelected = isSelected
            val fullDay = day.getDisplayName(TextStyle.FULL, Locale.getDefault())
            chip.contentDescription = if (isSelected) "$fullDay selected" else "$fullDay not selected"
        }
    }

    private fun updateTimeButtonsAndPreview() {
        btnStartTime.text = BlockSchedule.formatTime(startMinuteOfDay)
        btnEndTime.text = BlockSchedule.formatTime(endMinuteOfDay)
        val previewSchedule = BlockSchedule(
            id = scheduleId.ifBlank { "preview" },
            name = "",
            enabled = true,
            daysOfWeek = selectedDays,
            startMinuteOfDay = startMinuteOfDay,
            endMinuteOfDay = endMinuteOfDay,
        )
        previewText.text = previewSchedule.formatRange()
    }

    private fun showTimePicker(currentMinute: Int, onPicked: (Int) -> Unit) {
        val hour = currentMinute / 60
        val minute = currentMinute % 60
        TimePickerDialog(
            requireContext(),
            { _, pickedHour, pickedMinute ->
                onPicked(pickedHour * 60 + pickedMinute)
            },
            hour,
            minute,
            DateFormat.is24HourFormat(requireContext()),
        ).show()
    }

    companion object {
        const val TAG = "ScheduleEditorDialog"

        private const val DEFAULT_START_MINUTE = 9 * 60
        private const val DEFAULT_END_MINUTE = 17 * 60
        private const val DEFAULT_BREAK_DURATION_TEXT = "10"
        private const val DEFAULT_BREAK_INTERVAL_TEXT = "60"

        private const val ARG_ID = "arg_id"
        private const val ARG_NAME = "arg_name"
        private const val ARG_ENABLED = "arg_enabled"
        private const val ARG_START_MINUTE = "arg_start_minute"
        private const val ARG_END_MINUTE = "arg_end_minute"
        private const val ARG_BREAK_DURATION = "arg_break_duration"
        private const val ARG_BREAK_INTERVAL = "arg_break_interval"
        private const val ARG_DAYS = "arg_days"
        private const val ARG_BLOCKED_PACKAGES = "arg_blocked_packages"
        private const val ARG_BLOCKED_WEBSITES = "arg_blocked_websites"
        private const val ARG_BLOCK_MODE = "arg_block_mode"
        private const val ARG_ALLOW_ESSENTIAL_APPS = "arg_allow_essential_apps"

        private const val REQ_CONFIRM_WEAKEN_SAVE = "req_confirm_weaken_save"
        private const val REQ_CONFIRM_DELETE = "req_confirm_delete"

        private const val STATE_ID = "state_id"
        private const val STATE_EDITING = "state_editing"
        private const val STATE_ENABLED = "state_enabled"
        private const val STATE_START_MINUTE = "state_start_minute"
        private const val STATE_END_MINUTE = "state_end_minute"
        private const val STATE_ALLOW_BREAKS = "state_allow_breaks"
        private const val STATE_BREAK_DURATION_TEXT = "state_break_duration_text"
        private const val STATE_BREAK_INTERVAL_TEXT = "state_break_interval_text"
        private const val STATE_DAYS = "state_days"
        private const val STATE_PACKAGES = "state_packages"
        private const val STATE_WEBSITES = "state_websites"
        private const val STATE_BLOCK_MODE = "state_block_mode"
        private const val STATE_ALLOW_ESSENTIAL_APPS = "state_allow_essential_apps"

        fun newInstance(existing: BlockSchedule?): ScheduleEditorDialog {
            val dialog = ScheduleEditorDialog()
            if (existing != null) {
                dialog.arguments = Bundle().apply {
                    putString(ARG_ID, existing.id)
                    putString(ARG_NAME, existing.name)
                    putBoolean(ARG_ENABLED, existing.enabled)
                    putInt(ARG_START_MINUTE, existing.startMinuteOfDay)
                    putInt(ARG_END_MINUTE, existing.endMinuteOfDay)
                    putInt(ARG_BREAK_DURATION, existing.breakDurationMinutes)
                    putInt(ARG_BREAK_INTERVAL, existing.breakIntervalMinutes)
                    putStringArrayList(ARG_DAYS, ArrayList(existing.daysOfWeek.map { it.name }))
                    putStringArrayList(ARG_BLOCKED_PACKAGES, ArrayList(existing.blockedPackages))
                    putStringArrayList(ARG_BLOCKED_WEBSITES, ArrayList(existing.blockedWebsites))
                    putString(ARG_BLOCK_MODE, existing.blockMode.name)
                    putBoolean(ARG_ALLOW_ESSENTIAL_APPS, existing.allowEssentialApps)
                }
            }
            return dialog
        }
    }
}
