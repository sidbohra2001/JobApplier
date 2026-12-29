package com.jobapplier.core.model

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class JobStatus(val label: String) {
    READY_FOR_REVIEW("Ready"),
    DISCOVERED("Discovered"),
    SUBMITTED("Submitted"),
    SKIPPED("Skipped")
}

enum class SyncMode(val label: String) {
    MANUAL("Manual"),
    AUTO("Auto")
}

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark")
}

enum class AtsType(val key: String, val label: String) {
    GREENHOUSE("greenhouse", "Greenhouse"),
    LEVER("lever", "Lever"),
    ASHBY("ashby", "Ashby"),
    SMARTRECRUITERS("smartrecruiters", "SmartRecruiters"),
    WORKDAY("workday", "Workday");

    companion object {
        fun fromKey(raw: String): AtsType? =
            entries.firstOrNull { it.key.equals(raw.trim(), ignoreCase = true) }
    }
}

data class CareerSite(
    val id: Long = 0,
    val company: String,
    val ats: String,
    val slug: String,
    val category: String = "product",
    val careerUrl: String = "",
    val slot: Int = 1,
    val enabled: Boolean = true
) {
    fun resolvedCareerUrl(): String {
        if (careerUrl.isNotBlank()) return careerUrl
        return when (ats.lowercase(Locale.US)) {
            "greenhouse" -> "https://boards.greenhouse.io/$slug"
            "lever" -> "https://jobs.lever.co/$slug"
            "ashby" -> "https://jobs.ashbyhq.com/$slug"
            "smartrecruiters" -> "https://careers.smartrecruiters.com/$slug"
            "workday" -> {
                val parts = slug.split("|", limit = 3)
                if (parts.size == 3) "${parts[0].trimEnd('/')}/${parts[2]}" else ""
            }
            else -> if (slug.startsWith("http://") || slug.startsWith("https://")) slug else ""
        }
    }
}

data class CareerListing(
    val url: String,
    val platform: String,
    val company: String,
    val title: String,
    val location: String,
    val jdText: String,
    val postedAt: String,
    val postedTimestamp: String,
    val applyType: String = "career_page",
    val salary: String = ""
)

data class MatchDetails(
    val prefilterRejected: Boolean = false,
    val requiresExcludedStack: Boolean = false,
    val excludedStackFound: List<String> = emptyList(),
    val matchingSkills: List<String> = emptyList(),
    val missingSkills: List<String> = emptyList(),
    val suggestedPitch: String = "",
    val model: String = ""
)

data class MatchResult(
    val status: JobStatus,
    val matchScore: Int,
    val reasoning: String,
    val details: MatchDetails,
    val salary: String = ""
)

data class JobRecord(
    val id: Long = 0,
    val url: String,
    val platform: String,
    val company: String,
    val title: String,
    val location: String,
    val matchScore: Int?,
    val matchReasoning: String,
    val status: JobStatus,
    val notes: String = "",
    val jdText: String = "",
    val matchDetails: MatchDetails = MatchDetails(),
    val postedAt: String = "",
    val postedTimestamp: String = "",
    val applyType: String = "",
    val salary: String = "",
    val discoveredAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun dynamicAgeLabel(now: Instant = Instant.now()): String {
        val posted = JobFormatters.parseIsoUtc(postedTimestamp)
            ?: JobFormatters.parseRelativePostedTime(postedAt, now)
            ?: return postedAt.ifBlank { "Recently" }
        return JobFormatters.formatDynamicAge(posted, now)
    }
}

data class JobPreferences(
    val targetJobTitles: List<String> = listOf(
        "Backend Software Engineer",
        "Senior Software Engineer",
        "Java Backend Developer",
        "Software Engineer - Java / Spring Boot",
        "Software Development Engineer II"
    ),
    val preferredLocations: List<String> = listOf(
        "Bangalore", "Bengaluru", "Gurugram", "Gurgaon", "Noida",
        "New Delhi", "Delhi NCR", "Hyderabad", "Pune", "Remote", "Hybrid"
    ),
    val blacklistedCompanies: List<String> = emptyList(),
    val excludedSkills: List<String> = listOf(
        "Node.js", "NodeJS", "JavaScript", "TypeScript",
        "React", "Angular", "Vue", "Next.js", "Frontend", "HTML/CSS"
    ),
    val excludedTitleKeywords: List<String> = listOf(
        "Frontend", "Front-End", "Front End", "UI",
        "React", "Angular", "Vue", "Node.js", "NodeJS", "JavaScript",
        "Full Stack (JS)", "MERN", "MEAN"
    ),
    val minGeminiMatchScore: Int = 75,
    val maxJobAgeDays: Int = 7
)

data class CandidateProfile(
    val fullName: String = "",
    val email: String = "",
    val phone: String = "",
    val location: String = "",
    val experienceYears: String = "",
    val currentCtc: String = "",
    val expectedCtc: String = "",
    val noticePeriod: String = "",
    val linkedinUrl: String = "",
    val githubUrl: String = "",
    val portfolioUrl: String = "",
    val primarySkills: List<String> = emptyList()
) {
    fun summaryLine(): String {
        val parts = listOfNotNull(
            fullName.takeIf { it.isNotBlank() },
            location.takeIf { it.isNotBlank() },
            if (primarySkills.isNotEmpty()) "${primarySkills.size} skills" else null
        )
        return parts.joinToString(" • ").ifBlank { "Not configured yet" }
    }

    fun toJsonString(): String {
        fun esc(s: String): String = s
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
        val skillsJson = primarySkills.joinToString(", ") { "\"${esc(it.trim())}\"" }
        return """{
  "full_name": "${esc(fullName.trim())}",
  "email": "${esc(email.trim())}",
  "phone": "${esc(phone.trim())}",
  "location": "${esc(location.trim())}",
  "experience_years": "${esc(experienceYears.trim())}",
  "current_ctc": "${esc(currentCtc.trim())}",
  "expected_ctc": "${esc(expectedCtc.trim())}",
  "notice_period": "${esc(noticePeriod.trim())}",
  "linkedin_url": "${esc(linkedinUrl.trim())}",
  "github_url": "${esc(githubUrl.trim())}",
  "portfolio_url": "${esc(portfolioUrl.trim())}",
  "primary_skills": [$skillsJson]
}"""
    }
}

data class CoverLetterValues(
    val companyName: String = "",
    val hiringManager: String = "Hiring Manager",
    val companyAddress: String = "",
    val position: String = ""
)

data class CoverLetterTemplate(
    val senderName: String = "",
    val senderLocation: String = "",
    val senderPhone: String = "",
    val senderEmail: String = "",
    val senderLinkedin: String = "",
    val senderGithub: String = "",
    val defaultCompanyName: String = "[Company Name]",
    val defaultHiringManager: String = "Hiring Manager",
    val defaultCompanyAddress: String = "[Company Address]",
    val defaultPosition: String = "[Position applied for]",
    val paragraphs: List<String> = DEFAULT_PARAGRAPHS,
    val signoff: String = "Sincerely,"
) {
    fun mergedWithProfile(profile: CandidateProfile): CoverLetterTemplate {
        val mergedName = senderName.ifBlank { profile.fullName }
        val mergedSignoff = when {
            signoff.isBlank() && mergedName.isNotBlank() -> "Sincerely,\n\n$mergedName"
            signoff.trim() == "Sincerely," && mergedName.isNotBlank() -> "Sincerely,\n\n$mergedName"
            else -> signoff
        }
        return copy(
            senderName = mergedName,
            senderLocation = senderLocation.ifBlank { profile.location },
            senderPhone = senderPhone.ifBlank { profile.phone },
            senderEmail = senderEmail.ifBlank { profile.email },
            senderLinkedin = senderLinkedin.ifBlank { profile.linkedinUrl },
            senderGithub = senderGithub.ifBlank { profile.githubUrl },
            signoff = mergedSignoff
        )
    }

    companion object {
        val DEFAULT_PARAGRAPHS = listOf(
            "I am writing to express my strong interest in joining {company_name} as a {position}. I would welcome the opportunity to contribute my backend engineering and problem-solving skills to your team.",
            "In my recent work, I have designed, built, and maintained reliable production services with a strong focus on performance, maintainability, and automated testing.",
            "I am excited about the chance to bring this foundation to {company_name}. Thank you for your time and consideration."
        )
    }
}

data class RenderedCoverLetter(
    val senderName: String,
    val senderContactLine: String,
    val senderLinksLine: String,
    val date: String,
    val hiringManager: String,
    val companyName: String,
    val companyAddress: String,
    val position: String,
    val paragraphs: List<String>,
    val signoff: String
)

data class CoverLetterRecord(
    val id: Long = 0,
    val companyName: String,
    val position: String,
    val hiringManager: String,
    val companyAddress: String,
    val fileName: String,
    val displayPath: String,
    val contentUri: String,
    val generatedDate: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class CareerSiteCandidate(
    val ats: String,
    val slug: String,
    val careerUrl: String = ""
)

enum class ResolveOutcome {
    SUCCESS,
    FAILURE
}

data class CompanyResolveState(
    val isRunning: Boolean = false,
    val companyName: String = "",
    val progress: Float = 0f,
    val statusText: String = "",
    val outcome: ResolveOutcome? = null
)

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val syncMode: SyncMode = SyncMode.MANUAL,
    val syncIntervalHours: Int = 6,
    val lastSyncTimeMs: Long = 0L,
    val lastSyncSlot: Int = 0,
    val nextAutoSyncTimeMs: Long = 0L,
    val nextAutoSyncSlot: Int = 1,
    val geminiModel: String = DEFAULT_GEMINI_MODEL,
    val geminiFallbackModels: String = DEFAULT_GEMINI_FALLBACK_MODELS,
    val profileJson: String = DEFAULT_PROFILE_JSON,
    val resumeText: String = "",
    val resumeFileName: String = "",
    val resumeFileMime: String = "",
    val resumeLocalPath: String = "",
    val coverLetterTemplateJson: String = "",
    val preferences: JobPreferences = JobPreferences()
) {
    fun modelList(): List<String> = buildList {
        if (geminiModel.isNotBlank()) add(geminiModel.trim())
        geminiFallbackModels.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() && it !in this }
            .forEach { add(it) }
    }

    companion object {
        const val DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite"
        const val DEFAULT_GEMINI_FALLBACK_MODELS = "gemini-3.8-flash,gemini-3-flash"
        const val DEFAULT_PROFILE_JSON = """{
  "full_name": "",
  "email": "",
  "phone": "",
  "location": "Bengaluru, India",
  "experience_years": "3.5",
  "current_ctc": "",
  "expected_ctc": "",
  "notice_period": "",
  "linkedin_url": "",
  "github_url": "",
  "portfolio_url": "",
  "primary_skills": ["Java", "Spring Boot", "Microservices", "SQL", "GCP"]
}"""
    }
}

data class SyncSummary(
    val fetched: Int = 0,
    val scored: Int = 0,
    val readyForReview: Int = 0,
    val skipped: Int = 0,
    val warnings: List<String> = emptyList()
)

data class ScreeningAnswer(
    val question: String,
    val answer: String
)

object JobFormatters {
    private val RELATIVE_REGEX = Regex("(\\d+)\\+?\\s*(minute|hour|day|week|month|year)s?\\s+ago", RegexOption.IGNORE_CASE)
    private val ISO_DATE_ONLY = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    private val SALARY_PATTERNS = listOf(
        Regex("(?:₹|INR|Rs\\.?)\\s*\\d+(?:\\.\\d+)?\\s*(?:LPA|L|Lakhs?|Cr|K)?(?:\\s*[-–to]+\\s*(?:₹|INR|Rs\\.?)?\\s*\\d+(?:\\.\\d+)?\\s*(?:LPA|L|Lakhs?|Cr|K)?)?", RegexOption.IGNORE_CASE),
        Regex("\\$\\s*\\d{2,3}(?:,\\d{3}|\\s*[kK])(?:\\s*[-–to]+\\s*\\$\\s*\\d{2,3}(?:,\\d{3}|\\s*[kK]))?(?:\\s*(?:/\\s*yr|per\\s+year|annually))?", RegexOption.IGNORE_CASE),
        Regex("\\b\\d+(?:\\.\\d+)?\\s*[-–to]+\\s*\\d+(?:\\.\\d+)?\\s*LPA\\b", RegexOption.IGNORE_CASE)
    )

    fun parseIsoUtc(raw: String?): Instant? {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return null
        return runCatching {
            when {
                ISO_DATE_ONLY.matches(clean) ->
                    LocalDate.parse(clean).atStartOfDay().toInstant(ZoneOffset.UTC)
                else -> OffsetDateTime.parse(clean.replace(" ", "T")).toInstant()
            }
        }.getOrElse {
            runCatching { Instant.parse(clean) }.getOrNull()
        }
    }

    fun parseRelativePostedTime(postedAt: String?, reference: Instant): Instant? {
        val low = postedAt?.trim()?.lowercase(Locale.US).orEmpty()
        if (low.isEmpty() || low == "unspecified" || low == "unknown") return null
        if ("just now" in low || "today" in low) return reference
        if ("yesterday" in low) return reference.minus(Duration.ofDays(1))
        val match = RELATIVE_REGEX.find(low) ?: return null
        val qty = match.groupValues[1].toLongOrNull() ?: return null
        return when (match.groupValues[2].lowercase(Locale.US)) {
            "minute" -> reference.minus(Duration.ofMinutes(qty))
            "hour" -> reference.minus(Duration.ofHours(qty))
            "day" -> reference.minus(Duration.ofDays(qty))
            "week" -> reference.minus(Duration.ofDays(qty * 7))
            "month" -> reference.minus(Duration.ofDays(qty * 30))
            "year" -> reference.minus(Duration.ofDays(qty * 365))
            else -> null
        }
    }

    fun formatDynamicAge(posted: Instant, now: Instant): String {
        val delta = Duration.between(posted, now).let { if (it.isNegative) Duration.ZERO else it }
        val hours = delta.toHours()
        return when {
            hours < 1 -> {
                val mins = delta.toMinutes().coerceAtLeast(1)
                "$mins minute${if (mins != 1L) "s" else ""} ago"
            }
            hours < 24 -> "$hours hour${if (hours != 1L) "s" else ""} ago"
            delta.toDays() < 7 -> {
                val days = delta.toDays()
                "$days day${if (days != 1L) "s" else ""} ago"
            }
            delta.toDays() < 35 -> {
                val weeks = (delta.toDays() / 7).coerceAtLeast(1)
                "$weeks week${if (weeks != 1L) "s" else ""} ago"
            }
            else -> DateTimeFormatter.ISO_LOCAL_DATE.withZone(ZoneOffset.UTC).format(posted)
        }
    }

    fun extractSalaryText(text: String): String {
        if (text.isBlank()) return ""
        for (pat in SALARY_PATTERNS) {
            val match = pat.find(text)?.value?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
            if (match.length >= 4) return match
        }
        return ""
    }

    fun extractFirstUrl(text: String): String? {
        val m = Regex("https?://[^\\s<>\"'()]+", RegexOption.IGNORE_CASE).find(text) ?: return null
        return m.value.trimEnd('.', ',', ';', ')', ']')
    }

    fun detectPlatformFromUrl(url: String): String {
        val low = url.lowercase(Locale.US)
        return when {
            "linkedin.com" in low -> "linkedin"
            "naukri.com" in low -> "naukri"
            "greenhouse.io" in low -> "greenhouse"
            "lever.co" in low -> "lever"
            "ashbyhq.com" in low -> "ashby"
            "smartrecruiters.com" in low -> "smartrecruiters"
            "myworkdayjobs.com" in low -> "workday"
            else -> "manual"
        }
    }

    fun isSafeWebUrl(url: String): Boolean {
        val low = url.trim().lowercase(Locale.US)
        return low.startsWith("https://") || low.startsWith("http://")
    }

    fun chooseBalancedSlot(sites: List<CareerSite>, slotCount: Int = 4): Int {
        val counts = IntArray(slotCount) { 0 }
        sites.filter { it.enabled }.forEach { site ->
            val idx = (site.slot - 1).coerceIn(0, slotCount - 1)
            counts[idx]++
        }
        var bestIdx = 0
        for (i in 1 until slotCount) {
            if (counts[i] < counts[bestIdx]) bestIdx = i
        }
        return bestIdx + 1
    }

    fun formatRelativePast(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (timestampMs <= 0L) return "Never"
        val deltaSec = ((nowMs - timestampMs) / 1000L).coerceAtLeast(0L)
        return when {
            deltaSec < 60L -> "Just now"
            deltaSec < 3600L -> "${deltaSec / 60L}m ago"
            deltaSec < 86400L -> {
                val h = deltaSec / 3600L
                val m = (deltaSec % 3600L) / 60L
                if (m > 0) "${h}h ${m}m ago" else "${h}h ago"
            }
            else -> "${deltaSec / 86400L}d ago"
        }
    }

    fun formatRelativeFuture(targetMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (targetMs <= 0L) return "Pending"
        val deltaSec = (targetMs - nowMs) / 1000L
        if (deltaSec <= 30L) return "Due soon"
        val h = deltaSec / 3600L
        val m = (deltaSec % 3600L) / 60L
        return when {
            h >= 24L -> {
                val d = h / 24L
                val remH = h % 24L
                if (remH > 0) "in ${d}d ${remH}h" else "in ${d}d"
            }
            h > 0L -> if (m > 0L) "in ${h}h ${m}m" else "in ${h}h"
            else -> "in ${m.coerceAtLeast(1L)}m"
        }
    }
}
