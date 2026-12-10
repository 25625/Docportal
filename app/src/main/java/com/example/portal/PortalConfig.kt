package com.example.portal

import android.net.Uri
import android.webkit.URLUtil
import java.util.Locale

/**
 * URL routing, host matching, inline PDF detection, and filename helpers
 * for Document Portal. The portal URL itself comes from R.string.portal_url
 * so it can be changed in one place (res/values/strings.xml).
 */
object PortalConfig {
    const val OFFLINE_ASSET_URL = "file:///android_asset/offline.html"
    const val RETRY_SCHEME_URL = "app://retry"
    const val USER_AGENT_SUFFIX = " DocumentPortalApp/1.0"

    /**
     * Extracts the lowercase host name from a configured portal URL string.
     */
    fun extractHost(portalUrl: String): String {
        return Uri.parse(portalUrl).host?.lowercase(Locale.US).orEmpty()
    }

    /**
     * Returns true when [uri] uses HTTPS and points to the same host as [portalHost].
     */
    fun isSamePortalHost(uri: Uri?, portalHost: String): Boolean {
        if (uri == null || portalHost.isBlank()) return false
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        return scheme == "https" && host == portalHost.lowercase(Locale.US)
    }

    /**
     * Returns true when a raw.php request is an inline view-only PDF (no dl=1)
     * that must be opened in the secure in-app PdfViewerActivity instead of
     * being saved to the public Downloads folder.
     */
    fun isInlinePdfRequest(
        url: String?,
        mimetype: String?,
        contentDisposition: String?,
        portalHost: String
    ): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = Uri.parse(url)
        if (!isSamePortalHost(uri, portalHost)) return false

        val path = uri.path?.lowercase(Locale.US).orEmpty()
        if (!path.contains("raw.php")) return false

        // Explicit downloads (?dl=1) go to DownloadManager, not the inline PDF viewer
        val dlParam = uri.getQueryParameter("dl")?.lowercase(Locale.US)
        if (dlParam == "1" || dlParam == "true") return false

        val mime = mimetype?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
        if (mime == "application/pdf") return true

        val disp = contentDisposition?.lowercase(Locale.US).orEmpty()
        if (disp.contains(".pdf") && !disp.contains("attachment")) return true

        return false
    }

    /**
     * Derives a clean download filename from Content-Disposition (supporting RFC 5987
     * filename*=UTF-8''...) with URLUtil.guessFileName fallback.
     */
    fun resolveDownloadFileName(
        url: String,
        contentDisposition: String?,
        mimetype: String?
    ): String {
        if (!contentDisposition.isNullOrBlank()) {
            val utf8Match = Regex("""filename\*\s*=\s*UTF-8''([^;]+)""", RegexOption.IGNORE_CASE)
                .find(contentDisposition)
            if (utf8Match != null) {
                val decoded = Uri.decode(utf8Match.groupValues[1].trim().trim('"'))
                if (decoded.isNotBlank()) {
                    return sanitizeFileName(decoded)
                }
            }
        }
        return sanitizeFileName(URLUtil.guessFileName(url, contentDisposition, mimetype))
    }

    private fun sanitizeFileName(name: String): String {
        return name.replace(Regex("""[/\\:*?"<>|]"""), "_").ifBlank { "document" }
    }
}
