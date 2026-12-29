package com.jobapplier.core.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.jobapplier.core.model.CoverLetterTemplate
import com.jobapplier.core.model.CoverLetterValues
import com.jobapplier.core.model.RenderedCoverLetter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Faithful Android port of `E:\Job Hunting\generate_cover_letter.py`.
 * Renders A4 PDFs with Unicode support via Android's native `PdfDocument` + `StaticLayout`
 * and saves them to the shared `Documents/cover-letters/` directory.
 */
object CoverLetterGenerator {
    const val SUBFOLDER_NAME = "cover-letters"
    const val DISPLAY_FOLDER = "Documents/$SUBFOLDER_NAME"

    private const val PAGE_WIDTH = 595   // A4 width in pt (72 dpi)
    private const val PAGE_HEIGHT = 842  // A4 height in pt (72 dpi)
    private const val MARGIN_H = 44f
    private const val MARGIN_TOP = 46f
    private const val FOOTER_HEIGHT = 42f // ~15mm matching FPDF margin=15
    private const val BODY_TEXT_SIZE = 11f
    private const val FOOTER_TEXT_SIZE = 8f

    data class SavedCoverLetterPdf(
        val contentUri: String,
        val displayPath: String,
        val fileName: String,
        val generatedDate: String
    )

    fun renderCoverLetter(
        template: CoverLetterTemplate,
        values: CoverLetterValues,
        date: LocalDate = LocalDate.now()
    ): RenderedCoverLetter {
        val dateStr = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
        val companyName = values.companyName.trim().ifBlank { template.defaultCompanyName }
        val hiringManager = values.hiringManager.trim().ifBlank { template.defaultHiringManager }
        val companyAddress = values.companyAddress.trim().ifBlank { template.defaultCompanyAddress }
        val position = values.position.trim().ifBlank { template.defaultPosition }

        val contactLine = listOf(template.senderLocation, template.senderPhone, template.senderEmail)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" | ")
        val linksLine = listOf(template.senderLinkedin, template.senderGithub)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" | ")

        val paragraphs = template.paragraphs
            .map { p ->
                p.replace("{company_name}", companyName)
                    .replace("{position}", position)
                    .trim()
            }
            .filter { it.isNotEmpty() }

        return RenderedCoverLetter(
            senderName = template.senderName.trim(),
            senderContactLine = contactLine,
            senderLinksLine = linksLine,
            date = dateStr,
            hiringManager = hiringManager,
            companyName = companyName,
            companyAddress = companyAddress,
            position = position,
            paragraphs = paragraphs,
            signoff = template.signoff.trim()
        )
    }

    fun buildSafeFileName(companyName: String, date: String): String {
        val sanitized = companyName
            .trim()
            .replace(Regex("[\\\\/:*?\"<>|]+"), "")
            .replace(Regex("\\s+"), "_")
            .trim('_')
            .ifBlank { "Company" }
        return "${sanitized}_Cover_Letter_${date}.pdf"
    }

    fun createPdfBytes(rendered: RenderedCoverLetter): ByteArray {
        val doc = PdfDocument()
        val contentWidth = (PAGE_WIDTH - MARGIN_H * 2).toInt()
        val maxContentY = PAGE_HEIGHT - FOOTER_HEIGHT

        val bodyPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = BODY_TEXT_SIZE
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val boldPaint = TextPaint(bodyPaint).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = 12.5f
        }
        val footerPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            color = Color.DKGRAY
            textSize = FOOTER_TEXT_SIZE
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
            textAlign = Paint.Align.CENTER
        }

        var pageNumber = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
        var canvas = page.canvas
        var y = MARGIN_TOP

        fun drawFooter() {
            canvas.drawText(
                "Generated on ${rendered.date}",
                PAGE_WIDTH / 2f,
                PAGE_HEIGHT - 22f,
                footerPaint
            )
        }

        fun startNewPage() {
            drawFooter()
            doc.finishPage(page)
            pageNumber++
            page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
            canvas = page.canvas
            y = MARGIN_TOP
        }

        fun drawBlock(text: String, paint: TextPaint = bodyPaint, spaceAfter: Float = 0f) {
            if (text.isBlank()) {
                y += spaceAfter
                return
            }
            val layout = StaticLayout.Builder
                .obtain(text, 0, text.length, paint, contentWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(2.5f, 1.15f)
                .setIncludePad(false)
                .build()
            if (y + layout.height > maxContentY && y > MARGIN_TOP + 10f) {
                startNewPage()
            }
            if (layout.height <= maxContentY - y) {
                canvas.save()
                canvas.translate(MARGIN_H, y)
                layout.draw(canvas)
                canvas.restore()
                y += layout.height + spaceAfter
            } else {
                // Split line-by-line cleanly across page breaks for very long paragraphs
                for (lineIdx in 0 until layout.lineCount) {
                    val lineStart = layout.getLineStart(lineIdx)
                    val lineEnd = layout.getLineEnd(lineIdx)
                    val lineText = text.substring(lineStart, lineEnd).trimEnd('\n')
                    val lineHeight = (layout.getLineBottom(lineIdx) - layout.getLineTop(lineIdx)).toFloat()
                    if (y + lineHeight > maxContentY && y > MARGIN_TOP + 10f) {
                        startNewPage()
                    }
                    canvas.drawText(lineText, MARGIN_H, y - layout.getLineAscent(lineIdx), paint)
                    y += lineHeight
                }
                y += spaceAfter
            }
        }

        // Sender header block
        if (rendered.senderName.isNotBlank()) drawBlock(rendered.senderName, boldPaint, spaceAfter = 2f)
        if (rendered.senderContactLine.isNotBlank()) drawBlock(rendered.senderContactLine, spaceAfter = 2f)
        if (rendered.senderLinksLine.isNotBlank()) drawBlock(rendered.senderLinksLine, spaceAfter = 0f)
        y += 18f

        // Date
        drawBlock(rendered.date, spaceAfter = 10f)

        // Recipient block
        drawBlock(rendered.hiringManager, spaceAfter = 2f)
        drawBlock(rendered.companyName, spaceAfter = 2f)
        if (rendered.companyAddress.isNotBlank()) {
            drawBlock(rendered.companyAddress, spaceAfter = 0f)
        }
        y += 18f

        // Salutation
        drawBlock("Dear ${rendered.hiringManager},", spaceAfter = 14f)

        // Paragraphs
        rendered.paragraphs.forEach { para ->
            drawBlock(para, spaceAfter = 11f)
        }

        // Signoff
        y += 8f
        if (rendered.signoff.isNotBlank()) {
            drawBlock(rendered.signoff)
        }

        drawFooter()
        doc.finishPage(page)

        return ByteArrayOutputStream().use { out ->
            doc.writeTo(out)
            doc.close()
            out.toByteArray()
        }
    }

    suspend fun generateAndSave(
        context: Context,
        template: CoverLetterTemplate,
        values: CoverLetterValues,
        date: LocalDate = LocalDate.now()
    ): Result<SavedCoverLetterPdf> = withContext(Dispatchers.IO) {
        runCatching {
            val rendered = renderCoverLetter(template, values, date)
            val fileName = buildSafeFileName(rendered.companyName, rendered.date)
            val bytes = createPdfBytes(rendered)
            savePdfToDocuments(context, bytes, fileName, rendered.date)
        }
    }

    private fun savePdfToDocuments(
        context: Context,
        bytes: ByteArray,
        fileName: String,
        dateStr: String
    ): SavedCoverLetterPdf {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val relativePath = "${Environment.DIRECTORY_DOCUMENTS}/$SUBFOLDER_NAME/"
            val contentValues = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, contentValues)
                ?: throw IllegalStateException("Could not create PDF in $DISPLAY_FOLDER")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: throw IllegalStateException("Could not write PDF bytes")
                contentValues.clear()
                contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, contentValues, null, null)
            } catch (ex: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw ex
            }
            return SavedCoverLetterPdf(
                contentUri = uri.toString(),
                displayPath = "$DISPLAY_FOLDER/$fileName",
                fileName = fileName,
                generatedDate = dateStr
            )
        } else {
            @Suppress("DEPRECATION")
            val publicDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                SUBFOLDER_NAME
            )
            val targetDir = if (publicDir.exists() || publicDir.mkdirs()) {
                publicDir
            } else {
                File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), SUBFOLDER_NAME).apply {
                    mkdirs()
                }
            }
            val outFile = File(targetDir, fileName)
            outFile.writeBytes(bytes)
            val displayPath = if (targetDir == publicDir) {
                "$DISPLAY_FOLDER/$fileName"
            } else {
                outFile.absolutePath
            }
            return SavedCoverLetterPdf(
                contentUri = Uri.fromFile(outFile).toString(),
                displayPath = displayPath,
                fileName = fileName,
                generatedDate = dateStr
            )
        }
    }

    suspend fun deleteSavedFile(context: Context, contentUri: String) = withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse(contentUri)
            when (uri.scheme) {
                "content" -> context.contentResolver.delete(uri, null, null)
                "file" -> uri.path?.let { File(it).delete() }
                else -> Unit
            }
        }
    }
}
