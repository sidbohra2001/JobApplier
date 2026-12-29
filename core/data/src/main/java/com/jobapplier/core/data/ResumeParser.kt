package com.jobapplier.core.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Extracts plain text from user-selected `resume.pdf` (via pdfbox-android) or plain-text resumes
 * completely on-device without uploading the file anywhere. Also keeps a private copy so the user
 * can preview/open/share their resume in the Docs tab.
 */
object ResumeParser {
    @Volatile
    private var pdfBoxInitialized = false

    data class SavedResume(
        val fileName: String,
        val mimeType: String,
        val localPath: String,
        val extractedText: String
    )

    suspend fun importAndSaveResume(context: Context, uri: Uri): Result<SavedResume> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val rawMime = resolver.getType(uri).orEmpty().lowercase()
            val displayName = resolveDisplayName(context, uri)
            val isPdf = rawMime.contains("pdf") || displayName.lowercase().endsWith(".pdf")
            val ext = if (isPdf) "pdf" else "txt"
            val mime = if (isPdf) "application/pdf" else "text/plain"

            val dir = File(context.filesDir, "resume").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val safeName = displayName.ifBlank { "resume.$ext" }
            val destFile = File(dir, "current_resume.$ext")

            resolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: throw IllegalStateException("Could not open selected resume file.")

            val text = if (isPdf) {
                ensurePdfBoxInit(context)
                PDDocument.load(destFile).use { doc ->
                    if (doc.isEncrypted) {
                        throw IllegalStateException("This PDF is password-protected. Please unlock or paste text instead.")
                    }
                    PDFTextStripper().getText(doc)
                }
            } else {
                destFile.readText(Charsets.UTF_8)
            }

            val cleaned = text
                .replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
                .replace(Regex("\\n{3,}"), "\n\n")
                .trim()
            if (cleaned.isBlank()) {
                throw IllegalStateException("No selectable text found (if scanned image PDF, please paste text manually).")
            }
            SavedResume(
                fileName = safeName,
                mimeType = mime,
                localPath = destFile.absolutePath,
                extractedText = cleaned
            )
        }
    }

    suspend fun extractTextFromUri(context: Context, uri: Uri): Result<String> =
        importAndSaveResume(context, uri).map { it.extractedText }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)?.trim().orEmpty()
                        if (name.isNotEmpty()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/').orEmpty()
    }

    private fun ensurePdfBoxInit(context: Context) {
        if (!pdfBoxInitialized) {
            synchronized(this) {
                if (!pdfBoxInitialized) {
                    PDFBoxResourceLoader.init(context.applicationContext)
                    pdfBoxInitialized = true
                }
            }
        }
    }
}
