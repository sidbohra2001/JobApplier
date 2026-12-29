package com.jobapplier

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonParser
import com.jobapplier.core.data.CoverLetterGenerator
import com.jobapplier.core.data.ResumeParser
import com.jobapplier.core.model.AppSettings
import com.jobapplier.core.model.CompanyResolveState
import com.jobapplier.core.model.CoverLetterRecord
import com.jobapplier.core.model.CoverLetterTemplate
import com.jobapplier.core.model.CoverLetterValues
import com.jobapplier.core.model.JobFormatters
import com.jobapplier.core.model.JobPreferences
import com.jobapplier.core.model.JobRecord
import com.jobapplier.core.model.JobStatus
import com.jobapplier.core.model.ResolveOutcome
import com.jobapplier.core.model.SyncMode
import com.jobapplier.core.model.ThemeMode
import com.jobapplier.feature.docs.CoverLetterPrefill
import com.jobapplier.feature.feed.FeedUiState
import com.jobapplier.widget.WidgetUpdater
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class MainViewModel(private val container: AppContainer) : ViewModel() {

    val settings: StateFlow<AppSettings> = container.settingsStore.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val _feedState = MutableStateFlow(
        FeedUiState(hasGeminiKey = container.keyStore.hasGeminiApiKey())
    )
    val feedState: StateFlow<FeedUiState> = _feedState.asStateFlow()

    private val _pendingBrowserUrl = MutableStateFlow<String?>(null)
    val pendingBrowserUrl: StateFlow<String?> = _pendingBrowserUrl.asStateFlow()

    val coverLetters: StateFlow<List<CoverLetterRecord>> = container.jobRepository.coverLetters
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _isGeneratingCoverLetter = MutableStateFlow(false)
    val isGeneratingCoverLetter: StateFlow<Boolean> = _isGeneratingCoverLetter.asStateFlow()

    private val _lastGeneratedCoverLetter = MutableStateFlow<CoverLetterRecord?>(null)
    val lastGeneratedCoverLetter: StateFlow<CoverLetterRecord?> = _lastGeneratedCoverLetter.asStateFlow()

    private val _pendingCoverLetterPrefill = MutableStateFlow<CoverLetterPrefill?>(null)
    val pendingCoverLetterPrefill: StateFlow<CoverLetterPrefill?> = _pendingCoverLetterPrefill.asStateFlow()

    private val _companyResolveState = MutableStateFlow<CompanyResolveState?>(null)
    val companyResolveState: StateFlow<CompanyResolveState?> = _companyResolveState.asStateFlow()

    init {
        viewModelScope.launch {
            container.jobRepository.seedDefaultCareerSitesIfEmpty(container.readBundledCareerSitesJson())
        }
        viewModelScope.launch {
            container.jobRepository.jobs.collect { list ->
                _feedState.update { it.copy(jobs = list) }
                WidgetUpdater.requestUpdate(container.application)
            }
        }
        viewModelScope.launch {
            container.jobRepository.careerSites.collect { sites ->
                _feedState.update { it.copy(careerSiteCount = sites.size, careerSites = sites) }
            }
        }
        viewModelScope.launch {
            settings.collect { s ->
                _feedState.update {
                    it.copy(
                        syncMode = s.syncMode,
                        lastSyncTimeMs = s.lastSyncTimeMs,
                        lastSyncSlot = s.lastSyncSlot,
                        nextAutoSyncTimeMs = s.nextAutoSyncTimeMs,
                        nextAutoSyncSlot = s.nextAutoSyncSlot
                    )
                }
                AutoSyncScheduler.syncSchedule(container.application, s.syncMode, s.syncIntervalHours)
                if (s.syncMode == SyncMode.AUTO && s.nextAutoSyncTimeMs <= 0L) {
                    container.settingsStore.setNextAutoSyncTimeMs(
                        System.currentTimeMillis() + s.syncIntervalHours.coerceIn(1, 48) * 3_600_000L
                    )
                }
                WidgetUpdater.requestUpdate(container.application)
            }
        }
    }

    fun syncCareerBoards(slot: Int? = null) {
        if (_feedState.value.isSyncing) return
        viewModelScope.launch {
            _feedState.update {
                it.copy(
                    isSyncing = true,
                    syncDone = 0,
                    syncTotal = 0,
                    syncLabel = "Starting sync…",
                    lastMessage = null
                )
            }
            val apiKey = container.keyStore.loadGeminiApiKey()
            runCatching {
                container.jobRepository.syncCareerBoards(
                    settings = settings.value,
                    geminiApiKey = apiKey,
                    slot = slot,
                    limit = 15,
                    onProgress = { done, total, label ->
                        _feedState.update { it.copy(syncDone = done, syncTotal = total, syncLabel = label) }
                    }
                )
            }.onSuccess { summary ->
                container.settingsStore.recordSyncCompleted(slot = slot)
                val warnNote = if (summary.warnings.isNotEmpty()) " (${summary.warnings.size} warnings)" else ""
                _feedState.update {
                    it.copy(
                        isSyncing = false,
                        lastMessage = "Synced ${summary.fetched} fresh jobs • ${summary.readyForReview} ready, ${summary.skipped} skipped$warnNote"
                    )
                }
            }.onFailure { ex ->
                _feedState.update {
                    it.copy(isSyncing = false, lastMessage = "Sync failed: ${ex.message ?: "Network error"}")
                }
            }
        }
    }

    fun analyzeJob(url: String, title: String, company: String, jdText: String) {
        viewModelScope.launch {
            _feedState.update { it.copy(isAnalyzingManual = true, lastMessage = null) }
            val apiKey = container.keyStore.loadGeminiApiKey()
            runCatching {
                container.jobRepository.analyzeManualOrCapturedJob(
                    url = url,
                    title = title,
                    company = company,
                    location = "",
                    jdText = jdText,
                    settings = settings.value,
                    geminiApiKey = apiKey
                )
            }.onSuccess { saved ->
                val scoreLabel = saved.matchScore?.let { "$it%" } ?: "unscored"
                _feedState.update {
                    it.copy(
                        isAnalyzingManual = false,
                        lastMessage = "Saved \"${saved.title}\" (${saved.status.label}, $scoreLabel)"
                    )
                }
            }.onFailure { ex ->
                _feedState.update {
                    it.copy(
                        isAnalyzingManual = false,
                        lastMessage = "Analyze failed: ${ex.message ?: "Could not process job"}"
                    )
                }
            }
        }
    }

    fun handleSharedText(sharedText: String) {
        val url = JobFormatters.extractFirstUrl(sharedText).orEmpty()
        val jdText = if (url.isNotBlank() && sharedText.trim() == url) "" else sharedText
        analyzeJob(url = url, title = "", company = "", jdText = jdText)
    }

    fun updateJobStatus(id: Long, status: JobStatus) {
        viewModelScope.launch {
            container.jobRepository.updateJobStatus(id, status)
        }
    }

    fun deleteJob(id: Long) {
        viewModelScope.launch {
            container.jobRepository.deleteJob(id)
        }
    }

    fun draftScreeningAnswers(job: JobRecord, questions: List<String>) {
        viewModelScope.launch {
            _feedState.update { it.copy(isDraftingAnswers = true, draftedAnswers = emptyList()) }
            val apiKey = container.keyStore.loadGeminiApiKey()
            runCatching {
                container.matcher.draftScreeningAnswers(
                    questions = questions,
                    jobTitle = job.title,
                    company = job.company,
                    jdText = job.jdText,
                    settings = settings.value,
                    geminiApiKey = apiKey
                )
            }.onSuccess { answers ->
                _feedState.update { it.copy(isDraftingAnswers = false, draftedAnswers = answers) }
            }.onFailure { ex ->
                _feedState.update {
                    it.copy(
                        isDraftingAnswers = false,
                        lastMessage = "Could not draft answers: ${ex.message ?: "Check Gemini key"}"
                    )
                }
            }
        }
    }

    fun clearDraftedAnswers() {
        _feedState.update { it.copy(draftedAnswers = emptyList()) }
    }

    fun clearMessage() {
        _feedState.update { it.copy(lastMessage = null) }
    }

    fun openUrlInBrowser(url: String) {
        if (JobFormatters.isSafeWebUrl(url)) {
            _pendingBrowserUrl.value = url
        }
    }

    fun consumePendingBrowserUrl() {
        _pendingBrowserUrl.value = null
    }

    fun saveGeminiKey(key: String) {
        container.keyStore.saveGeminiApiKey(key)
        _feedState.update { it.copy(hasGeminiKey = true) }
    }

    fun clearGeminiKey() {
        container.keyStore.clearGeminiApiKey()
        _feedState.update { it.copy(hasGeminiKey = false) }
    }

    fun saveModels(primary: String, fallbacks: String) {
        viewModelScope.launch { container.settingsStore.saveGeminiModels(primary, fallbacks) }
    }

    fun listAvailableGeminiModels(onComplete: (Result<List<String>>) -> Unit) {
        viewModelScope.launch {
            val apiKey = container.keyStore.loadGeminiApiKey()
            val result = runCatching { container.geminiClient.listGenerateContentModels(apiKey) }
            onComplete(result)
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { container.settingsStore.setThemeMode(mode) }
    }

    fun setSyncMode(mode: SyncMode) {
        viewModelScope.launch {
            container.settingsStore.setSyncMode(mode)
            AutoSyncScheduler.syncSchedule(container.application, mode, settings.value.syncIntervalHours)
            val msg = if (mode == SyncMode.AUTO) {
                container.settingsStore.setNextAutoSyncTimeMs(
                    System.currentTimeMillis() + settings.value.syncIntervalHours.coerceIn(1, 48) * 3_600_000L
                )
                "Auto-sync enabled (every ${settings.value.syncIntervalHours}h, rotating slots)"
            } else {
                container.settingsStore.setNextAutoSyncTimeMs(0L)
                "Switched to Manual sync"
            }
            _feedState.update { it.copy(lastMessage = msg) }
        }
    }

    fun setSyncIntervalHours(hours: Int) {
        viewModelScope.launch {
            container.settingsStore.setSyncIntervalHours(hours)
            if (settings.value.syncMode == SyncMode.AUTO) {
                AutoSyncScheduler.syncSchedule(container.application, SyncMode.AUTO, hours)
                container.settingsStore.setNextAutoSyncTimeMs(
                    System.currentTimeMillis() + hours.coerceIn(1, 48) * 3_600_000L
                )
            }
        }
    }

    fun resolveAndAddCompany(companyName: String) {
        val clean = companyName.trim()
        if (clean.isBlank() || _companyResolveState.value?.isRunning == true) return
        viewModelScope.launch {
            _companyResolveState.value = CompanyResolveState(
                isRunning = true,
                companyName = clean,
                progress = 0.08f,
                statusText = "Checking $clean…",
                outcome = null
            )
            val apiKey = container.keyStore.loadGeminiApiKey()
            val result = container.jobRepository.resolveAndAddCompany(
                companyName = clean,
                settings = settings.value,
                geminiApiKey = apiKey,
                onProgress = { pct, label ->
                    _companyResolveState.value = CompanyResolveState(
                        isRunning = true,
                        companyName = clean,
                        progress = pct,
                        statusText = label,
                        outcome = null
                    )
                }
            )
            val finalState = result.fold(
                onSuccess = { added ->
                    CompanyResolveState(
                        isRunning = false,
                        companyName = added.company,
                        progress = 1f,
                        statusText = "Added ${added.company} to Slot ${added.slot} (${added.ats.uppercase()})",
                        outcome = ResolveOutcome.SUCCESS
                    )
                },
                onFailure = { ex ->
                    CompanyResolveState(
                        isRunning = false,
                        companyName = clean,
                        progress = 1f,
                        statusText = ex.message ?: "Could not resolve a supported career site.",
                        outcome = ResolveOutcome.FAILURE
                    )
                }
            )
            _companyResolveState.value = finalState
            val autoHideMs = if (finalState.outcome == ResolveOutcome.SUCCESS) 6500L else 9500L
            delay(autoHideMs)
            if (_companyResolveState.value == finalState) {
                _companyResolveState.value = null
            }
        }
    }

    fun dismissCompanyResolveToast() {
        _companyResolveState.value = null
    }

    fun toggleCareerSiteEnabled(id: Long, enabled: Boolean) {
        viewModelScope.launch { container.jobRepository.setCareerSiteEnabled(id, enabled) }
    }

    fun deleteCareerSite(id: Long) {
        viewModelScope.launch { container.jobRepository.deleteCareerSite(id) }
    }

    fun importResumeFromUri(uri: Uri, onComplete: (Result<String>) -> Unit) {
        viewModelScope.launch {
            val result = ResumeParser.importAndSaveResume(container.application, uri)
            result.onSuccess { saved ->
                container.settingsStore.saveResumeFile(
                    fileName = saved.fileName,
                    mimeType = saved.mimeType,
                    localPath = saved.localPath,
                    text = saved.extractedText
                )
                _feedState.update { it.copy(lastMessage = "Resume imported: ${saved.fileName} (${saved.extractedText.length} chars)") }
            }
            onComplete(result.map { it.extractedText })
        }
    }

    fun requestCoverLetterPrefill(companyName: String, position: String, address: String = "") {
        _pendingCoverLetterPrefill.value = CoverLetterPrefill(companyName, position, address)
    }

    fun consumeCoverLetterPrefill() {
        _pendingCoverLetterPrefill.value = null
    }

    fun clearLastGeneratedCoverLetter() {
        _lastGeneratedCoverLetter.value = null
    }

    fun saveCoverLetterTemplateJson(rawJson: String) {
        viewModelScope.launch { container.settingsStore.saveCoverLetterTemplateJson(rawJson) }
    }

    fun generateCoverLetter(values: CoverLetterValues, template: CoverLetterTemplate) {
        if (_isGeneratingCoverLetter.value) return
        viewModelScope.launch {
            _isGeneratingCoverLetter.value = true
            val result = CoverLetterGenerator.generateAndSave(container.application, template, values)
            result.onSuccess { saved ->
                val record = CoverLetterRecord(
                    companyName = values.companyName.trim(),
                    position = values.position.trim(),
                    hiringManager = values.hiringManager.trim().ifBlank { "Hiring Manager" },
                    companyAddress = values.companyAddress.trim(),
                    fileName = saved.fileName,
                    displayPath = saved.displayPath,
                    contentUri = saved.contentUri,
                    generatedDate = saved.generatedDate,
                    createdAtMs = System.currentTimeMillis()
                )
                val id = container.jobRepository.insertCoverLetter(record)
                _lastGeneratedCoverLetter.value = record.copy(id = id)
                _feedState.update { it.copy(lastMessage = "Cover letter saved to ${saved.displayPath}") }
            }.onFailure { ex ->
                _feedState.update { it.copy(lastMessage = "Cover letter failed: ${ex.message ?: "Could not create PDF"}") }
            }
            _isGeneratingCoverLetter.value = false
        }
    }

    fun deleteCoverLetter(record: CoverLetterRecord) {
        viewModelScope.launch {
            CoverLetterGenerator.deleteSavedFile(container.application, record.contentUri)
            container.jobRepository.deleteCoverLetter(record.id)
            if (_lastGeneratedCoverLetter.value?.id == record.id) {
                _lastGeneratedCoverLetter.value = null
            }
        }
    }

    fun saveProfileJson(json: String) {
        viewModelScope.launch { container.settingsStore.saveProfileJson(json) }
    }

    fun saveResumeText(text: String) {
        viewModelScope.launch { container.settingsStore.saveResumeText(text) }
    }

    fun savePreferences(prefs: JobPreferences) {
        viewModelScope.launch { container.settingsStore.savePreferences(prefs) }
    }

    fun importCareerSitesJson(rawJson: String) {
        viewModelScope.launch {
            val count = runCatching {
                container.jobRepository.importCareerSitesJson(rawJson, replaceExisting = true)
            }.getOrDefault(0)
            _feedState.update { it.copy(lastMessage = "Imported $count career board feeds") }
        }
    }

    fun importPreferencesJson(rawJson: String) {
        viewModelScope.launch {
            runCatching {
                val o = JsonParser.parseString(rawJson).asJsonObject
                fun strList(key: String, fallback: List<String>): List<String> {
                    val arr = o.get(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: return fallback
                    return arr.mapNotNull { it.takeIf { el -> el.isJsonPrimitive }?.asString?.trim() }
                        .filter { it.isNotEmpty() }
                }
                val current = settings.value.preferences
                JobPreferences(
                    targetJobTitles = strList("target_job_titles", current.targetJobTitles),
                    preferredLocations = strList("preferred_locations", current.preferredLocations),
                    blacklistedCompanies = strList("blacklisted_companies", current.blacklistedCompanies),
                    excludedSkills = strList("excluded_skills", current.excludedSkills),
                    excludedTitleKeywords = strList("excluded_title_keywords", current.excludedTitleKeywords),
                    minGeminiMatchScore = o.get("min_gemini_match_score")?.runCatching { asInt }?.getOrNull()
                        ?: current.minGeminiMatchScore,
                    maxJobAgeDays = o.get("max_job_age_days")?.runCatching { asInt }?.getOrNull()
                        ?: current.maxJobAgeDays
                )
            }.onSuccess { parsed ->
                container.settingsStore.savePreferences(parsed)
                _feedState.update { it.copy(lastMessage = "Imported preferences & exclusion rules") }
            }.onFailure {
                _feedState.update { it.copy(lastMessage = "Invalid preferences.json file") }
            }
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = MainViewModel(container) as T
    }
}
