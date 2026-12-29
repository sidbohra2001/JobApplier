package com.jobapplier

import com.jobapplier.core.data.JobMatcher
import com.jobapplier.core.model.JobFormatters
import com.jobapplier.core.model.JobPreferences
import com.jobapplier.core.network.CareerBoardsClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class JobMatcherAndBoardsTest {

    private val matcher = JobMatcher()
    private val boards = CareerBoardsClient()
    private val prefs = JobPreferences(
        blacklistedCompanies = listOf("Capgemini")
    )

    @Test
    fun javaDoesNotMatchJavaScriptBoundary() {
        val hits = matcher.findKeywordMatches("Looking for a Java Spring Boot engineer", listOf("JavaScript"))
        assertTrue(hits.isEmpty())
        val jsHits = matcher.findKeywordMatches("Requires JavaScript and React", listOf("JavaScript", "React"))
        assertEquals(listOf("JavaScript", "React"), jsHits)
    }

    @Test
    fun prefilterRejectsBlacklistAndFrontendRoles() {
        assertTrue(matcher.runPrefilter("Capgemini India", "Backend Engineer", "Java Spring Boot", prefs).shouldSkip)
        assertTrue(matcher.runPrefilter("Acme", "Senior Frontend Engineer", "React TypeScript", prefs).shouldSkip)
        assertTrue(matcher.runPrefilter("Acme", "Software Engineer", "Node.js Express backend service", prefs).shouldSkip)
        assertFalse(matcher.runPrefilter("Acme", "Java Backend Engineer", "Spring Boot Microservices on GCP", prefs).shouldSkip)
    }

    @Test
    fun parsesGreenhouseAndFiltersOldJobs() {
        val now = Instant.parse("2026-12-29T00:00:00Z")
        val json = """
            {
              "jobs": [
                {
                  "id": 1,
                  "title": "Backend Engineer (Java)",
                  "absolute_url": "https://boards.greenhouse.io/acme/jobs/1",
                  "location": {"name": "Bengaluru, India"},
                  "first_published": "2026-12-27T10:00:00Z",
                  "content": "<p>Java &amp; Spring Boot. CTC: 25-35 LPA</p>"
                },
                {
                  "id": 2,
                  "title": "Old Java Role",
                  "absolute_url": "https://boards.greenhouse.io/acme/jobs/2",
                  "location": {"name": "Bengaluru, India"},
                  "first_published": "2026-12-01T10:00:00Z",
                  "content": "<p>Old posting</p>"
                }
              ]
            }
        """.trimIndent()
        val parsed = boards.parseGreenhouseJson("Acme", json, now, maxAgeDays = 7)
        assertEquals(1, parsed.size)
        assertEquals("Backend Engineer (Java)", parsed.first().title)
        assertEquals("25-35 LPA", parsed.first().salary)
    }

    @Test
    fun parsesLeverAndAshbyFreshJobs() {
        val now = Instant.parse("2026-12-29T00:00:00Z")
        val twoDaysAgoMs = now.minusSeconds(2 * 86400).toEpochMilli()
        val leverJson = """
            [
              {
                "text": "Software Engineer - Backend",
                "hostedUrl": "https://jobs.lever.co/acme/abc",
                "createdAt": $twoDaysAgoMs,
                "categories": {"location": "Remote"},
                "descriptionPlain": "Build microservices in Java"
              }
            ]
        """.trimIndent()
        val lever = boards.parseLeverJson("Acme", leverJson, now, 7)
        assertEquals(1, lever.size)
        assertEquals("lever", lever.first().platform)

        val ashbyJson = """
            {
              "jobs": [
                {
                  "title": "Backend Engineer",
                  "location": "Bengaluru, India",
                  "publishedAt": "2026-12-28T05:00:00Z",
                  "jobUrl": "https://jobs.ashbyhq.com/acme/xyz",
                  "descriptionPlain": "Java and distributed systems",
                  "compensation": {"compensationTierSummary": "$120K - $150K"}
                }
              ]
            }
        """.trimIndent()
        val ashby = boards.parseAshbyJson("Acme", ashbyJson, now, 7)
        assertEquals(1, ashby.size)
        assertEquals("$120K - $150K", ashby.first().salary)
    }

    @Test
    fun locationAndPlatformHelpersWork() {
        assertTrue(boards.locationMatches("Bengaluru, India", prefs.preferredLocations))
        assertTrue(boards.locationMatches("Remote", prefs.preferredLocations))
        assertFalse(boards.locationMatches("Remote - US only", prefs.preferredLocations))
        assertEquals("linkedin", JobFormatters.detectPlatformFromUrl("https://www.linkedin.com/jobs/view/12345"))
        assertEquals("https://www.naukri.com/job-123", JobFormatters.extractFirstUrl("Check this: https://www.naukri.com/job-123."))
    }

    @Test
    fun appSettingsDeduplicatesGeminiModels() {
        val settings = com.jobapplier.core.model.AppSettings(
            geminiModel = "gemini-3.5-flash-lite",
            geminiFallbackModels = "gemini-3.5-flash-lite, gemini-3.8-flash, gemini-3-flash"
        )
        assertEquals(
            listOf("gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-3-flash"),
            settings.modelList()
        )
    }

    @Test
    fun geminiErrorParserExtractsMessageRetryDelayAndSkipsDailyQuota() {
        val rpmJson = """
            {
              "error": {
                "code": 429,
                "message": "Rate limit exceeded. Please retry in 3.5s.",
                "details": [
                  { "@type": "type.googleapis.com/google.rpc.RetryInfo", "retryDelay": "4s" }
                ]
              }
            }
        """.trimIndent()
        val rpm = com.jobapplier.core.network.GeminiClient.parseErrorDetails(rpmJson, null)
        assertFalse(rpm.skipRetry)
        assertEquals(4000L, rpm.retryDelayMs)
        assertTrue(rpm.message.contains("Rate limit exceeded"))

        val dailyJson = """
            {
              "error": {
                "code": 429,
                "message": "Quota exceeded for metric: GenerateRequestsPerDayPerProjectPerModel-FreeTier, limit: 0"
              }
            }
        """.trimIndent()
        val daily = com.jobapplier.core.network.GeminiClient.parseErrorDetails(dailyJson, null)
        assertTrue(daily.skipRetry)
        assertTrue(daily.message.contains("limit: 0"))

        val headerOnly = com.jobapplier.core.network.GeminiClient.parseErrorDetails(
            """{"error":{"message":"Busy with key SECRET123"}}""",
            "2",
            "SECRET123"
        )
        assertEquals(2000L, headerOnly.retryDelayMs)
        assertFalse(headerOnly.message.contains("SECRET123"))
        assertTrue(headerOnly.message.contains("***"))
    }

    @Test
    fun geminiSupportsTemperatureMatchesModelFamily() {
        assertTrue(com.jobapplier.core.network.GeminiClient.supportsTemperature("gemini-3.5-flash-lite"))
        assertTrue(com.jobapplier.core.network.GeminiClient.supportsTemperature("gemini-3-flash"))
        assertFalse(com.jobapplier.core.network.GeminiClient.supportsTemperature("gemini-3.6-flash"))
        assertFalse(com.jobapplier.core.network.GeminiClient.supportsTemperature("gemini-3.8-flash"))
        assertFalse(com.jobapplier.core.network.GeminiClient.supportsTemperature("gemini-4-hydrogen"))
    }

    @Test
    fun coverLetterRenderAndFileNameMatchPythonLogic() {
        val profile = com.jobapplier.core.model.CandidateProfile(
            fullName = "Ada Lovelace",
            location = "Bengaluru, India",
            phone = "+91 9999999999",
            email = "ada@example.com",
            linkedinUrl = "linkedin.com/in/ada",
            githubUrl = "github.com/ada",
            primarySkills = listOf("Java", "Spring Boot")
        )
        val template = com.jobapplier.core.model.CoverLetterTemplate(
            paragraphs = listOf("Applying to {company_name} for {position}."),
            signoff = "Sincerely,"
        ).mergedWithProfile(profile)

        val rendered = com.jobapplier.core.data.CoverLetterGenerator.renderCoverLetter(
            template = template,
            values = com.jobapplier.core.model.CoverLetterValues(
                companyName = "Acme Corp",
                hiringManager = "Jane Doe",
                companyAddress = "Outer Ring Road",
                position = "Senior Backend Engineer"
            ),
            date = java.time.LocalDate.of(2026, 12, 29)
        )
        assertEquals("Ada Lovelace", rendered.senderName)
        assertEquals("Bengaluru, India | +91 9999999999 | ada@example.com", rendered.senderContactLine)
        assertEquals("linkedin.com/in/ada | github.com/ada", rendered.senderLinksLine)
        assertEquals("2026-12-29", rendered.date)
        assertEquals(listOf("Applying to Acme Corp for Senior Backend Engineer."), rendered.paragraphs)
        assertEquals("Sincerely,\n\nAda Lovelace", rendered.signoff)

        val fileName = com.jobapplier.core.data.CoverLetterGenerator.buildSafeFileName("Acme / Corp*", "2026-12-29")
        assertEquals("Acme_Corp_Cover_Letter_2026-12-29.pdf", fileName)
    }

    @Test
    fun jsonProfileAndCoverLetterCodecsRoundTrip() {
        val original = com.jobapplier.core.model.CandidateProfile(
            fullName = "Ada \"Analytical\" Lovelace",
            email = "ada@example.com",
            location = "Bengaluru",
            primarySkills = listOf("Java", "GCP")
        )
        val parsed = com.jobapplier.core.data.JsonProfileCodec.parseProfile(original.toJsonString())
        assertEquals(original.fullName, parsed.fullName)
        assertEquals(original.email, parsed.email)
        assertEquals(listOf("Java", "GCP"), parsed.primarySkills)

        val vals = com.jobapplier.core.data.JsonProfileCodec.parseCoverLetterValues(
            """{"company_name":"Stripe","hiring_manager":"Hiring Team","company_address":"BLR","position":"Backend Engineer"}"""
        )
        assertEquals("Stripe", vals.companyName)
        assertEquals("Hiring Team", vals.hiringManager)
        assertEquals("Backend Engineer", vals.position)
    }

    @Test
    fun nestedPythonProfileAndPreferencesJsonParseWithBom() {
        val nestedProfile = "\uFEFF" + """
            {
              "personal": {
                "full_name": "Ada Lovelace",
                "phone": "+91 9876543210",
                "email": "ada@example.com",
                "current_city": "Bengaluru",
                "linkedin_url": "https://linkedin.com/in/ada",
                "github_url": "https://github.com/ada",
                "portfolio_url": "https://ada.dev"
              },
              "employment": {
                "total_experience_years": 3.5,
                "notice_period": "60 days",
                "current_ctc_lpa": "18 LPA",
                "expected_ctc_lpa": "28 LPA"
              },
              "skills_experience_years": {
                "Java": 3.5,
                "Spring Boot": 3.0,
                "GCP": 1.5
              }
            }
        """.trimIndent()
        val profile = com.jobapplier.core.data.JsonProfileCodec.parseProfileStrict(nestedProfile)
        assertEquals("Ada Lovelace", profile.fullName)
        assertEquals("Bengaluru", profile.location)
        assertEquals("3.5", profile.experienceYears)
        assertEquals("18 LPA", profile.currentCtc)
        assertEquals("28 LPA", profile.expectedCtc)
        assertEquals("60 days", profile.noticePeriod)
        assertEquals(listOf("Java", "Spring Boot", "GCP"), profile.primarySkills)

        val prefsRaw = "\uFEFF" + """
            {
              "target_job_titles": ["Backend Engineer"],
              "preferred_locations": ["Bengaluru", "Remote"],
              "blacklisted_companies": ["Acme"],
              "excluded_skills": ["React"],
              "excluded_title_keywords": ["Frontend"],
              "min_gemini_match_score": 80
            }
        """.trimIndent()
        val prefs = com.jobapplier.core.data.JsonProfileCodec.parsePreferences(prefsRaw)
        assertEquals(listOf("Backend Engineer"), prefs.targetJobTitles)
        assertEquals(listOf("Acme"), prefs.blacklistedCompanies)
        assertEquals(80, prefs.minGeminiMatchScore)
    }

    @Test
    fun loadBalancedSlotAndRelativeTimesWork() {
        val sites = listOf(
            com.jobapplier.core.model.CareerSite(company = "A", ats = "greenhouse", slug = "a", slot = 1),
            com.jobapplier.core.model.CareerSite(company = "B", ats = "lever", slug = "b", slot = 1),
            com.jobapplier.core.model.CareerSite(company = "C", ats = "ashby", slug = "c", slot = 2),
            com.jobapplier.core.model.CareerSite(company = "D", ats = "lever", slug = "d", slot = 4)
        )
        assertEquals(3, JobFormatters.chooseBalancedSlot(sites, slotCount = 4))
        assertEquals("Never", JobFormatters.formatRelativePast(0L, 10_000L))
        assertEquals("5m ago", JobFormatters.formatRelativePast(100_000L, 400_000L))
        assertEquals("in 2h 30m", JobFormatters.formatRelativeFuture(9_000_000L, 0L))
    }

    @Test
    fun resolveJobSlotMatchesCompanyOrUrlSlug() {
        val sites = listOf(
            com.jobapplier.core.model.CareerSite(company = "PhonePe", ats = "smartrecruiters", slug = "PhonePe", slot = 2),
            com.jobapplier.core.model.CareerSite(company = "Barclays", ats = "workday", slug = "https://barclays.wd3.myworkdayjobs.com|barclays|External", slot = 4)
        )
        val phonePeJob = com.jobapplier.core.model.JobRecord(
            id = 1, url = "https://jobs.smartrecruiters.com/PhonePe/123", platform = "smartrecruiters",
            company = "PhonePe", title = "SDE", location = "BLR", matchScore = 88, matchReasoning = "",
            status = com.jobapplier.core.model.JobStatus.READY_FOR_REVIEW
        )
        val wdJob = com.jobapplier.core.model.JobRecord(
            id = 2, url = "https://barclays.wd3.myworkdayjobs.com/en-US/External/job/123", platform = "workday",
            company = "Barclays Bank", title = "Java Dev", location = "Pune", matchScore = 88, matchReasoning = "",
            status = com.jobapplier.core.model.JobStatus.READY_FOR_REVIEW
        )
        assertEquals(2, com.jobapplier.feature.feed.resolveJobSlot(phonePeJob, sites))
        assertEquals(4, com.jobapplier.feature.feed.resolveJobSlot(wdJob, sites))
    }
}
