package com.jobapplier.core.data

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.jobapplier.core.database.CareerSiteDao
import com.jobapplier.core.database.CareerSiteEntity
import com.jobapplier.core.database.CoverLetterDao
import com.jobapplier.core.database.CoverLetterEntity
import com.jobapplier.core.database.JobDao
import com.jobapplier.core.database.JobEntity
import com.jobapplier.core.model.AppSettings
import com.jobapplier.core.model.CareerSite
import com.jobapplier.core.model.CareerSiteCandidate
import com.jobapplier.core.model.CoverLetterRecord
import com.jobapplier.core.model.JobFormatters
import com.jobapplier.core.model.JobRecord
import com.jobapplier.core.model.JobStatus
import com.jobapplier.core.model.MatchDetails
import com.jobapplier.core.model.SyncSummary
import com.jobapplier.core.network.CareerBoardsClient
import com.jobapplier.core.network.GeminiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.Duration
import java.util.Locale

class JobRepository(
    private val jobDao: JobDao,
    private val careerSiteDao: CareerSiteDao,
    private val coverLetterDao: CoverLetterDao,
    private val careerBoardsClient: CareerBoardsClient,
    private val geminiClient: GeminiClient,
    private val matcher: JobMatcher
) {
    private val gson = Gson()

    val jobs: Flow<List<JobRecord>> = jobDao.observeAllJobs().map { list -> list.map { it.toModel() } }
    val coverLetters: Flow<List<CoverLetterRecord>> = coverLetterDao.observeAll().map { list ->
        list.map { it.toModel() }
    }
    val careerSites: Flow<List<CareerSite>> = careerSiteDao.observeAllSites().map { list ->
        list.map {
            CareerSite(
                id = it.id,
                company = it.company,
                ats = it.ats,
                slug = it.slug,
                category = it.category,
                careerUrl = it.careerUrl,
                slot = it.slot,
                enabled = it.enabled
            )
        }
    }

    suspend fun seedDefaultCareerSitesIfEmpty(rawJson: String) = withContext(Dispatchers.IO) {
        if (careerSiteDao.count() > 0) return@withContext
        importCareerSitesJson(rawJson, replaceExisting = false)
    }

    suspend fun importCareerSitesJson(rawJson: String, replaceExisting: Boolean): Int = withContext(Dispatchers.IO) {
        val arr = JsonParser.parseString(rawJson).takeIf { it.isJsonArray }?.asJsonArray ?: return@withContext 0
        val entities = arr.mapIndexedNotNull { idx, el ->
            val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapIndexedNotNull null
            val company = o.get("company")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            val ats = o.get("ats")?.takeIf { !it.isJsonNull }?.asString?.trim()?.lowercase(Locale.US).orEmpty()
            val slug = o.get("slug")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            if (company.isEmpty() || ats.isEmpty() || slug.isEmpty()) return@mapIndexedNotNull null
            val category = o.get("category")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty().ifBlank { "product" }
            val careerUrl = o.get("career_url")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            val slot = o.get("slot")?.takeIf { !it.isJsonNull }?.runCatching { asInt }?.getOrNull()
                ?.coerceIn(1, 4) ?: ((idx % 4) + 1)
            CareerSiteEntity(
                company = company,
                ats = ats,
                slug = slug,
                category = category,
                careerUrl = careerUrl,
                slot = slot,
                enabled = true
            )
        }
        if (replaceExisting) careerSiteDao.deleteAll()
        careerSiteDao.insertAll(entities)
        entities.size
    }

    suspend fun pruneExpiredJobs(maxAgeDays: Int) = withContext(Dispatchers.IO) {
        val cutoff = System.currentTimeMillis() - Duration.ofDays(maxAgeDays.coerceIn(1, 60).toLong()).toMillis()
        jobDao.pruneOldNonSubmitted(cutoff)
    }

    suspend fun syncCareerBoards(
        settings: AppSettings,
        geminiApiKey: String,
        slot: Int? = null,
        limit: Int = 15,
        onProgress: ((done: Int, total: Int, label: String) -> Unit)? = null
    ): SyncSummary = withContext(Dispatchers.IO) {
        pruneExpiredJobs(settings.preferences.maxJobAgeDays)
        val sites = careerSiteDao.getEnabledSites().map {
            CareerSite(it.id, it.company, it.ats, it.slug, it.category, it.careerUrl, it.slot, it.enabled)
        }
        val existingUrls = jobDao.observeAllJobs().first().map { it.url }.toSet()
        val batch = careerBoardsClient.discover(
            sites = sites,
            preferences = settings.preferences,
            existingUrls = existingUrls,
            slot = slot,
            limit = limit,
            onProgress = { done, total, company -> onProgress?.invoke(done, total, "Scanning $company…") }
        )

        var ready = 0
        var skipped = 0
        var scored = 0
        val warnings = batch.warnings.toMutableList()
        val now = System.currentTimeMillis()

        batch.listings.forEachIndexed { idx, listing ->
            onProgress?.invoke(idx + 1, batch.listings.size, "Scoring ${listing.company} — ${listing.title}")
            val match = runCatching {
                matcher.evaluateJob(
                    company = listing.company,
                    title = listing.title,
                    location = listing.location,
                    jdText = listing.jdText,
                    settings = settings,
                    geminiApiKey = geminiApiKey
                )
            }.getOrElse { ex ->
                warnings.add("Score failed (${listing.company}): ${ex.message ?: "error"}")
                return@forEachIndexed
            }
            scored++
            when (match.status) {
                JobStatus.READY_FOR_REVIEW -> ready++
                JobStatus.SKIPPED -> skipped++
                else -> Unit
            }
            jobDao.upsertJob(
                JobEntity(
                    url = listing.url,
                    platform = listing.platform,
                    company = listing.company,
                    title = listing.title,
                    location = listing.location,
                    matchScore = match.matchScore.takeIf { match.status != JobStatus.DISCOVERED },
                    matchReasoning = match.reasoning,
                    status = match.status.name,
                    notes = "",
                    jdText = listing.jdText,
                    matchDetailsJson = gson.toJson(match.details),
                    postedAt = listing.postedAt,
                    postedTimestamp = listing.postedTimestamp,
                    applyType = listing.applyType,
                    salary = match.salary.ifBlank { listing.salary },
                    discoveredAtMs = now,
                    updatedAtMs = now
                )
            )
        }
        SyncSummary(batch.listings.size, scored, ready, skipped, warnings)
    }

    suspend fun analyzeManualOrCapturedJob(
        url: String,
        title: String,
        company: String,
        location: String,
        jdText: String,
        settings: AppSettings,
        geminiApiKey: String
    ): JobRecord = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim().ifBlank { "manual://job-${System.currentTimeMillis()}" }
        var resolvedTitle = title.trim()
        var resolvedJd = jdText.trim()
        if (resolvedJd.isBlank() && JobFormatters.isSafeWebUrl(cleanUrl)) {
            val (fetchedTitle, fetchedBody) = careerBoardsClient.fetchPageTextForUrl(cleanUrl)
            if (resolvedTitle.isBlank()) resolvedTitle = fetchedTitle
            resolvedJd = fetchedBody
        }
        val finalTitle = resolvedTitle.ifBlank { "Job Listing" }
        val finalCompany = company.trim().ifBlank {
            CareerBoardsClient.hostLabel(cleanUrl).substringBefore(".").replaceFirstChar { it.titlecase(Locale.US) }
                .ifBlank { "Unknown" }
        }
        val match = matcher.evaluateJob(
            company = finalCompany,
            title = finalTitle,
            location = location.trim().ifBlank { "India / Remote" },
            jdText = resolvedJd.ifBlank { "$finalTitle at $finalCompany" },
            settings = settings,
            geminiApiKey = geminiApiKey
        )
        val existing = jobDao.getByUrl(cleanUrl)
        val now = System.currentTimeMillis()
        val entity = JobEntity(
            id = existing?.id ?: 0,
            url = cleanUrl,
            platform = JobFormatters.detectPlatformFromUrl(cleanUrl),
            company = finalCompany,
            title = finalTitle,
            location = location.trim().ifBlank { existing?.location ?: "India / Remote" },
            matchScore = match.matchScore.takeIf { match.status != JobStatus.DISCOVERED },
            matchReasoning = match.reasoning,
            status = match.status.name,
            notes = existing?.notes.orEmpty(),
            jdText = resolvedJd.ifBlank { existing?.jdText.orEmpty() },
            matchDetailsJson = gson.toJson(match.details),
            postedAt = existing?.postedAt?.ifBlank { "Just now" } ?: "Just now",
            postedTimestamp = existing?.postedTimestamp?.ifBlank { java.time.Instant.ofEpochMilli(now).toString() }
                ?: java.time.Instant.ofEpochMilli(now).toString(),
            applyType = existing?.applyType?.ifBlank { "manual" } ?: "manual",
            salary = match.salary.ifBlank { JobFormatters.extractSalaryText(resolvedJd) },
            discoveredAtMs = existing?.discoveredAtMs ?: now,
            updatedAtMs = now
        )
        val rowId = jobDao.upsertJob(entity)
        val saved = if (existing != null) entity else entity.copy(id = rowId)
        saved.toModel()
    }

    suspend fun updateJobStatus(id: Long, status: JobStatus, notes: String = "") = withContext(Dispatchers.IO) {
        jobDao.updateStatus(id, status.name, notes, System.currentTimeMillis())
    }

    suspend fun deleteJob(id: Long) = withContext(Dispatchers.IO) {
        jobDao.deleteById(id)
    }

    suspend fun insertCoverLetter(record: CoverLetterRecord): Long = withContext(Dispatchers.IO) {
        coverLetterDao.insert(
            CoverLetterEntity(
                companyName = record.companyName,
                position = record.position,
                hiringManager = record.hiringManager,
                companyAddress = record.companyAddress,
                fileName = record.fileName,
                displayPath = record.displayPath,
                contentUri = record.contentUri,
                generatedDate = record.generatedDate,
                createdAtMs = record.createdAtMs
            )
        )
    }

    suspend fun deleteCoverLetter(id: Long) = withContext(Dispatchers.IO) {
        coverLetterDao.deleteById(id)
    }

    suspend fun setCareerSiteEnabled(id: Long, enabled: Boolean) = withContext(Dispatchers.IO) {
        careerSiteDao.setEnabled(id, enabled)
    }

    suspend fun deleteCareerSite(id: Long) = withContext(Dispatchers.IO) {
        careerSiteDao.deleteById(id)
    }

    suspend fun resolveAndAddCompany(
        companyName: String,
        settings: AppSettings,
        geminiApiKey: String,
        onProgress: (progress: Float, statusText: String) -> Unit
    ): Result<CareerSite> = withContext(Dispatchers.IO) {
        val cleanName = companyName.trim()
        if (cleanName.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter a company name first."))
        }

        val existing = careerSiteDao.observeAllSites().first().map {
            CareerSite(it.id, it.company, it.ats, it.slug, it.category, it.careerUrl, it.slot, it.enabled)
        }
        val normTarget = cleanName.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")
        val alreadyByName = existing.firstOrNull {
            it.company.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "") == normTarget
        }
        if (alreadyByName != null) {
            return@withContext Result.failure(
                IllegalStateException("${alreadyByName.company} is already in Slot ${alreadyByName.slot} (${alreadyByName.ats.uppercase(Locale.US)}).")
            )
        }

        onProgress(0.15f, "Asking AI for $cleanName's career board…")
        var aiNote = ""
        val aiCandidates: List<CareerSiteCandidate> = if (geminiApiKey.isNotBlank()) {
            runCatching {
                geminiClient.suggestCareerBoardCandidates(
                    apiKey = geminiApiKey,
                    models = settings.modelList(),
                    companyName = cleanName
                )
            }.getOrElse { ex ->
                aiNote = " (AI hint failed: ${ex.message ?: "unavailable"})"
                emptyList()
            }
        } else {
            aiNote = " (Add a Gemini API key in Settings for smarter AI lookup.)"
            emptyList()
        }

        val fallbackCandidates = careerBoardsClient.buildDefaultCandidates(cleanName)
        val candidates = (aiCandidates + fallbackCandidates)
            .distinctBy { "${it.ats.lowercase(Locale.US)}|${it.slug.lowercase(Locale.US)}" }

        var verified: CareerSiteCandidate? = null
        for ((idx, candidate) in candidates.withIndex()) {
            val pct = 0.25f + (0.65f * (idx + 1).toFloat() / candidates.size.coerceAtLeast(1))
            val label = candidate.ats.replaceFirstChar { it.titlecase(Locale.US) }
            onProgress(pct.coerceIn(0.25f, 0.90f), "Verifying $label board (${idx + 1}/${candidates.size})…")
            val match = careerBoardsClient.verifyCandidate(candidate)
            if (match != null) {
                verified = match
                break
            }
        }

        if (verified == null) {
            return@withContext Result.failure(
                IllegalStateException(
                    "Could not verify a public Greenhouse, Lever, Ashby, SmartRecruiters, or Workday board for \"$cleanName\".$aiNote"
                )
            )
        }

        val dupBoard = existing.firstOrNull {
            it.ats.equals(verified.ats, ignoreCase = true) && it.slug.equals(verified.slug, ignoreCase = true)
        }
        if (dupBoard != null) {
            return@withContext Result.failure(
                IllegalStateException("This career board is already added as ${dupBoard.company} in Slot ${dupBoard.slot}.")
            )
        }

        val balancedSlot = JobFormatters.chooseBalancedSlot(existing, slotCount = 4)
        onProgress(0.96f, "Adding $cleanName to Slot $balancedSlot…")
        val entity = CareerSiteEntity(
            company = cleanName,
            ats = verified.ats,
            slug = verified.slug,
            category = "custom",
            careerUrl = verified.careerUrl,
            slot = balancedSlot,
            enabled = true
        )
        val rowId = careerSiteDao.insertSite(entity)
        if (rowId == -1L) {
            return@withContext Result.failure(
                IllegalStateException("Career board already exists in your list.")
            )
        }
        Result.success(
            CareerSite(
                id = rowId,
                company = entity.company,
                ats = entity.ats,
                slug = entity.slug,
                category = entity.category,
                careerUrl = entity.careerUrl,
                slot = entity.slot,
                enabled = entity.enabled
            )
        )
    }

    private fun CoverLetterEntity.toModel(): CoverLetterRecord =
        CoverLetterRecord(
            id = id,
            companyName = companyName,
            position = position,
            hiringManager = hiringManager,
            companyAddress = companyAddress,
            fileName = fileName,
            displayPath = displayPath,
            contentUri = contentUri,
            generatedDate = generatedDate,
            createdAtMs = createdAtMs
        )

    private fun JobEntity.toModel(): JobRecord {
        val parsedStatus = runCatching { JobStatus.valueOf(status) }.getOrDefault(JobStatus.DISCOVERED)
        val details = runCatching {
            gson.fromJson(matchDetailsJson, MatchDetails::class.java)
        }.getOrNull() ?: MatchDetails()
        return JobRecord(
            id = id,
            url = url,
            platform = platform,
            company = company,
            title = title,
            location = location,
            matchScore = matchScore,
            matchReasoning = matchReasoning,
            status = parsedStatus,
            notes = notes,
            jdText = jdText,
            matchDetails = details,
            postedAt = postedAt,
            postedTimestamp = postedTimestamp,
            applyType = applyType,
            salary = salary,
            discoveredAtMs = discoveredAtMs,
            updatedAtMs = updatedAtMs
        )
    }
}
