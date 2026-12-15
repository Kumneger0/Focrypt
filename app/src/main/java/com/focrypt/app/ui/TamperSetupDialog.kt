package com.focrypt.app.ui

import android.app.Dialog
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import com.focrypt.app.FocryptApp
import com.focrypt.app.R
import com.focrypt.app.admin.DevicePolicyController
import com.focrypt.app.admin.SystemSecurityStatusHelper
import com.focrypt.app.domain.PasscodeHasher

class TamperSetupDialog : DialogFragment() {

    private lateinit var setupAdminStatus: TextView
    private lateinit var btnActivateAdmin: Button
    private lateinit var setupUsbWarning: TextView
    private lateinit var btnSetupOpenDevOptions: Button
    private lateinit var editPasscode: EditText
    private lateinit var editPasscodeConfirm: EditText
    private lateinit var setupPasscodeError: TextView
    private lateinit var checkBlockDevOptions: CheckBox
    private lateinit var checkBlockDateTime: CheckBox
    private lateinit var checkBlockLanguage: CheckBox
    private lateinit var checkBlockAppStores: CheckBox
    private lateinit var btnSaveRef: Button

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val view = layoutInflater.inflate(R.layout.dialog_tamper_setup, null)

        setupAdminStatus = view.findViewById(R.id.setupAdminStatus)
        btnActivateAdmin = view.findViewById(R.id.btnActivateAdmin)
        setupUsbWarning = view.findViewById(R.id.setupUsbWarning)
        btnSetupOpenDevOptions = view.findViewById(R.id.btnSetupOpenDevOptions)
        editPasscode = view.findViewById(R.id.editPasscode)
        editPasscodeConfirm = view.findViewById(R.id.editPasscodeConfirm)
        setupPasscodeError = view.findViewById(R.id.setupPasscodeError)
        checkBlockDevOptions = view.findViewById(R.id.checkBlockDevOptions)
        checkBlockDateTime = view.findViewById(R.id.checkBlockDateTime)
        checkBlockLanguage = view.findViewById(R.id.checkBlockLanguage)
        checkBlockAppStores = view.findViewById(R.id.checkBlockAppStores)

        val btnCancel: Button = view.findViewById(R.id.btnSetupCancel)
        val btnSave: Button = view.findViewById(R.id.btnSetupSave)
        btnSaveRef = btnSave

        checkBlockDevOptions.setOnCheckedChangeListener { _, _ ->
            refreshSystemStatus()
        }

        btnActivateAdmin.setOnClickListener {
            runCatching {
                startActivity(DevicePolicyController.createActivateAdminIntent(requireContext()))
            }
        }

        btnSetupOpenDevOptions.setOnClickListener {
            runCatching {
                startActivity(SystemSecurityStatusHelper.createDeveloperOptionsIntent())
            }
        }

        btnCancel.setOnClickListener { dismiss() }

        btnSave.setOnClickListener {
            val passcode = editPasscode.text.toString()
            val confirm = editPasscodeConfirm.text.toString()

            when {
                checkBlockDevOptions.isChecked &&
                    SystemSecurityStatusHelper.isUsbDebuggingEnabled(requireContext()) -> {
                    setupPasscodeError.setText(R.string.tamper_err_usb_debugging_on)
                    setupPasscodeError.visibility = View.VISIBLE
                }

                passcode.length < PasscodeHasher.MIN_PASSCODE_LENGTH -> {
                    setupPasscodeError.setText(R.string.tamper_err_short)
                    setupPasscodeError.visibility = View.VISIBLE
                }

                passcode != confirm -> {
                    setupPasscodeError.setText(R.string.tamper_err_mismatch)
                    setupPasscodeError.visibility = View.VISIBLE
                }

                else -> {
                    setupPasscodeError.visibility = View.GONE
                    val app = requireActivity().application as FocryptApp
                    val updated = app.configRepository.enableTamperProtection(
                        passcode = passcode,
                        blockDev = checkBlockDevOptions.isChecked,
                        blockDateTime = checkBlockDateTime.isChecked,
                        blockLanguage = checkBlockLanguage.isChecked,
                        blockAppStores = checkBlockAppStores.isChecked,
                    )
                    DevicePolicyController.syncDeviceOwnerRestrictions(
                        requireContext(),
                        updated.tamperConfig,
                    )
                    dismiss()
                }
            }
        }

        refreshSystemStatus()

        return AlertDialog.Builder(requireContext())
            .setView(view)
            .create()
            .also { it.window?.setBackgroundDrawableResource(android.R.color.transparent) }
    }

    override fun onResume() {
        super.onResume()
        refreshSystemStatus()
    }

    private fun refreshSystemStatus() {
        val ctx = context ?: return
        val adminActive = DevicePolicyController.isDeviceAdminActive(ctx)
        if (adminActive) {
            setupAdminStatus.setText(R.string.tamper_admin_active)
            setupAdminStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_active_text))
            btnActivateAdmin.visibility = View.GONE
        } else {
            setupAdminStatus.setText(R.string.tamper_admin_inactive)
            setupAdminStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_setup_text))
            btnActivateAdmin.visibility = View.VISIBLE
        }

        val usbDebuggingOn = SystemSecurityStatusHelper.isUsbDebuggingEnabled(ctx)
        val blockDevChecked = ::checkBlockDevOptions.isInitialized && checkBlockDevOptions.isChecked
        when {
            usbDebuggingOn && blockDevChecked -> {
                setupUsbWarning.setText(R.string.tamper_usb_must_disable)
                setupUsbWarning.setTextColor(ContextCompat.getColor(ctx, R.color.danger_text))
                setupUsbWarning.visibility = View.VISIBLE
                btnSetupOpenDevOptions.visibility = View.VISIBLE
                if (::btnSaveRef.isInitialized) {
                    btnSaveRef.isEnabled = false
                    btnSaveRef.alpha = 0.5f
                }
            }

            usbDebuggingOn && !blockDevChecked -> {
                setupUsbWarning.setText(R.string.tamper_usb_allowed_dev_mode)
                setupUsbWarning.setTextColor(ContextCompat.getColor(ctx, R.color.status_setup_text))
                setupUsbWarning.visibility = View.VISIBLE
                btnSetupOpenDevOptions.visibility = View.VISIBLE
                if (::btnSaveRef.isInitialized) {
                    btnSaveRef.isEnabled = true
                    btnSaveRef.alpha = 1f
                }
                if (::setupPasscodeError.isInitialized &&
                    setupPasscodeError.text == getString(R.string.tamper_err_usb_debugging_on)
                ) {
                    setupPasscodeError.visibility = View.GONE
                }
            }

            else -> {
                setupUsbWarning.visibility = View.GONE
                btnSetupOpenDevOptions.visibility = View.GONE
                if (::btnSaveRef.isInitialized) {
                    btnSaveRef.isEnabled = true
                    btnSaveRef.alpha = 1f
                }
                if (::setupPasscodeError.isInitialized &&
                    setupPasscodeError.text == getString(R.string.tamper_err_usb_debugging_on)
                ) {
                    setupPasscodeError.visibility = View.GONE
                }
            }
        }
    }

    companion object {
        const val TAG = "TamperSetupDialog"

        fun newInstance(): TamperSetupDialog = TamperSetupDialog()
    }
}
