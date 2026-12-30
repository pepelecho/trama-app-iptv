package com.trama.trama.reminders

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R
import java.lang.ref.WeakReference

object ReminderReliabilityDialog {

    // WeakReference: este object es un singleton de vida larga y no debe retener con fuerza una
    // View/AlertDialog ligadas a una Activity (fuga de memoria si la Activity se destruye sin
    // pasar por el listener de dismiss de abajo).
    private var activeDialog: WeakReference<AlertDialog>? = null
    private var activeContent: WeakReference<View>? = null

    fun show(
        activity: Activity,
        launchers: ReminderReliabilityHelper.SetupLaunchers = ReminderReliabilityHelper.SetupLaunchers()
    ) {
        refreshOrShow(activity, launchers)
    }

    fun refreshOrShow(
        activity: Activity,
        launchers: ReminderReliabilityHelper.SetupLaunchers = ReminderReliabilityHelper.SetupLaunchers()
    ) {
        if (activity.isFinishing || activity.isDestroyed) return

        val status = ReminderReliabilityHelper.getSetupStatus(activity)
        if (!status.hasPendingIssues) {
            dismiss()
            ReminderReliabilityHelper.clearSetupInProgress(activity)
            return
        }

        ReminderReliabilityHelper.markSetupInProgress(activity)

        val existingDialog = activeDialog?.get()
        val existingContent = activeContent?.get()
        if (existingDialog?.isShowing == true && existingContent != null) {
            bindContent(existingContent, activity, status, launchers, existingDialog)
            return
        }

        dismiss()

        val content = LayoutInflater.from(activity).inflate(R.layout.dialog_reminder_reliability, null)
        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(content)
            .setCancelable(true)
            .create()

        dialog.setOnDismissListener {
            if (activeDialog?.get() === dialog) {
                activeDialog = null
                activeContent = null
            }
        }

        bindContent(content, activity, status, launchers, dialog)
        activeContent = WeakReference(content)
        activeDialog = WeakReference(dialog)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    fun dismiss() {
        activeDialog?.get()?.dismiss()
        activeDialog = null
        activeContent = null
    }

    private fun bindContent(
        content: View,
        activity: Activity,
        status: ReminderReliabilityHelper.SetupStatus,
        launchers: ReminderReliabilityHelper.SetupLaunchers,
        dialog: AlertDialog
    ) {
        val nextStep = ReminderReliabilityHelper.getNextStep(status) ?: return
        val totalSteps = ReminderReliabilityHelper.pendingStepCount(status)

        bindIssueRow(
            root = content.findViewById(R.id.issueNotifications),
            visible = status.needsNotifications,
            active = nextStep == ReminderReliabilityHelper.SetupStep.NOTIFICATIONS,
            titleRes = R.string.reminder_reliability_issue_notifications_title,
            hintRes = R.string.reminder_reliability_issue_notifications_hint
        )
        bindIssueRow(
            root = content.findViewById(R.id.issueExactAlarms),
            visible = status.needsExactAlarms,
            active = nextStep == ReminderReliabilityHelper.SetupStep.EXACT_ALARMS,
            titleRes = R.string.reminder_reliability_issue_exact_alarm_title,
            hintRes = R.string.reminder_reliability_issue_exact_alarm_hint
        )
        bindIssueRow(
            root = content.findViewById(R.id.issueBattery),
            visible = status.needsBatteryUnrestricted,
            active = nextStep == ReminderReliabilityHelper.SetupStep.BATTERY,
            titleRes = R.string.reminder_reliability_issue_battery_title,
            hintRes = R.string.reminder_reliability_issue_battery_hint
        )
        bindIssueRow(
            root = content.findViewById(R.id.issueAutostart),
            visible = status.needsAutostart,
            active = nextStep == ReminderReliabilityHelper.SetupStep.AUTOSTART,
            titleRes = R.string.reminder_reliability_issue_autostart_title,
            hintRes = R.string.reminder_reliability_issue_autostart_hint
        )

        val pendingHeader = content.findViewById<TextView>(R.id.tvReminderSetupPendingHeader)
        val hasVisibleIssues = listOf(
            R.id.issueNotifications,
            R.id.issueExactAlarms,
            R.id.issueBattery,
            R.id.issueAutostart
        ).any { content.findViewById<View>(it).isVisible }
        pendingHeader.isVisible = hasVisibleIssues

        val oemNote = content.findViewById<TextView>(R.id.tvReminderSetupOemNote)
        val oemNoteRes = ReminderReliabilityHelper.oemNoteRes()
        if (oemNoteRes != 0 && DeviceManufacturer.isAggressiveOem()) {
            oemNote.setText(oemNoteRes)
            oemNote.visibility = View.VISIBLE
        } else {
            oemNote.visibility = View.GONE
        }

        val progress = content.findViewById<TextView>(R.id.tvReminderSetupProgress)
        progress.text = activity.getString(R.string.reminder_reliability_step_progress, 1, totalSteps)
        progress.isVisible = hasVisibleIssues

        val primary = content.findViewById<MaterialButton>(R.id.btnReminderSetupPrimary)
        primary.setText(ReminderReliabilityHelper.stepButtonLabelRes(nextStep))
        primary.setOnClickListener {
            ReminderReliabilityHelper.performStep(activity, nextStep, launchers)
        }

        content.findViewById<TextView>(R.id.btnReminderSetupLater).setOnClickListener {
            ReminderReliabilityHelper.markSetupDismissed(activity)
            dialog.dismiss()
        }
    }

    private fun bindIssueRow(
        root: View,
        visible: Boolean,
        active: Boolean,
        titleRes: Int,
        hintRes: Int
    ) {
        root.visibility = if (visible) View.VISIBLE else View.GONE
        if (!visible) return
        root.setBackgroundResource(
            if (active) R.drawable.bg_chip_selected else R.drawable.bg_rounded_4
        )
        root.findViewById<TextView>(R.id.issueTitle).setText(titleRes)
        root.findViewById<TextView>(R.id.issueHint).setText(hintRes)
    }
}
