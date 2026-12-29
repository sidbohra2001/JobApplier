package com.jobapplier.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.jobapplier.MainActivity

object WidgetIntents {
    const val ACTION_SYNC_NOW = "com.jobapplier.widget.ACTION_SYNC_NOW"
    const val ACTION_SPAWN_QUICK_FILL = "com.jobapplier.widget.ACTION_SPAWN_QUICK_FILL"
    const val ACTION_DEEP_LINK = "com.jobapplier.widget.ACTION_DEEP_LINK"

    const val EXTRA_TARGET_TAB = "extra_target_tab"           // "FEED", "BROWSER", "DOCS", "SETTINGS"
    const val EXTRA_TARGET_STATUS = "extra_target_status"     // JobStatus.name
    const val EXTRA_OPEN_JOB_ID = "extra_open_job_id"         // Long
    const val EXTRA_OPEN_ADD_JOB = "extra_open_add_job"       // Boolean
    const val EXTRA_PROMPT_OVERLAY = "extra_prompt_overlay"   // Boolean

    fun openAppIntent(
        context: Context,
        requestCode: Int,
        tab: String = "FEED",
        status: String? = null,
        openJobId: Long = -1L,
        openAddJob: Boolean = false,
        promptOverlay: Boolean = false
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_DEEP_LINK
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_TARGET_TAB, tab)
            if (status != null) putExtra(EXTRA_TARGET_STATUS, status)
            if (openJobId > 0L) putExtra(EXTRA_OPEN_JOB_ID, openJobId)
            if (openAddJob) putExtra(EXTRA_OPEN_ADD_JOB, true)
            if (promptOverlay) putExtra(EXTRA_PROMPT_OVERLAY, true)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun actionBroadcastIntent(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, WidgetActionReceiver::class.java).apply {
            this.action = action
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
