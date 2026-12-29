package com.jobapplier.feature.docs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.jobapplier.core.data.CoverLetterGenerator
import com.jobapplier.core.data.JsonProfileCodec
import com.jobapplier.core.model.AppSettings
import com.jobapplier.core.model.CoverLetterRecord
import com.jobapplier.core.model.CoverLetterTemplate
import com.jobapplier.core.model.CoverLetterValues
import com.jobapplier.core.ui.CollapsibleGlassSection
import com.jobapplier.core.ui.GlassCard
import com.jobapplier.core.ui.performClickHaptic
import com.jobapplier.core.ui.statusSuccessColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class CoverLetterPrefill(
    val companyName: String,
    val position: String,
    val companyAddress: String = ""
)

@Composable
fun DocsScreen(
    settings: AppSettings,
    coverLetters: List<CoverLetterRecord>,
    isGenerating: Boolean,
    lastGenerated: CoverLetterRecord?,
    prefill: CoverLetterPrefill?,
    onPrefillConsumed: () -> Unit,
    onClearLastGenerated: () -> Unit,
    onGenerateCoverLetter: (CoverLetterValues, CoverLetterTemplate) -> Unit,
    onSaveTemplateJson: (String) -> Unit,
    onDeleteCoverLetter: (CoverLetterRecord) -> Unit,
    onImportResumeUri: (Uri, (Result<String>) -> Unit) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    var activeSection by remember { mutableIntStateOf(0) } // 0 = Cover Letters, 1 = Resume

    // Cover letter runtime form fields
    var companyName by remember { mutableStateOf("") }
    var position by remember { mutableStateOf("") }
    var hiringManager by remember { mutableStateOf("Hiring Manager") }
    var companyAddress by remember { mutableStateOf("") }

    // Parsed profile & template state
    val profile = remember(settings.profileJson) { JsonProfileCodec.parseProfile(settings.profileJson) }
    val savedTemplate = remember(settings.coverLetterTemplateJson, profile) {
        JsonProfileCodec.parseCoverLetterTemplate(settings.coverLetterTemplateJson).mergedWithProfile(profile)
    }

    var senderName by remember(savedTemplate.senderName) { mutableStateOf(savedTemplate.senderName) }
    var senderLocation by remember(savedTemplate.senderLocation) { mutableStateOf(savedTemplate.senderLocation) }
    var senderPhone by remember(savedTemplate.senderPhone) { mutableStateOf(savedTemplate.senderPhone) }
    var senderEmail by remember(savedTemplate.senderEmail) { mutableStateOf(savedTemplate.senderEmail) }
    var senderLinkedin by remember(savedTemplate.senderLinkedin) { mutableStateOf(savedTemplate.senderLinkedin) }
    var senderGithub by remember(savedTemplate.senderGithub) { mutableStateOf(savedTemplate.senderGithub) }
    var signoff by remember(savedTemplate.signoff) { mutableStateOf(savedTemplate.signoff) }
    val paragraphs = remember(savedTemplate.paragraphs) {
        mutableStateListOf<String>().apply { addAll(savedTemplate.paragraphs) }
    }

    // Preview dialog state
    var previewPdfTitle by remember { mutableStateOf<String?>(null) }
    var previewPdfUri by remember { mutableStateOf<Uri?>(null) }
    var previewTextTitle by remember { mutableStateOf<String?>(null) }
    var previewTextBody by remember { mutableStateOf<String?>(null) }
    var lastAutoPreviewedId by rememberSaveable { mutableStateOf<Long?>(null) }

    LaunchedEffect(lastGenerated?.id) {
        if (lastGenerated != null && lastGenerated.id != lastAutoPreviewedId) {
            lastAutoPreviewedId = lastGenerated.id
            previewPdfTitle = lastGenerated.fileName
            previewPdfUri = Uri.parse(lastGenerated.contentUri)
        }
    }

    LaunchedEffect(prefill) {
        if (prefill != null) {
            activeSection = 0
            companyName = prefill.companyName
            position = prefill.position
            if (prefill.companyAddress.isNotBlank()) companyAddress = prefill.companyAddress
            onPrefillConsumed()
        }
    }

    val readUriText: (Uri) -> String? = { uri ->
        runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                it.readText().removePrefix("\uFEFF")
            }
        }.getOrNull()
    }

    val valuesJsonPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val raw = uri?.let(readUriText) ?: return@rememberLauncherForActivityResult
        runCatching { JsonProfileCodec.parseCoverLetterValues(raw) }
            .onSuccess { v ->
                companyName = v.companyName
                hiringManager = v.hiringManager
                companyAddress = v.companyAddress
                position = v.position
                Toast.makeText(context, "Cover letter values loaded", Toast.LENGTH_SHORT).show()
            }
            .onFailure { ex ->
                Toast.makeText(context, ex.message ?: "Invalid values JSON", Toast.LENGTH_LONG).show()
            }
    }

    val templateJsonPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val raw = uri?.let(readUriText) ?: return@rememberLauncherForActivityResult
        runCatching { JsonProfileCodec.parseCoverLetterTemplate(raw) }
            .onSuccess { t ->
                val encoded = JsonProfileCodec.encodeCoverLetterTemplate(t)
                onSaveTemplateJson(encoded)
                senderName = t.senderName
                senderLocation = t.senderLocation
                senderPhone = t.senderPhone
                senderEmail = t.senderEmail
                senderLinkedin = t.senderLinkedin
                senderGithub = t.senderGithub
                signoff = t.signoff
                paragraphs.clear()
                paragraphs.addAll(t.paragraphs)
                Toast.makeText(context, "Cover letter template imported", Toast.LENGTH_SHORT).show()
            }
            .onFailure {
                Toast.makeText(context, "Invalid cover letter template JSON", Toast.LENGTH_LONG).show()
            }
    }

    val resumePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            onImportResumeUri(uri) { res ->
                res.onSuccess {
                    Toast.makeText(context, "Resume saved to Docs", Toast.LENGTH_SHORT).show()
                }.onFailure { ex ->
                    Toast.makeText(context, ex.message ?: "Could not import resume", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun buildCurrentTemplate(): CoverLetterTemplate = CoverLetterTemplate(
        senderName = senderName.trim(),
        senderLocation = senderLocation.trim(),
        senderPhone = senderPhone.trim(),
        senderEmail = senderEmail.trim(),
        senderLinkedin = senderLinkedin.trim(),
        senderGithub = senderGithub.trim(),
        paragraphs = paragraphs.map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { CoverLetterTemplate.DEFAULT_PARAGRAPHS },
        signoff = signoff.trim().ifBlank { "Sincerely," }
    )

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Docs", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold)
                Text(
                    "Saved path: ${CoverLetterGenerator.DISPLAY_FOLDER}/",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = activeSection == 0,
                    onClick = {
                        performClickHaptic(view)
                        activeSection = 0
                    },
                    leadingIcon = { Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Cover Letters (${coverLetters.size})") }
                )
                FilterChip(
                    selected = activeSection == 1,
                    onClick = {
                        performClickHaptic(view)
                        activeSection = 1
                    },
                    leadingIcon = { Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Resume") }
                )
            }
        }

        if (activeSection == 0) {
            lastGenerated?.let { saved ->
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Cover letter saved",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = onClearLastGenerated, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                Text(
                                    saved.displayPath,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = {
                                    previewPdfTitle = saved.fileName
                                    previewPdfUri = Uri.parse(saved.contentUri)
                                }) {
                                    Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("View")
                                }
                                TextButton(onClick = { openDocumentExternally(context, Uri.parse(saved.contentUri), "application/pdf") }) {
                                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Open")
                                }
                                TextButton(onClick = { copyText(context, "Path", saved.displayPath) }) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Copy Path")
                                }
                            }
                        }
                    }
                }
            }

            // Generate Cover Letter form (field UI + optional JSON values import)
            item {
                GlassCard(emphasized = true, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Generate Cover Letter", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            TextButton(onClick = { valuesJsonPicker.launch(arrayOf("application/json", "text/*")) }) {
                                Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Import JSON")
                            }
                        }
                        OutlinedTextField(
                            value = companyName,
                            onValueChange = { companyName = it },
                            label = { Text("Company Name *") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = position,
                            onValueChange = { position = it },
                            label = { Text("Position / Role *") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = hiringManager,
                            onValueChange = { hiringManager = it },
                            label = { Text("Hiring Manager") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = companyAddress,
                            onValueChange = { companyAddress = it },
                            label = { Text("Company Address") },
                            minLines = 2,
                            maxLines = 3,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "Saves PDF to ${CoverLetterGenerator.DISPLAY_FOLDER}/<Company>_Cover_Letter_<Date>.pdf",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = {
                                performClickHaptic(view, confirm = true)
                                onGenerateCoverLetter(
                                    CoverLetterValues(
                                        companyName = companyName.trim(),
                                        hiringManager = hiringManager.trim().ifBlank { "Hiring Manager" },
                                        companyAddress = companyAddress.trim(),
                                        position = position.trim()
                                    ),
                                    buildCurrentTemplate()
                                )
                            },
                            enabled = !isGenerating && companyName.isNotBlank() && position.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (isGenerating) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(if (isGenerating) "Generating PDF…" else "Generate Cover Letter PDF")
                        }
                    }
                }
            }

            // Collapsible template editor (field inputs + optional template JSON import)
            item {
                CollapsibleGlassSection(
                    title = "Cover Letter Template",
                    summary = "${senderName.ifBlank { "Sender not set" }} • ${paragraphs.size} paragraphs",
                    icon = Icons.Rounded.EditNote,
                    initiallyExpanded = false
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { templateJsonPicker.launch(arrayOf("application/json", "text/*")) },
                            modifier = Modifier.weight(1f)
                        ) { Text("Import JSON", maxLines = 1) }
                        OutlinedButton(
                            onClick = {
                                senderName = profile.fullName
                                senderLocation = profile.location
                                senderPhone = profile.phone
                                senderEmail = profile.email
                                senderLinkedin = profile.linkedinUrl
                                senderGithub = profile.githubUrl
                                if (profile.fullName.isNotBlank()) {
                                    signoff = "Sincerely,\n\n${profile.fullName}"
                                }
                                Toast.makeText(context, "Filled from Profile", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("From Profile", maxLines = 1) }
                    }
                    OutlinedTextField(value = senderName, onValueChange = { senderName = it }, label = { Text("Sender Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = senderLocation, onValueChange = { senderLocation = it }, label = { Text("Location") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(value = senderPhone, onValueChange = { senderPhone = it }, label = { Text("Phone") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = senderEmail, onValueChange = { senderEmail = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(value = senderLinkedin, onValueChange = { senderLinkedin = it }, label = { Text("LinkedIn") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = senderGithub, onValueChange = { senderGithub = it }, label = { Text("GitHub") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    HorizontalDivider()
                    Text(
                        "Body Paragraphs (use {company_name} and {position} placeholders)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    paragraphs.forEachIndexed { idx, para ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Paragraph ${idx + 1}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                if (paragraphs.size > 1) {
                                    TextButton(onClick = { paragraphs.removeAt(idx) }) { Text("Remove") }
                                }
                            }
                            OutlinedTextField(
                                value = para,
                                onValueChange = { paragraphs[idx] = it },
                                minLines = 2,
                                maxLines = 6,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    TextButton(onClick = { paragraphs.add("") }) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add Paragraph")
                    }
                    OutlinedTextField(
                        value = signoff,
                        onValueChange = { signoff = it },
                        label = { Text("Signoff") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            onSaveTemplateJson(JsonProfileCodec.encodeCoverLetterTemplate(buildCurrentTemplate()))
                            Toast.makeText(context, "Cover letter template saved", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Save Template") }
                }
            }

            item {
                Text(
                    "Generated Cover Letters (${coverLetters.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }

            if (coverLetters.isEmpty()) {
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
                            Text("No cover letters yet", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                "Fill in Company & Position above (or import a JSON file) to create your first PDF in ${CoverLetterGenerator.DISPLAY_FOLDER}/.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(coverLetters, key = { it.id }) { doc ->
                    CoverLetterCard(
                        record = doc,
                        onView = {
                            previewPdfTitle = doc.fileName
                            previewPdfUri = Uri.parse(doc.contentUri)
                        },
                        onOpen = { openDocumentExternally(context, Uri.parse(doc.contentUri), "application/pdf") },
                        onShare = { shareDocument(context, Uri.parse(doc.contentUri), "application/pdf", doc.fileName) },
                        onCopyPath = { copyText(context, "Path", doc.displayPath) },
                        onDelete = { onDeleteCoverLetter(doc) }
                    )
                }
            }
        } else {
            // Resume section
            item {
                val localFile = settings.resumeLocalPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
                val isPdf = settings.resumeFileMime.contains("pdf", ignoreCase = true) ||
                    localFile?.extension.equals("pdf", ignoreCase = true)
                val hasResume = localFile != null || settings.resumeText.isNotBlank()

                GlassCard(emphasized = true, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(
                                if (isPdf) Icons.Rounded.PictureAsPdf else Icons.Rounded.Description,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = settings.resumeFileName.ifBlank {
                                        if (settings.resumeText.isNotBlank()) "Saved Resume Text" else "No Resume Uploaded"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (hasResume) {
                                        val sizeNote = localFile?.let { "${(it.length() / 1024).coerceAtLeast(1)} KB • " }.orEmpty()
                                        "${sizeNote}${settings.resumeText.length} chars extracted"
                                    } else {
                                        "Import your PDF or TXT resume to preview it here and improve AI scoring."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (hasResume) statusSuccessColor() else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (hasResume) {
                            val resumeContentUri = remember(localFile?.absolutePath, localFile?.lastModified()) {
                                localFile?.let {
                                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", it)
                                }
                            }
                            if (resumeContentUri != null && isPdf) {
                                InlinePdfPreview(
                                    uri = resumeContentUri,
                                    maxWidthPx = 1100,
                                    maxHeightDp = 420,
                                    onClick = {
                                        previewPdfTitle = settings.resumeFileName.ifBlank { "Resume" }
                                        previewPdfUri = resumeContentUri
                                    }
                                )
                            } else {
                                if (isPdf || settings.resumeFileName.isBlank()) {
                                    Text(
                                        text = "Re-import your PDF resume below to preview it in formatted PDF view.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (settings.resumeText.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        contentColor = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = settings.resumeText.take(420) + if (settings.resumeText.length > 420) "…" else "",
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.padding(12.dp),
                                            maxLines = 8,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }

                        if (hasResume) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Button(
                                    onClick = {
                                        if (localFile != null && isPdf) {
                                            previewPdfTitle = settings.resumeFileName.ifBlank { "Resume" }
                                            previewPdfUri = FileProvider.getUriForFile(
                                                context,
                                                "${context.packageName}.fileprovider",
                                                localFile
                                            )
                                        } else {
                                            previewTextTitle = settings.resumeFileName.ifBlank { "Resume" }
                                            previewTextBody = settings.resumeText
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("View PDF", maxLines = 1, softWrap = false)
                                }
                                if (localFile != null) {
                                    val fileUri = FileProvider.getUriForFile(
                                        context,
                                        "${context.packageName}.fileprovider",
                                        localFile
                                    )
                                    val mime = settings.resumeFileMime.ifBlank { if (isPdf) "application/pdf" else "text/plain" }
                                    OutlinedButton(
                                        onClick = { openDocumentExternally(context, fileUri, mime) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Open")
                                    }
                                    IconButton(onClick = { shareDocument(context, fileUri, mime, settings.resumeFileName.ifBlank { "resume" }) }) {
                                        Icon(Icons.Rounded.Share, contentDescription = "Share resume")
                                    }
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = { resumePicker.launch(arrayOf("application/pdf", "text/*")) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (hasResume) "Replace Resume (PDF / TXT)" else "Import Resume (PDF / TXT)")
                        }
                    }
                }
            }
        }
    }

    val activePdfUri = previewPdfUri
    val activePdfTitle = previewPdfTitle
    if (activePdfUri != null && activePdfTitle != null) {
        PdfPreviewDialog(
            title = activePdfTitle,
            uri = activePdfUri,
            onDismiss = {
                previewPdfUri = null
                previewPdfTitle = null
            },
            onOpenExternal = { openDocumentExternally(context, activePdfUri, "application/pdf") },
            onShare = { shareDocument(context, activePdfUri, "application/pdf", activePdfTitle) }
        )
    }

    val activeTextTitle = previewTextTitle
    val activeTextBody = previewTextBody
    if (activeTextTitle != null && activeTextBody != null) {
        TextPreviewDialog(
            title = activeTextTitle,
            body = activeTextBody,
            onDismiss = {
                previewTextTitle = null
                previewTextBody = null
            }
        )
    }
}

@Composable
private fun CoverLetterCard(
    record: CoverLetterRecord,
    onView: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onCopyPath: () -> Unit,
    onDelete: () -> Unit
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(record.companyName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${record.position} • ${record.generatedDate}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete cover letter", tint = MaterialTheme.colorScheme.error)
                }
            }
            InlinePdfPreview(
                uri = Uri.parse(record.contentUri),
                maxWidthPx = 900,
                maxHeightDp = 280,
                onClick = onView
            )
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        record.displayPath,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onView) {
                    Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("View")
                }
                TextButton(onClick = onOpen) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Open")
                }
                TextButton(onClick = onShare) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Share")
                }
                IconButton(onClick = onCopyPath) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy path", modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun PdfPreviewDialog(
    title: String,
    uri: Uri,
    onDismiss: () -> Unit,
    onOpenExternal: () -> Unit,
    onShare: () -> Unit
) {
    val context = LocalContext.current
    var loading by remember(uri) { mutableStateOf(true) }
    var error by remember(uri) { mutableStateOf<String?>(null) }
    var pages by remember(uri) { mutableStateOf<List<Bitmap>>(emptyList()) }

    LaunchedEffect(uri) {
        loading = true
        error = null
        val res = renderPdfPages(context, uri)
        res.onSuccess { pages = it }.onFailure { error = it.message ?: "Could not render PDF" }
        loading = false
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 28.dp)
                .heightIn(max = 760.dp)
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onOpenExternal) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open externally")
                    }
                    IconButton(onClick = onShare) {
                        Icon(Icons.Rounded.Share, contentDescription = "Share")
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close")
                    }
                }
                HorizontalDivider()
                when {
                    loading -> Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(10.dp))
                        Text("Rendering PDF…", style = MaterialTheme.typography.bodySmall)
                    }
                    error != null -> Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(error.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = onOpenExternal) { Text("Open in PDF Viewer") }
                    }
                    else -> Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        pages.forEach { bmp ->
                            val ratio = if (bmp.height > 0) bmp.width.toFloat() / bmp.height.toFloat() else 0.7f
                            Surface(
                                shadowElevation = 4.dp,
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "PDF page",
                                    contentScale = ContentScale.FillWidth,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(ratio)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TextPreviewDialog(title: String, body: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 28.dp)
                .heightIn(max = 720.dp)
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, contentDescription = "Close") }
                }
                HorizontalDivider()
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                )
            }
        }
    }
}

@Composable
private fun InlinePdfPreview(
    uri: Uri,
    maxWidthPx: Int,
    maxHeightDp: Int,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    var bitmap by remember(uri) { mutableStateOf<Bitmap?>(null) }
    var pageCount by remember(uri) { mutableIntStateOf(0) }
    var failed by remember(uri) { mutableStateOf(false) }

    LaunchedEffect(uri) {
        failed = false
        val res = renderFirstPdfPage(context, uri, maxWidthPx)
        res.onSuccess { (bmp, count) ->
            bitmap = bmp
            pageCount = count
        }.onFailure {
            failed = true
        }
    }

    val bmp = bitmap
    if (failed) return
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeightDp.dp)
            .clickable(onClick = onClick)
    ) {
        if (bmp == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            }
        } else {
            val ratio = if (bmp.height > 0) bmp.width.toFloat() / bmp.height.toFloat() else 0.707f
            Box(modifier = Modifier.fillMaxWidth()) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "PDF preview",
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(ratio)
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                ) {
                    Text(
                        text = if (pageCount > 1) "Page 1/$pageCount • Tap to view all" else "PDF • Tap to view",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

private suspend fun renderFirstPdfPage(
    context: Context,
    uri: Uri,
    targetWidthPx: Int
): Result<Pair<Bitmap, Int>> = withContext(Dispatchers.IO) {
    runCatching {
        val pfd: ParcelFileDescriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IllegalStateException("File is no longer accessible.")
        pfd.use { fd ->
            PdfRenderer(fd).use { renderer ->
                if (renderer.pageCount <= 0) throw IllegalStateException("Empty PDF")
                renderer.openPage(0).use { page ->
                    val width = targetWidthPx.coerceIn(480, 1400)
                    val height = (page.height * (width.toFloat() / page.width.coerceAtLeast(1))).toInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(AndroidColor.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp to renderer.pageCount
                }
            }
        }
    }
}

private suspend fun renderPdfPages(context: Context, uri: Uri): Result<List<Bitmap>> = withContext(Dispatchers.IO) {
    runCatching {
        val pfd: ParcelFileDescriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IllegalStateException("File is no longer accessible.")
        pfd.use { fd ->
            PdfRenderer(fd).use { renderer ->
                val maxPages = renderer.pageCount.coerceAtMost(8)
                val out = ArrayList<Bitmap>(maxPages)
                for (i in 0 until maxPages) {
                    renderer.openPage(i).use { page ->
                        val scale = 2
                        val width = (page.width * scale).coerceIn(600, 1600)
                        val height = (page.height * (width.toFloat() / page.width.coerceAtLeast(1))).toInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(AndroidColor.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        out.add(bmp)
                    }
                }
                out
            }
        }
    }
}

private fun openDocumentExternally(context: Context, uri: Uri, mimeType: String) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, "No app found to open this file", Toast.LENGTH_SHORT).show()
    }
}

private fun shareDocument(context: Context, uri: Uri, mimeType: String, title: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, title)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, "Share $title")) }.onFailure {
        Toast.makeText(context, "Could not share file", Toast.LENGTH_SHORT).show()
    }
}

private fun copyText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
}
