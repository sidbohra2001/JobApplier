package com.jobapplier.feature.feed

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Business
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WorkOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jobapplier.core.model.CareerSite
import com.jobapplier.core.model.JobFormatters
import com.jobapplier.core.model.JobRecord
import com.jobapplier.core.model.JobStatus
import com.jobapplier.core.model.ScreeningAnswer
import com.jobapplier.core.model.SyncMode
import com.jobapplier.core.ui.GlassCard
import com.jobapplier.core.ui.ScoreBadge
import com.jobapplier.core.ui.StatusChip
import com.jobapplier.core.ui.performClickHaptic
import com.jobapplier.core.ui.statusSuccessColor

data class FeedUiState(
    val jobs: List<JobRecord> = emptyList(),
    val careerSites: List<CareerSite> = emptyList(),
    val careerSiteCount: Int = 0,
    val hasGeminiKey: Boolean = false,
    val syncMode: SyncMode = SyncMode.MANUAL,
    val lastSyncTimeMs: Long = 0L,
    val lastSyncSlot: Int = 0,
    val nextAutoSyncTimeMs: Long = 0L,
    val nextAutoSyncSlot: Int = 1,
    val isSyncing: Boolean = false,
    val syncDone: Int = 0,
    val syncTotal: Int = 0,
    val syncLabel: String = "",
    val isAnalyzingManual: Boolean = false,
    val lastMessage: String? = null,
    val draftedAnswers: List<ScreeningAnswer> = emptyList(),
    val isDraftingAnswers: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FeedScreen(
    state: FeedUiState,
    onSync: (slot: Int?) -> Unit,
    onAnalyzeManual: (url: String, title: String, company: String, jdText: String) -> Unit,
    onUpdateStatus: (Long, JobStatus) -> Unit,
    onDeleteJob: (Long) -> Unit,
    onApplyExternally: (JobRecord) -> Unit,
    onOpenCareerUrl: (String) -> Unit,
    onCreateCoverLetter: (JobRecord) -> Unit,
    onAddCompany: (String) -> Unit,
    onToggleCareerSite: (Long, Boolean) -> Unit,
    onDeleteCareerSite: (Long) -> Unit,
    onDraftAnswers: (JobRecord, List<String>) -> Unit,
    onClearDraftedAnswers: () -> Unit,
    onClearMessage: () -> Unit,
    onOpenSettings: () -> Unit,
    deepLinkStatus: JobStatus? = null,
    deepLinkJobId: Long = -1L,
    deepLinkOpenAddDialog: Boolean = false,
    onDeepLinkConsumed: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    var selectedStatus by remember { mutableStateOf<JobStatus?>(JobStatus.READY_FOR_REVIEW) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedSlot by remember { mutableIntStateOf(0) } // 0 = All slots
    var showAddDialog by remember { mutableStateOf(false) }
    var showCompaniesSheet by remember { mutableStateOf(false) }
    var showAddCompanyDialog by remember { mutableStateOf(false) }
    var detailJob by remember { mutableStateOf<JobRecord?>(null) }

    LaunchedEffect(deepLinkStatus, deepLinkJobId, deepLinkOpenAddDialog, state.jobs) {
        if (deepLinkStatus != null) {
            selectedStatus = deepLinkStatus
            selectedSlot = 0
        }
        if (deepLinkOpenAddDialog) {
            showAddDialog = true
        }
        if (deepLinkJobId > 0L) {
            val found = state.jobs.firstOrNull { it.id == deepLinkJobId }
            if (found != null) {
                detailJob = found
                onDeepLinkConsumed()
            } else if (state.jobs.isNotEmpty()) {
                onDeepLinkConsumed()
            }
        } else if (deepLinkStatus != null || deepLinkOpenAddDialog) {
            onDeepLinkConsumed()
        }
    }

    val slotByJobId = remember(state.jobs, state.careerSites) {
        state.jobs.associate { job -> job.id to resolveJobSlot(job, state.careerSites) }
    }
    val slotScopedJobs = remember(state.jobs, selectedSlot, slotByJobId) {
        if (selectedSlot == 0) state.jobs
        else state.jobs.filter { slotByJobId[it.id] == selectedSlot }
    }

    val readyCount = remember(slotScopedJobs) { slotScopedJobs.count { it.status == JobStatus.READY_FOR_REVIEW } }
    val submittedCount = remember(slotScopedJobs) { slotScopedJobs.count { it.status == JobStatus.SUBMITTED } }
    val skippedCount = remember(slotScopedJobs) { slotScopedJobs.count { it.status == JobStatus.SKIPPED } }

    val filtered = remember(slotScopedJobs, selectedStatus, searchQuery) {
        val q = searchQuery.trim().lowercase()
        slotScopedJobs
            .filter { selectedStatus == null || it.status == selectedStatus }
            .filter {
                q.isEmpty() ||
                    it.title.lowercase().contains(q) ||
                    it.company.lowercase().contains(q) ||
                    it.location.lowercase().contains(q) ||
                    it.platform.lowercase().contains(q)
            }
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 108.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "JobApplier",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "${state.syncMode.label} sync • ${state.careerSiteCount} public ATS boards",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val lastSlotLabel = if (state.lastSyncSlot in 1..4) " (Slot ${state.lastSyncSlot})" else if (state.lastSyncTimeMs > 0L) " (All Slots)" else ""
                        val lastText = "Last scan: ${JobFormatters.formatRelativePast(state.lastSyncTimeMs)}$lastSlotLabel"
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = lastText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (state.syncMode == SyncMode.AUTO) {
                            Text(
                                text = "Next auto: ${JobFormatters.formatRelativeFuture(state.nextAutoSyncTimeMs)} (Slot ${state.nextAutoSyncSlot})",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Button(
                        onClick = {
                            performClickHaptic(view)
                            onSync(selectedSlot.takeIf { it > 0 })
                        },
                        enabled = !state.isSyncing && state.careerSiteCount > 0,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        if (state.isSyncing) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(if (selectedSlot == 0) "Sync All" else "Sync S$selectedSlot")
                    }
                }
            }

            if (!state.hasGeminiKey) {
                item {
                    GlassCard(emphasized = true, modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)) {
                                Text("Add your Gemini API key", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(
                                    "Exclusion filtering works offline. Add a free Gemini key in Settings for AI fit scoring & screening answers.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = onOpenSettings) { Text("Setup") }
                        }
                    }
                }
            }

            if (state.isSyncing) {
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = state.syncLabel.ifBlank { "Syncing public career boards…" },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val p = if (state.syncTotal > 0) state.syncDone.toFloat() / state.syncTotal else 0f
                            LinearProgressIndicator(progress = { p.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                            if (state.syncTotal > 0) {
                                Text(
                                    "${state.syncDone} / ${state.syncTotal}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            state.lastMessage?.let { msg ->
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = onClearMessage, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatTile("Ready", readyCount.toString(), Modifier.weight(1f))
                    StatTile("Applied", submittedCount.toString(), Modifier.weight(1f))
                    StatTile("Skipped", skippedCount.toString(), Modifier.weight(1f))
                }
            }

            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search title, company, location, ATS…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            FilterChip(
                                selected = selectedStatus == null,
                                onClick = { selectedStatus = null },
                                label = { Text("All (${slotScopedJobs.size})") }
                            )
                        }
                        items(JobStatus.entries) { st ->
                            val count = slotScopedJobs.count { it.status == st }
                            FilterChip(
                                selected = selectedStatus == st,
                                onClick = { selectedStatus = st },
                                label = { Text("${st.label} ($count)") }
                            )
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf(0 to "All Slots", 1 to "Slot 1", 2 to "Slot 2", 3 to "Slot 3", 4 to "Slot 4")) { (slot, label) ->
                            FilterChip(
                                selected = selectedSlot == slot,
                                onClick = {
                                    performClickHaptic(view)
                                    selectedSlot = slot
                                },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                        item {
                            FilterChip(
                                selected = false,
                                onClick = {
                                    performClickHaptic(view)
                                    showCompaniesSheet = true
                                },
                                leadingIcon = { Icon(Icons.Rounded.Business, contentDescription = null, modifier = Modifier.size(15.dp)) },
                                label = { Text("Companies", style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.WorkOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = "No jobs in this view yet",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Tap Sync to scan Greenhouse, Lever, Ashby, SmartRecruiters & Workday — or share/paste any LinkedIn or Naukri job.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(filtered, key = { it.id }) { job ->
                    JobListCard(
                        job = job,
                        slot = slotByJobId[job.id],
                        onClick = {
                            performClickHaptic(view)
                            onClearDraftedAnswers()
                            detailJob = job
                        }
                    )
                }
            }
        }

        FloatingActionButton(
            onClick = { showAddDialog = true },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 92.dp)
        ) {
            Icon(Icons.Rounded.Add, contentDescription = "Paste job URL or JD")
        }
    }

    if (showAddDialog) {
        AddJobDialog(
            isAnalyzing = state.isAnalyzingManual,
            onDismiss = { showAddDialog = false },
            onAnalyze = { url, title, company, jd ->
                onAnalyzeManual(url, title, company, jd)
                showAddDialog = false
            }
        )
    }

    if (showCompaniesSheet) {
        CareerCompaniesSheet(
            sites = state.careerSites,
            initialSlot = selectedSlot,
            onDismiss = { showCompaniesSheet = false },
            onOpenUrl = onOpenCareerUrl,
            onToggleEnabled = onToggleCareerSite,
            onDelete = onDeleteCareerSite,
            onRequestAddCompany = { showAddCompanyDialog = true }
        )
    }

    if (showAddCompanyDialog) {
        AddCompanyDialog(
            onDismiss = { showAddCompanyDialog = false },
            onSubmit = { name ->
                showAddCompanyDialog = false
                onAddCompany(name)
            }
        )
    }

    detailJob?.let { current ->
        val freshJob = state.jobs.firstOrNull { it.id == current.id } ?: current
        JobDetailSheet(
            job = freshJob,
            draftedAnswers = state.draftedAnswers,
            isDraftingAnswers = state.isDraftingAnswers,
            onDismiss = { detailJob = null },
            onCopyText = { label, value ->
                copyText(context, label, value)
            },
            onOpenInBrowser = {
                performClickHaptic(view)
                detailJob = null
                onApplyExternally(freshJob)
            },
            onCreateCoverLetter = {
                performClickHaptic(view)
                detailJob = null
                onCreateCoverLetter(freshJob)
            },
            onUpdateStatus = { newStatus ->
                performClickHaptic(view, confirm = true)
                onUpdateStatus(freshJob.id, newStatus)
                detailJob = null
            },
            onDelete = {
                performClickHaptic(view, confirm = true)
                onDeleteJob(freshJob.id)
                detailJob = null
            },
            onDraftAnswers = { qs -> onDraftAnswers(freshJob, qs) }
        )
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    GlassCard(modifier = modifier) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun JobListCard(job: JobRecord, slot: Int?, onClick: () -> Unit) {
    GlassCard(
        emphasized = job.status == JobStatus.READY_FOR_REVIEW,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = job.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = job.company,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                ScoreBadge(job.matchScore)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusChip(job.status)
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                ) {
                    Text(
                        text = job.platform.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }
                if (slot != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ) {
                        Text(
                            text = "S$slot",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                        )
                    }
                }
                Text(
                    text = job.dynamicAgeLabel(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Rounded.LocationOn,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = job.location + if (job.salary.isNotBlank()) "  •  ${job.salary}" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (job.matchReasoning.isNotBlank()) {
                Text(
                    text = job.matchReasoning,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun JobDetailSheet(
    job: JobRecord,
    draftedAnswers: List<ScreeningAnswer>,
    isDraftingAnswers: Boolean,
    onDismiss: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onOpenInBrowser: () -> Unit,
    onCreateCoverLetter: () -> Unit,
    onUpdateStatus: (JobStatus) -> Unit,
    onDelete: () -> Unit,
    onDraftAnswers: (List<String>) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var questionsInput by remember { mutableStateOf("") }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(job.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                    Text("${job.company} • ${job.location}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    if (job.salary.isNotBlank()) {
                        Text(job.salary, style = MaterialTheme.typography.labelLarge, color = statusSuccessColor(), fontWeight = FontWeight.Bold)
                    }
                }
                ScoreBadge(job.matchScore)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusChip(job.status)
                Text("${job.platform.uppercase()} • ${job.dynamicAgeLabel()}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (job.matchReasoning.isNotBlank()) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Match Reasoning", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Text(job.matchReasoning, style = MaterialTheme.typography.bodySmall)
                        if (job.matchDetails.model.isNotBlank()) {
                            Text("Model: ${job.matchDetails.model}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            if (job.matchDetails.matchingSkills.isNotEmpty()) {
                Text("Matching Skills", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    job.matchDetails.matchingSkills.forEach { sk ->
                        Surface(shape = RoundedCornerShape(8.dp), color = statusSuccessColor().copy(alpha = 0.14f)) {
                            Text(sk, style = MaterialTheme.typography.labelSmall, color = statusSuccessColor(), modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                }
            }

            if (job.matchDetails.missingSkills.isNotEmpty()) {
                Text("Missing / Gap Skills", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    job.matchDetails.missingSkills.forEach { sk ->
                        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.errorContainer) {
                            Text(sk, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                }
            }

            if (job.matchDetails.suggestedPitch.isNotBlank()) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Suggested Pitch", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            TextButton(onClick = { onCopyText("Pitch", job.matchDetails.suggestedPitch) }) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Copy")
                            }
                        }
                        Text(job.matchDetails.suggestedPitch, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            HorizontalDivider()

            // Screening Answer Helper
            Text("Draft Screening Answers", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = questionsInput,
                onValueChange = { questionsInput = it },
                label = { Text("Paste questions (one per line)") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    val qs = questionsInput.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    onDraftAnswers(qs)
                },
                enabled = !isDraftingAnswers && questionsInput.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isDraftingAnswers) {
                    CircularProgressIndicator(strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text("Draft with Gemini")
            }

            draftedAnswers.forEach { qa ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(qa.question, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Text(qa.answer, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { onCopyText("Answer", qa.answer) }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Copy Answer")
                        }
                    }
                }
            }

            HorizontalDivider()

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = onOpenInBrowser, modifier = Modifier.weight(1f)) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Apply Externally")
                }
                OutlinedButton(
                    onClick = { onUpdateStatus(JobStatus.SUBMITTED) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Mark Applied")
                }
            }
            OutlinedButton(onClick = onCreateCoverLetter, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Generate Cover Letter for This Job")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { onUpdateStatus(JobStatus.SKIPPED) }, modifier = Modifier.weight(1f)) {
                    Text("Skip")
                }
                OutlinedButton(onClick = { onUpdateStatus(JobStatus.READY_FOR_REVIEW) }, modifier = Modifier.weight(1f)) {
                    Text("Move to Ready")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete job", tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun AddJobDialog(
    isAnalyzing: Boolean,
    onDismiss: () -> Unit,
    onAnalyze: (url: String, title: String, company: String, jdText: String) -> Unit
) {
    var url by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var company by remember { mutableStateOf("") }
    var jdText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Analyze Job URL or JD") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("Job URL (optional)") }, singleLine = true)
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Role Title (optional)") }, singleLine = true)
                OutlinedTextField(value = company, onValueChange = { company = it }, label = { Text("Company (optional)") }, singleLine = true)
                OutlinedTextField(value = jdText, onValueChange = { jdText = it }, label = { Text("Job Description text") }, minLines = 4, maxLines = 6)
            }
        },
        confirmButton = {
            Button(
                onClick = { onAnalyze(url, title, company, jdText) },
                enabled = !isAnalyzing && (url.isNotBlank() || jdText.isNotBlank())
            ) {
                Text("Score Job")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CareerCompaniesSheet(
    sites: List<CareerSite>,
    initialSlot: Int,
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onToggleEnabled: (Long, Boolean) -> Unit,
    onDelete: (Long) -> Unit,
    onRequestAddCompany: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var slotFilter by remember { mutableIntStateOf(initialSlot.coerceIn(0, 4)) }
    var query by remember { mutableStateOf("") }

    val filteredSites = remember(sites, slotFilter, query) {
        val q = query.trim().lowercase()
        sites
            .filter { slotFilter == 0 || it.slot == slotFilter }
            .filter { q.isEmpty() || it.company.lowercase().contains(q) || it.ats.lowercase().contains(q) }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("Companies by Slot", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                    Text(
                        "${sites.size} total • new companies auto-balance to the smallest slot",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(onClick = onRequestAddCompany, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add")
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    FilterChip(
                        selected = slotFilter == 0,
                        onClick = { slotFilter = 0 },
                        label = { Text("All (${sites.size})", style = MaterialTheme.typography.labelSmall) }
                    )
                }
                items(listOf(1, 2, 3, 4)) { slot ->
                    val count = sites.count { it.slot == slot }
                    FilterChip(
                        selected = slotFilter == slot,
                        onClick = { slotFilter = slot },
                        label = { Text("Slot $slot ($count)", style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search company or ATS…") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filteredSites, key = { it.id }) { site ->
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = site.company,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = site.ats.uppercase(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "• Slot ${site.slot}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            val url = site.resolvedCareerUrl()
                            if (url.isNotBlank()) {
                                IconButton(onClick = { onOpenUrl(url) }) {
                                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open career page", modifier = Modifier.size(18.dp))
                                }
                            }
                            Switch(
                                checked = site.enabled,
                                onCheckedChange = { checked -> onToggleEnabled(site.id, checked) }
                            )
                            IconButton(onClick = { onDelete(site.id) }) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove company", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddCompanyDialog(
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Company (AI Lookup)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "The app will use AI to locate the public career board (Greenhouse, Lever, Ashby, SmartRecruiters, or Workday), verify it live, and assign it to the least-loaded slot. A progress toast will run in the background.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Company Name") },
                    placeholder = { Text("e.g. Stripe, Postman, Razorpay") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(name.trim()) },
                enabled = name.trim().isNotEmpty()
            ) { Text("Verify & Add") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

fun resolveJobSlot(job: JobRecord, sites: List<CareerSite>): Int? {
    if (sites.isEmpty()) return null
    val jobCompany = job.company.trim().lowercase()
    sites.firstOrNull { it.company.trim().lowercase() == jobCompany }?.let { return it.slot }

    val jobUrl = job.url.lowercase()
    for (site in sites) {
        val ats = site.ats.lowercase()
        val slug = site.slug.lowercase()
        if (ats == "workday") {
            val host = slug.substringBefore("|").removePrefix("https://").removePrefix("http://")
            if (host.isNotBlank() && host in jobUrl) return site.slot
        } else if (slug.isNotBlank() && ats in jobUrl && slug in jobUrl) {
            return site.slot
        }
    }
    return null
}

private fun copyText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
}
