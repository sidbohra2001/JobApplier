package com.jobapplier.core.network

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jobapplier.core.model.CareerListing
import com.jobapplier.core.model.CareerSite
import com.jobapplier.core.model.CareerSiteCandidate
import com.jobapplier.core.model.JobFormatters
import com.jobapplier.core.model.JobPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Direct HTTPS client for all 5 public ATS career boards ported from Python `app/careers.py`:
 * Greenhouse, Lever, Ashby, SmartRecruiters, and Workday.
 * Zero logins, zero Playwright, zero bot-risk.
 */
class CareerBoardsClient(
    private val okHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val userAgent = "Mozilla/5.0 (compatible; JobApplierAndroid/1.0)"

    private val backendRoleHint = Regex(
        "\\b(backend|back-end|java|spring|software\\s+engineer|software\\s+developer|sde|platform\\s+engineer|distributed|microservices|cloud\\s+engineer|api\\s+engineer|associate\\s+consultant|computer\\s+scientist|developer)\\b",
        RegexOption.IGNORE_CASE
    )
    private val nonEngineeringTitle = Regex(
        "\\b(account\\s+executive|sales|recruiter|talent|marketing|legal|counsel|finance|accountant|hr|people\\s+partner|product\\s+manager|designer|support\\s+specialist|qa\\b|qe\\b|sdet|test\\s+engineer|automation\\s+engineer|servicenow|sap\\b)\\b",
        RegexOption.IGNORE_CASE
    )
    private val priorityJavaBackend = Regex("\\b(java|spring|backend|back-end|microservices)\\b", RegexOption.IGNORE_CASE)
    private val foreignRemoteHints = Regex(
        "\\b(us|u\\.s\\.|usa|united\\s+states|canada|uk|united\\s+kingdom|emea|europe|latam|germany|france|ireland|netherlands|australia|japan|singapore|brazil|mexico|san\\s+francisco|new\\s+york|seattle|austin|london|toronto|berlin|dublin|amsterdam|sydney|tokyo)\\b",
        RegexOption.IGNORE_CASE
    )

    data class DiscoveryBatch(
        val listings: List<CareerListing>,
        val warnings: List<String>
    )

    suspend fun discover(
        sites: List<CareerSite>,
        preferences: JobPreferences,
        existingUrls: Set<String>,
        slot: Int? = null,
        limit: Int = 15,
        onProgress: ((done: Int, total: Int, currentCompany: String) -> Unit)? = null
    ): DiscoveryBatch = withContext(Dispatchers.IO) {
        val targetSites = sites.filter { it.enabled && (slot == null || it.slot == slot) }
        val now = Instant.now()
        val maxAgeDays = preferences.maxJobAgeDays.coerceIn(1, 30)
        val perCompanyCap = if (targetSites.size >= 15) (limit / 6).coerceIn(1, 3) else (limit / 4).coerceAtLeast(2)

        val results = mutableListOf<CareerListing>()
        val warnings = mutableListOf<String>()
        val seenUrls = existingUrls.toMutableSet()

        targetSites.forEachIndexed { index, site ->
            if (results.size >= limit) return@forEachIndexed
            onProgress?.invoke(index + 1, targetSites.size, site.company)
            runCatching {
                val rawItems = when (site.ats.lowercase(Locale.US)) {
                    "greenhouse" -> fetchGreenhouse(site, now, maxAgeDays)
                    "lever" -> fetchLever(site, now, maxAgeDays)
                    "ashby" -> fetchAshby(site, now, maxAgeDays)
                    "smartrecruiters" -> fetchSmartRecruiters(site, preferences, now, maxAgeDays)
                    "workday" -> {
                        val wd = fetchWorkday(site, now, maxAgeDays)
                        delay(200L)
                        wd
                    }
                    else -> emptyList()
                }.sortedBy { if (priorityJavaBackend.containsMatchIn(it.title)) 0 else 1 }

                var companyAdded = 0
                for (item in rawItems) {
                    if (results.size >= limit || companyAdded >= perCompanyCap) break
                    if (item.url.isBlank() || !seenUrls.add(item.url)) continue
                    if (!locationMatches(item.location, preferences.preferredLocations)) continue
                    if (!titleIsCandidate(item.title, preferences)) continue
                    if (item.jdText.isBlank()) continue
                    results.add(item)
                    companyAdded++
                }
            }.onFailure { ex ->
                warnings.add("${site.company} (${site.ats}): ${ex.message ?: "Request failed"}")
            }
        }
        DiscoveryBatch(results, warnings)
    }

    fun parseGreenhouseJson(company: String, json: String, now: Instant, maxAgeDays: Int): List<CareerListing> {
        val jobs = JsonParser.parseString(json).asJsonObjectOrNull()?.optArray("jobs") ?: return emptyList()
        return jobs.mapNotNull { el ->
            val raw = el.asJsonObjectOrNull() ?: return@mapNotNull null
            val ts = raw.optString("first_published").ifBlank { raw.optString("updated_at") }
            val dt = JobFormatters.parseIsoUtc(ts) ?: return@mapNotNull null
            if (!isWithinDays(dt, now, maxAgeDays)) return@mapNotNull null
            val jd = stripHtml(raw.optString("content"))
            val loc = raw.optObject("location")?.optString("name").orEmpty()
            CareerListing(
                url = raw.optString("absolute_url"),
                platform = "greenhouse",
                company = company,
                title = raw.optString("title").trim(),
                location = loc,
                jdText = jd,
                postedAt = JobFormatters.formatDynamicAge(dt, now),
                postedTimestamp = dt.toString(),
                applyType = "career_page",
                salary = JobFormatters.extractSalaryText(jd)
            )
        }
    }

    fun parseLeverJson(company: String, json: String, now: Instant, maxAgeDays: Int): List<CareerListing> {
        val parsed = JsonParser.parseString(json)
        if (!parsed.isJsonArray) return emptyList()
        return parsed.asJsonArray.mapNotNull { el ->
            val raw = el.asJsonObjectOrNull() ?: return@mapNotNull null
            val createdMs = raw.optLong("createdAt") ?: return@mapNotNull null
            val dt = Instant.ofEpochMilli(createdMs)
            if (!isWithinDays(dt, now, maxAgeDays)) return@mapNotNull null
            val loc = raw.optObject("categories")?.optString("location").orEmpty()
            val jdParts = mutableListOf<String>()
            val desc = raw.optString("descriptionPlain").ifBlank { stripHtml(raw.optString("description")) }
            if (desc.isNotBlank()) jdParts.add(desc)
            raw.optArray("lists").forEach { l ->
                val lo = l.asJsonObjectOrNull() ?: return@forEach
                val section = listOf(lo.optString("text"), stripHtml(lo.optString("content")))
                    .filter { it.isNotBlank() }.joinToString("\n")
                if (section.isNotBlank()) jdParts.add(section)
            }
            val jd = jdParts.joinToString("\n\n").trim()
            val sr = raw.optObject("salaryRange")
            val salary = if (sr != null && (sr.has("min") || sr.has("max"))) {
                "${sr.optString("currency")} ${sr.optString("min")}-${sr.optString("max")} ${sr.optString("interval")}".trim()
            } else {
                JobFormatters.extractSalaryText(jd)
            }
            CareerListing(
                url = raw.optString("hostedUrl").ifBlank { raw.optString("applyUrl") },
                platform = "lever",
                company = company,
                title = raw.optString("text").trim(),
                location = loc,
                jdText = jd,
                postedAt = JobFormatters.formatDynamicAge(dt, now),
                postedTimestamp = dt.toString(),
                applyType = "career_page",
                salary = salary
            )
        }
    }

    fun parseAshbyJson(company: String, json: String, now: Instant, maxAgeDays: Int): List<CareerListing> {
        val jobs = JsonParser.parseString(json).asJsonObjectOrNull()?.optArray("jobs") ?: return emptyList()
        return jobs.mapNotNull { el ->
            val raw = el.asJsonObjectOrNull() ?: return@mapNotNull null
            val dt = JobFormatters.parseIsoUtc(raw.optString("publishedAt")) ?: return@mapNotNull null
            if (!isWithinDays(dt, now, maxAgeDays)) return@mapNotNull null
            val jd = raw.optString("descriptionPlain").ifBlank { stripHtml(raw.optString("descriptionHtml")) }
            val compSalary = raw.optObject("compensation")?.optString("compensationTierSummary").orEmpty()
            CareerListing(
                url = raw.optString("jobUrl").ifBlank { raw.optString("applyUrl") },
                platform = "ashby",
                company = company,
                title = raw.optString("title").trim(),
                location = raw.optString("location").trim(),
                jdText = jd,
                postedAt = JobFormatters.formatDynamicAge(dt, now),
                postedTimestamp = dt.toString(),
                applyType = "career_page",
                salary = compSalary.ifBlank { JobFormatters.extractSalaryText(jd) }
            )
        }
    }

    suspend fun verifyCandidate(candidate: CareerSiteCandidate): CareerSiteCandidate? = withContext(Dispatchers.IO) {
        val ats = candidate.ats.trim().lowercase(Locale.US)
        val rawSlug = if (ats == "workday" && !candidate.slug.contains("|")) {
            normalizeWorkdayUrlToSlug(candidate.careerUrl.ifBlank { candidate.slug }).orEmpty()
        } else {
            candidate.slug.trim().trim('/')
        }
        if (rawSlug.isBlank()) return@withContext null

        val verified = runCatching {
            when (ats) {
                "greenhouse" -> {
                    val body = getText("https://boards-api.greenhouse.io/v1/boards/$rawSlug/jobs")
                    JsonParser.parseString(body).asJsonObjectOrNull()?.has("jobs") == true
                }
                "lever" -> {
                    val body = getText("https://api.lever.co/v0/postings/$rawSlug?mode=json&limit=1")
                    JsonParser.parseString(body).isJsonArray
                }
                "ashby" -> {
                    val body = getText("https://api.ashbyhq.com/posting-api/job-board/$rawSlug")
                    JsonParser.parseString(body).asJsonObjectOrNull()?.has("jobs") == true
                }
                "smartrecruiters" -> {
                    val body = getText("https://api.smartrecruiters.com/v1/companies/$rawSlug/postings?limit=1")
                    JsonParser.parseString(body).asJsonObjectOrNull()?.has("content") == true
                }
                "workday" -> {
                    val parts = rawSlug.split("|", limit = 3)
                    if (parts.size != 3) return@runCatching false
                    val (base, tenant, wdSite) = parts
                    val apiUrl = "${base.trimEnd('/')}/wday/cxs/$tenant/$wdSite/jobs"
                    val payload = """{"appliedFacets":{},"limit":1,"offset":0,"searchText":""}"""
                    val req = Request.Builder()
                        .url(apiUrl)
                        .header("User-Agent", userAgent)
                        .header("Accept", "application/json")
                        .post(payload.toRequestBody(jsonMedia))
                        .build()
                    okHttp.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use false
                        val raw = resp.body?.string().orEmpty()
                        JsonParser.parseString(raw).asJsonObjectOrNull()?.has("jobPostings") == true
                    }
                }
                else -> false
            }
        }.getOrDefault(false)

        if (!verified) return@withContext null
        val resolvedUrl = candidate.careerUrl.takeIf { JobFormatters.isSafeWebUrl(it) } ?: when (ats) {
            "greenhouse" -> "https://boards.greenhouse.io/$rawSlug"
            "lever" -> "https://jobs.lever.co/$rawSlug"
            "ashby" -> "https://jobs.ashbyhq.com/$rawSlug"
            "smartrecruiters" -> "https://careers.smartrecruiters.com/$rawSlug"
            "workday" -> {
                val p = rawSlug.split("|", limit = 3)
                if (p.size == 3) "${p[0].trimEnd('/')}/${p[2]}" else ""
            }
            else -> ""
        }
        CareerSiteCandidate(ats = ats, slug = rawSlug, careerUrl = resolvedUrl)
    }

    private fun normalizeWorkdayUrlToSlug(url: String): String? {
        val clean = url.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return null
        val uri = runCatching { URI(clean) }.getOrNull() ?: return null
        val host = uri.host?.takeIf { "myworkdayjobs.com" in it.lowercase(Locale.US) } ?: return null
        val tenant = host.substringBefore(".")
        val segments = uri.path.split("/").filter { it.isNotBlank() && !Regex("^[a-z]{2}-[A-Z]{2}$").matches(it) }
        val wdSite = segments.firstOrNull() ?: return null
        return "https://$host|$tenant|$wdSite"
    }

    fun buildDefaultCandidates(companyName: String): List<CareerSiteCandidate> {
        val clean = companyName.trim().lowercase(Locale.US)
        val slugJoined = clean.replace(Regex("[^a-z0-9]+"), "")
        val slugHyphen = clean.replace(Regex("[^a-z0-9]+"), "-").trim('-')
        val slugs = listOf(slugJoined, slugHyphen).filter { it.isNotBlank() }.distinct()
        val out = mutableListOf<CareerSiteCandidate>()
        for (ats in listOf("greenhouse", "lever", "ashby", "smartrecruiters")) {
            for (s in slugs) {
                out.add(CareerSiteCandidate(ats = ats, slug = s))
            }
        }
        return out
    }

    private fun fetchGreenhouse(site: CareerSite, now: Instant, maxAgeDays: Int): List<CareerListing> {
        val body = getText("https://boards-api.greenhouse.io/v1/boards/${site.slug}/jobs?content=true")
        return parseGreenhouseJson(site.company, body, now, maxAgeDays)
    }

    private fun fetchLever(site: CareerSite, now: Instant, maxAgeDays: Int): List<CareerListing> {
        val body = getText("https://api.lever.co/v0/postings/${site.slug}?mode=json")
        return parseLeverJson(site.company, body, now, maxAgeDays)
    }

    private fun fetchAshby(site: CareerSite, now: Instant, maxAgeDays: Int): List<CareerListing> {
        val body = getText("https://api.ashbyhq.com/posting-api/job-board/${site.slug}")
        return parseAshbyJson(site.company, body, now, maxAgeDays)
    }

    private fun fetchSmartRecruiters(
        site: CareerSite,
        preferences: JobPreferences,
        now: Instant,
        maxAgeDays: Int
    ): List<CareerListing> {
        val listJson = getText("https://api.smartrecruiters.com/v1/companies/${site.slug}/postings?limit=40&country=in")
        val content = JsonParser.parseString(listJson).asJsonObjectOrNull()?.optArray("content") ?: return emptyList()
        val out = mutableListOf<CareerListing>()
        var detailFetches = 0
        for (el in content) {
            if (detailFetches >= 8) break
            val raw = el.asJsonObjectOrNull() ?: continue
            val dt = JobFormatters.parseIsoUtc(raw.optString("releasedDate")) ?: continue
            if (!isWithinDays(dt, now, maxAgeDays)) continue
            val postingId = raw.optString("id").takeIf { it.isNotBlank() } ?: continue
            val title = raw.optString("name").trim()
            val locObj = raw.optObject("location")
            val loc = listOfNotNull(
                locObj?.optString("city")?.takeIf { it.isNotBlank() },
                locObj?.optString("country")?.takeIf { it.isNotBlank() }
            ).joinToString(", ").ifBlank { "India" }
            if (!locationMatches(loc, preferences.preferredLocations)) continue
            if (!titleIsCandidate(title, preferences)) continue
            detailFetches++
            val detailJson = runCatching {
                getText("https://api.smartrecruiters.com/v1/companies/${site.slug}/postings/$postingId")
            }.getOrNull() ?: continue
            val detail = JsonParser.parseString(detailJson).asJsonObjectOrNull() ?: continue
            val sections = detail.optObject("jobAd")?.optObject("sections")
            val jd = sections?.entrySet()?.mapNotNull { (_, v) ->
                stripHtml(v.asJsonObjectOrNull()?.optString("text").orEmpty()).takeIf { it.isNotBlank() }
            }?.joinToString("\n\n").orEmpty()
            val postingUrl = detail.optString("applyUrl")
                .ifBlank { "https://jobs.smartrecruiters.com/${site.slug}/$postingId" }
            out.add(
                CareerListing(
                    url = postingUrl,
                    platform = "smartrecruiters",
                    company = site.company,
                    title = title,
                    location = loc,
                    jdText = jd,
                    postedAt = JobFormatters.formatDynamicAge(dt, now),
                    postedTimestamp = dt.toString(),
                    applyType = "career_page",
                    salary = JobFormatters.extractSalaryText(jd)
                )
            )
        }
        return out
    }

    private fun fetchWorkday(site: CareerSite, now: Instant, maxAgeDays: Int): List<CareerListing> {
        val parts = site.slug.split("|", limit = 3)
        if (parts.size != 3) return emptyList()
        val (base, tenant, wdSite) = parts
        val apiUrl = "${base.trimEnd('/')}/wday/cxs/$tenant/$wdSite/jobs"
        val out = mutableListOf<CareerListing>()
        val seenPaths = mutableSetOf<String>()

        for (queryText in listOf("Java", "Backend")) {
            val payload = """{"appliedFacets":{},"limit":20,"offset":0,"searchText":"$queryText"}"""
            val req = Request.Builder()
                .url(apiUrl)
                .header("User-Agent", userAgent)
                .header("Accept", "application/json")
                .post(payload.toRequestBody(jsonMedia))
                .build()
            val rawJson = okHttp.newCall(req).execute().use { resp ->
                if (resp.code == 429) return out
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                resp.body?.string().orEmpty()
            }
            val postings = JsonParser.parseString(rawJson).asJsonObjectOrNull()?.optArray("jobPostings") ?: continue
            for (el in postings) {
                val raw = el.asJsonObjectOrNull() ?: continue
                val extPath = raw.optString("externalPath")
                if (extPath.isBlank() || !seenPaths.add(extPath)) continue
                val postedOn = raw.optString("postedOn")
                val roughDt = JobFormatters.parseRelativePostedTime(postedOn, now) ?: continue
                if (!isWithinDays(roughDt, now, maxAgeDays)) continue

                val detailJson = runCatching {
                    getText("${base.trimEnd('/')}/wday/cxs/$tenant/$wdSite$extPath")
                }.getOrNull() ?: continue
                val info = JsonParser.parseString(detailJson).asJsonObjectOrNull()?.optObject("jobPostingInfo") ?: continue
                val realDt = resolveWorkdayPostedDt(info, postedOn, now) ?: continue
                if (!isWithinDays(realDt, now, maxAgeDays)) continue

                val jd = stripHtml(info.optString("jobDescription"))
                val loc = info.optString("location").ifBlank { raw.optString("locationsText") }
                val jobUrl = info.optString("externalUrl").ifBlank { "${base.trimEnd('/')}/en-US/$wdSite$extPath" }
                out.add(
                    CareerListing(
                        url = jobUrl,
                        platform = "workday",
                        company = site.company,
                        title = info.optString("title").ifBlank { raw.optString("title") }.trim(),
                        location = loc.trim(),
                        jdText = jd,
                        postedAt = JobFormatters.formatDynamicAge(realDt, now),
                        postedTimestamp = realDt.toString(),
                        applyType = "career_page",
                        salary = JobFormatters.extractSalaryText(jd)
                    )
                )
            }
        }
        return out
    }

    private fun resolveWorkdayPostedDt(info: JsonObject, fallbackPostedOn: String, now: Instant): Instant? {
        val postedOn = info.optString("postedOn").ifBlank { fallbackPostedOn }.trim()
        if ("30+" in postedOn) return now.minus(Duration.ofDays(31))
        val candidates = mutableListOf<Instant>()
        JobFormatters.parseRelativePostedTime(postedOn, now)?.let { candidates.add(it) }
        JobFormatters.parseIsoUtc(info.optString("startDate"))?.let { candidates.add(it) }
        return candidates.minOrNull()
    }

    fun locationMatches(locText: String, preferredLocations: List<String>): Boolean {
        if (locText.isBlank()) return false
        val low = locText.lowercase(Locale.US)
        val indiaTokens = preferredLocations
            .map { it.lowercase(Locale.US) }
            .filter { it !in setOf("remote", "hybrid") }
            .toSet() + setOf(
            "india", "bengaluru", "bangalore", "hyderabad", "pune", "chennai",
            "mumbai", "gurgaon", "gurugram", "noida", "greater noida", "new delhi", "delhi", "ncr"
        )
        if (indiaTokens.any { it in low }) return true
        return "remote" in low && !foreignRemoteHints.containsMatchIn(low)
    }

    fun titleIsCandidate(title: String, preferences: JobPreferences): Boolean {
        if (title.isBlank() || nonEngineeringTitle.containsMatchIn(title)) return false
        val excluded = (preferences.excludedTitleKeywords + preferences.excludedSkills).distinct()
        if (excluded.any { kw -> kw.isNotBlank() && boundaryRegex(kw).containsMatchIn(title) }) return false
        return backendRoleHint.containsMatchIn(title)
    }

    private fun isWithinDays(posted: Instant, now: Instant, maxAgeDays: Int): Boolean =
        Duration.between(posted, now) <= Duration.ofDays(maxAgeDays.toLong())

    private fun getText(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .build()
        return okHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
    }

    suspend fun fetchPageTextForUrl(url: String): Pair<String, String> = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "text/html,application/xhtml+xml")
            .build()
        val html = okHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
        val doc = Jsoup.parse(html, url)
        doc.select("script,style,noscript,svg,footer,nav").remove()
        val title = doc.title().trim()
        val body = doc.body().text().replace(Regex("\\s+"), " ").trim()
        title to body
    }

    companion object {
        fun stripHtml(raw: String): String {
            if (raw.isBlank()) return ""
            return Jsoup.parse(raw).text().replace(Regex("\\s+"), " ").trim()
        }

        fun boundaryRegex(keyword: String): Regex {
            val norm = Regex.escape(keyword.trim().lowercase(Locale.US))
                .replace("\\.", "\\.?")
                .replace("\\-", "[-\\s]?")
                .replace("\\ ", "[-\\s]?")
            return Regex("(?<![a-z0-9])$norm(?![a-z0-9])", RegexOption.IGNORE_CASE)
        }

        fun hostLabel(url: String): String =
            runCatching { URI(url).host?.removePrefix("www.") }.getOrNull().orEmpty()
    }
}

internal fun com.google.gson.JsonElement.asJsonObjectOrNull(): JsonObject? =
    if (isJsonObject) asJsonObject else null
internal fun JsonObject.optObject(key: String): JsonObject? =
    get(key)?.takeIf { it.isJsonObject }?.asJsonObject
internal fun JsonObject.optArray(key: String): JsonArray =
    get(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: JsonArray()
internal fun JsonObject.optString(key: String): String =
    get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString.orEmpty()
internal fun JsonObject.optLong(key: String): Long? =
    get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.runCatching { asLong }?.getOrNull()
