package com.jobapplier.core.network

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jobapplier.core.model.CareerSiteCandidate
import com.jobapplier.core.model.ScreeningAnswer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Direct REST client for Google Gemini `generateContent` API using the user's own
 * locally encrypted API key. Supports structured JSON output, exponential backoff,
 * and automatic model fallback across 429/5xx/404 responses.
 */
class GeminiClient(
    private val okHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val gson = Gson()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val transientCodes = setOf(429, 500, 502, 503, 504)

    data class GeminiMatchOutput(
        val match_score: Int = 0,
        val requires_excluded_stack: Boolean = false,
        val excluded_stack_found: List<String> = emptyList(),
        val matching_skills: List<String> = emptyList(),
        val missing_skills: List<String> = emptyList(),
        val reasoning: String = "",
        val suggested_pitch: String = "",
        val salary_extracted: String = "",
        val usedModel: String = ""
    )

    suspend fun evaluateJobJson(
        apiKey: String,
        models: List<String>,
        systemPrompt: String,
        userPrompt: String
    ): GeminiMatchOutput = withContext(Dispatchers.IO) {
        val schema = mapOf(
            "type" to "OBJECT",
            "properties" to mapOf(
                "match_score" to mapOf("type" to "INTEGER"),
                "requires_excluded_stack" to mapOf("type" to "BOOLEAN"),
                "excluded_stack_found" to mapOf("type" to "ARRAY", "items" to mapOf("type" to "STRING")),
                "matching_skills" to mapOf("type" to "ARRAY", "items" to mapOf("type" to "STRING")),
                "missing_skills" to mapOf("type" to "ARRAY", "items" to mapOf("type" to "STRING")),
                "reasoning" to mapOf("type" to "STRING"),
                "suggested_pitch" to mapOf("type" to "STRING"),
                "salary_extracted" to mapOf("type" to "STRING")
            ),
            "required" to listOf("match_score", "requires_excluded_stack", "reasoning")
        )
        val (text, usedModel) = generateWithFallback(apiKey, models, systemPrompt, userPrompt, schema)
        val parsed = gson.fromJson(text, GeminiMatchOutput::class.java)
            ?: throw IllegalStateException("Could not parse Gemini match JSON")
        parsed.copy(
            match_score = parsed.match_score.coerceIn(0, 100),
            usedModel = usedModel
        )
    }

    suspend fun draftScreeningAnswers(
        apiKey: String,
        models: List<String>,
        prompt: String
    ): List<ScreeningAnswer> = withContext(Dispatchers.IO) {
        val schema = mapOf(
            "type" to "OBJECT",
            "properties" to mapOf(
                "items" to mapOf(
                    "type" to "ARRAY",
                    "items" to mapOf(
                        "type" to "OBJECT",
                        "properties" to mapOf(
                            "question" to mapOf("type" to "STRING"),
                            "answer" to mapOf("type" to "STRING")
                        ),
                        "required" to listOf("question", "answer")
                    )
                )
            ),
            "required" to listOf("items")
        )
        val (text, _) = generateWithFallback(
            apiKey = apiKey,
            models = models,
            systemPrompt = "Answer truthfully using ONLY facts provided by the candidate. Never invent numbers.",
            userPrompt = prompt,
            responseSchema = schema
        )
        val arr = JsonParser.parseString(text).asJsonObjectOrNull()?.optArray("items") ?: return@withContext emptyList()
        arr.mapNotNull { el ->
            val o = el.asJsonObjectOrNull() ?: return@mapNotNull null
            val q = o.optString("question").trim()
            val a = o.optString("answer").trim()
            if (q.isNotEmpty() && a.isNotEmpty()) ScreeningAnswer(q, a) else null
        }
    }

    suspend fun suggestCareerBoardCandidates(
        apiKey: String,
        models: List<String>,
        companyName: String
    ): List<CareerSiteCandidate> = withContext(Dispatchers.IO) {
        val schema = mapOf(
            "type" to "OBJECT",
            "properties" to mapOf(
                "candidates" to mapOf(
                    "type" to "ARRAY",
                    "items" to mapOf(
                        "type" to "OBJECT",
                        "properties" to mapOf(
                            "ats" to mapOf("type" to "STRING"),
                            "slug" to mapOf("type" to "STRING"),
                            "career_url" to mapOf("type" to "STRING")
                        ),
                        "required" to listOf("ats", "slug")
                    )
                )
            ),
            "required" to listOf("candidates")
        )
        val systemPrompt =
            "You map company names to their public ATS career board identifiers. " +
                "Supported ats values ONLY: greenhouse, lever, ashby, smartrecruiters, workday. " +
                "For greenhouse/lever/ashby/smartrecruiters, slug is the board token/company slug only. " +
                "For workday, slug MUST use format 'https://<host>.myworkdayjobs.com|<tenant>|<site>' " +
                "(for example 'https://barclays.wd3.myworkdayjobs.com|barclays|External_Career_Site'). " +
                "Return up to 6 best candidates ordered from most likely to least likely. Do not invent non-ATS URLs."
        val userPrompt = "Company: ${companyName.trim()}"
        val (text, _) = generateWithFallback(
            apiKey = apiKey,
            models = models,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            responseSchema = schema
        )
        val supported = setOf("greenhouse", "lever", "ashby", "smartrecruiters", "workday")
        val arr = runCatching { JsonParser.parseString(text) }.getOrNull()
            ?.asJsonObjectOrNull()?.optArray("candidates") ?: return@withContext emptyList()
        arr.mapNotNull { el ->
            val o = el.asJsonObjectOrNull() ?: return@mapNotNull null
            val ats = o.optString("ats").trim().lowercase()
            val slug = o.optString("slug").trim()
            val careerUrl = o.optString("career_url").trim()
            if (ats in supported && slug.isNotEmpty()) {
                CareerSiteCandidate(ats = ats, slug = slug, careerUrl = careerUrl)
            } else {
                null
            }
        }
    }

    data class GeminiErrorDetails(
        val message: String,
        val retryDelayMs: Long?,
        val skipRetry: Boolean
    )

    companion object {
        val DEFAULT_MODELS = listOf("gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-3-flash")
        private val NO_TEMP_MODEL_REGEX = Regex("^gemini-(?:3\\.[6-9]|[4-9]|[1-9]\\d)(?:[.-]|$)", RegexOption.IGNORE_CASE)
        private val RETRY_IN_REGEX = Regex("retry\\s+in\\s+(\\d+(?:\\.\\d+)?)\\s*s", RegexOption.IGNORE_CASE)
        private val RETRY_DELAY_SEC_REGEX = Regex("^(\\d+(?:\\.\\d+)?)s$", RegexOption.IGNORE_CASE)

        fun supportsTemperature(model: String): Boolean =
            !NO_TEMP_MODEL_REGEX.containsMatchIn(model.trim())

        fun parseErrorDetails(
            rawBody: String,
            retryAfterHeader: String? = null,
            apiKey: String = ""
        ): GeminiErrorDetails {
            var message = ""
            var retryDelayMs: Long? = retryAfterHeader?.trim()?.toDoubleOrNull()?.let { (it * 1000).toLong() }
            if (rawBody.isNotBlank()) {
                val root = runCatching { JsonParser.parseString(rawBody) }.getOrNull()?.asJsonObjectOrNull()
                val err = root?.optObject("error")
                if (err != null) {
                    message = err.optString("message").trim()
                    if (retryDelayMs == null) {
                        for (detail in err.optArray("details")) {
                            val delayRaw = detail.asJsonObjectOrNull()?.optString("retryDelay").orEmpty().trim()
                            val secs = RETRY_DELAY_SEC_REGEX.find(delayRaw)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                            if (secs != null) {
                                retryDelayMs = (secs * 1000).toLong()
                                break
                            }
                        }
                    }
                }
            }
            if (retryDelayMs == null && message.isNotBlank()) {
                val secs = RETRY_IN_REGEX.find(message)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                if (secs != null) retryDelayMs = (secs * 1000).toLong()
            }
            if (apiKey.isNotBlank() && message.contains(apiKey)) {
                message = message.replace(apiKey, "***")
            }
            val normalized = message.replace(Regex("\\s+"), " ").trim()
            val low = normalized.lowercase()
            val skipRetry = "limit: 0" in low ||
                "per day" in low ||
                "perday" in low ||
                "billing" in low ||
                "quota exceeded" in low && retryDelayMs == null ||
                "daily" in low
            val compact = if (normalized.length > 180) normalized.take(177) + "…" else normalized
            return GeminiErrorDetails(
                message = compact,
                retryDelayMs = retryDelayMs,
                skipRetry = skipRetry
            )
        }
    }

    suspend fun listGenerateContentModels(apiKey: String): List<String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        require(cleanKey.isNotEmpty()) { "Gemini API key is not set. Add it in Settings." }
        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models")
            .header("x-goog-api-key", cleanKey)
            .get()
            .build()
        okHttp.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val details = parseErrorDetails(raw, resp.header("Retry-After"), cleanKey)
                val suffix = if (details.message.isNotBlank()) ": ${details.message}" else ""
                throw IllegalStateException("Could not list Gemini models (HTTP ${resp.code})$suffix")
            }
            val root = runCatching { JsonParser.parseString(raw) }.getOrNull()?.asJsonObjectOrNull()
                ?: return@use emptyList()
            root.optArray("models").mapNotNull { el ->
                val obj = el.asJsonObjectOrNull() ?: return@mapNotNull null
                val name = obj.optString("name").removePrefix("models/").trim()
                if (!name.startsWith("gemini-")) return@mapNotNull null
                val methods = obj.optArray("supportedGenerationMethods")
                    .mapNotNull { it.takeIf { m -> m.isJsonPrimitive }?.asString }
                if ("generateContent" in methods) name else null
            }.distinct().sortedWith(
                compareByDescending<String> { "flash-lite" in it }
                    .thenByDescending { "flash" in it }
                    .thenByDescending { it }
            )
        }
    }

    private suspend fun generateWithFallback(
        apiKey: String,
        models: List<String>,
        systemPrompt: String,
        userPrompt: String,
        responseSchema: Map<String, Any>
    ): Pair<String, String> {
        val cleanKey = apiKey.trim()
        require(cleanKey.isNotEmpty()) { "Gemini API key is not set. Add it in Settings." }
        val candidates = models.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .ifEmpty { DEFAULT_MODELS }

        var lastError: Throwable? = null
        for (model in candidates) {
            var attempt = 0
            while (attempt < 2) {
                try {
                    val genConfig = mutableMapOf<String, Any>(
                        "responseMimeType" to "application/json",
                        "responseSchema" to responseSchema
                    )
                    if (supportsTemperature(model)) {
                        genConfig["temperature"] = 0.1
                    }
                    val bodyObj = mapOf(
                        "systemInstruction" to mapOf(
                            "parts" to listOf(mapOf("text" to systemPrompt))
                        ),
                        "contents" to listOf(
                            mapOf("parts" to listOf(mapOf("text" to userPrompt)))
                        ),
                        "generationConfig" to genConfig
                    )
                    val req = Request.Builder()
                        .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                        .header("x-goog-api-key", cleanKey)
                        .post(gson.toJson(bodyObj).toRequestBody(jsonMedia))
                        .build()
                    var shouldRetryAfterMs: Long? = null
                    var stopModel = false
                    okHttp.newCall(req).execute().use { resp ->
                        val raw = resp.body?.string().orEmpty()
                        if (resp.code == 404) {
                            val details = parseErrorDetails(raw, resp.header("Retry-After"), cleanKey)
                            val detailText = details.message.ifBlank { "not available" }
                            lastError = IllegalStateException("$model (HTTP 404): $detailText")
                            stopModel = true
                            return@use
                        }
                        if (resp.code in transientCodes) {
                            val details = parseErrorDetails(raw, resp.header("Retry-After"), cleanKey)
                            val detailText = details.message.ifBlank { "temporary error" }
                            lastError = IllegalStateException("$model (HTTP ${resp.code}): $detailText")
                            if (attempt == 0 && !details.skipRetry) {
                                shouldRetryAfterMs = (details.retryDelayMs ?: 1500L).coerceIn(1000L, 6000L)
                            } else {
                                stopModel = true
                            }
                            return@use
                        }
                        if (!resp.isSuccessful) {
                            val details = parseErrorDetails(raw, resp.header("Retry-After"), cleanKey)
                            val detailText = details.message.ifBlank { "request failed" }
                            throw IllegalStateException("Gemini $model failed (HTTP ${resp.code}): $detailText")
                        }
                        val text = extractCandidateText(raw)
                        if (text.isBlank()) {
                            lastError = IllegalStateException("Gemini returned empty text for $model")
                            if (attempt == 0) shouldRetryAfterMs = 1000L else stopModel = true
                            return@use
                        }
                        return text to model
                    }
                    if (stopModel) break
                    val waitMs = shouldRetryAfterMs
                    if (waitMs != null) {
                        delay(waitMs)
                    }
                } catch (io: IOException) {
                    lastError = io
                    if (attempt == 0) delay(1200L)
                }
                attempt++
            }
        }
        throw IllegalStateException("Gemini unavailable across (${candidates.joinToString()}): ${lastError?.message ?: "unknown"}")
    }

    private fun extractCandidateText(rawJson: String): String {
        val root = runCatching { JsonParser.parseString(rawJson) }.getOrNull()?.asJsonObjectOrNull() ?: return ""
        val firstCandidate = root.optArray("candidates").firstOrNull()?.asJsonObjectOrNull() ?: return ""
        val firstPart = firstCandidate.optObject("content")?.optArray("parts")?.firstOrNull()?.asJsonObjectOrNull()
        return firstPart?.optString("text").orEmpty().trim()
    }
}
