package com.example.viewer.data

import android.graphics.Bitmap
import java.io.File
import java.util.Locale

enum class DocumentKind(val label: String) {
    PDF("PDF"),
    IMAGE("Image"),
    HTML("HTML"),
    CSV("CSV"),
    XLSX("XLSX"),
    DOCX("DOCX"),
    PPTX("PPTX"),
    ODT("ODT"),
    ODS("ODS"),
    ODP("ODP"),
    RTF("RTF"),
    TXT("TXT"),
    MD("Markdown"),
    JSON("JSON"),
    LEGACY_BINARY("Legacy Office"),
    UNKNOWN("Document");

    fun requiresDownloadFlag(): Boolean = when (this) {
        CSV, XLSX, DOCX, PPTX, ODT, ODS, ODP, RTF, TXT, MD, JSON -> true
        else -> false
    }
}

data class SpreadsheetSheet(
    val name: String,
    val rows: List<List<String>>
)

sealed interface RenderedDocument {
    val title: String
    val formatLabel: String

    data class Pdf(
        override val title: String,
        val file: File
    ) : RenderedDocument {
        override val formatLabel: String = "PDF"
    }

    data class Image(
        override val title: String,
        override val formatLabel: String,
        val bitmap: Bitmap
    ) : RenderedDocument

    data class Html(
        override val title: String,
        val htmlContent: String,
        /** When set, the viewer loads the page from this portal address (sandboxed by the portal). */
        val sourceUrl: String? = null,
        /** When set, the page opens in the portal's own viewer page in the main screen, as in Chrome. */
        val openInPortalUrl: String? = null
    ) : RenderedDocument {
        override val formatLabel: String = "HTML"
    }

    data class Spreadsheet(
        override val title: String,
        override val formatLabel: String,
        val sheets: List<SpreadsheetSheet>
    ) : RenderedDocument

    data class TextContent(
        override val title: String,
        override val formatLabel: String,
        val text: String,
        val monospace: Boolean = false
    ) : RenderedDocument

    data class LegacyNotice(
        override val title: String,
        val extension: String
    ) : RenderedDocument {
        override val formatLabel: String = extension.uppercase(Locale.US)
    }
}

object DocumentFormatDetector {

    fun extractExtension(nameOrPath: String?): String? {
        if (nameOrPath.isNullOrBlank()) return null
        val cleaned = nameOrPath.substringBefore('?').substringBefore('#').trim()
        val lastDot = cleaned.lastIndexOf('.')
        if (lastDot < 0 || lastDot == cleaned.lastIndex) return null
        val ext = cleaned.substring(lastDot + 1).lowercase(Locale.US).trim()
        return if (ext.matches(Regex("[a-z0-9]{1,8}"))) ext else null
    }

    fun detectKind(
        extensionHint: String? = null,
        filename: String? = null,
        mimeType: String? = null
    ): DocumentKind {
        val ext = (extensionHint?.lowercase(Locale.US)?.trimStart('.')
            ?: extractExtension(filename))
            ?.lowercase(Locale.US)

        when (ext) {
            "pdf" -> return DocumentKind.PDF
            "png", "jpg", "jpeg", "gif", "webp" -> return DocumentKind.IMAGE
            "html", "htm" -> return DocumentKind.HTML
            "csv" -> return DocumentKind.CSV
            "xlsx" -> return DocumentKind.XLSX
            "docx" -> return DocumentKind.DOCX
            "pptx" -> return DocumentKind.PPTX
            "odt" -> return DocumentKind.ODT
            "ods" -> return DocumentKind.ODS
            "odp" -> return DocumentKind.ODP
            "rtf" -> return DocumentKind.RTF
            "txt", "log" -> return DocumentKind.TXT
            "md", "markdown" -> return DocumentKind.MD
            "json" -> return DocumentKind.JSON
            "doc", "xls", "ppt" -> return DocumentKind.LEGACY_BINARY
        }

        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.US) ?: return DocumentKind.UNKNOWN
        return when {
            mime == "application/pdf" -> DocumentKind.PDF
            mime.startsWith("image/") -> DocumentKind.IMAGE
            mime == "text/html" || mime == "application/xhtml+xml" -> DocumentKind.HTML
            mime == "text/csv" || mime == "application/csv" -> DocumentKind.CSV
            mime.contains("spreadsheetml") -> DocumentKind.XLSX
            mime.contains("wordprocessingml") -> DocumentKind.DOCX
            mime.contains("presentationml") -> DocumentKind.PPTX
            mime == "application/vnd.oasis.opendocument.text" -> DocumentKind.ODT
            mime == "application/vnd.oasis.opendocument.spreadsheet" -> DocumentKind.ODS
            mime == "application/vnd.oasis.opendocument.presentation" -> DocumentKind.ODP
            mime == "application/rtf" || mime == "text/rtf" -> DocumentKind.RTF
            mime == "application/json" || mime == "text/json" -> DocumentKind.JSON
            mime == "text/markdown" || mime == "text/x-markdown" -> DocumentKind.MD
            mime == "text/plain" -> DocumentKind.TXT
            mime == "application/msword" ||
                mime == "application/vnd.ms-excel" ||
                mime == "application/vnd.ms-powerpoint" -> DocumentKind.LEGACY_BINARY
            else -> DocumentKind.UNKNOWN
        }
    }

    /**
     * Sniffs leading magic bytes when filename/MIME headers are ambiguous.
     */
    fun sniffBytes(bytes: ByteArray): DocumentKind {
        if (bytes.size >= 4) {
            // %PDF
            if (bytes[0] == 0x25.toByte() && bytes[1] == 0x50.toByte() &&
                bytes[2] == 0x44.toByte() && bytes[3] == 0x46.toByte()
            ) {
                return DocumentKind.PDF
            }
            // PNG
            if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
                bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
            ) {
                return DocumentKind.IMAGE
            }
            // JPEG
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
                return DocumentKind.IMAGE
            }
            // GIF
            if (bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte()) {
                return DocumentKind.IMAGE
            }
            // OLE2 legacy binary (.doc / .xls / .ppt)
            if (bytes.size >= 8 &&
                bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte() &&
                bytes[2] == 0x11.toByte() && bytes[3] == 0xE0.toByte()
            ) {
                return DocumentKind.LEGACY_BINARY
            }
        }
        if (bytes.size >= 12) {
            val riff = String(bytes, 0, 4, Charsets.US_ASCII)
            val webp = String(bytes, 8, 4, Charsets.US_ASCII)
            if (riff == "RIFF" && webp == "WEBP") return DocumentKind.IMAGE
        }
        val prefix = String(bytes, 0, minOf(bytes.size, 256), Charsets.UTF_8).trimStart()
        return when {
            prefix.startsWith("{\\rtf", ignoreCase = true) -> DocumentKind.RTF
            prefix.startsWith("<!DOCTYPE html", ignoreCase = true) ||
                prefix.startsWith("<html", ignoreCase = true) -> DocumentKind.HTML
            prefix.startsWith("{") || prefix.startsWith("[") -> DocumentKind.JSON
            else -> DocumentKind.TXT
        }
    }
}
