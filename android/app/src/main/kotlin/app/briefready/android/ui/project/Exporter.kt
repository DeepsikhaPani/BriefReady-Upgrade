package app.briefready.android.ui.project

import android.content.Context
import android.content.Intent
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The web's export formats. Each is written to the cache and handed to the share sheet. */
internal enum class ExportFormat(val label: String, val extension: String, val mime: String) {
    MARKDOWN("Markdown", "md", "text/markdown"),
    TEXT("Plain text", "txt", "text/plain"),
    WORD("Word", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    PDF("PDF", "pdf", "application/pdf"),
}

internal object Exporter {

    fun share(context: Context, title: String, markdown: String, text: String, format: ExportFormat) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        // Old exports are only needed while the share sheet is open.
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "${fileSafe(title)}.${format.extension}")
        val plain = text.ifBlank { markdown }
        when (format) {
            ExportFormat.MARKDOWN -> file.writeText(markdown)
            ExportFormat.TEXT -> file.writeText(plain)
            ExportFormat.WORD -> file.writeBytes(docx(title, plain))
            ExportFormat.PDF -> file.writeBytes(pdf(title, plain))
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(format.mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, title)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, title))
    }

    private fun fileSafe(title: String): String =
        title.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().replace(Regex("\\s+"), "-").take(80).ifBlank { "briefready" }

    /** The same minimal Word file the web builds: one paragraph per line. */
    fun docx(title: String, text: String): ByteArray {
        val paragraphs = (listOf(title, "") + text.lines()).joinToString("") {
            "<w:p><w:r><w:t xml:space=\"preserve\">${xml(it)}</w:t></w:r></w:p>"
        }
        val parts = linkedMapOf(
            "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""",
            "_rels/.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""",
            "word/document.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$paragraphs<w:sectPr/></w:body></w:document>""",
        )
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            parts.forEach { (name, content) ->
                val bytes = content.toByteArray()
                zip.putNextEntry(ZipEntry(name).apply {
                    method = ZipEntry.STORED
                    size = bytes.size.toLong()
                    crc = CRC32().apply { update(bytes) }.value
                })
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** A4 pages of wrapped text, the title in bold at the top of the first. */
    fun pdf(title: String, text: String): ByteArray {
        val width = 595
        val height = 842
        val margin = 56
        val doc = PdfDocument()
        val body = TextPaint().apply { isAntiAlias = true; textSize = 10.5f; color = 0xFF1A1F2B.toInt() }
        val head = TextPaint(body).apply { textSize = 17f; isFakeBoldText = true }
        val lines = text.lines()
        var pageNumber = 0
        var page: PdfDocument.Page? = null
        var y = 0f
        fun newPage() {
            page?.let { doc.finishPage(it) }
            pageNumber++
            page = doc.startPage(PdfDocument.PageInfo.Builder(width, height, pageNumber).create())
            y = margin.toFloat()
        }
        fun draw(s: String, paint: TextPaint, gapAfter: Float) {
            val layout = StaticLayout.Builder.obtain(s, 0, s.length, paint, width - margin * 2)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(2f, 1f).build()
            // Split long paragraphs across pages line by line.
            var line = 0
            while (line < layout.lineCount) {
                if (page == null || y + (layout.getLineBottom(line) - layout.getLineTop(line)) > height - margin) newPage()
                val canvas = page!!.canvas
                val start = line
                var used = 0f
                while (line < layout.lineCount && y + used + (layout.getLineBottom(line) - layout.getLineTop(line)) <= height - margin) {
                    used += layout.getLineBottom(line) - layout.getLineTop(line)
                    line++
                }
                if (line == start) { newPage(); continue }
                canvas.save()
                canvas.translate(margin.toFloat(), y - layout.getLineTop(start))
                canvas.clipRect(0f, layout.getLineTop(start).toFloat(), (width - margin * 2).toFloat(), layout.getLineTop(start) + used)
                layout.draw(canvas)
                canvas.restore()
                y += used
            }
            y += gapAfter
        }
        newPage()
        draw(title, head, 12f)
        lines.forEach { l -> if (l.isBlank()) y += 6f else draw(l, body, 2f) }
        page?.let { doc.finishPage(it) }
        val out = ByteArrayOutputStream()
        doc.writeTo(out)
        doc.close()
        return out.toByteArray()
    }
}
