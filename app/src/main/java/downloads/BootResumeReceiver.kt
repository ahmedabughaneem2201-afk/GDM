package com.abdallahaler.admglass.downloads

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Safely restores queue scheduler jobs and triggers pending download resume after
 * device reboot (BOOT_COMPLETED) or in-place app update (MY_PACKAGE_REPLACED).
 * Delegates execution to JobScheduler (QueueWakeService) to avoid Android 12-15 FGS bans.
 */
class BootResumeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            QueueScheduleStore.syncSystemJob(context.applicationContext)
            QueueScheduleStore.scheduleImmediateResumeJob(context.applicationContext)
        }
    }
}
