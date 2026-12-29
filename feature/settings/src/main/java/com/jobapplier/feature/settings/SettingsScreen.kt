package com.jobapplier.feature.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.WorkOutline
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.jobapplier.core.data.JsonProfileCodec
import com.jobapplier.core.model.AppSettings
import com.jobapplier.core.model.CandidateProfile
import com.jobapplier.core.model.JobPreferences
import com.jobapplier.core.model.SyncMode
import com.jobapplier.core.model.ThemeMode
import com.jobapplier.core.ui.CollapsibleGlassSection
import com.jobapplier.core.ui.performClickHaptic
import com.jobapplier.core.ui.statusSuccessColor

@Composable
fun SettingsScreen(
    settings: AppSettings,
    hasGeminiKey: Boolean,
    careerSiteCount: Int,
    onSaveGeminiKey: (String) -> Unit,
    onClearGeminiKey: () -> Unit,
    onSaveModels: (String, String) -> Unit,
    onCheckAvailableModels: ((Result<List<String>>) -> Unit) -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetSyncMode: (SyncMode) -> Unit,
    onSetSyncIntervalHours: (Int) -> Unit,
    onSaveProfileJson: (String) -> Unit,
    onSaveResumeText: (String) -> Unit,
    onImportResumeUri: (Uri, (Result<String>) -> Unit) -> Unit,
    onSavePreferences: (JobPreferences) -> Unit,
    onImportCareerSitesJson: (String) -> Unit,
    onImportPreferencesJson: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current

    // Gemini key & model state
    var apiKeyInput by remember { mutableStateOf("") }
    var primaryModel by remember(settings.geminiModel) { mutableStateOf(settings.geminiModel) }
    var fallbackModels by remember(settings.geminiFallbackModels) { mutableStateOf(settings.geminiFallbackModels) }
    var checkingModels by remember { mutableStateOf(false) }
    var availableModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelsCheckError by remember { mutableStateOf<String?>(null) }

    // Structured profile fields (parsed from profile.json; JSON file import still supported!)
    val parsedProfile = remember(settings.profileJson) { JsonProfileCodec.parseProfile(settings.profileJson) }
    var fullName by remember(parsedProfile) { mutableStateOf(parsedProfile.fullName) }
    var email by remember(parsedProfile) { mutableStateOf(parsedProfile.email) }
    var phone by remember(parsedProfile) { mutableStateOf(parsedProfile.phone) }
    var location by remember(parsedProfile) { mutableStateOf(parsedProfile.location) }
    var experienceYears by remember(parsedProfile) { mutableStateOf(parsedProfile.experienceYears) }
    var currentCtc by remember(parsedProfile) { mutableStateOf(parsedProfile.currentCtc) }
    var expectedCtc by remember(parsedProfile) { mutableStateOf(parsedProfile.expectedCtc) }
    var noticePeriod by remember(parsedProfile) { mutableStateOf(parsedProfile.noticePeriod) }
    var linkedinUrl by remember(parsedProfile) { mutableStateOf(parsedProfile.linkedinUrl) }
    var githubUrl by remember(parsedProfile) { mutableStateOf(parsedProfile.githubUrl) }
    var portfolioUrl by remember(parsedProfile) { mutableStateOf(parsedProfile.portfolioUrl) }
    var primarySkills by remember(parsedProfile) { mutableStateOf(parsedProfile.primarySkills.joinToString(", ")) }

    // Resume draft
    var resumeDraft by remember(settings.resumeText) { mutableStateOf(settings.resumeText) }

    // Structured preferences & exclusion rules
    var targetTitles by remember(settings.preferences.targetJobTitles) {
        mutableStateOf(settings.preferences.targetJobTitles.joinToString(", "))
    }
    var preferredLocations by remember(settings.preferences.preferredLocations) {
        mutableStateOf(settings.preferences.preferredLocations.joinToString(", "))
    }
    var excludedTitles by remember(settings.preferences.excludedTitleKeywords) {
        mutableStateOf(settings.preferences.excludedTitleKeywords.joinToString(", "))
    }
    var excludedSkills by remember(settings.preferences.excludedSkills) {
        mutableStateOf(settings.preferences.excludedSkills.joinToString(", "))
    }
    var blacklisted by remember(settings.preferences.blacklistedCompanies) {
        mutableStateOf(settings.preferences.blacklistedCompanies.joinToString(", "))
    }
    var minScore by remember(settings.preferences.minGeminiMatchScore) {
        mutableStateOf(settings.preferences.minGeminiMatchScore.toString())
    }
    var maxAge by remember(settings.preferences.maxJobAgeDays) {
        mutableStateOf(settings.preferences.maxJobAgeDays.toString())
    }

    val readUriText: (Uri) -> String? = { uri ->
        runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                it.readText().removePrefix("\uFEFF")
            }
        }.getOrNull()
    }

    val profilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val raw = uri?.let(readUriText) ?: return@rememberLauncherForActivityResult
        runCatching { JsonProfileCodec.parseProfileStrict(raw) }
            .onSuccess { imported ->
                onSaveProfileJson(raw)
                fullName = imported.fullName
                email = imported.email
                phone = imported.phone
                location = imported.location
                experienceYears = imported.experienceYears
                currentCtc = imported.currentCtc
                expectedCtc = imported.expectedCtc
                noticePeriod = imported.noticePeriod
                linkedinUrl = imported.linkedinUrl
                githubUrl = imported.githubUrl
                portfolioUrl = imported.portfolioUrl
                primarySkills = imported.primarySkills.joinToString(", ")
                Toast.makeText(context, "Profile fields populated from JSON", Toast.LENGTH_SHORT).show()
            }
            .onFailure { ex ->
                Toast.makeText(context, ex.message ?: "Invalid profile.json", Toast.LENGTH_LONG).show()
            }
    }
    val prefsPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val raw = uri?.let(readUriText) ?: return@rememberLauncherForActivityResult
        runCatching { JsonProfileCodec.parsePreferences(raw, settings.preferences) }
            .onSuccess { parsed ->
                targetTitles = parsed.targetJobTitles.joinToString(", ")
                preferredLocations = parsed.preferredLocations.joinToString(", ")
                excludedTitles = parsed.excludedTitleKeywords.joinToString(", ")
                excludedSkills = parsed.excludedSkills.joinToString(", ")
                blacklisted = parsed.blacklistedCompanies.joinToString(", ")
                minScore = parsed.minGeminiMatchScore.toString()
                maxAge = parsed.maxJobAgeDays.toString()
                onSavePreferences(parsed)
                Toast.makeText(context, "Preference fields populated from JSON", Toast.LENGTH_SHORT).show()
            }
            .onFailure { ex ->
                Toast.makeText(context, ex.message ?: "Invalid preferences.json", Toast.LENGTH_LONG).show()
            }
    }
    val sitesPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val raw = uri?.let(readUriText) ?: return@rememberLauncherForActivityResult
        onImportCareerSitesJson(raw)
        Toast.makeText(context, "Importing career sites…", Toast.LENGTH_SHORT).show()
    }
    val resumePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            onImportResumeUri(uri) { res ->
                res.onSuccess { text ->
                    resumeDraft = text
                    Toast.makeText(context, "Resume parsed & saved (${text.length} chars)", Toast.LENGTH_SHORT).show()
                }.onFailure { ex ->
                    Toast.makeText(context, ex.message ?: "Could not extract resume text", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Auto-sync runs either way; notifications show when granted */ }

    fun splitCsv(raw: String): List<String> =
        raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold)
                Text(
                    "Sections are minimized by default to prevent accidental edits. Tap any section to edit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Gemini API Key & Models (collapsed by default)
        item {
            CollapsibleGlassSection(
                title = "Gemini API Key & Models",
                summary = if (hasGeminiKey) "Key saved • ${settings.geminiModel}" else "Not set • Required for AI scoring",
                icon = Icons.Rounded.Key,
                emphasized = true,
                actionLabel = "Edit"
            ) {
                Text(
                    text = if (hasGeminiKey) "Key saved locally in Android Keystore (AES-256-GCM)."
                    else "Required for AI fit scoring & screening answers. Stored locally only, always hidden.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (hasGeminiKey) statusSuccessColor() else MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    label = { Text(if (hasGeminiKey) "Replace Gemini API Key" else "Paste Gemini API Key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            performClickHaptic(view, confirm = true)
                            onSaveGeminiKey(apiKeyInput.trim())
                            apiKeyInput = ""
                            Toast.makeText(context, "Gemini key encrypted & saved", Toast.LENGTH_SHORT).show()
                        },
                        enabled = apiKeyInput.trim().isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) { Text("Save Key") }
                    if (hasGeminiKey) {
                        OutlinedButton(onClick = onClearGeminiKey) { Text("Clear") }
                    }
                }
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
                    }
                }) { Text("Get free key at Google AI Studio") }
                OutlinedTextField(
                    value = primaryModel,
                    onValueChange = { primaryModel = it },
                    label = { Text("Primary Gemini Model") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = fallbackModels,
                    onValueChange = { fallbackModels = it },
                    label = { Text("Fallback Models (comma-separated)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        onSaveModels(primaryModel, fallbackModels)
                        Toast.makeText(context, "Models updated", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Save Model Config") }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(
                        onClick = {
                            performClickHaptic(view)
                            checkingModels = true
                            modelsCheckError = null
                            onCheckAvailableModels { result ->
                                checkingModels = false
                                result.onSuccess { list ->
                                    availableModels = list
                                    if (list.isEmpty()) {
                                        modelsCheckError = "No generateContent models returned for this key."
                                    }
                                }.onFailure { ex ->
                                    availableModels = emptyList()
                                    modelsCheckError = ex.message ?: "Could not check models"
                                }
                            }
                        },
                        enabled = hasGeminiKey && !checkingModels
                    ) { Text(if (checkingModels) "Checking…" else "Check Models") }
                    TextButton(
                        onClick = {
                            primaryModel = AppSettings.DEFAULT_GEMINI_MODEL
                            fallbackModels = AppSettings.DEFAULT_GEMINI_FALLBACK_MODELS
                            onSaveModels(primaryModel, fallbackModels)
                            Toast.makeText(context, "Reset to default models", Toast.LENGTH_SHORT).show()
                        }
                    ) { Text("Reset Defaults") }
                }
                modelsCheckError?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (availableModels.isNotEmpty()) {
                    Text(
                        text = "Tap a model to use as Primary:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        availableModels.take(10).forEach { modelId ->
                            FilterChip(
                                selected = primaryModel.trim() == modelId,
                                onClick = {
                                    primaryModel = modelId
                                    onSaveModels(primaryModel, fallbackModels)
                                    Toast.makeText(context, "Primary set to $modelId", Toast.LENGTH_SHORT).show()
                                },
                                label = { Text(modelId) }
                            )
                        }
                    }
                }
            }
        }

        // Candidate Profile — structured form fields + optional JSON import
        item {
            CollapsibleGlassSection(
                title = "Candidate Profile",
                summary = parsedProfile.summaryLine(),
                icon = Icons.Rounded.Person,
                actionLabel = "Edit"
            ) {
                OutlinedButton(
                    onClick = { profilePicker.launch(arrayOf("application/json", "text/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import profile.json (optional)")
                }
                OutlinedTextField(value = fullName, onValueChange = { fullName = it }, label = { Text("Full Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.weight(1f))
                    OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text("Phone") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(value = location, onValueChange = { location = it }, label = { Text("Location") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = experienceYears, onValueChange = { experienceYears = it }, label = { Text("Experience (yrs)") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(value = currentCtc, onValueChange = { currentCtc = it }, label = { Text("Current CTC") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = expectedCtc, onValueChange = { expectedCtc = it }, label = { Text("Expected CTC") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = noticePeriod, onValueChange = { noticePeriod = it }, label = { Text("Notice Period") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = linkedinUrl, onValueChange = { linkedinUrl = it }, label = { Text("LinkedIn URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = githubUrl, onValueChange = { githubUrl = it }, label = { Text("GitHub URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = portfolioUrl, onValueChange = { portfolioUrl = it }, label = { Text("Portfolio URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = primarySkills,
                    onValueChange = { primarySkills = it },
                    label = { Text("Primary Skills (comma-separated)") },
                    minLines = 2,
                    maxLines = 4,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val updated = CandidateProfile(
                            fullName = fullName,
                            email = email,
                            phone = phone,
                            location = location,
                            experienceYears = experienceYears,
                            currentCtc = currentCtc,
                            expectedCtc = expectedCtc,
                            noticePeriod = noticePeriod,
                            linkedinUrl = linkedinUrl,
                            githubUrl = githubUrl,
                            portfolioUrl = portfolioUrl,
                            primarySkills = splitCsv(primarySkills)
                        )
                        onSaveProfileJson(updated.toJsonString())
                        Toast.makeText(context, "Profile saved", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Save Profile") }
            }
        }

        // Resume — concise summary + collapsed text editor + file import
        item {
            val resumeSummary = when {
                settings.resumeFileName.isNotBlank() -> "${settings.resumeFileName} • ${settings.resumeText.length} chars"
                settings.resumeText.isNotBlank() -> "${settings.resumeText.length} chars saved"
                else -> "No resume uploaded yet"
            }
            CollapsibleGlassSection(
                title = "Resume",
                summary = resumeSummary,
                icon = Icons.Rounded.Description,
                actionLabel = "Manage"
            ) {
                OutlinedButton(
                    onClick = { resumePicker.launch(arrayOf("application/pdf", "text/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import PDF / TXT Resume")
                }
                OutlinedTextField(
                    value = resumeDraft,
                    onValueChange = { resumeDraft = it },
                    label = { Text("Extracted resume text (used by Gemini)") },
                    minLines = 4,
                    maxLines = 8,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        onSaveResumeText(resumeDraft)
                        Toast.makeText(context, "Resume text saved", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Save Resume Text") }
            }
        }

        // Match Rules & Exclusions — structured form fields + optional JSON import
        item {
            val rulesSummary = "Min ${settings.preferences.minGeminiMatchScore}% • ${settings.preferences.maxJobAgeDays}d max • ${settings.preferences.excludedSkills.size} excluded skills"
            CollapsibleGlassSection(
                title = "Match Rules & Exclusions",
                summary = rulesSummary,
                icon = Icons.Rounded.FilterList,
                actionLabel = "Edit"
            ) {
                OutlinedButton(
                    onClick = { prefsPicker.launch(arrayOf("application/json", "text/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import preferences.json (optional)")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = minScore,
                        onValueChange = { minScore = it.filter(Char::isDigit) },
                        label = { Text("Min Score (%)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = maxAge,
                        onValueChange = { maxAge = it.filter(Char::isDigit) },
                        label = { Text("Max Age (days)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = targetTitles,
                    onValueChange = { targetTitles = it },
                    label = { Text("Target Job Titles (comma-separated)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = preferredLocations,
                    onValueChange = { preferredLocations = it },
                    label = { Text("Preferred Locations (comma-separated)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = excludedTitles,
                    onValueChange = { excludedTitles = it },
                    label = { Text("Excluded Title Keywords (comma-separated)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = excludedSkills,
                    onValueChange = { excludedSkills = it },
                    label = { Text("Excluded Skills (comma-separated)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = blacklisted,
                    onValueChange = { blacklisted = it },
                    label = { Text("Blacklisted Companies (comma-separated)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val updated = settings.preferences.copy(
                            targetJobTitles = splitCsv(targetTitles),
                            preferredLocations = splitCsv(preferredLocations),
                            excludedTitleKeywords = splitCsv(excludedTitles),
                            excludedSkills = splitCsv(excludedSkills),
                            blacklistedCompanies = splitCsv(blacklisted),
                            minGeminiMatchScore = (minScore.toIntOrNull() ?: 75).coerceIn(0, 100),
                            maxJobAgeDays = (maxAge.toIntOrNull() ?: 7).coerceIn(1, 30)
                        )
                        onSavePreferences(updated)
                        Toast.makeText(context, "Rules saved", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Save Rules") }
            }
        }

        // Sync Mode (collapsed by default)
        item {
            val syncSummary = if (settings.syncMode == SyncMode.AUTO) {
                "Auto every ${settings.syncIntervalHours}h (rotating slots 1–4)"
            } else {
                "Manual sync only"
            }
            CollapsibleGlassSection(
                title = "Sync Mode",
                summary = syncSummary,
                icon = Icons.Rounded.Sync,
                actionLabel = "Change"
            ) {
                Text(
                    text = if (settings.syncMode == SyncMode.AUTO) {
                        "Auto-sync runs on Wi-Fi/mobile data every ${settings.syncIntervalHours}h, rotating through slots 1–4 and notifying you of new matches."
                    } else {
                        "Manual sync only. Switch to Auto to check public ATS boards automatically in the background."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SyncMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.syncMode == mode,
                            onClick = {
                                performClickHaptic(view)
                                onSetSyncMode(mode)
                                if (mode == SyncMode.AUTO && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.POST_NOTIFICATIONS
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (!granted) {
                                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }
                            },
                            label = { Text(mode.label) }
                        )
                    }
                }
                if (settings.syncMode == SyncMode.AUTO) {
                    Text(
                        text = "Interval",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(4, 6, 12, 24).forEach { hrs ->
                            FilterChip(
                                selected = settings.syncIntervalHours == hrs,
                                onClick = { onSetSyncIntervalHours(hrs) },
                                label = { Text("${hrs}h") }
                            )
                        }
                    }
                }
            }
        }

        // Appearance (collapsed by default)
        item {
            CollapsibleGlassSection(
                title = "Appearance",
                summary = "${settings.themeMode.label} theme",
                icon = Icons.Rounded.Palette,
                actionLabel = "Change"
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = {
                                performClickHaptic(view)
                                onSetThemeMode(mode)
                            },
                            label = { Text(mode.label) }
                        )
                    }
                }
            }
        }

        // Career Boards (collapsed by default)
        item {
            CollapsibleGlassSection(
                title = "Career Boards",
                summary = "$careerSiteCount public ATS feeds across 4 slots",
                icon = Icons.Rounded.WorkOutline,
                actionLabel = "Manage"
            ) {
                Text(
                    text = "Pre-wired for Greenhouse, Lever, Ashby, SmartRecruiters & Workday across 4 balanced slots.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = { sitesPicker.launch(arrayOf("application/json", "text/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import career_sites.json")
                }
            }
        }
    }
}
