package com.jobapplier

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jobapplier.core.model.SyncMode
import com.jobapplier.widget.WidgetUpdater
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

object AutoSyncScheduler {
    private const val WORK_NAME = "job_applier_auto_sync"
    const val CHANNEL_ID = "job_matches_channel"

    fun syncSchedule(context: Context, syncMode: SyncMode, intervalHours: Int) {
        val wm = WorkManager.getInstance(context.applicationContext)
        if (syncMode != SyncMode.AUTO) {
            wm.cancelUniqueWork(WORK_NAME)
            return
        }
        val safeHours = intervalHours.coerceIn(1, 48).toLong()
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<AutoSyncWorker>(safeHours, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }
}

class AutoSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_FORCE_SYNC = "force_sync"
    }

    override suspend fun doWork(): Result {
        val app = applicationContext as? JobApplierApp ?: return Result.failure()
        val container = app.container
        val currentSettings = container.settingsStore.settings.first()
        val forcedFromWidget = inputData.getBoolean(KEY_FORCE_SYNC, false)
        if (!forcedFromWidget && currentSettings.syncMode != SyncMode.AUTO) {
            return Result.success()
        }

        container.jobRepository.seedDefaultCareerSitesIfEmpty(container.readBundledCareerSitesJson())
        val slot = container.settingsStore.consumeNextAutoSyncSlot(slotCount = 4)
        val apiKey = container.keyStore.loadGeminiApiKey()

        return runCatching {
            val summary = container.jobRepository.syncCareerBoards(
                settings = currentSettings,
                geminiApiKey = apiKey,
                slot = slot,
                limit = 12
            )
            val now = System.currentTimeMillis()
            container.settingsStore.recordSyncCompleted(slot = slot, timeMs = now)
            if (currentSettings.syncMode == SyncMode.AUTO) {
                container.settingsStore.setNextAutoSyncTimeMs(
                    now + currentSettings.syncIntervalHours.coerceIn(1, 48) * 3_600_000L
                )
            }
            WidgetUpdater.updateAllWidgets(applicationContext)
            if (summary.readyForReview > 0) {
                postMatchNotification(applicationContext, summary.readyForReview, slot)
            }
            Result.success()
        }.getOrElse {
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    private fun postMatchNotification(context: Context, readyCount: Int, slot: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                AutoSyncScheduler.CHANNEL_ID,
                "Job Matches",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Alerts when auto-sync finds strong job matches."
            }
            mgr.createNotificationChannel(channel)
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            1001,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val noun = if (readyCount == 1) "match" else "matches"
        val notification = NotificationCompat.Builder(context, AutoSyncScheduler.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle("$readyCount new job $noun ready")
            .setContentText("Auto-sync (Slot $slot) found roles matching your rules.")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()

        runCatching { NotificationManagerCompat.from(context).notify(2001, notification) }
    }
}
