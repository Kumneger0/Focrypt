package com.focrypt.app.ui

import android.app.Dialog
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import com.focrypt.app.FocryptApp
import com.focrypt.app.R
import com.focrypt.app.admin.DevicePolicyController
import com.focrypt.app.domain.PasscodeHasher

class PasscodeVerifyDialog : DialogFragment() {

    private lateinit var editVerifyPasscode: EditText
    private lateinit var verifyErrorText: TextView

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val view = layoutInflater.inflate(R.layout.dialog_passcode_verify, null)

        editVerifyPasscode = view.findViewById(R.id.editVerifyPasscode)
        verifyErrorText = view.findViewById(R.id.verifyErrorText)
        val btnUnlockTemp: Button = view.findViewById(R.id.btnVerifyUnlockTemp)
        val btnDisable: Button = view.findViewById(R.id.btnVerifyDisable)
        val btnCancel: Button = view.findViewById(R.id.btnVerifyCancel)

        btnUnlockTemp.setOnClickListener {
            if (verifyPasscode()) {
                val app = requireActivity().application as FocryptApp
                val updated = app.configRepository.temporaryUnlock(TEMP_UNLOCK_DURATION_MS)
                DevicePolicyController.syncDeviceOwnerRestrictions(
                    requireContext(),
                    updated.tamperConfig,
                )
                dismiss()
            }
        }

        btnDisable.setOnClickListener {
            if (verifyPasscode()) {
                val app = requireActivity().application as FocryptApp
                val updated = app.configRepository.disableTamperProtection()
                DevicePolicyController.syncDeviceOwnerRestrictions(
                    requireContext(),
                    updated.tamperConfig,
                )
                DevicePolicyController.deactivateDeviceAdmin(requireContext())
                dismiss()
            }
        }

        btnCancel.setOnClickListener { dismiss() }

        return AlertDialog.Builder(requireContext())
            .setView(view)
            .create()
    }

    private fun verifyPasscode(): Boolean {
        val app = requireActivity().application as FocryptApp
        val tamper = app.configRepository.getConfig().tamperConfig
        val candidate = editVerifyPasscode.text.toString()
        val ok = PasscodeHasher.verify(
            passcode = candidate,
            saltBase64 = tamper.passcodeSalt,
            expectedHashBase64 = tamper.passcodeHash,
        )
        if (!ok) {
            verifyErrorText.visibility = View.VISIBLE
        } else {
            verifyErrorText.visibility = View.GONE
        }
        return ok
    }

    companion object {
        const val TAG = "PasscodeVerifyDialog"
        const val TEMP_UNLOCK_DURATION_MS = 5 * 60_000L

        fun newInstance(): PasscodeVerifyDialog = PasscodeVerifyDialog()
    }
}
