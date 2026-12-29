package com.jobapplier.core.data

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jobapplier.core.model.CandidateProfile
import com.jobapplier.core.model.CoverLetterTemplate
import com.jobapplier.core.model.CoverLetterValues
import com.jobapplier.core.model.JobPreferences

/**
 * JSON codecs matching both the nested Python `job-applier` schemas (`personal.*`, `employment.*`,
 * `skills_experience_years`) and the flat Android JSON schemas, with UTF-8 BOM tolerance.
 */
object JsonProfileCodec {
    private val prettyGson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

    private fun cleanRaw(rawJson: String): String =
        rawJson.removePrefix("\uFEFF").trim()

    private fun JsonObject.strOrEmpty(key: String): String {
        val el = get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive } ?: return ""
        return runCatching { el.asString.trim() }.getOrDefault("")
    }

    private fun firstNonBlank(objects: List<JsonObject>, keys: List<String>): String {
        for (obj in objects) {
            for (k in keys) {
                val v = obj.strOrEmpty(k)
                if (v.isNotEmpty()) return v
            }
        }
        return ""
    }

    fun parseProfile(rawJson: String): CandidateProfile {
        val o = runCatching { JsonParser.parseString(cleanRaw(rawJson)) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return CandidateProfile()
        return parseProfileObject(o)
    }

    fun parseProfileStrict(rawJson: String): CandidateProfile {
        val o = runCatching { JsonParser.parseString(cleanRaw(rawJson)) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject
            ?: throw IllegalArgumentException("Invalid profile.json: expected a JSON object.")
        return parseProfileObject(o)
    }

    private fun parseProfileObject(o: JsonObject): CandidateProfile {
        val personal = o.get("personal")?.takeIf { it.isJsonObject }?.asJsonObject
        val employment = o.get("employment")?.takeIf { it.isJsonObject }?.asJsonObject
        val personalScopes = listOfNotNull(personal, o)
        val empScopes = listOfNotNull(employment, o)

        val skills = when {
            o.get("primary_skills")?.isJsonArray == true ->
                o.getAsJsonArray("primary_skills")
                    .mapNotNull { el -> el.takeIf { it.isJsonPrimitive }?.asString?.trim() }
                    .filter { it.isNotEmpty() }
            o.get("skills")?.isJsonArray == true ->
                o.getAsJsonArray("skills")
                    .mapNotNull { el -> el.takeIf { it.isJsonPrimitive }?.asString?.trim() }
                    .filter { it.isNotEmpty() }
            o.get("skills_experience_years")?.isJsonObject == true ->
                o.getAsJsonObject("skills_experience_years").keySet()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
            else -> emptyList()
        }

        return CandidateProfile(
            fullName = firstNonBlank(personalScopes, listOf("full_name", "name")),
            email = firstNonBlank(personalScopes, listOf("email")),
            phone = firstNonBlank(personalScopes, listOf("phone", "mobile")),
            location = firstNonBlank(personalScopes, listOf("current_city", "location", "city")),
            experienceYears = firstNonBlank(empScopes, listOf("total_experience_years", "experience_years")),
            currentCtc = firstNonBlank(empScopes, listOf("current_ctc_lpa", "current_ctc")),
            expectedCtc = firstNonBlank(empScopes, listOf("expected_ctc_lpa", "expected_ctc")),
            noticePeriod = firstNonBlank(empScopes, listOf("notice_period")),
            linkedinUrl = firstNonBlank(personalScopes, listOf("linkedin_url", "linkedin")),
            githubUrl = firstNonBlank(personalScopes, listOf("github_url", "github")),
            portfolioUrl = firstNonBlank(personalScopes, listOf("portfolio_url", "portfolio")),
            primarySkills = skills
        )
    }

    fun parsePreferences(rawJson: String, fallback: JobPreferences = JobPreferences()): JobPreferences {
        val o = runCatching { JsonParser.parseString(cleanRaw(rawJson)) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject
            ?: throw IllegalArgumentException("Invalid preferences.json: expected a JSON object.")

        fun strList(key: String, default: List<String>): List<String> {
            val arr = o.get(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: return default
            return arr.mapNotNull { el -> el.takeIf { it.isJsonPrimitive }?.asString?.trim() }
                .filter { it.isNotEmpty() }
        }

        return JobPreferences(
            targetJobTitles = strList("target_job_titles", fallback.targetJobTitles),
            preferredLocations = strList("preferred_locations", fallback.preferredLocations),
            blacklistedCompanies = strList("blacklisted_companies", fallback.blacklistedCompanies),
            excludedSkills = strList("excluded_skills", fallback.excludedSkills),
            excludedTitleKeywords = strList("excluded_title_keywords", fallback.excludedTitleKeywords),
            minGeminiMatchScore = (o.get("min_gemini_match_score")?.takeIf { !it.isJsonNull }
                ?.runCatching { asInt }?.getOrNull() ?: fallback.minGeminiMatchScore).coerceIn(0, 100),
            maxJobAgeDays = (o.get("max_job_age_days")?.takeIf { !it.isJsonNull }
                ?.runCatching { asInt }?.getOrNull() ?: fallback.maxJobAgeDays).coerceIn(1, 30)
        )
    }

    fun parseCoverLetterTemplate(rawJson: String): CoverLetterTemplate {
        val cleaned = cleanRaw(rawJson)
        if (cleaned.isBlank()) return CoverLetterTemplate()
        val o = runCatching { JsonParser.parseString(cleaned) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return CoverLetterTemplate()
        val sender = o.get("sender")?.takeIf { it.isJsonObject }?.asJsonObject
        val recipient = o.get("recipient")?.takeIf { it.isJsonObject }?.asJsonObject
        fun s(obj: JsonObject?, key: String, fallback: String = ""): String =
            obj?.strOrEmpty(key)?.takeIf { it.isNotEmpty() } ?: fallback
        val paragraphs = o.get("paragraphs")
            ?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapNotNull { el -> el.takeIf { it.isJsonPrimitive }?.asString }
            ?.filter { it.isNotBlank() }
            ?.takeIf { it.isNotEmpty() }
            ?: CoverLetterTemplate.DEFAULT_PARAGRAPHS
        return CoverLetterTemplate(
            senderName = s(sender, "name"),
            senderLocation = s(sender, "location"),
            senderPhone = s(sender, "phone"),
            senderEmail = s(sender, "email"),
            senderLinkedin = s(sender, "linkedin"),
            senderGithub = s(sender, "github"),
            defaultCompanyName = s(recipient, "company_name", "[Company Name]"),
            defaultHiringManager = s(recipient, "hiring_manager", "Hiring Manager"),
            defaultCompanyAddress = s(recipient, "company_address", "[Company Address]"),
            defaultPosition = s(o, "position", "[Position applied for]"),
            paragraphs = paragraphs,
            signoff = s(o, "signoff", "Sincerely,")
        )
    }

    fun encodeCoverLetterTemplate(template: CoverLetterTemplate): String {
        val map = linkedMapOf(
            "sender" to linkedMapOf(
                "name" to template.senderName.trim(),
                "location" to template.senderLocation.trim(),
                "phone" to template.senderPhone.trim(),
                "email" to template.senderEmail.trim(),
                "linkedin" to template.senderLinkedin.trim(),
                "github" to template.senderGithub.trim()
            ),
            "recipient" to linkedMapOf(
                "company_name" to template.defaultCompanyName.ifBlank { "[Company Name]" },
                "hiring_manager" to template.defaultHiringManager.ifBlank { "Hiring Manager" },
                "company_address" to template.defaultCompanyAddress.ifBlank { "[Company Address]" }
            ),
            "position" to template.defaultPosition.ifBlank { "[Position applied for]" },
            "paragraphs" to template.paragraphs.map { it.trim() }.filter { it.isNotEmpty() },
            "signoff" to template.signoff.trim()
        )
        return prettyGson.toJson(map)
    }

    fun parseCoverLetterValues(rawJson: String): CoverLetterValues {
        val o = runCatching { JsonParser.parseString(cleanRaw(rawJson)) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject
            ?: throw IllegalArgumentException("Invalid JSON file: expected an object.")
        return CoverLetterValues(
            companyName = o.strOrEmpty("company_name"),
            hiringManager = o.strOrEmpty("hiring_manager").ifBlank { "Hiring Manager" },
            companyAddress = o.strOrEmpty("company_address"),
            position = o.strOrEmpty("position")
        )
    }
}
