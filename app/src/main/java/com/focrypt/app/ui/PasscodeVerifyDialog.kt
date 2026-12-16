package com.focrypt.app.ui

import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import com.focrypt.app.FocryptApp
import com.focrypt.app.R
import com.focrypt.app.domain.PasscodeHasher
import com.focrypt.app.domain.PasscodeThrottle

class PasscodeVerifyDialog : DialogFragment() {

    private lateinit var editVerifyPasscode: EditText
    private lateinit var verifyErrorText: TextView
    private lateinit var btnConfirm: Button

    private val handler = Handler(Looper.getMainLooper())
    private val countdownTick = object : Runnable {
        override fun run() {
            refreshLockoutUi()
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val view = layoutInflater.inflate(R.layout.dialog_passcode_verify, null)

        val verifySubtitle: TextView = view.findViewById(R.id.verifySubtitle)
        editVerifyPasscode = view.findViewById(R.id.editVerifyPasscode)
        verifyErrorText = view.findViewById(R.id.verifyErrorText)
        btnConfirm = view.findViewById(R.id.btnVerifyConfirm)
        val btnCancel: Button = view.findViewById(R.id.btnVerifyCancel)

        val args = arguments
        val requestKey = args?.getString(ARG_REQUEST_KEY).orEmpty()
        val subtitle = args?.getString(ARG_SUBTITLE).orEmpty()
            .ifBlank { getString(R.string.tamper_verify_subtitle) }
        val confirmLabel = args?.getString(ARG_CONFIRM_LABEL).orEmpty()
            .ifBlank { getString(R.string.btn_continue) }
        val isDestructive = args?.getBoolean(ARG_IS_DESTRUCTIVE, false) == true
        val payload = args?.getBundle(ARG_PAYLOAD) ?: Bundle()

        verifySubtitle.text = subtitle
        btnConfirm.text = confirmLabel
        if (isDestructive) {
            btnConfirm.setBackgroundResource(R.drawable.bg_btn_danger)
            btnConfirm.setTextColor(ContextCompat.getColor(requireContext(), R.color.danger_text))
        } else {
            btnConfirm.setBackgroundResource(R.drawable.bg_btn_primary)
            btnConfirm.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_on_accent))
        }

        val submitAction = {
            if (verifyPasscode()) {
                if (requestKey.isNotBlank()) {
                    parentFragmentManager.setFragmentResult(requestKey, Bundle(payload))
                }
                dismiss()
            }
        }

        btnConfirm.setOnClickListener { submitAction() }
        editVerifyPasscode.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitAction()
                true
            } else {
                false
            }
        }
        btnCancel.setOnClickListener { dismiss() }

        refreshLockoutUi()

        return AlertDialog.Builder(requireContext())
            .setView(view)
            .create()
            .also { it.window?.setBackgroundDrawableResource(android.R.color.transparent) }
    }

    override fun onDismiss(dialog: DialogInterface) {
        handler.removeCallbacks(countdownTick)
        super.onDismiss(dialog)
    }

    override fun onDestroyView() {
        handler.removeCallbacks(countdownTick)
        super.onDestroyView()
    }

    private fun refreshLockoutUi(): Long {
        if (!isAdded || !::btnConfirm.isInitialized) return 0L
        val app = requireActivity().application as FocryptApp
        val tamper = app.configRepository.getConfig().tamperConfig
        val remainingMs = PasscodeThrottle.remainingLockoutMs(tamper, System.currentTimeMillis())

        handler.removeCallbacks(countdownTick)
        if (remainingMs > 0L) {
            btnConfirm.isEnabled = false
            btnConfirm.alpha = 0.5f
            editVerifyPasscode.isEnabled = false
            verifyErrorText.text = getString(
                R.string.tamper_verify_lockout_format,
                PasscodeThrottle.formatCooldown(remainingMs),
            )
            verifyErrorText.visibility = View.VISIBLE
            handler.postDelayed(countdownTick, 1000L)
        } else {
            val wasLockedOut = !btnConfirm.isEnabled
            btnConfirm.isEnabled = true
            btnConfirm.alpha = 1f
            editVerifyPasscode.isEnabled = true
            if (wasLockedOut) {
                verifyErrorText.visibility = View.GONE
            }
        }
        return remainingMs
    }

    private fun verifyPasscode(): Boolean {
        if (refreshLockoutUi() > 0L) {
            return false
        }

        val app = requireActivity().application as FocryptApp
        val tamper = app.configRepository.getConfig().tamperConfig
        val candidate = editVerifyPasscode.text.toString()
        val ok = PasscodeHasher.verify(
            passcode = candidate,
            saltBase64 = tamper.passcodeSalt,
            expectedHashBase64 = tamper.passcodeHash,
        )
        if (ok) {
            app.configRepository.resetFailedPasscodeAttempts()
            app.passcodeSession.markUnlocked(tamper)
            verifyErrorText.visibility = View.GONE
            return true
        }

        val updated = app.configRepository.recordFailedPasscodeAttempt().tamperConfig
        editVerifyPasscode.setText("")
        val lockoutMs = PasscodeThrottle.remainingLockoutMs(updated, System.currentTimeMillis())
        if (lockoutMs > 0L) {
            refreshLockoutUi()
        } else {
            val left = PasscodeThrottle.attemptsBeforeLockout(updated)
            verifyErrorText.text = getString(R.string.tamper_verify_wrong_remaining_format, left)
            verifyErrorText.visibility = View.VISIBLE
        }
        return false
    }

    companion object {
        const val TAG = "PasscodeVerifyDialog"

        private const val ARG_REQUEST_KEY = "arg_request_key"
        private const val ARG_SUBTITLE = "arg_subtitle"
        private const val ARG_CONFIRM_LABEL = "arg_confirm_label"
        private const val ARG_IS_DESTRUCTIVE = "arg_is_destructive"
        private const val ARG_PAYLOAD = "arg_payload"

        fun newInstance(
            requestKey: String,
            subtitle: String,
            confirmLabel: String,
            isDestructive: Boolean = false,
            payload: Bundle = Bundle(),
        ): PasscodeVerifyDialog {
            return PasscodeVerifyDialog().apply {
                arguments = Bundle().apply {
                    putString(ARG_REQUEST_KEY, requestKey)
                    putString(ARG_SUBTITLE, subtitle)
                    putString(ARG_CONFIRM_LABEL, confirmLabel)
                    putBoolean(ARG_IS_DESTRUCTIVE, isDestructive)
                    putBundle(ARG_PAYLOAD, payload)
                }
            }
        }
    }
}
