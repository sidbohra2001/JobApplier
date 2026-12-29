package com.jobapplier.core.data

import com.jobapplier.core.model.AppSettings
import com.jobapplier.core.model.JobPreferences
import com.jobapplier.core.model.JobStatus
import com.jobapplier.core.model.MatchDetails
import com.jobapplier.core.model.MatchResult
import com.jobapplier.core.model.ScreeningAnswer
import com.jobapplier.core.network.CareerBoardsClient
import com.jobapplier.core.network.GeminiClient

/**
 * Direct Kotlin port of Python `app/matcher.py`:
 * fast boundary-safe deterministic pre-filter + Gemini structured fit scorer.
 */
class JobMatcher(
    private val geminiClient: GeminiClient = GeminiClient()
) {
    private val backendJavaPattern = Regex(
        "(?<![a-z0-9])(java|spring\\s*boot|spring|microservices)(?![a-z0-9])",
        RegexOption.IGNORE_CASE
    )
    private val frontendRolePattern = Regex(
        "(frontend\\s+(developer|engineer|development|skills|experience|stack)|ui\\s+developer)",
        RegexOption.IGNORE_CASE
    )
    private val strictJsFrontendKeywords = listOf(
        "node.js", "nodejs", "javascript", "typescript",
        "react", "angular", "vue", "next.js", "mern", "mean",
        "express.js", "nestjs", "html/css"
    )

    data class PrefilterDecision(
        val shouldSkip: Boolean,
        val reason: String = "",
        val jdExcludedHits: List<String> = emptyList()
    )

    fun findKeywordMatches(text: String, keywords: List<String>): List<String> {
        if (text.isBlank() || keywords.isEmpty()) return emptyList()
        return keywords.filter { kw ->
            kw.isNotBlank() && CareerBoardsClient.boundaryRegex(kw).containsMatchIn(text)
        }
    }

    fun runPrefilter(
        company: String,
        title: String,
        jdText: String,
        preferences: JobPreferences
    ): PrefilterDecision {
        val companyHits = findKeywordMatches(company, preferences.blacklistedCompanies)
        if (companyHits.isNotEmpty()) {
            return PrefilterDecision(true, "Blacklisted company matched: ${companyHits.joinToString()}")
        }
        val titleExcluded = (preferences.excludedTitleKeywords + preferences.excludedSkills).distinct()
        val titleHits = findKeywordMatches(title, titleExcluded)
        if (titleHits.isNotEmpty()) {
            return PrefilterDecision(true, "Excluded role/stack keyword in title: ${titleHits.joinToString()}", titleHits)
        }
        val jdHits = findKeywordMatches(jdText, preferences.excludedSkills)
        val strictHits = findKeywordMatches(jdText, strictJsFrontendKeywords)
        if (strictHits.isNotEmpty() && !backendJavaPattern.containsMatchIn(jdText)) {
            return PrefilterDecision(
                shouldSkip = true,
                reason = "Excluded JS/Node/Frontend tech stack required without Java backend core: ${strictHits.joinToString()}",
                jdExcludedHits = strictHits
            )
        }
        if (frontendRolePattern.containsMatchIn(jdText)) {
            return PrefilterDecision(
                shouldSkip = true,
                reason = "Job description explicitly requires frontend/UI development.",
                jdExcludedHits = jdHits.ifEmpty { listOf("Frontend") }
            )
        }
        return PrefilterDecision(false, jdExcludedHits = jdHits)
    }

    suspend fun evaluateJob(
        company: String,
        title: String,
        location: String,
        jdText: String,
        settings: AppSettings,
        geminiApiKey: String
    ): MatchResult {
        val prefs = settings.preferences
        val pre = runPrefilter(company, title, jdText, prefs)
        if (pre.shouldSkip) {
            return MatchResult(
                status = JobStatus.SKIPPED,
                matchScore = 0,
                reasoning = pre.reason,
                details = MatchDetails(
                    prefilterRejected = true,
                    excludedStackFound = pre.jdExcludedHits
                )
            )
        }
        if (geminiApiKey.isBlank()) {
            return MatchResult(
                status = JobStatus.DISCOVERED,
                matchScore = 0,
                reasoning = "Add your Gemini API Key in Settings to score this job automatically.",
                details = MatchDetails(excludedStackFound = pre.jdExcludedHits)
            )
        }

        val systemPrompt =
            "You are an expert technical recruiter evaluating job descriptions for a Backend Software Engineer. " +
                "Score honestly from 0 to 100.\n" +
                "CRITICAL EXCLUSION RULE: The candidate does NOT want roles requiring: " +
                prefs.excludedSkills.joinToString(", ") + ". " +
                "If required (even alongside Java/backend), set requires_excluded_stack=true, list them in " +
                "excluded_stack_found, and set match_score <= 25.\n" +
                "Merely mentioning 'collaborate with frontend teams' does NOT count as requiring frontend stack."

        val userPrompt = buildString {
            appendLine("## Candidate Profile (JSON)")
            appendLine(settings.profileJson.take(3000))
            appendLine()
            appendLine("## Candidate Preferences")
            appendLine("Preferred locations: ${prefs.preferredLocations.joinToString()}")
            appendLine("Min match score: ${prefs.minGeminiMatchScore}")
            appendLine("Excluded skills: ${prefs.excludedSkills.joinToString()}")
            if (settings.resumeText.isNotBlank()) {
                appendLine()
                appendLine("## Candidate Resume Text")
                appendLine(settings.resumeText.take(6000))
            }
            appendLine()
            appendLine("## Job Listing")
            appendLine("- Company: $company")
            appendLine("- Title: $title")
            appendLine("- Location: $location")
            appendLine("- Pre-detected excluded keyword mentions (verify if required): ${pre.jdExcludedHits}")
            appendLine()
            appendLine("## Job Description")
            appendLine(jdText.take(10000))
        }

        val parsed = geminiClient.evaluateJobJson(
            apiKey = geminiApiKey,
            models = settings.modelList(),
            systemPrompt = systemPrompt,
            userPrompt = userPrompt
        )

        val (status, score, reasoning) = when {
            parsed.requires_excluded_stack -> {
                val capped = parsed.match_score.coerceAtMost(25)
                val found = parsed.excluded_stack_found.joinToString().ifBlank { "excluded stack" }
                Triple(JobStatus.SKIPPED, capped, "Excluded stack required ($found). ${parsed.reasoning}")
            }
            parsed.match_score < prefs.minGeminiMatchScore ->
                Triple(JobStatus.SKIPPED, parsed.match_score, "Score ${parsed.match_score} < threshold ${prefs.minGeminiMatchScore}. ${parsed.reasoning}")
            else ->
                Triple(JobStatus.READY_FOR_REVIEW, parsed.match_score, parsed.reasoning)
        }

        return MatchResult(
            status = status,
            matchScore = score,
            reasoning = reasoning,
            details = MatchDetails(
                prefilterRejected = false,
                requiresExcludedStack = parsed.requires_excluded_stack,
                excludedStackFound = parsed.excluded_stack_found,
                matchingSkills = parsed.matching_skills,
                missingSkills = parsed.missing_skills,
                suggestedPitch = parsed.suggested_pitch,
                model = parsed.usedModel
            ),
            salary = parsed.salary_extracted.trim()
        )
    }

    suspend fun draftScreeningAnswers(
        questions: List<String>,
        jobTitle: String,
        company: String,
        jdText: String,
        settings: AppSettings,
        geminiApiKey: String
    ): List<ScreeningAnswer> {
        val cleanQuestions = questions.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanQuestions.isEmpty() || geminiApiKey.isBlank()) return emptyList()
        val prompt = buildString {
            appendLine("Answer each job application screening question concisely and truthfully using ONLY the candidate facts below. Never invent numbers, notice period, or CTC.")
            appendLine()
            appendLine("Candidate Profile:")
            appendLine(settings.profileJson.take(3000))
            if (settings.resumeText.isNotBlank()) {
                appendLine()
                appendLine("Resume excerpt:")
                appendLine(settings.resumeText.take(2500))
            }
            appendLine()
            appendLine("Target Role: $jobTitle at $company")
            appendLine("JD excerpt:")
            appendLine(jdText.take(2500))
            appendLine()
            appendLine("Questions:")
            cleanQuestions.forEach { appendLine("- $it") }
        }
        return geminiClient.draftScreeningAnswers(geminiApiKey, settings.modelList(), prompt)
    }
}
