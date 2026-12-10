package com.example.viewer.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.webkit.CookieManager
import com.example.portal.PortalConfig
import com.example.security.SecureCacheManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ViewMetadata(
    val title: String,
    val filename: String?,
    val extensionHint: String?,
    val mimeHint: String?,
    val kind: DocumentKind
)

/** A source specification linked to the document (shown with Open or Request access). */
/** Header that asks raw.php for an in-app view of a document (no download). */
const val APP_VIEW_HEADER = "X-DocPortal-App"

data class SourceSpec(val slug: String, val title: String, val access: String)

sealed interface DocumentLoadResult {
    data class Success(val document: RenderedDocument, val sources: List<SourceSpec> = emptyList()) : DocumentLoadResult
    data class AccessDenied(val message: String) : DocumentLoadResult
    data class SessionRequired(val message: String) : DocumentLoadResult
    data class Error(val message: String) : DocumentLoadResult
}

/**
 * Fetches documents from the PHP + MySQL portal using live WebView CookieManager cookies
 * and User-Agent, enforcing strict HTTPS host allowlisting and zero-export cache rules.
 */
class DocumentFetchRepository(
    private val context: Context
) {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun loadDocument(
        slug: String,
        refererUrl: String,
        userAgent: String,
        onStageChanged: (String) -> Unit
    ): DocumentLoadResult = withContext(Dispatchers.IO) {
        try {
            val viewUrl = PortalConfig.buildViewUrl(slug)

            // Step 1: Request view.php?p=<slug> so PHP verifies permissions & records audit_log
            onStageChanged("auth")
            val viewResponse = executeAllowedGet(
                url = viewUrl,
                userAgent = userAgent,
                referer = refererUrl.ifBlank { PortalConfig.PORTAL_BASE_URL },
                extraHeaders = mapOf("Accept" to "text/html,application/xhtml+xml,*/*;q=0.8")
            )

            val viewCode = viewResponse.code
            val viewLocation = viewResponse.header("Location")
            val viewHtml = viewResponse.use { it.body?.string().orEmpty() }

            if (viewCode == 401 || viewCode == 403) {
                return@withContext DocumentLoadResult.AccessDenied(
                    "Access denied (HTTP $viewCode). You do not have permission to view this document."
                )
            }
            if (viewCode in 300..399 && viewLocation?.contains("login", ignoreCase = true) == true) {
                return@withContext DocumentLoadResult.SessionRequired(
                    "Your session has expired. Please sign in again."
                )
            }
            if (viewCode >= 400) {
                return@withContext DocumentLoadResult.Error(
                    "Portal returned HTTP $viewCode while opening this document."
                )
            }
            if (looksLikeLoginPage(viewHtml)) {
                return@withContext DocumentLoadResult.SessionRequired(
                    "Please sign in to Document Portal to view this file."
                )
            }

            val meta = parseViewPageMetadata(slug, viewHtml)

            // Block legacy binary Office files cleanly without downloading or exporting
            if (meta.kind == DocumentKind.LEGACY_BINARY) {
                val ext = meta.extensionHint?.lowercase(Locale.US)?.trimStart('.') ?: "doc/xls/ppt"
                return@withContext DocumentLoadResult.Success(
                    RenderedDocument.LegacyNotice(title = meta.title, extension = ".$ext")
                )
            }

            // Step 2: Fetch raw.php payload using the right endpoint & headers for the file type
            onStageChanged("content")
            val sources = parseSourceSpecs(viewHtml)
            val result = when (meta.kind) {
                DocumentKind.HTML -> fetchHtmlDocument(slug, viewUrl, meta.title, userAgent)
                DocumentKind.PDF -> fetchPdfDocument(slug, viewUrl, meta.title, userAgent)
                DocumentKind.IMAGE -> fetchImageDocument(slug, viewUrl, meta, userAgent)
                DocumentKind.CSV,
                DocumentKind.XLSX,
                DocumentKind.DOCX,
                DocumentKind.PPTX,
                DocumentKind.ODT,
                DocumentKind.ODS,
                DocumentKind.ODP,
                DocumentKind.RTF,
                DocumentKind.TXT,
                DocumentKind.MD,
                DocumentKind.JSON -> fetchDownloadableAndParse(slug, viewUrl, meta, userAgent, onStageChanged)
                DocumentKind.UNKNOWN -> fetchAndAutoDetect(slug, viewUrl, meta, userAgent, onStageChanged)
                DocumentKind.LEGACY_BINARY -> DocumentLoadResult.Success(
                    RenderedDocument.LegacyNotice(meta.title, ".${meta.extensionHint ?: "bin"}")
                )
            }
            if (result is DocumentLoadResult.Success) result.copy(sources = sources) else result
        } catch (e: IOException) {
            DocumentLoadResult.Error(e.message ?: "Network error while loading document.")
        } catch (e: Exception) {
            DocumentLoadResult.Error(e.message ?: "Unable to render this document safely.")
        }
    }

    /**
     * HTML documents open in the portal's own viewer page (view.php) inside the main screen,
     * exactly as in Chrome: the page runs in the portal's sandboxed frame, so pages that load
     * their tools into inner frames work. view.php has already checked access at this point.
     */
    @Suppress("UNUSED_PARAMETER")
    private fun fetchHtmlDocument(
        slug: String,
        viewUrl: String,
        title: String,
        userAgent: String
    ): DocumentLoadResult {
        return DocumentLoadResult.Success(
            RenderedDocument.Html(title = title, htmlContent = "", openInPortalUrl = viewUrl)
        )
    }

    private fun fetchPdfDocument(
        slug: String,
        viewUrl: String,
        title: String,
        userAgent: String
    ): DocumentLoadResult {
        val inlineResult = requestAndHandlePdf(
            rawUrl = PortalConfig.buildRawUrl(slug, withDownloadFlag = false),
            viewUrl = viewUrl,
            title = title,
            userAgent = userAgent,
            extraHeaders = mapOf(
                "Accept" to "application/pdf,*/*;q=0.8",
                "Sec-Fetch-Dest" to "iframe",
                APP_VIEW_HEADER to "1"
            ),
            allowFallback = true
        )
        if (inlineResult != null) {
            return inlineResult
        }

        // Inline raw.php returned a non-PDF payload (e.g. HTML wrapper or viewer redirect).
        // Retry once with the download flag (&dl=1) using the in-app header.
        val downloadResult = requestAndHandlePdf(
            rawUrl = PortalConfig.buildRawUrl(slug, withDownloadFlag = true),
            viewUrl = viewUrl,
            title = title,
            userAgent = userAgent,
            extraHeaders = mapOf(
                "Accept" to "application/pdf,*/*;q=0.8",
                APP_VIEW_HEADER to "1"
            ),
            allowFallback = false
        )
        return downloadResult ?: DocumentLoadResult.Error(
            "Unable to load this PDF from the portal. Please refresh and try again."
        )
    }

    /**
     * Fetches a PDF endpoint, checks for the `%PDF-` signature (stripping any accidental leading
     * BOM/whitespace), streams to a private temp file, and validates it with [PdfRenderer] on IO.
     *
     * Returns `null` when [allowFallback] is true and the server answered with a non-PDF payload
     * (e.g. an HTML wrapper) so the caller can retry with `&dl=1`.
     */
    private fun requestAndHandlePdf(
        rawUrl: String,
        viewUrl: String,
        title: String,
        userAgent: String,
        extraHeaders: Map<String, String>,
        allowFallback: Boolean
    ): DocumentLoadResult? {
        val response = executeAllowedGet(
            url = rawUrl,
            userAgent = userAgent,
            referer = viewUrl,
            extraHeaders = extraHeaders
        )
        return response.use { res ->
            if (res.code == 401 || res.code == 403) {
                return@use DocumentLoadResult.AccessDenied("Access denied (HTTP ${res.code}).")
            }
            if (res.code in 300..399 && res.header("Location")?.contains("login", ignoreCase = true) == true) {
                return@use DocumentLoadResult.SessionRequired(
                    "Your session has expired. Please sign in again."
                )
            }
            if (!res.isSuccessful) {
                return@use if (allowFallback) null else DocumentLoadResult.Error(
                    "Failed to fetch PDF (HTTP ${res.code})."
                )
            }

            val contentType = res.header("Content-Type")
            val headerFilename = extractFilenameFromHeader(res.header("Content-Disposition"))
            val resolvedTitle = headerFilename?.takeIf { title.startsWith("Document") } ?: title
            val body = res.body ?: return@use DocumentLoadResult.Error("Empty PDF response.")

            val buffered = BufferedInputStream(body.byteStream(), 16 * 1024)
            val peekBuf = ByteArray(4096)
            var peekLen = 0
            while (peekLen < peekBuf.size) {
                val read = buffered.read(peekBuf, peekLen, peekBuf.size - peekLen)
                if (read <= 0) break
                peekLen += read
            }
            if (peekLen == 0) {
                return@use DocumentLoadResult.Error("Empty PDF response.")
            }

            val pdfOffset = indexOfPdfHeader(peekBuf, peekLen)
            if (pdfOffset >= 0) {
                val tempFile = SecureCacheManager.createTempFile(context, "pdf")
                try {
                    FileOutputStream(tempFile).use { output ->
                        output.write(peekBuf, pdfOffset, peekLen - pdfOffset)
                        buffered.copyTo(output, bufferSize = 16 * 1024)
                    }
                    val validationError = validatePdfFile(tempFile)
                    if (validationError != null) {
                        SecureCacheManager.deleteFileQuietly(tempFile)
                        return@use DocumentLoadResult.Error(validationError)
                    }
                    return@use DocumentLoadResult.Success(
                        RenderedDocument.Pdf(title = resolvedTitle, file = tempFile)
                    )
                } catch (e: Exception) {
                    SecureCacheManager.deleteFileQuietly(tempFile)
                    throw e
                }
            }

            // Response is NOT a PDF. Read bounded payload to inspect what the server actually sent.
            val maxInspectBytes = 8 * 1024 * 1024
            val baos = ByteArrayOutputStream(minOf(peekLen * 2, 65536))
            baos.write(peekBuf, 0, peekLen)
            val chunk = ByteArray(16 * 1024)
            while (baos.size() < maxInspectBytes) {
                val read = buffered.read(chunk)
                if (read <= 0) break
                val remaining = maxInspectBytes - baos.size()
                baos.write(chunk, 0, minOf(read, remaining))
            }
            val bytes = baos.toByteArray()
            val snippet = String(bytes, 0, minOf(bytes.size, 8192), Charsets.UTF_8)

            if (looksLikeLoginPage(snippet)) {
                return@use DocumentLoadResult.SessionRequired(
                    "Your session has expired. Please sign in again."
                )
            }

            // If inline raw.php returned HTML or redirected to view.php, let caller try &dl=1 first.
            if (allowFallback) {
                return@use null
            }

            if (looksLikeAntiBotChallenge(snippet)) {
                return@use DocumentLoadResult.Error(
                    "Portal security check required. Please go back, refresh the portal, and open the document again."
                )
            }

            // Check if the server actually delivered a different supported file format.
            val ext = DocumentFormatDetector.extractExtension(headerFilename)
            var actualKind = DocumentFormatDetector.detectKind(
                extensionHint = ext,
                filename = headerFilename,
                mimeType = contentType
            )
            if (actualKind == DocumentKind.UNKNOWN || actualKind == DocumentKind.PDF) {
                actualKind = DocumentFormatDetector.sniffBytes(bytes)
            }

            val redirectedToView = res.request.url.encodedPath.contains("view.php", ignoreCase = true)
            when (actualKind) {
                DocumentKind.IMAGE -> {
                    val bitmap = decodeSafeBitmap(bytes)
                        ?: return@use DocumentLoadResult.Error("Unable to decode document image.")
                    DocumentLoadResult.Success(
                        RenderedDocument.Image(resolvedTitle, ext?.uppercase(Locale.US) ?: "IMAGE", bitmap)
                    )
                }
                DocumentKind.HTML -> {
                    if (redirectedToView) {
                        DocumentLoadResult.Error(
                            "Unable to fetch raw PDF content from the portal. Please refresh and try again."
                        )
                    } else {
                        DocumentLoadResult.Error(
                            "The portal returned an HTML page instead of a valid PDF document."
                        )
                    }
                }
                DocumentKind.CSV,
                DocumentKind.XLSX,
                DocumentKind.DOCX,
                DocumentKind.PPTX,
                DocumentKind.ODT,
                DocumentKind.ODS,
                DocumentKind.ODP,
                DocumentKind.RTF,
                DocumentKind.JSON,
                DocumentKind.MD -> parsePayloadForKind(actualKind, resolvedTitle, bytes, ext)
                DocumentKind.LEGACY_BINARY -> DocumentLoadResult.Success(
                    RenderedDocument.LegacyNotice(resolvedTitle, ".${ext ?: "bin"}")
                )
                else -> DocumentLoadResult.Error(
                    "Unable to render this PDF. The file is not a valid PDF document or may be corrupted."
                )
            }
        }
    }

    private fun fetchImageDocument(
        slug: String,
        viewUrl: String,
        meta: ViewMetadata,
        userAgent: String
    ): DocumentLoadResult {
        val inline = executeAllowedGet(
            url = PortalConfig.buildRawUrl(slug, withDownloadFlag = false),
            userAgent = userAgent,
            referer = viewUrl,
            extraHeaders = mapOf(
                "Accept" to "image/*,*/*;q=0.8",
                "Sec-Fetch-Dest" to "image",
                APP_VIEW_HEADER to "1"
            )
        )
        val inlineType = inline.header("Content-Type").orEmpty().lowercase(Locale.US)
        val response = if (inline.isSuccessful && !inlineType.startsWith("text/html")) {
            inline
        } else {
            inline.close()
            executeAllowedGet(
                url = PortalConfig.buildRawUrl(slug, withDownloadFlag = true),
                userAgent = userAgent,
                referer = viewUrl,
                extraHeaders = mapOf(
                    "Accept" to "image/*,*/*;q=0.8",
                    APP_VIEW_HEADER to "1"
                )
            )
        }
        return response.use { res ->
            if (res.code == 401 || res.code == 403) {
                return@use DocumentLoadResult.AccessDenied("Access denied (HTTP ${res.code}).")
            }
            if (!res.isSuccessful) {
                return@use DocumentLoadResult.Error("Failed to fetch image (HTTP ${res.code}).")
            }
            val bytes = res.body?.bytes() ?: return@use DocumentLoadResult.Error("Empty image payload.")
            val bitmap = decodeSafeBitmap(bytes)
                ?: return@use DocumentLoadResult.Error("Unable to decode image file.")
            val label = meta.extensionHint?.uppercase(Locale.US) ?: "IMAGE"
            DocumentLoadResult.Success(
                RenderedDocument.Image(title = meta.title, formatLabel = label, bitmap = bitmap)
            )
        }
    }

    private fun fetchDownloadableAndParse(
        slug: String,
        viewUrl: String,
        meta: ViewMetadata,
        userAgent: String,
        onStageChanged: (String) -> Unit
    ): DocumentLoadResult {
        // Ask the portal for an in-app view first (allowed for view-only access, e.g. specifications);
        // portals without that mode answer with the viewer page instead, so fall back to the download link.
        val inline = executeAllowedGet(
            url = PortalConfig.buildRawUrl(slug, withDownloadFlag = false),
            userAgent = userAgent,
            referer = viewUrl,
            extraHeaders = mapOf(APP_VIEW_HEADER to "1")
        )
        val inlineType = inline.header("Content-Type").orEmpty().lowercase(Locale.US)
        val response = if (inline.isSuccessful && !inlineType.startsWith("text/html")) {
            inline
        } else {
            inline.close()
            executeAllowedGet(
                url = PortalConfig.buildRawUrl(slug, withDownloadFlag = true),
                userAgent = userAgent,
                referer = viewUrl
            )
        }
        return response.use { res ->
            if (res.code == 401 || res.code == 403) {
                return@use DocumentLoadResult.AccessDenied(
                    "Access denied (HTTP ${res.code}). View-only permissions may restrict this format."
                )
            }
            if (!res.isSuccessful) {
                return@use DocumentLoadResult.Error("Failed to fetch document (HTTP ${res.code}).")
            }
            val bytes = res.body?.bytes() ?: return@use DocumentLoadResult.Error("Empty document payload.")
            val headerName = extractFilenameFromHeader(res.header("Content-Disposition"))
            val resolvedTitle = headerName?.takeIf { meta.title == slug || meta.title == "Document" }
                ?: meta.title
            onStageChanged("render")
            parsePayloadForKind(meta.kind, resolvedTitle, bytes, meta.extensionHint)
        }
    }

    /**
     * Fallback path when view.php HTML did not reveal an explicit file extension.
     * Probes raw.php?p=<slug> first (safe for HTML, PDF, Images), inspects headers and
     * magic bytes, and falls back to raw.php?p=<slug>&dl=1 if needed for Office/CSV/Text.
     */
    private fun fetchAndAutoDetect(
        slug: String,
        viewUrl: String,
        meta: ViewMetadata,
        userAgent: String,
        onStageChanged: (String) -> Unit
    ): DocumentLoadResult {
        val rawUrl = PortalConfig.buildRawUrl(slug, withDownloadFlag = false)
        val response = executeAllowedGet(
            url = rawUrl,
            userAgent = userAgent,
            referer = viewUrl,
            extraHeaders = mapOf("Sec-Fetch-Dest" to "iframe", APP_VIEW_HEADER to "1")
        )
        response.use { res ->
            if (res.code == 401 || res.code == 403) {
                return DocumentLoadResult.AccessDenied("Access denied (HTTP ${res.code}).")
            }
            if (!res.isSuccessful) {
                return DocumentLoadResult.Error("Failed to fetch document (HTTP ${res.code}).")
            }
            val contentType = res.header("Content-Type")
            val headerFilename = extractFilenameFromHeader(res.header("Content-Disposition"))
            val resolvedTitle = headerFilename ?: meta.title
            val bytes = res.body?.bytes() ?: return DocumentLoadResult.Error("Empty document response.")

            val ext = DocumentFormatDetector.extractExtension(headerFilename)
                ?: meta.extensionHint
            var detectedKind = DocumentFormatDetector.detectKind(
                extensionHint = ext,
                filename = headerFilename ?: meta.filename,
                mimeType = contentType
            )
            if (detectedKind == DocumentKind.UNKNOWN) {
                detectedKind = DocumentFormatDetector.sniffBytes(bytes)
            }

            if (detectedKind == DocumentKind.LEGACY_BINARY) {
                return DocumentLoadResult.Success(
                    RenderedDocument.LegacyNotice(resolvedTitle, ".${ext ?: "bin"}")
                )
            }

            onStageChanged("render")
            return when (detectedKind) {
                DocumentKind.PDF -> writeAndValidatePdfBytes(resolvedTitle, bytes)
                DocumentKind.IMAGE -> {
                    val bitmap = decodeSafeBitmap(bytes)
                        ?: return DocumentLoadResult.Error("Unable to decode image.")
                    DocumentLoadResult.Success(
                        RenderedDocument.Image(resolvedTitle, ext?.uppercase(Locale.US) ?: "IMAGE", bitmap)
                    )
                }
                DocumentKind.HTML -> {
                    val snippet = String(bytes, 0, minOf(bytes.size, 8192), Charsets.UTF_8)
                    if (looksLikeLoginPage(snippet)) {
                        DocumentLoadResult.SessionRequired(
                            "Your session has expired. Please sign in again."
                        )
                    } else {
                        DocumentLoadResult.Success(
                            RenderedDocument.Html(resolvedTitle, "", openInPortalUrl = viewUrl)
                        )
                    }
                }
                else -> parsePayloadForKind(detectedKind, resolvedTitle, bytes, ext)
            }
        }
    }

    private fun parsePayloadForKind(
        kind: DocumentKind,
        title: String,
        bytes: ByteArray,
        extensionHint: String?
    ): DocumentLoadResult {
        return when (kind) {
            DocumentKind.CSV -> {
                val sheets = DocumentParsers.parseCsv(bytes)
                DocumentLoadResult.Success(
                    RenderedDocument.Spreadsheet(title = title, formatLabel = "CSV", sheets = sheets)
                )
            }
            DocumentKind.XLSX -> {
                val sheets = DocumentParsers.parseXlsx(bytes)
                DocumentLoadResult.Success(
                    RenderedDocument.Spreadsheet(title = title, formatLabel = "XLSX", sheets = sheets)
                )
            }
            DocumentKind.DOCX -> DocumentLoadResult.Success(
                RenderedDocument.TextContent(title, "DOCX", DocumentParsers.parseDocx(bytes))
            )
            DocumentKind.PPTX -> DocumentLoadResult.Success(
                RenderedDocument.TextContent(title, "PPTX", DocumentParsers.parsePptx(bytes))
            )
            DocumentKind.ODT, DocumentKind.ODS, DocumentKind.ODP -> DocumentLoadResult.Success(
                RenderedDocument.TextContent(
                    title = title,
                    formatLabel = kind.label,
                    text = DocumentParsers.parseOdf(bytes, kind),
                    monospace = kind == DocumentKind.ODS
                )
            )
            DocumentKind.RTF -> DocumentLoadResult.Success(
                RenderedDocument.TextContent(title, "RTF", DocumentParsers.parseRtf(bytes))
            )
            DocumentKind.JSON -> DocumentLoadResult.Success(
                RenderedDocument.TextContent(
                    title = title,
                    formatLabel = "JSON",
                    text = DocumentParsers.formatJson(bytes),
                    monospace = true
                )
            )
            DocumentKind.MD -> DocumentLoadResult.Success(
                RenderedDocument.TextContent(
                    title = title,
                    formatLabel = "Markdown",
                    text = DocumentParsers.parsePlainText(bytes),
                    monospace = false
                )
            )
            DocumentKind.TXT -> DocumentLoadResult.Success(
                RenderedDocument.TextContent(
                    title = title,
                    formatLabel = "TXT",
                    text = DocumentParsers.parsePlainText(bytes),
                    monospace = false
                )
            )
            DocumentKind.LEGACY_BINARY -> DocumentLoadResult.Success(
                RenderedDocument.LegacyNotice(title, ".${extensionHint ?: "bin"}")
            )
            else -> DocumentLoadResult.Success(
                RenderedDocument.TextContent(
                    title = title,
                    formatLabel = kind.label,
                    text = DocumentParsers.parsePlainText(bytes)
                )
            )
        }
    }

    /**
     * Executes an HTTPS GET strictly constrained to PortalConfig.ALLOWED_HOST,
     * forwarding WebView CookieManager cookies and User-Agent, and saving any Set-Cookie headers.
     */
    private fun executeAllowedGet(
        url: String,
        userAgent: String,
        referer: String,
        extraHeaders: Map<String, String> = emptyMap(),
        maxRedirects: Int = 3,
        headOnly: Boolean = false
    ): Response {
        var currentUrl = url
        var redirects = 0

        while (true) {
            val uri = Uri.parse(currentUrl)
            if (!PortalConfig.isAllowedPortalUrl(uri)) {
                throw IOException("Blocked request to non-portal host.")
            }

            val cookieManager = CookieManager.getInstance()
            val cookieHeader = cookieManager.getCookie(currentUrl)
                ?: cookieManager.getCookie(PortalConfig.PORTAL_BASE_URL)

            val builder = Request.Builder()
                .url(currentUrl)
                .header("Referer", referer)
            if (headOnly) builder.head() else builder.get()

            if (userAgent.isNotBlank()) {
                builder.header("User-Agent", userAgent)
            }
            if (!cookieHeader.isNullOrBlank()) {
                builder.header("Cookie", cookieHeader)
            }
            for ((k, v) in extraHeaders) {
                builder.header(k, v)
            }

            val response = client.newCall(builder.build()).execute()
            response.headers("Set-Cookie").forEach { setCookie ->
                cookieManager.setCookie(currentUrl, setCookie)
            }

            if (response.code in 300..399 && redirects < maxRedirects) {
                val location = response.header("Location")
                if (!location.isNullOrBlank()) {
                    val resolved = resolveUrl(currentUrl, location)
                    val resolvedUri = Uri.parse(resolved)
                    if (PortalConfig.isAllowedPortalUrl(resolvedUri) &&
                        !resolved.contains("login", ignoreCase = true)
                    ) {
                        response.close()
                        currentUrl = resolved
                        redirects++
                        continue
                    }
                }
            }
            return response
        }
    }

    private fun resolveUrl(baseUrl: String, location: String): String {
        return try {
            java.net.URL(java.net.URL(baseUrl), location).toString()
        } catch (_: Exception) {
            location
        }
    }

    private fun decodeSafeBitmap(bytes: ByteArray): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

        val maxDim = 4096
        var sampleSize = 1
        while (boundsOpts.outWidth / sampleSize > maxDim || boundsOpts.outHeight / sampleSize > maxDim) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
    }

    /** Reads the source specifications listed on view.php (data-src-* attributes). */
    private fun parseSourceSpecs(html: String): List<SourceSpec> {
        val tag = Regex("<[^>]*data-src-slug=\"([a-z0-9-]{1,60})\"[^>]*>", RegexOption.IGNORE_CASE)
        fun attr(t: String, name: String): String =
            Regex(name + "=\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(t)?.groupValues?.getOrNull(1).orEmpty()
        return tag.findAll(html).map { m ->
            val t = m.value
            SourceSpec(
                slug = m.groupValues[1],
                title = android.text.Html.fromHtml(attr(t, "data-src-title"), android.text.Html.FROM_HTML_MODE_LEGACY).toString(),
                access = attr(t, "data-src-access").ifBlank { "request" }
            )
        }.distinctBy { it.slug }.toList()
    }

    private fun parseViewPageMetadata(slug: String, html: String): ViewMetadata {
        // 1. Extract title from <h1>, <h2>, or <title>
        val h1 = Regex("<h1[^>]*>(.*?)</h1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.let(::stripHtmlTags)
        val titleTag = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.let(::stripHtmlTags)
            ?.replace(Regex("\\s*[—–\\-|·]\\s*Document Portal.*$", RegexOption.IGNORE_CASE), "")
            ?.trim()

        val rawTitle = listOfNotNull(h1, titleTag)
            .firstOrNull { it.isNotBlank() && !it.equals("Document Portal", ignoreCase = true) }
            ?: slug

        // 2. Detect filename / extension from document title or explicit file attributes only
        // (Avoid scanning arbitrary HTML where favicons, scripts, or linked source specs appear.)
        val filenameMatch = Regex(
            """([A-Za-z0-9_\-.\s()]+\.(pdf|png|jpe?g|gif|webp|html?|csv|xlsx|docx|pptx|odt|ods|odp|rtf|txt|md|markdown|json|doc|xls|ppt))\b""",
            RegexOption.IGNORE_CASE
        ).find(rawTitle) ?: Regex(
            """(?:data-filename|data-file|download)=["']([^"']+\.[a-z0-9]{2,8})["']""",
            RegexOption.IGNORE_CASE
        ).find(html)

        val filename = filenameMatch?.groupValues?.getOrNull(1)?.trim()

        val extAttr = Regex(
            """(?:data-ext|data-type|file_ext|ext)\s*[:=]\s*["']?\.?([a-z0-9]{2,8})["']?""",
            RegexOption.IGNORE_CASE
        ).find(html)?.groupValues?.getOrNull(1)

        val mimeAttr = Regex(
            """(?:data-mime|mime_type|contentType)\s*[:=]\s*["']([a-z0-9.+\-]+/[a-z0-9.+\-]+)["']""",
            RegexOption.IGNORE_CASE
        ).find(html)?.groupValues?.getOrNull(1)

        val extHint = extAttr
            ?: DocumentFormatDetector.extractExtension(rawTitle)
            ?: DocumentFormatDetector.extractExtension(filename)

        var kind = DocumentFormatDetector.detectKind(
            extensionHint = extHint,
            filename = filename ?: rawTitle,
            mimeType = mimeAttr
        )

        // Only treat explicit <img src="...raw.php..."> as IMAGE; leave ambiguous <iframe> embeds
        // as UNKNOWN so fetchAndAutoDetect inspects the actual Content-Type and magic bytes.
        if (kind == DocumentKind.UNKNOWN) {
            if (Regex("""<img[^>]+raw\.php""", RegexOption.IGNORE_CASE).containsMatchIn(html)) {
                kind = DocumentKind.IMAGE
            }
        }

        return ViewMetadata(
            title = rawTitle.ifBlank { "Document" },
            filename = filename,
            extensionHint = extHint,
            mimeHint = mimeAttr,
            kind = kind
        )
    }

    private fun extractFilenameFromHeader(contentDisposition: String?): String? {
        if (contentDisposition.isNullOrBlank()) return null
        val utf8Match = Regex("""filename\*\s*=\s*UTF-8''([^;]+)""", RegexOption.IGNORE_CASE)
            .find(contentDisposition)
        if (utf8Match != null) {
            return Uri.decode(utf8Match.groupValues[1].trim().trim('"'))
        }
        val plainMatch = Regex("""filename\s*=\s*"?([^";]+)"?""", RegexOption.IGNORE_CASE)
            .find(contentDisposition)
        return plainMatch?.groupValues?.getOrNull(1)?.trim()
    }

    private fun stripHtmlTags(raw: String): String {
        return raw
            .replace(Regex("<[^>]+>"), " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun writeAndValidatePdfBytes(title: String, bytes: ByteArray): DocumentLoadResult {
        val pdfOffset = indexOfPdfHeader(bytes, minOf(bytes.size, 1024))
        if (pdfOffset < 0) {
            return DocumentLoadResult.Error(
                "Unable to render this PDF. The file is not a valid PDF document or may be corrupted."
            )
        }
        val tempFile = SecureCacheManager.createTempFile(context, "pdf")
        return try {
            FileOutputStream(tempFile).use { out ->
                out.write(bytes, pdfOffset, bytes.size - pdfOffset)
            }
            val validationError = validatePdfFile(tempFile)
            if (validationError != null) {
                SecureCacheManager.deleteFileQuietly(tempFile)
                DocumentLoadResult.Error(validationError)
            } else {
                DocumentLoadResult.Success(RenderedDocument.Pdf(title = title, file = tempFile))
            }
        } catch (e: Exception) {
            SecureCacheManager.deleteFileQuietly(tempFile)
            throw e
        }
    }

    /**
     * Searches the leading bytes (up to 1024 bytes) for the `%PDF-` header so that
     * accidental PHP BOM/whitespace prefixes are stripped cleanly.
     */
    private fun indexOfPdfHeader(bytes: ByteArray, length: Int): Int {
        val limit = minOf(length, 1024) - 5
        if (limit < 0) return -1
        for (i in 0..limit) {
            if (bytes[i] == 0x25.toByte() && // '%'
                bytes[i + 1] == 0x50.toByte() && // 'P'
                bytes[i + 2] == 0x44.toByte() && // 'D'
                bytes[i + 3] == 0x46.toByte() && // 'F'
                bytes[i + 4] == 0x2D.toByte() // '-'
            ) {
                return i
            }
        }
        return -1
    }

    /**
     * Verifies on an IO thread that Android's [PdfRenderer] can actually open and parse [file]
     * before handing it off to the UI layer. Returns `null` if valid, or a user-facing error.
     */
    private fun validatePdfFile(file: File): String? {
        if (!file.exists() || file.length() == 0L) {
            return "The downloaded PDF file is empty."
        }
        var fd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        return try {
            fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(fd)
            if (renderer.pageCount <= 0) {
                "This PDF document has no displayable pages."
            } else {
                null
            }
        } catch (_: SecurityException) {
            "This PDF is password-protected and cannot be opened in the native viewer."
        } catch (_: IOException) {
            "Unable to render this PDF. The file may be corrupted or use an unsupported PDF format."
        } catch (e: Exception) {
            e.message ?: "Unable to render this PDF document."
        } finally {
            try {
                renderer?.close()
            } catch (_: Exception) {
            }
            try {
                fd?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun looksLikeLoginPage(html: String): Boolean {
        val lower = html.lowercase(Locale.US)
        val hasPasswordField = lower.contains("type=\"password\"") || lower.contains("type='password'")
        val hasRawRef = lower.contains("raw.php")
        return hasPasswordField && !hasRawRef
    }

    private fun looksLikeAntiBotChallenge(html: String): Boolean {
        val lower = html.lowercase(Locale.US)
        return lower.contains("slowaes") ||
            (lower.contains("aes.js") && lower.contains("tonumbers")) ||
            lower.contains("__test=")
    }
}
