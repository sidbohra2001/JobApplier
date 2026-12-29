package com.jobapplier

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WorkOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jobapplier.core.model.CompanyResolveState
import com.jobapplier.core.model.JobFormatters
import com.jobapplier.core.model.JobStatus
import com.jobapplier.core.model.ResolveOutcome
import com.jobapplier.core.model.ThemeMode
import com.jobapplier.core.ui.AmbientBackdrop
import com.jobapplier.core.ui.JobApplierTheme
import com.jobapplier.core.ui.LocalIsDarkTheme
import com.jobapplier.core.ui.performClickHaptic
import com.jobapplier.core.ui.statusSuccessColor
import com.jobapplier.feature.browser.PersistentBrowserScreen
import com.jobapplier.feature.docs.DocsScreen
import com.jobapplier.feature.feed.FeedScreen
import com.jobapplier.feature.settings.SettingsScreen
import com.jobapplier.widget.WidgetIntents

enum class AppTab(val label: String, val selectedIcon: ImageVector, val unselectedIcon: ImageVector) {
    FEED("Jobs", Icons.Rounded.Work, Icons.Outlined.WorkOutline),
    BROWSER("Browser", Icons.Rounded.Language, Icons.Outlined.Language),
    DOCS("Docs", Icons.Rounded.Description, Icons.Outlined.Description),
    SETTINGS("Settings", Icons.Rounded.Settings, Icons.Outlined.Settings)
}

class MainActivity : ComponentActivity() {
    private var sharedVm: MainViewModel? = null
    private var widgetDeepLinkCallback: ((WidgetDeepLink) -> Unit)? = null

    data class WidgetDeepLink(
        val tab: AppTab = AppTab.FEED,
        val status: JobStatus? = null,
        val openJobId: Long = -1L,
        val openAddJob: Boolean = false,
        val promptOverlay: Boolean = false
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as JobApplierApp
        val initialWidgetLink = parseWidgetDeepLink(intent)
        setContent {
            val vm: MainViewModel = viewModel(factory = MainViewModel.Factory(app.container))
            sharedVm = vm
            val settings by vm.settings.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val useDark = when (settings.themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> systemDark
            }

            LaunchedEffect(useDark) {
                val style = if (useDark) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            LaunchedEffect(Unit) {
                handleIncomingShareIntent(intent, vm)
            }

            JobApplierTheme(themeMode = settings.themeMode) {
                JobApplierRoot(
                    viewModel = vm,
                    initialWidgetLink = initialWidgetLink,
                    registerDeepLinkReceiver = { cb -> widgetDeepLinkCallback = cb }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        sharedVm?.let { handleIncomingShareIntent(intent, it) }
        parseWidgetDeepLink(intent)?.let { widgetDeepLinkCallback?.invoke(it) }
    }

    private fun parseWidgetDeepLink(intent: Intent?): WidgetDeepLink? {
        if (intent?.action != WidgetIntents.ACTION_DEEP_LINK) return null
        val tabName = intent.getStringExtra(WidgetIntents.EXTRA_TARGET_TAB) ?: "FEED"
        val tab = runCatching { AppTab.valueOf(tabName) }.getOrDefault(AppTab.FEED)
        val statusName = intent.getStringExtra(WidgetIntents.EXTRA_TARGET_STATUS)
        val status = statusName?.let { runCatching { JobStatus.valueOf(it) }.getOrNull() }
        val openJobId = intent.getLongExtra(WidgetIntents.EXTRA_OPEN_JOB_ID, -1L)
        val openAddJob = intent.getBooleanExtra(WidgetIntents.EXTRA_OPEN_ADD_JOB, false)
        val promptOverlay = intent.getBooleanExtra(WidgetIntents.EXTRA_PROMPT_OVERLAY, false)
        intent.action = null
        return WidgetDeepLink(tab, status, openJobId, openAddJob, promptOverlay)
    }

    private fun handleIncomingShareIntent(intent: Intent?, vm: MainViewModel) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            if (sharedText.isNotEmpty()) {
                vm.handleSharedText(sharedText)
                intent.action = null
            }
        }
    }
}

@Composable
private fun JobApplierRoot(
    viewModel: MainViewModel,
    initialWidgetLink: MainActivity.WidgetDeepLink? = null,
    registerDeepLinkReceiver: ((MainActivity.WidgetDeepLink) -> Unit) -> Unit = {}
) {
    val context = LocalContext.current
    val view = LocalView.current
    var activeTab by rememberSaveable { mutableStateOf(AppTab.FEED) }
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val feedState by viewModel.feedState.collectAsStateWithLifecycle()
    val pendingUrl by viewModel.pendingBrowserUrl.collectAsStateWithLifecycle()
    val coverLetters by viewModel.coverLetters.collectAsStateWithLifecycle()
    val isGeneratingCl by viewModel.isGeneratingCoverLetter.collectAsStateWithLifecycle()
    val lastGeneratedCl by viewModel.lastGeneratedCoverLetter.collectAsStateWithLifecycle()
    val clPrefill by viewModel.pendingCoverLetterPrefill.collectAsStateWithLifecycle()
    val resolveState by viewModel.companyResolveState.collectAsStateWithLifecycle()
    var overlayPromptUrl by remember { mutableStateOf<String?>(null) }
    var deepLinkStatus by remember { mutableStateOf<JobStatus?>(null) }
    var deepLinkJobId by remember { mutableStateOf(-1L) }
    var deepLinkOpenAdd by remember { mutableStateOf(false) }

    fun applyWidgetLink(link: MainActivity.WidgetDeepLink) {
        activeTab = link.tab
        deepLinkStatus = link.status
        deepLinkJobId = link.openJobId
        deepLinkOpenAdd = link.openAddJob
        if (link.promptOverlay) {
            overlayPromptUrl = ""
        }
    }

    LaunchedEffect(Unit) {
        registerDeepLinkReceiver(::applyWidgetLink)
        initialWidgetLink?.let(::applyWidgetLink)
    }

    fun openExternalUrl(url: String) {
        if (JobFormatters.isSafeWebUrl(url)) {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }.onFailure {
                Toast.makeText(context, "No external browser found for this link", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(context, "No valid application URL for this job", Toast.LENGTH_SHORT).show()
        }
    }

    AmbientBackdrop(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            when (activeTab) {
                AppTab.FEED -> FeedScreen(
                    state = feedState,
                    onSync = viewModel::syncCareerBoards,
                    onAnalyzeManual = viewModel::analyzeJob,
                    onUpdateStatus = viewModel::updateJobStatus,
                    onDeleteJob = viewModel::deleteJob,
                    onApplyExternally = { job ->
                        if (!JobFormatters.isSafeWebUrl(job.url)) {
                            Toast.makeText(context, "No valid application URL for this job", Toast.LENGTH_SHORT).show()
                        } else if (Settings.canDrawOverlays(context)) {
                            FloatingQuickFillService.start(
                                context = context,
                                profileJson = settings.profileJson,
                                company = job.company,
                                pitch = job.matchDetails.suggestedPitch
                            )
                            openExternalUrl(job.url)
                        } else {
                            overlayPromptUrl = job.url
                        }
                    },
                    onOpenCareerUrl = { url -> openExternalUrl(url) },
                    onCreateCoverLetter = { job ->
                        viewModel.requestCoverLetterPrefill(job.company, job.title, job.location)
                        activeTab = AppTab.DOCS
                    },
                    onAddCompany = viewModel::resolveAndAddCompany,
                    onToggleCareerSite = viewModel::toggleCareerSiteEnabled,
                    onDeleteCareerSite = viewModel::deleteCareerSite,
                    onDraftAnswers = viewModel::draftScreeningAnswers,
                    onClearDraftedAnswers = viewModel::clearDraftedAnswers,
                    onClearMessage = viewModel::clearMessage,
                    onOpenSettings = { activeTab = AppTab.SETTINGS },
                    deepLinkStatus = deepLinkStatus,
                    deepLinkJobId = deepLinkJobId,
                    deepLinkOpenAddDialog = deepLinkOpenAdd,
                    onDeepLinkConsumed = {
                        deepLinkStatus = null
                        deepLinkJobId = -1L
                        deepLinkOpenAdd = false
                    }
                )

                AppTab.BROWSER -> PersistentBrowserScreen(
                    pendingUrl = pendingUrl,
                    onPendingUrlConsumed = viewModel::consumePendingBrowserUrl,
                    profileJson = settings.profileJson,
                    isScoring = feedState.isAnalyzingManual,
                    onScoreCapturedPage = { url, title, pageText ->
                        viewModel.analyzeJob(url = url, title = title, company = "", jdText = pageText)
                        activeTab = AppTab.FEED
                    }
                )

                AppTab.DOCS -> DocsScreen(
                    settings = settings,
                    coverLetters = coverLetters,
                    isGenerating = isGeneratingCl,
                    lastGenerated = lastGeneratedCl,
                    prefill = clPrefill,
                    onPrefillConsumed = viewModel::consumeCoverLetterPrefill,
                    onClearLastGenerated = viewModel::clearLastGeneratedCoverLetter,
                    onGenerateCoverLetter = viewModel::generateCoverLetter,
                    onSaveTemplateJson = viewModel::saveCoverLetterTemplateJson,
                    onDeleteCoverLetter = viewModel::deleteCoverLetter,
                    onImportResumeUri = viewModel::importResumeFromUri
                )

                AppTab.SETTINGS -> SettingsScreen(
                    settings = settings,
                    hasGeminiKey = feedState.hasGeminiKey,
                    careerSiteCount = feedState.careerSiteCount,
                    onSaveGeminiKey = viewModel::saveGeminiKey,
                    onClearGeminiKey = viewModel::clearGeminiKey,
                    onSaveModels = viewModel::saveModels,
                    onCheckAvailableModels = viewModel::listAvailableGeminiModels,
                    onSetThemeMode = viewModel::setThemeMode,
                    onSetSyncMode = viewModel::setSyncMode,
                    onSetSyncIntervalHours = viewModel::setSyncIntervalHours,
                    onSaveProfileJson = viewModel::saveProfileJson,
                    onSaveResumeText = viewModel::saveResumeText,
                    onImportResumeUri = viewModel::importResumeFromUri,
                    onSavePreferences = viewModel::savePreferences,
                    onImportCareerSitesJson = viewModel::importCareerSitesJson,
                    onImportPreferencesJson = viewModel::importPreferencesJson
                )
            }

            // Async floating progress / result toast for AI company career-site lookup
            AnimatedVisibility(
                visible = resolveState != null,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 86.dp)
            ) {
                resolveState?.let { st ->
                    CompanyResolveToast(
                        state = st,
                        onDismiss = viewModel::dismissCompanyResolveToast
                    )
                }
            }

            // Floating frosted-glass capsule bottom navigation bar
            val dark = LocalIsDarkTheme.current
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (dark) MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f)
                else MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 10.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AppTab.entries.forEach { tab ->
                        val selected = tab == activeTab
                        val tint = if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clickable {
                                    performClickHaptic(view)
                                    activeTab = tab
                                }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = tab.label,
                                tint = tint,
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = tint
                            )
                        }
                    }
                }
            }
        }
    }

    overlayPromptUrl?.let { pending ->
        AlertDialog(
            onDismissRequest = { overlayPromptUrl = null },
            title = { Text("Enable Floating Quick-Fill Ball?") },
            text = {
                Text(
                    "Allow 'Display over other apps' so a draggable helper ball floats over your browser for 1-tap copying of Name, Email, Phone, Location/Address, CTC, Notice Period, LinkedIn, GitHub & Skills."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        overlayPromptUrl = null
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                            )
                        }.onFailure {
                            Toast.makeText(context, "Could not open overlay permission settings", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) { Text("Allow Overlay") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        overlayPromptUrl = null
                        if (pending.isNotBlank()) openExternalUrl(pending)
                    }
                ) { Text(if (pending.isNotBlank()) "Open Browser Only" else "Cancel") }
            }
        )
    }
}

@Composable
private fun CompanyResolveToast(
    state: CompanyResolveState,
    onDismiss: () -> Unit
) {
    val bgColor = when (state.outcome) {
        ResolveOutcome.SUCCESS -> MaterialTheme.colorScheme.primaryContainer
        ResolveOutcome.FAILURE -> MaterialTheme.colorScheme.errorContainer
        null -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val fgColor = when (state.outcome) {
        ResolveOutcome.SUCCESS -> MaterialTheme.colorScheme.onPrimaryContainer
        ResolveOutcome.FAILURE -> MaterialTheme.colorScheme.onErrorContainer
        null -> MaterialTheme.colorScheme.onSurface
    }
    val borderColor = when (state.outcome) {
        ResolveOutcome.SUCCESS -> statusSuccessColor().copy(alpha = 0.6f)
        ResolveOutcome.FAILURE -> MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
        null -> MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        contentColor = fgColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (state.outcome) {
                    ResolveOutcome.SUCCESS -> {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = statusSuccessColor(), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    ResolveOutcome.FAILURE -> {
                        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    null -> Unit
                }
                Column(Modifier.weight(1f)) {
                    val heading = when (state.outcome) {
                        ResolveOutcome.SUCCESS -> "SUCCESS"
                        ResolveOutcome.FAILURE -> "FAILURE"
                        null -> "Checking ${state.companyName}…"
                    }
                    Text(heading, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold)
                    Text(state.statusText, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                }
            }
            if (state.isRunning) {
                LinearProgressIndicator(
                    progress = { state.progress.coerceIn(0.05f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
