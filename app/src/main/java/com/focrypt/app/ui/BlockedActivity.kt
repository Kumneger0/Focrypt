package com.focrypt.app.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.focrypt.app.FocryptApp
import com.focrypt.app.R
import com.focrypt.app.domain.BreakStatus
import com.focrypt.app.domain.formatMinutesCeil
import java.time.ZonedDateTime

class BlockedActivity : AppCompatActivity() {

    private lateinit var blockedModeBadge: TextView
    private lateinit var blockedTitle: TextView
    private lateinit var blockedAppMessage: TextView
    private lateinit var blockedScheduleMessage: TextView
    private lateinit var blockedBreakCard: View
    private lateinit var blockedBreakStatus: TextView
    private lateinit var btnTakeBreak: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_blocked)
        InsetsHelper.applySystemBarPadding(findViewById(R.id.blockedRoot))

        blockedModeBadge = findViewById(R.id.blockedModeBadge)
        blockedTitle = findViewById(R.id.blockedTitle)
        blockedAppMessage = findViewById(R.id.blockedAppMessage)
        blockedScheduleMessage = findViewById(R.id.blockedScheduleMessage)
        blockedBreakCard = findViewById(R.id.blockedBreakCard)
        blockedBreakStatus = findViewById(R.id.blockedBreakStatus)
        btnTakeBreak = findViewById(R.id.btnTakeBreak)

        findViewById<Button>(R.id.btnGoHome).setOnClickListener {
            navigateHomeAndFinish()
        }

        findViewById<Button>(R.id.btnOpenFocrypt).setOnClickListener {
            val mainIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            startActivity(mainIntent)
            finish()
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    navigateHomeAndFinish()
                }
            },
        )

        renderIntentDetails(intent)
    }

    override fun onResume() {
        super.onResume()
        renderIntentDetails(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        renderIntentDetails(intent)
    }

    private fun renderIntentDetails(intent: Intent?) {
        val tamperReason = intent?.getStringExtra(EXTRA_TAMPER_REASON_TEXT)
        if (!tamperReason.isNullOrBlank()) {
            blockedModeBadge.setText(R.string.blocked_badge_tamper)
            blockedTitle.setText(R.string.tamper_blocked_title)
            blockedAppMessage.visibility = View.VISIBLE
            blockedAppMessage.text = tamperReason
            blockedScheduleMessage.visibility = View.GONE
            blockedBreakCard.visibility = View.GONE
            blockedBreakStatus.visibility = View.GONE
            btnTakeBreak.visibility = View.GONE
            return
        }

        blockedModeBadge.setText(R.string.blocked_badge_focus)
        val blockedPkg = intent?.getStringExtra(EXTRA_BLOCKED_PACKAGE)
        val label = intent?.getStringExtra(EXTRA_BLOCKED_LABEL)
            ?.takeIf { it.isNotBlank() }
            ?: blockedPkg?.takeIf { it.isNotBlank() }
            ?: "This app"

        blockedTitle.text = getString(R.string.blocked_message_format, label)
        blockedAppMessage.visibility = View.GONE

        val scheduleSummary = intent?.getStringExtra(EXTRA_SCHEDULE_SUMMARY)
        if (scheduleSummary.isNullOrBlank()) {
            blockedScheduleMessage.visibility = View.GONE
        } else {
            blockedScheduleMessage.visibility = View.VISIBLE
            blockedScheduleMessage.text = getString(R.string.blocked_schedule_format, scheduleSummary)
        }

        renderBreakControls(
            blockedPkg = blockedPkg,
            scheduleIds = intent?.getStringArrayListExtra(EXTRA_SCHEDULE_IDS).orEmpty(),
        )
    }

    private fun renderBreakControls(blockedPkg: String?, scheduleIds: List<String>) {
        if (scheduleIds.isEmpty()) {
            blockedBreakCard.visibility = View.GONE
            blockedBreakStatus.visibility = View.GONE
            btnTakeBreak.visibility = View.GONE
            return
        }

        val app = application as FocryptApp
        val config = app.configRepository.getConfig()
        val now = ZonedDateTime.now()
        val idSet = scheduleIds.toSet()
        val matchingSchedules = app.scheduleEvaluator
            .activeSchedules(config.schedules, now)
            .filter { it.id in idSet }

        when (val breakStatus = app.breakEvaluator.evaluateCombinedBreak(matchingSchedules, config.breakStates, now)) {
            is BreakStatus.Available -> {
                blockedBreakCard.visibility = View.VISIBLE
                blockedBreakStatus.visibility = View.VISIBLE
                blockedBreakStatus.text = getString(R.string.break_ready_format, breakStatus.durationMinutes)
                btnTakeBreak.visibility = View.VISIBLE
                btnTakeBreak.text = getString(R.string.btn_take_break_format, breakStatus.durationMinutes)
                btnTakeBreak.setOnClickListener {
                    val latestConfig = app.configRepository.getConfig()
                    val latestNow = ZonedDateTime.now()
                    val latestMatching = app.scheduleEvaluator
                        .activeSchedules(latestConfig.schedules, latestNow)
                        .filter { it.id in idSet }
                    val latestStatus = app.breakEvaluator.evaluateCombinedBreak(
                        latestMatching,
                        latestConfig.breakStates,
                        latestNow,
                    )
                    if (latestStatus is BreakStatus.Available) {
                        app.configRepository.startBreak(
                            scheduleIds = latestMatching.map { it.id },
                            durationMinutes = latestStatus.durationMinutes,
                        )
                        relaunchBlockedAppAndFinish(blockedPkg)
                    } else {
                        renderIntentDetails(intent)
                    }
                }
            }

            is BreakStatus.Cooldown -> {
                blockedBreakCard.visibility = View.VISIBLE
                blockedBreakStatus.visibility = View.VISIBLE
                blockedBreakStatus.text = getString(
                    R.string.break_available_in_format,
                    breakStatus.durationMinutes,
                    formatMinutesCeil(breakStatus.remainingMs),
                )
                btnTakeBreak.visibility = View.GONE
            }

            BreakStatus.Disabled, is BreakStatus.OnBreak -> {
                blockedBreakCard.visibility = View.GONE
                blockedBreakStatus.visibility = View.GONE
                btnTakeBreak.visibility = View.GONE
            }
        }
    }

    private fun relaunchBlockedAppAndFinish(blockedPkg: String?) {
        if (!blockedPkg.isNullOrBlank()) {
            val launchIntent = packageManager.getLaunchIntentForPackage(blockedPkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launchIntent != null) {
                runCatching { startActivity(launchIntent) }
            }
        }
        finish()
    }

    private fun navigateHomeAndFinish() {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(homeIntent)
        finish()
    }

    companion object {
        private const val EXTRA_BLOCKED_PACKAGE = "extra_blocked_package"
        private const val EXTRA_BLOCKED_LABEL = "extra_blocked_label"
        private const val EXTRA_SCHEDULE_SUMMARY = "extra_schedule_summary"
        private const val EXTRA_SCHEDULE_IDS = "extra_schedule_ids"
        private const val EXTRA_TAMPER_REASON_TEXT = "extra_tamper_reason_text"

        fun createIntent(
            context: Context,
            blockedPackage: String,
            blockedLabel: String,
            scheduleSummary: String,
            scheduleIds: ArrayList<String> = arrayListOf(),
        ): Intent {
            return Intent(context, BlockedActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION,
                )
                putExtra(EXTRA_BLOCKED_PACKAGE, blockedPackage)
                putExtra(EXTRA_BLOCKED_LABEL, blockedLabel)
                putExtra(EXTRA_SCHEDULE_SUMMARY, scheduleSummary)
                putStringArrayListExtra(EXTRA_SCHEDULE_IDS, scheduleIds)
            }
        }

        fun createTamperIntent(
            context: Context,
            blockedPackage: String,
            tamperReasonText: String,
        ): Intent {
            return Intent(context, BlockedActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION,
                )
                putExtra(EXTRA_BLOCKED_PACKAGE, blockedPackage)
                putExtra(EXTRA_TAMPER_REASON_TEXT, tamperReasonText)
            }
        }
    }
}
