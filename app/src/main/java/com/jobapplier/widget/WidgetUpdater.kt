package com.jobapplier.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.view.View
import android.widget.RemoteViews
import com.jobapplier.JobApplierApp
import com.jobapplier.R
import com.jobapplier.core.model.JobFormatters
import com.jobapplier.core.model.JobStatus
import com.jobapplier.core.model.SyncMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

object WidgetUpdater {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun requestUpdate(context: Context) {
        val appCtx = context.applicationContext
        scope.launch { runCatching { updateAllWidgets(appCtx) } }
    }

    suspend fun updateAllWidgets(context: Context) {
        val app = context.applicationContext as? JobApplierApp ?: return
        val container = app.container
        val mgr = AppWidgetManager.getInstance(context)

        val pulseIds = mgr.getAppWidgetIds(ComponentName(context, MatchPulseWidgetProvider::class.java))
        val topIds = mgr.getAppWidgetIds(ComponentName(context, TopMatchesWidgetProvider::class.java))
        val qaIds = mgr.getAppWidgetIds(ComponentName(context, QuickActionsWidgetProvider::class.java))
        if (pulseIds.isEmpty() && topIds.isEmpty() && qaIds.isEmpty()) return

        val settings = container.settingsStore.settings.first()
        val jobs = container.jobRepository.jobs.first()

        val readyJobs = jobs
            .filter { it.status == JobStatus.READY_FOR_REVIEW }
            .sortedWith(compareByDescending<com.jobapplier.core.model.JobRecord> { it.matchScore ?: -1 }.thenByDescending { it.updatedAtMs })
        val appliedCount = jobs.count { it.status == JobStatus.SUBMITTED }
        val skippedCount = jobs.count { it.status == JobStatus.SKIPPED }

        if (pulseIds.isNotEmpty()) {
            val slotSuffix = when {
                settings.lastSyncTimeMs <= 0L -> ""
                settings.lastSyncSlot in 1..4 -> " (S${settings.lastSyncSlot})"
                else -> " (All)"
            }
            val views = RemoteViews(context.packageName, R.layout.widget_match_pulse).apply {
                setTextViewText(R.id.pulse_count_ready, readyJobs.size.toString())
                setTextViewText(R.id.pulse_count_applied, appliedCount.toString())
                setTextViewText(R.id.pulse_count_skipped, skippedCount.toString())
                setTextViewText(
                    R.id.pulse_scan_meta,
                    "Last scan: ${JobFormatters.formatRelativePast(settings.lastSyncTimeMs)}$slotSuffix"
                )
                if (settings.syncMode == SyncMode.AUTO) {
                    setViewVisibility(R.id.pulse_next_auto, View.VISIBLE)
                    setTextViewText(
                        R.id.pulse_next_auto,
                        "Next auto: ${JobFormatters.formatRelativeFuture(settings.nextAutoSyncTimeMs)} • Slot ${settings.nextAutoSyncSlot}"
                    )
                } else {
                    setViewVisibility(R.id.pulse_next_auto, View.GONE)
                }

                setOnClickPendingIntent(
                    R.id.pulse_header,
                    WidgetIntents.openAppIntent(context, 4101, tab = "FEED")
                )
                setOnClickPendingIntent(
                    R.id.pulse_btn_sync,
                    WidgetIntents.actionBroadcastIntent(context, WidgetIntents.ACTION_SYNC_NOW, 4102)
                )
                setOnClickPendingIntent(
                    R.id.pulse_tile_ready,
                    WidgetIntents.openAppIntent(context, 4103, tab = "FEED", status = JobStatus.READY_FOR_REVIEW.name)
                )
                setOnClickPendingIntent(
                    R.id.pulse_tile_applied,
                    WidgetIntents.openAppIntent(context, 4104, tab = "FEED", status = JobStatus.SUBMITTED.name)
                )
                setOnClickPendingIntent(
                    R.id.pulse_tile_skipped,
                    WidgetIntents.openAppIntent(context, 4105, tab = "FEED", status = JobStatus.SKIPPED.name)
                )
            }
            pulseIds.forEach { mgr.updateAppWidget(it, views) }
        }

        if (topIds.isNotEmpty()) {
            val rowIds = listOf(R.id.top_row_1, R.id.top_row_2, R.id.top_row_3)
            val titleIds = listOf(R.id.top_title_1, R.id.top_title_2, R.id.top_title_3)
            val metaIds = listOf(R.id.top_meta_1, R.id.top_meta_2, R.id.top_meta_3)
            val scoreIds = listOf(R.id.top_score_1, R.id.top_score_2, R.id.top_score_3)

            val views = RemoteViews(context.packageName, R.layout.widget_top_matches).apply {
                setOnClickPendingIntent(
                    R.id.top_header,
                    WidgetIntents.openAppIntent(context, 4201, tab = "FEED", status = JobStatus.READY_FOR_REVIEW.name)
                )
                setOnClickPendingIntent(
                    R.id.top_btn_refresh,
                    WidgetIntents.actionBroadcastIntent(context, WidgetIntents.ACTION_SYNC_NOW, 4202)
                )

                if (readyJobs.isEmpty()) {
                    setViewVisibility(R.id.top_empty, View.VISIBLE)
                    setViewVisibility(R.id.top_list, View.GONE)
                } else {
                    setViewVisibility(R.id.top_empty, View.GONE)
                    setViewVisibility(R.id.top_list, View.VISIBLE)
                    for (i in 0 until 3) {
                        val job = readyJobs.getOrNull(i)
                        if (job == null) {
                            setViewVisibility(rowIds[i], View.INVISIBLE)
                        } else {
                            setViewVisibility(rowIds[i], View.VISIBLE)
                            setTextViewText(titleIds[i], job.title)
                            setTextViewText(
                                metaIds[i],
                                "${job.company} • ${job.dynamicAgeLabel()}"
                            )
                            setTextViewText(scoreIds[i], job.matchScore?.let { "$it%" } ?: "—")
                            setOnClickPendingIntent(
                                rowIds[i],
                                WidgetIntents.openAppIntent(
                                    context,
                                    4210 + i,
                                    tab = "FEED",
                                    status = JobStatus.READY_FOR_REVIEW.name,
                                    openJobId = job.id
                                )
                            )
                        }
                    }
                }
            }
            topIds.forEach { mgr.updateAppWidget(it, views) }
        }

        if (qaIds.isNotEmpty()) {
            val views = RemoteViews(context.packageName, R.layout.widget_quick_actions).apply {
                setOnClickPendingIntent(
                    R.id.qa_sync,
                    WidgetIntents.actionBroadcastIntent(context, WidgetIntents.ACTION_SYNC_NOW, 4301)
                )
                setOnClickPendingIntent(
                    R.id.qa_score,
                    WidgetIntents.openAppIntent(context, 4302, tab = "FEED", openAddJob = true)
                )
                setOnClickPendingIntent(
                    R.id.qa_quickfill,
                    WidgetIntents.actionBroadcastIntent(context, WidgetIntents.ACTION_SPAWN_QUICK_FILL, 4303)
                )
                setOnClickPendingIntent(
                    R.id.qa_docs,
                    WidgetIntents.openAppIntent(context, 4304, tab = "DOCS")
                )
            }
            qaIds.forEach { mgr.updateAppWidget(it, views) }
        }
    }
}
