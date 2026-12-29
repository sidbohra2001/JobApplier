package com.jobapplier.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.jobapplier.AutoSyncWorker
import com.jobapplier.FloatingQuickFillService
import com.jobapplier.JobApplierApp
import com.jobapplier.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            WidgetIntents.ACTION_SYNC_NOW -> {
                val request = OneTimeWorkRequestBuilder<AutoSyncWorker>()
                    .setInputData(workDataOf(AutoSyncWorker.KEY_FORCE_SYNC to true))
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build()
                    )
                    .build()
                WorkManager.getInstance(context.applicationContext)
                    .enqueueUniqueWork(
                        "job_applier_widget_sync",
                        ExistingWorkPolicy.KEEP,
                        request
                    )
                Toast.makeText(context, "Syncing next slot in background…", Toast.LENGTH_SHORT).show()
            }

            WidgetIntents.ACTION_SPAWN_QUICK_FILL -> {
                if (!Settings.canDrawOverlays(context)) {
                    val prompt = Intent(context, MainActivity::class.java).apply {
                        action = WidgetIntents.ACTION_DEEP_LINK
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        putExtra(WidgetIntents.EXTRA_TARGET_TAB, "FEED")
                        putExtra(WidgetIntents.EXTRA_PROMPT_OVERLAY, true)
                    }
                    context.startActivity(prompt)
                    return
                }
                val pending = goAsync()
                val app = context.applicationContext as? JobApplierApp
                if (app == null) {
                    pending.finish()
                    return
                }
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val settings = app.container.settingsStore.settings.first()
                        FloatingQuickFillService.start(
                            context = context.applicationContext,
                            profileJson = settings.profileJson,
                            company = "",
                            pitch = ""
                        )
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
